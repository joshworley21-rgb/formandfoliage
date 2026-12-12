package uk.co.jwgardenservices.crm.voice

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class OnlineAskTest {
    @Test
    fun `questions and requests go online, typos and all`() {
        listOf(
            "cab you price up bark in bulk bags for an area 72m2",
            "Can you find me the cheapest hexaply",
            "price up 20 oak sleepers",
            "find a supplier for laurel hedging near Aylesbury",
            "What's the best time to cut a beech hedge",
            "best lawn feed for autumn?",
            "please look up the opening hours of Country Supplies",
        ).forEach { assertTrue(it, OnlineAsk.worthAsking(it)) }
    }

    @Test
    fun `short words and statements stay local`() {
        listOf("yes", "thanks mate", "the hedge at number four", "I finished at three today").forEach {
            assertFalse(it, OnlineAsk.worthAsking(it))
        }
    }
}
