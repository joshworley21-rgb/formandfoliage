import { expect, test } from "bun:test";
import { buildPrompt, cleanReceipt, cleanRoute } from "./bot-route.ts";

test("commands and figures questions come through; junk doesn't", () => {
  const route = cleanRoute({
    steps: [
      { command: "  log 3 hours at Hazel\n yesterday " },
      { stats: { metric: "earned", from: "2026-11-01", to: "2026-11-30", client: null } },
      { stats: { metric: "steal", from: "x" } },
      { stats: { metric: "hours", from: "last week", to: "", client: "Peter" } },
      "nonsense",
      null,
    ],
  });
  expect(route.steps).toEqual([
    { command: "log 3 hours at Hazel yesterday" },
    { stats: { metric: "earned", from: "2026-11-01", to: "2026-11-30", client: null } },
    { stats: { metric: "hours", from: null, to: null, client: "Peter" } },
  ]);
  expect(route.team).toBe(false);
  expect(route.question).toBeNull();
});

test("nothing usable goes to the team; a question goes back to the owner", () => {
  expect(cleanRoute("oops")).toEqual({ steps: [], question: null, team: true });
  expect(cleanRoute({ steps: [], question: "How many hours at Hazel's?" })).toEqual({
    steps: [],
    question: "How many hours at Hazel's?",
    team: false,
  });
  expect(cleanRoute({ steps: Array(10).fill({ command: "invoice Hazel" }) }).steps).toHaveLength(6);
});

test("the prompt carries today, the client list and recent messages", () => {
  const { system, user } = buildPrompt({
    text: "invoice all visits to sunny",
    today: "2026-12-20",
    clients: ["Sunny", "Hazel Brooks"],
    recent: ["log 3 hours at Hazel"],
  });
  expect(system).toContain("invoice Hazel");
  expect(user).toContain("Today is 2026-12-20.");
  expect(user).toContain("Clients: Sunny; Hazel Brooks");
  expect(user).toContain("- log 3 hours at Hazel");
  expect(user).toContain("Message: invoice all visits to sunny");
});

test("a quote keeps only what he said; no invented prices", () => {
  const route = cleanRoute({
    steps: [
      {
        quote: {
          client: "Hazel Brooks",
          items: [
            { description: "Turf (m²)", quantity: 20, unit: "item", unit_price: null },
            { description: "Labour", quantity: 2, unit: "day", unit_price: null, labour: true },
            { description: "Skip", quantity: 1, unit: "weird", unit_price: "180" },
            { description: "", quantity: 3 },
            { description: "Bad", quantity: -1 },
          ],
          notes: "",
        },
      },
      { quote: { client: "", items: [{ description: "x", quantity: 1 }] } },
    ],
  });
  expect(route.steps).toEqual([
    {
      quote: {
        client: "Hazel Brooks",
        items: [
          { description: "Turf (m²)", quantity: 20, unit: "item", unit_price: null, labour: false },
          { description: "Labour", quantity: 2, unit: "day", unit_price: null, labour: true },
          { description: "Skip", quantity: 1, unit: "item", unit_price: 180, labour: false },
        ],
        notes: null,
      },
    },
  ]);
});

test("his confirmed wordings are taught to the model", () => {
  const { user } = buildPrompt({
    text: "sunny 8",
    today: "2026-12-20",
    clients: ["Sunny"],
    recent: [],
    examples: [{ text: "hazel 3", commands: ["log 3 hours at Hazel Brooks"] }],
  });
  expect(user).toContain('- "hazel 3" → "log 3 hours at Hazel Brooks"');
});

test("receipts: a readable total, or nothing", () => {
  expect(
    cleanReceipt({ receipt: true, total: "42.5", what: "bark mulch", supplier: "B&Q" }),
  ).toEqual({
    receipt: true,
    total: 42.5,
    what: "bark mulch",
    supplier: "B&Q",
  });
  expect(cleanReceipt({ receipt: true, total: null })).toEqual({
    receipt: false,
    total: null,
    what: null,
    supplier: null,
  });
  expect(cleanReceipt("garden").receipt).toBe(false);
});

test("a one-off invoice needs a name and a price on every line", () => {
  const route = cleanRoute({
    steps: [
      {
        one_off: {
          client: "Jo Euston Moore",
          address: "Bunstrux, Tring",
          lines: [
            {
              description: "General maintenance (2 visits)",
              quantity: 4,
              unit_price: 30,
              date: null,
            },
            { description: "Skip hire", quantity: 1, unit_price: null },
            { description: "Bad date", quantity: 1, unit_price: 10, date: "4th Dec" },
          ],
        },
      },
      { one_off: { client: "Nobody", lines: [{ description: "x", unit_price: null }] } },
    ],
  });
  expect(route.steps).toEqual([
    {
      one_off: {
        client: "Jo Euston Moore",
        address: "Bunstrux, Tring",
        lines: [
          {
            description: "General maintenance (2 visits)",
            quantity: 4,
            unit_price: 30,
            date: null,
          },
          { description: "Bad date", quantity: 1, unit_price: 10, date: null },
        ],
      },
    },
  ]);
});
