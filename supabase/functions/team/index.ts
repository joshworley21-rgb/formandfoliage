// The Team tab: a chat thread per helper and the Team room.
//
//   threads   each thread's last message and unread count
//   messages  { helper } a thread, oldest first
//   send      { helper, text, device } post the owner's message, get the reply
//   read      { helper } mark a thread's helper messages read
//   waiting   unread helper messages across threads (the Today screen)
//   check     { device } run the team's own updates; returns what is new
//   done      { id, index } mark a card used
//
// Messages are stored per owner (service role, filtered by the caller's id).
// Nothing here sends email, texts or posts.

import { json, serveJson } from "../_shared/http.ts";
import { adminClient, requireUser } from "../_shared/supabase.ts";
import { clean } from "../_shared/secretary.ts";
import {
  type Action,
  type ChatTurn,
  type Device,
  HELPERS,
  type HelperId,
  runChat,
} from "../_shared/chat.ts";
import { MESSAGE_FIELDS, runUpdates, type TeamRow } from "../_shared/team.ts";

type Input = {
  action?: string;
  helper?: string;
  text?: string;
  device?: Device;
  id?: string;
  index?: number;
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
  return { role: row.author === "owner" ? "user" : "assistant", content: text };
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
        const apiKey = Deno.env.get("OPENAI_API_KEY");
        if (!apiKey) return json({ error: "OPENAI_API_KEY is not set for this project" }, 503);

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

        let reply: string;
        let actions: Action[] = [];
        let speaker: string = helper;
        try {
          const result = await runChat({
            supabase: caller.supabase,
            userId,
            apiKey,
            device: input.device ?? {},
            helper,
            history,
          });
          reply = result.reply;
          actions = result.actions;
          speaker = result.speaker;
        } catch (error) {
          reply = `Sorry, I couldn't do that just now: ${error instanceof Error ? error.message : String(error)}`;
        }
        const { data: theirs, error: replyError } = await admin
          .from("team_messages")
          .insert({
            user_id: userId,
            helper,
            author: "helper",
            speaker,
            content: reply,
            actions,
            read_at: new Date().toISOString(),
          })
          .select(MESSAGE_FIELDS)
          .single();
        if (replyError) throw replyError;
        return json({ sent: mine, reply: theirs });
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
        const apiKey = Deno.env.get("OPENAI_API_KEY");
        if (!apiKey) return json({ error: "OPENAI_API_KEY is not set for this project" }, 503);
        const posted = await runUpdates({
          supabase: caller.supabase,
          userId,
          apiKey,
          device: input.device ?? {},
        });
        return json({ messages: posted });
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
