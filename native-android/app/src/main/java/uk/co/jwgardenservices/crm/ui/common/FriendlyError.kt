package uk.co.jwgardenservices.crm.ui.common

import java.net.ConnectException
import java.net.NoRouteToHostException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import javax.net.ssl.SSLException

/**
 * What to tell the owner when something fails. Plain sentences written for
 * people (most of ours, and the server's) pass through; anything technical
 * ("Unable to resolve host…", a database constraint, a stack-trace class
 * name) becomes [fallback] or a plain explanation of a connection problem.
 */
fun Throwable?.friendly(fallback: String): String {
    var cause: Throwable? = this
    var depth = 0
    while (cause != null && depth < 6) {
        when (cause) {
            is UnknownHostException, is ConnectException, is NoRouteToHostException ->
                return "No connection. Try again when you have signal."
            is SocketTimeoutException -> return "That took too long. Check your signal and try again."
            is SSLException -> return "Couldn't make a secure connection. Check your signal and try again."
        }
        cause = cause.cause
        depth++
    }
    return friendlyText(this?.message, fallback)
}

/** The same rule for a message string that has already been pulled out of an error. */
fun friendlyText(message: String?, fallback: String): String {
    val text = message?.trim().orEmpty()
    if (text.isEmpty()) return fallback
    if (Regex("""\bJWT\b|jwt expired|invalid claim|refresh[_ ]token""", RegexOption.IGNORE_CASE).containsMatchIn(text)) {
        return "Your sign-in has expired. Close the app, open it again and sign in."
    }
    return if (looksTechnical(text)) fallback else text
}

private val technical = Regex(
    """Exception|\bHTTP\b|https?://|[{}\[\]]|\bnull\b|Supabase|PGRST|\bSQLSTATE\b|violates|constraint|""" +
        """relation "|column "|duplicate key|Unable to resolve|failed to connect|java\.|kotlin\.|\.kt:|""" +
        """Serializ|Expected (start|end|a )|Unexpected (JSON|token|end)|status code|errno|ECONN|""" +
        """\bstack\b|\btrace\b""",
)

internal fun looksTechnical(text: String): Boolean = text.length > 240 || technical.containsMatchIn(text)

/** "[what] didn't work" with a plain reason for an HTTP status, for when the server gave none. */
fun serverProblem(code: Int, what: String): String = when (code) {
    401, 403 -> "Your sign-in has expired. Close the app, open it again and sign in."
    408, 504 -> "$what took too long. Try again."
    429 -> "Too many requests just now. Try again in a minute."
    in 500..599 -> "$what didn't work: the server had a problem. Try again shortly."
    else -> "$what didn't work (code $code). Try again."
}
