package com.flowpilot.app.ai

import java.io.ByteArrayOutputStream
import java.net.HttpURLConnection
import java.net.URL
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class ProviderContractTest {
    internal class Fixture(url: URL, val response: String, val status: Int = 200) : HttpURLConnection(url) {
        val posted = ByteArrayOutputStream()
        var closed = false
        override fun getResponseCode() = status
        override fun getInputStream() = response.byteInputStream()
        override fun getOutputStream() = posted
        override fun disconnect() { closed = true }
        override fun usingProxy() = false
        override fun connect() = Unit
    }

    @Test fun exerciseAllAdaptersWithoutExternalRequests() = runBlocking {
        for (v in Vendor.entries) {
            val p = Profile(v, if (v == Vendor.CUSTOM) "https://api.example.org/v1" else v.base,
                if (v == Vendor.OLLAMA) "" else "test-access-token", "model-1")
            val requests = mutableListOf<Fixture>()
            val client = AiTransport { url ->
                val response = when {
                    url.path.endsWith("/key") -> """{"data":{}}"""
                    url.path.endsWith("/models") -> """{"data":[{"id":"model-1"}]}"""
                    v == Vendor.CLAUDE -> """event: content_block_delta
data: {"type":"content_block_delta","delta":{"type":"text_delta","text":"FLOWPILOT\nOK"}}
data: {"type":"message_stop"}
"""
                    else -> """data: {"choices":[{"delta":{"content":"FLOWPILOT\nOK"}}]}
data: [DONE]
"""
                }
                Fixture(url,response).also { requests.add(it) }
            }
            assertEquals(listOf("model-1"),client.models(p))
            assertEquals("FLOWPILOT\nOK",client.answer(p,"flow","request"){})
            if (v == Vendor.OPENROUTER) assertTrue(requests.first().url.path.endsWith("/key"))
            assertTrue(requests.last().url.path.endsWith(if (v == Vendor.CLAUDE) "/messages" else "/chat/completions"))
            requests.forEach { connection ->
                assertFalse(connection.instanceFollowRedirects)
                assertTrue(connection.closed)
                assertTrue(connection.url.toString().startsWith(p.base + "/"))
                when (v) {
                    Vendor.CLAUDE -> assertEquals(p.key,connection.getRequestProperty("x-api-key"))
                    Vendor.OLLAMA -> assertNull(connection.getRequestProperty("Authorization"))
                    else -> assertEquals("Bearer " + p.key,connection.getRequestProperty("Authorization"))
                }
            }
        }
    }

    @Test fun redirectsAuthAndRateLimitsFailClosed() = runBlocking {
        val p = Profile(Vendor.OPENAI,Vendor.OPENAI.base,"synthetic","test")
        for (code in listOf(302, 401, 403, 404, 429, 503)) {
            val client = AiTransport { Fixture(it,"sensitive error",code) }
            val failure = runCatching { client.models(p) }.exceptionOrNull()
            assertEquals(code,(failure as ProviderFailure).code)
            assertFalse(failure.toString().contains("sensitive"))
        }
    }
}
