// Secretary's social desk: write a few posts from the work actually done.
//
// The owner picks a platform in Secretary → Social and taps "Write posts", or
// asks the chat for a post (same code, in _shared/secretary.ts). Only visit
// dates, hours and descriptions go to the model: no client names, addresses,
// phone numbers or money, so a post can never name a customer or their street.
//
// Nothing is posted from here. The phone hands the caption and a photo to the
// share sheet and the owner posts it themselves.

import { aiKeyMissingMessage, aiKeyOrNull } from "../_shared/ai.ts";
import { json, serveJson } from "../_shared/http.ts";
import { clean, writeSocialPosts } from "../_shared/secretary.ts";
import { requireUser } from "../_shared/supabase.ts";

type Input = { platform?: string; count?: number; note?: string };

Deno.serve(
  serveJson(async (request) => {
    const caller = await requireUser(request);
    const apiKey = aiKeyOrNull();
    if (!apiKey) return json({ error: aiKeyMissingMessage() }, 503);

    const input = (await request.json()) as Input;
    const result = await writeSocialPosts(
      caller.supabase,
      apiKey,
      caller.userId,
      clean(input.platform, 20),
      Number(input.count ?? 3),
      clean(input.note, 300),
    );
    return json(result);
  }),
);
