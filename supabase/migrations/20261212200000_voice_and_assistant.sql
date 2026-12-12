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
