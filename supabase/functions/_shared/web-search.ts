// Web search through the owner's own SearXNG server (set up by
// telegram-bot/setup-search.sh). SEARCH_URL and SEARCH_KEY are Edge Function
// secrets; without them the tool says search isn't set up.

export type WebResult = { title: string; url: string; snippet: string; site: string };

/** The top results, trimmed to what the model needs: title, site, link and a snippet. */
export function tidyResults(data: unknown, limit = 6): { answers: string[]; results: WebResult[] } {
  const d = (data ?? {}) as {
    answers?: unknown[];
    infoboxes?: { infobox?: string; content?: string }[];
    results?: { title?: string; url?: string; content?: string }[];
  };
  const answers = [
    ...(d.answers ?? []).map((a) =>
      typeof a === "string" ? a : String((a as { answer?: string })?.answer ?? ""),
    ),
    ...(d.infoboxes ?? []).map((b) => [b.infobox, b.content].filter(Boolean).join(": ")),
  ]
    .map((a) => a.trim().slice(0, 600))
    .filter(Boolean)
    .slice(0, 2);
  const seen = new Set<string>();
  const results: WebResult[] = [];
  for (const r of d.results ?? []) {
    if (!r.url || !/^https?:\/\//.test(r.url) || seen.has(r.url)) continue;
    seen.add(r.url);
    let site = "";
    try {
      site = new URL(r.url).hostname.replace(/^www\./, "");
    } catch {
      continue;
    }
    results.push({
      title: (r.title ?? "").trim().slice(0, 160),
      url: r.url,
      snippet: (r.content ?? "").replace(/\s+/g, " ").trim().slice(0, 400),
      site,
    });
    if (results.length >= limit) break;
  }
  return { answers, results };
}

export async function webSearch(
  query: string,
  fetcher: typeof fetch = fetch,
  env: (name: string) => string | undefined = (n) => Deno.env.get(n),
): Promise<{ answers: string[]; results: WebResult[] } | { error: string }> {
  const base = (env("SEARCH_URL") ?? "").replace(/\/+$/, "");
  const key = env("SEARCH_KEY") ?? "";
  if (!base || !key) return { error: "Web search isn't set up yet." };
  const q = query.replace(/\s+/g, " ").trim().slice(0, 200);
  if (!q) return { error: "What should I search for?" };
  try {
    const response = await fetcher(
      `${base}/search?format=json&language=en-GB&safesearch=1&q=${encodeURIComponent(q)}`,
      { headers: { "X-Search-Key": key }, signal: AbortSignal.timeout(12_000) },
    );
    if (!response.ok) return { error: "Web search didn't answer just now." };
    const tidy = tidyResults(await response.json());
    if (!tidy.results.length && !tidy.answers.length)
      return { error: "The search found nothing useful." };
    return tidy;
  } catch {
    return { error: "Web search didn't answer just now." };
  }
}
