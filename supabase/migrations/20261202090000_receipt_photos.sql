-- A photo of the receipt for a running/one-off cost, or for a visit's
-- materials. The file lives in the job-photos bucket under
-- <owner>/receipts/, which the existing storage policy already covers.
ALTER TABLE public.running_costs ADD COLUMN IF NOT EXISTS receipt_path text;
ALTER TABLE public.visits ADD COLUMN IF NOT EXISTS receipt_path text;
