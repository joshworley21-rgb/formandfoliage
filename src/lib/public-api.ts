// Calls the customer-facing pages make to the public Edge Functions: the
// enquiry form and the quote a customer accepts or declines. Nobody is signed
// in on either page.
import { invoke } from "@/lib/functions";

export type EnquiryInput = {
  key: string;
  name: string;
  email?: string;
  phone?: string;
  address?: string;
  message?: string;
  source?: string;
  website?: string;
};

/** Public — used by the customer-facing enquiry form, signed in or not. */
export function submitEnquiry(data: EnquiryInput) {
  return invoke<{ ok: true }>("public-enquiry", data);
}

export type PublicQuoteView = {
  number: string;
  contactName: string;
  contactAddress: string | null;
  issueDate: string;
  validUntil: string | null;
  subtotal: number;
  vatAmount: number;
  total: number;
  status: "sent" | "accepted" | "declined" | "expired";
  expired: boolean;
  notes: string | null;
  terms: string | null;
  vatRegistered: boolean;
  business: { name: string; email: string | null; phone: string | null };
  items: Array<{ description: string; quantity: number; unitPrice: number; amount: number }>;
};

/** Public — the customer's accept page, which nobody is signed in on. */
export function fetchPublicQuote(key: string) {
  return invoke<{ quote: PublicQuoteView }>("public-quote", { action: "get", key });
}

export function decidePublicQuote(input: {
  key: string;
  decision: "accepted" | "declined";
  reason?: string | null;
}) {
  return invoke<{ ok: true; status: "accepted" | "declined" }>("public-quote", {
    action: "decide",
    ...input,
  });
}
