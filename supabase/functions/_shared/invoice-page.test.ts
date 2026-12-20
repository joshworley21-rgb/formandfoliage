import { expect, test } from "bun:test";
import {
  escapeHtml,
  isPreviewBot,
  money,
  parseBankDetails,
  payPageUrl,
  previewText,
  renderInvoicePage,
  ukDate,
  whatsAppNumber,
} from "./invoice-page.ts";

const invoice = {
  number: "JW-0142",
  total: 180,
  received: 0,
  subtotal: 180,
  vat_amount: 0,
  status: "sent",
  issue_date: "2026-12-20",
  due_date: "2027-01-03",
  period_start: "2026-12-01",
};
const page = (over: Record<string, unknown> = {}) =>
  renderInvoicePage({
    base: "https://invoice.jw-gardenservices.co.uk",
    token: "j0eYsfy7QqojfH2x44zkZ3ZG",
    business: {
      name: "JW Garden Services",
      phone: "07700 900123",
      email: "info@jw-gardenservices.co.uk",
      bank: "Account name: JW Garden Services\nSort code: 01-02-03\nAccount number: 12345678",
    },
    clientName: "Sarah Patel",
    invoice: { ...invoice, ...over },
    items: [
      { description: "Garden maintenance", item_date: "2026-12-02", amount: 160 },
      { description: "Green waste <removal>", item_date: "2026-12-02", amount: 20 },
    ],
    today: "2026-12-20",
  });

test("link previews by apps don't count as the client opening it", () => {
  expect(isPreviewBot("WhatsApp/2.23.20.0 A")).toBe(true);
  expect(isPreviewBot("facebookexternalhit/1.1")).toBe(true);
  expect(isPreviewBot("TelegramBot (like TwitterBot)")).toBe(true);
  expect(isPreviewBot("")).toBe(true);
  expect(isPreviewBot("curl/8.5.0")).toBe(true);
  expect(
    isPreviewBot(
      "Mozilla/5.0 (Linux; Android 14; SM-S911B) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120.0 Mobile Safari/537.36",
    ),
  ).toBe(false);
  expect(
    isPreviewBot(
      "Mozilla/5.0 (iPhone; CPU iPhone OS 17_1 like Mac OS X) AppleWebKit/605.1.15 Mobile/15E148",
    ),
  ).toBe(false);
});

test("bank details as rows to copy", () => {
  expect(
    parseBankDetails(
      "Account name: Joshua Worley\nSort code: 04-00-03\n\nAccount number: 64775630",
    ),
  ).toEqual([
    { label: "Account name", value: "Joshua Worley" },
    { label: "Sort code", value: "04-00-03" },
    { label: "Account number", value: "64775630" },
  ]);
  expect(parseBankDetails("Pay by cash")).toEqual([{ label: "", value: "Pay by cash" }]);
  expect(parseBankDetails(null)).toEqual([]);
});

test("money, dates and phone numbers", () => {
  expect(money(1234.5)).toBe("£1,234.50");
  expect(money("95")).toBe("£95.00");
  expect(ukDate("2027-01-03")).toBe("3 Jan 2027");
  expect(ukDate("2027-01-03", true)).toBe("3 January 2027");
  expect(whatsAppNumber("07700 900123")).toBe("447700900123");
  expect(whatsAppNumber("+44 7700 900123")).toBe("447700900123");
  expect(whatsAppNumber("")).toBeNull();
});

test("what WhatsApp shows under the picture", () => {
  expect(previewText(invoice, "Sarah Patel")).toEqual({
    title: "Invoice JW-0142 · £180.00",
    description: "December garden services for Sarah Patel. Due 3 January 2027.",
  });
  expect(previewText({ ...invoice, status: "paid", period_start: null }, "").description).toBe(
    "Garden services. Paid, thank you.",
  );
});

test("the page has the preview tags, bank details and PDF button", () => {
  const html = page();
  expect(html).toContain('<meta property="og:title" content="Invoice JW-0142 · £180.00">');
  expect(html).toContain('content="https://invoice.jw-gardenservices.co.uk/card.png"');
  expect(html).toContain('data-copy="01-02-03"');
  expect(html).toContain('data-copy="JW-0142"');
  expect(html).toContain(
    'href="https://invoice.jw-gardenservices.co.uk/j0eYsfy7QqojfH2x44zkZ3ZG/pdf"',
  );
  expect(html).toContain("https://wa.me/447700900123?text=");
  expect(html).toContain('href="https://jw-gardenservices.co.uk"');
  expect(html).toContain("Due 3 Jan 2027");
  expect(html).toContain("Green waste &lt;removal&gt;");
  expect(html).not.toContain("<removal>");
});

test("paid, part-paid and late invoices", () => {
  const paid = page({ status: "paid", received: 180 });
  expect(paid).toContain("Paid, thank you");
  expect(paid).not.toContain("Pay by bank transfer");
  const part = page({ received: 80 });
  expect(part).toContain("£100.00 left to pay");
  expect(part).toContain('<div class="amount">£100.00</div>');
  expect(page({ due_date: "2026-12-01" })).toContain("Was due 1 Dec 2026");
});

test("escapes everything", () => {
  expect(escapeHtml(`<a href="x">'&`)).toBe("&lt;a href=&quot;x&quot;&gt;&#39;&amp;");
});

test("the link opens the PDF, except from the PDF's copy-bank-details button", () => {
  const html = renderInvoicePage({
    base: "https://invoice.jw-gardenservices.co.uk",
    token: "j0eYsfy7QqojfH2x44zkZ3ZG",
    business: { name: "JW Garden Services", bank: "Sort code: 01-02-03" },
    clientName: "Sarah Patel",
    invoice,
    items: [],
    today: "2026-12-20",
    opensPdf: true,
  });
  const head = html.slice(0, html.indexOf("</head>"));
  expect(head).toContain(
    'if (location.hash !== "#pay") location.replace("https://invoice.jw-gardenservices.co.uk/j0eYsfy7QqojfH2x44zkZ3ZG/pdf")',
  );
  expect(head).toContain('property="og:title"'); // previews still get their card
  expect(html).toContain('<section class="card" id="pay">');
  expect(payPageUrl("https://invoice.jw-gardenservices.co.uk", "abc")).toBe(
    "https://invoice.jw-gardenservices.co.uk/abc#pay",
  );
  // No saved PDF yet: the page is all there is, so it stays.
  expect(page()).not.toContain("location.replace");
});
