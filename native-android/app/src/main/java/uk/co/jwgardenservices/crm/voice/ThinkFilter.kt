package uk.co.jwgardenservices.crm.voice

/**
 * Keeps a model's private reasoning out of what the owner reads or hears.
 * Some models (LFM3 1.7B) think by default, and with thinking switched off they
 * still sometimes open a think block or leave a stray closing tag. Text inside
 * a think block is dropped, and stray tags are removed.
 *
 * Works on a streamed reply: a tag split across two pieces ("<thi" + "nk>")
 * is held back until it is complete, so nothing half-hidden is spoken.
 */
class ThinkFilter {
    private val pending = StringBuilder()
    private var thinking = false

    /** The visible text in [piece], given everything fed before it. */
    fun feed(piece: String): String {
        pending.append(piece)
        val out = StringBuilder()
        while (true) {
            if (thinking) {
                val end = pending.indexOf(CLOSE)
                if (end < 0) {
                    // Keep only what could be the start of the closing tag.
                    val keep = partialTagSuffix(pending, CLOSE)
                    pending.delete(0, pending.length - keep)
                    break
                }
                pending.delete(0, end + CLOSE.length)
                thinking = false
                continue
            }
            val open = pending.indexOf(OPEN)
            val close = pending.indexOf(CLOSE)
            val next = listOf(open, close).filter { it >= 0 }.minOrNull()
            if (next == null) {
                val keep = maxOf(partialTagSuffix(pending, OPEN), partialTagSuffix(pending, CLOSE))
                out.append(pending, 0, pending.length - keep)
                pending.delete(0, pending.length - keep)
                break
            }
            out.append(pending, 0, next)
            if (next == open) {
                pending.delete(0, open + OPEN.length)
                thinking = true
            } else {
                // A closing tag with no opening one: drop the tag alone.
                pending.delete(0, close + CLOSE.length)
            }
        }
        return out.toString()
    }

    /** Whatever is left at the end of the reply: an unfinished think block is dropped. */
    fun finish(): String {
        val rest = if (thinking) "" else pending.toString()
        pending.clear()
        thinking = false
        return rest
    }

    companion object {
        private const val OPEN = "<think>"
        private const val CLOSE = "</think>"

        /** A whole reply at once. */
        fun clean(text: String): String = ThinkFilter().let { it.feed(text) + it.finish() }.trim()

        /** How many characters at the end of [text] could be the start of [tag]. */
        private fun partialTagSuffix(text: CharSequence, tag: String): Int {
            for (len in minOf(tag.length - 1, text.length) downTo 1) {
                if (text.regionMatchesAt(text.length - len, tag, len)) return len
            }
            return 0
        }

        private fun CharSequence.regionMatchesAt(start: Int, tag: String, len: Int): Boolean {
            for (i in 0 until len) if (this[start + i] != tag[i]) return false
            return true
        }
    }
}
