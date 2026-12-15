package uk.co.jwgardenservices.crm.voice

/** The size of a model file as the server reports it; pure, so it is tested. */
object LlmDownload {
    private val RANGE = Regex("""^bytes\s+(?:\d+-\d+|\*)/(\d+)\s*$""", RegexOption.IGNORE_CASE)

    /** The total from "bytes 0-99/1000" or an unsatisfied range's "bytes *" + "/1000"; null when absent or unknown. */
    fun totalFromContentRange(header: String?): Long? =
        header?.trim()?.let { RANGE.find(it) }?.groupValues?.get(1)?.toLongOrNull()?.takeIf { it > 0 }

    /**
     * The whole file's size: from Content-Range on a resumed (206) reply, else the
     * body's length on a fresh (200) one. Null when the server does not say.
     */
    fun totalSize(code: Int, contentRange: String?, contentLength: Long, alreadyHave: Long): Long? = when (code) {
        206 -> totalFromContentRange(contentRange)
            ?: contentLength.takeIf { it > 0 }?.let { it + alreadyHave }
        200 -> contentLength.takeIf { it > 0 }
        else -> null
    }
}
