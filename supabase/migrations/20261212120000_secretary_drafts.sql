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
