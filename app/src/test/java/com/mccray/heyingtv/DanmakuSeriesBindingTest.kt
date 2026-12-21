package com.mccray.heyingtv

import com.mccray.heyingtv.ui.DanmakuPlaybackState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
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
        assertEquals(DanmakuEpisodeNumber(null, 2), danmakuEpisodeNumber("【正片】 新剧 第2集 1个决定改变结局"))
        assertEquals(DanmakuEpisodeNumber(null, 2), danmakuEpisodeNumber("【qq】 新剧 第2集 1vN对决！"))
        for (title in listOf("2024-01-02", "20240102", "01.02", "第1集 第2集", "S01E01-E02",
            "第1集 2集连播", "第1集 2-3集", "第1集 2024年3月1日", "第1集 第2话", "第1集 2",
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

    @Test fun automaticMustRespectEpisodeSeasonAndConfirmedOffset() {
        val anchor = danmakuSeriesBinding(binding("第53集"), item(1, 2))
        val current = item(4, 2)
        fun trusted(label: String, name: String = "火影忍者") =
            trustedDanmakuMatch(DanmakuMatch("id", name, label), current, anchor)
        assertTrue(trusted("第56集"))
        assertTrue(trusted("S02E56"))
        for (label in listOf("第4集", "第55集", "S03E56", "第56集（上）", "特别篇")) {
            assertTrue(label, !trusted(label))
        }
        assertTrue(!trusted("第56集", "另一部作品"))
        assertTrue(!trustedDanmakuMatch(DanmakuMatch("id", "节目", "第2集"),
            item(2).copy(title = "特别篇"), null))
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

    @Test fun confirmedChoiceDefaultsToSeasonAndReloadsEvenAfterEmptyComments() = runBlocking {
        MockWebServer().use { server ->
            server.start()
            val prefs = memoryPreferences()
            val settings = configured(server, prefs)
            val api = settings.apis.single()
            val first = DanmakuPlaybackState(settings, "first", "account", item(), this)
            server.enqueue(json("""{"comments":[]}"""))
            val scope = first.select(api, "confirmed query", anime, DanmakuEpisode("old-id", "第101集"))
            awaitRequests()
            assertEquals(DanmakuScope.Season, scope)
            assertEquals(R.string.danmaku_no_comments, first.notice)
            val reloaded = DanmakuSettings(prefs)
            val latest = reloaded.seriesBinding(danmakuSeasonKey("account", item())!!)!!
            assertEquals("confirmed query", latest.binding.keyword)
            assertEquals("AA", latest.binding.source)
            assertNull(reloaded.seriesBinding(danmakuSeriesKey("account", item())!!))
            assertEquals(latest.binding, reloaded.binding("first"))
            server.enqueue(noMatch())
            server.enqueue(search("AA"))
            server.enqueue(directory("new-next-id", "第102集"))
            server.enqueue(comments("next comments"))
            val next = DanmakuPlaybackState(reloaded, "next", "account", item(2), this)
            next.start()
            awaitRequests()
            assertEquals("next comments", next.comments.single().text)
            assertEquals(DanmakuScope.Season, next.matchedScope)
            assertEquals("/api/v2/comment/old-id?format=json", server.takeRequest().path)
            assertEquals("/api/v2/match", server.takeRequest().path)
            assertEquals("confirmed query", server.takeRequest().requestUrl!!.queryParameter("keyword"))
            server.takeRequest()
            val commentRequest = server.takeRequest()
            assertEquals("/api/v2/comment/new-next-id?format=json", commentRequest.path)
            assertNull(commentRequest.getHeader("X-Emby-Token"))
            assertNull(commentRequest.getHeader("Authorization"))
        }
    }

    @Test fun automaticMatchWinsBeforeSharedMemoryAndManualRetryDoesNotOverwriteIt() = runBlocking {
        MockWebServer().use { server ->
            server.start()
            val settings = configured(server, memoryPreferences())
            val saved = binding().copy(apiId = settings.apis.single().id)
            val key = danmakuSeriesKey("account", item())!!
            settings.rememberSeriesBinding(key, danmakuSeriesBinding(saved, item()))
            server.enqueue(match("auto", "第2集"))
            server.enqueue(comments("auto comments"))
            val next = DanmakuPlaybackState(settings, "next", "account", item(2), this)
            next.start()
            awaitRequests()
            assertTrue(next.automatic)
            assertEquals("auto comments", next.comments.single().text)
            assertEquals("/api/v2/match", server.takeRequest().path)
            assertEquals("/api/v2/comment/auto?format=json", server.takeRequest().path)
            assertEquals(2, server.requestCount)
            server.enqueue(noMatch())
            next.retryAutomatic()
            awaitRequests()
            assertEquals(R.string.danmaku_match_missing, next.notice)
            assertTrue(next.comments.isEmpty())
            assertNull(next.source)
            assertEquals(saved, settings.seriesBinding(key)?.binding)
        }
    }

    @Test fun missingExactRecordCanRecoverAutomaticallyWithoutDiscardingIt() = runBlocking {
        MockWebServer().use { server ->
            server.start()
            val settings = configured(server, memoryPreferences())
            val saved = binding().copy(apiId = settings.apis.single().id)
            settings.rememberBinding("first", saved)
            server.enqueue(search("BB"))
            server.enqueue(match("auto", "第1集"))
            server.enqueue(comments("matched"))
            val state = DanmakuPlaybackState(settings, "first", "account", item(), this)
            state.start()
            awaitRequests()
            assertEquals("matched", state.comments.single().text)
            assertTrue(state.automatic)
            assertEquals(saved, settings.binding("first"))
            assertEquals(3, server.requestCount)
        }
    }

    @Test fun exactExceptionWinsEvenWhenSeasonSuggestsAnotherSource() = runBlocking {
        MockWebServer().use { server ->
            server.start()
            val settings = configured(server, memoryPreferences())
            val saved = binding().copy(apiId = settings.apis.single().id)
            settings.rememberSeriesBinding(danmakuSeasonKey("account", item())!!,
                danmakuSeriesBinding(saved.copy(source = "BB"), item()))
            settings.rememberBinding("second", saved.copy(episode = "特别篇"))
            server.enqueue(search("AA"))
            server.enqueue(directory("only", "特别篇"))
            server.enqueue(comments("manual"))
            val next = DanmakuPlaybackState(settings, "second", "account", item(2), this)
            next.start()
            awaitRequests()
            assertEquals(DanmakuScope.Episode, next.matchedScope)
            assertEquals("manual", next.comments.single().text)
            assertEquals(3, server.requestCount)
        }
    }

    @Test fun exactLegacyChoicePrecedesSharedAndNeverSeedsANewScopeOnItsOwn() = runBlocking {
        MockWebServer().use { server ->
            server.start()
            val settings = configured(server, memoryPreferences())
            val saved = binding().copy(apiId = settings.apis.single().id)
            settings.rememberBinding("first", saved)
            server.enqueue(search("AA"))
            server.enqueue(directory("regenerated-id", "第1集"))
            server.enqueue(comments("reopened"))
            val state = DanmakuPlaybackState(settings, "first", "account", item(), this)
            state.start()
            awaitRequests()
            assertEquals("reopened", state.comments.single().text)
            assertEquals(DanmakuScope.Episode, state.matchedScope)
            assertEquals(3, server.requestCount)
            assertNull(settings.seriesBinding(danmakuSeasonKey("account", item())!!))
        }
    }

    @Test fun specialEpisodesAndAmbiguousNumbersDoNotReplaceSeasonRules() {
        val settings = DanmakuSettings(memoryPreferences())
        val memory = DanmakuMemory(settings, "first", "account", item())
        assertEquals(DanmakuScope.Season, memory.save(binding(), memory.defaultScope))
        for (title in listOf("特别篇", "第2集（上）", "第2集 预告", "第2集/第3集", "S02E02")) {
            val next = DanmakuMemory(settings, "next", "account", item(2))
            assertEquals(DanmakuScope.Episode, next.save(binding(title, "BB"), DanmakuScope.Season))
            assertEquals(title, settings.binding("next")?.episode)
            assertEquals(binding(), next.records.single { it.scope == DanmakuScope.Season }.binding)
        }
        for (special in listOf(item(1, 0), item().copy(seriesId = null), item().copy(episodeNumber = null),
            item().copy(title = "番外"), item().copy(kind = EmbyKind.MOVIE))) {
            val only = DanmakuMemory(settings, "special", "account", special)
            assertEquals(listOf(DanmakuScope.Episode), only.scopes)
            assertEquals(DanmakuScope.Episode, only.save(binding("第2集"), DanmakuScope.Series))
        }
    }

    @Test fun combinedOrContradictoryEmbyTitlesCannotSeedOrInheritASeason() {
        val settings = DanmakuSettings(memoryPreferences())
        val saved = binding()
        DanmakuMemory(settings, "first", "account", item()).save(saved, DanmakuScope.Season)
        for (title in listOf("第2集 第3集", "S01E02-E03", "S01E02 S01E03", "第2季 第2集", "第3集")) {
            val combined = item(2).copy(title = title)
            val memory = DanmakuMemory(settings, "second", "account", combined)
            assertEquals(title, DanmakuScope.Episode, memory.defaultScope)
            assertTrue(memory.records.none { it.scope == DanmakuScope.Season })
            assertEquals(DanmakuScope.Episode, memory.save(binding("第12集"), DanmakuScope.Season))
            assertEquals(saved, settings.seriesBinding(danmakuSeasonKey("account", item())!!)?.binding)
        }
        assertTrue(item(2).copy(title = "第2集 1vN对决！").isNumberedDanmakuEpisode())
    }

    @Test fun missingSpecialAndNegativeOffsetMustNotFallBackToAnUnrelatedEpisode() {
        val regular = DanmakuMatch("id", "火影忍者", "第2集")
        val special = danmakuSeriesBinding(binding("特别篇"), item(2))
        assertTrue(!trustedDanmakuMatch(regular, item(2), special))
        val shifted = danmakuSeriesBinding(binding("第1集"), item(4))
        assertTrue(!trustedDanmakuMatch(regular, item(2), shifted))
    }

    @Test fun duplicateTitlesCannotOverwriteTheSeasonOrLeaveAnOlderDirectory() = runBlocking {
        MockWebServer().use { server ->
            server.start()
            val settings = configured(server, memoryPreferences())
            val api = settings.apis.single()
            val cache = DanmakuEpisodeCache()
            val saved = binding("第101集").copy(apiId = api.id)
            val key = danmakuSeasonKey("account", item())!!
            settings.rememberSeriesBinding(key, danmakuSeriesBinding(saved, item()))
            cache.remember(saved, episodes("第1集", "第2集"))
            val state = DanmakuPlaybackState(settings, "second", "account", item(2), this, cache)
            val duplicates = episodes("第2集", "第2集")
            server.enqueue(comments("chosen"))
            val scope = state.select(api, "火影", anime, duplicates.last(), episodes = duplicates)
            awaitRequests()
            assertEquals("chosen", state.comments.single().text)
            assertNull(scope)
            assertNull(cache.get(saved))
            assertNull(settings.binding("second"))
            assertEquals(saved, settings.seriesBinding(key)?.binding)
            cache.remember(saved, episodes("第1集"))
            server.enqueue(comments("other show"))
            assertNull(state.select(api, "火影", anime, duplicates.first(),
                episodes = listOf(duplicates.first()), uniqueTitle = false))
            awaitRequests()
            assertEquals("other show", state.comments.single().text)
            assertNull(cache.get(saved))
            assertEquals(saved, settings.seriesBinding(key)?.binding)
        }
    }

    @Test fun noValidOffsetDoesNotFallThroughToUnshiftedSeriesOrAutomaticMatch() = runBlocking {
        MockWebServer().use { server ->
            server.start()
            val settings = configured(server, memoryPreferences())
            val saved = binding().copy(apiId = settings.apis.single().id)
            settings.rememberSeriesBinding(danmakuSeasonKey("account", item())!!, danmakuSeriesBinding(saved, item(4)))
            settings.rememberSeriesBinding(danmakuSeriesKey("account", item())!!, danmakuSeriesBinding(saved, item()))
            server.enqueue(match("wrong", "第2集"))
            server.enqueue(comments("wrong"))
            val second = DanmakuPlaybackState(settings, "second", "account", item(2), this)
            second.start()
            awaitRequests()
            assertEquals(0, server.requestCount)
            assertTrue(second.comments.isEmpty())
            assertEquals(R.string.danmaku_saved_missing, second.notice)
        }
    }

    @Test fun manualRetryCanRecoverAnUnavailableSpecialWithoutReplacingTheRecord() = runBlocking {
        MockWebServer().use { server ->
            server.start()
            val settings = configured(server, memoryPreferences())
            val saved = binding("特别篇").copy(apiId = settings.apis.single().id)
            settings.rememberBinding("second", saved)
            server.enqueue(search("BB"))
            server.enqueue(match("manual", "第2集"))
            server.enqueue(comments("manual"))
            val second = DanmakuPlaybackState(settings, "second", "account", item(2), this)
            second.start()
            awaitRequests()
            assertEquals(1, server.requestCount)
            assertEquals(R.string.danmaku_saved_missing, second.notice)
            second.retryAutomatic()
            awaitRequests()
            assertEquals("manual", second.comments.single().text)
            assertEquals(saved, settings.binding("second"))
        }
    }

    @Test fun stoppingPlaybackCancelsBothAutomaticAndDirectoryRequests() = runBlocking {
        MockWebServer().use { server ->
            server.start()
            val settings = configured(server, memoryPreferences())
            val saved = binding().copy(apiId = settings.apis.single().id)
            settings.rememberSeriesBinding(danmakuSeasonKey("account", item())!!, danmakuSeriesBinding(saved, item()))
            server.enqueue(noMatch().setBodyDelay(1, java.util.concurrent.TimeUnit.SECONDS))
            server.enqueue(search("AA").setBodyDelay(1, java.util.concurrent.TimeUnit.SECONDS))
            val state = DanmakuPlaybackState(settings, "second", "account", item(2), this)
            state.start()
            withTimeout(3_000) { while (server.requestCount < 2) delay(10) }
            state.stop()
            awaitRequests()
            assertEquals(2, server.requestCount)
            assertTrue(!state.busy && state.comments.isEmpty())
            assertNull(state.error)
            assertNull(state.source)
        }
    }

    @Test fun seasonScopesAreIndependentAndChangesAndRemovalSurviveRestart() {
        val prefs = memoryPreferences()
        val settings = DanmakuSettings(prefs)
        val a = DanmakuMemory(settings, "a", "account", item())
        val b = DanmakuMemory(settings, "b", "account", item(1, 2))
        a.save(binding(), DanmakuScope.Season)
        b.save(binding("第53集", "BB"), DanmakuScope.Season)
        assertNotEquals(danmakuSeasonKey("account", item()), danmakuSeasonKey("account", item(1, 2)))
        assertNotEquals(danmakuSeasonKey("account", item()), danmakuSeasonKey("other", item()))
        val next = DanmakuMemory(DanmakuSettings(prefs), "next", "account", item(4, 2))
        val second = next.records.single()
        assertEquals(52, second.offset)
        assertEquals(56, second.anchor.expectedEpisode(item(4, 2)))
        next.move(second, DanmakuScope.Series)
        assertEquals(DanmakuScope.Series, next.records.single().scope)
        next.clear(DanmakuScope.Series)
        next.clear(DanmakuScope.Episode)
        val reloaded = DanmakuSettings(prefs)
        assertTrue(DanmakuMemory(reloaded, "next", "account", item(4, 2)).records.isEmpty())
        assertEquals(binding(), DanmakuMemory(reloaded, "third", "account", item(3)).records.single().binding)
        assertEquals("BB", reloaded.binding("b")?.source)
    }

    @Test fun conflictUsesConfirmedOffsetAndCachedDirectoryAcrossConsecutiveEpisodes() = runBlocking {
        MockWebServer().use { server ->
            server.start()
            val settings = configured(server, memoryPreferences())
            val api = settings.apis.single()
            val cache = DanmakuEpisodeCache()
            val first = DanmakuPlaybackState(settings, "a", "account", item(), this, cache)
            val list = episodes("第101集", "第103集", "第102集")
            server.enqueue(comments("first"))
            first.select(api, "火影", anime, list.first(), episodes = list)
            awaitRequests()
            server.takeRequest()
            for (n in 2..3) {
                server.enqueue(if (n == 2) match("wrong", "第2集") else noMatch())
                server.enqueue(comments("episode-$n"))
                val next = DanmakuPlaybackState(settings, "e$n", "account", item(n), this, cache)
                next.start()
                awaitRequests()
                assertEquals("episode-$n", next.comments.single().text)
                assertEquals(DanmakuScope.Season, next.matchedScope)
                assertEquals("/api/v2/match", server.takeRequest().path)
                val id = if (n == 2) "id-2" else "id-1"
                assertEquals("/api/v2/comment/$id?format=json", server.takeRequest().path)
            }
            assertEquals(5, server.requestCount)
        }
    }

    @Test fun slowAutomaticLookupPreparesOnlyOneDirectoryAndNeverDownloadsTheWrongEpisode() = runBlocking {
        MockWebServer().use { server ->
            server.start()
            val settings = configured(server, memoryPreferences())
            val saved = binding("【qq】 新剧 第2集 1vN对决！").copy(apiId = settings.apis.single().id)
            val memory = DanmakuMemory(settings, "second", "account", item(2))
            assertEquals(DanmakuScope.Season, memory.save(saved, memory.defaultScope))
            server.enqueue(noMatch().setBodyDelay(600, java.util.concurrent.TimeUnit.MILLISECONDS))
            server.enqueue(search("AA"))
            server.enqueue(directory("next", "【qq】 新剧 第3集 下一站"))
            server.enqueue(comments("third"))
            val next = DanmakuPlaybackState(settings, "third", "account", item(3), this)
            next.start()
            awaitRequests()
            assertEquals("third", next.comments.single().text)
            assertEquals(DanmakuScope.Season, next.matchedScope)
            assertEquals(4, server.requestCount)
            assertEquals("/api/v2/match", server.takeRequest().path)
            assertEquals("/api/v2/search/anime", server.takeRequest().requestUrl?.encodedPath)
            assertEquals("/api/v2/bangumi/regenerated-anime", server.takeRequest().path)
            assertEquals("/api/v2/comment/next?format=json", server.takeRequest().path)
        }
    }

    @Test fun clearingSeasonKeepsExactAndSeriesAndNeverRecreatesIt() {
        val prefs = memoryPreferences()
        val settings = DanmakuSettings(prefs)
        val memory = DanmakuMemory(settings, "first", "account", item())
        memory.save(binding(), DanmakuScope.Series)
        memory.save(binding("第11集", "BB"), DanmakuScope.Season)
        memory.clear(DanmakuScope.Season)
        val restored = DanmakuMemory(DanmakuSettings(prefs), "first", "account", item())
        assertEquals(listOf(DanmakuScope.Episode, DanmakuScope.Series), restored.records.map { it.scope })
        assertEquals("BB", restored.records.first().binding.source)
        assertEquals("AA", restored.records.last().binding.source)
        restored.clear(DanmakuScope.Episode)
        assertEquals(DanmakuScope.Series, restored.records.single().scope)
    }

    @Test fun unmatchedSeasonFallsBackToLegacySeriesAndAmbiguityNeverPicksFirst() = runBlocking {
        MockWebServer().use { server ->
            server.start()
            val settings = configured(server, memoryPreferences())
            val saved = binding().copy(apiId = settings.apis.single().id)
            settings.rememberSeriesBinding(danmakuSeasonKey("account", item())!!,
                danmakuSeriesBinding(saved.copy(source = "BB"), item()))
            settings.rememberSeriesBinding(danmakuSeriesKey("account", item())!!, danmakuSeriesBinding(saved, item()))
            server.enqueue(noMatch())
            server.enqueue(search("AA"))
            server.enqueue(search("AA"))
            server.enqueue(directory("fresh", "第2集"))
            server.enqueue(comments("series"))
            val next = DanmakuPlaybackState(settings, "second", "account", item(2), this)
            next.start()
            awaitRequests()
            assertEquals("series", next.comments.single().text)
            assertEquals(DanmakuScope.Series, next.matchedScope)
            assertEquals(5, server.requestCount)
            server.enqueue(noMatch())
            server.enqueue(search("AA"))
            server.enqueue(search("AA"))
            server.enqueue(json("""{"bangumi":{"episodes":[{"episodeId":"a","episodeTitle":"第2集"},{"episodeId":"b","episodeTitle":"02"}]}}"""))
            val unresolved = DanmakuPlaybackState(settings, "second", "account", item(2), this)
            unresolved.start()
            awaitRequests()
            assertTrue(unresolved.comments.isEmpty())
            assertEquals(R.string.danmaku_saved_missing, unresolved.notice)
            assertEquals(9, server.requestCount)
        }
    }

    @Test fun staleDirectoryIsRefreshedOnceAndNeverPersistsAnEpisodeId() = runBlocking {
        MockWebServer().use { server ->
            server.start()
            val settings = configured(server, memoryPreferences())
            val saved = binding().copy(apiId = settings.apis.single().id)
            val cache = DanmakuEpisodeCache()
            cache.remember(saved, episodes("第1集", "第2集"))
            settings.rememberSeriesBinding(danmakuSeasonKey("account", item())!!, danmakuSeriesBinding(saved, item()))
            server.enqueue(MockResponse().setResponseCode(503))
            server.enqueue(MockResponse().setResponseCode(404))
            server.enqueue(search("AA"))
            server.enqueue(directory("fresh", "第2集"))
            server.enqueue(comments("updated"))
            val next = DanmakuPlaybackState(settings, "second", "account", item(2), this, cache)
            next.start()
            awaitRequests()
            assertEquals("updated", next.comments.single().text)
            assertEquals(5, server.requestCount)
        }
    }

    @Test fun changingApiDeploymentInvalidatesBothExactAndSeriesChoices() {
        val prefs = memoryPreferences()
        val settings = DanmakuSettings(prefs)
        settings.saveApi(null, "API", "https://example.com/old/")
        val apiId = settings.apis.single().id
        val saved = binding().copy(apiId = apiId)
        val key = danmakuSeriesKey("account", item())!!
        val season = danmakuSeasonKey("account", item())!!
        settings.rememberBinding("exact", saved)
        settings.rememberSeriesBinding(key, danmakuSeriesBinding(saved, item()))
        settings.rememberSeriesBinding(season, danmakuSeriesBinding(saved, item()))
        settings.saveApi(apiId, "API", "https://example.com/new/")
        val restored = DanmakuSettings(prefs)
        assertNull(restored.binding("exact"))
        assertNull(restored.seriesBinding(key))
        assertNull(restored.seriesBinding(season))
    }

    private val anime = DanmakuAnime("anime", "火影忍者", "AA", "TV", 100)
    private fun noMatch() = json("""{"isMatched":false,"matches":[]}""")
    private fun match(id: String, title: String) =
        json("""{"isMatched":true,"matches":[{"episodeId":"$id","animeTitle":"火影忍者","episodeTitle":"$title"}]}""")
    private fun directory(id: String, title: String) =
        json("""{"bangumi":{"episodes":[{"episodeId":"$id","episodeTitle":"$title"}]}}""")
    private fun configured(server: MockWebServer, prefs: android.content.SharedPreferences): DanmakuSettings =
        DanmakuSettings(prefs).also { it.saveApi(null, "API", server.url("/").toString()) }
    private fun json(body: String) = MockResponse().setHeader("Content-Type", "application/json")
        .setBody(org.json.JSONObject(body).put("success", true).toString())
    private fun search(source: String) = json("""{"animes":[{"animeId":"regenerated-anime","animeTitle":"火影忍者","source":"$source","type":"TV","episodeCount":100}]}""")
    private fun comments(text: String) = json("""{"comments":[{"p":"1,1,16777215,0","m":"$text"}]}""")
    private suspend fun CoroutineScope.awaitRequests() { coroutineContext[Job]!!.children.toList().joinAll() }
}
