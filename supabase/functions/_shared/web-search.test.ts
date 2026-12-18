import { expect, test } from "bun:test";
import { tidyResults, webSearch } from "./web-search.ts";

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

test("sends the key and the query", async () => {
  let seen: Request | null = null;
  const fake = (async (url: string, init?: RequestInit) => {
    seen = new Request(url, init);
    return new Response(JSON.stringify(sample));
  }) as unknown as typeof fetch;
  const env = (n: string) => ({ SEARCH_URL: "https://1-2-3-4.sslip.io/", SEARCH_KEY: "k" })[n];
  const r = await webSearch("stihl fs 94 price", fake, env);
  expect("results" in r && r.results.length).toBe(2);
  expect(seen!.url).toBe(
    "https://1-2-3-4.sslip.io/search?format=json&language=en-GB&safesearch=1&q=stihl%20fs%2094%20price",
  );
  expect(seen!.headers.get("X-Search-Key")).toBe("k");
});
