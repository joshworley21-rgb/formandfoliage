package uk.co.jwgardenservices.crm.ui.dashboard

import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.AcUnit
import androidx.compose.material.icons.outlined.Cloud
import androidx.compose.material.icons.outlined.Thunderstorm
import androidx.compose.material.icons.outlined.WaterDrop
import androidx.compose.material.icons.outlined.WbCloudy
import androidx.compose.material.icons.outlined.WbSunny
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import java.time.LocalDate
import java.time.format.TextStyle
import java.util.Locale
import uk.co.jwgardenservices.crm.domain.DayRain
import uk.co.jwgardenservices.crm.domain.Sky
import uk.co.jwgardenservices.crm.domain.Spray
import uk.co.jwgardenservices.crm.domain.skyFor
import uk.co.jwgardenservices.crm.domain.sprayFor
import uk.co.jwgardenservices.crm.ui.common.JwCard
import uk.co.jwgardenservices.crm.ui.theme.JwTheme

private fun skyIcon(sky: Sky?): Pair<ImageVector, String> = when (sky) {
    Sky.Clear -> Icons.Outlined.WbSunny to "Sunny"
    Sky.PartCloud -> Icons.Outlined.WbCloudy to "Partly cloudy"
    Sky.Fog -> Icons.Outlined.Cloud to "Foggy"
    Sky.Rain -> Icons.Outlined.WaterDrop to "Rain"
    Sky.Snow -> Icons.Outlined.AcUnit to "Snow"
    Sky.Storm -> Icons.Outlined.Thunderstorm to "Thunderstorms"
    Sky.Cloud, null -> Icons.Outlined.Cloud to "Cloudy"
}

/**
 * The week's weather for planning garden work: each day's sky, high and low,
 * wind and gusts, and chance of rain, with a spraying guide for today. A tap
 * picks a day to see its spraying guide. Hidden until the forecast loads.
 */
@Composable
internal fun WeekWeatherCard(forecast: Map<LocalDate, DayRain>, today: LocalDate) {
    val days = forecast.keys.sorted().filter { !it.isBefore(today) }.take(7)
    if (days.isEmpty()) return
    var picked by remember { mutableStateOf(today) }
    val chosen = forecast[picked] ?: forecast[days.first()]
    val spray = sprayFor(chosen)
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    JwCard(modifier = Modifier.fillMaxWidth()) {
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
            Text(
                "Weather this week",
                style = MaterialTheme.typography.titleMedium,
                modifier = Modifier.weight(1f),
            )
            if (spray != null) {
                Text(
                    (if (picked == today) "" else "${dayName(picked, today)}: ") + spray.label,
                    style = MaterialTheme.typography.labelLarge,
                    color = when (spray) {
                        Spray.Good -> JwTheme.colors.forest
                        Spray.Marginal -> JwTheme.colors.peach
                        Spray.Poor -> MaterialTheme.colorScheme.error
                    },
                )
            }
        }
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = 10.dp)
                .horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            days.forEach { date ->
                val day = forecast.getValue(date)
                val (icon, sky) = skyIcon(skyFor(day.weatherCode))
                val selected = date == picked
                val name = dayName(date, today)
                val spoken = buildString {
                    append("$name, $sky")
                    day.highC?.let { append(", high $it degrees") }
                    day.lowC?.let { append(", low $it") }
                    day.windMph?.let { append(", wind $it miles an hour") }
                    day.gustMph?.let { append(", gusts $it") }
                    append(", ${day.chancePercent} percent chance of rain")
                }
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    modifier = Modifier
                        .width(72.dp)
                        .border(
                            width = if (selected) 2.dp else 1.dp,
                            color = if (selected) JwTheme.colors.forest else MaterialTheme.colorScheme.outlineVariant,
                            shape = RoundedCornerShape(14.dp),
                        )
                        .semantics { contentDescription = spoken }
                        .clickable(onClickLabel = "Show the spraying guide") { picked = date }
                        .padding(vertical = 8.dp),
                ) {
                    Text(name, style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold)
                    Icon(
                        icon,
                        contentDescription = null,
                        tint = if (icon == Icons.Outlined.WbSunny) JwTheme.colors.peach else muted,
                        modifier = Modifier.padding(vertical = 4.dp).size(20.dp),
                    )
                    Text(
                        listOfNotNull(day.highC?.let { "$it°" }, day.lowC?.let { "$it°" }).joinToString("/"),
                        style = MaterialTheme.typography.bodyMedium,
                    )
                    day.windMph?.let { wind ->
                        val gust = day.gustMph?.takeIf { it > wind + 5 }
                        Text(
                            if (gust != null) "$wind–$gust mph" else "$wind mph",
                            style = MaterialTheme.typography.labelSmall,
                            color = if ((day.gustMph ?: wind) > 25) MaterialTheme.colorScheme.error else muted,
                        )
                    }
                    Text(
                        "${day.chancePercent}% rain",
                        style = MaterialTheme.typography.labelSmall,
                        color = if (day.chancePercent >= 60) MaterialTheme.colorScheme.error else muted,
                    )
                }
            }
        }
        Text(
            "Met Office forecast for your postcode. Rain and wind are for 8am to 5pm; wind in mph, gusts after the dash. The spraying guide is rough: always follow the product label.",
            style = MaterialTheme.typography.bodySmall,
            color = muted,
            modifier = Modifier.padding(top = 8.dp),
        )
    }
}

private fun dayName(date: LocalDate, today: LocalDate): String = when (date) {
    today -> "Today"
    today.plusDays(1) -> "Tmrw"
    else -> date.dayOfWeek.getDisplayName(TextStyle.SHORT, Locale.UK)
}
