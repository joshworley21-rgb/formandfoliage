package uk.co.jwgardenservices.crm.voice

import kotlinx.coroutines.flow.first
import uk.co.jwgardenservices.crm.data.repository.ServiceLocator

/**
 * Takes customers out of anything sent to a free cloud model. Free OpenRouter
 * providers may keep prompts or train on them, and a spoken question can carry
 * a client's name, phone number or address ("what hedge suits Mrs Patel at
 * 12 Mill Lane, HP22 5AB?"). The web answer never needs them, so they go:
 * names become "the customer", contact details a placeholder, and a full
 * postcode keeps only its district (HP22), which is enough for local advice.
 */
object CloudRedactor {
    private val EMAIL = Regex("""[\w.+-]+@[\w-]+(?:\.[\w-]+)+""")
    private val PHONE = Regex("""(?<!\w)(?:\+44\s?\(?0?\)?\s?|0)\d(?:[\s-]?\d){8,9}(?!\d)""")
    private val POSTCODE = Regex("""\b([A-Z]{1,2}\d[A-Z\d]?)\s*\d[A-Z]{2}\b""", RegexOption.IGNORE_CASE)
    private val STREET = Regex(
        """\b\d+[a-zA-Z]?,?\s+(?:[A-Z][a-z']+\s+){1,3}""" +
            """(?:Road|Rd|Street|St|Lane|Ln|Close|Avenue|Ave|Way|Drive|Dr|Crescent|Place|Gardens|""" +
            """Court|Grove|Hill|Rise|View|Green|Mews|Row|Walk|Terrace|Square|End|Park)\b""",
    )
    private const val CUSTOMER = "the customer"

    /** [names] are the people to take out: clients' full names, surnames and greeting names. */
    fun redact(text: String, names: Collection<String>): String {
        var out = text
        out = EMAIL.replace(out, "[email]")
        out = STREET.replace(out, "[address]")
        out = POSTCODE.replace(out) { it.groupValues[1].uppercase() }
        out = PHONE.replace(out, "[phone]")
        // Longest first, so "Louisa Patel" goes before "Patel" and leaves no half name.
        for (name in names.map { it.trim() }.filter { it.length >= 3 }.distinct().sortedByDescending { it.length }) {
            val pattern = Regex(
                """(?:\b(?:Mr|Mrs|Ms|Miss|Dr)\.?\s+)?\b${Regex.escape(name)}\b(?:'s)?""",
            )
            out = pattern.replace(out) { if (it.value.endsWith("'s")) "$CUSTOMER's" else CUSTOMER }
        }
        return out
    }

    /**
     * Words that identify a client: each full name and greeting name, and the
     * surname of each full name. A first name alone is left, since many are also plants
     * (Rose, Holly, Heather) and the question would lose its meaning.
     */
    fun namesOf(fullNames: Collection<String>, greetingNames: Collection<String>): Set<String> {
        val out = LinkedHashSet<String>()
        for (raw in greetingNames) raw.trim().takeIf { it.isNotBlank() }?.let { out += it }
        for (raw in fullNames) {
            val name = raw.trim()
            if (name.isBlank()) continue
            out += name
            val words = name.split(Regex("""\s+""")).filter { it.isNotBlank() }
            // A capitalised surname of a real name: "Patel" from "Louisa Patel".
            val last = words.lastOrNull()
            if (words.size >= 2 && last != null && last.first().isUpperCase() && last.lowercase() !in COMMON_WORDS) {
                out += last
            }
        }
        return out
    }

    private val COMMON_WORDS = setOf("and", "the", "ltd", "limited", "plc", "llp", "estate", "farm", "house")

    @Volatile
    private var cached: Pair<Long, Set<String>>? = null

    /** The clients' names from the phone's own database, kept for a few minutes. */
    suspend fun clientNames(): Set<String> {
        val now = System.currentTimeMillis()
        cached?.let { (at, names) -> if (now - at < 5 * 60_000L) return names }
        val names = runCatching {
            val clients = ServiceLocator.crmRepository.observeClients().first()
            namesOf(clients.map { it.name }, clients.mapNotNull { it.greetingName })
        }.getOrDefault(emptySet())
        cached = now to names
        return names
    }
}
