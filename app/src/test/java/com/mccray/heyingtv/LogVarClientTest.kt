package com.mccray.heyingtv

import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.runBlocking
import okhttp3.Call
import okhttp3.EventListener
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.SocketPolicy
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class LogVarClientTest {
    @Test fun normalizesWithoutDecodingProxyTokenOrDuplicatingVersion() = runBlocking {
        MockWebServer().use { server ->
            server.start()
            val client = LogVarClient()
            for (prefix in listOf("proxy/a%2Fb/", "proxy/a%2Fb/api/v2/")) {
                server.enqueue(json("""{"success":true,"errorCode":0,"animes":[]}"""))
                client.probe(api(server, prefix))
                val request = server.takeRequest()
                assertEquals("/proxy/a%2Fb/api/v2/search/anime?keyword=", request.path)
                assertNull(request.getHeader("X-Emby-Token"))
                assertNull(request.getHeader("Authorization"))
            }
        }
    }

    @Test fun rejectsUnsafeAddressesAndRedactsApiToString() {
        for (url in listOf("ftp://host/token", "https://user:pass@host/token", "https://host/token?key=secret",
            "https://host/token#secret", "https://host/a/%2E%2e/token", "https://host/a\\token")) {
            assertNull(normalizeDanmakuUrl(url))
        }
        assertEquals("https://example.com/proxy/a%2Fb/", normalizeDanmakuUrl(" https://example.com/proxy/a%2Fb "))
        assertFalse(DanmakuApi("1", "name", "https://host/private-secret").toString().contains("private-secret"))
    }

    @Test fun probeAcceptsEmptyResultsButRejectsHtmlMalformedShapeAndFailedStatus() = runBlocking {
        MockWebServer().use { server ->
            server.start()
            val client = LogVarClient()
            for (payload in listOf("<html>login</html>", "{}", """{"success":true,"animes":{}}""",
                """{"success":false,"errorCode":0,"animes":[]}""",
                """{"success":true,"errorCode":401,"errorMessage":"secret-url","animes":[]}""")) {
                server.enqueue(json(payload))
                val error = failure { client.probe(api(server)) }
                assertFalse(error.message.orEmpty().contains("secret-url"))
            }
        }
    }

    @Test fun neverFollowsCrossOriginRedirectEvenWithInjectedRedirectingClient() = runBlocking {
        MockWebServer().use { server ->
            MockWebServer().use { other ->
                server.start()
                other.start()
                server.enqueue(MockResponse().setResponseCode(302).setHeader("Location", other.url("/leaked-token")))
                failure { LogVarClient(OkHttpClient()).probe(api(server)) }
                assertEquals(0, other.requestCount)
            }
        }
    }

    @Test fun exposesSafeAuthenticationRateLimitAndHttpErrors() = runBlocking {
        MockWebServer().use { server ->
            server.start()
            for (code in listOf(401, 403, 404, 429, 500)) {
                server.enqueue(MockResponse().setResponseCode(code).setBody("private-token"))
                val error = failure { LogVarClient().probe(api(server)) }
                assertFalse(error.toString().contains("private-token"))
                assertTrue(error.message.orEmpty().isNotBlank())
            }
        }
    }

    @Test fun onlyReturnsConfirmedMatchesAndKeepsAmbiguity() = runBlocking<Unit> {
        MockWebServer().use { server ->
            server.start()
            val candidate = """{"episodeId":10001,"animeTitle":"作品","episodeTitle":"第 1 集"}"""
            val client = LogVarClient()
            server.enqueue(json("""{"success":true,"errorCode":0,"isMatched":false,"matches":[$candidate]}"""))
            assertTrue(client.match(api(server), "作品.S01E01.mkv").isEmpty())
            val request = server.takeRequest()
            assertEquals("POST", request.method)
            assertEquals("/private/api/v2/match", request.path)
            assertEquals("作品.S01E01.mkv", org.json.JSONObject(request.body.readUtf8()).getString("fileName"))
            server.enqueue(json("""{"success":true,"isMatched":true,"matches":[$candidate,$candidate]}"""))
            assertEquals(2, client.match(api(server), "作品.S01E01.mkv").size)
            server.enqueue(json("""{"success":true,"matches":[$candidate]}"""))
            failure { client.match(api(server), "作品.S01E01.mkv") }
        }
    }

    @Test fun readsOfficialSearchAndBangumiEnvelopesAndOpaqueIds() = runBlocking {
        MockWebServer().use { server ->
            server.start()
            val client = LogVarClient()
            server.enqueue(json("""{"success":true,"errorCode":0,"animes":[{"animeId":111,"animeTitle":"作品","source":"bilibili","type":"TV","episodeCount":12}]}"""))
            assertEquals(listOf(DanmakuAnime("111", "作品", "bilibili", "TV", 12)), client.search(api(server), "作品 & 续篇"))
            assertEquals("作品 & 续篇", server.takeRequest().requestUrl!!.queryParameter("keyword"))
            server.enqueue(json("""{"success":true,"bangumi":{"episodes":[{"episodeId":"source/opaque","episodeTitle":"第 1 集"}]}}"""))
            assertEquals(listOf(DanmakuEpisode("source/opaque", "第 1 集")), client.episodes(api(server), "111"))
        }
    }

    @Test fun requestsJsonAndUsesLogVarFourFieldColorNotBilibiliFontSize() = runBlocking {
        MockWebServer().use { server ->
            server.start()
            server.enqueue(json("""{"count":3,"comments":[{"p":"2.25,5,16711680,[bilibili]","m":"顶部"},{"p":"1,4,255,[qq]","m":"底部"},{"p":"0,1,0,[qiyi]","m":"黑色"}]}"""))
            assertEquals(listOf(
                DanmakuComment(0, DanmakuMode.Scroll, 0, "黑色"),
                DanmakuComment(1000, DanmakuMode.Bottom, 255, "底部"),
                DanmakuComment(2250, DanmakuMode.Top, 0xFF0000, "顶部"),
            ), LogVarClient().comments(api(server), "source/id"))
            assertEquals("/private/api/v2/comment/source%2Fid?format=json", server.takeRequest().path)
        }
    }

    @Test fun importsBilibiliXmlLocallyWithEntitiesAndCorrectColorColumn() {
        val xml = """<?xml version="1.0"?><i><d p="1.5,5,25,65280,0,0,hash,1">A &amp; B &lt;3</d><d p="0,4,25,255,0,0,hash,2"><![CDATA[底部]]></d></i>"""
        assertEquals(listOf(DanmakuComment(0, DanmakuMode.Bottom, 255, "底部"),
            DanmakuComment(1500, DanmakuMode.Top, 0x00FF00, "A & B <3")), parseDanmakuComments(xml))
    }

    @Test fun skipsInvalidTimesColorsModesAndOversizedMessages() {
        val p = listOf("NaN,1,1,x", "-1,1,1,x", "Infinity,1,1,x", "1,7,1,x", "1,8,1,x", "1,1,-1,x", "1,1,16777216,x")
        val entries = p.map { org.json.JSONObject().put("p", it).put("m", "bad") } +
            org.json.JSONObject().put("p", "1,1,1,x").put("m", "x".repeat(1001))
        assertTrue(parseDanmakuComments(org.json.JSONArray(entries).toString()).isEmpty())
        assertThrows(DanmakuException::class.java) { parseDanmakuComments("""<!DOCTYPE i [<!ENTITY x SYSTEM "file:///secret">]><i><d p="0,1,25,1">&x;</d></i>""") }
        assertThrows(DanmakuException::class.java) { parseDanmakuComments("<html/>") }
        assertThrows(DanmakuException::class.java) { parseDanmakuComments("""{"success":false,"comments":[]}""") }
    }

    @Test fun rejectsOversizedResponseBeforeReadingBody() = runBlocking<Unit> {
        MockWebServer().use { server ->
            server.start()
            server.enqueue(MockResponse().setHeader("Content-Length", 10 * 1024 * 1024 + 1))
            failure { LogVarClient().comments(api(server), "1") }
        }
    }

    @Test fun cancellationCancelsPendingNetworkCall() = runBlocking {
        MockWebServer().use { server ->
            server.start()
            server.enqueue(MockResponse().setSocketPolicy(SocketPolicy.NO_RESPONSE))
            val cancelled = AtomicBoolean()
            val http = OkHttpClient.Builder().eventListener(object : EventListener() {
                override fun canceled(call: Call) { cancelled.set(true) }
            }).build()
            val pending = async { LogVarClient(http).probe(api(server)) }
            // Wait for the actual request, not a timing guess, before cancelling.
            val recorded = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                server.takeRequest(2, TimeUnit.SECONDS)
            }
            assertEquals("/private/api/v2/search/anime?keyword=", recorded?.path)
            pending.cancelAndJoin()
            assertTrue(pending.isCancelled)
            assertTrue(cancelled.get())
        }
    }

    private fun api(server: MockWebServer, prefix: String = "private/") = DanmakuApi("test", "test", server.url("/$prefix").toString())
    private fun json(body: String) = MockResponse().setHeader("Content-Type", "application/json").setBody(body)
    private suspend fun failure(block: suspend () -> Unit): DanmakuException {
        try { block() } catch (error: DanmakuException) { return error }
        throw AssertionError("Expected a safe DanmakuException")
    }
}
