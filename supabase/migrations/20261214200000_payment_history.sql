alter table public.invoices add column if not exists received numeric(10,2) not null default 0;
create table if not exists public.invoice_receipts (
  id uuid primary key, user_id uuid not null, invoice_id uuid not null references public.invoices(id),
  amount numeric(10,2) not null check (amount > 0),
  created_at timestamptz not null default now()
);
alter table public.invoice_receipts enable row level security;
revoke all on public.invoice_receipts from public, anon, authenticated;
grant select on public.invoice_receipts to authenticated;
drop policy if exists read_my_receipts on public.invoice_receipts;
create policy read_my_receipts on public.invoice_receipts for select to authenticated using (user_id=auth.uid());

create or replace function public.apply_receipt(p_user uuid, p_invoice uuid, p_request uuid,
 p_amount numeric, p_expected numeric) returns numeric
language plpgsql security invoker set search_path=public as $$
declare
  bill public.invoices;
  remaining numeric;
begin
  select * into strict bill from public.invoices where id=p_invoice and user_id=p_user for update;
  if exists(select 1 from public.invoice_receipts where id=p_request and invoice_id=p_invoice
      and amount=p_amount) then return bill.total-bill.received; end if;
  if bill.status <> 'sent' or p_amount is null or p_amount<=0 or round(p_amount,2)<>p_amount
     or bill.total-bill.received is distinct from p_expected or p_amount>p_expected
    then raise exception 'Check the current balance before recording a payment'; end if;
  remaining := p_expected-p_amount;
  insert into public.invoice_receipts(id,user_id,invoice_id,amount)
    values(p_request,p_user,p_invoice,p_amount);
  update public.invoices set received=received+p_amount,
    status=case when remaining=0 then 'paid'::public.invoice_status else status end,
    paid_at=case when remaining=0 then now() else paid_at end where id=p_invoice;
  return remaining;
end;
$$;
revoke all on function public.apply_receipt(uuid,uuid,uuid,numeric,numeric) from public,anon,authenticated;
grant execute on function public.apply_receipt(uuid,uuid,uuid,numeric,numeric) to service_role;

create table if not exists public.invoice_links (
  invoice_id uuid primary key references public.invoices(id) on delete cascade,
  link_key uuid unique not null, expires_at timestamptz not null
);
alter table public.invoice_links enable row level security;
revoke all on public.invoice_links from public, anon, authenticated;
grant all on public.invoice_links to service_role;
grant all on public.invoice_receipts to service_role;
