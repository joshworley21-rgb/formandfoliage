package uk.co.jwgardenservices.crm.ui.invoices

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.pdf.PdfRenderer
import android.os.ParcelFileDescriptor
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import uk.co.jwgardenservices.crm.data.model.Client
import uk.co.jwgardenservices.crm.data.model.Invoice
import uk.co.jwgardenservices.crm.data.model.InvoiceItem
import uk.co.jwgardenservices.crm.data.model.Settings
import uk.co.jwgardenservices.crm.data.model.Visit
import uk.co.jwgardenservices.crm.domain.InvoiceLines
import uk.co.jwgardenservices.crm.domain.round2
import java.io.File
import java.time.LocalDate

/**
 * The PDF Bill all would make, before anything is saved: the same lines as the
 * server's create-invoice (see [InvoiceLines]) drawn by the same [InvoicePdf].
 * Only the number is a placeholder, since the real one is given on creation.
 */
object InvoicePreview {

    const val NUMBER = "PREVIEW"

    fun build(context: Context, client: Client, visits: List<Visit>, settings: Settings?, dueInDays: Int? = null): File {
        val rows = visits.filter { !it.billed && it.invoiceId == null && !it.missed }.sortedBy { it.visitDate }
        val lines = InvoiceLines.groupLines(
            rows.flatMap { visit ->
                InvoiceLines.linesForVisit(
                    InvoiceLines.VisitIn(
                        id = visit.id,
                        visitDate = visit.visitDate,
                        hours = visit.hours,
                        description = visit.description,
                        materialsCost = visit.materialsCost,
                        materialsNote = visit.materialsNote,
                        amount = visit.amount,
                    ),
                    fixedPrice = client.billingMode == "fixed",
                    hourlyRate = client.hourlyRate,
                )
            },
        )
        val subtotal = round2(lines.sumOf { it.amount })
        val rate = if (settings?.vatRegistered == true) settings.vatRate else 0.0
        val vat = round2(subtotal * rate / 100.0)
        val today = LocalDate.now()
        val invoice = Invoice(
            id = "preview",
            userId = client.userId,
            clientId = client.id,
            number = NUMBER,
            issueDate = today.toString(),
            dueDate = today.plusDays(
                (dueInDays ?: InvoiceLines.dueDaysFromTerms(settings?.paymentTerms) ?: 14).toLong(),
            ).toString(),
            periodStart = rows.firstOrNull()?.visitDate,
            periodEnd = rows.lastOrNull()?.visitDate,
            subtotal = subtotal,
            vatAmount = vat,
            total = round2(subtotal + vat),
            status = "draft",
        )
        val items = lines.mapIndexed { index, line ->
            InvoiceItem(
                id = "preview-$index",
                userId = client.userId,
                invoiceId = invoice.id,
                visitId = line.visitId,
                itemDate = line.itemDate,
                description = line.description,
                quantity = line.quantity,
                unitPrice = line.unitPrice,
                amount = line.amount,
                grouped = line.grouped,
                position = index,
            )
        }
        return InvoicePdf.build(context, invoice, client, items, settings)
    }

    /** Every page of [file] as a picture, at a width that reads well on a phone. */
    fun render(file: File, widthPx: Int = 1240): List<Bitmap> =
        ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY).use { descriptor ->
            PdfRenderer(descriptor).use { renderer ->
                (0 until renderer.pageCount).map { index ->
                    renderer.openPage(index).use { page ->
                        val height = (widthPx.toFloat() * page.height / page.width).toInt()
                        Bitmap.createBitmap(widthPx, height, Bitmap.Config.ARGB_8888).also { bitmap ->
                            bitmap.eraseColor(Color.WHITE)
                            page.render(bitmap, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                        }
                    }
                }
            }
        }
}

/** The preview PDF full screen, with the same choice as the summary: create it or back out. */
@Composable
fun InvoicePdfPreviewDialog(
    pages: List<Bitmap>,
    onDismiss: () -> Unit,
    onConfirm: (() -> Unit)?,
    title: String = "Invoice preview",
    note: String = "Exactly as it will be made. The number is given when you create the draft.",
    confirmLabel: String = "Create draft",
    dismissLabel: String? = null,
) {
    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .background(MaterialTheme.colorScheme.surface),
        ) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleLarge,
                modifier = Modifier.padding(start = 20.dp, top = 20.dp, end = 20.dp),
            )
            Text(
                text = note,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 20.dp, vertical = 6.dp),
            )
            LazyColumn(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .background(MaterialTheme.colorScheme.surfaceVariant),
                verticalArrangement = Arrangement.spacedBy(12.dp),
                contentPadding = androidx.compose.foundation.layout.PaddingValues(12.dp),
            ) {
                items(pages) { page ->
                    Image(
                        bitmap = page.asImageBitmap(),
                        contentDescription = "Invoice page",
                        contentScale = ContentScale.FillWidth,
                        modifier = Modifier.fillMaxWidth().background(androidx.compose.ui.graphics.Color.White),
                    )
                }
            }
            Row(
                modifier = Modifier.fillMaxWidth().padding(16.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp, Alignment.End),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                TextButton(onClick = onDismiss) { Text(dismissLabel ?: if (onConfirm == null) "Close" else "Back") }
                if (onConfirm != null) Button(onClick = onConfirm) { Text(confirmLabel) }
            }
        }
    }
}
