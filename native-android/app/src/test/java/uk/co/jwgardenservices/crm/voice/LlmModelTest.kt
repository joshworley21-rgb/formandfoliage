package uk.co.jwgardenservices.crm.voice

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class LlmModelTest {
    private val all = LlmModel.entries.toSet()

    @Test
    fun `three models for calls, main chat and its backup`() {
        assertEquals(listOf(LlmModel.Small, LlmModel.Large, LlmModel.Best), LlmModel.entries)
        assertEquals(listOf(LlmModel.Best, LlmModel.Large), LlmModel.clever)
    }

    @Test
    fun `chat uses Gemma, then LFM3, then the small model`() {
        assertEquals(LlmModel.Best, LlmModel.cleverest(all))
        assertEquals(LlmModel.Large, LlmModel.cleverest(setOf(LlmModel.Small, LlmModel.Large)))
        assertEquals(
            listOf(LlmModel.Best, LlmModel.Large, LlmModel.Small),
            LlmModel.candidates(LlmModel.Best, all, availableMb = 4_000),
        )
    }

    @Test
    fun `calls keep the small model first`() {
        assertEquals(
            listOf(LlmModel.Small, LlmModel.Large, LlmModel.Best),
            LlmModel.candidates(LlmModel.Small, all, availableMb = 4_000),
        )
    }

    @Test
    fun `a model that does not fit the free memory is skipped`() {
        assertEquals(
            listOf(LlmModel.Large, LlmModel.Small),
            LlmModel.candidates(LlmModel.Best, all, availableMb = LlmModel.Best.minFreeMb - 1),
        )
        assertEquals(
            listOf(LlmModel.Small),
            LlmModel.candidates(LlmModel.Best, all, availableMb = LlmModel.Large.minFreeMb - 1),
        )
        assertTrue(LlmModel.candidates(LlmModel.Best, all, availableMb = 300).isEmpty())
    }

    @Test
    fun `a missing model is skipped and another stands in`() {
        assertEquals(
            listOf(LlmModel.Small),
            LlmModel.candidates(LlmModel.Best, setOf(LlmModel.Small), availableMb = 6_000),
        )
        assertEquals(
            listOf(LlmModel.Large),
            LlmModel.candidates(LlmModel.Small, setOf(LlmModel.Large), availableMb = 6_000),
        )
        assertTrue(LlmModel.candidates(LlmModel.Small, emptySet(), availableMb = 8_000).isEmpty())
    }

    @Test
    fun `old ids map to today's models`() {
        assertEquals(LlmModel.Small, LlmModel.fromId(null))
        assertEquals(LlmModel.Small, LlmModel.fromId("gemma3-1b"))
        assertEquals(LlmModel.Large, LlmModel.fromId("qwen3-1.7b"))
        assertEquals(LlmModel.Large, LlmModel.fromId("lfm2.5-1.2b"))
        assertEquals(LlmModel.Large, LlmModel.fromId("lfm3-1.7b"))
        assertEquals(LlmModel.Best, LlmModel.fromId("gemma4-e2b"))
        assertEquals(LlmModel.Best, LlmModel.fromId("gemma4-e4b"))
    }

    @Test
    fun `LFM2_5 and Gemma 4 E4B files are deleted to free space`() {
        val retired = LlmModel.entries.flatMap { it.retiredFiles }
        assertTrue("lfm2.5-1.2b-instruct-int4-v0200.litertlm" in retired)
        assertTrue("gemma-4-E4B-it.litertlm" in retired)
        // Never a file a current model uses.
        assertTrue(LlmModel.entries.none { it.fileName in retired })
    }

    @Test
    fun `model settings`() {
        assertEquals(false, LlmModel.Small.leanPrompts)
        assertEquals(true, LlmModel.Large.leanPrompts)
        assertEquals(false, LlmModel.Best.leanPrompts)
        assertTrue(LlmModel.Large.reasonsByDefault)
        assertTrue(LlmModel.Best.reasonsByDefault)
        assertEquals(false, LlmModel.Small.prefersGpu)
        assertTrue(LlmModel.Large.prefersGpu && LlmModel.Best.prefersGpu)
        assertEquals(setOf(LlmModel.Best), LlmModel.entries.filter { it.multiTokenPrediction }.toSet())
        assertTrue(LlmModel.Best.cpuMinFreeMb > LlmModel.Best.minFreeMb)
        assertEquals(347_251_840L, LlmModel.Small.bytes)
        assertEquals(1_441_693_696L, LlmModel.Large.bytes)
        assertEquals(2_481_831_936L, LlmModel.Best.bytes)
    }
}
