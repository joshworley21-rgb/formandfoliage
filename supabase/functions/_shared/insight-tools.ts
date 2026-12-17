// The team's figures: load the owner's rows (through their own RLS) and run
// the sums in insights.ts. Each function is one chat tool; what it returns is
// what the helper quotes, already worked out.

import { isWorkingDay, weekFrom } from "./working-week.ts";
import { type BriefingParts, type MonthReport, monthName, plural } from "./team-words.ts";
import { quotesToChase } from "./secretary.ts";
import { adminClient, type SupabaseClient } from "./supabase.ts";
import {
  centreOf,
  districtOf,
  driveMinutes,
  forecast,
  isWet,
  locate,
  type Point,
  postcodeIn,
  rainSensitive,
  routeMinutes,
  shorterOrder,
} from "./geo.ts";
import {
  cashFlow,
  clientReturns,
  monthFigures,
  previousMonth,
  dayPlan,
  moneySummary,
  paymentDiscrepancies,
  priceCheck,
  quoteChances,
  type Rebooking,
  rebookingOpportunities,
  type BankRow,
  type ClientRow,
  type CostRow,
  type InvoiceRow,
  type JobRow,
  type QuoteRow,
  type ReceiptRow,
  type VisitRow,
} from "./insights.ts";

const PAGE = 1000;
const MAX_ROWS = 10_000;
const ZONE = "Europe/London";

/** Rows, and whether the read stopped at MAX_ROWS with more left unread. */
type Rows<T> = T[] & { capped?: boolean };

/** Every row of a query, a page at a time: PostgREST returns 1,000 at most. */
async function all<T>(
  page: (
    from: number,
    to: number,
  ) => PromiseLike<{ data: unknown[] | null; error: { message: string } | null }>,
): Promise<Rows<T>> {
  const rows: Rows<T> = [];
  for (let from = 0; ; from += PAGE) {
    if (from >= MAX_ROWS) {
      // Never silently partial: the caller says the figures are incomplete.
      rows.capped = true;
      break;
    }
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
  `${n < 0 ? "-" : ""}£${Math.abs(n).toLocaleString("en-GB", { minimumFractionDigits: 2, maximumFractionDigits: 2 })}`;

function loadClients(supabase: SupabaseClient): Promise<Rows<ClientRow>> {
  return all<ClientRow>((a, b) =>
    supabase
      .from("clients")
      .select("id, name, billing_mode, hourly_rate, fixed_price, active")
      .order("id")
      .range(a, b),
  );
}

function loadVisits(supabase: SupabaseClient, since: string): Promise<Rows<VisitRow>> {
  return all<VisitRow>((a, b) =>
    supabase
      .from("visits")
      .select("client_id, visit_date, hours, amount, materials_cost, billed, missed, description")
      .gte("visit_date", since)
      .order("visit_date", { ascending: false })
      .range(a, b),
  );
}

function loadInvoices(supabase: SupabaseClient, since: string): Promise<Rows<InvoiceRow>> {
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

function loadCosts(supabase: SupabaseClient): Promise<Rows<CostRow>> {
  return all<CostRow>((a, b) =>
    supabase
      .from("running_costs")
      .select("name, amount, frequency, spent_on")
      .order("name")
      .range(a, b),
  );
}

/**
 * The owner's labour rate: 0 when they haven't set one (a deliberate £0),
 * null when settings couldn't be read, so profit is not shown as if it were 0.
 */
async function loadLabourRate(supabase: SupabaseClient): Promise<number | null> {
  const { data, error } = await supabase.from("settings").select("labour_rate").maybeSingle();
  if (error) return null;
  return Number(data?.labour_rate ?? 0) || 0;
}

/** Payments recorded against invoices, each with its own date. Null when unreadable. */
function loadReceipts(supabase: SupabaseClient, since: string): Promise<Rows<ReceiptRow> | null> {
  return all<ReceiptRow>((a, b) =>
    supabase
      .from("invoice_receipts")
      .select("invoice_id, amount, created_at")
      .gte("created_at", `${since}T00:00:00Z`)
      .order("created_at")
      .range(a, b),
  ).catch(() => null);
}

/** What couldn't be read, or was cut short, in words the owner understands. */
function problems(sources: Record<string, unknown[] | null | undefined>): string[] {
  const out: string[] = [];
  for (const [name, rows] of Object.entries(sources)) {
    if (rows == null) out.push(`${name} couldn't be read`);
    else if ((rows as Rows<unknown>).capped)
      out.push(`${name}: only the first ${MAX_ROWS} were read`);
  }
  return out;
}

/** Basil: what is owed, unbilled, this month and last, the next four weeks, and payments that don't add up. */
export async function businessNumbers(supabase: SupabaseClient, today: string) {
  const [clients, visits, invoices, costs, labourRate, receipts, jobs, bank] = await Promise.all([
    loadClients(supabase),
    loadVisits(supabase, shiftDays(today, -400)),
    loadInvoices(supabase, shiftDays(today, -400)),
    loadCosts(supabase),
    loadLabourRate(supabase),
    loadReceipts(supabase, shiftDays(today, -100)),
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
    ).catch(() => null),
  ]);
  const money = moneySummary({
    today,
    visits,
    invoices,
    costs,
    clients,
    labourRate: labourRate ?? 0,
    receipts: receipts ?? [],
  });
  const flow = cashFlow({ today, days: 28, visits, invoices, costs, clients, jobs });
  // Missing inputs are said, and the totals that depend on them withheld,
  // rather than shown as if complete.
  const missing = problems({
    clients,
    visits,
    invoices,
    "running costs": costs,
    "payments received": receipts,
    "booked jobs": jobs,
  });
  if (labourRate == null) missing.push("your labour rate couldn't be read");
  const profitKnown = labourRate != null && !costs.capped && !visits.capped;
  const month = (m: typeof money.thisMonth) => ({
    month: m.month,
    workDone: gbp(m.workDone),
    materials: gbp(m.materials),
    runningCosts: gbp(m.runningCosts),
    ...(labourRate ? { labour: gbp(m.labour) } : {}),
    profit: profitKnown ? gbp(m.profit) : "not available: an input is missing (see missingData)",
    paidIn: receipts ? gbp(m.paidIn) : "not available: payments couldn't be read",
    hours: m.hours,
  });
  return {
    note: "All figures are worked out from the records; quote them as they are and do not add them up again.",
    ...(missing.length
      ? {
          missingData: missing,
          missingNote:
            "Tell the owner what couldn't be read before giving figures; never present totals marked not available.",
        }
      : {}),
    outstanding: `${gbp(money.outstanding)} on ${money.outstandingCount} invoice(s)`,
    overdue: `${gbp(money.overdue)} on ${money.overdueCount} invoice(s)`,
    overdueInvoices: money.overdueInvoices
      .slice(0, 8)
      .map((i) => `${i.number} ${i.client} ${gbp(i.balance)}, ${i.daysOverdue} days overdue`),
    unbilledWork: `${gbp(money.unbilled)} from ${money.unbilledVisits} visit(s) not yet invoiced`,
    // The month so far: running costs are the whole month's, so early on it
    // looks like a loss. Say "so far" when quoting it.
    thisMonthSoFar: month(money.thisMonth),
    lastMonth: month(money.lastMonth),
    profitNote:
      labourRate == null
        ? "Profit isn't shown: your labour rate couldn't be read."
        : labourRate > 0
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
    paymentsToCheck:
      bank == null
        ? "The bank feed couldn't be read, so payments weren't checked against it."
        : !bank.length
          ? "No bank transactions in the last 120 days (is the bank feed connected?), so only invoice records were checked."
          : paymentDiscrepancies({ today, invoices, bank, clients }).map(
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
    matchedOn: check.broadened
      ? `any job mentioning ${check.matchedOn.join(" and ")} (not enough mentioning all of "${job}")`
      : check.matchedOn.join(" and "),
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
    .filter(
      (j) => londonDay(j.starts_at) === day && j.status !== "cancelled" && j.status !== "on_hold",
    )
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

// ---------------------------------------------------------------------------
// Rowan: who to rebook, and what else to offer them
// ---------------------------------------------------------------------------

export async function rebooking(supabase: SupabaseClient, today: string) {
  const [clients, visits, booked] = await Promise.all([
    loadClients(supabase),
    loadVisits(supabase, shiftDays(today, -730)),
    all<{ client_id: string }>((a, b) =>
      supabase
        .from("scheduled_jobs")
        .select("client_id")
        .eq("status", "scheduled")
        .gte("starts_at", `${today}T00:00:00Z`)
        .range(a, b),
    ),
  ]);
  const result = rebookingOpportunities({
    today,
    clients,
    visits,
    bookedClientIds: new Set(booked.map((j) => j.client_id)),
  });
  const line = (r: Rebooking) =>
    `${r.client}: last visit ${r.lastVisit} (${r.monthsSince} months ago), ` +
    `${r.visitsLastYear} visit(s) and ${gbp(r.spentLastYear)} in the last year` +
    (r.hadServices.length ? `; has had ${r.hadServices.join(", ")}` : "") +
    (r.notHad.length ? `; never had ${r.notHad.slice(0, 3).join(", ")}` : "");
  return {
    lapsed: result.lapsed.slice(0, 10).map(line),
    couldGoRegular: result.occasional.slice(0, 10).map(line),
    yourMainServices: result.services,
    note:
      "Lapsed = no visit for 4 months and nothing booked. Could go regular = 1-3 visits in the last year and nothing booked. " +
      "'Never had' lists the business's common services this client hasn't had: suggest only what suits the season and the garden.",
  };
}

// ---------------------------------------------------------------------------
// Sage: the round on a map and in the weather
// ---------------------------------------------------------------------------

type DayJob = {
  time: string;
  client_id: string;
  client: string;
  address: string | null;
  notes: string | null;
};

async function jobsOn(supabase: SupabaseClient, day: string): Promise<DayJob[]> {
  const { data, error } = await supabase
    .from("scheduled_jobs")
    .select("client_id, starts_at, status, notes, clients(name, address)")
    .gte("starts_at", `${shiftDays(day, -1)}T00:00:00Z`)
    .lte("starts_at", `${shiftDays(day, 1)}T23:59:59Z`)
    .order("starts_at", { ascending: true });
  if (error) throw new Error(error.message);
  return (data ?? [])
    .filter(
      (j) => londonDay(j.starts_at) === day && j.status !== "cancelled" && j.status !== "on_hold",
    )
    .map((j) => {
      const raw = j.clients as unknown as
        | { name?: string; address?: string | null }
        | { name?: string; address?: string | null }[]
        | null;
      const c = Array.isArray(raw) ? raw[0] : raw;
      return {
        time: londonClock(j.starts_at),
        client_id: j.client_id,
        client: c?.name ?? "client",
        address: c?.address ?? null,
        notes: j.notes ?? null,
      };
    });
}

/** What the client usually has done, from their last three visits. */
async function usualWork(supabase: SupabaseClient, ids: string[]): Promise<Map<string, string>> {
  if (!ids.length) return new Map();
  const { data } = await supabase
    .from("visits")
    .select("client_id, description, visit_date")
    .in("client_id", ids)
    .order("visit_date", { ascending: false })
    .limit(ids.length * 3);
  const out = new Map<string, string[]>();
  for (const v of data ?? []) {
    const list = out.get(v.client_id) ?? [];
    if (list.length < 3 && v.description) list.push(v.description);
    out.set(v.client_id, list);
  }
  return new Map([...out.entries()].map(([id, list]) => [id, list.join("; ")]));
}

export async function roundPlan(
  supabase: SupabaseClient,
  day: string,
  fetcher: typeof fetch = fetch,
) {
  const jobs = await jobsOn(supabase, day);
  if (!jobs.length) return { day, note: "Nothing booked that day." };
  const postcodes = jobs.map((j) => postcodeIn(j.address));
  const [points, work] = await Promise.all([
    locate(
      postcodes.filter((p): p is string => !!p),
      fetcher,
    ),
    usualWork(supabase, [...new Set(jobs.map((j) => j.client_id))]),
  ]);
  const located = jobs
    .map((job, i) => ({
      job,
      postcode: postcodes[i],
      point: postcodes[i] ? points.get(postcodes[i]!) : undefined,
    }))
    .filter((j): j is { job: DayJob; postcode: string; point: Point } => !!j.point);
  const missing = jobs
    .filter((_, i) => !postcodes[i] || !points.get(postcodes[i]!))
    .map((j) => j.client);

  // Driving: the booked order against a shorter one (first job kept first).
  let driving: Record<string, unknown> | null = null;
  if (located.length >= 2) {
    const stops = located.map((j) => j.point);
    const booked = routeMinutes(stops);
    const order = shorterOrder(stops);
    const better = routeMinutes(order.map((i) => stops[i]));
    driving = {
      bookedOrder: `${located.map((j) => `${j.job.client} (${districtOf(j.postcode)})`).join(" → ")}: about ${booked} min driving`,
      ...(booked - better >= 5
        ? {
            shorterOrder: `${order.map((i) => located[i].job.client).join(" → ")}: about ${better} min`,
            saving: `about ${booked - better} min`,
          }
        : { shorterOrder: "the booked order is already about as short as it gets" }),
      basis:
        "estimated from straight-line distance between postcodes, allowing for winding roads at ~40 km/h; not live traffic",
    };
  }

  // Weather: the day's rain, and drier days this week for work rain spoils.
  const centre = centreOf(located.map((j) => j.point));
  const week = centre ? await forecast(centre, fetcher) : [];
  const today = week.find((d) => d.date === day);
  const sensitive = jobs.filter(
    (j) => rainSensitive(j.notes) || rainSensitive(work.get(j.client_id)),
  );
  const dryDays = week.filter((d) => d.date > day && !isWet(d)).map((d) => d.date);
  let weather: Record<string, unknown> = { note: "No forecast available." };
  if (today) {
    weather = {
      forecast: `${today.rainChance}% chance of rain, ${today.rainMm} mm${today.high == null ? "" : `, high of ${today.high}°C`}`,
      wet: isWet(today),
      rainSensitiveJobs: sensitive.map(
        (j) => `${j.time} ${j.client} (${work.get(j.client_id) || j.notes || "lawn work"})`,
      ),
      ...(isWet(today) && sensitive.length
        ? {
            drierDaysThisWeek: dryDays.slice(0, 4),
            suggestion:
              "Offer to move the rain-sensitive jobs to a drier day; hedges and clearance can usually go ahead.",
          }
        : {}),
    };
  }

  // Areas: which districts the day covers.
  const areas = [...new Set(located.map((j) => districtOf(j.postcode)))];
  return {
    day,
    jobs: jobs.length,
    areas,
    ...(driving ? { driving } : {}),
    weather,
    ...(missing.length ? { noPostcode: missing } : {}),
    note: "Suggest changes; never move a job without the owner saying so. Fixed appointment times may matter more than driving.",
  };
}

/** Ivy and Sage: which days in the next fortnight an address fits the round best. */
export async function fitsRound(
  supabase: SupabaseClient,
  today: string,
  address: string,
  fetcher: typeof fetch = fetch,
) {
  const postcode = postcodeIn(address);
  if (!postcode) return { error: "I need a full postcode to place that on the map." };
  const { data, error } = await supabase
    .from("scheduled_jobs")
    .select("starts_at, status, clients(name, address)")
    .eq("status", "scheduled")
    .gte("starts_at", `${shiftDays(today, 1)}T00:00:00Z`)
    .lte("starts_at", `${shiftDays(today, 15)}T23:59:59Z`)
    .order("starts_at", { ascending: true });
  if (error) throw new Error(error.message);
  const jobs = (data ?? []).map((j) => {
    const raw = j.clients as unknown as
      | { name?: string; address?: string | null }
      | { name?: string; address?: string | null }[]
      | null;
    const c = Array.isArray(raw) ? raw[0] : raw;
    return {
      day: londonDay(j.starts_at),
      client: c?.name ?? "client",
      postcode: postcodeIn(c?.address),
    };
  });
  const points = await locate(
    [postcode, ...jobs.map((j) => j.postcode).filter((p): p is string => !!p)],
    fetcher,
  );
  const here = points.get(postcode);
  if (!here) return { error: `I couldn't find ${postcode} on the map.` };
  const byDay = new Map<string, { minutes: number; near: string; jobs: number }>();
  for (const job of jobs) {
    const point = job.postcode ? points.get(job.postcode) : undefined;
    const entry = byDay.get(job.day) ?? { minutes: Infinity, near: "", jobs: 0 };
    entry.jobs += 1;
    if (point) {
      const minutes = driveMinutes(here, point);
      if (minutes < entry.minutes) {
        entry.minutes = minutes;
        entry.near = job.client;
      }
    }
    byDay.set(job.day, entry);
  }
  // Only days the owner works.
  const { data: settings } = await supabase.from("settings").select("*").maybeSingle();
  const week = weekFrom(settings as Record<string, unknown> | null);
  const best = [...byDay.entries()]
    .filter(([day, e]) => Number.isFinite(e.minutes) && isWorkingDay(day, week))
    .sort((a, b) => a[1].minutes - b[1].minutes)
    .slice(0, 3)
    .map(([day, e]) => `${day}: about ${e.minutes} min from ${e.near} (${e.jobs} job(s) that day)`);
  return {
    postcode,
    area: districtOf(postcode),
    bestDays: best,
    note: best.length
      ? "Estimated drive from the nearest booked job, from postcodes; not live traffic. Check the day has room before offering it."
      : "Nothing booked in the next fortnight with a postcode to compare against.",
  };
}

// ---------------------------------------------------------------------------
// Fern: finished jobs worth a post
// ---------------------------------------------------------------------------

const SEASONS: Record<number, string> = {
  1: "winter pruning, planning the year",
  2: "winter pruning, early lawn prep",
  3: "spring tidy-ups, first cuts, lawn treatments",
  4: "spring planting, regular mowing starts",
  5: "regular mowing, hedges before nesting gets busy, planting",
  6: "summer maintenance, hedges, holiday cover",
  7: "summer maintenance, watering, holiday cover",
  8: "hedges, summer maintenance, holiday cover",
  9: "autumn lawn care (scarifying, aerating, overseeding), hedges",
  10: "leaf clearance, autumn tidy-ups, planting bulbs",
  11: "leaf clearance, winter tidy-ups, garden clearances",
  12: "winter tidy-ups, garden clearances, gift vouchers, booking next year",
};

export async function marketingIdeas(supabase: SupabaseClient, today: string) {
  const { data, error } = await supabase
    .from("job_photos")
    .select("caption, created_at, scheduled_jobs(starts_at, notes, clients(name))")
    .gte("created_at", `${shiftDays(today, -45)}T00:00:00Z`)
    .order("created_at", { ascending: false })
    .limit(200);
  if (error) throw new Error(error.message);
  const jobs = new Map<
    string,
    { date: string; client: string; photos: number; captions: string[]; notes: string }
  >();
  for (const photo of data ?? []) {
    const rawJob = photo.scheduled_jobs as unknown as
      Record<string, unknown> | Record<string, unknown>[] | null;
    const job = Array.isArray(rawJob) ? rawJob[0] : rawJob;
    if (!job) continue;
    const rawClient = job.clients as { name?: string } | { name?: string }[] | null;
    const client = (Array.isArray(rawClient) ? rawClient[0]?.name : rawClient?.name) ?? "a client";
    const date = londonDay(String(job.starts_at));
    const key = `${date}|${client}`;
    const entry = jobs.get(key) ?? {
      date,
      client,
      photos: 0,
      captions: [],
      notes: String(job.notes ?? ""),
    };
    entry.photos += 1;
    if (photo.caption) entry.captions.push(photo.caption);
    jobs.set(key, entry);
  }
  const month = Number(today.slice(5, 7));
  return {
    jobsWithPhotos: [...jobs.values()]
      .sort((a, b) => b.photos - a.photos)
      .slice(0, 8)
      .map(
        (j) =>
          `${j.date}: ${j.photos} photo(s)${j.captions.length ? ` (${j.captions.slice(0, 3).join("; ")})` : ""}${j.notes ? `, notes: ${j.notes.slice(0, 80)}` : ""}`,
      ),
    seasonNow: SEASONS[month],
    note:
      "Jobs with several photos (especially before and after) make the best posts. Never name the client or show their address in a post. " +
      "Seasonal ideas: base campaigns on what's due now and what to book for next season.",
  };
}

// ---------------------------------------------------------------------------
// The team's own updates: Ivy's morning briefing and Basil's month
// ---------------------------------------------------------------------------

/** Everything Ivy's briefing says, worked out. */
export async function briefingParts(
  supabase: SupabaseClient,
  userId: string,
  today: string,
  fetcher: typeof fetch = fetch,
): Promise<BriefingParts> {
  const since = new Date(Date.now() - 86_400_000).toISOString();
  const [enquiries, mail, money, round, quotes] = await Promise.all([
    supabase
      .from("enquiries")
      .select("name, address, created_at")
      .eq("status", "new")
      .gte("created_at", since)
      .order("created_at", { ascending: false })
      .limit(5)
      .then((r) => r.data ?? []),
    adminClient()
      .from("mail_messages")
      .select("id", { count: "exact", head: true })
      .eq("user_id", userId)
      .eq("needs_reply", true)
      .is("replied_at", null)
      .then(
        (r) => r.count ?? 0,
        () => 0,
      ),
    businessNumbersRaw(supabase, today),
    roundPlan(supabase, today, fetcher).catch(() => null),
    quotesToChase(supabase).catch(() => []),
  ]);
  const placed = await Promise.all(
    enquiries.slice(0, 3).map(async (e) => {
      const postcode = postcodeIn(e.address);
      if (!postcode) return { name: e.name, area: null, fits: null };
      const fit = await fitsRound(supabase, today, postcode, fetcher).catch(() => null);
      const best = fit && "bestDays" in fit ? fit.bestDays?.[0] : undefined;
      return { name: e.name, area: districtOf(postcode), fits: best ? dayName(best) : null };
    }),
  );
  const r = round as Record<string, unknown> | null;
  const weather = r?.weather as Record<string, unknown> | undefined;
  const jobs = await jobsOn(supabase, today);
  const sensitive = (weather?.rainSensitiveJobs as string[] | undefined) ?? [];
  const drier = (weather?.drierDaysThisWeek as string[] | undefined) ?? [];
  return {
    enquiries: [
      ...placed,
      ...enquiries.slice(3).map((e) => ({ name: e.name, area: null, fits: null })),
    ],
    todayJobs: jobs.length,
    firstJobAt: jobs[0]?.time ?? null,
    weather: typeof weather?.forecast === "string" ? capitalise(weather.forecast as string) : null,
    rainMoves:
      weather?.wet && sensitive.length && drier.length
        ? `${plural(sensitive.length, "lawn job")} could move to ${weekday(drier[0])}, which looks drier. Sage can sort it.`
        : null,
    overdue: money.overdueCount ? { total: gbp(money.overdue), count: money.overdueCount } : null,
    unbilled: money.unbilledVisits
      ? { total: gbp(money.unbilled), count: money.unbilledVisits }
      : null,
    quietQuotes: (quotes as unknown[]).length,
    emailsToAnswer: mail,
  };
}

async function businessNumbersRaw(supabase: SupabaseClient, today: string) {
  const [clients, visits, invoices, costs, labourRate] = await Promise.all([
    loadClients(supabase),
    loadVisits(supabase, shiftDays(today, -70)),
    loadInvoices(supabase, shiftDays(today, -70)),
    loadCosts(supabase),
    loadLabourRate(supabase),
  ]);
  // Only the owed and unbilled figures are used: neither needs the labour rate.
  return moneySummary({ today, visits, invoices, costs, clients, labourRate: labourRate ?? 0 });
}

const capitalise = (s: string) => s.charAt(0).toUpperCase() + s.slice(1);

function weekday(date: string): string {
  return new Date(`${date}T12:00:00Z`).toLocaleDateString("en-GB", {
    weekday: "long",
    timeZone: "UTC",
  });
}

/** "2026-12-17: about 6 min from Mrs Patel (3 job(s) that day)" -> "Thursday (about 6 min from Mrs Patel)" */
function dayName(best: string): string {
  const m = best.match(/^(\d{4}-\d{2}-\d{2}): (about \d+ min from [^(]+?) \(/);
  return m ? `${weekday(m[1])} (${m[2]})` : best;
}

/** Basil's month just gone, on the 1st (or the first check after it). */
export async function monthReport(
  supabase: SupabaseClient,
  today: string,
): Promise<MonthReport | null> {
  const [clients, visits, invoices, costs, labourRate, receipts] = await Promise.all([
    loadClients(supabase),
    loadVisits(supabase, shiftDays(today, -400)),
    loadInvoices(supabase, shiftDays(today, -400)),
    loadCosts(supabase),
    loadLabourRate(supabase),
    loadReceipts(supabase, shiftDays(today, -100)),
  ]);
  // A summary with a missing input would be wrong in a way nobody would spot:
  // better a day late than wrong. The next check tries again.
  if (labourRate == null || receipts == null || visits.capped || costs.capped) return null;
  const summary = moneySummary({ today, visits, invoices, costs, clients, labourRate, receipts });
  const last = summary.lastMonth;
  if (!last.workDone && !last.paidIn) return null;
  const before = monthFigures(
    previousMonth(last.month),
    visits,
    invoices,
    costs,
    labourRate,
    receipts,
  );
  const returns = clientReturns({ today, visits, clients });
  return {
    month: monthName(last.month),
    workDone: gbp(last.workDone),
    paidIn: gbp(last.paidIn),
    materials: gbp(last.materials),
    runningCosts: gbp(last.runningCosts),
    profit: last.profit >= 0 ? `${gbp(last.profit)} profit` : `a loss of ${gbp(-last.profit)}`,
    hours: last.hours,
    workChange:
      before.workDone > 0
        ? Math.round(((last.workDone - before.workDone) / before.workDone) * 100)
        : null,
    outstanding: gbp(summary.outstanding),
    unbilled: gbp(summary.unbilled),
    belowTarget: returns.clients
      .filter((c) => c.belowTarget)
      .map((c) => `${c.client} (${gbp(c.perHour)}/h)`),
  };
}
