package com.mccray.heyingtv

import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Test

class SeriesOnlineSubtitleTest {
    private val first = OnlineSubtitleQuery("A Show", season = 1, episode = 1)
    private val next = first.copy(season = 2, episode = 3)

    @Test fun remembersAReleaseButNotTheFirstEpisodesFileId() = runBlocking {
        MockWebServer().use { server ->
            val providers = OnlineSubtitleProviders("assrt-test", "opensubtitles-test",
                assrtBase = server.url("/v1/"), openSubtitlesBase = server.url("/api/v1/"))
            val key = requireNotNull(candidate(first, "A.Show.S01E01.GroupA.srt").seriesReleaseKey())
            server.enqueue(catalog("A.Show.S02E03.GroupB.srt", "A.Show.S02E03.GroupA.srt"))
            assertEquals(2L, providers.findSeriesRelease(next, key)?.reference?.remoteId)
            val request = server.takeRequest()
            assertEquals("/v1/sub/search", request.requestUrl!!.encodedPath)
            assertEquals("A Show S02E03", request.requestUrl!!.queryParameter("q"))
            assertEquals(1, server.requestCount)

            server.enqueue(catalog("A.Show.S02E02.GroupA.srt", "A.Show.S02E03.GroupB.srt"))
            assertNull(providers.findSeriesRelease(next, key))
            server.enqueue(catalog("A.Show.S02E03.GroupA.srt", "A.Show.S02E03.GroupA.ass"))
            assertNull(providers.findSeriesRelease(next, key))
        }
    }

    @Test fun incompletePackageAndDifferentLanguagesCannotStandInForAConfirmedRelease() {
        val selected = candidate(first, "A.Show.S01E01.GroupA.srt")
        val key = requireNotNull(selected.seriesReleaseKey())
        assertEquals(key, candidate(next, "A Show S02E03 GroupA.ssa").seriesReleaseKey())
        assertNotEquals(key, selected.copy(language = "zh-Hant").seriesReleaseKey())
        assertNotEquals(key, selected.copy(reference = selected.reference.copy(provider = OnlineSubtitleProvider.OpenSubtitles)).seriesReleaseKey())
        assertNull(selected.copy(reference = selected.reference.copy(exact = false)).seriesReleaseKey())
        assertNull(candidate(first, "A.Show.S01E01.srt").seriesReleaseKey())
        assertNull(candidate(first, "A.Show.1x01-02.GroupA.srt").seriesReleaseKey())
        assertNull(candidate(first, "A.Show.S01E01E02.GroupA.srt").seriesReleaseKey())
        assertNull(candidate(next, "A.Show.S02E02.GroupA.srt").seriesReleaseKey())
    }

    private fun candidate(query: OnlineSubtitleQuery, title: String) = OnlineSubtitleCandidate("id", title,
        language = "zh-Hans", reference = OnlineSubtitleReference(OnlineSubtitleProvider.Assrt, 9L, query, exact = true))

    private fun catalog(vararg names: String): MockResponse {
        val rows = JSONArray()
        for ((i, name) in names.withIndex()) {
            rows.put(JSONObject().put("id", i + 1).put("videoname", name)
                .put("lang", JSONObject().put("desc", "简体中文")))
        }
        return MockResponse().setBody(JSONObject().put("status", 0).put("sub", JSONObject().put("subs", rows)).toString())
    }
}
