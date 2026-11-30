package uk.co.jwgardenservices.crm.voice

import java.time.LocalDate

/**
 * Two recognisers hear each sentence: the streaming one live, and an offline one
 * over the whole utterance afterwards. Neither is always right (in real calls
 * the streaming one heard nothing on one sentence and the offline one nothing on
 * the next, and in two more each garbled a different word). This picks the one
 * that reads as something the owner could plausibly have said to the assistant:
 * a command the rules recognise, a client's name, a day, a time or a length.
 * On a tie the streaming one stands, as before.
 */
object TranscriptChooser {
    fun choose(
        streaming: String,
        offline: String,
        clientNames: List<String>,
        today: LocalDate = LocalDate.now(),
    ): String {
        val live = streaming.trim()
        val whole = offline.trim()
        // The live recogniser heard nothing: the audio was most likely not
        // speech, and Whisper is known to invent text on silence and noise
        // ("Thank you.", "Okay.", "The The The…"). Only a real command counts.
        if (live.isEmpty()) return if (plausibleAlone(whole, clientNames, today)) whole else ""
        if (whole.isEmpty()) return live
        if (live.equals(whole, ignoreCase = true)) return live
        return if (score(whole, clientNames, today) > score(live, clientNames, today)) whole else live
    }

    /** Whisper's stock inventions on silence, background talk and road noise. */
    private val INVENTED = setOf(
        "thank you", "thanks", "thank you very much", "thanks for watching", "thank you for watching",
        "okay", "ok", "you", "bye", "bye bye", "yeah", "so", "oh", "hmm", "right", "the", "i", "uh", "um",
        "please subscribe", "subtitles by the amara org community", "music", "applause",
    )

    /**
     * Whether an offline-only transcript (the streaming recogniser heard
     * nothing) is worth acting on: not a stock invention, not a stutter loop,
     * and a recognisable command rather than a stray sentence.
     */
    fun plausibleAlone(text: String, clientNames: List<String>, today: LocalDate = LocalDate.now()): Boolean {
        val plain = text.lowercase().replace(Regex("[^a-z' ]"), " ").replace(Regex("\\s+"), " ").trim()
        if (plain.isEmpty() || plain in INVENTED) return false
        val words = plain.split(' ')
        // "The The The …": one word over and over.
        if (words.size >= 3 && words.toSet().size <= 2) return false
        if (words.zipWithNext().count { (a, b) -> a == b } >= 2) return false
        val intent = IntentRules.classify(text).intent
        return intent != SpokenIntent.Other || score(text, clientNames, today) >= 3
    }

    fun score(text: String, clientNames: List<String>, today: LocalDate = LocalDate.now()): Int {
        val words = text.lowercase().replace(Regex("[^a-z0-9' ]"), " ").split(Regex("\\s+")).filter { it.isNotBlank() }
        var score = 0
        val intent = IntentRules.classify(text)
        score += when {
            IntentRules.isConfident(intent.intent) && !intent.requiresCloud -> 3
            intent.intent != SpokenIntent.Other -> 1
            else -> 0
        }
        val spokenNames = clientNames
            .flatMap { it.lowercase().split(Regex("[^a-z]+")) }
            .filter { it.length >= 4 }
            .toSet()
        if (words.any { it.removeSuffix("'s") in spokenNames || it.removeSuffix("s") in spokenNames }) score += 2
        if (VoiceCalendar.periodIn(text, today) != null || VoiceCalendar.dateIn(text, today) != null) score += 1
        if (VoiceCalendar.timeIn(text) != null) score += 1
        if (VoiceCalendar.durationMinutesIn(text) != null) score += 1
        if (words.size < 2) score -= 2
        val last = words.lastOrNull()
        if (last != null && last.length == 1 && last != "a" && last != "i") score -= 1
        if (words.zipWithNext().any { (a, b) -> a == b && a.length > 3 }) score -= 1
        return score
    }
}
