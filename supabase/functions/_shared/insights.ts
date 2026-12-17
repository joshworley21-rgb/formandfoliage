// The team's sums, done in code.
//
// A language model is good at explaining a figure and bad at producing one: it
// rounds, drops a row, or adds VAT twice, and says the result confidently. So
// every figure Basil, Rowan and Sage quote comes from here: pure functions over
// rows already in the database, with tests, and the model only explains them.
//
// Conventions, matching the app:
//  - A visit's `amount` is what it is worth to the client: labour plus
//    materials. Labour is `amount - materials_cost`. Missed visits count for
//    nothing.
//  - An invoice's balance is `total - received` until it is paid.
//  - Running costs are per `frequency`; one-off costs count in the month they
//    were spent (`spent_on`).

export type VisitRow = {
  client_id: string;
  visit_date: string; // yyyy-MM-dd
  hours: number;
  amount: number;
  materials_cost: number;
  billed: boolean;
  missed?: boolean | null;
  description?: string | null;
};

export type InvoiceRow = {
  id: string;
  client_id: string;
  number: string;
  issue_date: string;
  due_date: string | null;
  total: number;
  received?: number | null;
  status: string; // draft | sent | paid
  paid_at: string | null;
};

/** A payment recorded against an invoice (invoice_receipts), dated when it was recorded. */
export type ReceiptRow = {
  invoice_id: string;
  amount: number;
  created_at: string;
};

export type CostRow = {
  name: string;
  amount: number;
  frequency: string;
  spent_on?: string | null;
};

export type ClientRow = {
  id: string;
  name: string;
  billing_mode: string; // hourly | fixed
  hourly_rate: number;
  fixed_price: number;
  active: boolean;
};

export type BankRow = {
  posted_at: string;
  amount: number;
  counterparty: string | null;
  description: string | null;
  invoice_id: string | null;
  ignored: boolean;
};

export type JobRow = {
  client_id: string;
  starts_at: string; // ISO
  duration_minutes: number;
  status: string;
};

export type QuoteRow = {
  id: string;
  number: string;
  contact_name: string;
  total: number;
  status: string; // draft | sent | accepted | declined | expired
  issue_date: string;
  sent_at: string | null;
  decided_at: string | null;
  valid_until: string | null;
};

const DAY = 86_400_000;

export function round2(value: number): number {
  return Math.round((value + Number.EPSILON) * 100) / 100;
}

function num(value: unknown): number {
  const n = Number(value);
  return Number.isFinite(n) ? n : 0;
}

function addDays(date: string, days: number): string {
  return new Date(new Date(`${date}T00:00:00Z`).getTime() + days * DAY).toISOString().slice(0, 10);
}

function daysBetween(from: string, to: string): number {
  return Math.floor(
    (new Date(`${to.slice(0, 10)}T00:00:00Z`).getTime() -
      new Date(`${from.slice(0, 10)}T00:00:00Z`).getTime()) /
      DAY,
  );
}

function monthOf(date: string): string {
  return date.slice(0, 7);
}

export function previousMonth(month: string): string {
  const [y, m] = month.split("-").map(Number);
  return m === 1 ? `${y - 1}-12` : `${y}-${String(m - 1).padStart(2, "0")}`;
}

export function median(values: number[]): number {
  if (!values.length) return 0;
  const sorted = [...values].sort((a, b) => a - b);
  const mid = Math.floor(sorted.length / 2);
  return sorted.length % 2 ? sorted[mid] : (sorted[mid - 1] + sorted[mid]) / 2;
}

const PER_YEAR: Record<string, number> = {
  weekly: 52,
  fortnightly: 26,
  monthly: 12,
  quarterly: 4,
  annual: 1,
  one_off: 0,
};

/** Recurring costs as a monthly figure; one-offs are not recurring. */
export function monthlyRunningCosts(costs: CostRow[]): number {
  return round2(
    costs.reduce((sum, c) => sum + (num(c.amount) * (PER_YEAR[c.frequency] ?? 12)) / 12, 0),
  );
}

function oneOffsIn(costs: CostRow[], month: string): number {
  return round2(
    costs
      .filter((c) => c.frequency === "one_off" && c.spent_on && monthOf(c.spent_on) === month)
      .reduce((sum, c) => sum + num(c.amount), 0),
  );
}

export function balanceOf(invoice: InvoiceRow): number {
  if (invoice.status === "paid") return 0;
  return round2(Math.max(0, num(invoice.total) - num(invoice.received)));
}

const counts = (v: VisitRow) => !v.missed;

// ---------------------------------------------------------------------------
// Money: what is owed, what is waiting to be invoiced, how the month went
// ---------------------------------------------------------------------------

export type MonthFigures = {
  month: string;
  /** Value of work done (visits logged), whether invoiced yet or not. */
  workDone: number;
  materials: number;
  /** Recurring costs for the month plus one-offs spent in it. */
  runningCosts: number;
  /** The owner's labour at settings.labour_rate, when one is set. */
  labour: number;
  profit: number;
  /** Money actually received: invoices marked paid in the month. */
  paidIn: number;
  hours: number;
};

export function monthFigures(
  month: string,
  visits: VisitRow[],
  invoices: InvoiceRow[],
  costs: CostRow[],
  labourRate = 0,
  receipts: ReceiptRow[] = [],
): MonthFigures {
  const done = visits.filter((v) => counts(v) && monthOf(v.visit_date) === month);
  const workDone = round2(done.reduce((s, v) => s + num(v.amount), 0));
  const materials = round2(done.reduce((s, v) => s + num(v.materials_cost), 0));
  const hours = round2(done.reduce((s, v) => s + num(v.hours), 0));
  const runningCosts = round2(monthlyRunningCosts(costs) + oneOffsIn(costs, month));
  const labour = round2(hours * Math.max(0, labourRate));
  const paidIn = moneyIn(month, invoices, receipts);
  return {
    month,
    workDone,
    materials,
    runningCosts,
    labour,
    profit: round2(workDone - materials - runningCosts - labour),
    paidIn,
    hours,
  };
}

/**
 * Money received in a month: each payment in the month it was recorded, so £30
 * in November and £70 in December count as £30 and £70. An invoice marked paid
 * without payments recorded against it (older ones, or marked paid by hand)
 * counts whatever its payments don't cover, in the month it was marked paid,
 * so nothing is counted twice.
 */
export function moneyIn(month: string, invoices: InvoiceRow[], receipts: ReceiptRow[]): number {
  const byInvoice = new Map<string, number>();
  let total = 0;
  for (const r of receipts) {
    byInvoice.set(r.invoice_id, (byInvoice.get(r.invoice_id) ?? 0) + num(r.amount));
    if (monthOf(r.created_at) === month) total += num(r.amount);
  }
  for (const i of invoices) {
    if (i.status !== "paid" || !i.paid_at || monthOf(i.paid_at) !== month) continue;
    const uncovered = num(i.total) - (byInvoice.get(i.id) ?? 0);
    if (uncovered >= 0.01) total += uncovered;
  }
  return round2(total);
}

export type MoneySummary = {
  outstanding: number;
  outstandingCount: number;
  overdue: number;
  overdueCount: number;
  overdueInvoices: { number: string; client: string; balance: number; daysOverdue: number }[];
  unbilled: number;
  unbilledVisits: number;
  thisMonth: MonthFigures;
  lastMonth: MonthFigures;
  monthlyRunningCosts: number;
};

export function moneySummary(input: {
  today: string;
  visits: VisitRow[];
  invoices: InvoiceRow[];
  costs: CostRow[];
  clients: ClientRow[];
  labourRate?: number;
  receipts?: ReceiptRow[];
}): MoneySummary {
  const names = new Map(input.clients.map((c) => [c.id, c.name]));
  const unpaid = input.invoices.filter((i) => i.status === "sent" && balanceOf(i) > 0);
  const overdue = unpaid.filter((i) => i.due_date && i.due_date < input.today);
  const unbilled = input.visits.filter((v) => counts(v) && !v.billed && num(v.amount) > 0);
  const month = monthOf(input.today);
  return {
    outstanding: round2(unpaid.reduce((s, i) => s + balanceOf(i), 0)),
    outstandingCount: unpaid.length,
    overdue: round2(overdue.reduce((s, i) => s + balanceOf(i), 0)),
    overdueCount: overdue.length,
    overdueInvoices: overdue
      .map((i) => ({
        number: i.number,
        client: names.get(i.client_id) ?? "Unknown client",
        balance: balanceOf(i),
        daysOverdue: daysBetween(i.due_date!, input.today),
      }))
      .sort((a, b) => b.daysOverdue - a.daysOverdue),
    unbilled: round2(unbilled.reduce((s, v) => s + num(v.amount), 0)),
    unbilledVisits: unbilled.length,
    thisMonth: monthFigures(
      month,
      input.visits,
      input.invoices,
      input.costs,
      input.labourRate,
      input.receipts,
    ),
    lastMonth: monthFigures(
      previousMonth(month),
      input.visits,
      input.invoices,
      input.costs,
      input.labourRate,
      input.receipts,
    ),
    monthlyRunningCosts: monthlyRunningCosts(input.costs),
  };
}

// ---------------------------------------------------------------------------
// Cash flow: the next few weeks
// ---------------------------------------------------------------------------

/** What a booked job is worth, from the client's billing setup. */
export function jobValue(job: JobRow, client: ClientRow | undefined): number {
  if (!client) return 0;
  if (client.billing_mode === "fixed") return round2(num(client.fixed_price));
  return round2((num(client.hourly_rate) * num(job.duration_minutes)) / 60);
}

export type CashFlow = {
  days: number;
  /** Sent, not overdue, due in the window (or with no due date). */
  dueIn: number;
  /** Already overdue: may or may not arrive. */
  overdue: number;
  /** Work done and waiting to be invoiced. */
  unbilled: number;
  /** Jobs booked in the window, at each client's rate (before materials). */
  bookedWork: number;
  bookedJobs: number;
  /** Recurring running costs over the window. */
  costs: number;
  /** dueIn + unbilled + bookedWork - costs: leaving overdue money out. */
  likelyNet: number;
};

export function cashFlow(input: {
  today: string;
  days?: number;
  visits: VisitRow[];
  invoices: InvoiceRow[];
  costs: CostRow[];
  clients: ClientRow[];
  jobs: JobRow[];
}): CashFlow {
  const days = input.days ?? 28;
  const end = addDays(input.today, days);
  const clients = new Map(input.clients.map((c) => [c.id, c]));
  const unpaid = input.invoices.filter((i) => i.status === "sent" && balanceOf(i) > 0);
  const overdue = unpaid.filter((i) => i.due_date && i.due_date < input.today);
  const dueIn = unpaid.filter(
    (i) => !i.due_date || (i.due_date >= input.today && i.due_date <= end),
  );
  const unbilled = input.visits.filter((v) => counts(v) && !v.billed && num(v.amount) > 0);
  const booked = input.jobs.filter((j) => {
    const day = j.starts_at.slice(0, 10);
    return j.status === "scheduled" && day >= input.today && day < end;
  });
  const sum = (rows: InvoiceRow[]) => round2(rows.reduce((s, i) => s + balanceOf(i), 0));
  const bookedWork = round2(booked.reduce((s, j) => s + jobValue(j, clients.get(j.client_id)), 0));
  const unbilledTotal = round2(unbilled.reduce((s, v) => s + num(v.amount), 0));
  const costs = round2((monthlyRunningCosts(input.costs) * 12 * days) / 365);
  return {
    days,
    dueIn: sum(dueIn),
    overdue: sum(overdue),
    unbilled: unbilledTotal,
    bookedWork,
    bookedJobs: booked.length,
    costs,
    likelyNet: round2(sum(dueIn) + unbilledTotal + bookedWork - costs),
  };
}

// ---------------------------------------------------------------------------
// Payments that don't add up
// ---------------------------------------------------------------------------

export type Discrepancy = { kind: string; detail: string; amount: number };

/**
 * - a bank payment matched to an invoice for a different amount
 * - an invoice marked paid with less received than its total
 * - money in the bank, not matched, for exactly what an unpaid invoice is
 *   owed: probably that invoice, not yet marked paid
 */
export function paymentDiscrepancies(input: {
  today: string;
  invoices: InvoiceRow[];
  bank: BankRow[];
  clients: ClientRow[];
}): Discrepancy[] {
  const names = new Map(input.clients.map((c) => [c.id, c.name]));
  const byId = new Map(input.invoices.map((i) => [i.id, i]));
  const out: Discrepancy[] = [];
  const matchedTotals = new Map<string, number>();
  for (const t of input.bank) {
    if (t.ignored || !t.invoice_id || num(t.amount) <= 0) continue;
    matchedTotals.set(t.invoice_id, (matchedTotals.get(t.invoice_id) ?? 0) + num(t.amount));
  }
  for (const [id, paid] of matchedTotals) {
    const invoice = byId.get(id);
    if (!invoice) continue;
    const diff = round2(paid - num(invoice.total));
    if (Math.abs(diff) >= 0.01) {
      out.push({
        kind: diff < 0 ? "underpaid" : "overpaid",
        detail: `${invoice.number} (${names.get(invoice.client_id) ?? "client"}): bank shows £${round2(paid).toFixed(2)} against £${num(invoice.total).toFixed(2)}`,
        amount: Math.abs(diff),
      });
    }
  }
  for (const invoice of input.invoices) {
    if (invoice.status !== "paid" || invoice.received == null || num(invoice.received) <= 0)
      continue;
    const short = round2(num(invoice.total) - num(invoice.received));
    if (short >= 0.01) {
      out.push({
        kind: "marked paid but short",
        detail: `${invoice.number} (${names.get(invoice.client_id) ?? "client"}): £${num(invoice.received).toFixed(2)} received of £${num(invoice.total).toFixed(2)}`,
        amount: short,
      });
    }
  }
  const since = addDays(input.today, -60);
  const unpaid = input.invoices.filter((i) => i.status === "sent" && balanceOf(i) > 0);
  for (const t of input.bank) {
    if (t.ignored || t.invoice_id || num(t.amount) <= 0 || t.posted_at.slice(0, 10) < since)
      continue;
    const hits = unpaid.filter((i) => Math.abs(balanceOf(i) - num(t.amount)) < 0.01);
    if (hits.length === 1) {
      const invoice = hits[0];
      out.push({
        kind: "payment not marked",
        detail: `£${num(t.amount).toFixed(2)} from ${t.counterparty || t.description || "someone"} on ${t.posted_at.slice(0, 10)} matches ${invoice.number} (${names.get(invoice.client_id) ?? "client"}), still unpaid`,
        amount: num(t.amount),
      });
    }
  }
  return out;
}

// ---------------------------------------------------------------------------
// Client profitability
// ---------------------------------------------------------------------------

export type ClientReturn = {
  client: string;
  visits: number;
  hours: number;
  /** Labour earned: work done minus materials. */
  earned: number;
  /** Earned per hour on site. Fixed-price clients show what the price works out at. */
  perHour: number;
  billing: string;
  belowTarget: boolean;
};

/**
 * What an hour on site has earned per client over the period. The target is
 * the owner's own: given, or else the median hourly rate they charge.
 */
export function clientReturns(input: {
  today: string;
  days?: number;
  visits: VisitRow[];
  clients: ClientRow[];
  target?: number;
}): { target: number; targetBasis: string; clients: ClientReturn[] } {
  const since = addDays(input.today, -(input.days ?? 365));
  const rates = input.clients
    .filter((c) => c.active && c.billing_mode !== "fixed" && num(c.hourly_rate) > 0)
    .map((c) => num(c.hourly_rate));
  const given = num(input.target) > 0;
  const target = round2(given ? num(input.target) : median(rates));
  const targetBasis = given
    ? "the target you gave"
    : rates.length
      ? `your usual hourly rate (the middle of the ${rates.length} rates you charge)`
      : "no hourly rates set";
  const out: ClientReturn[] = [];
  for (const client of input.clients) {
    const visits = input.visits.filter(
      (v) => v.client_id === client.id && counts(v) && v.visit_date >= since && num(v.hours) > 0,
    );
    if (!visits.length) continue;
    const hours = round2(visits.reduce((s, v) => s + num(v.hours), 0));
    const earned = round2(visits.reduce((s, v) => s + num(v.amount) - num(v.materials_cost), 0));
    const perHour = hours > 0 ? round2(earned / hours) : 0;
    out.push({
      client: client.name,
      visits: visits.length,
      hours,
      earned,
      perHour,
      billing:
        client.billing_mode === "fixed"
          ? `fixed £${num(client.fixed_price).toFixed(2)}`
          : `£${num(client.hourly_rate).toFixed(2)}/h`,
      // Within 2% counts as on target: rounding on a fixed price is not a problem.
      belowTarget: target > 0 && perHour < target * 0.98,
    });
  }
  out.sort((a, b) => a.perHour - b.perHour);
  return { target, targetBasis, clients: out };
}

// ---------------------------------------------------------------------------
// Pricing from past jobs
// ---------------------------------------------------------------------------

const STOP = new Set(
  (
    "a an and the of to for in on at with from by job jobs work some few " +
    "bag bags tip tips trip trips load loads hour hours visit visits done plus also then " +
    "usual regular normal quick full half day days"
  ).split(" "),
);

/** Words that narrow a job down but are often left out ("garden clearance" vs "clearance"). */
const GENERIC = new Set([
  "garden",
  "back",
  "front",
  "small",
  "larg",
  "big",
  "general",
  "overgrown",
]);

/** A rough stem, so "hedges", "hedge" and "hedging" match, and "trimming" matches "trim". */
export function stem(word: string): string {
  let w = word;
  if (w.length > 5 && w.endsWith("ing")) {
    w = w.slice(0, -3);
    if (/([b-df-hj-np-tv-z])\1$/.test(w)) w = w.slice(0, -1);
  } else if (w.length > 3 && w.endsWith("s") && !w.endsWith("ss")) {
    w = w.slice(0, -1);
  }
  if (w.length > 3 && w.endsWith("e")) w = w.slice(0, -1);
  return w;
}

export function keywords(text: string): string[] {
  return [
    ...new Set(
      text
        .toLowerCase()
        .replace(/[^a-z0-9\s]/g, " ")
        .split(/\s+/)
        .filter((w) => w && !STOP.has(w))
        .map(stem)
        .filter((w) => w.length >= 3),
    ),
  ];
}

/** Every keyword of the job appears in the visit's description. */
export function matchesJob(description: string | null | undefined, words: string[]): boolean {
  if (!words.length || !description) return false;
  const have = new Set(keywords(description));
  return words.every((w) => have.has(w));
}

export type PriceCheck = {
  job: string;
  similarVisits: number;
  examples: { date: string; client: string; hours: number; materials: number; charged: number }[];
  medianHours: number;
  medianMaterials: number;
  medianCharged: number;
  /** Labour earned per hour on those jobs. */
  perHour: number;
  target: number;
  /** medianHours x target + medianMaterials, to the nearest £5. */
  suggested: number;
  proposed: number | null;
  /** proposed - suggested, when a price was given. */
  difference: number | null;
  confidence: "none" | "low" | "fair" | "good";
  /** The words the past jobs were matched on. */
  matchedOn: string[];
  /** True when the narrowing words (like "garden") had to be dropped to find enough. */
  broadened: boolean;
};

export function priceCheck(input: {
  job: string;
  visits: VisitRow[];
  clients: ClientRow[];
  target: number;
  proposed?: number | null;
  today: string;
}): PriceCheck {
  const words = keywords(input.job);
  const core = words.filter((w) => !GENERIC.has(w));
  const names = new Map(input.clients.map((c) => [c.id, c.name]));
  const since = addDays(input.today, -730);
  const matching = (list: string[]) =>
    input.visits
      .filter(
        (v) =>
          counts(v) && num(v.hours) > 0 && v.visit_date >= since && matchesJob(v.description, list),
      )
      .sort((a, b) => b.visit_date.localeCompare(a.visit_date));
  // Exact first ("garden clearance"); only when that finds fewer than three,
  // drop the narrowing words ("clearance"), and say so.
  let similar = matching(words);
  let matchedOn = words;
  let broadened = false;
  if (similar.length < 3 && core.length && core.length < words.length) {
    const wider = matching(core);
    if (wider.length > similar.length) {
      similar = wider;
      matchedOn = core;
      broadened = true;
    }
  }
  const medianHours = round2(median(similar.map((v) => num(v.hours))));
  const medianMaterials = round2(median(similar.map((v) => num(v.materials_cost))));
  const medianCharged = round2(median(similar.map((v) => num(v.amount))));
  const hours = similar.reduce((s, v) => s + num(v.hours), 0);
  const earned = similar.reduce((s, v) => s + num(v.amount) - num(v.materials_cost), 0);
  const suggested =
    similar.length && input.target > 0
      ? Math.round((medianHours * input.target + medianMaterials) / 5) * 5
      : 0;
  const proposed = num(input.proposed) > 0 ? round2(num(input.proposed)) : null;
  return {
    job: input.job,
    similarVisits: similar.length,
    examples: similar.slice(0, 5).map((v) => ({
      date: v.visit_date,
      client: names.get(v.client_id) ?? "client",
      hours: num(v.hours),
      materials: num(v.materials_cost),
      charged: num(v.amount),
    })),
    medianHours,
    medianMaterials,
    medianCharged,
    perHour: hours > 0 ? round2(earned / hours) : 0,
    target: input.target,
    suggested,
    proposed,
    difference: proposed != null && suggested > 0 ? round2(proposed - suggested) : null,
    confidence:
      similar.length === 0
        ? "none"
        : similar.length < 3
          ? "low"
          : similar.length < 8
            ? "fair"
            : "good",
    matchedOn,
    broadened,
  };
}

// ---------------------------------------------------------------------------
// How long jobs take
// ---------------------------------------------------------------------------

/** Minutes a client's visit usually takes: the median of the last six. */
export function usualMinutes(
  visits: VisitRow[],
  clientId: string,
): { minutes: number; from: number } | null {
  const recent = visits
    .filter((v) => v.client_id === clientId && counts(v) && num(v.hours) > 0)
    .sort((a, b) => b.visit_date.localeCompare(a.visit_date))
    .slice(0, 6);
  if (!recent.length) return null;
  return { minutes: Math.round(median(recent.map((v) => num(v.hours))) * 60), from: recent.length };
}

export type DayPlanJob = {
  time: string;
  client: string;
  booked: number;
  /** Null when there is no history for the client. */
  likely: number | null;
  basedOn: number;
  /** likely - booked: positive means it usually runs over. */
  over: number | null;
};

export type DayPlan = {
  jobs: DayPlanJob[];
  bookedMinutes: number;
  likelyMinutes: number;
  /** Jobs whose usual length runs into the next booking. */
  clashes: string[];
  /** Free stretches of an hour or more between jobs, at their usual length. */
  gaps: string[];
};

function hhmm(minutes: number): string {
  const h = Math.floor(minutes / 60);
  const m = Math.round(minutes % 60);
  return `${String(h).padStart(2, "0")}:${String(m).padStart(2, "0")}`;
}

/**
 * [jobs] are the day's jobs with London clock times, in order. Each job's
 * likely length is the client's usual visit, or what was booked when there is
 * no history.
 */
export function dayPlan(
  jobs: { time: string; client_id: string; client: string; booked: number }[],
  visits: VisitRow[],
): DayPlan {
  const out: DayPlanJob[] = jobs.map((job) => {
    const usual = usualMinutes(visits, job.client_id);
    return {
      time: job.time,
      client: job.client,
      booked: job.booked,
      likely: usual?.minutes ?? null,
      basedOn: usual?.from ?? 0,
      over: usual ? usual.minutes - job.booked : null,
    };
  });
  const toMin = (t: string) => {
    const [h, m] = t.split(":").map(Number);
    return h * 60 + m;
  };
  const clashes: string[] = [];
  const gaps: string[] = [];
  for (let i = 0; i < out.length - 1; i++) {
    const job = out[i];
    const end = toMin(job.time) + (job.likely ?? job.booked);
    const next = toMin(out[i + 1].time);
    if (end > next) {
      clashes.push(
        `${job.client} usually takes ${job.likely} min and would run ${end - next} min into ${out[i + 1].client} at ${out[i + 1].time}`,
      );
    } else if (next - end >= 60) {
      gaps.push(`${hhmm(end)} to ${out[i + 1].time} (${next - end} min free)`);
    }
  }
  return {
    jobs: out,
    bookedMinutes: out.reduce((s, j) => s + j.booked, 0),
    likelyMinutes: out.reduce((s, j) => s + (j.likely ?? j.booked), 0),
    clashes,
    gaps,
  };
}

// ---------------------------------------------------------------------------
// Chances of winning a quote
// ---------------------------------------------------------------------------

/** Quotes sent this long ago with no answer are counted as not won. */
export const NO_ANSWER_DAYS = 60;
/** Fewer decided quotes than this and a percentage would be a guess. */
export const MIN_HISTORY = 8;

export type QuoteChance = {
  number: string;
  name: string;
  total: number;
  daysSinceSent: number;
  /** 0-100, or null when there is not enough history. */
  chance: number | null;
  reason: string;
};

export type QuoteChances = {
  decided: number;
  won: number;
  declined: number;
  /** Sent 60+ days ago with no answer: counted as not won. */
  noReply: number;
  winRate: number | null;
  /** Median days from sending to acceptance, for won quotes. */
  usualDaysToYes: number | null;
  enoughHistory: boolean;
  open: QuoteChance[];
};

function sentDay(q: QuoteRow): string {
  return (q.sent_at ?? q.issue_date).slice(0, 10);
}

/**
 * Chance for each open quote from the owner's own history:
 *  - start from how often quotes still unanswered after this many days went
 *    on to be accepted (a quote quiet for three weeks is less likely than
 *    one sent yesterday),
 *  - then lean it by price: how often quotes above or below the usual total
 *    were won, against the overall rate, when there are enough of each.
 * Smoothed towards the overall rate so a handful of quotes cannot say 0% or 100%.
 */
export function quoteChances(quotes: QuoteRow[], today: string): QuoteChances {
  const sent = quotes.filter((q) => q.status !== "draft");
  const decided = sent
    .map((q) => {
      // How long the answer took, when it is known. An unknown answer date is
      // left out of the timing, never guessed as the day the quote was sent.
      const took = q.decided_at
        ? Math.max(0, daysBetween(sentDay(q), q.decided_at.slice(0, 10)))
        : null;
      if (q.status === "accepted") return { q, won: true, silent: false, days: took };
      if (q.status === "declined" || q.status === "expired") {
        return { q, won: false, silent: false, days: took };
      }
      const age = daysBetween(sentDay(q), today);
      return age >= NO_ANSWER_DAYS ? { q, won: false, silent: true, days: NO_ANSWER_DAYS } : null;
    })
    .filter(
      (d): d is { q: QuoteRow; won: boolean; silent: boolean; days: number | null } => d != null,
    );
  const won = decided.filter((d) => d.won);
  const winRate = decided.length ? won.length / decided.length : null;
  const enough = decided.length >= MIN_HISTORY && won.length >= 2;
  const middle = median(decided.map((d) => num(d.q.total)));
  const rateOf = (rows: typeof decided) =>
    rows.length ? rows.filter((d) => d.won).length / rows.length : 0;
  const above = decided.filter((d) => num(d.q.total) > middle);
  const atOrBelow = decided.filter((d) => num(d.q.total) <= middle);

  const open = sent
    .filter((q) => q.status === "sent" && daysBetween(sentDay(q), today) < NO_ANSWER_DAYS)
    .map((q): QuoteChance => {
      const age = Math.max(0, daysBetween(sentDay(q), today));
      if (!enough || winRate == null) {
        return {
          number: q.number,
          name: q.contact_name,
          total: num(q.total),
          daysSinceSent: age,
          chance: null,
          reason: `only ${decided.length} answered quotes so far; needs ${MIN_HISTORY}`,
        };
      }
      // Still unanswered at this age: how likely is a yes, given how long your
      // wins usually take and how long your losses (refusals and silences) do?
      // Bayes on smoothed shares, so an age no win has ever reached counts
      // against the quote instead of falling back to the overall rate.
      const wins = decided.filter((d) => d.won && d.days != null);
      const losses = decided.filter((d) => !d.won && d.days != null);
      const winsLater = wins.filter((d) => d.days! >= age).length;
      const lossesLater = losses.filter((d) => d.days! >= age).length;
      // Timing only counts when enough wins have a known answer date.
      const timed = wins.length >= 2 && losses.length >= 1;
      let p = winRate;
      if (timed && age > 0) {
        const pWinLate = (winsLater + 0.5) / (wins.length + 1);
        const pLossLate = (lossesLater + 0.5) / (losses.length + 1);
        p = (winRate * pWinLate) / (winRate * pWinLate + (1 - winRate) * pLossLate);
      }
      const band = num(q.total) > middle ? above : atOrBelow;
      const k = 4; // the band's rate is pulled towards the overall rate, worth four quotes
      if (band.length >= 4 && winRate > 0 && winRate < 1) {
        const bandRate = (rateOf(band) * band.length + k * winRate) / (band.length + k);
        // Shift the odds by how much better or worse this price band does.
        const odds = (p / (1 - p)) * (bandRate / (1 - bandRate) / (winRate / (1 - winRate)));
        p = odds / (1 + odds);
      }
      // Silence past the point every win has come back by usually means no,
      // even when past refusals came back quickly too.
      if (timed && age > 0 && winsLater === 0) p = Math.min(p, 0.15);
      p = Math.min(0.95, Math.max(0.03, p));
      const parts = [
        age === 0 ? "sent today" : `sent ${age} days ago, no reply yet`,
        !timed
          ? `you win ${Math.round(winRate * 100)}% of quotes; too few answer dates recorded to judge timing`
          : age === 0
            ? `you win ${Math.round(winRate * 100)}% of quotes`
            : winsLater === 0
              ? `none of your ${wins.length} wins with a known date took ${age} days or more`
              : `${winsLater} of your ${wins.length} wins with a known date came after ${age} days or more`,
      ];
      if (band.length >= 4) {
        parts.push(
          `${num(q.total) > middle ? "above" : "at or below"} your usual quote of £${round2(middle).toFixed(0)}, where you win ${Math.round(rateOf(band) * 100)}%`,
        );
      }
      return {
        number: q.number,
        name: q.contact_name,
        total: num(q.total),
        daysSinceSent: age,
        chance: Math.round(p * 100),
        reason: parts.join("; "),
      };
    })
    .sort((a, b) => (b.chance ?? -1) - (a.chance ?? -1));

  return {
    decided: decided.length,
    won: won.length,
    declined: decided.filter((d) => !d.won && !d.silent).length,
    noReply: decided.filter((d) => d.silent).length,
    winRate: winRate == null ? null : Math.round(winRate * 100),
    usualDaysToYes: (() => {
      const known = won.filter((d) => d.days != null).map((d) => d.days!);
      return known.length ? Math.round(median(known)) : null;
    })(),
    enoughHistory: enough,
    open,
  };
}

// ---------------------------------------------------------------------------
// Rebooking: lapsed clients, occasional ones who could go regular, and
// services a client hasn't had that the business often does
// ---------------------------------------------------------------------------

/**
 * The services the business does most, from visit descriptions: each as the
 * word the owner usually writes ("hedge", "mowing"), with its stem for matching.
 */
export function commonServices(visits: VisitRow[], top = 8): { stem: string; word: string }[] {
  const counts = new Map<string, number>();
  const words = new Map<string, Map<string, number>>();
  for (const v of visits) {
    if (v.missed) continue;
    const seen = new Set<string>();
    for (const raw of (v.description ?? "").toLowerCase().split(/[^a-z]+/)) {
      if (!raw || STOP.has(raw)) continue;
      const s = stem(raw);
      if (s.length < 3 || seen.has(s)) continue;
      seen.add(s);
      counts.set(s, (counts.get(s) ?? 0) + 1);
      const forms = words.get(s) ?? new Map<string, number>();
      forms.set(raw, (forms.get(raw) ?? 0) + 1);
      words.set(s, forms);
    }
  }
  return [...counts.entries()]
    .filter(([, n]) => n >= 3)
    .sort((a, b) => b[1] - a[1])
    .slice(0, top)
    .map(([s]) => ({
      stem: s,
      word: [...words.get(s)!.entries()].sort((a, b) => b[1] - a[1])[0][0],
    }));
}

export type Rebooking = {
  client: string;
  lastVisit: string;
  monthsSince: number;
  visitsLastYear: number;
  spentLastYear: number;
  hadServices: string[];
  notHad: string[];
  why: "lapsed" | "occasional";
};

/**
 * - lapsed: had visits before, none in the last 4 months, nothing booked
 * - occasional: 1-3 visits in the last year and nothing booked ahead, so a
 *   regular slot is worth offering
 * Clients with a future booking are left out. Biggest past spend first.
 */
export function rebookingOpportunities(input: {
  today: string;
  clients: ClientRow[];
  visits: VisitRow[];
  bookedClientIds: Set<string>;
}): { lapsed: Rebooking[]; occasional: Rebooking[]; services: string[] } {
  const services = commonServices(input.visits);
  const yearAgo = addDays(input.today, -365);
  const lapsedBefore = addDays(input.today, -122);
  const lapsed: Rebooking[] = [];
  const occasional: Rebooking[] = [];
  for (const client of input.clients) {
    if (!client.active || input.bookedClientIds.has(client.id)) continue;
    const mine = input.visits
      .filter((v) => v.client_id === client.id && counts(v))
      .sort((a, b) => b.visit_date.localeCompare(a.visit_date));
    if (!mine.length) continue;
    const last = mine[0].visit_date;
    const lastYear = mine.filter((v) => v.visit_date >= yearAgo);
    const had = new Set(mine.flatMap((v) => keywords(v.description ?? "")));
    const row = {
      client: client.name,
      lastVisit: last,
      monthsSince: Math.floor(daysBetween(last, input.today) / 30.4),
      visitsLastYear: lastYear.length,
      spentLastYear: round2(lastYear.reduce((s, v) => s + num(v.amount), 0)),
      hadServices: services.filter((s) => had.has(s.stem)).map((s) => s.word),
      notHad: services.filter((s) => !had.has(s.stem)).map((s) => s.word),
    };
    if (last < lapsedBefore) lapsed.push({ ...row, why: "lapsed" });
    else if (lastYear.length >= 1 && lastYear.length <= 3)
      occasional.push({ ...row, why: "occasional" });
  }
  const bySpend = (a: Rebooking, b: Rebooking) =>
    b.spentLastYear - a.spentLastYear || a.lastVisit.localeCompare(b.lastVisit);
  return {
    lapsed: lapsed.sort(bySpend),
    occasional: occasional.sort(bySpend),
    services: services.map((s) => s.word),
  };
}
