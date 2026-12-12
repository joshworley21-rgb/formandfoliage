// Microsoft Graph for Secretary's Outlook inbox.
//
// One Microsoft app registration serves work/school (Microsoft 365) and
// personal (outlook.com, hotmail) mailboxes alike, through the "common"
// tenant. The owner signs in once; the refresh token keeps the connection
// alive and is stored only in mail_connections, readable by service_role.
//
// Scopes are the least that does the job: read and move mail, create drafts
// (Mail.ReadWrite), know whose mailbox it is (User.Read), and stay signed in
// (offline_access). Nothing here can send an email: drafts land in Outlook's
// Drafts folder and the owner sends them.

import type { SupabaseClient } from "./supabase.ts";

const AUTH = "https://login.microsoftonline.com/common/oauth2/v2.0";
const GRAPH = "https://graph.microsoft.com/v1.0";
export const SCOPES = "offline_access User.Read Mail.ReadWrite";

function requireEnv(name: string): string {
  const value = Deno.env.get(name);
  if (!value) throw new Error(`Missing environment variable: ${name}`);
  return value;
}

export function outlookConfigured(): boolean {
  return Boolean(Deno.env.get("OUTLOOK_CLIENT_ID") && Deno.env.get("OUTLOOK_CLIENT_SECRET"));
}

/** Must match the redirect URI on the Microsoft app registration exactly. */
export function redirectUri(): string {
  return `${requireEnv("SUPABASE_URL")}/functions/v1/outlook-callback`;
}

export function authorizeUrl(state: string): string {
  const query = new URLSearchParams({
    client_id: requireEnv("OUTLOOK_CLIENT_ID"),
    response_type: "code",
    redirect_uri: redirectUri(),
    response_mode: "query",
    scope: SCOPES,
    state,
    prompt: "select_account",
  });
  return `${AUTH}/authorize?${query.toString()}`;
}

export type Tokens = { access_token: string; refresh_token: string; expires_in: number };

async function tokenRequest(params: Record<string, string>): Promise<Tokens> {
  const response = await fetch(`${AUTH}/token`, {
    method: "POST",
    headers: { "Content-Type": "application/x-www-form-urlencoded" },
    body: new URLSearchParams({
      client_id: requireEnv("OUTLOOK_CLIENT_ID"),
      client_secret: requireEnv("OUTLOOK_CLIENT_SECRET"),
      redirect_uri: redirectUri(),
      scope: SCOPES,
      ...params,
    }),
  });
  const body = (await response.json().catch(() => ({}))) as Record<string, unknown>;
  if (!response.ok || typeof body.access_token !== "string") {
    const reason =
      (body.error_description as string) ?? (body.error as string) ?? `HTTP ${response.status}`;
    throw new Error(`Microsoft sign-in failed: ${String(reason).split("\r\n")[0]}`);
  }
  return body as unknown as Tokens;
}

export function exchangeCode(code: string): Promise<Tokens> {
  return tokenRequest({ grant_type: "authorization_code", code });
}

export function expiresAt(tokens: Tokens): string {
  return new Date(Date.now() + (tokens.expires_in - 60) * 1000).toISOString();
}

export type MailConnection = {
  id: string;
  user_id: string;
  email: string | null;
  display_name: string | null;
  access_token: string;
  refresh_token: string;
  expires_at: string;
  folder_ids: Record<string, string>;
  auto_sort: boolean;
  last_synced_at: string | null;
  last_sync_error: string | null;
};

/** A working access token, refreshed (and saved) when it is about to lapse. */
export async function freshToken(
  connection: MailConnection,
  admin: SupabaseClient,
): Promise<string> {
  if (Date.parse(connection.expires_at) - Date.now() > 120_000) return connection.access_token;
  const tokens = await tokenRequest({
    grant_type: "refresh_token",
    refresh_token: connection.refresh_token,
  });
  const update = {
    access_token: tokens.access_token,
    // Microsoft rotates refresh tokens; keep the newest.
    refresh_token: tokens.refresh_token || connection.refresh_token,
    expires_at: expiresAt(tokens),
  };
  await admin.from("mail_connections").update(update).eq("id", connection.id);
  Object.assign(connection, update);
  return tokens.access_token;
}

export async function graph<T = Record<string, unknown>>(
  token: string,
  path: string,
  init: { method?: string; body?: unknown; headers?: Record<string, string> } = {},
): Promise<T> {
  const response = await fetch(path.startsWith("http") ? path : `${GRAPH}${path}`, {
    method: init.method ?? "GET",
    headers: {
      Authorization: `Bearer ${token}`,
      "Content-Type": "application/json",
      ...(init.headers ?? {}),
    },
    body: init.body === undefined ? undefined : JSON.stringify(init.body),
  });
  if (response.status === 204) return {} as T;
  const text = await response.text();
  if (!response.ok) {
    let reason = text.slice(0, 300);
    try {
      reason = (JSON.parse(text) as { error?: { message?: string } }).error?.message ?? reason;
    } catch {
      // keep the raw text
    }
    throw new Error(`Outlook said: ${reason}`);
  }
  return (text ? JSON.parse(text) : {}) as T;
}

export async function whoAmI(
  token: string,
): Promise<{ email: string | null; name: string | null }> {
  const me = await graph<{ mail?: string; userPrincipalName?: string; displayName?: string }>(
    token,
    "/me?$select=mail,userPrincipalName,displayName",
  );
  return { email: me.mail ?? me.userPrincipalName ?? null, name: me.displayName ?? null };
}

export type GraphMessage = {
  id: string;
  conversationId?: string;
  receivedDateTime: string;
  subject?: string;
  bodyPreview?: string;
  body?: { contentType?: string; content?: string };
  from?: { emailAddress?: { name?: string; address?: string } };
  isRead?: boolean;
  webLink?: string;
};

const MESSAGE_FIELDS =
  "id,conversationId,receivedDateTime,subject,bodyPreview,body,from,isRead,webLink";

/** Newest first from the Inbox, as plain text, back to [sinceIso]. */
export async function listInbox(
  token: string,
  sinceIso: string,
  top = 40,
): Promise<GraphMessage[]> {
  const query = new URLSearchParams({
    $top: String(top),
    $orderby: "receivedDateTime desc",
    $select: MESSAGE_FIELDS,
    $filter: `receivedDateTime ge ${sinceIso}`,
  });
  const page = await graph<{ value?: GraphMessage[] }>(
    token,
    `/me/mailFolders/inbox/messages?${query}`,
    {
      headers: { Prefer: 'outlook.body-content-type="text"' },
    },
  );
  return page.value ?? [];
}

// ---------------------------------------------------------------------------
// Folders
// ---------------------------------------------------------------------------

/** Secretary's sorting, and the Outlook folder each one goes to (under Inbox). */
export const MAIL_CATEGORIES: Record<
  string,
  { folder: string | null; label: string; hint: string }
> = {
  enquiry: {
    folder: "Enquiries",
    label: "Enquiries",
    hint: "a new customer asking about work, prices or availability",
  },
  customer: {
    folder: "Customers",
    label: "Customers",
    hint: "an existing client about their jobs, visits, invoices or garden",
  },
  supplier: {
    folder: "Suppliers",
    label: "Suppliers",
    hint: "suppliers, merchants, orders, deliveries, trade accounts",
  },
  invoice: {
    folder: "Invoices & receipts",
    label: "Invoices & receipts",
    hint: "bills, receipts, payment confirmations, statements",
  },
  admin: {
    folder: "Admin",
    label: "Admin",
    hint: "HMRC, insurance, bank, accountant, council, vehicle, software accounts",
  },
  newsletter: {
    folder: "Newsletters",
    label: "Newsletters",
    hint: "newsletters, offers, marketing, social media notifications",
  },
  spam: { folder: null, label: "Junk", hint: "scams, phishing, cold sales/SEO pitches" },
  other: {
    folder: null,
    label: "Inbox",
    hint: "personal or anything that fits nowhere else (stays in the Inbox)",
  },
};

/** Where a category's messages go. Junk is Outlook's own; "other" stays put. */
export async function folderFor(
  token: string,
  connection: MailConnection,
  admin: SupabaseClient,
  category: string,
): Promise<string | null> {
  if (category === "spam") return "junkemail";
  const name = MAIL_CATEGORIES[category]?.folder;
  if (!name) return null;
  const known = connection.folder_ids?.[category];
  if (known) return known;

  const escaped = name.replace(/'/g, "''");
  const found = await graph<{ value?: { id: string }[] }>(
    token,
    `/me/mailFolders/inbox/childFolders?$filter=${encodeURIComponent(`displayName eq '${escaped}'`)}&$select=id`,
  );
  let id = found.value?.[0]?.id;
  if (!id) {
    const created = await graph<{ id: string }>(token, "/me/mailFolders/inbox/childFolders", {
      method: "POST",
      body: { displayName: name },
    });
    id = created.id;
  }
  connection.folder_ids = { ...(connection.folder_ids ?? {}), [category]: id };
  await admin
    .from("mail_connections")
    .update({ folder_ids: connection.folder_ids })
    .eq("id", connection.id);
  return id;
}

/** Moving gives the message a new id in Graph; the caller keeps the new one. */
export async function moveMessage(
  token: string,
  messageId: string,
  destinationId: string,
): Promise<GraphMessage> {
  return await graph<GraphMessage>(token, `/me/messages/${encodeURIComponent(messageId)}/move`, {
    method: "POST",
    body: { destinationId },
  });
}

/** A reply in Outlook's Drafts, with the owner's text above the quoted email. */
export async function createReplyDraft(
  token: string,
  messageId: string,
  text: string,
): Promise<{ id: string; webLink?: string }> {
  return await graph<{ id: string; webLink?: string }>(
    token,
    `/me/messages/${encodeURIComponent(messageId)}/createReply`,
    {
      method: "POST",
      body: { comment: text },
    },
  );
}

export function plainText(message: GraphMessage): string {
  const raw = message.body?.content ?? message.bodyPreview ?? "";
  const text =
    message.body?.contentType === "html"
      ? raw
          .replace(/<style[\s\S]*?<\/style>/gi, "")
          .replace(/<[^>]+>/g, " ")
          .replace(/&nbsp;/g, " ")
      : raw;
  return text
    .replace(/\r/g, "")
    .replace(/\n{3,}/g, "\n\n")
    .trim()
    .slice(0, 20_000);
}
