// The Team's own initiative: what each helper posts without being asked.
//
//   Ivy    new email needing a reply, new website enquiries, missed calls,
//          each with a drafted reply or text-back (at most three drafts a run)
//   Rowan  once a day: quotes that have gone quiet, with nudges ready
//   Basil  once a day: invoices overdue
//   Sage   mornings: today's round; from 4pm: tomorrow's
//   Fern   once a week (from Thursday), if work was logged: two posts
//
// Run by the phone's background check (every 30 minutes or so) and when the
// Team tab opens. Each update has a dedupe key, and Ivy remembers what she has
// already mentioned in team_announced, so nothing is posted twice.

import { adminClient, type SupabaseClient } from "./supabase.ts";
import {
  draftEnquiryReply,
  loadProfile,
  money,
  quoteNudgeText,
  quotesToChase,
  writeSocialPosts,
} from "./secretary.ts";
import { draftEmailReply, loadConnection, syncInbox } from "./mailbox.ts";
import { type Action, addDays, type Device, type HelperId, londonDate, runTool } from "./chat.ts";

export const MESSAGE_FIELDS =
  "id, helper, author, speaker, content, actions, kind, urgent, read_at, created_at";

export type TeamRow = {
  id: string;
  helper: HelperId;
  author: "owner" | "helper";
  speaker: string | null;
  content: string;
  actions: Action[];
  kind: string;
  urgent: boolean;
  read_at: string | null;
  created_at: string;
};

const MAX_DRAFTS = 3;

function londonHour(): number {
  return Number(
    new Intl.DateTimeFormat("en-GB", {
      timeZone: "Europe/London",
      hour: "2-digit",
      hour12: false,
    }).format(new Date()),
  );
}

function londonWeekday(): number {
  // 1 = Monday … 7 = Sunday
  const name = new Intl.DateTimeFormat("en-GB", {
    timeZone: "Europe/London",
    weekday: "short",
  }).format(new Date());
  return ["Mon", "Tue", "Wed", "Thu", "Fri", "Sat", "Sun"].indexOf(name) + 1;
}

function isoWeek(date: string): string {
  const d = new Date(`${date}T12:00:00Z`);
  const day = (d.getUTCDay() + 6) % 7;
  d.setUTCDate(d.getUTCDate() - day + 3);
  const firstThursday = new Date(Date.UTC(d.getUTCFullYear(), 0, 4));
  const week =
    1 +
    Math.round(
      ((d.getTime() - firstThursday.getTime()) / 86_400_000 -
        3 +
        ((firstThursday.getUTCDay() + 6) % 7)) /
        7,
    );
  return `${d.getUTCFullYear()}-W${String(week).padStart(2, "0")}`;
}

function list(names: string[]): string {
  if (names.length <= 1) return names[0] ?? "";
  return `${names.slice(0, -1).join(", ")} and ${names[names.length - 1]}`;
}

/** Post a helper message; returns null when the dedupe key was already used. */
export async function postUpdate(
  userId: string,
  helper: HelperId,
  content: string,
  options: { actions?: Action[]; urgent?: boolean; dedupeKey?: string } = {},
): Promise<TeamRow | null> {
  const { data, error } = await adminClient()
    .from("team_messages")
    .insert({
      user_id: userId,
      helper,
      author: "helper",
      speaker: helper,
      content,
      actions: options.actions ?? [],
      kind: "update",
      urgent: options.urgent ?? false,
      dedupe_key: options.dedupeKey ?? null,
    })
    .select(MESSAGE_FIELDS)
    .maybeSingle();
  if (error) {
    if ((error as { code?: string }).code === "23505") return null; // already posted
    throw error;
  }
  return data as TeamRow | null;
}

async function posted(userId: string, key: string): Promise<boolean> {
  const { data } = await adminClient()
    .from("team_messages")
    .select("id")
    .eq("user_id", userId)
    .eq("dedupe_key", key)
    .maybeSingle();
  return Boolean(data);
}

async function announced(userId: string, refs: string[]): Promise<Set<string>> {
  if (refs.length === 0) return new Set();
  const { data } = await adminClient()
    .from("team_announced")
    .select("ref")
    .eq("user_id", userId)
    .in("ref", refs);
  return new Set((data ?? []).map((row) => row.ref));
}

async function markAnnounced(userId: string, refs: string[]): Promise<void> {
  if (refs.length === 0) return;
  await adminClient()
    .from("team_announced")
    .upsert(
      refs.map((ref) => ({ user_id: userId, ref })),
      { onConflict: "user_id,ref", ignoreDuplicates: true },
    );
}

type Ctx = { supabase: SupabaseClient; userId: string; apiKey: string; device: Device };

async function ivy(ctx: Ctx, out: TeamRow[]): Promise<void> {
  const { supabase, userId, apiKey } = ctx;
  const since = new Date(Date.now() - 3 * 86_400_000).toISOString();
  const connection = await loadConnection(userId);
  if (connection) {
    try {
      await syncInbox(supabase, userId, apiKey);
    } catch (error) {
      const message = error instanceof Error ? error.message : String(error);
      const row = await postUpdate(userId, "ivy", `I couldn't check your email: ${message}`, {
        dedupeKey: `ivy-mail-error-${londonDate()}`,
      });
      if (row) out.push(row);
    }
  }

  const { data: enquiries } = await supabase
    .from("enquiries")
    .select("id, name, created_at")
    .eq("status", "new")
    .gte("created_at", since)
    .order("created_at", { ascending: false })
    .limit(10);
  const { data: mail } = connection
    ? await adminClient()
        .from("mail_messages")
        .select("id, from_name, from_email, subject, urgency, category, client_id")
        .eq("user_id", userId)
        .eq("needs_reply", true)
        .is("replied_at", null)
        .gte("received_at", since)
        .order("received_at", { ascending: false })
        .limit(10)
    : { data: [] as Record<string, unknown>[] };
  const calls = (ctx.device.missedCalls ?? []).slice(0, 10);

  const refs = [
    ...(enquiries ?? []).map((e) => `enq:${e.id}`),
    ...(mail ?? []).map((m) => `mail:${m.id}`),
    ...calls.map((c) => `call:${c.key}`),
  ];
  const seen = await announced(userId, refs);
  const newEnquiries = (enquiries ?? []).filter((e) => !seen.has(`enq:${e.id}`));
  const newMail = (mail ?? []).filter((m) => !seen.has(`mail:${m.id}`));
  const newCalls = calls.filter((c) => !seen.has(`call:${c.key}`));
  if (!newEnquiries.length && !newMail.length && !newCalls.length) return;

  const actions: Action[] = [];
  const lines: string[] = [];
  let urgent = false;
  let drafts = 0;

  if (newEnquiries.length) {
    lines.push(
      `${newEnquiries.length} new website enquir${newEnquiries.length === 1 ? "y" : "ies"}: ${list(newEnquiries.map((e) => e.name))}.`,
    );
    for (const enquiry of newEnquiries) {
      if (drafts >= MAX_DRAFTS) break;
      try {
        const result = await draftEnquiryReply(supabase, apiKey, enquiry.id);
        if (result) {
          actions.push({ type: "enquiry_reply", draft: result.draft, contact: result.contact });
          if (result.draft.urgency === "high") urgent = true;
          drafts++;
        }
      } catch (error) {
        console.error("Ivy couldn't draft an enquiry reply:", error);
      }
    }
  }
  if (newMail.length) {
    const names = newMail.map((m) => String(m.from_name || m.from_email || "someone"));
    lines.push(
      `${newMail.length} email${newMail.length === 1 ? "" : "s"} need${newMail.length === 1 ? "s" : ""} a reply: ${list(names)}.`,
    );
    if (newMail.some((m) => m.urgency === "high")) urgent = true;
    for (const message of newMail) {
      if (drafts >= MAX_DRAFTS) break;
      try {
        const draft = await draftEmailReply(userId, supabase, apiKey, String(message.id));
        actions.push({
          type: "email_reply",
          emailId: draft.id,
          name: draft.from,
          email: draft.to,
          subject: draft.subject,
          body: draft.body,
          original: draft.original,
        });
        drafts++;
      } catch (error) {
        console.error("Ivy couldn't draft an email reply:", error);
      }
    }
  }
  if (newCalls.length) {
    lines.push(
      `Missed call${newCalls.length === 1 ? "" : "s"} from ${list(newCalls.map((c) => c.who))}.`,
    );
    if (newCalls.some((c) => c.isClient)) urgent = true;
    const template =
      ctx.device.textBackTemplate ||
      "Hi, sorry I missed your call — I'm out on a job. I'll ring you back as soon as I'm free.";
    for (const call of newCalls.slice(0, 3)) {
      actions.push({
        type: "text_back",
        callKey: call.key,
        who: call.who,
        phone: call.number,
        body: template,
      });
    }
  }
  const total = newEnquiries.length + newMail.length;
  if (drafts > 0)
    lines.push(drafts === total ? "Replies are drafted below." : `I've drafted ${drafts} below.`);

  const row = await postUpdate(userId, "ivy", lines.join("\n"), { actions, urgent });
  if (row) out.push(row);
  await markAnnounced(
    userId,
    refs.filter((ref) => !seen.has(ref)),
  );
}

async function rowan(ctx: Ctx, out: TeamRow[]): Promise<void> {
  const key = `rowan-quotes-${londonDate()}`;
  if (await posted(ctx.userId, key)) return;
  const quotes = await quotesToChase(ctx.supabase);
  if (!quotes.length) return;
  const profile = await loadProfile(ctx.supabase, ctx.userId);
  const actions: Action[] = quotes.slice(0, 3).map((quote) => ({
    type: "quote_nudge",
    quoteId: quote.id,
    number: quote.number,
    name: quote.contactName,
    email: quote.contactEmail,
    phone: quote.contactPhone,
    subject: `Your quote ${quote.number}`,
    body: quoteNudgeText(quote, profile),
  }));
  const names = quotes.map((q) => `${q.contactName} (${money(q.total)}, ${q.daysWaiting} days)`);
  const content =
    `${quotes.length} quote${quotes.length === 1 ? " has" : "s have"} gone quiet: ${list(names)}. ` +
    "Nudges are ready below.";
  const row = await postUpdate(ctx.userId, "rowan", content, { actions, dedupeKey: key });
  if (row) out.push(row);
}

async function basil(ctx: Ctx, out: TeamRow[]): Promise<void> {
  const key = `basil-money-${londonDate()}`;
  if (await posted(ctx.userId, key)) return;
  const rows = (await runTool("unpaid_invoices", {}, { ...ctx, actions: [] })) as {
    number: string;
    client: string;
    total: string;
    overdue: boolean;
  }[];
  const overdue = (Array.isArray(rows) ? rows : []).filter((r) => r.overdue);
  if (!overdue.length) return;
  const content =
    `${overdue.length} invoice${overdue.length === 1 ? " is" : "s are"} overdue: ` +
    `${list(overdue.slice(0, 5).map((r) => `${r.client} ${r.total}`))}${overdue.length > 5 ? " and more" : ""}.`;
  const row = await postUpdate(ctx.userId, "basil", content, {
    actions: [{ type: "open", screen: "invoices", label: "Open invoices" }],
    dedupeKey: key,
  });
  if (row) out.push(row);
}

async function sage(ctx: Ctx, out: TeamRow[]): Promise<void> {
  const hour = londonHour();
  const today = londonDate();
  const which = hour >= 16 ? "tomorrow" : hour < 11 ? "today" : null;
  if (!which) return;
  const key = `sage-${which}-${today}`;
  if (await posted(ctx.userId, key)) return;
  const result = (await runTool("schedule", { day: which }, { ...ctx, actions: [] })) as {
    day: string;
    jobs: { time: string; client: string }[];
  };
  const jobs = result?.jobs ?? [];
  const content = jobs.length
    ? `${which === "today" ? "Today" : "Tomorrow"}: ${jobs.length} job${jobs.length === 1 ? "" : "s"}. ` +
      jobs.map((j) => `${j.time} ${j.client}`).join(", ") +
      "."
    : `Nothing on the rota ${which === "today" ? "today" : "tomorrow"}.`;
  const row = await postUpdate(ctx.userId, "sage", content, {
    actions: [{ type: "open", screen: "schedule", label: "Open the rota" }],
    dedupeKey: key,
  });
  if (row) out.push(row);
}

async function fern(ctx: Ctx, out: TeamRow[]): Promise<void> {
  if (londonWeekday() < 4) return;
  const today = londonDate();
  const key = `fern-week-${isoWeek(today)}`;
  if (await posted(ctx.userId, key)) return;
  const { count } = await ctx.supabase
    .from("visits")
    .select("id", { count: "exact", head: true })
    .gte("visit_date", addDays(today, -7));
  if (!count) return;
  const result = await writeSocialPosts(ctx.supabase, ctx.apiKey, ctx.userId, "instagram", 2, "");
  const row = await postUpdate(
    ctx.userId,
    "fern",
    `You logged ${count} visit${count === 1 ? "" : "s"} this week, so I've written ${result.posts.length} Instagram posts from them. Add a photo and share when you're ready.`,
    {
      actions: [{ type: "social_posts", platform: result.platform, posts: result.posts }],
      dedupeKey: key,
    },
  );
  if (row) out.push(row);
}

/** Everything the team wants to tell the owner since the last check. */
export async function runUpdates(ctx: Ctx): Promise<TeamRow[]> {
  const out: TeamRow[] = [];
  for (const [name, job] of [
    ["ivy", ivy],
    ["rowan", rowan],
    ["basil", basil],
    ["sage", sage],
    ["fern", fern],
  ] as const) {
    try {
      await job(ctx, out);
    } catch (error) {
      console.error(`${name}'s update failed:`, error);
    }
  }
  return out;
}
