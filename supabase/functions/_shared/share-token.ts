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

export function invoiceViewUrl(baseUrl: string, token: string): string {
  return `${baseUrl.replace(/\/+$/, "")}/functions/v1/invoice-view?t=${token}`;
}
