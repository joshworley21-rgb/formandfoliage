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
