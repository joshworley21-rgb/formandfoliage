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
