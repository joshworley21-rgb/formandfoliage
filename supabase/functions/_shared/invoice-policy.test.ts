import { expect, test } from "bun:test";
import { checkSelection, paymentDays } from "./invoice-policy.ts";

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
