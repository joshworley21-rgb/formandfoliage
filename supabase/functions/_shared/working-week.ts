// The owner's working week (settings.working_days, settings.day_start) and a
// client's preferred start (clients.preferred_start), read the same way by
// every function. Missing columns or odd values fall back to Monday to
// Saturday from 09:00, so nothing breaks before the migration has run.

export type WorkingWeek = { days: Set<number>; start: string };

const DAY_NAMES = ["Mon", "Tue", "Wed", "Thu", "Fri", "Sat", "Sun"];
export const DEFAULT_WEEK: WorkingWeek = { days: new Set([1, 2, 3, 4, 5, 6]), start: "09:00" };

/** "1,2,3,4,5" -> {1..5}. ISO weekdays: 1 = Monday ... 7 = Sunday. */
export function parseWorkingDays(raw: unknown): Set<number> {
  const days = new Set(
    String(raw ?? "")
      .split(",")
      .map((d) => Number(d.trim()))
      .filter((d) => Number.isInteger(d) && d >= 1 && d <= 7),
  );
  return days.size ? days : new Set(DEFAULT_WEEK.days);
}

/** "8:30" -> "08:30"; anything else -> null. */
export function cleanTime(raw: unknown): string | null {
  const m = /^\s*(\d{1,2})[:.](\d{2})\s*$/.exec(String(raw ?? ""));
  if (!m) return null;
  const h = Number(m[1]);
  const min = Number(m[2]);
  if (h > 23 || min > 59) return null;
  return `${String(h).padStart(2, "0")}:${m[2]}`;
}

export function weekFrom(settings: Record<string, unknown> | null | undefined): WorkingWeek {
  return {
    days: parseWorkingDays(settings?.working_days),
    start: cleanTime(settings?.day_start) ?? DEFAULT_WEEK.start,
  };
}

/** ISO weekday of a "YYYY-MM-DD" date. */
export function isoWeekday(day: string): number {
  const d = new Date(`${day.slice(0, 10)}T12:00:00Z`).getUTCDay();
  return d === 0 ? 7 : d;
}

export function isWorkingDay(day: string, week: WorkingWeek): boolean {
  return week.days.has(isoWeekday(day));
}

/** "Mon–Fri", "Mon–Sat", "Mon, Wed, Fri". */
export function describeDays(days: Set<number>): string {
  const sorted = [...days].sort((a, b) => a - b);
  if (!sorted.length) return "no days";
  const runs: string[] = [];
  let start = sorted[0];
  let prev = sorted[0];
  for (const d of [...sorted.slice(1), 99]) {
    if (d === prev + 1) {
      prev = d;
      continue;
    }
    runs.push(
      start === prev
        ? DAY_NAMES[start - 1]
        : prev === start + 1
          ? `${DAY_NAMES[start - 1]}, ${DAY_NAMES[prev - 1]}`
          : `${DAY_NAMES[start - 1]}–${DAY_NAMES[prev - 1]}`,
    );
    start = d;
    prev = d;
  }
  return runs.join(", ");
}

/** The line the team reads, e.g. "Works Mon–Fri, starting 08:00. Prefers: Hazel 13:00." */
export function workingWeekLine(
  week: WorkingWeek,
  clients: { name: string; preferred_start?: string | null }[] = [],
): string {
  const prefs = clients
    .map((c) => ({ name: c.name, at: cleanTime(c.preferred_start) }))
    .filter((c): c is { name: string; at: string } => !!c.at)
    .slice(0, 20)
    .map((c) => `${c.name} ${c.at}`);
  return (
    `Works ${describeDays(week.days)}, first job from ${week.start}; never suggest or book other days without asking.` +
    (prefs.length ? ` Clients' preferred start times: ${prefs.join(", ")}.` : "")
  );
}
