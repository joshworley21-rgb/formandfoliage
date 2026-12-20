// Opens an invoice from the link sent by WhatsApp or text. Public (the client
// has no account): the long random token in the link is what lets them in, and
// it opens that one invoice only.
//
// On the business's own address (setup-invoice-link.sh), the link opens the
// PDF: the server marks those requests with X-Invoice-Page, and the page it
// gets sends the person straight on to the PDF (link previews still see the
// page, so WhatsApp shows its card). The PDF carries a "copy our bank details"
// button back to the page at #pay, where each detail has a Copy button. Old
// links straight to Supabase still open the PDF, as they always did.
//
//   ?t=TOKEN            the page (own address) or the PDF (Supabase address)
//   ?t=TOKEN&pdf=1      the PDF
//   ?og=1               the picture shown above the link in WhatsApp
//
// Opens by the client are recorded (not link previews by WhatsApp and the like)
// so the app and the bot can tell "seen it" from "hasn't opened it".
import { adminClient } from "../_shared/supabase.ts";
import { cleanShareToken } from "../_shared/share-token.ts";
import {
  isPreviewBot,
  notFoundPage,
  parseBankDetails,
  payPageUrl,
  renderInvoicePage,
} from "../_shared/invoice-page.ts";
import { addCopyBankLink } from "../_shared/invoice-pdf-link.ts";
import { invoiceCardPng } from "./card.ts";

function notFound(page: boolean): Response {
  return page
    ? new Response(notFoundPage(), {
        status: 404,
        headers: { "Content-Type": "text/html; charset=utf-8", "X-Robots-Tag": "noindex" },
      })
    : new Response("This invoice link isn't working. Please ask for a new one.", {
        status: 404,
        headers: { "Content-Type": "text/plain; charset=utf-8" },
      });
}

function linkBase(request: Request, url: URL): string {
  return (
    (Deno.env.get("INVOICE_LINK_BASE") ?? "").trim().replace(/\/+$/, "") ||
    `https://${request.headers.get("x-forwarded-host") ?? url.host}`
  );
}

function ukToday(): string {
  return new Intl.DateTimeFormat("en-CA", { timeZone: "Europe/London" }).format(new Date());
}

Deno.serve(async (request) => {
  const url = new URL(request.url);
  const wantsPage =
    request.headers.get("x-invoice-page") === "1" && url.searchParams.get("pdf") !== "1";
  if (request.method !== "GET" && request.method !== "HEAD") return notFound(wantsPage);

  if (url.searchParams.get("og") === "1") {
    return new Response(invoiceCardPng(), {
      headers: { "Content-Type": "image/png", "Cache-Control": "public, max-age=86400" },
    });
  }

  const token = cleanShareToken(url.searchParams.get("t"));
  if (!token) return notFound(wantsPage);

  const admin = adminClient();
  const { data: invoice } = await admin
    .from("invoices")
    .select(
      "id, user_id, client_id, number, total, received, subtotal, vat_amount, status, issue_date, due_date, period_start",
    )
    .eq("share_token", token)
    .maybeSingle();
  if (!invoice) return notFound(wantsPage);

  const counts = request.method === "GET" && !isPreviewBot(request.headers.get("user-agent"));
  const record = (view: boolean, pdf: boolean) =>
    counts
      ? admin
          .rpc("invoice_link_opened", { _id: invoice.id, _view: view, _pdf: pdf })
          .then(({ error }) => error && console.error("invoice_link_opened", error.message))
      : Promise.resolve();

  if (wantsPage) {
    const [{ data: items }, { data: client }, { data: settings }, { data: saved }] =
      await Promise.all([
        admin
          .from("invoice_items")
          .select("description, item_date, amount, grouped")
          .eq("invoice_id", invoice.id)
          .order("item_date", { ascending: true, nullsFirst: false }),
        admin.from("clients").select("name").eq("id", invoice.client_id).maybeSingle(),
        admin
          .from("settings")
          .select("business_name, phone, email, bank_details")
          .eq("user_id", invoice.user_id)
          .maybeSingle(),
        admin.storage
          .from("invoices")
          .list(invoice.user_id, { search: `${invoice.id}.pdf`, limit: 1 }),
      ]);
    const base = linkBase(request, url);
    const html = renderInvoicePage({
      base,
      token,
      business: {
        name: settings?.business_name || "JW Garden Services",
        phone: settings?.phone,
        email: settings?.email,
        bank: settings?.bank_details,
      },
      clientName: client?.name ?? "",
      invoice,
      items: items ?? [],
      today: ukToday(),
      opensPdf: (saved ?? []).some((f) => f.name === `${invoice.id}.pdf`),
    });
    await record(true, false);
    return new Response(html, {
      headers: {
        "Content-Type": "text/html; charset=utf-8",
        "Cache-Control": "private, no-store",
        "X-Robots-Tag": "noindex",
      },
    });
  }

  const { data: file } = await admin.storage
    .from("invoices")
    .download(`${invoice.user_id}/${invoice.id}.pdf`);
  if (!file) return notFound(false);

  // From the page: a download. From an old link: the first look as well.
  await record(url.searchParams.get("pdf") !== "1", true);
  const name = String(invoice.number || "invoice").replace(/[^A-Za-z0-9_-]/g, "") || "invoice";

  // The copy-bank-details button, while there's something to pay and a page to
  // copy from (the page needs the business's own address to show as a page).
  let body: Uint8Array = new Uint8Array(await file.arrayBuffer());
  const ownAddress = (Deno.env.get("INVOICE_LINK_BASE") ?? "").trim();
  if (ownAddress && invoice.status !== "paid") {
    const { data: settings } = await admin
      .from("settings")
      .select("bank_details")
      .eq("user_id", invoice.user_id)
      .maybeSingle();
    if (parseBankDetails(settings?.bank_details).length) {
      body = await addCopyBankLink(body, payPageUrl(linkBase(request, url), token));
    }
  }
  return new Response(body as Uint8Array<ArrayBuffer>, {
    headers: {
      "Content-Type": "application/pdf",
      "Content-Disposition": `inline; filename="${name}.pdf"`,
      "Cache-Control": "private, no-store",
      "X-Robots-Tag": "noindex",
    },
  });
});
