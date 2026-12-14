-- JW Garden Services CRM schema — part 11 of 11.
--
-- GENERATED FILE. Run the parts in order, one at a time, in the Supabase
-- SQL Editor. Each part is its own transaction: if one fails, nothing in
-- that part is applied and you can fix it and run the same part again.
--
-- Only needed if you are building the database by hand. The
-- "Set up Supabase" GitHub Action does all of this without any pasting.

BEGIN;

-- ---------- 20261214193000_atomic_invoice.sql ----------

-- Called only by the invoice Edge Functions after reading the caller's rows.
-- Snapshot comparisons reject edits between pricing and acquiring row locks.
create or replace function public.save_invoice_snapshot(
  p_owner uuid, p_id uuid, p_header jsonb, p_visits jsonb, p_lines jsonb,
  p_rebuild boolean, p_extra_total numeric
) returns text language plpgsql security invoker set search_path = public as $$
declare
  h public.invoices;
  num text;
  n integer;
  extras numeric := 0;
begin
  h := jsonb_populate_record(null::public.invoices, p_header);
  perform 1 from public.clients where id=h.client_id and user_id=p_owner for share;
  if not found then raise exception 'Client unavailable'; end if;

  if p_rebuild then
    select number into strict num from public.invoices
      where id=p_id and user_id=p_owner and client_id=h.client_id and status='draft'
      for update;
    perform 1 from public.invoice_items where invoice_id=p_id for update;
    select coalesce(sum(amount),0) into extras from public.invoice_items
      where invoice_id=p_id and visit_id is null;
    if extras <> p_extra_total or
       (select count(*) from public.visits where invoice_id=p_id) <> jsonb_array_length(p_visits)
    then raise exception 'Draft changed. Refresh before rebuilding'; end if;
  end if;

  perform v.id from public.visits v
    where v.user_id=p_owner and v.client_id=h.client_id
      and (case when p_rebuild then v.invoice_id=p_id
                else v.invoice_id is null and not v.billed and not v.missed end)
      and exists (select 1 from jsonb_array_elements(p_visits) as snap(value)
                  where v.id=(snap.value->>'id')::uuid and to_jsonb(v) @> snap.value)
    order by v.id for update;
  get diagnostics n = row_count;
  if n <> jsonb_array_length(p_visits) then
    raise exception 'Visits changed. Refresh and check all selected visits';
  end if;

  if p_rebuild then
    delete from public.invoice_items where invoice_id=p_id and visit_id is not null;
    update public.invoices set subtotal=h.subtotal, vat_amount=h.vat_amount, total=h.total,
      period_start=h.period_start, period_end=h.period_end where id=p_id;
  else
    num := public.next_invoice_number(p_owner);
    insert into public.invoices(id,user_id,client_id,number,issue_date,due_date,
      period_start,period_end,subtotal,vat_amount,total,notes)
    values(p_id,p_owner,h.client_id,num,h.issue_date,h.due_date,
      h.period_start,h.period_end,h.subtotal,h.vat_amount,h.total,h.notes);
  end if;

  insert into public.invoice_items(user_id,invoice_id,visit_id,item_date,description,
    quantity,unit_price,amount,grouped)
  select p_owner,p_id,i.visit_id,i.item_date,i.description,i.quantity,i.unit_price,
    i.amount,coalesce(i.grouped,false)
  from jsonb_populate_recordset(null::public.invoice_items,p_lines) i;

  update public.visits v set billed=not v.missed,
    invoice_id=case when v.missed then null else p_id end
    where v.user_id=p_owner and v.id in
      (select (value->>'id')::uuid from jsonb_array_elements(p_visits));
  get diagnostics n = row_count;
  if n <> jsonb_array_length(p_visits) then raise exception 'Visit link count changed'; end if;
  return num;
end;
$$;
revoke all on function public.save_invoice_snapshot(uuid,uuid,jsonb,jsonb,jsonb,boolean,numeric)
  from public, anon, authenticated;
grant execute on function public.save_invoice_snapshot(uuid,uuid,jsonb,jsonb,jsonb,boolean,numeric)
  to service_role;

-- ---------- 20261214200000_payment_history.sql ----------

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

CREATE SCHEMA IF NOT EXISTS supabase_migrations;
CREATE TABLE IF NOT EXISTS supabase_migrations.schema_migrations (
  version text PRIMARY KEY,
  statements text[],
  name text
);

INSERT INTO supabase_migrations.schema_migrations (version, name)
  VALUES ('20261214193000', 'atomic_invoice') ON CONFLICT (version) DO NOTHING;
INSERT INTO supabase_migrations.schema_migrations (version, name)
  VALUES ('20261214200000', 'payment_history') ON CONFLICT (version) DO NOTHING;

COMMIT;
