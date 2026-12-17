// A short snapshot of the business that goes at the top of every helper's
// instructions, so they answer from the facts straight away instead of
// spending a tool call (and a request from the free AI allowance) to look up
// today's jobs or who owes money.
//
// Every part is optional: a query that fails is left out, never fatal.

import { weekFrom, workingWeekLine } from "./working-week.ts";
import { type SupabaseClient } from "./supabase.ts";
import { money, quotesToChase } from "./secretary.ts";
import { addDays, londonDate, londonTime } from "./chat.ts";

type JobRow = {
  starts_at: string;
  duration_minutes: number | null;
  status: string | null;
  clients?: { name?: string } | { name?: string }[] | null;
};

function nameOf(row: { clients?: unknown }): string {
  const c = row.clients as { name?: string } | { name?: string }[] | null | undefined;
  return (Array.isArray(c) ? c[0]?.name : c?.name) ?? "a client";
}

function plural(n: number, one: string, many = `${one}s`): string {
  return `${n} ${n === 1 ? one : many}`;
}

async function jobsLine(supabase: SupabaseClient, today: string): Promise<string[]> {
  const { data, error } = await supabase
    .from("scheduled_jobs")
    .select("starts_at, duration_minutes, status, clients(name)")
    .gte("starts_at", `${addDays(today, -1)}T00:00:00Z`)
    .lte("starts_at", `${addDays(today, 2)}T23:59:59Z`)
    .order("starts_at", { ascending: true })
    .limit(60);
  if (error) throw error;
  const live = ((data ?? []) as JobRow[]).filter(
    (job) => job.status !== "cancelled" && job.status !== "on_hold",
  );
  const on = (day: string) => live.filter((job) => londonDate(new Date(job.starts_at)) === day);
  const todayJobs = on(today);
  const tomorrow = on(addDays(today, 1));
  const lines = [
    todayJobs.length
      ? `Today: ${todayJobs.map((job) => `${londonTime(job.starts_at)} ${nameOf(job)}`).join(", ")}.`
      : "Today: no jobs booked.",
  ];
  lines.push(
    tomorrow.length
      ? `Tomorrow: ${plural(tomorrow.length, "job")}, first ${londonTime(tomorrow[0].starts_at)} ${nameOf(tomorrow[0])}.`
      : "Tomorrow: no jobs booked.",
  );
  return lines;
}

async function moneyLines(supabase: SupabaseClient, today: string): Promise<string[]> {
  const [invoices, visits] = await Promise.all([
    supabase
      .from("invoices")
      .select("status, total, due_date")
      .in("status", ["sent", "draft"])
      .limit(500),
    supabase
      .from("visits")
      .select("client_id, amount")
      .eq("billed", false)
      .is("invoice_id", null)
      .eq("missed", false)
      .limit(1000),
  ]);
  if (invoices.error) throw invoices.error;
  if (visits.error) throw visits.error;
  const rows = (invoices.data ?? []) as {
    status: string;
    total: number | null;
    due_date: string | null;
  }[];
  const sent = rows.filter((row) => row.status === "sent");
  const overdue = sent.filter((row) => row.due_date && row.due_date < today);
  const drafts = rows.filter((row) => row.status === "draft");
  const sum = (list: { total: number | null }[]) =>
    list.reduce((total, row) => total + Number(row.total ?? 0), 0);
  const lines = [
    sent.length
      ? `Owed: ${money(sum(sent))} on ${plural(sent.length, "invoice")}` +
        (overdue.length
          ? `, ${overdue.length} overdue (${money(sum(overdue))}).`
          : ", none overdue.")
      : "Owed: nothing outstanding.",
  ];
  if (drafts.length)
    lines.push(`Drafts not sent yet: ${plural(drafts.length, "invoice")}, ${money(sum(drafts))}.`);
  const unbilled = (visits.data ?? []) as { client_id: string; amount: number | null }[];
  const unbilledTotal = unbilled.reduce((total, row) => total + Number(row.amount ?? 0), 0);
  if (unbilledTotal > 0) {
    const clients = new Set(unbilled.map((row) => row.client_id)).size;
    lines.push(`Ready to bill: ${money(unbilledTotal)} across ${plural(clients, "client")}.`);
  }
  return lines;
}

async function salesLines(supabase: SupabaseClient): Promise<string[]> {
  const [enquiries, quotes] = await Promise.all([
    supabase
      .from("enquiries")
      .select("name")
      .eq("status", "new")
      .order("created_at", { ascending: false })
      .limit(20),
    quotesToChase(supabase),
  ]);
  if (enquiries.error) throw enquiries.error;
  const names = ((enquiries.data ?? []) as { name: string | null }[]).map(
    (row) => row.name || "someone",
  );
  const lines = [
    names.length
      ? `New enquiries: ${names.length} (${names.slice(0, 4).join(", ")}${names.length > 4 ? ", …" : ""}).`
      : "New enquiries: none.",
  ];
  if (quotes.length) {
    const oldest = quotes.reduce((a, b) => (a.daysWaiting >= b.daysWaiting ? a : b));
    lines.push(
      `Quotes waiting for an answer: ${quotes.length}, longest ${oldest.contactName} (${oldest.daysWaiting} days).`,
    );
  }
  return lines;
}

/** The snapshot as it appears in a helper's instructions; empty if nothing could be read. */
/** The working week and clients' preferred times, so the team plans around them. */
async function workingLines(supabase: SupabaseClient): Promise<string[]> {
  const [{ data: settings }, { data: clients }] = await Promise.all([
    supabase.from("settings").select("*").maybeSingle(),
    supabase.from("clients").select("*").eq("active", true),
  ]);
  return [
    workingWeekLine(
      weekFrom(settings as Record<string, unknown> | null),
      (clients ?? []) as { name: string; preferred_start?: string | null }[],
    ),
  ];
}

export async function businessBriefing(
  supabase: SupabaseClient,
  today = londonDate(),
): Promise<string> {
  const parts = await Promise.allSettled([
    jobsLine(supabase, today),
    moneyLines(supabase, today),
    salesLines(supabase),
    workingLines(supabase),
  ]);
  const lines = parts.flatMap((part) => {
    if (part.status === "fulfilled") return part.value;
    console.error("Briefing part unavailable:", part.reason?.message ?? part.reason);
    return [];
  });
  if (!lines.length) return "";
  return `Business right now (use these facts; call a tool only for more detail):
${lines.map((line) => `- ${line}`).join("\n")}`;
}
