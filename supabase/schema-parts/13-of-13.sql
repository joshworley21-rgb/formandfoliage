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

CREATE SCHEMA IF NOT EXISTS supabase_migrations;
CREATE TABLE IF NOT EXISTS supabase_migrations.schema_migrations (
  version text PRIMARY KEY,
  statements text[],
  name text
);

INSERT INTO supabase_migrations.schema_migrations (version, name)
  VALUES ('20261217170000', 'working_week') ON CONFLICT (version) DO NOTHING;

COMMIT;
