package com.qualityhoarder.analysis

import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test

class OpenRouterClientTest {
    private val key = "sk-or-v1-SECRETKEY123"
    private lateinit var server: MockWebServer
    private lateinit var client: OpenRouterClient

    @Before fun setUp() {
        server = MockWebServer()
        server.start()
        client = OpenRouterClient(key, OpenRouterClient.defaultHttpClient(), server.url("/"))
    }

    @After fun tearDown() = server.shutdown()

    private fun ok(content: String = "\"<b>What happens</b>\\nA cat.\"", usage: String = """{"cost":0.42}""") =
        MockResponse().setBody(
            """{"id":"gen-1","choices":[{"index":0,"message":{"role":"assistant","content":$content}}],"usage":$usage}""",
        )

    private fun body(): JsonObject = Json.parseToJsonElement(server.takeRequest().body.readUtf8()).jsonObject

    private suspend fun kindOf(block: suspend () -> Unit): ModelErrorKind {
        try {
            block()
        } catch (e: ModelException) {
            return e.kind
        }
        fail("expected a ModelException")
        throw AssertionError()
    }

    @Test fun theProductionClientNeverRetriesSilentlyAndWaitsForSlowAnswers() {
        val c = OpenRouterClient.defaultHttpClient()
        assertFalse(c.retryOnConnectionFailure)
        assertEquals(30_000, c.connectTimeoutMillis)
        assertEquals(180_000, c.readTimeoutMillis)
        assertTrue(c.interceptors.isEmpty() && c.networkInterceptors.isEmpty())
    }

    @Test fun analyzePostsTheModelTheFramesAndTheAudio() = runBlocking {
        server.enqueue(ok())
        val r = client.analyze("the prompt", listOf(byteArrayOf(1, 2, 3), byteArrayOf(4, 5)), byteArrayOf(9, 8, 7))
        assertEquals("<b>What happens</b>\nA cat.", r.text)
        assertEquals(0.42, r.costUsd!!, 1e-12)

        val req = server.takeRequest()
        assertEquals("POST", req.method)
        assertEquals("/api/v1/chat/completions", req.path)
        assertEquals("Bearer $key", req.getHeader("Authorization"))
        assertEquals("QualityHoarder", req.getHeader("X-Title"))
        assertTrue(req.getHeader("Content-Type")!!.startsWith("application/json"))

        val json = Json.parseToJsonElement(req.body.readUtf8()).jsonObject
        assertEquals("openai/gpt-6.3-astra", json["model"]!!.jsonPrimitive.content)
        assertEquals(16000, json["max_tokens"]!!.jsonPrimitive.int)
        val messages = json["messages"]!!.jsonArray
        assertEquals(2, messages.size)
        val system = messages[0].jsonObject
        assertEquals("system", system["role"]!!.jsonPrimitive.content)
        assertEquals(AnalysisPrompt.SYSTEM, system["content"]!!.jsonPrimitive.content)
        val user = messages[1].jsonObject
        assertEquals("user", user["role"]!!.jsonPrimitive.content)
        val parts = user["content"]!!.jsonArray.map { it.jsonObject }
        assertEquals(listOf("text", "image_url", "image_url", "input_audio"), parts.map { it["type"]!!.jsonPrimitive.content })
        assertEquals("the prompt", parts[0]["text"]!!.jsonPrimitive.content)
        assertEquals("data:image/jpeg;base64,AQID", parts[1]["image_url"]!!.jsonObject["url"]!!.jsonPrimitive.content)
        assertEquals("data:image/jpeg;base64,BAU=", parts[2]["image_url"]!!.jsonObject["url"]!!.jsonPrimitive.content)
        val audio = parts[3]["input_audio"]!!.jsonObject
        assertEquals("CQgH", audio["data"]!!.jsonPrimitive.content)
        assertEquals("wav", audio["format"]!!.jsonPrimitive.content)
    }

    @Test fun noAudioMeansNoAudioPart() = runBlocking {
        server.enqueue(ok())
        client.analyze("p", listOf(byteArrayOf(1)), null)
        val parts = body()["messages"]!!.jsonArray[1].jsonObject["content"]!!.jsonArray
        assertEquals(listOf("text", "image_url"), parts.map { it.jsonObject["type"]!!.jsonPrimitive.content })
    }

    @Test fun refineSendsTextOnly() = runBlocking {
        server.enqueue(ok(content = "\"revised\""))
        assertEquals("revised", client.refine("make it shorter").text)
        val parts = body()["messages"]!!.jsonArray[1].jsonObject["content"]!!.jsonArray
        assertEquals(1, parts.size)
        assertEquals("make it shorter", parts[0].jsonObject["text"]!!.jsonPrimitive.content)
    }

    @Test fun aMissingCostIsNull() = runBlocking {
        server.enqueue(ok(usage = """{"prompt_tokens":10}"""))
        assertNull(client.refine("p").costUsd)
        server.enqueue(MockResponse().setBody("""{"choices":[{"message":{"content":"x"}}]}"""))
        assertNull(client.refine("p").costUsd)
    }

    @Test fun contentGivenAsPartsIsJoined() = runBlocking {
        server.enqueue(ok(content = """[{"type":"text","text":"one "},{"type":"text","text":"two"}]"""))
        assertEquals("one two", client.refine("p").text)
    }

    @Test fun aFinishedAnswerIsNotTruncated() = runBlocking {
        server.enqueue(
            MockResponse().setBody("""{"choices":[{"finish_reason":"stop","message":{"content":"done"}}],"usage":{"cost":0.2}}"""),
        )
        assertEquals(ModelResult("done", 0.2, truncated = false), client.refine("p"))
    }

    @Test fun anAnswerCutOffAtTheTokenLimitIsKeptAndMarked() = runBlocking {
        server.enqueue(
            MockResponse().setBody("""{"choices":[{"finish_reason":"length","message":{"content":"half an ans"}}],"usage":{"cost":0.6}}"""),
        )
        assertEquals(ModelResult("half an ans", 0.6, truncated = true), client.refine("p"))
    }

    @Test fun anEmptyAnswerStillReportsWhatItCost() = runBlocking {
        server.enqueue(
            MockResponse().setBody("""{"choices":[{"finish_reason":"length","message":{"content":""}}],"usage":{"cost":0.31}}"""),
        )
        try {
            client.refine("p")
            fail("expected a ModelException")
        } catch (e: ModelException) {
            assertEquals(ModelErrorKind.EMPTY, e.kind)
            assertEquals(0.31, e.costUsd!!, 1e-12)
        }
        server.enqueue(MockResponse().setBody("""{"choices":[{"message":{"content":null}}]}"""))
        try {
            client.refine("p")
            fail("expected a ModelException")
        } catch (e: ModelException) {
            assertNull(e.costUsd)
        }
        server.enqueue(MockResponse().setResponseCode(402).setBody("""{"error":{"code":402},"usage":{"cost":1.0}}"""))
        try {
            client.refine("p")
            fail("expected a ModelException")
        } catch (e: ModelException) {
            assertNull("an HTTP error is not billed", e.costUsd)
        }
    }

    @Test fun statusCodesMapToKinds() = runBlocking {
        val cases = listOf(
            401 to ModelErrorKind.KEY_REJECTED,
            402 to ModelErrorKind.NO_CREDITS,
            429 to ModelErrorKind.BUSY,
            408 to ModelErrorKind.BUSY,
            500 to ModelErrorKind.BUSY,
            503 to ModelErrorKind.BUSY,
            400 to ModelErrorKind.REFUSED,
            403 to ModelErrorKind.REFUSED,
        )
        for ((code, kind) in cases) {
            server.enqueue(MockResponse().setResponseCode(code).setBody("""{"error":{"code":$code,"message":"nope"}}"""))
            assertEquals("HTTP $code", kind, kindOf { client.refine("p") })
        }
    }

    @Test fun anErrorInsideAnOkBodyIsMappedToo() = runBlocking {
        server.enqueue(MockResponse().setBody("""{"error":{"code":402,"message":"Insufficient credits"}}"""))
        assertEquals(ModelErrorKind.NO_CREDITS, kindOf { client.refine("p") })
    }

    @Test fun anEmptyAnswerIsEmpty() = runBlocking {
        val bodies = listOf(
            """{"choices":[{"message":{"content":null}}]}""",
            """{"choices":[{"message":{"content":"   "}}]}""",
            """{"choices":[]}""",
            """{"usage":{"cost":0.1}}""",
            "not json",
        )
        for (b in bodies) {
            server.enqueue(MockResponse().setBody(b))
            assertEquals(b, ModelErrorKind.EMPTY, kindOf { client.refine("p") })
        }
    }

    @Test fun aNetworkFailureIsNetwork() = runBlocking {
        val dead = MockWebServer().also { it.start() }
        val url = dead.url("/")
        dead.shutdown()
        val c = OpenRouterClient(key, OpenRouterClient.defaultHttpClient(), url)
        assertEquals(ModelErrorKind.NETWORK, kindOf { c.analyze("p", emptyList(), null) })
    }

    @Test fun aBlankKeyIsRejectedWithoutACall() = runBlocking {
        val c = OpenRouterClient("  ", OpenRouterClient.defaultHttpClient(), server.url("/"))
        assertEquals(ModelErrorKind.KEY_REJECTED, kindOf { c.refine("p") })
        assertEquals(0, server.requestCount)
    }

    @Test fun theKeyAndTheBodyNeverAppearInTheException() = runBlocking {
        val echo = """{"error":{"code":401,"message":"bad key $key"}}"""
        for (code in listOf(401, 500, 200)) {
            server.enqueue(MockResponse().setResponseCode(code).setBody(if (code == 200) "oops $key" else echo))
            try {
                client.refine("p")
                fail("expected a ModelException")
            } catch (e: ModelException) {
                var t: Throwable? = e
                while (t != null) {
                    val msg = t.message.orEmpty() + t.toString()
                    assertFalse(msg, msg.contains(key))
                    assertFalse(msg, msg.contains("bad key"))
                    t = t.cause
                }
            }
        }
    }
}
