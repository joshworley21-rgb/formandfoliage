// Tokens for invoice links: 18 random bytes as URL-safe base64 (24 characters,
// 144 bits), far too many to guess.
export function newShareToken(): string {
  const bytes = crypto.getRandomValues(new Uint8Array(18));
  return btoa(String.fromCharCode(...bytes))
    .replace(/\+/g, "-")
    .replace(/\//g, "_")
    .replace(/=+$/, "");
}

/** Only well-formed tokens reach the database. */
export function cleanShareToken(value: string | null): string | null {
  return value && /^[A-Za-z0-9_-]{20,64}$/.test(value) ? value : null;
}

/**
 * The link a client gets. With INVOICE_LINK_BASE set (the business's own
 * address, e.g. https://invoice.jw-gardenservices.co.uk, served by the owner's
 * server) it's that address and the token; otherwise the Supabase address.
 */
export function invoiceViewUrl(baseUrl: string, token: string, brandedBase?: string): string {
  const branded = (brandedBase ?? "").trim().replace(/\/+$/, "");
  if (/^https:\/\/[a-z0-9.-]+$/i.test(branded)) return `${branded}/${token}`;
  return `${baseUrl.replace(/\/+$/, "")}/functions/v1/invoice-view?t=${token}`;
}
