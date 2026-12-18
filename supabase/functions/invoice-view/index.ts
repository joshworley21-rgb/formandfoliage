// Opens an invoice's PDF from the link sent by WhatsApp or text. Public (the
// client has no account): the long random token in the link is what lets them
// in, and it opens that one invoice only.
import { adminClient } from "../_shared/supabase.ts";
import { cleanShareToken } from "../_shared/share-token.ts";

function notFound(): Response {
  return new Response(
    "This invoice link isn't working. Please ask for a new one.",
    { status: 404, headers: { "Content-Type": "text/plain; charset=utf-8" } },
  );
}

Deno.serve(async (request) => {
  if (request.method !== "GET" && request.method !== "HEAD") return notFound();
  const token = cleanShareToken(new URL(request.url).searchParams.get("t"));
  if (!token) return notFound();

  const admin = adminClient();
  const { data: invoice } = await admin
    .from("invoices")
    .select("id, user_id, number")
    .eq("share_token", token)
    .maybeSingle();
  if (!invoice) return notFound();

  const { data: file } = await admin.storage
    .from("invoices")
    .download(`${invoice.user_id}/${invoice.id}.pdf`);
  if (!file) return notFound();

  const name = String(invoice.number || "invoice").replace(/[^A-Za-z0-9_-]/g, "") || "invoice";
  return new Response(file, {
    headers: {
      "Content-Type": "application/pdf",
      "Content-Disposition": `inline; filename="${name}.pdf"`,
      "Cache-Control": "private, no-store",
      "X-Robots-Tag": "noindex",
    },
  });
});
