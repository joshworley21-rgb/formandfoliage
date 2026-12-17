import { expect, test } from "bun:test";
import { addDays, ukDate } from "./uk-date.ts";

test("half past midnight in summer is already today in the UK", () => {
  // 23:30 UTC on 14 June is 00:30 BST on 15 June.
  expect(ukDate(new Date("2026-06-14T23:30:00Z"))).toBe("2026-06-15");
});

test("in winter the UK date is the UTC date", () => {
  expect(ukDate(new Date("2026-12-14T23:30:00Z"))).toBe("2026-12-14");
});

test("adding days crosses months and years", () => {
  expect(addDays("2026-12-25", 14)).toBe("2027-01-08");
  expect(addDays("2026-02-20", 14)).toBe("2026-03-06");
});
