import { adminClient, requireUser } from "../_shared/supabase.ts";
import { json, serveJson } from "../_shared/http.ts";

Deno.serve(
  serveJson(async (request) => {
    const { userId, supabase } = await requireUser(request);
    const body = await request.json();
    if (
      body.action !== "record" ||
      !Number.isSafeInteger(body.pence) ||
      body.pence <= 0 ||
      !Number.isSafeInteger(body.expectedPence) ||
      !body.requestId ||
      !body.invoiceId
    ) {
      throw new Error("Check the payment details");
    }
    const { data, error } = await adminClient().rpc("apply_receipt", {
      p_user: userId,
      p_invoice: body.invoiceId,
      p_request: body.requestId,
      p_amount: body.pence / 100,
      p_expected: body.expectedPence / 100,
    });
    if (error) throw error;
    return json({ remaining: data });
  }),
);
