package uk.co.jwgardenservices.crm.domain

import uk.co.jwgardenservices.crm.data.model.NewInvoiceInput
import uk.co.jwgardenservices.crm.data.model.OneOffLine

/**
 * A one-off invoice: typed lines for work that was never a logged visit (a
 * fencing job, a delivery, a tidy-up for someone new). What the form holds as
 * text, checked and turned into what the server is sent.
 */
object OneOffInvoice {

    /** One row of the form, as typed. */
    data class Row(val description: String = "", val quantity: String = "1", val price: String = "")

    /** "£1,250.50" or "45" → 1250.5 / 45.0; null when it isn't a number. */
    fun amount(text: String): Double? =
        text.trim().removePrefix("£").replace(",", "").trim().toDoubleOrNull()

    /** A row worth sending: named, a quantity above nothing, a price. Blank rows are skipped. */
    fun line(row: Row, date: String?): OneOffLine? {
        val description = row.description.trim()
        val quantity = amount(row.quantity) ?: return null
        val price = amount(row.price) ?: return null
        if (description.isEmpty() || quantity <= 0) return null
        return OneOffLine(description, round2(quantity), round2(price), date?.takeIf { it.isNotBlank() })
    }

    fun isBlank(row: Row): Boolean = row.description.isBlank() && row.price.isBlank()

    /** Rows that are half filled in, so the form can say which to finish. */
    fun unfinished(rows: List<Row>): List<Int> =
        rows.mapIndexedNotNull { i, row -> if (!isBlank(row) && line(row, null) == null) i else null }

    fun lines(rows: List<Row>, date: String?): List<OneOffLine> = rows.mapNotNull { line(it, date) }

    fun subtotal(rows: List<Row>): Double = round2(lines(rows, null).sumOf { round2(it.quantity * it.unitPrice) })

    /** Ready to send: a client, at least one line, nothing half filled in, more than nothing. */
    fun canCreate(clientId: String, rows: List<Row>): Boolean =
        clientId.isNotBlank() && lines(rows, null).isNotEmpty() && unfinished(rows).isEmpty() && subtotal(rows) > 0

    fun input(
        clientId: String,
        rows: List<Row>,
        workDate: String?,
        dueDate: String?,
        notes: String?,
    ): NewInvoiceInput = NewInvoiceInput(
        clientId = clientId,
        visitIds = emptyList(),
        lines = lines(rows, workDate),
        dueDate = dueDate?.trim()?.ifBlank { null },
        notes = notes?.trim()?.ifBlank { null },
    )
}
