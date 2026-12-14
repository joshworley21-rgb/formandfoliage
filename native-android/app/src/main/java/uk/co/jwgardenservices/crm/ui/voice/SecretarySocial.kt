package uk.co.jwgardenservices.crm.ui.voice

import uk.co.jwgardenservices.crm.ui.common.friendly
import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.PhotoCamera
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import uk.co.jwgardenservices.crm.ui.common.JwCard
import uk.co.jwgardenservices.crm.ui.common.SegmentedPillTabs
import uk.co.jwgardenservices.crm.voice.SocialDrafts
import uk.co.jwgardenservices.crm.voice.SocialPlatform
import uk.co.jwgardenservices.crm.voice.SocialPost
import uk.co.jwgardenservices.crm.voice.SocialPostsClient
import java.io.File

/**
 * Secretary's social desk.
 *
 * Pick a platform, optionally add a note ("spring slots open"), and Secretary
 * writes a few posts from the last three weeks of visit notes and the time of
 * year. Each post can be edited, then shared with a photo from the gallery:
 * the caption is copied first, because Instagram drops shared text, and the
 * share sheet opens with the photo attached. The owner posts it themselves.
 */
@Composable
fun SecretarySocial(modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val batches by SocialDrafts.posts.collectAsStateWithLifecycle()
    var platform by rememberSaveable { mutableStateOf(SocialPlatform.Instagram) }
    var note by rememberSaveable { mutableStateOf("") }
    var writing by remember { mutableStateOf(false) }
    var photoFor by remember { mutableStateOf<SocialPost?>(null) }
    val posts = batches[platform].orEmpty()

    val picker = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        val post = photoFor ?: return@rememberLauncherForActivityResult
        photoFor = null
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch { shareWithPhoto(context, uri, post.fullText()) }
    }

    LazyColumn(
        modifier = modifier,
        verticalArrangement = Arrangement.spacedBy(10.dp),
        contentPadding = PaddingValues(bottom = 24.dp),
    ) {
        item { VoiceCard() }
        item {
            SegmentedPillTabs(
                options = SocialPlatform.entries,
                selected = platform,
                onSelect = { platform = it },
                label = { it.label },
            )
        }
        item {
            OutlinedTextField(
                value = note,
                onValueChange = { note = it.take(300) },
                label = { Text("Anything to mention? (optional)") },
                placeholder = { Text("e.g. spring slots now open in Wrexham") },
                modifier = Modifier.fillMaxWidth(),
            )
        }
        item {
            Button(
                enabled = !writing,
                onClick = {
                    writing = true
                    scope.launch {
                        SocialPostsClient.write(platform, note)
                            .onSuccess { SocialDrafts.put(platform, it) }
                            .onFailure { toast(context, it.friendly("Could not write posts")) }
                        writing = false
                    }
                },
                modifier = Modifier.fillMaxWidth(),
            ) {
                if (writing) {
                    CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                } else {
                    Icon(Icons.Outlined.AutoAwesome, contentDescription = null, modifier = Modifier.size(16.dp))
                }
                Spacer(Modifier.width(8.dp))
                Text(
                    when {
                        writing -> "Writing posts…"
                        posts.isEmpty() -> "Write posts from recent jobs"
                        else -> "Write a fresh batch"
                    },
                )
            }
        }
        if (posts.isEmpty() && !writing) {
            item {
                Text(
                    text = "Secretary reads what you've logged on visits over the last three weeks — " +
                        "never client names or addresses — and writes posts for this time of year.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        itemsIndexed(posts, key = { index, post -> "${platform.id}-$index-${post.title}" }) { index, post ->
            PostCard(
                post = post,
                onEdit = { SocialDrafts.edit(platform, index, it) },
                onCopy = { copy(context, post.fullText(), "Post copied") },
                onShareWithPhoto = {
                    photoFor = post
                    picker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
                },
                onShareText = { shareText(context, post.fullText()) },
            )
        }
    }
}

@Composable
private fun PostCard(
    post: SocialPost,
    onEdit: (String) -> Unit,
    onCopy: () -> Unit,
    onShareWithPhoto: () -> Unit,
    onShareText: () -> Unit,
) {
    JwCard(modifier = Modifier.fillMaxWidth(), padding = PaddingValues(16.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = post.title,
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
                modifier = Modifier.weight(1f),
            )
            if (post.bestTime.isNotBlank()) {
                Text(
                    text = post.bestTime,
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        Spacer(Modifier.height(8.dp))
        OutlinedTextField(
            value = post.caption,
            onValueChange = onEdit,
            minLines = 4,
            modifier = Modifier.fillMaxWidth(),
        )
        if (post.hashtags.isNotEmpty()) {
            Spacer(Modifier.height(6.dp))
            Text(
                text = post.hashtags.joinToString(" "),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.primary,
            )
        }
        if (post.photoIdea.isNotBlank()) {
            Spacer(Modifier.height(8.dp))
            Row(verticalAlignment = Alignment.Top) {
                Icon(
                    Icons.Outlined.PhotoCamera,
                    contentDescription = null,
                    modifier = Modifier.size(16.dp),
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(Modifier.width(6.dp))
                Text(
                    text = post.photoIdea,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        Spacer(Modifier.height(10.dp))
        Button(onClick = onShareWithPhoto, modifier = Modifier.fillMaxWidth()) {
            Text("Add photo and share")
        }
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            OutlinedButton(onClick = onShareText) { Text("Share text") }
            TextButton(onClick = onCopy) { Text("Copy") }
        }
    }
}

/**
 * Copy the picked photo into our own cache so the receiving app can read it
 * through our FileProvider, copy the caption (Instagram ignores shared text),
 * then open the share sheet with both.
 */
internal suspend fun shareWithPhoto(context: Context, source: Uri, text: String) {
    val shared = withContext(Dispatchers.IO) {
        runCatching {
            val dir = File(context.cacheDir, "social").apply { mkdirs() }
            dir.listFiles()?.forEach { it.delete() }
            val file = File(dir, "post-${System.currentTimeMillis()}.jpg")
            context.contentResolver.openInputStream(source)?.use { input ->
                file.outputStream().use { output -> input.copyTo(output) }
            } ?: error("Could not read that photo")
            FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
        }
    }
    val uri = shared.getOrElse {
        toast(context, it.friendly("Could not use that photo"))
        return
    }
    copy(context, text, "Caption copied — paste it in if the app doesn't fill it")
    val intent = Intent(Intent.ACTION_SEND).apply {
        type = "image/jpeg"
        putExtra(Intent.EXTRA_STREAM, uri)
        putExtra(Intent.EXTRA_TEXT, text)
        clipData = ClipData.newRawUri("Photo", uri)
        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    }
    try {
        context.startActivity(Intent.createChooser(intent, "Post to"))
    } catch (error: ActivityNotFoundException) {
        toast(context, "No app found to share to")
    }
}

private fun shareText(context: Context, text: String) {
    val intent = Intent(Intent.ACTION_SEND).apply {
        type = "text/plain"
        putExtra(Intent.EXTRA_TEXT, text)
    }
    try {
        context.startActivity(Intent.createChooser(intent, "Post to"))
    } catch (error: ActivityNotFoundException) {
        toast(context, "No app found to share to")
    }
}

private fun copy(context: Context, text: String, message: String) {
    context.getSystemService(android.content.ClipboardManager::class.java)
        ?.setPrimaryClip(ClipData.newPlainText("Post", text))
    Toast.makeText(context, message, Toast.LENGTH_SHORT).show()
}

private fun toast(context: Context, message: String) {
    Toast.makeText(context, message, Toast.LENGTH_SHORT).show()
}

/**
 * The owner's own voice and rules, which Fern's posts and Ivy's replies
 * follow: until something is saved here, the writing rules from the website
 * repository. Fern also adds to it when told a rule in chat.
 */
@Composable
private fun VoiceCard() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var voice by remember { mutableStateOf<uk.co.jwgardenservices.crm.voice.TeamStore.Voice?>(null) }
    var editing by remember { mutableStateOf(false) }
    var expanded by remember { mutableStateOf(false) }
    var draft by remember { mutableStateOf("") }
    var saving by remember { mutableStateOf(false) }
    androidx.compose.runtime.LaunchedEffect(Unit) {
        voice = uk.co.jwgardenservices.crm.voice.TeamStore.loadVoice().getOrNull()
    }

    fun save(text: String, message: String) {
        saving = true
        scope.launch {
            uk.co.jwgardenservices.crm.voice.TeamStore.saveVoice(text)
                .onSuccess {
                    voice = it
                    editing = false
                    toast(context, message)
                }
                .onFailure { toast(context, it.friendly("Couldn't save")) }
            saving = false
        }
    }

    JwCard(modifier = Modifier.fillMaxWidth(), padding = PaddingValues(16.dp)) {
        Text("Your voice & rules", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
        Text(
            when {
                voice == null -> "Fern's posts and Ivy's replies follow these."
                voice!!.isDefault -> "From your website's writing rules. Fern's posts and Ivy's replies follow them."
                else -> "Your own version. Fern's posts and Ivy's replies follow it."
            },
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Spacer(Modifier.height(8.dp))
        if (editing) {
            OutlinedTextField(
                value = draft,
                onValueChange = { draft = it.take(16_000) },
                minLines = 8,
                maxLines = 20,
                modifier = Modifier.fillMaxWidth(),
            )
            Spacer(Modifier.height(8.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(enabled = !saving, onClick = { save(draft.trim(), "Saved — Fern and Ivy will follow these") }) {
                    Text(if (saving) "Saving…" else "Save")
                }
                TextButton(onClick = { editing = false }) { Text("Cancel") }
            }
        } else {
            val current = voice
            Text(
                current?.voice ?: "Loading…",
                style = MaterialTheme.typography.bodySmall,
                maxLines = if (expanded) Int.MAX_VALUE else 6,
                overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
            )
            Spacer(Modifier.height(6.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                TextButton(onClick = { expanded = !expanded }) { Text(if (expanded) "Show less" else "Read all") }
                OutlinedButton(enabled = current != null, onClick = {
                    draft = current?.voice.orEmpty()
                    editing = true
                }) { Text("Edit") }
                if (current != null && !current.isDefault) {
                    TextButton(enabled = !saving, onClick = { save("", "Back to your website's rules") }) {
                        Text("Use website rules")
                    }
                }
            }
        }
    }
}
