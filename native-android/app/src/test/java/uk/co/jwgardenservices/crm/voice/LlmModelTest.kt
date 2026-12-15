package uk.co.jwgardenservices.crm.voice

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class LlmModelTest {
    private val both = setOf(LlmModel.Small, LlmModel.Large)

    @Test
    fun `the wanted model comes first, with the small one behind it`() {
        assertEquals(
            listOf(LlmModel.Large, LlmModel.Small),
            LlmModel.candidates(LlmModel.Large, both, availableMb = 4_000),
        )
        assertEquals(
            listOf(LlmModel.Small, LlmModel.Large),
            LlmModel.candidates(LlmModel.Small, both, availableMb = 4_000),
        )
    }

    @Test
    fun `a model that does not fit the free memory is skipped`() {
        assertEquals(
            listOf(LlmModel.Small),
            LlmModel.candidates(LlmModel.Large, both, availableMb = LlmModel.Large.minFreeMb - 1),
        )
        assertTrue(LlmModel.candidates(LlmModel.Large, both, availableMb = 300).isEmpty())
    }

    @Test
    fun `a missing model is skipped and the other one stands in`() {
        assertEquals(
            listOf(LlmModel.Small),
            LlmModel.candidates(LlmModel.Large, setOf(LlmModel.Small), availableMb = 6_000),
        )
        assertEquals(
            listOf(LlmModel.Large),
            LlmModel.candidates(LlmModel.Small, setOf(LlmModel.Large), availableMb = 6_000),
        )
        assertTrue(LlmModel.candidates(LlmModel.Small, emptySet(), availableMb = 8_000).isEmpty())
    }

    @Test
    fun `an unknown id means the small model`() {
        assertEquals(LlmModel.Small, LlmModel.fromId(null))
        assertEquals(LlmModel.Small, LlmModel.fromId("gemma3-1b"))
        assertEquals(LlmModel.Large, LlmModel.fromId("qwen3-1.7b"))
        assertEquals(LlmModel.Large, LlmModel.fromId("lfm2.5-1.2b"))
    }

    @Test
    fun `only the clever model takes the short prompt and reasons by default`() {
        assertEquals(false, LlmModel.Small.leanPrompts)
        assertEquals(true, LlmModel.Large.leanPrompts)
        assertEquals(false, LlmModel.Large.reasonsByDefault)
        assertEquals(false, LlmModel.Large.freshEngineEachReply)
        assertEquals(false, LlmModel.Small.freshEngineEachReply)
        assertEquals(listOf("qwen3-1.7b-wi4b32.litertlm", "lfm2.5-1.2b-instruct-int4-gpu.litertlm"), LlmModel.Large.retiredFiles)
        assertEquals(347_251_840L, LlmModel.Small.bytes)
        assertEquals(737_427_456L, LlmModel.Large.bytes)
    }

    private val all = setOf(LlmModel.Small, LlmModel.Large, LlmModel.Best)

    @Test
    fun `chat tries Gemma first, then LFM2_5, then the small model`() {
        assertEquals(LlmModel.Best, LlmModel.cleverest(all))
        assertEquals(LlmModel.Large, LlmModel.cleverest(setOf(LlmModel.Small, LlmModel.Large)))
        assertEquals(
            listOf(LlmModel.Best, LlmModel.Large, LlmModel.Small),
            LlmModel.candidates(LlmModel.Best, all, availableMb = 4_000),
        )
    }

    @Test
    fun `calls keep the small model first and Gemma last`() {
        assertEquals(
            listOf(LlmModel.Small, LlmModel.Large, LlmModel.Best),
            LlmModel.candidates(LlmModel.Small, all, availableMb = 4_000),
        )
    }

    @Test
    fun `Gemma is skipped when memory is short and LFM2_5 answers`() {
        assertEquals(
            listOf(LlmModel.Large, LlmModel.Small),
            LlmModel.candidates(LlmModel.Best, all, availableMb = LlmModel.Best.minFreeMb - 1),
        )
    }

    @Test
    fun `Gemma runs on the graphics chip and needs more memory on the processor`() {
        assertTrue(LlmModel.Best.prefersGpu)
        assertTrue(LlmModel.Large.prefersGpu)
        assertEquals(false, LlmModel.Small.prefersGpu)
        assertTrue(LlmModel.Best.cpuMinFreeMb > LlmModel.Best.minFreeMb)
        assertEquals(LlmModel.Large.minFreeMb, LlmModel.Large.cpuMinFreeMb)
        assertEquals(2_481_831_936L, LlmModel.Best.bytes)
        assertEquals(LlmModel.Best, LlmModel.fromId("gemma4-e2b"))
    }

    @Test
    fun `Gemma 4 E4B comes first for chat when installed, then E2B, then LFM2_5`() {
        val every = LlmModel.entries.toSet()
        assertEquals(LlmModel.Deep, LlmModel.cleverest(every))
        assertEquals(
            listOf(LlmModel.Deep, LlmModel.Best, LlmModel.Lfm3, LlmModel.Large, LlmModel.Small),
            LlmModel.candidates(LlmModel.Deep, every, availableMb = 6_000),
        )
        assertEquals(
            listOf(LlmModel.Best, LlmModel.Lfm3, LlmModel.Large, LlmModel.Small),
            LlmModel.candidates(LlmModel.Deep, every, availableMb = LlmModel.Deep.minFreeMb - 1),
        )
        assertEquals(
            listOf(LlmModel.Small, LlmModel.Large, LlmModel.Lfm3, LlmModel.Best, LlmModel.Deep),
            LlmModel.candidates(LlmModel.Small, every, availableMb = 6_000),
        )
    }

    @Test
    fun `only the Gemma 4 models use multi-token prediction`() {
        assertEquals(
            setOf(LlmModel.Best, LlmModel.Deep),
            LlmModel.entries.filter { it.multiTokenPrediction }.toSet(),
        )
        assertEquals(3_486_040_064L, LlmModel.Deep.bytes)
        assertEquals(LlmModel.Deep, LlmModel.fromId("gemma4-e4b"))
    }

    @Test
    fun `LFM3 sits between Gemma 4 E2B and LFM2_5 for chat`() {
        val noGemma = setOf(LlmModel.Small, LlmModel.Large, LlmModel.Lfm3)
        assertEquals(LlmModel.Lfm3, LlmModel.cleverest(noGemma))
        assertEquals(
            listOf(LlmModel.Lfm3, LlmModel.Large, LlmModel.Small),
            LlmModel.candidates(LlmModel.Lfm3, noGemma, availableMb = 3_000),
        )
        assertEquals(LlmModel.Best, LlmModel.cleverest(noGemma + LlmModel.Best))
        assertTrue(LlmModel.Lfm3.reasonsByDefault)
        assertEquals(false, LlmModel.Lfm3.multiTokenPrediction)
        assertEquals(LlmModel.Lfm3, LlmModel.fromId("lfm3-1.7b"))
    }
}
