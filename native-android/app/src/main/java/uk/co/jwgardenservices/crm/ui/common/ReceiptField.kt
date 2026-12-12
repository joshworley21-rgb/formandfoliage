package uk.co.jwgardenservices.crm.ui.common

import android.content.Intent
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.PhotoCamera
import androidx.compose.material.icons.outlined.PhotoLibrary
import androidx.compose.material.icons.outlined.ReceiptLong
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import uk.co.jwgardenservices.crm.ui.schedule.ImageCompression

/**
 * A receipt for a cost: take a photo or pick one, and it is uploaded straight
 * away (it needs signal) and kept with the cost for the tax return.
 */
@Composable
fun ReceiptField(
    path: String?,
    onPath: (String?) -> Unit,
    upload: suspend (ByteArray) -> String,
    linkFor: suspend (String) -> String,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var cameraFile by remember { mutableStateOf<File?>(null) }

    fun send(uri: Uri) {
        scope.launch {
            busy = true
            error = null
            try {
                val bytes = withContext(Dispatchers.IO) { ImageCompression.compress(context, uri) }
                    ?: error("Could not read that photo")
                onPath(upload(bytes))
            } catch (failure: Exception) {
                error = failure.message ?: "Couldn't add the receipt"
            } finally {
                busy = false
            }
        }
    }

    val gallery = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri -> uri?.let(::send) }
    val camera = rememberLauncherForActivityResult(ActivityResultContracts.TakePicture()) { taken ->
        val file = cameraFile
        if (taken && file != null) {
            send(FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file))
        }
    }

    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Outlined.ReceiptLong, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
            Spacer(Modifier.width(8.dp))
            Text(
                when {
                    busy -> "Adding receipt…"
                    path != null -> "Receipt attached"
                    else -> "Receipt"
                },
                style = MaterialTheme.typography.bodyMedium,
                modifier = Modifier.weight(1f),
            )
            if (busy) CircularProgressIndicator(strokeWidth = 2.dp, modifier = Modifier.size(18.dp))
        }
        Row {
            if (path == null) {
                TextButton(enabled = !busy, onClick = {
                    val dir = File(context.cacheDir, "receipts").apply { mkdirs() }
                    val file = File(dir, "receipt-${System.currentTimeMillis()}.jpg")
                    cameraFile = file
                    camera.launch(FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file))
                }) {
                    Icon(Icons.Outlined.PhotoCamera, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("Take photo")
                }
                TextButton(enabled = !busy, onClick = { gallery.launch("image/*") }) {
                    Icon(Icons.Outlined.PhotoLibrary, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("From photos")
                }
            } else {
                TextButton(enabled = !busy, onClick = {
                    scope.launch {
                        runCatching { linkFor(path) }
                            .onSuccess { url -> context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url))) }
                            .onFailure { error = "Couldn't open it: ${it.message ?: "no signal"}" }
                    }
                }) { Text("View") }
                TextButton(enabled = !busy, onClick = { onPath(null) }) {
                    Text("Remove", color = MaterialTheme.colorScheme.error)
                }
            }
        }
        error?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error) }
    }
}
