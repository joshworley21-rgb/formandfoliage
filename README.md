# JW Garden Services CRM

A CRM for a gardening business: clients, a visit schedule, hours and materials,
one-click invoicing, emailed quotes, and a website enquiry
inbox.

The business runs from the native Android app in `native-android/`. The only
thing behind it is Supabase — there is no server of our own to keep alive.

## How it fits together

| Piece                           | What it does                                                                                                                                                                      |
| ------------------------------- | --------------------------------------------------------------------------------------------------------------------------------------------------------------------------------- |
| Android app (`native-android/`) | The CRM itself, written in Kotlin. See `native-android/README.md`.                                                                                                                |
| Supabase                        | Postgres with row-level security, auth, and file storage for invoice PDFs.                                                                                                        |
| Edge Functions                  | The jobs that need a server: invoice numbering, sending email, the public enquiry and quote endpoints, overdue reminders, and the AI helpers. See `supabase/functions/README.md`. |
| Customer pages (`src/`)         | A small website with the page customers open in a browser: the enquiry form linked from the business website.                                                                     |

## Customer pages

Needs [Bun](https://bun.sh).

```sh
bun install
bun run dev      # http://localhost:8080
```

| Command          | What it does                       |
| ---------------- | ---------------------------------- |
| `bun run dev`    | Development server                 |
| `bun run build`  | Static build into `.output/public` |
| `bun run lint`   | ESLint                             |
| `bun run format` | Prettier                           |

## Configuration

`.env` holds the Supabase URL and publishable key. Both are public client
values, which is why they are committed.

Secrets are never kept here. The Resend and Gemini API keys live only in the
Edge Function secrets (`supabase secrets set RESEND_API_KEY=...`,
`GEMINI_API_KEY`), and the service-role key only in Supabase itself. Nothing in this repo needs any of them.

## Getting paid

Invoices are marked paid by hand in the app.

Chasing is per client and off by default: tick **Chase this client about unpaid
invoices** on the client to let the daily sweep email them once an invoice is
past its due date — or a fortnight after sending, for an invoice with no due
date — and then weekly until it is paid. Invoices you send by hand are
unaffected either way.

## Setting up Supabase from scratch

`supabase/SETUP.md` walks through a new project end to end: schema, auth
providers, the email key, the reminder schedule, and moving data over.

`scripts/test-migrations.sh` builds a database from `supabase/migrations/` alone
against a local PostgreSQL and checks it behaves — worth running after any
schema change, since it catches the case where the live database only works
because something was once done by hand.

## Deploying

- **Android app** — `native-android/README.md`. GitHub Actions builds the APK
  on every push, and publishes a release when run with a tag.
- **Edge Functions** — `supabase/functions/README.md`.
- **Customer pages** — `bun run build` produces a static site in
  `.output/public`, which any static host will serve. Its address goes in the
  app's settings as the public site URL, for quote links and the enquiry form.

## Backups

Every night `.github/workflows/crm-backup.yml` takes an encrypted copy of the
database and the invoice PDFs. This repository is public, so the copies belong
in a private one:

1. Create a **private** repository called `formandfoliage-backups`, with a README.
2. Make a fine-grained token (GitHub Settings → Developer settings) that can
   reach only that repository, with **Contents: Read and write**.
3. Save it here under Settings → Secrets and variables → Actions as
   `CRM_BACKUP_TOKEN`, then run **Encrypted CRM backup** from the Actions tab.

Until then the copies are kept as downloads on this repository, still
encrypted, and each run shows a warning. A token that has expired turns the
run red.

Keep this repository public rather than switching it over: each APK build is
around 200 MB, far beyond what a private repository stores for free, and both
the app's update check and the Telegram bot read it without signing in.

## Database changes

SQL migrations live in `supabase/migrations/`, applied with the Supabase CLI:

```sh
supabase db push
```

After changing the schema, regenerate the TypeScript types so the app matches:

```sh
supabase gen types typescript --linked > src/integrations/supabase/types.ts
```
