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
//   AI_MODEL         optional: override the model, e.g. "gemini-3.8-flash".
//   OPENAI_API_KEY   only needed when AI_PROVIDER=openai (or no Gemini key).
//
// Errors thrown from here are written for the person using the app; the raw
// response from the AI service goes to the function logs instead.

type Provider = "gemini" | "openai";

const PROVIDERS: Record<Provider, { url: string; keyName: string; model: string }> = {
  gemini: {
    url: "https://generativelanguage.googleapis.com/v1beta/openai/chat/completions",
    keyName: "GEMINI_API_KEY",
    // Flash-Lite has far higher free daily limits than Flash, and the team
    // chat can make several requests per message.
    model: "gemini-3.5-flash-lite",
  },
  openai: {
    url: "https://api.openai.com/v1/chat/completions",
    keyName: "OPENAI_API_KEY",
    model: "gpt-4o-mini",
  },
};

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
 * One chat-completions request. `body` is the usual OpenAI-shaped body without
 * a model; the model is filled in here. Returns the parsed JSON response.
 */
export async function aiChat(
  apiKey: string,
  body: Record<string, unknown>,
  label = "AI",
): Promise<{ choices?: { message?: Record<string, unknown> & { content?: string | null } }[] }> {
  const provider = aiProvider();
  const config = PROVIDERS[provider];
  const request: Record<string, unknown> = {
    ...body,
    model: Deno.env.get("AI_MODEL")?.trim() || config.model,
  };
  if (provider === "gemini") {
    // Gemini 3 models think before answering and that thinking counts against
    // max_tokens, so leave room for it. Google also advises keeping their
    // default temperature for these models.
    if (typeof request.max_tokens === "number") request.max_tokens += 2_048;
    delete request.temperature;
  }

  let response: Response;
  try {
    response = await fetch(config.url, {
      method: "POST",
      headers: { Authorization: `Bearer ${apiKey}`, "Content-Type": "application/json" },
      body: JSON.stringify(request),
    });
  } catch (error) {
    console.error(`${label}: could not reach ${provider}`, error);
    throw new AiError("Couldn't reach the AI service. Try again shortly.", 502);
  }
  if (!response.ok) {
    const detail = (await response.text()).slice(0, 500);
    console.error(`${label}: ${provider} HTTP ${response.status}`, detail);
    throw new AiError(friendlyFailure(response.status, provider, detail), 502);
  }
  return await response.json();
}

/** Parse model output as JSON, tolerating a ```json fence around it. */
export function parseModelJson(content: string): unknown {
  const trimmed = content.trim();
  const fenced = trimmed.match(/^```(?:json)?\s*([\s\S]*?)\s*```$/i);
  return JSON.parse(fenced ? fenced[1] : trimmed);
}
