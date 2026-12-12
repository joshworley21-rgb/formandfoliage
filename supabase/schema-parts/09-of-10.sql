-- JW Garden Services CRM schema — part 9 of 10.
--
-- GENERATED FILE. Run the parts in order, one at a time, in the Supabase
-- SQL Editor. Each part is its own transaction: if one fails, nothing in
-- that part is applied and you can fix it and run the same part again.
--
-- Only needed if you are building the database by hand. The
-- "Set up Supabase" GitHub Action does all of this without any pasting.

BEGIN;

-- ---------- 20261212150000_outlook_mail.sql ----------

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

-- ---------- 20261212170000_mail_imap.sql ----------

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

CREATE SCHEMA IF NOT EXISTS supabase_migrations;
CREATE TABLE IF NOT EXISTS supabase_migrations.schema_migrations (
  version text PRIMARY KEY,
  statements text[],
  name text
);

INSERT INTO supabase_migrations.schema_migrations (version, name)
  VALUES ('20261212150000', 'outlook_mail') ON CONFLICT (version) DO NOTHING;
INSERT INTO supabase_migrations.schema_migrations (version, name)
  VALUES ('20261212170000', 'mail_imap') ON CONFLICT (version) DO NOTHING;

COMMIT;
