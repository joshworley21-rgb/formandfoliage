// Turning visits into the lines a customer reads on an invoice.
//
// Pulled out of create-invoice because it is arithmetic that appears on a
// document someone is asked to pay, where being wrong is both visible and
// expensive to be wrong about twice.
//
// The rule that matters: a visit's amount is labour PLUS materials, but a line
// prints as quantity x unit price = amount. Putting the whole visit on one
// line therefore printed "3 x £30.00 = £95.00" whenever anything was bought —
// sums that do not work, next to a figure being claimed. Materials get their
// own line instead, so both multiply out and the materials line can say what
// was actually bought.

export type VisitForInvoice = {
  id: string;
  visit_date: string;
  hours: number;
  description: string | null;
  materials_cost: number;
  materials_note: string | null;
  amount: number;
};

export type InvoiceLine = {
  visit_id: string | null;
  /** The day the line is for, and on a grouped line the earliest day it
   *  covers. Kept even when it is not printed, because it is what the lines
   *  are ordered by. */
  item_date: string | null;
  description: string;
  quantity: number;
  unit_price: number;
  amount: number;
  /** True when this line stands for several visits and lists their dates in
   *  its own description. The invoice leaves the date column off these, so the
   *  first date is not printed twice. */
  grouped: boolean;
};

const round2 = (n: number) => Math.round(n * 100) / 100;

/**
 * Notes older versions of the phone app saved as a visit's description to say
 * how it was logged. They are not the work, so a customer never sees them.
 */
const LOGGING_NOTES = new Set(["completed by voice", "filled in by voice", "logged by voice"]);

/** The visit's description as work to print, or "" for none or a logging note. */
export function workDescription(description: string | null): string {
  const text = description?.trim() ?? "";
  return LOGGING_NOTES.has(text.toLowerCase()) ? "" : text;
}

/**
 * The lines one visit becomes: labour, and materials when there were any.
 *
 * `fixedPrice` clients are billed a price for the day rather than by the hour,
 * so their labour line is one unit at whatever is left after materials.
 */
export function linesForVisit(
  visit: VisitForInvoice,
  opts: { fixedPrice: boolean; hourlyRate: number },
): InvoiceLine[] {
  const materials = Math.max(0, Number(visit.materials_cost) || 0);
  const labour = round2(Number(visit.amount) - materials);

  // What a visit is worth is decided when it is logged and stored on the visit.
  // The hourly rate lives on the client and can be put up next spring. Print
  // the two together and the line stops multiplying out — the same fault the
  // materials split was fixing, arriving through a different door, and one
  // rebuilding an old draft after a price rise would walk straight into.
  //
  // So the rate is only shown when it genuinely accounts for the figure. When
  // it does not — the rate has moved, the visit was priced by the day, the
  // total was overridden on completion — the line is one unit at what it came
  // to. Less detail, and true.
  const hours = Number(visit.hours) || 0;
  const rate = Number(opts.hourlyRate) || 0;
  const rateExplainsIt =
    !opts.fixedPrice && hours > 0 && Math.abs(round2(hours * rate) - labour) < 0.005;

  const lines: InvoiceLine[] = [
    {
      visit_id: visit.id,
      item_date: visit.visit_date,
      description:
        workDescription(visit.description) ||
        (opts.fixedPrice ? "Garden maintenance visit" : "Garden maintenance"),
      quantity: rateExplainsIt ? hours : 1,
      unit_price: rateExplainsIt ? rate : labour,
      amount: labour,
      grouped: false,
    },
  ];

  if (materials > 0) {
    const note = visit.materials_note?.trim();
    lines.push({
      visit_id: visit.id,
      item_date: visit.visit_date,
      // Named on the invoice, so "materials £18" is never a figure the
      // customer has to ring up and ask about.
      description: note ? `Materials — ${note}` : "Materials",
      quantity: 1,
      unit_price: materials,
      amount: materials,
      grouped: false,
    });
  }

  return lines;
}

/**
 * What an invoice adds up to, given every line on it.
 *
 * Shared so that rebuilding a draft cannot drift from how it was first
 * costed — two implementations of the same sum is how a total starts
 * disagreeing with the lines above it.
 */
export function invoiceTotals(
  amounts: number[],
  vatRate: number,
): { subtotal: number; vatAmount: number; total: number } {
  const subtotal = round2(amounts.reduce((sum, n) => sum + (Number(n) || 0), 0));
  const vatAmount = round2(subtotal * ((Number(vatRate) || 0) / 100));
  return { subtotal, vatAmount, total: round2(subtotal + vatAmount) };
}

const MONTHS = ["Jan", "Feb", "Mar", "Apr", "May", "Jun", "Jul", "Aug", "Sep", "Oct", "Nov", "Dec"];

/** "5 Aug" from a yyyy-MM-dd. No date library: this runs on the edge. */
function dayMonth(iso: string): string {
  const [, month, day] = iso.split("-");
  return `${Number(day)} ${MONTHS[Number(month) - 1] ?? ""}`.trim();
}

/**
 * Which days a grouped line covers, in the fewest words that still answer
 * "did he actually come?".
 *
 * Listed while a list is readable, and a range once it is not. Someone
 * checking a month of visits wants the dates; someone looking at a year of
 * them wants to know it is a year.
 */
export function datesLabel(dates: string[], maxListed = 6): string {
  const sorted = [...dates].filter(Boolean).sort();
  if (sorted.length === 0) return "";
  if (sorted.length > maxListed) {
    return `${dayMonth(sorted[0]!)} to ${dayMonth(sorted[sorted.length - 1]!)}`;
  }
  // All within one month reads better as "5, 12, 19 Aug" than the month thrice.
  const months = new Set(sorted.map((d) => d.slice(0, 7)));
  if (months.size === 1) {
    const [, month] = sorted[0]!.split("-");
    const days = sorted.map((d) => Number(d.split("-")[2]));
    return `${days.join(", ")} ${MONTHS[Number(month) - 1] ?? ""}`.trim();
  }
  return sorted.map(dayMonth).join(", ");
}

/** A materials line, as [linesForVisit] names them. */
export function isMaterials(line: InvoiceLine): boolean {
  return /^materials\b/i.test(line.description);
}

const fmtHours = (h: number) => {
  const n = round2(h);
  return `${Number.isInteger(n) ? n : n.toString()} ${n === 1 ? "hr" : "hrs"}`;
};

/**
 * Collapses repeat visits into one line, and puts the work before the
 * materials, which is how anybody would write a month out by hand:
 *
 *   Garden maintenance — 4 visits, 11 hrs: 5, 12, 19, 26 Nov   11 x £30 = £330
 *   Materials — compost: 5, 12 Nov                               2 x £12 = £24
 *
 * Two lines merge when they read the same and are charged at the same unit
 * price. Their quantities add, so a fortnightly round of different lengths
 * at the hourly rate becomes one line of hours that still multiplies out,
 * and day-rate visits become "4 x £270". Same money is not enough on its own
 * — a full day and a normal visit that happen to come to the same total are
 * different work, and so are two visits described differently. Anything that
 * does not match is left exactly as it was, which keeps the odd one out visible.
 *
 * The grouped line keeps one of its visits' ids. It has to keep a real one: a
 * null visit_id is how a typed retainer line is told apart from a computed
 * one, and a grouped line that looked typed would survive a rebuild while its
 * replacements were inserted alongside it.
 */
export function groupLines(lines: InvoiceLine[]): InvoiceLine[] {
  const groups = new Map<string, InvoiceLine[]>();
  for (const line of lines) {
    const key = `${line.description}|${line.unit_price}`;
    const existing = groups.get(key);
    if (existing) existing.push(line);
    else groups.set(key, [line]);
  }

  const merged = [...groups.values()].map((group) => {
    const first = group[0]!;
    if (group.length === 1) return first;
    // Sorted, because item_date below takes the first of these and "first"
    // has to mean earliest rather than whichever visit was loaded first.
    const dates = group
      .map((l) => l.item_date)
      .filter((d): d is string => Boolean(d))
      .sort();
    const label = datesLabel(dates);
    const quantity = round2(group.reduce((sum, l) => sum + l.quantity, 0));
    const amount = round2(group.reduce((sum, l) => sum + l.amount, 0));
    // The quantity column says how many; the words say what of. Visits
    // charged by the hour add up hours, so say both.
    const what = isMaterials(first)
      ? ""
      : quantity === group.length
        ? ` — ${group.length} visits`
        : ` — ${group.length} visits, ${fmtHours(quantity)}`;
    const description = isMaterials(first)
      ? `${first.description}${label ? `: ${label}` : ""}`
      : `${first.description}${what}${label ? `: ${label}` : ""}`;
    return {
      visit_id: first.visit_id,
      // The earliest of the days it covers, rather than nothing: item_date is
      // what an invoice's lines are ordered by, and Postgres sorts nulls last.
      // It is not printed: the description already names every date.
      item_date: dates[0] ?? first.item_date,
      description,
      quantity,
      unit_price: first.unit_price,
      amount,
      grouped: true,
    };
  });

  // Work first and materials after, each in date order, so the invoice reads
  // down the month and the materials are together where they can be checked.
  const sortKeys = [...groups.values()].map(
    (group) => group.map((l) => l.item_date ?? "").sort()[0] ?? "",
  );
  return merged
    .map((line, i) => ({ line, at: `${isMaterials(line) ? 1 : 0}|${sortKeys[i] ?? ""}` }))
    .sort((a, b) => a.at.localeCompare(b.at))
    .map((entry) => entry.line);
}

export type RawTypedLine = {
  description?: string;
  quantity?: number;
  unitPrice?: number;
  date?: string | null;
};

export type TypedLine = {
  description: string;
  quantity: number;
  unitPrice: number;
  date: string | null;
};

/** Typed lines as given, checked: a name, a quantity above nothing, a real price. */
export function typedLines(raw: RawTypedLine[] | undefined | null): TypedLine[] {
  if (!Array.isArray(raw)) return [];
  return raw.map((line, i) => {
    const description = String(line?.description ?? "").trim();
    const quantity = Number(line?.quantity ?? 1);
    const unitPrice = Number(line?.unitPrice ?? 0);
    const date = line?.date?.trim() ? line.date.trim() : null;
    if (!description) throw new Error(`Line ${i + 1} needs a description`);
    if (!Number.isFinite(quantity) || quantity <= 0)
      throw new Error(`Line ${i + 1} needs a quantity`);
    if (!Number.isFinite(unitPrice)) throw new Error(`Line ${i + 1} needs a price`);
    if (date && !/^\d{4}-\d{2}-\d{2}$/.test(date))
      throw new Error(`Line ${i + 1} has an invalid date`);
    return { description, quantity: round2(quantity), unitPrice: round2(unitPrice), date };
  });
}

type VisitRow = {
  id: string;
  visit_date: string;
  hours: number;
  description: string | null;
  materials_cost: number;
  materials_note: string | null;
  amount: number;
  billed: boolean;
  missed: boolean;
};
