package com.mccray.heyingtv

import okhttp3.HttpUrl.Companion.toHttpUrl
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PlaybackSegmentScopesTest {
    private val intro = PlaybackSegmentKind.Intro
    private val credits = PlaybackSegmentKind.Credits
    private val season = PlaybackSegmentScope.Season
    private val series = PlaybackSegmentScope.Series
    private val duration = 1_200_000L
    private val order = PlaybackSegmentSourcePreferences()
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
        assertEquals(show, first.copy(seasonNumber = null).templateKey(series, intro))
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
        fun effective(local: PlaybackSegmentRules) = resolvePlaybackSegments(duration, local, emptyMap(), order)
        assertEquals(custom, effective(rules).intro?.candidate?.segments?.singleOrNull())
        assertEquals(seriesCredits, effective(rules).credits?.candidate?.segments?.singleOrNull())
        assertEquals(seasonIntro, effective(rules.copy(episode = PlaybackSegmentMarks())).intro?.candidate?.segments?.singleOrNull())
        assertEquals(seriesIntro, effective(rules.copy(episode = PlaybackSegmentMarks(), season = PlaybackSegmentMarks()))
            .intro?.candidate?.segments?.singleOrNull())
        val draft = PlaybackSegment(25_000)
        assertEquals(seasonIntro, effective(rules.copy(episode = PlaybackSegmentMarks(draft))).intro?.candidate?.segments?.singleOrNull())
        val overlap = PlaybackSegment(51_000, 56_000)
        val invalidMix = effective(rules.copy(series = PlaybackSegmentMarks(credits = overlap)))
        assertEquals(PlaybackSegmentStatus.Conflict, invalidMix.introStatus)
        assertFalse(requireNotNull(invalidMix.intro).candidate.allowsAutoSkip)
        assertFalse(requireNotNull(invalidMix.credits).candidate.allowsAutoSkip)
    }

    @Test fun explicitlySharedTimesWorkAtDifferentLengthsWithoutJumpingPastTheFollowingScene() {
        val ending = PlaybackSegment(1_130_000, 1_185_000)
        val template = PlaybackSegmentTemplate(ending, duration)
        val restored = requireNotNull(PlaybackSegmentRecord.decodeTemplate(
            PlaybackSegmentRecord.encodeTemplate(template, credits), credits,
        ))
        val projected = requireNotNull(restored.forPlayback(credits, 1_240_000))
        assertEquals(PlaybackSegment(1_170_000, 1_225_000), projected)
        val resolved = resolvePlaybackSegments(1_240_000, PlaybackSegmentRules(episode = PlaybackSegmentMarks(credits = projected)),
            emptyMap(), order)
        assertNull(resolved.actionAt(1_225_000, true))
        assertEquals(PlaybackSegment(1_930_000, 1_985_000), restored.forPlayback(credits, 2_000_000))
        assertNull(restored.forPlayback(credits, 60_000))
        val opening = PlaybackSegment(15_000, 47_000)
        assertEquals(opening, PlaybackSegmentTemplate(opening, duration).forPlayback(intro, 1_240_000))
        assertNull(PlaybackSegmentTemplate(opening, duration).forPlayback(intro, 0))
        val incomplete = PlaybackSegmentTemplate(PlaybackSegment(1_140_000), duration)
        assertNull(PlaybackSegmentRecord.decodeTemplate(PlaybackSegmentRecord.encodeTemplate(incomplete, credits), credits))
    }

    @Test fun preloadOnlyUsesAnAutomaticIntroThatStartsAtZeroAndLeavesTheEpisodePlayable() {
        val opening = PlaybackSegment(0, 35_000)
        fun start(mark: PlaybackSegment?) = resolveStartupIntro(0, duration,
            PlaybackSegmentRules(episode = PlaybackSegmentMarks(intro = mark)), emptyMap(), order)
        assertEquals(opening, start(opening))
        assertNull(start(opening.copy(startMs = 14_000)))
        assertNull(start(opening.copy(endMs = null)))
        assertNull(start(opening.copy(endMs = duration)))
    }

    @Test fun onlyACompleteTrustedLocalEndingCanShortenNextEpisodePreparation() {
        val finalCredits = PlaybackSegment(duration - 180_000, duration)
        val promptOnly = PlaybackSegment(finalCredits.startMs)
        val embyPrompt = PlaybackSegmentData(credits = PlaybackSegmentCandidate(listOf(promptOnly)))
        val remote = mapOf(PlaybackSegmentSource.Emby to embyPrompt)
        fun resolve(mark: PlaybackSegment?) = resolvePlaybackSegments(duration,
            PlaybackSegmentRules(episode = PlaybackSegmentMarks(credits = mark)), remote, order)
        assertEquals(finalCredits, resolve(finalCredits).automaticCreditsAdvance())
        assertNull(resolve(finalCredits.copy(endMs = duration - 10_000)).automaticCreditsAdvance())
        assertNull(resolve(promptOnly).automaticCreditsAdvance())
        assertNull(resolve(null).automaticCreditsAdvance())
    }

    @Test fun oldCreditsEndingAtTheFileEndDoesNotEraseAValidIntroWhenTimelineRoundingChanges() {
        val saved = PlaybackSegmentMarks(PlaybackSegment(0, 35_000), PlaybackSegment(duration - 120_000, duration))
        val read = PlaybackSegmentRecord.decodeEpisode(PlaybackSegmentRecord.encode(saved), duration, duration - 31)
        assertEquals(saved.intro, read.intro)
        assertEquals(duration - 31, read.credits?.endMs)
    }

    @Test fun ranksTwoKindsIndependentlyAndNeverPromotesAnUnverifiedCutToAutomatic() {
        val introFromDb = PlaybackSegment(43_000, 128_000)
        val embyTiming = PlaybackSegment(25_000, 80_000)
        val myCredits = PlaybackSegment(1_100_000, 1_180_000)
        val remote = mapOf(
            PlaybackSegmentSource.TheIntroDb to PlaybackSegmentData(intro = PlaybackSegmentCandidate(listOf(introFromDb), true)),
            PlaybackSegmentSource.Emby to PlaybackSegmentData(intro = PlaybackSegmentCandidate(listOf(embyTiming), true)),
        )
        val local = PlaybackSegmentRules(episode = PlaybackSegmentMarks(credits = myCredits))
        val different = order.copy(intro = order.intro.move(PlaybackSegmentSource.TheIntroDb, -1))
        val result = resolvePlaybackSegments(duration, local, remote, different)
        assertEquals(PlaybackSegmentSource.TheIntroDb, result.intro?.source)
        assertEquals(introFromDb, result.intro?.candidate?.segments?.singleOrNull())
        assertEquals(myCredits, result.credits?.candidate?.segments?.singleOrNull())
        val ambiguous = remote.getValue(PlaybackSegmentSource.TheIntroDb).copy(
            intro = PlaybackSegmentCandidate(listOf(introFromDb)), status = PlaybackSegmentStatus.Unverified,
        )
        val fallback = resolvePlaybackSegments(duration, local, remote + (PlaybackSegmentSource.TheIntroDb to ambiguous), different)
        assertEquals(PlaybackSegmentSource.Emby, fallback.intro?.source)
        val noFallback = resolvePlaybackSegments(duration, local, mapOf(PlaybackSegmentSource.TheIntroDb to ambiguous), different)
        assertFalse(requireNotNull(noFallback.intro).candidate.allowsAutoSkip)
        val disabled = resolvePlaybackSegments(duration, local.copy(episodeDisabled = setOf(intro)), remote, different)
        assertTrue(requireNotNull(disabled.intro).candidate.noSegment)
    }

    @Test fun aPendingPreferredSourceDoesNotLetFallbackSkipOverItsColdOpen() {
        val candidate = PlaybackSegment(0, 120_000)
        val local = PlaybackSegmentRules(season = PlaybackSegmentMarks(intro = candidate))
        val pending = mapOf(PlaybackSegmentSource.Emby to PlaybackSegmentData(status = PlaybackSegmentStatus.Loading))
        assertNull(resolveStartupIntro(0, duration, local, pending, order))
        val absent = mapOf(PlaybackSegmentSource.Emby to PlaybackSegmentData())
        assertEquals(candidate, resolveStartupIntro(0, duration, local, absent, order))
    }

    @Test fun introCanSupplyTheInitialPositionWithoutRuntimeMetadata() {
        val opening = PlaybackSegment(0, 35_000)
        val stream = EmbyStream(
            EmbyItem("s1e2", "第二集", 0, EmbyKind.EPISODE), EmbyMethod.DirectPlay,
            "https://example.invalid/video.mp4".toHttpUrl(), hls = false, sourceVideo = null,
            startPositionMs = 0, sourceId = "cut-b", playSessionId = "session", liveStreamId = null,
            audioStreamIndex = null, tracks = emptyList(), choice = EmbyTrackChoice(),
        )
        val intro = PlaybackStartupIntro(opening, stream.sourceDurationMs, 3, order)
        val plan = PreparedNextEpisode(
            NextEpisodeTarget(1, stream.item.id, NextEpisodePreloadPreferences(), PlaybackCacheSize.Off,
                segmentRevision = 3, autoSkipIntro = true), stream, emptyList(), intro,
        )
        assertEquals(35_000L, plan.startPositionMs)
        assertEquals(5_000L, plan.targetDurationMs)
        val normal = plan.copy(target = plan.target.copy(autoSkipIntro = false), startupIntro = null)
        assertEquals(0L, normal.startPositionMs)
        assertEquals(12_000L, normal.targetDurationMs)
        assertEquals(opening, intro.confirm(0, true, 35_000, 3, true, order))
        assertEquals(opening, intro.confirm(duration, true, 35_000, 3, true, order))
        assertNull(intro.confirm(35_000, true, 35_000, 3, true, order))
        assertNull(intro.confirm(duration, false, 35_000, 3, true, order))
        assertNull(intro.confirm(duration, true, 0, 3, true, order))
        assertNull(intro.confirm(duration, true, 35_000, 4, true, order))
        assertNull(intro.confirm(duration, true, 35_000, 3, false, order))
        assertNull(intro.confirm(duration, true, 35_000, 3, true, order.copy(intro = order.intro.toggle(PlaybackSegmentSource.Emby))))
        val durationChecked = PlaybackStartupIntro(opening, duration, 3, order)
        assertNull(durationChecked.confirm(duration + 1, true, 35_000, 3, true, order))
    }
}
