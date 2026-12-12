// IMAP for Secretary's mailbox: works with any host (Hostinger by default),
// exactly as the Outlook app on the owner's phone and computer does.
//
// The mailbox password is encrypted with AES-GCM before it is stored. The key
// comes from MAIL_ENCRYPTION_KEY if set, otherwise from the project's
// service-role key, which only the Edge Functions hold. A database dump alone
// therefore never reveals the password. If that key changes, the owner simply
// connects again.

import { ImapFlow } from "npm:imapflow@1.0.171";
import { simpleParser } from "npm:mailparser@3.7.1";

export const DEFAULT_HOST = "imap.hostinger.com";
export const DEFAULT_PORT = 993;

const ENCODER = new TextEncoder();

async function key(): Promise<CryptoKey> {
  const material =
    Deno.env.get("MAIL_ENCRYPTION_KEY") ||
    `${Deno.env.get("SUPABASE_SERVICE_ROLE_KEY") ?? ""}:mailbox`;
  if (material.length < 16)
    throw new Error("No encryption key is available for the mailbox password");
  const digest = await crypto.subtle.digest("SHA-256", ENCODER.encode(material));
  return crypto.subtle.importKey("raw", digest, "AES-GCM", false, ["encrypt", "decrypt"]);
}

function toB64(bytes: Uint8Array): string {
  let text = "";
  for (const byte of bytes) text += String.fromCharCode(byte);
  return btoa(text);
}

function fromB64(value: string): Uint8Array<ArrayBuffer> {
  return Uint8Array.from(atob(value), (c) => c.charCodeAt(0));
}

export async function encryptSecret(plain: string): Promise<string> {
  const iv = crypto.getRandomValues(new Uint8Array(12));
  const sealed = new Uint8Array(
    await crypto.subtle.encrypt({ name: "AES-GCM", iv }, await key(), ENCODER.encode(plain)),
  );
  return `v1.${toB64(iv)}.${toB64(sealed)}`;
}

export async function decryptSecret(stored: string): Promise<string> {
  const [version, iv, sealed] = stored.split(".");
  if (version !== "v1" || !iv || !sealed)
    throw new Error("The saved mailbox password can't be read — connect again");
  try {
    const plain = await crypto.subtle.decrypt(
      { name: "AES-GCM", iv: fromB64(iv) },
      await key(),
      fromB64(sealed),
    );
    return new TextDecoder().decode(plain);
  } catch {
    throw new Error("The saved mailbox password can't be read — connect again");
  }
}

export type ImapSettings = { host: string; port: number; user: string; password: string };

/** Open, run, and always log out, so no connection is left hanging. */
export async function withImap<T>(
  settings: ImapSettings,
  work: (client: ImapFlow) => Promise<T>,
): Promise<T> {
  const client = new ImapFlow({
    host: settings.host,
    port: settings.port,
    secure: settings.port === 993,
    auth: { user: settings.user, pass: settings.password },
    logger: false,
    emitLogs: false,
    socketTimeout: 60_000,
    connectionTimeout: 20_000,
  } as ConstructorParameters<typeof ImapFlow>[0]);
  try {
    await client.connect();
  } catch (error) {
    const raw = error instanceof Error ? error.message : String(error);
    const authFailed =
      /auth|login|credential|password/i.test(raw) ||
      (error as { authenticationFailed?: boolean })?.authenticationFailed;
    throw new Error(
      authFailed
        ? "The email address or password wasn't accepted by the mail server."
        : `Couldn't reach the mail server (${settings.host}:${settings.port}): ${raw}`,
    );
  }
  try {
    return await work(client);
  } finally {
    try {
      await client.logout();
    } catch {
      client.close();
    }
  }
}

export type Folders = {
  inbox: string;
  drafts: string | null;
  junk: string | null;
  delimiter: string;
  paths: Set<string>;
};

export async function listFolders(client: ImapFlow): Promise<Folders> {
  const list = await client.list();
  let drafts: string | null = null;
  let junk: string | null = null;
  let delimiter = ".";
  const paths = new Set<string>();
  for (const box of list) {
    paths.add(box.path);
    if (box.path.toUpperCase() === "INBOX" && box.delimiter) delimiter = box.delimiter;
    if (box.specialUse === "\\Drafts") drafts = box.path;
    if (box.specialUse === "\\Junk") junk = box.path;
  }
  const byName = (names: string[]) =>
    [...paths].find((path) => names.includes(path.split(delimiter).pop()?.toLowerCase() ?? "")) ??
    null;
  drafts = drafts ?? byName(["drafts", "draft"]);
  junk = junk ?? byName(["junk", "spam", "junk e-mail", "junk email"]);
  return { inbox: "INBOX", drafts, junk, delimiter, paths };
}

/** A folder under the Inbox, made if it isn't there yet. */
export async function ensureFolder(
  client: ImapFlow,
  folders: Folders,
  name: string,
): Promise<string> {
  const path = `INBOX${folders.delimiter}${name}`;
  if (folders.paths.has(path)) return path;
  const existing = [...folders.paths].find((p) => p.toLowerCase() === path.toLowerCase());
  if (existing) return existing;
  const created = await client.mailboxCreate(path);
  const finalPath = (created as { path?: string })?.path ?? path;
  folders.paths.add(finalPath);
  try {
    await client.mailboxSubscribe(finalPath);
  } catch {
    // Not every server needs it; Outlook shows unsubscribed folders anyway.
  }
  return finalPath;
}

export type FetchedMessage = {
  uid: number;
  messageId: string;
  receivedAt: string;
  fromName: string | null;
  fromEmail: string | null;
  subject: string;
  text: string;
  seen: boolean;
  references: string;
};

const MAX_SOURCE = 400_000;

function htmlToText(html: string): string {
  return html
    .replace(/<style[\s\S]*?<\/style>/gi, "")
    .replace(/<script[\s\S]*?<\/script>/gi, "")
    .replace(/<br\s*\/?>/gi, "\n")
    .replace(/<\/(p|div|tr|li|h\d)>/gi, "\n")
    .replace(/<[^>]+>/g, " ")
    .replace(/&nbsp;/g, " ")
    .replace(/&amp;/g, "&")
    .replace(/&lt;/g, "<")
    .replace(/&gt;/g, ">")
    .replace(/&#39;|&apos;/g, "'")
    .replace(/&quot;/g, '"')
    .replace(/[ \t]+/g, " ")
    .replace(/\n\s*\n\s*\n+/g, "\n\n")
    .trim();
}

/**
 * The newest Inbox messages received since [since], skipping UIDs already
 * known. Bodies are parsed to plain text; attachments are ignored.
 */
export async function fetchInbox(
  client: ImapFlow,
  since: Date,
  knownUids: Set<number>,
  limit = 30,
): Promise<FetchedMessage[]> {
  const lock = await client.getMailboxLock("INBOX");
  try {
    // The newest messages by position, not SEARCH SINCE: some servers answer
    // date searches oddly, and the newest are what matter.
    const exists =
      (client.mailbox && typeof client.mailbox === "object" ? client.mailbox.exists : 0) ?? 0;
    if (!exists) return [];
    const first = Math.max(1, exists - limit * 2 + 1);
    const candidates: { uid: number; at: number }[] = [];
    for await (const head of client.fetch(`${first}:*`, { uid: true, internalDate: true })) {
      const at = head.internalDate ? new Date(head.internalDate).getTime() : Date.now();
      if (at >= since.getTime() && !knownUids.has(head.uid)) candidates.push({ uid: head.uid, at });
    }
    const uids = candidates
      .sort((a, b) => b.at - a.at)
      .slice(0, limit)
      .map((c) => c.uid);
    if (uids.length === 0) return [];
    const messages: FetchedMessage[] = [];
    for await (const message of client.fetch(
      uids,
      { uid: true, envelope: true, flags: true, internalDate: true, source: true },
      {
        uid: true,
      },
    )) {
      try {
        const raw = message.source ? message.source.subarray(0, MAX_SOURCE) : new Uint8Array();
        const parsed = await simpleParser(raw as unknown as Buffer);
        const from = parsed.from?.value?.[0] ?? message.envelope?.from?.[0];
        const text =
          parsed.text?.trim() || (typeof parsed.html === "string" ? htmlToText(parsed.html) : "");
        const references = Array.isArray(parsed.references)
          ? parsed.references.join(" ")
          : (parsed.references ?? "");
        messages.push({
          uid: message.uid,
          messageId:
            parsed.messageId ??
            message.envelope?.messageId ??
            `uid-${message.uid}-${message.internalDate}`,
          receivedAt: new Date(parsed.date ?? message.internalDate ?? Date.now()).toISOString(),
          fromName: (from as { name?: string })?.name || null,
          fromEmail: ((from as { address?: string })?.address ?? "").toLowerCase() || null,
          subject: parsed.subject ?? message.envelope?.subject ?? "",
          text: text.replace(/\r/g, "").slice(0, 20_000),
          seen: message.flags?.has("\\Seen") ?? false,
          references,
        });
      } catch (error) {
        console.error("Couldn't read one message:", error);
      }
    }
    return messages;
  } finally {
    lock.release();
  }
}

/** Move one message; returns its UID in the new folder when the server says. */
export async function moveMessage(
  client: ImapFlow,
  from: string,
  uid: number,
  to: string,
): Promise<number | null> {
  const lock = await client.getMailboxLock(from);
  try {
    const result = await client.messageMove(String(uid), to, { uid: true });
    const map = result ? (result as { uidMap?: Map<number, number> }).uidMap : undefined;
    return map?.get(uid) ?? null;
  } finally {
    lock.release();
  }
}

/** Find a message by Message-ID when its UID is unknown or stale. */
export async function findUid(
  client: ImapFlow,
  folder: string,
  messageId: string,
): Promise<number | null> {
  const lock = await client.getMailboxLock(folder);
  try {
    const found = await client.search({ header: { "message-id": messageId } }, { uid: true });
    return Array.isArray(found) && found.length ? found[found.length - 1] : null;
  } finally {
    lock.release();
  }
}

function encodeHeader(value: string): string {
  // Plain ASCII passes as is; anything else as an RFC 2047 encoded word.
  return /^[\x20-\x7e]*$/.test(value) ? value : `=?UTF-8?B?${toB64(ENCODER.encode(value))}?=`;
}

function wrapBase64(text: string): string {
  return toB64(ENCODER.encode(text)).replace(/.{1,76}/g, "$&\r\n");
}

/** An RFC 5322 reply, saved into the Drafts folder for the owner to send. */
export function buildReply(options: {
  fromEmail: string;
  fromName: string | null;
  to: string;
  subject: string;
  body: string;
  inReplyTo: string | null;
  references: string;
}): string {
  const id = `<${crypto.randomUUID()}@${options.fromEmail.split("@")[1] ?? "secretary.local"}>`;
  const headers = [
    `From: ${options.fromName ? `${encodeHeader(options.fromName)} ` : ""}<${options.fromEmail}>`,
    `To: <${options.to}>`,
    `Subject: ${encodeHeader(options.subject)}`,
    `Date: ${new Date().toUTCString()}`,
    `Message-ID: ${id}`,
    ...(options.inReplyTo ? [`In-Reply-To: ${options.inReplyTo}`] : []),
    ...(options.references || options.inReplyTo
      ? [`References: ${[options.references, options.inReplyTo].filter(Boolean).join(" ").trim()}`]
      : []),
    "MIME-Version: 1.0",
    "Content-Type: text/plain; charset=utf-8",
    "Content-Transfer-Encoding: base64",
  ];
  return `${headers.join("\r\n")}\r\n\r\n${wrapBase64(options.body)}`;
}

export async function appendDraft(client: ImapFlow, drafts: string, raw: string): Promise<void> {
  await client.append(drafts, raw, ["\\Draft", "\\Seen"]);
}
