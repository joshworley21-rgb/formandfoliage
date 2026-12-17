import { expect, test } from "bun:test";
import {
  cleanTime,
  describeDays,
  isWorkingDay,
  parseWorkingDays,
  weekFrom,
  workingWeekLine,
} from "./working-week.ts";

test("working days parse, with Monday to Saturday when missing or odd", () => {
  expect([...parseWorkingDays("1,2,3,4,5")]).toEqual([1, 2, 3, 4, 5]);
  expect([...parseWorkingDays(undefined)]).toEqual([1, 2, 3, 4, 5, 6]);
  expect([...parseWorkingDays("9,x")]).toEqual([1, 2, 3, 4, 5, 6]);
});

test("times are tidied or refused", () => {
  expect(cleanTime("8:30")).toBe("08:30");
  expect(cleanTime("13.00")).toBe("13:00");
  expect(cleanTime("")).toBeNull();
  expect(cleanTime("25:00")).toBeNull();
});

test("settings without the new columns fall back", () => {
  expect(weekFrom({}).start).toBe("09:00");
  expect(weekFrom({ working_days: "1,2,3,4,5", day_start: "8:00" }).start).toBe("08:00");
});

test("working days are checked by weekday", () => {
  const week = weekFrom({ working_days: "1,2,4,5" });
  expect(isWorkingDay("2026-12-21", week)).toBe(true); // Monday
  expect(isWorkingDay("2026-12-23", week)).toBe(false); // Wednesday
  expect(isWorkingDay("2026-12-27", week)).toBe(false); // Sunday
});

test("days read naturally", () => {
  expect(describeDays(new Set([1, 2, 3, 4, 5]))).toBe("Mon–Fri");
  expect(describeDays(new Set([1, 2, 4, 5]))).toBe("Mon, Tue, Thu, Fri");
  expect(describeDays(new Set([1, 3, 5]))).toBe("Mon, Wed, Fri");
});

test("the team's line includes client times", () => {
  const line = workingWeekLine(weekFrom({ working_days: "1,2,3,4,5", day_start: "08:00" }), [
    { name: "Hazel Brooks", preferred_start: "13:00" },
    { name: "Tom Hale", preferred_start: "" },
  ]);
  expect(line).toContain("Works Mon–Fri, first job from 08:00");
  expect(line).toContain("Hazel Brooks 13:00");
  expect(line).not.toContain("Tom Hale");
});
