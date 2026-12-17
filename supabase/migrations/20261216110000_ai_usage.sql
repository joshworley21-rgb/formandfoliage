-- How many AI requests the Edge Functions made each day, by provider and model,
-- so the owner can see how close the day is to the free Gemini allowance.
-- One shared count: the allowance belongs to the project's key, not to a person.

CREATE TABLE IF NOT EXISTS public.ai_usage (
  day date NOT NULL,
  provider text NOT NULL,
  model text NOT NULL,
  requests integer NOT NULL DEFAULT 0,
  -- Requests the provider refused for its limit (HTTP 429).
  limited integer NOT NULL DEFAULT 0,
  PRIMARY KEY (day, provider, model)
);

GRANT ALL ON public.ai_usage TO service_role;
ALTER TABLE public.ai_usage ENABLE ROW LEVEL SECURITY;

-- Called by the Edge Functions (service role) after each AI request.
CREATE OR REPLACE FUNCTION public.bump_ai_usage(p_provider text, p_model text, p_limited boolean DEFAULT false)
RETURNS void
LANGUAGE sql
SECURITY DEFINER
SET search_path = public
AS $$
  INSERT INTO public.ai_usage (day, provider, model, requests, limited)
  VALUES ((now() AT TIME ZONE 'Europe/London')::date, p_provider, p_model, 1, CASE WHEN p_limited THEN 1 ELSE 0 END)
  ON CONFLICT (day, provider, model) DO UPDATE
    SET requests = public.ai_usage.requests + 1,
        limited = public.ai_usage.limited + EXCLUDED.limited;
$$;
REVOKE ALL ON FUNCTION public.bump_ai_usage(text, text, boolean) FROM PUBLIC, anon, authenticated;
GRANT EXECUTE ON FUNCTION public.bump_ai_usage(text, text, boolean) TO service_role;

-- Today's counts (UK day), for anyone signed in to the business.
CREATE OR REPLACE FUNCTION public.ai_usage_today()
RETURNS TABLE (provider text, model text, requests integer, limited integer)
LANGUAGE sql
STABLE
SECURITY DEFINER
SET search_path = public
AS $$
  SELECT provider, model, requests, limited FROM public.ai_usage
  WHERE day = (now() AT TIME ZONE 'Europe/London')::date
    AND auth.uid() IS NOT NULL
  ORDER BY requests DESC;
$$;
REVOKE ALL ON FUNCTION public.ai_usage_today() FROM PUBLIC, anon;
GRANT EXECUTE ON FUNCTION public.ai_usage_today() TO authenticated;
