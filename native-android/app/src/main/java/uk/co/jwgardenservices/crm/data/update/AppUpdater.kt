package uk.co.jwgardenservices.crm.data.update

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.core.content.FileProvider
import java.io.File
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import okhttp3.OkHttpClient
import okhttp3.Request
import uk.co.jwgardenservices.crm.BuildConfig
import uk.co.jwgardenservices.crm.core.CrashLog

/**
 * Updates straight from the GitHub releases, so a new version is one tap
 * instead of a trip to GitHub in the browser.
 *
 * A release says which build it is in its notes ("Build 312"), the same number
 * as the APK's versionCode; it is newer when that number is higher than ours.
 * The APK is signed with the same key, so Android installs it over this one
 * and keeps the data.
 */
object AppUpdater {
    private const val TAG = "AppUpdater"
    private const val LATEST = "https://api.github.com/repos/joshworley21-rgb/formandfoliage/releases/latest"
    private const val PREFS = "app-updater"
    private const val CHECKED_AT = "checked-at"
    private const val CHECK_EVERY_MS = 6 * 60 * 60 * 1000L

    data class Release(val tag: String, val build: Int, val apkUrl: String, val bytes: Long)

    sealed interface State {
        data object Idle : State
        data class Available(val release: Release) : State
        data class Downloading(val release: Release, val progress: Float) : State
        /** Android needs "Install unknown apps" allowed for this app first. */
        data class NeedsPermission(val release: Release, val file: File) : State
        data class Failed(val release: Release, val message: String) : State
    }

    @Volatile
    private var checkedThisRun = false

    private val _state = MutableStateFlow<State>(State.Idle)
    val state: StateFlow<State> = _state.asStateFlow()

    private val client = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(60, TimeUnit.SECONDS)
        .build()

    private val json = Json { ignoreUnknownKeys = true }

    @Serializable
    private data class GitHubRelease(
        @SerialName("tag_name") val tag: String = "",
        val body: String? = null,
        val draft: Boolean = false,
        val prerelease: Boolean = false,
        val assets: List<Asset> = emptyList(),
    )

    @Serializable
    private data class Asset(
        val name: String = "",
        @SerialName("browser_download_url") val url: String = "",
        val size: Long = 0,
    )

    /** The build number in a release's notes, or null for releases made before it was added. */
    internal fun buildOf(notes: String?): Int? =
        notes?.let { Regex("""\bBuild (\d+)\b""").find(it)?.groupValues?.get(1)?.toIntOrNull() }

    /**
     * Looks for a newer release, at most every few hours unless [force]d.
     * Never throws: no signal or a GitHub hiccup just means no update shown.
     */
    suspend fun check(context: Context, force: Boolean = false): Boolean = withContext(Dispatchers.IO) {
        if (_state.value is State.Downloading) return@withContext true
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val now = System.currentTimeMillis()
        // Once when the app starts, then every few hours while it stays open.
        if (!force && checkedThisRun && now - prefs.getLong(CHECKED_AT, 0) < CHECK_EVERY_MS) {
            return@withContext true
        }
        runCatching {
            val request = Request.Builder()
                .url(LATEST)
                .header("Accept", "application/vnd.github+json")
                .build()
            val release = client.newCall(request).execute().use { response ->
                if (!response.isSuccessful) error("GitHub said ${response.code}")
                json.decodeFromString(GitHubRelease.serializer(), response.body?.string().orEmpty())
            }
            prefs.edit().putLong(CHECKED_AT, now).apply()
            checkedThisRun = true
            val build = buildOf(release.body)
            val apk = release.assets.firstOrNull { it.name.endsWith(".apk") }
            if (release.draft || release.prerelease || build == null || apk == null || build <= BuildConfig.VERSION_CODE) {
                if (_state.value is State.Available) _state.value = State.Idle
                return@runCatching
            }
            _state.value = State.Available(Release(release.tag, build, apk.url, apk.size))
        }.onFailure { CrashLog.note(context, TAG, "update check failed: ${it.message}") }.isSuccess
    }

    private fun apkFile(context: Context, release: Release): File =
        File(File(context.cacheDir, "updates").apply { mkdirs() }, "form-and-foliage-${release.build}.apk")

    /** Downloads the APK (or reuses a finished download) and opens Android's installer. */
    suspend fun install(context: Context, release: Release) = withContext(Dispatchers.IO) {
        val app = context.applicationContext
        val file = apkFile(app, release)
        if (!(file.isFile && (release.bytes <= 0 || file.length() == release.bytes))) {
            _state.value = State.Downloading(release, 0f)
            try {
                download(release, file)
            } catch (error: Exception) {
                CrashLog.note(app, TAG, "update download failed: ${error.message}")
                file.delete()
                _state.value = State.Failed(release, "Couldn't download the update. Check your signal and try again.")
                return@withContext
            }
        }
        openInstaller(app, release, file)
    }

    private fun download(release: Release, file: File) {
        val part = File(file.parentFile, "${file.name}.part")
        val request = Request.Builder().url(release.apkUrl).build()
        client.newCall(request).execute().use { response ->
            if (!response.isSuccessful) error("download returned ${response.code}")
            val body = response.body ?: error("empty download")
            val total = body.contentLength().takeIf { it > 0 } ?: release.bytes
            body.byteStream().use { input ->
                part.outputStream().use { output ->
                    val buffer = ByteArray(64 * 1024)
                    var done = 0L
                    var lastShown = 0f
                    while (true) {
                        val read = input.read(buffer)
                        if (read < 0) break
                        output.write(buffer, 0, read)
                        done += read
                        if (total > 0) {
                            val progress = (done.toFloat() / total).coerceIn(0f, 1f)
                            if (progress - lastShown >= 0.02f) {
                                lastShown = progress
                                _state.value = State.Downloading(release, progress)
                            }
                        }
                    }
                }
            }
        }
        if (release.bytes > 0 && part.length() != release.bytes) {
            part.delete()
            error("download was incomplete")
        }
        if (!part.renameTo(file)) error("couldn't save the download")
    }

    private fun openInstaller(context: Context, release: Release, file: File) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && !context.packageManager.canRequestPackageInstalls()) {
            _state.value = State.NeedsPermission(release, file)
            context.startActivity(
                Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${context.packageName}"))
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            )
            return
        }
        _state.value = State.Available(release)
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
        context.startActivity(
            Intent(Intent.ACTION_VIEW)
                .setDataAndType(uri, "application/vnd.android.package-archive")
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK),
        )
    }
}
