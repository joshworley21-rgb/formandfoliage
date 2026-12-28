package uk.co.jwgardenservices.crm.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ReceiptLong
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.CalendarMonth
import androidx.compose.material.icons.outlined.Dashboard
import androidx.compose.material.icons.outlined.MoreHoriz
import androidx.compose.material.icons.outlined.People
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.github.takahirom.roborazzi.captureRoboImage
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import uk.co.jwgardenservices.crm.data.model.Client
import uk.co.jwgardenservices.crm.data.model.Invoice
import uk.co.jwgardenservices.crm.data.model.Visit
import uk.co.jwgardenservices.crm.ui.common.AppBottomBar
import uk.co.jwgardenservices.crm.ui.common.BottomBarEntry
import uk.co.jwgardenservices.crm.ui.common.CompactScreenHeader
import uk.co.jwgardenservices.crm.ui.common.FilterPill
import uk.co.jwgardenservices.crm.ui.common.ForestCard
import uk.co.jwgardenservices.crm.ui.common.JwCard
import uk.co.jwgardenservices.crm.ui.common.PillButton
import uk.co.jwgardenservices.crm.ui.common.PillStyle
import uk.co.jwgardenservices.crm.ui.common.SegmentedPillTabs
import uk.co.jwgardenservices.crm.ui.common.glassBackdrop
import uk.co.jwgardenservices.crm.ui.invoices.BillPreviewDialog
import uk.co.jwgardenservices.crm.ui.invoices.InvoiceCard
import uk.co.jwgardenservices.crm.ui.invoices.ReadyToBillCard
import uk.co.jwgardenservices.crm.ui.invoices.SendInvoiceContent
import uk.co.jwgardenservices.crm.ui.invoices.OneOffInvoiceContent
import uk.co.jwgardenservices.crm.ui.theme.JwCrmTheme
import uk.co.jwgardenservices.crm.ui.theme.JwTheme

/**
 * Draws the app's building blocks and a few real screens to PNGs in
 * app/build/screenshots, light and dark, at a Galaxy S22+'s width.
 * Run with: ./gradlew :app:testDebugUnitTest -Pscreenshots=true
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w384dp-h832dp-xxhdpi")
class ScreenshotTest {
    private val sunny = Client(id = "c1", userId = "u", name = "Sunny", hourlyRate = 30.0)
    private val hazel = Client(id = "c2", userId = "u", name = "Hazel (Badgers oak)", hourlyRate = 35.0)
    private val visits = listOf(
        Visit(id = "v1", userId = "u", clientId = "c2", visitDate = "2026-11-02", hours = 4.5, amount = 157.5, description = "Hedge cut"),
        Visit(id = "v2", userId = "u", clientId = "c2", visitDate = "2026-11-09", hours = 3.0, amount = 105.0),
        Visit(id = "v3", userId = "u", clientId = "c1", visitDate = "2026-11-20", hours = 3.5, amount = 105.0, description = "Leaves"),
    )
    private val invoice = Invoice(
        id = "i1", userId = "u", clientId = "c1", number = "JW-0008",
        issueDate = "2026-11-28", subtotal = 1080.0, total = 1080.0, status = "draft",
    )

    private fun shoot(name: String, dark: Boolean, content: @Composable () -> Unit) =
        captureRoboImage("build/screenshots/${name}_${if (dark) "dark" else "light"}.png") {
            JwCrmTheme(darkTheme = dark) {
                Box(Modifier.fillMaxSize().glassBackdrop()) { content() }
            }
        }

    @Composable
    private fun Gallery() {
        Column {
            CompactScreenHeader(title = "Invoices", subtitle = "Owed, sent and paid", actions = {
                PillButton(label = "New invoice", onClick = {}, style = PillStyle.Gold)
            })
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()).padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                SegmentedPillTabs(listOf("Week", "Today", "Cash"), "Week", {}, { it })
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterPill("All", true, {})
                    FilterPill("Drafts", false, {})
                    FilterPill("Overdue", false, {})
                }
                ForestCard(Modifier.fillMaxWidth()) { Text("OWED TO YOU  £1,080.00", color = JwTheme.colors.onForestMuted) }
                JwCard(Modifier.fillMaxWidth()) { Text("A glass card with some text in it.") }
                InvoiceCard(
                    invoice = invoice, clientName = "Louisa and George",
                    warning = JwTheme.colors.attention, taxRatePercent = 0.0, busy = false,
                    lastEvent = null, events = emptyList(), showHistory = false,
                    onHistory = {}, onPdf = {}, onWhatsApp = {}, onSend = {}, onPaid = {}, onEdit = {}, onDelete = {},
                )
                ReadyToBillCard(
                    clients = listOf(sunny, hazel), visits = visits,
                    clientNames = mapOf("c1" to "Sunny", "c2" to "Hazel (Badgers oak)"),
                    busy = false, onCreate = { _, _ -> },
                )
                AppBottomBar(
                    listOf(
                        BottomBarEntry("Home", Icons.Outlined.Dashboard, true, {}),
                        BottomBarEntry("Secretary", Icons.Outlined.AutoAwesome, false, {}),
                        BottomBarEntry("Rota", Icons.Outlined.CalendarMonth, false, {}, badge = 3),
                        BottomBarEntry("Clients", Icons.Outlined.People, false, {}),
                        BottomBarEntry("Invoice", Icons.AutoMirrored.Outlined.ReceiptLong, false, {}),
                        BottomBarEntry("More", Icons.Outlined.MoreHoriz, false, {}),
                    ),
                )
            }
        }
    }

    @Test fun galleryLight() = shoot("gallery", dark = false) { Gallery() }

    @Test fun galleryDark() = shoot("gallery", dark = true) { Gallery() }

    @Test fun settingsVoiceLight() = shoot("settings_voice", dark = false) {
        uk.co.jwgardenservices.crm.ui.voice.AssistantSettingsScreen(onBack = {})
    }

    @Test fun billPreview() = shoot("bill_preview", dark = false) {
        BillPreviewDialog(client = hazel, visits = visits.filter { it.clientId == "c2" }, vatRate = 0.0, onDismiss = {}, onConfirm = {})
    }

    @Test fun sendInvoiceLight() = shoot("send_invoice", dark = false) {
        val louisa = Client(id = "c3", userId = "u", name = "Louisa and George", email = "louisa@example.com")
        val invoice = Invoice(id = "i1", userId = "u", clientId = "c3", number = "JW-0011", issueDate = "2026-11-29", total = 1080.0)
        Box(Modifier.padding(16.dp)) {
            JwCard {
                Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    SendInvoiceContent(
                        invoice, louisa,
                        uk.co.jwgardenservices.crm.domain.InvoiceMessage.text("Louisa and George", "November", "Josh"),
                        null, {}, {}, {},
                    )
                }
            }
        }
    }

    @Test fun oneOffInvoiceLight() = shoot("one_off_invoice", dark = false) {
        val peter = Client(id = "c4", userId = "u", name = "Peter")
        Box(Modifier.padding(16.dp)) {
            JwCard {
                Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    run {
                        OneOffInvoiceContent(
                            clients = listOf(peter), clientId = "c4", onClient = {},
                            rows = listOf(
                                uk.co.jwgardenservices.crm.domain.OneOffInvoice.Row("Fence panels fitted", "6", "45"),
                                uk.co.jwgardenservices.crm.domain.OneOffInvoice.Row("Waste removal", "1", "60"),
                            ),
                            onRows = {}, workDate = "2026-12-01", onWorkDate = {}, dueDate = "2026-12-15", onDueDate = {},
                            notes = "", onNotes = {}, vatRate = 0.0, saving = false, errorMessage = null,
                            onDismiss = {}, onCreate = {},
                        )
                    }
                }
            }
        }
    }

    @Test fun rotaClientChooserLight() = shoot("rota_client_chooser", dark = false) {
        val people = listOf(
            Client(id = "p", userId = "u", name = "Peter"),
            Client(id = "d", userId = "u", name = "Dan And Amy"),
            Client(id = "l", userId = "u", name = "Louisa and George"),
        )
        Box(Modifier.padding(16.dp)) {
            JwCard {
                Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    uk.co.jwgardenservices.crm.ui.schedule.ClientChooser(
                        clients = people, jobs = emptyList(), selectedId = "", onSelect = {},
                        newClient = null, onNewClient = {}, canAddNew = true,
                    )
                }
            }
        }
    }

    @Test fun mtdQuartersLight() = shoot("mtd_quarters", dark = false) {
        val today = java.time.LocalDate.of(2026, 12, 2)
        val q = uk.co.jwgardenservices.crm.domain.MtdQuarters.quarters(
            listOf(
                Invoice(id = "a", userId = "u", clientId = "c", number = "1", issueDate = "2026-06-01", subtotal = 4200.0, status = "paid", paidAt = "2026-06-10"),
                Invoice(id = "b", userId = "u", clientId = "c", number = "2", issueDate = "2026-09-01", subtotal = 6100.0, status = "paid", paidAt = "2026-09-10"),
                Invoice(id = "c", userId = "u", clientId = "c", number = "3", issueDate = "2026-11-01", subtotal = 2350.0, status = "paid", paidAt = "2026-11-10"),
            ),
            emptyList(),
            listOf(uk.co.jwgardenservices.crm.data.model.RunningCost(id = "r", userId = "u", name = "Van", amount = 2400.0, frequency = "annual")),
            today,
        )
        Box(Modifier.padding(16.dp)) { uk.co.jwgardenservices.crm.ui.business.MtdQuartersCard(q, today) }
    }

    @Test fun rotaDayLight() = shoot("rota_day", dark = false) {
        val monday = java.time.LocalDate.of(2026, 11, 30)
        val days = (0L..6L).map { monday.plusDays(it) }
        val zone = java.time.ZoneId.systemDefault()
        fun job(id: String, client: String, day: Int, hour: Int, mins: Int = 240, status: String = "scheduled") =
            uk.co.jwgardenservices.crm.data.model.ScheduledJob(
                id = id, userId = "u", clientId = client, status = status, durationMinutes = mins,
                startsAt = monday.plusDays(day.toLong()).atTime(hour, 0).atZone(zone).toInstant().toString(),
            )
        val louisa = Client(id = "c3", userId = "u", name = "Louisa and George", address = "Little Tree Farm, HP5 2TT")
        val peter = Client(id = "c4", userId = "u", name = "Peter", address = "53 Tring Road, HP23 4PE")
        val clients = listOf(hazel, louisa, peter, sunny)
        val jobs = listOf(job("j1", "c2", 0, 8, 300), job("j2", "c4", 1, 12, 240), job("j3", "c3", 3, 9, 480, "done"), job("j4", "c1", 5, 13, 180))
        val byDay = jobs.groupBy { java.time.Instant.parse(it.startsAt).atZone(zone).toLocalDate() }
        val rain = mapOf(monday to uk.co.jwgardenservices.crm.domain.DayRain(100, 4.0), monday.plusDays(2) to uk.co.jwgardenservices.crm.domain.DayRain(80, 3.0))
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            uk.co.jwgardenservices.crm.ui.schedule.WeekStrip(days, byDay, rain, monday, monday) {}
            uk.co.jwgardenservices.crm.ui.schedule.DayAgenda(
                day = monday, today = monday, jobs = byDay[monday].orEmpty(), clients = clients, wet = true, isStaff = false,
                onOpenJob = {}, onMarkDone = {}, onAdd = {},
            )
            uk.co.jwgardenservices.crm.ui.schedule.LaterThisWeek(days.drop(1), byDay, clients) {}
        }
    }

    @Test fun netBandLight() = shoot("net_band", dark = false) {
        val snapshot = uk.co.jwgardenservices.crm.domain.buildBusinessSnapshot(
            invoices = emptyList(), jobs = emptyList(), clients = emptyList(), costs = emptyList(),
            visits = listOf(
                uk.co.jwgardenservices.crm.data.model.Visit(
                    id = "v", userId = "u", clientId = "c", visitDate = "2026-12-10", hours = 60.0,
                    amount = 2_480.0, materialsCost = 180.0,
                ),
            ),
            today = java.time.LocalDate.of(2026, 12, 28),
        )
        val rule = uk.co.jwgardenservices.crm.domain.AfterTax.Rule(26.0, uk.co.jwgardenservices.crm.domain.AfterTax.Basis.AfterMaterials)
        Column(Modifier.padding(16.dp)) {
            uk.co.jwgardenservices.crm.ui.business.NetBand(
                snapshot,
                uk.co.jwgardenservices.crm.domain.AfterTax.work(rule, 2_480.0, 180.0, 0.0, snapshot.netProfit),
            )
        }
    }

    @Test fun taxPotLight() = shoot("tax_pot", dark = false) {
        val invoices = (0 until 16).map { n ->
            Invoice(
                id = "i$n", userId = "u", clientId = "c2", number = "JW-$n", status = "sent",
                issueDate = java.time.LocalDate.of(2026, 4, 20).plusWeeks(n * 2L).toString(),
                subtotal = 1_650.0, total = 1_650.0,
            )
        }
        Column(Modifier.padding(16.dp)) {
            uk.co.jwgardenservices.crm.ui.dashboard.ProfitTaxPotBand(
                invoices = invoices, visits = emptyList(), annualRunningCosts = 4_800.0,
                today = java.time.LocalDate.of(2026, 11, 30),
            )
        }
    }

    @Test fun taxPotExpectedLight() = shoot("tax_pot_expected", dark = false) {
        val invoices = listOf(
            Invoice(id = "a", userId = "u", clientId = "c3", number = "JW-0011", status = "sent", issueDate = "2026-11-29", subtotal = 1_080.0, total = 1_080.0),
        )
        Column(Modifier.padding(16.dp)) {
            uk.co.jwgardenservices.crm.ui.dashboard.ProfitTaxPotBand(
                invoices = invoices, visits = emptyList(), annualRunningCosts = 0.0,
                today = java.time.LocalDate.of(2026, 11, 30), expectedProfit = 26_000.0,
            )
        }
    }

    @Test fun flatTaxPotLight() = shoot("flat_tax_pot", dark = false) {
        val invoices = listOf(
            Invoice(id = "a", userId = "u", clientId = "c3", number = "JW-0010", status = "paid", issueDate = "2026-11-10", paidAt = "2026-11-20T10:00:00Z", subtotal = 1_200.0, total = 1_200.0),
            Invoice(id = "b", userId = "u", clientId = "c3", number = "JW-0011", status = "sent", issueDate = "2026-11-29", subtotal = 1_080.0, total = 1_080.0),
            Invoice(id = "c", userId = "u", clientId = "c2", number = "JW-0012", status = "sent", issueDate = "2026-11-29", subtotal = 674.5, total = 674.5),
        )
        val visits = listOf(Visit(id = "v", userId = "u", clientId = "c2", visitDate = "2026-11-28", materialsCost = 62.0, materialsNote = "Plants for trough", invoiceId = "c"))
        Column(Modifier.padding(16.dp)) {
            uk.co.jwgardenservices.crm.ui.dashboard.FlatTaxPotBand(
                ratePercent = 26.0, fullInvoice = false, paymentsOnAccount = 150.0,
                invoices = invoices, visits = visits, today = java.time.LocalDate.of(2026, 11, 30),
            )
        }
    }
}
