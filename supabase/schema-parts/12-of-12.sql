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

CREATE SCHEMA IF NOT EXISTS supabase_migrations;
CREATE TABLE IF NOT EXISTS supabase_migrations.schema_migrations (
  version text PRIMARY KEY,
  statements text[],
  name text
);

INSERT INTO supabase_migrations.schema_migrations (version, name)
  VALUES ('20261215110000', 'staff_complete_job_once') ON CONFLICT (version) DO NOTHING;

COMMIT;
