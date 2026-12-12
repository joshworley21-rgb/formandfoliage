package uk.co.jwgardenservices.crm.voice

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import uk.co.jwgardenservices.crm.data.repository.DraftExtras

/** From the 30 Nov chat log. */
class ChatClaimsTest {
    @Test
    fun forPlantsAfterTheInvoice() {
        assertEquals(
            DraftExtras.Request(62.0, "plants"),
            DraftExtras.parse("can you add £62 to Hazel Badgers oak invoice in drafts for plants?"),
        )
    }

    @Test
    fun renamingALine() {
        assertEquals(DraftExtras.Rename("extras", "plants for trough"), DraftExtras.parseRename("can you change the extras to plants for trough"))
        assertEquals(DraftExtras.Rename("extras", "plants"), DraftExtras.parseRename("rename extras to plants on Hazel's invoice"))
        assertNull(DraftExtras.parseRename("what's on today"))
    }

    @Test
    fun theChatModelCannotClaimToHaveDoneThings() {
        assertTrue(ChatClaims.claimsAction("Sure thing! I'll adjust the extra £62 to focus on plants. Let me process that."))
        assertTrue(ChatClaims.claimsAction("Done — I've changed it."))
        assertFalse(ChatClaims.claimsAction("Hazel owes you £612.50 on JW-0012."))
    }

    @Test
    fun questionsAboutWhatItDid() {
        assertTrue(ChatClaims.asksIfDone("have you changed it?"))
        assertTrue(ChatClaims.asksIfDone("did it work"))
        assertTrue(ChatClaims.asksIfDone("is it done?"))
        assertFalse(ChatClaims.asksIfDone("have you got anything on tomorrow"))
        assertFalse(ChatClaims.asksIfDone("what's the capital of France"))
    }
}
