import { checkSelection, dueDaysFromTerms, paymentDays } from "../_shared/invoice-policy.ts";
// Builds an invoice from selected visits, a retainer amount, and/or typed
// one-off lines (a fencing job, a delivery: work that was never a visit).
//
import { requireUser, adminClient } from "../_shared/supabase.ts";
import { json, serveJson } from "../_shared/http.ts";
import { addDays, ukDate } from "../_shared/uk-date.ts";
import {
  groupLines,
  linesForVisit,
  typedLines,
  type RawTypedLine,
  type VisitForInvoice,
} from "../_shared/invoice-lines.ts";

type VisitRow = VisitForInvoice & { billed: boolean; missed: boolean };

const round2 = (n: number) => Math.round(n * 100) / 100;

type CreateInvoiceInput = {
  clientId?: string;
  requestId?: string;
  expectedTotal?: number;
  visitIds?: string[];
  retainerDescription?: string | null;
  retainerAmount?: number;
  notes?: string | null;
  dueInDays?: number;
  dueDate?: string | null;
  /** Typed lines not tied to a visit: a one-off job. */
  lines?: RawTypedLine[];
};

function validate(input: CreateInvoiceInput) {
  if (!input?.clientId) throw new Error("A client is required");
  const dueDate = input.dueDate?.trim() ? input.dueDate.trim() : null;
  if (dueDate && !/^\d{4}-\d{2}-\d{2}$/.test(dueDate)) throw new Error("Due date is invalid");
  return {
    clientId: input.clientId,
    visitIds: Array.isArray(input.visitIds) ? input.visitIds : [],
    retainerDescription: input.retainerDescription ?? null,
    retainerAmount: Number(input.retainerAmount ?? 0) || 0,
    notes: input.notes ?? null,
    // Not given (the Telegram assistant): the business's payment terms decide, as in the app.
    dueInDays:
      input.dueInDays === undefined || input.dueInDays === null
        ? null
        : paymentDays(input.dueInDays),
    dueDate,
    lines: typedLines(input.lines),
  };
}

Deno.serve(
  serveJson(async (request) => {
    const { userId, supabase } = await requireUser(request);
    const input = (await request.json()) as CreateInvoiceInput;
    const data = validate(input);
    const invoiceId = input.requestId ?? crypto.randomUUID();
    if (input.requestId) {
      const { data: existing, error } = await supabase
        .from("invoices")
        .select("id, number, total, client_id")
        .eq("user_id", userId)
        .eq("id", invoiceId)
        .maybeSingle();
      if (error) throw error;
      if (existing) {
        if (
          existing.client_id !== data.clientId ||
          (input.expectedTotal != null && Number(existing.total) !== input.expectedTotal)
        ) {
          throw new Error("Existing invoice differs from local draft");
        }
        return json({ invoiceId, number: existing.number, total: Number(existing.total) });
      }
    }

    const { data: client, error: clientError } = await supabase
      .from("clients")
      .select("*")
      .eq("id", data.clientId)
      .single();
    if (clientError || !client) throw new Error("Client not found");

    const { data: settings, error: settingsError } = await supabase
      .from("settings")
      .select("*")
      .eq("user_id", userId)
      .maybeSingle();
    if (settingsError) throw settingsError;

    let visits: VisitRow[] = [];
    if (data.visitIds.length > 0) {
      const { data: rows, error } = await supabase
        .from("visits")
        .select(
          "id, visit_date, hours, description, materials_cost, materials_note, amount, billed, missed, invoice_id",
        )
        .in("id", data.visitIds)
        .eq("client_id", data.clientId);
      if (error) throw error;
      // Missed visits are refused here too, not just hidden in the picker:
      // the app is not the only thing that can call this.
      // A visit already on an invoice is refused even if its billed flag was
      // lost: it must never go on two invoices.
      visits = ((rows ?? []) as (VisitRow & { invoice_id: string | null })[]).filter(
        (v) => !v.billed && !v.missed && !v.invoice_id,
      );
    }

    checkSelection(data.visitIds, visits);
    if (visits.length === 0 && data.retainerAmount <= 0 && data.lines.length === 0) {
      throw new Error("Nothing to invoice — select visits, add a retainer amount or add a line");
    }

    const visitTotal = visits.reduce((sum, v) => sum + Number(v.amount), 0);
    const typedTotal = data.lines.reduce((sum, l) => sum + round2(l.quantity * l.unitPrice), 0);
    const subtotal = Math.round((visitTotal + data.retainerAmount + typedTotal) * 100) / 100;
    if (subtotal <= 0) throw new Error("The invoice has to come to more than nothing");
    const vatRate = settings?.vat_registered ? Number(settings.vat_rate ?? 0) : 0;
    const vatAmount = Math.round(subtotal * (vatRate / 100) * 100) / 100;
    const total = Math.round((subtotal + vatAmount) * 100) / 100;

    if (input.expectedTotal != null && total !== input.expectedTotal) {
      throw new Error("Invoice total changed. Check the draft before billing.");
    }

    const dates = [
      ...visits.map((v) => v.visit_date),
      ...data.lines.map((l) => l.date).filter((d): d is string => Boolean(d)),
    ].sort();
    // Dated by the UK calendar, not UTC: just after midnight in summer is today here.
    const issueDay = ukDate();
    const dueDate =
      data.dueDate ??
      addDays(issueDay, data.dueInDays ?? dueDaysFromTerms(settings?.payment_terms) ?? 14);

    const header = {
      client_id: data.clientId,
      issue_date: issueDay,
      due_date: dueDate,
      period_start: dates[0] ?? null,
      period_end: dates[dates.length - 1] ?? null,
      subtotal,
      vat_amount: vatAmount,
      total,
      notes: data.notes,
    };

    // Materials get a line of their own rather than being folded into the
    // labour one, so both lines multiply out and the materials can be named.
    // The two still sum to the visit, so subtotal, VAT and total are untouched.
    // The arithmetic lives in _shared/invoice-lines, where it is tested.
    const items = groupLines(
      visits.flatMap((v) =>
        linesForVisit(v, {
          fixedPrice: client.billing_mode === "fixed",
          hourlyRate: Number(client.hourly_rate ?? 0),
        }),
      ),
    ).map((line) => ({ user_id: userId, invoice_id: invoiceId, ...line }));

    if (data.retainerAmount > 0) {
      items.push({
        user_id: userId,
        invoice_id: invoiceId,
        visit_id: null,
        item_date: issueDay,
        description: data.retainerDescription || "Maintenance retainer",
        quantity: 1,
        unit_price: data.retainerAmount,
        amount: data.retainerAmount,
        grouped: false,
      });
    }

    // visit_id null, like the retainer line: a rebuild leaves typed lines be.
    for (const line of data.lines) {
      items.push({
        user_id: userId,
        invoice_id: invoiceId,
        visit_id: null,
        item_date: line.date ?? issueDay,
        description: line.description,
        quantity: line.quantity,
        unit_price: line.unitPrice,
        amount: round2(line.quantity * line.unitPrice),
        grouped: false,
      });
    }

    const { data: number, error } = await adminClient().rpc("save_invoice_snapshot", {
      p_owner: userId,
      p_id: invoiceId,
      p_header: header,
      p_visits: visits,
      p_lines: items,
      p_rebuild: false,
      p_extra_total: 0,
    });
    if (error) throw error;
    return json({ invoiceId, number, total });
  }),
);
