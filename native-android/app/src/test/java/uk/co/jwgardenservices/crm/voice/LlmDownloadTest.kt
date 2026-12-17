package uk.co.jwgardenservices.crm.voice

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class LlmDownloadTest {
    @Test
    fun `the total comes from Content-Range`() {
        assertEquals(2_481_831_936L, LlmDownload.totalFromContentRange("bytes */2481831936"))
        assertEquals(1_000L, LlmDownload.totalFromContentRange("bytes 100-999/1000"))
        assertNull(LlmDownload.totalFromContentRange("bytes 100-999/*"))
        assertNull(LlmDownload.totalFromContentRange(null))
        assertNull(LlmDownload.totalFromContentRange("nonsense"))
    }

    @Test
    fun `a fresh download is sized by its length and a resumed one by its range`() {
        assertEquals(500L, LlmDownload.totalSize(200, null, 500L, 0L))
        assertEquals(1_000L, LlmDownload.totalSize(206, "bytes 400-999/1000", 600L, 400L))
        // No Content-Range on a resume: what is left plus what is saved.
        assertEquals(1_000L, LlmDownload.totalSize(206, null, 600L, 400L))
        assertNull(LlmDownload.totalSize(200, null, -1L, 0L))
    }
}
