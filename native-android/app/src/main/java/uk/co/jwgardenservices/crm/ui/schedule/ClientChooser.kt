package uk.co.jwgardenservices.crm.ui.schedule

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.PersonAdd
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material3.IconButton
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import java.time.LocalDate
import uk.co.jwgardenservices.crm.data.model.Client
import uk.co.jwgardenservices.crm.data.model.ClientDraft
import uk.co.jwgardenservices.crm.data.model.ScheduledJob
import uk.co.jwgardenservices.crm.domain.RotaBooking
import uk.co.jwgardenservices.crm.ui.theme.JwTokens

/** A client being added while booking them in. */
internal data class NewClientFields(
    val name: String = "",
    val address: String = "",
    val phone: String = "",
    val rate: String = "",
) {
    fun draft(): ClientDraft = ClientDraft(
        name = name.trim(),
        address = address.trim().ifBlank { null },
        phone = phone.trim().ifBlank { null },
        billingMode = "hourly",
        hourlyRate = rate.trim().removePrefix("£").toDoubleOrNull() ?: 0.0,
    )
}

/**
 * Who a booking is for: type a few letters and tap, with clients not on the
 * rota yet first, or add someone new on the spot.
 */
@Composable
internal fun ClientChooser(
    clients: List<Client>,
    jobs: List<ScheduledJob>,
    selectedId: String,
    onSelect: (String) -> Unit,
    newClient: NewClientFields?,
    onNewClient: (NewClientFields?) -> Unit,
    canAddNew: Boolean,
) {
    var query by rememberSaveable { mutableStateOf("") }
    val selected = clients.firstOrNull { it.id == selectedId }

    when {
        selected != null -> Surface(
            shape = RoundedCornerShape(JwTokens.smallRadius),
            color = MaterialTheme.colorScheme.secondary,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Row(Modifier.padding(start = 14.dp, end = 4.dp, top = 4.dp, bottom = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(selected.name, style = MaterialTheme.typography.titleMedium)
                    selected.address?.takeIf { it.isNotBlank() }?.let {
                        Text(it.lineSequence().first(), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
                    }
                }
                TextButton(onClick = { onSelect("") }) { Text("Change") }
            }
        }

        newClient != null -> Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("New client", style = MaterialTheme.typography.titleSmall)
            OutlinedTextField(
                value = newClient.name,
                onValueChange = { onNewClient(newClient.copy(name = it)) },
                label = { Text("Name") },
                singleLine = true,
                keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Words),
                modifier = Modifier.fillMaxWidth(),
            )
            OutlinedTextField(
                value = newClient.address,
                onValueChange = { onNewClient(newClient.copy(address = it)) },
                label = { Text("Address (optional)") },
                singleLine = true,
                keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Words),
                modifier = Modifier.fillMaxWidth(),
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = newClient.phone,
                    onValueChange = { onNewClient(newClient.copy(phone = it)) },
                    label = { Text("Phone") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Phone),
                    modifier = Modifier.weight(1.4f),
                )
                OutlinedTextField(
                    value = newClient.rate,
                    onValueChange = { onNewClient(newClient.copy(rate = it)) },
                    label = { Text("£ / hour") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    modifier = Modifier.weight(1f),
                )
            }
            Text(
                "Saved to Clients when you book. Add their email and the rest there later.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            TextButton(onClick = { onNewClient(null) }) { Text("Pick an existing client instead") }
        }

        else -> Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            OutlinedTextField(
                value = query,
                onValueChange = { query = it },
                label = { Text("Find a client") },
                placeholder = { Text("Start typing a name") },
                leadingIcon = { Icon(Icons.Outlined.Search, contentDescription = null) },
                trailingIcon = {
                    if (query.isNotEmpty()) {
                        IconButton(onClick = { query = "" }) {
                            Icon(Icons.Outlined.Close, contentDescription = "Clear client search")
                        }
                    }
                },
                singleLine = true,
                keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Words),
                modifier = Modifier.fillMaxWidth(),
            )
            val suggestions = RotaBooking.suggestions(clients, jobs, query, LocalDate.now())
            if (query.isBlank() && suggestions.isNotEmpty()) {
                Text(
                    "Not on the rota yet",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = 4.dp),
                )
            }
            if (query.isNotBlank() && suggestions.isEmpty()) {
                Text(
                    "No matching clients",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(vertical = 8.dp),
                )
            }
            suggestions.forEachIndexed { index, suggestion ->
                if (index > 0) HorizontalDivider()
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { onSelect(suggestion.client.id) }
                        .heightIn(min = 48.dp)
                        .padding(vertical = 10.dp, horizontal = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
                        Text(suggestion.client.name, style = MaterialTheme.typography.bodyLarge)
                        suggestion.client.address?.lineSequence()?.firstOrNull { it.isNotBlank() }?.let {
                            Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                    // With nothing typed the heading already says "not on the rota yet".
                    if (query.isNotBlank()) Text(
                        if (suggestion.onRota) "On the rota" else "Not booked",
                        style = MaterialTheme.typography.labelMedium,
                        color = if (suggestion.onRota) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.primary,
                    )
                }
            }
            if (canAddNew && RotaBooking.exactMatch(clients, query) == null) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable {
                            onNewClient(NewClientFields(name = query.trim().split(Regex("\\s+")).joinToString(" ") { w -> w.replaceFirstChar { it.uppercase() } }))
                        }
                        .padding(vertical = 10.dp, horizontal = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(Icons.Outlined.PersonAdd, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                    Spacer(Modifier.width(10.dp))
                    Text(
                        if (query.isBlank()) "Add a new client" else "Add “${query.trim()}” as a new client",
                        style = MaterialTheme.typography.bodyLarge,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.primary,
                    )
                }
            }
        }
    }
}
