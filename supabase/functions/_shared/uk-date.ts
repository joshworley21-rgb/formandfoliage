// Calendar dates as they are in the UK. `toISOString().slice(0, 10)` gives the
// UTC date, which between midnight and 1am in summer is still yesterday: an
// invoice raised then was dated the day before.

const UK = new Intl.DateTimeFormat("en-CA", {
  timeZone: "Europe/London",
  year: "numeric",
  month: "2-digit",
  day: "2-digit",
});

/** The UK calendar date of [moment] as yyyy-MM-dd. */
export function ukDate(moment: Date = new Date()): string {
  return UK.format(moment);
}

/** [isoDate] (yyyy-MM-dd) moved by [days] calendar days, as yyyy-MM-dd. */
export function addDays(isoDate: string, days: number): string {
  const [y, m, d] = isoDate.split("-").map(Number);
  return new Date(Date.UTC(y, m - 1, d + days)).toISOString().slice(0, 10);
}
