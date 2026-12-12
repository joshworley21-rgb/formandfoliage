// Secretary chat for older app versions (the floating button). The brain now
// lives in _shared/chat.ts, shared with the Team threads (`team` function).

import { json, serveJson } from "../_shared/http.ts";
import { requireUser } from "../_shared/supabase.ts";
import { type ChatTurn, type Device, runChat } from "../_shared/chat.ts";

type Input = { messages?: ChatTurn[]; device?: Device };

Deno.serve(
  serveJson(async (request) => {
    const caller = await requireUser(request);
    const apiKey = Deno.env.get("OPENAI_API_KEY");
    if (!apiKey) return json({ error: "OPENAI_API_KEY is not set for this project" }, 503);

    const input = (await request.json()) as Input;
    const history = (input.messages ?? []).filter(
      (m) => (m.role === "user" || m.role === "assistant") && typeof m.content === "string",
    );
    if (history.length === 0 || history[history.length - 1].role !== "user") {
      return json({ error: "Say something first" }, 400);
    }
    const result = await runChat({
      supabase: caller.supabase,
      userId: caller.userId,
      apiKey,
      device: input.device ?? {},
      helper: "room",
      history,
    });
    const named =
      result.speaker === "room"
        ? ""
        : `${result.speaker[0].toUpperCase()}${result.speaker.slice(1)}: `;
    return json({ reply: named + result.reply, actions: result.actions });
  }),
);
