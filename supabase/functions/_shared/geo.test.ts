import { expect, test } from "bun:test";
import {
  districtOf,
  driveMinutes,
  isWet,
  kmBetween,
  postcodeIn,
  rainSensitive,
  routeMinutes,
  shorterOrder,
  type Point,
} from "./geo.ts";

const aylesbury: Point = { lat: 51.8168, lng: -0.8124 };
const wendover: Point = { lat: 51.7614, lng: -0.7398 };
const tring: Point = { lat: 51.7949, lng: -0.6593 };
const beaconsfield: Point = { lat: 51.6116, lng: -0.6447 };

test("distances and drive times are in the right range", () => {
  expect(kmBetween(aylesbury, wendover)).toBeGreaterThan(7);
  expect(kmBetween(aylesbury, wendover)).toBeLessThan(9);
  // ~7.9 km x 1.35 at 40 km/h = ~16 min
  expect(driveMinutes(aylesbury, wendover)).toBe(16);
  expect(driveMinutes(aylesbury, aylesbury)).toBe(0);
});

test("postcodes are found in addresses and tidied", () => {
  expect(postcodeIn("12 Mill Lane, Weston Turville, hp225ab")).toBe("HP22 5AB");
  expect(postcodeIn("The Old Rectory, HP9 1QT")).toBe("HP9 1QT");
  expect(postcodeIn("No postcode here")).toBeNull();
  expect(postcodeIn(null)).toBeNull();
  expect(districtOf("HP22 5AB")).toBe("HP22");
});

test("a zig-zag round is put in a shorter order, keeping the first stop first", () => {
  // Aylesbury -> Beaconsfield -> Wendover -> Tring zig-zags south and back.
  const stops = [aylesbury, beaconsfield, wendover, tring];
  const order = shorterOrder(stops);
  expect(order[0]).toBe(0);
  expect(order).toHaveLength(4);
  expect(new Set(order).size).toBe(4);
  const better = routeMinutes(order.map((i) => stops[i]));
  expect(better).toBeLessThan(routeMinutes(stops));
  expect(order[order.length - 1]).toBe(1); // Beaconsfield, the outlier, last
});

test("rain-sensitive work and wet days", () => {
  expect(rainSensitive("Lawn mowing and edging")).toBe(true);
  expect(rainSensitive("Scarifying")).toBe(true);
  expect(rainSensitive("Hedge trimming")).toBe(false);
  expect(rainSensitive(null)).toBe(false);
  expect(isWet({ date: "2026-12-16", rainChance: 70, rainMm: 1, high: 8 })).toBe(true);
  expect(isWet({ date: "2026-12-16", rainChance: 30, rainMm: 4, high: 8 })).toBe(true);
  expect(isWet({ date: "2026-12-16", rainChance: 40, rainMm: 0.5, high: 8 })).toBe(false);
});
