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
