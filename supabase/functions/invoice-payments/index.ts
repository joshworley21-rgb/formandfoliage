import { adminClient, requireUser } from "../_shared/supabase.ts";
import { json, serveJson } from "../_shared/http.ts";

Deno.serve(
  serveJson(async (request) => {
    const { userId, supabase } = await requireUser(request);
    const body = await request.json();
    if (body.action === "link" || body.action === "revoke") {
      const { data: bill } = await supabase
        .from("invoices")
        .select("id")
        .eq("user_id", userId)
        .eq("id", body.invoiceId)
        .in("status", ["sent", "paid"])
        .single();
      if (!bill) throw new Error("Invoice unavailable");
      const links = adminClient().from("invoice_links");
      if (body.action === "revoke") {
        const { error } = await links.delete().eq("invoice_id", bill.id);
        if (error) throw error;
        return json({ ok: true });
      }
      const origin = new URL(Deno.env.get("INVOICE_PORTAL_ORIGIN") || "");
      if (origin.protocol !== "https:") throw new Error("Set the portal address");
      const key = crypto.randomUUID();
      const { error } = await links.upsert({
        invoice_id: bill.id,
        link_key: key,
        expires_at: new Date(Date.now() + 7 * 86400000).toISOString(),
      });
      if (error) throw error;
      return json({ url: origin.origin + "/invoice#" + key });
    }
    if (
      body.action !== "record" ||
      !Number.isSafeInteger(body.pence) ||
      body.pence <= 0 ||
      !Number.isSafeInteger(body.expectedPence) ||
      !body.requestId ||
      !body.invoiceId
    ) {
      throw new Error("Check the payment details");
    }
    const { data, error } = await adminClient().rpc("apply_receipt", {
      p_user: userId,
      p_invoice: body.invoiceId,
      p_request: body.requestId,
      p_amount: body.pence / 100,
      p_expected: body.expectedPence / 100,
    });
    if (error) throw error;
    return json({ remaining: data });
  }),
);
