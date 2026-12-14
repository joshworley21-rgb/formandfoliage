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
