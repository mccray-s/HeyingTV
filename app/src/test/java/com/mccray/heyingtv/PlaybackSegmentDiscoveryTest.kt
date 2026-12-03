package com.mccray.heyingtv

import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PlaybackSegmentDiscoveryTest {
    @Test fun queriesEpisodeAndSeriesAndUsesChapterTimingForTheSelectedVersionOnly() = runBlocking {
        MockWebServer().use { server ->
            server.enqueue(json("""{
              "SeriesId":"series","ParentIndexNumber":2,"IndexNumber":3,"ProviderIds":{"Tvdb":"321"},
              "Chapters":[{"MarkerType":"IntroStart","StartPositionTicks":0},{"MarkerType":"IntroEnd","StartPositionTicks":200000000}],
              "MediaSources":[{"Id":"preferred","Chapters":[
                {"MarkerType":"IntroEnd","StartPositionTicks":1280000000},
                {"MarkerType":"CreditsStart","StartPositionTicks":11000000000},
                {"MarkerType":"IntroStart","StartPositionTicks":430000000},
                {"MarkerType":"Chapter","Name":"Credits","StartPositionTicks":450000000}
              ]},{"Id":"other"}]
            }"""))
            server.enqueue(json("""{"ProviderIds":{"TVDB":123,"Imdb":"tt1234567"},"DisplayOrder":"dvd"}"""))
            val metadata = PlaybackSegmentDiscovery().metadata(client(server), stream(server, "preferred"),
                sourceCount = 2, order = PlaybackSegmentSourcePreferences())
            assertEquals("series", metadata.item.seriesId)
            assertEquals(2, metadata.item.seasonNumber)
            assertEquals(PlaybackSegmentIds(123, imdb = "tt1234567"), metadata.ids)
            assertEquals(PlaybackSegmentEpisode(2, 3, 321, "dvd", imdbOrder = false), metadata.episode)
            assertEquals(PlaybackSegment(43_000, 128_000), metadata.embyFor(1_200_000).intro?.segments?.single())
            val credits = requireNotNull(metadata.embyFor(1_200_000).credits)
            assertEquals(PlaybackSegment(1_100_000), credits.segments.single())
            assertFalse(credits.allowsAutoSkip)
            assertEquals(PlaybackSegmentStatus.Unverified, metadata.embyFor(1_198_000).status)
            val episodeRequest = server.takeRequest()
            assertEquals("/Users/user/Items/episode", episodeRequest.requestUrl!!.encodedPath)
            assertTrue(episodeRequest.requestUrl!!.queryParameter("Fields")!!.contains("Chapters"))
            assertEquals("GET", episodeRequest.method)
            assertEquals("/Users/user/Items/series", server.takeRequest().requestUrl!!.encodedPath)
        }
    }

    @Test fun neverUsesSharedEmbyChaptersForAnUnidentifiedVersion() = runBlocking {
        MockWebServer().use { server ->
            server.enqueue(json("""{"Chapters":[{"MarkerType":"IntroStart","StartPositionTicks":0},
                {"MarkerType":"IntroEnd","StartPositionTicks":200000000}],
                "MediaSources":[{"Id":"preferred"},{"Id":"other"}]}"""))
            val local = PlaybackSegmentSourceOrder(disabled = setOf(PlaybackSegmentSource.TheIntroDb, PlaybackSegmentSource.IntroDb))
            val metadata = PlaybackSegmentDiscovery().metadata(client(server), stream(server, "other"),
                sourceCount = 2, order = PlaybackSegmentSourcePreferences(local, local))
            assertNull(metadata.emby.intro)
            assertNull(metadata.lookup(1_200_000))
            assertEquals(1, server.requestCount)
        }
    }

    @Test fun similarlyLongCutsKeepExternalResultsManuallyUsableButNeverAutoSkip() = runBlocking {
        MockWebServer().use { server ->
            server.enqueue(json("""{"SeriesId":"series","ParentIndexNumber":1,"IndexNumber":1,"MediaSources":[
                {"Id":"selected","RunTimeTicks":12000000000},{"Id":"alt","RunTimeTicks":12040000000}]}"""))
            server.enqueue(json("""{"ProviderIds":{"Tvdb":"123"}}"""))
            server.enqueue(json("""{"tvdb_id":123,"type":"tv","season":1,"episode":1,"group_duration_ms":1200000,
                "intro":[{"start_ms":43000,"end_ms":128000,"confidence":0.98,"submission_count":12}]}"""))
            val discovery = PlaybackSegmentDiscovery(PlaybackSegmentProviders(theIntroDbBase = server.url("/v4/")))
            val metadata = discovery.metadata(client(server), stream(server, "selected"), 2, PlaybackSegmentSourcePreferences())
            val result = discovery.external(PlaybackSegmentSource.TheIntroDb, metadata, 1_200_000)
            assertEquals(PlaybackSegment(43_000, 128_000), result.intro?.segments?.single())
            assertFalse(requireNotNull(result.intro).allowsAutoSkip)
            assertEquals(PlaybackSegmentStatus.Unverified, result.status)
        }
    }

    private fun client(server: MockWebServer) = EmbyClient.restore(EmbySession(server.url("/"), "user", "test-token"), "device", "test")

    private fun stream(server: MockWebServer, id: String) = EmbyStream(EmbyItem("episode", "episode", 0, EmbyKind.EPISODE),
        EmbyMethod.DirectPlay, server.url("/video"), false, null, 0, id, "session", null, null,
        emptyList(), EmbyTrackChoice(), sourceDurationMs = 1_200_000)

    private fun json(body: String) = MockResponse().setHeader("Content-Type", "application/json").setBody(body)
}
