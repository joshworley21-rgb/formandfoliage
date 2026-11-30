-- The name a client is greeted by in messages ("Hi Louisa and George"),
-- shown and editable on the client's details. Null means "work it out from
-- the client's name" (first names), which is what the app does by default;
-- it is only stored once the owner changes it.
ALTER TABLE public.clients
  ADD COLUMN IF NOT EXISTS greeting_name text;
