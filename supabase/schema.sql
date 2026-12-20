-- JW Garden Services CRM — complete database schema.
--
-- GENERATED FILE. Do not edit by hand: it is every file in
-- supabase/migrations/ joined in order by scripts/build-schema-sql.sh.
--
-- Run this once against a brand-new Supabase project: open the SQL Editor
-- in the dashboard, paste the whole file, and press Run. It is wrapped in a
-- transaction, so if anything fails nothing is left half-applied.
--
-- Already have a database built by the CLI? You do not need this file.

BEGIN;

-- ─────────────────────────────────────────────────────────────────────
-- 20260815142242_e9728a50-33bd-4f4f-af97-04368bfcbb71.sql
-- ─────────────────────────────────────────────────────────────────────

CREATE TYPE public.billing_mode AS ENUM ('hourly','fixed');
CREATE TYPE public.job_status AS ENUM ('scheduled','done','missed','cancelled');
CREATE TYPE public.invoice_status AS ENUM ('draft','sent','paid');
CREATE TYPE public.repeat_frequency AS ENUM ('weekly','fortnightly','four_weekly','monthly','quarterly');

CREATE OR REPLACE FUNCTION public.set_updated_at() RETURNS TRIGGER AS $$
BEGIN NEW.updated_at = now(); RETURN NEW; END; $$ LANGUAGE plpgsql SET search_path = public;

CREATE TABLE public.clients (
  id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
  user_id uuid NOT NULL,
  name text NOT NULL,
  address text,
  phone text,
  email text,
  notes text,
  billing_mode public.billing_mode NOT NULL DEFAULT 'hourly',
  hourly_rate numeric(10,2) NOT NULL DEFAULT 0,
  fixed_price numeric(10,2) NOT NULL DEFAULT 0,
  active boolean NOT NULL DEFAULT true,
  created_at timestamptz NOT NULL DEFAULT now(),
  updated_at timestamptz NOT NULL DEFAULT now()
);

CREATE TABLE public.job_series (
  id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
  user_id uuid NOT NULL,
  client_id uuid NOT NULL REFERENCES public.clients(id) ON DELETE CASCADE,
  frequency public.repeat_frequency NOT NULL DEFAULT 'weekly',
  start_date date NOT NULL,
  end_date date,
  start_time time NOT NULL DEFAULT '09:00',
  duration_minutes integer NOT NULL DEFAULT 60,
  notes text,
  active boolean NOT NULL DEFAULT true,
  created_at timestamptz NOT NULL DEFAULT now(),
  updated_at timestamptz NOT NULL DEFAULT now()
);

CREATE TABLE public.visits (
  id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
  user_id uuid NOT NULL,
  client_id uuid NOT NULL REFERENCES public.clients(id) ON DELETE CASCADE,
  visit_date date NOT NULL DEFAULT current_date,
  hours numeric(6,2) NOT NULL DEFAULT 0,
  description text,
  materials_cost numeric(10,2) NOT NULL DEFAULT 0,
  amount numeric(10,2) NOT NULL DEFAULT 0,
  billed boolean NOT NULL DEFAULT false,
  invoice_id uuid,
  created_at timestamptz NOT NULL DEFAULT now(),
  updated_at timestamptz NOT NULL DEFAULT now()
);

CREATE TABLE public.scheduled_jobs (
  id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
  user_id uuid NOT NULL,
  client_id uuid NOT NULL REFERENCES public.clients(id) ON DELETE CASCADE,
  series_id uuid REFERENCES public.job_series(id) ON DELETE SET NULL,
  starts_at timestamptz NOT NULL,
  duration_minutes integer NOT NULL DEFAULT 60,
  status public.job_status NOT NULL DEFAULT 'scheduled',
  notes text,
  visit_id uuid REFERENCES public.visits(id) ON DELETE SET NULL,
  created_at timestamptz NOT NULL DEFAULT now(),
  updated_at timestamptz NOT NULL DEFAULT now()
);

CREATE TABLE public.invoices (
  id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
  user_id uuid NOT NULL,
  client_id uuid NOT NULL REFERENCES public.clients(id) ON DELETE CASCADE,
  number text NOT NULL,
  issue_date date NOT NULL DEFAULT current_date,
  due_date date,
  period_start date,
  period_end date,
  subtotal numeric(10,2) NOT NULL DEFAULT 0,
  vat_amount numeric(10,2) NOT NULL DEFAULT 0,
  total numeric(10,2) NOT NULL DEFAULT 0,
  status public.invoice_status NOT NULL DEFAULT 'draft',
  sent_at timestamptz,
  paid_at timestamptz,
  pdf_path text,
  notes text,
  created_at timestamptz NOT NULL DEFAULT now(),
  updated_at timestamptz NOT NULL DEFAULT now()
);

ALTER TABLE public.visits ADD CONSTRAINT visits_invoice_fk FOREIGN KEY (invoice_id) REFERENCES public.invoices(id) ON DELETE SET NULL;

CREATE TABLE public.invoice_items (
  id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
  user_id uuid NOT NULL,
  invoice_id uuid NOT NULL REFERENCES public.invoices(id) ON DELETE CASCADE,
  visit_id uuid REFERENCES public.visits(id) ON DELETE SET NULL,
  item_date date,
  description text NOT NULL,
  quantity numeric(10,2) NOT NULL DEFAULT 1,
  unit_price numeric(10,2) NOT NULL DEFAULT 0,
  amount numeric(10,2) NOT NULL DEFAULT 0,
  created_at timestamptz NOT NULL DEFAULT now()
);

CREATE TABLE public.recurring_schedules (
  id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
  user_id uuid NOT NULL,
  client_id uuid NOT NULL REFERENCES public.clients(id) ON DELETE CASCADE,
  frequency public.repeat_frequency NOT NULL DEFAULT 'monthly',
  start_date date NOT NULL DEFAULT current_date,
  end_date date,
  next_run_date date NOT NULL DEFAULT current_date,
  auto_send boolean NOT NULL DEFAULT false,
  retainer_amount numeric(10,2) NOT NULL DEFAULT 0,
  active boolean NOT NULL DEFAULT true,
  last_run_at timestamptz,
  created_at timestamptz NOT NULL DEFAULT now(),
  updated_at timestamptz NOT NULL DEFAULT now()
);

CREATE TABLE public.settings (
  user_id uuid PRIMARY KEY,
  business_name text NOT NULL DEFAULT 'JW Garden Services',
  address text,
  phone text,
  email text,
  vat_registered boolean NOT NULL DEFAULT false,
  vat_number text,
  vat_rate numeric(5,2) NOT NULL DEFAULT 20,
  invoice_prefix text NOT NULL DEFAULT 'JW-',
  invoice_counter integer NOT NULL DEFAULT 0,
  payment_terms text,
  bank_details text,
  created_at timestamptz NOT NULL DEFAULT now(),
  updated_at timestamptz NOT NULL DEFAULT now()
);

GRANT SELECT, INSERT, UPDATE, DELETE ON public.clients, public.job_series, public.visits, public.scheduled_jobs, public.invoices, public.invoice_items, public.recurring_schedules, public.settings TO authenticated;
GRANT ALL ON public.clients, public.job_series, public.visits, public.scheduled_jobs, public.invoices, public.invoice_items, public.recurring_schedules, public.settings TO service_role;

ALTER TABLE public.clients ENABLE ROW LEVEL SECURITY;
ALTER TABLE public.job_series ENABLE ROW LEVEL SECURITY;
ALTER TABLE public.visits ENABLE ROW LEVEL SECURITY;
ALTER TABLE public.scheduled_jobs ENABLE ROW LEVEL SECURITY;
ALTER TABLE public.invoices ENABLE ROW LEVEL SECURITY;
ALTER TABLE public.invoice_items ENABLE ROW LEVEL SECURITY;
ALTER TABLE public.recurring_schedules ENABLE ROW LEVEL SECURITY;
ALTER TABLE public.settings ENABLE ROW LEVEL SECURITY;

CREATE POLICY "own clients" ON public.clients FOR ALL TO authenticated USING (auth.uid() = user_id) WITH CHECK (auth.uid() = user_id);
CREATE POLICY "own job_series" ON public.job_series FOR ALL TO authenticated USING (auth.uid() = user_id) WITH CHECK (auth.uid() = user_id);
CREATE POLICY "own visits" ON public.visits FOR ALL TO authenticated USING (auth.uid() = user_id) WITH CHECK (auth.uid() = user_id);
CREATE POLICY "own scheduled_jobs" ON public.scheduled_jobs FOR ALL TO authenticated USING (auth.uid() = user_id) WITH CHECK (auth.uid() = user_id);
CREATE POLICY "own invoices" ON public.invoices FOR ALL TO authenticated USING (auth.uid() = user_id) WITH CHECK (auth.uid() = user_id);
CREATE POLICY "own invoice_items" ON public.invoice_items FOR ALL TO authenticated USING (auth.uid() = user_id) WITH CHECK (auth.uid() = user_id);
CREATE POLICY "own recurring_schedules" ON public.recurring_schedules FOR ALL TO authenticated USING (auth.uid() = user_id) WITH CHECK (auth.uid() = user_id);
CREATE POLICY "own settings" ON public.settings FOR ALL TO authenticated USING (auth.uid() = user_id) WITH CHECK (auth.uid() = user_id);

CREATE INDEX idx_visits_user_client ON public.visits(user_id, client_id, billed);
CREATE INDEX idx_jobs_user_start ON public.scheduled_jobs(user_id, starts_at);
CREATE INDEX idx_invoices_user ON public.invoices(user_id, issue_date DESC);

CREATE TRIGGER t_clients_updated BEFORE UPDATE ON public.clients FOR EACH ROW EXECUTE FUNCTION public.set_updated_at();
CREATE TRIGGER t_visits_updated BEFORE UPDATE ON public.visits FOR EACH ROW EXECUTE FUNCTION public.set_updated_at();
CREATE TRIGGER t_jobs_updated BEFORE UPDATE ON public.scheduled_jobs FOR EACH ROW EXECUTE FUNCTION public.set_updated_at();
CREATE TRIGGER t_series_updated BEFORE UPDATE ON public.job_series FOR EACH ROW EXECUTE FUNCTION public.set_updated_at();
CREATE TRIGGER t_invoices_updated BEFORE UPDATE ON public.invoices FOR EACH ROW EXECUTE FUNCTION public.set_updated_at();
CREATE TRIGGER t_recurring_updated BEFORE UPDATE ON public.recurring_schedules FOR EACH ROW EXECUTE FUNCTION public.set_updated_at();
CREATE TRIGGER t_settings_updated BEFORE UPDATE ON public.settings FOR EACH ROW EXECUTE FUNCTION public.set_updated_at();

CREATE OR REPLACE FUNCTION public.next_invoice_number(_user_id uuid)
RETURNS text LANGUAGE plpgsql SECURITY DEFINER SET search_path = public AS $$
DECLARE _prefix text; _n integer;
BEGIN
  INSERT INTO public.settings(user_id) VALUES (_user_id) ON CONFLICT (user_id) DO NOTHING;
  UPDATE public.settings SET invoice_counter = invoice_counter + 1
    WHERE user_id = _user_id RETURNING invoice_prefix, invoice_counter INTO _prefix, _n;
  RETURN _prefix || lpad(_n::text, 4, '0');
END; $$;
-- ─────────────────────────────────────────────────────────────────────
-- 20260815142454_e46b3920-bac9-4937-bb56-cecdfd09cb07.sql
-- ─────────────────────────────────────────────────────────────────────

REVOKE ALL ON FUNCTION public.next_invoice_number(uuid) FROM PUBLIC, anon, authenticated;
GRANT EXECUTE ON FUNCTION public.next_invoice_number(uuid) TO service_role;
-- ─────────────────────────────────────────────────────────────────────
-- 20260815142515_069e4a8a-57f4-4cf5-b7cf-9232797da54e.sql
-- ─────────────────────────────────────────────────────────────────────

CREATE POLICY "own invoice files" ON storage.objects FOR ALL TO authenticated
USING (bucket_id = 'invoices' AND (storage.foldername(name))[1] = auth.uid()::text)
WITH CHECK (bucket_id = 'invoices' AND (storage.foldername(name))[1] = auth.uid()::text);
-- ─────────────────────────────────────────────────────────────────────
-- 20260815173039_3470d02d-dd7d-40e4-9328-9f85f16905c0.sql
-- ─────────────────────────────────────────────────────────────────────

CREATE TYPE public.email_event_status AS ENUM ('sent','failed','skipped');

CREATE TABLE public.invoice_email_events (
  id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
  user_id uuid NOT NULL,
  invoice_id uuid NOT NULL REFERENCES public.invoices(id) ON DELETE CASCADE,
  status public.email_event_status NOT NULL,
  recipient text,
  provider_message_id text,
  detail text,
  created_at timestamptz NOT NULL DEFAULT now()
);

CREATE INDEX invoice_email_events_invoice_idx ON public.invoice_email_events(invoice_id, created_at DESC);

GRANT SELECT, INSERT, UPDATE, DELETE ON public.invoice_email_events TO authenticated;
GRANT ALL ON public.invoice_email_events TO service_role;

ALTER TABLE public.invoice_email_events ENABLE ROW LEVEL SECURITY;

CREATE POLICY "own invoice_email_events" ON public.invoice_email_events
  FOR ALL TO authenticated
  USING (auth.uid() = user_id)
  WITH CHECK (auth.uid() = user_id);
-- ─────────────────────────────────────────────────────────────────────
-- 20260815173257_7c776459-963f-4227-966f-b20889287303.sql
-- ─────────────────────────────────────────────────────────────────────

ALTER TABLE public.settings
  ADD COLUMN IF NOT EXISTS email_subject_template text NOT NULL DEFAULT 'Invoice {{invoice_number}} from {{business_name}}',
  ADD COLUMN IF NOT EXISTS email_body_template text NOT NULL DEFAULT 'Hi {{client_name}},

Please find attached invoice {{invoice_number}} for recent garden work.

Total due: {{total}}{{due_clause}}.

Many thanks,
{{business_name}}';
-- ─────────────────────────────────────────────────────────────────────
-- 20260815190004_0c688e25-f800-4957-a2f6-e940f7baef90.sql
-- ─────────────────────────────────────────────────────────────────────

CREATE TABLE public.job_tasks (
  id UUID NOT NULL DEFAULT gen_random_uuid() PRIMARY KEY,
  user_id UUID NOT NULL REFERENCES auth.users ON DELETE CASCADE,
  job_id UUID NOT NULL REFERENCES public.scheduled_jobs(id) ON DELETE CASCADE,
  title TEXT NOT NULL,
  done BOOLEAN NOT NULL DEFAULT false,
  position INTEGER NOT NULL DEFAULT 0,
  created_at TIMESTAMPTZ NOT NULL DEFAULT now()
);
GRANT SELECT, INSERT, UPDATE, DELETE ON public.job_tasks TO authenticated;
GRANT ALL ON public.job_tasks TO service_role;
ALTER TABLE public.job_tasks ENABLE ROW LEVEL SECURITY;
CREATE POLICY "own job tasks" ON public.job_tasks FOR ALL TO authenticated USING (auth.uid() = user_id) WITH CHECK (auth.uid() = user_id);
CREATE INDEX job_tasks_job_idx ON public.job_tasks(job_id);

CREATE TABLE public.job_photos (
  id UUID NOT NULL DEFAULT gen_random_uuid() PRIMARY KEY,
  user_id UUID NOT NULL REFERENCES auth.users ON DELETE CASCADE,
  job_id UUID NOT NULL REFERENCES public.scheduled_jobs(id) ON DELETE CASCADE,
  task_id UUID REFERENCES public.job_tasks(id) ON DELETE SET NULL,
  storage_path TEXT NOT NULL,
  caption TEXT,
  created_at TIMESTAMPTZ NOT NULL DEFAULT now()
);
GRANT SELECT, INSERT, UPDATE, DELETE ON public.job_photos TO authenticated;
GRANT ALL ON public.job_photos TO service_role;
ALTER TABLE public.job_photos ENABLE ROW LEVEL SECURITY;
CREATE POLICY "own job photos" ON public.job_photos FOR ALL TO authenticated USING (auth.uid() = user_id) WITH CHECK (auth.uid() = user_id);
CREATE INDEX job_photos_job_idx ON public.job_photos(job_id);
-- ─────────────────────────────────────────────────────────────────────
-- 20260815190017_9f791bb6-a13b-4f09-b959-0911a831397b.sql
-- ─────────────────────────────────────────────────────────────────────

CREATE POLICY "own job photo files" ON storage.objects FOR ALL TO authenticated
USING (bucket_id = 'job-photos' AND (storage.foldername(name))[1] = auth.uid()::text)
WITH CHECK (bucket_id = 'job-photos' AND (storage.foldername(name))[1] = auth.uid()::text);
-- ─────────────────────────────────────────────────────────────────────
-- 20260815190713_552118b0-5528-4ce4-8f01-43b6fb88d940.sql
-- ─────────────────────────────────────────────────────────────────────

CREATE TABLE public.bank_connections (
  id UUID NOT NULL DEFAULT gen_random_uuid() PRIMARY KEY,
  user_id UUID NOT NULL REFERENCES auth.users ON DELETE CASCADE,
  provider TEXT NOT NULL DEFAULT 'truelayer',
  access_token TEXT NOT NULL,
  refresh_token TEXT,
  expires_at TIMESTAMPTZ,
  account_id TEXT,
  account_name TEXT,
  last_synced_at TIMESTAMPTZ,
  created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
  updated_at TIMESTAMPTZ NOT NULL DEFAULT now()
);
-- Tokens are secrets: only server-side code (service role) may read this table.
GRANT ALL ON public.bank_connections TO service_role;
ALTER TABLE public.bank_connections ENABLE ROW LEVEL SECURITY;
CREATE POLICY "service role manages bank connections" ON public.bank_connections
  FOR ALL TO service_role USING (true) WITH CHECK (true);
CREATE UNIQUE INDEX bank_connections_user_idx ON public.bank_connections(user_id);
CREATE TRIGGER t_bank_connections_updated BEFORE UPDATE ON public.bank_connections
  FOR EACH ROW EXECUTE FUNCTION public.set_updated_at();

CREATE TABLE public.bank_transactions (
  id UUID NOT NULL DEFAULT gen_random_uuid() PRIMARY KEY,
  user_id UUID NOT NULL REFERENCES auth.users ON DELETE CASCADE,
  provider_transaction_id TEXT NOT NULL,
  posted_at TIMESTAMPTZ NOT NULL,
  amount NUMERIC NOT NULL DEFAULT 0,
  currency TEXT NOT NULL DEFAULT 'GBP',
  description TEXT,
  reference TEXT,
  counterparty TEXT,
  invoice_id UUID REFERENCES public.invoices(id) ON DELETE SET NULL,
  matched_at TIMESTAMPTZ,
  ignored BOOLEAN NOT NULL DEFAULT false,
  created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
  updated_at TIMESTAMPTZ NOT NULL DEFAULT now()
);
GRANT SELECT, INSERT, UPDATE, DELETE ON public.bank_transactions TO authenticated;
GRANT ALL ON public.bank_transactions TO service_role;
ALTER TABLE public.bank_transactions ENABLE ROW LEVEL SECURITY;
CREATE POLICY "own bank transactions" ON public.bank_transactions
  FOR ALL TO authenticated USING (auth.uid() = user_id) WITH CHECK (auth.uid() = user_id);
CREATE UNIQUE INDEX bank_transactions_unique_idx ON public.bank_transactions(user_id, provider_transaction_id);
CREATE INDEX bank_transactions_posted_idx ON public.bank_transactions(posted_at DESC);
CREATE TRIGGER t_bank_transactions_updated BEFORE UPDATE ON public.bank_transactions
  FOR EACH ROW EXECUTE FUNCTION public.set_updated_at();
-- ─────────────────────────────────────────────────────────────────────
-- 20260815200538_ab021c2e-4304-4ddd-abc8-0809a52cd748.sql
-- ─────────────────────────────────────────────────────────────────────

-- Roles
CREATE TYPE public.app_role AS ENUM ('owner', 'staff');

CREATE TABLE public.team_members (
  id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
  owner_id uuid NOT NULL,
  user_id uuid,
  email text NOT NULL,
  name text,
  role public.app_role NOT NULL DEFAULT 'staff',
  created_at timestamptz NOT NULL DEFAULT now(),
  updated_at timestamptz NOT NULL DEFAULT now(),
  UNIQUE (owner_id, email)
);

GRANT SELECT, INSERT, UPDATE, DELETE ON public.team_members TO authenticated;
GRANT ALL ON public.team_members TO service_role;

ALTER TABLE public.team_members ENABLE ROW LEVEL SECURITY;

CREATE POLICY "owner manages team" ON public.team_members
  FOR ALL TO authenticated USING (owner_id = auth.uid()) WITH CHECK (owner_id = auth.uid());

CREATE POLICY "member reads own membership" ON public.team_members
  FOR SELECT TO authenticated USING (user_id = auth.uid());

CREATE TRIGGER t_team_members_updated BEFORE UPDATE ON public.team_members
  FOR EACH ROW EXECUTE FUNCTION public.set_updated_at();

-- Helpers
CREATE OR REPLACE FUNCTION public.is_staff(_uid uuid)
RETURNS boolean LANGUAGE sql STABLE SECURITY DEFINER SET search_path = public AS $$
  SELECT EXISTS (
    SELECT 1 FROM public.team_members
    WHERE user_id = _uid AND role = 'staff'
  );
$$;

CREATE OR REPLACE FUNCTION public.owner_for(_uid uuid)
RETURNS uuid LANGUAGE sql STABLE SECURITY DEFINER SET search_path = public AS $$
  SELECT COALESCE(
    (SELECT owner_id FROM public.team_members WHERE user_id = _uid AND role = 'staff' LIMIT 1),
    _uid
  );
$$;

CREATE OR REPLACE FUNCTION public.my_workspace()
RETURNS TABLE (owner_id uuid, role public.app_role)
LANGUAGE sql STABLE SECURITY DEFINER SET search_path = public AS $$
  SELECT public.owner_for(auth.uid()),
         CASE WHEN public.is_staff(auth.uid()) THEN 'staff'::public.app_role ELSE 'owner'::public.app_role END;
$$;

-- Link a signed-in user to a pending invite for their email
CREATE OR REPLACE FUNCTION public.claim_staff_invite()
RETURNS uuid LANGUAGE plpgsql VOLATILE SECURITY DEFINER SET search_path = public AS $$
DECLARE _owner uuid; _email text;
BEGIN
  _email := lower(coalesce(auth.jwt() ->> 'email', ''));
  IF _email = '' THEN RETURN NULL; END IF;
  UPDATE public.team_members
     SET user_id = auth.uid()
   WHERE user_id IS NULL AND lower(email) = _email
   RETURNING owner_id INTO _owner;
  RETURN _owner;
END; $$;

GRANT EXECUTE ON FUNCTION public.is_staff(uuid) TO authenticated;
GRANT EXECUTE ON FUNCTION public.owner_for(uuid) TO authenticated;
GRANT EXECUTE ON FUNCTION public.my_workspace() TO authenticated;
GRANT EXECUTE ON FUNCTION public.claim_staff_invite() TO authenticated;

-- Staff access to jobs and job sheets (no money tables)
CREATE POLICY "staff read jobs" ON public.scheduled_jobs
  FOR SELECT TO authenticated
  USING (public.is_staff(auth.uid()) AND user_id = public.owner_for(auth.uid()));

CREATE POLICY "staff update jobs" ON public.scheduled_jobs
  FOR UPDATE TO authenticated
  USING (public.is_staff(auth.uid()) AND user_id = public.owner_for(auth.uid()))
  WITH CHECK (public.is_staff(auth.uid()) AND user_id = public.owner_for(auth.uid()));

CREATE POLICY "staff read series" ON public.job_series
  FOR SELECT TO authenticated
  USING (public.is_staff(auth.uid()) AND user_id = public.owner_for(auth.uid()));

CREATE POLICY "staff manage job tasks" ON public.job_tasks
  FOR ALL TO authenticated
  USING (public.is_staff(auth.uid()) AND user_id = public.owner_for(auth.uid()))
  WITH CHECK (public.is_staff(auth.uid()) AND user_id = public.owner_for(auth.uid()));

CREATE POLICY "staff manage job photos" ON public.job_photos
  FOR ALL TO authenticated
  USING (public.is_staff(auth.uid()) AND user_id = public.owner_for(auth.uid()))
  WITH CHECK (public.is_staff(auth.uid()) AND user_id = public.owner_for(auth.uid()));

-- Client info for staff: name / address / notes only
CREATE OR REPLACE FUNCTION public.staff_clients()
RETURNS TABLE (id uuid, name text, address text, notes text)
LANGUAGE sql STABLE SECURITY DEFINER SET search_path = public AS $$
  SELECT c.id, c.name, c.address, c.notes
  FROM public.clients c
  WHERE c.user_id = public.owner_for(auth.uid())
    AND c.active
  ORDER BY c.name;
$$;
GRANT EXECUTE ON FUNCTION public.staff_clients() TO authenticated;

-- Completing a job as staff: prices the visit server-side
CREATE OR REPLACE FUNCTION public.staff_complete_job(_job_id uuid, _hours numeric, _description text DEFAULT NULL)
RETURNS uuid LANGUAGE plpgsql VOLATILE SECURITY DEFINER SET search_path = public AS $$
DECLARE _job public.scheduled_jobs; _client public.clients; _amount numeric; _visit uuid; _owner uuid;
BEGIN
  _owner := public.owner_for(auth.uid());
  SELECT * INTO _job FROM public.scheduled_jobs WHERE id = _job_id AND user_id = _owner;
  IF _job.id IS NULL THEN RAISE EXCEPTION 'Job not found'; END IF;
  SELECT * INTO _client FROM public.clients WHERE id = _job.client_id;
  _amount := CASE WHEN _client.billing_mode = 'fixed'
                  THEN coalesce(_client.fixed_price, 0)
                  ELSE coalesce(_client.hourly_rate, 0) * coalesce(_hours, 0) END;
  INSERT INTO public.visits (user_id, client_id, visit_date, hours, description, amount)
  VALUES (_owner, _job.client_id, (_job.starts_at AT TIME ZONE 'UTC')::date, coalesce(_hours, 0),
          coalesce(_description, _job.notes), round(_amount, 2))
  RETURNING id INTO _visit;
  UPDATE public.scheduled_jobs SET status = 'done', visit_id = _visit WHERE id = _job_id;
  RETURN _visit;
END; $$;
GRANT EXECUTE ON FUNCTION public.staff_complete_job(uuid, numeric, text) TO authenticated;

-- Storage: staff can work with the owner's job photos
DROP POLICY IF EXISTS "own job photo files" ON storage.objects;
CREATE POLICY "job photo files" ON storage.objects FOR ALL TO authenticated
USING (bucket_id = 'job-photos' AND (storage.foldername(name))[1] = public.owner_for(auth.uid())::text)
WITH CHECK (bucket_id = 'job-photos' AND (storage.foldername(name))[1] = public.owner_for(auth.uid())::text);
-- ─────────────────────────────────────────────────────────────────────
-- 20260815200555_fdfd4163-5294-4c83-b1d9-5a87ffa009ed.sql
-- ─────────────────────────────────────────────────────────────────────

REVOKE ALL ON FUNCTION public.is_staff(uuid) FROM PUBLIC, anon;
REVOKE ALL ON FUNCTION public.owner_for(uuid) FROM PUBLIC, anon;
REVOKE ALL ON FUNCTION public.my_workspace() FROM PUBLIC, anon;
REVOKE ALL ON FUNCTION public.claim_staff_invite() FROM PUBLIC, anon;
REVOKE ALL ON FUNCTION public.staff_clients() FROM PUBLIC, anon;
REVOKE ALL ON FUNCTION public.staff_complete_job(uuid, numeric, text) FROM PUBLIC, anon;
GRANT EXECUTE ON FUNCTION public.is_staff(uuid) TO authenticated;
GRANT EXECUTE ON FUNCTION public.owner_for(uuid) TO authenticated;
GRANT EXECUTE ON FUNCTION public.my_workspace() TO authenticated;
GRANT EXECUTE ON FUNCTION public.claim_staff_invite() TO authenticated;
GRANT EXECUTE ON FUNCTION public.staff_clients() TO authenticated;
GRANT EXECUTE ON FUNCTION public.staff_complete_job(uuid, numeric, text) TO authenticated;
-- ─────────────────────────────────────────────────────────────────────
-- 20260816051823_f6ab4d20-e3ad-4d85-b7aa-3aafc6e8b60b.sql
-- ─────────────────────────────────────────────────────────────────────

CREATE OR REPLACE FUNCTION public.is_staff(_uid uuid)
RETURNS boolean
LANGUAGE sql
STABLE SECURITY DEFINER
SET search_path TO 'public'
AS $function$
  SELECT CASE
    WHEN _uid IS NULL OR _uid <> auth.uid() THEN false
    ELSE EXISTS (
      SELECT 1 FROM public.team_members
      WHERE user_id = _uid AND role = 'staff'
    )
  END;
$function$;

CREATE OR REPLACE FUNCTION public.owner_for(_uid uuid)
RETURNS uuid
LANGUAGE sql
STABLE SECURITY DEFINER
SET search_path TO 'public'
AS $function$
  SELECT CASE
    WHEN _uid IS NULL OR _uid <> auth.uid() THEN NULL
    ELSE COALESCE(
      (SELECT owner_id FROM public.team_members WHERE user_id = _uid AND role = 'staff' LIMIT 1),
      _uid
    )
  END;
$function$;

REVOKE ALL ON FUNCTION public.is_staff(uuid) FROM PUBLIC, anon;
REVOKE ALL ON FUNCTION public.owner_for(uuid) FROM PUBLIC, anon;
REVOKE ALL ON FUNCTION public.my_workspace() FROM PUBLIC, anon;
REVOKE ALL ON FUNCTION public.staff_clients() FROM PUBLIC, anon;
REVOKE ALL ON FUNCTION public.claim_staff_invite() FROM PUBLIC, anon;
REVOKE ALL ON FUNCTION public.staff_complete_job(uuid, numeric, text) FROM PUBLIC, anon;
REVOKE ALL ON FUNCTION public.next_invoice_number(uuid) FROM PUBLIC, anon, authenticated;

GRANT EXECUTE ON FUNCTION public.is_staff(uuid) TO authenticated;
GRANT EXECUTE ON FUNCTION public.owner_for(uuid) TO authenticated;
GRANT EXECUTE ON FUNCTION public.my_workspace() TO authenticated;
GRANT EXECUTE ON FUNCTION public.staff_clients() TO authenticated;
GRANT EXECUTE ON FUNCTION public.claim_staff_invite() TO authenticated;
GRANT EXECUTE ON FUNCTION public.staff_complete_job(uuid, numeric, text) TO authenticated;
-- ─────────────────────────────────────────────────────────────────────
-- 20260818184700_9ab9f918-63a7-4b9c-9f20-0652e79af668.sql
-- ─────────────────────────────────────────────────────────────────────

CREATE TABLE public.enquiries (
  id UUID NOT NULL DEFAULT gen_random_uuid() PRIMARY KEY,
  user_id UUID NOT NULL REFERENCES auth.users ON DELETE CASCADE,
  name TEXT NOT NULL,
  email TEXT,
  phone TEXT,
  address TEXT,
  message TEXT,
  source TEXT NOT NULL DEFAULT 'website',
  status TEXT NOT NULL DEFAULT 'new',
  client_id UUID REFERENCES public.clients(id) ON DELETE SET NULL,
  created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
  updated_at TIMESTAMPTZ NOT NULL DEFAULT now(),
  CONSTRAINT enquiries_status_check CHECK (status IN ('new','contacted','converted','closed'))
);
GRANT SELECT, INSERT, UPDATE, DELETE ON public.enquiries TO authenticated;
GRANT ALL ON public.enquiries TO service_role;
ALTER TABLE public.enquiries ENABLE ROW LEVEL SECURITY;
CREATE POLICY "own enquiries" ON public.enquiries
  FOR ALL TO authenticated USING (auth.uid() = user_id) WITH CHECK (auth.uid() = user_id);
CREATE INDEX enquiries_user_created_idx ON public.enquiries(user_id, created_at DESC);
CREATE TRIGGER t_enquiries_updated BEFORE UPDATE ON public.enquiries
  FOR EACH ROW EXECUTE FUNCTION public.set_updated_at();
-- ─────────────────────────────────────────────────────────────────────
-- 20260818184742_91e41a57-08a0-4aa6-a09f-6e778b236c36.sql
-- ─────────────────────────────────────────────────────────────────────

ALTER TABLE public.settings ADD COLUMN IF NOT EXISTS enquiry_key TEXT;
-- gen_random_uuid() is core Postgres; pgcrypto's gen_random_bytes lives in the
-- extensions schema and is only reachable when that is on the search_path,
-- which made this statement fail when replayed against a fresh project.
UPDATE public.settings SET enquiry_key = substr(replace(gen_random_uuid()::text, '-', ''), 1, 18) WHERE enquiry_key IS NULL;
CREATE UNIQUE INDEX IF NOT EXISTS settings_enquiry_key_idx ON public.settings(enquiry_key);
-- ─────────────────────────────────────────────────────────────────────
-- 20260822120000_quotes.sql
-- ─────────────────────────────────────────────────────────────────────

-- Quotes: the missing step between an enquiry and an invoice.
--
-- An enquiry arrives with no client record attached, so a quote holds its own
-- copy of who it is for and only points at a client once one exists. Accepting a
-- quote is what creates the client.

CREATE TYPE public.quote_status AS ENUM ('draft','sent','accepted','declined','expired');

CREATE TABLE public.quotes (
  id uuid NOT NULL DEFAULT gen_random_uuid() PRIMARY KEY,
  user_id uuid NOT NULL REFERENCES auth.users ON DELETE CASCADE,
  -- Both optional: a quote can be written straight for an existing client, or
  -- raised off an enquiry before that client exists.
  client_id uuid REFERENCES public.clients(id) ON DELETE SET NULL,
  enquiry_id uuid REFERENCES public.enquiries(id) ON DELETE SET NULL,
  number text NOT NULL,
  -- Who it is for, as it stood when the quote was written.
  contact_name text NOT NULL,
  contact_email text,
  contact_phone text,
  contact_address text,
  issue_date date NOT NULL DEFAULT current_date,
  valid_until date,
  subtotal numeric(10,2) NOT NULL DEFAULT 0,
  vat_amount numeric(10,2) NOT NULL DEFAULT 0,
  total numeric(10,2) NOT NULL DEFAULT 0,
  status public.quote_status NOT NULL DEFAULT 'draft',
  notes text,
  terms text,
  -- Unguessable key behind the customer's accept/decline link. Built from
  -- gen_random_uuid() rather than pgcrypto's gen_random_bytes: this is a column
  -- default evaluated on every insert, and gen_random_uuid() is core Postgres,
  -- so it cannot break on whatever search_path the inserting role happens to
  -- have. 32 hex characters, 122 bits of randomness.
  public_key text NOT NULL UNIQUE DEFAULT replace(gen_random_uuid()::text, '-', ''),
  sent_at timestamptz,
  decided_at timestamptz,
  decline_reason text,
  created_at timestamptz NOT NULL DEFAULT now(),
  updated_at timestamptz NOT NULL DEFAULT now()
);

CREATE TABLE public.quote_items (
  id uuid NOT NULL DEFAULT gen_random_uuid() PRIMARY KEY,
  user_id uuid NOT NULL REFERENCES auth.users ON DELETE CASCADE,
  quote_id uuid NOT NULL REFERENCES public.quotes(id) ON DELETE CASCADE,
  description text NOT NULL,
  quantity numeric(10,2) NOT NULL DEFAULT 1,
  unit_price numeric(10,2) NOT NULL DEFAULT 0,
  amount numeric(10,2) NOT NULL DEFAULT 0,
  sort_order integer NOT NULL DEFAULT 0,
  created_at timestamptz NOT NULL DEFAULT now()
);

GRANT SELECT, INSERT, UPDATE, DELETE ON public.quotes TO authenticated;
GRANT SELECT, INSERT, UPDATE, DELETE ON public.quote_items TO authenticated;
GRANT ALL ON public.quotes TO service_role;
GRANT ALL ON public.quote_items TO service_role;

ALTER TABLE public.quotes ENABLE ROW LEVEL SECURITY;
ALTER TABLE public.quote_items ENABLE ROW LEVEL SECURITY;

-- No anon policy on purpose: the customer's accept page reads and updates the
-- quote through the public-quote Edge Function, so nothing is exposed by key
-- guessing beyond what that function chooses to return.
CREATE POLICY "own quotes" ON public.quotes
  FOR ALL TO authenticated USING (auth.uid() = user_id) WITH CHECK (auth.uid() = user_id);
CREATE POLICY "own quote_items" ON public.quote_items
  FOR ALL TO authenticated USING (auth.uid() = user_id) WITH CHECK (auth.uid() = user_id);

CREATE INDEX quotes_user_created_idx ON public.quotes(user_id, created_at DESC);
CREATE INDEX quotes_public_key_idx ON public.quotes(public_key);
CREATE INDEX quote_items_quote_idx ON public.quote_items(quote_id, sort_order);

CREATE TRIGGER t_quotes_updated BEFORE UPDATE ON public.quotes
  FOR EACH ROW EXECUTE FUNCTION public.set_updated_at();

-- Quote numbering and defaults, alongside the invoice equivalents.
ALTER TABLE public.settings
  ADD COLUMN IF NOT EXISTS quote_prefix text NOT NULL DEFAULT 'Q-',
  ADD COLUMN IF NOT EXISTS quote_counter integer NOT NULL DEFAULT 0,
  ADD COLUMN IF NOT EXISTS quote_validity_days integer NOT NULL DEFAULT 30,
  ADD COLUMN IF NOT EXISTS quote_terms text;

-- Unlike next_invoice_number, this is callable by the signed-in owner: a quote
-- number carries none of an invoice number's accounting weight, and keeping it
-- client-callable means writing a quote needs no round trip through a function.
-- The guard stops it being used to bump anyone else's counter.
CREATE OR REPLACE FUNCTION public.next_quote_number(_user_id uuid)
RETURNS text LANGUAGE plpgsql SECURITY DEFINER SET search_path = public AS $$
DECLARE _prefix text; _n integer;
BEGIN
  IF auth.uid() IS DISTINCT FROM _user_id THEN
    RAISE EXCEPTION 'Not permitted';
  END IF;
  INSERT INTO public.settings(user_id) VALUES (_user_id) ON CONFLICT (user_id) DO NOTHING;
  UPDATE public.settings SET quote_counter = quote_counter + 1
    WHERE user_id = _user_id RETURNING quote_prefix, quote_counter INTO _prefix, _n;
  RETURN _prefix || lpad(_n::text, 4, '0');
END; $$;

REVOKE ALL ON FUNCTION public.next_quote_number(uuid) FROM PUBLIC, anon;
GRANT EXECUTE ON FUNCTION public.next_quote_number(uuid) TO authenticated, service_role;

-- ─────────────────────────────────────────────────────────────────────
-- 20260822130000_fresh_project_bootstrap.sql
-- ─────────────────────────────────────────────────────────────────────

-- Things a working project needs that no migration ever created, because they
-- were set up by hand in the old hosting provider's dashboard. Without these a
-- brand-new Supabase project comes up subtly broken.

-- 1. Storage buckets. Policies for both already exist in earlier migrations,
--    but the buckets themselves did not, so invoice PDFs and job photos had
--    nowhere to upload to. Private: files are reached through signed URLs.
INSERT INTO storage.buckets (id, name, public)
VALUES ('invoices', 'invoices', false)
ON CONFLICT (id) DO NOTHING;

INSERT INTO storage.buckets (id, name, public)
VALUES ('job-photos', 'job-photos', false)
ON CONFLICT (id) DO NOTHING;

-- 2. settings.enquiry_key was added with a one-off backfill and no default, so
--    every settings row created afterwards got NULL — meaning a new account had
--    no working enquiry link at all. Give it a default and catch any stragglers.
ALTER TABLE public.settings
  ALTER COLUMN enquiry_key SET DEFAULT substr(replace(gen_random_uuid()::text, '-', ''), 1, 18);

UPDATE public.settings
  SET enquiry_key = substr(replace(gen_random_uuid()::text, '-', ''), 1, 18)
  WHERE enquiry_key IS NULL;

-- 3. The public website address. Customer-facing links (the enquiry form, quote
--    accept links) used to be built from window.location.origin, which inside
--    the Android app is the WebView's own https://localhost — so a quote
--    emailed from the phone reached the customer as a dead link. Kept in
--    settings rather than a build variable so it can be changed without
--    rebuilding the app.
ALTER TABLE public.settings
  ADD COLUMN IF NOT EXISTS public_site_url text;

-- ─────────────────────────────────────────────────────────────────────
-- 20260823150000_business_details.sql
-- ─────────────────────────────────────────────────────────────────────

-- Pre-fill the business details so Settings is populated the first time it is
-- opened, rather than being a form to fill in on a phone.
--
-- These are column defaults rather than values in the app, so they apply to the
-- settings row whenever it is created, and they never ship inside the APK.

ALTER TABLE public.settings
  ALTER COLUMN address SET DEFAULT '24 Portland Close
Bierton
HP22 7DG',
  ALTER COLUMN email SET DEFAULT 'info@jw-gardenservices.co.uk',
  ALTER COLUMN payment_terms SET DEFAULT 'Payment due within 14 days.',
  -- The invoice PDF reads this as "Label: value" lines, so labelling them here
  -- is what turns it into a payment block rather than loose numbers.
  ALTER COLUMN bank_details SET DEFAULT 'Account name: Joshua Worley trading as JW Garden Services
Sort code: 04-00-03
Account number: 64775630';

-- Fill in a settings row that already exists, but only where a field is still
-- empty — anything already typed in the app wins over these.
UPDATE public.settings SET
  business_name = COALESCE(NULLIF(btrim(business_name), ''), 'JW Garden Services'),
  address       = COALESCE(NULLIF(btrim(address), ''), '24 Portland Close
Bierton
HP22 7DG'),
  email         = COALESCE(NULLIF(btrim(email), ''), 'info@jw-gardenservices.co.uk'),
  invoice_prefix = COALESCE(NULLIF(btrim(invoice_prefix), ''), 'JW-'),
  payment_terms = COALESCE(NULLIF(btrim(payment_terms), ''), 'Payment due within 14 days.'),
  bank_details  = COALESCE(NULLIF(btrim(bank_details), ''), 'Account name: Joshua Worley trading as JW Garden Services
Sort code: 04-00-03
Account number: 64775630');

-- Phone is deliberately left blank: no number was given. Add it in Settings and
-- it will appear on invoices alongside the address.

-- ─────────────────────────────────────────────────────────────────────
-- 20260823170000_reply_to_address.sql
-- ─────────────────────────────────────────────────────────────────────

-- Let the From address and the reply address differ.
--
-- One field was doing both jobs, so sending invoices from a send-only address
-- would have quietly dropped every customer reply. Nothing needs two addresses
-- today — this stays empty, and everything falls back to `email` — but the
-- fallback is what makes adding an invoices@ alias later a Settings change
-- rather than a code change.

ALTER TABLE public.settings
  ADD COLUMN IF NOT EXISTS reply_to_email text;

COMMENT ON COLUMN public.settings.email IS
  'The From address on invoice and quote emails. Must be on a domain verified with Resend; it does not need a mailbox.';
COMMENT ON COLUMN public.settings.reply_to_email IS
  'Where customer replies, website enquiries and quote answers land, and the contact address printed on the invoice. Falls back to email when blank.';

-- ─────────────────────────────────────────────────────────────────────
-- 20260824100000_email_delivery_events.sql
-- ─────────────────────────────────────────────────────────────────────

-- Delivery outcomes reported by Resend after an email leaves the app.
--
-- Until now the log stopped at "sent", which only means Resend accepted it.
-- Whether it reached the client, bounced, or was marked as spam is the part
-- worth knowing — a wrong address currently looks identical to a paid invoice
-- nobody has answered yet.

ALTER TYPE public.email_event_status ADD VALUE IF NOT EXISTS 'delivered';
ALTER TYPE public.email_event_status ADD VALUE IF NOT EXISTS 'opened';
ALTER TYPE public.email_event_status ADD VALUE IF NOT EXISTS 'clicked';
ALTER TYPE public.email_event_status ADD VALUE IF NOT EXISTS 'bounced';
ALTER TYPE public.email_event_status ADD VALUE IF NOT EXISTS 'complained';
ALTER TYPE public.email_event_status ADD VALUE IF NOT EXISTS 'delivery_delayed';

-- Webhooks arrive knowing only Resend's message id, so that is the way back to
-- the invoice the email was about.
CREATE INDEX IF NOT EXISTS invoice_email_events_provider_idx
  ON public.invoice_email_events(provider_message_id)
  WHERE provider_message_id IS NOT NULL;

-- ─────────────────────────────────────────────────────────────────────
-- 20260826120000_monzo_bank_feed.sql
-- ─────────────────────────────────────────────────────────────────────

-- Monzo bank feed: incoming payments arrive on their own and wait to be matched
-- to an invoice.
--
-- The bank_connections and bank_transactions tables have existed since the
-- first migration but nothing has ever written to them — they were shaped for
-- TrueLayer and left dormant. This fills them in for Monzo, whose developer API
-- pushes a webhook the moment money lands, so the CRM learns about a payment
-- without anyone opening the banking app.
--
-- Nothing here marks an invoice paid. A payment becomes a suggestion; a person
-- confirms it. That is deliberate: a wrongly auto-settled invoice is worse than
-- one tap, because it stops the reminder that would have chased a real debt.

-- ------------------------------------------------------------- connection ---

ALTER TABLE public.bank_connections
  -- Every row this app writes is Monzo. The old default named a provider that
  -- was never implemented, which made the column read like a lie.
  ALTER COLUMN provider SET DEFAULT 'monzo',
  -- Monzo hands back a webhook id at registration; it is the only way to take
  -- the webhook down again when the account is disconnected.
  ADD COLUMN IF NOT EXISTS webhook_id text,
  -- Monzo does not sign its webhooks, so the endpoint has nothing to verify a
  -- request against. This random token travels in the webhook URL and is what
  -- tells a real delivery from a stranger who found the function. The payload
  -- is checked against the Monzo API before it is trusted regardless.
  ADD COLUMN IF NOT EXISTS webhook_secret text,
  -- uk_retail, uk_retail_joint, or a business type. Worth keeping: the
  -- developer API documents the retail ones, so this is the field that explains
  -- an account the sync cannot see.
  ADD COLUMN IF NOT EXISTS account_type text,
  -- Monzo requires the account holder to approve API access in the phone app.
  -- Until they do, transaction reads come back 403 and the connection is real
  -- but useless, which needs saying out loud in Settings.
  ADD COLUMN IF NOT EXISTS approved_at timestamptz,
  -- Why the last sync failed, shown in Settings. Cleared by a sync that works.
  ADD COLUMN IF NOT EXISTS last_sync_error text;

-- The webhook arrives with no user and no JWT: this token is the lookup.
CREATE UNIQUE INDEX IF NOT EXISTS bank_connections_webhook_secret_idx
  ON public.bank_connections(webhook_secret)
  WHERE webhook_secret IS NOT NULL;

-- ------------------------------------------------------------ transaction ---

ALTER TABLE public.bank_transactions
  -- What the matcher thinks this payment pays, and why. Kept apart from
  -- invoice_id so that a guess can never be mistaken for a decision: invoice_id
  -- is only ever set by a person confirming one.
  ADD COLUMN IF NOT EXISTS suggested_invoice_id uuid REFERENCES public.invoices(id) ON DELETE SET NULL,
  ADD COLUMN IF NOT EXISTS match_reason text,
  -- Set when the payment has been dealt with — confirmed against an invoice or
  -- dismissed. What is left is the review list.
  ADD COLUMN IF NOT EXISTS reviewed_at timestamptz,
  -- Monzo's own settled timestamp. posted_at holds when it was created; a
  -- faster payment in is usually both at once, but a pending one is not.
  ADD COLUMN IF NOT EXISTS settled_at timestamptz;

-- The review list is "money in, not yet dealt with, newest first". Everything
-- else in the table is history.
CREATE INDEX IF NOT EXISTS bank_transactions_review_idx
  ON public.bank_transactions(user_id, posted_at DESC)
  WHERE reviewed_at IS NULL AND ignored = false;

-- One payment settles one invoice here. Two rows pointing at the same invoice
-- would each look like the thing that paid it, and the second would silently
-- overwrite the first's audit trail.
CREATE UNIQUE INDEX IF NOT EXISTS bank_transactions_invoice_idx
  ON public.bank_transactions(invoice_id)
  WHERE invoice_id IS NOT NULL;

-- ─────────────────────────────────────────────────────────────────────
-- 20260826180000_missed_visits.sql
-- ─────────────────────────────────────────────────────────────────────

-- A visit that did not happen, recorded rather than forgotten.
--
-- Turning up to a locked gate, or a garden too waterlogged to touch, is worth
-- writing down: it explains a gap in the round to anyone looking back, and it
-- is the answer to "did you come in March?". Until now the only ways to record
-- one were to log it and remember never to bill it, or not to log it at all —
-- one of which quietly overcharges a client and the other loses the history.
--
-- Kept apart from `billed`, deliberately. Marking a missed visit as billed
-- would say an invoice covered it, which is untrue and would confuse the
-- reconciliation the moment anyone looked. This says what actually happened
-- and every count of unbilled work skips it.

ALTER TABLE public.visits
  ADD COLUMN IF NOT EXISTS missed boolean NOT NULL DEFAULT false;

-- Every "what is waiting to be invoiced" query is now "not billed and not
-- missed", on a table that grows by a few rows a day forever.
CREATE INDEX IF NOT EXISTS visits_billable_idx
  ON public.visits(user_id, visit_date DESC)
  WHERE billed = false AND missed = false;

-- ─────────────────────────────────────────────────────────────────────
-- 20260828180000_materials_note.sql
-- ─────────────────────────────────────────────────────────────────────

-- What the materials on a visit actually were.
--
-- Until now a visit recorded only a materials figure, so an invoice could say
-- a customer owed £18 for materials with nothing anywhere saying what they
-- were — not on the invoice, and not in the app three months later when they
-- ask. This is the line that answers it: "2 bags compost, bark chippings".
--
-- Free text rather than a table of priced rows. Nobody itemises a bag of
-- compost on a phone in a garden, and a sentence that gets written beats a
-- structure that does not.
ALTER TABLE public.visits
  ADD COLUMN IF NOT EXISTS materials_note text;

-- ─────────────────────────────────────────────────────────────────────
-- 20260830060000_grouped_invoice_lines.sql
-- ─────────────────────────────────────────────────────────────────────

-- Marks an invoice line that stands for several visits at once.
--
-- A grouped line names every day it covers in its own description
-- ("Mow, edge — 4 visits: 5, 12, 19, 26 Aug"). It still carries an item_date,
-- the earliest of those days, because item_date is the only thing invoice
-- lines are ordered by and a null would drop a whole round to the bottom of
-- the invoice, underneath work that happened after it.
--
-- Which meant the first date printed twice: once in the line's date column and
-- again at the head of its own list. This flag lets the invoice sort on the
-- date while leaving it off the page.
--
-- Lines already written are ungrouped by definition of the default: a draft
-- can be rebuilt to pick the flag up, and a sent invoice must not change.
ALTER TABLE public.invoice_items
  ADD COLUMN IF NOT EXISTS grouped boolean NOT NULL DEFAULT false;

-- ─────────────────────────────────────────────────────────────────────
-- 20260831070000_payment_reminders_opt_in.sql
-- ─────────────────────────────────────────────────────────────────────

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

-- ─────────────────────────────────────────────────────────────────────
-- 20261113090000_voice_model_bucket.sql
-- ─────────────────────────────────────────────────────────────────────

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

-- ─────────────────────────────────────────────────────────────────────
-- 20261125150000_running_costs.sql
-- ─────────────────────────────────────────────────────────────────────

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

-- ─────────────────────────────────────────────────────────────────────
-- 20261125170000_business_knowledge.sql
-- ─────────────────────────────────────────────────────────────────────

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

-- ─────────────────────────────────────────────────────────────────────
-- 20261125180000_labour_rate.sql
-- ─────────────────────────────────────────────────────────────────────

-- What an hour of the owner's (or a employee's) time costs the business.
--
-- The dashboard can show income, materials and running costs without it, but
-- a profit figure that treats labour as free is not a profit figure. This is a
-- single workspace rate for now; a per-person rate belongs here when the team
-- grows.

ALTER TABLE public.settings
  ADD COLUMN IF NOT EXISTS labour_rate numeric(10,2) NOT NULL DEFAULT 0;

-- ─────────────────────────────────────────────────────────────────────
-- 20261130120000_client_greeting_name.sql
-- ─────────────────────────────────────────────────────────────────────

-- The name a client is greeted by in messages ("Hi Louisa and George"),
-- shown and editable on the client's details. Null means "work it out from
-- the client's name" (first names), which is what the app does by default;
-- it is only stored once the owner changes it.
ALTER TABLE public.clients
  ADD COLUMN IF NOT EXISTS greeting_name text;

-- ─────────────────────────────────────────────────────────────────────
-- 20261201090000_one_off_costs.sql
-- ─────────────────────────────────────────────────────────────────────

-- One-off business expenses (a new mower, a trailer repair) alongside the
-- recurring running costs. A one-off row has frequency 'one_off' and the day
-- it was bought in spent_on, so it counts once, in the tax year it was spent.
-- Recurring rows leave spent_on empty, as before.
ALTER TABLE public.running_costs
  ADD COLUMN IF NOT EXISTS spent_on date;

-- ─────────────────────────────────────────────────────────────────────
-- 20261202090000_receipt_photos.sql
-- ─────────────────────────────────────────────────────────────────────

-- A photo of the receipt for a running/one-off cost, or for a visit's
-- materials. The file lives in the job-photos bucket under
-- <owner>/receipts/, which the existing storage policy already covers.
ALTER TABLE public.running_costs ADD COLUMN IF NOT EXISTS receipt_path text;
ALTER TABLE public.visits ADD COLUMN IF NOT EXISTS receipt_path text;

-- ─────────────────────────────────────────────────────────────────────
-- 20261212120000_secretary_drafts.sql
-- ─────────────────────────────────────────────────────────────────────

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

-- ─────────────────────────────────────────────────────────────────────
-- 20261212150000_outlook_mail.sql
-- ─────────────────────────────────────────────────────────────────────

-- Outlook for Secretary: read the business mailbox, sort it into folders, and
-- draft replies into Outlook's own Drafts folder.
--
-- mail_connections holds the Microsoft tokens. Like bank_connections it is
-- readable by service_role alone: the phone only ever learns whether there is
-- a connection and which address it is, never a token.
--
-- mail_messages is Secretary's copy of what it has read: who sent it, the
-- subject, the text, and what Secretary made of it (folder, urgency, needs a
-- reply). The owner reads emails in the app from here, so the body is kept as
-- plain text, capped, with no attachments. Moving a message in Outlook moves
-- it here too; deleting the connection deletes these rows.

CREATE TABLE IF NOT EXISTS public.mail_connections (
  id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
  user_id uuid NOT NULL UNIQUE,
  provider text NOT NULL DEFAULT 'outlook',
  email text,
  display_name text,
  access_token text NOT NULL,
  refresh_token text NOT NULL,
  expires_at timestamptz NOT NULL,
  -- category → Outlook folder id, filled the first time a folder is needed.
  folder_ids jsonb NOT NULL DEFAULT '{}'::jsonb,
  -- Off by default: Secretary suggests a folder, the owner taps "Sort".
  auto_sort boolean NOT NULL DEFAULT false,
  last_synced_at timestamptz,
  last_sync_error text,
  created_at timestamptz NOT NULL DEFAULT now(),
  updated_at timestamptz NOT NULL DEFAULT now()
);

GRANT ALL ON public.mail_connections TO service_role;
ALTER TABLE public.mail_connections ENABLE ROW LEVEL SECURITY;
CREATE POLICY "service role manages mail connections" ON public.mail_connections
  FOR ALL TO service_role USING (true) WITH CHECK (true);

CREATE TRIGGER t_mail_connections_updated BEFORE UPDATE ON public.mail_connections
  FOR EACH ROW EXECUTE FUNCTION public.set_updated_at();

CREATE TABLE IF NOT EXISTS public.mail_messages (
  id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
  user_id uuid NOT NULL,
  provider_id text NOT NULL,
  conversation_id text,
  web_link text,
  received_at timestamptz NOT NULL,
  from_name text,
  from_email text,
  subject text,
  preview text,
  body_text text,
  is_read boolean NOT NULL DEFAULT false,
  -- What Secretary made of it.
  category text,
  urgency text,
  needs_reply boolean NOT NULL DEFAULT false,
  summary text,
  client_id uuid REFERENCES public.clients(id) ON DELETE SET NULL,
  enquiry_id uuid REFERENCES public.enquiries(id) ON DELETE SET NULL,
  -- Where it is now: 'inbox' until sorted, then the category it was moved to.
  folder text NOT NULL DEFAULT 'inbox',
  moved_at timestamptz,
  replied_at timestamptz,
  created_at timestamptz NOT NULL DEFAULT now(),
  updated_at timestamptz NOT NULL DEFAULT now(),
  UNIQUE (user_id, provider_id)
);

CREATE INDEX IF NOT EXISTS mail_messages_owner_received_idx
  ON public.mail_messages(user_id, received_at DESC);

GRANT SELECT, UPDATE ON public.mail_messages TO authenticated;
GRANT ALL ON public.mail_messages TO service_role;
ALTER TABLE public.mail_messages ENABLE ROW LEVEL SECURITY;
CREATE POLICY "owner reads mail" ON public.mail_messages
  FOR SELECT TO authenticated USING (user_id = auth.uid());
CREATE POLICY "owner updates mail" ON public.mail_messages
  FOR UPDATE TO authenticated USING (user_id = auth.uid()) WITH CHECK (user_id = auth.uid());
CREATE POLICY "service role manages mail" ON public.mail_messages
  FOR ALL TO service_role USING (true) WITH CHECK (true);

CREATE TRIGGER t_mail_messages_updated BEFORE UPDATE ON public.mail_messages
  FOR EACH ROW EXECUTE FUNCTION public.set_updated_at();

-- ─────────────────────────────────────────────────────────────────────
-- 20261212170000_mail_imap.sql
-- ─────────────────────────────────────────────────────────────────────

-- Secretary's mailbox over IMAP, for mail hosted anywhere (Hostinger first).
--
-- The first version spoke Microsoft Graph, which only reaches mailboxes that
-- Microsoft hosts. The business's mail lives at Hostinger and is read in the
-- Outlook app over IMAP, so Secretary connects the same way: the mailbox
-- address, its password and the IMAP server.
--
-- The password is stored encrypted (AES-GCM, key held by the Edge Functions,
-- never in the database) in `secret`, in a table only service_role can read.
-- Microsoft token columns stay for now but are no longer required.

ALTER TABLE public.mail_connections
  ALTER COLUMN provider SET DEFAULT 'imap',
  ALTER COLUMN access_token DROP NOT NULL,
  ALTER COLUMN refresh_token DROP NOT NULL,
  ALTER COLUMN expires_at DROP NOT NULL,
  ADD COLUMN IF NOT EXISTS imap_host text,
  ADD COLUMN IF NOT EXISTS imap_port integer NOT NULL DEFAULT 993,
  ADD COLUMN IF NOT EXISTS imap_user text,
  ADD COLUMN IF NOT EXISTS secret text;

-- Where a message is now, so it can be moved or answered. IMAP ids (UIDs) are
-- per folder and change when a message moves; provider_id is the Message-ID
-- header, which does not.
ALTER TABLE public.mail_messages
  ADD COLUMN IF NOT EXISTS imap_folder text,
  ADD COLUMN IF NOT EXISTS imap_uid bigint,
  ADD COLUMN IF NOT EXISTS message_id_header text;

-- ─────────────────────────────────────────────────────────────────────
-- 20261212190000_team_threads.sql
-- ─────────────────────────────────────────────────────────────────────

-- The Team tab: a chat thread per helper (Ivy, Rowan, Fern, Basil, Sage) and
-- a Team room, kept on the server so they follow the owner between devices.
--
-- Helpers post on their own too ("updates"): new email that needs a reply,
-- quotes gone quiet, money overdue, tomorrow's round. dedupe_key stops the same
-- update being posted twice; team_announced remembers which enquiries, emails
-- and missed calls have already been mentioned.
--
-- actions holds the cards under a message (drafts to send, work to log) and
-- whether each has been used. Nothing in either table sends anything.

CREATE TABLE IF NOT EXISTS public.team_messages (
  id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
  user_id uuid NOT NULL DEFAULT auth.uid(),
  helper text NOT NULL CHECK (helper IN ('room', 'ivy', 'rowan', 'fern', 'basil', 'sage')),
  author text NOT NULL CHECK (author IN ('owner', 'helper')),
  -- In the Team room, which helper answered.
  speaker text,
  content text NOT NULL DEFAULT '',
  actions jsonb NOT NULL DEFAULT '[]'::jsonb,
  kind text NOT NULL DEFAULT 'chat' CHECK (kind IN ('chat', 'update')),
  urgent boolean NOT NULL DEFAULT false,
  dedupe_key text,
  read_at timestamptz,
  created_at timestamptz NOT NULL DEFAULT now()
);

CREATE INDEX IF NOT EXISTS team_messages_thread_idx
  ON public.team_messages(user_id, helper, created_at DESC);
CREATE UNIQUE INDEX IF NOT EXISTS team_messages_dedupe_idx
  ON public.team_messages(user_id, dedupe_key)
  WHERE dedupe_key IS NOT NULL;

GRANT SELECT, UPDATE ON public.team_messages TO authenticated;
GRANT ALL ON public.team_messages TO service_role;
ALTER TABLE public.team_messages ENABLE ROW LEVEL SECURITY;
CREATE POLICY "owner reads team messages" ON public.team_messages
  FOR SELECT TO authenticated USING (user_id = auth.uid());
CREATE POLICY "owner updates team messages" ON public.team_messages
  FOR UPDATE TO authenticated USING (user_id = auth.uid()) WITH CHECK (user_id = auth.uid());
CREATE POLICY "service role manages team messages" ON public.team_messages
  FOR ALL TO service_role USING (true) WITH CHECK (true);

CREATE TABLE IF NOT EXISTS public.team_announced (
  user_id uuid NOT NULL,
  ref text NOT NULL,
  created_at timestamptz NOT NULL DEFAULT now(),
  PRIMARY KEY (user_id, ref)
);

GRANT ALL ON public.team_announced TO service_role;
ALTER TABLE public.team_announced ENABLE ROW LEVEL SECURITY;
CREATE POLICY "service role manages team announcements" ON public.team_announced
  FOR ALL TO service_role USING (true) WITH CHECK (true);

-- ─────────────────────────────────────────────────────────────────────
-- 20261212200000_voice_and_assistant.sql
-- ─────────────────────────────────────────────────────────────────────

-- The owner's own voice for social posts, and the general Assistant thread.
--
-- social_voice is free text the owner writes (or teaches Fern in chat):
-- rules such as "no exclamation marks", "always sign off -Josh", words to
-- avoid, and a few past posts to copy the style of. Every post Fern writes
-- follows it ahead of her own defaults.
--
-- The floating Assistant button keeps its conversation in team_messages too,
-- as the 'assistant' thread, so it follows the owner between phones.

ALTER TABLE public.settings
  ADD COLUMN IF NOT EXISTS social_voice text;

ALTER TABLE public.team_messages
  DROP CONSTRAINT IF EXISTS team_messages_helper_check;
ALTER TABLE public.team_messages
  ADD CONSTRAINT team_messages_helper_check
  CHECK (helper IN ('room', 'ivy', 'rowan', 'fern', 'basil', 'sage', 'assistant'));

-- ─────────────────────────────────────────────────────────────────────
-- 20261214080000_team_notes.sql
-- ─────────────────────────────────────────────────────────────────────

-- Shared notes for the Team: short facts the owner tells any helper ("the
-- Smiths are away in January", "never book Fridays before 10") that every
-- helper reads before answering, so nothing has to be said twice.
--
-- Helpers save them from chat through the team Edge Function; the owner sees,
-- edits and deletes them in the app.

CREATE TABLE IF NOT EXISTS public.team_notes (
  id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
  user_id uuid NOT NULL DEFAULT auth.uid(),
  content text NOT NULL CHECK (char_length(btrim(content)) BETWEEN 1 AND 300),
  -- Which helper saved it, or 'owner' when typed in the app.
  saved_by text NOT NULL DEFAULT 'owner',
  created_at timestamptz NOT NULL DEFAULT now(),
  updated_at timestamptz NOT NULL DEFAULT now()
);

CREATE INDEX IF NOT EXISTS team_notes_owner_idx
  ON public.team_notes(user_id, created_at DESC);

GRANT SELECT, INSERT, UPDATE, DELETE ON public.team_notes TO authenticated;
GRANT ALL ON public.team_notes TO service_role;
ALTER TABLE public.team_notes ENABLE ROW LEVEL SECURITY;
CREATE POLICY "owner manages team notes" ON public.team_notes
  FOR ALL TO authenticated USING (user_id = auth.uid()) WITH CHECK (user_id = auth.uid());
CREATE POLICY "service role manages team notes" ON public.team_notes
  FOR ALL TO service_role USING (true) WITH CHECK (true);

-- ─────────────────────────────────────────────────────────────────────
-- 20261214193000_atomic_invoice.sql
-- ─────────────────────────────────────────────────────────────────────

-- Called only by the invoice Edge Functions after reading the caller's rows.
-- Snapshot comparisons reject edits between pricing and acquiring row locks.
create or replace function public.save_invoice_snapshot(
  p_owner uuid, p_id uuid, p_header jsonb, p_visits jsonb, p_lines jsonb,
  p_rebuild boolean, p_extra_total numeric
) returns text language plpgsql security invoker set search_path = public as $$
declare
  h public.invoices;
  num text;
  n integer;
  extras numeric := 0;
begin
  h := jsonb_populate_record(null::public.invoices, p_header);
  perform 1 from public.clients where id=h.client_id and user_id=p_owner for share;
  if not found then raise exception 'Client unavailable'; end if;

  if p_rebuild then
    select number into strict num from public.invoices
      where id=p_id and user_id=p_owner and client_id=h.client_id and status='draft'
      for update;
    perform 1 from public.invoice_items where invoice_id=p_id for update;
    select coalesce(sum(amount),0) into extras from public.invoice_items
      where invoice_id=p_id and visit_id is null;
    if extras <> p_extra_total or
       (select count(*) from public.visits where invoice_id=p_id) <> jsonb_array_length(p_visits)
    then raise exception 'Draft changed. Refresh before rebuilding'; end if;
  end if;

  perform v.id from public.visits v
    where v.user_id=p_owner and v.client_id=h.client_id
      and (case when p_rebuild then v.invoice_id=p_id
                else v.invoice_id is null and not v.billed and not v.missed end)
      and exists (select 1 from jsonb_array_elements(p_visits) as snap(value)
                  where v.id=(snap.value->>'id')::uuid and to_jsonb(v) @> snap.value)
    order by v.id for update;
  get diagnostics n = row_count;
  if n <> jsonb_array_length(p_visits) then
    raise exception 'Visits changed. Refresh and check all selected visits';
  end if;

  if p_rebuild then
    delete from public.invoice_items where invoice_id=p_id and visit_id is not null;
    update public.invoices set subtotal=h.subtotal, vat_amount=h.vat_amount, total=h.total,
      period_start=h.period_start, period_end=h.period_end where id=p_id;
  else
    num := public.next_invoice_number(p_owner);
    insert into public.invoices(id,user_id,client_id,number,issue_date,due_date,
      period_start,period_end,subtotal,vat_amount,total,notes)
    values(p_id,p_owner,h.client_id,num,h.issue_date,h.due_date,
      h.period_start,h.period_end,h.subtotal,h.vat_amount,h.total,h.notes);
  end if;

  insert into public.invoice_items(user_id,invoice_id,visit_id,item_date,description,
    quantity,unit_price,amount,grouped)
  select p_owner,p_id,i.visit_id,i.item_date,i.description,i.quantity,i.unit_price,
    i.amount,coalesce(i.grouped,false)
  from jsonb_populate_recordset(null::public.invoice_items,p_lines) i;

  update public.visits v set billed=not v.missed,
    invoice_id=case when v.missed then null else p_id end
    where v.user_id=p_owner and v.id in
      (select (value->>'id')::uuid from jsonb_array_elements(p_visits));
  get diagnostics n = row_count;
  if n <> jsonb_array_length(p_visits) then raise exception 'Visit link count changed'; end if;
  return num;
end;
$$;
revoke all on function public.save_invoice_snapshot(uuid,uuid,jsonb,jsonb,jsonb,boolean,numeric)
  from public, anon, authenticated;
grant execute on function public.save_invoice_snapshot(uuid,uuid,jsonb,jsonb,jsonb,boolean,numeric)
  to service_role;

-- ─────────────────────────────────────────────────────────────────────
-- 20261214200000_payment_history.sql
-- ─────────────────────────────────────────────────────────────────────

alter table public.invoices add column if not exists received numeric(10,2) not null default 0;
create table if not exists public.invoice_receipts (
  id uuid primary key, user_id uuid not null, invoice_id uuid not null references public.invoices(id),
  amount numeric(10,2) not null check (amount > 0),
  created_at timestamptz not null default now()
);
alter table public.invoice_receipts enable row level security;
revoke all on public.invoice_receipts from public, anon, authenticated;
grant select on public.invoice_receipts to authenticated;
drop policy if exists read_my_receipts on public.invoice_receipts;
create policy read_my_receipts on public.invoice_receipts for select to authenticated using (user_id=auth.uid());

create or replace function public.apply_receipt(p_user uuid, p_invoice uuid, p_request uuid,
 p_amount numeric, p_expected numeric) returns numeric
language plpgsql security invoker set search_path=public as $$
declare
  bill public.invoices;
  remaining numeric;
begin
  select * into strict bill from public.invoices where id=p_invoice and user_id=p_user for update;
  if exists(select 1 from public.invoice_receipts where id=p_request and invoice_id=p_invoice
      and amount=p_amount) then return bill.total-bill.received; end if;
  if bill.status <> 'sent' or p_amount is null or p_amount<=0 or round(p_amount,2)<>p_amount
     or bill.total-bill.received is distinct from p_expected or p_amount>p_expected
    then raise exception 'Check the current balance before recording a payment'; end if;
  remaining := p_expected-p_amount;
  insert into public.invoice_receipts(id,user_id,invoice_id,amount)
    values(p_request,p_user,p_invoice,p_amount);
  update public.invoices set received=received+p_amount,
    status=case when remaining=0 then 'paid'::public.invoice_status else status end,
    paid_at=case when remaining=0 then now() else paid_at end where id=p_invoice;
  return remaining;
end;
$$;
revoke all on function public.apply_receipt(uuid,uuid,uuid,numeric,numeric) from public,anon,authenticated;
grant execute on function public.apply_receipt(uuid,uuid,uuid,numeric,numeric) to service_role;

grant all on public.invoice_receipts to service_role;

-- ─────────────────────────────────────────────────────────────────────
-- 20261215110000_staff_complete_job_once.sql
-- ─────────────────────────────────────────────────────────────────────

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

-- ─────────────────────────────────────────────────────────────────────
-- 20261216100000_garden_notes.sql
-- ─────────────────────────────────────────────────────────────────────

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

-- ─────────────────────────────────────────────────────────────────────
-- 20261216110000_ai_usage.sql
-- ─────────────────────────────────────────────────────────────────────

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

-- ─────────────────────────────────────────────────────────────────────
-- 20261216220000_job_on_hold.sql
-- ─────────────────────────────────────────────────────────────────────

-- "On hold": a booked visit taken off the rota without a new date yet (rain,
-- client away, waiting on materials). It keeps its original time for
-- reference and goes back to 'scheduled' when it's rebooked.
ALTER TYPE public.job_status ADD VALUE IF NOT EXISTS 'on_hold';

-- ─────────────────────────────────────────────────────────────────────
-- 20261217170000_working_week.sql
-- ─────────────────────────────────────────────────────────────────────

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

-- ─────────────────────────────────────────────────────────────────────
-- 20261217200000_assistant_activity.sql
-- ─────────────────────────────────────────────────────────────────────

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

-- ─────────────────────────────────────────────────────────────────────
-- 20261218070000_reminders.sql
-- ─────────────────────────────────────────────────────────────────────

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

-- ─────────────────────────────────────────────────────────────────────
-- 20261218100000_invoice_share_links.sql
-- ─────────────────────────────────────────────────────────────────────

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

-- ─────────────────────────────────────────────────────────────────────
-- 20261220080000_invoice_link_seen.sql
-- ─────────────────────────────────────────────────────────────────────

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

-- ─────────────────────────────────────────────────────────────────────
-- Mark these migrations as applied, so the CLI agrees with reality if it
-- is ever used against this project.
-- ─────────────────────────────────────────────────────────────────────

CREATE SCHEMA IF NOT EXISTS supabase_migrations;
CREATE TABLE IF NOT EXISTS supabase_migrations.schema_migrations (
  version text PRIMARY KEY,
  statements text[],
  name text
);

INSERT INTO supabase_migrations.schema_migrations (version, name)
  VALUES ('20260815142242', 'e9728a50-33bd-4f4f-af97-04368bfcbb71') ON CONFLICT (version) DO NOTHING;
INSERT INTO supabase_migrations.schema_migrations (version, name)
  VALUES ('20260815142454', 'e46b3920-bac9-4937-bb56-cecdfd09cb07') ON CONFLICT (version) DO NOTHING;
INSERT INTO supabase_migrations.schema_migrations (version, name)
  VALUES ('20260815142515', '069e4a8a-57f4-4cf5-b7cf-9232797da54e') ON CONFLICT (version) DO NOTHING;
INSERT INTO supabase_migrations.schema_migrations (version, name)
  VALUES ('20260815173039', '3470d02d-dd7d-40e4-9328-9f85f16905c0') ON CONFLICT (version) DO NOTHING;
INSERT INTO supabase_migrations.schema_migrations (version, name)
  VALUES ('20260815173257', '7c776459-963f-4227-966f-b20889287303') ON CONFLICT (version) DO NOTHING;
INSERT INTO supabase_migrations.schema_migrations (version, name)
  VALUES ('20260815190004', '0c688e25-f800-4957-a2f6-e940f7baef90') ON CONFLICT (version) DO NOTHING;
INSERT INTO supabase_migrations.schema_migrations (version, name)
  VALUES ('20260815190017', '9f791bb6-a13b-4f09-b959-0911a831397b') ON CONFLICT (version) DO NOTHING;
INSERT INTO supabase_migrations.schema_migrations (version, name)
  VALUES ('20260815190713', '552118b0-5528-4ce4-8f01-43b6fb88d940') ON CONFLICT (version) DO NOTHING;
INSERT INTO supabase_migrations.schema_migrations (version, name)
  VALUES ('20260815200538', 'ab021c2e-4304-4ddd-abc8-0809a52cd748') ON CONFLICT (version) DO NOTHING;
INSERT INTO supabase_migrations.schema_migrations (version, name)
  VALUES ('20260815200555', 'fdfd4163-5294-4c83-b1d9-5a87ffa009ed') ON CONFLICT (version) DO NOTHING;
INSERT INTO supabase_migrations.schema_migrations (version, name)
  VALUES ('20260816051823', 'f6ab4d20-e3ad-4d85-b7aa-3aafc6e8b60b') ON CONFLICT (version) DO NOTHING;
INSERT INTO supabase_migrations.schema_migrations (version, name)
  VALUES ('20260818184700', '9ab9f918-63a7-4b9c-9f20-0652e79af668') ON CONFLICT (version) DO NOTHING;
INSERT INTO supabase_migrations.schema_migrations (version, name)
  VALUES ('20260818184742', '91e41a57-08a0-4aa6-a09f-6e778b236c36') ON CONFLICT (version) DO NOTHING;
INSERT INTO supabase_migrations.schema_migrations (version, name)
  VALUES ('20260822120000', 'quotes') ON CONFLICT (version) DO NOTHING;
INSERT INTO supabase_migrations.schema_migrations (version, name)
  VALUES ('20260822130000', 'fresh_project_bootstrap') ON CONFLICT (version) DO NOTHING;
INSERT INTO supabase_migrations.schema_migrations (version, name)
  VALUES ('20260823150000', 'business_details') ON CONFLICT (version) DO NOTHING;
INSERT INTO supabase_migrations.schema_migrations (version, name)
  VALUES ('20260823170000', 'reply_to_address') ON CONFLICT (version) DO NOTHING;
INSERT INTO supabase_migrations.schema_migrations (version, name)
  VALUES ('20260824100000', 'email_delivery_events') ON CONFLICT (version) DO NOTHING;
INSERT INTO supabase_migrations.schema_migrations (version, name)
  VALUES ('20260826120000', 'monzo_bank_feed') ON CONFLICT (version) DO NOTHING;
INSERT INTO supabase_migrations.schema_migrations (version, name)
  VALUES ('20260826180000', 'missed_visits') ON CONFLICT (version) DO NOTHING;
INSERT INTO supabase_migrations.schema_migrations (version, name)
  VALUES ('20260828180000', 'materials_note') ON CONFLICT (version) DO NOTHING;
INSERT INTO supabase_migrations.schema_migrations (version, name)
  VALUES ('20260830060000', 'grouped_invoice_lines') ON CONFLICT (version) DO NOTHING;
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
INSERT INTO supabase_migrations.schema_migrations (version, name)
  VALUES ('20261212150000', 'outlook_mail') ON CONFLICT (version) DO NOTHING;
INSERT INTO supabase_migrations.schema_migrations (version, name)
  VALUES ('20261212170000', 'mail_imap') ON CONFLICT (version) DO NOTHING;
INSERT INTO supabase_migrations.schema_migrations (version, name)
  VALUES ('20261212190000', 'team_threads') ON CONFLICT (version) DO NOTHING;
INSERT INTO supabase_migrations.schema_migrations (version, name)
  VALUES ('20261212200000', 'voice_and_assistant') ON CONFLICT (version) DO NOTHING;
INSERT INTO supabase_migrations.schema_migrations (version, name)
  VALUES ('20261214080000', 'team_notes') ON CONFLICT (version) DO NOTHING;
INSERT INTO supabase_migrations.schema_migrations (version, name)
  VALUES ('20261214193000', 'atomic_invoice') ON CONFLICT (version) DO NOTHING;
INSERT INTO supabase_migrations.schema_migrations (version, name)
  VALUES ('20261214200000', 'payment_history') ON CONFLICT (version) DO NOTHING;
INSERT INTO supabase_migrations.schema_migrations (version, name)
  VALUES ('20261215110000', 'staff_complete_job_once') ON CONFLICT (version) DO NOTHING;
INSERT INTO supabase_migrations.schema_migrations (version, name)
  VALUES ('20261216100000', 'garden_notes') ON CONFLICT (version) DO NOTHING;
INSERT INTO supabase_migrations.schema_migrations (version, name)
  VALUES ('20261216110000', 'ai_usage') ON CONFLICT (version) DO NOTHING;
INSERT INTO supabase_migrations.schema_migrations (version, name)
  VALUES ('20261216220000', 'job_on_hold') ON CONFLICT (version) DO NOTHING;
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
