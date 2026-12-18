import { expect, test } from "bun:test";
import { calculate, isoDate, summariseInvoices, summariseVisits } from "./general-tools.ts";

test("sums are exact and only sums are accepted", () => {
  expect(calculate("15% * 240")).toBe(36);
  expect(calculate("(35 * 3.5) + 12.50")).toBe(135);
  expect(calculate("£1,160 / 4")).toBe(290);
  expect(calculate("2^3 - -1")).toBe(9);
  expect(calculate("0.1 + 0.2")).toBe(0.3);
  expect(() => calculate("1/0")).toThrow();
  expect(() => calculate("process.exit()")).toThrow();
  expect(() => calculate("(1+2")).toThrow();
});

test("visit totals are worked out in pence", () => {
  const s = summariseVisits([
    { visit_date: "2026-12-01", hours: 3, amount: 105, billed: true },
    { visit_date: "2026-12-01", hours: 1.5, amount: 52.5, billed: false },
    { visit_date: "2026-12-02", hours: 2, amount: 70.1, billed: false },
    { visit_date: "2026-12-03", hours: 2, amount: 70, billed: false, missed: true },
  ]);
  expect(s).toEqual({
    visits: 3,
    missed: 1,
    days_worked: 2,
    hours: 6.5,
    value: 227.6,
    not_invoiced: 122.6,
  });
});

test("invoice totals: billed, received, owed and overdue", () => {
  const s = summariseInvoices(
    [
      { number: "JW-1", status: "paid", total: 100, received: 100 },
      { number: "JW-2", status: "sent", total: 70, received: 0, due_date: "2026-12-09" },
      { number: "JW-3", status: "sent", total: 50, received: 20, due_date: "2026-12-30" },
      { number: "JW-4", status: "draft", total: 80 },
    ],
    "2026-12-18",
  );
  expect(s).toEqual({ invoices: 3, drafts: 1, billed: 220, received: 120, owed: 100, overdue: 70 });
});

test("dates", () => {
  expect(isoDate("2026-12-01")).toBe("2026-12-01");
  expect(isoDate("1 Dec")).toBeNull();
});
