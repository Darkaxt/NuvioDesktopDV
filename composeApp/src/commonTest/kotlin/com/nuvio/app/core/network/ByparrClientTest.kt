package com.nuvio.app.core.network

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ByparrClientTest {
    private val page = "https://www.imdb.com/title/tt123/reviews/"
    private val endpoint = "http://relay.local:8191"
    private val challenge = PublicMetadataResponse(403, page, "challenge", mapOf("CF-Mitigated" to "challenge"))
    private val answer = """{"status":"ok","solution":{"status":200,"url":"$page","response":"<html>public text</html>","headers":{"Set-Cookie":"do not replay","Content-Type":"text/html"}}}"""

    @Test fun addressNormalization() {
        assertEquals(endpoint, normalizeByparrAddress(" $endpoint/v1/ "))
        assertEquals("https://relay.example/path", normalizeByparrAddress("https://relay.example/path/v1"))
        assertEquals("http://[::1]:8191", normalizeByparrAddress("http://[::1]:8191/"))
        listOf("", "relay.local", "ftp://relay.local", "https://user:pass@relay.local", "$endpoint?k=x", "$endpoint#x", "https://", "http://relay:99999").forEach {
            assertNull(normalizeByparrAddress(it), it)
        }
    }

    @Test fun disabledAndOrdinaryRefusalsNeverUseRelay() = runTest {
        val disabled = ByparrClient({ null }) { _, _ -> error("unexpected relay") }
        assertEquals(challenge, disabled.get(page) { challenge })
        val client = ByparrClient({ endpoint }) { _, _ -> error("unexpected relay") }
        for (status in listOf(200, 401, 403, 404, 429, 500, 503)) {
            val response = PublicMetadataResponse(status, page, "body")
            assertEquals(response, client.get(page) { response })
        }
        assertEquals(challenge, client.get(page, followRedirects = false) { challenge })
        assertEquals(challenge, client.get("https://private.example/path") { challenge })
    }

    @Test fun challengeUsesExactlyOneAnonymousRequest() = runTest {
        var calls = 0
        val client = ByparrClient({ endpoint }) { url, payload ->
            calls++
            assertEquals("$endpoint/v1", url)
            val json = Json.parseToJsonElement(requireNotNull(payload)).jsonObject
            assertEquals(setOf("cmd", "url", "maxTimeout"), json.keys)
            assertEquals("request.get", json.getValue("cmd").jsonPrimitive.content)
            assertEquals(page, json.getValue("url").jsonPrimitive.content)
            PublicMetadataResponse(200, url, answer)
        }
        val output = client.get(page) { challenge }
        assertEquals(1, calls)
        assertEquals("<html>public text</html>", output.body)
        assertEquals(mapOf("content-type" to "text/html"), output.headers)
    }

    @Test fun renderingIsRestrictedAndDoesNotReplayAuthentication() = runTest {
        val client = ByparrClient({ endpoint }) { url, _ -> PublicMetadataResponse(200, url, answer) }
        assertEquals(200, client.render(page).status)
        assertTrue(isPublicMetadataUrl("https://www.rottentomatoes.com/m/dreamquil/reviews/all-audience"))
        assertTrue(isPublicMetadataUrl("https://myanimelist.net/anime/1/x/reviews"))
        for (url in listOf("http://localhost/", "$page?token=secret", "https://imdb.com.evil/title/tt123/reviews/", "https://www.imdb.com@evil/title/tt123/reviews/", "https://www.imdb.com/title/tt123/image.jpg")) {
            assertFalse(isPublicMetadataUrl(url))
            assertFailsWith<IllegalArgumentException> { client.render(url) }
        }
    }

    @Test fun incompleteSuccessfulHtmlCanBeRenderedWithoutRetryingGenericRefusals() = runTest {
        var calls = 0
        val client = ByparrClient({ endpoint }) { url, _ ->
            calls++
            PublicMetadataResponse(200, url, answer)
        }
        val direct = PublicMetadataResponse(200, page, "empty HTML")
        assertEquals(direct, client.get(page) { direct })
        assertEquals("<html>public text</html>", client.get(page, requiresBrowserRender = { it.body == "empty HTML" }) { direct }.body)
        val denied = direct.copy(status = 401)
        assertEquals(denied, client.get(page, requiresBrowserRender = { true }) { denied })
        assertEquals(1, calls)
    }

    @Test fun relayTimeoutDoesNotSwallowTheCallersCancellation() = runTest {
        val client = ByparrClient({ endpoint }) { _, _ -> delay(120_000); error("too late") }
        assertFailsWith<ByparrFailure> { client.render(page) }
        assertFailsWith<TimeoutCancellationException> { withTimeout(1_000) { client.render(page) } }
    }

    @Test fun malformedOrWrongTitleIsNotSuccess() = runTest {
        for (body in listOf("not JSON", "{}", answer.replace("tt123", "tt456"), answer.replace("\"status\":200", "\"status\":403"), answer.replace("text/html", "image/png"), answer.replace("\"status\":200", "\"status\":[]"))) {
            val client = ByparrClient({ endpoint }) { url, _ -> PublicMetadataResponse(200, url, body) }
            assertFailsWith<ByparrFailure> { client.render(page) }
        }
        val client = ByparrClient({ endpoint }) { _, _ -> throw Exception("secret $endpoint") }
        val failure = assertFailsWith<ByparrFailure> { client.render(page) }
        assertFalse(failure.message.orEmpty().contains(endpoint))
    }

    @Test fun readinessDistinguishesSafeFailures() = runTest {
        val offline = ByparrClient({ endpoint }) { _, _ -> error("private address $endpoint") }
        assertEquals(ByparrReadiness.UNREACHABLE, offline.checkReady())
        val slow = ByparrClient({ endpoint }) { _, _ -> delay(30_000); error("too late") }
        assertEquals(ByparrReadiness.TIMED_OUT, slow.checkReady())
        val connectTimeout = ByparrClient({ endpoint }) { _, _ -> throw ByparrNetworkTimeout() }
        assertEquals(ByparrReadiness.TIMED_OUT, connectTimeout.checkReady())
        val wrong = ByparrClient({ endpoint }) { url, _ -> PublicMetadataResponse(200, url, "not JSON") }
        assertEquals(ByparrReadiness.WRONG_SERVICE, wrong.checkReady())
        assertEquals(ByparrReadiness.NOT_CONFIGURED, ByparrClient({ null }) { _, _ -> error("unexpected") }.checkReady())
    }

    @Test fun matchingProviderRateLimitIsPreservedButServiceFailureIsNot() = runTest {
        val limited = answer.replace("\"status\":200", "\"status\":429")
            .replace("\"Content-Type\":\"text/html\"", "\"Retry-After\":\"30\"")
        val client = ByparrClient({ endpoint }) { url, _ -> PublicMetadataResponse(200, url, limited) }
        val response = client.render(page)
        assertEquals(429, response.status)
        assertEquals(mapOf("Retry-After" to "30"), response.headers)
        val noDelay = ByparrClient({ endpoint }) { url, _ -> PublicMetadataResponse(200, url, limited.replace("30", "unknown")) }
        assertEquals(emptyMap<String, String>(), noDelay.render(page).headers)
        val wrongTitle = ByparrClient({ endpoint }) { url, _ -> PublicMetadataResponse(200, url, limited.replace("tt123", "tt456")) }
        assertFailsWith<ByparrFailure> { wrongTitle.render(page) }
        val relayLimited = ByparrClient({ endpoint }) { url, _ -> PublicMetadataResponse(429, url, limited) }
        assertFailsWith<ByparrFailure> { relayLimited.render(page) }
    }

    @Test fun emptyRenderedDocumentIsRetryableFailure() = runTest {
        for (body in listOf("", "   ")) {
            val empty = answer.replace("<html>public text</html>", body)
            val client = ByparrClient({ endpoint }) { url, _ -> PublicMetadataResponse(200, url, empty) }
            assertFailsWith<ByparrFailure> { client.render(page) }
        }
        val populated = answer.replace("<html>public text</html>", "<html>No reviews</html>")
        assertEquals(200, ByparrClient({ endpoint }) { url, _ -> PublicMetadataResponse(200, url, populated) }.render(page).status)
    }

    @Test fun readinessAndCancellation() = runTest {
        val client = ByparrClient({ endpoint }) { url, body ->
            assertEquals("$endpoint/ready", url)
            assertNull(body)
            PublicMetadataResponse(200, url, """{"status":"ok","browser":{}}""")
        }
        assertEquals(ByparrReadiness.READY, client.checkReady())
        val unavailable = ByparrClient({ endpoint }) { url, _ -> PublicMetadataResponse(302, url, "") }
        assertEquals(ByparrReadiness.WRONG_SERVICE, unavailable.checkReady())
        val canceled = ByparrClient({ endpoint }) { _, _ -> throw CancellationException("cancelled") }
        assertFailsWith<CancellationException> { canceled.render(page) }
        assertFailsWith<CancellationException> { canceled.checkReady() }
    }
}
