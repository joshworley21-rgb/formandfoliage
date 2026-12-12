// Where Microsoft sends the browser after the owner signs in to Outlook.
//
// Public by necessity (the browser arrives with no session), so the signed
// `state` carries the user id and proves the flow started in the app. Answers
// with a small page: on a phone this opens in the browser, not the app.

import { adminClient } from "../_shared/supabase.ts";
import { readState } from "../_shared/oauth-state.ts";
import { exchangeCode, expiresAt, whoAmI } from "../_shared/outlook.ts";

function escapeHtml(value: string): string {
  return value.replace(
    /[&<>"']/g,
    (c) => ({ "&": "&amp;", "<": "&lt;", ">": "&gt;", '"': "&quot;", "'": "&#39;" })[c] ?? c,
  );
}

function page(title: string, body: string, status = 200): Response {
  return new Response(
    `<!doctype html>
<html lang="en">
<head>
<meta charset="utf-8">
<meta name="viewport" content="width=device-width, initial-scale=1">
<meta name="robots" content="noindex">
<title>${escapeHtml(title)}</title>
<style>
  :root { color-scheme: light dark; }
  body { margin: 0; min-height: 100vh; display: grid; place-items: center; padding: 1.5rem;
         font: 16px/1.5 system-ui, -apple-system, "Segoe UI", sans-serif; background: Canvas; color: CanvasText; }
  main { max-width: 32rem; }
  h1 { font-size: 1.35rem; margin: 0 0 .75rem; }
  p { margin: 0 0 .75rem; }
  .muted { opacity: .7; font-size: .9rem; }
</style>
</head>
<body><main><h1>${escapeHtml(title)}</h1>${body}<p class="muted">You can close this tab and go back to the app.</p></main></body>
</html>`,
    { status, headers: { "Content-Type": "text/html; charset=utf-8" } },
  );
}

Deno.serve(async (request) => {
  const url = new URL(request.url);
  const code = url.searchParams.get("code");
  const state = url.searchParams.get("state");
  const refused = url.searchParams.get("error_description") ?? url.searchParams.get("error");

  if (refused) {
    return page("Outlook was not connected", `<p>Microsoft said: ${escapeHtml(refused)}</p>`, 400);
  }
  if (!code || !state) {
    return page(
      "Something is missing",
      "<p>That link is incomplete. Start again from Secretary → Inbox.</p>",
      400,
    );
  }

  const verified = await readState(state, Deno.env.get("OUTLOOK_CLIENT_SECRET") ?? "");
  if (!verified.ok) {
    console.error("Rejected an Outlook callback:", verified.reason);
    return page("That link can't be used", `<p>${escapeHtml(verified.reason)}.</p>`, 400);
  }

  try {
    const tokens = await exchangeCode(code);
    const me = await whoAmI(tokens.access_token);
    const admin = adminClient();
    const { error } = await admin.from("mail_connections").upsert(
      {
        user_id: verified.userId,
        provider: "outlook",
        email: me.email,
        display_name: me.name,
        access_token: tokens.access_token,
        refresh_token: tokens.refresh_token,
        expires_at: expiresAt(tokens),
        last_sync_error: null,
      },
      { onConflict: "user_id" },
    );
    if (error) throw error;
    return page(
      "Outlook is connected",
      `<p>Secretary can now read and sort <strong>${escapeHtml(me.email ?? "your mailbox")}</strong>.</p>` +
        "<p>Open Secretary → Inbox and pull down to fetch your email.</p>",
    );
  } catch (error) {
    console.error("Outlook connection failed:", error);
    const message = error instanceof Error ? error.message : String(error);
    return page(
      "Outlook could not be connected",
      `<p>${escapeHtml(message)}</p><p>Try again from Secretary → Inbox.</p>`,
      500,
    );
  }
});
