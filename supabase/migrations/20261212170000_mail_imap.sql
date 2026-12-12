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
