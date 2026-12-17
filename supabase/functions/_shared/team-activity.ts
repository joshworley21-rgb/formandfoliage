// What the team has been doing, shared between them.
//
// Each helper is its own conversation, so on its own Basil can't know Rowan
// nudged a quote this morning, and Ivy's briefing can't know the owner has
// already sent the reply she drafted. Research on multi-agent systems keeps
// finding the same thing: they fail at the hand-offs, from missing shared
// state, not from a lack of intelligence. So every helper's instructions
// carry a short, factual log of what the team posted lately and which of
// those cards the owner actually used, read straight from the messages,
// never summarised by a model.

export type ActivityRow = {
  helper: string;
  speaker: string | null;
  content: string;
  actions: { type?: string; done?: boolean; label?: string; name?: string }[] | null;
  created_at: string;
};

const NAMES: Record<string, string> = {
  ivy: "Ivy",
  rowan: "Rowan",
  fern: "Fern",
  basil: "Basil",
  sage: "Sage",
  room: "Team room",
  assistant: "Assistant",
};

function ago(iso: string, now: number): string {
  const minutes = Math.max(0, Math.round((now - new Date(iso).getTime()) / 60_000));
  if (minutes < 60) return `${minutes} min ago`;
  const hours = Math.round(minutes / 60);
  if (hours < 24) return `${hours}h ago`;
  return `${Math.round(hours / 24)}d ago`;
}

/** First sentence-ish of a message, kept short. */
function gist(text: string): string {
  const flat = text.replace(/\s+/g, " ").trim();
  const cut = flat.length > 220 ? `${flat.slice(0, 217).replace(/\s+\S*$/, "")}…` : flat;
  return cut;
}

/**
 * Lines like:
 *   Rowan, 3h ago: 3 quotes have gone quiet… (3 cards: 1 used, 2 not yet)
 * Newest first, at most [limit], the room's own chatter left out.
 */
export function activityDigest(rows: ActivityRow[], now = Date.now(), limit = 10): string {
  const lines = rows
    .filter((r) => r.helper !== "room" && r.helper !== "assistant")
    .sort((a, b) => b.created_at.localeCompare(a.created_at))
    .slice(0, limit)
    .map((r) => {
      const who = NAMES[r.speaker ?? r.helper] ?? NAMES[r.helper] ?? r.helper;
      const cards = (r.actions ?? []).filter((a) => a && a.type && a.type !== "open");
      const used = cards.filter((a) => a.done).length;
      const tail = cards.length
        ? ` (${cards.length} card${cards.length === 1 ? "" : "s"}: ${used} used, ${cards.length - used} not yet)`
        : "";
      return `- ${who}, ${ago(r.created_at, now)}: ${gist(r.content)}${tail}`;
    });
  if (!lines.length) return "";
  return [
    "Recent team activity (newest first; what your teammates posted and which cards the owner used).",
    "Build on it: don't repeat what a teammate has said, don't redo work they've done, and say so when something is already in hand.",
    ...lines,
  ].join("\n");
}

/**
 * The Team room's summary of a round: one plain line per helper who posted,
 * from what they actually posted. No model writes it, so it can't invent a
 * hand-over or a promise nobody made.
 */
export function roomDigest(
  posted: { helper: string; content: string }[],
): { helper: string; text: string }[] {
  const byHelper = new Map<string, string[]>();
  for (const row of posted) {
    if (row.helper === "room" || row.helper === "assistant") continue;
    const list = byHelper.get(row.helper) ?? [];
    list.push(gist(row.content.split("\n")[0]));
    byHelper.set(row.helper, list);
  }
  return [...byHelper.entries()].map(([helper, items]) => {
    const first = items[0].replace(/[.!]?$/, ".");
    const more = items.length > 1 ? ` (and ${items.length - 1} more)` : "";
    // The app opens the helper's chat when this is tapped, so no "see my thread".
    return { helper, text: `${first}${more}` };
  });
}
