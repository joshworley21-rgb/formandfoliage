package uk.co.jwgardenservices.crm.voice

import android.Manifest
import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.os.Build
import android.os.IBinder
import android.os.SystemClock
import android.os.VibrationEffect
import android.os.Vibrator
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import com.k2fsa.sherpa.onnx.FeatureConfig
import com.k2fsa.sherpa.onnx.KeywordSpotter
import com.k2fsa.sherpa.onnx.KeywordSpotterConfig
import com.k2fsa.sherpa.onnx.OnlineModelConfig
import com.k2fsa.sherpa.onnx.OnlineTransducerModelConfig
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import uk.co.jwgardenservices.crm.MainActivity
import uk.co.jwgardenservices.crm.R
import uk.co.jwgardenservices.crm.core.CrashLog

/**
 * "Hey Secretary": listens for the wake phrase with sherpa-onnx's tiny
 * keyword spotter (a 3.3M-parameter Zipformer, about 5 MB, fully offline) and
 * starts a Secretary call when it hears it. Audio never leaves the phone and
 * nothing is kept: each 100 ms chunk is fed to the spotter and dropped.
 *
 * The microphone is shared with the call, so this lets go of it whenever a
 * call is up (however it was started) and picks it up again a moment after
 * the call ends. The service itself stays in the foreground the whole time:
 * that keeps the app's microphone access, which is what lets a call started
 * from the lock screen hear straight away.
 *
 * Android won't let a microphone service start from the background (after a
 * reboot, say), so the app restarts it whenever it is opened, if switched on.
 */
class WakeWordService : Service() {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private var loop: Job? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            WakeWord.setEnabled(this, false)
            stopSelf()
            return START_NOT_STICKY
        }
        if (!WakeWord.isEnabled(this) || !hasMicPermission()) {
            stopSelf()
            return START_NOT_STICKY
        }
        if (!startInForeground()) {
            stopSelf()
            return START_NOT_STICKY
        }
        if (loop?.isActive != true) loop = scope.launch { listen() }
        return START_STICKY
    }

    override fun onDestroy() {
        running = false
        loop?.cancel()
        scope.cancel()
        super.onDestroy()
    }

    private fun hasMicPermission(): Boolean =
        ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) ==
            PackageManager.PERMISSION_GRANTED

    private suspend fun listen() {
        val spotter = runCatching { createSpotter() }.getOrElse { error ->
            CrashLog.note(this, TAG, "wake word model failed to load: ${error.message}")
            stopSelf()
            return
        }
        running = true
        try {
            while (scope.isActive) {
                // A call has the microphone: wait until it has been over for a moment.
                if (AssistantService.callActiveNow) {
                    setNotification(PAUSED_TEXT)
                    waitForCallToEnd()
                    setNotification(LISTENING_TEXT)
                    continue
                }
                if (spotUntilHeard(spotter)) {
                    CrashLog.note(this, TAG, "wake phrase heard")
                    heard()
                    // Give the call time to connect before checking it.
                    delay(CALL_CONNECT_GRACE_MS)
                    waitForCallToEnd()
                }
            }
        } finally {
            running = false
            spotter.release()
        }
    }

    private fun createSpotter(): KeywordSpotter {
        val config = KeywordSpotterConfig(
            featConfig = FeatureConfig(sampleRate = SAMPLE_RATE, featureDim = 80),
            modelConfig = OnlineModelConfig(
                transducer = OnlineTransducerModelConfig(
                    encoder = "$MODEL_DIR/encoder-epoch-12-avg-2-chunk-16-left-64.int8.onnx",
                    decoder = "$MODEL_DIR/decoder-epoch-12-avg-2-chunk-16-left-64.int8.onnx",
                    joiner = "$MODEL_DIR/joiner-epoch-12-avg-2-chunk-16-left-64.int8.onnx",
                ),
                tokens = "$MODEL_DIR/tokens.txt",
                numThreads = 1,
                provider = "cpu",
            ),
            maxActivePaths = 4,
            keywordsFile = "$MODEL_DIR/keywords.txt",
            keywordsScore = WakeWord.KEYWORD_SCORE,
            keywordsThreshold = WakeWord.KEYWORD_THRESHOLD,
            numTrailingBlanks = 1,
        )
        return KeywordSpotter(assets, config)
    }

    /**
     * Feeds the microphone to the spotter until the phrase is heard (true) or
     * a call takes the microphone (false). The recorder is always released.
     */
    @SuppressLint("MissingPermission")
    private suspend fun spotUntilHeard(spotter: KeywordSpotter): Boolean {
        val minBuffer = AudioRecord.getMinBufferSize(
            SAMPLE_RATE,
            AudioFormat.CHANNEL_IN_MONO,
            AudioFormat.ENCODING_PCM_16BIT,
        )
        val record = runCatching {
            AudioRecord(
                MediaRecorder.AudioSource.VOICE_RECOGNITION,
                SAMPLE_RATE,
                AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_16BIT,
                maxOf(minBuffer, CHUNK * 2 * 4),
            )
        }.getOrNull()
        if (record == null || record.state != AudioRecord.STATE_INITIALIZED) {
            record?.release()
            // Another app may hold the microphone; try again shortly.
            delay(MIC_RETRY_MS)
            return false
        }
        val stream = spotter.createStream()
        val pcm = ShortArray(CHUNK)
        val samples = FloatArray(CHUNK)
        try {
            record.startRecording()
            while (scope.isActive) {
                if (AssistantService.callActiveNow) return false
                val read = record.read(pcm, 0, CHUNK)
                if (read <= 0) {
                    delay(50)
                    continue
                }
                for (i in 0 until read) samples[i] = pcm[i] / 32768f
                stream.acceptWaveform(if (read == CHUNK) samples else samples.copyOf(read), SAMPLE_RATE)
                while (spotter.isReady(stream)) {
                    spotter.decode(stream)
                    if (spotter.getResult(stream).keyword.isNotEmpty()) {
                        spotter.reset(stream)
                        return true
                    }
                }
            }
            return false
        } finally {
            runCatching { record.stop() }
            record.release()
            stream.release()
        }
    }

    /** Buzz once so it's clear it heard, then start (or resume) the call. */
    private fun heard() {
        runCatching {
            val vibrator = getSystemService(Vibrator::class.java)
            vibrator?.vibrate(VibrationEffect.createOneShot(120, VibrationEffect.DEFAULT_AMPLITUDE))
        }
        runCatching {
            ContextCompat.startForegroundService(this, Intent(this, AssistantService::class.java))
        }.onFailure { CrashLog.note(this, TAG, "couldn't start the call: ${it.message}") }
    }

    private suspend fun waitForCallToEnd() {
        var quietSince = 0L
        while (scope.isActive) {
            if (AssistantService.callActiveNow) {
                quietSince = 0L
            } else {
                if (quietSince == 0L) quietSince = SystemClock.elapsedRealtime()
                if (SystemClock.elapsedRealtime() - quietSince >= CALL_END_SETTLE_MS) return
            }
            delay(500)
        }
    }

    private fun startInForeground(): Boolean {
        val manager = getSystemService(NotificationManager::class.java)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            manager.createNotificationChannel(
                NotificationChannel(CHANNEL_ID, "Hey Secretary", NotificationManager.IMPORTANCE_MIN)
                    .apply { description = "Shown while the phone listens for \"Hey Secretary\"" },
            )
        }
        return runCatching {
            ServiceCompat.startForeground(
                this,
                NOTIFICATION_ID,
                buildNotification(LISTENING_TEXT),
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE
                } else {
                    0
                },
            )
        }.onFailure {
            // Android refuses a microphone service started from the background
            // (after a reboot, say). Opening the app starts it again.
            CrashLog.note(this, TAG, "couldn't listen in the background: ${it.message}")
        }.isSuccess
    }

    private fun setNotification(text: String) {
        runCatching {
            getSystemService(NotificationManager::class.java)?.notify(NOTIFICATION_ID, buildNotification(text))
        }
    }

    private fun buildNotification(text: String): Notification {
        val open = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val stop = PendingIntent.getService(
            this,
            1,
            Intent(this, WakeWordService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setContentTitle("Hey Secretary")
            .setContentText(text)
            .setSmallIcon(R.drawable.ic_notification)
            .setOngoing(true)
            .setSilent(true)
            .setPriority(NotificationCompat.PRIORITY_MIN)
            .setContentIntent(open)
            .addAction(0, "Turn off", stop)
            .build()
    }

    companion object {
        private const val TAG = "WakeWord"
        const val MODEL_DIR = "kws-zipformer-gigaspeech-3.3M"
        const val CHANNEL_ID = "wake_word"
        private const val NOTIFICATION_ID = 4230
        const val ACTION_STOP = "uk.co.jwgardenservices.crm.WAKE_WORD_STOP"
        private const val SAMPLE_RATE = 16_000
        private const val CHUNK = 1_600 // 100 ms
        private const val MIC_RETRY_MS = 3_000L
        private const val CALL_CONNECT_GRACE_MS = 8_000L
        private const val CALL_END_SETTLE_MS = 2_000L
        private const val LISTENING_TEXT = "Listening for \"Hey Secretary\""
        private const val PAUSED_TEXT = "Paused during the call"

        /** True while the spotter is loaded and running. */
        @Volatile
        var running: Boolean = false
            private set
    }
}

/** The switch for "Hey Secretary", and the phrase itself. */
object WakeWord {
    private const val PREFS = "wake-word"
    private const val KEY_ENABLED = "enabled"

    /**
     * The phrase itself is in assets/kws-zipformer-gigaspeech-3.3M/keywords.txt,
     * in the model's BPE units. Score and threshold were tuned on spoken clips:
     * no false starts on near misses like "hey, sector three" or "ask my
     * secretary", most real ones caught.
     */
    const val KEYWORD_SCORE = 0.7f
    const val KEYWORD_THRESHOLD = 0.25f

    fun isEnabled(context: Context): Boolean =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean(KEY_ENABLED, false)

    fun setEnabled(context: Context, enabled: Boolean) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putBoolean(KEY_ENABLED, enabled).apply()
    }

    /** Starts listening if switched on. Call from the foreground (the app is open). */
    fun startIfEnabled(context: Context) {
        if (!isEnabled(context)) return
        if (ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) !=
            PackageManager.PERMISSION_GRANTED
        ) {
            return
        }
        runCatching {
            ContextCompat.startForegroundService(context, Intent(context, WakeWordService::class.java))
        }
    }

    fun stop(context: Context) {
        context.stopService(Intent(context, WakeWordService::class.java))
    }
}
