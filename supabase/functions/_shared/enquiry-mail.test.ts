import { expect, test } from "bun:test";
import { enquiryCopyOf, withoutEnquiryCopies } from "./enquiry-mail.ts";

const janette = {
  id: "e1",
  name: "janette puddephatt",
  email: "janette@example.com",
  created_at: "2026-12-17T12:05:00Z",
};

const formEmail = {
  id: "m1",
  from_name: "JW Garden Services Website",
  from_email: "website@jwgardenservices.co.uk",
  subject: "Website enquiry from janette puddephatt",
  summary: "Request for tree planting and future hydrangea pruning.",
  category: "enquiry",
  received_at: "2026-12-17T12:05:30Z",
};

test("the website's notification email is a copy of the enquiry", () => {
  expect(enquiryCopyOf(formEmail, [janette])?.id).toBe("e1");
});

test("the app's own notification subject is caught too, whatever the capitals", () => {
  const mail = { ...formEmail, subject: "New enquiry — Janette Puddephatt", category: null };
  expect(enquiryCopyOf(mail, [janette])?.id).toBe("e1");
});

test("an email already linked to the enquiry is a copy", () => {
  const mail = { ...formEmail, subject: "Fig tree", category: "customer", enquiry_id: "e1" };
  expect(enquiryCopyOf(mail, [janette])?.id).toBe("e1");
});

test("the enquirer's own email about it is a copy when it comes in with the enquiry", () => {
  const mail = {
    ...formEmail,
    from_email: "Janette@Example.com",
    subject: "Enquiry about my fig tree",
    category: null,
  };
  expect(enquiryCopyOf(mail, [janette])?.id).toBe("e1");
});

test("an ordinary email from a client with the same name is kept", () => {
  const mail = {
    ...formEmail,
    from_name: "janette puddephatt",
    subject: "Re: invoice INV-0042",
    category: "customer",
  };
  expect(enquiryCopyOf(mail, [janette])).toBeNull();
});

test("an enquiry email days apart is a different one", () => {
  const mail = { ...formEmail, received_at: "2026-12-20T09:00:00Z" };
  expect(enquiryCopyOf(mail, [janette])).toBeNull();
});

test("a short first name alone is not enough to match", () => {
  const ann = { id: "e2", name: "Ann", email: null, created_at: janette.created_at };
  const mail = {
    ...formEmail,
    subject: "New enquiry about planning",
    summary: "Ann from the parish council",
  };
  expect(enquiryCopyOf(mail, [ann])).toBeNull();
});

test("copies are split from the emails to show", () => {
  const other = { ...formEmail, id: "m2", subject: "Bark delivery Tuesday", category: "supplier" };
  const { keep, copies } = withoutEnquiryCopies([formEmail, other], [janette]);
  expect(keep.map((m) => m.id)).toEqual(["m2"]);
  expect(copies.map((c) => [c.mail.id, c.enquiry.id])).toEqual([["m1", "e1"]]);
});
