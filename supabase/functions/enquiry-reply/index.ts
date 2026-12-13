// Secretary's inbox: sort a website enquiry and draft a reply to it.
//
// The owner taps "Draft reply" on an enquiry in Secretary → Inbox (or asks
// for one in the chat, which uses the same code in _shared/secretary.ts).
// The enquiry is read through the caller's own RLS, so nobody can draft
// against someone else's inbox.
//
// Nothing is sent from here. The phone opens the reply in the owner's mail
// app and they press send themselves: a wrong email costs more than a tap.

import { aiKeyMissingMessage, aiKeyOrNull } from "../_shared/ai.ts";
import { json, serveJson } from "../_shared/http.ts";
import { clean, draftEnquiryReply } from "../_shared/secretary.ts";
import { requireUser } from "../_shared/supabase.ts";

type Input = { enquiryId?: string; tone?: string };

Deno.serve(
  serveJson(async (request) => {
    const caller = await requireUser(request);
    const apiKey = aiKeyOrNull();
    if (!apiKey) return json({ error: aiKeyMissingMessage() }, 503);

    const input = (await request.json()) as Input;
    const enquiryId = clean(input.enquiryId, 64);
    if (!enquiryId) return json({ error: "Which enquiry?" }, 400);

    const result = await draftEnquiryReply(
      caller.supabase,
      apiKey,
      enquiryId,
      clean(input.tone, 20),
    );
    if (!result) return json({ error: "That enquiry was not found" }, 404);
    return json(result.draft);
  }),
);
