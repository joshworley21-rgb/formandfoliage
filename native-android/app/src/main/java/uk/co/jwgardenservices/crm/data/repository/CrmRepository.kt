package uk.co.jwgardenservices.crm.data.repository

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
import kotlinx.coroutines.flow.map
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
import uk.co.jwgardenservices.crm.data.model.ClientVisitNote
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
import uk.co.jwgardenservices.crm.data.model.RebuildInvoiceResult
import uk.co.jwgardenservices.crm.data.model.Quote
import uk.co.jwgardenservices.crm.data.model.QuoteDraft
import uk.co.jwgardenservices.crm.data.model.QuoteItem
import uk.co.jwgardenservices.crm.data.model.RunningCost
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
import uk.co.jwgardenservices.crm.data.model.VoiceAlias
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

private const val PAGE_SIZE = 1000L

/** A booked visit taken off the rota without a new date yet. */
const val ON_HOLD = "on_hold"

/**
 * Offline-first CRM data.
 *
 * Reads come from Room, so the screens paint from the last synced snapshot and
 * keep working without signal. Writes update Room immediately and enqueue a
 * batch of operations in the outbox; [SyncEngine] replays them when the network
 * returns. This is the native counterpart of the web app's React Query cache
 * plus `offline-queue.ts`.
 */
class CrmRepository(
    internal val database: CrmDatabase,
    internal val client: SupabaseClient = SupabaseProvider.client,
    internal val onQueued: () -> Unit = {},
) {
    internal val clients = database.clientDao()
    internal val enquiries = database.enquiryDao()
    internal val team = database.teamMemberDao()
    internal val jobTasks = database.jobTaskDao()
    internal val visits = database.visitDao()
    internal val jobs = database.scheduledJobDao()
    internal val invoices = database.invoiceDao()
    internal val invoiceLines = database.invoiceItemDao()
    internal val emailEvents = database.invoiceEmailEventDao()
    internal val quotes = database.quoteDao()
    internal val quoteLines = database.quoteItemDao()
    internal val runningCosts = database.runningCostDao()
    internal val settings = database.settingsDao()
    internal val outbox = database.outboxDao()

    fun observeClients(): Flow<List<Client>> = clients.observeAll()
    fun observeVisits(): Flow<List<Visit>> = visits.observeAll()
    fun observeInvoices(): Flow<List<Invoice>> = invoices.observeAll()
    /** Jobs on the rota: everything but visits parked "on hold". */
    fun observeJobs(): Flow<List<ScheduledJob>> = jobs.observeAll().map { all -> all.filter { it.status != ON_HOLD } }

    /** Every job, parked ones included. */
    fun observeAllJobs(): Flow<List<ScheduledJob>> = jobs.observeAll()
    fun observeSettings(): Flow<Settings?> = settings.observe()
    fun observePendingWrites(): Flow<Int> = outbox.observeCount()
    fun observeFailedWrites(): Flow<List<OutboxEntry>> = outbox.observeFailed()
    fun observePendingWriteList(): Flow<List<OutboxEntry>> = outbox.observePending()
    suspend fun unsyncedWriteCount(): Int = outbox.totalCount()
    suspend fun retryFailedWrite(id: String?) {
        if (id == null) outbox.retryAll() else outbox.retry(id)
    }
    suspend fun discardFailedWrite(id: String) = outbox.delete(id)
    fun observeQuotes(): Flow<List<Quote>> = quotes.observeAll()
    fun observeRunningCosts(): Flow<List<RunningCost>> = runningCosts.observeAll()
    fun observeEnquiries(): Flow<List<Enquiry>> = enquiries.observeAll()
    fun observeInvoiceEmailEvents(): Flow<List<InvoiceEmailEvent>> = emailEvents.observeAll()
    fun observeTeam(): Flow<List<TeamMember>> = team.observeAll()
    fun observeJobTasks(jobId: String): Flow<List<JobTask>> = jobTasks.observeByJob(jobId)

    internal suspend fun userId(): String =
        client.auth.currentUserOrNull()?.id ?: error("Not signed in")

    /**
     * Pull the server's current state into Room.
     *
     * Never runs while the outbox has work: a snapshot taken before a queued
     * edit has reached Supabase would overwrite that edit locally and it would
     * silently disappear from the screen.
     */

    /**
     * Supabase caps a single response (1,000 rows by default), so anything that
     * can grow is read page by page. Every caller orders by a stable column and
     * `id` is added last so pages never overlap or skip rows.
     */
    internal suspend inline fun <reified T : Any> fetchAll(
        table: String,
        crossinline configure: PostgrestRequestBuilder.() -> Unit = {},
    ): List<T> {
        val all = mutableListOf<T>()
        var start = 0L
        while (true) {
            val page = client.from(table).select {
                configure()
                order("id", order = Order.ASCENDING)
                range(start, start + PAGE_SIZE - 1)
            }.decodeList<T>()
            all += page
            if (page.size < PAGE_SIZE) return all
            start += PAGE_SIZE
        }
    }

    suspend fun refreshAll(role: String = "owner") {
        // Signed out: nothing to pull, and no workspace to pull it for.
        if (client.auth.currentUserOrNull() == null) return
        if (outbox.pendingCount() > 0) return

        val uid = userId()
        val zone = ZoneId.systemDefault()
        val today = LocalDate.now(zone)
        // Back to the start of the tax year (or 30 days, if that is earlier):
        // a run booked from a past date — 18 September — must show its earlier
        // visits too, not just the ones from last month on.
        val taxYearStart = uk.co.jwgardenservices.crm.domain.ukTaxYearContaining(today).start
        val from = minOf(today.minusDays(30), taxYearStart).atStartOfDay(zone).toInstant()
        // A year ahead: enough to cover a repeating run being retimed, while
        // still bounded.
        val to = today.plusDays(365).atStartOfDay(zone).toInstant()

        if (role == "staff") {
            val staffSnapshot = coroutineScope {
                val staffClients = async {
                    client.postgrest.rpc("staff_clients").decodeList<StaffClientRow>()
                }
                val jobRows = async {
                    fetchAll<ScheduledJob>("scheduled_jobs") {
                        filter {
                            gte("starts_at", from.toString())
                            lte("starts_at", to.toString())
                        }
                        order("starts_at", order = Order.ASCENDING)
                }
                }
                staffClients.await() to jobRows.await()
            }
            val rows = staffSnapshot.first.map { row ->
                Client(
                    id = row.id,
                    userId = uid,
                    name = row.name,
                    address = row.address,
                    notes = row.notes,
                    billingMode = "hourly",
                    hourlyRate = 0.0,
                    fixedPrice = 0.0,
                    active = true,
                )
            }
            database.withTransaction {
                // Staff must not keep any owner-only data cached on the device.
                visits.clear()
                invoices.clear()
                invoiceLines.clear()
                settings.clear()
                quotes.clear()
                quoteLines.clear()
                runningCosts.clear()
                enquiries.clear()
                emailEvents.clear()
                team.clear()

                clients.clear()
                clients.upsertAll(rows)
                jobs.clear()
                jobs.upsertAll(staffSnapshot.second)
            }
            return
        }

        val snapshot = coroutineScope {
            val clients = async {
                fetchAll<Client>("clients") {
                    order("name", order = Order.ASCENDING)
                }
            }
            val visits = async {
                fetchAll<Visit>("visits") {
                    order("visit_date", order = Order.DESCENDING)
                }
            }
            val invoices = async {
                fetchAll<Invoice>("invoices") {
                    order("issue_date", order = Order.DESCENDING)
                    order("created_at", order = Order.DESCENDING)
                }
            }
            val invoiceLines = async {
                fetchAll<InvoiceItem>("invoice_items") {
                    order("item_date", order = Order.ASCENDING)
                }
            }
            val quoteRows = async {
                fetchAll<Quote>("quotes") {
                    order("created_at", order = Order.DESCENDING)
                }
            }
            val quoteItemRows = async {
                fetchAll<QuoteItem>("quote_items") {
                    order("sort_order", order = Order.ASCENDING)
                }
            }
            val enquiryRows = async {
                fetchAll<Enquiry>("enquiries") {
                    order("created_at", order = Order.DESCENDING)
                }
            }
            val emailEventRows = async {
                fetchAll<InvoiceEmailEvent>("invoice_email_events") {
                    order("created_at", order = Order.DESCENDING)
                }
            }
            val teamRows = async {
                client.from("team_members").select {
                    order("created_at", order = Order.ASCENDING)
                }.decodeList<TeamMember>()
            }
            val jobs = async {
                fetchAll<ScheduledJob>("scheduled_jobs") {
                    filter {
                        gte("starts_at", from.toString())
                        lte("starts_at", to.toString())
                    }
                    order("starts_at", order = Order.ASCENDING)
                }
            }
            val settingsRow = async {
                client.from("settings").select {
                    filter { eq("user_id", uid) }
                }.decodeList<Settings>().firstOrNull()
            }
            // The running-costs table arrived after the first shipped build.
            // If the migration has not been applied yet, a missing table must
            // not stop clients, visits and invoices refreshing — but the rows
            // already on the phone must not be wiped either.
            val costRows = async {
                val rows = runCatching {
                    fetchAll<RunningCost>("running_costs") {
                        order("category", order = Order.ASCENDING)
                    }
                }.getOrNull()
                (rows ?: emptyList<RunningCost>()) to (rows != null)
            }
            val costs = costRows.await()
            Snapshot(
                clients = clients.await(),
                visits = visits.await(),
                invoices = invoices.await(),
                invoiceItems = invoiceLines.await(),
                quotes = quoteRows.await(),
                quoteItems = quoteItemRows.await(),
                runningCosts = costs.first,
                runningCostsAvailable = costs.second,
                enquiries = enquiryRows.await(),
                invoiceEmailEvents = emailEventRows.await(),
                team = teamRows.await(),
                jobs = jobs.await(),
                settings = settingsRow.await(),
            )
        }

        database.withTransaction {
            // A write may have been queued while the server calls were in
            // flight. If so, leave the cache alone: applying the older snapshot
            // now would make that edit vanish from the screen until the next
            // sync round-trip.
            if (outbox.pendingCount() > 0) return@withTransaction

            // Drafts made with no signal exist only here until they are promoted
            // through the server; a refresh must not wipe them first.
            val localInvoices = invoices.localOnly()
            val localInvoiceLines = localInvoices.flatMap { invoiceLines.forInvoice(it.id) }
            val localQuotes = quotes.localOnly()
            val localQuoteLines = localQuotes.flatMap { quoteLines.forQuote(it.id) }
            val localVisitBilling = localInvoices.map { it.id }.toSet()
            val stillBilledLocally = visits.allNow().filter { it.invoiceId in localVisitBilling }

            clients.clear()
            clients.upsertAll(snapshot.clients)
            visits.clear()
            visits.upsertAll(snapshot.visits)
            // Visits on an offline draft stay marked billed, so they aren't billed twice.
            if (stillBilledLocally.isNotEmpty()) {
                val ids = stillBilledLocally.associateBy { it.id }
                visits.upsertAll(snapshot.visits.mapNotNull { v -> ids[v.id]?.let { local -> v.copy(billed = true, invoiceId = local.invoiceId) } })
            }
            invoices.clear()
            invoices.upsertAll(snapshot.invoices + localInvoices)
            invoiceLines.clear()
            invoiceLines.upsertAll(snapshot.invoiceItems + localInvoiceLines)
            quotes.clear()
            quotes.upsertAll(snapshot.quotes + localQuotes)
            quoteLines.clear()
            quoteLines.upsertAll(snapshot.quoteItems + localQuoteLines)
            if (snapshot.runningCostsAvailable) {
                runningCosts.clear()
                runningCosts.upsertAll(snapshot.runningCosts)
            }
            enquiries.clear()
            enquiries.upsertAll(snapshot.enquiries)
            emailEvents.clear()
            emailEvents.upsertAll(snapshot.invoiceEmailEvents)
            team.clear()
            team.upsertAll(snapshot.team)
            jobs.clear()
            jobs.upsertAll(snapshot.jobs)
            settings.clear()
            snapshot.settings?.let { settings.upsert(it) }
        }
    }

    /** Signing out must not leave the previous account's records on the device. */
    suspend fun clearLocalCache() {
        database.withTransaction {
            clients.clear()
            visits.clear()
            jobs.clear()
            invoices.clear()
            runningCosts.clear()
            settings.clear()
            jobTasks.clear()
            outbox.clear()
        }
    }

    /** Adds the client (queued for the server) and returns its id. */
    suspend fun createClient(draft: ClientDraft): String {
        val row = draft.toClient(id = UUID.randomUUID().toString(), userId = userId())
        database.withTransaction {
            clients.upsert(row)
            enqueue(
                label = "New client \"${row.name}\"",
                ops = listOf(
                    QueuedOpDto(
                        kind = QueuedOpDto.INSERT,
                        table = "clients",
                        payload = OfflineJson.encodeToJsonElement(Client.serializer(), row).jsonObject,
                    ),
                ),
            )
        }
        onQueued()
        return row.id
    }

    suspend fun updateClient(existing: Client, draft: ClientDraft) {
        val row = existing.copy(
            userId = userId(),
            name = draft.name.trim(),
            address = draft.address.clean(),
            phone = draft.phone.clean(),
            email = draft.email.clean(),
            notes = draft.notes.clean(),
            billingMode = draft.billingMode,
            hourlyRate = draft.hourlyRate,
            fixedPrice = draft.fixedPrice,
            paymentReminders = draft.paymentReminders,
            greetingName = draft.greetingName.clean(),
            // Null means the caller didn't touch it (voice, quick edits): keep it.
            // Blank clears it, sent as "" because sync leaves nulls out.
            preferredStart = if (draft.preferredStart == null) {
                existing.preferredStart
            } else {
                WorkingWeek.cleanTime(draft.preferredStart) ?: ""
            },
            updatedAt = null,
        )
        database.withTransaction {
            clients.upsert(row)
            val payload = OfflineJson.encodeToJsonElement(
                Client.serializer(),
                row.copy(createdAt = null, updatedAt = null),
            ).jsonObject
            enqueue(
                label = "Client \"${row.name}\" update",
                ops = listOf(
                    QueuedOpDto(
                        kind = QueuedOpDto.UPDATE,
                        table = "clients",
                        payload = payload,
                        match = idMatch(row.id),
                        ifUpdatedAt = existing.updatedAt,
                    ),
                ),
            )
        }
        onQueued()
    }

    suspend fun deleteClient(id: String) {
        database.withTransaction {
            clients.deleteById(id)
            // The server cascades these; do the same locally so the UI does not
            // keep showing rows for a client that has gone.
            visits.deleteByClient(id)
            jobs.deleteByClient(id)
            invoices.deleteByClient(id)
            enqueue(
                label = "Delete client",
                ops = listOf(
                    QueuedOpDto(
                        kind = QueuedOpDto.DELETE,
                        table = "clients",
                        match = idMatch(id),
                    ),
                ),
            )
        }
        onQueued()
    }

    suspend fun client(id: String): Client? = clients.findById(id)

    suspend fun getSettings(): Settings? = settings.get()

    // --- voice aliases (local only, never synced) -------------------------

    suspend fun voiceAliasesFor(clientId: String): List<String> =
        database.voiceAliasDao().forClient(clientId).map { it.alias }

    /** All aliases with the client they belong to, for recogniser biasing. */
    suspend fun allVoiceAliases(): List<Pair<String, String>> =
        database.voiceAliasDao().all().map { it.clientId to it.alias }

    /** Replace a client's nicknames wholesale; the editor sends the full set. */
    suspend fun saveVoiceAliases(clientId: String, aliases: List<String>) {
        val dao = database.voiceAliasDao()
        dao.deleteForClient(clientId)
        val rows = aliases
            .map { it.trim().lowercase() }
            .filter { it.length >= 3 }
            .distinct()
            .take(12)
            .map { VoiceAlias(id = UUID.randomUUID().toString(), clientId = clientId, alias = it) }
        if (rows.isNotEmpty()) dao.upsertAll(rows)
    }

    /** The reminder the owner wants raised at this client's next visit. */
    suspend fun nextVisitNoteFor(clientId: String): String? =
        database.clientVisitNoteDao().forClient(clientId)?.note

    /** One note per client; a new one replaces the old. Blank clears it. */
    suspend fun saveNextVisitNote(clientId: String, note: String) {
        val dao = database.clientVisitNoteDao()
        val clean = note.trim()
        if (clean.isEmpty()) {
            dao.deleteForClient(clientId)
        } else {
            dao.upsert(
                ClientVisitNote(
                    clientId = clientId,
                    note = clean.take(200),
                    updatedAt = Instant.now().toString(),
                ),
            )
        }
    }

    /**
     * A note from this visit for the client's next booking ("check the ties"),
     * added to that job's notes so it shows on the next-visit card. Only the
     * notes column is sent, so nothing else about the booking is touched.
     * Returns the day of that booking, or null when nothing is booked.
     */
    suspend fun noteForNextVisit(clientId: String, note: String, after: java.time.Instant = java.time.Instant.now()): java.time.LocalDate? {
        val text = note.trim().takeIf { it.isNotEmpty() } ?: return null
        val next = jobs.scheduledForClient(clientId)
            .mapNotNull { job -> uk.co.jwgardenservices.crm.domain.parseTimestamp(job.startsAt)?.let { job to it } }
            .filter { (_, starts) -> starts.isAfter(after) }
            .minByOrNull { (_, starts) -> starts }
            ?: return null
        val (job, starts) = next
        val stamp = java.time.LocalDate.now(java.time.ZoneId.of("Europe/London"))
            .format(java.time.format.DateTimeFormatter.ofPattern("d MMM", java.util.Locale.UK))
        val line = "From $stamp: $text"
        val notes = listOfNotNull(job.notes?.trim()?.ifBlank { null }, line).joinToString("\n")
        val updated = job.copy(notes = notes, updatedAt = null)
        database.withTransaction {
            jobs.upsert(updated)
            enqueue(
                label = "Note for next visit",
                ops = listOf(
                    QueuedOpDto(
                        kind = QueuedOpDto.UPDATE,
                        table = "scheduled_jobs",
                        payload = buildJsonObject { put("notes", notes) },
                        match = idMatch(job.id),
                    ),
                ),
            )
        }
        onQueued()
        return starts.atZone(java.time.ZoneId.of("Europe/London")).toLocalDate()
    }

    /**
     * Undo a voice "mark done": the job goes back to scheduled with its
     * visit link cleared. Any hours already logged stay as unbilled work.
     */
    suspend fun reopenJob(jobId: String) {
        val job = jobs.findById(jobId) ?: return
        val updated = job.copy(status = "scheduled", visitId = null, updatedAt = null)
        database.withTransaction {
            jobs.upsert(updated)
            enqueue(
                label = "Job reopened",
                ops = listOf(
                    QueuedOpDto(
                        kind = QueuedOpDto.UPDATE,
                        table = "scheduled_jobs",
                        payload = OfflineJson.encodeToJsonElement(
                            ScheduledJob.serializer(),
                            updated.copy(createdAt = null, updatedAt = null),
                        ).jsonObject,
                        match = idMatch(jobId),
                    ),
                ),
            )
        }
        onQueued()
    }

    /**
     * The voice undo for a logged visit: remove it, and reopen whichever job
     * it completed, so "log two hours and mark it done" followed by "undo"
     * restores both sides instead of leaving a done job with a dead link.
     */
    suspend fun deleteVoiceVisit(id: String) {
        val completedJob = observeJobs().first().firstOrNull { it.visitId == id }
        deleteVisit(id)
        if (completedJob != null && completedJob.status != "scheduled") {
            reopenJob(completedJob.id)
        }
    }

    /**
     * Invoices need the Edge Function for server-side numbering and line
     * generation, so this is the one write that genuinely needs signal. The
     * error is surfaced rather than queued: a draft with a guessed number
     * would have to be reconciled later.
     */
    suspend fun refreshJobTasks(jobId: String) {
        val rows = runCatching {
            client.from("job_tasks").select {
                filter { eq("job_id", jobId) }
                order("position", order = Order.ASCENDING)
                order("created_at", order = Order.ASCENDING)
            }.decodeList<JobTask>()
        }.getOrNull() ?: return
        database.withTransaction {
            jobTasks.deleteByJob(jobId)
            jobTasks.upsertAll(rows)
        }
    }

    suspend fun addJobTask(jobId: String, title: String, position: Int) {
        val row = JobTask(
            id = UUID.randomUUID().toString(),
            userId = workspaceOwnerId(),
            jobId = jobId,
            title = title.trim(),
            position = position,
        )
        database.withTransaction {
            jobTasks.upsert(row)
            enqueue(
                label = "Add job task",
                ops = listOf(
                    QueuedOpDto(
                        kind = QueuedOpDto.INSERT,
                        table = "job_tasks",
                        payload = OfflineJson.encodeToJsonElement(
                            JobTask.serializer(),
                            row,
                        ).jsonObject,
                    ),
                ),
            )
        }
        onQueued()
    }

    suspend fun setJobTaskDone(task: JobTask, done: Boolean) {
        database.withTransaction {
            jobTasks.upsert(task.copy(done = done))
            enqueue(
                label = "Job task",
                ops = listOf(
                    QueuedOpDto(
                        kind = QueuedOpDto.UPDATE,
                        table = "job_tasks",
                        payload = buildJsonObject { put("done", done) },
                        match = idMatch(task.id),
                    ),
                ),
            )
        }
        onQueued()
    }

    suspend fun deleteJobTask(id: String) {
        database.withTransaction {
            jobTasks.deleteById(id)
            enqueue(
                label = "Delete job task",
                ops = listOf(
                    QueuedOpDto(
                        kind = QueuedOpDto.DELETE,
                        table = "job_tasks",
                        match = idMatch(id),
                    ),
                ),
            )
        }
        onQueued()
    }

    /** Recent photos across every job for one client, for the photo history. */
    suspend fun clientPhotos(clientId: String, limit: Long = 24): List<JobPhotoWithUrl> {
        val jobIds = jobs.observeAll().first()
            .filter { it.clientId == clientId }
            .map { it.id }
        if (jobIds.isEmpty()) return emptyList()
        val rows = client.from("job_photos").select {
            filter { isIn("job_id", jobIds) }
            order("created_at", order = Order.DESCENDING)
            limit(limit)
        }.decodeList<JobPhoto>()
        return rows.map { photo ->
            val url = runCatching {
                client.storage.from("job-photos").createSignedUrl(photo.storagePath, 3600.seconds)
            }.getOrNull()
            JobPhotoWithUrl(photo, url)
        }
    }

    suspend fun jobPhotos(jobId: String): List<JobPhotoWithUrl> {
        val rows = client.from("job_photos").select {
            filter { eq("job_id", jobId) }
            order("created_at", order = Order.DESCENDING)
        }.decodeList<JobPhoto>()
        return rows.map { photo ->
            val url = runCatching {
                client.storage.from("job-photos").createSignedUrl(photo.storagePath, 3600.seconds)
            }.getOrNull()
            JobPhotoWithUrl(photo, url)
        }
    }

    /** A receipt photo, stored beside the job photos; returns its storage path. Needs signal. */
    suspend fun uploadReceipt(bytes: ByteArray): String {
        val owner = workspaceOwnerId()
        val path = "$owner/receipts/${UUID.randomUUID()}.jpg"
        try {
            client.storage.from("job-photos").upload(path, bytes) {
                upsert = false
                contentType = ContentType.parse("image/jpeg")
            }
        } catch (failure: IOException) {
            throw IllegalStateException("Adding a receipt needs a connection. Try again when you have signal.", failure)
        }
        return path
    }

    /** A link to look at a receipt for the next hour. */
    suspend fun receiptUrl(path: String): String =
        client.storage.from("job-photos").createSignedUrl(path, 3600.seconds)

    suspend fun uploadJobPhoto(
        jobId: String,
        bytes: ByteArray,
        mimeType: String,
        extension: String,
        caption: String? = null,
    ) {
        val owner = workspaceOwnerId()
        val path = "$owner/$jobId/${UUID.randomUUID()}.$extension"
        try {
            client.storage.from("job-photos").upload(path, bytes) {
                upsert = false
                contentType = ContentType.parse(mimeType)
            }
        } catch (failure: IOException) {
            throw IllegalStateException(
                "Adding a photo needs a connection. Try again when you have signal.",
                failure,
            )
        }
        val row = JobPhoto(
            id = UUID.randomUUID().toString(),
            userId = owner,
            jobId = jobId,
            storagePath = path,
            caption = caption.clean(),
        )
        client.from("job_photos").insert(row)
    }

    suspend fun updateJobPhotoCaption(id: String, caption: String?) {
        val cleaned = caption.clean()
        client.from("job_photos").update(
            buildJsonObject {
                if (cleaned == null) put("caption", JsonNull) else put("caption", cleaned)
            },
        ) {
            filter { eq("id", id) }
        }
    }

    suspend fun deleteJobPhoto(id: String, path: String) {
        client.storage.from("job-photos").delete(listOf(path))
        client.from("job_photos").delete {
            filter { eq("id", id) }
        }
    }

    suspend fun saveVisit(draft: VisitDraft): String {
        val uid = userId()
        val id = draft.id ?: UUID.randomUUID().toString()
        val existing = draft.id?.let { visits.findById(it) }

        // A visit on a sent invoice is not a working document; the invoice keeps
        // its own copy of the money. A draft invoice may still be corrected.
        val invoiceStatus = existing?.invoiceId?.let { invoices.findById(it)?.status }
        val locked = existing?.billed == true && invoiceStatus != "draft"

        val row = Visit(
            id = id,
            userId = uid,
            clientId = if (locked) existing!!.clientId else draft.clientId,
            visitDate = if (locked) existing!!.visitDate else draft.visitDate,
            hours = if (locked) existing!!.hours else if (draft.missed) 0.0 else draft.hours,
            description = draft.description.clean(),
            materialsCost = if (locked) {
                existing!!.materialsCost
            } else if (draft.missed) {
                0.0
            } else {
                draft.materialsCost
            },
            materialsNote = if (locked) {
                existing!!.materialsNote
            } else if (draft.missed) {
                null
            } else {
                draft.materialsNote.clean()
            },
            amount = if (locked) existing!!.amount else if (draft.missed) 0.0 else round2(draft.amount),
            // On an invoice is billed, whatever this copy's flag says: a stale
            // "false" saved back would let the visit be invoiced twice.
            billed = existing?.billed == true || existing?.invoiceId != null,
            invoiceId = existing?.invoiceId,
            missed = if (locked) existing!!.missed else draft.missed,
            receiptPath = when {
                draft.receiptPath == null -> existing?.receiptPath
                draft.receiptPath.isBlank() -> null
                else -> draft.receiptPath
            },
            createdAt = existing?.createdAt,
            updatedAt = null,
        )

        database.withTransaction {
            visits.upsert(row)

            val ops = mutableListOf<QueuedOpDto>()
            val payload = OfflineJson.encodeToJsonElement(
                Visit.serializer(),
                row.copy(createdAt = null, updatedAt = null),
            ).jsonObject
            ops += if (existing == null) {
                QueuedOpDto(kind = QueuedOpDto.INSERT, table = "visits", payload = payload)
            } else {
                QueuedOpDto(
                    kind = QueuedOpDto.UPDATE,
                    table = "visits",
                    payload = payload,
                    match = idMatch(id),
                    ifUpdatedAt = existing.updatedAt,
                )
            }

            draft.completesJobId?.let { jobId ->
                jobs.findById(jobId)?.let { job ->
                    val updatedJob = job.copy(
                        status = draft.jobOutcome,
                        visitId = id,
                        updatedAt = null,
                    )
                    jobs.upsert(updatedJob)
                    ops += QueuedOpDto(
                        kind = QueuedOpDto.UPDATE,
                        table = "scheduled_jobs",
                        payload = OfflineJson.encodeToJsonElement(
                            ScheduledJob.serializer(),
                            updatedJob.copy(createdAt = null, updatedAt = null),
                        ).jsonObject,
                        match = idMatch(jobId),
                    )
                }
            }

            enqueue(
                label = if (existing == null) "New visit" else "Visit update",
                ops = ops,
            )
        }
        onQueued()
        return id
    }

    suspend fun deleteVisit(id: String) {
        val existing = visits.findById(id) ?: return
        if (existing.billed) error("This visit is on an invoice and cannot be deleted")
        database.withTransaction {
            visits.deleteById(id)
            enqueue(
                label = "Delete visit",
                ops = listOf(
                    QueuedOpDto(
                        kind = QueuedOpDto.DELETE,
                        table = "visits",
                        match = idMatch(id),
                    ),
                ),
            )
        }
        onQueued()
    }

    suspend fun saveJob(draft: JobDraft) {
        val uid = userId()
        val day = parseDate(draft.date) ?: error("Date is invalid")
        val startsAt = runCatching { atTime(day, draft.time) }
            .getOrElse { error("Time must be HH:mm") }
            .toString()
        val existing = draft.id?.let { jobs.findById(it) }
        val duration = draft.durationMinutes.coerceIn(15, 24 * 60)

        val row = ScheduledJob(
            id = draft.id ?: UUID.randomUUID().toString(),
            userId = uid,
            clientId = draft.clientId,
            seriesId = existing?.seriesId,
            startsAt = startsAt,
            durationMinutes = duration,
            status = draft.status ?: existing?.status ?: "scheduled",
            notes = draft.notes.clean(),
            visitId = existing?.visitId,
            createdAt = existing?.createdAt,
            updatedAt = null,
        )

        database.withTransaction {
            jobs.upsert(row)
            val payload = OfflineJson.encodeToJsonElement(
                ScheduledJob.serializer(),
                row.copy(createdAt = null, updatedAt = null),
            ).jsonObject
            enqueue(
                label = if (existing == null) "New job" else "Job update",
                ops = listOf(
                    if (existing == null) {
                        QueuedOpDto(
                            kind = QueuedOpDto.INSERT,
                            table = "scheduled_jobs",
                            payload = payload,
                        )
                    } else {
                        QueuedOpDto(
                            kind = QueuedOpDto.UPDATE,
                            table = "scheduled_jobs",
                            payload = payload,
                            match = idMatch(row.id),
                            ifUpdatedAt = existing.updatedAt,
                        )
                    },
                ),
            )
        }
        onQueued()
    }

    /**
     * A repeating run is booked as real jobs up front, exactly like the web app:
     * the series row is only a tag that makes "edit/delete the whole run" possible.
     */
    suspend fun bookSeries(draft: SeriesDraft) {
        val count = draft.occurrences.coerceIn(1, 60)
        if (count == 1) {
            saveJob(
                JobDraft(
                    clientId = draft.clientId,
                    date = draft.date,
                    time = draft.time,
                    durationMinutes = draft.durationMinutes,
                    notes = draft.notes,
                ),
            )
            return
        }

        val uid = userId()
        val day = parseDate(draft.date) ?: error("Date is invalid")
        val duration = draft.durationMinutes.coerceIn(15, 24 * 60)
        val notes = draft.notes.clean()
        val seriesId = UUID.randomUUID().toString()

        val seriesPayload = buildJsonObject {
            put("id", seriesId)
            put("user_id", uid)
            put("client_id", draft.clientId)
            put("frequency", draft.frequency.wire)
            put("start_date", draft.date)
            put("start_time", draft.time)
            put("duration_minutes", duration)
            notes?.let { put("notes", it) }
            put("active", true)
        }

        val rows = (0 until count).map { index ->
            ScheduledJob(
                id = UUID.randomUUID().toString(),
                userId = uid,
                clientId = draft.clientId,
                seriesId = seriesId,
                startsAt = atTime(step(day, draft.frequency, index), draft.time).toString(),
                durationMinutes = duration,
                status = "scheduled",
                notes = notes,
            )
        }

        database.withTransaction {
            jobs.upsertAll(rows)
            val ops = mutableListOf(
                QueuedOpDto(
                    kind = QueuedOpDto.INSERT,
                    table = "job_series",
                    payload = seriesPayload,
                ),
            )
            rows.forEach { row ->
                ops += QueuedOpDto(
                    kind = QueuedOpDto.INSERT,
                    table = "scheduled_jobs",
                    payload = OfflineJson.encodeToJsonElement(
                        ScheduledJob.serializer(),
                        row.copy(createdAt = null, updatedAt = null),
                    ).jsonObject,
                )
            }
            enqueue(label = "$count jobs booked", ops = ops)
        }
        onQueued()
    }

    /**
     * Move every remaining visit in a run at once, optionally changing its
     * rhythm. Completed and past visits are left alone: they are the record of
     * what happened, not a plan.
     */
    suspend fun editSeries(input: SeriesEditInput) {
        // Prefer the server's copy of the whole run: the local cache is a
        // bounded window and a long run may extend past it. Offline, fall back
        // to whatever is already cached.
        runCatching {
            fetchAll<ScheduledJob>("scheduled_jobs") {
                filter { eq("series_id", input.seriesId) }
                order("starts_at", order = Order.ASCENDING)
                }
        }.getOrNull()?.let { remote ->
            database.withTransaction { jobs.upsertAll(remote) }
        }

        val rows = jobs.bySeries(input.seriesId)
        if (rows.isEmpty()) error("This repeating run has no visits")

        val domainJobs = rows.mapNotNull { row ->
            parseTimestamp(row.startsAt)?.let { starts -> SeriesJob(row.id, starts, row.status) }
        }
        val editable = editableVisits(domainJobs, Instant.now())
        if (editable.isEmpty()) error("Nothing left to move in this run")

        val byId = rows.associateBy { it.id }
        val duration = input.durationMinutes.coerceIn(15, 24 * 60)
        val notes = input.notes.clean()
        val updated = if (input.weekday != null) {
            // The whole run to another day: only the dates move.
            val shifted = uk.co.jwgardenservices.crm.domain.shiftedToWeekday(editable, input.weekday, java.time.LocalDate.now())
            if (input.alsoRetime) {
                // New day and new time/length/notes in one go (one fetch, one write).
                val zone = java.time.ZoneId.systemDefault()
                val clock = runCatching { java.time.LocalTime.parse(input.startTime) }.getOrNull()
                shifted.mapNotNull { visit ->
                    val day = visit.startsAt.atZone(zone).toLocalDate()
                    val at = clock?.let { day.atTime(it).atZone(zone).toInstant() } ?: visit.startsAt
                    byId[visit.id]?.copy(startsAt = at.toString(), durationMinutes = duration, notes = notes, updatedAt = null)
                }
            } else {
                shifted.mapNotNull { visit -> byId[visit.id]?.copy(startsAt = visit.startsAt.toString(), updatedAt = null) }
            }
        } else {
            val retimed = retimedVisits(
                visits = editable,
                startTime = input.startTime,
                // Ignored when not respacing; the first visit's own day is kept.
                frequency = input.frequency ?: Frequency.WEEKLY,
                respace = input.frequency != null,
            )
            retimed.mapNotNull { visit ->
                byId[visit.id]?.copy(
                    startsAt = visit.startsAt.toString(),
                    durationMinutes = duration,
                    notes = notes,
                    updatedAt = null,
                )
            }
        }
        if (updated.isEmpty()) error("Nothing left to move in this run")

        database.withTransaction {
            jobs.upsertAll(updated)
            val ops = updated.map { row ->
                QueuedOpDto(
                    kind = QueuedOpDto.UPDATE,
                    table = "scheduled_jobs",
                    payload = OfflineJson.encodeToJsonElement(
                        ScheduledJob.serializer(),
                        row.copy(createdAt = null, updatedAt = null),
                    ).jsonObject,
                    match = idMatch(row.id),
                )
            }.toMutableList()
            // A day move leaves the run's own time, length and notes as they are.
            if (input.weekday == null || input.alsoRetime) ops += QueuedOpDto(
                kind = QueuedOpDto.UPDATE,
                table = "job_series",
                payload = buildJsonObject {
                    put("start_time", input.startTime)
                    put("duration_minutes", duration)
                    putNullable("notes", notes)
                    input.frequency?.let { put("frequency", it.wire) }
                },
                match = idMatch(input.seriesId),
            )
            enqueue(label = "Series update", ops = ops)
        }
        onQueued()
    }

    suspend fun deleteJob(id: String, wholeSeriesId: String? = null) {
        database.withTransaction {
            if (wholeSeriesId != null) {
                jobs.deleteScheduledBySeries(wholeSeriesId)
                enqueue(
                    label = "Delete repeating run",
                    ops = listOf(
                        QueuedOpDto(
                            kind = QueuedOpDto.DELETE,
                            table = "scheduled_jobs",
                            match = buildJsonObject {
                                put("series_id", wholeSeriesId)
                                put("status", "scheduled")
                            },
                        ),
                        QueuedOpDto(
                            kind = QueuedOpDto.UPDATE,
                            table = "job_series",
                            payload = buildJsonObject { put("active", false) },
                            match = idMatch(wholeSeriesId),
                        ),
                    ),
                )
            } else {
                jobs.deleteById(id)
                enqueue(
                    label = "Delete job",
                    ops = listOf(
                        QueuedOpDto(
                            kind = QueuedOpDto.DELETE,
                            table = "scheduled_jobs",
                            match = idMatch(id),
                        ),
                    ),
                )
            }
        }
        onQueued()
    }

    /** Mark a job done against a visit that was already logged for that day. */
    /** Staff completion is priced and recorded by the server. */
    suspend fun staffCompleteJob(jobId: String, hours: Double, description: String?) {
        database.withTransaction {
            jobs.findById(jobId)?.let { job ->
                jobs.upsert(job.copy(status = "done", updatedAt = null))
            }
            enqueue(
                label = "Job completed",
                ops = listOf(
                    QueuedOpDto(
                        kind = QueuedOpDto.RPC,
                        fn = "staff_complete_job",
                        args = buildJsonObject {
                            put("_job_id", jobId)
                            put("_hours", hours)
                            description.clean()?.let { put("_description", it) }
                        },
                    ),
                ),
            )
        }
        onQueued()
    }

    suspend fun completeJobWithVisit(jobId: String, visitId: String, status: String = "done") {
        val job = jobs.findById(jobId) ?: return
        val updated = job.copy(status = status, visitId = visitId, updatedAt = null)
        database.withTransaction {
            jobs.upsert(updated)
            enqueue(
                label = "Job completed",
                ops = listOf(
                    QueuedOpDto(
                        kind = QueuedOpDto.UPDATE,
                        table = "scheduled_jobs",
                        payload = OfflineJson.encodeToJsonElement(
                            ScheduledJob.serializer(),
                            updated.copy(createdAt = null, updatedAt = null),
                        ).jsonObject,
                        match = idMatch(jobId),
                    ),
                ),
            )
        }
        onQueued()
    }
    internal suspend fun enqueue(label: String, ops: List<QueuedOpDto>) {
        outbox.insert(
            OutboxEntry(
                id = UUID.randomUUID().toString(),
                label = label,
                createdAt = System.currentTimeMillis(),
                opsJson = OfflineJson.encodeToString(ops),
            ),
        )
    }

    internal fun ClientDraft.toClient(id: String, userId: String) = Client(
        id = id,
        userId = userId,
        name = name.trim(),
        address = address.clean(),
        phone = phone.clean(),
        email = email.clean(),
        notes = notes.clean(),
        billingMode = billingMode,
        hourlyRate = hourlyRate,
        fixedPrice = fixedPrice,
        paymentReminders = paymentReminders,
        greetingName = greetingName.clean(),
        preferredStart = WorkingWeek.cleanTime(preferredStart),
    )

    internal fun idMatch(id: String) = buildJsonObject { put("id", id) }

    private data class Snapshot(
        val clients: List<Client>,
        val visits: List<Visit>,
        val invoices: List<Invoice>,
        val invoiceItems: List<InvoiceItem>,
        val quotes: List<Quote>,
        val quoteItems: List<QuoteItem>,
        val runningCosts: List<RunningCost>,
        val runningCostsAvailable: Boolean = true,
        val enquiries: List<Enquiry>,
        val invoiceEmailEvents: List<InvoiceEmailEvent>,
        val team: List<TeamMember>,
        val jobs: List<ScheduledJob>,
        val settings: Settings?,
    )
}

internal fun String?.clean(): String? = this?.trim()?.ifBlank { null }
