import { adminClient } from "../_shared/supabase.ts";
import { json, serveJson } from "../_shared/http.ts";

Deno.serve(
  serveJson(async (request) => {
    const { key } = await request.json();
    const unavailable = () =>
      json({ error: "This link is unavailable. Ask for a fresh invoice link." }, 404);
    if (typeof key !== "string" || !/^[a-f0-9-]{36}$/i.test(key)) return unavailable();
    const db = adminClient();
    const { data: link } = await db
      .from("invoice_links")
      .select("invoice_id")
      .eq("link_key", key)
      .gt("expires_at", new Date().toISOString())
      .maybeSingle();
    if (!link) return unavailable();
    const { data: bill } = await db
      .from("invoices")
      .select("number,issue_date,due_date,total,received,status")
      .eq("id", link.invoice_id)
      .in("status", ["sent", "paid"])
      .maybeSingle();
    if (!bill) return unavailable();
    const response = json({
      ...bill,
      balance:
        bill.status === "paid"
          ? 0
          : Math.max(0, Math.round((Number(bill.total) - Number(bill.received)) * 100) / 100),
    });
    response.headers.set("Cache-Control", "private, no-store");
    return response;
  }),
);
