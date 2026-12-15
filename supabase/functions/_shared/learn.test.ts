import { expect, test } from "bun:test";
import { cleanRule, editWorthLearning } from "./learn.ts";

test("a typo or a comma is not worth asking about", () => {
  expect(editWorthLearning("Thanks for getting in touch.", "Thanks for getting in touch!")).toBe(false);
  expect(editWorthLearning("I can come on Fridy.", "I can come on Friday.")).toBe(false);
});

test("a changed price is, however small the edit", () => {
  expect(editWorthLearning("That would be £30 an hour.", "That would be £35 an hour.")).toBe(true);
});

test("a rewritten sign-off is", () => {
  expect(
    editWorthLearning(
      "Kind regards,\nJW Garden Services",
      "Cheers,\nJosh",
    ),
  ).toBe(true);
});

test("rules are tidied, and ones naming a customer's details dropped", () => {
  expect(cleanRule('  "Sign off texts with Cheers, Josh."  ')).toBe("Sign off texts with Cheers, Josh.");
  expect(cleanRule("")).toBe("");
  expect(cleanRule("ok")).toBe("");
  expect(cleanRule("Email jo@example.com about it")).toBe("");
  expect(cleanRule("Always call 07700900123 first")).toBe("");
  expect(cleanRule("Visit HP22 5AB on Fridays")).toBe("");
  expect(cleanRule(42)).toBe("");
});
