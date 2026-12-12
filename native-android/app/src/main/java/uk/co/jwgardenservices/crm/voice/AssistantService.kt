package uk.co.jwgardenservices.crm.voice

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.Manifest
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothClass
import android.bluetooth.BluetoothManager
import android.app.ActivityManager
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.media.AudioAttributes
import android.media.AudioDeviceCallback
import android.media.AudioFocusRequest
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.os.BatteryManager
import android.os.Binder
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import android.os.SystemClock
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import android.support.v4.media.session.MediaSessionCompat
import android.util.Base64
import android.telephony.PhoneStateListener
import android.telephony.TelephonyCallback
import android.telephony.TelephonyManager
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.takeWhile
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import uk.co.jwgardenservices.crm.MainActivity
import uk.co.jwgardenservices.crm.R
import uk.co.jwgardenservices.crm.core.CrashLog
import uk.co.jwgardenservices.crm.BuildConfig
import uk.co.jwgardenservices.crm.data.remote.SupabaseProvider
import uk.co.jwgardenservices.crm.data.repository.ServiceLocator
import uk.co.jwgardenservices.crm.data.repository.invoiceItems
import uk.co.jwgardenservices.crm.data.repository.sendInvoice
import uk.co.jwgardenservices.crm.data.repository.markInvoiceSent
import uk.co.jwgardenservices.crm.data.model.Client
import uk.co.jwgardenservices.crm.domain.money
import uk.co.jwgardenservices.crm.domain.monthlyRunningCosts
import uk.co.jwgardenservices.crm.ui.common.Messaging
import uk.co.jwgardenservices.crm.ui.invoices.InvoicePdf
import uk.co.jwgardenservices.crm.ui.invoices.PdfSharing
import io.github.jan.supabase.auth.auth

/**
 * Keeps the Assistant microphone alive as a foreground service.
 *
 * The speech loop, the rule/cloud classifier and the voice all live here,
 * so recogniser state survives config changes and the mic keeps working while
 * the screen is off. The UI only observes and never owns the audio.
 *
 * The turn pattern is fully hands-free:
 *   listen → endpoint → classify → Kokoro speaks → microphone reopens.
 * While Kokoro has the floor the AudioRecord loop keeps draining the device
 * buffer but the samples are dropped, so bm_fable's own voice can never be
 * recognised as the next command.
 */
/** Whether the reply should invite the next command or simply end. */
private enum class ReplyEnding { None, TaskComplete }

class AssistantService : Service() {

    private val binder = LocalBinder()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    private lateinit var speech: SherpaSpeechService
    private lateinit var speaker: KokoroTts

    /** Created on first cloud-routed turn; holds no secret, only the endpoint. */
    private val cloud by lazy {
        OpenAiCloudRouter(onEvent = { CrashLog.note(this, CLOUD_TAG, it) })
    }

    private val freeWeb by lazy { FreeWebAnswers(this) }

    /** Writes spoken commands into the same Room cache the screens use. */
    private val actions by lazy {
        VoiceActionRunner(
            // Email by voice goes through the app's Send screen, to check first.
            sendInvoice = { invoiceId, message -> reviewInvoiceSend(invoiceId, message) },
            shareWhatsApp = { invoiceId, message ->
                shareInvoiceWhatsAppByVoice(invoiceId, message)
            },
            bundledBusinessProfile = { BusinessBrain.load(this) },
        )
    }

    private val _speaking = MutableStateFlow(false)
    val speaking: StateFlow<Boolean> = _speaking.asStateFlow()

    /** True while a heard sentence is being classified and acted on. */
    private val _thinkingStatus = MutableStateFlow("Thinking…")

    /** What the assistant is doing while it thinks, for the call screen. */
    val thinkingStatus: StateFlow<String> = _thinkingStatus.asStateFlow()

    /** True once the real reply for the current turn has started speaking. */
    @Volatile
    private var replyStarted = false

    private val _thinking = MutableStateFlow(false)
    val thinking: StateFlow<Boolean> = _thinking.asStateFlow()

    /** Delayed "let me check" clip, cancelled as soon as an answer is ready. */
    private var thinkingMask: Job? = null

    /** "Ah, my mistake —" prefix for a self-correction, consumed once. */
    private var correctionLead: String? = null

    /** The last real command, replayed by "same again" / "the usual". */
    private var lastCommand: String? = null

    /** The last turn, for "no, I meant…": what was heard, how it was taken, and whether it changed anything. */
    private var lastTurnHeard: String? = null
    private var lastTurnUnderstood = "no command"
    private var lastTurnChanged = false
    private var awaitingCorrection = false

    /** A sentence that only looked like "who owes me"; waiting for which it meant. */
    private var pendingInvoiceChoice: String? = null

    /** A misheard name to offer as a nickname at the end of the next reply ("enjoys" → Louisa and George). */
    private var aliasOffer: Pair<String, String>? = null

    /** The offer made and waiting for a yes. */
    private var pendingAlias: Pair<String, String>? = null

    /** Misunderstandings in a row, so the third "sorry?" is not the same as the first. */
    private var missesInARow = 0

    private suspend fun knownClientNames(): List<String> = runCatching {
        withTimeoutOrNull(300) { ServiceLocator.crmRepository.observeClients().first().map { it.name } }
    }.getOrNull().orEmpty()

    /** The last full question, so "and tomorrow?" can lean on it. */
    private var lastQuestion: String? = null
    private var lastQuestionAt = 0L

    /** When the owner last talked over a reply, for "stop" / "go on" just after. */
    @Volatile
    private var lastBargeAt = 0L

    /** One goodbye nudge per call at most, and the one awaiting yes or no. */
    private var nudgedThisCall = false
    private var pendingNudge: GoodbyeNudge.Nudge? = null

    /** True while a call is connected (mic on, or just paused between tabs). */
    private val _callActive = MutableStateFlow(false)
    val callActive: StateFlow<Boolean> = _callActive.asStateFlow()

    /** Milliseconds timestamp when the current call connected; 0 while dialling. */
    private val _connectedAt = MutableStateFlow(0L)
    val connectedAt: StateFlow<Long> = _connectedAt.asStateFlow()

    /** Microphone muted for this call; the assistant keeps listening to nothing. */
    private val _muted = MutableStateFlow(false)
    val muted: StateFlow<Boolean> = _muted.asStateFlow()

    /** Loudspeaker route, best effort per device. */
    private val _speakerOn = MutableStateFlow(false)
    private var audioRouteJob: Job? = null
    val speakerOn: StateFlow<Boolean> = _speakerOn.asStateFlow()

    /** True from the green button until the line is ready and the assistant answers. */
    private val _dialling = MutableStateFlow(false)
    val dialling: StateFlow<Boolean> = _dialling.asStateFlow()

    private val _turns = MutableStateFlow<List<AssistantTurn>>(emptyList())
    val turns: StateFlow<List<AssistantTurn>> = _turns.asStateFlow()

    private var foreground = false

    /** Keeps recognition and speech running while the screen is off. */
    private var callWakeLock: PowerManager.WakeLock? = null
    private var cloudConversation = true
    private var localThinking = true
    private var drivingMode = false
    private var manualDrivingMode = false
    private var autoDrivingMode = true
    private var bluetoothDriving = false
    private var onlineVoice = false
    private var openAiVoice = OpenAiVoice.DEFAULT

    /**
     * Keep the reply on HD Bluetooth media audio (A2DP) while capturing from
     * the phone's own VOICE_RECOGNITION mic, instead of opening narrowband
     * Bluetooth SCO for the whole call.
     */
    private var preferPhoneMic = true
    private var personaTone = PersonaTone.Warm
    private var personaHumour = PersonaHumour.Normal
    private var personaLength = PersonaLength.Normal

    /** Waiting for the text of a "message X on WhatsApp" turn. */
    private var pendingWhatsApp: Client? = null

    /** True while the battery is under 15% and unplugged: cloud features off. */
    @Volatile
    private var lowBattery = false

    /** When anything was last said or typed on a call; see [IDLE_CALL_END_MS]. */
    @Volatile
    private var lastWordsAt = 0L

    /** Suppress the automatic mic reopening while a sign-off ends the call. */
    @Volatile
    private var suppressReopen = false

    /** Dead-air watcher: nudges once or twice, never nags. */
    private var silenceJob: kotlinx.coroutines.Job? = null
    @Volatile
    private var lastHeardAt = 0L
    @Volatile
    private var silencePrompts = 0

    /** Has the microphone shown any real audio since listening began? */
    @Volatile
    private var micHeardAnything = false
    @Volatile
    private var hearHintGiven = false
    private var cloudVoice: CloudVoice? = null
    // Lazy: the base context is only attached after construction, and the
    // profile asset is read once per process on first use.
    private val assistantContext by lazy {
        AssistantContext(businessProfile = BusinessBrain.load(this))
    }
    private var voice = KokoroVoice.DEFAULT
    private var speed = AssistantPreferences.DEFAULT_SPEED

    /** Whether a fresh call answers with a short "Hello?". */
    private var pickupGreeting = true

    /** Whether a finished answer is followed by "Anything else?". */
    private var askFollowUp = true

    /** Selected recogniser, mirrored so the quick-resume check is synchronous. */
    private var selectedEngine = AsrEngine.Nemotron

    /** Set once the caller has said something in this call. */
    @Volatile
    private var heardInCall = false

    /** Ringback while the recogniser and voice warm up. */
    private val ringback by lazy { RingbackPlayer(this) }
    private var audioManager: AudioManager? = null
    private var focusRequest: AudioFocusRequest? = null

    /** Re-routes the call when earphones or the van's head unit connect mid-call. */
    private var deviceCallback: AudioDeviceCallback? = null
    private var routeRestartJob: Job? = null

    /** Owns the head-unit call button while a call is up; idle starts use the receiver. */
    private var mediaSession: MediaSessionCompat? = null
    private var lastCallButtonAt = 0L

    private val focusListener = AudioManager.OnAudioFocusChangeListener { change ->
        // A call or another assistant taking over must win: stop whichever
        // voice has the floor.
        if (change == AudioManager.AUDIOFOCUS_LOSS || change == AudioManager.AUDIOFOCUS_LOSS_TRANSIENT) {
            speaker.stopPlayback()
            cloudVoice?.stop()
        }
    }

    val speechState: StateFlow<SherpaSpeechService.UiState>
        get() = speech.state

    inner class LocalBinder : Binder() {
        fun service(): AssistantService = this@AssistantService
    }

    override fun onCreate() {
        super.onCreate()
        speech = SpeechEngine.get(this)
        speech.onBackchannel = {
            // Only on an echo-protected route (wired, Bluetooth headset or
            // echo cancelling), decided in the recogniser.
            if (_callActive.value && !_speaking.value && !_muted.value) {
                scope.launch {
                    runCatching { speaker.speakBackchannel(voice.speakerId, speed) }
                }
            }
        }
        speech.onBargeCandidate = {
            // A human dips the volume when they realise they are being
            // interrupted, then stops if it really was a person.
            speaker.duckPlayback()
        }
        speech.onBargeAbort = {
            speaker.restorePlayback()
        }
        speech.onBargeIn = {
            CrashLog.note(this, TAG, "barge-in; stopping playback")
            // Only a real interruption of the voice counts — a barge while
            // the line is merely open is normal turn-taking.
            if (_speaking.value) {
                AssistantMemory.wasInterrupted = true
                lastBargeAt = android.os.SystemClock.elapsedRealtime()
            }
            speaker.stopPlayback()
            cloudVoice?.stop()
        }
        // The answer to a question the assistant was still asking: kill the
        // audio, take the word as the answer, speak the next item straight
        // away — no thinking pause, no filler.
        speech.onInterjection = { text ->
            scope.launch { handleInterjection(text) }
        }
        speaker = KokoroEngine.get(this)
        val sessionEmail = SupabaseProvider.client.auth.currentSessionOrNull()?.user?.email
        VoiceLines.setOwnerName(firstNameFromEmail(sessionEmail))
        scope.launch {
            AssistantPreferences.ownerNameFlow(this@AssistantService).collect { configured ->
                VoiceLines.setOwnerName(
                    configured.ifBlank { firstNameFromEmail(sessionEmail) },
                )
            }
        }
        // A call is "media" to the platform's button router. Activated only
        // while a call is up, so it never steals play/pause from music; the
        // idle start is handled by CallButtonReceiver instead.
        mediaSession = MediaSessionCompat(this, "AssistantCall").apply {
            setFlags(
                MediaSessionCompat.FLAG_HANDLES_MEDIA_BUTTONS or
                    MediaSessionCompat.FLAG_HANDLES_TRANSPORT_CONTROLS,
            )
            setCallback(object : MediaSessionCompat.Callback() {
                override fun onPlay() = noteCallButton()
                override fun onPause() = noteCallButton()
            })
        }
        CrashLog.note(this, TAG, "service created")
        // DataStore re-emits the whole preferences map on any settings write;
        // distinctUntilChanged keeps unrelated changes from unloading a warm
        // voice or clearing cached clips mid-call.
        scope.launch {
            AssistantPreferences.voiceFlow(this@AssistantService)
                .distinctUntilChanged()
                .collect { voice = it; speaker.clearFiller() }
        }
        scope.launch {
            AssistantPreferences.speedFlow(this@AssistantService)
                .distinctUntilChanged()
                .collect { speed = it; speaker.clearFiller() }
        }
        // Selecting a downloaded Piper voice rebuilds the engine on the next reply.
        scope.launch {
            AssistantPreferences.piperVoiceFlow(this@AssistantService)
                .distinctUntilChanged()
                .drop(1)
                .collect { speaker.reload() }
        }
        scope.launch {
            AssistantPreferences.phononFlow(this@AssistantService)
                .distinctUntilChanged()
                .drop(1)
                .collect { speaker.reload() }
        }
        // Swapping between int8 and the downloaded fp32 model should take
        // effect on the next reply, without restarting the Assistant.
        scope.launch {
            // drop(1): the initial emission is the current value, not a
            // change. Reloading on it unloaded a warm fp32 engine at every
            // call start, which cost several seconds before the first word.
            AssistantPreferences.highQualityFlow(this@AssistantService)
                .distinctUntilChanged()
                .drop(1)
                .collect { speaker.reload() }
        }
        scope.launch {
            val saved = AssistantMemory.turns(this@AssistantService)
            if (saved.isNotEmpty() && _turns.value.isEmpty()) _turns.value = saved
        }
        registerTelephonyDefense()
        scope.launch {
            AssistantMemory.cloudConversationFlow(this@AssistantService).collect { cloudConversation = it }
        }
        scope.launch {
            AssistantPreferences.localThinkingFlow(this@AssistantService)
                .collect { localThinking = it }
        }
        scope.launch {
            AssistantPreferences.confirmChangesFlow(this@AssistantService)
                .collect { actions.confirmChanges = it }
        }
        scope.launch {
            AssistantPreferences.drivingModeFlow(this@AssistantService).collect {
                manualDrivingMode = it
                refreshDrivingMode()
            }
        }
        scope.launch {
            AssistantPreferences.autoDrivingModeFlow(this@AssistantService).collect {
                autoDrivingMode = it
                refreshBluetoothDriving()
            }
        }
        scope.launch {
            AssistantPreferences.pronunciationsFlow(this@AssistantService)
                .collect { PronunciationDictionary.userEntries = it }
        }
        scope.launch {
            AssistantPreferences.personaToneFlow(this@AssistantService)
                .collect { personaTone = it }
        }
        scope.launch {
            AssistantPreferences.personaHumourFlow(this@AssistantService)
                .collect { personaHumour = it }
        }
        scope.launch {
            AssistantPreferences.personaLengthFlow(this@AssistantService)
                .collect { personaLength = it }
        }
        scope.launch {
            AssistantPreferences.onlineVoiceFlow(this@AssistantService).collect { onlineVoice = it }
        }
        scope.launch {
            AssistantPreferences.openAiVoiceFlow(this@AssistantService).collect { openAiVoice = it }
        }
        scope.launch {
            AssistantPreferences.preferPhoneMicFlow(this@AssistantService)
                .distinctUntilChanged()
                .collect {
                    preferPhoneMic = it
                    if (_callActive.value) {
                        routeCallAudio()
                        refreshInputRoute()
                    }
                }
        }
        scope.launch {
            AssistantPreferences.pickupFlow(this@AssistantService).collect { pickupGreeting = it }
        }
        scope.launch {
            AssistantPreferences.followUpFlow(this@AssistantService).collect { askFollowUp = it }
        }
        scope.launch {
            AssistantPreferences.asrEngineFlow(this@AssistantService).collect { selectedEngine = it }
        }
        scope.launch { handleTranscripts() }
    }

    /**
     * A started service is a call. Anything that began with startForegroundService
     * gets the notification and the microphone; a service that exists only to
     * serve the bound screen (after the user pressed End) does neither.
     */
    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        // A typed message keeping the service alive is not a call.
        if (intent?.action == ACTION_CHAT_KEEPALIVE) return START_NOT_STICKY
        // Returning to the tab starts the service again but is not a new call:
        // only a call that was not already connected gets the pickup greeting.
        val fresh = !_callActive.value
        CrashLog.note(this, TAG, if (fresh) "call starting" else "call resuming")
        CrashLog.note(this, TAG, "build ${BuildConfig.VERSION_NAME} (${BuildConfig.GIT_SHA})")
        if (fresh) {
            heardInCall = false
            // The summary card is about this call only.
            CallLedger.clear()
            // Checked per call: unplugging between calls re-enables the cloud.
            checkBattery()
            // A new call must not inherit a reply from the last one.
            speaker.stopPlayback()
            cloudVoice?.stop()
            _speaking.value = false
            // Quick resume: with both models already warm the call connects
            // straight away, no dial tone needed. Cold calls ring out while
            // they load instead of showing a loading spinner.
            val warm = runCatching { selectedEngineWarm() }.getOrDefault(false)
            CrashLog.note(this, TAG, if (warm) "quick resume: models warm" else "cold start")
            _dialling.value = !warm
            if (!warm) ringback.start()
        }
        acquireCallWakeLock()
        _callActive.value = true
        callActiveNow = true
        mediaSession?.isActive = true
        // Pick the hands-free microphone now: in the Vivaro this is the head
        // unit's HFP mic, on site it is the earphones, and only when neither
        // exists does the phone's own bottom mic stay in play.
        routeCallAudio()
        watchAudioDevices()
        refreshBluetoothDriving()
        startAudioRouteWatch()
        startInForeground(if (fresh) CALLING_TEXT else LISTENING_TEXT)
        scope.launch { AssistantPreferences.markUsed(this@AssistantService) }
        // A fresh call resets the dead-air clock; the watcher itself starts
        // once the greeting is done and the microphone is open.
        lastHeardAt = SystemClock.elapsedRealtime()
        silencePrompts = 0
        // Rejoining an existing call just reopens the microphone.
        if (!fresh) scope.launch { ensureListening() }
        scope.launch(Dispatchers.Default) {
            try {
                val callVoice = runCatching { AssistantPreferences.voiceFlow(this@AssistantService).first() }
                    .getOrDefault(voice)
                val callSpeed = runCatching { AssistantPreferences.speedFlow(this@AssistantService).first() }
                    .getOrDefault(speed)
                voice = callVoice
                speed = callSpeed
                // The recogniser is the risky allocation: 660 MB for Nemotron,
                // and a native OOM there kills the process without a Java
                // crash. Decide here, log it, then load voice first so the two
                // never peak together.
                applyMemoryGuard()
                speaker.warmUp()
                val pickupLine = VoiceLines.pickup()
                runCatching { speaker.prepareFiller(callVoice.speakerId, callSpeed, pickupLine) }
                CrashLog.note(this@AssistantService, TAG, "init: voice ready")
                runCatching { speech.prepare(forCall = true) }
                CrashLog.note(this@AssistantService, TAG, "init: recogniser step done")
                if (fresh) {
                    connectCall(callVoice.speakerId, callSpeed, pickupLine)
                    // Now the line is connected, finish warming the filler pool
                    // in the background; nothing waits on it.
                    if (cloudConversation && _callActive.value) {
                        runCatching { speaker.prepareRemainingFillers(callVoice.speakerId, callSpeed) }
                    }
                }
            } catch (cancel: kotlinx.coroutines.CancellationException) {
                throw cancel
            } catch (error: Throwable) {
                CrashLog.record(
                    this@AssistantService,
                    error as? Exception ?: Exception(error),
                    "assistant init",
                )
                runCatching { endCall() }
            }
        }
        return START_NOT_STICKY
    }

    /**
     * Log what the machine can afford, then pick the engine for this call.
     * Nemotron's 660 MB model is loaded by native code: if the allocation
     * fails the process aborts and no crash report can be written, so the
     * only defence is not to attempt it on a tight phone.
     */
    /**
     * The system is asking for memory back. Let go of the optional models in
     * order, never the live recogniser or the voice, so the call carries on
     * instead of the whole app being killed.
     */
    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        val shed = MemoryBudget.shedFor(level)
        if (shed == MemoryBudget.Shed.Nothing || !_callActive.value) return
        CrashLog.note(this, TAG, "trim memory level=$level: shedding $shed")
        speech.dropSecondLook()
        if (shed == MemoryBudget.Shed.LocalModels) LocalLlm.release()
    }

    private fun applyMemoryGuard() {
        val manager = getSystemService(ActivityManager::class.java)
        val info = ActivityManager.MemoryInfo().also { manager?.getMemoryInfo(it) }
        val availMb = info.availMem / (1024L * 1024L)
        val lowRam = manager?.isLowRamDevice == true
        val preferred = selectedEngine
        val offlineInstalled = ParakeetDownloader.isInstalled(this) ||
            WhisperDownloader.isInstalled(this) || WhisperCppDownloader.isInstalled(this)
        val nemotronInstalled = NemotronDownloader.isInstalled(this)
        val nemotronFailures = NemotronDownloader.loadFailures(this)
        val tight = lowRam || info.lowMemory || availMb < NEMOTRON_MIN_FREE_MB
        // Retired after two native deaths beats a memory check: it has to
        // survive a reboot with plenty of RAM free.
        val retired = preferred == AsrEngine.Nemotron && nemotronFailures >= 2
        val memoryTight = preferred == AsrEngine.Nemotron && tight && nemotronInstalled
        val effective = if (retired || memoryTight) AsrEngine.Offline else preferred
        speech.engineOverride = effective.takeIf { it != preferred }
        CrashLog.note(
            this,
            TAG,
            "init: sdk=${Build.VERSION.SDK_INT} avail=${availMb}MB lowRam=$lowRam " +
                "lowMemory=${info.lowMemory} engine=$preferred→$effective " +
                "(offline=$offlineInstalled nemotron=$nemotronInstalled " +
                "nemotronFailures=$nemotronFailures)",
        )
        if (retired) {
            CrashLog.note(this, TAG, "init: Nemotron retired after native crashes; using the smaller engine")
            setNotification("Offline engine — Nemotron failed on this phone")
        } else if (memoryTight) {
            CrashLog.note(
                this,
                TAG,
                "init: Nemotron needs ${NEMOTRON_MIN_FREE_MB}MB free; using the smaller engine",
            )
            setNotification("Offline engine — not enough memory for Nemotron")
        }
    }

    /**
     * Finish dialling: stop the ringback, answer with today's schedule briefing
     * (or the cached hello when there is no data), then open the microphone.
     *
     * The microphone is deliberately opened *after* the greeting. Starting
     * AudioRecord just before playback can duck or reroute the speaker on some
     * phones, which is why a greeting that reported as spoken could be
     * inaudible. Greeting first also means the assistant cannot hear itself.
     */
    private suspend fun connectCall(
        speakerId: Int,
        speed: Float,
        preferredGreeting: String = VoiceLines.pickup(),
    ) {
        nudgedThisCall = false
        pendingNudge = null
        missesInARow = 0
        TtsProsody.saysQuid = false
        lastTurnHeard = null
        lastTurnChanged = false
        awaitingCorrection = false
        pendingInvoiceChoice = null
        if (!_callActive.value) {
            ringback.stop()
            _dialling.value = false
            return
        }
        // The models are ready: kill the ringback, buzz the pocket, and
        // speak — no gap between the tone dying and the first word.
        ringback.stop()
        _dialling.value = false
        buzzConnected()

        val wantsGreeting = runCatching {
            AssistantPreferences.pickupFlow(this@AssistantService).first()
        }.getOrDefault(pickupGreeting)
        if (wantsGreeting && _callActive.value) {
            // The day's first call: hello plus today's picture in one breath
            // ("Morning Josh. You've got Simon first at nine…"). Later calls
            // today: "Hi again", as a person would. The briefing is local and
            // capped, so a slow read can never hold up the hello.
            val earlier = runCatching { AssistantMemory.callsToday(this@AssistantService) }.getOrDefault(0)
            val greeting = when {
                earlier >= 1 -> VoiceLines.pickupAgain()
                else -> withTimeoutOrNull(1_500) {
                    CallBriefing().line()
                }?.let { VoiceLines.briefingGreeting(it) } ?: preferredGreeting
            }
            runCatching { AssistantMemory.noteCall(this@AssistantService) }
            AssistantMemory.lastSpokenReply = greeting
            CrashLog.note(this, TAG, "pickup greeting: $greeting")
            val started = System.currentTimeMillis()
            // Show it in the conversation immediately, even if the speaker is
            // muted or the clip fails.
            _turns.value = (_turns.value + AssistantTurn(fromUser = false, text = greeting))
                .takeLast(MAX_TURNS)
            // If a screen already opened the mic, suspend it for the greeting;
            // the speakerphone otherwise transcribes the assistant itself.
            val wasListening = speech.isListening()
            if (wasListening) speech.pauseForSpeech()
            _speaking.value = true
            val focused = requestAudioFocus()
            val spoken = try {
                // Let the ringback track release and the route settle before
                // the first syllable.
                delay(150)
                val online = onlineVoice && !lowBattery &&
                    withTimeoutOrNull(5_000) {
                        onlineSpeaker().speak(greeting, openAiVoice.id)
                    } == true
                if (online) {
                    CrashLog.note(this, TAG, "pickup voice=online")
                    true
                } else {
                    // Long enough for a Phonon hiccup and the local fallback to
                    // load; the drain in PhononSpeech caps its own wait.
                    withTimeoutOrNull(8_000) {
                        speaker.speakPickup(speakerId, speed, greeting)
                    } ?: false
                }
            } catch (error: Exception) {
                CrashLog.note(this, TAG, "pickup failed: ${error.message}")
                false
            } finally {
                if (focused) abandonAudioFocus()
                _speaking.value = false
                if (wasListening) speech.resumeAfterSpeech()
            }
            CrashLog.note(
                this,
                TAG,
                "pickup spoken=$spoken in ${System.currentTimeMillis() - started}ms",
            )
        } else {
            CrashLog.note(this, TAG, "pickup skipped: greeting is off")
        }

        if (!_callActive.value) return
        speech.startListening()
        setNotification(LISTENING_TEXT)
        startSilenceWatch()
        // Warm the local model after the line is open, not at app startup.
        // The first question then does not pay the 10-12 s engine load.
        scope.launch {
            if (localThinking && LocalLlm.isInstalled(this@AssistantService)) {
                LocalLlm.warm(this@AssistantService)
            }
            runCatching { speech.warmFinalPass() }
        }
    }

    /**
     * Six seconds of open microphone with no voice is a person thinking, not
     * a fault. Say something light once, twice at most, and keep the line up.
     * Paused while the assistant speaks, thinks, or a question is pending.
     */
    private fun startSilenceWatch() {
        silenceJob?.cancel()
        lastHeardAt = SystemClock.elapsedRealtime()
        silencePrompts = 0
        micHeardAnything = false
        hearHintGiven = false
        lastWordsAt = SystemClock.elapsedRealtime()
        silenceJob = scope.launch {
            while (_callActive.value) {
                delay(1_000)
                if (!_callActive.value) break
                val now = SystemClock.elapsedRealtime()
                // A call left open (in a pocket, muted, or picking up only wind and
                // engine noise) holds the mic and a wake lock: end it after a long
                // spell with no words, whatever the sound level.
                if (now - lastWordsAt > IDLE_CALL_END_MS && !_speaking.value && !_thinking.value) {
                    CrashLog.note(this@AssistantService, TAG, "no words for ${IDLE_CALL_END_MS / 60_000} min; ending the call")
                    if (!_muted.value) say("I'll hang up to save your battery. Call me back any time.")
                    endCall()
                    break
                }
                val pending = actions.wrapUpActive() || actions.sendPending() ||
                    actions.chasePending() || actions.clarificationPending() ||
                    actions.readAllPending() || actions.confirmPending()
                if (_speaking.value || _thinking.value || _dialling.value || pending ||
                    !speech.isListening()
                ) {
                    lastHeardAt = now
                    continue
                }
                val state = speech.state.value
                if (state.level > 0.06f || state.partial.isNotBlank()) {
                    // Words recognised prove the mic works, however quiet it
                    // reads: a car kit's mic stays low even while it hears fine.
                    if (state.level > 0.08f || state.partial.isNotBlank()) micHeardAnything = true
                    // A voice, a cough, anything: the clock is theirs again.
                    lastHeardAt = now
                    silencePrompts = 0
                    continue
                }
                // Twenty seconds of a microphone that has never carried any
                // real audio: it is not "take your time", it is "I can't hear
                // you" — and that is worth saying once, with the fix.
                if (!micHeardAnything && !hearHintGiven && now - lastHeardAt > 20_000) {
                    hearHintGiven = true
                    setNotification("No microphone input — check Secretary settings")
                    val wasListeningNow = speech.isListening()
                    if (wasListeningNow) speech.pauseForSpeech()
                    say(
                        "I'm not getting any sound from the microphone. Check the mic " +
                            "in Secretary settings, or that the call is not held by " +
                            "another app.",
                    )
                    if (wasListeningNow) speech.resumeAfterSpeech()
                    lastHeardAt = SystemClock.elapsedRealtime()
                    continue
                }
                if (!micHeardAnything) continue
                // Typing in the chat during a call is not silence.
                if (now - lastTypedAt < TYPED_QUIET_MS) {
                    lastHeardAt = now
                    continue
                }
                if (now - lastHeardAt < SILENCE_PROMPT_MS) continue
                if (silencePrompts >= SILENCE_PROMPTS.size) continue
                val wasListening = speech.isListening()
                if (wasListening) speech.pauseForSpeech()
                // After a question about something, a person names it:
                // "Still thinking about Thursday?".
                val asked = AssistantMemory.lastSpokenReply?.trim()
                val topic = if (silencePrompts == 0 && asked?.endsWith("?") == true) {
                    VoiceLines.caughtWord(asked, knownClientNames())
                } else {
                    null
                }
                say(topic?.let { VoiceLines.stillThinking(it) } ?: SILENCE_PROMPTS[silencePrompts % SILENCE_PROMPTS.size])
                silencePrompts++
                if (wasListening) speech.resumeAfterSpeech()
                lastHeardAt = SystemClock.elapsedRealtime()
            }
        }
    }

    override fun onBind(intent: Intent?): IBinder = binder

    /** Start listening if this is the first bind or the loop stopped. */
    fun ensureListening() {
        if (_muted.value) return
        // The greeting and replies are played through the loudspeaker; opening
        // the mic then feeds them straight back as a user turn.
        if (_speaking.value || _thinking.value || _dialling.value) return
        CrashLog.note(this, TAG, "ensureListening")
        scope.launch {
            // startListening waits for an in-flight preload rather than
            // skipping the call, so a warm-up at app launch never leaves the
            // microphone closed. The voice and its cached clips are prepared
            // by onStartCommand, where the saved voice is read first.
            speech.startListening()
        }
    }

    /** Speak a reply and add it to the rolling transcript. */
    /**
     * The fast path for an interjection: the audio is already dead, the word
     * is the answer, and the next reply starts immediately.
     */
    private suspend fun handleInterjection(text: String) {
        CrashLog.note(this, TAG, "interjection handled: ${text.take(60)}")
        _dialling.value = false
        speaker.stopPlayback()
        cloudVoice?.stop()
        _speaking.value = false
        _thinking.value = false
        if (!_callActive.value) return
        addTurn(AssistantTurn(fromUser = true, text = text))
        val heard = SpeechNormalizer.normalize(text)
        val sent = runCatching { actions.continueSend(heard) }
            .onFailure { CrashLog.note(this, TAG, "send reply failed: ${it.message}") }
            .getOrNull()
        val chased = sent ?: runCatching { actions.continueChase(heard) }
            .onFailure { CrashLog.note(this, TAG, "chase reply failed: ${it.message}") }
            .getOrNull()
        val clarified = chased ?: runCatching { actions.continueClarification(heard) }
            .onFailure { CrashLog.note(this, TAG, "clarification failed: ${it.message}") }
            .getOrNull()
        val readAll = clarified ?: runCatching { actions.continueReadAll(heard) }
            .onFailure { CrashLog.note(this, TAG, "read-all reply failed: ${it.message}") }
            .getOrNull()
        val reply = readAll ?: runCatching { actions.continueWrapUp(heard) }
            .onFailure { CrashLog.note(this, TAG, "wrap-up failed: ${it.message}") }
            .getOrNull()
        if (reply != null) {
            if (!actions.wrapUpActive()) raiseDraftInvoices()
            sayAnswer(reply)
        } else {
            // Something else entirely — treat it as a fresh command.
            answerTurn(heard)
        }
    }

    // --- battery-aware routing --------------------------------------------

    /**
     * Under 15% and unplugged, the cellular radio is the biggest drain left:
     * switch to offline-only for this call and say so in the greeting.
     */
    private fun checkBattery() {
        lowBattery = runCatching {
            val battery = getSystemService(BatteryManager::class.java)
                ?: return@runCatching false
            val level = battery.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY)
            !battery.isCharging && level in 1..14
        }.getOrDefault(false)
        CrashLog.note(this, TAG, "battery saver=$lowBattery")
    }

    /** VibrationEffect only exists from Oreo; older devices just skip it. */
    private fun vibrator(): android.os.Vibrator? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return null
        return runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                getSystemService(VibratorManager::class.java)?.defaultVibrator
            } else {
                @Suppress("DEPRECATION")
                getSystemService(Vibrator::class.java)
            }
        }.getOrNull()
    }

    /** One short buzz: the line is live, pocket-friendly confirmation. */
    private fun buzzConnected() {
        runCatching {
            vibrator()?.vibrate(
                VibrationEffect.createOneShot(100, VibrationEffect.DEFAULT_AMPLITUDE),
            )
        }
    }

    /** Two short pulses: the audio route moved under your feet. */
    private fun buzzAudioChanged() {
        runCatching {
            vibrator()?.vibrate(
                VibrationEffect.createWaveform(longArrayOf(0, 70, 90, 70), -1),
            )
        }
    }

    // --- GSM telephony defence --------------------------------------------

    private var telephonyCallback: Any? = null
    private var phoneStateListener: Any? = null

    /**
     * A real phone call outranks the assistant every time. When a GSM call
     * starts ringing or goes off-hook, stand the assistant down at once:
     * kill the voice, free the microphone, flush anything pending into the
     * CRM, and end the AI call so the phone's own UI has the road.
     *
     * Needs READ_PHONE_STATE; without it the defence is simply inactive and
     * the app behaves exactly as before.
     */
    private fun registerTelephonyDefense() {
        val granted = runCatching {
            checkSelfPermission(android.Manifest.permission.READ_PHONE_STATE)
        }.getOrDefault(PackageManager.PERMISSION_DENIED) == PackageManager.PERMISSION_GRANTED
        if (!granted) {
            CrashLog.note(this, TAG, "telephony defence inactive: READ_PHONE_STATE not granted")
            return
        }
        val telephony = getSystemService(TelephonyManager::class.java) ?: return
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            val callback = object : TelephonyCallback(), TelephonyCallback.CallStateListener {
                override fun onCallStateChanged(state: Int) {
                    onGsmCallStateChanged(state)
                }
            }
            runCatching { telephony.registerTelephonyCallback(mainExecutor, callback) }
                .onSuccess { telephonyCallback = callback }
        } else {
            @Suppress("DEPRECATION")
            val listener = object : PhoneStateListener() {
                override fun onCallStateChanged(state: Int, phoneNumber: String?) {
                    onGsmCallStateChanged(state)
                }
            }
            runCatching { telephony.listen(listener, PhoneStateListener.LISTEN_CALL_STATE) }
                .onSuccess { phoneStateListener = listener }
        }
    }

    private fun unregisterTelephonyDefense() {
        val telephony = getSystemService(TelephonyManager::class.java) ?: return
        (telephonyCallback as? TelephonyCallback)?.let {
            runCatching { telephony.unregisterTelephonyCallback(it) }
        }
        telephonyCallback = null
        phoneStateListener?.let { listener ->
            @Suppress("DEPRECATION")
            runCatching { telephony.listen(listener as PhoneStateListener, PhoneStateListener.LISTEN_NONE) }
        }
        phoneStateListener = null
    }

    private fun onGsmCallStateChanged(state: Int) {
        if (state != TelephonyManager.CALL_STATE_RINGING &&
            state != TelephonyManager.CALL_STATE_OFFHOOK
        ) {
            return
        }
        if (!callActiveNow) return
        CrashLog.note(this, TAG, "GSM call state=$state — standing the assistant down")
        scope.launch {
            // Money first: anything the wrap-up logged goes out as drafts.
            raiseDraftInvoices()
            actions.clearWrapUp()
            endCall()
        }
    }

    private suspend fun say(text: String) {
        if (!_callActive.value) {
            if (chatTurn) chatReply(text)
            return
        }
        // Wait for a filler that has already started: the online voice does
        // not share Kokoro's audio lock, so it could otherwise talk over it.
        thinkingMask?.cancelAndJoin()
        thinkingMask = null
        // Keep the mic draining during speech where AEC/headset echo control
        // exists, so a real interruption can cut the reply. On a bare
        // loudspeaker Samsung mutes output while AudioRecord is open, so that
        // route still closes the mic and relies on the next turn instead.
        holdMicForSpeech()
        // The pace marker is runner-internal: keep it for the TTS layer,
        // strip it before anything user-visible.
        val stripped = TtsProsody.extract(text).second.trim()
        if (stripped.isEmpty()) return
        // A question with an answer pending (wrap-up, "send it") arms the
        // recogniser to catch a spoken-over answer and skips the thinking
        // pause when it arrives.
        speech.captureInterjections = actions.wrapUpActive() || actions.sendPending() ||
            actions.chasePending() || actions.clarificationPending() ||
            actions.readAllPending() || actions.confirmPending() || actions.hasPending()
        speech.fastPath = speech.captureInterjections
        // The next utterance answers "Which client?" — let the corrector be
        // more forgiving about a narrowband misheard name.
        speech.expectClientName = actions.awaitingClientName()
        AssistantMemory.lastSpokenReply = stripped
        _thinking.value = false
        addTurn(AssistantTurn(fromUser = false, text = stripped))
        // Hold audio focus only for the utterance: the call itself can stay
        // connected across tabs without pausing the van's music all day.
        val focused = requestAudioFocus()
        try {
            CrashLog.note(this, TAG, "reply voice=${if (onlineVoice) "online" else "device"}")
            // The natural online voice is optional; any failure falls back to
            // Kokoro rather than leaving the assistant silent.
            val spokenOnline = onlineVoice && !lowBattery &&
                runCatching { onlineSpeaker().speak(stripped, openAiVoice.id) }
                    .getOrDefault(false)
            replyStarted = true
            CrashLog.note(this, TAG, "reply speech starting: ${stripped.take(80)}")
            if (!spokenOnline) {
                val drivingPace = if (drivingMode) 0.94f else 1f
                val personaPace = when (personaTone) {
                    PersonaTone.Brisk -> 1.04f
                    PersonaTone.Warm -> 0.98f
                }
                // Kokoro applies the 1.04x conversational base and the
                // per-clause multipliers; this passes the user's pace and
                // the current mode only.
                speaker.speakStreaming(
                    text.trim(),
                    voice.speakerId,
                    speed * drivingPace * personaPace,
                )
            }
        } finally {
            if (focused) abandonAudioFocus()
            CrashLog.note(this, TAG, "reply speech finished")
            releaseMicAfterSpeech()
        }
    }

    /** Speak a sign-off and close the line without briefly reopening the mic. */
    private suspend fun sayAndEnd(text: String) {
        suppressReopen = true
        try {
            say(text)
        } finally {
            suppressReopen = false
            endCall()
        }
    }

    /** Hold the mic open for barge-in when the route can cancel echo. */
    private fun holdMicForSpeech() {
        if (!speech.isListening()) return
        if (speech.bargeAvailable) {
            speech.pauseForSpeech()
        } else {
            speech.stopListening()
        }
    }

    /** Let the recogniser resume, or reopen it where the route forced a stop. */
    private suspend fun releaseMicAfterSpeech() {
        if (speech.bargeAvailable) {
            speech.resumeAfterSpeech()
        }
        if (_callActive.value && !_muted.value && !speech.isListening() && !suppressReopen) {
            speech.startListening()
        }
    }

    /**
     * Play a cached "right, let me look" after a beat of genuine work. The
     * caller keeps running; the clip is queued on the voice lock, so the real
     * answer follows it without overlapping.
     */
    private fun startThinkingMask(heard: String = "") {
        val topic = VoiceLines.fillerTopic(heard)
        thinkingMask?.cancel()
        thinkingMask = scope.launch {
            // A local answer under this threshold should start immediately;
            // only a genuinely slow turn earns a thinking clip.
            delay(450)
            var rounds = 0
            while (_thinking.value && _callActive.value) {
                CrashLog.note(this@AssistantService, TAG, "thinking filler ${rounds + 1}")
                val fillerStarted = System.currentTimeMillis()
                // Keep the mic draining where echo control exists, so the
                // filler itself can be interrupted. Otherwise close it for
                // the clip and reopen on the other side.
                holdMicForSpeech()
                // Fillers used to play without audio focus, unlike greetings
                // and replies. If another app or the car held focus the clip
                // could render to nothing while Phonon still reported samples.
                val fillerFocus = requestAudioFocus()
                try {
                    // What it is doing ("Let me look at the diary…"), then
                    // just keeping the line warm if it is still going.
                    runCatching { speaker.speakFiller(voice.speakerId, speed, VoiceLines.filler(topic, rounds)) }
                } finally {
                    if (fillerFocus) abandonAudioFocus()
                    releaseMicAfterSpeech()
                }
                CrashLog.note(
                    this@AssistantService,
                    TAG,
                    "thinking filler ${rounds + 1} done in " +
                        "${System.currentTimeMillis() - fillerStarted}ms",
                )
                if (!_thinking.value || !_callActive.value) break
                rounds++
                // Keep the line alive while a 0.5B model loads or a cloud
                // turn thinks. Short gaps early, longer ones later, so it
                // sounds like thinking rather than a chatter loop.
                delay(if (rounds < 2) 450L else 1_300L)
            }
        }
    }

    /**
     * Speak a finished answer, optionally nudging the conversation along.
     * A reply that already ends in a question needs no prompt, and help or
     * small talk is left alone so it does not feel like a script.
     */
    private suspend fun sayAnswer(rawText: String, ending: ReplyEnding = ReplyEnding.None) {
        // Use the owner's own name for the client ("Simon", not "Simon Price").
        val text = lastCommand?.let { heard ->
            runCatching { VoiceLines.mirrorNames(rawText, heard, knownClientNames()) }.getOrNull()
        } ?: rawText
        // The answer is ready: stop any pending filler before the short
        // listening beat, so a fast turn never says "let me check" after it
        // has already answered.
        // Let a filler already being said finish its line (a person does not
        // stop mid-word), but start no new one; only a long clip is cut.
        thinkingMask?.let { mask ->
            if (mask.isActive) {
                _thinking.value = false
                val finished = withTimeoutOrNull(FILLER_FINISH_MS) { mask.join() } != null
                if (!finished) {
                    mask.cancel()
                    speaker.stopPlayback()
                }
            }
        }
        thinkingMask = null
        // A short beat reads as listening rather than parsing.
        if (!speech.fastPath) delay(180)
        val lead = correctionLead
        correctionLead = null
        // After a correction that fixed a client's name: offer to remember what was heard.
        val offer = aliasOffer?.takeIf { !text.trim().endsWith("?") }
        aliasOffer = null
        if (offer != null) pendingAlias = offer
        val clean = text.trim().let { if (lead != null) "$lead$it" else it }.let {
            if (offer != null) "$it By the way, shall I remember that \"${offer.first}\" means ${offer.second}?" else it
        }
        val human = humanise(clean)
        val wantsCheckIn = offer == null && ending == ReplyEnding.TaskComplete &&
            askFollowUp &&
            !drivingMode &&
            personaLength == PersonaLength.Normal &&
            clean.isNotEmpty() &&
            !clean.contains('?') &&
            !Regex("\\b(which|who|what|where|when)\\b.*" +
                "\\b(client|name|one|visit|job|invoice)\\b", RegexOption.IGNORE_CASE)
                .containsMatchIn(clean)
        if (wantsCheckIn) {
            say("$human ${VoiceLines.taskCheckIn()}")
        } else {
            say(human)
        }
    }

    /**
     * Occasionally start a plain answer with a small conversational beat.
     * Questions, driving mode and very short replies are left alone, as is
     * anything that already opens naturally, so the colour never gets in the
     * way of the answer.
     */
    private fun humanise(text: String): String {
        if (drivingMode || personaLength != PersonaLength.Normal) return text
        if (text.length !in 8..220 || text.endsWith("?")) return text
        val marker = text.first().takeIf { it == TtsProsody.FAST || it == TtsProsody.SLOW }
        val body = if (marker != null) text.substring(1) else text
        if (Regex(
                "^(right|okay|ok|so|well|ah|oh|mm|hi|hello|hey|morning|afternoon|evening|" +
                    "sorted|noted|done|got it|no|yes|yeah|yep)\\b",
                RegexOption.IGNORE_CASE,
            ).containsMatchIn(body)
        ) {
            return text
        }
        // About one plain answer in four opens conversationally; more and it
        // becomes a tic. Now and then the owner's name goes on the end.
        if (!VoiceLines.chance(4)) return text
        val named = if (VoiceLines.chance(5) && body.endsWith(".")) {
            body.dropLast(1) + ", ${VoiceLines.OWNER_NAME}."
        } else {
            body
        }
        return (marker?.toString() ?: "") + VoiceLines.opener() + named
    }

    private fun onlineSpeaker(): CloudVoice =
        cloudVoice ?: CloudVoice(this).also { cloudVoice = it }

    private fun addTurn(turn: AssistantTurn) {
        _turns.value = (_turns.value + turn).takeLast(MAX_TURNS)
        scope.launch { AssistantMemory.appendTurn(this@AssistantService, turn) }
    }

    /**
     * Turn a finished wrap-up into one draft invoice per client. The visits
     * are already saved and unbilled, so an offline failure costs nothing:
     * they stay in "ready to bill" and can be raised from the Invoices screen.
     */
    private fun raiseDraftInvoices() {
        val billables = actions.takeWrapUpBillables()
        if (billables.isEmpty()) return
        scope.launch(Dispatchers.IO) {
            // The invoice function bills real visit rows, so the outbox has
            // to reach the server first. Offline this is a no-op and the
            // visits wait in "ready to bill" on the Invoices screen.
            val sync = runCatching { ServiceLocator.syncEngine.syncNow() }.getOrNull()
            if (sync == null || sync.offline) {
                CrashLog.note(
                    this@AssistantService,
                    TAG,
                    "wrap-up invoices deferred: ${sync?.error ?: "offline"}",
                )
                setNotification("Visits logged — ready to invoice")
                return@launch
            }
            val raised = runCatching { actions.raiseDraftInvoices(billables) }
                .onFailure {
                    CrashLog.note(this@AssistantService, TAG, "invoice attempt failed: ${it.message}")
                }
                .getOrDefault(0)
            CrashLog.note(
                this@AssistantService,
                TAG,
                "wrap-up invoices: $raised of ${billables.size} clients",
            )
            if (raised > 0) {
                setNotification(
                    if (raised == 1) "Draft invoice ready" else "$raised draft invoices ready",
                )
            }
        }
    }

    /**
     * The "send it by email" half of a voice request. Nothing is emailed from
     * the call itself: the app opens the invoice's Send screen with the
     * message, so the owner reads it, changes it if need be, and taps Email.
     * On screen it opens straight away; from a pocket it is a notification.
     */
    private suspend fun reviewInvoiceSend(invoiceId: String, message: String? = null): String = runCatching {
        val repository = ServiceLocator.crmRepository
        val invoice = repository.observeInvoices().first().firstOrNull { it.id == invoiceId }
            ?: return@runCatching "That invoice isn't here any more."
        val client = repository.observeClients().first().firstOrNull { it.id == invoice.clientId }
            ?: return@runCatching "That invoice's client is missing."
        val text = message?.takeIf { it.isNotBlank() } ?: usualInvoiceMessage(invoice, client)
        val intent = Intent(this, uk.co.jwgardenservices.crm.MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP)
            .putExtra(uk.co.jwgardenservices.crm.MainActivity.EXTRA_SEND_INVOICE, invoice.id)
            .putExtra(uk.co.jwgardenservices.crm.MainActivity.EXTRA_SEND_MESSAGE, text)
        val result = withContext(Dispatchers.Main) {
            OpenFromCall.open(
                this@AssistantService,
                intent,
                "Check and send ${client.name}'s invoice",
                "Tap to see the message with invoice ${invoice.number}, then tap Email to send it.",
                SEND_INVOICE_NOTIFICATION_ID,
            )
        }
        CrashLog.note(this@AssistantService, TAG, "invoice review: $result")
        when (result) {
            OpenFromCall.Result.Opened -> "It's on your screen — check the message and tap Email to send it."
            OpenFromCall.Result.Notified -> VoiceLines.pick(
                "It's ready to check — tap the notification, look over the message, and tap Email.",
                "Done — there's a notification on your phone. Tap it, check the message, and tap Email to send.",
            )
            OpenFromCall.Result.Blocked -> "I can't put it on your screen while notifications are off for Secretary. " +
                "It's in Invoices — tap Send there."
        }
    }.getOrElse { "I couldn't get that ready: ${it.message ?: "unknown error"}." }

    /** "Hi [name] … my invoice for [months] … Thanks Josh.", as on the app's Send screen. */
    private suspend fun usualInvoiceMessage(
        invoice: uk.co.jwgardenservices.crm.data.model.Invoice,
        client: uk.co.jwgardenservices.crm.data.model.Client,
    ): String {
        val dates = ServiceLocator.crmRepository.observeVisits().first().filter { it.invoiceId == invoice.id }
            .mapNotNull { uk.co.jwgardenservices.crm.domain.parseDate(it.visitDate) }
        return uk.co.jwgardenservices.crm.domain.InvoiceMessage.forClient(client, dates, VoiceLines.OWNER_NAME)
    }

    /** Share the invoice PDF plus drafted message through WhatsApp. */
    private suspend fun shareInvoiceWhatsAppByVoice(
        invoiceId: String,
        message: String?,
    ): String = runCatching {
        val repository = ServiceLocator.crmRepository
        val invoice = repository.observeInvoices().first().firstOrNull { it.id == invoiceId }
            ?: return@runCatching "That draft isn't here any more."
        val client = repository.observeClients().first().firstOrNull { it.id == invoice.clientId }
            ?: return@runCatching "That invoice's client is missing."
        val pdf = withContext(Dispatchers.IO) {
            InvoicePdf.build(
                this@AssistantService,
                invoice,
                client,
                repository.invoiceItems(invoiceId),
                repository.getSettings(),
            )
        }
        val text = message?.takeIf { it.isNotBlank() } ?: usualInvoiceMessage(invoice, client)
        // WhatsApp keeps the PDF but drops the text: copy it for the caption box.
        val copied = withContext(Dispatchers.Main) {
            uk.co.jwgardenservices.crm.ui.common.Clipboard.copy(this@AssistantService, "Invoice message", text)
        }
        // From a call the app is in the background, where Android silently
        // refuses to open WhatsApp: a notification does it on one tap.
        val result = withContext(Dispatchers.Main) {
            OpenFromCall.open(
                this@AssistantService,
                PdfSharing.whatsAppIntent(this@AssistantService, pdf, text, client.phone),
                "Send ${client.name}'s invoice on WhatsApp",
                "Tap to open WhatsApp with invoice ${invoice.number}. Pick ${client.name}'s chat, then hold the caption box and tap Paste for your message.",
                WHATSAPP_NOTIFICATION_ID,
                markSentInvoiceId = invoice.id,
            )
        }
        CrashLog.note(this@AssistantService, TAG, "invoice WhatsApp: $result")
        // Opened on screen: it is going out now, so it is sent. (From the
        // notification, the app marks it when the notification is tapped.)
        if (result == OpenFromCall.Result.Opened) {
            runCatching { ServiceLocator.crmRepository.markInvoiceSent(invoice.id) }
        }
        val paste = if (copied) " The message is copied — paste it into the caption before you send." else ""
        if (result == OpenFromCall.Result.Opened) {
            "Opened WhatsApp — choose ${client.name}'s chat.$paste"
        } else {
            OpenFromCall.spoken(result, "for ${client.name}") + if (result == OpenFromCall.Result.Blocked) "" else paste
        }
    }.getOrElse { "I couldn't open WhatsApp: ${it.message ?: "unknown error"}." }

    /** Close the microphone but keep the service (and the loaded model) alive. */
    fun pauseListening() {
        if (!speech.isListening()) return
        CrashLog.note(this, TAG, "pausing the microphone")
        speech.stopListening()
        setNotification("Secretary paused")
    }

    /**
     * Hang up: close the microphone, drop the notification and stop being a
     * started service. The screen may still be bound, so the model stays warm
     * until the user leaves the tab.
     */
    /**
     * The head-unit and headset buttons arrive as play/pause to the active
     * session. A single press is ignored (it may be music elsewhere), a
     * double press within the window ends the call.
     */
    private fun noteCallButton() {
        val now = SystemClock.elapsedRealtime()
        if (now - lastCallButtonAt <= CALL_BUTTON_DOUBLE_MS) {
            lastCallButtonAt = 0
            CrashLog.note(this, TAG, "call button double-press")
            if (_callActive.value) endCall()
        } else {
            lastCallButtonAt = now
        }
    }

    fun endCall() {
        CrashLog.note(this, TAG, "call ended")
        silenceJob?.cancel()
        silenceJob = null
        routeRestartJob?.cancel()
        routeRestartJob = null
        // The next call decides its engine afresh from the owner's setting.
        speech.engineOverride = null
        _callActive.value = false
        callActiveNow = false
        mediaSession?.isActive = false
        _dialling.value = false
        _connectedAt.value = 0
        _muted.value = false
        actions.clearWrapUp()
        setSpeaker(false)
        ringback.stop()
        speaker.stopPlayback()
        cloudVoice?.stop()
        _speaking.value = false
        speech.stopListening()
        speech.expectClientName = false
        abandonAudioFocus()
        releaseCallAudio()
        releaseCallWakeLock()
        runCatching { ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE) }
        foreground = false
        val summary = CallLedger.actions.value.map { it.label }.take(6).joinToString("; ")
        if (summary.isNotBlank()) {
            val app = applicationContext
            Thread({
                kotlinx.coroutines.runBlocking { AssistantMemory.setLastCall(app, summary) }
            }, "call-memory").start()
        }
        stopSelf()
    }

    /**
     * Mute the microphone for this call. The recogniser loop is stopped
     * rather than ignored, so nothing is decoded; unmuting reopens the mic.
     */
    fun setMuted(muted: Boolean) {
        if (_muted.value == muted) return
        _muted.value = muted
        CrashLog.note(this, TAG, if (muted) "mic muted" else "mic unmuted")
        if (muted) speech.stopListening() else ensureListening()
    }

    /** Route to the loudspeaker, best effort; some devices ignore the request. */
    fun setSpeaker(on: Boolean) {
        if (_speakerOn.value == on) return
        _speakerOn.value = on
        if (on) {
            val manager = getSystemService(AudioManager::class.java) ?: return
            runCatching {
                if (preferPhoneMic) {
                    // No communication device in media mode; the speakerphone
                    // flag is enough to move the A2DP-style media stream.
                    manager.mode = AudioManager.MODE_NORMAL
                    @Suppress("DEPRECATION")
                    manager.setSpeakerphoneOn(true)
                } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                    val speaker = manager.availableCommunicationDevices.firstOrNull {
                        it.type == AudioDeviceInfo.TYPE_BUILTIN_SPEAKER
                    }
                    if (speaker != null) manager.setCommunicationDevice(speaker)
                } else {
                    @Suppress("DEPRECATION")
                    manager.setSpeakerphoneOn(on)
                }
            }
        } else if (_callActive.value) {
            // Back off the loudspeaker onto the best hands-free mic (van head
            // unit, earphones) rather than the phone's bottom mic.
            routeCallAudio()
        } else {
            // Call over: undo whatever the speakerphone toggle left behind.
            releaseCallAudio()
        }
        CrashLog.note(this, TAG, "speakerphone=$on")
    }

    /**
     * Send the call audio to a hands-free microphone, most specific first:
     * a BLE headset (EarFun and the like), the van's classic Bluetooth HFP
     * unit, USB, then a wired headset. Without this the VOICE_COMMUNICATION
     * capture often stays on the bottom mic sitting in a pocket or cradle.
     *
     * Setting a Bluetooth device also opens the SCO link, which flips the
     * head unit into two-way HFP mode so its dashboard end-call button works.
     * Best effort throughout: with no headset attached the platform default
     * (earpiece) is left alone.
     */
    private fun routeCallAudio() {
        // The loudspeaker is an explicit user choice; it wins until toggled off.
        if (_speakerOn.value) return
        val manager = getSystemService(AudioManager::class.java) ?: return
        runCatching {
            // Prefer-phone-mic: do not open a narrowband SCO link. Leave the
            // reply on A2DP media audio (MODE_NORMAL) and let the recogniser
            // use the built-in 16 kHz microphone.
            if (preferPhoneMic && hasBluetoothOutput(manager)) {
                val alreadyNormal = manager.mode == AudioManager.MODE_NORMAL &&
                    (Build.VERSION.SDK_INT < Build.VERSION_CODES.S ||
                        manager.communicationDevice == null)
                manager.mode = AudioManager.MODE_NORMAL
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                    manager.clearCommunicationDevice()
                } else {
                    @Suppress("DEPRECATION")
                    if (manager.isBluetoothScoOn) {
                        manager.stopBluetoothSco()
                        manager.isBluetoothScoOn = false
                    }
                    @Suppress("DEPRECATION")
                    manager.setSpeakerphoneOn(false)
                }
                if (!alreadyNormal) {
                    CrashLog.note(
                        this,
                        TAG,
                        "call audio → bluetooth a2dp (phone mic, MODE_NORMAL)",
                    )
                }
                return@runCatching
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                val preferences = listOf(
                    AudioDeviceInfo.TYPE_BLE_HEADSET,
                    AudioDeviceInfo.TYPE_BLUETOOTH_SCO,
                    AudioDeviceInfo.TYPE_USB_HEADSET,
                    AudioDeviceInfo.TYPE_WIRED_HEADSET,
                )
                // Earbuds beat a car kit when both are connected: a car
                // hands-free mic sits across the cabin and sounds further
                // away, while the earbuds are on the owner's head.
                val adapter = runCatching {
                    getSystemService(BluetoothManager::class.java)?.adapter
                }.getOrNull()
                val ordered = manager.availableCommunicationDevices
                    .filter { it.type in preferences }
                    .sortedWith(
                        compareBy(
                            { bluetoothRouteRank(it, adapter) },
                            { preferences.indexOf(it.type) },
                        ),
                    )
                val device = ordered.firstOrNull()
                val current = manager.communicationDevice
                if (device != null && ordered.size > 1 &&
                    bluetoothRouteRank(device, adapter) <
                    bluetoothRouteRank(ordered[1], adapter) &&
                    bluetoothRouteRank(ordered[1], adapter) == 2
                ) {
                    CrashLog.note(
                        this,
                        TAG,
                        "car audio deprioritised (${ordered[1].productName}); " +
                            "using ${device.productName}",
                    )
                }
                // A Bluetooth headset needs communication mode for HFP/SCO.
                // Keep it active so Phonon's AudioTrack leaves over the same
                // SCO link instead of drifting to A2DP or the earpiece.
                val btSelected = device?.type == AudioDeviceInfo.TYPE_BLUETOOTH_SCO ||
                    device?.type == AudioDeviceInfo.TYPE_BLE_HEADSET ||
                    current?.type == AudioDeviceInfo.TYPE_BLUETOOTH_SCO ||
                    current?.type == AudioDeviceInfo.TYPE_BLE_HEADSET
                if (btSelected && manager.mode != AudioManager.MODE_IN_COMMUNICATION) {
                    manager.mode = AudioManager.MODE_IN_COMMUNICATION
                }
                if (device != null) {
                    if (current?.type != device.type) {
                        manager.setCommunicationDevice(device)
                        CrashLog.note(this, TAG, "call audio → ${deviceLabel(device)}")
                    }
                } else if (
                    current != null &&
                    current.type in preferences
                ) {
                    // The routed headset vanished mid-call: fall back to the
                    // loudspeaker — still audible on the drive — and buzz so
                    // the owner knows the output moved. Guarded by the stale
                    // route so repeated device events cannot re-buzz.
                    val speaker = manager.availableCommunicationDevices.firstOrNull {
                        it.type == AudioDeviceInfo.TYPE_BUILTIN_SPEAKER
                    }
                    if (speaker != null) manager.setCommunicationDevice(speaker) else {
                        manager.clearCommunicationDevice()
                    }
                    buzzAudioChanged()
                    CrashLog.note(this, TAG, "headset gone; call audio → loudspeaker")
                }
            } else {
                // Pre-S has no communication-device API. A wired headset is
                // already preferred by the platform, so only Bluetooth needs
                // forcing into two-way HFP mode.
                val sco = manager.getDevices(AudioManager.GET_DEVICES_INPUTS).any {
                    it.type == AudioDeviceInfo.TYPE_BLUETOOTH_SCO
                }
                @Suppress("DEPRECATION")
                if (sco && !manager.isBluetoothScoOn) {
                    manager.mode = AudioManager.MODE_IN_COMMUNICATION
                    manager.startBluetoothSco()
                    manager.isBluetoothScoOn = true
                    CrashLog.note(this, TAG, "call audio → bluetooth sco (legacy)")
                } else if (!sco && manager.isBluetoothScoOn) {
                    // The headset dropped: loudspeaker, same as the S+ path.
                    manager.stopBluetoothSco()
                    manager.isBluetoothScoOn = false
                    manager.setSpeakerphoneOn(true)
                    buzzAudioChanged()
                    CrashLog.note(this, TAG, "headset gone; call audio → loudspeaker (legacy)")
                }
                // The legacy speakerphone flag must not outlive a handover
                // back to a headset mic.
                @Suppress("DEPRECATION")
                if (sco) manager.setSpeakerphoneOn(false)
            }
        }.onFailure { CrashLog.record(this, it, "routeCallAudio") }
    }

    /**
     * Sort key for Bluetooth communication devices: 0 for headphones and
     * earbuds, 1 for an unknown headset, 2 for a car hands-free kit. The
     * product name is checked first because some earbuds still report the
     * generic AUDIO_VIDEO_HANDSFREE class; then BluetoothClass decides.
     */
    private fun bluetoothRouteRank(device: AudioDeviceInfo, adapter: BluetoothAdapter?): Int {
        val name = device.productName?.toString()?.uppercase().orEmpty()
        if (CAR_NAMES.any { name.contains(it) }) return 2
        if (HEADPHONE_NAMES.any { name.contains(it) }) return 0
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P &&
            (device.type == AudioDeviceInfo.TYPE_BLUETOOTH_SCO ||
                device.type == AudioDeviceInfo.TYPE_BLE_HEADSET)
        ) {
            val remote = runCatching { adapter?.getRemoteDevice(device.address) }.getOrNull()
            val deviceClass = runCatching { remote?.bluetoothClass?.deviceClass }.getOrNull()
            return when (deviceClass) {
                BluetoothClass.Device.AUDIO_VIDEO_CAR_AUDIO,
                BluetoothClass.Device.AUDIO_VIDEO_HANDSFREE,
                -> 2
                BluetoothClass.Device.AUDIO_VIDEO_WEARABLE_HEADSET,
                BluetoothClass.Device.AUDIO_VIDEO_HEADPHONES,
                -> 0
                else -> 1
            }
        }
        return 1
    }

    /** True when a Bluetooth device can carry media output for this call. */
    private fun hasBluetoothOutput(manager: AudioManager): Boolean =
        manager.getDevices(AudioManager.GET_DEVICES_OUTPUTS).any {
            it.type == AudioDeviceInfo.TYPE_BLUETOOTH_A2DP ||
                it.type == AudioDeviceInfo.TYPE_BLUETOOTH_SCO ||
                it.type == AudioDeviceInfo.TYPE_BLE_HEADSET ||
                it.type == AudioDeviceInfo.TYPE_BLE_SPEAKER
        }

    /**
     * Follow plug and pair events for the length of the call: climbing into
     * the Vivaro, or taking the earphones out on site, re-routes without
     * dropping the line.
     */
    private fun watchAudioDevices() {
        if (deviceCallback != null) return
        val manager = getSystemService(AudioManager::class.java) ?: return
        val callback = object : AudioDeviceCallback() {
            override fun onAudioDevicesAdded(addedDevices: Array<out AudioDeviceInfo>) {
                routeCallAudio()
                refreshInputRoute()
            }

            override fun onAudioDevicesRemoved(removedDevices: Array<out AudioDeviceInfo>) {
                routeCallAudio()
                refreshInputRoute()
            }
        }
        runCatching {
            manager.registerAudioDeviceCallback(callback, null)
            deviceCallback = callback
        }
    }

    /**
     * A headset arriving or leaving changes which microphone is active. If
     * the line is idle between turns, reopen the recogniser once so the new
     * route's AEC/echo path is used instead of the old source.
     */
    private fun refreshInputRoute() {
        if (!_callActive.value || _muted.value || _speaking.value || !speech.isListening()) return
        routeRestartJob?.cancel()
        routeRestartJob = scope.launch {
            delay(350)
            if (!_callActive.value || _muted.value || _speaking.value) return@launch
            speech.stopListening()
            delay(250)
            if (_callActive.value && !_muted.value && !_speaking.value) {
                speech.startListening()
            }
        }
    }

    /**
     * Bluetooth HFP can drop a few seconds after the call opens (the car
     * re-negotiates the link). Device callbacks fire once; this slow check
     * puts the hands-free route back while the owner has not chosen the
     * loudspeaker.
     */
    private fun startAudioRouteWatch() {
        audioRouteJob?.cancel()
        audioRouteJob = scope.launch {
            while (_callActive.value) {
                delay(2_500)
                if (!_callActive.value) break
                refreshBluetoothDriving()
                if (!_speakerOn.value) routeCallAudio()
            }
        }
    }

    /** Auto driving mode follows the car kit rather than a manual switch. */
    private fun refreshBluetoothDriving() {
        val manager = getSystemService(AudioManager::class.java)
        val types = manager?.getDevices(AudioManager.GET_DEVICES_OUTPUTS)
            ?.map { it.type }
            ?.toSet()
            ?: emptySet()
        val connected = AudioDeviceInfo.TYPE_BLUETOOTH_SCO in types ||
            AudioDeviceInfo.TYPE_BLUETOOTH_A2DP in types ||
            AudioDeviceInfo.TYPE_BLE_HEADSET in types ||
            manager?.communicationDevice?.type in setOf(
                AudioDeviceInfo.TYPE_BLUETOOTH_SCO,
                AudioDeviceInfo.TYPE_BLE_HEADSET,
            )
        bluetoothDriving = connected
        refreshDrivingMode()
    }

    private fun refreshDrivingMode() {
        val effective = manualDrivingMode || (autoDrivingMode && bluetoothDriving)
        if (drivingMode == effective) return
        drivingMode = effective
        TtsGain.boost = if (effective) 1.12f else 1f
        CrashLog.note(
            this,
            TAG,
            "driving mode=${if (effective) "on" else "off"} " +
                "(manual=$manualDrivingMode auto=$autoDrivingMode bluetooth=$bluetoothDriving)",
        )
    }

    /** Undo [routeCallAudio] and [watchAudioDevices] when the call is over. */
    private fun releaseCallAudio() {
        audioRouteJob?.cancel()
        audioRouteJob = null
        deviceCallback?.let { callback ->
            runCatching { getSystemService(AudioManager::class.java)?.unregisterAudioDeviceCallback(callback) }
        }
        deviceCallback = null
        val manager = getSystemService(AudioManager::class.java) ?: return
        runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                manager.clearCommunicationDevice()
            } else {
                @Suppress("DEPRECATION")
                if (manager.isBluetoothScoOn) {
                    manager.stopBluetoothSco()
                    manager.isBluetoothScoOn = false
                }
                @Suppress("DEPRECATION")
                manager.setSpeakerphoneOn(false)
            }
            manager.mode = AudioManager.MODE_NORMAL
        }
    }

    /** Short human label for a routing log line. */
    private fun deviceLabel(device: AudioDeviceInfo): String {
        val kind = when (device.type) {
            AudioDeviceInfo.TYPE_BLE_HEADSET -> "bluetooth le headset"
            AudioDeviceInfo.TYPE_BLUETOOTH_SCO -> "bluetooth headset"
            AudioDeviceInfo.TYPE_USB_HEADSET -> "usb headset"
            AudioDeviceInfo.TYPE_WIRED_HEADSET -> "wired headset"
            else -> "type ${device.type}"
        }
        val name = device.productName?.toString()?.trim().orEmpty()
        return if (name.isEmpty()) kind else "$kind ($name)"
    }

    /** True when the selected recogniser and the voice are already loaded. */
    private fun selectedEngineWarm(): Boolean {
        val voiceWarm = speaker.isWarm()
        return voiceWarm && when (selectedEngine) {
            AsrEngine.Offline -> speech.offlineWarm()
            AsrEngine.Nemotron -> speech.nemotronWarm()
        }
    }

    /** Wipe the conversation, not just the last sentence. */
    /** Typed texts waiting in the pipeline, so the collector can tell them from speech. */
    private val pendingChat = java.util.concurrent.ConcurrentLinkedQueue<String>()

    /** When the owner last typed in the chat; a call stays quiet while they type. */
    @Volatile
    private var lastTypedAt = 0L

    /** True while the sentence being handled was typed rather than spoken. */
    @Volatile
    private var chatTurn = false

    /** Whether typed-chat replies are also read aloud. */
    @Volatile
    private var chatSpeak = false

    fun setChatSpeak(on: Boolean) {
        chatSpeak = on
    }

    /**
     * Send typed text through exactly the same rules, models and confirmations
     * as a spoken sentence. With no call open the reply appears as text only
     * (or is read aloud when [setChatSpeak] is on).
     */
    fun sendText(typed: String) {
        val clean = ChatHints.clean(typed)
        if (clean.isEmpty()) return
        chatReleaseJob?.cancel()
        // Started as well as bound, so leaving the screen mid-answer does not end the
        // service and lose the reply; it stops itself when the answer is in.
        runCatching { startService(Intent(this, AssistantService::class.java).setAction(ACTION_CHAT_KEEPALIVE)) }
            .onFailure { CrashLog.note(this, TAG, "chat keep-alive refused: ${it.message}") }
        pendingChat.add(clean)
        lastTypedAt = SystemClock.elapsedRealtime()
        speech.injectTranscript(clean)
    }

    /** A reply to a typed message: a bubble, and optionally the voice. */
    private suspend fun chatReply(text: String) {
        val stripped = TtsProsody.extract(text).second.trim()
        if (stripped.isEmpty()) return
        replyStarted = true
        _thinking.value = false
        AssistantMemory.lastSpokenReply = stripped
        addTurn(AssistantTurn(fromUser = false, text = stripped))
        if (chatSpeak) {
            runCatching { speaker.speakStreaming(text.trim(), voice.speakerId, speed) }
        }
    }

    fun clearTranscript() {
        speech.clear()
        _turns.value = emptyList()
        scope.launch { AssistantMemory.clearTurns(this@AssistantService) }
    }

    private suspend fun handleTranscripts() {
        speech.transcripts.collect { text ->
            chatTurn = pendingChat.remove(text)
            if (!heardInCall && !chatTurn) {
                heardInCall = true
                ringback.stop()
                _dialling.value = false
            }
            CrashLog.note(this, TAG, "transcript: ${text.take(120)}")
            if (!chatTurn) micHeardAnything = true
            lastWordsAt = SystemClock.elapsedRealtime()
            // Any voice at all resets the dead-air clock.
            lastHeardAt = SystemClock.elapsedRealtime()
            silencePrompts = 0
            addTurn(AssistantTurn(fromUser = true, text = text))
            // The transcript keeps what was heard, but every rule and action
            // sees the normalised form: digits instead of "three and a half",
            // "£180" instead of "one hundred and eighty quid", no spoken
            // lead-ins. This is the cheapest accuracy gain in the pipeline.
            val normalised = SpeechNormalizer.normalize(text)
            correctionLead = if (
                Regex("^(actually|sorry[, ]+i mean|i mean|make that|scratch that,)")
                    .containsMatchIn(normalised.lowercase())
            ) {
                VoiceLines.pick(
                    "Ah, my mistake — ",
                    "Right, my mistake — ",
                    "Sorry — ",
                    "Ah, got it — ",
                    "Right, correcting that — ",
                    "No problem — ",
                )
            } else {
                null
            }
            // The answer to "shall I remember that … means …?"
            pendingAlias?.let { (heardName, clientName) ->
                pendingAlias = null
                when (ConfirmationGate.interpret(normalised)) {
                    ConfirmationGate.Answer.Yes -> {
                        val saved = runCatching {
                            val repo = ServiceLocator.crmRepository
                            val client = repo.observeClients().first().firstOrNull { it.name.equals(clientName, ignoreCase = true) }
                                ?: error("no client")
                            val existing = repo.voiceAliasesFor(client.id)
                            if (existing.none { it.equals(heardName, ignoreCase = true) }) {
                                repo.saveVoiceAliases(client.id, existing + heardName)
                            }
                        }.isSuccess
                        say(if (saved) "Got it. When I hear \"$heardName\", I'll know it's $clientName." else "Sorry, I couldn't save that.")
                        return@collect
                    }
                    ConfirmationGate.Answer.No -> {
                        say("Okay, I won't.")
                        return@collect
                    }
                    ConfirmationGate.Answer.Other -> Unit
                }
            }
            // "No, I meant send it" / "that's not what I meant": undo what the
            // misread did, note it for Settings → Testing, and do what was meant.
            val correction = if (awaitingCorrection) {
                awaitingCorrection = false
                Corrections.Correction.Redo(normalised)
            } else {
                Corrections.parse(normalised)
            }
            val misread = lastTurnHeard
            if (correction is Corrections.Correction.AskWhat && misread != null) {
                val undone = lastTurnChanged && runCatching { actions.undoLast() }.isSuccess
                lastTurnChanged = false
                awaitingCorrection = true
                say((if (undone) "Sorry — I've undone that. " else "Sorry about that. ") + "What did you mean?")
                return@collect
            }
            val heard = if (correction is Corrections.Correction.Redo && misread != null) {
                MisreadLog.add(this, misread, lastTurnUnderstood, correction.meant)
                aliasOffer = runCatching { Corrections.misheardName(misread, correction.meant, knownClientNames()) }.getOrNull()
                CrashLog.note(this, TAG, "misread: \"$misread\" as $lastTurnUnderstood; meant \"${correction.meant}\"")
                val undone = lastTurnChanged && runCatching { actions.undoLast() }.isSuccess
                lastTurnChanged = false
                correctionLead = if (undone) "Sorry — undone that. " else VoiceLines.pick("Sorry — ", "Ah, my mistake — ", "Got you — ")
                correction.meant
            } else {
                normalised
            }
            runningLateMinutes(heard)?.let { minutes ->
                say(openRunningLateWhatsApp(minutes))
                return@collect
            }
            pendingWhatsApp?.let { client ->
                pendingWhatsApp = null
                if (heard.contains("cancel") || heard.contains("forget it")) {
                    say("Cancelled that message.")
                    return@collect
                }
                val intent = Messaging.whatsappIntent(client.phone.orEmpty(), text.trim())
                say(
                    if (intent == null) {
                        "I don't have a mobile number for ${client.name}, so I couldn't open WhatsApp."
                    } else {
                        val result = OpenFromCall.open(
                            this, intent, "WhatsApp ${client.name}", "Tap to open your message to ${client.name}, ready to send.",
                            WHATSAPP_NOTIFICATION_ID,
                        )
                        CrashLog.note(this, TAG, "message WhatsApp: $result")
                        OpenFromCall.spoken(result, "for ${client.name}")
                    },
                )
                return@collect
            }
            (MessageRequests.recipient(heard) ?: whatsAppRecipient(heard))?.let { spokenName ->
                val clients = runCatching { ServiceLocator.crmRepository.observeClients().first() }
                    .getOrDefault(emptyList())
                val client = clients.firstOrNull {
                    it.name.equals(spokenName, ignoreCase = true) ||
                        it.name.contains(spokenName, ignoreCase = true) ||
                        spokenName.contains(it.name.lowercase())
                }
                if (client == null) {
                    say("I couldn't find a client called $spokenName.")
                } else if (runCatching { actions.hasDraftFor(client.id) }.getOrDefault(false)) {
                    // Their invoice is waiting in drafts: that is what the
                    // message is about, so send it with the drafted note.
                    CrashLog.note(this, TAG, "message for ${client.name}: using their draft invoice")
                    lastTurnHeard = heard
                    lastTurnUnderstood = "message: their draft invoice"
                    runIntent("whatsapp the invoice for ${client.name}", IntentResult(SpokenIntent.RaiseInvoice, "", false))
                } else {
                    pendingWhatsApp = client
                    say("What shall I say to ${client.name}?")
                }
                return@collect
            }
            // The answer to "send their invoice, raise one, or check what they owe?".
            pendingInvoiceChoice?.let { asked ->
                pendingInvoiceChoice = null
                val answer = heard.lowercase()
                val choice = when {
                    Regex("""\b(whatsapp|whats app)\b""").containsMatchIn(answer) -> "$asked on whatsapp"
                    Regex("""\b(send|email|sent)\b""").containsMatchIn(answer) -> "$asked and send it"
                    Regex("""\b(raise|new|make|create|do one)\b""").containsMatchIn(answer) -> "raise an invoice $asked"
                    Regex("""\b(owe|owes|owing|check|debt)\b""").containsMatchIn(answer) -> null
                    else -> ""
                }
                if (choice != "") {
                    lastTurnHeard = asked
                    val stamp = actions.undoStamp
                    if (choice == null) {
                        lastTurnUnderstood = SpokenIntent.CheckDebtors.wire
                        runIntent(asked, IntentResult(SpokenIntent.CheckDebtors, "", false))
                    } else {
                        lastTurnUnderstood = SpokenIntent.RaiseInvoice.wire
                        runIntent(choice, IntentResult(SpokenIntent.RaiseInvoice, "", false))
                    }
                    lastTurnChanged = actions.undoStamp != stamp
                    return@collect
                }
            }
            // The answer to a goodbye nudge ("Want me to send a reminder?").
            pendingNudge?.let { nudge ->
                pendingNudge = null
                when (ConfirmationGate.interpret(heard)) {
                    ConfirmationGate.Answer.Yes -> {
                        actOnNudge(nudge)
                        return@collect
                    }
                    ConfirmationGate.Answer.No -> {
                        sayAndEnd(VoiceLines.pick("No worries.", "Fair enough.", "Righto.") + " " + VoiceLines.signOff())
                        return@collect
                    }
                    // Anything else is a fresh command; the nudge is dropped.
                    ConfirmationGate.Answer.Other -> Unit
                }
            }
            // Straight after being talked over: "stop" / "got it" means hush,
            // "go on" means pick up where it left off. Never while a question
            // is waiting, where "ok" is a real yes and "stop" a real no.
            val answerWaiting = actions.wrapUpActive() || actions.sendPending() ||
                actions.chasePending() || actions.clarificationPending() ||
                actions.readAllPending() || actions.confirmPending() || actions.hasPending()
            val justInterrupted = android.os.SystemClock.elapsedRealtime() - lastBargeAt < BARGE_FOLLOW_UP_MS
            if (!answerWaiting) {
                when (Interruption.classify(heard, justInterrupted, answerWaiting)) {
                    Interruption.Kind.Hush -> {
                        AssistantMemory.wasInterrupted = false
                        lastBargeAt = 0L
                        say(VoiceLines.pick("Sure.", "Okay.", "No problem."))
                        return@collect
                    }
                    Interruption.Kind.Resume -> {
                        AssistantMemory.wasInterrupted = false
                        lastBargeAt = 0L
                        val last = AssistantMemory.lastSpokenReply
                        if (!last.isNullOrBlank()) say(VoiceLines.pick("Sorry — ", "As I was saying — ", "Yeah — ") + last)
                        return@collect
                    }
                    null -> Unit
                }
            }
            // Talk money the way the owner does.
            val lowerHeard = heard.lowercase()
            if (Regex("""\bquid\b""").containsMatchIn(lowerHeard)) TtsProsody.saysQuid = true
            else if (Regex("""\bpounds?\b""").containsMatchIn(lowerHeard)) TtsProsody.saysQuid = false
            if (waitRequested(heard)) {
                say("No rush — take your time.")
                return@collect
            }
            if (sameAgainRequested(heard)) {
                val previous = lastCommand
                if (previous != null) {
                    say("Same again — ")
                    answerTurn(previous)
                } else {
                    say("Same as what? I haven't run anything yet.")
                }
                return@collect
            }
            lastCommand = heard
            // A pending answer ("Yep", "Next", "send it") skips the thinking
            // pause: the reply goes straight to the already-warm voice.
            if (!speech.fastPath) _thinking.value = true
            // Coughs, "um", stray "the": silently dropped, microphone carries
            // on. Never while an answer is pending — "no" is a real answer.
            val pendingAnswer = actions.wrapUpActive() || actions.sendPending() ||
                actions.chasePending() || actions.clarificationPending() ||
                actions.readAllPending() || actions.confirmPending() || actions.hasPending()
            if (!pendingAnswer && endConversationRequested(heard)) {
                if (chatTurn && !_callActive.value) {
                    say(VoiceLines.signOff())
                    return@collect
                }
                // Catch them at the door with one thing that matters, once.
                val nudge = if (!nudgedThisCall) {
                    nudgedThisCall = true
                    withTimeoutOrNull(800) { runCatching { goodbyeNudge() }.getOrNull() }
                } else {
                    null
                }
                if (nudge != null) {
                    pendingNudge = nudge
                    CrashLog.note(this, TAG, "goodbye nudge: ${nudge::class.simpleName}")
                    say(nudge.line)
                } else {
                    sayAndEnd(VoiceLines.signOff())
                }
                return@collect
            }
            if (!pendingAnswer && SpeechNormalizer.isNoise(heard)) {
                CrashLog.note(this, TAG, "noise rejected: ${text.take(30)}")
                return@collect
            }
            // A short turn should answer immediately; only cover a wait that
            // is actually being felt. The clip plays on the voice thread while
            // the coroutine continues the lookup.
            if (!speech.fastPath && !pendingAnswer && !chatTurn) startThinkingMask(heard)
            // Interlock starts before the filler: from here until Kokoro's
            // last sample the microphone frames are discarded, so neither the
            // filler nor the confirmation can feed back into the recognizer.
            val wasListening = speech.isListening()
            if (wasListening) speech.pauseForSpeech()
            _speaking.value = true
            try {
                // Mark-done now commits immediately (the summary card and
                // "undo that" are the safety net), so there is no pending
                // confirmation to answer.
                // "Say send it" — the second half of raising a draft invoice.
                // "Shall I go ahead?" — a yes saves the held change, a no drops it,
                // and anything else is a new command.
                val confirmed = runCatching { actions.continueConfirm(heard) }
                    .onFailure { CrashLog.note(this, TAG, "confirmation failed: ${it.message}") }
                    .getOrNull()
                if (confirmed != null) {
                    sayAnswer(confirmed, ReplyEnding.TaskComplete)
                    return@collect
                }
                val sent = runCatching { actions.continueSend(heard) }
                    .onFailure { CrashLog.note(this, TAG, "send reply failed: ${it.message}") }
                    .getOrNull()
                if (sent != null) {
                    sayAnswer(sent, ReplyEnding.TaskComplete)
                    return@collect
                }
                // "Want me to flag that?" — a chase note on the client.
                val chased = runCatching { actions.continueChase(heard) }
                    .onFailure { CrashLog.note(this, TAG, "chase reply failed: ${it.message}") }
                    .getOrNull()
                if (chased != null) {
                    sayAnswer(chased, ReplyEnding.TaskComplete)
                    return@collect
                }
                // "Which one — the rectory or Smiths farm?" — the next
                // sentence picks the client and the original command runs.
                val clarified = runCatching { actions.continueClarification(heard) }
                    .onFailure { CrashLog.note(this, TAG, "clarification failed: ${it.message}") }
                    .getOrNull()
                if (clarified != null) {
                    sayAnswer(clarified, ReplyEnding.TaskComplete)
                    return@collect
                }
                // "Want me to read them all?"
                val readAll = runCatching { actions.continueReadAll(heard) }
                    .onFailure { CrashLog.note(this, TAG, "read-all reply failed: ${it.message}") }
                    .getOrNull()
                if (readAll != null) {
                    sayAnswer(readAll)
                    return@collect
                }
                if (undoRequested(heard)) {
                    sayAnswer(actions.undoLast(), ReplyEnding.TaskComplete)
                    return@collect
                }
                val remembered = runCatching { memoryCommand(heard) }
                    .onFailure { CrashLog.note(this, TAG, "memory command failed: ${it.message}") }
                    .getOrNull()
                if (remembered != null) {
                    sayAnswer(remembered, ReplyEnding.TaskComplete)
                    return@collect
                }
                // "How much are sleepers?": from the monthly supplier price list, offline.
                val priced = runCatching { priceAnswer(heard) }
                    .onFailure { CrashLog.note(this, TAG, "price answer failed: ${it.message}") }
                    .getOrNull()
                if (priced != null) {
                    sayAnswer(priced, ReplyEnding.TaskComplete)
                    return@collect
                }
                // "Say again": replay the last spoken sentence verbatim, with
                // no database work and no thinking pause.
                if (repeatRequested(heard)) {
                    val last = AssistantMemory.lastSpokenReply
                    say(last ?: "I haven't said anything yet.")
                    return@collect
                }
                // End-of-day wrap-up owns the conversation while it runs: an
                // answer is hours, a yes, a skip or a stop, never a new command.
                val wrapped = runCatching { actions.continueWrapUp(heard) }
                    .onFailure { CrashLog.note(this, TAG, "wrap-up failed: ${it.message}") }
                    .getOrNull()
                if (wrapped != null) {
                    CrashLog.note(this, TAG, "wrap-up reply: ${wrapped.take(120)}")
                    if (!actions.wrapUpActive()) raiseDraftInvoices()
                    sayAnswer(wrapped, ReplyEnding.TaskComplete)
                    return@collect
                }
                // A previous turn may have asked "How many hours?" — finish
                // that before treating this sentence as a new command.
                val followUp = runCatching { actions.continuePending(heard) }
                    .onFailure { CrashLog.note(this, TAG, "pending action failed: ${it.message}") }
                    .getOrNull()
                if (followUp != null) {
                    CrashLog.note(this, TAG, "pending reply: ${followUp.take(120)}")
                    sayAnswer(followUp, ReplyEnding.TaskComplete)
                } else {
                    // "And tomorrow?", "What about Simon?": rebuilt from the
                    // last question while it is still fresh.
                    val now = android.os.SystemClock.elapsedRealtime()
                    val fresh = now - lastQuestionAt < FOLLOW_UP_WINDOW_MS
                    val expanded = if (fresh) {
                        FollowUp.expand(heard, lastQuestion, runCatching { actions.lastClientName() }.getOrNull())
                    } else {
                        null
                    }
                    if (expanded != null) CrashLog.note(this@AssistantService, TAG, "follow-up: $heard -> $expanded")
                    // "Send it" / "WhatsApp it" a few turns after an invoice came up.
                    val topical = runCatching { actions.continueInvoiceTopic(heard) }
                        .onFailure { CrashLog.note(this@AssistantService, TAG, "invoice topic failed: ${it.message}") }
                        .getOrNull()
                    if (topical != null) {
                        sayAnswer(topical, ReplyEnding.TaskComplete)
                        return@collect
                    }
                    val asked = expanded ?: heard
                    lastQuestion = asked
                    lastQuestionAt = now
                    lastTurnHeard = asked
                    lastTurnUnderstood = "no command (chat or not understood)"
                    val stamp = actions.undoStamp
                    answerWithWatch(asked)
                    lastTurnChanged = actions.undoStamp != stamp
                }
            } catch (error: Exception) {
                Log.w(TAG, "Kokoro playback failed", error)
            } finally {
                thinkingMask?.cancel()
                thinkingMask = null
                correctionLead = null
                _thinking.value = false
                _speaking.value = false
                // Nothing typed is left in flight; a late voice line stays silent.
                if (!_callActive.value) chatTurn = false
                // The typed answer is in: drop the keep-alive (the screen's binding, if any, stays).
                if (!_callActive.value && pendingChat.isEmpty()) runCatching { stopSelf() }
                if (wasListening) speech.resumeAfterSpeech()
                // Open handoff: the line is never left closed after a reply.
                if (_callActive.value && !_muted.value && !speech.isListening()) {
                    speech.startListening()
                }
            }
        }
    }

    /**
     * Run a turn with a watchdog: if nothing has started speaking after a few
     * seconds, say what is going on, and after a longer wait give up out loud
     * instead of leaving the line quiet.
     */
    private suspend fun answerWithWatch(heard: String) {
        val startedAt = android.os.SystemClock.elapsedRealtime()
        replyStarted = false
        _thinkingStatus.value = "Working out what you meant…"
        // A typed chat has nobody on the line, so it gets far longer, and says nothing aloud.
        val typed = chatTurn && !_callActive.value
        val giveUpAt = if (typed) CHAT_TIMEOUT_MS + 30_000L else TurnWatch.GIVE_UP_AT_MS
        val statusAt = if (typed) Long.MAX_VALUE else TurnWatch.STATUS_AT_MS
        val finished = kotlinx.coroutines.CompletableDeferred<Unit>()
        val gaveUp = kotlinx.coroutines.CompletableDeferred<Unit>()
        val work = scope.launch {
            try {
                answerTurn(heard)
            } catch (cancelled: kotlinx.coroutines.CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                Log.w(TAG, "Turn failed", error)
                CrashLog.note(this@AssistantService, TAG, "turn failed: ${error.message}")
            } finally {
                finished.complete(Unit)
            }
        }
        val watch = scope.launch {
            var statusSpoken = false
            while (work.isActive) {
                delay(500)
                val elapsed = android.os.SystemClock.elapsedRealtime() - startedAt
                when (TurnWatch.next(elapsed, replyStarted, statusSpoken, giveUpAt, statusAt)) {
                    TurnWatch.Step.Wait -> Unit
                    TurnWatch.Step.Status -> {
                        statusSpoken = true
                        val line = if (_thinkingStatus.value.startsWith("Working out")) {
                            "Still working out what you meant — one moment."
                        } else {
                            "Still looking that up — nearly there."
                        }
                        CrashLog.note(this@AssistantService, TAG, "turn slow at ${elapsed}ms: $line")
                        // The fillers already say it is working; a status
                        // line on top of them only talks over them.
                        if (thinkingMask?.isActive != true) speakStatus(line)
                    }
                    TurnWatch.Step.GiveUp -> {
                        CrashLog.note(this@AssistantService, TAG, "turn gave up at ${elapsed}ms")
                        work.cancel()
                        gaveUp.complete(Unit)
                        return@launch
                    }
                }
            }
        }
        try {
            kotlinx.coroutines.selects.select<Unit> {
                finished.onAwait { }
                gaveUp.onAwait { }
            }
        } finally {
            watch.cancel()
        }
        if (gaveUp.isCompleted && !finished.isCompleted) {
            _thinking.value = false
            say("Sorry, that's taking too long. Could you say it again?")
        }
    }

    /** A short spoken update that is not the reply: it does not end the wait. */
    private suspend fun speakStatus(text: String) {
        if (!_callActive.value) return
        val focused = requestAudioFocus()
        try {
            holdMicForSpeech()
            runCatching { speaker.speakStreaming(text, voice.speakerId, speed) }
        } finally {
            if (focused) abandonAudioFocus()
            releaseMicAfterSpeech()
        }
    }

    /** Classify one finished sentence and either act locally or ask the cloud. */
    private suspend fun answerTurn(text: String) {
        val started = System.currentTimeMillis()

        // "log four hours for Smiths, then mark Smiths done" is two actions.
        // Run the recognised parts in order and speak one combined reply. This
        // is free and local by design; nothing multi-step goes to the cloud.
        val lowerText = text.lowercase()
        if (lowerText.contains("search online") || lowerText.contains("search the web")) {
            val web = freeWeb.answer(text, SpokenIntent.Lookup, deep = webDeep(), onStatus = { _thinkingStatus.value = it })
            sayAnswer(
                web ?: "I couldn't get anything back from the web just now. " +
                    "Check the connection, or ask me again in a minute.",
            )
            return
        }
        if (
            quickIsVagueLook(lowerText)
        ) {
            sayAnswer("At what?")
            return
        }

        val parts = splitMultiCommand(text)
        if (parts.size > 1) {
            val replies = mutableListOf<String>()
            for (part in parts) {
                val intent = IntentRules.classify(part)
                if (intent.intent == SpokenIntent.Other || intent.requiresCloud) continue
                val reply = runCatching { actions.run(part, intent) }.getOrNull() ?: continue
                replies += reply
                if (reply.endsWith("?")) break
            }
            if (replies.isNotEmpty()) {
                CrashLog.note(this, TAG, "multi-step: ${replies.size} in ${System.currentTimeMillis() - started}ms")
                val task = parts.any { closingFor(IntentRules.classify(it).intent) == ReplyEnding.TaskComplete }
                sayAnswer(
                    replies.joinToString(" "),
                    if (task) ReplyEnding.TaskComplete else ReplyEnding.None,
                )
                return
            }
        }

        // 1. Rules: the common commands are instant and free. A date word
        //    ("next week", "tomorrow") means the today-only actions are not
        //    enough, so those are allowed to go to the cloud. The commands
        //    that do not depend on the date stay local regardless.
        val lower = text.lowercase()
        val temporal = TEMPORAL_WORDS.any { lower.contains(it) }
        val quick = IntentRules.classify(text)
        val dateIndependentIntents = setOf(
            SpokenIntent.CheckSchedule,
            SpokenIntent.AddNote,
            SpokenIntent.ClientList,
            SpokenIntent.Unbilled,
            SpokenIntent.InvoiceStatus,
            SpokenIntent.NextJobForClient,
            SpokenIntent.TodayEarnings,
            // "run through today's jobs" contains a date word but is always
            // about today, so it must not be pushed to the cloud for it.
            SpokenIntent.DayWrapUp,
            // Unbilled visits are read locally; the draft call itself is
            // server-side and safe to attempt from the rule path.
            SpokenIntent.RaiseInvoice,
            SpokenIntent.AdjustCharge,
        )
        val dateIndependent = quick.intent in dateIndependentIntents
        val localTemporal = dateIndependent && temporal
        if ((!temporal || localTemporal) && IntentRules.isConfident(quick.intent) && !quick.requiresCloud) {
            CrashLog.note(
                this,
                TAG,
                "intent=rules:${quick.intent.wire} in ${System.currentTimeMillis() - started}ms",
            )
            // Only "invoice" made it a debt question: ask, don't guess.
            if (IntentRules.isInvoiceGuess(text, quick.intent)) {
                pendingInvoiceChoice = text
                lastTurnUnderstood = "unsure: asked which"
                sayAnswer("Do you want me to send their invoice, raise a new one, or check what they owe?")
                return
            }
            runIntent(text, quick)
            return
        }

        // 1.5 Semantic fallback: the rules are word-for-word, so British slang
        //     ("stick Simon down for a half day") slips past them. A weighted
        //     phrase match against a curated corpus routes the clear cases
        //     locally and instantly; anything ambiguous still goes to the
        //     cloud below.
        if (!quick.requiresCloud) {
            val routed = SemanticMatcher.classify(lower)
            val dateSafe = routed != null && (!temporal || routed.first in dateIndependentIntents)
            if (routed != null && dateSafe) {
                val score = "%.2f".format(routed.second)
                CrashLog.note(
                    this,
                    TAG,
                    "intent=semantic:${routed.first.wire} score=$score " +
                        "in ${System.currentTimeMillis() - started}ms",
                )
                runIntent(text, IntentResult(routed.first, quick.clientOrTopic, false))
                return
            }
        }

        // 1.7 The on-device model, before any network: it labels what the
        //     rules and the phrase matcher missed, and answers chat and
        //     business questions as a stream, speaking each sentence as soon
        //     as it is written. The cloud below is only for what this cannot
        //     do, and not used at all when online answers are switched off.
        // A general question ("when should I prune wisteria?") is answered from the web,
        // not guessed by a small model; anything about the business stays local.
        if (quick.intent == SpokenIntent.Other && !lowBattery && smallTalk(text) == null && generalQuestion(text)) {
            val web = runCatching {
                freeWeb.answer(text, SpokenIntent.Lookup, deep = webDeep(), onStatus = { _thinkingStatus.value = it })
            }.getOrNull()
            if (web != null) {
                CrashLog.note(this, TAG, "web answered in ${System.currentTimeMillis() - started}ms")
                sayAnswer(web)
                return
            }
        }

        // A greeting or thanks has a free canned reply further down; asking a
        // language model first cost seconds of silence for "hello".
        val chatterNow = quick.intent == SpokenIntent.Other && smallTalk(text) != null
        var localTried = false
        if (!quick.requiresCloud && !chatterNow && localBrainReady()) {
            localTried = true
            val understood = localIntent(text)
            if (understood != null && (!temporal || understood.intent in dateIndependentIntents)) {
                CrashLog.note(
                    this,
                    TAG,
                    "intent=local:${understood.intent.wire} in ${System.currentTimeMillis() - started}ms",
                )
                runIntent(text, understood)
                return
            }
            // Typed chat has no wait to protect: anything the rules and the
            // labeller did not take goes to the clever model, with the figures.
            // A factual question ("what is a cherry laurel?") is better answered by the
            // free Wikipedia lookup further down than by a model guessing offline.
            if (chatTurn && !_callActive.value && quick.intent == SpokenIntent.Other &&
                !looksLikeFactualQuestion(text)
            ) {
                if (answerSmart(text)) {
                    CrashLog.note(
                        this,
                        TAG,
                        "smart chat answered in ${System.currentTimeMillis() - started}ms",
                    )
                    return
                }
            }
            if (quick.intent == SpokenIntent.Other && looksLikeQuestion(text) &&
                !looksLikeFactualQuestion(text) && smallTalk(text) == null
            ) {
                if (answerLocally(text)) {
                    CrashLog.note(
                        this,
                        TAG,
                        "local answer streamed in ${System.currentTimeMillis() - started}ms",
                    )
                    return
                }
            }
        }

        // 2. Exactly one optional cloud call. The business snapshot is built
        //    only now, and only when a cloud call is actually allowed: a local
        //    answer never pays for the Room/DataStore reads.
        val cloudAllowed = cloudConversation && !lowBattery
        if (cloudAllowed) {
            val context = businessContext()
            // The function classifies and, for conversational turns, produces
            // the answer in the same response — so a sentence never costs two
            // requests and never waits for the removed local model.
            val reply = runCatching { cloud.ask(text, context, _turns.value.takeLast(6)) }
                .onFailure { CrashLog.note(this, TAG, "cloud failed: ${it.message}") }
                .getOrNull()

            if (reply != null) {
                if (reply.answer.isNotBlank()) {
                    CrashLog.note(
                        this,
                        TAG,
                        "cloud answered in ${System.currentTimeMillis() - started}ms",
                    )
                    sayAnswer(reply.answer)
                    return
                }
                val intent = reply.intent
                if (intent != null) {
                    CrashLog.note(
                        this,
                        TAG,
                        "intent=cloud:${intent.intent.wire} in ${System.currentTimeMillis() - started}ms",
                    )
                    if (intent.requiresCloud) {
                        say("I couldn't get an answer from the online service.")
                    } else {
                        runIntent(text, intent)
                    }
                    return
                }
            }
            CrashLog.note(this, TAG, "cloud unavailable; using the rules")
        } else {
            CrashLog.note(this, TAG, "online answers are off; using the rules")
        }

        // 3. Free fallback: the rules, then a short help line.
        //
        // If the cloud was asked and could not be reached, the words are
        // still worth keeping: a dictated quote in a dead zone is exactly
        // what the queue exists for. Small talk is excluded, and anything
        // this short cannot be a job description.
        val chatter = if (quick.intent == SpokenIntent.Other) smallTalk(text) else null
        val wordCount = text.split(Regex("\\s+")).count { it.isNotBlank() }
        val memo = if (
            cloudConversation &&
            chatter == null &&
            wordCount >= 4 &&
            (quick.requiresCloud || quick.intent == SpokenIntent.Other)
        ) {
            runCatching { PendingVoiceStore.enqueue(this@AssistantService, text) }
                .onFailure { CrashLog.note(this@AssistantService, TAG, "voice queue failed: ${it.message}") }
                .getOrNull()
        } else {
            null
        }

        // Free local thinking: a 0.5B model, loaded only when a turn reaches
        // this fallback and closed again after a minute idle. It can reason
        // about short questions; live facts still prefer the free web APIs.
        if (
            !localTried &&
            quick.intent == SpokenIntent.Other &&
            chatter == null &&
            memo == null &&
            !lowBattery &&
            localThinking &&
            LocalLlm.isInstalled(this) &&
            looksLikeQuestion(text) &&
            !looksLikeFactualQuestion(text)
        ) {
            val answer = withTimeoutOrNull(25_000) {
                localPrompts().let { prompts ->
                    LocalLlm.generate(this@AssistantService, { prompts.forModel(it) }, text)
                }
            }
            if (!answer.isNullOrBlank()) {
                val spoken = spokenLocalAnswer(answer, text)
                if (spoken.isNotBlank()) {
                    CrashLog.note(this, TAG, "local answer: $spoken".take(180))
                    sayAnswer(spoken)
                    return
                }
            }
        }

        if (quick.intent == SpokenIntent.Other && chatter == null && !looksLikeQuestion(text) &&
            text.split(Regex("\\s+")).size < 6
        ) {
            missesInARow++
            sayAnswer(VoiceLines.didntCatch(text, missesInARow, knownClientNames()))
            return
        }
        missesInARow = 0

        // Anything that looks like a general question gets a free Wikipedia/
        // instant-answer attempt before the help line. It is not an LLM, but it
        // covers facts, definitions and "how does X work" questions at no cost.
        if (
            (quick.intent == SpokenIntent.Other || quick.requiresCloud) &&
            chatter == null &&
            memo == null &&
            !lowBattery &&
            OnlineAsk.worthAsking(text)
        ) {
            // A question to the assistant ("have you changed it?") is not for the web.
            statusReply(text)?.let {
                sayAnswer(it)
                return
            }
            // A question naming a client is about the client, not the web.
            runCatching { actions.clientSummary(text) }.getOrNull()?.let { summary ->
                lastTurnUnderstood = "client summary"
                sayAnswer(summary)
                return
            }
            val web = freeWeb.answer(text, SpokenIntent.Lookup, deep = webDeep(), onStatus = { _thinkingStatus.value = it })
            if (web != null) {
                sayAnswer(web)
                return
            }
        }

        when {
            quick.requiresCloud -> say(
                when {
                    memo != null -> savedMemoLine(memo.clientName)
                    lowBattery ->
                        "Battery's running low, so I'm offline only. I can't look that up."
                    cloudConversation || webKeySet() ->
                        "I couldn't get an answer online just now. Check the signal and try again."
                    else -> "I can't look that up: there's no OpenRouter key and online answers are off in Settings."
                },
            )

            quick.intent == SpokenIntent.Other -> {
                say(
                    when {
                        chatter != null -> chatter
                        memo != null -> savedMemoLine(memo.clientName)
                        lowBattery ->
                            "Battery's running low, so I'm on the local answers only."
                        cloudConversation ->
                            "I couldn't reach the online service. Try again when you have signal."
                        // The full list of what it can do takes about 19 seconds to
                        // say; a sentence it did not follow gets one short line.
                        else -> VoiceLines.pick(
                            "Sorry, I didn't catch that one. Say it again, or say help for what I can do.",
                            "Sorry, I didn't follow that. Try it again, or say help.",
                        )
                    },
                )
            }

            else -> runIntent(text, quick)
        }
    }

    /** Spoken confirmation for a memo kept for the reconnect worker. */
    private fun savedMemoLine(clientName: String?): String =
        if (clientName != null) {
            "No signal, so I've saved that note for $clientName — I'll process it as soon as " +
                "we're back on data."
        } else {
            "No signal, so I've saved that — I'll process it as soon as we're back on data."
        }

    /** Carry out a local intent and speak its result. */
    /** "Have you changed it?", "is it done?": what was actually done, or what is waiting. */
    private fun statusReply(text: String): String? {
        if (!ChatClaims.asksIfDone(text)) return null
        actions.pendingChange()?.let { return "Not yet — I'm waiting for a yes: $it. Shall I go ahead?" }
        val last = AssistantMemory.lastChange
        val fresh = System.currentTimeMillis() - AssistantMemory.lastChangeAt < 30 * 60_000L
        return if (last != null && fresh) "Yes — that's done: $last." else "I haven't changed anything just now. What would you like changing?"
    }

    private suspend fun runIntent(text: String, intent: IntentResult) {
        statusReply(text)?.let {
            sayAnswer(it)
            return
        }
        lastTurnUnderstood = intent.intent.wire
        _thinkingStatus.value = "Looking that up…"
        // "What's happening with Louisa and George?" is about a client, not
        // the web: answer from the books.
        if (intent.intent == SpokenIntent.Lookup || intent.intent == SpokenIntent.Other) {
            val summary = runCatching { actions.clientSummary(text) }.getOrNull()
            if (summary != null) {
                lastTurnUnderstood = "client summary"
                sayAnswer(summary)
                return
            }
        }
        if (intent.intent == SpokenIntent.Weather || intent.intent == SpokenIntent.Lookup) {
            val lookedUp = freeWeb.answer(text, intent.intent, deep = webDeep(), onStatus = { _thinkingStatus.value = it })
            if (lookedUp != null) {
                sayAnswer(lookedUp)
            } else {
                sayAnswer(
                    if (intent.intent == SpokenIntent.Weather) {
                        "I couldn't reach the forecast. Check your connection."
                    } else {
                        "I couldn't find that online. Check your connection."
                    },
                )
            }
            return
        }
        if (intent.intent == SpokenIntent.Continue) {
            val next = actions.continueReadAll("go on")
            if (next != null) {
                sayAnswer(next)
            } else {
                sayAnswer(VoiceLines.pick("Go on.", "I'm listening.", "Right — what next?"))
            }
            return
        }
        val executed = runCatching { actions.run(text, intent) }
            .onFailure { CrashLog.note(this, TAG, "action failed: ${it.message}") }
            .getOrNull()
        CrashLog.note(this, TAG, "action reply: ${executed ?: "none"}")
        // After logged work, now and then, a word about how the day is going.
        val reaction = if (executed != null && !executed.contains('?') &&
            intent.intent in setOf(SpokenIntent.LogHours, SpokenIntent.MarkJobDone) && personaLength == PersonaLength.Normal
        ) {
            runCatching { workReaction() }.getOrNull()
        } else {
            null
        }
        sayAnswer(
            (executed ?: confirmationFor(intent)) + (reaction?.let { " $it" } ?: ""),
            if (reaction != null) ReplyEnding.None else closingFor(intent.intent),
        )
    }

    /**
     * Split a sentence into independent commands. "and then", "then", ";"
     * and — once punctuation is enabled — a full stop before a capital are
     * explicit. A plain "and" only splits when both sides look like a
     * command, so "Louisa and George" stays one client name.
     */
    private fun splitMultiCommand(text: String): List<String> {
        val strong = text.split(
            Regex(
                "\\b(?:and then|then)\\b|;|(?<=[.!?])\\s+(?=[A-Z])",
                RegexOption.IGNORE_CASE,
            ),
        )
            .map { it.trim() }
            .filter { it.isNotEmpty() }
        if (strong.size > 1) return strong

        val and = text.split(Regex("\\s+and\\s+", RegexOption.IGNORE_CASE))
            .map { it.trim() }
            .filter { it.isNotEmpty() }
        if (and.size in 2..3 && and.all { looksLikeCommand(it) }) return and
        return listOf(text)
    }

    private fun looksLikeCommand(part: String): Boolean {
        if (part.split(Regex("\\s+")).size < 2) return false
        val intent = IntentRules.classify(part)
        return intent.intent != SpokenIntent.Other && !intent.requiresCloud
    }

    /** "Undo", "undo that", "scratch that": reverse the last change. */
    private fun undoRequested(text: String): Boolean =
        Regex("^(undo|undo that|undo the last one|scratch that|revert that)[.!]?$")
            .matches(text.lowercase().trim())

    /** "Same again", "the usual": replay the previous command. */
    private fun sameAgainRequested(text: String): Boolean {
        val lower = text.lowercase().trim().trimEnd('.', '!', '?', ',')
        return lower in setOf(
            "same again", "same as last time", "do that again", "the usual",
            "same as before", "run that again",
        )
    }

    /** Completed work earns a check-in; a read-back or lookup does not. */
    private fun closingFor(intent: SpokenIntent): ReplyEnding = when (intent) {
        SpokenIntent.LogHours,
        SpokenIntent.MarkJobDone,
        SpokenIntent.AddNote,
        SpokenIntent.InvoiceEdit,
        SpokenIntent.AdjustCharge,
        SpokenIntent.RaiseInvoice,
        SpokenIntent.AddExpense,
        SpokenIntent.NextVisitNote,
        SpokenIntent.DayWrapUp,
        SpokenIntent.Quote,
        SpokenIntent.AddClient,
        SpokenIntent.BookJob,
        SpokenIntent.MoveJob,
        SpokenIntent.CancelJob,
        SpokenIntent.BackfillVisits,
        SpokenIntent.MarkPaid,
        SpokenIntent.UpdateClient,
        SpokenIntent.QuoteStatus,
        SpokenIntent.EnquiryStatus,
        SpokenIntent.AddJobTask,
        SpokenIntent.DeleteVisit,
        SpokenIntent.CreateQuote,
        -> ReplyEnding.TaskComplete
        else -> ReplyEnding.None
    }

    /** "That's all", "cheers", "no thanks": close the line rather than nudge. */
    private fun endConversationRequested(text: String): Boolean {
        val lower = text.lowercase().trim().trimEnd('.', '!', '?', ',')
        return lower in setOf(
            "that's all", "that is all", "that's everything", "that is everything",
            "that's it", "that is it", "nothing else", "no thanks", "no thank you",
            "we're done", "we are done", "i'm done", "i am done", "end call",
            "hang up", "bye", "goodbye", "good bye", "see you", "see ya",
            "speak later", "speak in a bit", "talk later", "good night", "goodnight",
            "cheers", "thanks", "thank you", "nice one",
        )
    }

    /** josh@… -> Josh; info@… is a business mailbox, not a person. */
    private fun firstNameFromEmail(email: String?): String? {
        val local = email?.substringBefore('@')?.lowercase()?.trim().orEmpty()
        if (local.isEmpty()) return null
        val generic = setOf(
            "info", "admin", "hello", "enquiries", "enquiry", "contact", "office",
            "sales", "accounts", "support", "mail", "team",
        )
        if (local in generic) return null
        val letters = Regex("[a-z]{2,}").find(local)?.value ?: return null
        return letters.replaceFirstChar { it.uppercase() }
    }

    private fun quickIsVagueLook(lower: String): Boolean =
        Regex("^(can you |could you )?(have a look|take a look|look|check|check that)[?.!]*$")
            .matches(lower.trim())

    private suspend fun localPrompts(): LocalBrain.Prompts {
        // Keep the 0.6B context tight: facts only. Old turns were making it
        // answer a previous weather question instead of the current one.
        val facts = runCatching { AssistantMemory.facts(this).map { it.text } }
            .getOrDefault(emptyList())
            .take(8)
        val now = java.time.ZonedDateTime.now()
        val clock = now.format(java.time.format.DateTimeFormatter.ofPattern("EEEE d MMMM, HH:mm"))
        // The small model needs the services and patch spelled out; without
        // this it answers like a generic assistant when asked about the work.
        val profile = runCatching { ServiceLocator.crmRepository.getSettings() }
            .getOrNull()
            ?.businessProfile
            ?.takeIf { it.isNotBlank() }
            ?: BusinessBrain.load(this)
        val profileLine = profile
            ?.replace(Regex("\\s+"), " ")
            ?.take(700)
            .orEmpty()
        val full = """
            You are ${VoiceLines.OWNER_NAME}'s personal secretary for a UK gardening business, speaking
            on the phone. Be calm, warm and efficient, like a good British secretary.
            Use contractions and everyday British phrasing. Answer only the question
            in one or two short spoken sentences, then offer a useful next step if it
            helps. Never repeat or restate the question first. Vary your opening words
            between turns; never sound like a script.
            You can help with the diary, the next job, logging hours, marking work done,
            client notes, invoices, who owes money, unbilled work, takings, running costs,
            profit, business health, and the services and areas the business covers.
            Never call yourself an AI, voice assistant, chatbot, model or assistant
            programme. If asked how you are, answer like a person and ask how his day
            is going. Address him as ${VoiceLines.OWNER_NAME} occasionally, not in every sentence.
            If you do not know, say so briefly and suggest what would help.
            It is $clock. Business facts: ${facts.joinToString("; ").ifBlank { "a UK gardening business" }}
            Business profile: $profileLine
            ${runCatching { AssistantMemory.lastCall(this) }.getOrNull()?.let { "Last call: $it" } ?: ""}
            ${personalityInstruction()}
        """.trimIndent()
        val lean = LocalBrain.leanPrompt(
            owner = VoiceLines.OWNER_NAME,
            clock = clock,
            facts = facts,
            profile = profile.orEmpty(),
            style = personalityInstruction(),
        )
        return LocalBrain.Prompts(full, lean)
    }

    /**
     * Opening the chat with no call: load the clever model in the background so the
     * first typed question does not wait for it. It closes on the usual idle timer.
     */
    /** Pending release of the chat model after the Secretary screen was left. */
    private var chatReleaseJob: Job? = null

    /**
     * Left the Secretary screen with no call: free the chat model in a minute
     * unless the owner comes back. It holds the most memory of anything here.
     */
    fun scheduleChatRelease() {
        if (_callActive.value) return
        chatReleaseJob?.cancel()
        chatReleaseJob = scope.launch {
            delay(CHAT_RELEASE_MS)
            if (!_callActive.value && pendingChat.isEmpty() && !_thinking.value) {
                runCatching { LocalLlm.release() }
                CrashLog.note(this@AssistantService, TAG, "chat model released after leaving the Secretary")
            }
        }
    }

    fun warmChat() {
        chatReleaseJob?.cancel()
        if (_callActive.value || !localThinking || lowBattery) return
        if (!LocalLlm.isInstalled(this, LlmModel.Large)) return
        scope.launch {
            runCatching { speech.releaseIdle() }
            val started = System.currentTimeMillis()
            runCatching { LocalLlm.warm(this@AssistantService, smart = true) }
            CrashLog.note(this@AssistantService, TAG, "chat model warmed in ${System.currentTimeMillis() - started} ms")
        }
    }

    private fun localBrainReady(): Boolean =
        localThinking && !lowBattery && LocalLlm.isInstalled(this)

    /** What the on-device model makes of a sentence the rules missed, or null. */
    private suspend fun localIntent(text: String): IntentResult? {
        val names = runCatching { ServiceLocator.crmRepository.observeClients().first() }
            .getOrDefault(emptyList())
            .map { it.name }
        val reply = withTimeoutOrNull(12_000) {
            LocalLlm.generate(
                this@AssistantService,
                { model -> LocalBrain.intentPrompt(names, lean = model.leanPrompts) },
                text,
                maxTokens = 20,
                temperature = 0.1,
                // Typed chat labels with the clever model, already warm from opening the
                // screen, so the answer that follows does not wait for a model swap.
                smart = chatTurn && !_callActive.value,
            )
        }
        CrashLog.note(this, TAG, "local label: ${reply?.take(60)}")
        return reply?.let { LocalBrain.parseIntent(it, text, names) }
    }

    /**
     * Answer from the on-device model, speaking whatever sentences are ready
     * while it keeps writing. Returns false when nothing was said, so the
     * caller can fall through to the next option.
     */
    private suspend fun answerLocally(question: String): Boolean {
        val prompts = localPrompts()
        val cap = if (personaLength == PersonaLength.Short) 1 else 2
        val sentences = Channel<String>(Channel.UNLIMITED)
        val said = StringBuilder()
        coroutineScope {
            val talker = launch {
                while (true) {
                    val first = sentences.receiveCatching().getOrNull() ?: break
                    val batch = StringBuilder(first)
                    while (true) {
                        val more = sentences.tryReceive().getOrNull() ?: break
                        batch.append(' ').append(more)
                    }
                    if (said.isNotEmpty()) said.append(' ')
                    said.append(batch)
                    say(batch.toString())
                }
            }
            val stream = SpeechStream()
            var sent = 0
            fun offer(sentence: String) {
                if (sent >= cap || sentence.isBlank() || echoesQuestion(sentence, question)) return
                sent++
                sentences.trySend(sentence)
            }
            withTimeoutOrNull(25_000) {
                try {
                    LocalLlm.stream(this@AssistantService, { prompts.forModel(it) }, question)
                        .takeWhile { chunk ->
                            stream.push(chunk).forEach(::offer)
                            sent < cap
                        }
                        .collect { }
                } catch (cancelled: kotlinx.coroutines.CancellationException) {
                    throw cancelled
                } catch (error: Exception) {
                    CrashLog.note(this@AssistantService, TAG, "local stream failed: ${error.message}")
                }
            }
            stream.finish()?.let(::offer)
            sentences.close()
            talker.join()
        }
        if (said.isNotEmpty()) AssistantMemory.lastSpokenReply = said.toString()
        return said.isNotEmpty()
    }

    /**
     * Answer a typed message with the larger model and a short summary of the
     * business, as one reply. Returns false when no model could answer, so the
     * caller falls through to the other options.
     */
    private suspend fun answerSmart(question: String): Boolean {
        _thinkingStatus.value = "Thinking it through…"
        // With no call open the listening models are not needed; put them away so
        // the clever model has the memory it needs.
        if (!_callActive.value) runCatching { speech.releaseIdle() }
        val data = chatSnapshotData()
        // The message being answered is already the last turn; the ones before it are the conversation.
        val recent = _turns.value.dropLast(1).takeLast(6).map { it.fromUser to it.text }
        val snapshot = ChatSnapshot.format(data, question, recent.joinToString(" ") { it.second })
        val facts = runCatching {
            MemoryRecall.pick(AssistantMemory.facts(this).map { it.text }, question, recent.map { it.second })
        }.getOrDefault(emptyList())
        val system = ChatBrain.system(
            owner = VoiceLines.OWNER_NAME,
            snapshot = snapshot,
            remembered = facts,
            style = personalityInstruction(),
            recent = recent,
        )
        val raw = StringBuilder()
        withTimeoutOrNull(CHAT_TIMEOUT_MS) {
            try {
                LocalLlm.stream(this@AssistantService, { system }, question, maxTokens = 200, smart = true)
                    .collect { raw.append(it) }
            } catch (cancelled: kotlinx.coroutines.CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                CrashLog.note(this@AssistantService, TAG, "smart chat failed: ${error.message}")
            }
        }
        var reply = ChatBrain.tidy(raw.toString())
        if (reply.isBlank()) return false
        // The chat model can only talk; it cannot change anything. If it says
        // it has (or will), that is untrue: say so plainly instead.
        if (ChatClaims.claimsAction(reply)) {
            CrashLog.note(this, TAG, "smart reply claimed an action; replaced: ${reply.take(120)}")
            reply = ChatClaims.HONEST
        }
        CrashLog.note(this, TAG, "smart reply: ${reply.take(160)}")
        say(reply)
        return true
    }

    private suspend fun chatSnapshotData(): ChatSnapshot.Data {
        val repository = ServiceLocator.crmRepository
        suspend fun <T> load(read: suspend () -> List<T>): List<T> = runCatching { read() }.getOrDefault(emptyList())
        return ChatSnapshot.Data(
            today = java.time.LocalDate.now(),
            clients = load { repository.observeClients().first() },
            jobs = load { repository.observeJobs().first() },
            visits = load { repository.observeVisits().first() },
            invoices = load { repository.observeInvoices().first() },
            quotes = load { repository.observeQuotes().first() },
            enquiries = load { repository.observeEnquiries().first() },
            monthlyRunningCosts = runCatching {
                repository.observeRunningCosts().first().monthlyRunningCosts()
            }.getOrDefault(0.0),
            chats = runCatching { AssistantMemory.archive(this@AssistantService) }.getOrDefault(emptyList()),
        )
    }

    /** The small model sometimes opens by asking the question back. */
    private fun echoesQuestion(sentence: String, question: String): Boolean {
        if (!sentence.trimEnd().endsWith("?")) return false
        val words = cleanWords(sentence)
        if (words.isEmpty()) return false
        return words.count { it in cleanWords(question) }.toDouble() / words.size >= 0.6
    }

    private fun spokenLocalAnswer(text: String, question: String): String {
        val clean = text
            .replace(Regex("<\\|[^>]*\\|>"), "")
            .replace("\n", " ")
            .trim()
        val questionWords = cleanWords(question)
        val sentences = clean.split(Regex("(?<=[.!?])\\s+"))
            .filter { it.isNotBlank() }
            .filterNot { sentence ->
                // The 0.6B model sometimes opens by repeating the question.
                // Spoken back, that sounds like it is stalling.
                if (!sentence.trimEnd().endsWith("?")) return@filterNot false
                val words = cleanWords(sentence)
                if (words.isEmpty()) return@filterNot false
                words.count { it in questionWords }.toDouble() / words.size >= 0.6
            }
            .take(2)
            .joinToString(" ")
        return sentences.take(360)
    }

    private fun cleanWords(value: String): Set<String> = value.lowercase()
        .replace(Regex("[^a-z0-9 ]"), " ")
        .split(Regex("\\s+"))
        .filter { it.length > 2 && it !in setOf("the", "and", "you", "can", "what", "with", "for") }
        .toSet()

    /** Weather/facts should go to the web APIs rather than a 0.5B model. */
    private fun looksLikeFactualQuestion(text: String): Boolean {
        val lower = text.lowercase()
        if (
            listOf(
                "chance", "likely", "will it", "do you think", "should i",
                "this winter", "this year", "next year",
            ).any { lower.contains(it) }
        ) {
            return false
        }
        return listOf("weather", "forecast", "who is", "what is", "where is", "how tall").any {
            lower.contains(it)
        }
    }

    /** A general question, as opposed to a command or a fragment. */
    private fun personalityInstruction(): String {
        val tone = when (personaTone) {
            PersonaTone.Warm -> "Speak warmly, with contractions and a little humanity."
            PersonaTone.Brisk -> "Be brisk and efficient; no filler or small talk."
        }
        val humour = when (personaHumour) {
            PersonaHumour.Low -> "No jokes or banter."
            PersonaHumour.Normal -> "A dry aside is fine occasionally."
            PersonaHumour.High -> "A playful, lightly teasing tone is welcome."
        }
        val length = when (personaLength) {
            PersonaLength.Short -> "Keep answers to one short sentence."
            PersonaLength.Normal -> "Keep answers to one or two short sentences."
        }
        return "$tone $humour $length"
    }

    /**
     * A how/when/why question about the world, not the business: no business words
     * and no client's name. Those are answered from the web.
     */
    private suspend fun generalQuestion(text: String): Boolean {
        if (!looksLikeQuestion(text)) return false
        val lower = text.lowercase()
        if (BUSINESS_WORDS.any { Regex("\\b$it\\b").containsMatchIn(lower) }) return false
        // A request to the assistant, not a question about the world: "can you add a note…".
        if (Regex("^(can|could|will|would) you\\b").containsMatchIn(lower) &&
            !Regex("^(can|could) you (grow|plant|prune|cut|move|split|feed|mow|sow|transplant|use|put)\\b").containsMatchIn(lower)
        ) return false
        // About the owner's own past work: "when did I last…", "have I ever…".
        if (Regex("\\b(did i|have i|did we|have we|i've|we've|when was|how often)\\b").containsMatchIn(lower)) return false
        val names = runCatching {
            ServiceLocator.crmRepository.observeClients().first()
                .flatMap { it.name.lowercase().split(Regex("[^a-z']+")) }
                .filter { it.length >= 3 && it !in setOf("mrs", "mr", "miss", "the", "and", "ltd") }
                .toSet()
        }.getOrDefault(emptySet())
        val words = lower.split(Regex("[^a-z']+")).map { it.removeSuffix("'s").removeSuffix("s") }
        return words.none { it in names || "${it}s" in names }
    }

    /** Whether OpenRouter is set up, so web answers are available whatever the online setting. */
    private suspend fun webKeySet(): Boolean =
        runCatching { AssistantPreferences.openRouterKeyFlow(this).first().isNotBlank() }.getOrDefault(false)

    private fun looksLikeQuestion(text: String): Boolean {
        val lower = text.lowercase().trim()
        return Regex(
            "^(who|what|when|where|why|how|which|is|are|does|do|can|could|" +
                "tell|say|give|have|has|will|would|should)\\b",
        )
            .containsMatchIn(lower) && lower.split(Regex("\\s+")).size >= 3
    }

    /** "I'm running late" / "20 minutes late" -> delay in minutes. */
    private fun runningLateMinutes(text: String): Int? {
        val lower = text.lowercase()
        if (!lower.contains("running late") && !lower.contains("late for")) return null
        val parsed = Regex("(\\d+)\\s*(?:minutes?|mins?)").find(lower)
            ?.groupValues?.get(1)?.toIntOrNull()
        return (parsed ?: 15).coerceIn(5, 120)
    }

    /** Open a ready-to-send WhatsApp apology to the next booked client. */
    private suspend fun openRunningLateWhatsApp(minutes: Int): String = runCatching {
        val repository = ServiceLocator.crmRepository
        val now = java.time.Instant.now()
        val jobs = repository.observeJobs().first()
            .filter { it.status == "scheduled" }
            .mapNotNull { job ->
                runCatching { java.time.Instant.parse(job.startsAt) }.getOrNull()?.let { job to it }
            }
            .filter { (_, starts) -> !starts.isBefore(now) }
            .sortedBy { (_, starts) -> starts }
        val next = jobs.firstOrNull() ?: return@runCatching "Nothing else is booked."
        val clients = repository.observeClients().first()
        val client = clients.firstOrNull { it.id == next.first.clientId }
            ?: return@runCatching "That job's client is missing."
        val phone = client.phone?.takeIf { it.isNotBlank() }
            ?: return@runCatching "I have no mobile number for ${client.name}."
        val firstName = client.name.substringBefore(' ')
        val message = "Hi $firstName, running about $minutes minutes late — see you shortly. " +
            "Thanks, ${VoiceLines.OWNER_NAME}."
        val intent = Messaging.whatsappIntent(phone, message)
            ?: return@runCatching "I couldn't open WhatsApp for ${client.name}."
        val result = OpenFromCall.open(
            this, intent, "Running late: WhatsApp ${client.name}", "Tap to send: \"$message\"", WHATSAPP_NOTIFICATION_ID,
        )
        CrashLog.note(this, TAG, "running-late WhatsApp: $result")
        OpenFromCall.spoken(result, "for ${client.name}")
    }.getOrElse { "I couldn't open that message: ${it.message ?: "unknown error"}." }

    /** "Message Louisa on WhatsApp" -> Louisa; null for "send it on WhatsApp". */
    private fun whatsAppRecipient(text: String): String? {
        val lower = text.lowercase().trim().trimEnd('.', '!', '?', ',')
        if (lower.startsWith("send it") || lower.startsWith("send that")) return null
        val match = Regex(
            "^(?:send (?:a )?(?:whatsapp|message|text) to|whatsapp|message|text)\\s+(.+?)(?:\\s+on\\s+whatsapp)?$",
        ).find(lower) ?: return null
        val name = match.groupValues[1]
            .removeSuffix(" on whatsapp")
            .trim()
        if (name.isBlank() || name in setOf("it", "that", "this", "me", "him", "her")) return null
        return name
    }

    /** "Hang on", "one sec": keep the line open without treating it as a command. */
    private fun waitRequested(text: String): Boolean {
        val lower = text.lowercase().trim().trimEnd('.', '!', '?', ',')
        return lower in setOf(
            "hang on", "hang on a sec", "hang on a second", "hold on", "hold on a sec",
            "one sec", "one second", "just a sec", "just a second", "wait", "wait a sec",
            "wait a second", "give me a sec", "give me a second", "two secs", "back in a sec",
        )
    }

    /** "Say again", "repeat that", "pardon": replay the last sentence. */
    private fun repeatRequested(text: String): Boolean {
        val lower = text.lowercase().trim().trimEnd('.', '!', '?', ',')
        return lower in setOf(
            "say again", "say that again", "repeat that", "repeat it", "repeat",
            "what was that", "didn't catch that", "didnt catch that", "come again",
            "pardon", "say that again please",
        ) || lower.contains("didn't catch") || lower.contains("didnt catch")
    }

    /** A few free replies so greetings are not answered with a help list. */
    private fun smallTalk(text: String): String? {
        // Punctuated input ("No thanks.") must still match the plain forms.
        val lower = text.lowercase().trim().trimEnd('.', '!', '?', ',')
        return when {
            Regex("^(hi|hello|hey|morning|afternoon|evening|good morning|good afternoon|good evening)\\b")
                .containsMatchIn(lower) -> when {
                lower.contains("morning") -> VoiceLines.pick(
                    "Morning, ${VoiceLines.OWNER_NAME} — what's first?",
                    "Morning. Right, what are we doing?",
                    "Morning — what's next on the list?",
                )
                lower.contains("afternoon") -> VoiceLines.pick(
                    "Afternoon, ${VoiceLines.OWNER_NAME} — what's next?",
                    "Afternoon. Go on then.",
                    "Hey — afternoon. What do you need?",
                )
                lower.contains("evening") -> VoiceLines.pick(
                    "Evening, ${VoiceLines.OWNER_NAME} — what's left to do?",
                    "Evening. What can I do for you?",
                    "Hi — evening. Go on.",
                )
                else -> VoiceLines.pick(
                    "Hello ${VoiceLines.OWNER_NAME} — what do you need?",
                    "Hey — go on then.",
                    "Hi. What are we doing?",
                    "Alright, ${VoiceLines.OWNER_NAME}. What's next?",
                    "Hey up — what can I do?",
                )
            }
            Regex(
                "\\b(you alright|you ok|you good|how's it going|hows it going|how are you|" +
                    "how are you doing|how do you feel)\\b",
            ).containsMatchIn(lower) -> VoiceLines.pick(
                "All good, thanks. How's your day going?",
                "Can't grumble — how are you keeping?",
                "Not bad at all. Busy one for you?",
                "Champion, thanks. What's next?",
                "Yeah, keeping busy. How about you?",
                "Can't complain. What are we up to?",
            )
            lower in setOf("you there", "are you there", "you awake", "you listening") ->
                VoiceLines.pick(
                    "Here. What do you need?",
                    "Yep, listening.",
                    "Still here — go on.",
                )
            Regex(
                "^(what are you up to|what are you doing|what's happening|whats happening)\\b",
            ).containsMatchIn(lower) -> VoiceLines.pick(
                "Just keeping an eye on the diary. What do you need?",
                "Not much — waiting on you. What's next?",
                "Same as ever. What can I do?",
            )
            Regex(
                "^(good|not bad|i'm good|im good|fine|okay|ok|grand|not too bad|" +
                    "can't complain|cant complain)\\b",
            ).containsMatchIn(lower) -> VoiceLines.pick(
                "Glad to hear it. What's next?",
                "Good stuff. What are we doing?",
                "Nice. Right, where are we off to?",
                "Grand. What do you need?",
            )
            lower in setOf(
                "no", "no thanks", "nothing", "that's all", "thats all", "all done",
                "we're done", "were done", "finished", "no thank you", "nothing else",
            ) -> VoiceLines.pick(
                "Right, I'll leave you to it.",
                "No worries — give us a shout if you need anything.",
                "Fair enough. I'll be here.",
                "All right, ${VoiceLines.OWNER_NAME}. Catch you in a bit.",
            )
            lower in setOf(
                "bye", "goodbye", "night", "good night", "see you", "speak later",
                "that's me done", "thats me done",
            ) -> VoiceLines.pick(
                "Right — talk later, ${VoiceLines.OWNER_NAME}.",
                "Go on then — I'll be here.",
                "See you, ${VoiceLines.OWNER_NAME}. Safe drive.",
                "Take it easy. I'll be about.",
            )
            lower.contains("thank") || lower in setOf("ta", "nice one", "cheers") ->
                VoiceLines.pick(
                    "Any time.",
                    "No worries.",
                    "Ha — pleasure.",
                    "That's what I'm here for.",
                    "Any time, ${VoiceLines.OWNER_NAME}.",
                )
            // Everyday remarks a person would answer rather than act on.
            Regex("\\b(knackered|shattered|exhausted|so tired|i'm tired|im tired|long day|hard day|tough day)\\b")
                .containsMatchIn(lower) -> VoiceLines.pick(
                "Sounds like a long one. Say \"wrap up today\" and I'll log the lot for you.",
                "I bet. Tell me to wrap up today and you can call it a day.",
                "Fair play — you've earned a sit down.",
            )
            Regex("\\b(freezing|so cold|baltic|it's cold|its cold|soaked|chucking it down|pouring|boiling|roasting|scorching)\\b")
                .containsMatchIn(lower) -> VoiceLines.pick(
                "Rather you than me. Ask me about tomorrow's weather if you want to plan round it.",
                "Ah, not ideal for it. Hope tomorrow's kinder.",
                "Hope you've got a flask on the go.",
            )
            Regex("^(sorry|my bad|oops|whoops)\\b").containsMatchIn(lower) -> VoiceLines.pick(
                "No worries at all.",
                "Don't worry about it.",
                "All good — go on.",
            )
            Regex("\\b(good job|well done|nice work|you're a star|youre a star|legend|brilliant|perfect|spot on|lovely)\\b")
                .containsMatchIn(lower) && lower.split(Regex("\\s+")).size <= 5 -> VoiceLines.pick(
                "Ha, cheers.",
                "Happy to help.",
                "Anytime — what's next?",
                "Glad that's sorted.",
            )
            Regex("^(ha|haha|hahaha|lol|heh)\\b").containsMatchIn(lower) -> VoiceLines.pick(
                "Ha!",
                "Glad something's funny today.",
                "Ha — right, what's next?",
            )
            Regex("^(what time is it|what's the time|whats the time|time please)\\b").containsMatchIn(lower) ->
                "It's ${java.time.LocalTime.now().format(java.time.format.DateTimeFormatter.ofPattern("h:mm a", java.util.Locale.UK)).lowercase()}."
            Regex("^(what day is it|what's the date|whats the date|what's today's date|what date is it)\\b").containsMatchIn(lower) ->
                "It's ${java.time.LocalDate.now().format(java.time.format.DateTimeFormatter.ofPattern("EEEE d MMMM", java.util.Locale.UK))}."
            lower.contains("what can you do") || lower == "help" -> HELP_TEXT
            lower.contains("busy") && lower.split(Regex("\\s+")).size <= 4 ->
                VoiceLines.pick(
                    "Busy enough. What's next?",
                    "Busy one, aye. What do you need?",
                    "Flat out, same as you I expect. What's next?",
                    "Keeping going. What do you need?",
                )
            else -> null
        }
    }

    private suspend fun goodbyeNudge(): GoodbyeNudge.Nudge? {
        val repository = ServiceLocator.crmRepository
        return GoodbyeNudge.pick(
            jobs = repository.observeJobs().first(),
            invoices = repository.observeInvoices().first(),
            clients = repository.observeClients().first(),
            now = java.time.Instant.now(),
        )
    }

    /** They said yes at the door: do it, then let them go (or start the run-through). */
    private suspend fun actOnNudge(nudge: GoodbyeNudge.Nudge) {
        when (nudge) {
            is GoodbyeNudge.Nudge.Unmarked -> sayAnswer(actions.startWrapUp())
            is GoodbyeNudge.Nudge.Overdue -> {
                val result = reviewInvoiceSend(nudge.invoiceId, nudge.reminderMessage)
                CrashLog.note(this, TAG, "nudge reminder: ${result.take(60)}")
                sayAndEnd("$result ${VoiceLines.signOff()}")
            }
        }
    }

    /** "That's three today", "Last one today", from what is now on the books. */
    private suspend fun workReaction(): String? {
        val repository = ServiceLocator.crmRepository
        val today = java.time.LocalDate.now()
        val weekStart = today.with(java.time.DayOfWeek.MONDAY)
        val visits = repository.observeVisits().first().filter { !it.missed }
        val visitsToday = visits.count { it.visitDate == today.toString() }
        val weekTakings = visits.filter { v ->
            uk.co.jwgardenservices.crm.domain.parseDate(v.visitDate)?.let { !it.isBefore(weekStart) && !it.isAfter(today) } == true
        }.sumOf { it.amount }
        val now = java.time.Instant.now()
        val jobsLeft = repository.observeJobs().first().count { job ->
            job.status == "scheduled" &&
                uk.co.jwgardenservices.crm.domain.parseTimestamp(job.startsAt)?.let {
                    it.isAfter(now) && it.atZone(java.time.ZoneId.systemDefault()).toLocalDate() == today
                } == true
        }
        return VoiceLines.afterWork(visitsToday, jobsLeft, weekTakings)
    }

    /** The business snapshot handed to the local and cloud models. */
    private suspend fun businessContext(): String {
        val facts = runCatching { AssistantMemory.facts(this).map { it.text } }.getOrDefault(emptyList())
        val base = assistantContext.snapshot(facts, _turns.value.takeLast(8))
        val last = runCatching { AssistantMemory.lastCall(this) }.getOrNull()
        return if (last.isNullOrBlank()) base else "$base\nLast call: $last"
    }

    /**
     * "Remember …", "forget …", "what do you remember?". Handled before the
     * intent classifier so it works even with no GGUF installed.
     */
    /** Typed chat can wait for pages to be read; a call gets the best snippet straight away. */
    private fun webDeep(): Boolean {
        val deep = chatTurn && !_callActive.value
        // Reading pages ends with the clever model; give it the room the listening models hold.
        if (deep) runCatching { speech.releaseIdle() }
        return deep
    }

    /** A price from the supplier price list, or null to let the rest of the pipeline answer. */
    private suspend fun priceAnswer(text: String): String? {
        // "Add 8 oak sleepers to the Smith quote": priced from the list plus the markup, confirmed first.
        if (uk.co.jwgardenservices.crm.domain.QuoteMaterials.parse(text) != null) {
            val list = uk.co.jwgardenservices.crm.data.prices.PriceList.usable(this)
            val markup = AssistantPreferences.materialsMarkupFlow(this).first().toDouble()
            actions.addMaterialsToQuote(text, list.items, markup) { item, lastSearch ->
                if (lastSearch) {
                    freeWeb.lastOffers.second.firstOrNull()
                } else if (lowBattery) {
                    null
                } else {
                    runCatching { freeWeb.cheapestOffer(item, deep = webDeep(), onStatus = { _thinkingStatus.value = it }) }.getOrNull()
                }
            }?.let { return it }
        }
        // "How much bark for 20 square metres at 7.5 cm?": quantities and cost from the price list.
        uk.co.jwgardenservices.crm.domain.Materials.parse(text)?.let { request ->
            val estimate = uk.co.jwgardenservices.crm.domain.Materials.estimate(request)
            val list = uk.co.jwgardenservices.crm.data.prices.PriceList.usable(this)
            val options = uk.co.jwgardenservices.crm.domain.Materials.options(estimate, list.items)
            val checked = if (list.items.isEmpty()) null else java.time.format.DateTimeFormatter.ofPattern("d MMMM", java.util.Locale.UK)
                .format(java.time.Instant.ofEpochMilli(list.finishedAt).atZone(java.time.ZoneId.systemDefault()))
            return uk.co.jwgardenservices.crm.domain.Materials.answer(estimate, options, list.supplier, checked)
        }
        // "Find me the best price for laurel hedging": the supplier list and the web together.
        uk.co.jwgardenservices.crm.data.prices.PriceList.shoppingFor(text)?.let { item ->
            val list = uk.co.jwgardenservices.crm.data.prices.PriceList.usable(this)
            val local = if (list.items.isEmpty()) null else uk.co.jwgardenservices.crm.data.prices.PriceList.answer(list, item)
            val web = if (lowBattery) null else runCatching {
                freeWeb.shopping(item, deep = webDeep(), onStatus = { _thinkingStatus.value = it })
            }.getOrNull()
            val parts = listOfNotNull(local, web)
            return if (parts.isEmpty()) "I couldn't find prices for $item just now. Check the connection and try again." else parts.joinToString("\n\n")
        }
        val material = uk.co.jwgardenservices.crm.data.prices.PriceList.materialAsked(text) ?: return null
        val list = uk.co.jwgardenservices.crm.data.prices.PriceList.usable(this)
        if (list.items.isEmpty()) {
            // Only claim it when the words look like a material, not a sum.
            if (material.none { it.isLetter() }) return null
            return "I haven't got the supplier price list yet. It builds itself from Country Supplies " +
                "the next time the phone is on Wi-Fi, or tap Check now on the Price list card in Business."
        }
        return uk.co.jwgardenservices.crm.data.prices.PriceList.answer(list, material)
    }

    private suspend fun memoryCommand(text: String): String? {
        val lower = text.lowercase().trim()
        MemoryRecall.recallTopic(text)?.let { topic ->
            val all = AssistantMemory.facts(this).map { it.text }
            val found = MemoryRecall.about(all, topic)
            return if (found.isEmpty()) "I don't have anything noted about $topic."
            else "About $topic: " + found.joinToString("; ") + "."
        }
        if (lower.contains("what do you remember") ||
            lower.contains("what have you remembered") ||
            lower == "what do you know"
        ) {
            val facts = AssistantMemory.facts(this)
            if (facts.isEmpty()) return "I haven't been told anything to remember yet."
            // The newest ten; the full list is in Settings.
            val newest = facts.takeLast(10).joinToString("; ") { it.text }
            val more = facts.size - 10
            return "I remember: $newest." + if (more > 0) " And $more older notes, all listed in Settings." else ""
        }
        if (lower.startsWith("forget everything") ||
            lower == "forget it all" ||
            lower == "forget all of it"
        ) {
            AssistantMemory.forgetEverything(this)
            return "Done. My memory is empty."
        }
        MemoryRecall.noteIn(text)?.let { fact ->
            val added = AssistantMemory.remember(this, fact)
            return if (added) "I'll remember that." else "I already had that one."
        }
        Regex(
            "^\\s*(?:please\\s+)?forget(?:\\s+that)?\\s+(.+)$",
            RegexOption.IGNORE_CASE,
        ).find(text)?.let { match ->
            val needle = match.groupValues[1].trim()
            if (needle.isBlank()) return null
            val removed = AssistantMemory.forget(this, needle)
            return when {
                removed == 0 -> "I don't have anything about that."
                removed == 1 -> "Forgotten."
                else -> "Forgotten $removed things."
            }
        }
        return null
    }

    override fun onDestroy() {
        unregisterTelephonyDefense()
        CrashLog.note(this, TAG, "service destroyed")
        _callActive.value = false
        callActiveNow = false
        callActiveNow = false
        _dialling.value = false
        _connectedAt.value = 0
        _muted.value = false
        _speakerOn.value = false
        pendingWhatsApp = null
        bluetoothDriving = false
        drivingMode = false
        TtsGain.boost = 1f
        audioRouteJob?.cancel()
        audioRouteJob = null
        ringback.stop()
        // The local model has its own idle close. Closing it here races a
        // load/generate that is still finishing and produced "Engine is not
        // initialized" after the call ended.
        abandonAudioFocus()
        releaseCallAudio()
        releaseCallWakeLock()
        runCatching { mediaSession?.release() }
        mediaSession = null
        scope.cancel()
        speaker.stopPlayback()
        cloudVoice?.close()
        cloudVoice = null
        // Kokoro is process-scoped too; leave it loaded. The recogniser is
        // process-scoped on purpose: close the microphone,
        // but leave the 190 MB model loaded for the next call.
        speech.stopListening()
        super.onDestroy()
    }

    /**
     * Ask for transient audio focus for one utterance. Transient focus is what
     * makes a ringing phone or the van's media pause us, rather than the
     * assistant talking over the call. Returns true when the request should be
     * released afterwards.
     */
    private fun requestAudioFocus(): Boolean {
        if (focusRequest != null) return false
        val manager = getSystemService(AudioManager::class.java) ?: return false
        audioManager = manager
        val granted = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val request = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT)
                .setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_ASSISTANT)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                        .build(),
                )
                .setWillPauseWhenDucked(true)
                .setOnAudioFocusChangeListener(focusListener)
                .build()
            focusRequest = request
            val result = manager.requestAudioFocus(request)
            // Leave no half-request behind: a refused focus must be retried
            // next time rather than remembered as held.
            if (result != AudioManager.AUDIOFOCUS_REQUEST_GRANTED) focusRequest = null
            result
        } else {
            @Suppress("DEPRECATION")
            manager.requestAudioFocus(
                focusListener,
                AudioManager.STREAM_MUSIC,
                AudioManager.AUDIOFOCUS_GAIN_TRANSIENT,
            )
        }
        return granted == AudioManager.AUDIOFOCUS_REQUEST_GRANTED
    }

    private fun abandonAudioFocus() {
        val manager = audioManager ?: return
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            focusRequest?.let { manager.abandonAudioFocusRequest(it) }
        } else {
            @Suppress("DEPRECATION")
            manager.abandonAudioFocus(focusListener)
        }
        focusRequest = null
        audioManager = null
    }

    /**
     * A foreground microphone service still lets the CPU doze on some OEMs.
     * Hold a partial wake lock for the call so the recogniser, ringback and
     * speech loop keep running with the screen off.
     */
    private fun acquireCallWakeLock() {
        if (callWakeLock?.isHeld == true) return
        val power = getSystemService(PowerManager::class.java) ?: return
        callWakeLock = runCatching {
            power.newWakeLock(
                PowerManager.PARTIAL_WAKE_LOCK,
                "FormAndFoliage:SecretaryCall",
            ).apply {
                setReferenceCounted(false)
                acquire(2 * 60 * 60 * 1000L)
            }
        }.getOrNull()
        CrashLog.note(this, TAG, "call wakelock=${callWakeLock?.isHeld == true}")
    }

    private fun releaseCallWakeLock() {
        callWakeLock?.let { lock ->
            runCatching { if (lock.isHeld) lock.release() }
            CrashLog.note(this, TAG, "call wakelock released")
        }
        callWakeLock = null
    }

    private fun startInForeground(text: String = LISTENING_TEXT) {
        val manager = getSystemService(NotificationManager::class.java)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                "Secretary microphone",
                NotificationManager.IMPORTANCE_LOW,
            ).apply { description = "Keeps Secretary listening" }
            manager.createNotificationChannel(channel)
        }

        ServiceCompat.startForeground(
            this,
            NOTIFICATION_ID,
            buildNotification(text),
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE
            } else {
                0
            },
        )
        foreground = true
    }

    /** Update the ongoing notification without taking the service down. */
    private fun setNotification(text: String) {
        if (!foreground) return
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
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setContentTitle("Form & Foliage")
            .setContentText(text)
            .setSmallIcon(R.drawable.ic_notification)
            .setOngoing(true)
            .setContentIntent(open)
            .build()
    }

    companion object {
        const val TAG = "AssistantService"

        /** Product-name hints for a vehicle kit when BluetoothClass is vague. */
        val CAR_NAMES = listOf(
            "MY CAR",
            "CAR AUDIO",
            "CAR KIT",
            "HANDSFREE",
            "HANDS-FREE",
            "VIVARO",
        )

        /** Names that identify earbuds even when their class looks like HFP. */
        val HEADPHONE_NAMES = listOf(
            "SOUNDPEATS",
            "EARBUD",
            "EARPHONE",
            "HEADPHONE",
            "HEADSET",
            "AIRPOD",
            "BUDS",
            "PODS",
            "Q40",
        )

        const val CHANNEL_ID = "assistant_mic"
        const val NOTIFICATION_ID = 41
        const val CALL_BUTTON_DOUBLE_MS = 900L

        /** Nemotron is ~660 MB resident; below this much free RAM it is unsafe. */
        const val NEMOTRON_MIN_FREE_MB = 1_200L

        /** Six seconds of silence earns one light nudge, twice at most. */
        const val SILENCE_PROMPT_MS = 6_000L
        val SILENCE_PROMPTS = arrayOf(
            "Take your time…",
            "No rush — just shout when you're ready.",
        )
        const val CHECKING_ONLINE = "Checking online rates."
        const val CALLING_TEXT = "Secretary is dialling…"
        const val LISTENING_TEXT = "Secretary is listening for your next command"
        const val CLOUD_TAG = "CloudRouter"

        /** A clever reply may take a while on a phone; chat has no caller waiting. */
        const val CHAT_TIMEOUT_MS = 120_000L
        /** A call with no words for this long is ended to save the battery. */
        const val IDLE_CALL_END_MS = 10 * 60_000L

        /** How long after a barge-in "stop" or "go on" still refers to it. */
        const val BARGE_FOLLOW_UP_MS = 8_000L

        /** How long after leaving the Secretary the chat model is freed. */
        const val CHAT_RELEASE_MS = 60_000L

        /** After a typed message, no "take your time" prompts for this long. */
        const val TYPED_QUIET_MS = 3 * 60_000L

        /** How long an answer waits for a filler mid-line to finish. */
        const val FILLER_FINISH_MS = 2_500L

        /** One "ready to send" notification at a time; a newer one replaces it. */
        const val WHATSAPP_NOTIFICATION_ID = 4210
        const val SEND_INVOICE_NOTIFICATION_ID = 4211

        /** How long "and tomorrow?" can still lean on the last question. */
        const val FOLLOW_UP_WINDOW_MS = 3 * 60_000L
        const val ACTION_CHAT_KEEPALIVE = "uk.co.jwgardenservices.crm.CHAT_KEEPALIVE"
        private val BUSINESS_WORDS = listOf(
            "invoice", "invoices", "owe", "owed", "owes", "owing", "paid", "pay", "bill", "billed", "quote", "quotes",
            "enquiry", "enquiries", "job", "jobs", "visit", "visits", "booked", "booking", "diary", "schedule",
            "calendar", "today", "tomorrow", "yesterday", "earn", "earned", "made", "profit", "money", "income",
            "hours", "customer", "customers", "client", "clients", "mileage", "remind", "reminder", "appointment",
            "remember", "rota", "week", "month", "year", "tax", "costs", "running",
        )
        const val HELP_TEXT = "I can log hours, check your diary, mark a job done, add a client " +
            "note, read out invoices and takings, tell you what the business costs and how " +
            "healthy it looks, answer what services and areas you cover, run through today's " +
            "jobs to wrap up the day, or undo the last change."
        val TEMPORAL_WORDS = listOf("week", "tomorrow", "month", "monday", "tuesday", "wednesday", "thursday", "friday", "saturday", "sunday")
        const val MAX_TURNS = 40

        /** True while a call is connected, for the background model release. */
        @Volatile
        var callActiveNow: Boolean = false

    }
}

/** Short spoken confirmation for a classified command. */
private fun confirmationFor(intent: IntentResult): String {
    val topic = intent.clientOrTopic.trim()
    return when (intent.intent) {
        SpokenIntent.LogHours ->
            if (topic.isEmpty()) {
                VoiceLines.pick("Hours logged.", "Logged.", "That's in.", "Right, hours logged.")
            } else {
                VoiceLines.pick(
                    "Logged your hours for $topic.",
                    "Logged $topic.",
                    "That's in for $topic.",
                    "Hours put down for $topic.",
                )
            }
        SpokenIntent.CheckSchedule -> "Checking your schedule."
        SpokenIntent.NextJob -> "Checking your next job."
        SpokenIntent.NextJobAddress -> "Checking where your next job is."
        SpokenIntent.MonthEarnings -> "Checking this month's earnings."
        SpokenIntent.HoursThisWeek -> "Checking your hours."
        SpokenIntent.ClientInfo -> "Looking up that client."
        SpokenIntent.LastVisit -> "Checking that client's last visit."
        SpokenIntent.BestClient -> "Checking your best client."
        SpokenIntent.AddNote ->
            if (topic.isEmpty()) {
                VoiceLines.pick("Adding that note.", "Noted.", "Right, adding that.")
            } else {
                VoiceLines.pick(
                    "Adding a note for $topic.",
                    "Noted for $topic.",
                    "Right, a note for $topic.",
                )
            }
        SpokenIntent.Unbilled -> "Checking what is waiting to be invoiced."
        SpokenIntent.ClientList -> "Reading out your clients."
        SpokenIntent.InvoiceStatus -> "Checking that invoice."
        SpokenIntent.InvoiceEdit ->
            VoiceLines.pick("Updating that invoice.", "Right, changing that invoice.")
        SpokenIntent.NextJobForClient ->
            if (topic.isEmpty()) "Checking that booking." else "Checking when $topic is next in."
        SpokenIntent.TodayEarnings -> "Checking today's takings."
        SpokenIntent.BusinessInfo -> "Checking the business profile."
        SpokenIntent.RunningCosts -> "Checking your running costs."
        SpokenIntent.Profit -> "Working out this month's profit."
        SpokenIntent.BreakEven -> "Working out what you need to cover."
        SpokenIntent.LeastProfitable -> "Checking which client earns least."
        SpokenIntent.ChaseFirst -> "Checking what to chase first."
        SpokenIntent.Health -> "Checking the business health."
        SpokenIntent.Help -> "Here is what I can do."
        SpokenIntent.DayWrapUp -> "Running through today's jobs."
        SpokenIntent.RaiseInvoice ->
            VoiceLines.pick("Drafting that invoice.", "Right, raising a draft.", "Putting that invoice together.")
        SpokenIntent.AdjustCharge ->
            VoiceLines.pick("Adjusting that visit.", "Right, changing that charge.")
        SpokenIntent.AddExpense ->
            VoiceLines.pick("Adding that to the account.", "Right, putting that cost in.")
        SpokenIntent.NextVisitNote ->
            VoiceLines.pick("Making a note of that.", "Right, noted for next time.")
        SpokenIntent.SayAgain -> "Repeating that."
        SpokenIntent.MarkJobDone ->
            if (topic.isEmpty()) {
                VoiceLines.pick("Marking that job done.", "Right, done.", "Closing that job off.")
            } else {
                VoiceLines.pick(
                    "Marking the job for $topic done.",
                    "Done for $topic.",
                    "Right, $topic is marked done.",
                )
            }
        SpokenIntent.CheckDebtors -> "Checking who owes you."
        SpokenIntent.WeeklyEarnings -> "Checking this week's earnings."
        SpokenIntent.Quote ->
            if (topic.isEmpty()) {
                VoiceLines.pick("Preparing your quote.", "Right, putting a quote together.")
            } else {
                VoiceLines.pick(
                    "Preparing a quote for $topic.",
                    "Right, a quote for $topic.",
                )
            }
        SpokenIntent.Continue -> "Go on."
        SpokenIntent.Weather -> "Checking the forecast."
        SpokenIntent.Lookup -> "Looking that up."
        SpokenIntent.AddClient -> "Adding that client."
        SpokenIntent.BookJob -> "Booking that in."
        SpokenIntent.MoveJob -> "Moving that booking."
        SpokenIntent.CancelJob -> "Cancelling that booking."
        SpokenIntent.BackfillVisits -> "Filling in those visits."
        SpokenIntent.MarkPaid -> "Marking that paid."
        SpokenIntent.UpdateClient -> "Updating that client."
        SpokenIntent.AddJobTask -> "Adding that to the checklist."
        SpokenIntent.DeleteVisit -> "Deleting that visit."
        SpokenIntent.CreateQuote -> "Drafting that quote."
        SpokenIntent.QuoteStatus -> "Updating that quote."
        SpokenIntent.EnquiryStatus -> "Updating that enquiry."
        SpokenIntent.Enquiries -> "Checking your enquiries."
        SpokenIntent.QuotesWaiting -> "Checking your quotes."
        SpokenIntent.UnloggedJobs -> "Checking what isn't logged yet."
        SpokenIntent.Other ->
            "I can log hours, check your diary, add a note, or tell you who owes you."
    }
}
