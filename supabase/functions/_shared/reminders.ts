// General reminders ("charge the batteries", "MOT on the van"): shared by the
// app, its home screen widget and the Telegram assistant. A reminder can have
// no time (just a list item), a time, or a time that repeats.

export const REPEATS = ["none", "daily", "weekdays", "weekly", "monthly"] as const;
export type Repeat = (typeof REPEATS)[number];

export function cleanRepeat(value: unknown): Repeat {
  return REPEATS.includes(value as Repeat) ? (value as Repeat) : "none";
}

/** A timestamp the app or bot sent, or null for "no time". Rejects nonsense. */
export function cleanDue(value: unknown): string | null {
  if (typeof value !== "string" || !value.trim()) return null;
  const at = new Date(value);
  if (Number.isNaN(at.getTime())) return null;
  const year = at.getUTCFullYear();
  return year >= 2000 && year <= 2100 ? at.toISOString() : null;
}

const FORMAT = new Intl.DateTimeFormat("en-GB", {
  timeZone: "Europe/London",
  timeZoneName: "shortOffset",
});

/** Minutes UK time is ahead of UTC at that moment: 0 in winter, 60 in summer. */
function ukOffset(at: Date): number {
  const name = FORMAT.formatToParts(at).find((p) => p.type === "timeZoneName")?.value ?? "GMT";
  const m = /GMT([+-])(\d{1,2})(?::(\d{2}))?/.exec(name);
  if (!m) return 0;
  const minutes = Number(m[2]) * 60 + Number(m[3] ?? 0);
  return m[1] === "-" ? -minutes : minutes;
}

/** The UK wall-clock time as a Date whose UTC fields read as that local time. */
function toLocal(at: Date): Date {
  return new Date(at.getTime() + ukOffset(at) * 60_000);
}

function fromLocal(local: Date): Date {
  const guess = new Date(local.getTime() - ukOffset(local) * 60_000);
  return new Date(local.getTime() - ukOffset(guess) * 60_000);
}

function step(local: Date, repeat: Repeat): Date {
  const next = new Date(local.getTime());
  switch (repeat) {
    case "daily":
      next.setUTCDate(next.getUTCDate() + 1);
      break;
    case "weekdays":
      do next.setUTCDate(next.getUTCDate() + 1);
      while (next.getUTCDay() === 0 || next.getUTCDay() === 6);
      break;
    case "weekly":
      next.setUTCDate(next.getUTCDate() + 7);
      break;
    case "monthly": {
      // Same day next month, or the month's last day (31 Jan -> 28 Feb).
      const day = local.getUTCDate();
      next.setUTCDate(1);
      next.setUTCMonth(next.getUTCMonth() + 1);
      const last = new Date(
        Date.UTC(next.getUTCFullYear(), next.getUTCMonth() + 1, 0),
      ).getUTCDate();
      next.setUTCDate(Math.min(day, last));
      break;
    }
    default:
      break;
  }
  return next;
}

/**
 * When a repeating reminder is next due after it's ticked off: the next
 * occurrence after now, at the same UK time of day (so 6pm stays 6pm when the
 * clocks change). Null when it doesn't repeat.
 */
export function nextDue(due: Date, repeat: Repeat, now: Date): Date | null {
  if (repeat === "none") return null;
  let local = toLocal(due);
  const nowLocal = toLocal(now);
  // Always at least one step, then catch up past today if it was left a while.
  local = step(local, repeat);
  for (let i = 0; i < 400 && local.getTime() <= nowLocal.getTime(); i++) {
    local = step(local, repeat);
  }
  return fromLocal(local);
}
