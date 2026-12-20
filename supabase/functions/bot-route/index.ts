// The Telegram bot's interpreter: turns a message the bot's own parsers didn't
// recognise into its commands, or into a figures question it answers itself.
// See _shared/bot-route.ts. Signed in only, so it can't be used as a free
// token faucet; it reads nothing from the database.
import { aiChat, aiKeyMissingMessage, aiKeyOrNull, parseModelJson } from "../_shared/ai.ts";
import {
  buildPrompt,
  cleanReceipt,
  cleanRoute,
  type Example,
  RECEIPT_PROMPT,
} from "../_shared/bot-route.ts";
import { json, serveJson } from "../_shared/http.ts";
import { requireUser } from "../_shared/supabase.ts";

function list(value: unknown, max: number, each: number): string[] {
  return Array.isArray(value)
    ? value
        .filter((v): v is string => typeof v === "string" && v.trim() !== "")
        .slice(-max)
        .map((v) => v.trim().slice(0, each))
    : [];
}

function examples(value: unknown): Example[] {
  if (!Array.isArray(value)) return [];
  return value
    .slice(-25)
    .map((e) => {
      const r = (e && typeof e === "object" ? e : {}) as Record<string, unknown>;
      return { text: list([r.text], 1, 300)[0] ?? "", commands: list(r.commands, 6, 300) };
    })
    .filter((e) => e.text && e.commands.length);
}

Deno.serve(
  serveJson(async (request) => {
    await requireUser(request);
    const apiKey = aiKeyOrNull();
    if (!apiKey) return json({ error: aiKeyMissingMessage() }, 503);

    const body = (await request.json()) as Record<string, unknown>;

    // A photo with no caption: is it a receipt, and for how much?
    if (body.mode === "receipt") {
      const image = typeof body.image === "string" ? body.image : "";
      const mime =
        typeof body.mime === "string" && /^image\/[a-z+.-]+$/.test(body.mime)
          ? body.mime
          : "image/jpeg";
      if (!image || image.length > 8_000_000) return json({ error: "image is required" }, 400);
      const reply = await aiChat(
        apiKey,
        {
          max_tokens: 300,
          response_format: { type: "json_object" },
          messages: [
            {
              role: "user",
              content: [
                { type: "text", text: RECEIPT_PROMPT },
                { type: "image_url", image_url: { url: `data:${mime};base64,${image}` } },
              ],
            },
          ],
        },
        "Bot receipt",
        "fast",
      );
      let parsed: unknown = {};
      try {
        parsed = parseModelJson(reply.choices?.[0]?.message?.content ?? "");
      } catch {
        /* not readable: treated as not a receipt */
      }
      return json(cleanReceipt(parsed));
    }

    const text = typeof body.text === "string" ? body.text.trim().slice(0, 1500) : "";
    const today =
      typeof body.today === "string" && /^\d{4}-\d{2}-\d{2}$/.test(body.today) ? body.today : "";
    if (!text || !today) return json({ error: "text and today are required" }, 400);

    const { system, user } = buildPrompt({
      text,
      today,
      clients: list(body.clients, 400, 80),
      recent: list(body.recent, 4, 300),
      lastAnswer: typeof body.last_answer === "string" ? body.last_answer.slice(0, 1200) : "",
      examples: examples(body.examples),
    });
    const reply = await aiChat(
      apiKey,
      {
        max_tokens: 600,
        response_format: { type: "json_object" },
        messages: [
          { role: "system", content: system },
          { role: "user", content: user },
        ],
      },
      "Bot route",
      "fast",
    );
    const content = reply.choices?.[0]?.message?.content ?? "";
    let parsed: unknown = {};
    try {
      parsed = parseModelJson(content);
    } catch {
      console.error("Bot route: unreadable reply", content.slice(0, 300));
    }
    return json(cleanRoute(parsed));
  }),
);
