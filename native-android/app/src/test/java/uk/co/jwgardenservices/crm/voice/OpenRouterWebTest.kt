package uk.co.jwgardenservices.crm.voice

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class OpenRouterWebTest {

    @Test
    fun requestNamesTheFreeModelAndSwitchesThinkingOff() {
        val body = Json.parseToJsonElement(OpenRouterWeb.body("sys", "When to prune wisteria?", 300)).jsonObject
        assertEquals("nvidia/nemotron-3.5-super-vl:free", body["model"]!!.jsonPrimitive.content)
        assertEquals("false", body["reasoning"]!!.jsonObject["enabled"]!!.jsonPrimitive.content)
        val messages = body["messages"]!!.jsonArray
        assertEquals("system", messages[0].jsonObject["role"]!!.jsonPrimitive.content)
        assertEquals("When to prune wisteria?", messages[1].jsonObject["content"]!!.jsonPrimitive.content)
        assertEquals("300", body["max_tokens"]!!.jsonPrimitive.content)
    }

    @Test
    fun readsTheReply() {
        val response = """{"id":"x","choices":[{"message":{"role":"assistant","content":" Prune in July and February (rhs.org.uk). "}}]}"""
        assertEquals("Prune in July and February (rhs.org.uk).", OpenRouterWeb.replyIn(response))
        assertNull(OpenRouterWeb.replyIn("""{"error":{"message":"Rate limit exceeded","code":429}}"""))
        assertNull(OpenRouterWeb.replyIn("not json"))
    }
}
