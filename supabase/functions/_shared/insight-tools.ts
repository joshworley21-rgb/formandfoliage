// The team's figures: load the owner's rows (through their own RLS) and run
// the sums in insights.ts. Each function is one chat tool; what it returns is
// what the helper quotes, already worked out.

import type { SupabaseClient } from "./supabase.ts";
import {
  cashFlow,
  clientReturns,
  dayPlan,
  moneySummary,
  paymentDiscrepancies,
  priceCheck,
  quoteChances,
  type BankRow,
  type ClientRow,
  type CostRow,
  type InvoiceRow,
  type JobRow,
  type QuoteRow,
  type VisitRow,
} from "./insights.ts";

const PAGE = 1000;
const MAX_ROWS = 10_000;
const ZONE = "Europe/London";

/** Every row of a query, a page at a time: PostgREST returns 1,000 at most. */
async function all<T>(
  page: (
    from: number,
    to: number,
  ) => PromiseLike<{ data: unknown[] | null; error: { message: string } | null }>,
): Promise<T[]> {
  const rows: T[] = [];
  for (let from = 0; from < MAX_ROWS; from += PAGE) {
    const { data, error } = await page(from, from + PAGE - 1);
    if (error) throw new Error(error.message);
    rows.push(...((data ?? []) as T[]));
    if (!data || data.length < PAGE) break;
  }
  return rows;
}

function shiftDays(date: string, days: number): string {
  const d = new Date(`${date}T12:00:00Z`);
  d.setUTCDate(d.getUTCDate() + days);
  return d.toISOString().slice(0, 10);
}

const londonDay = (iso: string) =>
  new Intl.DateTimeFormat("en-CA", { timeZone: ZONE }).format(new Date(iso));
const londonClock = (iso: string) =>
  new Intl.DateTimeFormat("en-GB", { timeZone: ZONE, hour: "2-digit", minute: "2-digit" }).format(
    new Date(iso),
  );

const gbp = (n: number) =>
  `£${n.toLocaleString("en-GB", { minimumFractionDigits: 2, maximumFractionDigits: 2 })}`;

function loadClients(supabase: SupabaseClient): Promise<ClientRow[]> {
  return all<ClientRow>((a, b) =>
    supabase
      .from("clients")
      .select("id, name, billing_mode, hourly_rate, fixed_price, active")
      .order("id")
      .range(a, b),
  );
}

function loadVisits(supabase: SupabaseClient, since: string): Promise<VisitRow[]> {
  return all<VisitRow>((a, b) =>
    supabase
      .from("visits")
      .select("client_id, visit_date, hours, amount, materials_cost, billed, missed, description")
      .gte("visit_date", since)
      .order("visit_date", { ascending: false })
      .range(a, b),
  );
}

function loadInvoices(supabase: SupabaseClient, since: string): Promise<InvoiceRow[]> {
  // Recent ones, plus every unpaid one however old.
  return all<InvoiceRow>((a, b) =>
    supabase
      .from("invoices")
      .select("id, client_id, number, issue_date, due_date, total, received, status, paid_at")
      .or(`issue_date.gte.${since},status.eq.sent`)
      .order("issue_date", { ascending: false })
      .range(a, b),
  );
}

async function loadCosts(supabase: SupabaseClient): Promise<CostRow[]> {
  const { data, error } = await supabase
    .from("running_costs")
    .select("name, amount, frequency, spent_on");
  if (error) throw new Error(error.message);
  return (data ?? []) as CostRow[];
}

async function loadLabourRate(supabase: SupabaseClient): Promise<number> {
  const { data } = await supabase.from("settings").select("labour_rate").maybeSingle();
  return Number(data?.labour_rate ?? 0) || 0;
}

/** Basil: what is owed, unbilled, this month and last, the next four weeks, and payments that don't add up. */
export async function businessNumbers(supabase: SupabaseClient, today: string) {
  const [clients, visits, invoices, costs, labourRate, jobs, bank] = await Promise.all([
    loadClients(supabase),
    loadVisits(supabase, shiftDays(today, -400)),
    loadInvoices(supabase, shiftDays(today, -400)),
    loadCosts(supabase),
    loadLabourRate(supabase),
    all<JobRow>((a, b) =>
      supabase
        .from("scheduled_jobs")
        .select("client_id, starts_at, duration_minutes, status")
        .gte("starts_at", `${today}T00:00:00Z`)
        .lte("starts_at", `${shiftDays(today, 29)}T23:59:59Z`)
        .range(a, b),
    ),
    all<BankRow>((a, b) =>
      supabase
        .from("bank_transactions")
        .select("posted_at, amount, counterparty, description, invoice_id, ignored")
        .gte("posted_at", `${shiftDays(today, -120)}T00:00:00Z`)
        .range(a, b),
    ).catch(() => [] as BankRow[]),
  ]);
  const money = moneySummary({ today, visits, invoices, costs, clients, labourRate });
  const flow = cashFlow({ today, days: 28, visits, invoices, costs, clients, jobs });
  const month = (m: typeof money.thisMonth) => ({
    month: m.month,
    workDone: gbp(m.workDone),
    materials: gbp(m.materials),
    runningCosts: gbp(m.runningCosts),
    ...(labourRate > 0 ? { labour: gbp(m.labour) } : {}),
    profit: gbp(m.profit),
    paidIn: gbp(m.paidIn),
    hours: m.hours,
  });
  return {
    note: "All figures are worked out from the records; quote them as they are and do not add them up again.",
    outstanding: `${gbp(money.outstanding)} on ${money.outstandingCount} invoice(s)`,
    overdue: `${gbp(money.overdue)} on ${money.overdueCount} invoice(s)`,
    overdueInvoices: money.overdueInvoices
      .slice(0, 8)
      .map((i) => `${i.number} ${i.client} ${gbp(i.balance)}, ${i.daysOverdue} days overdue`),
    unbilledWork: `${gbp(money.unbilled)} from ${money.unbilledVisits} visit(s) not yet invoiced`,
    thisMonth: month(money.thisMonth),
    lastMonth: month(money.lastMonth),
    profitNote:
      labourRate > 0
        ? `Profit is after materials, running costs and your time at ${gbp(labourRate)}/h.`
        : "Profit is after materials and running costs; your own time is not costed (no labour rate set).",
    monthlyRunningCosts: gbp(money.monthlyRunningCosts),
    nextFourWeeks: {
      dueIn: gbp(flow.dueIn),
      overdueMayArrive: gbp(flow.overdue),
      unbilledToInvoice: gbp(flow.unbilled),
      bookedWork: `${gbp(flow.bookedWork)} from ${flow.bookedJobs} booked job(s), before materials`,
      runningCosts: gbp(flow.costs),
      likelyNet: gbp(flow.likelyNet),
      basis: "likelyNet = due in + unbilled + booked work - running costs; overdue money left out",
    },
    paymentsToCheck: paymentDiscrepancies({ today, invoices, bank, clients }).map(
      (d) => `${d.kind}: ${d.detail}`,
    ),
  };
}

/** Basil and Rowan: earnings per hour on site, per client, against the owner's usual rate. */
export async function clientProfitability(
  supabase: SupabaseClient,
  today: string,
  target?: number,
) {
  const [clients, visits] = await Promise.all([
    loadClients(supabase),
    loadVisits(supabase, shiftDays(today, -365)),
  ]);
  const result = clientReturns({ today, visits, clients, target });
  return {
    period: "the last 12 months",
    target: `${gbp(result.target)}/h, ${result.targetBasis}`,
    belowTarget: result.clients
      .filter((c) => c.belowTarget)
      .map((c) => `${c.client}: ${gbp(c.perHour)}/h over ${c.hours}h (${c.billing})`),
    allClients: result.clients.map(
      (c) =>
        `${c.client}: ${gbp(c.perHour)}/h, ${gbp(c.earned)} for ${c.hours}h on ${c.visits} visit(s), ${c.billing}`,
    ),
    note: "Per hour = (work done - materials) / hours on site. Travel time is not recorded, so it is not counted.",
  };
}

/** Rowan: what similar past jobs took and earned, and a price from that. */
export async function priceFromHistory(
  supabase: SupabaseClient,
  today: string,
  job: string,
  proposed?: number,
  target?: number,
) {
  const [clients, visits] = await Promise.all([
    loadClients(supabase),
    loadVisits(supabase, shiftDays(today, -730)),
  ]);
  const rate = target && target > 0 ? target : clientReturns({ today, visits, clients }).target;
  const check = priceCheck({ job, visits, clients, target: rate, proposed, today });
  if (!check.similarVisits) {
    return {
      job,
      similarJobs: 0,
      note: "No logged visits describe a job like this, so there is nothing to price from. Say so, and offer to price it from an estimate of the hours instead.",
    };
  }
  return {
    job,
    similarJobs: check.similarVisits,
    confidence: check.confidence,
    usualHours: check.medianHours,
    usualMaterials: gbp(check.medianMaterials),
    usualCharge: gbp(check.medianCharged),
    earnedPerHour: gbp(check.perHour),
    yourRate: gbp(check.target),
    suggestedPrice: gbp(check.suggested),
    proposedPrice: check.proposed == null ? null : gbp(check.proposed),
    proposedVsSuggested:
      check.difference == null
        ? null
        : check.difference === 0
          ? "the same"
          : `${gbp(Math.abs(check.difference))} ${check.difference > 0 ? "above" : "below"}`,
    examples: check.examples.map(
      (e) =>
        `${e.date} ${e.client}: ${e.hours}h, materials ${gbp(e.materials)}, charged ${gbp(e.charged)}`,
    ),
    basis:
      "suggested = usual hours x your rate + usual materials, to the nearest £5. Usual = the middle value of the similar jobs.",
  };
}

/** Sage: how long the day's jobs usually take, where they would clash, and the gaps. */
export async function jobLengths(supabase: SupabaseClient, day: string) {
  const { data, error } = await supabase
    .from("scheduled_jobs")
    .select("client_id, starts_at, duration_minutes, status, clients(name)")
    .gte("starts_at", `${shiftDays(day, -1)}T00:00:00Z`)
    .lte("starts_at", `${shiftDays(day, 1)}T23:59:59Z`)
    .order("starts_at", { ascending: true });
  if (error) throw new Error(error.message);
  const jobs = (data ?? [])
    .filter((j) => londonDay(j.starts_at) === day && j.status !== "cancelled")
    .map((j) => {
      const c = j.clients as unknown as { name?: string } | { name?: string }[] | null;
      const name = Array.isArray(c) ? c[0]?.name : c?.name;
      return {
        time: londonClock(j.starts_at),
        client_id: j.client_id,
        client: name ?? "client",
        booked: j.duration_minutes,
      };
    });
  if (!jobs.length) return { day, jobs: [], note: "Nothing booked that day." };
  const ids = [...new Set(jobs.map((j) => j.client_id))];
  const visits = await all<VisitRow>((a, b) =>
    supabase
      .from("visits")
      .select("client_id, visit_date, hours, amount, materials_cost, billed, missed")
      .in("client_id", ids)
      .order("visit_date", { ascending: false })
      .range(a, b),
  );
  const plan = dayPlan(jobs, visits);
  return {
    day,
    jobs: plan.jobs.map((j) =>
      j.likely == null
        ? `${j.time} ${j.client}: booked ${j.booked} min, no past visits to go by`
        : `${j.time} ${j.client}: booked ${j.booked} min, usually ${j.likely} min (last ${j.basedOn} visits)${j.over ? `, ${Math.abs(j.over)} min ${j.over > 0 ? "over" : "under"}` : ""}`,
    ),
    bookedTotal: `${plan.bookedMinutes} min`,
    likelyTotal: `${plan.likelyMinutes} min`,
    clashes: plan.clashes,
    gaps: plan.gaps,
    note: "Usual = the middle of the client's last six logged visits. Travel between jobs is not included.",
  };
}

/** Rowan: the chance each open quote is accepted, from the owner's own history. */
export async function quoteOdds(supabase: SupabaseClient, today: string) {
  const quotes = await all<QuoteRow>((a, b) =>
    supabase
      .from("quotes")
      .select(
        "id, number, contact_name, total, status, issue_date, sent_at, decided_at, valid_until",
      )
      .gte("issue_date", shiftDays(today, -730))
      .range(a, b),
  );
  const odds = quoteChances(quotes, today);
  return {
    history: `${odds.won} won of ${odds.decided} answered quotes${odds.winRate == null ? "" : ` (${odds.winRate}%)`}; quotes unanswered after 60 days count as not won`,
    usualDaysToYes: odds.usualDaysToYes,
    enoughHistory: odds.enoughHistory,
    openQuotes: odds.open.map((q) =>
      q.chance == null
        ? `${q.number} ${q.name} ${gbp(q.total)}, sent ${q.daysSinceSent} days ago: no estimate (${q.reason})`
        : `${q.number} ${q.name} ${gbp(q.total)}, sent ${q.daysSinceSent} days ago: about ${q.chance}% (${q.reason})`,
    ),
    note: odds.enoughHistory
      ? "Estimates from the owner's own past quotes. Give them as rough odds, not certainties."
      : "Not enough answered quotes yet for honest odds: say so and give the counts instead of a percentage.",
  };
}
