// One place that knows which AI service the functions talk to.
//
// Default: Google Gemini's free tier, through its OpenAI-compatible endpoint,
// so every caller keeps sending the same chat-completions request it always
// has. OpenAI still works as an alternative.
//
// Secrets (supabase secrets set ...):
//   GEMINI_API_KEY   free key from https://aistudio.google.com/apikey
//   AI_PROVIDER      optional: "gemini" or "openai". When unset, Gemini is used
//                    if GEMINI_API_KEY is set, otherwise OpenAI.
//   AI_MODEL         optional: the everyday model (default Flash-Lite).
//   AI_MODEL_SMART   optional: the model for conversations with the owner
//                    (default Gemini Flash). Falls back to the everyday model
//                    when its free daily allowance runs out.
//   OPENAI_API_KEY   only needed when AI_PROVIDER=openai (or no Gemini key).
//
// Errors thrown from here are written for the person using the app; the raw
// response from the AI service goes to the function logs instead.

type Provider = "gemini" | "openai";

/**
 * "smart": the owner is waiting on a reply, so use the cleverest free model.
 * "fast": background work (sorting mail, room chatter), where volume matters.
 */
export type AiTier = "smart" | "fast";

const PROVIDERS: Record<
  Provider,
  { url: string; keyName: string; model: string; smart: string; spare: string[] }
> = {
  gemini: {
    url: "https://generativelanguage.googleapis.com/v1beta/openai/chat/completions",
    keyName: "GEMINI_API_KEY",
    // Flash-Lite has far higher free daily limits than Flash (about 500
    // requests a day against 20), so it does the everyday work.
    model: "gemini-3.5-flash-lite",
    smart: "gemini-3.8-flash",
    // Each model has its own free allowance: the older Flash-Lite is a
    // second helping when the first runs out.
    spare: ["gemini-3.1-flash-lite"],
  },
  openai: {
    url: "https://api.openai.com/v1/chat/completions",
    keyName: "OPENAI_API_KEY",
    model: "gpt-4o-mini",
    smart: "gpt-4o-mini",
    spare: [],
  },
};

/**
 * Models that just said "no more today", and until when to skip them. Lives
 * as long as the function instance, which is enough to stop every request in
 * a busy minute from trying a model that has already run dry.
 */
const resting = new Map<string, number>();

/** The models to try, best first, for a tier. */
export function modelsFor(provider: Provider, tier: AiTier, now = Date.now()): string[] {
  const config = PROVIDERS[provider];
  const everyday = Deno.env.get("AI_MODEL")?.trim() || config.model;
  const smart = Deno.env.get("AI_MODEL_SMART")?.trim() || config.smart;
  const order = tier === "smart" ? [smart, everyday, ...config.spare] : [everyday, ...config.spare];
  const unique = [...new Set(order)];
  const awake = unique.filter((model) => (resting.get(model) ?? 0) <= now);
  // Never leave nothing to try: if all are resting, try the everyday one.
  return awake.length ? awake : [everyday];
}

/** Worth trying the next model: out of allowance, unknown model or a server fault. */
function tryNext(status: number, detail: string): boolean {
  if (status === 429 || status >= 500 || status === 404) return true;
  return (
    status === 400 && /model/i.test(detail) && /not (found|supported)|unknown|invalid/i.test(detail)
  );
}

/** An error whose message is safe to show to the person using the app. */
export class AiError extends Error {
  constructor(
    message: string,
    readonly status: number,
  ) {
    super(message);
    this.name = "AiError";
  }
}

export function aiProvider(): Provider {
  const chosen = (Deno.env.get("AI_PROVIDER") ?? "").trim().toLowerCase();
  if (chosen === "openai" || chosen === "gemini") return chosen;
  if (Deno.env.get("GEMINI_API_KEY")) return "gemini";
  if (Deno.env.get("OPENAI_API_KEY")) return "openai";
  return "gemini";
}

/** The key for the chosen AI service, or null when none is set. */
export function aiKeyOrNull(): string | null {
  return Deno.env.get(PROVIDERS[aiProvider()].keyName)?.trim() || null;
}

/** The key for the chosen AI service; throws a readable AiError when missing. */
export function aiKey(): string {
  const key = aiKeyOrNull();
  if (!key) throw new AiError(aiKeyMissingMessage(), 503);
  return key;
}

/** The message to send back when aiKeyOrNull() found nothing. */
export function aiKeyMissingMessage(): string {
  return `The AI assistant isn't set up yet: add ${PROVIDERS[aiProvider()].keyName} to the project's secrets.`;
}

function friendlyFailure(status: number, provider: Provider, detail: string): string {
  const service = provider === "gemini" ? "Google Gemini" : "OpenAI";
  const keyName = PROVIDERS[provider].keyName;
  // Gemini answers a bad key with 400 "API key not valid".
  if (status === 401 || status === 403 || (status === 400 && /api[ _]?key/i.test(detail))) {
    return `The AI key isn't working any more (${service} refused it). Create a new key and update ${keyName}.`;
  }
  if (status === 429) {
    return provider === "gemini"
      ? "The free AI allowance is used up for now. Try again in a minute, or tomorrow if the daily limit has been reached."
      : "The AI service is busy or out of credit. Try again shortly.";
  }
  if (status >= 500) return `${service} is having problems right now. Try again shortly.`;
  return `The AI request didn't work (${service} said ${status}).`;
}

/**
 * Adds one to today's count of AI requests (see the ai_usage table), so the
 * owner can see how near the day is to the free allowance. Never waits on or
 * fails the answer: a lost count is better than a lost reply.
 */
function recordUsage(provider: Provider, model: string, limited: boolean): void {
  if (!Deno.env.get("SUPABASE_URL") || !Deno.env.get("SUPABASE_SERVICE_ROLE_KEY")) return;
  import("./supabase.ts")
    .then(({ adminClient }) =>
      adminClient().rpc("bump_ai_usage", {
        p_provider: provider,
        p_model: model,
        p_limited: limited,
      }),
    )
    .then((result) => {
      if (result?.error) console.error("AI usage count", result.error.message);
    })
    .catch((error) => console.error("AI usage count", error));
}

/**
 * One chat-completions request. `body` is the usual OpenAI-shaped body without
 * a model; the model is filled in here. Returns the parsed JSON response.
 */
export async function aiChat(
  apiKey: string,
  body: Record<string, unknown>,
  label = "AI",
  tier: AiTier = "fast",
  options: { deadline?: number; effort?: "minimal" | "low" | "medium" | "high" } = {},
): Promise<{ choices?: { message?: Record<string, unknown> & { content?: string | null } }[] }> {
  const provider = aiProvider();
  const config = PROVIDERS[provider];
  const base: Record<string, unknown> = { ...body };
  if (provider === "gemini") {
    // Gemini 3 models think before answering and that thinking counts against
    // max_tokens, so leave room for it. Google also advises keeping their
    // default temperature for these models.
    // Flash thinks at "medium" by default, so it gets more room.
    if (typeof base.max_tokens === "number") base.max_tokens += tier === "smart" ? 4_096 : 2_048;
    delete base.temperature;
    // Less thinking answers sooner. Chat turns don't need deep reasoning.
    if (options.effort) base.reasoning_effort = options.effort;
  }

  const models = modelsFor(provider, tier);
  let last: { status: number; detail: string } | null = null;
  let timedOut = false;
  for (const [index, model] of models.entries()) {
    // One slow reply mustn't hold up the whole answer: each try gets up to 45s,
    // less if the caller's deadline is nearer. With under 8s left, a next model
    // has no real chance, so stop there.
    const left = options.deadline ? options.deadline - Date.now() : 45_000;
    if (index > 0 && left < 8_000) break;
    let response: Response;
    try {
      response = await fetch(config.url, {
        method: "POST",
        headers: { Authorization: `Bearer ${apiKey}`, "Content-Type": "application/json" },
        body: JSON.stringify({ ...base, model }),
        signal: AbortSignal.timeout(Math.max(5_000, Math.min(45_000, left))),
      });
    } catch (error) {
      console.error(`${label}: could not reach ${provider} ${model}`, error);
      if (error instanceof DOMException && error.name === "TimeoutError") {
        // A slow model is often slow for a few minutes: rest it briefly and
        // let the next (lighter, faster) one answer instead of giving up.
        timedOut = true;
        resting.set(model, Date.now() + 120_000);
        continue;
      }
      throw new AiError("Couldn't reach the AI service. Try again shortly.", 502);
    }
    recordUsage(provider, model, response.status === 429);
    if (response.ok) {
      if (index > 0)
        console.log(`${label}: answered by ${model} after ${models[0]} was unavailable`);
      return await response.json();
    }
    const detail = (await response.text()).slice(0, 500);
    // A model that won't take a thinking level gets one more try without it.
    if (
      response.status === 400 &&
      "reasoning_effort" in base &&
      /reasoning|thinking/i.test(detail)
    ) {
      console.error(`${label}: ${model} refused reasoning_effort; trying without it`);
      delete base.reasoning_effort;
      models.splice(index + 1, 0, model);
      continue;
    }
    console.error(`${label}: ${provider} ${model} HTTP ${response.status}`, detail);
    last = { status: response.status, detail };
    timedOut = false;
    if (!tryNext(response.status, detail)) break;
    // A daily cap rests the model for an hour; a per-minute one, a minute.
    if (response.status === 429) {
      resting.set(model, Date.now() + (/per ?day|daily|PerDay/i.test(detail) ? 3_600_000 : 60_000));
    } else if (response.status === 404 || response.status === 400) {
      resting.set(model, Date.now() + 3_600_000);
    }
  }
  if (timedOut || !last) {
    throw new AiError("The AI took too long to answer. Try again in a moment.", 504);
  }
  throw new AiError(friendlyFailure(last.status, provider, last.detail), 502);
}

/** Parse model output as JSON, tolerating a ```json fence around it. */
export function parseModelJson(content: string): unknown {
  const trimmed = content.trim();
  const fenced = trimmed.match(/^```(?:json)?\s*([\s\S]*?)\s*```$/i);
  return JSON.parse(fenced ? fenced[1] : trimmed);
}
