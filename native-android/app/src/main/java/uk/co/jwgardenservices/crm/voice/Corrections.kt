package uk.co.jwgardenservices.crm.voice

import android.content.Context
import org.json.JSONObject
import java.io.File
import java.util.Locale

/**
 * "No, I meant send it": the owner putting a misread right. Only at the start
 * of a turn, so "log three hours, I mean four" stays the log command it is.
 * Pure, so it is tested.
 */
object Corrections {
    sealed interface Correction {
        /** "No, I meant …": do this instead. */
        data class Redo(val meant: String) : Correction

        /** "That's not what I meant": ask what was. */
        data object AskWhat : Correction
    }

    private val REDO = Regex(
        """^(?:no|nope|nah|sorry)?[, ]*(?:no[, ]+)?(?:i meant|i said|what i meant was|i wanted|i asked you to|i asked)\s+(.+)$""",
    )
    private val ASK = Regex(
        """^(?:no[, ]*)?(?:that's not what i (?:meant|said|asked|wanted)|thats not what i (?:meant|said|asked|wanted)|""" +
            """not what i (?:meant|said|asked)|you misheard|you've misheard|you got that wrong|wrong one|that's wrong|thats wrong)""" +
            """(?:[, ]+(?:josh|mate))?$""",
    )

    fun parse(text: String): Correction? {
        val plain = text.lowercase(Locale.UK).replace("’", "'").replace(Regex("[.!?]"), " ")
            .replace(Regex("\\s+"), " ").trim()
        ASK.find(plain)?.let { return Correction.AskWhat }
        val meant = REDO.find(plain)?.groupValues?.get(1)?.trim()?.trim(',', ' ') ?: return null
        // "I meant it" / "I said yes" are answers, not corrections.
        if (meant.split(' ').size < 2) return null
        return Correction.Redo(meant)
    }
}

/**
 * Sentences the assistant got wrong, as the owner corrected them: kept on the
 * phone (newest 50) for Settings → Testing, so the misreads can be shared and
 * fixed one by one.
 */
object MisreadLog {
    data class Entry(val at: Long, val heard: String, val understoodAs: String, val meant: String)

    private const val MAX = 50
    private fun file(context: Context) = File(context.filesDir, "misreads.jsonl")

    @Synchronized
    fun add(context: Context, heard: String, understoodAs: String, meant: String) {
        runCatching {
            val line = JSONObject()
                .put("at", System.currentTimeMillis())
                .put("heard", heard)
                .put("understoodAs", understoodAs)
                .put("meant", meant)
                .toString()
            val kept = (read(context).map { toJson(it) } + line).takeLast(MAX)
            file(context).writeText(kept.joinToString("\n") + "\n")
        }
    }

    fun read(context: Context): List<Entry> = runCatching {
        val f = file(context)
        if (!f.exists()) return emptyList()
        f.readLines().filter { it.isNotBlank() }.mapNotNull { line ->
            runCatching {
                val o = JSONObject(line)
                Entry(o.getLong("at"), o.getString("heard"), o.getString("understoodAs"), o.getString("meant"))
            }.getOrNull()
        }
    }.getOrDefault(emptyList())

    fun clear(context: Context) {
        runCatching { file(context).delete() }
    }

    /** Plain text for sharing: one misread per paragraph. */
    fun asText(context: Context): String {
        val entries = read(context)
        if (entries.isEmpty()) return "No misreads recorded."
        val format = java.text.SimpleDateFormat("d MMM HH:mm", Locale.UK)
        return "Secretary misreads (${entries.size})\n\n" + entries.reversed().joinToString("\n\n") { e ->
            "${format.format(java.util.Date(e.at))}\nHeard: ${e.heard}\nTook it as: ${e.understoodAs}\nMeant: ${e.meant}"
        }
    }

    private fun toJson(e: Entry): String = JSONObject()
        .put("at", e.at).put("heard", e.heard).put("understoodAs", e.understoodAs).put("meant", e.meant).toString()
}
