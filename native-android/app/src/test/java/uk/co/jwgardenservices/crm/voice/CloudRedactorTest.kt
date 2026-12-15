package uk.co.jwgardenservices.crm.voice

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CloudRedactorTest {
    private val names = CloudRedactor.namesOf(
        fullNames = listOf("Louisa Patel", "Holly Brook Farm Ltd", "Tom Harris"),
        greetingNames = listOf("Louisa and George"),
    )

    @Test
    fun `client names and surnames become the customer`() {
        assertEquals(
            "What hedge suits the customer's front garden?",
            CloudRedactor.redact("What hedge suits Mrs Patel's front garden?", names),
        )
        assertEquals(
            "Price up bark for the customer",
            CloudRedactor.redact("Price up bark for Louisa Patel", names),
        )
        assertEquals(
            "Text the customer about Friday",
            CloudRedactor.redact("Text Louisa and George about Friday", names),
        )
    }

    @Test
    fun `plant names that are also first names are kept`() {
        val out = CloudRedactor.redact("When should I cut back holly and Rose bushes for Tom Harris?", names)
        assertTrue(out.contains("holly"))
        assertTrue(out.contains("Rose"))
        assertFalse(out.contains("Harris"))
    }

    @Test
    fun `contact details and street addresses are taken out`() {
        val out = CloudRedactor.redact(
            "Best lawn seed for 12 Mill Lane, HP22 5AB? Call 07700 900123 or email louisa@example.co.uk",
            names,
        )
        assertEquals("Best lawn seed for [address], HP22? Call [phone] or email [email]", out)
        assertEquals("Weather in [phone]?", CloudRedactor.redact("Weather in +44 7700 900123?", emptySet()))
    }

    @Test
    fun `a question with nothing private is unchanged`() {
        val q = "When is the best time to prune wisteria in Aylesbury?"
        assertEquals(q, CloudRedactor.redact(q, names))
    }

    @Test
    fun `surnames come only from full names`() {
        assertTrue("Patel" in names)
        assertTrue("Harris" in names)
        assertFalse("Louisa" in names)
        assertFalse("Ltd" in names)
    }
}
