package uk.co.jwgardenservices.crm.ui.voice

import uk.co.jwgardenservices.crm.ui.common.friendly
import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.DriveFileMove
import androidx.compose.material.icons.outlined.Inbox
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.launch
import uk.co.jwgardenservices.crm.data.model.Enquiry
import uk.co.jwgardenservices.crm.domain.parseTimestamp
import uk.co.jwgardenservices.crm.ui.CrmViewModel
import uk.co.jwgardenservices.crm.ui.common.JwCard
import uk.co.jwgardenservices.crm.ui.common.SegmentedPillTabs
import uk.co.jwgardenservices.crm.ui.common.StatusChip
import uk.co.jwgardenservices.crm.voice.EnquiryDraft
import uk.co.jwgardenservices.crm.voice.EnquiryReplyClient
import uk.co.jwgardenservices.crm.voice.InboxDrafts
import uk.co.jwgardenservices.crm.voice.InboxPeople
import uk.co.jwgardenservices.crm.voice.MAIL_FOLDER_LABELS
import uk.co.jwgardenservices.crm.voice.MailMessage
import uk.co.jwgardenservices.crm.voice.Mailbox
import uk.co.jwgardenservices.crm.voice.ReplyTone
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

private val CATEGORY_LABELS = mapOf(
    "lawn" to "Lawn",
    "hedge" to "Hedges",
    "garden_tidy" to "Garden tidy",
    "clearance" to "Clearance",
    "planting" to "Planting",
    "design" to "Design",
    "tree" to "Trees",
    "regular_maintenance" to "Regular upkeep",
    "other" to "Other",
)

/** One row in the combined inbox: a website enquiry or an email. */
private sealed interface InboxItem {
    val key: String
    val at: Instant
    val sender: String
    val title: String
    val snippet: String
    val unread: Boolean
    val waiting: Boolean
    /** One key per person, so their messages group into one conversation. */
    val person: String
    /** Someone to talk to, rather than paperwork or automatic mail. */
    val conversation: Boolean
    val clientId: String?

    data class Web(val enquiry: Enquiry, val draft: EnquiryDraft?) : InboxItem {
        override val person = InboxPeople.personKey(enquiry.clientId, enquiry.email, enquiry.phone, "web-${enquiry.id}")
        override val conversation = draft?.spam != true
        override val clientId = enquiry.clientId
        override val key = "web-${enquiry.id}"
        override val at: Instant = parseTimestamp(enquiry.createdAt) ?: Instant.EPOCH
        override val sender = enquiry.name
        override val title = draft?.summary?.takeIf { it.isNotBlank() } ?: "Website enquiry"
        override val snippet = enquiry.message.orEmpty()
        override val unread = enquiry.status == "new"
        override val waiting = enquiry.status == "new"
    }

    data class Mail(val message: MailMessage, val enquiry: Enquiry? = null) : InboxItem {
        override val clientId = message.clientId ?: enquiry?.clientId
        override val person = InboxPeople.personKey(
            clientId,
            message.fromEmail ?: enquiry?.email,
            enquiry?.phone,
            "mail-${message.id}",
        )
        override val conversation = InboxPeople.isConversation(clientId, message.fromEmail, message.category)
        override val key = "mail-${message.id}"
        override val at: Instant = parseTimestamp(message.receivedAt) ?: Instant.EPOCH
        override val sender = message.sender
        override val title = message.subject?.takeIf { it.isNotBlank() } ?: "(no subject)"
        override val snippet = message.summary?.takeIf { it.isNotBlank() } ?: message.preview.orEmpty()
        override val unread = !message.isRead
        override val waiting = message.waitingOnReply
    }
}

/** The three ways in: what's waiting on you, the people you talk to, and everything else. */
private enum class InboxView(val label: String) {
    Reply("Needs reply"),
    People("People"),
    Other("Other"),
}

/** Folders inside Other. */
private enum class OtherFolder(val label: String) {
    All("All"),
    Suppliers("Suppliers"),
    Invoices("Invoices"),
    Admin("Admin"),
    Newsletters("Newsletters"),
    Junk("Junk"),
}

private fun InboxItem.junk(): Boolean =
    (this is InboxItem.Mail && message.category == "spam") || (this is InboxItem.Web && draft?.spam == true)

private fun InboxItem.inFolder(folder: OtherFolder): Boolean = when (folder) {
    OtherFolder.All -> !junk()
    OtherFolder.Suppliers -> this is InboxItem.Mail && message.category == "supplier"
    OtherFolder.Invoices -> this is InboxItem.Mail && message.category == "invoice"
    OtherFolder.Admin -> this is InboxItem.Mail && message.category == "admin"
    OtherFolder.Newsletters -> this is InboxItem.Mail && message.category == "newsletter"
    OtherFolder.Junk -> junk()
}

/** One person's messages, newest first, for the People list. */
private data class Conversation(
    val key: String,
    val name: String,
    val items: List<InboxItem>,
    val isClient: Boolean,
) {
    val latest: InboxItem get() = items.first()
    val unread: Int get() = items.count { it.unread }
    val waiting: Boolean get() = items.any { it.waiting }
}

/**
 * Secretary's inbox: website enquiries and business email together, in three
 * views. Needs reply is the to-do list. People puts each person's website
 * enquiry and emails in one conversation, so the history is there when you
 * reply. Other holds suppliers, receipts, newsletters and automatic mail, out
 * of the way. Tap a message to read it in full; the reply is written under it.
 */
@Composable
fun SecretaryInbox(
    viewModel: CrmViewModel,
    modifier: Modifier = Modifier,
    /** Open this message straight away ("mail-<id>", "web-<id>"), e.g. from a card in Ivy's thread. */
    openFirst: String? = null,
    /** And start the reply under it. */
    replyOnOpen: Boolean = false,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val state by viewModel.state.collectAsStateWithLifecycle()
    val drafts by InboxDrafts.drafts.collectAsStateWithLifecycle()
    val mail by Mailbox.messages.collectAsStateWithLifecycle()
    val status by Mailbox.status.collectAsStateWithLifecycle()
    val syncing by Mailbox.syncing.collectAsStateWithLifecycle()
    var openKey by rememberSaveable(openFirst) { mutableStateOf(openFirst) }
    var autoReplyKey by rememberSaveable(openFirst) { mutableStateOf(if (replyOnOpen) openFirst else null) }
    var openPerson by rememberSaveable { mutableStateOf<String?>(null) }
    var sortingWeb by remember { mutableStateOf(false) }
    var sortingMail by remember { mutableStateOf(false) }

    LaunchedEffect(Unit) {
        Mailbox.refreshStatus()
        if (Mailbox.status.value?.connected == true) {
            Mailbox.loadMessages()
            Mailbox.sync()
        }
    }

    val items = remember(state.enquiries, drafts, mail) {
        val enquiries = state.enquiries.associateBy { it.id }
        val web = state.enquiries
            .filter { it.status == "new" || it.status == "contacted" }
            .map { InboxItem.Web(it, drafts[it.id]) }
        (web + mail.map { InboxItem.Mail(it, it.enquiryId?.let(enquiries::get)) }).sortedByDescending { it.at }
    }
    val clientNames = remember(state.clients) { state.clients.associate { it.id to it.name } }
    val conversations = remember(items, clientNames) {
        items.filter { it.conversation }
            .groupBy { it.person }
            .map { (key, list) ->
                val clientId = list.firstNotNullOfOrNull { it.clientId }
                Conversation(
                    key = key,
                    name = clientId?.let(clientNames::get) ?: list.first().sender,
                    items = list,
                    isClient = clientId != null,
                )
            }
            .sortedByDescending { it.latest.at }
    }
    val waiting = items.filter { it.waiting && !it.junk() }
    val others = items.filter { !it.conversation }
    var view by rememberSaveable { mutableStateOf(if (waiting.isNotEmpty()) InboxView.Reply else InboxView.People) }
    var folder by rememberSaveable { mutableStateOf(OtherFolder.All) }
    val unsortedWeb = state.enquiries.filter { it.status == "new" && drafts[it.id] == null }
    val unsortedMail = mail.count { it.unsorted }

    fun open(item: InboxItem) {
        openKey = item.key
        if (item is InboxItem.Mail) scope.launch { Mailbox.markRead(item.message.id) }
    }

    val opened = openKey?.let { key -> items.firstOrNull { it.key == key } }
    if (opened != null) {
        BackHandler { openKey = null }
        MessageReader(
            item = opened,
            viewModel = viewModel,
            onBack = {
                openKey = null
                autoReplyKey = null
            },
            modifier = modifier,
            autoReply = autoReplyKey == opened.key,
        )
        return
    }

    val person = openPerson?.let { key -> conversations.firstOrNull { it.key == key } }
    if (person != null) {
        BackHandler { openPerson = null }
        PersonThread(conversation = person, onBack = { openPerson = null }, onOpen = ::open, modifier = modifier)
        return
    }

    Column(modifier = modifier) {
        MailboxBar(
            connected = status?.connected == true,
            email = status?.email,
            autoSort = status?.autoSort == true,
            syncing = syncing,
            error = status?.lastSyncError,
            onSync = {
                scope.launch {
                    Mailbox.sync()
                        .onSuccess { toast(context, it) }
                        .onFailure { toast(context, it.friendly("Couldn't fetch email")) }
                }
            },
            onAutoSort = { on -> scope.launch { Mailbox.setAutoSort(on) } },
            onDisconnect = { scope.launch { Mailbox.disconnect() } },
        )

        SegmentedPillTabs(
            options = InboxView.entries,
            selected = view,
            onSelect = { view = it },
            label = { option ->
                when (option) {
                    InboxView.Reply -> if (waiting.isEmpty()) option.label else "${option.label} · ${waiting.size}"
                    InboxView.People -> "${option.label} · ${conversations.size}"
                    InboxView.Other -> option.label
                }
            },
            modifier = Modifier.padding(vertical = 8.dp),
        )

        if (view == InboxView.Other) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState())
                    .padding(bottom = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                OtherFolder.entries.forEach { option ->
                    FilterChip(selected = folder == option, onClick = { folder = option }, label = { Text(option.label) })
                }
            }
        }

        if (unsortedWeb.isNotEmpty() || unsortedMail > 0) {
            Row(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier
                    .horizontalScroll(rememberScrollState())
                    .padding(bottom = 8.dp),
            ) {
                if (unsortedWeb.isNotEmpty()) {
                    OutlinedButton(
                        enabled = !sortingWeb,
                        onClick = {
                            sortingWeb = true
                            scope.launch {
                                for (enquiry in unsortedWeb) {
                                    val result = EnquiryReplyClient.draft(enquiry.id)
                                    result.onSuccess { InboxDrafts.put(it) }
                                    if (result.isFailure) {
                                        toast(context, result.exceptionOrNull().friendly("Couldn't sort"))
                                        break
                                    }
                                }
                                sortingWeb = false
                            }
                        },
                    ) {
                        if (sortingWeb) Spinner() else Icon(Icons.Outlined.AutoAwesome, null, Modifier.size(16.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Sort ${unsortedWeb.size} website")
                    }
                }
                if (unsortedMail > 0) {
                    Button(
                        enabled = !sortingMail,
                        onClick = {
                            sortingMail = true
                            scope.launch {
                                Mailbox.sortAll()
                                    .onSuccess { toast(context, it) }
                                    .onFailure { toast(context, it.friendly("Couldn't sort")) }
                                sortingMail = false
                            }
                        },
                    ) {
                        if (sortingMail) Spinner() else Icon(Icons.Outlined.DriveFileMove, null, Modifier.size(16.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("File $unsortedMail into folders")
                    }
                }
            }
        }

        when (view) {
            InboxView.People -> {
                val automatic = others.count { !it.junk() }
                if (automatic > 0) {
                    Text(
                        "$automatic from suppliers, receipts, newsletters and automatic senders are under Other.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(bottom = 8.dp),
                    )
                }
                if (conversations.isEmpty()) {
                    EmptyInbox("No conversations yet", "Messages from clients and new enquiries land here.")
                } else {
                    LazyColumn(modifier = Modifier.weight(1f), contentPadding = PaddingValues(bottom = 24.dp)) {
                        items(conversations, key = { it.key }) { c ->
                            ConversationRow(conversation = c, onClick = {
                                if (c.items.size == 1) open(c.latest) else openPerson = c.key
                            })
                            HorizontalDivider()
                        }
                    }
                }
            }
            InboxView.Reply, InboxView.Other -> {
                val shown = if (view == InboxView.Reply) waiting else others.filter { it.inFolder(folder) }
                if (shown.isEmpty()) {
                    if (view == InboxView.Reply) {
                        EmptyInbox("All replied to", "Nothing is waiting on you.")
                    } else {
                        EmptyInbox("Nothing here", "Suppliers, receipts, newsletters and automatic email land here.")
                    }
                } else {
                    LazyColumn(modifier = Modifier.weight(1f), contentPadding = PaddingValues(bottom = 24.dp)) {
                        items(shown, key = { it.key }) { item ->
                            InboxRow(item = item, onClick = { open(item) })
                            HorizontalDivider()
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun EmptyInbox(title: String, body: String) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = 40.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Icon(
            Icons.Outlined.Inbox,
            null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.size(36.dp),
        )
        Spacer(Modifier.height(8.dp))
        Text(title, style = MaterialTheme.typography.titleMedium)
        Text(body, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

/** A person in the People list: name, their latest message, and how many. */
@Composable
private fun ConversationRow(conversation: Conversation, onClick: () -> Unit) {
    val latest = conversation.latest
    val scheme = MaterialTheme.colorScheme
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(vertical = 12.dp),
        verticalAlignment = Alignment.Top,
    ) {
        Box(
            modifier = Modifier
                .padding(top = 6.dp, end = 10.dp)
                .size(8.dp)
                .clip(CircleShape)
                .background(if (conversation.unread > 0) scheme.primary else Color.Transparent),
        )
        Column(modifier = Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    conversation.name,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = if (conversation.unread > 0) FontWeight.Bold else FontWeight.Medium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                Text(shortTime(latest.at), style = MaterialTheme.typography.labelSmall, color = scheme.onSurfaceVariant)
            }
            Text(
                latest.snippet.ifBlank { latest.title },
                style = MaterialTheme.typography.bodySmall,
                color = scheme.onSurfaceVariant,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            Spacer(Modifier.height(4.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                if (conversation.isClient) StatusChip("Client", scheme.onSecondaryContainer, scheme.secondaryContainer)
                else if (conversation.items.any { it is InboxItem.Web }) StatusChip("Enquiry", scheme.onSecondaryContainer, scheme.secondaryContainer)
                if (conversation.waiting) StatusChip("Needs reply", scheme.onPrimaryContainer, scheme.primaryContainer)
                if (conversation.items.size > 1) {
                    StatusChip("${conversation.items.size} messages", scheme.onSurfaceVariant, scheme.surfaceVariant)
                }
            }
        }
    }
}

/** Everything from one person, website enquiry and emails together, newest first. */
@Composable
private fun PersonThread(
    conversation: Conversation,
    onBack: () -> Unit,
    onOpen: (InboxItem) -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(modifier = modifier) {
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(vertical = 4.dp)) {
            TextButton(onClick = onBack) { Text("← People") }
        }
        Text(conversation.name, style = MaterialTheme.typography.titleLarge)
        Text(
            "${conversation.items.size} messages" + if (conversation.isClient) " · client" else "",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(bottom = 8.dp),
        )
        LazyColumn(modifier = Modifier.weight(1f), contentPadding = PaddingValues(bottom = 24.dp)) {
            items(conversation.items, key = { it.key }) { item ->
                InboxRow(item = item, onClick = { onOpen(item) })
                HorizontalDivider()
            }
        }
    }
}

/**
 * Connect the business mailbox the way the Outlook app does: the address, its
 * password and the mail server (Hostinger by default). The details are checked
 * against the server before anything is saved.
 */
@Composable
private fun ConnectMailboxCard() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var open by remember { mutableStateOf(false) }
    var address by rememberSaveable { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    var showPassword by remember { mutableStateOf(false) }
    var advanced by remember { mutableStateOf(false) }
    var host by rememberSaveable { mutableStateOf("imap.hostinger.com") }
    var port by rememberSaveable { mutableStateOf("993") }
    var working by remember { mutableStateOf(false) }
    var problem by remember { mutableStateOf<String?>(null) }

    JwCard(modifier = Modifier.fillMaxWidth(), padding = PaddingValues(14.dp)) {
        Text("Connect your email", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
        Text(
            "Read your business email here, let Secretary sort it into folders (Enquiries, Customers, " +
                "Suppliers, Invoices…) and save reply drafts that you send from Outlook. Nothing is sent for you.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Spacer(Modifier.height(8.dp))
        if (!open) {
            Button(onClick = { open = true }) { Text("Connect email") }
            return@JwCard
        }
        OutlinedTextField(
            value = address,
            onValueChange = { address = it.trim() },
            label = { Text("Email address") },
            placeholder = { Text("info@yourbusiness.co.uk") },
            singleLine = true,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email),
            modifier = Modifier.fillMaxWidth(),
        )
        Spacer(Modifier.height(6.dp))
        OutlinedTextField(
            value = password,
            onValueChange = { password = it },
            label = { Text("Mailbox password") },
            singleLine = true,
            visualTransformation = if (showPassword) VisualTransformation.None else PasswordVisualTransformation(),
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
            trailingIcon = {
                TextButton(onClick = { showPassword = !showPassword }) { Text(if (showPassword) "Hide" else "Show") }
            },
            modifier = Modifier.fillMaxWidth(),
        )
        Text(
            "The same password your Outlook app uses for this mailbox. Forgotten it? Set a new one in " +
                "Hostinger hPanel → Emails, then update Outlook too. It's stored encrypted on your server, not on this phone.",
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        TextButton(onClick = { advanced = !advanced }) {
            Text(if (advanced) "Hide server settings" else "Server settings (Hostinger is set already)")
        }
        if (advanced) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = host,
                    onValueChange = { host = it.trim() },
                    label = { Text("IMAP server") },
                    singleLine = true,
                    modifier = Modifier.weight(1f),
                )
                OutlinedTextField(
                    value = port,
                    onValueChange = { port = it.filter(Char::isDigit).take(4) },
                    label = { Text("Port") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    modifier = Modifier.width(90.dp),
                )
            }
        }
        problem?.let {
            Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
        }
        Spacer(Modifier.height(6.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Button(
                enabled = !working && address.contains("@") && password.isNotEmpty(),
                onClick = {
                    working = true
                    problem = null
                    scope.launch {
                        Mailbox.connect(address, password, host, port.toIntOrNull() ?: 993)
                            .onSuccess {
                                password = ""
                                toast(context, "Email connected — fetching your inbox")
                                Mailbox.sync()
                            }
                            .onFailure { problem = it.friendly("Couldn't connect") }
                        working = false
                    }
                },
            ) { Text(if (working) "Checking…" else "Connect") }
            Spacer(Modifier.width(8.dp))
            if (working) Spinner()
            Spacer(Modifier.weight(1f))
            TextButton(onClick = { open = false }) { Text("Cancel") }
        }
    }
}

@Composable
private fun MailboxBar(
    connected: Boolean,
    email: String?,
    autoSort: Boolean,
    syncing: Boolean,
    error: String?,
    onSync: () -> Unit,
    onAutoSort: (Boolean) -> Unit,
    onDisconnect: () -> Unit,
) {
    var menu by remember { mutableStateOf(false) }
    if (!connected) {
        ConnectMailboxCard()
        return
    }
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                email ?: "Email",
                style = MaterialTheme.typography.labelLarge,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (error != null) {
                Text(error, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.error, maxLines = 2)
            }
        }
        if (syncing) {
            Spinner()
        } else {
            IconButton(onClick = onSync) { Icon(Icons.Outlined.Refresh, contentDescription = "Fetch email") }
        }
        Box {
            TextButton(onClick = { menu = true }) { Text("Options") }
            DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                DropdownMenuItem(
                    text = {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text("File new email automatically", modifier = Modifier.weight(1f))
                            Spacer(Modifier.width(8.dp))
                            Switch(checked = autoSort, onCheckedChange = { onAutoSort(it) })
                        }
                    },
                    onClick = { onAutoSort(!autoSort) },
                )
                DropdownMenuItem(
                    text = { Text("Disconnect email", color = MaterialTheme.colorScheme.error) },
                    onClick = {
                        menu = false
                        onDisconnect()
                    },
                )
            }
        }
    }
}

@Composable
private fun InboxRow(item: InboxItem, onClick: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(vertical = 12.dp),
        verticalAlignment = Alignment.Top,
    ) {
        Box(
            modifier = Modifier
                .padding(top = 6.dp, end = 10.dp)
                .size(8.dp)
                .clip(CircleShape)
                .background(if (item.unread) MaterialTheme.colorScheme.primary else Color.Transparent),
        )
        Column(modifier = Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    item.sender,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = if (item.unread) FontWeight.Bold else FontWeight.Medium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                Text(
                    shortTime(item.at),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Text(
                item.title,
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = if (item.unread) FontWeight.SemiBold else FontWeight.Normal,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                item.snippet,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            Spacer(Modifier.height(4.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) { Tags(item) }
        }
    }
}

@Composable
private fun Tags(item: InboxItem) {
    val scheme = MaterialTheme.colorScheme
    when (item) {
        is InboxItem.Web -> {
            StatusChip("Website", scheme.onSecondaryContainer, scheme.secondaryContainer)
            item.draft?.let { draft ->
                if (draft.spam) StatusChip("Likely spam", scheme.onErrorContainer, scheme.errorContainer)
                if (draft.urgency == "high") StatusChip("Urgent", scheme.onErrorContainer, scheme.errorContainer)
                StatusChip(CATEGORY_LABELS[draft.category] ?: "Other", scheme.onSurfaceVariant, scheme.surfaceVariant)
            }
        }
        is InboxItem.Mail -> {
            val m = item.message
            if (m.urgency == "high") StatusChip("Urgent", scheme.onErrorContainer, scheme.errorContainer)
            if (m.waitingOnReply) StatusChip("Needs reply", scheme.onPrimaryContainer, scheme.primaryContainer)
            val folderLabel = when {
                m.folder != "inbox" -> MAIL_FOLDER_LABELS[m.folder] ?: m.folder
                m.unsorted -> "→ ${MAIL_FOLDER_LABELS[m.category] ?: m.category}"
                else -> "Inbox"
            }
            StatusChip(folderLabel, scheme.onSurfaceVariant, scheme.surfaceVariant)
        }
    }
}

/**
 * The whole message, then the reply under it, in one scroll: the email is
 * never hidden while writing back.
 */
@Composable
private fun MessageReader(
    item: InboxItem,
    viewModel: CrmViewModel,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    autoReply: Boolean = false,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val links = LocalSecretaryLinks.current
    val state by viewModel.state.collectAsStateWithLifecycle()
    var replyOpen by rememberSaveable(item.key) { mutableStateOf(false) }
    var replyBody by rememberSaveable(item.key) { mutableStateOf("") }
    var replySubject by rememberSaveable(item.key) { mutableStateOf("") }
    var writing by remember { mutableStateOf(false) }
    var tone by remember { mutableStateOf(ReplyTone.Friendly) }
    var moveMenu by remember { mutableStateOf(false) }
    var markContacted by remember { mutableStateOf(true) }
    var savedLink by remember(item.key) { mutableStateOf<String?>(null) }

    fun startReply(newTone: ReplyTone) {
        replyOpen = true
        writing = true
        scope.launch {
            when (item) {
                is InboxItem.Web -> {
                    val existing = InboxDrafts.drafts.value[item.enquiry.id]
                    val result = if (existing != null && newTone == ReplyTone.Friendly && replyBody.isEmpty()) {
                        Result.success(existing)
                    } else {
                        EnquiryReplyClient.draft(item.enquiry.id, newTone).onSuccess { InboxDrafts.put(it) }
                    }
                    result.onSuccess {
                        replyBody = it.body
                        replySubject = it.subject
                    }.onFailure { toast(context, it.friendly("Couldn't draft a reply")) }
                }
                is InboxItem.Mail -> {
                    val instruction = when (newTone) {
                        ReplyTone.Friendly -> ""
                        ReplyTone.Formal -> "Make it polite and a little more formal."
                        ReplyTone.Brief -> "Keep it very short, three or four sentences."
                    }
                    Mailbox.draftReply(item.message.id, instruction)
                        .onSuccess {
                            replyBody = it.body
                            replySubject = it.subject
                        }
                        .onFailure { toast(context, it.friendly("Couldn't draft a reply")) }
                }
            }
            writing = false
        }
    }

    LaunchedEffect(item.key, autoReply) {
        if (autoReply && !replyOpen) startReply(tone)
    }

    Column(modifier = modifier) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onBack) {
                Icon(Icons.AutoMirrored.Outlined.ArrowBack, contentDescription = "Back to inbox")
            }
            Text(
                item.title,
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
        }

        Column(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            // Who and when.
            Column {
                Text(item.sender, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                val contact = when (item) {
                    is InboxItem.Web -> listOfNotNull(item.enquiry.email, item.enquiry.phone, item.enquiry.address)
                    is InboxItem.Mail -> listOfNotNull(item.message.fromEmail)
                }
                if (contact.isNotEmpty()) {
                    Text(
                        contact.joinToString(" · "),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Text(
                    longTime(item.at),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(Modifier.height(6.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) { Tags(item) }
            }

            // The message itself, in full.
            Surface(
                color = MaterialTheme.colorScheme.surface,
                shape = MaterialTheme.shapes.medium,
                modifier = Modifier.fillMaxWidth(),
            ) {
                SelectionContainer {
                    Text(
                        text = when (item) {
                            is InboxItem.Web -> item.enquiry.message?.takeIf { it.isNotBlank() } ?: "(No message)"
                            is InboxItem.Mail -> item.message.bodyText?.takeIf { it.isNotBlank() }
                                ?: item.message.preview ?: "(No text)"
                        },
                        style = MaterialTheme.typography.bodyLarge,
                        modifier = Modifier.padding(14.dp),
                    )
                }
            }

            // What to do with it.
            Row(
                modifier = Modifier.horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                if (!replyOpen) Button(onClick = { startReply(tone) }) { Text("Reply") }
                when (item) {
                    is InboxItem.Web -> {
                        OutlinedButton(onClick = {
                            viewModel.startQuoteFromEnquiry(item.enquiry)
                            links.open("quotes")
                        }) { Text("Make a quote") }
                        item.enquiry.phone?.takeIf { it.isNotBlank() }?.let { phone ->
                            OutlinedButton(onClick = {
                                launchIntent(context, Intent(Intent.ACTION_DIAL, Uri.parse("tel:$phone")), "No phone app found")
                            }) { Text("Call") }
                        }
                    }
                    is InboxItem.Mail -> {
                        Box {
                            OutlinedButton(onClick = { moveMenu = true }) { Text("Move to…") }
                            DropdownMenu(expanded = moveMenu, onDismissRequest = { moveMenu = false }) {
                                MAIL_FOLDER_LABELS.forEach { (key, label) ->
                                    DropdownMenuItem(
                                        text = { Text(label) },
                                        onClick = {
                                            moveMenu = false
                                            scope.launch {
                                                Mailbox.move(item.message.id, key)
                                                    .onSuccess { toast(context, "Moved to $label") }
                                                    .onFailure { toast(context, it.friendly("Couldn't move it")) }
                                            }
                                        },
                                    )
                                }
                            }
                        }
                        val enquiryId = item.message.enquiryId
                        if (enquiryId == null) {
                            OutlinedButton(onClick = {
                                scope.launch {
                                    Mailbox.addAsEnquiry(item.message.id)
                                        .onSuccess {
                                            viewModel.refresh()
                                            toast(context, "Added to enquiries")
                                        }
                                        .onFailure { toast(context, it.friendly("Couldn't add it")) }
                                }
                            }) { Text("Add as enquiry") }
                        } else {
                            OutlinedButton(onClick = {
                                val enquiry = state.enquiries.firstOrNull { it.id == enquiryId }
                                if (enquiry != null) {
                                    viewModel.startQuoteFromEnquiry(enquiry)
                                    links.open("quotes")
                                } else {
                                    viewModel.refresh()
                                    toast(context, "Fetching the enquiry — try again in a moment")
                                }
                            }) { Text("Make a quote") }
                        }
                        item.message.webLink?.let { link ->
                            TextButton(onClick = { openUrl(context, link) }) { Text("Open in Outlook") }
                        }
                    }
                }
            }

            // The reply, under the message.
            if (replyOpen) {
                HorizontalDivider()
                Text("Your reply", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                SegmentedPillTabs(
                    options = ReplyTone.entries,
                    selected = tone,
                    onSelect = {
                        tone = it
                        startReply(it)
                    },
                    label = { it.label },
                )
                if (writing) {
                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(vertical = 16.dp)) {
                        Spinner()
                        Spacer(Modifier.width(10.dp))
                        Text("Secretary is writing…", style = MaterialTheme.typography.bodyMedium)
                    }
                } else {
                    OutlinedTextField(
                        value = replyBody,
                        onValueChange = {
                            replyBody = it
                            if (item is InboxItem.Web) InboxDrafts.edit(item.enquiry.id, replySubject, it)
                        },
                        minLines = 8,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Text(
                        "Check prices and dates before sending — Secretary only knows what's in your business profile.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    when (item) {
                        is InboxItem.Web -> WebReplyActions(
                            enquiry = item.enquiry,
                            subject = replySubject,
                            body = replyBody,
                            markContacted = markContacted,
                            onMarkContacted = { markContacted = it },
                            onSent = {
                                if (markContacted && item.enquiry.status == "new") {
                                    scope.launch {
                                        runCatching { viewModel.updateEnquiryStatus(item.enquiry.id, "contacted") }
                                    }
                                }
                            },
                        )
                        is InboxItem.Mail -> {
                            Button(
                                onClick = {
                                    scope.launch {
                                        Mailbox.saveDraft(item.message.id, replyBody)
                                            .onSuccess { link ->
                                                savedLink = link
                                                toast(context, "Saved in Drafts — open Outlook to check and send it")
                                            }
                                            .onFailure { toast(context, it.friendly("Couldn't save the draft")) }
                                    }
                                },
                                enabled = replyBody.isNotBlank(),
                                modifier = Modifier.fillMaxWidth(),
                            ) { Text("Save to Drafts") }
                            savedLink?.let { link ->
                                OutlinedButton(onClick = { openUrl(context, link) }, modifier = Modifier.fillMaxWidth()) {
                                    Text("Open the draft")
                                }
                            }
                        }
                    }
                    TextButton(onClick = { copy(context, replyBody) }) { Text("Copy reply") }
                }
            }
        }
    }
}

@Composable
private fun WebReplyActions(
    enquiry: Enquiry,
    subject: String,
    body: String,
    markContacted: Boolean,
    onMarkContacted: (Boolean) -> Unit,
    onSent: () -> Unit,
) {
    val context = LocalContext.current
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (enquiry.status == "new") {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Checkbox(checked = markContacted, onCheckedChange = onMarkContacted)
                Text("Mark as contacted", style = MaterialTheme.typography.bodyMedium)
            }
        }
        enquiry.email?.takeIf { it.isNotBlank() }?.let { email ->
            Button(
                onClick = { if (openEmail(context, email, subject.ifBlank { "Re: your enquiry" }, body)) onSent() },
                modifier = Modifier.fillMaxWidth(),
            ) { Text("Open in email") }
        }
        enquiry.phone?.takeIf { it.isNotBlank() }?.let { phone ->
            OutlinedButton(
                onClick = {
                    val intent = Intent(Intent.ACTION_SENDTO, Uri.parse("smsto:$phone")).putExtra("sms_body", body)
                    if (launchIntent(context, intent, "No messaging app found")) onSent()
                },
                modifier = Modifier.fillMaxWidth(),
            ) { Text("Send as text") }
        }
    }
}

@Composable
private fun Spinner() {
    CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
}

private val TIME = DateTimeFormatter.ofPattern("HH:mm", Locale.UK)
private val DAY = DateTimeFormatter.ofPattern("d MMM", Locale.UK)
private val LONG = DateTimeFormatter.ofPattern("EEE d MMM yyyy, HH:mm", Locale.UK)

private fun shortTime(at: Instant): String {
    val local = at.atZone(ZoneId.systemDefault())
    return if (local.toLocalDate() == LocalDate.now()) local.format(TIME) else local.format(DAY)
}

private fun longTime(at: Instant): String = at.atZone(ZoneId.systemDefault()).format(LONG)

private fun openEmail(context: Context, to: String, subject: String, body: String): Boolean {
    val intent = Intent(Intent.ACTION_SENDTO).apply {
        data = Uri.parse("mailto:$to")
        putExtra(Intent.EXTRA_EMAIL, arrayOf(to))
        putExtra(Intent.EXTRA_SUBJECT, subject)
        putExtra(Intent.EXTRA_TEXT, body)
    }
    return launchIntent(context, Intent.createChooser(intent, "Send reply"), "No email app found")
}

private fun openUrl(context: Context, url: String) {
    launchIntent(context, Intent(Intent.ACTION_VIEW, Uri.parse(url)), "No browser found")
}

private fun launchIntent(context: Context, intent: Intent, missing: String): Boolean = try {
    context.startActivity(intent)
    true
} catch (error: ActivityNotFoundException) {
    toast(context, missing)
    false
}

private fun copy(context: Context, text: String) {
    context.getSystemService(android.content.ClipboardManager::class.java)
        ?.setPrimaryClip(ClipData.newPlainText("Reply", text))
    toast(context, "Copied")
}

private fun toast(context: Context, message: String) {
    Toast.makeText(context, message, Toast.LENGTH_SHORT).show()
}
