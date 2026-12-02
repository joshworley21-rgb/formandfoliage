package uk.co.jwgardenservices.crm.domain

import kotlin.math.abs

/**
 * Visits into the lines a customer reads on an invoice: a copy of the server's
 * rules in supabase/functions/_shared/invoice-lines.ts, so a preview (and an
 * offline draft) shows exactly what Create draft will make. Keep the two in step.
 *
 * Materials get their own line so every line multiplies out; the hourly rate is
 * printed only when it accounts for the figure; repeat visits for the same money
 * and wording collapse into one line with their dates.
 */
object InvoiceLines {

    data class VisitIn(
        val id: String,
        val visitDate: String,
        val hours: Double,
        val description: String?,
        val materialsCost: Double,
        val materialsNote: String?,
        val amount: Double,
    )

    data class Line(
        val visitId: String?,
        val itemDate: String?,
        val description: String,
        val quantity: Double,
        val unitPrice: Double,
        val amount: Double,
        val grouped: Boolean,
    )

    /**
     * Notes older versions of the app saved as a visit's description to say how
     * it was logged ("Completed by voice"). They are not work, so they never
     * reach a customer's invoice.
     */
    val LOGGING_NOTES = setOf("completed by voice", "filled in by voice", "logged by voice")

    fun isLoggingNote(text: String): Boolean = text.trim().lowercase() in LOGGING_NOTES

    private val LEADING_NOTE = Regex("""^\s*(completed by voice|filled in by voice|logged by voice)""", RegexOption.IGNORE_CASE)

    /**
     * A saved line as the customer should read it. Invoices made before the
     * server stopped printing logging notes still carry "Logged by voice" or
     * "Completed by voice — 2 visits: …"; the work's own name replaces it.
     */
    fun customerText(description: String, fixedPrice: Boolean): String {
        val work = if (fixedPrice) "Garden maintenance visit" else "Garden maintenance"
        return LEADING_NOTE.replace(description, work)
    }

    /** "Payment due within 7 days" → 7, "on receipt" → 0; null when the terms don't say. */
    fun dueDaysFromTerms(terms: String?): Int? {
        val lower = terms?.lowercase() ?: return null
        Regex("""(\d{1,3})\s*days?""").find(lower)?.let { return it.groupValues[1].toInt() }
        if (listOf("on receipt", "upon receipt", "immediately", "on completion").any { it in lower }) return 0
        return null
    }

    fun linesForVisit(visit: VisitIn, fixedPrice: Boolean, hourlyRate: Double): List<Line> {
        val materials = maxOf(0.0, visit.materialsCost)
        val labour = round2(visit.amount - materials)
        val hours = visit.hours
        val rateExplainsIt = !fixedPrice && hours > 0 && abs(round2(hours * hourlyRate) - labour) < 0.005
        val lines = mutableListOf(
            Line(
                visitId = visit.id,
                itemDate = visit.visitDate,
                description = visit.description?.trim()?.takeIf { it.isNotEmpty() && !isLoggingNote(it) }
                    ?: if (fixedPrice) "Garden maintenance visit" else "Garden maintenance",
                quantity = if (rateExplainsIt) hours else 1.0,
                unitPrice = if (rateExplainsIt) hourlyRate else labour,
                amount = labour,
                grouped = false,
            ),
        )
        if (materials > 0) {
            val note = visit.materialsNote?.trim()?.takeIf { it.isNotEmpty() }
            lines += Line(
                visitId = visit.id,
                itemDate = visit.visitDate,
                description = if (note != null) "Materials — $note" else "Materials",
                quantity = 1.0,
                unitPrice = materials,
                amount = materials,
                grouped = false,
            )
        }
        return lines
    }

    private val MONTHS = listOf("Jan", "Feb", "Mar", "Apr", "May", "Jun", "Jul", "Aug", "Sep", "Oct", "Nov", "Dec")

    private fun dayMonth(iso: String): String {
        val parts = iso.split("-")
        val day = parts.getOrNull(2)?.toIntOrNull() ?: return iso
        val month = parts.getOrNull(1)?.toIntOrNull()?.let { MONTHS.getOrNull(it - 1) }.orEmpty()
        return "$day $month".trim()
    }

    fun datesLabel(dates: List<String>, maxListed: Int = 6): String {
        val sorted = dates.filter { it.isNotBlank() }.sorted()
        if (sorted.isEmpty()) return ""
        if (sorted.size > maxListed) return "${dayMonth(sorted.first())} to ${dayMonth(sorted.last())}"
        val months = sorted.map { it.take(7) }.toSet()
        if (months.size == 1) {
            val month = sorted.first().split("-")[1].toInt()
            val days = sorted.map { it.split("-")[2].toInt() }
            return "${days.joinToString(", ")} ${MONTHS.getOrNull(month - 1).orEmpty()}".trim()
        }
        return sorted.joinToString(", ") { dayMonth(it) }
    }

    /** A materials line, as [linesForVisit] names them. */
    fun isMaterials(line: Line): Boolean = line.description.trim().lowercase().let { it == "materials" || it.startsWith("materials ") }

    private fun hoursText(hours: Double): String {
        val n = round2(hours)
        val number = if (n % 1.0 == 0.0) n.toLong().toString() else n.toString()
        return "$number ${if (n == 1.0) "hr" else "hrs"}"
    }

    /**
     * Merges lines that read the same at the same unit price, adding their
     * quantities ("4 visits, 11 hrs: dates" at the hourly rate, or "4 visits"
     * at a day rate), and puts the work before the materials.
     */
    fun groupLines(lines: List<Line>): List<Line> {
        val groups = LinkedHashMap<String, MutableList<Line>>()
        for (line in lines) {
            val key = "${line.description}|${line.unitPrice}"
            groups.getOrPut(key) { mutableListOf() } += line
        }
        return groups.values.map { group ->
            val first = group.first()
            val sortKey = group.mapNotNull { it.itemDate }.sorted().firstOrNull().orEmpty()
            val merged = if (group.size == 1) {
                first
            } else {
                val dates = group.mapNotNull { it.itemDate }.sorted()
                val label = datesLabel(dates)
                val quantity = round2(group.sumOf { it.quantity })
                val amount = round2(group.sumOf { it.amount })
                val what = when {
                    isMaterials(first) -> ""
                    abs(quantity - group.size) < 0.001 -> " — ${group.size} visits"
                    else -> " — ${group.size} visits, ${hoursText(quantity)}"
                }
                Line(
                    visitId = first.visitId,
                    itemDate = dates.firstOrNull() ?: first.itemDate,
                    description = first.description + what + if (label.isNotEmpty()) ": $label" else "",
                    quantity = quantity,
                    unitPrice = first.unitPrice,
                    amount = amount,
                    grouped = true,
                )
            }
            merged to "${if (isMaterials(first)) 1 else 0}|$sortKey"
        }.sortedBy { it.second }.map { it.first }
    }
}
