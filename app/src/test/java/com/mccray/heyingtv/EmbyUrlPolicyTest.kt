package com.mccray.heyingtv

import kotlinx.coroutines.runBlocking
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class EmbyUrlPolicyTest {
    private val origin = "https://emby.example/proxy/emby/".toHttpUrl()
    private val token = "emby-secret"
    private val identity = "Emby Client=\"HeyingTV\""

    @Test fun explicitProxyPathIsPreservedWithoutRootFallback() {
        assertEquals(listOf("https://emby.example/proxy/emby/"), embyBases("https://emby.example/proxy/emby").map { it.toString() })
        assertEquals(listOf("http://lan.example/", "http://lan.example/emby/"), embyBases("http://lan.example").map { it.toString() })
        assertEquals(listOf("https://lan.example/emby/", "https://lan.example/"), embyBases("https://lan.example/emby/").map { it.toString() })
    }

    @Test fun rejectsCredentialsQueriesAndPathNormalizationInUserInput() {
        listOf("https://user:password@emby.example", "https://emby.example/?api_key=secret",
            "https://emby.example/#fragment", "https://emby.example/a/%2e%2e/b",
            "https://emby.example/a%2fb", "https://emby.example\\other/", "emby.example", " https://emby.example").forEach {
            rejected { embyBases(it) }
        }
    }

    @Test fun loginEndpointKeepsProtocolPortAndReverseProxyPathIndependent() {
        assertEquals("http://192.0.2.10:8096/", loginBase(" 192.0.2.10 ").toString())
        assertEquals("https://emby.example/", loginBase("emby.example", https = true).toString())
        assertEquals(listOf("https://emby.example:8920/proxy/emby/"),
            embyBases(embyLoginAddress("emby.example", " 08920 ", true, "proxy/emby")).map { it.toString() })
        assertEquals("http://emby.example/", loginBase("emby.example", "80").toString())
        assertEquals(1, loginBase("emby.example", "1").port)
        assertEquals(65535, loginBase("emby.example", "65535").port)
    }

    @Test fun loginAcceptsBareAndBracketedIpv6() {
        assertEquals("http://[2001:db8::7]:8096/", loginBase("2001:db8::7").toString())
        assertEquals("https://[::1]:8920/", loginBase("[::1]", "8920", https = true).toString())
    }

    @Test fun loginRejectsMalformedFieldsInsteadOfChangingTheirMeaning() {
        for (host in listOf("", "https://emby.example", "emby.example:8096", "emby.example/proxy",
            "user@emby.example", "emby.example?next", "[::1]:8096", "[invalid]", "1::no-ip", "a\t.example")) {
            rejected { loginBase(host) }
        }
        for (port in listOf("0", "-1", "+80", "65536", "999999999999", "8 096", "８０")) {
            rejected { loginBase("emby.example", port) }
        }
        for (path in listOf("/proxy/../emby", "/a/%2e%2e", "/a%2fb", "/emby?token=x", "/emby#fragment", "/a\\b")) {
            rejected { loginBase("emby.example", path = path) }
        }
    }

    @Test fun loginPostsToTheConfiguredReverseProxyWithoutTrimmingCredentials() = runBlocking {
        MockWebServer().use { server ->
            server.enqueue(MockResponse().setBody("""{"AccessToken":"token","User":{"Id":"account"}}"""))
            val address = embyLoginAddress(server.hostName, server.port.toString(), false, "/proxy/emby")
            val connected = EmbyClient.connect(address, "viewer", " password ", "test-id", "test-device")
            val request = server.takeRequest()
            assertEquals("POST", request.method)
            assertEquals("/proxy/emby/Users/AuthenticateByName", request.path)
            assertEquals(" password ", org.json.JSONObject(request.body.readUtf8()).getString("Pw"))
            assertEquals("/proxy/emby/", connected.session().base.encodedPath)
        }
    }

    @Test fun restoredAccountUsesItsOwnNameAtTheConfiguredServer() = runBlocking {
        MockWebServer().use { server ->
            server.enqueue(MockResponse().setBody("""{"Id":"account","Name":" 客厅 访客 ","ServerName":"电影库"}"""))
            val client = EmbyClient.restore(EmbySession(server.url("/proxy/emby/"), "account", token), "test", "TV")

            assertEquals("客厅 访客", client.accountName())
            val request = server.takeRequest()
            assertEquals("/proxy/emby/Users/account", request.path)
            assertEquals(token, request.getHeader("X-Emby-Token"))
        }
    }

    @Test fun unnamedAccountDoesNotDisplayTheServerNameAsItsOwn() = runBlocking {
        MockWebServer().use { server ->
            server.enqueue(MockResponse().setBody("""{"Id":"account","ServerName":"电影库"}"""))
            val client = EmbyClient.restore(EmbySession(server.url("/emby/"), "account", token), "test", "TV")

            assertNull(client.accountName())
        }
    }

    private fun loginBase(host: String, port: String = "", https: Boolean = false, path: String = "") =
        embyBases(embyLoginAddress(host, port, https, path)).first()

    @Test fun strmRedirectStripsAllEmbyHeadersButKeepsSignedCdnQuery() {
        val url = resolveMediaUrl(origin,
            "https://cdn.example/movie.mp4?token=signed%2Bvalue&api_key=cdn-key&secret=$token&part=1", token)
        val original = Request.Builder().url(url).header("Authorization", "Bearer $token")
            .header("X-Emby-Token", token).header("X-Emby-Authorization", identity).header("Cookie", "session=secret").build()
        val request = scopedRequest(origin, original, token, identity, media = true)
        assertNull(request.header("Authorization"))
        assertNull(request.header("X-Emby-Token"))
        assertNull(request.header("X-Emby-Authorization"))
        assertNull(request.header("Cookie"))
        assertEquals("token=signed%2Bvalue&api_key=cdn-key&part=1", request.url.encodedQuery)
        assertFalse(request.url.toString().contains(token))
    }

    @Test fun absoluteHlsSegmentAndRelativeSegmentUseTheSameAuthPolicy() {
        val playlist = resolveMediaUrl(origin, "Videos/42/master.m3u8?api_key=$token", token)
        assertEquals("/proxy/emby/Videos/42/master.m3u8", playlist.encodedPath)
        assertNull(playlist.query)
        val localSegment = resolveMediaUrl(playlist, "hls/segment0.ts")
        val local = scopedRequest(origin, Request.Builder().url(localSegment).build(), token, identity, true)
        assertEquals(token, local.header("X-Emby-Token"))
        assertEquals(identity, local.header("X-Emby-Authorization"))
        val externalSegment = resolveMediaUrl(playlist, "https://cdn.example/segment0.ts?signature=a%2Fb%3D")
        val external = scopedRequest(origin, Request.Builder().url(externalSegment).build(), token, identity, true)
        assertNull(external.header("X-Emby-Token"))
        assertNull(external.header("X-Emby-Authorization"))
        assertEquals("signature=a%2Fb%3D", external.url.encodedQuery)
    }

    @Test fun redirectsReturningToEmbyRestoreOnlyCurrentCredentials() {
        val external = scopedRequest(origin, Request.Builder().url("https://cdn.example/video").build(), token, identity, true)
        val back = external.newBuilder().url("https://emby.example/proxy/emby/Videos/42/stream").build()
        assertEquals(token, scopedRequest(origin, back, token, identity, true).header("X-Emby-Token"))
        assertNull(scopedRequest(origin, back, null, identity, true).header("X-Emby-Token"))
    }

    @Test fun apiNeverFollowsStrmCrossOriginAndMediaCannotPost() {
        rejected { scopedRequest(origin, Request.Builder().url("https://cdn.example/video").build(), token, identity, false) }
        val post = Request.Builder().url(origin).post("{}".toRequestBody()).build()
        rejected { scopedRequest(origin, post, token, identity, true) }
    }

    @Test fun httpsConfigurationRejectsDowngradesAndDifferentPortGetsNoAuth() {
        rejected { resolveMediaUrl(origin, "http://cdn.example/video.mp4") }
        rejected { scopedRequest(origin, Request.Builder().url("http://emby.example/video").build(), token, identity, true) }
        val changedPort = scopedRequest(origin, Request.Builder().url("https://emby.example:9443/video").build(), token, identity, true)
        assertNull(changedPort.header("X-Emby-Token"))
        assertNull(changedPort.header("X-Emby-Authorization"))
        val httpOrigin = "http://lan.example/emby/".toHttpUrl()
        assertTrue(resolveMediaUrl(httpOrigin, "http://cdn.example/video").host == "cdn.example")
    }

    @Test fun onlyExactKnownTokenValuesAreRemovedWithoutReencodingSignatures() {
        val request = Request.Builder().url("https://cdn.example/video?dup=keep%2f&dup=$token&token=unrelated&flag&empty=&sig=a+b%2B%3D").build()
        val safe = scopedRequest(origin, request, token, identity, true)
        assertEquals("dup=keep%2f&token=unrelated&flag&empty=&sig=a+b%2B%3D", safe.url.encodedQuery)
    }

    @Test fun mediaAuthenticationUsesFinalResponseOriginNotInitialRequest() {
        MockWebServer().use { emby ->
            MockWebServer().use { cdn ->
                emby.start()
                cdn.start()
                val client = EmbyClient.restore(EmbySession(emby.url("/prefix/"), "user", token), "test", "TV")
                val request = Request.Builder().url(emby.url("/prefix/Videos/42/stream?Static=true")).build()
                emby.enqueue(MockResponse().setResponseCode(401))
                val auth = assertThrows(EmbyMediaAuthenticationException::class.java) {
                    client.mediaClient.newCall(request).execute().close()
                }
                assertFalse(auth.message.orEmpty().contains("/prefix/"))
                assertEquals(token, emby.takeRequest().getHeader("X-Emby-Token"))

                emby.enqueue(MockResponse().setResponseCode(302).setHeader("Location", cdn.url("/movie.mp4")))
                cdn.enqueue(MockResponse().setResponseCode(401))
                client.mediaClient.newCall(request).execute().use { assertEquals(401, it.code) }
                assertEquals(token, emby.takeRequest().getHeader("X-Emby-Token"))
                assertNull(cdn.takeRequest().getHeader("X-Emby-Token"))
            }
        }
    }

    private fun rejected(block: () -> Unit) {
        try { block(); fail("Expected URL policy rejection") } catch (_: EmbyException) { }
    }
}
