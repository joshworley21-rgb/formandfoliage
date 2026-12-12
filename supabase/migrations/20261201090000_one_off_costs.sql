-- One-off business expenses (a new mower, a trailer repair) alongside the
-- recurring running costs. A one-off row has frequency 'one_off' and the day
-- it was bought in spent_on, so it counts once, in the tax year it was spent.
-- Recurring rows leave spent_on empty, as before.
ALTER TABLE public.running_costs
  ADD COLUMN IF NOT EXISTS spent_on date;
