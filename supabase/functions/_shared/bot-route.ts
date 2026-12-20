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
  "unbilled", // work not invoiced yet
  "top_clients", // clients ranked by work done
  "costs", // running costs
  "profit", // work done minus running costs
] as const;
export type Metric = (typeof METRICS)[number];

export type RouteStep =
  | { command: string }
  | { stats: { metric: Metric; from: string | null; to: string | null; client: string | null } };

export type Route = { steps: RouteStep[]; question: string | null; team: boolean };

export type RouteInput = {
  text: string;
  today: string; // YYYY-MM-DD, UK
  clients: string[];
  recent: string[]; // the owner's last few messages, oldest first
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
"to" is inclusive. "this month", "last month", "this year" (the UK tax year
runs 6 April to 5 April: say so only if he says "tax year"), "November",
"last week" become dates using today's date. No period means from/to null.
"How much did I make/earn" is earned. "How much have I been paid" is received.

Rules:
- Use the client names from the list exactly as written there; fix typos and
  first names to the closest one. If the name isn't close to any, keep his word.
- Several jobs in one message become several steps, in the order he said them.
- Keep every number, price, time and date he gave. Turn words into the
  command's wording ("a full day" stays "full day"; "half three" is 3:30pm).
  Write dates as he said them, or as "on 4 Dec" style.
- "it", "her", "them", "same again" refer to his recent messages.
- If nothing above fits (an email to draft, an enquiry, advice, chat, a
  question about something other than his own figures), return
  {"steps": [], "question": null, "team": true}.
- If a job is clearly meant but something essential is missing (who, or how
  many hours), return no steps and put one short question for him in
  "question", in plain British English.`;

  const user = `Today is ${input.today}.
Clients: ${input.clients.slice(0, 400).join("; ") || "(none)"}
${input.recent.length ? `His recent messages, oldest first:\n${input.recent.map((r) => `- ${r}`).join("\n")}\n` : ""}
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
