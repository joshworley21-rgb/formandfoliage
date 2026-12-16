// What the Team shares between its chats.
//
// Notes: short lasting facts the owner tells any helper ("the Smiths are away
// in January"). Every helper reads them before answering, so nothing has to be
// said twice. Stored in team_notes; the owner can edit them in the app.
//
// Handovers: when something is really a teammate's job, the helper posts it
// into that teammate's thread as an unread message, so it is waiting there
// instead of only being mentioned in passing.

import { adminClient } from "./supabase.ts";
import { clean } from "./secretary.ts";
import { HELPERS, TEAM, type HelperId } from "./chat.ts";

/** How many notes go into every prompt; kept small so replies stay quick. */
const PROMPT_NOTES = 40;
/** A ceiling so a chatty week cannot fill the prompt with trivia. */
const MAX_NOTES = 60;

export type TeamNote = { id: string; content: string };

/** The short id a helper uses to refer to a note. */
export function noteRef(id: string): string {
  return id.slice(0, 8);
}

export async function loadNotes(userId: string): Promise<TeamNote[]> {
  const { data, error } = await adminClient()
    .from("team_notes")
    .select("id, content")
    .eq("user_id", userId)
    .order("created_at", { ascending: false })
    .limit(PROMPT_NOTES);
  if (error) {
    // Never let notes stop the team answering.
    console.error("Team notes unavailable:", error.message);
    return [];
  }
  return ((data ?? []) as TeamNote[]).reverse();
}

/** The notes as they appear in a helper's instructions. */
export function notesForPrompt(notes: TeamNote[]): string {
  if (!notes.length) return "Team notes: none saved yet.";
  return `Team notes (facts the owner told the team; every helper reads these):
${notes.map((note) => `- [${noteRef(note.id)}] ${note.content}`).join("\n")}`;
}

export async function saveNote(
  userId: string,
  content: string,
  savedBy: HelperId,
): Promise<{ saved: boolean; note?: string; reason?: string }> {
  const text = clean(content, 300).replace(/\s+/g, " ");
  if (!text) return { saved: false, reason: "The note was empty." };
  const admin = adminClient();
  const { data: existing, error } = await admin
    .from("team_notes")
    .select("id, content")
    .eq("user_id", userId);
  if (error) throw error;
  const rows = (existing ?? []) as TeamNote[];
  if (rows.some((row) => row.content.trim().toLowerCase() === text.toLowerCase())) {
    return { saved: false, reason: "That note is already saved." };
  }
  if (rows.length >= MAX_NOTES) {
    return {
      saved: false,
      reason: "The notes list is full. Ask the owner to tidy it under Team notes in the app.",
    };
  }
  const { error: insertError } = await admin
    .from("team_notes")
    .insert({ user_id: userId, content: text, saved_by: savedBy });
  if (insertError) throw insertError;
  return { saved: true, note: text };
}

export async function forgetNote(
  userId: string,
  ref: string,
): Promise<{ forgotten: boolean; note?: string; reason?: string }> {
  const wanted = clean(ref, 40)
    .replace(/[[\]\s]/g, "")
    .toLowerCase();
  if (!wanted) return { forgotten: false, reason: "Which note? Give its id." };
  const admin = adminClient();
  const { data, error } = await admin
    .from("team_notes")
    .select("id, content")
    .eq("user_id", userId);
  if (error) throw error;
  const match = ((data ?? []) as TeamNote[]).filter((row) => row.id.startsWith(wanted));
  if (match.length !== 1) return { forgotten: false, reason: "No note has that id." };
  const { error: deleteError } = await admin
    .from("team_notes")
    .delete()
    .eq("user_id", userId)
    .eq("id", match[0].id);
  if (deleteError) throw deleteError;
  return { forgotten: true, note: match[0].content };
}

/** Checks a hand-over before anything runs: the teammate, and that there's a brief. */
export function checkHandOver(
  from: HelperId,
  to: string,
  message: string,
): { ok: true; target: HelperId; text: string } | { ok: false; reason: string } {
  const target = clean(to, 20).toLowerCase() as HelperId;
  if (!TEAM.includes(target))
    return { ok: false, reason: `Hand over to one of: ${TEAM.join(", ")}.` };
  if (target === from) return { ok: false, reason: "That's your own job; do it now." };
  const text = clean(message, 800);
  if (!text) return { ok: false, reason: "Say what they need to do." };
  return { ok: true, target, text };
}

/**
 * Posts a hand-over in the teammate's thread, unread. With [done], what the
 * teammate did with it straight away (their reply and any cards); without, the
 * brief alone, for them to pick up when the owner opens their thread.
 */
export async function handOver(
  userId: string,
  from: HelperId,
  to: string,
  message: string,
  done?: { reply: string; actions: unknown[] },
): Promise<{ handedOver: boolean; to?: string; reason?: string }> {
  const target = clean(to, 20).toLowerCase() as HelperId;
  if (!TEAM.includes(target)) {
    return { handedOver: false, reason: `Hand over to one of: ${TEAM.join(", ")}.` };
  }
  if (target === from) return { handedOver: false, reason: "That's your own job; do it now." };
  const text = clean(message, 800);
  if (!text) return { handedOver: false, reason: "Say what they need to do." };
  const sender = TEAM.includes(from) ? HELPERS[from].name : "The team";
  const { error } = await adminClient()
    .from("team_messages")
    .insert({
      user_id: userId,
      helper: target,
      author: "helper",
      speaker: target,
      content: done
        ? `${sender} passed me: ${text}\n\n${done.reply}`
        : `${sender} passed this to me: ${text}`,
      actions: done?.actions ?? [],
      kind: "update",
      // Unread, so it shows on the teammate's thread until the owner opens it.
      read_at: null,
    });
  if (error) throw error;
  return { handedOver: true, to: HELPERS[target].name };
}
