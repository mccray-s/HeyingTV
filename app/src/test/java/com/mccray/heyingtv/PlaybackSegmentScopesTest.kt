package com.mccray.heyingtv

import okhttp3.HttpUrl.Companion.toHttpUrl
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Test

class PlaybackSegmentScopesTest {
    private val intro = PlaybackSegmentKind.Intro
    private val credits = PlaybackSegmentKind.Credits
    private val season = PlaybackSegmentScope.Season
    private val series = PlaybackSegmentScope.Series
    private val duration = 1_200_000L
    private val first = PlaybackSegmentKey("account", "s1e1", "cut-a", duration, "show", 1)
    private val second = first.copy(itemId = "s1e2", sourceId = "cut-b")
    private val followingSeason = first.copy(itemId = "s2e1", seasonNumber = 2)

    @Test fun seasonRulesShareOnlyWithinASeasonWhileSeriesRulesReachTheNextSeason() {
        val firstSeason = requireNotNull(first.templateKey(season, intro))
        val show = first.templateKey(series, intro)
        assertEquals(firstSeason, second.templateKey(season, intro))
        assertNotEquals(firstSeason, followingSeason.templateKey(season, intro))
        assertEquals(show, followingSeason.templateKey(series, intro))
        assertNotEquals(show, first.copy(namespace = "other account").templateKey(series, intro))
        assertNotEquals(show, first.copy(seriesId = "other show").templateKey(series, intro))
        assertNull(first.copy(seasonNumber = 0).templateKey(series, intro))
        assertNull(first.copy(seasonNumber = null).templateKey(season, intro))
        assertNotEquals(first.draftKey(firstSeason, first.storageKey()), second.draftKey(firstSeason, second.storageKey()))
    }

    @Test fun exactEpisodeOverridesSeasonAndSeasonOverridesSeriesPerSegmentWithoutJoiningBoundaries() {
        val custom = PlaybackSegment(45_000, 70_000)
        val seasonIntro = PlaybackSegment(20_000, 30_000)
        val seriesIntro = PlaybackSegment(0, 90_000)
        val seriesCredits = PlaybackSegment(1_130_000, 1_180_000)
        val rules = PlaybackSegmentRules(
            episode = PlaybackSegmentMarks(intro = custom),
            season = PlaybackSegmentMarks(intro = seasonIntro),
            series = PlaybackSegmentMarks(intro = seriesIntro, credits = seriesCredits),
        )
        assertEquals(PlaybackSegmentMarks(custom, seriesCredits), rules.resolve(duration))
        assertEquals(PlaybackSegmentMarks(seasonIntro, seriesCredits),
            rules.copy(episode = PlaybackSegmentMarks()).resolve(duration))
        assertEquals(PlaybackSegmentMarks(seriesIntro, seriesCredits),
            rules.copy(episode = PlaybackSegmentMarks(), season = PlaybackSegmentMarks()).resolve(duration))
        val draft = PlaybackSegment(25_000)
        assertEquals(PlaybackSegmentMarks(draft, seriesCredits), rules.copy(episode = PlaybackSegmentMarks(draft)).resolve(duration))
        val overlap = PlaybackSegment(51_000, 56_000)
        val invalidMix = rules.copy(series = PlaybackSegmentMarks(credits = overlap)).resolve(duration)
        assertEquals(PlaybackSegmentMarks(intro = custom), invalidMix)
    }

    @Test fun projectedCreditsPreserveTheSceneAfterCreditsAndRejectDifferentCuts() {
        val ending = PlaybackSegment(1_130_000, 1_185_000)
        val template = PlaybackSegmentTemplate(ending, duration)
        val restored = requireNotNull(PlaybackSegmentRecord.decodeTemplate(
            PlaybackSegmentRecord.encodeTemplate(template, credits), credits,
        ))
        val projected = requireNotNull(restored.forPlayback(credits, 1_240_000))
        assertEquals(PlaybackSegment(1_170_000, 1_225_000), projected)
        assertNull(PlaybackSegmentMarks(credits = projected).cueAt(1_225_000, true))
        assertNull(restored.forPlayback(credits, 1_260_001))
        val opening = PlaybackSegment(15_000, 47_000)
        assertEquals(opening, PlaybackSegmentTemplate(opening, duration).forPlayback(intro, 1_240_000))
        assertNull(PlaybackSegmentTemplate(opening, duration).forPlayback(intro, 0))
        val incomplete = PlaybackSegmentTemplate(PlaybackSegment(1_140_000), duration)
        assertNull(PlaybackSegmentRecord.decodeTemplate(PlaybackSegmentRecord.encodeTemplate(incomplete, credits), credits))
    }

    @Test fun preloadSkipsOnlyACompleteIntroStartingAtZeroWhenAutomaticSkippingIsEnabled() {
        val opening = PlaybackSegment(0, 35_000)
        val ready = PlaybackSegmentMarks(intro = opening)
        assertEquals(opening, ready.preloadIntro(enabled = true))
        assertNull(ready.preloadIntro(enabled = false))
        assertNull(ready.copy(intro = opening.copy(startMs = 14_000)).preloadIntro(enabled = true))
        assertNull(ready.copy(intro = opening.copy(endMs = null)).preloadIntro(enabled = true))
    }

    @Test fun warmedIntroRequiresTheExactSeekableTimelineAndTheSameRulesAtPlayback() {
        val opening = PlaybackSegment(0, 35_000)
        val stream = EmbyStream(
            EmbyItem("s1e2", "第二集", 0, EmbyKind.EPISODE), EmbyMethod.DirectPlay,
            "https://example.invalid/video.mp4".toHttpUrl(), hls = false, sourceVideo = null,
            startPositionMs = 0, sourceId = "cut-b", playSessionId = "session", liveStreamId = null,
            audioStreamIndex = null, tracks = emptyList(), choice = EmbyTrackChoice(), sourceDurationMs = duration,
        )
        val plan = PreparedNextEpisode(
            NextEpisodeTarget(1, stream.item.id, NextEpisodePreloadPreferences(), PlaybackCacheSize.Off,
                segmentRevision = 3, autoSkipIntro = true), stream, emptyList(), opening,
        )
        assertEquals(35_000L, plan.startPositionMs)
        assertEquals(opening, plan.confirmIntro(duration, seekable = true, segmentRevision = 3, autoSkipIntro = true))
        assertNull(plan.confirmIntro(duration + 1, seekable = true, segmentRevision = 3, autoSkipIntro = true))
        assertNull(plan.confirmIntro(duration, seekable = false, segmentRevision = 3, autoSkipIntro = true))
        assertNull(plan.confirmIntro(duration, seekable = true, segmentRevision = 4, autoSkipIntro = true))
        assertNull(plan.confirmIntro(duration, seekable = true, segmentRevision = 3, autoSkipIntro = false))
    }
}
