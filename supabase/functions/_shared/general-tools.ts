// Tools that let the team answer more of what the owner asks: work history over
// any dates, invoice look-ups, the weather anywhere in the UK, and exact sums.
// Totals are worked out here in whole pence, never by the model.

const pence = (n: unknown) => Math.round((Number(n) || 0) * 100);
const pounds = (p: number) => p / 100;

/** A YYYY-MM-DD date or null. */
export function isoDate(value: unknown): string | null {
  return typeof value === "string" && /^\d{4}-\d{2}-\d{2}$/.test(value) ? value : null;
}

export type VisitRow = {
  visit_date: string;
  hours: number | null;
  amount: number | null;
  billed: boolean | null;
  missed?: boolean | null;
  description?: string | null;
  client?: string;
};

/** Counts and totals for a list of visits (missed ones are listed but not counted). */
export function summariseVisits(rows: VisitRow[]) {
  const worked = rows.filter((r) => !r.missed);
  const hours = Math.round(worked.reduce((s, r) => s + (Number(r.hours) || 0), 0) * 100) / 100;
  const total = worked.reduce((s, r) => s + pence(r.amount), 0);
  const unbilled = worked.filter((r) => !r.billed).reduce((s, r) => s + pence(r.amount), 0);
  const days = new Set(worked.map((r) => r.visit_date)).size;
  return {
    visits: worked.length,
    missed: rows.length - worked.length,
    days_worked: days,
    hours,
    value: pounds(total),
    not_invoiced: pounds(unbilled),
  };
}

export type InvoiceRow = {
  number: string;
  status: string;
  total: number | null;
  received?: number | null;
  issue_date?: string | null;
  due_date?: string | null;
};

/** Totals for a list of invoices: billed, received and still owed. */
export function summariseInvoices(rows: InvoiceRow[], today: string) {
  const real = rows.filter((r) => r.status !== "draft");
  const billed = real.reduce((s, r) => s + pence(r.total), 0);
  const received = real.reduce((s, r) => s + pence(r.received), 0);
  const owed = real
    .filter((r) => r.status === "sent")
    .reduce((s, r) => s + Math.max(0, pence(r.total) - pence(r.received)), 0);
  const overdue = real
    .filter((r) => r.status === "sent" && r.due_date && r.due_date < today)
    .reduce((s, r) => s + Math.max(0, pence(r.total) - pence(r.received)), 0);
  return {
    invoices: real.length,
    drafts: rows.length - real.length,
    billed: pounds(billed),
    received: pounds(received),
    owed: pounds(owed),
    overdue: pounds(overdue),
  };
}

/**
 * Exact arithmetic for the model: + - * / ^ and brackets, with "%" meaning
 * "divided by 100" ("15% * 240"). Anything else is refused, so nothing is run
 * as code.
 */
export function calculate(expression: string): number {
  const src = expression
    .replace(/[£,\s]/g, "")
    .replace(/×/g, "*")
    .replace(/÷/g, "/");
  if (!src || src.length > 200 || !/^[\d.+\-*/^%()]+$/.test(src)) {
    throw new Error("Use numbers with + - * / ^ % and brackets only");
  }
  let i = 0;
  const peek = () => src[i];
  const number = (): number => {
    const m = /^\d+(?:\.\d+)?|^\.\d+/.exec(src.slice(i));
    if (!m) throw new Error("Couldn't read that sum");
    i += m[0].length;
    let n = Number(m[0]);
    while (peek() === "%") {
      i++;
      n /= 100;
    }
    return n;
  };
  const factor = (): number => {
    if (peek() === "-") {
      i++;
      return -factor();
    }
    if (peek() === "+") {
      i++;
      return factor();
    }
    if (peek() === "(") {
      i++;
      const v = sum();
      if (peek() !== ")") throw new Error("A bracket isn't closed");
      i++;
      let n = v;
      while (peek() === "%") {
        i++;
        n /= 100;
      }
      return n;
    }
    return number();
  };
  const power = (): number => {
    const base = factor();
    if (peek() === "^") {
      i++;
      return base ** power();
    }
    return base;
  };
  const product = (): number => {
    let v = power();
    while (peek() === "*" || peek() === "/") {
      const op = src[i++];
      const r = power();
      if (op === "/" && r === 0) throw new Error("Can't divide by nothing");
      v = op === "*" ? v * r : v / r;
    }
    return v;
  };
  function sum(): number {
    let v = product();
    while (peek() === "+" || peek() === "-") {
      const op = src[i++];
      const r = product();
      v = op === "+" ? v + r : v - r;
    }
    return v;
  }
  const result = sum();
  if (i !== src.length || !Number.isFinite(result)) throw new Error("Couldn't work that out");
  return Math.round(result * 1e6) / 1e6;
}
