package uk.co.jwgardenservices.crm.voice

import uk.co.jwgardenservices.crm.ui.common.friendly
import android.app.ActivityManager
import android.content.Context
import com.google.ai.edge.litertlm.Backend
import com.google.ai.edge.litertlm.Content
import com.google.ai.edge.litertlm.Contents
import com.google.ai.edge.litertlm.Conversation
import com.google.ai.edge.litertlm.ConversationConfig
import com.google.ai.edge.litertlm.Engine
import com.google.ai.edge.litertlm.EngineConfig
import com.google.ai.edge.litertlm.ExperimentalApi
import com.google.ai.edge.litertlm.ExperimentalFlags
import com.google.ai.edge.litertlm.SamplerConfig
import com.google.ai.edge.litertlm.SpeculativeDecodingConfig
import com.google.ai.edge.litertlm.SpeculativeDecodingMode
import com.google.ai.edge.litertlm.ThinkingConfig
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import uk.co.jwgardenservices.crm.core.CrashLog

/**
 * Free, fully local "thinking".
 *
 * A small instruct model is enough for short answers and for labelling a
 * sentence without a cloud key. The owner can also install a larger model and
 * switch to it; the small one stays the fallback when memory is short. Nothing
 * is loaded at startup: the first question that needs a model pays a one-off
 * load, and it is closed again after a few idle minutes so the speech models
 * keep the RAM.
 */
object LocalLlm {
    private const val TAG = "LocalLlm"
    private const val DIR = "local-llm"
    private const val IDLE_CLOSE_MS = 300_000L
    private const val SIZES = "llm-sizes"

    /** Tries per download: a phone on the move drops the connection now and then. */
    private const val DOWNLOAD_TRIES = 6

    sealed interface State {
        data object Idle : State
        data class Working(val done: Long, val total: Long) : State {
            val progress: Float
                get() = if (total <= 0) 0f else (done.toDouble() / total).toFloat().coerceIn(0f, 1f)
        }
        data object Done : State
        data class Failed(val message: String) : State
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val states = LlmModel.entries.associateWith { MutableStateFlow<State>(State.Idle) }
    private val jobs = HashMap<LlmModel, Job>()

    /** Download state of the small model. */
    val state: StateFlow<State> = stateFor(LlmModel.Small)

    fun stateFor(model: LlmModel): StateFlow<State> = states.getValue(model).asStateFlow()

    /** An engine, the model it holds, and which job it was loaded for. */
    private class Loaded(val engine: Engine, val model: LlmModel, val smart: Boolean)

    private var idleJob: Job? = null

    /** The model that answered last, for the phone check (the clever one can fall back to the fast one). */
    @Volatile
    var lastUsed: LlmModel? = null
        private set
    private var loaded: Loaded? = null
    private val loadLock = Any()

    fun file(context: Context, model: LlmModel = LlmModel.Small): File {
        removeRetired(context)
        return File(File(context.filesDir, DIR), model.fileName)
    }

    @Volatile
    private var retiredChecked = false

    /** Deletes models an earlier version downloaded and no longer uses (Qwen3 1.7B, ~1 GB). */
    private fun removeRetired(context: Context) {
        if (retiredChecked) return
        retiredChecked = true
        val dir = File(context.filesDir, DIR)
        for (name in LlmModel.entries.flatMap { it.retiredFiles }) {
            for (f in listOf(File(dir, name), File(dir, "$name.part"))) {
                if (f.exists() && f.delete()) CrashLog.note(context, TAG, "removed old model $name")
            }
        }
    }

    private fun partFile(context: Context, model: LlmModel): File =
        File(File(context.filesDir, DIR), "${model.fileName}.part")

    fun isInstalled(context: Context, model: LlmModel): Boolean = file(context, model).let {
        it.isFile && it.length() == expectedBytes(context, model)
    }

    /**
     * The file's real size: what the server last reported, else the size written
     * into [LlmModel]. Hugging Face files are sometimes re-uploaded at a new size,
     * and a hard-coded size alone then leaves a finished download "incomplete".
     */
    fun expectedBytes(context: Context, model: LlmModel): Long =
        context.getSharedPreferences(SIZES, Context.MODE_PRIVATE).getLong(model.id, 0L)
            .takeIf { it > 0 } ?: model.bytes

    private fun rememberSize(context: Context, model: LlmModel, bytes: Long) {
        if (bytes <= 0 || bytes == expectedBytes(context, model)) return
        context.getSharedPreferences(SIZES, Context.MODE_PRIVATE).edit().putLong(model.id, bytes).apply()
        CrashLog.note(context, TAG, "${model.id}: server says the file is $bytes bytes")
    }

    /** True when any local model is installed. */
    fun isInstalled(context: Context): Boolean =
        LlmModel.entries.any { isInstalled(context, it) }

    fun savedBytes(context: Context, model: LlmModel = LlmModel.Small): Long =
        maxOf(file(context, model).length(), partFile(context, model).length())
            .coerceIn(0L, expectedBytes(context, model))

    fun start(context: Context, model: LlmModel = LlmModel.Small) {
        if (jobs[model]?.isActive == true) return
        val app = context.applicationContext
        val flow = states.getValue(model)
        jobs[model] = scope.launch {
            try {
                var attempt = 1
                while (true) {
                    try {
                        download(app, model, flow)
                        break
                    } catch (dropped: IOException) {
                        // A dropped connection resumes where it stopped; give up only
                        // after several tries in a row.
                        if (attempt >= DOWNLOAD_TRIES) throw dropped
                        CrashLog.note(app, TAG, "${model.id} download try $attempt failed (${dropped.message}); resuming")
                        delay(3_000L * attempt)
                        attempt++
                    }
                }
                flow.value = State.Done
            } catch (cancelled: kotlinx.coroutines.CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                CrashLog.note(app, TAG, "${model.id} download failed: ${error.message}")
                flow.value = State.Failed(error.friendly("Download failed."))
            }
        }
    }

    fun cancel(model: LlmModel = LlmModel.Small) {
        jobs[model]?.cancel()
        states.getValue(model).value = State.Idle
    }

    fun clearResult(model: LlmModel = LlmModel.Small) {
        if (jobs[model]?.isActive != true) states.getValue(model).value = State.Idle
    }

    fun remove(context: Context, model: LlmModel = LlmModel.Small) {
        cancel(model)
        release()
        forgetCrash(context, model)
        file(context, model).delete()
        partFile(context, model).delete()
        states.getValue(model).value = State.Idle
    }

    suspend fun generate(
        context: Context,
        system: String,
        question: String,
        maxTokens: Int = 80,
        temperature: Double = 0.4,
        smart: Boolean = false,
        only: LlmModel? = null,
    ): String? = generate(context, { system }, question, maxTokens, temperature, smart, only)

    /**
     * [systemFor] runs once the model is chosen, so slower models can be given a shorter prompt.
     * [only] loads that one model and no stand-in, for the phone check's speed test.
     */
    suspend fun generate(
        context: Context,
        systemFor: (LlmModel) -> String,
        question: String,
        maxTokens: Int = 80,
        temperature: Double = 0.4,
        smart: Boolean = false,
        only: LlmModel? = null,
    ): String? = withContext(Dispatchers.Default) {
        val app = context.applicationContext
        // A new question cancels the pending idle close; otherwise the timer
        // could shut the engine down mid-generation.
        idleJob?.cancel()
        idleJob = null
        val ready = load(app, smart, only) ?: return@withContext null
        lastUsed = ready.model

        val answer: String? = runCatching {
            val conversation: Conversation = ready.engine.createConversation(
                configFor(ready.model, systemFor(ready.model), maxTokens, temperature),
            )
            try {
                val started = System.nanoTime()
                val message = conversation.sendMessage(question)
                note(app, ready.model, "answered", started)
                logBenchmark(app, ready.model, conversation)
                ThinkFilter.clean(
                    message.contents.contents
                        .filterIsInstance<Content.Text>()
                        .joinToString(" ") { it.text },
                )
            } finally {
                runCatching { conversation.close() }
            }
        }.onFailure {
            CrashLog.note(app, TAG, "generate failed: ${it.message}")
        }.getOrNull()?.trim()
        afterReply(ready)
        answer?.takeIf { it.isNotBlank() }
    }

    /**
     * The reply as it is generated, so the first sentence can be spoken while
     * the rest is still being written. Cancelling the collector stops the
     * model. Emits nothing when no model is installed or memory is short.
     */
    fun stream(
        context: Context,
        system: String,
        question: String,
        maxTokens: Int = 100,
        smart: Boolean = false,
    ): Flow<String> = stream(context, { system }, question, maxTokens, smart)

    fun stream(
        context: Context,
        systemFor: (LlmModel) -> String,
        question: String,
        maxTokens: Int = 100,
        smart: Boolean = false,
    ): Flow<String> = flow {
        val app = context.applicationContext
        idleJob?.cancel()
        idleJob = null
        val ready = load(app, smart) ?: return@flow
        val conversation: Conversation = ready.engine.createConversation(
            configFor(ready.model, systemFor(ready.model), maxTokens, 0.4),
        )
        var finished = false
        var firstWord = true
        val thoughts = ThinkFilter()
        val started = System.nanoTime()
        try {
            conversation.sendMessageAsync(question).collect { message ->
                val text = thoughts.feed(
                    message.contents.contents
                        .filterIsInstance<Content.Text>()
                        .joinToString("") { it.text },
                ).let { if (firstWord) it.trimStart() else it }
                if (text.isNotEmpty()) {
                    if (firstWord) {
                        firstWord = false
                        note(app, ready.model, "first words", started)
                    }
                    emit(text)
                }
            }
            thoughts.finish().takeIf { it.isNotBlank() }?.let { emit(it) }
            finished = true
            note(app, ready.model, "reply finished", started)
            logBenchmark(app, ready.model, conversation)
        } finally {
            if (!finished) runCatching { conversation.cancelProcess() }
            runCatching { conversation.close() }
            afterReply(ready)
        }
    }.flowOn(Dispatchers.Default)

    /**
     * Load in the background while the call is already open, so the first
     * question does not wait ~12 s for the engine. Still call-scoped: it is
     * never loaded at app start, and it closes on the usual idle timer.
     */
    suspend fun warm(context: Context, smart: Boolean = false): Unit = withContext(Dispatchers.Default) {
        val app = context.applicationContext
        idleJob?.cancel()
        idleJob = null
        runCatching { load(app, smart) }
        // Warmed but unused, it still goes after the idle timeout.
        scheduleIdleClose()
        Unit
    }

    private fun configFor(
        model: LlmModel,
        system: String,
        maxTokens: Int,
        temperature: Double,
    ): ConversationConfig {
        val sampler = SamplerConfig(topK = 40, topP = 0.95, temperature = temperature)
        return if (model.reasonsByDefault) {
            ConversationConfig(
                systemInstruction = Contents.of(system),
                samplerConfig = sampler,
                maxOutputToken = maxTokens,
                thinkingConfig = ThinkingConfig(false),
                extraContext = mapOf("enable_thinking" to false),
            )
        } else {
            ConversationConfig(
                systemInstruction = Contents.of(system),
                samplerConfig = sampler,
                maxOutputToken = maxTokens,
            )
        }
    }

    /** The runtime's own numbers: time to first token and prefill and decode speed. */
    @OptIn(ExperimentalApi::class)
    private fun logBenchmark(app: Context, model: LlmModel, conversation: Conversation) {
        runCatching {
            val info = conversation.getBenchmarkInfo()
            lastTiming = Timing(
                firstWordSeconds = info.timeToFirstTokenInSecond.toDouble(),
                readTokensPerSecond = info.lastPrefillTokensPerSecond.toDouble(),
                writeTokensPerSecond = info.lastDecodeTokensPerSecond.toDouble(),
                writtenTokens = info.lastDecodeTokenCount.toLong(),
            )
            CrashLog.note(
                app,
                TAG,
                "${model.id}: TTFT ${"%.2f".format(info.timeToFirstTokenInSecond)} s, " +
                    "prefill ${info.lastPrefillTokenCount} tokens at " +
                    "${"%.0f".format(info.lastPrefillTokensPerSecond)} tok/s, " +
                    "decode ${info.lastDecodeTokenCount} tokens at " +
                    "${"%.1f".format(info.lastDecodeTokensPerSecond)} tok/s",
            )
        }.onFailure {
            lastTiming = null
            CrashLog.note(app, TAG, "${model.id}: timing unavailable (${it.message})")
        }
    }

    /** The runtime's timings for the last reply, for the phone check's speed test. */
    data class Timing(
        val firstWordSeconds: Double,
        val readTokensPerSecond: Double,
        val writeTokensPerSecond: Double,
        val writtenTokens: Long,
    )

    @Volatile
    var lastTiming: Timing? = null
        private set

    /** The runtime only collects timings when asked to, before an engine is created. */
    @OptIn(ExperimentalApi::class)
    private fun enableTimings() {
        runCatching { ExperimentalFlags.enableBenchmark = true }
    }

    /** Wall-clock timings in the assistant log, so a model can be judged on the phone it runs on. */
    private fun note(app: Context, model: LlmModel, what: String, startedNanos: Long) {
        val seconds = (System.nanoTime() - startedNanos) / 1_000_000_000.0
        CrashLog.note(app, TAG, "${model.id}: $what after ${"%.1f".format(seconds)} s")
    }

    private fun load(app: Context, smart: Boolean = false, only: LlmModel? = null): Loaded? = synchronized(loadLock) {
        // A model that took the app down while loading is not tried again until it
        // is removed and downloaded afresh, or the owner asks for it again.
        val installed = LlmModel.entries.filter { isInstalled(app, it) && !GpuGuard.isBad(app, it, LOAD) }.toSet()
        val wanted = when {
            only != null -> only
            smart -> LlmModel.cleverest(installed)
            else -> LlmModel.Small
        }
        loaded?.let { current ->
            val reuse = if (only != null) current.model == only else current.smart == smart
            if (reuse) return@synchronized current
            // The other job needs the other model: only one is ever held.
            runCatching { current.engine.close() }
            loaded = null
        }
        val free = availableMb(app)
        val options = LlmModel.candidates(wanted, installed, free)
            .let { all -> if (only != null) all.filter { it == only } else all }
        if (options.isEmpty()) {
            CrashLog.note(app, TAG, "no installed local model fits the free memory")
            return@synchronized null
        }
        for (model in options) {
            // Written down before anything is opened: if the phone runs out of memory
            // and kills the app mid-load, the next start finds it unfinished and skips
            // this model, so typed chat never crashes on it again.
            if (!GpuGuard.allowed(app, model, LOAD)) continue
            CrashLog.note(app, TAG, "${model.id}: loading with $free MB free")
            GpuGuard.starting(app, model, LOAD)
            val engine = openOn(app, model, free)
            GpuGuard.finished(app, model, worked = true, what = LOAD)
            if (engine != null) return@synchronized Loaded(engine, model, smart).also { loaded = it }
        }
        null
    }

    private fun openOn(app: Context, model: LlmModel, free: Long): Engine? {
        // The clever model's file is built for a phone's graphics chip, where it runs
        // several times faster than on the processor. Try that first, once a device has
        // not crashed on it, and fall back to the processor.
        var engine: Engine? = null
        if (model.prefersGpu) {
            engine = openWithMtp(app, model, gpu = true)
            if (engine != null) lastBackend = "graphics chip"
        }
        if (engine == null) {
            if (free < model.cpuMinFreeMb) {
                // Gemma 4 E2B on the processor peaks near 1.7 GB; rather than risk the
                // app being killed, let the next model answer.
                CrashLog.note(app, TAG, "${model.id}: too little memory for the processor ($free MB)")
                return null
            }
            engine = openWithMtp(app, model, gpu = false)
            if (engine != null) lastBackend = "processor"
        }
        return engine
    }

    /** True when [model] took the app down while loading and is being skipped. */
    fun crashedLoading(context: Context, model: LlmModel): Boolean =
        GpuGuard.isBad(context.applicationContext, model, LOAD) ||
            GpuGuard.wasInterrupted(context.applicationContext, model, LOAD)

    /** Lets a model that crashed while loading be tried again. */
    fun forgetCrash(context: Context, model: LlmModel) = GpuGuard.reset(context.applicationContext, model)

    private const val LOAD = "load"

    /**
     * Opens [model] with multi-token prediction when it has a drafter, and without
     * it if that fails. Adaptive mode only guesses ahead while that is measured to
     * be faster, so it never makes a reply slower. A crash while opening with it
     * is remembered, as with the graphics chip, and it is not tried again.
     */
    private fun openWithMtp(app: Context, model: LlmModel, gpu: Boolean): Engine? {
        val backend = { if (gpu) Backend.GPU() else Backend.CPU() }
        val label = if (gpu) "GPU" else "CPU"
        // Each way of opening has its own crash guard, so a crash with MTP on the
        // graphics chip does not also rule out the graphics chip without it.
        val mtpGuard = "mtp-$label"
        if (model.multiTokenPrediction && GpuGuard.allowed(app, model, mtpGuard)) {
            GpuGuard.starting(app, model, mtpGuard)
            val engine = open(app, model, backend(), "$label with MTP", mtp = true)
            GpuGuard.finished(app, model, worked = engine != null, what = mtpGuard)
            if (engine != null) {
                lastMtp = true
                return engine
            }
        }
        lastMtp = false
        if (!gpu) return open(app, model, backend(), label, mtp = false)
        if (!GpuGuard.allowed(app, model)) return null
        GpuGuard.starting(app, model)
        return open(app, model, backend(), label, mtp = false)
            .also { GpuGuard.finished(app, model, worked = it != null) }
    }

    /** Whether the last model loaded with multi-token prediction, for the phone check. */
    @Volatile
    var lastMtp: Boolean = false
        private set

    private fun open(app: Context, model: LlmModel, backend: Backend, label: String, mtp: Boolean = false): Engine? = runCatching {
        enableTimings()
        val started = System.currentTimeMillis()
        Engine(
            EngineConfig(
                modelPath = file(app, model).absolutePath,
                backend = backend,
                cacheDir = app.cacheDir.path,
                speculativeDecodingConfig = if (mtp) {
                    SpeculativeDecodingConfig(mode = SpeculativeDecodingMode.ADAPTIVE)
                } else {
                    null
                },
            ),
        ).also {
            it.initialize()
            CrashLog.note(app, TAG, "${model.id} loaded on $label in ${System.currentTimeMillis() - started} ms")
        }
    }.onFailure {
        CrashLog.note(app, TAG, "${model.id} $label load failed: ${it.message}")
    }.getOrNull()

    /** Where the last model ran, for the phone check: "graphics chip" or "processor". */
    @Volatile
    var lastBackend: String = "processor"
        private set

    /**
     * Remembers whether the graphics chip works for the clever model. A crash while
     * opening it would kill the app before any error could be caught, so the attempt
     * is written down first: if the app comes back and finds it unfinished, the
     * graphics chip is not tried again.
     */
    private object GpuGuard {
        private const val PREFS = "llm-gpu"
        private fun key(model: LlmModel, what: String) =
            if (what == GPU) "state-${model.id}" else "state-${model.id}-$what"
        private const val GPU = "gpu"

        fun allowed(app: Context, model: LlmModel, what: String = GPU): Boolean {
            val k = key(model, what)
            val prefs = app.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            return when (prefs.getString(k, "untested")) {
                "trying" -> {
                    // The last attempt never finished: it took the app down.
                    prefs.edit().putString(k, "bad").commit()
                    CrashLog.note(app, TAG, "${model.id} $what crashed the app last time; not trying it again")
                    false
                }
                "bad" -> false
                else -> true
            }
        }

        fun isBad(app: Context, model: LlmModel, what: String): Boolean =
            app.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(key(model, what), null) == "bad"

        fun wasInterrupted(app: Context, model: LlmModel, what: String): Boolean =
            app.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(key(model, what), null) == "trying"

        /** Forgets every crash noted for [model], on every backend. */
        fun reset(app: Context, model: LlmModel) {
            val prefs = app.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            val edit = prefs.edit()
            prefs.all.keys.filter { it == "state-${model.id}" || it.startsWith("state-${model.id}-") }
                .forEach { edit.remove(it) }
            edit.commit()
        }

        fun starting(app: Context, model: LlmModel, what: String = GPU) {
            app.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString(key(model, what), "trying").commit()
        }

        fun finished(app: Context, model: LlmModel, worked: Boolean, what: String = GPU) {
            app.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
                .putString(key(model, what), if (worked) "ok" else "bad").commit()
        }
    }

    fun release() {
        idleJob?.cancel()
        idleJob = null
        synchronized(loadLock) {
            runCatching { loaded?.engine?.close() }
            loaded = null
        }
    }

    /** Keeps the engine for the next question, unless the model must start each reply fresh. */
    private fun afterReply(ready: Loaded) {
        if (ready.model.freshEngineEachReply) {
            synchronized(loadLock) {
                if (loaded === ready) {
                    runCatching { ready.engine.close() }
                    loaded = null
                }
            }
        } else {
            scheduleIdleClose()
        }
    }

    private fun scheduleIdleClose() {
        idleJob?.cancel()
        idleJob = scope.launch {
            delay(IDLE_CLOSE_MS)
            release()
        }
    }

    private fun availableMb(context: Context): Long {
        val manager = context.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager
            ?: return Long.MAX_VALUE
        val info = ActivityManager.MemoryInfo()
        manager.getMemoryInfo(info)
        return info.availMem / (1024L * 1024L)
    }

    private fun download(context: Context, model: LlmModel, flow: MutableStateFlow<State>) {
        val target = file(context, model)
        target.parentFile?.mkdirs()
        val part = partFile(context, model)
        var total = expectedBytes(context, model)
        var have = part.length()
        flow.value = State.Working(have.coerceAtMost(total), total)
        val client = OkHttpClient.Builder()
            .connectTimeout(30, TimeUnit.SECONDS)
            .readTimeout(120, TimeUnit.SECONDS)
            .build()
        val request = Request.Builder().url(model.url).apply {
            if (have > 0) header("Range", "bytes=$have-")
        }.build()
        client.newCall(request).execute().use { response ->
            if (response.code == 416 && have > 0) {
                // Asked for bytes past the end: the saved part may already be the whole
                // file. Finish it when the server's size (or the known size) agrees.
                val serverTotal = LlmDownload.totalFromContentRange(response.header("Content-Range"))
                if (serverTotal == have || (serverTotal == null && have == total)) {
                    rememberSize(context, model, have)
                    finish(context, model, part, target)
                    return
                }
                part.delete()
                throw IOException("The saved part did not match the file; starting again next time.")
            }
            if (!response.isSuccessful) throw IOException("HTTP ${response.code}")
            val append = response.code == 206 && have > 0
            if (!append) {
                have = 0
                part.delete()
            }
            val body = response.body ?: throw IOException("Empty download")
            LlmDownload.totalSize(response.code, response.header("Content-Range"), body.contentLength(), have)
                ?.let { reported ->
                    rememberSize(context, model, reported)
                    total = reported
                }
            body.byteStream().use { input ->
                FileOutputStream(part, append).use { output ->
                    val buffer = ByteArray(256 * 1024)
                    var done = have
                    while (true) {
                        val read = input.read(buffer)
                        if (read < 0) break
                        output.write(buffer, 0, read)
                        done += read
                        flow.value = State.Working(done.coerceAtMost(total), total)
                    }
                }
            }
        }
        if (part.length() != total) {
            throw IOException("Download stopped at ${part.length()} of $total bytes.")
        }
        finish(context, model, part, target)
    }

    private fun finish(context: Context, model: LlmModel, part: File, target: File) {
        if (!part.renameTo(target)) {
            part.copyTo(target, overwrite = true)
            part.delete()
        }
        CrashLog.note(context, TAG, "${model.id} downloaded")
    }
}
