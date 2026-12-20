-- JW Garden Services CRM schema — part 13 of 13.
--
-- GENERATED FILE. Run the parts in order, one at a time, in the Supabase
-- SQL Editor. Each part is its own transaction: if one fails, nothing in
-- that part is applied and you can fix it and run the same part again.
--
-- Only needed if you are building the database by hand. The
-- "Set up Supabase" GitHub Action does all of this without any pasting.

BEGIN;

-- ---------- 20261217170000_working_week.sql ----------

-- The owner's working week and a client's preferred start time, shared by the
-- app, the team and the Telegram assistant.
--
-- working_days: ISO weekdays worked, comma-separated (1 = Monday ... 7 = Sunday).
-- day_start:    when the first job usually starts, "HH:MM".
-- preferred_start on a client: when they like the visit to start, "HH:MM",
--               or empty / null for no preference. Empty is how the app
--               clears it, since its sync leaves nulls out.

ALTER TABLE public.settings
  ADD COLUMN IF NOT EXISTS working_days text NOT NULL DEFAULT '1,2,3,4,5,6',
  ADD COLUMN IF NOT EXISTS day_start text NOT NULL DEFAULT '09:00';

ALTER TABLE public.settings DROP CONSTRAINT IF EXISTS settings_working_days_check;
ALTER TABLE public.settings ADD CONSTRAINT settings_working_days_check
  CHECK (working_days ~ '^([1-7](,[1-7])*)?$');

ALTER TABLE public.settings DROP CONSTRAINT IF EXISTS settings_day_start_check;
ALTER TABLE public.settings ADD CONSTRAINT settings_day_start_check
  CHECK (day_start ~ '^([01][0-9]|2[0-3]):[0-5][0-9]$');

ALTER TABLE public.clients
  ADD COLUMN IF NOT EXISTS preferred_start text;

ALTER TABLE public.clients DROP CONSTRAINT IF EXISTS clients_preferred_start_check;
ALTER TABLE public.clients ADD CONSTRAINT clients_preferred_start_check
  CHECK (preferred_start IS NULL OR preferred_start = '' OR preferred_start ~ '^([01][0-9]|2[0-3]):[0-5][0-9]$');

-- ---------- 20261217200000_assistant_activity.sql ----------

-- What the Telegram assistant changed in the CRM: "logged 3h at Hazel's",
-- "moved Dan and Amy to Friday". It used to live only in the bot's own file on
-- the server, so the app couldn't show it. Now the bot writes each change here
-- as well, and the app shows the last week under Team.

CREATE TABLE IF NOT EXISTS public.assistant_activity (
  id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
  user_id uuid NOT NULL DEFAULT auth.uid(),
  -- Where the change came from; only the Telegram assistant for now.
  source text NOT NULL DEFAULT 'telegram' CHECK (char_length(source) BETWEEN 1 AND 30),
  content text NOT NULL CHECK (char_length(btrim(content)) BETWEEN 1 AND 400),
  created_at timestamptz NOT NULL DEFAULT now()
);

CREATE INDEX IF NOT EXISTS assistant_activity_owner_idx
  ON public.assistant_activity(user_id, created_at DESC);

GRANT SELECT, INSERT, DELETE ON public.assistant_activity TO authenticated;
GRANT ALL ON public.assistant_activity TO service_role;
ALTER TABLE public.assistant_activity ENABLE ROW LEVEL SECURITY;
DROP POLICY IF EXISTS "owner manages assistant activity" ON public.assistant_activity;
CREATE POLICY "owner manages assistant activity" ON public.assistant_activity
  FOR ALL TO authenticated USING (user_id = auth.uid()) WITH CHECK (user_id = auth.uid());
DROP POLICY IF EXISTS "service role manages assistant activity" ON public.assistant_activity;
CREATE POLICY "service role manages assistant activity" ON public.assistant_activity
  FOR ALL TO service_role USING (true) WITH CHECK (true);

-- ---------- 20261218070000_reminders.sql ----------

-- General reminders: "charge the batteries", "van MOT", "order bark". Shared
-- by the app, its home screen widget and the Telegram assistant, which sends
-- each one when it's due. No time means it's just on the list.

CREATE TABLE IF NOT EXISTS public.owner_reminders (
  id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
  user_id uuid NOT NULL DEFAULT auth.uid(),
  text text NOT NULL CHECK (char_length(btrim(text)) BETWEEN 1 AND 200),
  due_at timestamptz,
  repeat text NOT NULL DEFAULT 'none'
    CHECK (repeat IN ('none', 'daily', 'weekdays', 'weekly', 'monthly')),
  -- Ticked off (one-offs only; a repeating one moves due_at on instead).
  done_at timestamptz,
  -- When Telegram last sent it, so each due time is sent once.
  notified_at timestamptz,
  source text NOT NULL DEFAULT 'app' CHECK (source IN ('app', 'telegram')),
  created_at timestamptz NOT NULL DEFAULT now(),
  updated_at timestamptz NOT NULL DEFAULT now(),
  CONSTRAINT owner_reminders_repeat_needs_time CHECK (repeat = 'none' OR due_at IS NOT NULL)
);

CREATE INDEX IF NOT EXISTS owner_reminders_open_idx
  ON public.owner_reminders(user_id, due_at) WHERE done_at IS NULL;

GRANT SELECT, INSERT, UPDATE, DELETE ON public.owner_reminders TO authenticated;
GRANT ALL ON public.owner_reminders TO service_role;
ALTER TABLE public.owner_reminders ENABLE ROW LEVEL SECURITY;
DROP POLICY IF EXISTS "owner manages reminders" ON public.owner_reminders;
CREATE POLICY "owner manages reminders" ON public.owner_reminders
  FOR ALL TO authenticated USING (user_id = auth.uid()) WITH CHECK (user_id = auth.uid());
DROP POLICY IF EXISTS "service role manages reminders" ON public.owner_reminders;
CREATE POLICY "service role manages reminders" ON public.owner_reminders
  FOR ALL TO service_role USING (true) WITH CHECK (true);

-- ---------- 20261218100000_invoice_share_links.sql ----------

-- A private link to an invoice's PDF, for sending by WhatsApp or text: the
-- message carries the link, so it goes into the client's chat in one tap with
-- nothing to paste. The token is long and random; anyone with the link can
-- open that one invoice and nothing else.
ALTER TABLE public.invoices ADD COLUMN IF NOT EXISTS share_token text;
CREATE UNIQUE INDEX IF NOT EXISTS invoices_share_token_idx
  ON public.invoices(share_token) WHERE share_token IS NOT NULL;
ALTER TABLE public.invoices DROP CONSTRAINT IF EXISTS invoices_share_token_length;
ALTER TABLE public.invoices ADD CONSTRAINT invoices_share_token_length
  CHECK (share_token IS NULL OR char_length(share_token) >= 20);

-- ---------- 20261220080000_invoice_link_seen.sql ----------

-- When the client opens their invoice link, so the app and the bot can tell
-- "seen it, not paid yet" from "hasn't opened it". Written only by the public
-- invoice-view function (service role); link previews by WhatsApp and other
-- apps don't count.
ALTER TABLE public.invoices
  ADD COLUMN IF NOT EXISTS link_opened_at timestamptz,
  ADD COLUMN IF NOT EXISTS link_last_opened_at timestamptz,
  ADD COLUMN IF NOT EXISTS link_open_count integer NOT NULL DEFAULT 0,
  ADD COLUMN IF NOT EXISTS link_pdf_at timestamptz,
  ADD COLUMN IF NOT EXISTS link_created boolean GENERATED ALWAYS AS (share_token IS NOT NULL) STORED;

CREATE OR REPLACE FUNCTION public.invoice_link_opened(_id uuid, _view boolean, _pdf boolean)
RETURNS void LANGUAGE sql SECURITY DEFINER SET search_path = public AS $$
  UPDATE public.invoices SET
    link_opened_at = COALESCE(link_opened_at, now()),
    link_last_opened_at = now(),
    link_open_count = link_open_count + CASE WHEN _view THEN 1 ELSE 0 END,
    link_pdf_at = CASE WHEN _pdf THEN now() ELSE link_pdf_at END
  WHERE id = _id;
$$;
REVOKE ALL ON FUNCTION public.invoice_link_opened(uuid, boolean, boolean) FROM PUBLIC, anon, authenticated;
GRANT EXECUTE ON FUNCTION public.invoice_link_opened(uuid, boolean, boolean) TO service_role;

CREATE SCHEMA IF NOT EXISTS supabase_migrations;
CREATE TABLE IF NOT EXISTS supabase_migrations.schema_migrations (
  version text PRIMARY KEY,
  statements text[],
  name text
);

INSERT INTO supabase_migrations.schema_migrations (version, name)
  VALUES ('20261217170000', 'working_week') ON CONFLICT (version) DO NOTHING;
INSERT INTO supabase_migrations.schema_migrations (version, name)
  VALUES ('20261217200000', 'assistant_activity') ON CONFLICT (version) DO NOTHING;
INSERT INTO supabase_migrations.schema_migrations (version, name)
  VALUES ('20261218070000', 'reminders') ON CONFLICT (version) DO NOTHING;
INSERT INTO supabase_migrations.schema_migrations (version, name)
  VALUES ('20261218100000', 'invoice_share_links') ON CONFLICT (version) DO NOTHING;
INSERT INTO supabase_migrations.schema_migrations (version, name)
  VALUES ('20261220080000', 'invoice_link_seen') ON CONFLICT (version) DO NOTHING;

COMMIT;
