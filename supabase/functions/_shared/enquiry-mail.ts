// A website enquiry arrives twice: once as the enquiry itself, and once as
// the form's notification email ("Website enquiry from Janette Puddephatt",
// "New enquiry — Janette Puddephatt"). Ivy should show it once, as the
// enquiry, since that is the card that can be quoted, booked and replied to.

export type MailLike = {
  id: string;
  enquiry_id?: string | null;
  from_name?: string | null;
  from_email?: string | null;
  subject?: string | null;
  preview?: string | null;
  summary?: string | null;
  category?: string | null;
  received_at: string;
};

export type EnquiryLike = {
  id: string;
  name?: string | null;
  email?: string | null;
  created_at: string;
};

/** How far apart the email and the enquiry can land and still be the same one. */
const WINDOW_MS = 6 * 60 * 60 * 1000;

const words = (s: string | null | undefined) =>
  String(s ?? "")
    .toLowerCase()
    .replace(/[^a-z0-9@.\s]/g, " ")
    .split(/\s+/)
    .filter(Boolean);

/** The enquiry this email is a copy of, if any. */
export function enquiryCopyOf(mail: MailLike, enquiries: EnquiryLike[]): EnquiryLike | null {
  if (mail.enquiry_id) {
    const linked = enquiries.find((e) => e.id === mail.enquiry_id);
    if (linked) return linked;
  }
  const text = [mail.subject, mail.preview, mail.summary].join(" ");
  const said = ` ${words(text).join(" ")} `;
  const fromEmail = String(mail.from_email ?? "").toLowerCase();
  // Only notifications: the form's own email, or one Secretary already
  // filed as an enquiry. A client writing in about something else whose
  // name happens to match is left alone.
  const looksLikeForm =
    /enquir|inquir|contact form|form submission|new message from/i.test(
      String(mail.subject ?? ""),
    ) || mail.category === "enquiry";
  if (!looksLikeForm) return null;
  const at = Date.parse(mail.received_at);
  for (const e of enquiries) {
    const gap = Math.abs(at - Date.parse(e.created_at));
    if (!(gap <= WINDOW_MS)) continue;
    const email = String(e.email ?? "").toLowerCase();
    if (email && (fromEmail === email || said.includes(` ${email} `))) return e;
    const name = words(e.name);
    // A full name, or a single name long enough not to be a common word.
    if (name.length >= 2 || (name.length === 1 && name[0].length >= 5)) {
      if (said.includes(` ${name.join(" ")} `)) return e;
    }
  }
  return null;
}

/** Split emails into the ones to show and the ones that copy an enquiry. */
export function withoutEnquiryCopies<M extends MailLike>(
  mail: M[],
  enquiries: EnquiryLike[],
): { keep: M[]; copies: { mail: M; enquiry: EnquiryLike }[] } {
  const keep: M[] = [];
  const copies: { mail: M; enquiry: EnquiryLike }[] = [];
  for (const m of mail) {
    const e = enquiryCopyOf(m, enquiries);
    if (e) copies.push({ mail: m, enquiry: e });
    else keep.push(m);
  }
  return { keep, copies };
}
