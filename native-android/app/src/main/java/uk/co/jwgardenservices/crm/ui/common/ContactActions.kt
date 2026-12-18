package uk.co.jwgardenservices.crm.ui.common

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.widget.Toast
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Text
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.draw.clip
import androidx.compose.ui.Alignment
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.clickable
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Call
import androidx.compose.material.icons.outlined.Navigation
import androidx.compose.material.icons.outlined.Sms
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp

private fun launch(context: Context, intent: Intent, missing: String) {
    try {
        context.startActivity(intent)
    } catch (error: ActivityNotFoundException) {
        Toast.makeText(context, missing, Toast.LENGTH_SHORT).show()
    }
}

/** Opens the phone's dialler on [phone]. */
fun dialNumber(context: Context, phone: String) {
    launch(context, Intent(Intent.ACTION_DIAL, Uri.parse("tel:${phone.trim()}")), "No phone app found")
}

/** Opens the maps app on [address], ready to navigate. */
fun openNavigation(context: Context, address: String) {
    launch(context, Intent(Intent.ACTION_VIEW, Uri.parse("geo:0,0?q=${Uri.encode(address.trim())}")), "No maps app found")
}

/** Call, text/WhatsApp and navigate shortcuts. Buttons only appear for details that exist. */
@Composable
fun ContactButtons(
    phone: String?,
    address: String?,
    clientName: String? = null,
    defaultMessage: String? = null,
    modifier: Modifier = Modifier,
    /** Keep every icon in place, faded when there is no number or address, so lists line up. */
    alwaysShow: Boolean = false,
    /** Icon with a word under it (Call, Text, Directions), for cards with room. */
    labelled: Boolean = false,
) {
    val context = LocalContext.current
    val number = phone?.trim()?.takeIf { it.isNotEmpty() }
    val place = address?.trim()?.takeIf { it.isNotEmpty() }
    var messaging by remember { mutableStateOf(false) }
    if (number == null && place == null && !alwaysShow) return
    val faded = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.3f)

    if (labelled) {
        Row(modifier = modifier) {
            if (number != null) {
                LabelledAction(Icons.Outlined.Call, "Call") {
                    launch(context, Intent(Intent.ACTION_DIAL, Uri.parse("tel:$number")), "No phone app found")
                }
                LabelledAction(Icons.Outlined.Sms, "Text") { messaging = true }
            }
            if (place != null) {
                LabelledAction(Icons.Outlined.Navigation, "Directions") {
                    launch(context, Intent(Intent.ACTION_VIEW, Uri.parse("geo:0,0?q=${Uri.encode(place)}")), "No maps app found")
                }
            }
        }
        if (messaging && number != null) {
            MessageDialog(
                phone = number,
                title = if (clientName.isNullOrBlank()) "Message" else "Message $clientName",
                initialMessage = defaultMessage ?: "Hi ${clientName ?: "there"}, ",
                onDismiss = { messaging = false },
            )
        }
        return
    }

    Row(modifier = modifier) {
        if (number == null && alwaysShow) {
            IconButton(onClick = {}, enabled = false) {
                Icon(Icons.Outlined.Call, contentDescription = "No phone number saved", tint = faded, modifier = Modifier.size(22.dp))
            }
            IconButton(onClick = {}, enabled = false) {
                Icon(Icons.Outlined.Sms, contentDescription = null, tint = faded, modifier = Modifier.size(22.dp))
            }
        }
        if (number != null) {
            IconButton(
                onClick = { launch(context, Intent(Intent.ACTION_DIAL, Uri.parse("tel:$number")), "No phone app found") },
            ) {
                Icon(Icons.Outlined.Call, contentDescription = "Call", tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(22.dp))
            }
            IconButton(onClick = { messaging = true }) {
                Icon(Icons.Outlined.Sms, contentDescription = "Text or WhatsApp", tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(22.dp))
            }
        }
        if (place != null) {
            IconButton(
                onClick = {
                    val uri = Uri.parse("geo:0,0?q=${Uri.encode(place)}")
                    launch(context, Intent(Intent.ACTION_VIEW, uri), "No maps app found")
                },
            ) {
                Icon(Icons.Outlined.Navigation, contentDescription = "Navigate", tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(22.dp))
            }
        } else if (alwaysShow) {
            IconButton(onClick = {}, enabled = false) {
                Icon(Icons.Outlined.Navigation, contentDescription = "No address saved", tint = faded, modifier = Modifier.size(22.dp))
            }
        }
    }

    if (messaging && number != null) {
        MessageDialog(
            phone = number,
            title = if (clientName.isNullOrBlank()) "Message" else "Message $clientName",
            initialMessage = defaultMessage ?: "Hi ${clientName ?: "there"}, ",
            onDismiss = { messaging = false },
        )
    }
}


/** A card action: icon with a short word under it, a comfortable 64dp wide target. */
@Composable
fun LabelledAction(
    icon: ImageVector,
    label: String,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        modifier = modifier
            .widthIn(min = 64.dp)
            .clip(RoundedCornerShape(12.dp))
            .clickable(role = Role.Button, onClick = onClick)
            .padding(horizontal = 6.dp, vertical = 6.dp),
    ) {
        Icon(icon, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(22.dp))
        Text(
            label,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.primary,
            maxLines = 1,
        )
    }
}
