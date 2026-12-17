package uk.co.jwgardenservices.crm.data.offline

import io.github.jan.supabase.exceptions.RestException
import java.io.IOException

/** Decides whether a failed write is worth retrying later or needs a person. */
object SyncErrors {
    /**
     * True when the same request could succeed later without any change: no
     * connection, a timeout, a server fault, rate limiting or an expired
     * session that will be refreshed.
     */
    fun isRetryable(error: Throwable): Boolean {
        var current: Throwable? = error
        while (current != null) {
            if (current is IOException) return true
            if (current is RestException && isRetryableStatus(current.statusCode)) return true
            current = current.cause
        }
        return false
    }

    fun isRetryableStatus(status: Int): Boolean =
        status == 401 || status == 408 || status == 425 || status == 429 || status >= 500

    /**
     * The server already has this row: a duplicate of its primary key. Only
     * the primary key ("…_pkey") counts, so a clash on any other unique rule
     * (a reused invoice number, say) is still reported.
     */
    fun isDuplicateRow(error: Throwable): Boolean {
        var current: Throwable? = error
        while (current != null) {
            if (current is RestException) {
                val text = listOfNotNull(current.message, current.error, current.description).joinToString(" ")
                if (isDuplicateRowResponse(current.statusCode, text)) return true
            }
            current = current.cause
        }
        return false
    }

    /** A 409 naming a primary key: the server already holds this exact row. */
    fun isDuplicateRowResponse(status: Int, text: String): Boolean =
        status == 409 && text.contains("_pkey")
}
