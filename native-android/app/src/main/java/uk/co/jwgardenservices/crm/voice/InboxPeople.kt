package uk.co.jwgardenservices.crm.voice

/**
 * How the inbox groups messages into one conversation per person, and what it
 * treats as automatic mail (newsletters, notifications, receipts) rather than
 * someone to talk to. Plain logic so it can be tested.
 */
object InboxPeople {
    /** Folders that are paperwork or post, not a conversation. */
    private val OTHER_CATEGORIES = setOf("supplier", "invoice", "admin", "newsletter", "spam")

    private val AUTOMATED_SENDER = Regex(
        "(^|[._+-])(no-?reply|do-?not-?reply|notifications?|alerts?|mailer-daemon|postmaster|bounce|updates?|news(letter)?|marketing|billing|receipts?)([._+-]|@)",
        RegexOption.IGNORE_CASE,
    )

    /** A sender that's a system, not a person: no-reply, notifications and the like. */
    fun automatedSender(email: String?): Boolean =
        !email.isNullOrBlank() && AUTOMATED_SENDER.containsMatchIn(email.substringBefore('@') + "@")

    /**
     * Whether an email belongs with the people you talk to. Mail from a known
     * client always does, whatever folder it was filed in.
     */
    fun isConversation(clientId: String?, fromEmail: String?, category: String?): Boolean = when {
        clientId != null -> true
        category == "spam" -> false
        automatedSender(fromEmail) -> false
        else -> category !in OTHER_CATEGORIES
    }

    /** One key per person: their client record, else their email, else their phone, else [fallback]. */
    fun personKey(clientId: String?, email: String?, phone: String?, fallback: String): String = when {
        !clientId.isNullOrBlank() -> "client:$clientId"
        !email.isNullOrBlank() -> "email:${email.trim().lowercase()}"
        !phone.isNullOrBlank() -> "phone:${phone.filter { it.isDigit() }.removePrefix("44").removePrefix("0")}"
        else -> fallback
    }
}
