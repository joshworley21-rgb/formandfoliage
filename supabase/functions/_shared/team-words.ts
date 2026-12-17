// Words for the team's own updates, built from worked-out figures so every
// number in them is exact. Pure, so it is tested.

export function plural(n: number, one: string, many = `${one}s`): string {
  return `${n} ${n === 1 ? one : many}`;
}

export type BriefingParts = {
  enquiries: { name: string; area: string | null; fits: string | null }[];
  todayJobs: number;
  firstJobAt: string | null;
  weather: string | null;
  rainMoves: string | null;
  overdue: { total: string; count: number } | null;
  unbilled: { total: string; count: number } | null;
  quietQuotes: number;
  emailsToAnswer: number;
};

/** Ivy's morning message: only what there is, most useful first. */
export function morningBriefing(p: BriefingParts): string {
  const lines: string[] = ["Morning."];
  if (p.enquiries.length) {
    const named = p.enquiries
      .slice(0, 3)
      .map(
        (e) => `${e.name}${e.area ? ` (${e.area})` : ""}${e.fits ? `, would fit ${e.fits}` : ""}`,
      );
    lines.push(
      `${plural(p.enquiries.length, "new enquiry", "new enquiries")}: ${named.join("; ")}${p.enquiries.length > 3 ? " and more" : ""}.`,
    );
  }
  if (p.emailsToAnswer) lines.push(`${plural(p.emailsToAnswer, "email")} waiting for a reply.`);
  if (p.todayJobs) {
    lines.push(
      `Today: ${plural(p.todayJobs, "job")}${p.firstJobAt ? `, first at ${p.firstJobAt}` : ""}${p.weather ? `. ${p.weather}` : ""}.`,
    );
    if (p.rainMoves) lines.push(p.rainMoves);
  } else {
    lines.push(`Nothing booked today${p.weather ? `. ${p.weather}` : ""}.`);
  }
  if (p.overdue && p.overdue.count) {
    lines.push(`${p.overdue.total} overdue on ${plural(p.overdue.count, "invoice")}.`);
  }
  if (p.unbilled && p.unbilled.count) {
    lines.push(`${p.unbilled.total} of finished work still to invoice.`);
  }
  if (p.quietQuotes) {
    lines.push(
      `${plural(p.quietQuotes, "quote has", "quotes have")} gone quiet; Rowan has nudges ready.`,
    );
  }
  if (lines.length === 1) lines.push("Nothing needs you this morning.");
  return lines.join(" ");
}

export type MonthReport = {
  month: string; // "November 2026"
  workDone: string;
  paidIn: string;
  materials: string;
  runningCosts: string;
  /** "£2,550.00 profit" or "a loss of £165.00" */
  profit: string;
  hours: number;
  workChange: number | null; // percent against the month before
  outstanding: string;
  unbilled: string;
  belowTarget: string[];
};

/** Basil's summary of the month just gone. */
export function monthlySummary(r: MonthReport): string {
  const change =
    r.workChange == null
      ? ""
      : r.workChange === 0
        ? ", the same as the month before"
        : `, ${Math.abs(r.workChange)}% ${r.workChange > 0 ? "up on" : "down on"} the month before`;
  const parts = [
    `${r.month}: ${r.workDone} of work done over ${r.hours} hours${change}.`,
    `${r.paidIn} came in. Materials ${r.materials}, running costs ${r.runningCosts}, leaving ${r.profit}.`,
    `Still owed: ${r.outstanding}; still to invoice: ${r.unbilled}.`,
  ];
  if (r.belowTarget.length) {
    parts.push(`Earning below your usual rate: ${r.belowTarget.slice(0, 3).join(", ")}.`);
  }
  return parts.join(" ");
}

/** "2026-11" -> "November 2026" */
export function monthName(month: string): string {
  const [y, m] = month.split("-").map(Number);
  return `${new Date(Date.UTC(y, m - 1, 1)).toLocaleString("en-GB", { month: "long", timeZone: "UTC" })} ${y}`;
}
