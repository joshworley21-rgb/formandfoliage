package uk.co.jwgardenservices.crm.voice

import java.util.Locale

/**
 * Keeps the chat model honest. It answers questions; it never changes the
 * books, so a reply like "Sure thing! I'll adjust it, let me process that" is
 * untrue and is replaced. And "have you changed it?" is a question for the
 * assistant, answered from what it actually did. Pure, so it is tested.
 */
object ChatClaims {

    const val HONEST = "I haven't changed anything — I couldn't tell exactly what to change. " +
        "Say it like \"add £62 for plants to Hazel's invoice\" or \"change the extras to plants\"."

    private val CLAIM = Regex(
        """\b(i'll|i will|i'm going to|let me (?:process|update|change|add|fix|adjust|sort)|""" +
            """i've (?:changed|added|updated|adjusted|sent|made|booked|logged|fixed|sorted)|""" +
            """i have (?:changed|added|updated|adjusted|sent|made|booked|logged|fixed|sorted)|""" +
            """(?:it's|that's|it has been|that has been) (?:changed|added|updated|adjusted|done|sorted))\b""",
    )

    fun claimsAction(reply: String): Boolean = CLAIM.containsMatchIn(reply.lowercase(Locale.UK).replace("’", "'"))

    private val ASKS = Regex(
        """^(?:so |and |ok |okay )?(?:have you|did you|has it|have it|is it|is that|has that|did it|did that)\b.*""" +
            """\b(done|changed|added|updated|sent|work|worked|gone through|go through|finished|saved|sorted|happened|it|that)\??$""",
    )

    fun asksIfDone(text: String): Boolean {
        val plain = text.lowercase(Locale.UK).replace("’", "'").trim().trimEnd('?', '.', '!')
        return plain.split(' ').size <= 6 && ASKS.matches(plain)
    }
}
