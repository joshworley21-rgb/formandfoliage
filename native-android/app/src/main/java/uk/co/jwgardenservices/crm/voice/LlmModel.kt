package uk.co.jwgardenservices.crm.voice

/**
 * The two on-device models the assistant thinks with, both LiteRT-LM files from
 * the litert-community repositories on Hugging Face, downloaded directly.
 *
 * Each has one job. [Small] answers quickly, so it labels sentences and gives
 * short replies on a phone call, where a wait is felt. [Large] is the clever
 * one, used for typed chat, where a slower reply is fine and no listening model
 * is competing for memory.
 */
enum class LlmModel(
    val id: String,
    val label: String,
    val fileName: String,
    val url: String,
    val bytes: Long,
    /** Memory the system must report as available before this model is loaded. */
    val minFreeMb: Long,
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
        retiredFiles = listOf("qwen3-1.7b-wi4b32.litertlm", "lfm2.5-1.2b-instruct-int4-gpu.litertlm"),
    ),
    ;

    companion object {
        fun fromId(id: String?): LlmModel = when (id) {
            // The clever model before LFM2.5.
            "qwen3-1.7b" -> Large
            else -> entries.firstOrNull { it.id == id } ?: Small
        }

        /**
         * The models to try, best first: the one wanted when it is installed and
         * memory allows, then the small one, then any other, as safety nets.
         */
        fun candidates(wanted: LlmModel, installed: Set<LlmModel>, availableMb: Long): List<LlmModel> =
            (listOf(wanted, Small) + entries)
                .distinct()
                .filter { it in installed && availableMb >= it.minFreeMb }
    }
}
