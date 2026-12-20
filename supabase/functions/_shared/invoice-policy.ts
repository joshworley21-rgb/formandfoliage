/** "Payment due within 7 days" → 7, "on receipt" → 0; null when the terms don't say. As the app's dueDaysFromTerms. */
export function dueDaysFromTerms(terms?: string | null): number | null {
  const lower = (terms ?? "").toLowerCase();
  if (!lower) return null;
  const m = /(\d{1,3})\s*days?/.exec(lower);
  if (m) return Number(m[1]);
  if (["on receipt", "upon receipt", "immediately", "on completion"].some((w) => lower.includes(w)))
    return 0;
  return null;
}

export function paymentDays(value?: number | null) {
  const days = Number(value ?? 14);
  if (!Number.isSafeInteger(days) || days < 0) throw new Error("Invalid payment terms");
  return days;
}

export function checkSelection(ids: string[], eligible: { id: string }[]) {
  const selected = new Set(ids);
  if (
    selected.size !== ids.length ||
    eligible.length !== ids.length ||
    eligible.some((row) => !selected.delete(row.id))
  ) {
    throw new Error("Selected visits changed. Refresh and check the full invoice.");
  }
}
