package com.squid.orbit.ask

import com.squid.orbit.feature.ai.data.AiRunOutcome
import com.squid.orbit.feature.ai.domain.AiAction
import com.squid.orbit.core.json.JsonValue
import com.squid.orbit.core.json.asObject
import com.squid.orbit.core.json.parseJson
import java.time.LocalDate
import okio.Buffer
import org.junit.Assert.*
import org.junit.Test

class CloudflareAskClientTest {
    private val today = LocalDate.of(2026, 12, 11)
    private val id = "dummy-id"
    private val token = "synthetic-test-token-0000000000000000"

    @Test fun requestUsesExactWorkerEndpointAndExplicitQueryConsent() {
        val request = CloudflareAskClient.request("  sample  ", CloudModule.Money, token, id)
        assertEquals("https://orbit.example.invalid/webhook/orbit-ai/v1/query", request.url.toString())
        assertEquals("POST", request.method)
        assertEquals(token, request.header("X-Orbit-Token"))
        assertNull(request.header("x-orbit-api-key"))
        val sink = Buffer()
        request.body!!.writeTo(sink)
        val payload = sink.readUtf8()
        val fields = parseJson(payload).asObject()
        assertEquals(JsonValue.Bool(true), fields["cloud_consent"])
        assertEquals(JsonValue.Str("query"), fields["operation"])
        assertEquals(JsonValue.Str("sample"), fields["prompt"])
        assertFalse(payload.contains(token))
        assertEquals(setOf("money", "notes"), CloudModule.entries.map { it.wire }.toSet())
    }

    @Test fun moneyAndNotesMockResponsesProduceOnlyLocalQueries() {
        val money = decode("money", """{"action":"query_money","metric":"expense","period":"this_month"}""")
        val notes = decode("notes", """{"action":"query_notes","metric":"notes","text":"test"}""")
        assertTrue((money as AiRunOutcome.Proposed).proposal.action is AiAction.QueryMoney)
        assertTrue((notes as AiRunOutcome.Proposed).proposal.action is AiAction.QueryNotes)
        assertTrue(decode("money", """{"action":"query_notes","metric":"notes","text":"test"}""") is AiRunOutcome.Failed)
        assertTrue(decode("money", """{"action":"add_transaction","amount":10}""") is AiRunOutcome.Failed)
        assertTrue(CloudflareAskClient.decode(200, "not JSON", CloudModule.Money, id, today) is AiRunOutcome.Failed)
    }

    @Test fun errorsDoNotEchoServerPayload() {
        val statuses = listOf(401, 403, 404, 408, 429, 500, 503, 504)
        for (status in statuses) {
            val result = CloudflareAskClient.decode(status, """{"message":"private dummy server text"}""", CloudModule.Money, id, today)
            assertTrue(result is AiRunOutcome.Failed)
            assertFalse((result as AiRunOutcome.Failed).message.contains("private dummy"))
        }
        assertFalse(CloudflareAskClient.validToken("short"))
    }

    @Test fun authenticationUsesDedicatedEndpointAndRequiresExplicitSuccess() {
        val request = CloudflareAskClient.authenticationRequest(token)
        assertEquals("/webhook/orbit-ai/v1/auth", request.url.encodedPath)
        assertEquals("POST", request.method)
        assertEquals(token, request.header("X-Orbit-Token"))
        assertEquals(0L, request.body!!.contentLength())
        val success = """{"version":1,"ok":true,"authenticated":true}"""
        assertNull(CloudflareAskClient.authenticationError(200, success))
        assertNotNull(CloudflareAskClient.authenticationError(200, """{"status":"ok"}"""))
        assertNotNull(CloudflareAskClient.authenticationError(200, """{"version":1,"ok":true,"authenticated":false}"""))
        for (status in listOf(401, 404, 429, 503, 504)) {
            assertNotNull(CloudflareAskClient.authenticationError(status, success))
        }
    }

    @Test fun workerFailuresIdentifyProviderWithoutDisplayingRawError() {
        val errors = mapOf(
            "provider_error" to 502,
            "provider_timeout" to 504,
            "provider_not_configured" to 503,
            "invalid_provider_response" to 502,
            "plan_refused" to 422,
        )
        for (module in CloudModule.entries) {
            for ((code, status) in errors) {
                val body = """{"error":{"code":"$code","message":"private dummy upstream text"}}"""
                val result = CloudflareAskClient.decode(status, body, module, id, today) as AiRunOutcome.Failed
                assertTrue(result.message.contains(module.provider))
                assertFalse(result.message.contains("private dummy"))
            }
        }
    }

    @Test fun pastedTokensTrimOnlySurroundingWhitespace() {
        assertEquals(token, CloudflareAskClient.pastedToken(" \t$token\r\n "))
        assertEquals("a".repeat(256), CloudflareAskClient.pastedToken(" " + "a".repeat(256) + " "))
        assertNull(CloudflareAskClient.pastedToken("a".repeat(257)))
        assertNull(CloudflareAskClient.pastedToken(token.replace("-", " ")))
        assertNull(CloudflareAskClient.pastedToken("   "))
    }

    private fun decode(module: String, proposal: String): AiRunOutcome {
        val envelope = """{"version":1,"request_id":"$id","ok":true,"module":"$module","proposal":$proposal}"""
        return CloudflareAskClient.decode(200, envelope, if (module == "money") CloudModule.Money else CloudModule.Notes, id, today)
    }
}
