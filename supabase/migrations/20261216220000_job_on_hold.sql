-- "On hold": a booked visit taken off the rota without a new date yet (rain,
-- client away, waiting on materials). It keeps its original time for
-- reference and goes back to 'scheduled' when it's rebooked.
ALTER TYPE public.job_status ADD VALUE IF NOT EXISTS 'on_hold';
