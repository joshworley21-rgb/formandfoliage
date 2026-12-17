import { expect, test } from "bun:test";
import { activityDigest, roomDigest } from "./team-activity.ts";

const now = Date.parse("2026-12-16T12:00:00Z");

test("the team's recent posts, newest first, with which cards were used", () => {
  const digest = activityDigest(
    [
      {
        helper: "rowan",
        speaker: "rowan",
        content: "3 quotes have gone quiet: Sarah (£280, 9 days). Nudges are ready below.",
        actions: [{ type: "quote_nudge", done: true }, { type: "quote_nudge" }, { type: "open" }],
        created_at: "2026-12-16T09:00:00Z",
      },
      {
        helper: "ivy",
        speaker: "ivy",
        content: "Morning. 1 new enquiry.",
        actions: [],
        created_at: "2026-12-16T11:30:00Z",
      },
      {
        helper: "room",
        speaker: "ivy",
        content: "chatter",
        actions: [],
        created_at: "2026-12-16T11:59:00Z",
      },
    ],
    now,
  );
  expect(digest).toContain("Recent team activity");
  const lines = digest.split("\n").filter((l) => l.startsWith("- "));
  expect(lines).toEqual([
    "- Ivy, 30 min ago: Morning. 1 new enquiry.",
    "- Rowan, 3h ago: 3 quotes have gone quiet: Sarah (£280, 9 days). Nudges are ready below. (2 cards: 1 used, 1 not yet)",
  ]);
});

test("nothing posted, nothing added", () => {
  expect(activityDigest([], now)).toBe("");
});

test("the room summary only says what was posted", () => {
  expect(
    roomDigest([
      { helper: "ivy", content: "2 new enquiries: Sarah (HP22), Dave.\nMore detail" },
      { helper: "ivy", content: "1 missed call." },
      { helper: "basil", content: "November 2026: £3,200.00 of work done" },
      { helper: "room", content: "ignored" },
    ]),
  ).toEqual([
    { helper: "ivy", text: "2 new enquiries: Sarah (HP22), Dave. (and 1 more) It's in my thread." },
    { helper: "basil", text: "November 2026: £3,200.00 of work done. It's in my thread." },
  ]);
});
