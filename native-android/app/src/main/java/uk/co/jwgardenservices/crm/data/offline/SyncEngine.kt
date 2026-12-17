package uk.co.jwgardenservices.crm.data.offline

import io.github.jan.supabase.SupabaseClient
import io.github.jan.supabase.postgrest.from
import io.github.jan.supabase.postgrest.postgrest
import io.github.jan.supabase.postgrest.query.filter.PostgrestFilterBuilder
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.longOrNull
import uk.co.jwgardenservices.crm.data.local.CrmDatabase
import uk.co.jwgardenservices.crm.data.local.QueuedOpDto
import uk.co.jwgardenservices.crm.data.remote.SupabaseProvider

data class SyncResult(
    val synced: Int = 0,
    val refreshed: Boolean = false,
    val offline: Boolean = false,
    val error: String? = null,
)

/**
 * Replays the outbox, then refreshes the local cache.
 *
 * Every step is safe to send twice: an entry is retried whole after a dropped
 * connection, so inserts the server already has are skipped (see
 * [SyncErrors.isDuplicateRow]) and server functions are written to be
 * repeatable (staff_complete_job returns the visit it already made).
 *
 * Ordering is strict and the queue stops at the first network failure, exactly
 * like the web app: a create followed by an update must reach the server in that
 * order. A permanent failure (validation, permissions) parks that one entry as
 * failed so the queue cannot wedge, keeps the change, and reports why. The user
 * can retry or discard it from the app.
 */
class SyncEngine(
    private val database: CrmDatabase,
    private val client: SupabaseClient = SupabaseProvider.client,
    private val refresh: suspend () -> Unit = {},
) {
    private val mutex = Mutex()
    private val outbox = database.outboxDao()

    suspend fun syncNow(): SyncResult = mutex.withLock {
        val flushed = flush()
        if (flushed.offline) {
            return@withLock SyncResult(synced = flushed.synced, offline = true, error = flushed.error)
        }

        var refreshed = false
        var error = flushed.error
        try {
            refresh()
            refreshed = true
        } catch (failure: Exception) {
            if (SyncErrors.isRetryable(failure)) {
                return@withLock SyncResult(
                    synced = flushed.synced,
                    offline = true,
                    error = failure.message ?: flushed.error,
                )
            }
            error = failure.message ?: "Could not refresh from the server"
        }

        SyncResult(
            synced = flushed.synced,
            refreshed = refreshed,
            offline = false,
            error = error,
        )
    }

    private suspend fun flush(): FlushResult {
        var synced = 0
        var lastError: String? = null

        while (true) {
            val entry = outbox.next() ?: break
            try {
                val ops = OfflineJson.decodeFromString<List<QueuedOpDto>>(entry.opsJson)
                try {
                    ops.forEach { execute(it) }
                } catch (conflict: EditConflict) {
                    // Someone changed this record on another device since this phone
                    // last saw it. Nothing is overwritten: the change waits as failed,
                    // without its version check, so Retry keeps this phone's version
                    // and Discard keeps theirs.
                    outbox.replaceOps(
                        entry.id,
                        OfflineJson.encodeToString(
                            kotlinx.serialization.builtins.ListSerializer(QueuedOpDto.serializer()),
                            ops.map { it.copy(ifUpdatedAt = null) },
                        ),
                    )
                    outbox.markFailed(entry.id, conflict.message ?: EditConflict.MESSAGE)
                    lastErrors.value = lastErrors.value + (entry.id to (conflict.message ?: EditConflict.MESSAGE))
                    lastError = "${entry.label}: ${conflict.message}"
                    continue
                }
                outbox.delete(entry.id)
                lastErrors.value = lastErrors.value - entry.id
                synced += 1
            } catch (failure: Exception) {
                val message = failure.message ?: failure.javaClass.simpleName
                lastErrors.value = lastErrors.value + (entry.id to message)
                if (SyncErrors.isRetryable(failure)) {
                    // Offline: everything waits. Online but this one keeps
                    // failing "retryably" (a timeout, a bad gateway): after a
                    // few tries set it aside, so one change can't hold up the
                    // rest — and the refresh — forever.
                    if (!online()) return FlushResult(synced = synced, offline = true, error = message)
                    outbox.bumpAttempts(entry.id)
                    if (entry.attempts + 1 < MAX_TRIES) {
                        return FlushResult(synced = synced, offline = true, error = message)
                    }
                    outbox.markFailed(entry.id, "Kept failing after $MAX_TRIES tries: $message")
                    lastError = "${entry.label}: $message"
                    continue
                }
                val reason = failure.message ?: "could not be saved"
                outbox.markFailed(entry.id, reason)
                lastError = "${entry.label}: $reason"
            }
        }

        return FlushResult(synced = synced, error = lastError)
    }

    /** A working, validated internet connection right now. */
    private fun online(): Boolean = runCatching {
        val context = uk.co.jwgardenservices.crm.data.repository.ServiceLocator.appContext
        val manager = context.getSystemService(android.net.ConnectivityManager::class.java)
        val caps = manager?.getNetworkCapabilities(manager.activeNetwork) ?: return@runCatching false
        caps.hasCapability(android.net.NetworkCapabilities.NET_CAPABILITY_INTERNET) &&
            caps.hasCapability(android.net.NetworkCapabilities.NET_CAPABILITY_VALIDATED)
    }.getOrDefault(false)

    companion object {
        /** Tries, with a working connection, before a change is set aside as failed. */
        const val MAX_TRIES = 5

        /** The last error seen for each waiting change, for the sync screen. */
        val lastErrors = kotlinx.coroutines.flow.MutableStateFlow<Map<String, String>>(emptyMap())
    }

    private suspend fun execute(op: QueuedOpDto) {
        when (op.kind) {
            QueuedOpDto.INSERT -> {
                val payload = op.requirePayload()
                if (payload["id"] != null) {
                    // Replay-safe: rows are made on the phone with their own id, so a
                    // retry after a half-finished sync (the insert reached the server,
                    // the next step didn't) skips the row that's already there and
                    // carries on, instead of failing on the duplicate and leaving the
                    // rest of the change (marking the booking done) unapplied.
                    client.from(op.requireTable()).upsert(payload) {
                        onConflict = "id"
                        ignoreDuplicates = true
                    }
                } else try {
                    client.from(op.requireTable()).insert(payload)
                } catch (failure: Exception) {
                    // A change made of several steps is sent again whole after a
                    // dropped connection, so a row the server already has comes
                    // back as a duplicate of its own id. That step is done: carry on
                    // with the rest instead of parking the whole change as failed.
                    if (!SyncErrors.isDuplicateRow(failure)) throw failure
                }
            }
            QueuedOpDto.UPDATE -> {
                val expected = op.ifUpdatedAt
                if (expected == null) {
                    client.from(op.requireTable()).update(op.requirePayload()) {
                        filter { applyMatch(op.match) }
                    }
                } else {
                    // Only if the row is as this phone last saw it.
                    val changed = client.from(op.requireTable()).update(op.requirePayload()) {
                        select()
                        filter {
                            applyMatch(op.match)
                            eq("updated_at", expected)
                        }
                    }.decodeList<JsonObject>()
                    if (changed.isEmpty()) {
                        val stillThere = client.from(op.requireTable()).select {
                            filter { applyMatch(op.match) }
                        }.decodeList<JsonObject>()
                        throw EditConflict(
                            if (stillThere.isEmpty()) {
                                "This was deleted on another device. Discard to accept that, or Retry to save yours anyway."
                            } else {
                                EditConflict.MESSAGE
                            },
                        )
                    }
                }
            }
            QueuedOpDto.UPSERT -> client.from(op.requireTable()).upsert(op.requirePayload()) {
                op.onConflict?.let { onConflict = it }
            }
            QueuedOpDto.DELETE -> client.from(op.requireTable()).delete {
                filter { applyMatch(op.match) }
            }
            QueuedOpDto.RPC -> client.postgrest.rpc(
                op.fn ?: error("RPC without a function"),
                op.args ?: JsonObject(emptyMap()),
            )
            else -> error("Unknown queue operation: ${op.kind}")
        }
    }

    /** A queued update met a row that changed on another device. */
    class EditConflict(message: String = MESSAGE) : Exception(message) {
        companion object {
            const val MESSAGE =
                "Changed on another device since you edited it here. Retry to keep your version, or Discard to keep theirs."
        }
    }

    private fun PostgrestFilterBuilder.applyMatch(match: JsonObject?) {
        match?.forEach { (column, element) ->
            val primitive = element as? JsonPrimitive ?: return@forEach
            val boolean = primitive.booleanOrNull
            val long = primitive.longOrNull
            val double = primitive.doubleOrNull
            when {
                boolean != null -> eq(column, boolean)
                long != null -> eq(column, long)
                double != null -> eq(column, double)
                else -> eq(column, primitive.content)
            }
        }
    }

    private fun QueuedOpDto.requireTable(): String =
        table ?: error("${kind} operation without a table")

    private fun QueuedOpDto.requirePayload(): JsonObject =
        payload ?: error("${kind} operation without a payload")

    private data class FlushResult(
        val synced: Int = 0,
        val offline: Boolean = false,
        val error: String? = null,
    )
}
