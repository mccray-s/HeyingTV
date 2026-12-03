package com.mccray.heyingtv

import java.io.IOException
import java.util.concurrent.TimeUnit
import okhttp3.Call
import okhttp3.HttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.SocketPolicy
import org.junit.Assert.*
import org.junit.Test

class PlaybackRangeTransportTest {
    @Test fun coldBackgroundWarmBootstrapsOnlyFromVerifiedRedirectedRange() {
        MockWebServer().use { origin -> MockWebServer().use { cdn ->
            origin.start(); cdn.start()
            val url = origin.url("/media")
            val target = cdn.url("/file")
            val scoped = OkHttpClient.Builder().addNetworkInterceptor { chain ->
                chain.proceed(scopedRequest(url, chain.request(), "test-token", "test-device", true))
            }.build()
            val transport = PlaybackRangeTransport(url, scoped)
            val background = transport.background(4)
            assertTrue(transport.usable)
            assertNull(transport.length)
            fails { read(background, url) }
            fails { read(background, url, "bytes=0-") }
            assertEquals(0, origin.requestCount)
            origin.enqueue(MockResponse().setResponseCode(302).addHeader("Location", target))
            cdn.enqueue(part(0, 1))
            assertEquals("ab", read(background, url, "bytes=0-1"))
            val initial = origin.takeRequest()
            assertEquals("test-token", initial.getHeader("X-Emby-Token"))
            assertNull(initial.getHeader("If-Range"))
            val redirected = cdn.takeRequest()
            assertNull(redirected.getHeader("X-Emby-Token"))
            assertNull(redirected.getHeader("If-Range"))
            assertEquals("bytes=0-1", redirected.getHeader("Range"))
            assertEquals(8L, transport.length)
            assertTrue(transport.usable)
            cdn.enqueue(part(2, 3))
            assertEquals("cd", read(background, url, "bytes=2-3"))
            assertEquals("\"v1\"", cdn.takeRequest().getHeader("If-Range"))
            assertEquals(1, origin.requestCount)
        } }
    }

    @Test fun coldAdmissionCannotReplaceIdentityObservedByRacingForeground() {
        MockWebServer().use { server ->
            server.start()
            val url = server.url("/file")
            val transport = PlaybackRangeTransport(url, OkHttpClient())
            val cold = transport.background(2).newCall(request(url, "bytes=0-1"))
            server.enqueue(full())
            assertEquals("abcdefgh", read(transport.playback, url))
            assertEquals(8L, transport.length)
            server.enqueue(part(0, 1).setHeader("ETag", "\"v2\""))
            fails { cold.execute().use { it.body!!.string() } }
            assertFalse(transport.usable)
            assertNull(transport.length)
            assertEquals(2, server.requestCount)
        }
    }

    @Test fun boundedReadVerifiesIdentityAndUsesRecordedRedirectTarget() {
        MockWebServer().use { origin -> MockWebServer().use { cdn ->
            origin.start(); cdn.start()
            val url = origin.url("/media")
            val target = cdn.url("/file")
            val scoped = OkHttpClient.Builder().addNetworkInterceptor { chain ->
                chain.proceed(scopedRequest(url, chain.request(), "test-token", "test-device", true))
            }.build()
            origin.enqueue(MockResponse().setResponseCode(302).addHeader("Location", target))
            cdn.enqueue(full())
            val transport = PlaybackRangeTransport(url, scoped)
            assertTrue(transport.usable)
            assertNull(transport.length)
            assertEquals("abcdefgh", read(transport.playback, url))
            assertEquals("test-token", origin.takeRequest().getHeader("X-Emby-Token"))
            assertNull(cdn.takeRequest().getHeader("X-Emby-Token"))
            cdn.enqueue(part(2, 5))
            assertEquals("cdef", read(transport.background(4), url, "bytes=2-5"))
            val request = cdn.takeRequest()
            assertEquals("bytes=2-5", request.getHeader("Range"))
            assertEquals("\"v1\"", request.getHeader("If-Range"))
            assertNull(request.getHeader("X-Emby-Token"))
            assertEquals(8L, transport.length)
            assertEquals(1, origin.requestCount)
        } }
    }

    @Test fun ifRangeIsNeverForwardedToRedirectedTarget() {
        MockWebServer().use { server -> MockWebServer().use { other ->
            server.start(); other.start()
            val url = server.url("/file")
            val transport = PlaybackRangeTransport(url, OkHttpClient())
            server.enqueue(full()); read(transport.playback, url); server.takeRequest()
            server.enqueue(MockResponse().setResponseCode(302).addHeader("Location", other.url("/changed")))
            other.enqueue(part(0, 1))
            fails { read(transport.background(2), url, "bytes=0-1") }
            assertEquals("\"v1\"", server.takeRequest().getHeader("If-Range"))
            assertNull(other.takeRequest().getHeader("If-Range"))
            assertFalse(transport.usable)
        } }
    }

    @Test fun unusableOptionalResponsesDoNotInvalidateVerifiedForeground() {
        val invalid = listOf(
            full(),
            part(0, 1).setHeader("Cache-Control", "no-store"),
            part(1, 2),
            part(0, 2),
            part(0, 1).setHeader("Content-Range", "bytes 0-1/1"),
            part(0, 1).setHeader("Content-Range", "bytes 0-1/*"),
            part(0, 1).setHeader("Content-Range", "bytes 0-999999999999999999999/8"),
            part(0, 1).setHeader("Content-Type", "text/html"),
            part(0, 1).setHeader("Content-Encoding", "gzip"),
            MockResponse().setResponseCode(416).setHeader("Content-Range", "bytes */8"),
        )
        invalid.forEach { response -> MockWebServer().use { server ->
            server.start()
            val url = server.url("/file")
            val transport = PlaybackRangeTransport(url, OkHttpClient())
            server.enqueue(part(0, 1)); read(transport.background(2), url, "bytes=0-1")
            server.enqueue(response)
            assertTrue(fails { read(transport.background(2), url, "bytes=0-1") } is PlaybackPrefetchRejected)
            assertTrue(transport.usable)
            assertEquals(8L, transport.length)
            server.enqueue(part(2, 3))
            assertEquals("cd", read(transport.playback, url, "bytes=2-3"))
        } }
    }

    @Test fun shortOptionalRangeIsRejectedBeforeReturningBytesAndActivePlaybackContinues() {
        MockWebServer().use { server ->
            server.start()
            val url = server.url("/file")
            val transport = PlaybackRangeTransport(url, OkHttpClient())
            server.enqueue(full())
            transport.playback.newCall(request(url)).execute().use { foreground ->
                server.enqueue(part(0, 1))
                assertEquals("ab", read(transport.background(2), url, "bytes=0-1"))
                server.enqueue(part(2, 3))
                assertTrue(fails {
                    transport.background(4).newCall(request(url, "bytes=2-5")).execute().close()
                } is PlaybackPrefetchRejected)
                assertTrue(transport.usable)
                assertEquals(8L, transport.length)
                assertEquals("abcdefgh", foreground.body!!.string())
            }
            server.enqueue(part(2, 5))
            assertEquals("cdef", read(transport.playback, url, "bytes=2-5"))
        }
    }

    @Test fun ignoredRangeWithSameStrongIdentityLeavesConfirmedPlaybackUsable() {
        MockWebServer().use { server ->
            server.start()
            val url = server.url("/file")
            val transport = PlaybackRangeTransport(url, OkHttpClient())
            server.enqueue(part(0, 1))
            assertEquals("ab", read(transport.background(2), url, "bytes=0-1"))
            server.enqueue(full())
            assertTrue(fails { read(transport.background(2), url, "bytes=2-3") } is PlaybackPrefetchRejected)
            server.enqueue(part(2, 3))
            assertEquals("cd", read(transport.playback, url, "bytes=2-3"))
            assertTrue(transport.usable)
        }
    }

    @Test fun optionalErrorDocumentsCannotPoisonActiveForegroundOrLeakCredentials() {
        for (code in listOf(200, 401, 403, 404)) for (redirect in listOf(false, true)) {
            MockWebServer().use { origin -> MockWebServer().use { other ->
                origin.start(); other.start()
                val url = origin.url("/file")
                val scoped = OkHttpClient.Builder().addNetworkInterceptor { chain ->
                    chain.proceed(scopedRequest(url, chain.request(), "test-token", "test-device", true))
                }.build()
                val transport = PlaybackRangeTransport(url, scoped)
                origin.enqueue(part(0, 1))
                assertEquals("ab", read(transport.background(2), url, "bytes=0-1"))
                origin.enqueue(part(2, 3))
                transport.playback.newCall(request(url, "bytes=2-3")).execute().use { foreground ->
                    val errorDocument = MockResponse().setResponseCode(code).setBody("<html>Denied</html>")
                        .setHeader("Content-Type", "text/html").setHeader("ETag", "\"error-page\"")
                    if (redirect) {
                        origin.enqueue(MockResponse().setResponseCode(302).setHeader("Location", other.url("/denied")))
                        other.enqueue(errorDocument)
                    } else origin.enqueue(errorDocument)
                    val error = fails { read(transport.background(2), url, "bytes=4-5") }
                    assertTrue(error is PlaybackPrefetchRejected)
                    assertNull(error.cause)
                    assertFalse(error.message.orEmpty().contains("test-token"))
                    assertTrue(transport.usable)
                    assertEquals(8L, transport.length)
                    assertEquals("cd", foreground.body!!.string())
                }
                origin.enqueue(part(6, 7))
                assertEquals("gh", read(transport.playback, url, "bytes=6-7"))
                repeat(4) {
                    val sent = origin.takeRequest()
                    assertEquals("test-token", sent.getHeader("X-Emby-Token"))
                    if (it > 0) assertEquals("\"v1\"", sent.getHeader("If-Range"))
                }
                if (redirect) {
                    val sent = other.takeRequest()
                    assertNull(sent.getHeader("X-Emby-Token"))
                    assertNull(sent.getHeader("If-Range"))
                }
            } }
        }
    }

    @Test fun onlyValidatedUnsatisfiedRangeTotalCanInvalidateGeneration() {
        for (validator in listOf("\"v1\"", "\"error-page\"")) {
            MockWebServer().use { server ->
                server.start()
                val url = server.url("/file")
                val transport = PlaybackRangeTransport(url, OkHttpClient())
                server.enqueue(part(0, 1))
                read(transport.background(2), url, "bytes=0-1")
                server.enqueue(MockResponse().setResponseCode(416)
                    .setHeader("Content-Range", "bytes */9").setHeader("ETag", validator))
                val error = fails { read(transport.background(2), url, "bytes=2-3") }
                if (validator == "\"v1\"") {
                    assertTrue(error is PlaybackRangeChanged)
                    assertFalse(transport.usable)
                } else {
                    assertTrue(error is PlaybackPrefetchRejected)
                    server.enqueue(part(2, 3))
                    assertEquals("cd", read(transport.playback, url, "bytes=2-3"))
                    assertTrue(transport.usable)
                }
            }
        }
    }

    @Test fun conditionalPartialResponseWithStrongValidatorMayOmitMediaType() {
        MockWebServer().use { server ->
            server.start()
            val url = server.url("/file")
            val transport = PlaybackRangeTransport(url, OkHttpClient())
            server.enqueue(part(0, 1))
            assertEquals("ab", read(transport.background(2), url, "bytes=0-1"))
            server.enqueue(part(2, 3).removeHeader("Content-Type"))
            assertEquals("cd", read(transport.background(2), url, "bytes=2-3"))
            server.enqueue(part(4, 5).removeHeader("Content-Type"))
            assertEquals("ef", read(transport.playback, url, "bytes=4-5"))
            server.takeRequest()
            repeat(2) { assertEquals("\"v1\"", server.takeRequest().getHeader("If-Range")) }
        }
    }

    @Test fun conditionalResponseWithoutStrongValidatorIsNotWrittenButDoesNotBreakPlayback() {
        MockWebServer().use { server ->
            server.start()
            val url = server.url("/file")
            val transport = PlaybackRangeTransport(url, OkHttpClient())
            server.enqueue(part(0, 1))
            assertEquals("ab", read(transport.background(2), url, "bytes=0-1"))
            server.enqueue(part(2, 3).removeHeader("ETag"))
            assertTrue(fails { read(transport.background(2), url, "bytes=2-3") } is PlaybackPrefetchRejected)
            server.enqueue(part(2, 7))
            assertEquals("cdefgh", read(transport.playback, url, "bytes=2-"))
        }
    }

    @Test fun incompleteChunkedForegroundBodyCanRetryWithoutDiscardingVerifiedBytes() {
        MockWebServer().use { server ->
            server.start()
            val url = server.url("/file")
            val transport = PlaybackRangeTransport(url, OkHttpClient())
            server.enqueue(part(0, 1))
            assertEquals("ab", read(transport.background(2), url, "bytes=0-1"))
            server.enqueue(part(2, 7).setChunkedBody("cd", 2).removeHeader("Content-Length"))
            assertFalse(fails { read(transport.playback, url, "bytes=2-") } is PlaybackRangeChanged)
            assertTrue(transport.usable)
            server.enqueue(part(2, 7))
            assertEquals("cdefgh", read(transport.playback, url, "bytes=2-"))
        }
    }

    @Test fun interruptedValidatedOptionalBodyDoesNotInvalidateForegroundOrRejectFutureFills() {
        MockWebServer().use { server ->
            server.start()
            val url = server.url("/file")
            val transport = PlaybackRangeTransport(url, OkHttpClient())
            server.enqueue(part(0, 1))
            assertEquals("ab", read(transport.background(2), url, "bytes=0-1"))
            server.enqueue(part(2, 5).setSocketPolicy(SocketPolicy.DISCONNECT_DURING_RESPONSE_BODY))
            val error = fails { read(transport.background(4), url, "bytes=2-5") }
            assertFalse(error is PlaybackRangeChanged)
            assertFalse(error is PlaybackPrefetchRejected)
            assertTrue(transport.usable)
            assertEquals(8L, transport.length)
            server.enqueue(part(2, 5))
            assertEquals("cdef", read(transport.background(4), url, "bytes=2-5"))
            server.enqueue(part(6, 7))
            assertEquals("gh", read(transport.playback, url, "bytes=6-7"))
        }
    }

    @Test fun ignoredRangeWithActualRepresentationChangeInvalidatesConfirmedGeneration() {
        listOf(
            full().setHeader("ETag", "\"v2\""),
            full().setBody("abcdefghi"),
            part(2, 3).setHeader("Content-Range", "bytes 2-3/9"),
        ).forEach { changed -> MockWebServer().use { server ->
            server.start()
            val url = server.url("/file")
            val transport = PlaybackRangeTransport(url, OkHttpClient())
            server.enqueue(part(0, 1))
            read(transport.background(2), url, "bytes=0-1")
            server.enqueue(changed)
            assertTrue(fails { read(transport.background(2), url, "bytes=2-3") } is PlaybackRangeChanged)
            assertFalse(transport.usable)
            assertTrue(fails { read(transport.playback, url, "bytes=2-3") } is PlaybackRangeChanged)
            assertEquals(2, server.requestCount)
        } }
    }

    @Test fun weakValidatorsAndCacheProhibitionsKeepInitialPlaybackButDisablePreparation() {
        listOf(
            full().setHeader("ETag", "W/\"v1\""),
            full().removeHeader("ETag"),
            full().setHeader("Cache-Control", "private, no-store"),
            full().setHeader("Cache-Control", "no-cache=\"ETag\""),
            full().setHeader("Content-Type", "application/vnd.apple.mpegurl"),
        ).forEach { response -> MockWebServer().use { server ->
            server.start()
            val url = server.url("/file")
            val transport = PlaybackRangeTransport(url, OkHttpClient())
            server.enqueue(response)
            assertEquals("abcdefgh", read(transport.playback, url))
            assertFalse(transport.usable)
            assertNull(transport.length)
            fails { read(transport.background(2), url, "bytes=0-1") }
            assertEquals(1, server.requestCount)
        } }
    }

    @Test fun foregroundCannotMixAfterRangeConfirmationOrChangedTotal() {
        MockWebServer().use { server ->
            server.start()
            val url = server.url("/file")
            val transport = PlaybackRangeTransport(url, OkHttpClient())
            server.enqueue(full()); read(transport.playback, url)
            server.enqueue(part(0, 1)); read(transport.background(2), url, "bytes=0-1")
            server.enqueue(part(2, 3).setHeader("Content-Range", "bytes 2-3/9"))
            assertTrue(fails { read(transport.playback, url, "bytes=2-3") } is PlaybackRangeChanged)
            assertFalse(transport.usable)
            assertTrue(fails { read(transport.playback, url, "bytes=4-5") } is PlaybackRangeChanged)
            assertEquals(3, server.requestCount)
        }
    }

    @Test fun temporarilyUnavailableOriginDoesNotInvalidateKnownDiskRanges() {
        MockWebServer().use { server ->
            server.start()
            val url = server.url("/file")
            val transport = PlaybackRangeTransport(url, OkHttpClient())
            server.enqueue(part(0, 1))
            assertEquals("ab", read(transport.background(2), url, "bytes=0-1"))
            server.enqueue(MockResponse().setResponseCode(503))
            val error = fails { read(transport.background(2), url, "bytes=2-3") }
            assertFalse(error is PlaybackPrefetchRejected)
            assertFalse(error is PlaybackRangeChanged)
            assertTrue(transport.usable)
            server.enqueue(MockResponse().setResponseCode(503))
            transport.playback.newCall(request(url, "bytes=2-3")).execute().use { assertEquals(503, it.code) }
            assertEquals(8L, transport.length)
            server.enqueue(part(2, 3))
            assertEquals("cd", read(transport.playback, url, "bytes=2-3"))
            server.takeRequest()
            repeat(3) { assertEquals("\"v1\"", server.takeRequest().getHeader("If-Range")) }
        }
    }

    @Test fun changedValidatorCannotBeReadByBackground() {
        MockWebServer().use { server ->
            server.start()
            val url = server.url("/file")
            val transport = PlaybackRangeTransport(url, OkHttpClient())
            server.enqueue(full()); read(transport.playback, url)
            server.enqueue(part(0, 1).setHeader("ETag", "\"v2\""))
            val error = fails { read(transport.background(2), url, "bytes=0-1") }
            assertTrue(error is PlaybackRangeChanged)
            assertFalse(error.message.orEmpty().contains(url.toString()))
            assertNull(error.cause)
            assertFalse(transport.usable)
        }
    }

    @Test fun unboundedOversizedAndInvalidRequestsNeverReachNetwork() {
        MockWebServer().use { server ->
            server.start()
            val url = server.url("/file")
            val transport = PlaybackRangeTransport(url, OkHttpClient())
            server.enqueue(full()); read(transport.playback, url)
            val background = transport.background(4)
            listOf(null, "bytes=0-", "bytes=0-4", "bytes=-2", "bytes=1-0", "bytes=0-1,4-5",
                "bytes=8-9", "bytes=0-9223372036854775807").forEach { range ->
                fails { read(background, url, range) }
            }
            fails { background.newCall(Request.Builder().url(url).head().header("Range", "bytes=0-1").build()).execute() }
            assertEquals(1, server.requestCount)
            assertTrue(transport.usable)
        }
    }

    @Test fun backgroundCreditsAreCumulativeAndCancellationDoesNotKillPlayback() {
        MockWebServer().use { server ->
            server.start()
            val url = server.url("/file")
            val transport = PlaybackRangeTransport(url, OkHttpClient())
            server.enqueue(full()); read(transport.playback, url)
            val background = transport.background(4)
            server.enqueue(part(0, 2))
            assertEquals("abc", read(background, url, "bytes=0-2"))
            fails { read(background, url, "bytes=3-4") }
            server.enqueue(part(3, 3))
            assertEquals("d", read(background, url, "bytes=3-3"))
            fails { read(background, url, "bytes=4-4") }
            val canceled = transport.background(2)
            val pending = canceled.newCall(request(url, "bytes=4-5"))
            canceled.cancel()
            assertTrue(pending.isCanceled())
            fails { pending.execute() }
            fails { read(canceled, url, "bytes=4-5") }
            server.enqueue(part(4, 5))
            assertEquals("ef", read(transport.playback, url, "bytes=4-5"))
            assertTrue(transport.usable)
            assertEquals(4, server.requestCount)
        }
    }

    @Test fun foregroundAllowsOnlyVerifiedExactEofAndBackgroundNeverDoes() {
        MockWebServer().use { server ->
            server.start()
            val url = server.url("/file")
            val transport = PlaybackRangeTransport(url, OkHttpClient())
            server.enqueue(part(0, 1)); read(transport.playback, url, "bytes=0-1")
            server.enqueue(MockResponse().setResponseCode(416).setHeader("Content-Range", "bytes */8").setHeader("ETag", "\"v1\""))
            transport.playback.newCall(request(url, "bytes=8-")).execute().use { assertEquals(416, it.code) }
            assertTrue(transport.usable)
            fails { read(transport.background(1), url, "bytes=8-8") }
            assertEquals(2, server.requestCount)
        }
    }

    @Test fun invalidationPreventsFurtherCachedReadsAndOtherResourcesRemainOrdinary() {
        MockWebServer().use { server ->
            server.start()
            val url = server.url("/file")
            val transport = PlaybackRangeTransport(url, OkHttpClient())
            server.enqueue(part(0, 1)); read(transport.playback, url, "bytes=0-1")
            transport.invalidate()
            assertTrue(fails { read(transport.playback, url, "bytes=2-3") } is PlaybackRangeChanged)
            server.enqueue(MockResponse().setBody("subtitle"))
            assertEquals("subtitle", read(transport.playback, server.url("/subtitle")))
            server.takeRequest()
            val other = server.takeRequest(1, TimeUnit.SECONDS)!!
            assertNull(other.getHeader("If-Range"))
            assertNull(other.getHeader("Range"))
        }
    }

    private fun full() = MockResponse().setBody("abcdefgh").setHeader("Content-Type", "video/mp4")
        .setHeader("ETag", "\"v1\"")
    private fun part(start: Int, end: Int) = MockResponse().setResponseCode(206)
        .setBody("abcdefgh".substring(start, end + 1)).setHeader("Content-Type", "video/mp4")
        .setHeader("ETag", "\"v1\"").setHeader("Content-Range", "bytes $start-$end/8")
    private fun request(url: HttpUrl, range: String? = null) = Request.Builder().url(url).apply {
        if (range != null) header("Range", range)
    }.build()
    private fun read(factory: Call.Factory, url: HttpUrl, range: String? = null): String =
        factory.newCall(request(url, range)).execute().use { it.body!!.string() }
    private fun fails(action: () -> Unit): IOException {
        try { action() } catch (e: IOException) { return e }
        throw AssertionError("Expected rejected media transfer")
    }
}
