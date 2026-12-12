// Secretary's email inbox: everything the app's Inbox screen does with the
// owner's mailbox (Hostinger, or any IMAP host), behind one signed-in endpoint.
//
//   status       connected? which address? auto-sort on?
//   connect      { email, password, host?, port?, username? } check and save
//   disconnect   forget the password and Secretary's copy of the mail
//   settings     { autoSort }
//   sync         fetch new Inbox mail, sort it, file it if auto-sort is on
//   list         Secretary's copy of recent mail, newest first
//   move         { id, category } file one email (category "other" = Inbox)
//   sort_all     file every sorted email still in the Inbox
//   draft_reply  { id, instruction? } an AI reply to edit
//   save_draft   { id, body } put the reply in the mailbox's Drafts folder
//   add_enquiry  { id } make it a CRM enquiry
//   mark_read    { id }
//
// Nothing here sends an email.

import { json, serveJson } from "../_shared/http.ts";
import { adminClient, requireUser } from "../_shared/supabase.ts";
import { clean } from "../_shared/secretary.ts";
import { DEFAULT_HOST, DEFAULT_PORT } from "../_shared/imap.ts";
import {
  addAsEnquiry,
  connectMailbox,
  draftEmailReply,
  loadConnection,
  MAIL_CATEGORIES,
  MESSAGE_FIELDS,
  moveToCategory,
  saveReplyDraft,
  sortAll,
  syncInbox,
} from "../_shared/mailbox.ts";

type Input = {
  action?: string;
  id?: string;
  category?: string;
  body?: string;
  instruction?: string;
  autoSort?: boolean;
  limit?: number;
  email?: string;
  password?: string;
  host?: string;
  port?: number;
  username?: string;
};

function needKey(): string {
  const apiKey = Deno.env.get("OPENAI_API_KEY");
  if (!apiKey) throw new Error("OPENAI_API_KEY is not set for this project");
  return apiKey;
}

Deno.serve(
  serveJson(async (request) => {
    const caller = await requireUser(request);
    const input = (await request.json().catch(() => ({}))) as Input;
    const action = clean(input.action, 20) || "status";
    const admin = adminClient();
    const id = clean(input.id, 64);

    switch (action) {
      case "status": {
        const connection = await loadConnection(caller.userId);
        return json({
          configured: true,
          connected: Boolean(connection),
          email: connection?.email ?? null,
          host: connection?.imap_host ?? DEFAULT_HOST,
          port: connection?.imap_port ?? DEFAULT_PORT,
          autoSort: connection?.auto_sort ?? false,
          lastSyncedAt: connection?.last_synced_at ?? null,
          lastSyncError: connection?.last_sync_error ?? null,
          folders: Object.entries(MAIL_CATEGORIES).map(([key, c]) => ({ key, label: c.label })),
        });
      }

      case "connect": {
        const result = await connectMailbox(caller.userId, {
          email: input.email ?? "",
          password: input.password ?? "",
          host: input.host,
          port: input.port,
          username: input.username,
        });
        return json({ ok: true, ...result });
      }

      case "disconnect": {
        await admin.from("mail_messages").delete().eq("user_id", caller.userId);
        await admin.from("mail_connections").delete().eq("user_id", caller.userId);
        return json({ ok: true });
      }

      case "settings": {
        await admin
          .from("mail_connections")
          .update({ auto_sort: input.autoSort === true })
          .eq("user_id", caller.userId);
        return json({ ok: true, autoSort: input.autoSort === true });
      }

      case "sync":
        return json(await syncInbox(caller.supabase, caller.userId, needKey()));

      case "list": {
        const limit = Math.min(Math.max(Number(input.limit) || 80, 1), 200);
        const { data, error } = await admin
          .from("mail_messages")
          .select(MESSAGE_FIELDS)
          .eq("user_id", caller.userId)
          .order("received_at", { ascending: false })
          .limit(limit);
        if (error) throw error;
        return json({ messages: data ?? [] });
      }

      case "move":
        return json(await moveToCategory(caller.userId, id, clean(input.category, 20)));

      case "sort_all":
        return json(await sortAll(caller.userId));

      case "draft_reply":
        return json(
          await draftEmailReply(
            caller.userId,
            caller.supabase,
            needKey(),
            id,
            clean(input.instruction, 300),
          ),
        );

      case "save_draft":
        return json(await saveReplyDraft(caller.userId, id, clean(input.body, 8_000)));

      case "add_enquiry":
        return json(await addAsEnquiry(caller.userId, caller.supabase, id));

      case "mark_read": {
        await admin
          .from("mail_messages")
          .update({ is_read: true })
          .eq("user_id", caller.userId)
          .eq("id", id);
        return json({ ok: true });
      }
    }
    throw new Error(`Unknown action: ${action}`);
  }),
);
