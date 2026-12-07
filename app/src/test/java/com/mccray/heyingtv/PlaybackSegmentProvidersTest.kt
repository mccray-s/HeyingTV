package com.mccray.heyingtv

import java.util.concurrent.TimeUnit
import kotlinx.coroutines.runBlocking
import okhttp3.Authenticator
import okhttp3.Cookie
import okhttp3.CookieJar
import okhttp3.HttpUrl
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PlaybackSegmentProvidersTest {
    private val tv = PlaybackSegmentLookup(PlaybackSegmentIds(123, 456, "tt1234567"), 100_000,
        PlaybackSegmentEpisode(1, 2, 789, "dvd"))
    private val movie = tv.copy(episode = null)

    @Test fun theIntroUsesPreferredIdentityRuntimeDetailsAndBothCoordinates() = runBlocking {
        MockWebServer().use { server ->
            server.enqueue(ok(theIntro("""[{"start_ms":null,"end_ms":20000,"confidence":0.95,"submission_count":4}]""")))
            val result = providers(server).lookup(PlaybackSegmentSource.TheIntroDb, tv)
            assertEquals("/v4/media?tvdb_id=123&season=1&episode=2&mapping=dvd&tvdb_episode_id=789&duration_ms=100000&details=true&merge_unknown=false",
                server.takeRequest().path)
            assertEquals(listOf(PlaybackSegment(0, 20_000)), result.intro!!.segments)
            assertFalse(result.intro!!.allowsAutoSkip)
            assertTrue(result.intro!!.allowsPrompt)
        }
    }

    @Test fun nullableCreditsAndMultipleIntrosRetainAllGaps() = runBlocking {
        MockWebServer().use { server ->
            server.enqueue(ok(theIntro("""[${stamp(0, 10000)},${stamp(20000, 30000)}]""",
                """[${stamp(80000, null)}]""")))
            val data = providers(server).lookup(PlaybackSegmentSource.TheIntroDb, tv)
            assertEquals(listOf(PlaybackSegment(0, 10_000), PlaybackSegment(20_000, 30_000)), data.intro!!.segments)
            assertEquals(listOf(PlaybackSegment(80_000)), data.credits!!.segments)
            assertFalse(data.credits!!.allowsAutoSkip)
            assertFalse(data.credits!!.allowsPrompt)
        }
    }

    @Test fun missingDataIsNotExplicitNoSegmentAndConflictingZeroIsRejected() = runBlocking {
        MockWebServer().use { server ->
            val provider = providers(server)
            server.enqueue(ok(theIntro("""[${stamp(0, 0)}]""")))
            val none = provider.lookup(PlaybackSegmentSource.TheIntroDb, tv)
            assertTrue(none.intro!!.noSegment)
            assertFalse(none.intro!!.allowsAutoSkip)
            assertTrue(none.intro!!.allowsPrompt)
            assertNull(none.credits)
            server.enqueue(ok(theIntro("""[${stamp(0, 0)},${stamp(10000, 20000)}]""")))
            assertNull(provider.lookup(PlaybackSegmentSource.TheIntroDb, tv).intro)
            server.enqueue(ok(theIntro("""[{"end_ms":20000,"confidence":0.99,"submission_count":9}]""")))
            assertNull(provider.lookup(PlaybackSegmentSource.TheIntroDb, tv).intro)
        }
    }

    @Test fun popularCutUnknownDurationLowConsensusAndWrongIdentityCannotAutoSkip() = runBlocking {
        MockWebServer().use { server ->
            val provider = providers(server)
            listOf("1000000", "0", "null").forEach { duration ->
                server.enqueue(ok(theIntro("""[${stamp(0, 20000)}]""").replace("\"group_duration_ms\":100000", "\"group_duration_ms\":$duration")))
                val result = provider.lookup(PlaybackSegmentSource.TheIntroDb, tv)
                assertFalse(result.intro!!.allowsAutoSkip)
                assertFalse(result.intro!!.allowsPrompt)
                assertEquals(PlaybackSegmentStatus.Unverified, result.status)
            }
            server.enqueue(ok(theIntro("""[${stamp(0, 20000)}]""").replace("0.95", "0.7")))
            assertFalse(provider.lookup(PlaybackSegmentSource.TheIntroDb, tv).intro!!.allowsAutoSkip)
            server.enqueue(ok(theIntro("""[${stamp(0, 20000)}]""").replace("\"tvdb_id\":123", "\"tvdb_id\":999")))
            assertNull(provider.lookup(PlaybackSegmentSource.TheIntroDb, tv).intro)
            server.enqueue(ok(theIntro("""[${stamp(0, 100001)}]""")))
            assertNull(provider.lookup(PlaybackSegmentSource.TheIntroDb, tv).intro)
        }
    }

    @Test fun alternativeIdentityDoesNotSendTvdbMappingOrClaimVerifiedIdentity() = runBlocking {
        MockWebServer().use { server ->
            val provider = providers(server)
            assertEquals(PlaybackSegmentStatus.MissingIdentity,
                provider.lookup(PlaybackSegmentSource.TheIntroDb, tv.copy(ids = tv.ids.copy(tvdb = null))).status)
            val defaultOrder = tv.copy(episode = tv.episode!!.copy(mapping = null))
            server.enqueue(ok(theIntro("""[${stamp(0, 20000)}]""")))
            val result = provider.lookup(PlaybackSegmentSource.TheIntroDb, defaultOrder.copy(ids = tv.ids.copy(tvdb = null)))
            assertEquals("/v4/media?tmdb_id=456&season=1&episode=2&duration_ms=100000&details=true&merge_unknown=false", server.takeRequest().path)
            assertFalse(result.intro!!.allowsAutoSkip)
            assertFalse(result.intro!!.allowsPrompt)
            server.enqueue(ok(theIntro("""[${stamp(0, 20000)}]""")))
            provider.lookup(PlaybackSegmentSource.TheIntroDb, defaultOrder.copy(ids = PlaybackSegmentIds(imdb = "tt1234567")))
            assertTrue(server.takeRequest().path!!.startsWith("/v4/media?imdb_id=tt1234567&season=1&episode=2&"))
        }
    }

    @Test fun introDbUsesStandardEpisodeOrMovieAndAlwaysRemainsManual() = runBlocking {
        MockWebServer().use { server ->
            val provider = providers(server)
            server.enqueue(ok(intro()))
            val episode = provider.lookup(PlaybackSegmentSource.IntroDb, tv)
            assertEquals("/segments?imdb_id=tt1234567&season=1&episode=2", server.takeRequest().path)
            assertFalse(episode.intro!!.allowsAutoSkip)
            assertFalse(episode.intro!!.allowsPrompt)
            server.enqueue(ok(intro(movie = true)))
            val film = provider.lookup(PlaybackSegmentSource.IntroDb, movie)
            assertEquals("/segments?imdb_id=tt1234567&is_movie=true", server.takeRequest().path)
            assertFalse(film.intro!!.allowsAutoSkip)
            assertFalse(film.intro!!.allowsPrompt)
            assertEquals(PlaybackSegmentStatus.Unverified, film.status)
        }
    }

    @Test fun postCreditSceneIsSubtractedWithoutJoiningCreditsAroundIt() = runBlocking {
        MockWebServer().use { server ->
            server.enqueue(ok(intro(movie = true, outro = stamp(60000, 100000), scene = stamp(75000, 85000))))
            val result = providers(server).lookup(PlaybackSegmentSource.IntroDb, movie)
            assertEquals(listOf(PlaybackSegment(60_000, 75_000), PlaybackSegment(85_000, 100_000)), result.credits!!.segments)
            assertFalse(result.credits!!.allowsAutoSkip)
            assertFalse(result.credits!!.allowsPrompt)
            assertTrue(result.credits!!.segments.none { it.toEnd })
        }
    }

    @Test fun specialSeasonIsSupportedOnlyByTheIntroDbAndUnknownOrderDoesNotProbeIntroDb() = runBlocking {
        MockWebServer().use { server ->
            val provider = providers(server)
            val special = tv.copy(episode = PlaybackSegmentEpisode(0, 1))
            assertEquals(PlaybackSegmentStatus.MissingIdentity, provider.lookup(PlaybackSegmentSource.IntroDb, special).status)
            assertEquals(PlaybackSegmentStatus.MissingIdentity,
                provider.lookup(PlaybackSegmentSource.IntroDb, tv.copy(episode = tv.episode!!.copy(imdbOrder = false))).status)
            assertEquals(0, server.requestCount)
            server.enqueue(ok("""{"tvdb_id":123,"type":"tv","season":0,"episode":1}"""))
            provider.lookup(PlaybackSegmentSource.TheIntroDb, special)
            assertTrue(server.takeRequest().path!!.contains("season=0&episode=1"))
        }
    }

    @Test fun notFoundErrorsMissingIdentityAndRateLimitAreDistinctAndCooldownDoesNotRetry() = runBlocking {
        MockWebServer().use { server ->
            var now = 0L
            val provider = PlaybackSegmentProviders(theIntroDbBase = server.url("/v4/"), introDbBase = server.url("/"), monotonicMs = { now })
            assertEquals(PlaybackSegmentStatus.MissingIdentity,
                provider.lookup(PlaybackSegmentSource.TheIntroDb, tv.copy(ids = PlaybackSegmentIds())).status)
            server.enqueue(MockResponse().setResponseCode(404))
            assertEquals(PlaybackSegmentStatus.NoData, provider.lookup(PlaybackSegmentSource.TheIntroDb, tv).status)
            server.enqueue(MockResponse().setResponseCode(429).setHeader("Retry-After", "30"))
            assertEquals(PlaybackSegmentStatus.Unavailable, provider.lookup(PlaybackSegmentSource.TheIntroDb, tv).status)
            assertEquals(PlaybackSegmentStatus.Unavailable, provider.lookup(PlaybackSegmentSource.TheIntroDb, movie).status)
            assertEquals(2, server.requestCount)
            server.enqueue(ok(intro()))
            assertTrue(provider.lookup(PlaybackSegmentSource.IntroDb, tv).intro != null)
            now = 30_001
            server.enqueue(MockResponse().setResponseCode(503))
            assertEquals(PlaybackSegmentStatus.Unavailable, provider.lookup(PlaybackSegmentSource.TheIntroDb, tv).status)
            server.enqueue(ok("not json"))
            assertEquals(PlaybackSegmentStatus.Unavailable, provider.lookup(PlaybackSegmentSource.TheIntroDb, tv).status)
        }
    }

    @Test fun injectedAuthenticatedClientCannotLeakHeadersCookiesOrFollowRedirects() = runBlocking {
        MockWebServer().use { server ->
            MockWebServer().use { other ->
                val client = OkHttpClient.Builder().addInterceptor { chain ->
                    chain.proceed(chain.request().newBuilder().header("Authorization", "secret").header("X-Emby-Token", "secret").build())
                }.cookieJar(object : CookieJar {
                    override fun saveFromResponse(url: HttpUrl, cookies: List<Cookie>) = Unit
                    override fun loadForRequest(url: HttpUrl) = listOf(Cookie.Builder().name("private").value("secret").domain(url.host).build())
                }).authenticator(Authenticator { _, response -> response.request.newBuilder().header("Authorization", "secret").build() }).build()
                val provider = PlaybackSegmentProviders(client, server.url("/v4/"), server.url("/"))
                server.enqueue(MockResponse().setResponseCode(302).setHeader("Location", other.url("/leak")))
                assertEquals(PlaybackSegmentStatus.Unavailable, provider.lookup(PlaybackSegmentSource.TheIntroDb, tv).status)
                val request = server.takeRequest()
                listOf("Authorization", "X-Emby-Token", "Cookie", "X-API-Key").forEach { assertNull(request.getHeader(it)) }
                assertEquals("GET", request.method)
                assertNull(other.takeRequest(100, TimeUnit.MILLISECONDS))
                server.enqueue(MockResponse().setResponseCode(401))
                assertEquals(PlaybackSegmentStatus.Unavailable, provider.lookup(PlaybackSegmentSource.TheIntroDb, tv).status)
                assertEquals(2, server.requestCount)
            }
        }
    }

    @Test fun introDbNullAndNoSegmentAreDifferentAndWrongEpisodeIsDiscarded() = runBlocking {
        MockWebServer().use { server ->
            val provider = providers(server)
            server.enqueue(ok(intro().replace("\"intro\":${stamp(0, 20000)}", "\"intro\":null").replace("\"no_intro\":false", "\"no_intro\":true")))
            val result = provider.lookup(PlaybackSegmentSource.IntroDb, tv)
            assertTrue(result.intro!!.noSegment)
            assertFalse(result.intro!!.allowsAutoSkip)
            assertFalse(result.intro!!.allowsPrompt)
            assertNull(result.credits)
            server.enqueue(ok(intro().replace("\"episode\":2", "\"episode\":3")))
            assertNull(provider.lookup(PlaybackSegmentSource.IntroDb, tv).intro)
        }
    }

    @Test fun splitCreditsKeepProgrammeGapsAndNeverInferTerminal() = runBlocking {
        MockWebServer().use { server ->
            val provider = providers(server)
            listOf<Long?>(null, 100_000).forEach { end ->
                server.enqueue(ok(theIntro("[]", """[${stamp(60000, 70000)},${stamp(85000, end)}]""")))
                val credits = requireNotNull(provider.lookup(PlaybackSegmentSource.TheIntroDb, tv).credits)
                assertEquals(listOf(PlaybackSegment(60_000, 70_000),
                    PlaybackSegment(85_000, end)), credits.segments)
                assertFalse(credits.allowsAutoSkip)
                assertEquals(end != null, credits.allowsPrompt)
            }
            server.enqueue(ok(theIntro("[]", """[${stamp(60000, 70000)},${stamp(85000, 95000)}]""")))
            val bounded = requireNotNull(provider.lookup(PlaybackSegmentSource.TheIntroDb, tv).credits)
            assertEquals(listOf(PlaybackSegment(60_000, 70_000), PlaybackSegment(85_000, 95_000)), bounded.segments)
            assertFalse(bounded.allowsAutoSkip)
            assertTrue(bounded.allowsPrompt)
            server.enqueue(ok(theIntro("[]", """[${stamp(60000, null)},${stamp(85000, 95000)}]""")))
            val ambiguous = requireNotNull(provider.lookup(PlaybackSegmentSource.TheIntroDb, tv).credits)
            assertEquals(listOf(PlaybackSegment(60_000), PlaybackSegment(85_000, 95_000)), ambiguous.segments)
            assertFalse(ambiguous.allowsAutoSkip)
            assertFalse(ambiguous.allowsPrompt)
            server.enqueue(ok(theIntro("[]", """[${stamp(80000, null)}]""").replace("0.95", "0.7")))
            val lowConsensus = requireNotNull(provider.lookup(PlaybackSegmentSource.TheIntroDb, tv).credits)
            assertEquals(listOf(PlaybackSegment(80_000)), lowConsensus.segments)
            assertFalse(lowConsensus.allowsAutoSkip)
            assertFalse(lowConsensus.allowsPrompt)
        }
    }

    @Test fun unverifiedCreditsStayPanelOnlyAndMoviesRequireExplicitEndpoints() = runBlocking {
        MockWebServer().use { server ->
            val provider = providers(server)
            server.enqueue(ok(theIntro("[]", """[${stamp(80000, null)}]""")
                .replace("\"group_duration_ms\":100000", "\"group_duration_ms\":200000")))
            val unverified = requireNotNull(provider.lookup(PlaybackSegmentSource.TheIntroDb, tv).credits)
            assertEquals(listOf(PlaybackSegment(80_000)), unverified.segments)
            assertFalse(unverified.allowsAutoSkip)
            assertFalse(unverified.allowsPrompt)
            listOf<Long?>(null, 100_000).forEach { end ->
                val response = """{"tvdb_id":123,"type":"movie","group_duration_ms":100000,
                    "credits":[${stamp(80000, end)}]}"""
                server.enqueue(ok(response))
                val credits = requireNotNull(provider.lookup(PlaybackSegmentSource.TheIntroDb, movie).credits)
                assertEquals(listOf(PlaybackSegment(80_000, end)), credits.segments)
                assertFalse(credits.allowsAutoSkip)
                assertEquals(end != null, credits.allowsPrompt)
            }
        }
    }

    private fun providers(server: MockWebServer) = PlaybackSegmentProviders(theIntroDbBase = server.url("/v4/"), introDbBase = server.url("/"))
    private fun ok(body: String) = MockResponse().setHeader("Content-Type", "application/json").setBody(body)
    private fun stamp(start: Long, end: Long?) = """{"start_ms":$start,"end_ms":$end,"confidence":0.95,"submission_count":4}"""
    private fun theIntro(intro: String, credits: String = "[]") =
        """{"tvdb_id":123,"type":"tv","season":1,"episode":2,"group_duration_ms":100000,"intro":$intro,"credits":$credits}"""
    private fun intro(movie: Boolean = false, outro: String = "null", scene: String = "null") =
        """{"imdb_id":"tt1234567","media_type":"${if (movie) "movie" else "tv"}","is_movie":$movie,"season":${if (movie) 0 else 1},"episode":${if (movie) 0 else 2},"intro":${stamp(0, 20000)},"outro":$outro,"recap":${stamp(30000, 40000)},"post_credits":$scene,"no_intro":false,"no_outro":false}"""
}
