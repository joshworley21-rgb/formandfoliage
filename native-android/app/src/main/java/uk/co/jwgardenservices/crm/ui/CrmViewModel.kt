package uk.co.jwgardenservices.crm.ui

import uk.co.jwgardenservices.crm.ui.common.friendly
import uk.co.jwgardenservices.crm.data.repository.createInvoiceOrHold
import uk.co.jwgardenservices.crm.data.repository.invokeFunction
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import java.time.LocalDate
import java.time.temporal.ChronoUnit
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import uk.co.jwgardenservices.crm.data.local.OutboxEntry
import uk.co.jwgardenservices.crm.data.model.BusinessProfileResult
import uk.co.jwgardenservices.crm.data.model.Client
import uk.co.jwgardenservices.crm.data.model.ClientDraft
import uk.co.jwgardenservices.crm.data.model.CreateInvoiceResult
import uk.co.jwgardenservices.crm.data.model.Enquiry
import uk.co.jwgardenservices.crm.data.model.Invoice
import uk.co.jwgardenservices.crm.data.model.InvoiceEmailEvent
import uk.co.jwgardenservices.crm.data.model.InvoiceItem
import uk.co.jwgardenservices.crm.data.model.JobDraft
import uk.co.jwgardenservices.crm.data.model.JobPhotoWithUrl
import uk.co.jwgardenservices.crm.data.model.JobTask
import uk.co.jwgardenservices.crm.data.model.NewInvoiceInput
import uk.co.jwgardenservices.crm.data.model.Quote
import uk.co.jwgardenservices.crm.data.model.RebuildInvoiceResult
import uk.co.jwgardenservices.crm.data.model.QuoteDraft
import uk.co.jwgardenservices.crm.data.model.RunningCost
import uk.co.jwgardenservices.crm.data.model.RunningCostDraft
import uk.co.jwgardenservices.crm.data.model.QuoteItem
import uk.co.jwgardenservices.crm.data.model.ScheduledJob
import uk.co.jwgardenservices.crm.data.model.SendInvoiceResult
import uk.co.jwgardenservices.crm.data.model.SendQuoteResult
import uk.co.jwgardenservices.crm.data.model.SeriesDraft
import uk.co.jwgardenservices.crm.data.model.SeriesEditInput
import uk.co.jwgardenservices.crm.data.model.Settings
import uk.co.jwgardenservices.crm.data.model.SettingsDraft
import uk.co.jwgardenservices.crm.data.model.TeamMember
import uk.co.jwgardenservices.crm.data.model.Visit
import uk.co.jwgardenservices.crm.data.model.VisitDraft
import uk.co.jwgardenservices.crm.data.offline.SyncEngine
import uk.co.jwgardenservices.crm.data.offline.SyncResult
import uk.co.jwgardenservices.crm.data.repository.*
import uk.co.jwgardenservices.crm.data.repository.ServiceLocator
import uk.co.jwgardenservices.crm.domain.localDate
import uk.co.jwgardenservices.crm.domain.parseTimestamp

data class CrmUiState(
    val clients: List<Client> = emptyList(),
    val visits: List<Visit> = emptyList(),
    val invoices: List<Invoice> = emptyList(),
    val invoiceEmailEvents: List<InvoiceEmailEvent> = emptyList(),
    val team: List<TeamMember> = emptyList(),
    val quotes: List<Quote> = emptyList(),
    val enquiries: List<Enquiry> = emptyList(),
    /** Jobs on the rota (parked ones left out, see [parkedJobs]). */
    val jobs: List<ScheduledJob> = emptyList(),
    /** Visits parked "on hold", waiting for a new date. */
    val parkedJobs: List<ScheduledJob> = emptyList(),
    val runningCosts: List<RunningCost> = emptyList(),
    val settings: Settings? = null,
    val loading: Boolean = true,
    val saving: Boolean = false,
    val pendingWrites: Int = 0,
    val offline: Boolean = false,
    val error: String? = null,
)

/**
 * The screens read one snapshot of the offline cache. Room emits whenever a
 * local write lands or a sync refreshes the tables, so there is no manual
 * refetch after an edit. A background sync started from [init] tops the cache
 * up as soon as the app has signal.
 */
class CrmViewModel(
    private val repository: CrmRepository = ServiceLocator.crmRepository,
    private val syncEngine: SyncEngine = ServiceLocator.syncEngine,
    /** False only in screenshot tests, which run on an in-memory database with no server. */
    autoSync: Boolean = true,
) : ViewModel() {
    private val saving = MutableStateFlow(false)
    private val offline = MutableStateFlow(false)
    private val syncError = MutableStateFlow<String?>(null)
    private val pendingQuote = MutableStateFlow<QuoteDraft?>(null)

    /** Changes the server rejected. They stay queued until retried or discarded. */
    val failedWrites: StateFlow<List<OutboxEntry>> = repository.observeFailedWrites()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    /** Changes still waiting to go up, for the sync screen. */
    val pendingWriteList: StateFlow<List<OutboxEntry>> = repository.observePendingWriteList()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    fun syncNowFromUser() {
        viewModelScope.launch { runCatching { syncNow() } }
    }

    fun retryFailedWrite(id: String? = null) {
        viewModelScope.launch {
            repository.retryFailedWrite(id)
            runCatching { syncEngine.syncNow() }
        }
    }

    fun discardFailedWrite(id: String) {
        viewModelScope.launch {
            repository.discardFailedWrite(id)
            runCatching { syncEngine.syncNow() }
        }
    }

    /** A quote started from an enquiry, waiting for the Quotes screen to open it. */
    val pendingQuoteDraft: StateFlow<QuoteDraft?> = pendingQuote.asStateFlow()

    private val data = combine(
        repository.observeClients(),
        repository.observeVisits(),
        repository.observeInvoices(),
        repository.observeAllJobs(),
        repository.observeSettings(),
    ) { clients, visits, invoices, jobs, settings ->
        Snapshot(clients, visits, invoices, jobs, settings)
    }

    private val dataWithQuotes = combine(
        data,
        repository.observeQuotes(),
        repository.observeEnquiries(),
        repository.observeInvoiceEmailEvents(),
        repository.observeRunningCosts(),
    ) { snapshot, quotes, enquiries, emailEvents, runningCosts ->
        snapshot.copy(
            quotes = quotes,
            enquiries = enquiries,
            invoiceEmailEvents = emailEvents,
            runningCosts = runningCosts,
        )
    }

    private val dataWithTeam = combine(
        dataWithQuotes,
        repository.observeTeam(),
    ) { snapshot, team ->
        snapshot.copy(team = team)
    }

    private val syncStatus = combine(
        repository.observePendingWrites(),
        saving,
        offline,
        syncError,
    ) { pending, isSaving, isOffline, error ->
        SyncStatus(pending, isSaving, isOffline, error)
    }

    val state: StateFlow<CrmUiState> = combine(dataWithTeam, syncStatus) { snapshot, sync ->
        CrmUiState(
            clients = snapshot.clients,
            visits = snapshot.visits,
            invoices = snapshot.invoices,
            invoiceEmailEvents = snapshot.invoiceEmailEvents,
            team = snapshot.team,
            quotes = snapshot.quotes,
            enquiries = snapshot.enquiries,
            jobs = snapshot.jobs.filter { it.status != uk.co.jwgardenservices.crm.data.repository.ON_HOLD },
            parkedJobs = snapshot.jobs.filter { it.status == uk.co.jwgardenservices.crm.data.repository.ON_HOLD },
            runningCosts = snapshot.runningCosts,
            settings = snapshot.settings,
            loading = false,
            saving = sync.saving,
            pendingWrites = sync.pending,
            offline = sync.offline,
            error = sync.error,
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000),
        initialValue = CrmUiState(),
    )

    init {
        if (autoSync) viewModelScope.launch { syncNow() }
    }

    fun refresh() {
        viewModelScope.launch { syncNow() }
    }

    /** For pull to refresh: returns when the sync is done, so the spinner can stop. */
    suspend fun refreshNow() {
        runCatching { syncNow() }
    }

    suspend fun saveClient(draft: ClientDraft, existing: Client?) {
        withSaving {
            if (existing == null) {
                repository.createClient(draft)
            } else {
                repository.updateClient(existing, draft)
            }
        }
    }

    /** A new client added while booking them in; returns the new client's id. */
    suspend fun addClientForBooking(draft: ClientDraft): String =
        withSavingResult { repository.createClient(draft) }

    /** Nicknames the voice assistant answers to; local to this phone. */
    suspend fun voiceAliases(clientId: String): List<String> =
        repository.voiceAliasesFor(clientId)

    suspend fun saveVoiceAliases(clientId: String, aliases: List<String>) {
        withSaving { repository.saveVoiceAliases(clientId, aliases) }
    }

    /** The reminder spoken at this client's next visit; local to this phone. */
    suspend fun nextVisitNote(clientId: String): String? =
        repository.nextVisitNoteFor(clientId)

    suspend fun saveNextVisitNote(clientId: String, note: String) {
        withSaving { repository.saveNextVisitNote(clientId, note) }
    }

    suspend fun deleteClient(id: String) {
        withSaving { repository.deleteClient(id) }
    }

    suspend fun saveVisit(draft: VisitDraft) {
        withSaving { repository.saveVisit(draft) }
    }

    suspend fun deleteVisit(id: String) {
        withSaving { repository.deleteVisit(id) }
    }

    suspend fun saveJob(draft: JobDraft) {
        withSaving { repository.saveJob(draft) }
    }

    suspend fun bookSeries(draft: SeriesDraft) {
        withSaving { repository.bookSeries(draft) }
    }

    suspend fun deleteJob(id: String, wholeSeriesId: String? = null) {
        withSaving { repository.deleteJob(id, wholeSeriesId) }
    }

    suspend fun editSeries(input: SeriesEditInput) {
        withSaving {
            // Get any pending local changes onto the server before reading the
            // run back, so the retime is based on the latest times.
            runCatching { syncEngine.syncNow() }
            repository.editSeries(input)
        }
    }

    suspend fun moveSeriesFrom(jobId: String, newDay: LocalDate) {
        withSaving {
            runCatching { syncEngine.syncNow() }
            repository.moveSeriesFrom(jobId, newDay)
        }
    }

    /** A note from this visit onto the client's next booking; the day it went on, or null. */
    suspend fun noteForNextVisit(clientId: String, note: String): java.time.LocalDate? =
        repository.noteForNextVisit(clientId, note)

    suspend fun completeJobWithVisit(jobId: String, visitId: String) {
        withSaving { repository.completeJobWithVisit(jobId, visitId) }
    }

    suspend fun staffCompleteJob(jobId: String, hours: Double, description: String?) {
        withSaving { repository.staffCompleteJob(jobId, hours, description) }
    }

    fun observeJobTasks(jobId: String): kotlinx.coroutines.flow.Flow<List<JobTask>> =
        repository.observeJobTasks(jobId)

    suspend fun refreshJobTasks(jobId: String) = repository.refreshJobTasks(jobId)

    suspend fun addJobTask(jobId: String, title: String, position: Int) =
        repository.addJobTask(jobId, title, position)

    suspend fun setJobTaskDone(task: JobTask, done: Boolean) =
        repository.setJobTaskDone(task, done)

    suspend fun deleteJobTask(id: String) = repository.deleteJobTask(id)

    suspend fun clientPhotos(clientId: String): List<JobPhotoWithUrl> =
        repository.clientPhotos(clientId)

    suspend fun jobPhotos(jobId: String): List<JobPhotoWithUrl> =
        repository.jobPhotos(jobId)

    suspend fun uploadReceipt(bytes: ByteArray): String = repository.uploadReceipt(bytes)

    suspend fun receiptUrl(path: String): String = repository.receiptUrl(path)

    suspend fun uploadJobPhoto(
        jobId: String,
        bytes: ByteArray,
        mimeType: String,
        extension: String,
    ) = repository.uploadJobPhoto(jobId, bytes, mimeType, extension)

    suspend fun updateJobPhotoCaption(id: String, caption: String?) =
        repository.updateJobPhotoCaption(id, caption)

    suspend fun deleteJobPhoto(id: String, path: String) =
        repository.deleteJobPhoto(id, path)

    suspend fun invoiceItems(invoiceId: String): List<InvoiceItem> =
        repository.invoiceItems(invoiceId)

    suspend fun createInvoice(input: NewInvoiceInput): CreateInvoiceResult =
        withSavingResult {
            // Flush anything waiting first: the refresh after creation must be
            // able to see the server's new invoice.
            runCatching { syncEngine.syncNow() }
            repository.createInvoiceOrHold(input)
        }

    suspend fun recordPayment(invoice: Invoice, pence: Long, request: String) = withSavingResult {
        repository.invokeFunction("invoice-payments", buildJsonObject {
            put("action", "record")
            put("invoiceId", invoice.id)
            put("requestId", request)
            put("expectedPence", Math.round(invoice.balance * 100))
            put("pence", pence)
        })
        syncEngine.syncNow().refreshed
    }

    suspend fun sendInvoice(
        invoiceId: String,
        pdfBase64: String,
        message: String? = null,
        requestId: String = java.util.UUID.randomUUID().toString(),
        reminder: Boolean = false,
    ): SendInvoiceResult = withSavingResult {
        runCatching { syncEngine.syncNow() }
        repository.sendInvoice(invoiceId, pdfBase64, message = message, requestId = requestId, reminder = reminder)
    }

    suspend fun markInvoiceSent(id: String): Boolean = withSavingResult { repository.markInvoiceSent(id) }

    /** A link to the invoice for WhatsApp; syncs first so the server has the invoice. */
    suspend fun invoiceLink(invoiceId: String, pdfBase64: String): String {
        runCatching { syncEngine.syncNow() }
        return repository.invoiceLink(invoiceId, pdfBase64)
    }

    suspend fun markInvoicePaid(id: String) {
        withSaving { repository.markInvoicePaid(id) }
    }

    suspend fun updateInvoiceDraft(id: String, dueDate: String?, notes: String?) {
        withSaving { repository.updateInvoiceDraft(id, dueDate, notes) }
    }

    /** "Plants £62" onto a draft: on its latest visit as materials, then rebuilt. */
    suspend fun addToDraft(id: String, amount: Double, note: String) =
        withSavingResult {
            uk.co.jwgardenservices.crm.data.repository.DraftExtras.addToDraft(
                repository,
                id,
                uk.co.jwgardenservices.crm.data.repository.DraftExtras.Request(amount, note),
            ) { syncEngine.syncNow() }
        }

    suspend fun rebuildInvoice(id: String): RebuildInvoiceResult = withSavingResult {
        runCatching { syncEngine.syncNow() }
        repository.rebuildInvoice(id)
    }

    suspend fun deleteInvoice(id: String) {
        withSaving { repository.deleteInvoice(id) }
    }

    suspend fun quoteItems(quoteId: String): List<QuoteItem> = repository.quoteItems(quoteId)

    suspend fun createQuote(draft: QuoteDraft): String = withSavingResult {
        runCatching { syncEngine.syncNow() }
        repository.createQuote(draft)
    }

    suspend fun updateQuote(id: String, draft: QuoteDraft) {
        withSaving {
            runCatching { syncEngine.syncNow() }
            repository.updateQuote(id, draft)
        }
    }

    suspend fun duplicateQuote(quoteId: String): String = withSavingResult {
        runCatching { syncEngine.syncNow() }
        repository.duplicateQuote(quoteId)
    }

    suspend fun sendQuote(
        quoteId: String,
        message: String? = null,
    ): SendQuoteResult = withSavingResult {
        runCatching { syncEngine.syncNow() }
        repository.sendQuote(quoteId, message)
    }

    suspend fun setQuoteStatus(id: String, status: String) {
        withSaving { repository.setQuoteStatus(id, status) }
    }

    suspend fun deleteQuote(id: String) {
        withSaving { repository.deleteQuote(id) }
    }

    suspend fun updateEnquiryStatus(id: String, status: String) {
        withSaving { repository.updateEnquiryStatus(id, status) }
    }

    suspend fun deleteEnquiry(id: String) {
        withSaving { repository.deleteEnquiry(id) }
    }

    suspend fun convertEnquiry(enquiry: Enquiry): String = withSavingResult {
        repository.convertEnquiryToClient(enquiry)
    }

    fun startQuoteFromEnquiry(enquiry: Enquiry) {
        pendingQuote.value = QuoteDraft(
            clientId = enquiry.clientId,
            enquiryId = enquiry.id,
            contactName = enquiry.name,
            contactEmail = enquiry.email,
            contactPhone = enquiry.phone,
            contactAddress = enquiry.address,
            notes = enquiry.message,
            items = emptyList(),
        )
    }

    fun consumePendingQuote() {
        pendingQuote.value = null
    }

    suspend fun inviteMember(email: String, name: String?) {
        withSaving { repository.inviteMember(email, name) }
    }

    suspend fun removeMember(id: String) {
        withSaving { repository.removeMember(id) }
    }

    suspend fun saveRunningCost(draft: RunningCostDraft, existing: RunningCost? = null) {
        withSaving { repository.saveRunningCost(draft, existing) }
    }

    suspend fun deleteRunningCost(id: String) {
        withSaving { repository.deleteRunningCost(id) }
    }

    suspend fun learnBusinessProfile(url: String): BusinessProfileResult =
        withSavingResult { repository.learnBusinessProfile(url) }

    suspend fun learnBusinessProfileLocally(url: String): BusinessProfileResult =
        withSavingResult { repository.learnBusinessProfileLocally(url) }

    suspend fun saveBusinessKnowledge(profile: String, sourceUrl: String?) {
        withSaving { repository.saveBusinessKnowledge(profile, sourceUrl) }
    }

    suspend fun saveSettings(draft: SettingsDraft) {
        withSaving {
            repository.saveSettings(draft)
            // Flush and refresh so a newly-created settings row brings back its
            // server-generated enquiry key, which the link depends on.
            runCatching { syncEngine.syncNow() }
        }
    }

    private suspend fun syncNow() {
        val result = runCatching { syncEngine.syncNow() }
            .getOrElse { SyncResult(error = it.friendly("Could not sync")) }
        offline.value = result.offline
        syncError.value = result.error
        if (!result.offline) {
            runCatching { repository.reconcileLocalInvoices() }
            runCatching { repository.reconcileLocalQuotes() }
            runCatching { repository.clearLoggingNotes() }
            runCatching { repository.repairInvoicedVisits() }
            runCatching { repository.syncLogo() }
        }
    }

    private suspend fun withSaving(block: suspend () -> Unit) {
        withSavingResult { block() }
    }

    private suspend fun <T> withSavingResult(block: suspend () -> T): T {
        saving.value = true
        return try {
            block()
        } finally {
            saving.value = false
        }
    }

    private data class Snapshot(
        val clients: List<Client>,
        val visits: List<Visit>,
        val invoices: List<Invoice>,
        val jobs: List<ScheduledJob>,
        val settings: Settings?,
        val quotes: List<Quote> = emptyList(),
        val enquiries: List<Enquiry> = emptyList(),
        val invoiceEmailEvents: List<InvoiceEmailEvent> = emptyList(),
        val runningCosts: List<RunningCost> = emptyList(),
        val team: List<TeamMember> = emptyList(),
    )

    private data class SyncStatus(
        val pending: Int,
        val saving: Boolean,
        val offline: Boolean,
        val error: String?,
    )
}

/** Jobs on a given local day, earliest first. */
fun List<ScheduledJob>.onDay(day: LocalDate): List<ScheduledJob> = filter {
    parseTimestamp(it.startsAt)?.localDate() == day
}.sortedBy { it.startsAt }

/** Whole days between two dates, for "x days over" labels. */
fun daysBetween(from: LocalDate, to: LocalDate): Long = ChronoUnit.DAYS.between(from, to)
