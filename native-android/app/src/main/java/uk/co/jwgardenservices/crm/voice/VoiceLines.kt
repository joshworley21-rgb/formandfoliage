package uk.co.jwgardenservices.crm.voice

import kotlin.random.Random

/**
 * Spoken-variation helper.
 *
 * Saying "Logged three hours for Smiths, £90." in the exact same cadence
 * every time breaks the phone-call illusion, so the common replies have a
 * small pool of phrasings. [pick] rotates through the pool and avoids the
 * immediately previous line, which spaces repeats out without any randomness
 * to reproduce.
 */
object VoiceLines {
    /**
     * The owner's first name. Resolved from the user's profile/session by the
     * assistant service; the fallback keeps the greeting human before that
     * first call.
     */
    @Volatile
    private var ownerName: String = "Josh"

    val OWNER_NAME: String
        get() = ownerName

    private val recent = ArrayDeque<String>()

    /** Called once the signed-in profile is available. */
    fun setOwnerName(value: String?) {
        val clean = value?.trim()?.takeIf { it.isNotEmpty() } ?: "Josh"
        ownerName = clean.replaceFirstChar { it.uppercase() }
    }

    /** Random, avoiding the immediately previous line when there is a choice. */
    fun pick(vararg options: String): String {
        if (options.isEmpty()) return ""
        if (options.size == 1) return options[0]
        val fresh = options.filterNot { it == recent.lastOrNull() }
        val choice = (fresh.ifEmpty { options.toList() }).random(Random.Default)
        recent.addLast(choice)
        while (recent.size > 8) recent.removeFirst()
        return choice
    }

    /** True roughly once in [oneIn], for occasional conversational colour. */
    fun chance(oneIn: Int): Boolean = oneIn > 0 && Random.Default.nextInt(oneIn) == 0

    /** "Morning", "Afternoon" or "Evening" for [hour]. */
    fun partOfDay(hour: Int = java.time.LocalTime.now().hour): String = when (hour) {
        in 4..11 -> "Morning"
        in 12..17 -> "Afternoon"
        else -> "Evening"
    }

    /** The opening line of a fresh call, right for the time of day. */
    fun pickup(hour: Int = java.time.LocalTime.now().hour): String {
        val part = partOfDay(hour)
        return pick(
            "$part $OWNER_NAME — what do you need?",
            "$part $OWNER_NAME, how's it going?",
            "Hi $OWNER_NAME, what's first?",
            "Hello $OWNER_NAME. What can I do for you?",
            "Hiya $OWNER_NAME — go on.",
            when (part) {
                "Morning" -> "Morning $OWNER_NAME. Ready for the day?"
                "Afternoon" -> "Hi $OWNER_NAME, how's the day treating you?"
                else -> "Evening $OWNER_NAME — still at it?"
            },
        )
    }

    /** A second or later call today: no fresh hello, as a person would. */
    fun pickupAgain(): String = pick(
        "Hi again, $OWNER_NAME — what's next?",
        "Back again — go on.",
        "Hello again. What do you need?",
        "Yep, $OWNER_NAME — what's up?",
        "Hiya — what else?",
    )

    /**
     * The day's first call: a hello and today's picture in one breath
     * ("Morning Josh. You've got Simon first at nine, and one more today.").
     */
    fun briefingGreeting(briefing: String, hour: Int = java.time.LocalTime.now().hour): String {
        val hello = "${partOfDay(hour)} $OWNER_NAME."
        val ask = if (briefing.trimEnd().endsWith("?")) "" else " " + pick("What's first?", "What do you need?", "Where are we starting?")
        return "$hello $briefing$ask"
    }

    /**
     * A remark after work is logged, now and then, the way someone keeping your
     * books might: how the day is going, or that it is the last one. Null most
     * of the time, so it stays a pleasant surprise rather than a script.
     */
    fun afterWork(visitsToday: Int, jobsLeftToday: Int, weekTakings: Double, roll: Int = Random.Default.nextInt(3)): String? {
        if (roll != 0) return null
        return when {
            visitsToday >= 1 && jobsLeftToday == 0 -> pick(
                "That's you done for today.",
                "Last one today — nice work.",
                "That's the day done. Get the kettle on.",
            )
            visitsToday >= 3 -> pick(
                "That's $visitsToday today — busy one.",
                "$visitsToday down today. Keeping you busy.",
            )
            weekTakings >= 100 -> pick(
                "That's ${"£%,.0f".format(weekTakings)} for the week so far.",
                "Week's on ${"£%,.0f".format(weekTakings)} now.",
            )
            else -> null
        }
    }

    /**
     * Not understood, said the way a person on a phone would: name the bit
     * that did come through ("I got Simon, but lost the rest"), and change
     * the ask when it keeps happening rather than repeating the same line.
     * [misses] counts misunderstandings in a row, starting at 1.
     */
    fun didntCatch(heard: String, misses: Int, clientNames: List<String> = emptyList()): String {
        val caught = caughtWord(heard, clientNames)
        return when {
            misses >= 3 -> pick(
                "I'm really struggling to hear you. Try it short — like \"what's on tomorrow\" or \"log two hours at Simon's\".",
                "Still not getting it, sorry. Keep it short for me — say help if you want the list.",
            )
            misses == 2 -> pick(
                "Sorry, the line's a bit rough. One more time, nice and slow?",
                "Still didn't get that — say it again for me, bit slower?",
                "Sorry, you broke up a bit there. Once more?",
            )
            caught != null -> pick(
                "I got $caught, but lost the rest — go on?",
                "Sorry — $caught, and then what?",
                "Caught $caught but not the rest. Say it again?",
            )
            else -> pick(
                "Sorry, I didn't catch that — say it again?",
                "I didn't quite get that one. Go on?",
                "Say that once more for me?",
            )
        }
    }

    private val TITLES = setOf("mr", "mrs", "ms", "miss", "dr")

    /** Ordinary words that open replies; after "Yep Josh," they go lower case. Names stay. */
    private val SENTENCE_OPENERS = setOf(
        "it's", "it", "that's", "that", "there's", "there", "the", "this", "these", "those", "done", "sorted",
        "nothing", "no", "yes", "you", "your", "you've", "you're", "we", "opened", "sent", "left", "added",
        "all", "right", "okay", "ok", "now", "next", "today", "tomorrow", "one", "two", "draft", "in",
    )

    /** [text] carrying on after a lead-in: its first word lower-cased if it's an ordinary word. */
    fun continueSentence(text: String): String {
        val first = text.substringBefore(' ')
        return if (first.lowercase().trimEnd(',', '.', '—', '-') in SENTENCE_OPENERS) {
            text.replaceFirstChar { it.lowercase() }
        } else {
            text
        }
    }

    /**
     * Call a client what the owner just called them: asked about "Simon",
     * the reply says "Simon", not "Simon Price"; "Mrs Jones" for Jane Jones.
     * Only names written out in full in [reply] are shortened, and only to
     * a form the owner actually said in [heard].
     */
    fun mirrorNames(reply: String, heard: String, clientNames: List<String>): String {
        val said = " " + heard.lowercase().replace(Regex("[^a-z' ]"), " ").replace(Regex("\\s+"), " ") + " "
        var out = reply
        for (name in clientNames.sortedByDescending { it.length }) {
            val parts = name.trim().split(Regex("\\s+"))
            if (parts.size < 2 || !out.contains(name)) continue
            // "Louisa and George" is two people: never cut it down to one of them.
            if (Regex("""\b(and|&)\b|&""", RegexOption.IGNORE_CASE).containsMatchIn(name)) continue
            if (said.contains(" ${name.lowercase()} ")) continue
            val first = parts.first()
            val last = parts.last()
            val forms = buildList {
                if (first.lowercase().trimEnd('.') !in TITLES && first.length >= 3) add(first)
                TITLES.forEach { add("${it.replaceFirstChar { c -> c.uppercase() }} $last") }
            }
            val chosen = forms.firstOrNull { said.contains(" ${it.lowercase()} ") || said.contains(" ${it.lowercase()}'s ") } ?: continue
            out = out.replace(name, chosen)
        }
        return out
    }

    /** A quiet moment after a question about [topic]. */
    fun stillThinking(topic: String): String = pick(
        "Still thinking about $topic?",
        "No rush on $topic — take your time.",
        "Want a minute on $topic?",
    )

    private val DAY_WORDS = Regex(
        """\b(today|tomorrow|yesterday|monday|tuesday|wednesday|thursday|friday|saturday|sunday|next week|this week)\b""",
        RegexOption.IGNORE_CASE,
    )

    /** A client's name or a day heard in an otherwise lost sentence. */
    internal fun caughtWord(heard: String, clientNames: List<String>): String? {
        val lower = heard.lowercase()
        clientNames.sortedByDescending { it.length }.firstOrNull { name ->
            val first = name.substringBefore(' ').lowercase()
            lower.contains(name.lowercase()) || (first.length >= 4 && Regex("""\b${Regex.escape(first)}\b""").containsMatchIn(lower))
        }?.let { name ->
            return if (lower.contains(name.lowercase())) name else name.substringBefore(' ')
        }
        return DAY_WORDS.find(heard)?.value?.lowercase()?.replaceFirstChar { it.uppercase() }
            ?.let { if (it == "Today" || it == "Tomorrow" || it == "Yesterday" || it.contains(' ')) it.lowercase() else it }
    }

    /** What a slow turn is about, so the filler can say so. */
    enum class FillerTopic { Diary, Money, Client, Price, Web, Action, General }

    fun fillerTopic(text: String): FillerTopic {
        val lower = text.lowercase()
        fun has(vararg words: String) = words.any { Regex("\\b$it\\b").containsMatchIn(lower) }
        return when {
            has("look up", "search", "google", "online", "how do i", "when should", "how should", "why does") -> FillerTopic.Web
            has("price", "prices", "cost", "costs", "cheapest", "how much is", "how much are", "bags", "bulk bag") &&
                !has("owe", "owes", "earn", "earned", "made", "invoice") -> FillerTopic.Price
            has("owe", "owes", "owed", "earn", "earned", "made", "money", "invoice", "invoices", "paid", "takings", "profit", "unpaid") -> FillerTopic.Money
            has("today", "tomorrow", "week", "diary", "booked", "schedule", "monday", "tuesday", "wednesday", "thursday", "friday", "saturday", "sunday", "next job", "what's on", "whats on") -> FillerTopic.Diary
            has("log", "book", "move", "cancel", "add", "mark", "send", "quote", "remind", "note") -> FillerTopic.Action
            has("client", "customer", "address", "number", "phone", "last time", "last visit") -> FillerTopic.Client
            else -> FillerTopic.General
        }
    }

    /**
     * What to say while working something out. The first says what it is
     * doing; later ones, if it is still going, just keep the line warm, and
     * never the same twice in a row.
     */
    fun filler(topic: FillerTopic, round: Int): String = when {
        round == 0 -> when (topic) {
            FillerTopic.Diary -> pick("Let me look at the diary…", "Checking the diary…", "Right, let me see what's booked…", "One sec, pulling up the week…")
            FillerTopic.Money -> pick("Let me pull up the numbers…", "Hang on, checking the figures…", "Right, let me tot that up…", "One sec, looking at the books…")
            FillerTopic.Price -> pick("Let me check the prices…", "Having a look at what that costs…", "One sec, checking the price list…")
            FillerTopic.Web -> pick("I'll have a quick look online…", "Let me look that up…", "Hang on, searching for that…", "Good question — let me check…")
            FillerTopic.Action -> pick("Okay, on it…", "Right, doing that now…", "Yep, one sec…", "Okay, sorting that…")
            FillerTopic.Client -> pick("Let me find them…", "One sec, pulling up their details…", "Right, let me have a look…")
            FillerTopic.General -> pick("Hmm, let me think…", "Right, let me see…", "One sec…", "Good question…", "Let me have a think…")
        }
        round == 1 -> pick("Bear with me…", "Nearly there…", "Still looking…", "Just a moment…", "Almost got it…")
        else -> pick("Won't be a sec…", "Hang on…", "Still on it…")
    }

    /** A short close after a completed task, never after a bare lookup. */
    fun taskCheckIn(): String = pick(
        "Anything else?",
        "What else can I do?",
        "Anything else for me?",
        "All logged — anything else?",
        "Done. What's next?",
        "Sorted — need anything else?",
        "Right, that's done. What next?",
        "All sorted. Anything else while I'm here?",
        "That's in. What else?",
        "Finished that one. Where to now?",
    )

    /** Quiet acknowledgements while the owner is still talking. */
    val BACKCHANNELS = listOf("Mm-hmm.", "Right.", "Mm.")

    fun backchannel(): String = pick(*BACKCHANNELS.toTypedArray())

    /** Ending the call in the owner's own register, right for the time of day. */
    fun signOff(
        hour: Int = java.time.LocalTime.now().hour,
        day: java.time.DayOfWeek = java.time.LocalDate.now().dayOfWeek,
    ): String = if (day == java.time.DayOfWeek.FRIDAY && hour >= 14 && chance(2)) {
        pick("Have a good weekend, $OWNER_NAME.", "Right, enjoy the weekend.", "Nearly the weekend — speak Monday.")
    } else pick(
        "No worries, I'll leave you to it.",
        "Cheers, speak in a bit.",
        "Right, talk later.",
        "Okay, catch you later.",
        "No problem — shout if you need me.",
        "All right, I'll let you get on.",
        "Speak in a bit, $OWNER_NAME.",
        when (partOfDay(hour)) {
            "Morning" -> "Have a good one out there."
            "Afternoon" -> "Right, I'll let you crack on."
            else -> "Have a good evening, $OWNER_NAME."
        },
    )

    /** Openers that make a plain answer sound said rather than read out. */
    fun opener(): String = pick(
        "Right — ", "Okay, so — ", "So — ", "Ah, right — ", "Right then — ",
        "Mm, right — ", "Right, so — ", "Okay — ", "Let's see — ", "Well — ",
    )

    /** A natural little acknowledgement when an answer needs no task nudge. */
    fun acknowledgement(): String = pick(
        "Okay.",
        "Right.",
        "Got it.",
        "Understood.",
        "Fair enough.",
    )
}
