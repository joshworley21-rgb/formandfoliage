import { describe, expect, test } from "bun:test";
import { checkEnquiry, looksLikePhone } from "./enquiry-rules";

const blank = { name: "", email: "", phone: "", address: "", message: "" };

describe("enquiry form rules", () => {
  test("a name and one way to reply are enough", () => {
    expect(checkEnquiry({ ...blank, name: "Sarah", phone: "07700 900123" })).toEqual({});
    expect(checkEnquiry({ ...blank, name: "Sarah", email: "sarah@example.com" })).toEqual({});
  });

  test("no contact method is flagged on both fields", () => {
    const errors = checkEnquiry({ ...blank, name: "Sarah" });
    expect(errors.email).toContain("email address or a phone number");
    expect(errors.phone).toBe(errors.email);
    expect(errors.name).toBeUndefined();
  });

  test("a bad email or phone is explained beside that field", () => {
    const errors = checkEnquiry({ ...blank, name: "Sarah", email: "sarah@", phone: "0770" });
    expect(errors.email).toBe("That email address doesn't look right.");
    expect(errors.phone).toBe("That phone number looks too short or too long.");
  });

  test("UK numbers in their usual forms", () => {
    expect(looksLikePhone("07700 900123")).toBe(true);
    expect(looksLikePhone("+44 7700 900123")).toBe(true);
    expect(looksLikePhone("(01296) 123456")).toBe(true);
    expect(looksLikePhone("12345")).toBe(false);
  });

  test("a missing name", () => {
    expect(checkEnquiry({ ...blank, phone: "07700 900123" }).name).toBe("Please add your name.");
  });
});
