// The page a client sees when they open their invoice link: the amount, when
// it's due, bank details to copy, what it's for, and the PDF. Plain HTML with
// inline styles, so it loads fast on a phone and needs nothing else.
//
// Everything that comes from the database is escaped. The page is only served
// on the business's own address (see setup-invoice-link.sh), which also gives
// it the HTML content type and a strict Content-Security-Policy.

export type PageInvoice = {
  number: string;
  total: number | string;
  received?: number | string | null;
  subtotal?: number | string | null;
  vat_amount?: number | string | null;
  status: string;
  issue_date: string;
  due_date?: string | null;
  period_start?: string | null;
};

export type PageItem = {
  description: string;
  item_date?: string | null;
  amount: number | string;
  grouped?: boolean | null;
};

export type PageBusiness = {
  name: string;
  phone?: string | null;
  email?: string | null;
  bank?: string | null;
};

export type PageData = {
  base: string; // https://invoice.example.co.uk
  token: string;
  business: PageBusiness;
  clientName: string;
  invoice: PageInvoice;
  items: PageItem[];
  today: string; // YYYY-MM-DD, UK time
  /**
   * The PDF is saved, so a person opening the link goes straight to it. The
   * page stays for link previews (robots don't run scripts) and for the
   * "copy our bank details" button inside the PDF, which links to #pay.
   */
  opensPdf?: boolean;
};

/** The address the PDF's copy-bank-details button opens. */
export function payPageUrl(base: string, token: string): string {
  return `${base}/${token}#pay`;
}

export function escapeHtml(value: unknown): string {
  return String(value ?? "")
    .replace(/&/g, "&amp;")
    .replace(/</g, "&lt;")
    .replace(/>/g, "&gt;")
    .replace(/"/g, "&quot;")
    .replace(/'/g, "&#39;");
}

/**
 * Apps that fetch a link to draw its preview (WhatsApp, iMessage, Telegram…)
 * and other robots. Their visits don't count as the client opening it.
 */
export function isPreviewBot(userAgent: string | null | undefined): boolean {
  const ua = (userAgent ?? "").trim();
  if (!ua) return true;
  return /whatsapp|facebookexternalhit|facebot|meta-externalagent|telegrambot|twitterbot|slackbot|discordbot|linkedinbot|skypeuripreview|pinterest|embedly|googlebot|google-inspectiontool|bingbot|applebot|yandex|duckduckbot|baiduspider|\bbot\b|crawler|spider|preview|headless|curl\/|wget\/|python-|go-http|okhttp|java\//i.test(
    ua,
  );
}

function num(value: number | string | null | undefined): number {
  const n = Number(value ?? 0);
  return Number.isFinite(n) ? n : 0;
}

export function money(value: number | string | null | undefined): string {
  const n = Math.round(num(value) * 100) / 100;
  return "£" + n.toLocaleString("en-GB", { minimumFractionDigits: 2, maximumFractionDigits: 2 });
}

const MONTHS = [
  "January",
  "February",
  "March",
  "April",
  "May",
  "June",
  "July",
  "August",
  "September",
  "October",
  "November",
  "December",
];

function parts(iso: string | null | undefined): [number, number, number] | null {
  const m = /^(\d{4})-(\d{2})-(\d{2})/.exec(iso ?? "");
  return m ? [Number(m[1]), Number(m[2]), Number(m[3])] : null;
}

/** "3 Jan 2027" (short) or "3 January 2027". */
export function ukDate(iso: string | null | undefined, long = false): string {
  const p = parts(iso);
  if (!p) return "";
  const month = MONTHS[p[1] - 1] ?? "";
  return `${p[2]} ${long ? month : month.slice(0, 3)} ${p[0]}`;
}

/** "Label: value" lines from Settings → bank details, as rows to copy. */
export function parseBankDetails(
  text: string | null | undefined,
): { label: string; value: string }[] {
  return (text ?? "")
    .split(/\r?\n/)
    .map((line) => line.trim())
    .filter(Boolean)
    .map((line) => {
      const at = line.indexOf(":");
      if (at <= 0) return { label: "", value: line };
      return { label: line.slice(0, at).trim(), value: line.slice(at + 1).trim() };
    })
    .filter((row) => row.value);
}

/** The title and line WhatsApp shows under the preview picture. */
export function previewText(
  invoice: PageInvoice,
  clientName: string,
): { title: string; description: string } {
  const title = `Invoice ${invoice.number} · ${money(invoice.total)}`;
  const month = parts(invoice.period_start)?.[1];
  const what = month ? `${MONTHS[month - 1]} garden services` : "Garden services";
  const forWho = clientName ? ` for ${clientName}` : "";
  const due = invoice.due_date ? ` Due ${ukDate(invoice.due_date, true)}.` : "";
  const paid = invoice.status === "paid" ? " Paid, thank you." : due;
  return { title, description: `${what}${forWho}.${paid}` };
}

/** A UK mobile or landline as WhatsApp wants it: 447…, digits only. */
export function whatsAppNumber(phone: string | null | undefined): string | null {
  const digits = (phone ?? "").replace(/[^\d+]/g, "");
  if (!digits) return null;
  if (digits.startsWith("+")) return digits.slice(1).replace(/\D/g, "") || null;
  if (digits.startsWith("00")) return digits.slice(2);
  if (digits.startsWith("0")) return "44" + digits.slice(1);
  return digits.length >= 10 ? digits : null;
}

function siteHome(base: string): string {
  try {
    const host = new URL(base).hostname;
    const dot = host.indexOf(".");
    const parent = dot > 0 && host.split(".").length > 3 ? host.slice(dot + 1) : host;
    return `https://${parent}`;
  } catch {
    return "";
  }
}

const LEAF =
  '<svg width="24" height="24" viewBox="0 0 24 24" fill="none" stroke="#3f7a3a" stroke-width="2" stroke-linecap="round" stroke-linejoin="round" aria-hidden="true"><path d="M12 21c0-6 3-11 9-13-1 7-4 11-9 13z"/><path d="M12 21c0-4-2-8-7-10 1 5 3 8 7 10z"/></svg>';

function head(title: string, extra = ""): string {
  return `<!doctype html>
<html lang="en-GB">
<head>
<meta charset="utf-8">
<meta name="viewport" content="width=device-width, initial-scale=1">
<meta name="robots" content="noindex, nofollow">
<meta name="referrer" content="no-referrer">
<meta name="theme-color" content="#1d2a23">
<title>${escapeHtml(title)}</title>
${extra}
<style>
*{box-sizing:border-box}
body{margin:0;background:#eceee9;color:#1d2a23;font:16px/1.45 -apple-system,BlinkMacSystemFont,"Segoe UI",Roboto,Inter,Arial,sans-serif;-webkit-font-smoothing:antialiased}
main{max-width:480px;margin:0 auto;padding:0 16px 32px}
a{color:#1d2a23}
.top{display:flex;align-items:center;justify-content:space-between;padding:18px 4px}
.brand{display:flex;align-items:center;gap:8px;font-weight:700;font-size:16px;text-decoration:none}
.hero{background:#1d2a23;color:#fff;border-radius:16px;padding:24px 22px;display:flex;flex-direction:column;gap:14px}
.hero .for{font-size:14px;color:#b4c4ba}
.hero .amount{font-size:48px;font-weight:700;letter-spacing:-1.5px;line-height:1}
.pills{display:flex;gap:8px;flex-wrap:wrap}
.pill{font-size:13px;font-weight:600;padding:6px 10px;border-radius:999px;background:#2f4036;color:#d6e2da}
.pill.due{background:#f2c94c;color:#2b2410}
.pill.late{background:#f4b4a6;color:#4a150b}
.pill.paid{background:#9cc58a;color:#132112}
.card{background:#fff;border-radius:16px;padding:20px;margin-top:16px}
h2{margin:0 0 10px;font-size:15px;font-weight:600}
.row{display:flex;align-items:center;justify-content:space-between;gap:12px;padding:10px 0;border-top:1px solid #e6e9e5}
.label{font-size:12px;color:#55635b}
.value{font-size:16px;font-weight:600;word-break:break-word}
button.copy{min-height:44px;min-width:72px;padding:0 14px;border-radius:10px;border:1px solid #c9d1cc;background:#fff;color:#1d2a23;font:600 14px inherit;cursor:pointer}
.line{display:flex;justify-content:space-between;gap:12px;padding:6px 0}
.line .sub{display:block;font-size:13px;color:#55635b}
.line .amt{font-weight:600;white-space:nowrap}
.total{border-top:1px solid #e6e9e5;margin-top:6px;padding-top:12px;font-weight:700}
.btn{display:flex;align-items:center;justify-content:center;gap:8px;min-height:52px;border-radius:12px;text-decoration:none;font-size:16px;font-weight:600;margin-top:10px}
.btn.dark{background:#1d2a23;color:#fff;margin-top:16px}
.btn.light{background:#fff;border:1px solid #c9d1cc;color:#1d2a23}
.foot{margin-top:24px;font-size:13px;color:#55635b;text-align:center}
.note{font-size:14px;color:#55635b;margin:8px 0 0}
</style>
</head>`;
}

export function renderInvoicePage(d: PageData): string {
  const inv = d.invoice;
  const total = num(inv.total);
  const received = num(inv.received);
  const left = Math.max(0, Math.round((total - received) * 100) / 100);
  const paid = inv.status === "paid" || left <= 0;
  const late = !paid && !!inv.due_date && inv.due_date < d.today;
  const preview = previewText(inv, d.clientName);
  const pageUrl = `${d.base}/${d.token}`;
  const home = siteHome(d.base);

  const og = [
    `<meta property="og:type" content="website">`,
    `<meta property="og:site_name" content="${escapeHtml(d.business.name)}">`,
    `<meta property="og:title" content="${escapeHtml(preview.title)}">`,
    `<meta property="og:description" content="${escapeHtml(preview.description)}">`,
    `<meta property="og:url" content="${escapeHtml(pageUrl)}">`,
    `<meta property="og:image" content="${escapeHtml(`${d.base}/card.png`)}">`,
    `<meta property="og:image:type" content="image/png">`,
    `<meta property="og:image:width" content="1200">`,
    `<meta property="og:image:height" content="630">`,
    `<meta property="og:image:alt" content="${escapeHtml(d.business.name)} invoice">`,
    `<meta name="twitter:card" content="summary_large_image">`,
    `<meta name="description" content="${escapeHtml(preview.description)}">`,
  ].join("\n");
  // In <head>, so the page never shows before the PDF opens. JSON.stringify
  // with < escaped keeps the address a plain string inside the script.
  const toPdf = d.opensPdf
    ? `\n<script>if (location.hash !== "#pay") location.replace(${JSON.stringify(`${pageUrl}/pdf`).replace(/</g, "\\u003c")});</script>`
    : "";

  const pills: string[] = [];
  if (paid) pills.push(`<span class="pill paid">Paid, thank you</span>`);
  else if (inv.due_date) {
    pills.push(
      `<span class="pill ${late ? "late" : "due"}">${late ? "Was due" : "Due"} ${escapeHtml(ukDate(inv.due_date))}</span>`,
    );
  }
  if (inv.issue_date)
    pills.push(`<span class="pill">Issued ${escapeHtml(ukDate(inv.issue_date))}</span>`);

  const bank = parseBankDetails(d.business.bank);
  const copyRow = (label: string, value: string) =>
    `<div class="row"><div><div class="label">${escapeHtml(label)}</div><div class="value">${escapeHtml(value)}</div></div>` +
    `<button class="copy" type="button" data-copy="${escapeHtml(value)}" aria-label="Copy ${escapeHtml(label || value)}">Copy</button></div>`;
  const payCard =
    paid || !bank.length
      ? ""
      : `<section class="card" id="pay">
<h2>Pay by bank transfer${received > 0 ? ` · ${escapeHtml(money(left))} left to pay` : ""}</h2>
${bank.map((r) => copyRow(r.label, r.value)).join("\n")}
${copyRow("Reference", inv.number)}
${received > 0 ? `<p class="note">${escapeHtml(money(received))} received so far, thank you.</p>` : ""}
</section>`;

  const vat = num(inv.vat_amount);
  const lines = d.items.map((it) => {
    const when =
      !it.grouped && it.item_date
        ? `<span class="sub">${escapeHtml(ukDate(it.item_date))}</span>`
        : "";
    return `<div class="line"><span>${escapeHtml(it.description)}${when}</span><span class="amt">${escapeHtml(money(it.amount))}</span></div>`;
  });
  if (vat > 0) {
    lines.push(
      `<div class="line total"><span>Subtotal</span><span class="amt">${escapeHtml(money(inv.subtotal))}</span></div>`,
    );
    lines.push(
      `<div class="line"><span>VAT</span><span class="amt">${escapeHtml(money(vat))}</span></div>`,
    );
    lines.push(
      `<div class="line"><span><b>Total</b></span><span class="amt">${escapeHtml(money(total))}</span></div>`,
    );
  } else {
    lines.push(
      `<div class="line total"><span>Total</span><span class="amt">${escapeHtml(money(total))}</span></div>`,
    );
  }

  const wa = whatsAppNumber(d.business.phone);
  const ask = `Hi, a question about invoice ${inv.number}`;
  const contact = wa
    ? `https://wa.me/${wa}?text=${encodeURIComponent(ask)}`
    : d.business.email
      ? `mailto:${d.business.email}?subject=${encodeURIComponent(`Invoice ${inv.number}`)}`
      : "";

  return `${head(`${preview.title} · ${d.business.name}`, og + toPdf)}
<body>
<main>
<header class="top">
<a class="brand" href="${escapeHtml(home || pageUrl)}">${LEAF}<span>${escapeHtml(d.business.name)}</span></a>
</header>
<section class="hero">
<div class="for">Invoice ${escapeHtml(inv.number)}${d.clientName ? ` · for ${escapeHtml(d.clientName)}` : ""}</div>
<div class="amount">${escapeHtml(money(paid ? total : left))}</div>
<div class="pills">${pills.join("")}</div>
</section>
${payCard}
<section class="card">
<h2>What it's for</h2>
${lines.join("\n")}
</section>
<a class="btn dark" href="${escapeHtml(`${pageUrl}/pdf`)}">
<svg width="18" height="18" viewBox="0 0 24 24" fill="none" stroke="#fff" stroke-width="2" stroke-linecap="round" stroke-linejoin="round" aria-hidden="true"><path d="M12 4v11M7 10l5 5 5-5M5 20h14"/></svg>
Download PDF</a>
${contact ? `<a class="btn light" href="${escapeHtml(contact)}">Question? Message us</a>` : ""}
<p class="foot">${escapeHtml(d.business.name)}${home ? `<br><a href="${escapeHtml(home)}">${escapeHtml(home.replace(/^https:\/\//, ""))}</a>` : ""}</p>
</main>
<script>
document.querySelectorAll("button.copy").forEach(function (b) {
  b.addEventListener("click", function () {
    var v = b.getAttribute("data-copy") || "";
    var done = function () { b.textContent = "Copied"; setTimeout(function () { b.textContent = "Copy"; }, 1800); };
    if (navigator.clipboard) navigator.clipboard.writeText(v).then(done, function () {});
  });
});
</script>
</body>
</html>`;
}

export function notFoundPage(): string {
  return `${head("Invoice link")}
<body><main><section class="card" style="margin-top:32px">
<h2>This invoice link isn't working</h2>
<p class="note">Please ask for a new one.</p>
</section></main></body></html>`;
}
