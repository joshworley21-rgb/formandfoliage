// The Telegram bot's interpreter. The bot understands a fixed set of phrasings
// with its own parsers, and each of those has its confirmations and Undo. When
// a message doesn't match any of them (odd wording, typos, several jobs in one
// message, a question about the figures), one quick, free model call rewrites
// it into those phrasings, or into a figures question the bot answers from the
// CRM itself. The model never touches the data: it only translates.

export const METRICS = [
  "earned", // value of work done (visits), materials included
  "hours", // hours worked
  "visits", // number of visits
  "materials", // materials charged
  "invoiced", // invoices issued
  "received", // money received on invoices
  "owed", // unpaid invoices now
  "expected", // this month: paid in so far, plus what's owed, in draft and not invoiced
  "unbilled", // work not invoiced yet
  "top_clients", // clients ranked by work done
  "costs", // running costs
  "profit", // work done minus materials and running costs, before and after tax
] as const;
export type Metric = (typeof METRICS)[number];

export type QuoteItem = {
  description: string;
  quantity: number;
  unit: "hour" | "day" | "item";
  unit_price: number | null; // only when he said a price
  labour: boolean;
};

export type RouteStep =
  | { command: string }
  | { stats: { metric: Metric; from: string | null; to: string | null; client: string | null } }
  | { quote: { client: string; items: QuoteItem[]; notes: string | null } }
  | { one_off: OneOff };

/** An invoice typed out in the message, for work that was never logged as visits. */
export type OneOff = {
  client: string;
  address: string | null;
  lines: { description: string; quantity: number; unit_price: number; date: string | null }[];
};

/** A wording he's used before and the commands he confirmed it meant. */
export type Example = { text: string; commands: string[] };

export type Route = { steps: RouteStep[]; question: string | null; team: boolean };

export type RouteInput = {
  text: string;
  today: string; // YYYY-MM-DD, UK
  clients: string[];
  recent: string[]; // the owner's last few messages, oldest first
  lastAnswer?: string; // the bot's last answer to him, if any
  examples?: Example[]; // his own wordings, confirmed, newest last
};

const COMMANDS = `log 3 hours at Hazel
log 3 hours at Hazel yesterday            (or: on Monday, on 4 Dec)
add a hedge cutting visit for Hazel, full day £350, plus waste removed £60, 4th December
                                           (work at a stated price; extras after "plus")
£42 bark for Hazel                         (materials bought for a client today)
book Hazel Tuesday 9am for 3 hours
book Hazel every 2 weeks on Tuesdays at 9 for 3 hours
move Hazel to Friday
Hazel cancelled
invoice Hazel                              (or: invoice Hazel for last month / this month)
send Hazel's invoice                       (email or WhatsApp her newest invoice)
which quotes are waiting
rates check                                (who's on an old hourly rate)
Tom paid £120
chase Peter                                (a payment reminder for an overdue invoice)
note for Hazel: wants the laurel cut back
remind me at 8 tomorrow to call Hazel
remind me to order bark                    (no time: goes on the list)
add a new client Jane Smith, 12 High St, HP5 1AA, 07700 900123, £35 an hour
change Hazel's rate to £38 an hour
what's on tomorrow                         (or: today, this week, next week, Thursday)
am I free Thursday
when am I next at Hazel's
when did I last see Hazel
Hazel's phone number                       (or: address)
who owes me
what's not invoiced
any unlogged visits
what did you do today
undo that`;

export function buildPrompt(input: RouteInput): { system: string; user: string } {
  const system = `You translate messages from the owner of a UK gardening business to his
Telegram assistant into the assistant's own commands. You never answer the
message yourself and never invent facts.

The assistant understands exactly these command shapes (examples):
${COMMANDS}

Return JSON only:
{"steps": [ ... ], "question": null, "team": false}

Each step is either
  {"command": "<one command in one of the shapes above>"}
or, for a question about the business's figures,
  {"stats": {"metric": "<metric>", "from": "YYYY-MM-DD" or null, "to": "YYYY-MM-DD" or null, "client": "<client name>" or null}}
metric is one of: ${METRICS.join(", ")}.
or, for a quote he wants drafted ("quote Hazel for 20m2 turf and two days' labour"),
  {"quote": {"client": "<client or person's name>", "items": [{"description": "Turf", "quantity": 20, "unit": "item", "unit_price": null, "labour": false}], "notes": null}}
or, for an invoice he spells out himself (the work and its price, e.g. "invoice
Jo Smith, 4 hours at £30 general maintenance" or "bill Tom £250 for the fence"),
which is never "invoice Hazel" on its own,
  {"one_off": {"client": "<name>", "address": "<address he gave, or null>", "lines": [{"description": "General maintenance (2 visits)", "quantity": 4, "unit_price": 30, "date": null}]}}
quantity is hours when he priced by the hour, else 1 with the whole price;
date (YYYY-MM-DD) only when he gave the day. Every line needs the price he
gave: if he gave none, ask him for it in "question" instead.
For a quote, unit is "hour", "day" or "item" (anything counted: m², bags, metres, each; put
the measure in the description, e.g. "Turf (m²)"). unit_price only when he
gave a price for one unit, otherwise null: never guess a price. labour is true
for his own time.
"to" is inclusive. "this month", "last month", "this year" (the UK tax year
runs 6 April to 5 April: say so only if he says "tax year"), "November",
"last week" become dates using today's date. No period means from/to null.
"How much did I make/earn" is earned. "How much have I been paid" is received.
"After tax", "take home" and "what's left" are profit; "revenue after tax" is earned.
"What should come in once everyone's paid" is expected.

Rules:
- Use the client names from the list exactly as written there; fix typos and
  first names to the closest one. If the name isn't close to any, keep his word.
- Several jobs in one message become several steps, in the order he said them.
- Keep every number, price, time and date he gave. Turn words into the
  command's wording ("a full day" stays "full day"; "half three" is 3:30pm).
  Write dates as he said them, or as "on 4 Dec" style.
- "it", "her", "them", "all", "those", "same again" refer first to the
  bot's last answer (when given), then to his recent messages. "Raise them
  all" after a list of clients means one step per client in that list and
  nobody else. The Clients list is every client he has: it's there for
  spelling names, and is never what "them" or "all" means.
- Clearing or emptying the rota ("remove everything while I'm away") is the
  team's job, never a cancellation per client: return "team": true.
- If nothing above fits (an email to draft, an enquiry, advice, chat, a
  question about something other than his own figures), return
  {"steps": [], "question": null, "team": true}.
- If a job is clearly meant but something essential is missing (who, or how
  many hours), return no steps and put one short question for him in
  "question", in plain British English.`;

  const examples = (input.examples ?? []).slice(-25);
  const learned = examples.length
    ? `How he has worded things before, and what he confirmed he meant (follow these):\n${examples
        .map((e) => `- "${e.text}" → ${e.commands.map((c) => `"${c}"`).join(", ")}`)
        .join("\n")}\n`
    : "";
  const user = `Today is ${input.today}.
${learned}
Clients: ${input.clients.slice(0, 400).join("; ") || "(none)"}
${input.lastAnswer ? `The bot's last answer to him:\n${input.lastAnswer}\n` : ""}${input.recent.length ? `His recent messages, oldest first:\n${input.recent.map((r) => `- ${r}`).join("\n")}\n` : ""}
Message: ${input.text}`;
  return { system, user };
}

const ISO = /^\d{4}-\d{2}-\d{2}$/;

function text(value: unknown, max: number): string {
  return typeof value === "string" ? value.replace(/\s+/g, " ").trim().slice(0, max) : "";
}

/** Whatever the model sent, as a route the bot can trust the shape of. */
export function cleanRoute(raw: unknown): Route {
  const body = (raw && typeof raw === "object" ? raw : {}) as Record<string, unknown>;
  const steps: RouteStep[] = [];
  for (const item of Array.isArray(body.steps) ? body.steps.slice(0, 6) : []) {
    if (!item || typeof item !== "object") continue;
    const step = item as Record<string, unknown>;
    const command = text(step.command, 300);
    if (command) {
      steps.push({ command });
      continue;
    }
    const oneOff = cleanOneOff(step.one_off);
    if (oneOff) {
      steps.push({ one_off: oneOff });
      continue;
    }
    const quote = cleanQuote(step.quote);
    if (quote) {
      steps.push({ quote });
      continue;
    }
    const stats = step.stats as Record<string, unknown> | undefined;
    const metric = text(stats?.metric, 20) as Metric;
    if (stats && (METRICS as readonly string[]).includes(metric)) {
      const from = text(stats.from, 10);
      const to = text(stats.to, 10);
      steps.push({
        stats: {
          metric,
          from: ISO.test(from) ? from : null,
          to: ISO.test(to) ? to : null,
          client: text(stats.client, 80) || null,
        },
      });
    }
  }
  const question = steps.length ? null : text(body.question, 300) || null;
  return { steps, question, team: !steps.length && !question };
}

function cleanOneOff(raw: unknown): OneOff | null {
  if (!raw || typeof raw !== "object") return null;
  const o = raw as Record<string, unknown>;
  const client = text(o.client, 80);
  const lines: OneOff["lines"] = [];
  for (const it of Array.isArray(o.lines) ? o.lines.slice(0, 20) : []) {
    if (!it || typeof it !== "object") continue;
    const line = it as Record<string, unknown>;
    const description = text(line.description, 160);
    const quantity = Number(line.quantity ?? 1);
    const price = Number(line.unit_price);
    const date = text(line.date, 10);
    if (!description || !Number.isFinite(quantity) || quantity <= 0 || quantity > 10000) continue;
    if (line.unit_price === null || !Number.isFinite(price) || price <= 0 || price > 100000)
      continue;
    lines.push({
      description,
      quantity: Math.round(quantity * 100) / 100,
      unit_price: Math.round(price * 100) / 100,
      date: ISO.test(date) ? date : null,
    });
  }
  if (!client || !lines.length) return null;
  return { client, address: text(o.address, 200) || null, lines };
}

function cleanQuote(
  raw: unknown,
): { client: string; items: QuoteItem[]; notes: string | null } | null {
  if (!raw || typeof raw !== "object") return null;
  const q = raw as Record<string, unknown>;
  const client = text(q.client, 80);
  const items: QuoteItem[] = [];
  for (const it of Array.isArray(q.items) ? q.items.slice(0, 20) : []) {
    if (!it || typeof it !== "object") continue;
    const item = it as Record<string, unknown>;
    const description = text(item.description, 160);
    const quantity = Number(item.quantity);
    const price =
      item.unit_price === null || item.unit_price === undefined ? null : Number(item.unit_price);
    if (!description || !Number.isFinite(quantity) || quantity <= 0 || quantity > 100000) continue;
    const unit = item.unit === "hour" || item.unit === "day" ? item.unit : "item";
    items.push({
      description,
      quantity: Math.round(quantity * 100) / 100,
      unit,
      unit_price:
        price !== null && Number.isFinite(price) && price >= 0
          ? Math.round(price * 100) / 100
          : null,
      labour: item.labour === true || unit !== "item",
    });
  }
  if (!client || !items.length) return null;
  return { client, items, notes: text(q.notes, 400) || null };
}

// ---------------------------------------------------------------------------
// Receipts: a photo sent with no caption, read for its total.
// ---------------------------------------------------------------------------

export type Receipt = {
  receipt: boolean;
  total: number | null;
  what: string | null;
  supplier: string | null;
};

export const RECEIPT_PROMPT = `Is this photo a shop receipt or a supplier invoice? Reply with JSON only:
{"receipt": true or false, "total": <the amount paid, in pounds, as a number, or null>,
 "what": "<two to four words for what was bought, e.g. 'bark mulch' or 'hedge trimmer blades'>",
 "supplier": "<the shop's name, or null>"}
A photo of a garden, a person or anything else is {"receipt": false, "total": null, "what": null, "supplier": null}.
Never guess a total you can't read.`;

export function cleanReceipt(raw: unknown): Receipt {
  const r = (raw && typeof raw === "object" ? raw : {}) as Record<string, unknown>;
  const total = Number(r.total);
  const ok = r.receipt === true && Number.isFinite(total) && total > 0 && total < 100000;
  return {
    receipt: ok,
    total: ok ? Math.round(total * 100) / 100 : null,
    what: ok ? text(r.what, 60) || "materials" : null,
    supplier: ok ? text(r.supplier, 60) || null : null,
  };
}
