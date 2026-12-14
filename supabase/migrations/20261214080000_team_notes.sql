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
