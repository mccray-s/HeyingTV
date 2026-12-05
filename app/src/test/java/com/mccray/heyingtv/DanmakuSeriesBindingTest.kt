package com.mccray.heyingtv

import com.mccray.heyingtv.ui.DanmakuPlaybackState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DanmakuSeriesBindingTest {
    private fun item(episode: Int = 1, season: Int = 1) = EmbyItem(
        id = "s${season}e$episode", title = "剧集", positionMs = 0, kind = EmbyKind.EPISODE,
        seriesTitle = "火影忍者", seriesId = "emby-series", seasonNumber = season, episodeNumber = episode,
    )
    private fun binding(episode: String = "第1集", source: String = "AA") =
        DanmakuBinding("api", "火影", "火影忍者", source, episode)
    private fun episodes(vararg titles: String) = titles.mapIndexed { index, title -> DanmakuEpisode("id-$index", title) }

    @Test fun parsesOnlyExplicitSingleEpisodeCoordinates() {
        assertEquals(DanmakuEpisodeNumber(null, 12), danmakuEpisodeNumber("第 12 话 · 出发"))
        assertEquals(DanmakuEpisodeNumber(2, 3), danmakuEpisodeNumber("S02E03 出发"))
        assertEquals(DanmakuEpisodeNumber(2, 3), danmakuEpisodeNumber("第2季 第3集"))
        assertEquals(DanmakuEpisodeNumber(null, 12), danmakuEpisodeNumber(" 012 "))
        for (title in listOf("2024-01-02", "20240102", "01.02", "第1集 第2集", "S01E01-E02",
            "第1集（上）", "第1集 Part A", "第1集/特别篇", "第1集 2024-01-02", "第0集", "S00E01", "开场")) {
            assertNull(title, danmakuEpisodeNumber(title))
        }
    }

    @Test fun matchesNumberNotProviderListPositionAndUsesConfirmedOffset() {
        val anchor = danmakuSeriesBinding(binding("第101集"), item(1))
        val candidates = episodes("第103集", "开场", "第102集", "第101集")
        assertEquals(candidates[2], danmakuSeriesEpisode(anchor, item(2), candidates))
        assertNull(danmakuSeriesEpisode(anchor, item(3), episodes("第101集", "第102集")))
        assertNull(danmakuSeriesEpisode(anchor, item(2), episodes("第102集", "102")))
    }

    @Test fun doesNotInferCrossSeasonOrUseWrongSeason() {
        val unnumberedSeason = danmakuSeriesBinding(binding(), item())
        assertNull(danmakuSeriesEpisode(unnumberedSeason, item(2, 2), episodes("第2集", "S02E02")))
        val explicit = danmakuSeriesBinding(binding("S01E01"), item())
        val candidates = episodes("S01E02", "S02E02", "第2集")
        assertEquals(candidates[1], danmakuSeriesEpisode(explicit, item(2, 2), candidates))
        assertNull(danmakuSeriesEpisode(explicit, item(2, 2), episodes("S01E02", "第2集")))
        val offset = danmakuSeriesBinding(binding("S01E101"), item())
        assertNull(danmakuSeriesEpisode(offset, item(2, 2), candidates))
        val wrong = danmakuSeriesBinding(binding("S02E01"), item())
        assertNull(danmakuSeriesEpisode(wrong, item(2), episodes("S01E02")))
    }

    @Test fun unknownCoordinatesOrAmbiguousLatestChoiceNeverReuseOldEpisode() {
        val anchor = danmakuSeriesBinding(binding("特别篇"), item())
        assertNull(danmakuSeriesEpisode(anchor, item(2), episodes("特别篇", "第2集")))
        assertEquals(DanmakuEpisode("confirmed", "特别篇"),
            danmakuSeriesEpisode(anchor, item(), listOf(DanmakuEpisode("confirmed", "特别篇"))))
        val numbered = danmakuSeriesBinding(binding(), item())
        assertNull(danmakuSeriesEpisode(numbered, item(2).copy(episodeNumber = null), episodes("第2集")))
        assertNull(danmakuSeriesEpisode(numbered, item(2).copy(seasonNumber = null), episodes("第2集")))
    }

    @Test fun sourceAndTitleMustBothMatchUniquely() {
        val selected = DanmakuAnime("new-id", "火影忍者", "AA", "TV", 100)
        val otherSource = selected.copy(id = "other", source = "BB")
        assertEquals(selected, danmakuBoundAnime(binding(), listOf(otherSource, selected)))
        assertNull(danmakuBoundAnime(binding(), listOf(otherSource)))
        assertNull(danmakuBoundAnime(binding(), listOf(selected, selected.copy(id = "duplicate"))))
        assertNull(danmakuBoundAnime(binding(), listOf(selected.copy(title = "火影忍者 续篇"))))
    }

    @Test fun seriesKeyRequiresRealIdAndIsolatesServerAccountAndSeries() {
        val key = danmakuSeriesKey("server/account", item())
        assertEquals(key, danmakuSeriesKey("server/account", item(2)))
        assertNotEquals(key, danmakuSeriesKey("server/other-account", item()))
        assertNotEquals(key, danmakuSeriesKey("other-server/account", item()))
        assertNotEquals(key, danmakuSeriesKey("server/account", item().copy(seriesId = "other")))
        assertNull(danmakuSeriesKey("server/account", item().copy(seriesId = null)))
        assertNull(danmakuSeriesKey("server/account", item().copy(kind = EmbyKind.MOVIE)))
        assertNull(danmakuSeriesKey("", item()))
    }

    @Test fun confirmedChoicePersistsEvenWhenProviderHasNoCommentsAndLatestWins() = runBlocking {
        MockWebServer().use { server ->
            server.start()
            val prefs = memoryPreferences()
            val settings = configured(server, prefs)
            val api = settings.apis.single()
            val old = binding().copy(apiId = api.id, source = "BB")
            settings.rememberBinding("next", old)
            val first = DanmakuPlaybackState(settings, "first", "account", item(), this)
            server.enqueue(json("""{"comments":[]}"""))
            first.select(api, "confirmed query", DanmakuAnime("anime", "火影忍者", "AA", "TV", 100), DanmakuEpisode("old-id", "第101集"))
            awaitRequests()
            assertEquals(R.string.danmaku_no_comments, first.notice)
            val reloaded = DanmakuSettings(prefs)
            val latest = reloaded.seriesBinding(danmakuSeriesKey("account", item())!!)!!
            assertEquals("confirmed query", latest.binding.keyword)
            assertEquals("AA", latest.binding.source)
            assertEquals(old, reloaded.binding("next"))
            server.enqueue(search("AA"))
            server.enqueue(json("""{"bangumi":{"episodes":[{"episodeId":"new-next-id","episodeTitle":"第102集"},{"episodeId":"old-id","episodeTitle":"第101集"}]}}"""))
            server.enqueue(comments("next comments"))
            val next = DanmakuPlaybackState(reloaded, "next", "account", item(2), this)
            next.start()
            awaitRequests()
            assertEquals("next comments", next.comments.single().text)
            assertEquals("/api/v2/comment/old-id?format=json", server.takeRequest().path)
            assertEquals("confirmed query", server.takeRequest().requestUrl!!.queryParameter("keyword"))
            server.takeRequest()
            val commentRequest = server.takeRequest()
            assertEquals("/api/v2/comment/new-next-id?format=json", commentRequest.path)
            assertNull(commentRequest.getHeader("X-Emby-Token"))
            assertNull(commentRequest.getHeader("Authorization"))
        }
    }

    @Test fun missingBoundShowDoesNotMatchAnotherTitleUnlessManuallyRetried() = runBlocking {
        MockWebServer().use { server ->
            server.start()
            val settings = configured(server, memoryPreferences())
            val saved = binding().copy(apiId = settings.apis.single().id)
            settings.rememberSeriesBinding(danmakuSeriesKey("account", item())!!, danmakuSeriesBinding(saved, item()))
            server.enqueue(search("BB"))
            val next = DanmakuPlaybackState(settings, "next", "account", item(2), this)
            next.start()
            awaitRequests()
            assertEquals(R.string.danmaku_saved_missing, next.notice)
            assertTrue(next.comments.isEmpty())
            assertEquals(1, server.requestCount)
            server.enqueue(json("""{"isMatched":true,"matches":[{"episodeId":"manual-id","animeTitle":"手动重试匹配","episodeTitle":"第2集"}]}"""))
            server.enqueue(comments("manual"))
            next.retryAutomatic()
            awaitRequests()
            assertEquals("manual", next.comments.single().text)
            server.takeRequest()
            assertEquals("/api/v2/match", server.takeRequest().path)
            assertEquals("/api/v2/comment/manual-id?format=json", server.takeRequest().path)
        }
    }

    @Test fun unresolvedEpisodeClearsCommentsAndDoesNotFallbackToFilenameMatch() = runBlocking {
        MockWebServer().use { server ->
            server.start()
            val settings = configured(server, memoryPreferences())
            val saved = binding().copy(apiId = settings.apis.single().id)
            settings.rememberSeriesBinding(danmakuSeriesKey("account", item())!!, danmakuSeriesBinding(saved, item()))
            val next = DanmakuPlaybackState(settings, "next", "account", item(2), this)
            server.enqueue(search("AA"))
            server.enqueue(json("""{"bangumi":{"episodes":[{"episodeId":"next-id","episodeTitle":"第2集"}]}}"""))
            server.enqueue(comments("initial"))
            next.start()
            awaitRequests()
            assertEquals("initial", next.comments.single().text)
            next.retryAutomatic()
            // Explicit retry uses filename matching, but a failure must not retain the old overlay.
            server.enqueue(json("""{"isMatched":false,"matches":[]}"""))
            awaitRequests()
            assertEquals(R.string.danmaku_match_missing, next.notice)
            assertTrue(next.comments.isEmpty())
            assertNull(next.source)
            val fresh = DanmakuPlaybackState(settings, "next", "account", item(2), this)
            server.enqueue(search("AA"))
            server.enqueue(json("""{"bangumi":{"episodes":[{"episodeId":"old-id","episodeTitle":"第1集"}]}}"""))
            fresh.start()
            awaitRequests()
            assertEquals(R.string.danmaku_saved_missing, fresh.notice)
            assertTrue(fresh.comments.isEmpty())
            assertEquals(6, server.requestCount)
        }
    }

    @Test fun exactLegacyBindingCanReopenAndSeedNumberedSeriesOnly() = runBlocking {
        MockWebServer().use { server ->
            server.start()
            val settings = configured(server, memoryPreferences())
            val saved = binding().copy(apiId = settings.apis.single().id)
            settings.rememberBinding("first", saved)
            server.enqueue(search("AA"))
            server.enqueue(json("""{"bangumi":{"episodes":[{"episodeId":"regenerated-id","episodeTitle":"第1集"}]}}"""))
            server.enqueue(comments("reopened"))
            val state = DanmakuPlaybackState(settings, "first", "account", item(), this)
            state.start()
            awaitRequests()
            assertEquals("reopened", state.comments.single().text)
            assertEquals(saved, settings.seriesBinding(danmakuSeriesKey("account", item())!!)!!.binding)
        }
    }

    @Test fun latestUnnumberedChoiceBlocksPreviousSeriesMappingAndCanReopen() {
        val prefs = memoryPreferences()
        val settings = DanmakuSettings(prefs)
        val key = danmakuSeriesKey("account", item())!!
        settings.rememberSeriesBinding(key, danmakuSeriesBinding(binding(), item()))
        val latest = binding("特别篇", "new-source")
        settings.rememberSeriesBinding(key, danmakuSeriesBinding(latest, item(2)))
        val restored = DanmakuSettings(prefs).seriesBinding(key)!!
        assertEquals(latest, restored.binding)
        assertNull(danmakuSeriesEpisode(restored, item(3), episodes("第3集", "特别篇")))
        assertEquals(DanmakuEpisode("fresh-id", "特别篇"),
            danmakuSeriesEpisode(restored, item(2), listOf(DanmakuEpisode("fresh-id", "特别篇"))))
    }

    @Test fun changingApiDeploymentInvalidatesBothExactAndSeriesChoices() {
        val prefs = memoryPreferences()
        val settings = DanmakuSettings(prefs)
        settings.saveApi(null, "API", "https://example.com/old/")
        val apiId = settings.apis.single().id
        val saved = binding().copy(apiId = apiId)
        val key = danmakuSeriesKey("account", item())!!
        settings.rememberBinding("exact", saved)
        settings.rememberSeriesBinding(key, danmakuSeriesBinding(saved, item()))
        settings.saveApi(apiId, "API", "https://example.com/new/")
        val restored = DanmakuSettings(prefs)
        assertNull(restored.binding("exact"))
        assertNull(restored.seriesBinding(key))
    }

    private fun configured(server: MockWebServer, prefs: android.content.SharedPreferences): DanmakuSettings =
        DanmakuSettings(prefs).also { it.saveApi(null, "API", server.url("/").toString()) }
    private fun json(body: String) = MockResponse().setHeader("Content-Type", "application/json")
        .setBody(org.json.JSONObject(body).put("success", true).toString())
    private fun search(source: String) = json("""{"animes":[{"animeId":"regenerated-anime","animeTitle":"火影忍者","source":"$source","type":"TV","episodeCount":100}]}""")
    private fun comments(text: String) = json("""{"comments":[{"p":"1,1,16777215,0","m":"$text"}]}""")
    private suspend fun CoroutineScope.awaitRequests() { coroutineContext[Job]!!.children.toList().joinAll() }
}
