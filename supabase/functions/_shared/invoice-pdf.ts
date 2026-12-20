// An invoice PDF drawn on the server, for when there's no phone to draw it: the
// Telegram assistant's Send button. A copy of the app's layout in
// native-android/.../ui/invoices/InvoicePdf.kt (A4 at 72 points per inch, the
// same positions, sizes and colours), so a client can't tell which one made
// it. Keep the two in step.
//
// pdf-lib's standard Helvetica only has the Windows-1252 characters, which
// covers £, —, ², ’ and accents; anything else is swapped for a near match.
import {
  PDFDocument,
  type PDFFont,
  type PDFImage,
  type PDFPage,
  rgb,
  StandardFonts,
} from "npm:pdf-lib@1.17.1";
import type { SupabaseClient } from "./supabase.ts";

export type PdfInvoice = {
  number: string;
  issue_date: string;
  due_date: string | null;
  subtotal: number;
  vat_amount: number;
  total: number;
  notes: string | null;
};

export type PdfItem = {
  item_date: string | null;
  description: string;
  quantity: number;
  unit_price: number;
  amount: number;
  grouped: boolean;
};

export type PdfData = {
  invoice: PdfInvoice;
  items: PdfItem[];
  client: { name: string; address: string | null; billing_mode: string | null };
  business: {
    name: string | null;
    address: string | null;
    phone: string | null;
    email: string | null;
    payment_terms: string | null;
    bank_details: string | null;
    vat_registered: boolean;
  };
  logo?: Uint8Array | null; // PNG or JPEG
};

const PAGE_WIDTH = 595;
const PAGE_HEIGHT = 842;
const MARGIN = 44;
const FOOTER_SPACE = 34;

const c = (r: number, g: number, b: number) => rgb(r / 255, g / 255, b / 255);
const PRIMARY = c(47, 107, 65);
const MUTED = c(98, 114, 106);
const DARK = c(20, 35, 27);
const RULE = c(226, 231, 221);
const BAND = c(238, 242, 234);

const MONTHS = ["Jan", "Feb", "Mar", "Apr", "May", "Jun", "Jul", "Aug", "Sep", "Oct", "Nov", "Dec"];

function parts(iso: string | null | undefined): [number, number, number] | null {
  const m = /^(\d{4})-(\d{2})-(\d{2})/.exec(iso ?? "");
  return m ? [Number(m[1]), Number(m[2]), Number(m[3])] : null;
}

/** "4 Dec 2026" */
export function dateText(iso: string | null | undefined): string {
  const p = parts(iso);
  return p ? `${p[2]} ${MONTHS[p[1] - 1]} ${p[0]}` : (iso ?? "");
}

function dayMonth(iso: string | null | undefined): string {
  const p = parts(iso);
  return p ? `${p[2]} ${MONTHS[p[1] - 1]}` : "";
}

export function moneyText(n: number): string {
  const v = Math.round((Number(n) || 0) * 100) / 100;
  const s = Math.abs(v).toLocaleString("en-GB", {
    minimumFractionDigits: 2,
    maximumFractionDigits: 2,
  });
  return `${v < 0 ? "-" : ""}£${s}`;
}

function quantityText(q: number): string {
  return q % 1 === 0 ? String(q) : q.toFixed(2);
}

const LEADING_NOTE = /^\s*(completed by voice|filled in by voice|logged by voice)/i;

/** As InvoiceLines.customerText: old lines may say how the visit was logged. */
export function customerText(description: string, fixedPrice: boolean): string {
  return description.replace(
    LEADING_NOTE,
    fixedPrice ? "Garden maintenance visit" : "Garden maintenance",
  );
}

const SWAPS: Record<string, string> = {
  "\u2010": "-",
  "\u2011": "-",
  "\u2012": "-",
  "\u2212": "-",
  "\u00a0": " ",
  "\u2009": " ",
  "\u202f": " ",
  "\u2192": "->",
  "\u2713": "",
  "\u2714": "",
};

/** Text Helvetica can draw: Windows-1252 only. */
export function drawable(text: string, font: PDFFont): string {
  let out = "";
  for (const ch of String(text ?? "").normalize("NFC")) {
    const swapped = SWAPS[ch] ?? ch;
    try {
      font.encodeText(swapped);
      out += swapped;
    } catch {
      const plain = swapped.normalize("NFD").replace(/[\u0300-\u036f]/g, "");
      try {
        font.encodeText(plain);
        out += plain;
      } catch {
        out += "?";
      }
    }
  }
  return out;
}

export async function renderInvoicePdf(d: PdfData): Promise<Uint8Array> {
  const doc = await PDFDocument.create();
  doc.setTitle(`Invoice ${d.invoice.number}`);
  doc.setProducer(d.business.name || "Form & Foliage");
  const regular = await doc.embedFont(StandardFonts.Helvetica);
  const bold = await doc.embedFont(StandardFonts.HelveticaBold);

  let logo: PDFImage | null = null;
  if (d.logo && d.logo.length > 8) {
    try {
      const png = d.logo[0] === 0x89 && d.logo[1] === 0x50;
      logo = png ? await doc.embedPng(d.logo) : await doc.embedJpg(d.logo);
    } catch {
      logo = null; // an unreadable logo mustn't stop the invoice
    }
  }

  type Style = { font: PDFFont; size: number; color: ReturnType<typeof rgb> };
  const title: Style = { font: bold, size: 17, color: DARK };
  const heading: Style = { font: bold, size: 13, color: DARK };
  const label: Style = { font: bold, size: 8.5, color: PRIMARY };
  const body: Style = { font: regular, size: 9.5, color: DARK };
  const small: Style = { font: regular, size: 8.5, color: MUTED };
  const mono: Style = body;

  const businessName = d.business.name || "Form & Foliage";
  const right = PAGE_WIDTH - MARGIN;
  let pageNumber = 1;
  let page: PDFPage = doc.addPage([PAGE_WIDTH, PAGE_HEIGHT]);
  let y = MARGIN;

  // y runs down the page, as on the phone; pdf-lib's runs up.
  const at = (top: number) => PAGE_HEIGHT - top;
  const width = (text: string, s: Style) =>
    s.font.widthOfTextAtSize(drawable(text, s.font), s.size);
  const text = (t: string, x: number, top: number, s: Style) =>
    page.drawText(drawable(t, s.font), {
      x,
      y: at(top),
      size: s.size,
      font: s.font,
      color: s.color,
    });
  const textRight = (t: string, rx: number, top: number, s: Style) =>
    text(t, rx - width(t, s), top, s);
  const line = (x1: number, top: number, x2: number) =>
    page.drawLine({
      start: { x: x1, y: at(top) },
      end: { x: x2, y: at(top) },
      thickness: 1,
      color: RULE,
    });

  const paragraph = (
    t: string,
    x: number,
    startY: number,
    maxWidth: number,
    s: Style,
    lh: number,
  ) => {
    let yy = startY;
    for (const para of String(t).split("\n")) {
      const words = para.trim().split(/\s+/).filter(Boolean);
      if (!words.length) {
        yy += lh;
        continue;
      }
      let current = "";
      for (const word of words) {
        const candidate = current ? `${current} ${word}` : word;
        if (width(candidate, s) <= maxWidth || !current) {
          current = candidate;
        } else {
          text(current, x, yy, s);
          yy += lh;
          current = word;
        }
      }
      if (current) {
        text(current, x, yy, s);
        yy += lh;
      }
    }
    return yy;
  };

  const footer = () => {
    const fy = PAGE_HEIGHT - MARGIN;
    line(MARGIN, fy - 12, right);
    text(businessName, MARGIN, fy, small);
    textRight(`Page ${pageNumber}`, right, fy, small);
  };
  const newPage = () => {
    footer();
    pageNumber += 1;
    page = doc.addPage([PAGE_WIDTH, PAGE_HEIGHT]);
    y = MARGIN;
  };
  const ensure = (space: number) => {
    if (y + space > PAGE_HEIGHT - MARGIN - FOOTER_SPACE) newPage();
  };

  // ---- Business header ----
  if (logo) {
    const scale = Math.min(210 / logo.width, 80 / logo.height);
    const w = logo.width * scale;
    const h = logo.height * scale;
    page.drawImage(logo, { x: MARGIN, y: at(y + h), width: w, height: h });
    y += h + 12;
  }
  text(businessName, MARGIN, y + 14, title);
  y += 27;
  // As the phone: every address line (blank ones too), then phone and email if set.
  const businessLines = [
    ...(d.business.address != null ? d.business.address.split("\n") : []),
    ...[d.business.phone, d.business.email].filter((v): v is string => !!v && v.trim() !== ""),
  ];
  for (const l of businessLines) {
    text(l, MARGIN, y, small);
    y += 12;
  }

  textRight("INVOICE", right, MARGIN + 10, label);
  textRight(d.invoice.number, right, MARGIN + 31, heading);
  textRight(`Issued ${dateText(d.invoice.issue_date)}`, right, MARGIN + 47, small);
  if (d.invoice.due_date)
    textRight(`Due ${dateText(d.invoice.due_date)}`, right, MARGIN + 60, small);

  y = Math.max(y, MARGIN + 74);
  line(MARGIN, y, right);
  y += 20;

  // ---- Who it is for ----
  text("INVOICE TO", MARGIN, y, label);
  y += 15;
  text(d.client.name, MARGIN, y, heading);
  y += 15;
  for (const l of d.client.address ? d.client.address.split("\n") : []) {
    text(l, MARGIN, y, body);
    y += 12;
  }
  y += 14;

  // ---- Lines ----
  const dateX = MARGIN + 6;
  const descX = MARGIN + 66;
  const qtyRight = MARGIN + 310;
  const rateRight = MARGIN + 390;
  const amountRight = right - 6;
  const descWidth = qtyRight - descX - 74;

  const tableHead = () => {
    page.drawRectangle({ x: MARGIN, y: at(y + 7), width: right - MARGIN, height: 19, color: BAND });
    text("DATE", dateX, y, label);
    text("WORK", descX, y, label);
    textRight("QTY", qtyRight, y, label);
    textRight("RATE", rateRight, y, label);
    textRight("AMOUNT", amountRight, y, label);
    y += 22;
  };
  ensure(40);
  tableHead();

  const fixed = d.client.billing_mode === "fixed";
  for (const item of d.items) {
    ensure(54);
    const rowTop = y;
    text(item.grouped ? "" : dayMonth(item.item_date), dateX, rowTop, small);
    textRight(quantityText(Number(item.quantity)), qtyRight, rowTop, mono);
    textRight(moneyText(Number(item.unit_price)), rateRight, rowTop, mono);
    textRight(moneyText(Number(item.amount)), amountRight, rowTop, mono);
    const descEnd = paragraph(
      customerText(item.description, fixed),
      descX,
      rowTop,
      descWidth,
      body,
      12,
    );
    const textBottom = Math.max(descEnd - 12, rowTop);
    const ruleY = textBottom + 7;
    line(MARGIN, ruleY, right);
    y = ruleY + 14;
  }

  // ---- Totals ----
  y += 12;
  ensure(100);
  textRight("Subtotal", right - 100, y, small);
  textRight(moneyText(d.invoice.subtotal), right, y, mono);
  y += 15;
  if (d.business.vat_registered) {
    textRight("VAT", right - 100, y, small);
    textRight(moneyText(d.invoice.vat_amount), right, y, mono);
    y += 15;
  }
  line(right - 190, y, right);
  y += 17;
  textRight("Total", right - 100, y, heading);
  textRight(moneyText(d.invoice.total), right, y, heading);
  y += 30;

  // ---- Notes, terms and bank details ----
  if (d.invoice.notes?.trim()) {
    ensure(50);
    text("NOTES", MARGIN, y, label);
    y += 14;
    y = paragraph(d.invoice.notes, MARGIN, y, right - MARGIN, body, 12) + 12;
  }
  if (d.business.payment_terms?.trim()) {
    ensure(50);
    text("PAYMENT", MARGIN, y, label);
    y += 14;
    y = paragraph(d.business.payment_terms, MARGIN, y, right - MARGIN, body, 12) + 12;
  }
  if (d.business.bank_details?.trim()) {
    ensure(50);
    text("BANK DETAILS", MARGIN, y, label);
    y += 14;
    for (const l of d.business.bank_details.split("\n")) {
      text(l, MARGIN, y, body);
      y += 12;
    }
  }

  footer();
  return await doc.save();
}

/**
 * Everything the PDF needs, read with the caller's own client (so RLS
 * applies), then drawn. The logo is the one the app keeps in storage at
 * <user>/branding/logo.png; without one the invoice simply has none.
 */
export async function renderStoredInvoice(
  supabase: SupabaseClient,
  invoiceId: string,
): Promise<{ bytes: Uint8Array; userId: string }> {
  const { data: invoice, error } = await supabase
    .from("invoices")
    .select(
      "id, user_id, client_id, number, issue_date, due_date, subtotal, vat_amount, total, notes",
    )
    .eq("id", invoiceId)
    .single();
  if (error || !invoice) throw new Error("Invoice not found");
  const [{ data: items }, { data: client }, { data: settings }, logo] = await Promise.all([
    supabase
      .from("invoice_items")
      .select("item_date, description, quantity, unit_price, amount, grouped")
      .eq("invoice_id", invoice.id)
      .order("item_date", { ascending: true, nullsFirst: true })
      .order("created_at", { ascending: true }),
    supabase
      .from("clients")
      .select("name, address, billing_mode")
      .eq("id", invoice.client_id)
      .maybeSingle(),
    supabase
      .from("settings")
      .select("business_name, address, phone, email, payment_terms, bank_details, vat_registered")
      .eq("user_id", invoice.user_id)
      .maybeSingle(),
    supabase.storage.from("invoices").download(`${invoice.user_id}/branding/logo.png`),
  ]);
  const logoBytes = logo.data ? new Uint8Array(await logo.data.arrayBuffer()) : null;
  const bytes = await renderInvoicePdf({
    invoice: {
      number: invoice.number,
      issue_date: invoice.issue_date,
      due_date: invoice.due_date,
      subtotal: Number(invoice.subtotal),
      vat_amount: Number(invoice.vat_amount),
      total: Number(invoice.total),
      notes: invoice.notes,
    },
    items: (items ?? []).map((i) => ({
      item_date: i.item_date,
      description: i.description,
      quantity: Number(i.quantity),
      unit_price: Number(i.unit_price),
      amount: Number(i.amount),
      grouped: !!i.grouped,
    })),
    client: {
      name: client?.name ?? "",
      address: client?.address ?? null,
      billing_mode: client?.billing_mode ?? null,
    },
    business: {
      name: settings?.business_name ?? null,
      address: settings?.address ?? null,
      phone: settings?.phone ?? null,
      email: settings?.email ?? null,
      payment_terms: settings?.payment_terms ?? null,
      bank_details: settings?.bank_details ?? null,
      vat_registered: !!settings?.vat_registered,
    },
    logo: logoBytes,
  });
  return { bytes, userId: invoice.user_id };
}

export function toBase64(bytes: Uint8Array): string {
  let s = "";
  for (let i = 0; i < bytes.length; i += 0x8000) {
    s += String.fromCharCode(...bytes.subarray(i, i + 0x8000));
  }
  return btoa(s);
}
