// What the public enquiry form needs before it is sent. The same rules are
// checked again by the public-enquiry function, so a plain HTML form posting
// straight to it is held to them too.

export type EnquiryFields = {
  name: string;
  email: string;
  phone: string;
  address: string;
  message: string;
};

export type EnquiryErrors = Partial<Record<keyof EnquiryFields, string>>;

const EMAIL = /^[^@\s]+@[^@\s]+\.[^@\s]+$/;

/** Digits in a phone number, ignoring spaces, brackets, dashes and a leading +. */
export function phoneDigits(phone: string): string {
  return phone.replace(/\D/g, "");
}

/** A UK number has 10 or 11 digits (12 or 13 with +44 / 0044 in front). */
export function looksLikePhone(phone: string): boolean {
  const digits = phoneDigits(phone);
  return digits.length >= 10 && digits.length <= 13;
}

/** Field-by-field problems, in the order the fields appear. Empty when it can be sent. */
export function checkEnquiry(form: EnquiryFields): EnquiryErrors {
  const errors: EnquiryErrors = {};
  const email = form.email.trim();
  const phone = form.phone.trim();
  if (!form.name.trim()) errors.name = "Please add your name.";
  if (!email && !phone) {
    const both = "Add an email address or a phone number so we can reply.";
    errors.email = both;
    errors.phone = both;
  }
  if (email && !EMAIL.test(email)) errors.email = "That email address doesn't look right.";
  if (phone && !looksLikePhone(phone)) {
    errors.phone = "That phone number looks too short or too long.";
  }
  return errors;
}
