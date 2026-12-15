package uk.co.jwgardenservices.crm.data.repository


// Moving a whole repeating run, split out of CrmRepository.kt. Jobs, visits,
// job tasks and photos live as members of CrmRepository itself: copies of
// those here were never called (Kotlin always picks the member), so a fix
// made here would have done nothing. They were removed; keep one copy.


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
import java.time.temporal.ChronoUnit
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
import uk.co.jwgardenservices.crm.data.model.RebuildInvoiceResult
import uk.co.jwgardenservices.crm.data.model.Quote
import uk.co.jwgardenservices.crm.data.model.QuoteDraft
import uk.co.jwgardenservices.crm.data.model.QuoteItem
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
import uk.co.jwgardenservices.crm.domain.localDateOf
import uk.co.jwgardenservices.crm.domain.parseDate
import uk.co.jwgardenservices.crm.domain.parseTimestamp
import uk.co.jwgardenservices.crm.domain.quoteTotals
import uk.co.jwgardenservices.crm.domain.retimedVisits
import uk.co.jwgardenservices.crm.domain.round2
import uk.co.jwgardenservices.crm.domain.seriesShift
import uk.co.jwgardenservices.crm.domain.step
import uk.co.jwgardenservices.crm.data.offline.OfflineJson
import uk.co.jwgardenservices.crm.data.remote.SupabaseProvider

    /**
     * Drag one visit of a repeating run onto another day and carry the rest of
     * the run with it: this visit and every scheduled one after it shift by
     * the same number of days, each keeping its own time of day. Done and past
     * visits are left alone.
     */
    suspend fun CrmRepository.moveSeriesFrom(jobId: String, newDay: LocalDate) {
        val dragged = jobs.findById(jobId) ?: error("This job no longer exists")
        val seriesId = dragged.seriesId ?: error("This job is not part of a repeating run")
        val draggedStart = parseTimestamp(dragged.startsAt) ?: error("This job has no start time")
        val dayDelta = ChronoUnit.DAYS.between(localDateOf(draggedStart), newDay)
        if (dayDelta == 0L) return

        // Prefer the server's copy of the whole run: the local cache is a
        // bounded window and a long run may extend past it. Offline, fall back
        // to whatever is already cached.
        runCatching {
            fetchAll<ScheduledJob>("scheduled_jobs") {
                filter { eq("series_id", seriesId) }
                order("starts_at", order = Order.ASCENDING)
            }
        }.getOrNull()?.let { remote -> database.withTransaction { jobs.upsertAll(remote) } }

        val rows = jobs.bySeries(seriesId)
        val domainJobs = rows.mapNotNull { row ->
            parseTimestamp(row.startsAt)?.let { starts -> SeriesJob(row.id, starts, row.status) }
        }
        val moves = seriesShift(domainJobs, jobId, dayDelta)
        if (moves.isEmpty()) error("Nothing left to move in this run")

        val byId = rows.associateBy { it.id }
        val updated = moves.mapNotNull { visit ->
            byId[visit.id]?.copy(startsAt = visit.startsAt.toString(), updatedAt = null)
        }
        if (updated.isEmpty()) error("Nothing left to move in this run")

        database.withTransaction {
            jobs.upsertAll(updated)
            enqueue(
                label = "Repeating run moved",
                ops = updated.map { row ->
                    QueuedOpDto(
                        kind = QueuedOpDto.UPDATE,
                        table = "scheduled_jobs",
                        payload = OfflineJson.encodeToJsonElement(
                            ScheduledJob.serializer(),
                            row.copy(createdAt = null, updatedAt = null),
                        ).jsonObject,
                        match = idMatch(row.id),
                    )
                },
            )
        }
        onQueued()
    }

