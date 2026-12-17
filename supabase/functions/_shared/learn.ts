// Learning from the owner's edits to a draft.
//
// When the owner rewrites part of a reply the team drafted before sending it,
// the change often says something lasting ("sign off Cheers, Josh", "hedge
// trims are £35 an hour now", "never say 'no worries'"). The app sends both
// versions here; a model is asked for one short rule, and the owner decides
// whether to keep it as a team note. Nothing is saved without their tap.

/** Words in order, lower case, punctuation kept apart from figures. */
function words(text: string): string[] {
  return text.toLowerCase().match(/£?\d+(?:[.,]\d+)*|[a-z']+/g) ?? [];
}

/** Length of the longest common subsequence of two word lists. */
function common(a: string[], b: string[]): number {
  const prev = new Array(b.length + 1).fill(0);
  for (let i = 1; i <= a.length; i++) {
    let diagonal = 0;
    for (let j = 1; j <= b.length; j++) {
      const above = prev[j];
      prev[j] = a[i - 1] === b[j - 1] ? diagonal + 1 : Math.max(prev[j], prev[j - 1]);
      diagonal = above;
    }
  }
  return prev[b.length];
}

/**
 * Whether an edit is big enough to ask about: three or more words changed, or
 * any figure changed. Fixing a typo or adding a comma is not a preference.
 */
export function editWorthLearning(original: string, edited: string): boolean {
  const a = words(original);
  const b = words(edited);
  if (!a.length || !b.length) return false;
  const changed = a.length + b.length - 2 * common(a, b);
  if (changed >= 3) return true;
  const figures = (list: string[]) => list.filter((w) => /\d/.test(w)).join(" ");
  return figures(a) !== figures(b);
}

export const LEARN_SYSTEM = `The owner of a UK garden business edited a draft that their assistant wrote, before sending it to a customer. Compare the draft with what they sent.

Decide whether the edit shows a lasting preference for future drafts: tone, greeting or sign-off, words to use or avoid, prices or rates they always quote, how they describe their services, something they always or never include.

If the change only fits this one customer or job (a date, a time, a name, an address, a one-off detail or a typo), reply {"rule": ""}.

Otherwise reply {"rule": "..."} with one short instruction for the team, under 150 characters, in British English, for example "Sign off texts with 'Cheers, Josh'." or "Quote hedge trimming at £35 an hour." Never include a customer's name, address, phone number or email.`;

/** The model's rule, tidied, or "" when there isn't one worth offering. */
export function cleanRule(value: unknown): string {
  if (typeof value !== "string") return "";
  const rule = value
    .replace(/\s+/g, " ")
    .trim()
    .replace(/^["']|["']$/g, "");
  if (rule.length < 8 || rule.length > 200) return "";
  // A rule that names a customer's details is about one job, not a preference.
  if (/@|\b0\d{9,10}\b|\b[A-Z]{1,2}\d[A-Z\d]?\s*\d[A-Z]{2}\b/i.test(rule)) return "";
  return rule;
}

/**
 * Customers out of a draft before it goes to a model: emails, phone numbers
 * and full postcodes, and the given names (full names and surnames).
 */
export function redactCustomer(text: string, names: string[]): string {
  let out = text
    .replace(/[\w.+-]+@[\w-]+(?:\.[\w-]+)+/g, "[email]")
    .replace(/(?<!\w)(?:\+44\s?\(?0?\)?\s?|0)\d(?:[\s-]?\d){8,9}(?!\d)/g, "[phone]")
    .replace(/\b([A-Z]{1,2}\d[A-Z\d]?)\s*\d[A-Z]{2}\b/gi, (_, district: string) =>
      district.toUpperCase(),
    );
  const list = [...new Set(names.map((n) => n.trim()).filter((n) => n.length >= 3))].sort(
    (a, b) => b.length - a.length,
  );
  for (const name of list) {
    const escaped = name.replace(/[.*+?^${}()|[\]\\]/g, "\\$&");
    out = out.replace(
      new RegExp(`(?:\\b(?:Mr|Mrs|Ms|Miss|Dr)\\.?\\s+)?\\b${escaped}\\b`, "g"),
      "the customer",
    );
  }
  return out;
}

/** Full names, and the surname of each, as CloudRedactor does on the phone. */
export function customerNames(fullNames: string[]): string[] {
  const out = new Set<string>();
  for (const raw of fullNames) {
    const name = raw.trim();
    if (!name) continue;
    out.add(name);
    const words = name.split(/\s+/);
    const last = words[words.length - 1];
    if (
      words.length >= 2 &&
      /^[A-Z]/.test(last) &&
      !["and", "ltd", "limited", "plc", "llp", "estate", "farm", "house"].includes(
        last.toLowerCase(),
      )
    ) {
      out.add(last);
    }
  }
  return [...out];
}
