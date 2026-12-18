// Web search through the owner's own SearXNG server (set up by
// telegram-bot/setup-search.sh). SEARCH_URL and SEARCH_KEY are Edge Function
// secrets; without them the tool says search isn't set up.

export type WebResult = { title: string; url: string; snippet: string; site: string };
export type WebPage = { site: string; url: string; title: string; text: string };

/** Public web pages only: no local, private or internal addresses. */
export function safeUrl(raw: string): URL | null {
  let url: URL;
  try {
    url = new URL(raw);
  } catch {
    return null;
  }
  if (url.protocol !== "https:" && url.protocol !== "http:") return null;
  if (url.username || url.password) return null;
  const host = url.hostname.toLowerCase().replace(/^\[|\]$/g, "");
  if (!host.includes(".") || /\.(local|internal|lan|home|localhost)$/.test(host)) return null;
  if (host === "localhost" || host.includes(":")) return null; // IPv6 literals
  const ip = /^(\d+)\.(\d+)\.(\d+)\.(\d+)$/.exec(host);
  if (ip) {
    const [a, b] = [Number(ip[1]), Number(ip[2])];
    if (a === 10 || a === 127 || a === 0 || a >= 224) return null;
    if (a === 169 && b === 254) return null;
    if (a === 172 && b >= 16 && b <= 31) return null;
    if (a === 192 && b === 168) return null;
    if (a === 100 && b >= 64 && b <= 127) return null;
  }
  return url;
}

/** A page's readable text: scripts, styles and tags out, entities decoded, spaces squeezed. */
export function pageText(html: string): { title: string; text: string } {
  const title = (/<title[^>]*>([\s\S]*?)<\/title>/i.exec(html)?.[1] ?? "")
    .replace(/\s+/g, " ")
    .trim();
  const text = html
    .replace(
      /<(head|title|script|style|noscript|svg|nav|footer|header|form|iframe)[\s\S]*?<\/\1>/gi,
      " ",
    )
    .replace(/<!--[\s\S]*?-->/g, " ")
    .replace(/<(br|\/p|\/div|\/li|\/h\d|\/tr)[^>]*>/gi, "\n")
    .replace(/<[^>]+>/g, " ")
    .replace(/&nbsp;/g, " ")
    .replace(/&amp;/g, "&")
    .replace(/&pound;/g, "£")
    .replace(/&#163;/g, "£")
    .replace(/&quot;/g, '"')
    .replace(/&#39;|&apos;/g, "'")
    .replace(/&lt;/g, "<")
    .replace(/&gt;/g, ">")
    .replace(/[ \t\r\f\v]+/g, " ")
    .replace(/\n\s*\n+/g, "\n")
    .trim();
  return { title: title.slice(0, 160), text };
}

/** Fetch one public page and keep its readable text (about [limit] characters). */
export async function readPage(
  raw: string,
  fetcher: typeof fetch = fetch,
  limit = 5_000,
  timeoutMs = 8_000,
): Promise<WebPage | { error: string }> {
  const url = safeUrl(raw);
  if (!url) return { error: "That isn't a public web address." };
  try {
    const response = await fetcher(url.toString(), {
      headers: {
        "User-Agent": "Mozilla/5.0 (compatible; FormAndFoliageAssistant/1.0)",
        Accept: "text/html,application/xhtml+xml",
        "Accept-Language": "en-GB,en;q=0.8",
      },
      redirect: "follow",
      signal: AbortSignal.timeout(timeoutMs),
    });
    if (!response.ok) return { error: `The page didn't open (${response.status}).` };
    const type = response.headers.get("content-type") ?? "";
    if (!/html|text\/plain/.test(type)) return { error: "That page isn't text." };
    const html = (await response.text()).slice(0, 1_500_000);
    const { title, text } = pageText(html);
    if (!text) return { error: "The page had no readable text." };
    return {
      site: url.hostname.replace(/^www\./, ""),
      url: url.toString(),
      title,
      text: text.slice(0, limit),
    };
  } catch {
    return { error: "The page didn't open in time." };
  }
}

/** Questions that need the web: prices, opening times, products, news, where to buy. */
export function looksLikeWebQuestion(text: string): boolean {
  const t = text.toLowerCase();
  if (/\b(my|our)\s+(clients?|invoices?|jobs?|rota|visits?|quotes?|emails?|enquir)/.test(t))
    return false;
  return /\b(price of|how much (is|are|does|do) (a|an|the)\b|cost of (a|an|the)\b|cheapest|where (can i|to) buy|in stock|opening (times|hours)|open (on|today|tomorrow|sunday|saturday)|what time does .* (open|close)|latest|news|review(s)? of|best .* (for|to buy)|reviews?\b|near me|phone number for|website for|regulations?|legal to|allowed to (burn|cut|fell)|tree preservation|hedge(row)? (law|rules)|nesting season)\b/.test(
    t,
  );
}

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
): Promise<{ answers: string[]; results: WebResult[]; pages?: WebPage[] } | { error: string }> {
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
    // Snippets rarely hold the detail (a price, the hours), so read the top two
    // pages too, side by side, and hand over their text.
    const pages = (
      await Promise.all(tidy.results.slice(0, 2).map((r) => readPage(r.url, fetcher, 3_000, 6_000)))
    ).filter((p): p is WebPage => "text" in p);
    return { ...tidy, pages };
  } catch {
    return { error: "Web search didn't answer just now." };
  }
}
