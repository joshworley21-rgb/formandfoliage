package uk.co.jwgardenservices.crm.data.repository


// Invoices, quotes, enquiries, settings and team management, split out of
// CrmRepository.kt to keep both halves readable. These are extension
// functions on the same class: same behaviour, same call sites.


import uk.co.jwgardenservices.crm.domain.WorkingWeek
import androidx.room.withTransaction
import io.github.jan.supabase.SupabaseClient
import io.github.jan.supabase.auth.auth
import io.github.jan.supabase.functions.functions
import io.github.jan.supabase.postgrest.from
import io.github.jan.supabase.postgrest.postgrest
import io.github.jan.supabase.postgrest.query.Order
import io.github.jan.supabase.postgrest.query.PostgrestRequestBuilder
import io.github.jan.supabase.storage.storage
import io.ktor.http.ContentType
import io.ktor.client.statement.bodyAsText
import io.ktor.http.isSuccess
import java.io.IOException
import kotlin.time.Duration.Companion.seconds
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.util.UUID
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonObjectBuilder
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.encodeToJsonElement
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import uk.co.jwgardenservices.crm.data.local.CrmDatabase
import uk.co.jwgardenservices.crm.data.local.OutboxEntry
import uk.co.jwgardenservices.crm.data.local.QueuedOpDto
import uk.co.jwgardenservices.crm.data.model.Client
import uk.co.jwgardenservices.crm.data.model.ClientDraft
import uk.co.jwgardenservices.crm.data.model.CreateInvoiceResult
import uk.co.jwgardenservices.crm.data.model.Enquiry
import uk.co.jwgardenservices.crm.data.model.Invoice
import uk.co.jwgardenservices.crm.data.model.InvoiceEmailEvent
import uk.co.jwgardenservices.crm.data.model.InvoiceItem
import uk.co.jwgardenservices.crm.data.model.JobDraft
import uk.co.jwgardenservices.crm.data.model.JobPhoto
import uk.co.jwgardenservices.crm.data.model.JobPhotoWithUrl
import uk.co.jwgardenservices.crm.data.model.JobTask
import uk.co.jwgardenservices.crm.data.model.NewInvoiceInput
import uk.co.jwgardenservices.crm.data.model.OneOffLine
import uk.co.jwgardenservices.crm.data.model.RebuildInvoiceResult
import uk.co.jwgardenservices.crm.data.model.Quote
import uk.co.jwgardenservices.crm.data.model.QuoteDraft
import uk.co.jwgardenservices.crm.data.model.QuoteItem
import uk.co.jwgardenservices.crm.data.model.QuoteItemDraft
import uk.co.jwgardenservices.crm.data.model.ScheduledJob
import uk.co.jwgardenservices.crm.data.model.SendInvoiceResult
import uk.co.jwgardenservices.crm.data.model.SendQuoteResult
import uk.co.jwgardenservices.crm.data.model.SeriesDraft
import uk.co.jwgardenservices.crm.data.model.SeriesEditInput
import uk.co.jwgardenservices.crm.data.model.Settings
import uk.co.jwgardenservices.crm.data.model.StaffClientRow
import uk.co.jwgardenservices.crm.data.model.SettingsDraft
import uk.co.jwgardenservices.crm.data.model.TeamMember
import uk.co.jwgardenservices.crm.data.model.Visit
import uk.co.jwgardenservices.crm.data.model.VisitDraft
import uk.co.jwgardenservices.crm.data.model.WorkspaceRow
import uk.co.jwgardenservices.crm.domain.atTime
import uk.co.jwgardenservices.crm.domain.Frequency
import uk.co.jwgardenservices.crm.domain.QuoteLine
import uk.co.jwgardenservices.crm.domain.SeriesJob
import uk.co.jwgardenservices.crm.domain.editableVisits
import uk.co.jwgardenservices.crm.domain.lineAmount
import uk.co.jwgardenservices.crm.domain.parseDate
import uk.co.jwgardenservices.crm.domain.parseTimestamp
import uk.co.jwgardenservices.crm.domain.quoteTotals
import uk.co.jwgardenservices.crm.domain.retimedVisits
import uk.co.jwgardenservices.crm.domain.round2
import uk.co.jwgardenservices.crm.domain.step
import uk.co.jwgardenservices.crm.data.offline.OfflineJson
import uk.co.jwgardenservices.crm.data.remote.SupabaseProvider

suspend fun CrmRepository.invoiceItems(invoiceId: String): List<InvoiceItem> =
        invoiceLines.forInvoice(invoiceId)


/**
 * Create a draft entirely on the phone when the server cannot be reached.
 *
 * It uses a DRAFT- number so it can never collide with server numbering.
 * The visits are marked billed locally and are reversed if the draft is
 * deleted. When connectivity returns the draft has to be promoted through
 * the server before it is sent.
 */
suspend fun CrmRepository.createLocalInvoice(
    input: NewInvoiceInput,
    settings: Settings?,
): CreateInvoiceResult? {
    val user = userId()
    val rows = input.visitIds.mapNotNull { visits.findById(it) }
        .filter { it.clientId == input.clientId && !it.billed && !it.missed && it.invoiceId == null }
    if (rows.size != input.visitIds.size || input.visitIds.distinct().size != rows.size) return null
    // A one-off invoice's typed lines are held too, with no visit behind them.
    val typed = if (input.retainerAmount > 0) input.lines + OneOffLine(
        input.retainerDescription ?: "Maintenance retainer", 1.0, input.retainerAmount,
    ) else input.lines
    if (rows.isEmpty() && typed.isEmpty()) return null
    val id = "local-${input.requestId}"
    val subtotal = rows.sumOf { it.amount } + typed.sumOf { round2(it.quantity * it.unitPrice) }
    val vatRate = settings?.vatRate ?: 0.0
    val vat = if (settings?.vatRegistered == true) subtotal * vatRate / 100.0 else 0.0
    val total = subtotal + vat
    val issued = LocalDate.now()
    val due = input.dueDate?.let { runCatching { LocalDate.parse(it) }.getOrNull() }
        ?: issued.plusDays(dueDaysFor(input, settings).toLong())
    val prefix = settings?.invoicePrefix ?: "DRAFT-"
    val number = "${prefix}DRAFT-${System.currentTimeMillis() % 1_000_000}"
    val invoice = Invoice(
        id = id,
        userId = user,
        clientId = input.clientId,
        number = number,
        issueDate = issued.toString(),
        dueDate = due.toString(),
        periodStart = (rows.map { it.visitDate } + typed.mapNotNull { it.date }).minOrNull(),
        periodEnd = (rows.map { it.visitDate } + typed.mapNotNull { it.date }).maxOrNull(),
        subtotal = round2(subtotal),
        vatAmount = round2(vat),
        total = round2(total),
        status = "draft",
        notes = input.notes,
        createdAt = Instant.now().toString(),
    )
    // Retain each source ID until promotion. Only the server groups display lines.
    val client = clients.findById(input.clientId)
    val lines = rows.sortedBy { it.visitDate }.flatMap { visit ->
        uk.co.jwgardenservices.crm.domain.InvoiceLines.linesForVisit(
            uk.co.jwgardenservices.crm.domain.InvoiceLines.VisitIn(
                visit.id, visit.visitDate, visit.hours, visit.description,
                visit.materialsCost, visit.materialsNote, visit.amount,
            ),
            fixedPrice = client?.billingMode == "fixed",
            hourlyRate = client?.hourlyRate ?: 0.0,
        )
    }
    val typedLines = typed.map { line ->
        uk.co.jwgardenservices.crm.domain.InvoiceLines.Line(
            visitId = null,
            itemDate = line.date ?: issued.toString(),
            description = line.description,
            quantity = line.quantity,
            unitPrice = line.unitPrice,
            amount = round2(line.quantity * line.unitPrice),
            grouped = false,
        )
    }
    val items = (lines + typedLines).mapIndexed { index, line ->
        InvoiceItem(
            id = UUID.randomUUID().toString(),
            userId = user,
            invoiceId = id,
            visitId = line.visitId,
            itemDate = line.itemDate,
            description = line.description,
            quantity = line.quantity,
            unitPrice = line.unitPrice,
            amount = line.amount,
            createdAt = Instant.now().toString(),
            grouped = line.grouped,
            position = index,
        )
    }
    database.withTransaction {
        invoices.upsert(invoice)
        invoiceLines.upsertAll(items)
        visits.upsertAll(rows.map { it.copy(billed = true, invoiceId = id, updatedAt = null) })
    }
    return CreateInvoiceResult(id, number, round2(total))
}

/**
 * Promote offline DRAFT- invoices through the server once signal is back.
 * The server allocates the real number and items; the local rows are removed.
 */
suspend fun CrmRepository.reconcileLocalInvoices(): Int {
    val pending = observeInvoices().first().filter { it.id.startsWith("local-") }
    var promoted = 0
    for (invoice in pending) {
        val held = invoiceLines.forInvoice(invoice.id)
        // Older grouped drafts only kept the first ID on each display line.
        val linked = visits.allNow().filter { it.invoiceId == invoice.id }
        val visitIds = (linked.map { it.id } + held.mapNotNull { it.visitId }).distinct()
        // Typed lines (a one-off invoice made with no signal) go up as they were written.
        val typed = held.filter { it.visitId == null }.map {
            OneOffLine(it.description, it.quantity, it.unitPrice, it.itemDate)
        }
        if (visitIds.isEmpty() && typed.isEmpty()) continue
        val created = runCatching {
            createInvoice(
                NewInvoiceInput(
                    clientId = invoice.clientId,
                    visitIds = visitIds,
                    requestId = invoice.id.removePrefix("local-"),
                    expectedTotal = invoice.total,
                    lines = typed,
                    notes = invoice.notes,
                    dueDate = invoice.dueDate,
                ),
            )
        }.getOrNull() ?: continue
        if (created.total != invoice.total || created.invoiceId != invoice.id.removePrefix("local-")) continue
        database.withTransaction {
            visits.upsertAll(visits.allNow().filter { it.invoiceId == invoice.id }.map {
                it.copy(invoiceId = created.invoiceId, billed = true)
            })
            invoices.deleteById(invoice.id)
            invoiceLines.deleteByInvoice(invoice.id)
        }
        promoted++
        android.util.Log.i("CrmRepository", "Promoted ${invoice.number} to ${created.number}")
    }
    if (promoted > 0) runCatching { refreshAll() }
    return promoted
}

/**
 * Days until an invoice is due: what was asked for, else what the payment terms
 * printed on the invoice say, so "Payment due within 7 days" is never printed
 * above a due date a fortnight away.
 */
internal fun dueDaysFor(input: NewInvoiceInput, settings: Settings?): Int =
    input.dueInDays ?: uk.co.jwgardenservices.crm.domain.InvoiceLines.dueDaysFromTerms(settings?.paymentTerms) ?: 14

suspend fun CrmRepository.createInvoice(input: NewInvoiceInput): CreateInvoiceResult {
        val body = buildJsonObject {
            put("clientId", input.clientId)
            put("requestId", input.requestId)
            input.expectedTotal?.let { put("expectedTotal", it) }
            put("visitIds", buildJsonArray { input.visitIds.forEach { add(it) } })
            input.retainerDescription?.let { put("retainerDescription", it) }
            put("retainerAmount", input.retainerAmount)
            input.notes?.let { put("notes", it) }
            input.dueDate?.let { put("dueDate", it) }
            put("dueInDays", dueDaysFor(input, settings.get()))
            if (input.lines.isNotEmpty()) {
                put(
                    "lines",
                    buildJsonArray {
                        input.lines.forEach { line ->
                            add(
                                buildJsonObject {
                                    put("description", line.description)
                                    put("quantity", line.quantity)
                                    put("unitPrice", line.unitPrice)
                                    line.date?.let { put("date", it) }
                                },
                            )
                        }
                    },
                )
            }
        }
        val result = OfflineJson.decodeFromString<CreateInvoiceResult>(
            invokeFunction("create-invoice", body),
        )
        // The invoice exists on the server now even if this refresh cannot run.
        runCatching { refreshAll() }
        return result
    }

suspend fun CrmRepository.sendInvoice(
        invoiceId: String,
        pdfBase64: String,
        subject: String? = null,
        message: String? = null,
        requestId: String = UUID.randomUUID().toString(),
        reminder: Boolean = false,
    ): SendInvoiceResult {
        val body = buildJsonObject {
            put("invoiceId", invoiceId)
            put("pdfBase64", pdfBase64)
            put("requestId", requestId)
            put("reminder", reminder)
            subject?.let { put("subject", it) }
            message?.let { put("message", it) }
        }
        val result = OfflineJson.decodeFromString<SendInvoiceResult>(
            invokeFunction("send-invoice-email", body),
        )
        runCatching { refreshAll() }
        return result
    }

/** A link to the invoice's PDF (saved on the server) for WhatsApp and texts. */
suspend fun CrmRepository.invoiceLink(invoiceId: String, pdfBase64: String): String {
    val body = buildJsonObject {
        put("invoiceId", invoiceId)
        put("pdfBase64", pdfBase64)
    }
    val reply = OfflineJson.parseToJsonElement(invokeFunction("invoice-link", body))
    return (reply as? kotlinx.serialization.json.JsonObject)?.get("url")
        ?.let { (it as? kotlinx.serialization.json.JsonPrimitive)?.content }
        ?.takeIf { it.startsWith("https://") }
        ?: error("Couldn't make the invoice link")
}

suspend fun CrmRepository.updateInvoiceDraft(id: String, dueDate: String?, notes: String?) {
        val invoice = invoices.findById(id) ?: return
        val updated = invoice.copy(
            dueDate = dueDate?.clean(),
            notes = notes.clean(),
            updatedAt = null,
        )
        database.withTransaction {
            invoices.upsert(updated)
            enqueue(
                label = "Invoice ${invoice.number} updated",
                ops = listOf(
                    QueuedOpDto(
                        kind = QueuedOpDto.UPDATE,
                        table = "invoices",
                        payload = buildJsonObject {
                            putNullable("due_date", updated.dueDate)
                            putNullable("notes", updated.notes)
                        },
                        match = idMatch(id),
                    ),
                ),
            )
        }
        onQueued()
    }

suspend fun CrmRepository.rebuildInvoice(invoiceId: String): RebuildInvoiceResult {
        val result = OfflineJson.decodeFromString<RebuildInvoiceResult>(
            invokeFunction(
                "rebuild-invoice",
                buildJsonObject { put("invoiceId", invoiceId) },
            ),
        )
        runCatching { refreshAll() }
        return result
    }

/**
 * Sent outside the email function (WhatsApp): mark it sent now, so it shows
 * as sent and its due-date clock starts. Only a draft changes; an invoice
 * already sent or paid is left as it is. Returns true when it changed.
 */
suspend fun CrmRepository.markInvoiceSent(id: String): Boolean {
        val invoice = invoices.findById(id) ?: return false
        if (invoice.status != "draft" || id.startsWith("local-")) return false
        val updated = invoice.copy(status = "sent", sentAt = Instant.now().toString(), updatedAt = null)
        database.withTransaction {
            invoices.upsert(updated)
            enqueue(
                label = "Invoice ${invoice.number} sent on WhatsApp",
                ops = listOf(
                    QueuedOpDto(
                        kind = QueuedOpDto.UPDATE,
                        table = "invoices",
                        payload = buildJsonObject {
                            put("status", "sent")
                            put("sent_at", updated.sentAt)
                        },
                        match = buildJsonObject { put("id", id); put("status", "draft") },
                    ),
                ),
            )
        }
        onQueued()
        return true
    }

suspend fun CrmRepository.markInvoicePaid(id: String) {
        val invoice = invoices.findById(id) ?: return
        val updated = invoice.copy(
            status = "paid",
            paidAt = Instant.now().toString(),
            updatedAt = null,
        )
        database.withTransaction {
            invoices.upsert(updated)
            enqueue(
                label = "Invoice ${invoice.number} marked paid",
                ops = listOf(
                    QueuedOpDto(
                        kind = QueuedOpDto.UPDATE,
                        table = "invoices",
                        payload = buildJsonObject {
                            put("status", "paid")
                            put("paid_at", updated.paidAt)
                        },
                        match = idMatch(id),
                    ),
                ),
            )
        }
        onQueued()
    }

suspend fun CrmRepository.deleteInvoice(id: String) {
        check((invoices.findById(id)?.received ?: 0.0) == 0.0) { "An invoice with recorded receipts cannot be deleted" }
        database.withTransaction {
            invoices.deleteById(id)
            invoiceLines.deleteByInvoice(id)
            emailEvents.deleteByInvoice(id)
            visits.unbillByInvoice(id)
            enqueue(
                label = "Delete invoice",
                ops = listOf(
                    QueuedOpDto(
                        kind = QueuedOpDto.UPDATE,
                        table = "visits",
                        payload = buildJsonObject {
                            put("billed", false)
                            put("invoice_id", JsonNull)
                        },
                        match = buildJsonObject { put("invoice_id", id) },
                    ),
                    QueuedOpDto(
                        kind = QueuedOpDto.UPDATE,
                        table = "bank_transactions",
                        payload = buildJsonObject {
                            put("invoice_id", JsonNull)
                            put("matched_at", JsonNull)
                        },
                        match = buildJsonObject { put("invoice_id", id) },
                    ),
                    QueuedOpDto(
                        kind = QueuedOpDto.DELETE,
                        table = "invoice_items",
                        match = buildJsonObject { put("invoice_id", id) },
                    ),
                    QueuedOpDto(
                        kind = QueuedOpDto.DELETE,
                        table = "invoice_email_events",
                        match = buildJsonObject { put("invoice_id", id) },
                    ),
                    QueuedOpDto(
                        kind = QueuedOpDto.DELETE,
                        table = "invoices",
                        match = idMatch(id),
                    ),
                ),
            )
        }
        onQueued()
    }

/**
 * Create on the server; with no signal, an invoice is held on the
 * phone as a draft and created properly by [reconcileLocalInvoices] once
 * there is signal. A refusal from the server is still an error.
 */
suspend fun CrmRepository.createInvoiceOrHold(input: NewInvoiceInput): CreateInvoiceResult =
    try {
        createInvoice(input)
    } catch (error: Exception) {
        if (!isNetworkFailure(error)) throw error
        createLocalInvoice(input, settings.get()) ?: throw error
    }

internal suspend fun CrmRepository.invokeFunction(name: String, body: JsonObject): String {
        val response = try {
            client.functions.invoke(name, body)
        } catch (failure: IOException) {
            throw IllegalStateException(
                "This needs a connection. Try again when you have signal.",
                failure,
            )
        }
        val text = response.bodyAsText()
        if (!response.status.isSuccess()) {
            val message = runCatching {
                OfflineJson.parseToJsonElement(text).jsonObject["error"]?.jsonPrimitive?.content
            }.getOrNull()
            throw IllegalStateException(
                message ?: "The server rejected the request (${response.status.value})",
            )
        }
        return text
    }

suspend fun CrmRepository.quoteItems(quoteId: String): List<QuoteItem> = quoteLines.forQuote(quoteId)

/** A failure that means "no signal", as opposed to the server saying no. */
internal fun isNetworkFailure(error: Throwable): Boolean =
    generateSequence(error) { it.cause }.take(6).any { cause ->
        cause is IOException || cause::class.simpleName.orEmpty().let { "Timeout" in it || "HttpRequest" in it || "UnresolvedAddress" in it }
    }

/**
 * [allowLocal]: with no signal the quote is kept on the phone as a draft
 * (number ending DRAFT) and given its real number by [reconcileLocalQuotes]
 * once the phone is back online.
 */
suspend fun CrmRepository.createQuote(draft: QuoteDraft, allowLocal: Boolean = true): String {
        val uid = userId()
        val settingsRow = settings.get()
        val vatRegistered = settingsRow?.vatRegistered
        val totals = quoteTotals(
            draft.items.map { QuoteLine(it.quantity, it.unitPrice) },
            vatRegistered,
            settingsRow?.vatRate,
        )
        val today = LocalDate.now().toString()
        val validUntil = draft.validUntil?.takeIf { it.isNotBlank() }
            ?: LocalDate.now().plusDays((settingsRow?.quoteValidityDays ?: 30).toLong()).toString()
        val terms = draft.terms?.clean() ?: settingsRow?.quoteTerms
        val number = try {
            client.postgrest.rpc(
                "next_quote_number",
                buildJsonObject { put("_user_id", uid) },
            ).decodeAs<String>()
        } catch (failure: Exception) {
            if (!allowLocal || !isNetworkFailure(failure)) throw failure
            return createLocalQuote(draft, uid, totals, today, validUntil, terms, settingsRow?.quotePrefix ?: "Q-")
        }

        val quoteId = UUID.randomUUID().toString()
        val quotePayload = buildJsonObject {
            put("id", quoteId)
            put("user_id", uid)
            putNullable("client_id", draft.clientId)
            putNullable("enquiry_id", draft.enquiryId)
            put("number", number)
            put("contact_name", draft.contactName.trim())
            putNullable("contact_email", draft.contactEmail.clean())
            putNullable("contact_phone", draft.contactPhone.clean())
            putNullable("contact_address", draft.contactAddress.clean())
            put("issue_date", today)
            put("valid_until", validUntil)
            put("subtotal", totals.subtotal)
            put("vat_amount", totals.vatAmount)
            put("total", totals.total)
            put("status", "draft")
            putNullable("notes", draft.notes.clean())
            putNullable("terms", terms)
        }

        try {
            client.from("quotes").insert(quotePayload)
            val lines = draft.items
                .filter { it.description.isNotBlank() || lineAmount(QuoteLine(it.quantity, it.unitPrice)) != 0.0 }
                .mapIndexed { index, item ->
                    buildJsonObject {
                        put("id", UUID.randomUUID().toString())
                        put("user_id", uid)
                        put("quote_id", quoteId)
                        put("description", item.description.trim().ifBlank { "Garden work" })
                        put("quantity", item.quantity)
                        put("unit_price", item.unitPrice)
                        put("amount", lineAmount(QuoteLine(item.quantity, item.unitPrice)))
                        put("sort_order", index)
                    }
                }
            if (lines.isNotEmpty()) client.from("quote_items").insert(lines)
        } catch (failure: IOException) {
            throw IllegalStateException(
                "Creating a quote needs a connection. Try again when you have signal.",
                failure,
            )
        }

        runCatching { refreshAll() }
        return quoteId
    }

private suspend fun CrmRepository.createLocalQuote(
    draft: QuoteDraft,
    uid: String,
    totals: uk.co.jwgardenservices.crm.domain.QuoteTotals,
    today: String,
    validUntil: String,
    terms: String?,
    prefix: String,
): String {
    val id = "local-${UUID.randomUUID()}"
    val now = Instant.now().toString()
    val quote = Quote(
        id = id,
        userId = uid,
        clientId = draft.clientId,
        enquiryId = draft.enquiryId,
        number = "${prefix}DRAFT",
        contactName = draft.contactName.trim(),
        contactEmail = draft.contactEmail.clean(),
        contactPhone = draft.contactPhone.clean(),
        contactAddress = draft.contactAddress.clean(),
        issueDate = today,
        validUntil = validUntil,
        subtotal = totals.subtotal,
        vatAmount = totals.vatAmount,
        total = totals.total,
        status = "draft",
        notes = draft.notes.clean(),
        terms = terms,
        publicKey = UUID.randomUUID().toString(),
        createdAt = now,
    )
    val items = draft.items
        .filter { it.description.isNotBlank() || lineAmount(QuoteLine(it.quantity, it.unitPrice)) != 0.0 }
        .mapIndexed { index, item ->
            QuoteItem(
                id = UUID.randomUUID().toString(),
                userId = uid,
                quoteId = id,
                description = item.description.trim().ifBlank { "Garden work" },
                quantity = item.quantity,
                unitPrice = item.unitPrice,
                amount = lineAmount(QuoteLine(item.quantity, item.unitPrice)),
                sortOrder = index,
                createdAt = now,
            )
        }
    database.withTransaction {
        quotes.upsert(quote)
        quoteLines.upsertAll(items)
    }
    return id
}

/** Give offline quote drafts their real numbers once there is signal. */
suspend fun CrmRepository.reconcileLocalQuotes(): Int {
    var promoted = 0
    for (quote in quotes.localOnly()) {
        val items = quoteLines.forQuote(quote.id).map { QuoteItemDraft(it.description, it.quantity, it.unitPrice) }
        val created = runCatching {
            createQuote(
                QuoteDraft(
                    clientId = quote.clientId,
                    enquiryId = quote.enquiryId,
                    contactName = quote.contactName,
                    contactEmail = quote.contactEmail,
                    contactPhone = quote.contactPhone,
                    contactAddress = quote.contactAddress,
                    validUntil = quote.validUntil,
                    notes = quote.notes,
                    terms = quote.terms,
                    items = items,
                ),
                allowLocal = false,
            )
        }.getOrNull() ?: continue
        database.withTransaction {
            quotes.deleteById(quote.id)
            quoteLines.deleteByQuote(quote.id)
        }
        android.util.Log.i("CrmRepository", "Promoted offline quote to $created")
        promoted++
    }
    return promoted
}

    /**
     * Copy a quote into a fresh draft with its own number, keeping the contact
     * details, terms and every line. Useful for repeat work: duplicate, tweak
     * the price, send.
     */
    suspend fun CrmRepository.duplicateQuote(quoteId: String): String {
        val quote = quotes.findById(quoteId) ?: error("This quote no longer exists")
        val items = quoteLines.forQuote(quoteId)
        if (items.isEmpty()) error("This quote has no lines to copy")
        return createQuote(
            QuoteDraft(
                clientId = quote.clientId,
                contactName = quote.contactName,
                contactEmail = quote.contactEmail,
                contactPhone = quote.contactPhone,
                contactAddress = quote.contactAddress,
                notes = quote.notes,
                terms = quote.terms,
                items = items.map { QuoteItemDraft(it.description, it.quantity, it.unitPrice) },
            ),
        )
    }

suspend fun CrmRepository.updateQuote(id: String, draft: QuoteDraft) {
        val uid = userId()
        val settingsRow = settings.get()
        val totals = quoteTotals(
            draft.items.map { QuoteLine(it.quantity, it.unitPrice) },
            settingsRow?.vatRegistered,
            settingsRow?.vatRate,
        )
        val validUntil = draft.validUntil?.takeIf { it.isNotBlank() }
            ?: LocalDate.now().plusDays((settingsRow?.quoteValidityDays ?: 30).toLong()).toString()
        val terms = draft.terms?.clean() ?: settingsRow?.quoteTerms

        val quotePayload = buildJsonObject {
            putNullable("client_id", draft.clientId)
            put("contact_name", draft.contactName.trim())
            putNullable("contact_email", draft.contactEmail.clean())
            putNullable("contact_phone", draft.contactPhone.clean())
            putNullable("contact_address", draft.contactAddress.clean())
            put("valid_until", validUntil)
            put("subtotal", totals.subtotal)
            put("vat_amount", totals.vatAmount)
            put("total", totals.total)
            putNullable("notes", draft.notes.clean())
            putNullable("terms", terms)
        }

        try {
            client.from("quotes").update(quotePayload) {
                filter { eq("id", id) }
            }
            client.from("quote_items").delete {
                filter { eq("quote_id", id) }
            }
            val lines = draft.items
                .filter { it.description.isNotBlank() || lineAmount(QuoteLine(it.quantity, it.unitPrice)) != 0.0 }
                .mapIndexed { index, item ->
                    buildJsonObject {
                        put("id", UUID.randomUUID().toString())
                        put("user_id", uid)
                        put("quote_id", id)
                        put("description", item.description.trim().ifBlank { "Garden work" })
                        put("quantity", item.quantity)
                        put("unit_price", item.unitPrice)
                        put("amount", lineAmount(QuoteLine(item.quantity, item.unitPrice)))
                        put("sort_order", index)
                    }
                }
            if (lines.isNotEmpty()) client.from("quote_items").insert(lines)
        } catch (failure: IOException) {
            throw IllegalStateException(
                "Saving a quote needs a connection. Try again when you have signal.",
                failure,
            )
        }

        runCatching { refreshAll() }
    }

suspend fun CrmRepository.sendQuote(
        quoteId: String,
        message: String? = null,
    ): SendQuoteResult {
        val body = buildJsonObject {
            put("quoteId", quoteId)
            message?.clean()?.let { put("message", it) }
        }
        val result = OfflineJson.decodeFromString<SendQuoteResult>(
            invokeFunction("send-quote-email", body),
        )
        runCatching { refreshAll() }
        return result
    }

suspend fun CrmRepository.setQuoteStatus(id: String, status: String) {
        val quote = quotes.findById(id) ?: return
        val decided = status == "accepted" || status == "declined"
        val decidedAt = if (decided) Instant.now().toString() else null
        val updated = quote.copy(status = status, decidedAt = decidedAt, updatedAt = null)
        database.withTransaction {
            quotes.upsert(updated)
            enqueue(
                label = "Quote ${quote.number} $status",
                ops = listOf(
                    QueuedOpDto(
                        kind = QueuedOpDto.UPDATE,
                        table = "quotes",
                        payload = buildJsonObject {
                            put("status", status)
                            putNullable("decided_at", decidedAt)
                        },
                        match = idMatch(id),
                    ),
                ),
            )
        }
        onQueued()
    }

suspend fun CrmRepository.deleteQuote(id: String) {
        database.withTransaction {
            quotes.deleteById(id)
            quoteLines.deleteByQuote(id)
            enqueue(
                label = "Delete quote",
                ops = listOf(
                    QueuedOpDto(
                        kind = QueuedOpDto.DELETE,
                        table = "quote_items",
                        match = buildJsonObject { put("quote_id", id) },
                    ),
                    QueuedOpDto(
                        kind = QueuedOpDto.DELETE,
                        table = "quotes",
                        match = idMatch(id),
                    ),
                ),
            )
        }
        onQueued()
    }

internal fun JsonObjectBuilder.putNullable(key: String, value: String?) {
        if (value == null) put(key, JsonNull) else put(key, value)
    }

suspend fun CrmRepository.updateEnquiryStatus(id: String, status: String) {
        val existing = enquiries.findById(id) ?: return
        database.withTransaction {
            enquiries.upsert(existing.copy(status = status, updatedAt = null))
            enqueue(
                label = "Enquiry marked $status",
                ops = listOf(
                    QueuedOpDto(
                        kind = QueuedOpDto.UPDATE,
                        table = "enquiries",
                        payload = buildJsonObject { put("status", status) },
                        match = idMatch(id),
                    ),
                ),
            )
        }
        onQueued()
    }

suspend fun CrmRepository.deleteEnquiry(id: String) {
        database.withTransaction {
            enquiries.deleteById(id)
            enqueue(
                label = "Delete enquiry",
                ops = listOf(
                    QueuedOpDto(
                        kind = QueuedOpDto.DELETE,
                        table = "enquiries",
                        match = idMatch(id),
                    ),
                ),
            )
        }
        onQueued()
    }

    /** Create the client and mark the enquiry converted in one queued batch. */
suspend fun CrmRepository.convertEnquiryToClient(enquiry: Enquiry): String {
        val uid = userId()
        val clientId = UUID.randomUUID().toString()
        val client = Client(
            id = clientId,
            userId = uid,
            name = enquiry.name,
            address = enquiry.address.clean(),
            phone = enquiry.phone.clean(),
            email = enquiry.email.clean(),
            notes = enquiry.message.clean(),
        )
        val updatedEnquiry = enquiry.copy(
            status = "converted",
            clientId = clientId,
            updatedAt = null,
        )
        database.withTransaction {
            clients.upsert(client)
            enquiries.upsert(updatedEnquiry)
            enqueue(
                label = "Convert enquiry",
                ops = listOf(
                    QueuedOpDto(
                        kind = QueuedOpDto.INSERT,
                        table = "clients",
                        payload = OfflineJson.encodeToJsonElement(Client.serializer(), client).jsonObject,
                    ),
                    QueuedOpDto(
                        kind = QueuedOpDto.UPDATE,
                        table = "enquiries",
                        payload = buildJsonObject {
                            put("status", "converted")
                            put("client_id", clientId)
                        },
                        match = idMatch(enquiry.id),
                    ),
                ),
            )
        }
        onQueued()
        return clientId
    }

suspend fun CrmRepository.saveSettings(draft: SettingsDraft) {
        val uid = userId()
        val existing = settings.get()
        val row = (existing ?: Settings(userId = uid)).copy(
            businessName = draft.businessName.trim().ifBlank { "Form & Foliage" },
            address = draft.address.clean(),
            phone = draft.phone.clean(),
            email = draft.email.clean(),
            replyToEmail = draft.replyToEmail.clean(),
            publicSiteUrl = draft.publicSiteUrl.clean()?.trimEnd('/'),
            labourRate = draft.labourRate.coerceAtLeast(0.0),
            vatRegistered = draft.vatRegistered,
            vatNumber = draft.vatNumber.clean(),
            vatRate = draft.vatRate,
            invoicePrefix = draft.invoicePrefix.trim().ifBlank { "JW-" },
            paymentTerms = draft.paymentTerms.clean(),
            bankDetails = draft.bankDetails.clean(),
            quoteValidityDays = draft.quoteValidityDays.coerceIn(1, 365),
            quoteTerms = draft.quoteTerms.clean(),
            workingDays = WorkingWeek.encodeDays(WorkingWeek.parseDays(draft.workingDays)),
            dayStart = WorkingWeek.cleanTime(draft.dayStart) ?: WorkingWeek.DEFAULT_START,
            emailSubjectTemplate = draft.emailSubjectTemplate.trim().ifBlank {
                "Invoice {{invoice_number}} from {{business_name}}"
            },
            emailBodyTemplate = draft.emailBodyTemplate.trim().ifBlank {
                "Hi {{client_name}},\n\nPlease find attached invoice {{invoice_number}} for recent garden work.\n\nTotal due: {{total}}{{due_clause}}.\n\nMany thanks,\n{{business_name}}"
            },
        )
        database.withTransaction {
            settings.upsert(row)
            enqueue(
                label = "Settings update",
                ops = listOf(
                    QueuedOpDto(
                        kind = QueuedOpDto.UPSERT,
                        table = "settings",
                        payload = OfflineJson.encodeToJsonElement(
                            Settings.serializer(),
                            row,
                        ).jsonObject,
                        onConflict = "user_id",
                    ),
                ),
            )
        }
        onQueued()
    }

suspend fun CrmRepository.inviteMember(email: String, name: String?) {
        val uid = userId()
        val member = TeamMember(
            id = UUID.randomUUID().toString(),
            ownerId = uid,
            email = email.trim().lowercase(),
            name = name.clean(),
            role = "staff",
        )
        database.withTransaction {
            team.upsert(member)
            enqueue(
                label = "Invite ${member.email}",
                ops = listOf(
                    QueuedOpDto(
                        kind = QueuedOpDto.INSERT,
                        table = "team_members",
                        payload = OfflineJson.encodeToJsonElement(
                            TeamMember.serializer(),
                            member,
                        ).jsonObject,
                    ),
                ),
            )
        }
        onQueued()
    }

suspend fun CrmRepository.removeMember(id: String) {
        database.withTransaction {
            team.deleteById(id)
            enqueue(
                label = "Remove team member",
                ops = listOf(
                    QueuedOpDto(
                        kind = QueuedOpDto.DELETE,
                        table = "team_members",
                        match = idMatch(id),
                    ),
                ),
            )
        }
        onQueued()
    }

internal suspend fun CrmRepository.workspaceOwnerId(): String =
        client.postgrest.rpc("my_workspace").decodeList<WorkspaceRow>().firstOrNull()?.ownerId
            ?: userId()


/**
 * Clears the "Completed by voice" style notes older versions saved as a visit's
 * description, from visits not yet on a sent invoice, so they stop printing on
 * invoices. Runs after a sync; does nothing once they are gone.
 */
/**
 * Visits linked to an invoice but flagged unbilled (a stale copy saved back
 * over the server's): flag them billed again, so they stop showing as ready
 * to bill and can never go on a second invoice. Returns how many.
 */
suspend fun CrmRepository.repairInvoicedVisits(): Int {
    val known = observeInvoices().first().map { it.id }.toSet()
    val broken = observeVisits().first().filter { !it.billed && it.invoiceId != null && it.invoiceId in known }
    if (broken.isEmpty()) return 0
    database.withTransaction {
        visits.upsertAll(broken.map { it.copy(billed = true, updatedAt = null) })
        enqueue(
            label = "Re-link ${broken.size} invoiced visits",
            ops = broken.map { v ->
                QueuedOpDto(
                    kind = QueuedOpDto.UPDATE,
                    table = "visits",
                    payload = buildJsonObject { put("billed", true) },
                    match = idMatch(v.id),
                )
            },
        )
    }
    onQueued()
    return broken.size
}

suspend fun CrmRepository.clearLoggingNotes(): Int {
    var cleared = 0
    for (visit in observeVisits().first()) {
        val note = visit.description ?: continue
        if (!uk.co.jwgardenservices.crm.domain.InvoiceLines.isLoggingNote(note)) continue
        val invoiceStatus = visit.invoiceId?.let { invoices.findById(it)?.status }
        if (visit.billed && invoiceStatus != "draft") continue
        runCatching {
            saveVisit(
                VisitDraft(
                    id = visit.id,
                    clientId = visit.clientId,
                    visitDate = visit.visitDate,
                    hours = visit.hours,
                    materialsCost = visit.materialsCost,
                    materialsNote = visit.materialsNote,
                    description = null,
                    amount = visit.amount,
                    missed = visit.missed,
                ),
            )
            cleared++
        }
    }
    return cleared
}
