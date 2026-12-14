package uk.co.jwgardenservices.crm.data.update

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class AppUpdaterTest {
    @Test
    fun `the build number comes from the release notes`() {
        assertEquals(312, AppUpdater.buildOf("Form & Foliage native Android build from abc123. Build 312."))
        assertNull(AppUpdater.buildOf("Form & Foliage native Android build from abc123."))
        assertNull(AppUpdater.buildOf(null))
    }
}
