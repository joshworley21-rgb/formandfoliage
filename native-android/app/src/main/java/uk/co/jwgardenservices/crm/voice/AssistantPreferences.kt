package uk.co.jwgardenservices.crm.voice

import android.content.Context
import android.media.MediaRecorder
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.floatPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map

/**
 * Kokoro voice profiles exposed in the assistant settings.
 *
 * The speaker ids are positions in `kokoro-multi-lang-v1_0`'s 54-slot bank.
 * Ids 20–27 are the eight British English voices; the last slot is replaced
 * at load time with the cached Fable + George cab blend.
 */
/** How the assistant sounds, beyond the voice itself. */
enum class PersonaTone(val label: String) {
    Warm("Warm and chatty"),
    Brisk("Brisk and efficient"),
}

enum class PersonaHumour(val label: String) {
    Low("Straight"),
    Normal("A little dry"),
    High("Playful"),
}

enum class PersonaLength(val label: String) {
    Short("Keep it short"),
    Normal("Normal"),
}

enum class KokoroVoice(val speakerId: Int, val label: String) {
    BfAlice(20, "bf_alice — British female"),
    BfEmma(21, "bf_emma — British female"),
    BfIsabella(22, "bf_isabella — British female"),
    BfLily(23, "bf_lily — British female"),
    BmDaniel(24, "bm_daniel — British male"),
    BmFable(25, "bm_fable — British male"),
    BmGeorge(26, "bm_george — British male"),
    BmLewis(27, "bm_lewis — British male"),

    /** 0.70 × bm_fable + 0.30 × bm_george, written into slot 53 at load. */
    CabBlend(53, "Fable + George (Cab Blend)"),
    ;

    companion object {
        val DEFAULT = CabBlend
    }
}

/** OpenAI TTS voices supported by `voice-speak`. */
enum class OpenAiVoice(val id: String, val label: String) {
    Marin("marin", "Marin — natural, flagship"),
    Cedar("cedar", "Cedar — warm, grounded"),
    Fable("fable", "Fable — warm British"),
    Onyx("onyx", "Onyx — deep"),
    Nova("nova", "Nova — bright"),
    Alloy("alloy", "Alloy — neutral"),
    Echo("echo", "Echo — male"),
    Shimmer("shimmer", "Shimmer — female"),
    Sage("sage", "Sage — calm"),
    Coral("coral", "Coral — friendly"),
    Ash("ash", "Ash — dry"),
    ;

    companion object {
        val DEFAULT = Marin
    }
}

private val Context.assistantDataStore by preferencesDataStore(name = "assistant")
private val VOICE_KEY = stringPreferencesKey("kokoro_voice")
private val HIGH_QUALITY_KEY = booleanPreferencesKey("kokoro_high_quality")
private val SPEED_KEY = floatPreferencesKey("kokoro_speed")
private val ONLINE_VOICE_KEY = booleanPreferencesKey("online_voice")
private val OPENAI_VOICE_KEY = stringPreferencesKey("openai_voice")
private val PIPER_KEY = stringPreferencesKey("piper_voice")
private val MIC_SOURCE_KEY = stringPreferencesKey("mic_source")
private val PREFER_PHONE_MIC_KEY = booleanPreferencesKey("prefer_phone_mic")
private val DENOISE_KEY = booleanPreferencesKey("denoise")
private val PHONON_KEY = booleanPreferencesKey("phonon_enabled")
private val PICKUP_KEY = booleanPreferencesKey("pickup_greeting")
private val USED_KEY = booleanPreferencesKey("assistant_used")
private val LOCAL_THINKING_KEY = booleanPreferencesKey("local_thinking")
private val STEADY_VOICE_KEY = booleanPreferencesKey("steady_voice")
private val CONFIRM_CHANGES_KEY = booleanPreferencesKey("confirm_changes")
private val SAVE_AUDIO_KEY = booleanPreferencesKey("save_call_audio")
private val FINAL_PASS_KEY = stringPreferencesKey("final_pass")
private val PRONUNCIATION_KEY = stringPreferencesKey("pronunciation")
private val DRIVING_KEY = booleanPreferencesKey("driving_mode")
private val AUTO_DRIVING_KEY = booleanPreferencesKey("auto_driving_mode")
private val PERSONA_TONE_KEY = stringPreferencesKey("persona_tone")
private val PERSONA_HUMOUR_KEY = stringPreferencesKey("persona_humour")
private val PERSONA_LENGTH_KEY = stringPreferencesKey("persona_length")
private val PHONON_VOICE_KEY = stringPreferencesKey("phonon_voice")
private val PHONON_MODEL_KEY = stringPreferencesKey("phonon_model")
private val HF_TOKEN_KEY = stringPreferencesKey("hf_token")
private val OPENROUTER_KEY = stringPreferencesKey("openrouter_key")
private val MATERIALS_MARKUP_KEY = floatPreferencesKey("materials_markup")
private val ASR_ENGINE_KEY = stringPreferencesKey("asr_engine")
private val FOLLOW_UP_KEY = booleanPreferencesKey("follow_up")
private val OWNER_NAME_KEY = stringPreferencesKey("owner_name")
private val CUSTOM_VOICE_KEY = stringPreferencesKey("kokoro_custom_voice")

/** The on-device speech recogniser. Streaming is the default; Offline uses Parakeet or Whisper alone. */
enum class AsrEngine(val label: String) {
    Offline("Offline — Parakeet or Whisper, English (en)"),
    Nemotron("Nemotron — streaming, live words, English (en)"),
}

/**
 * Where the microphone audio comes from.
 *
 * VOICE_COMMUNICATION gives the platform echo canceller, which is what allows
 * barge-in but can cost recognition accuracy on some phones. VOICE_RECOGNITION
 * is the accuracy-first choice and disables barge-in so the assistant cannot
 * hear itself.
 */
enum class MicSource(val androidSource: Int, val label: String) {
    Communication(
        MediaRecorder.AudioSource.VOICE_COMMUNICATION,
        "Barge-in (may be silent on some phones)",
    ),
    Recognition(
        MediaRecorder.AudioSource.VOICE_RECOGNITION,
        "Best recognition (no barge-in)",
    ),
    Mic(
        MediaRecorder.AudioSource.MIC,
        "Raw microphone (no noise processing)",
    ),
    Phone(
        MediaRecorder.AudioSource.VOICE_RECOGNITION,
        "Phone mic fallback (headset if present)",
    ),
}

object AssistantPreferences {

    const val MIN_SPEED = 0.8f
    const val MAX_SPEED = 1.3f
    const val DEFAULT_SPEED = 1.0f

    fun voiceFlow(context: Context): Flow<KokoroVoice> = context.assistantDataStore.data.map { preferences ->
        KokoroVoice.entries.firstOrNull { it.name == preferences[VOICE_KEY] } ?: KokoroVoice.DEFAULT
    }

    suspend fun setVoice(context: Context, voice: KokoroVoice) {
        context.assistantDataStore.edit { preferences ->
            preferences[VOICE_KEY] = voice.name
        }
    }

    /** A single-speaker .bin from app storage, or blank for built-ins. */
    fun customKokoroVoiceFlow(context: Context): Flow<String> =
        context.assistantDataStore.data.map { it[CUSTOM_VOICE_KEY].orEmpty() }

    suspend fun setCustomKokoroVoice(context: Context, name: String?) {
        context.assistantDataStore.edit { it[CUSTOM_VOICE_KEY] = name?.trim().orEmpty() }
    }

    /** Optional fp32 model, downloaded separately; int8 is the default. */
    /** The fp32 Kokoro download was removed; int8 is the only fallback. */
    fun highQualityFlow(context: Context): Flow<Boolean> = kotlinx.coroutines.flow.flowOf(false)

    suspend fun setHighQuality(context: Context, enabled: Boolean) = Unit

    /** Kokoro's speaking rate: below 1.0 is slower, above 1.0 is brisker. */
    fun speedFlow(context: Context): Flow<Float> = context.assistantDataStore.data.map { preferences ->
        (preferences[SPEED_KEY] ?: DEFAULT_SPEED).coerceIn(MIN_SPEED, MAX_SPEED)
    }

    suspend fun setSpeed(context: Context, speed: Float) {
        context.assistantDataStore.edit { preferences ->
            preferences[SPEED_KEY] = speed.coerceIn(MIN_SPEED, MAX_SPEED)
        }
    }

    fun asrEngineFlow(context: Context): Flow<AsrEngine> = context.assistantDataStore.data.map { preferences ->
        // Nemotron is the default: it streams live words and is more accurate
        // on a Bluetooth headset. The offline recogniser is the automatic fallback.
        AsrEngine.entries.firstOrNull { it.name == preferences[ASR_ENGINE_KEY] } ?: AsrEngine.Nemotron
    }

    suspend fun setAsrEngine(context: Context, engine: AsrEngine) {
        context.assistantDataStore.edit { preferences ->
            preferences[ASR_ENGINE_KEY] = engine.name
        }
    }

    fun micSourceFlow(context: Context): Flow<MicSource> = context.assistantDataStore.data.map { preferences ->
        MicSource.entries.firstOrNull { it.name == preferences[MIC_SOURCE_KEY] }
            // Communication is silent on this Samsung (raw peak 0.00); Recognition
            // is the reliable default. Communication stays available for barge-in.
            ?: MicSource.Recognition
    }

    suspend fun setMicSource(context: Context, source: MicSource) {
        context.assistantDataStore.edit { preferences ->
            preferences[MIC_SOURCE_KEY] = source.name
        }
    }

    /**
     * Record from the phone's built-in VOICE_RECOGNITION mic while Bluetooth
     * carries the reply as normal media audio over A2DP, rather than opening a
     * narrowband HFP/SCO link. Off by default so a hands-free headset keeps
     * its HFP/SCO route; opt in when the headset's own mic is too quiet.
     */
    fun preferPhoneMicFlow(context: Context): Flow<Boolean> =
        context.assistantDataStore.data.map { preferences ->
            preferences[PREFER_PHONE_MIC_KEY] ?: false
        }

    /** Neural noise suppression ahead of the recogniser. Off until compared on a drive. */
    fun denoiseFlow(context: Context): Flow<Boolean> =
        context.assistantDataStore.data.map { it[DENOISE_KEY] ?: false }

    suspend fun setDenoise(context: Context, enabled: Boolean) {
        context.assistantDataStore.edit { it[DENOISE_KEY] = enabled }
    }

    suspend fun setPreferPhoneMic(context: Context, enabled: Boolean) {
        context.assistantDataStore.edit { preferences ->
            preferences[PREFER_PHONE_MIC_KEY] = enabled
        }
    }

    /**
     * Whether the downloaded Phonon 31m model should speak instead of
     * Kokoro/Piper. Off by default; enabling it is a deliberate quality and
     * speed choice because the model is downloaded separately.
     */
    fun phononFlow(context: Context): Flow<Boolean> = context.assistantDataStore.data.map { preferences ->
        preferences[PHONON_KEY] ?: false
    }

    suspend fun setPhonon(context: Context, enabled: Boolean) {
        context.assistantDataStore.edit { preferences ->
            preferences[PHONON_KEY] = enabled
        }
    }

    /**
     * The selected Phonon voice name. Catalogue voices use their enum name;
     * imported custom voices use the file name without `.safetensors`.
     */
    /** A Hugging Face read token, kept on this phone only, for models that need a login to download. */
    fun hfTokenFlow(context: Context): Flow<String> =
        context.assistantDataStore.data.map { it[HF_TOKEN_KEY].orEmpty() }

    suspend fun setHfToken(context: Context, token: String) {
        context.assistantDataStore.edit { it[HF_TOKEN_KEY] = token.trim() }
    }

    /** The percentage added to supplier prices when materials go on a quote. */
    fun materialsMarkupFlow(context: Context): Flow<Float> =
        context.assistantDataStore.data.map { it[MATERIALS_MARKUP_KEY] ?: DEFAULT_MARKUP }

    suspend fun setMaterialsMarkup(context: Context, percent: Float) {
        context.assistantDataStore.edit { it[MATERIALS_MARKUP_KEY] = percent.coerceIn(0f, 300f) }
    }

    const val DEFAULT_MARKUP = 20f

    /** An OpenRouter key, kept on this phone only, used to write web answers. Empty means off. */
    fun openRouterKeyFlow(context: Context): Flow<String> =
        context.assistantDataStore.data.map { it[OPENROUTER_KEY].orEmpty() }

    suspend fun setOpenRouterKey(context: Context, key: String) {
        context.assistantDataStore.edit { it[OPENROUTER_KEY] = key.trim() }
    }

    /** Which Phonon checkpoint speaks. 31m unless the optional 40m was chosen. */
    fun phononModelFlow(context: Context): Flow<PhononModel> =
        context.assistantDataStore.data.map { PhononModel.fromId(it[PHONON_MODEL_KEY]) }

    suspend fun setPhononModel(context: Context, model: PhononModel) {
        context.assistantDataStore.edit { it[PHONON_MODEL_KEY] = model.id }
    }

    fun phononVoiceFlow(context: Context): Flow<String> = context.assistantDataStore.data.map { preferences ->
        preferences[PHONON_VOICE_KEY]
            ?.takeIf { it !in PhononVoice.RETIRED }
            ?: PhononVoice.Freya.name
    }

    suspend fun setPhononVoice(context: Context, voice: PhononVoice) =
        setPhononVoice(context, voice.name)

    suspend fun setPhononVoice(context: Context, name: String) {
        context.assistantDataStore.edit { preferences ->
            preferences[PHONON_VOICE_KEY] = name
        }
    }

    /**
     * The OpenAI cloud voice is retired: the AI now runs on Gemini, which has
     * no matching voice, so replies always use the on-device voice. A switch
     * left on from an older version is ignored.
     */
    @Suppress("UNUSED_PARAMETER")
    fun onlineVoiceFlow(context: Context): Flow<Boolean> = flowOf(false)

    suspend fun setOnlineVoice(context: Context, enabled: Boolean) {
        context.assistantDataStore.edit { it[ONLINE_VOICE_KEY] = enabled }
    }

    fun openAiVoiceFlow(context: Context): Flow<OpenAiVoice> =
        context.assistantDataStore.data.map { preferences ->
            OpenAiVoice.entries.firstOrNull {
                it.id == preferences[OPENAI_VOICE_KEY]
            } ?: OpenAiVoice.DEFAULT
        }

    suspend fun setOpenAiVoice(context: Context, voice: OpenAiVoice) {
        context.assistantDataStore.edit { it[OPENAI_VOICE_KEY] = voice.id }
    }

    /**
     * A downloaded local voice (Piper VITS or Supertonic), or null for the
     * default Phonon voice. Selecting one replaces Phonon entirely; clearing
     * it goes back to Phonon.
     */
    fun piperVoiceFlow(context: Context): Flow<PiperVoice?> =
        kotlinx.coroutines.flow.flowOf(null)

    suspend fun setPiperVoice(context: Context, voice: PiperVoice?) = Unit

    /**
     * Open a fresh call with a short schedule briefing ("you've got Simon's
     * estate first at nine…"). On by default: it is what makes the tab feel
     * like ringing someone rather than opening a form, and it names the active
     * client so the next sentence needs no name. It is skipped when the caller
     * has already started speaking.
     */
    /** Free on-device answers; the model loads only when a question needs it. */
    fun localThinkingFlow(context: Context): Flow<Boolean> =
        context.assistantDataStore.data.map { it[LOCAL_THINKING_KEY] ?: true }

    /** Keep a local copy of each utterance and what was heard, for tuning. Off unless switched on. */
    fun saveAudioFlow(context: Context): Flow<Boolean> =
        context.assistantDataStore.data.map { it[SAVE_AUDIO_KEY] ?: false }

    suspend fun setSaveAudio(context: Context, enabled: Boolean) {
        context.assistantDataStore.edit { it[SAVE_AUDIO_KEY] = enabled }
    }

    /** Which offline recogniser takes the second look at each sentence. */
    fun finalPassFlow(context: Context): Flow<FinalPass> =
        context.assistantDataStore.data.map { FinalPass.fromId(it[FINAL_PASS_KEY]) }

    suspend fun setFinalPass(context: Context, pass: FinalPass) {
        context.assistantDataStore.edit { it[FINAL_PASS_KEY] = pass.id }
    }

    /** Read every change back and wait for a yes before saving it. On unless switched off. */
    fun confirmChangesFlow(context: Context): Flow<Boolean> =
        context.assistantDataStore.data.map { it[CONFIRM_CHANGES_KEY] ?: true }

    suspend fun setConfirmChanges(context: Context, enabled: Boolean) {
        context.assistantDataStore.edit { it[CONFIRM_CHANGES_KEY] = enabled }
    }

    /** Keep the voice the same from clause to clause: fixed sampling seed, gentler pace changes. */
    fun steadyVoiceFlow(context: Context): Flow<Boolean> =
        context.assistantDataStore.data.map { it[STEADY_VOICE_KEY] ?: true }

    suspend fun setSteadyVoice(context: Context, enabled: Boolean) {
        context.assistantDataStore.edit { it[STEADY_VOICE_KEY] = enabled }
    }

    /** Let the small FunctionGemma model pick app actions for sentences the rules miss. */

    suspend fun setLocalThinking(context: Context, enabled: Boolean) {
        context.assistantDataStore.edit { it[LOCAL_THINKING_KEY] = enabled }
        if (!enabled) LocalLlm.release()
    }

    /** User pronunciation overrides: lower-case word -> how it should sound. */
    /** Concise, slower, no follow-up nudge: for use in the van. */
    fun drivingModeFlow(context: Context): Flow<Boolean> =
        context.assistantDataStore.data.map { it[DRIVING_KEY] ?: false }

    suspend fun setDrivingMode(context: Context, enabled: Boolean) {
        context.assistantDataStore.edit { it[DRIVING_KEY] = enabled }
    }

    /** The first name used in greetings and asides; blank means "work it out". */
    fun ownerNameFlow(context: Context): Flow<String> =
        context.assistantDataStore.data.map { it[OWNER_NAME_KEY].orEmpty() }

    suspend fun setOwnerName(context: Context, name: String) {
        context.assistantDataStore.edit { it[OWNER_NAME_KEY] = name.trim().take(40) }
    }

    fun personaToneFlow(context: Context): Flow<PersonaTone> =
        context.assistantDataStore.data.map {
            PersonaTone.entries.firstOrNull { tone -> tone.name == it[PERSONA_TONE_KEY] }
                ?: PersonaTone.Warm
        }

    suspend fun setPersonaTone(context: Context, tone: PersonaTone) {
        context.assistantDataStore.edit { it[PERSONA_TONE_KEY] = tone.name }
    }

    fun personaHumourFlow(context: Context): Flow<PersonaHumour> =
        context.assistantDataStore.data.map {
            PersonaHumour.entries.firstOrNull { humour -> humour.name == it[PERSONA_HUMOUR_KEY] }
                ?: PersonaHumour.Normal
        }

    suspend fun setPersonaHumour(context: Context, humour: PersonaHumour) {
        context.assistantDataStore.edit { it[PERSONA_HUMOUR_KEY] = humour.name }
    }

    fun personaLengthFlow(context: Context): Flow<PersonaLength> =
        context.assistantDataStore.data.map {
            PersonaLength.entries.firstOrNull { length -> length.name == it[PERSONA_LENGTH_KEY] }
                ?: PersonaLength.Normal
        }

    suspend fun setPersonaLength(context: Context, length: PersonaLength) {
        context.assistantDataStore.edit { it[PERSONA_LENGTH_KEY] = length.name }
    }

    /** Switch driving mode on automatically while a Bluetooth car kit is connected. */
    fun autoDrivingModeFlow(context: Context): Flow<Boolean> =
        context.assistantDataStore.data.map { it[AUTO_DRIVING_KEY] ?: true }

    suspend fun setAutoDrivingMode(context: Context, enabled: Boolean) {
        context.assistantDataStore.edit { it[AUTO_DRIVING_KEY] = enabled }
    }

    fun pronunciationsFlow(context: Context): Flow<Map<String, String>> =
        context.assistantDataStore.data.map { preferences ->
            preferences[PRONUNCIATION_KEY]
                ?.lineSequence()
                ?.mapNotNull { line ->
                    val word = line.substringBefore('=', "").trim()
                    val sound = line.substringAfter('=', "").trim()
                    if (word.isBlank() || sound.isBlank()) null else word.lowercase() to sound
                }
                ?.toMap()
                ?: emptyMap()
        }

    suspend fun addPronunciation(context: Context, word: String, soundsLike: String) {
        val cleanWord = word.trim().lowercase()
        val cleanSound = soundsLike.trim()
        if (cleanWord.isBlank() || cleanSound.isBlank()) return
        context.assistantDataStore.edit { preferences ->
            val current = preferences[PRONUNCIATION_KEY]
                ?.lineSequence()
                ?.filterNot { it.substringBefore('=').trim().equals(cleanWord, true) }
                ?.toMutableList()
                ?: mutableListOf()
            current.add("$cleanWord=$cleanSound")
            preferences[PRONUNCIATION_KEY] = current.joinToString("\n")
        }
    }

    suspend fun removePronunciation(context: Context, word: String) {
        context.assistantDataStore.edit { preferences ->
            val current = preferences[PRONUNCIATION_KEY]
                ?.lineSequence()
                ?.filterNot { it.substringBefore('=').trim().equals(word, true) }
                ?.toList()
                ?: return@edit
            preferences[PRONUNCIATION_KEY] = current.joinToString("\n")
        }
    }

    fun pickupFlow(context: Context): Flow<Boolean> = kotlinx.coroutines.flow.flowOf(true)

    suspend fun setPickup(context: Context, enabled: Boolean) {
        context.assistantDataStore.edit { preferences ->
            preferences[PICKUP_KEY] = enabled
        }
    }

    /**
     * Ask "anything else?" after a finished answer, so the call keeps its
     * conversational rhythm instead of going quiet until the next command.
     */
    fun followUpFlow(context: Context): Flow<Boolean> = kotlinx.coroutines.flow.flowOf(true)

    suspend fun setFollowUp(context: Context, enabled: Boolean) {
        context.assistantDataStore.edit { preferences ->
            preferences[FOLLOW_UP_KEY] = enabled
        }
    }

    /**
     * Remember that the assistant has been used, so the next app launch can
     * load the recogniser in the background. The 190 MB model then does not
     * have to load in front of the first command.
     */
    suspend fun markUsed(context: Context) {
        context.assistantDataStore.edit { preferences -> preferences[USED_KEY] = true }
    }

    suspend fun usedBefore(context: Context): Boolean =
        context.assistantDataStore.data.first()[USED_KEY] ?: false
}
