package uk.co.jwgardenservices.crm.voice

/**
 * Which remembered notes go into a chat prompt, and how "remember …" is said.
 *
 * The prompt only has room for a handful of notes, so the ones that share words
 * with the question or the last few messages come first (a note about Mrs Smith
 * when Mrs Smith is asked about), then the newest, so a note made a minute ago
 * can be used straight away.
 */
object MemoryRecall {

    const val MAX_IN_PROMPT = 8

    private val STOP_WORDS = setOf(
        "the", "a", "an", "and", "or", "but", "to", "of", "in", "on", "at", "for", "with",
        "is", "are", "was", "were", "be", "been", "it", "its", "that", "this", "these", "those",
        "i", "me", "my", "we", "our", "you", "your", "he", "she", "they", "them", "his", "her",
        "do", "does", "did", "have", "has", "had", "what", "when", "where", "who", "how", "why",
        "can", "could", "will", "would", "should", "about", "any", "some", "all", "not", "no",
        "yes", "from", "up", "out", "so", "if", "then", "than", "there", "here", "just", "get",
        "got", "tell", "know", "remember", "much", "many", "mrs", "mr", "ms", "miss",
    )

    /** Lower-case words worth matching on: no short words, no filler. */
    fun words(text: String): Set<String> = Regex("[a-z0-9']+")
        .findAll(text.lowercase())
        .map { it.value.trim('\'').removeSuffix("'s") }
        .filter { it.length >= 3 && it !in STOP_WORDS }
        // "Smiths" and "Smith", "hedges" and "hedge" should meet.
        .map { if (it.length > 4 && it.endsWith("s") && !it.endsWith("ss")) it.dropLast(1) else it }
        .toSet()

    /**
     * Up to [max] notes for the prompt: those sharing words with [question]
     * (counted twice) or [recent] first, the newest breaking ties, then the
     * newest of the rest. [facts] is oldest first, as stored.
     */
    fun pick(facts: List<String>, question: String, recent: List<String> = emptyList(), max: Int = MAX_IN_PROMPT): List<String> {
        if (facts.size <= max) return facts
        val asked = words(question)
        val around = recent.flatMap { words(it) }.toSet()
        val scored = facts.mapIndexed { index, fact ->
            val mine = words(fact)
            val score = 2 * mine.count { it in asked } + mine.count { it in around }
            Triple(fact, score, index)
        }
        return scored
            .sortedWith(compareByDescending<Triple<String, Int, Int>> { it.second }.thenByDescending { it.third })
            .take(max)
            // Back in the order they were told, which reads more naturally.
            .sortedBy { it.third }
            .map { it.first }
    }

    /** Notes about [topic] for "what do you remember about the Smiths?". */
    fun about(facts: List<String>, topic: String): List<String> {
        val wanted = words(topic)
        if (wanted.isEmpty()) return facts
        return facts.filter { fact -> words(fact).any { it in wanted } }
    }

    // "Note 3 hours at the Smiths" logs work, so the looser phrasings need "that".
    private val REMEMBER = Regex(
        "^\\s*(?:please\\s+|can you\\s+|could you\\s+)?" +
            "(?:remember(?:\\s+that)?|(?:make a note|don't forget|do not forget|keep in mind)\\s+that)" +
            "[:,]?\\s+(.+?)[.!]?\\s*$",
        RegexOption.IGNORE_CASE,
    )

    private val RECALL_ABOUT = Regex(
        "^\\s*what (?:do|did) (?:you|i) (?:remember|tell you|note|say)(?: down)? (?:about|on|for) (.+?)\\??\\s*$",
        RegexOption.IGNORE_CASE,
    )

    /** The note in "remember that …", "make a note that …", "don't forget …"; null otherwise. */
    fun noteIn(text: String): String? {
        // "What do you remember?" is a question, not a note.
        if (text.trim().endsWith("?")) return null
        val note = REMEMBER.find(text)?.groupValues?.get(1)?.trim() ?: return null
        // "Can you remember what the gate code is" asks rather than tells.
        if (note.substringBefore(' ').lowercase() in QUESTION_WORDS) return null
        return note.takeIf { it.split(Regex("\\s+")).size >= 2 }
    }

    private val QUESTION_WORDS = setOf("what", "when", "where", "who", "whose", "which", "how", "why", "if", "whether")

    /** The topic in "what do you remember about …?"; null otherwise. */
    fun recallTopic(text: String): String? =
        RECALL_ABOUT.find(text)?.groupValues?.get(1)?.trim()?.takeIf { it.isNotBlank() }
}
