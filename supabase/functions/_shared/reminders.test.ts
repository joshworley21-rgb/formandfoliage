import { expect, test } from "bun:test";
import { cleanDue, cleanRepeat, nextDue } from "./reminders.ts";

const at = (s: string) => new Date(s);

test("repeat and due are cleaned", () => {
  expect(cleanRepeat("daily")).toBe("daily");
  expect(cleanRepeat("hourly")).toBe("none");
  expect(cleanRepeat(undefined)).toBe("none");
  expect(cleanDue("")).toBeNull();
  expect(cleanDue("not a date")).toBeNull();
  expect(cleanDue("1900-01-01T00:00:00Z")).toBeNull();
  expect(cleanDue("2026-12-18T18:00:00Z")).toBe("2026-12-18T18:00:00.000Z");
});

test("a one-off has no next time", () => {
  expect(nextDue(at("2026-12-18T18:00:00Z"), "none", at("2026-12-18T19:00:00Z"))).toBeNull();
});

test("daily moves to tomorrow, and catches up when left a few days", () => {
  expect(
    nextDue(at("2026-12-18T18:00:00Z"), "daily", at("2026-12-18T18:05:00Z"))?.toISOString(),
  ).toBe("2026-12-19T18:00:00.000Z");
  expect(
    nextDue(at("2026-12-18T18:00:00Z"), "daily", at("2026-12-21T09:00:00Z"))?.toISOString(),
  ).toBe("2026-12-21T18:00:00.000Z");
});

test("ticked early, a daily reminder still moves on a day", () => {
  expect(
    nextDue(at("2026-12-18T18:00:00Z"), "daily", at("2026-12-18T07:00:00Z"))?.toISOString(),
  ).toBe("2026-12-19T18:00:00.000Z");
});

test("weekdays skip the weekend", () => {
  // Friday 18 Dec 2026 -> Monday 21 Dec.
  expect(
    nextDue(at("2026-12-18T07:30:00Z"), "weekdays", at("2026-12-18T08:00:00Z"))?.toISOString(),
  ).toBe("2026-12-21T07:30:00.000Z");
});

test("weekly and monthly", () => {
  expect(
    nextDue(at("2026-12-18T09:00:00Z"), "weekly", at("2026-12-18T10:00:00Z"))?.toISOString(),
  ).toBe("2026-12-25T09:00:00.000Z");
  // 31 January -> 28 February.
  expect(
    nextDue(at("2027-01-31T09:00:00Z"), "monthly", at("2027-01-31T10:00:00Z"))?.toISOString(),
  ).toBe("2027-02-28T09:00:00.000Z");
});

test("6pm stays 6pm UK time across the clock change", () => {
  // Sat 27 Mar 2027 18:00 GMT; clocks go forward on Sunday 28th.
  expect(
    nextDue(at("2027-03-27T18:00:00Z"), "daily", at("2027-03-27T18:30:00Z"))?.toISOString(),
  ).toBe("2027-03-28T17:00:00.000Z");
});
