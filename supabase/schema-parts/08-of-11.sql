-- JW Garden Services CRM schema — part 8 of 11.
--
-- GENERATED FILE. Run the parts in order, one at a time, in the Supabase
-- SQL Editor. Each part is its own transaction: if one fails, nothing in
-- that part is applied and you can fix it and run the same part again.
--
-- Only needed if you are building the database by hand. The
-- "Set up Supabase" GitHub Action does all of this without any pasting.

BEGIN;

-- ---------- 20260831070000_payment_reminders_opt_in.sql ----------

-- Whether this client may be chased about an unpaid invoice.
--
-- payment-reminders runs on a schedule and, until now, emailed every client
-- with an unpaid invoice: fourteen days after it was sent, then every seven
-- days after that, for as long as it stayed unpaid. Nobody chose that per
-- customer and nothing in the app said it was happening — the first anyone
-- knew was a client mentioning they had had a reminder.
--
-- So it is off, and stays off, until it is turned on for a particular client.
-- Default false rather than true: the existing rows are exactly the customers
-- who were being chased without anyone deciding to, and defaulting to true
-- would keep every one of them chased while claiming to have fixed it.
--
-- Sending an invoice by hand is untouched. This is only the automatic chasing.
ALTER TABLE public.clients
  ADD COLUMN IF NOT EXISTS payment_reminders boolean NOT NULL DEFAULT false;

-- ---------- 20261113090000_voice_model_bucket.sql ----------

-- Public read bucket for the optional fp32 Kokoro voice.
--
-- The 326 MB model does not belong in the APK or in git. The phone downloads
-- it once from this bucket (see KokoroHqDownloader), and can resume a dropped
-- connection with an HTTP Range request.
--
-- Populate it with scripts/upload-kokoro-fp32.sh. Until then the app falls
-- back to the official sherpa-onnx archive.
insert into storage.buckets (id, name, public)
values ('voice-models', 'voice-models', true)
on conflict (id) do update set public = true;

-- ---------- 20261125150000_running_costs.sql ----------

-- What it costs to keep the business running.
--
-- Until now the app could tell an owner what came in (visits, invoices) but
-- not what went out, so "profit" was really "income". Fuel, insurance, the
-- van, tools and software are the costs a garden business is judged on, and
-- they repeat — so each row is a recurring cost, not a one-off receipt.
--
-- The amount is stored exactly as the owner entered it, with the frequency it
-- applies to. Monthly equivalents are calculated in the app, which means a
-- quote or a report never has to guess how a weekly figure was annualised.

CREATE TABLE IF NOT EXISTS public.running_costs (
  id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
  user_id uuid NOT NULL,
  name text NOT NULL,
  category text NOT NULL DEFAULT 'other',
  amount numeric(10,2) NOT NULL DEFAULT 0,
  frequency text NOT NULL DEFAULT 'monthly',
  notes text,
  created_at timestamptz NOT NULL DEFAULT now(),
  updated_at timestamptz NOT NULL DEFAULT now()
);

CREATE INDEX IF NOT EXISTS running_costs_owner_idx
  ON public.running_costs(user_id, category);

GRANT SELECT, INSERT, UPDATE, DELETE ON public.running_costs TO authenticated;
GRANT ALL ON public.running_costs TO service_role;

ALTER TABLE public.running_costs ENABLE ROW LEVEL SECURITY;

CREATE POLICY "owner manages running costs" ON public.running_costs
  FOR ALL TO authenticated
  USING (user_id = auth.uid())
  WITH CHECK (user_id = auth.uid());

CREATE TRIGGER t_running_costs_updated BEFORE UPDATE ON public.running_costs
  FOR EACH ROW EXECUTE FUNCTION public.set_updated_at();

-- ---------- 20261125170000_business_knowledge.sql ----------

-- What Secretary knows about the business.
--
-- The app already ships a hand-written profile distilled from the website.
-- This column lets the owner replace it with one learned from the live site:
-- services, areas, credentials, opening hours and the way the business talks.
-- Kept on settings rather than in a new table because there is exactly one
-- profile per workspace and it is read on every voice turn.
--
-- Plain text, not JSON: a small prompt-shaped profile is what the assistant
-- consumes, and the owner may want to correct it by hand.

ALTER TABLE public.settings
  ADD COLUMN IF NOT EXISTS business_profile text,
  ADD COLUMN IF NOT EXISTS business_profile_source text,
  ADD COLUMN IF NOT EXISTS business_profile_updated_at timestamptz;

-- ---------- 20261125180000_labour_rate.sql ----------

-- What an hour of the owner's (or a employee's) time costs the business.
--
-- The dashboard can show income, materials and running costs without it, but
-- a profit figure that treats labour as free is not a profit figure. This is a
-- single workspace rate for now; a per-person rate belongs here when the team
-- grows.

ALTER TABLE public.settings
  ADD COLUMN IF NOT EXISTS labour_rate numeric(10,2) NOT NULL DEFAULT 0;

-- ---------- 20261130120000_client_greeting_name.sql ----------

-- The name a client is greeted by in messages ("Hi Louisa and George"),
-- shown and editable on the client's details. Null means "work it out from
-- the client's name" (first names), which is what the app does by default;
-- it is only stored once the owner changes it.
ALTER TABLE public.clients
  ADD COLUMN IF NOT EXISTS greeting_name text;

-- ---------- 20261201090000_one_off_costs.sql ----------

-- One-off business expenses (a new mower, a trailer repair) alongside the
-- recurring running costs. A one-off row has frequency 'one_off' and the day
-- it was bought in spent_on, so it counts once, in the tax year it was spent.
-- Recurring rows leave spent_on empty, as before.
ALTER TABLE public.running_costs
  ADD COLUMN IF NOT EXISTS spent_on date;

-- ---------- 20261202090000_receipt_photos.sql ----------

-- A photo of the receipt for a running/one-off cost, or for a visit's
-- materials. The file lives in the job-photos bucket under
-- <owner>/receipts/, which the existing storage policy already covers.
ALTER TABLE public.running_costs ADD COLUMN IF NOT EXISTS receipt_path text;
ALTER TABLE public.visits ADD COLUMN IF NOT EXISTS receipt_path text;

-- ---------- 20261212120000_secretary_drafts.sql ----------

-- What Secretary has prepared, kept between app launches.
--
-- Secretary's chat, inbox, social desk, quote follow-ups and missed-call list all
-- produce small pieces of work for the owner to look over: a sorted enquiry
-- with a drafted reply, a batch of posts, a note that a quote was nudged, a
-- missed call dealt with. Until now these lived only in memory, so closing the
-- app threw them away and spent another AI request to remake them.
--
-- One row per thing (kind + ref_id), its contents as JSON because each kind
-- has a different shape and none of it is queried by field. The enquiry,
-- quote or call itself stays the record; this is only Secretary's working.

CREATE TABLE IF NOT EXISTS public.secretary_drafts (
  id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
  user_id uuid NOT NULL DEFAULT auth.uid(),
  kind text NOT NULL CHECK (kind IN ('enquiry_reply', 'social_batch', 'quote_followup', 'missed_call', 'chat')),
  ref_id text NOT NULL,
  payload jsonb NOT NULL DEFAULT '{}'::jsonb,
  created_at timestamptz NOT NULL DEFAULT now(),
  updated_at timestamptz NOT NULL DEFAULT now(),
  UNIQUE (user_id, kind, ref_id)
);

GRANT SELECT, INSERT, UPDATE, DELETE ON public.secretary_drafts TO authenticated;
GRANT ALL ON public.secretary_drafts TO service_role;

ALTER TABLE public.secretary_drafts ENABLE ROW LEVEL SECURITY;

CREATE POLICY "owner manages secretary drafts" ON public.secretary_drafts
  FOR ALL TO authenticated
  USING (user_id = auth.uid())
  WITH CHECK (user_id = auth.uid());

CREATE TRIGGER t_secretary_drafts_updated BEFORE UPDATE ON public.secretary_drafts
  FOR EACH ROW EXECUTE FUNCTION public.set_updated_at();

CREATE SCHEMA IF NOT EXISTS supabase_migrations;
CREATE TABLE IF NOT EXISTS supabase_migrations.schema_migrations (
  version text PRIMARY KEY,
  statements text[],
  name text
);

INSERT INTO supabase_migrations.schema_migrations (version, name)
  VALUES ('20260831070000', 'payment_reminders_opt_in') ON CONFLICT (version) DO NOTHING;
INSERT INTO supabase_migrations.schema_migrations (version, name)
  VALUES ('20261113090000', 'voice_model_bucket') ON CONFLICT (version) DO NOTHING;
INSERT INTO supabase_migrations.schema_migrations (version, name)
  VALUES ('20261125150000', 'running_costs') ON CONFLICT (version) DO NOTHING;
INSERT INTO supabase_migrations.schema_migrations (version, name)
  VALUES ('20261125170000', 'business_knowledge') ON CONFLICT (version) DO NOTHING;
INSERT INTO supabase_migrations.schema_migrations (version, name)
  VALUES ('20261125180000', 'labour_rate') ON CONFLICT (version) DO NOTHING;
INSERT INTO supabase_migrations.schema_migrations (version, name)
  VALUES ('20261130120000', 'client_greeting_name') ON CONFLICT (version) DO NOTHING;
INSERT INTO supabase_migrations.schema_migrations (version, name)
  VALUES ('20261201090000', 'one_off_costs') ON CONFLICT (version) DO NOTHING;
INSERT INTO supabase_migrations.schema_migrations (version, name)
  VALUES ('20261202090000', 'receipt_photos') ON CONFLICT (version) DO NOTHING;
INSERT INTO supabase_migrations.schema_migrations (version, name)
  VALUES ('20261212120000', 'secretary_drafts') ON CONFLICT (version) DO NOTHING;

COMMIT;
