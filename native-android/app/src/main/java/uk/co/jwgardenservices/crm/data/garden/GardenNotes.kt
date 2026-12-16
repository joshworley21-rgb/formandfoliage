package uk.co.jwgardenservices.crm.data.garden

import android.content.SharedPreferences
import io.github.jan.supabase.postgrest.from
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import uk.co.jwgardenservices.crm.data.local.QueuedOpDto
import uk.co.jwgardenservices.crm.data.remote.SupabaseProvider
import uk.co.jwgardenservices.crm.data.repository.ServiceLocator
import java.time.Instant
import java.util.UUID

/**
 * The garden and equipment log, kept on the phone for speed and offline use,
 * and on the server (garden_notes) so a lost or replaced phone loses nothing.
 *
 * Each entry has its own id, made once on the phone, so uploading it twice
 * (a retry, or the first upgrade run twice) can never make two. Edits go up
 * through the offline queue like everything else; opening the log pulls the
 * server's copy and merges it, newest change winning.
 */
object GardenNotes {
    @Serializable
    data class Entry(
        val id: String = "",
        /** The client's id, or "" for equipment. */
        val client: String = "",
        val note: String = "",
        /** When it was noted, yyyy-MM-dd. */
        val date: String = "",
        /** Next due, yyyy-MM-dd, or "". */
        val due: String = "",
        val done: Boolean = false,
        /** When this phone last changed it (ISO instant); "" for entries from the server. */
        val changedAt: String = "",
        /** Already queued for upload since the last change. */
        val queued: Boolean = false,
    )

    @Serializable
    data class ServerRow(
        val id: String,
        @SerialName("client_id") val clientId: String? = null,
        val note: String,
        @SerialName("noted_on") val notedOn: String,
        @SerialName("due_on") val dueOn: String? = null,
        val done: Boolean = false,
        @SerialName("updated_at") val updatedAt: String? = null,
    )

    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }
    private val listSerializer = ListSerializer(Entry.serializer())

    fun decode(raw: String?): List<Entry> =
        runCatching { json.decodeFromString(listSerializer, raw ?: "[]") }.getOrDefault(emptyList())

    fun encode(entries: List<Entry>): String = json.encodeToString(listSerializer, entries)

    /**
     * Gives every entry an id. Entries saved before the log synced have none;
     * they get one now, once, and are marked as changed so they go up.
     */
    fun withIds(entries: List<Entry>, now: Instant, newId: () -> String = { UUID.randomUUID().toString() }): List<Entry> =
        entries.map { e ->
            if (e.id.isNotBlank()) e else e.copy(id = newId(), changedAt = now.toString(), queued = false)
        }

    /**
     * The phone's log merged with the server's. A row on both keeps whichever
     * changed last; a row only on the phone is kept (it's waiting to go up);
     * a row only on the server is added (from another phone, or a restore).
     */
    fun merge(local: List<Entry>, server: List<ServerRow>): List<Entry> {
        val remote = server.associateBy { it.id }
        val out = local.map { mine ->
            val theirs = remote[mine.id] ?: return@map mine
            val theirsAt = theirs.updatedAt?.let { runCatching { Instant.parse(it.replace("+00:00", "Z")) }.getOrNull() }
            val mineAt = mine.changedAt.takeIf { it.isNotBlank() }?.let { runCatching { Instant.parse(it) }.getOrNull() }
            if (mineAt != null && (theirsAt == null || mineAt.isAfter(theirsAt))) mine else fromServer(theirs)
        }.toMutableList()
        val known = local.map { it.id }.toSet()
        server.filter { it.id !in known }.forEach { out += fromServer(it) }
        return out.sortedBy { it.date }
    }

    private fun fromServer(row: ServerRow) = Entry(
        id = row.id,
        client = row.clientId.orEmpty(),
        note = row.note,
        date = row.notedOn,
        due = row.dueOn.orEmpty(),
        done = row.done,
        changedAt = "",
        queued = false,
    )

    /** Entries changed on this phone and not yet queued for upload. */
    fun toUpload(entries: List<Entry>): List<Entry> = entries.filter { it.changedAt.isNotBlank() && !it.queued }

    fun payload(entry: Entry): JsonObject = buildJsonObject {
        put("id", entry.id)
        put("client_id", entry.client.ifBlank { null }?.let { JsonPrimitive(it) } ?: JsonNull)
        put("note", entry.note)
        put("noted_on", entry.date)
        put("due_on", entry.due.ifBlank { null }?.let { JsonPrimitive(it) } ?: JsonNull)
        put("done", entry.done)
    }

    // ---------------------------------------------------------------------
    // On the phone
    // ---------------------------------------------------------------------

    fun load(prefs: SharedPreferences): List<Entry> = decode(prefs.getString("log", "[]"))

    /** Saves the log, keeping the previous one for Undo, and queues what changed. */
    suspend fun save(prefs: SharedPreferences, entries: List<Entry>, keepUndo: Boolean = true) {
        val previous = prefs.getString("log", "[]")
        val ready = queueChanges(withIds(entries, Instant.now()))
        prefs.edit().apply {
            if (keepUndo) putString("undo", previous)
            putString("log", encode(ready))
        }.apply()
    }

    /** Puts each changed entry in the offline queue (an upsert by id) and marks it queued. */
    private suspend fun queueChanges(entries: List<Entry>): List<Entry> {
        val pending = toUpload(entries)
        if (pending.isEmpty()) return entries
        ServiceLocator.crmRepository.enqueue(
            label = if (pending.size == 1) "Garden log" else "Garden log (${pending.size})",
            ops = pending.map { e ->
                QueuedOpDto(kind = QueuedOpDto.UPSERT, table = "garden_notes", payload = payload(e), onConflict = "id")
            },
        )
        ServiceLocator.crmRepository.onQueued()
        val ids = pending.map { it.id }.toSet()
        return entries.map { if (it.id in ids) it.copy(queued = true) else it }
    }

    /**
     * Brings the phone's log and the server's together: entries from before
     * the log synced get ids and go up, and anything on the server that this
     * phone doesn't have (a new phone, another device) comes down. Returns the
     * merged log, or null when the server couldn't be reached (the phone's copy
     * stands, and changes stay queued).
     */
    suspend fun sync(prefs: SharedPreferences): List<Entry>? {
        val local = withIds(load(prefs), Instant.now())
        val server = runCatching {
            SupabaseProvider.client.from("garden_notes").select().decodeList<ServerRow>()
        }.getOrNull()
        val merged = if (server != null) merge(local, server) else local
        val ready = queueChanges(merged)
        prefs.edit().putString("log", encode(ready)).apply()
        return if (server != null) ready else null
    }

    /**
     * Puts back the log as it was before the last change. Entries the undo
     * removes are deleted on the server too; entries it changes back go up again.
     */
    suspend fun undo(prefs: SharedPreferences): List<Entry> {
        val current = load(prefs)
        val previous = decode(prefs.getString("undo", "[]"))
        val now = Instant.now().toString()
        val restoredIds = previous.map { it.id }.toSet()
        val removed = current.filter { it.id.isNotBlank() && it.id !in restoredIds }
        if (removed.isNotEmpty()) {
            ServiceLocator.crmRepository.enqueue(
                label = "Garden log undo",
                ops = removed.map { e ->
                    QueuedOpDto(kind = QueuedOpDto.DELETE, table = "garden_notes", match = buildJsonObject { put("id", e.id) })
                },
            )
        }
        val currentById = current.associateBy { it.id }
        val restored = previous.map { e -> if (currentById[e.id] != e) e.copy(changedAt = now, queued = false) else e }
        val ready = queueChanges(withIds(restored, Instant.now()))
        prefs.edit().remove("undo").putString("log", encode(ready)).apply()
        return ready
    }

    /** A new entry, marked as changed on this phone. */
    fun newEntry(client: String, note: String, date: String, due: String): Entry = Entry(
        id = UUID.randomUUID().toString(),
        client = client,
        note = note.trim(),
        date = date,
        due = due.trim(),
        done = false,
        changedAt = Instant.now().toString(),
        queued = false,
    )

    fun completed(entry: Entry): Entry = entry.copy(done = true, changedAt = Instant.now().toString(), queued = false)
}
