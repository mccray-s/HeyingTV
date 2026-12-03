package com.mccray.heyingtv

import java.io.IOException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PlaybackQueueTest {
    private fun episode(id: String, series: String? = "series", playable: Boolean = true) =
        EmbyItem(id, id, 0, EmbyKind.EPISODE, seriesId = series, playable = playable)

    @Test fun realEpisodePagesKeepServerOrderAcrossSeasonsAndRawOffsets() = runBlocking {
        MockWebServer().use { server ->
            server.enqueue(json("""{"Id":"current","Name":"Current","Type":"Episode","SeriesId":"series"}"""))
            server.enqueue(json("""{"TotalRecordCount":7,"Items":[
                {"Id":"before","Type":"Episode","SeriesId":"series","ParentIndexNumber":1,"IndexNumber":12},
                {"Id":"folder","Type":"Folder"},
                {"Id":"current","Type":"Episode","SeriesId":"series","ParentIndexNumber":2,"IndexNumber":1,
                 "ImageTags":{"Primary":"episode-still"},"SeriesPrimaryImageTag":"series-poster","Overview":"Episode synopsis."}
            ]}"""))
            server.enqueue(json("""{"TotalRecordCount":7,"Items":[
                {"Id":"current","Type":"Episode","SeriesId":"series"},
                {"Id":"missing","Type":"Episode","SeriesId":"series","LocationType":"Virtual"},
                {"Id":"after","Type":"Episode","IndexNumber":2},
                {"Id":"other","Type":"Episode","SeriesId":"other"}
            ]}"""))
            server.start()
            val client = client(server)
            var result = emptyList<EmbyItem>()
            loadPlaybackQueue(episode("current", null), client::details,
                { series, start, limit -> client.episodes(series, null, start, limit) }) { result = it }
            assertEquals(listOf("before", "current", "after"), result.map { it.id })
            assertEquals("series", result.first().seriesId)
            assertEquals("series", result.last().seriesId)
            val current = result[1]
            assertEquals(2, current.seasonNumber)
            assertEquals(1, current.episodeNumber)
            assertEquals("Episode synopsis.", current.overview)
            val imageUrl = client.artworkUrl(checkNotNull(current.poster), 320)
            assertEquals("/Items/current/Images/Primary", imageUrl.encodedPath)
            assertEquals("episode-still", imageUrl.queryParameter("tag"))
            assertEquals("320", imageUrl.queryParameter("maxWidth"))
            assertEquals("/Users/user/Items/current", server.takeRequest().requestUrl!!.encodedPath)
            for (offset in listOf("0", "3")) {
                val url = server.takeRequest().requestUrl!!
                assertEquals("/Shows/series/Episodes", url.encodedPath)
                assertEquals(offset, url.queryParameter("StartIndex"))
                assertNull(url.queryParameter("SortBy"))
                assertNull(url.queryParameter("SortOrder"))
                assertNull(url.queryParameter("SeasonId"))
            }
        }
    }

    @Test fun unknownMembershipDoesNotInventAdjacentEpisodes() = runBlocking {
        val current = episode("current")
        var result = listOf(current)
        loadPlaybackQueue(current, { error("SeriesId already available") },
            { _, _, _ -> EmbyPage(listOf(episode("other")), false) }) { result = it }
        assertEquals(listOf("current"), result.map { it.id })
    }

    @Test fun stuckCursorTerminatesEvenWithAnIncorrectKnownTotal() = runBlocking {
        var requests = 0
        var result = emptyList<EmbyItem>()
        loadPlaybackQueue(episode("current"), { error("Unexpected details") }, { _, start, _ ->
            assertEquals(if (requests == 0) 0 else 2, start)
            requests++
            EmbyPage(listOf(episode("current"), episode("next")), true, totalCount = 500)
        }) { result = it }
        assertEquals(2, requests)
        assertEquals(listOf("current", "next"), result.map { it.id })
    }

    @Test fun movieNeverQueriesEpisodesAndUnavailableRowsAreExcluded() = runBlocking {
        val movie = EmbyItem("movie", "Movie", 0, EmbyKind.MOVIE)
        var result = emptyList<EmbyItem>()
        loadPlaybackQueue(movie, { error("Movie details should not load") },
            { _, _, _ -> error("Movie episodes should not load") }) { result = it }
        assertEquals(listOf(movie), result)
        loadPlaybackQueue(episode("current"), { error("Unexpected details") }, { _, _, _ ->
            EmbyPage(listOf(episode("before", playable = false), episode("current"),
                episode("current"), episode("next")), false)
        }) { result = it }
        assertEquals(listOf("current", "next"), result.map { it.id })
    }

    @Test fun failedOrCancelledScanCannotPublishAnUnconfirmedQueue() = runBlocking {
        for (failure in listOf(IOException("offline"), CancellationException("closed"))) {
            var published = false
            var requests = 0
            try {
                loadPlaybackQueue(episode("current"), { error("Unexpected details") }, { _, _, _ ->
                    if (requests++ == 0) EmbyPage(listOf(episode("before")), true) else throw failure
                }) { published = true }
                error("Failure must propagate")
            } catch (caught: Exception) {
                assertTrue(caught === failure)
            }
            assertFalse(published)
        }
    }

    @Test fun endOfAnEpisodeWaitsForTheAdjacentPageInsteadOfTreatingItAsTheFinalEpisode() = runBlocking {
        val current = episode("current")
        val next = episode("next")
        val queue = MutableStateFlow(PlaybackQueue(listOf(current), loading = true))
        val successor = async(start = CoroutineStart.UNDISPATCHED) { awaitPlaybackSuccessor(queue, current.id) }
        assertFalse(successor.isCompleted)
        queue.value = PlaybackQueue(listOf(current, next), loading = true)
        assertEquals(next, successor.await())
    }

    @Test fun aHungOrCompletedQueueCannotPreventExitAfterTheFinalEpisode() = runBlocking {
        val current = episode("current")
        val partial = PlaybackQueue(listOf(current), loading = true)
        assertNull(awaitPlaybackSuccessor(MutableStateFlow(partial), current.id, timeoutMs = 40))
        assertNull(awaitPlaybackSuccessor(flowOf(partial.copy(loading = false)), current.id))
    }

    @Test fun everyReportUsesTheCapturedPlaybackRate() = runBlocking {
        MockWebServer().use { server ->
            repeat(3) { server.enqueue(json("{}")) }
            server.start()
            val client = client(server)
            val stream = EmbyStream(EmbyItem("movie", "Movie", 0, EmbyKind.MOVIE), EmbyMethod.DirectPlay,
                server.url("/Videos/movie/stream"), false, null, 0, "source", "session", null, null,
                emptyList(), EmbyTrackChoice())
            val rates = listOf(1.25f, 1.5f, 1.75f)
            for ((index, stage) in EmbyReportStage.entries.withIndex()) {
                client.report(stream, stage, 42_000, paused = false, seekable = true,
                    event = "PlaybackRateChange", playbackRate = rates[index])
                val request = server.takeRequest()
                val body = JSONObject(request.body.readUtf8())
                assertEquals(rates[index].toDouble(), body.getDouble("PlaybackRate"), 0.0)
                assertEquals(420_000_000L, body.getLong("PositionTicks"))
                if (stage == EmbyReportStage.PROGRESS) assertEquals("PlaybackRateChange", body.getString("EventName"))
            }
        }
    }

    private fun client(server: MockWebServer) =
        EmbyClient.restore(EmbySession(server.url("/"), "user", "test-session"), "test", "Test TV")

    private fun json(body: String) = MockResponse().setHeader("Content-Type", "application/json").setBody(body)
}
