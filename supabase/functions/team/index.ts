// The Team tab: a chat thread per helper and the Team room.
//
//   threads   each thread's last message and unread count
//   messages  { helper } a thread, oldest first
//   send      { helper, text, device } post the owner's message, get the reply
//   read      { helper } mark a thread's helper messages read
//   waiting   unread helper messages across threads (the Today screen)
//   check     { device } run the team's own updates; returns what is new
//   done      { id, index } mark a card used
//   voice     { voice? } the owner's voice and rules for posts (read, or save)
//   learn     { original, edited, kind } a lasting preference in an edited draft, or ""
//
// Messages are stored per owner (service role, filtered by the caller's id).
// Nothing here sends email, texts or posts.

import { aiKeyMissingMessage, aiKeyOrNull } from "../_shared/ai.ts";
import { json, serveJson } from "../_shared/http.ts";
import { adminClient, requireUser } from "../_shared/supabase.ts";
import { clean, completeJson, loadVoiceInfo, VOICE_MAX } from "../_shared/secretary.ts";
import {
  cleanRule,
  customerNames,
  editWorthLearning,
  LEARN_SYSTEM,
  redactCustomer,
} from "../_shared/learn.ts";
import {
  type Action,
  type ChatTurn,
  type Device,
  HELPERS,
  type HelperId,
  runChat,
} from "../_shared/chat.ts";
import { MESSAGE_FIELDS, runUpdates, type TeamRow } from "../_shared/team.ts";
import { cleanDue, cleanRepeat, nextDue } from "../_shared/reminders.ts";

type Input = {
  action?: string;
  helper?: string;
  text?: string;
  device?: Device;
  id?: string;
  index?: number;
  voice?: string;
  // Team notes: "save" (add, or change when id is given) or "delete".
  op?: string;
  content?: string;
  // Reminders: "save" (add, or change when id is given), "done", "delete".
  due_at?: string | null;
  repeat?: string;
  source?: string;
  // Learning from an edited draft: what was drafted and what was sent.
  original?: string;
  edited?: string;
  kind?: string;
};

const IDS = Object.keys(HELPERS) as HelperId[];

function helperOf(value: unknown): HelperId {
  const id = clean(value, 10) as HelperId;
  if (!IDS.includes(id)) throw new Error("Which helper?");
  return id;
}

/** What the model sees of an earlier message, cards summarised in words. */
function turnOf(row: TeamRow): ChatTurn {
  const cards = (row.actions ?? [])
    .map((a) => {
      switch (a.type) {
        case "enquiry_reply":
          return `reply to ${(a.contact as { name?: string })?.name ?? "an enquiry"}`;
        case "email_reply":
          return `reply to ${a.name ?? "an email"}`;
        case "quote_nudge":
          return `nudge for quote ${a.number ?? ""} (${a.name ?? ""})`;
        case "text_back":
          return `text-back to ${a.who ?? "a caller"}`;
        case "social_posts":
          return `${(a.posts as unknown[])?.length ?? 0} ${a.platform ?? ""} posts`;
        case "log_work":
          return `log ${a.hours}h at ${a.name}`;
        case "clear_rota":
          return `cancel ${(a.jobs as unknown[])?.length ?? 0} jobs ${a.from} to ${a.to}`;
        case "email":
          return `email from ${a.name ?? "someone"}: ${a.subject ?? ""}`;
        case "enquiry":
          return `enquiry from ${a.name ?? "someone"}`;
        default:
          return null;
      }
    })
    .filter(Boolean);
  const text =
    row.content +
    (cards.length
      ? `\n[Cards shown: ${cards.join("; ")}${(row.actions ?? []).some((a) => a.done) ? " — some already used" : ""}]`
      : "");
  const name =
    row.helper === "room" && row.author === "helper" && row.speaker && row.speaker in HELPERS
      ? `${HELPERS[row.speaker as HelperId].name}: `
      : "";
  return { role: row.author === "owner" ? "user" : "assistant", content: name + text };
}

Deno.serve(
  serveJson(async (request) => {
    const caller = await requireUser(request);
    const input = (await request.json().catch(() => ({}))) as Input;
    const action = clean(input.action, 20) || "threads";
    const admin = adminClient();
    const userId = caller.userId;

    switch (action) {
      case "threads": {
        const threads = await Promise.all(
          IDS.map(async (helper) => {
            const [{ data: last }, { count }] = await Promise.all([
              admin
                .from("team_messages")
                .select(MESSAGE_FIELDS)
                .eq("user_id", userId)
                .eq("helper", helper)
                .order("created_at", { ascending: false })
                .limit(1)
                .maybeSingle(),
              admin
                .from("team_messages")
                .select("id", { count: "exact", head: true })
                .eq("user_id", userId)
                .eq("helper", helper)
                .eq("author", "helper")
                .is("read_at", null),
            ]);
            return { helper, last: last ?? null, unread: count ?? 0 };
          }),
        );
        return json({ threads });
      }

      case "messages": {
        const helper = helperOf(input.helper);
        const { data, error } = await admin
          .from("team_messages")
          .select(MESSAGE_FIELDS)
          .eq("user_id", userId)
          .eq("helper", helper)
          .order("created_at", { ascending: false })
          .limit(80);
        if (error) throw error;
        return json({ messages: (data ?? []).reverse() });
      }

      case "send": {
        const helper = helperOf(input.helper);
        const text = clean(input.text, 2_000);
        if (!text) throw new Error("Say something first");
        const apiKey = aiKeyOrNull();
        if (!apiKey) return json({ error: aiKeyMissingMessage() }, 503);

        const { data: mine, error: ownerError } = await admin
          .from("team_messages")
          .insert({
            user_id: userId,
            helper,
            author: "owner",
            content: text,
            read_at: new Date().toISOString(),
          })
          .select(MESSAGE_FIELDS)
          .single();
        if (ownerError) throw ownerError;

        const { data: earlier } = await admin
          .from("team_messages")
          .select(MESSAGE_FIELDS)
          .eq("user_id", userId)
          .eq("helper", helper)
          .order("created_at", { ascending: false })
          .limit(20);
        const history = ((earlier ?? []) as TeamRow[]).reverse().map(turnOf);

        let segments: { speaker: string; text: string; actions: Action[] }[];
        try {
          const result = await runChat({
            supabase: caller.supabase,
            userId,
            apiKey,
            device: input.device ?? {},
            helper,
            history,
          });
          segments = result.segments;
        } catch (error) {
          segments = [
            {
              speaker: helper === "room" ? "sage" : helper,
              text: `Sorry, I couldn't do that just now: ${error instanceof Error ? error.message : String(error)}`,
              actions: [],
            },
          ];
        }
        const now = Date.now();
        const { data: theirs, error: replyError } = await admin
          .from("team_messages")
          .insert(
            segments.map((segment, index) => ({
              user_id: userId,
              helper,
              author: "helper",
              speaker: segment.speaker,
              content: segment.text,
              actions: segment.actions,
              read_at: new Date().toISOString(),
              // Keep the teammates' lines in the order they spoke.
              created_at: new Date(now + index).toISOString(),
            })),
          )
          .select(MESSAGE_FIELDS);
        if (replyError) throw replyError;
        const replies = ((theirs ?? []) as TeamRow[]).sort((x, y) =>
          x.created_at.localeCompare(y.created_at),
        );
        return json({ sent: mine, reply: replies[0] ?? null, replies });
      }

      case "read": {
        const helper = helperOf(input.helper);
        await admin
          .from("team_messages")
          .update({ read_at: new Date().toISOString() })
          .eq("user_id", userId)
          .eq("helper", helper)
          .is("read_at", null);
        return json({ ok: true });
      }

      case "waiting": {
        const { data, error } = await admin
          .from("team_messages")
          .select(MESSAGE_FIELDS)
          .eq("user_id", userId)
          .eq("author", "helper")
          .is("read_at", null)
          .order("created_at", { ascending: false })
          .limit(10);
        if (error) throw error;
        return json({ messages: data ?? [] });
      }

      case "check": {
        const apiKey = aiKeyOrNull();
        if (!apiKey) return json({ error: aiKeyMissingMessage() }, 503);
        const posted = await runUpdates({
          supabase: caller.supabase,
          userId,
          apiKey,
          device: input.device ?? {},
        });
        return json({ messages: posted });
      }

      case "voice": {
        // The owner's voice and rules for posts: read it, or replace it.
        if (typeof input.voice === "string") {
          const { error } = await caller.supabase
            .from("settings")
            .update({ social_voice: input.voice.trim() ? input.voice.slice(0, VOICE_MAX) : null })
            .eq("user_id", userId);
          if (error) throw error;
        }
        return json(await loadVoiceInfo(caller.supabase, userId));
      }

      case "notes": {
        // The shared team notes: list them, or add, change or delete one.
        const op = clean(input.op, 10);
        const id = clean(input.id, 64);
        const content = clean(input.content, 300).replace(/\s+/g, " ");
        if (op === "delete" && id) {
          const { error } = await admin
            .from("team_notes")
            .delete()
            .eq("user_id", userId)
            .eq("id", id);
          if (error) throw error;
        } else if (op === "save" && content) {
          const { error } = id
            ? await admin
                .from("team_notes")
                .update({ content, updated_at: new Date().toISOString() })
                .eq("user_id", userId)
                .eq("id", id)
            : await admin
                .from("team_notes")
                .insert({ user_id: userId, content, saved_by: "owner" });
          if (error) throw error;
        }
        const { data, error } = await admin
          .from("team_notes")
          .select("id, content, saved_by, created_at")
          .eq("user_id", userId)
          .order("created_at", { ascending: true });
        if (error) throw error;
        return json({ notes: data ?? [] });
      }

      case "reminders": {
        // General reminders: list the open ones, or add, change, tick off or delete one.
        const op = clean(input.op, 10);
        const id = clean(input.id, 64);
        const now = new Date();
        if (op === "delete" && id) {
          const { error } = await admin
            .from("owner_reminders")
            .delete()
            .eq("user_id", userId)
            .eq("id", id);
          if (error) throw error;
        } else if (op === "done" && id) {
          const { data: row, error } = await admin
            .from("owner_reminders")
            .select("id, due_at, repeat")
            .eq("user_id", userId)
            .eq("id", id)
            .maybeSingle();
          if (error) throw error;
          if (row) {
            // A repeating reminder moves on to its next time; a one-off is done.
            const next = row.due_at
              ? nextDue(new Date(row.due_at), cleanRepeat(row.repeat), now)
              : null;
            const patch = next
              ? { due_at: next.toISOString(), notified_at: null, updated_at: now.toISOString() }
              : { done_at: now.toISOString(), updated_at: now.toISOString() };
            const { error: e2 } = await admin
              .from("owner_reminders")
              .update(patch)
              .eq("user_id", userId)
              .eq("id", id);
            if (e2) throw e2;
          }
        } else if (op === "save") {
          const text = clean(input.text, 200).replace(/\s+/g, " ");
          if (!text) return json({ error: "Write what to remember." }, 400);
          const dueAt = cleanDue(input.due_at);
          const repeat = dueAt ? cleanRepeat(input.repeat) : "none";
          const fields = {
            text,
            due_at: dueAt,
            repeat,
            notified_at: null,
            updated_at: now.toISOString(),
          };
          const { error } = id
            ? await admin.from("owner_reminders").update(fields).eq("user_id", userId).eq("id", id)
            : await admin.from("owner_reminders").insert({
                ...fields,
                user_id: userId,
                source: input.source === "telegram" ? "telegram" : "app",
              });
          if (error) throw error;
        }
        const { data, error } = await admin
          .from("owner_reminders")
          .select("id, text, due_at, repeat, source, created_at")
          .eq("user_id", userId)
          .is("done_at", null)
          .order("due_at", { ascending: true, nullsFirst: false })
          .order("created_at", { ascending: true })
          .limit(200);
        if (error) throw error;
        return json({ reminders: data ?? [] });
      }

      case "activity": {
        // What the Telegram assistant changed in the last week, newest first.
        const since = new Date(Date.now() - 7 * 24 * 3600_000).toISOString();
        const { data, error } = await admin
          .from("assistant_activity")
          .select("id, source, content, created_at")
          .eq("user_id", userId)
          .gte("created_at", since)
          .order("created_at", { ascending: false })
          .limit(200);
        if (error) throw error;
        return json({ activity: data ?? [] });
      }

      case "learn": {
        // The owner changed a drafted reply before sending it: is there a lasting
        // preference in the change? Returns a rule to offer, or "" for none.
        // Nothing is saved here; the app saves it as a team note if they tap.
        const original = clean(input.original, 4000);
        const edited = clean(input.edited, 4000);
        if (!editWorthLearning(original, edited)) return json({ rule: "" });
        const apiKey = aiKeyOrNull();
        if (!apiKey) return json({ rule: "" });
        const kind = clean(input.kind, 40) || "reply";
        // Only asked for when the owner taps "Learn from my changes", and with
        // customers' names and contact details taken out first.
        const { data: people } = await caller.supabase.from("clients").select("name").limit(2000);
        const names = customerNames((people ?? []).map((p) => String(p.name ?? "")));
        try {
          const result = await completeJson(
            apiKey,
            LEARN_SYSTEM,
            `Kind of message: ${kind}\n\nDraft:\n${redactCustomer(original, names)}\n\nWhat the owner sent:\n${redactCustomer(edited, names)}`,
            { temperature: 0.2, maxTokens: 200, label: "Learn" },
          );
          return json({ rule: cleanRule(result.rule) });
        } catch (error) {
          console.error("Learn failed:", (error as Error).message);
          return json({ rule: "" });
        }
      }

      case "done": {
        const id = clean(input.id, 64);
        const index = Math.round(Number(input.index));
        const { data: row } = await admin
          .from("team_messages")
          .select("actions")
          .eq("user_id", userId)
          .eq("id", id)
          .maybeSingle();
        if (!row) throw new Error("That message isn't there any more.");
        const actions = (row.actions ?? []) as Action[];
        if (index >= 0 && index < actions.length)
          actions[index] = { ...actions[index], done: true };
        await admin.from("team_messages").update({ actions }).eq("user_id", userId).eq("id", id);
        return json({ ok: true });
      }
    }
    throw new Error(`Unknown action: ${action}`);
  }),
);
