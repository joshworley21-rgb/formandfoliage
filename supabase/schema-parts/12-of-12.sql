-- JW Garden Services CRM schema — part 12 of 12.
--
-- GENERATED FILE. Run the parts in order, one at a time, in the Supabase
-- SQL Editor. Each part is its own transaction: if one fails, nothing in
-- that part is applied and you can fix it and run the same part again.
--
-- Only needed if you are building the database by hand. The
-- "Set up Supabase" GitHub Action does all of this without any pasting.

BEGIN;

-- ---------- 20261215110000_staff_complete_job_once.sql ----------

-- staff_complete_job is called from the phone's offline queue, which sends a
-- change again after a dropped connection. When the server had already done
-- the work and only the reply was lost, the second call logged a second visit
-- for the same job, and that visit would have been billed twice.
--
-- Now the job row is locked and a job that is already done hands back the
-- visit it made, so calling this twice is the same as calling it once.
-- The visit is also dated by the UK calendar day the job starts on, not the
-- UTC one (a job before 1am in summer was dated the day before).
CREATE OR REPLACE FUNCTION public.staff_complete_job(_job_id uuid, _hours numeric, _description text DEFAULT NULL)
RETURNS uuid LANGUAGE plpgsql VOLATILE SECURITY DEFINER SET search_path = public AS $$
DECLARE _job public.scheduled_jobs; _client public.clients; _amount numeric; _visit uuid; _owner uuid;
BEGIN
  _owner := public.owner_for(auth.uid());
  SELECT * INTO _job FROM public.scheduled_jobs WHERE id = _job_id AND user_id = _owner FOR UPDATE;
  IF _job.id IS NULL THEN RAISE EXCEPTION 'Job not found'; END IF;
  IF _job.visit_id IS NOT NULL THEN RETURN _job.visit_id; END IF;
  SELECT * INTO _client FROM public.clients WHERE id = _job.client_id;
  _amount := CASE WHEN _client.billing_mode = 'fixed'
                  THEN coalesce(_client.fixed_price, 0)
                  ELSE coalesce(_client.hourly_rate, 0) * coalesce(_hours, 0) END;
  INSERT INTO public.visits (user_id, client_id, visit_date, hours, description, amount)
  VALUES (_owner, _job.client_id, (_job.starts_at AT TIME ZONE 'Europe/London')::date, coalesce(_hours, 0),
          coalesce(_description, _job.notes), round(_amount, 2))
  RETURNING id INTO _visit;
  UPDATE public.scheduled_jobs SET status = 'done', visit_id = _visit WHERE id = _job_id;
  RETURN _visit;
END; $$;

REVOKE ALL ON FUNCTION public.staff_complete_job(uuid, numeric, text) FROM PUBLIC, anon;
GRANT EXECUTE ON FUNCTION public.staff_complete_job(uuid, numeric, text) TO authenticated;

-- ---------- 20261216100000_garden_notes.sql ----------

-- The garden and equipment log: planting, treatments, pruning and machine
-- servicing, with an optional next-due date. It used to live only in the
-- phone's preferences (with Android backup off), so a lost or replaced phone
-- lost it. Rows are made on the phone with their own id and synced through
-- the offline queue, so saving twice never makes two.

CREATE TABLE IF NOT EXISTS public.garden_notes (
  id uuid PRIMARY KEY,
  user_id uuid NOT NULL DEFAULT auth.uid(),
  -- Null for equipment rather than a garden.
  client_id uuid REFERENCES public.clients(id) ON DELETE CASCADE,
  note text NOT NULL CHECK (char_length(btrim(note)) BETWEEN 1 AND 600),
  noted_on date NOT NULL DEFAULT CURRENT_DATE,
  due_on date,
  done boolean NOT NULL DEFAULT false,
  created_at timestamptz NOT NULL DEFAULT now(),
  updated_at timestamptz NOT NULL DEFAULT now()
);

CREATE INDEX IF NOT EXISTS garden_notes_owner_idx
  ON public.garden_notes(user_id, client_id, noted_on DESC);

GRANT SELECT, INSERT, UPDATE, DELETE ON public.garden_notes TO authenticated;
GRANT ALL ON public.garden_notes TO service_role;
ALTER TABLE public.garden_notes ENABLE ROW LEVEL SECURITY;
CREATE POLICY "own garden notes" ON public.garden_notes
  FOR ALL TO authenticated USING (auth.uid() = user_id) WITH CHECK (auth.uid() = user_id);

CREATE TRIGGER t_garden_notes_updated BEFORE UPDATE ON public.garden_notes
  FOR EACH ROW EXECUTE FUNCTION public.set_updated_at();

-- ---------- 20261216110000_ai_usage.sql ----------

-- How many AI requests the Edge Functions made each day, by provider and model,
-- so the owner can see how close the day is to the free Gemini allowance.
-- One shared count: the allowance belongs to the project's key, not to a person.

CREATE TABLE IF NOT EXISTS public.ai_usage (
  day date NOT NULL,
  provider text NOT NULL,
  model text NOT NULL,
  requests integer NOT NULL DEFAULT 0,
  -- Requests the provider refused for its limit (HTTP 429).
  limited integer NOT NULL DEFAULT 0,
  PRIMARY KEY (day, provider, model)
);

GRANT ALL ON public.ai_usage TO service_role;
ALTER TABLE public.ai_usage ENABLE ROW LEVEL SECURITY;

-- Called by the Edge Functions (service role) after each AI request.
CREATE OR REPLACE FUNCTION public.bump_ai_usage(p_provider text, p_model text, p_limited boolean DEFAULT false)
RETURNS void
LANGUAGE sql
SECURITY DEFINER
SET search_path = public
AS $$
  INSERT INTO public.ai_usage (day, provider, model, requests, limited)
  VALUES ((now() AT TIME ZONE 'Europe/London')::date, p_provider, p_model, 1, CASE WHEN p_limited THEN 1 ELSE 0 END)
  ON CONFLICT (day, provider, model) DO UPDATE
    SET requests = public.ai_usage.requests + 1,
        limited = public.ai_usage.limited + EXCLUDED.limited;
$$;
REVOKE ALL ON FUNCTION public.bump_ai_usage(text, text, boolean) FROM PUBLIC, anon, authenticated;
GRANT EXECUTE ON FUNCTION public.bump_ai_usage(text, text, boolean) TO service_role;

-- Today's counts (UK day), for anyone signed in to the business.
CREATE OR REPLACE FUNCTION public.ai_usage_today()
RETURNS TABLE (provider text, model text, requests integer, limited integer)
LANGUAGE sql
STABLE
SECURITY DEFINER
SET search_path = public
AS $$
  SELECT provider, model, requests, limited FROM public.ai_usage
  WHERE day = (now() AT TIME ZONE 'Europe/London')::date
    AND auth.uid() IS NOT NULL
  ORDER BY requests DESC;
$$;
REVOKE ALL ON FUNCTION public.ai_usage_today() FROM PUBLIC, anon;
GRANT EXECUTE ON FUNCTION public.ai_usage_today() TO authenticated;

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
  VALUES ('20261215110000', 'staff_complete_job_once') ON CONFLICT (version) DO NOTHING;
INSERT INTO supabase_migrations.schema_migrations (version, name)
  VALUES ('20261216100000', 'garden_notes') ON CONFLICT (version) DO NOTHING;
INSERT INTO supabase_migrations.schema_migrations (version, name)
  VALUES ('20261216110000', 'ai_usage') ON CONFLICT (version) DO NOTHING;
INSERT INTO supabase_migrations.schema_migrations (version, name)
  VALUES ('20261217170000', 'working_week') ON CONFLICT (version) DO NOTHING;

COMMIT;
