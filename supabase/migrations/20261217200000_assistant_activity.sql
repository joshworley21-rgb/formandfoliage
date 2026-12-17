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
