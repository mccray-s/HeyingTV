package com.mccray.heyingtv

import android.content.SharedPreferences
import com.mccray.heyingtv.ui.LocalPlaybackSegmentEdits
import java.lang.reflect.Proxy
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PlaybackSegmentDraftPersistenceTest {
    private val intro = PlaybackSegmentKind.Intro
    private val credits = PlaybackSegmentKind.Credits
    private val episode = PlaybackSegmentScope.Episode
    private val season = PlaybackSegmentScope.Season
    private val series = PlaybackSegmentScope.Series
    private val key = PlaybackSegmentKey("account", "episode", "cut", 100_000, "show", 1, isEpisode = true)

    @Test fun marksDefaultToSeriesOnlyWhenAvailable() {
        val store = PlaybackSegmentStore(MemoryPreferences().preferences)
        fun defaultFor(item: PlaybackSegmentKey) = LocalPlaybackSegmentEdits(store, item).defaultScope
        assertEquals(series, defaultFor(key))
        assertEquals(series, defaultFor(key.copy(seasonNumber = null)))
        assertEquals(episode, defaultFor(key.copy(seasonNumber = 0)))
        assertEquals(episode, defaultFor(key.copy(seriesId = null)))
        assertEquals(episode, defaultFor(key.copy(seriesId = null, seasonNumber = null, isEpisode = false)))
    }

    @Test fun endFirstDraftSurvivesReloadWithoutOverwritingAnyConfirmedScope() = runBlocking {
        val memory = MemoryPreferences()
        val store = PlaybackSegmentStore(memory.preferences)
        val saved = PlaybackSegmentMarks(intro = PlaybackSegment(1_000, 10_000))
        for (scope in listOf(episode, season, series)) assertTrue(store.save(key, scope, intro, saved))
        val draft = PlaybackSegmentDraft(endMs = 20_000)
        assertTrue(store.saveDraft(key, intro, draft))
        val loaded = PlaybackSegmentStore(memory.preferences).load(key)
        assertEquals(draft, loaded.draft(intro))
        for (scope in listOf(episode, season, series)) assertEquals(saved, loaded.at(scope))
        assertNull(store.load(key.copy(durationMs = 100_001)).draft(intro))
        assertNull(store.load(key.copy(sourceId = "other-cut")).draft(intro))
        assertNull(store.load(key.copy(itemId = "other-episode")).draft(intro))
        assertNull(store.load(key.copy(namespace = "other-account")).draft(intro))
    }

    @Test fun savedSeriesAndSeasonMarksSupportAutoWithinTheirScope() = runBlocking {
        val preferences = MemoryPreferences().preferences
        val store = PlaybackSegmentStore(preferences)
        val seriesIntro = PlaybackSegment(0, 18_000)
        val seasonIntro = PlaybackSegment(5_000, 12_000)
        assertTrue(store.save(key, series, intro, PlaybackSegmentMarks(intro = seriesIntro)))
        assertTrue(store.save(key, season, intro, PlaybackSegmentMarks(intro = seasonIntro)))
        assertTrue(store.save(key, series, credits, PlaybackSegmentMarks(credits = PlaybackSegment(80_000, toEnd = true))))

        val reloaded = PlaybackSegmentStore(preferences)
        suspend fun resolve(item: PlaybackSegmentKey): PlaybackResolvedSegments =
            resolvePlaybackSegments(item.durationMs, reloaded.load(item), emptyMap(), PlaybackSegmentSourcePreferences())

        val nextEpisode = key.copy(itemId = "episode-2", sourceId = "cut-2", durationMs = 130_000)
        val nextSeason = nextEpisode.copy(itemId = "season-2-episode-1", sourceId = "cut-3", seasonNumber = 2)
        val sameSeason = resolve(nextEpisode)
        assertNull(sameSeason.actionAt(0, true, true, true))
        val seasonPrompt = requireNotNull(sameSeason.actionAt(8_000, true, true, true))
        assertEquals(seasonIntro, seasonPrompt.range)
        assertTrue(seasonPrompt.automatic)
        val followingSeason = resolve(nextSeason)
        val seriesPrompt = requireNotNull(followingSeason.actionAt(0, true, true, true))
        assertEquals(seriesIntro, seriesPrompt.range)
        assertTrue(seriesPrompt.automatic)
        assertNull(followingSeason.actionAt(109_999, true, true, true))
        val ending = requireNotNull(followingSeason.actionAt(110_000, true, true, true))
        assertEquals(PlaybackSegment(110_000, 130_000, toEnd = true), ending.range)
        assertEquals(PlaybackSegmentCue.NextEpisode, ending.cue)
        assertTrue(ending.automatic)
        assertNull(resolve(nextSeason.copy(seriesId = "other-show")).actionAt(8_000, true, true, true))
    }

    @Test fun quickMarksProjectAcrossEpisodesWithoutOverwritingAnException() = runBlocking {
        val store = PlaybackSegmentStore(MemoryPreferences().preferences)
        val start = requireNotNull(quickPlaybackSegment(intro, 15_000, key.durationMs, true))
        val end = requireNotNull(quickPlaybackSegment(credits, 90_000, key.durationMs, true))
        assertTrue(store.save(key, series, intro, PlaybackSegmentMarks(intro = start)))
        assertTrue(store.save(key, series, credits, PlaybackSegmentMarks(intro = start, credits = end)))
        val exception = PlaybackSegment(0, 9_000)
        assertTrue(store.save(key, episode, intro, PlaybackSegmentMarks(intro = exception)))
        suspend fun resolve(k: PlaybackSegmentKey) = resolvePlaybackSegments(k.durationMs, store.load(k),
            emptyMap(), PlaybackSegmentSourcePreferences())
        assertEquals(exception, resolve(key).actionAt(0, true, true, true)?.range)
        val next = resolve(key.copy(itemId = "next", seasonNumber = 3, durationMs = 150_000))
        assertEquals(start, next.actionAt(0, true, true, true)?.range)
        assertEquals(PlaybackSegment(140_000, 150_000, toEnd = true), next.terminalCredits())
        assertTrue(requireNotNull(next.actionAt(140_000, true, true, true)).automatic)
    }

    @Test fun shortEpisodesCannotSilentlyReplaceLongerSharedMarks() = runBlocking {
        val store = PlaybackSegmentStore(MemoryPreferences().preferences)
        val opening = PlaybackSegment(0, 15_000)
        val ending = PlaybackSegment(80_000, toEnd = true)
        assertTrue(store.save(key, series, intro, PlaybackSegmentMarks(intro = opening)))
        assertTrue(store.save(key, season, credits, PlaybackSegmentMarks(credits = ending)))
        val short = store.load(key.copy(itemId = "short", durationMs = 10_000))
        assertNull(short.series.intro)
        assertNull(short.season.credits)
        assertTrue(short.requiresOverwrite(series, intro, PlaybackSegment(0, 4_000)))
        assertTrue(short.requiresOverwrite(season, credits, PlaybackSegment(7_000, toEnd = true)))
        assertFalse(short.requiresOverwrite(series, credits, PlaybackSegment(7_000, toEnd = true)))
        assertFalse(short.requiresOverwrite(episode, intro, PlaybackSegment(0, 4_000)))
        val original = store.load(key)
        assertFalse(original.requiresOverwrite(series, intro, opening))
        assertTrue(original.requiresOverwrite(series, intro, PlaybackSegment(0, 8_000)))
    }

    @Test fun endRelativeCreditsNeverAutoAdvancePastAnEntireShortEpisode() = runBlocking {
        val store = PlaybackSegmentStore(MemoryPreferences().preferences)
        val ending = PlaybackSegment(80_000, toEnd = true)
        assertTrue(store.save(key, series, credits, PlaybackSegmentMarks(credits = ending)))
        val short = key.copy(itemId = "short", durationMs = 20_000)
        val rules = store.load(short)
        val resolved = resolvePlaybackSegments(short.durationMs, rules, emptyMap(), PlaybackSegmentSourcePreferences())
        val action = requireNotNull(resolved.actionAt(0, true, true, true))
        assertEquals(PlaybackSegmentCue.NextEpisode, action.cue)
        assertEquals(PlaybackSegmentMode.Prompt,
            action.modeFor(PlaybackPreferences(episodeCreditsMode = PlaybackSegmentMode.Auto), true))
        assertNull(resolved.terminalCredits())
    }

    @Test fun confirmedSaveClearsBothExplicitAndLegacyDraftsButPreservesOtherKind() = runBlocking {
        val memory = MemoryPreferences()
        val legacy = PlaybackSegmentMarks(intro = PlaybackSegment(2_000), credits = PlaybackSegment(90_000, 95_000), pendingKind = intro)
        memory.values[key.storageKey()] = PlaybackSegmentRecord.encode(legacy)
        memory.values[key.draftKey(requireNotNull(key.templateKey(season, intro)), key.storageKey())] = "3000"
        val store = PlaybackSegmentStore(memory.preferences)
        assertEquals(PlaybackSegmentDraft(startMs = 2_000), store.load(key).draft(intro))
        assertNull(store.load(key).episode.intro)
        assertTrue(store.saveDraft(key, intro, PlaybackSegmentDraft(endMs = 15_000)))
        assertEquals(PlaybackSegmentDraft(endMs = 15_000), store.load(key).draft(intro))
        val confirmed = PlaybackSegmentMarks(intro = PlaybackSegment(1_000, 15_000))
        assertTrue(store.save(key, season, intro, confirmed))
        val loaded = PlaybackSegmentStore(memory.preferences).load(key)
        assertNull(loaded.draft(intro))
        assertEquals(confirmed, loaded.at(season))
        assertEquals(legacy.credits, loaded.at(episode).credits)
        assertNull(loaded.at(episode).intro)
    }

    @Test fun failedCommitRetainsDraftAndConfirmedRule() = runBlocking {
        val memory = MemoryPreferences()
        val store = PlaybackSegmentStore(memory.preferences)
        val original = PlaybackSegmentMarks(intro = PlaybackSegment(1_000, 10_000))
        assertTrue(store.save(key, season, intro, original))
        val draft = PlaybackSegmentDraft(endMs = 20_000)
        assertTrue(store.saveDraft(key, intro, draft))
        memory.failCommit = true
        assertFalse(store.save(key, season, intro, PlaybackSegmentMarks(intro = PlaybackSegment(2_000, 20_000))))
        val loaded = store.load(key)
        assertEquals(original, loaded.at(season))
        assertEquals(draft, loaded.draft(intro))
    }

    @Test fun boundedEpisodeCreditsRemainBoundedAfterSavingAndProjection() = runBlocking {
        val store = PlaybackSegmentStore(MemoryPreferences().preferences)
        val bounded = PlaybackSegmentMarks(credits = PlaybackSegment(90_000, 100_000))
        assertTrue(store.save(key, episode, credits, bounded))
        assertTrue(store.save(key, season, credits, bounded))
        assertEquals(bounded, store.load(key).at(episode))
        assertEquals(PlaybackSegment(110_000, 120_000), store.load(key.copy(itemId = "next", durationMs = 120_000)).at(season).credits)
    }

    @Test fun savingOrDeletingAnEpisodeMarkKeepsTheOtherKindsLegacyDraft() = runBlocking {
        for (newIntro in listOf(PlaybackSegment(1_000, 12_000), null)) {
            val memory = MemoryPreferences()
            val old = PlaybackSegmentMarks(PlaybackSegment(0, 10_000), PlaybackSegment(80_000), credits)
            memory.values[key.storageKey()] = PlaybackSegmentRecord.encode(old)
            val store = PlaybackSegmentStore(memory.preferences)
            assertTrue(store.save(key, episode, intro, PlaybackSegmentMarks(intro = newIntro)))
            val loaded = PlaybackSegmentStore(memory.preferences).load(key)
            assertEquals(newIntro, loaded.at(episode).intro)
            assertNull(loaded.at(episode).credits)
            assertEquals(PlaybackSegmentDraft(startMs = 80_000), loaded.draft(credits))
        }
    }

    @Test fun discardingADraftDoesNotDeleteAConfirmedMarkOrRevealALegacyDraft() = runBlocking {
        val memory = MemoryPreferences()
        val saved = PlaybackSegmentMarks(intro = PlaybackSegment(1_000, 10_000))
        memory.values[key.storageKey()] = PlaybackSegmentRecord.encode(saved)
        val store = PlaybackSegmentStore(memory.preferences)
        assertTrue(store.save(key, season, intro, saved))
        memory.values[key.draftKey(requireNotNull(key.templateKey(season, intro)), key.storageKey())] = "2000"
        assertTrue(store.saveDraft(key, intro, PlaybackSegmentDraft(endMs = 20_000)))
        assertTrue(store.save(key, season, intro, PlaybackSegmentMarks()))
        assertEquals(PlaybackSegmentDraft(endMs = 20_000), store.load(key).draft(intro))
        assertTrue(store.discardDraft(key, intro))
        val loaded = store.load(key)
        assertNull(loaded.draft(intro))
        assertEquals(saved, loaded.at(episode))
    }

    @Test fun editorDoesNotPrefillUnconfirmedProviderTimings() {
        val candidate = PlaybackSegment(12_000, 28_000)
        val verified = PlaybackResolvedSegments(intro = PlaybackResolvedSegment(
            PlaybackSegmentSource.TheIntroDb, PlaybackSegmentCandidate(listOf(candidate)),
        ))
        val provisional = verified.copy(intro = verified.intro!!.copy(
            candidate = verified.intro.candidate.copy(allowsPrompt = false, allowsAutoSkip = false),
        ))
        assertEquals(PlaybackSegmentDraft(), segmentEditorDraft(null, provisional, intro))
        assertEquals(PlaybackSegmentDraft(12_000, 28_000), segmentEditorDraft(null, verified, intro))
        val draft = PlaybackSegmentDraft(endMs = 10_000)
        assertEquals(draft, segmentEditorDraft(PlaybackSegmentRules(editorDrafts = mapOf(intro to draft)), verified, intro))
    }

    /** Only the actual preference operations used by the store; commit remains transactional. */
    private class MemoryPreferences {
        val values = mutableMapOf<String, Any>()
        var failCommit = false
        val preferences: SharedPreferences = proxy(SharedPreferences::class.java) { method, args ->
            when (method) {
                "getString" -> values[args[0] as String] as String? ?: args[1]
                "contains" -> values.containsKey(args[0] as String)
                "edit" -> editor()
                else -> error("Unexpected preference operation: $method")
            }
        }

        private fun editor(): SharedPreferences.Editor {
            val changes = mutableMapOf<String, Any?>()
            lateinit var editor: SharedPreferences.Editor
            editor = proxy(SharedPreferences.Editor::class.java) { method, args ->
                when (method) {
                    "putString", "putBoolean" -> { changes[args[0] as String] = args[1]; editor }
                    "remove" -> { changes[args[0] as String] = null; editor }
                    "commit" -> if (failCommit) false else {
                        for ((key, value) in changes) if (value == null) values.remove(key) else values[key] = value
                        true
                    }
                    else -> error("Unexpected editor operation: $method")
                }
            }
            return editor
        }

        private fun <T : Any> proxy(type: Class<T>, call: (String, Array<out Any?>) -> Any?): T =
            requireNotNull(type.cast(Proxy.newProxyInstance(type.classLoader, arrayOf(type)) { _, method, args ->
                call(method.name, args ?: emptyArray())
            }))
    }
}
