// Calls the customer-facing enquiry form makes to the public Edge Functions.
// Nobody is signed in on that page.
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
