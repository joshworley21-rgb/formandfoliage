import { expect, test } from "bun:test";
import { askedForPosts } from "./post-request.ts";

test("asking for posts counts", () => {
  for (const text of [
    "Write me some Instagram posts",
    "Fern, can you do a post about the hedge?",
    "Anything to share on Facebook this week?",
    "give me a caption for the patio",
    "something for socials please",
  ]) {
    expect(askedForPosts(text)).toBe(true);
  }
});

test("ordinary work chat does not", () => {
  for (const text of [
    "Did the hedge at Hazel's this morning, 3 hours",
    "What's owed to me?",
    "Any emails I need to answer?",
    "Reply to the new enquiry",
    "Postcode for Hazel?",
    "",
  ]) {
    expect(askedForPosts(text)).toBe(false);
  }
});
