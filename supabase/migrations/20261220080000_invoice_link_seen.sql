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
