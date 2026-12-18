-- General reminders: "charge the batteries", "van MOT", "order bark". Shared
-- by the app, its home screen widget and the Telegram assistant, which sends
-- each one when it's due. No time means it's just on the list.

CREATE TABLE IF NOT EXISTS public.owner_reminders (
  id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
  user_id uuid NOT NULL DEFAULT auth.uid(),
  text text NOT NULL CHECK (char_length(btrim(text)) BETWEEN 1 AND 200),
  due_at timestamptz,
  repeat text NOT NULL DEFAULT 'none'
    CHECK (repeat IN ('none', 'daily', 'weekdays', 'weekly', 'monthly')),
  -- Ticked off (one-offs only; a repeating one moves due_at on instead).
  done_at timestamptz,
  -- When Telegram last sent it, so each due time is sent once.
  notified_at timestamptz,
  source text NOT NULL DEFAULT 'app' CHECK (source IN ('app', 'telegram')),
  created_at timestamptz NOT NULL DEFAULT now(),
  updated_at timestamptz NOT NULL DEFAULT now(),
  CONSTRAINT owner_reminders_repeat_needs_time CHECK (repeat = 'none' OR due_at IS NOT NULL)
);

CREATE INDEX IF NOT EXISTS owner_reminders_open_idx
  ON public.owner_reminders(user_id, due_at) WHERE done_at IS NULL;

GRANT SELECT, INSERT, UPDATE, DELETE ON public.owner_reminders TO authenticated;
GRANT ALL ON public.owner_reminders TO service_role;
ALTER TABLE public.owner_reminders ENABLE ROW LEVEL SECURITY;
DROP POLICY IF EXISTS "owner manages reminders" ON public.owner_reminders;
CREATE POLICY "owner manages reminders" ON public.owner_reminders
  FOR ALL TO authenticated USING (user_id = auth.uid()) WITH CHECK (user_id = auth.uid());
DROP POLICY IF EXISTS "service role manages reminders" ON public.owner_reminders;
CREATE POLICY "service role manages reminders" ON public.owner_reminders
  FOR ALL TO service_role USING (true) WITH CHECK (true);
