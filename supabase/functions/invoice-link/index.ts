// A link to an invoice's PDF, for WhatsApp and texts. The app sends the PDF it
// rendered; it's kept where emailed invoices are kept, and the invoice gets a
// random token (once; the same link is reused after that). Without a PDF (the
// Telegram assistant's chase button) it links to the one already saved, if any.
import { requireUser } from "../_shared/supabase.ts";
import { json, serveJson } from "../_shared/http.ts";
import { invoiceViewUrl, newShareToken } from "../_shared/share-token.ts";

type Input = { invoiceId?: string; pdfBase64?: string };

Deno.serve(
  serveJson(async (request) => {
    const { userId, supabase } = await requireUser(request);
    const input = (await request.json()) as Input;
    if (!input?.invoiceId) throw new Error("invoiceId is required");

    const { data: invoice, error } = await supabase
      .from("invoices")
      .select("id, share_token, pdf_path")
      .eq("id", input.invoiceId)
      .single();
    if (error || !invoice) throw new Error("Invoice not found");

    const path = `${userId}/${invoice.id}.pdf`;
    if (input.pdfBase64) {
      const bytes = Uint8Array.from(atob(input.pdfBase64), (c) => c.charCodeAt(0));
      const { error: uploadError } = await supabase.storage
        .from("invoices")
        .upload(path, bytes, { contentType: "application/pdf", upsert: true });
      if (uploadError) throw new Error("Couldn't save the invoice PDF");
    } else if (!invoice.pdf_path && !invoice.share_token) {
      // Never emailed or shared from the app: there's no PDF to link to yet.
      return json({ url: null, reason: "Send or share it from the app once first." });
    }

    let token = invoice.share_token as string | null;
    if (!token) {
      token = newShareToken();
      const { error: saveError } = await supabase
        .from("invoices")
        .update({ share_token: token, pdf_path: path })
        .eq("id", invoice.id);
      if (saveError) throw new Error("Couldn't make the invoice link");
    }
    return json({
      url: invoiceViewUrl(
        Deno.env.get("SUPABASE_URL") ?? "",
        token,
        Deno.env.get("INVOICE_LINK_BASE"),
      ),
    });
  }),
);
