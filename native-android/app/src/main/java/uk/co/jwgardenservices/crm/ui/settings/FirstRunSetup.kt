package uk.co.jwgardenservices.crm.ui.settings

import android.content.Context
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import uk.co.jwgardenservices.crm.core.Branding
import uk.co.jwgardenservices.crm.data.model.Settings
import uk.co.jwgardenservices.crm.ui.CrmViewModel
import uk.co.jwgardenservices.crm.ui.common.CompactScreenHeader
import uk.co.jwgardenservices.crm.ui.common.friendly
import uk.co.jwgardenservices.crm.ui.theme.JwTokens

/**
 * The first time a new workspace opens: the few details every invoice and
 * quote needs, the logo, and the optional time on site. Shown once, only when
 * the business has no contact details yet, and skippable.
 */
object FirstRunSetup {
    private const val PREFS = "first-run"
    private const val DONE = "done"

    fun isDone(context: Context): Boolean =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean(DONE, false)

    fun markDone(context: Context) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putBoolean(DONE, true).apply()
    }

    /**
     * Only once the settings have loaded (never on a guess, which could save
     * defaults over a real business) and only when nothing has been filled in.
     */
    fun needed(settings: Settings?): Boolean =
        settings != null &&
            settings.phone.isNullOrBlank() &&
            settings.email.isNullOrBlank() &&
            settings.address.isNullOrBlank()
}

@Composable
fun FirstRunSetupScreen(
    viewModel: CrmViewModel,
    settings: Settings,
    onDone: () -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var form by remember(settings) { mutableStateOf(formOf(settings)) }
    var saving by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var logoVersion by remember { mutableIntStateOf(0) }
    val logo = remember(logoVersion) { Branding.load(context)?.asImageBitmap() }
    val pickLogo = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri != null) {
            scope.launch {
                if (Branding.save(context, uri)) {
                    logoVersion++
                } else {
                    Toast.makeText(context, "That image couldn't be read", Toast.LENGTH_SHORT).show()
                }
            }
        }
    }

    Column(Modifier.fillMaxSize().imePadding()) {
        CompactScreenHeader(title = "Welcome", subtitle = "Two minutes to set up your business")
        Column(
            modifier = Modifier
                .weight(1f)
                .verticalScroll(rememberScrollState())
                .padding(JwTokens.screenPadding),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Text(
                "These go on every invoice and quote. You can change them any time in " +
                    "Settings → Your business.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            OutlinedTextField(
                value = form.businessName,
                onValueChange = { form = form.copy(businessName = it) },
                label = { Text("Business name") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
            OutlinedTextField(
                value = form.phone,
                onValueChange = { form = form.copy(phone = it) },
                label = { Text("Phone") },
                singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Phone),
                modifier = Modifier.fillMaxWidth(),
            )
            OutlinedTextField(
                value = form.email,
                onValueChange = { form = form.copy(email = it) },
                label = { Text("Email") },
                singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email),
                modifier = Modifier.fillMaxWidth(),
            )
            OutlinedTextField(
                value = form.address,
                onValueChange = { form = form.copy(address = it) },
                label = { Text("Business address") },
                minLines = 2,
                modifier = Modifier.fillMaxWidth(),
            )
            OutlinedTextField(
                value = form.bankDetails,
                onValueChange = { form = form.copy(bankDetails = it) },
                label = { Text("Bank details for invoices (optional)") },
                minLines = 2,
                modifier = Modifier.fillMaxWidth(),
            )

            Row(verticalAlignment = Alignment.CenterVertically) {
                Surface(
                    shape = RoundedCornerShape(JwTokens.smallRadius),
                    color = MaterialTheme.colorScheme.surfaceVariant,
                    modifier = Modifier.width(96.dp).height(64.dp),
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        if (logo != null) {
                            Image(
                                bitmap = logo,
                                contentDescription = "Business logo",
                                contentScale = ContentScale.Fit,
                                modifier = Modifier.padding(6.dp),
                            )
                        } else {
                            Text("No logo", style = MaterialTheme.typography.labelSmall)
                        }
                    }
                }
                Spacer(Modifier.width(12.dp))
                OutlinedButton(onClick = { pickLogo.launch("image/*") }) {
                    Text(if (logo == null) "Add your logo" else "Change logo")
                }
            }

            SiteTrackingCard()

            error?.let {
                Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
            }
        }
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.fillMaxWidth().padding(JwTokens.screenPadding),
        ) {
            TextButton(onClick = onDone, enabled = !saving) { Text("Skip for now") }
            Spacer(Modifier.weight(1f))
            Button(
                enabled = !saving && form.businessName.isNotBlank(),
                onClick = {
                    scope.launch {
                        saving = true
                        error = null
                        try {
                            viewModel.saveSettings(form.toDraft())
                            onDone()
                        } catch (failure: Exception) {
                            error = failure.friendly("Couldn't save. Check your signal and try again.")
                        } finally {
                            saving = false
                        }
                    }
                },
            ) { Text(if (saving) "Saving…" else "Done") }
        }
        Spacer(Modifier.height(8.dp))
    }
}
