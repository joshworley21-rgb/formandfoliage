import { expect, test } from "bun:test";
import {
  looksLikeWebQuestion,
  pageText,
  readPage,
  safeUrl,
  tidyResults,
  webSearch,
} from "./web-search.ts";

const sample = {
  answers: ["42"],
  results: [
    { title: "Stihl FS 94", url: "https://www.stihl.co.uk/fs-94", content: "  Price   £449  " },
    { title: "Dup", url: "https://www.stihl.co.uk/fs-94", content: "again" },
    { title: "Bad", url: "javascript:alert(1)", content: "x" },
    { title: "Shop", url: "https://shop.example.com/x", content: "In stock" },
  ],
};

test("results are trimmed, de-duplicated and safe", () => {
  const t = tidyResults(sample);
  expect(t.answers).toEqual(["42"]);
  expect(t.results).toEqual([
    {
      title: "Stihl FS 94",
      url: "https://www.stihl.co.uk/fs-94",
      snippet: "Price £449",
      site: "stihl.co.uk",
    },
    {
      title: "Shop",
      url: "https://shop.example.com/x",
      snippet: "In stock",
      site: "shop.example.com",
    },
  ]);
});

test("without the secrets it says search isn't set up", async () => {
  const r = await webSearch("stihl", fetch, () => undefined);
  expect(r).toEqual({ error: "Web search isn't set up yet." });
});

test("search sends the key and reads the top pages", async () => {
  const urls: string[] = [];
  let key: string | null = null;
  const fake = (async (url: string, init?: RequestInit) => {
    urls.push(url);
    if (url.includes("/search?")) {
      key = new Headers(init?.headers).get("X-Search-Key");
      return new Response(JSON.stringify(sample));
    }
    return new Response(
      "<html><title>Stihl FS 94</title><script>x()</script><p>Price &pound;449.00</p></html>",
      {
        headers: { "content-type": "text/html" },
      },
    );
  }) as unknown as typeof fetch;
  const env = (n: string) => ({ SEARCH_URL: "https://1-2-3-4.sslip.io/", SEARCH_KEY: "k" })[n];
  const r = await webSearch("stihl fs 94 price", fake, env);
  expect(urls[0]).toBe(
    "https://1-2-3-4.sslip.io/search?format=json&language=en-GB&safesearch=1&q=stihl%20fs%2094%20price",
  );
  expect(key).toBe("k");
  expect("pages" in r && r.pages?.[0]?.text).toBe("Price £449.00");
});

test("only public pages are opened", () => {
  expect(safeUrl("https://www.stihl.co.uk/x")).not.toBeNull();
  for (const bad of [
    "http://localhost/",
    "http://127.0.0.1/",
    "http://10.0.0.5/",
    "http://192.168.1.1/",
    "http://169.254.169.254/latest",
    "file:///etc/passwd",
    "http://[::1]/",
    "http://router.local/",
    "http://intranet/",
  ]) {
    expect(safeUrl(bad)).toBeNull();
  }
});

test("page text drops scripts and decodes pounds", () => {
  expect(pageText("<title> A </title><style>.x{}</style><div>£1 &amp; &pound;2</div>")).toEqual({
    title: "A",
    text: "£1 & £2",
  });
});

test("reading a page refuses private addresses without fetching", async () => {
  const r = await readPage("http://127.0.0.1/", (() => {
    throw new Error("should not fetch");
  }) as unknown as typeof fetch);
  expect(r).toEqual({ error: "That isn't a public web address." });
});

test("which questions go to the web first", () => {
  expect(looksLikeWebQuestion("price of a Stihl FS 94?")).toBe(true);
  expect(looksLikeWebQuestion("What time does B&Q Aylesbury open on Sunday")).toBe(true);
  expect(looksLikeWebQuestion("how much is a Honda HRX mower")).toBe(true);
  expect(looksLikeWebQuestion("how much do my clients owe")).toBe(false);
  expect(looksLikeWebQuestion("log 3 hours at Sunny")).toBe(false);
});
