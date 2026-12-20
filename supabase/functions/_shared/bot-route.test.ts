import { expect, test } from "bun:test";
import { buildPrompt, cleanRoute } from "./bot-route.ts";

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
