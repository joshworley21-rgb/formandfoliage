# Edge Functions

These replace the server functions and API routes the CRM used to run inside the
web app. Moving them here is what lets the app ship as a standalone Android app:
the phone talks to Supabase directly, and nothing needs a web server.

| Function             | Replaces                                                         | Who may call it                          |
| -------------------- | ---------------------------------------------------------------- | ---------------------------------------- |
| `create-invoice`     | `createInvoice` server fn                                        | signed-in user                           |
| `send-invoice-email` | `sendInvoiceEmail` server fn                                     | signed-in user                           |
| `email-status`       | `getResendStatus` server fn                                      | signed-in user                           |
| `send-test-email`    | `sendTestEmail` server fn                                        | signed-in user                           |
| `send-quote-email`   | new — emails a quote with its accept link                        | signed-in user                           |
| `public-enquiry`     | `POST /api/public/enquiry`                                       | anyone (public form)                     |
| `public-quote`       | new — customer views and answers a quote                         | anyone with the link                     |
| `payment-reminders`  | `POST /api/public/hooks/payment-reminders`                       | scheduler only, via the service-role key |
| `voice-route`        | new — the voice assistant's cloud fallback                       | signed-in user                           |
| `business-profile`   | new — reads the business website and distils Secretary's profile | signed-in user                           |
| `enquiry-reply`      | new — Secretary's inbox: sorts an enquiry and drafts a reply     | signed-in user                           |
| `social-posts`       | new — Secretary's social desk: posts from recent jobs            | signed-in user                           |
| `secretary-chat`     | new — the Secretary chat button, linked to all of the above      | signed-in user                           |
| `mailbox`            | new — email inbox over IMAP: sync, sort into folders, drafts     | signed-in user                           |
| `team`               | new — Team tab: helper threads, Team room, the team's updates    | signed-in user                           |

`public-quote` is how the customer's accept page reaches a quote: the `quotes`
table has no anon policy, so this function is the only way in and it returns
only the fields that page needs.

All AI requests go through `_shared/ai.ts`. By default that is Google Gemini's
free tier (`GEMINI_API_KEY`). Conversations with the owner use
`gemini-3.8-flash` (about 20 free requests a day) and drop back to
`gemini-3.5-flash-lite`, then `gemini-3.1-flash-lite`, when a model's free
allowance runs out; background work starts on Flash-Lite. Every helper's
instructions open with a short briefing of the business (`_shared/briefing.ts`):
today's and tomorrow's jobs, money owed and overdue, drafts, unbilled work,
new enquiries and quotes waiting. Set
`AI_PROVIDER=openai` and `OPENAI_API_KEY` to use OpenAI instead, and `AI_MODEL`
to override the model. Errors shown in the app are plain-English; the raw
response from the AI service goes to the function logs.

The Team helpers share two things between their chats (`_shared/team-notes.ts`):
**team notes**, short facts in `team_notes` that every helper reads before
answering and saves with `save_note` when the owner tells one of them something
lasting; and **handovers**, where `hand_over` posts an unread message into a
teammate's thread so the job is waiting there. The owner edits the notes from
the Team tab.

`voice-route` holds the AI key and the illustrative rate card, so the
assistant can answer live-pricing and quote turns without a key inside the APK.

`business-profile` is the third AI consumer. It is started only
when the owner taps "Learn from website" in Settings, fetches a handful of
public pages from the address they entered, and returns a compact profile.
There is no background crawl. Deploy it with
`supabase functions deploy business-profile`.

`enquiry-reply` is the fourth. It runs only when the owner taps "Draft reply"
in Secretary → Inbox. It reads that one enquiry through the caller's RLS and the
business profile from settings, and returns a sort (job type, urgency, spam) and
a draft email. It never sends anything: the phone opens the draft in the
owner's mail app. Deploy with `supabase functions deploy enquiry-reply`.

`social-posts` is the fifth. It runs when the owner taps "Write posts" in
Secretary → Social, reads the last three weeks of visit descriptions (dates,
hours and what was done only: no client names, addresses or money) plus the
business profile, and returns a few captions with hashtags and a photo idea. It
posts nothing: the phone hands the caption and a photo to the share sheet.
Deploy with `supabase functions deploy social-posts`.

`secretary-chat` is the chat behind the floating button. It answers with
AI tool calls that read enquiries, quotes, invoices, the rota and clients
through the caller's RLS, and drafts with the same code as `enquiry-reply`,
`social-posts` and the Chase list (`_shared/secretary.ts`). Missed calls come
from the phone in the request, since only the phone has the call log. Drafts
are returned as action cards; the phone files them into Inbox, Chase and
Social. Nothing is sent or changed by the function.

`create-invoice` has to run here rather than on the phone because
`next_invoice_number()` is granted to `service_role` only — invoice numbers must
not be skippable from the client. `send-invoice-email` and friends run here
because they hold the Resend API key.

## One-time setup

Setting up a brand-new Supabase project? Follow `supabase/SETUP.md` instead —
it covers this along with everything else. These steps are for a project that
already exists.

```sh
# 1. Install the CLI (see supabase.com/docs/guides/cli for other platforms)
npm install -g supabase

# 2. Sign in and link this repo to the project
supabase login
supabase link --project-ref <your-project-ref>

# 3. Give the functions their secrets. SUPABASE_URL, SUPABASE_ANON_KEY and
#    SUPABASE_SERVICE_ROLE_KEY are provided by the platform automatically.
supabase secrets set RESEND_API_KEY=re_your_key_here

#    The AI helpers (Ivy and the team, inbox sorting, drafts, voice). Free key
#    from https://aistudio.google.com/apikey
supabase secrets set GEMINI_API_KEY=your_gemini_key
#    Optional: use OpenAI instead (paid).
# supabase secrets set AI_PROVIDER=openai OPENAI_API_KEY=sk-...
```

## Deploy

```sh
supabase functions deploy
```

`supabase/config.toml` already records which functions skip JWT verification, so
no extra flags are needed. To deploy a single one:

```sh
supabase functions deploy send-invoice-email
```

## Scheduling the payment reminders

The sweep only chases clients with `clients.payment_reminders` set, which is off
for everyone until it is ticked on the client. It used to chase everybody, which
meant a scheduled run emailed customers nobody had decided to chase; a run now
reports `optedOut` alongside `sent` and `skipped` so "nothing went out" can be
told apart from "nothing is switched on".

The sweep used to be a webhook someone had to call. Schedule it in the database
instead — run this once in the SQL editor, replacing the placeholder with your
service-role key:

```sql
create extension if not exists pg_cron;
create extension if not exists pg_net;

select cron.schedule(
  'payment-reminders',
  '0 8 * * *',  -- 08:00 UTC daily
  $$
  select net.http_post(
    url     := 'https://<project-ref>.supabase.co/functions/v1/payment-reminders',
    headers := jsonb_build_object(
      'Content-Type',  'application/json',
      'Authorization', 'Bearer YOUR_SERVICE_ROLE_KEY'
    ),
    body    := '{}'::jsonb
  );
  $$
);
```

The function refuses any caller that does not present the service-role key, so
the schedule is the only thing that can trigger a run.

## Checking a deploy

```sh
# Should report {"connected":true} once RESEND_API_KEY is set
curl -X POST https://<project-ref>.supabase.co/functions/v1/email-status \
  -H "Authorization: Bearer YOUR_USER_ACCESS_TOKEN"

# Reminder sweep, dry of any effect if nothing is due
curl -X POST https://<project-ref>.supabase.co/functions/v1/payment-reminders \
  -H "Authorization: Bearer YOUR_SERVICE_ROLE_KEY"
```

Logs for every function are in the dashboard under Edge Functions → Logs.

## Email (IMAP)

`mailbox` connects Secretary to the business mailbox over IMAP, the way the
Outlook app does. It is set up for Hostinger (`imap.hostinger.com`, port 993)
but takes any IMAP host. The owner enters the mailbox address and password in
Secretary → Inbox; the function logs in once to check them, then stores the
password encrypted (AES-GCM, key from `MAIL_ENCRYPTION_KEY` or derived from the
service-role key) in `mail_connections`, which only the service role can read.

Secretary reads new Inbox mail, sorts it (Enquiries, Customers, Suppliers,
Invoices & receipts, Admin, Newsletters, Junk), moves it into folders under the
Inbox when asked (or automatically with auto-sort on) and saves reply drafts
into the mailbox's Drafts folder, so they appear in Outlook. It never sends
email. No extra secrets are needed.

The earlier Microsoft Graph version (`outlook`, `outlook-callback`) is gone:
Graph only reaches mailboxes Microsoft hosts. If those functions were deployed,
they can be deleted from the Supabase dashboard, along with the
`OUTLOOK_CLIENT_ID` and `OUTLOOK_CLIENT_SECRET` secrets.

## Team

`team` runs the Team tab: a chat thread for each helper (Ivy: Office, Rowan:
Sales, Fern: Social, Basil: Books, Sage: Rota & jobs) and a Team room. Threads
are stored in `team_messages`. Every helper uses the same brain
(`_shared/chat.ts`, also behind `secretary-chat`), so any thread can look things
up, draft replies and nudges, or prepare work to log; the persona only decides
what they think about first.

`check` is the team's own initiative (`_shared/team.ts`), called by the phone's
background check about every 30 minutes and when the Team tab opens: Ivy
fetches email and posts about new enquiries, emails needing a reply and missed
calls, with drafts; Rowan, Basil and Sage post once a day; Fern once a week.
Dedupe keys and `team_announced` stop anything being posted twice. Nothing is
sent: every draft is a card the owner taps.
