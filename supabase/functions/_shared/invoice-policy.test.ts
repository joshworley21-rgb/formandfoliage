import { expect, test } from "bun:test";
import { checkSelection, dueDaysFromTerms, paymentDays } from "./invoice-policy.ts";

test("receipt terms and missing terms are distinct", () => {
  expect(paymentDays(0)).toBe(0);
  expect(paymentDays(7)).toBe(7);
  expect(paymentDays(null)).toBe(14);
  expect(paymentDays()).toBe(14);
  expect(() => paymentDays(-1)).toThrow("Invalid");
});

test("accept every selected visit exactly once, regardless of result order", () => {
  checkSelection([], []);
  checkSelection(["a", "b"], [{ id: "b" }, { id: "a" }]);
  expect(() => checkSelection(["a", "b"], [{ id: "a" }])).toThrow("changed");
  expect(() => checkSelection(["a", "a"], [{ id: "a" }])).toThrow("changed");
  expect(() => checkSelection(["a"], [{ id: "b" }])).toThrow("changed");
});

test("payment terms set the due date when none is asked for, as in the app", () => {
  expect(dueDaysFromTerms("Payment due within 7 days.")).toBe(7);
  expect(dueDaysFromTerms("30 days net")).toBe(30);
  expect(dueDaysFromTerms("Due on receipt")).toBe(0);
  expect(dueDaysFromTerms("Thanks!")).toBeNull();
  expect(dueDaysFromTerms(null)).toBeNull();
});
