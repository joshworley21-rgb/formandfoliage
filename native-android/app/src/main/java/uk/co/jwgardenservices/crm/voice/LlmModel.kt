package uk.co.jwgardenservices.crm.voice

/**
 * The on-device models the assistant thinks with, all LiteRT-LM files from the
 * litert-community repositories on Hugging Face, downloaded directly.
 *
 * Each has one job. [Small] answers quickly, so it labels sentences and gives
 * short replies on a phone call, where a wait is felt. [Large], [Best] and
 * [Deep] are the clever ones, used for typed chat, where a slower reply is fine
 * and no listening model is competing for memory. [Best] (Gemma 4 E2B) and
 * [Deep] (Gemma 4 E4B) are optional downloads: chat uses the cleverest one that
 * is installed and fits, and falls back down the list.
 */
enum class LlmModel(
    val id: String,
    val label: String,
    val fileName: String,
    val url: String,
    val bytes: Long,
    /** Memory the system must report as available before this model is loaded. */
    val minFreeMb: Long,
    /**
     * Free memory needed to run on the processor instead. Gemma 4 E2B needs far more
     * there (about 1.7 GB peak on a Galaxy S26 Ultra) than on the graphics chip (about 0.7 GB).
     */
    val cpuMinFreeMb: Long = minFreeMb,
    /** Built for a phone's graphics chip: try that first, then the processor. */
    val prefersGpu: Boolean = false,
    /**
     * Ships a multi-token prediction drafter (Gemma 4): the runtime guesses several words
     * at once and keeps the right ones, up to ~2x faster writing with the same answer.
     */
    val multiTokenPrediction: Boolean = false,
    /** Models that reason by default bury the answer in a long preamble unless told not to. */
    val reasonsByDefault: Boolean,
    /** Slower models take a short prompt: time to the first word is mostly prefill. */
    val leanPrompts: Boolean,
    /**
     * Close the engine after every reply and open it afresh. LiteRT-LM 0.18 carried one
     * LFM2 conversation's state into the next; 0.20 fixed that, so nothing needs it now.
     */
    val freshEngineEachReply: Boolean = false,
    /** Files an earlier version of the app downloaded for this role, deleted to free space. */
    val retiredFiles: List<String> = emptyList(),
) {
    Small(
        id = "qwen3-0.6b",
        label = "Qwen3 0.6B (fast, for calls)",
        fileName = "qwen3-0.6b-int4.litertlm",
        url = "https://huggingface.co/litert-community/Qwen3-0.6B-int4/resolve/main/" +
            "qwen3_0.6b_nothink_q4_block32_ekv1280.litertlm",
        bytes = 347_251_840L,
        minFreeMb = 900L,
        reasonsByDefault = false,
        leanPrompts = false,
    ),
    Large(
        id = "lfm2.5-1.2b",
        label = "LFM2.5 1.2B (clever, for chat)",
        fileName = "lfm2.5-1.2b-instruct-int4-v0200.litertlm",
        // The int4 export made for LiteRT-LM 0.20, which runs on the graphics chip and the processor.
        url = "https://huggingface.co/litert-community/LFM2.5-1.2B-Instruct/resolve/main/" +
            "LFM2.5-1.2B-Instruct_int4_v0200.litertlm",
        bytes = 737_427_456L,
        minFreeMb = 1_300L,
        reasonsByDefault = false,
        leanPrompts = true,
        prefersGpu = true,
        retiredFiles = listOf("qwen3-1.7b-wi4b32.litertlm", "lfm2.5-1.2b-instruct-int4-gpu.litertlm"),
    ),
    Best(
        id = "gemma4-e2b",
        label = "Gemma 4 E2B (cleverest, for chat)",
        fileName = "gemma-4-E2B-it.litertlm",
        // Google's own LiteRT-LM build, for the graphics chip and the processor.
        url = "https://huggingface.co/litert-community/gemma-4-E2B-it-litert-lm/resolve/main/" +
            "gemma-4-E2B-it.litertlm",
        // Measured on the phone: the server ends the file here and refuses a range past it.
        bytes = 2_481_831_936L,
        minFreeMb = 1_800L,
        cpuMinFreeMb = 2_300L,
        // Gemma 4 can think before answering; chat wants the answer straight away.
        reasonsByDefault = true,
        leanPrompts = false,
        prefersGpu = true,
        multiTokenPrediction = true,
    ),
    Lfm3(
        id = "lfm3-1.7b",
        label = "LFM3 1.7B (clever, lighter than Gemma)",
        fileName = "LFM3-1.7B_mixed_int4_ekv4096.litertlm",
        // The mixed int4 file: the one recommended for the processor too, and the
        // smallest. Its 4,096-token memory fits chat's business summary.
        url = "https://huggingface.co/litert-community/LFM3-1.7B-LiteRT/resolve/main/" +
            "LFM3-1.7B_mixed_int4_ekv4096.litertlm",
        bytes = 1_441_693_696L,
        // About 1 GB peak on a Galaxy S26's graphics chip, 2.2 GB on its processor.
        minFreeMb = 1_400L,
        cpuMinFreeMb = 2_600L,
        // Thinks by default; switched off, and ThinkFilter catches what slips through.
        reasonsByDefault = true,
        leanPrompts = false,
        prefersGpu = true,
    ),
    Deep(
        id = "gemma4-e4b",
        label = "Gemma 4 E4B (thinks hardest, slower)",
        fileName = "gemma-4-E4B-it.litertlm",
        url = "https://huggingface.co/litert-community/gemma-4-E4B-it-litert-lm/resolve/main/" +
            "gemma-4-E4B-it.litertlm",
        // Measured on the phone, as for E2B.
        bytes = 3_486_040_064L,
        // Google: about 2.5 GB on a phone, 3.3 GB peak on the processor of a Galaxy S26
        // Ultra. On an 8 GB Galaxy S22+ the graphics chip load was killed for memory with
        // 2.5 GB free, so it waits for far more.
        minFreeMb = 3_800L,
        cpuMinFreeMb = 4_000L,
        reasonsByDefault = true,
        leanPrompts = false,
        prefersGpu = true,
        multiTokenPrediction = true,
    ),
    ;

    companion object {
        fun fromId(id: String?): LlmModel = when (id) {
            // The clever model before LFM2.5.
            "qwen3-1.7b" -> Large
            else -> entries.firstOrNull { it.id == id } ?: Small
        }

        /** The clever models, cleverest first. */
        val clever: List<LlmModel> = listOf(Deep, Best, Lfm3, Large)

        /**
         * The models to try, best first: the one wanted when it is installed and
         * memory allows, then (for chat) the next cleverest, then the small one,
         * then any other, as safety nets.
         */
        fun candidates(wanted: LlmModel, installed: Set<LlmModel>, availableMb: Long): List<LlmModel> {
            val order = if (wanted == Small) {
                listOf(Small) + clever.reversed()
            } else {
                listOf(wanted) + clever.dropWhile { it != wanted } + Small
            }
            return (order + entries)
                .distinct()
                .filter { it in installed && availableMb >= it.minFreeMb }
        }

        /** Chat's first choice: the cleverest model that is installed. */
        fun cleverest(installed: Set<LlmModel>): LlmModel = clever.firstOrNull { it in installed } ?: Large
    }
}
