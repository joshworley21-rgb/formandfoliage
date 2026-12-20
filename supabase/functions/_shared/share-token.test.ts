import { expect, test } from "bun:test";
import { cleanShareToken, invoiceViewUrl, newShareToken } from "./share-token.ts";

test("tokens are long, URL-safe and different each time", () => {
  const a = newShareToken();
  const b = newShareToken();
  expect(a).toMatch(/^[A-Za-z0-9_-]{24}$/);
  expect(a).not.toBe(b);
  expect(cleanShareToken(a)).toBe(a);
});

test("odd tokens are refused before any lookup", () => {
  expect(cleanShareToken(null)).toBeNull();
  expect(cleanShareToken("short")).toBeNull();
  expect(cleanShareToken("abc'; drop table invoices;--xxxxxxxx")).toBeNull();
});

test("the link points at the view function", () => {
  expect(invoiceViewUrl("https://x.supabase.co/", "tok")).toBe(
    "https://x.supabase.co/functions/v1/invoice-view?t=tok",
  );
});

test("the business's own address when it's set up", () => {
  expect(
    invoiceViewUrl("https://x.supabase.co", "tok", "https://invoice.jw-gardenservices.co.uk/"),
  ).toBe("https://invoice.jw-gardenservices.co.uk/tok");
  expect(invoiceViewUrl("https://x.supabase.co", "tok", "")).toBe(
    "https://x.supabase.co/functions/v1/invoice-view?t=tok",
  );
  expect(invoiceViewUrl("https://x.supabase.co", "tok", "javascript:alert(1)")).toBe(
    "https://x.supabase.co/functions/v1/invoice-view?t=tok",
  );
});
