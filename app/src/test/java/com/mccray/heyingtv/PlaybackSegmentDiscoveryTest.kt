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
            assertFalse(credits.allowsPrompt)
            assertEquals(PlaybackSegmentStatus.Unverified, metadata.embyFor(1_198_000).status)
            assertFalse(requireNotNull(metadata.embyFor(1_198_000).intro).allowsPrompt)
            assertFalse(requireNotNull(metadata.embyFor(0).credits).allowsAutoSkip)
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
            assertFalse(requireNotNull(result.intro).allowsPrompt)
            assertEquals(PlaybackSegmentStatus.Unverified, result.status)
        }
    }

    @Test fun aPinnedCutMissingFromTheItemCannotBeMatchedByCommunityRuntimeAlone() = runBlocking {
        MockWebServer().use { server ->
            server.enqueue(json("""{"SeriesId":"series","ParentIndexNumber":1,"IndexNumber":1,
                "MediaSources":[{"Id":"default","RunTimeTicks":12000000000}]}"""))
            server.enqueue(json("""{"ProviderIds":{"Tvdb":"123"}}"""))
            server.enqueue(json("""{"tvdb_id":123,"type":"tv","season":1,"episode":1,"group_duration_ms":1200000,
                "intro":[{"start_ms":43000,"end_ms":128000,"confidence":0.98,"submission_count":12}]}"""))
            val discovery = PlaybackSegmentDiscovery(PlaybackSegmentProviders(theIntroDbBase = server.url("/v4/")))
            val metadata = discovery.metadata(client(server), stream(server, "pinned"), 1, PlaybackSegmentSourcePreferences())
            val result = discovery.external(PlaybackSegmentSource.TheIntroDb, metadata, 1_200_000)
            val intro = requireNotNull(result.intro)
            assertEquals(PlaybackSegment(43_000, 128_000), intro.segments.single())
            assertFalse(intro.allowsPrompt)
            assertFalse(intro.allowsAutoSkip)
        }
    }

    @Test fun creditsStartAloneNeverEstablishesTerminalOrPlayableRange() {
        val chapters = org.json.JSONArray("""[{"MarkerType":"CreditsStart","StartPositionTicks":920000000}]""")
        val episode = requireNotNull(parseEmbySegments(chapters, isEpisode = true).credits)
        assertEquals(PlaybackSegment(92_000), episode.segments.single())
        assertFalse(episode.allowsAutoSkip)
        assertFalse(episode.allowsPrompt)
        val movie = requireNotNull(parseEmbySegments(chapters, isEpisode = false).credits)
        assertEquals(PlaybackSegment(92_000), movie.segments.single())
        assertFalse(movie.allowsAutoSkip)
        assertFalse(movie.allowsPrompt)
    }

    @Test fun incompleteEmbyIntroRemainsAnUnconfirmedReference() {
        val data = parseEmbySegments(org.json.JSONArray(
            """[{"MarkerType":"IntroStart","StartPositionTicks":180000000}]"""), isEpisode = true)
        assertEquals(listOf(PlaybackSegment(18_000)), data.intro?.segments)
        assertFalse(requireNotNull(data.intro).allowsPrompt)
        val resolved = resolvePlaybackSegments(100_000, null, mapOf(PlaybackSegmentSource.Emby to data),
            PlaybackSegmentSourcePreferences())
        assertEquals(listOf(PlaybackSegment(18_000)), resolved.intro?.candidate?.segments)
        assertNull(resolved.actionAt(20_000, true, true, true))
    }

    @Test fun ambiguousExternalAbsenceCannotSuppressAnotherSource() = runBlocking {
        MockWebServer().use { server ->
            server.enqueue(json("""{"tvdb_id":123,"type":"tv","season":1,"episode":1,"group_duration_ms":1200000,
                "intro":[{"start_ms":0,"end_ms":0,"confidence":0.98,"submission_count":12}]}"""))
            val discovery = PlaybackSegmentDiscovery(PlaybackSegmentProviders(theIntroDbBase = server.url("/v4/")))
            val metadata = PlaybackSegmentMetadata(stream(server, "selected").item, PlaybackSegmentIds(tvdb = 123),
                PlaybackSegmentEpisode(1, 1), ambiguousCut = true)
            val result = discovery.external(PlaybackSegmentSource.TheIntroDb, metadata, 1_200_000)
            assertTrue(requireNotNull(result.intro).noSegment)
            assertFalse(requireNotNull(result.intro).allowsAutoSkip)
            assertFalse(requireNotNull(result.intro).allowsPrompt)
            assertEquals(PlaybackSegmentStatus.Unverified, result.status)
        }
    }

    @Test fun unknownOrMismatchedMetadataDurationNeverExecutesEvenAnAbsence() {
        val metadata = PlaybackSegmentMetadata(EmbyItem("episode", "episode", 0, EmbyKind.EPISODE),
            emby = PlaybackSegmentData(intro = PlaybackSegmentCandidate(noSegment = true, allowsAutoSkip = true)),
            embyDurationMs = 100_000)
        listOf(metadata.embyFor(102_000), metadata.embyFor(0),
            metadata.copy(embyDurationMs = 0).embyFor(100_000)).forEach {
            assertFalse(requireNotNull(it.intro).allowsAutoSkip)
            assertFalse(requireNotNull(it.intro).allowsPrompt)
            assertEquals(PlaybackSegmentStatus.Unverified, it.status)
        }
    }

    @Test fun playbackInfoIntroAlreadyWorksAtTheFirstSeekableFrameWithoutAChapterRequest() = runBlocking {
        MockWebServer().use { server ->
            server.enqueue(json("""{"PlaySessionId":"session","MediaSources":[
                {"Id":"other","Container":"mp4","SupportsDirectPlay":true,"RunTimeTicks":1000000000,
                 "Chapters":[{"MarkerType":"IntroStart","StartPositionTicks":0},{"MarkerType":"IntroEnd","StartPositionTicks":160000000}]},
                {"Id":"selected","Container":"mp4","SupportsDirectPlay":true,"RunTimeTicks":1000000000,
                 "Chapters":[{"MarkerType":"IntroStart","StartPositionTicks":0},{"MarkerType":"IntroEnd","StartPositionTicks":80000000}]}
            ]}"""))
            val item = EmbyItem("item", "episode", 0, EmbyKind.EPISODE)
            val selected = requireNotNull(client(server).offers(item, org.json.JSONObject(),
                preferredSourceId = "selected").first().stream)
            val unavailable = PlaybackSegmentData(status = PlaybackSegmentStatus.Unavailable)
            fun action(at: Long, duration: Long) = resolvePlaybackSegments(duration, PlaybackSegmentRules(
                episode = PlaybackSegmentMarks(intro = PlaybackSegment(0), pendingKind = PlaybackSegmentKind.Intro),
            ), mapOf(PlaybackSegmentSource.Emby to requireNotNull(negotiatedAndDiscoveredSegments(
                selected.negotiatedSegments(duration), unavailable,
            ))), PlaybackSegmentSourcePreferences()).actionAt(at, true, true, false)
            val intro = requireNotNull(action(0, 100_000))
            assertEquals(PlaybackSegment(0, 8_000), intro.range)
            assertEquals(PlaybackSegmentMode.Auto,
                intro.modeFor(PlaybackPreferences(introMode = PlaybackSegmentMode.Auto), true))
            assertNull(action(8_000, 100_000))
            assertNull(action(0, 0))
            assertNull(action(0, 102_000))
            assertEquals(1, server.requestCount)
        }
    }

    @Test fun sameCutRuntimeFromItemMetadataCanValidateAnIntroWhenPlaybackInfoOmitsIt() = runBlocking {
        MockWebServer().use { server ->
            server.enqueue(json("""{"PlaySessionId":"session","MediaSources":[
               {"Id":"selected","Container":"mp4","SupportsDirectPlay":true,
                "Chapters":[{"MarkerType":"IntroStart","StartPositionTicks":0},{"MarkerType":"IntroEnd","StartPositionTicks":80000000}]}
            ]}"""))
            server.enqueue(json("""{"RunTimeTicks":1100000000,"MediaSources":[
                {"Id":"other","RunTimeTicks":1100000000},{"Id":"selected","RunTimeTicks":1000000000}
            ]}"""))
            val connected = client(server)
            val item = EmbyItem("item", "episode", 0, EmbyKind.EPISODE)
            val selected = requireNotNull(connected.offers(item, org.json.JSONObject()).first().stream)
            assertFalse(requireNotNull(selected.negotiatedSegments(100_000)?.intro).allowsPrompt)
            val metadata = PlaybackSegmentDiscovery().metadata(connected, selected, 2,
                PlaybackSegmentSourcePreferences(), lookupCommunityIds = false)
            assertEquals(100_000L, metadata.embyDurationMs)
            assertTrue(requireNotNull(selected.negotiatedSegments(100_000, metadata.embyDurationMs)?.intro).allowsPrompt)
            assertFalse(requireNotNull(selected.negotiatedSegments(100_000, metadata.embyDurationMs)?.intro).allowsAutoSkip)
            assertFalse(requireNotNull(selected.negotiatedSegments(110_000, metadata.embyDurationMs)?.intro).allowsPrompt)
        }
    }

    private fun client(server: MockWebServer) = EmbyClient.restore(EmbySession(server.url("/"), "user", "test-token"), "device", "test")

    private fun stream(server: MockWebServer, id: String) = EmbyStream(EmbyItem("episode", "episode", 0, EmbyKind.EPISODE),
        EmbyMethod.DirectPlay, server.url("/video"), false, null, 0, id, "session", null, null,
        emptyList(), EmbyTrackChoice(), sourceDurationMs = 1_200_000)

    private fun json(body: String) = MockResponse().setHeader("Content-Type", "application/json").setBody(body)
}
