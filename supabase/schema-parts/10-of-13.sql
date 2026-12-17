-- JW Garden Services CRM schema — part 10 of 13.
--
-- GENERATED FILE. Run the parts in order, one at a time, in the Supabase
-- SQL Editor. Each part is its own transaction: if one fails, nothing in
-- that part is applied and you can fix it and run the same part again.
--
-- Only needed if you are building the database by hand. The
-- "Set up Supabase" GitHub Action does all of this without any pasting.

BEGIN;

-- ---------- 20261212190000_team_threads.sql ----------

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

-- ---------- 20261212200000_voice_and_assistant.sql ----------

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

-- ---------- 20261214080000_team_notes.sql ----------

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

CREATE SCHEMA IF NOT EXISTS supabase_migrations;
CREATE TABLE IF NOT EXISTS supabase_migrations.schema_migrations (
  version text PRIMARY KEY,
  statements text[],
  name text
);

INSERT INTO supabase_migrations.schema_migrations (version, name)
  VALUES ('20261212190000', 'team_threads') ON CONFLICT (version) DO NOTHING;
INSERT INTO supabase_migrations.schema_migrations (version, name)
  VALUES ('20261212200000', 'voice_and_assistant') ON CONFLICT (version) DO NOTHING;
INSERT INTO supabase_migrations.schema_migrations (version, name)
  VALUES ('20261214080000', 'team_notes') ON CONFLICT (version) DO NOTHING;

COMMIT;
