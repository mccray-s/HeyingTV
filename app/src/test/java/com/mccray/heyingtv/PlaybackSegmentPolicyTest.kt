package com.mccray.heyingtv

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PlaybackSegmentPolicyTest {
    private val intro = PlaybackSegment(18_000, 42_000)
    private val credits = PlaybackSegment(340_000, 365_000)
    private val marks = resolved(PlaybackSegmentMarks(intro, credits))

    private fun resolved(local: PlaybackSegmentMarks) = resolvePlaybackSegments(400_000,
        PlaybackSegmentRules(episode = local), emptyMap(), PlaybackSegmentSourcePreferences())

    @Test fun savedRangesStopAtTheExactEndAndLeaveTheFollowingScene() {
        assertNull(marks.actionAt(17_999, true))
        assertEquals(PlaybackSegmentCue.SkipIntro, marks.actionAt(18_000, true)?.cue)
        assertNull(marks.actionAt(42_000, true))
        assertEquals(PlaybackSegmentCue.SkipCredits, marks.actionAt(364_999, true)?.cue)
        assertNull(marks.actionAt(365_000, true))
    }

    @Test fun startOnlyCreditsOfferAdvanceButNeverAnInferredSeek() {
        val draft = resolved(PlaybackSegmentMarks(intro = intro.copy(endMs = null), credits = credits.copy(endMs = null)))
        assertNull(draft.actionAt(19_000, true))
        assertNull(draft.actionAt(339_999, true))
        val action = requireNotNull(draft.actionAt(340_000, true))
        assertEquals(PlaybackSegmentCue.NextEpisode, action.cue)
        assertFalse(PlaybackSegmentPass().shouldSkip(action, enabled = true, playing = true))
        assertNull(draft.actionAt(341_000, false))
    }

    @Test fun autoIntroRespectsPauseAndDoesNotRepeatAfterUndoButWorksInAReopenedEpisode() {
        val pass = PlaybackSegmentPass()
        val action = requireNotNull(marks.actionAt(20_000, true))
        assertFalse(pass.shouldSkip(action, enabled = false, playing = true))
        assertFalse(pass.shouldSkip(action, enabled = true, playing = false))
        assertTrue(pass.shouldSkip(action, enabled = true, playing = true))
        pass.suppress(action.range)
        assertFalse(pass.shouldSkip(action, enabled = true, playing = true))
        assertTrue(PlaybackSegmentPass().shouldSkip(action, enabled = true, playing = true))
    }

    @Test fun lateOverlappingIntroDoesNotJumpAgainAfterDirectStartup() {
        val pass = PlaybackSegmentPass()
        pass.suppressStartupIntro(PlaybackSegment(0, 141_000))
        val revised = PlaybackSegmentAction(PlaybackSegmentCue.SkipIntro, PlaybackSegmentKind.Intro,
            PlaybackSegment(0, 149_000), automatic = true)
        assertFalse(pass.shouldSkip(revised, enabled = true, playing = true))
        val later = revised.copy(range = PlaybackSegment(200_000, 220_000))
        assertTrue(pass.shouldSkip(later, enabled = true, playing = true))
    }

    @Test fun deliberateSeekIntoOrBeforeIntroPreservesReplayEvenBeforeLookupReturns() {
        val action = requireNotNull(marks.actionAt(20_000, false))
        val rewind = PlaybackSegmentPass()
        rewind.onUserSeek(100_000, 4_000, listOf(intro))
        assertFalse(rewind.shouldSkip(action, enabled = true, playing = true))
        val scrub = PlaybackSegmentPass()
        scrub.onUserSeek(0, 20_000, emptyList())
        assertFalse(scrub.shouldSkip(action, enabled = true, playing = true))
        val forward = PlaybackSegmentPass()
        forward.onUserSeek(0, 4_000, listOf(intro))
        assertTrue(forward.shouldSkip(action, enabled = true, playing = true))
    }

    @Test fun secondCreditsRangeRemainsUsableAfterUndoingTheFirstWithoutSkippingTheGap() {
        val other = PlaybackSegment(392_000, 399_000)
        val chosen = PlaybackResolvedSegment(PlaybackSegmentSource.TheIntroDb,
            PlaybackSegmentCandidate(listOf(credits, other), allowsAutoSkip = true))
        val ranges = PlaybackResolvedSegments(credits = chosen)
        val first = requireNotNull(ranges.actionAt(350_000, true))
        val second = requireNotNull(ranges.actionAt(393_000, true))
        val pass = PlaybackSegmentPass()
        pass.suppress(first.range)
        assertFalse(pass.shouldSkip(first, enabled = true, playing = true))
        assertNull(ranges.actionAt(379_999, true))
        assertTrue(pass.shouldSkip(second, enabled = true, playing = true))
    }

    @Test fun fixedCreditsOnlyRequestNextAndNeverSkipTheEndOfTheLastEpisode() {
        val fixed = resolved(PlaybackSegmentMarks(credits = PlaybackSegment(340_000, 400_000)))
        val action = requireNotNull(fixed.actionAt(350_000, true))
        assertEquals(PlaybackSegmentCue.NextEpisode, action.cue)
        assertTrue(action.automatic)
        assertNull(fixed.actionAt(350_000, false))
    }

    private fun startup(
        positionMs: Long = 0,
        durationMs: Long = 0,
        local: PlaybackSegmentRules? = null,
        emby: PlaybackSegmentData = PlaybackSegmentData(
            intro = PlaybackSegmentCandidate(listOf(PlaybackSegment(0, 42_000)), allowsAutoSkip = true)),
        preferences: PlaybackSegmentSourcePreferences = PlaybackSegmentSourcePreferences(),
        others: Map<PlaybackSegmentSource, PlaybackSegmentData> = emptyMap(),
    ): PlaybackSegment? = resolveStartupIntro(positionMs, durationMs, local,
        others + (PlaybackSegmentSource.Emby to emby), preferences)

    @Test fun trustedEmbyIntroCanStartAtItsEndWithoutAnyStreamDuration() {
        assertEquals(PlaybackSegment(0, 42_000), startup())
        assertEquals(PlaybackSegment(0, 42_000), startup(positionMs = 20_000))
        assertNull(startup(positionMs = 42_000))
        assertNull(startup(positionMs = 100_000))
        assertNull(startup(positionMs = -1))
    }

    @Test fun startupPreservesColdOpenAndOnlySkipsWhenRequestedPositionIsInsideTheMarker() {
        val emby = PlaybackSegmentData(intro = PlaybackSegmentCandidate(listOf(intro), allowsAutoSkip = true))
        assertNull(startup(emby = emby))
        assertNull(startup(positionMs = 17_999, emby = emby))
        assertEquals(intro, startup(positionMs = 18_000, emby = emby))
        assertEquals(intro, startup(positionMs = 41_999, emby = emby))
        assertNull(startup(positionMs = 42_000, emby = emby))
    }

    @Test fun startupHonorsDeclaredEndWithoutRequiringOne() {
        assertNull(startup(durationMs = 42_000))
        assertNull(startup(durationMs = 41_000))
        assertEquals(PlaybackSegment(0, 42_000), startup(durationMs = 42_001))
        assertNull(startup(positionMs = 42_001, durationMs = 42_001))
    }

    @Test fun startupUsesEpisodeOverrideAndExplicitDisableBeforeProviderTiming() {
        val episodeIntro = PlaybackSegment(0, 25_000)
        val local = PlaybackSegmentRules(episode = PlaybackSegmentMarks(intro = episodeIntro))
        assertEquals(episodeIntro, startup(local = local))
        // Being outside the higher-priority marker must not fall through to a lower-priority range.
        assertNull(startup(positionMs = 30_000, local = local))
        assertNull(startup(local = local.copy(episodeDisabled = setOf(PlaybackSegmentKind.Intro))))
        val embyFirst = PlaybackSegmentSourcePreferences(intro = PlaybackSegmentSourceOrder(
            order = listOf(PlaybackSegmentSource.Emby, PlaybackSegmentSource.Episode)))
        assertEquals(PlaybackSegment(0, 42_000), startup(local = local, preferences = embyFirst))
        assertNull(startup(preferences = PlaybackSegmentSourcePreferences(intro =
            PlaybackSegmentSourceOrder(disabled = setOf(PlaybackSegmentSource.Emby)))))
    }

    @Test fun startupRejectsUntrustedIncompleteInvalidAndConflictingMarkers() {
        fun data(candidate: PlaybackSegmentCandidate) = PlaybackSegmentData(intro = candidate)
        assertNull(startup(emby = data(PlaybackSegmentCandidate(listOf(PlaybackSegment(0, 42_000))))))
        assertNull(startup(emby = data(PlaybackSegmentCandidate(listOf(PlaybackSegment(0)), allowsAutoSkip = true))))
        assertNull(startup(emby = data(PlaybackSegmentCandidate(listOf(PlaybackSegment(-1, 42_000)), allowsAutoSkip = true))))
        assertNull(startup(emby = data(PlaybackSegmentCandidate(listOf(PlaybackSegment(0, 0)), allowsAutoSkip = true))))
        assertNull(startup(emby = data(PlaybackSegmentCandidate(
            listOf(PlaybackSegment(0, 30_000), PlaybackSegment(20_000, 42_000)), allowsAutoSkip = true))))
        assertNull(startup(emby = PlaybackSegmentData(
            intro = PlaybackSegmentCandidate(listOf(PlaybackSegment(0, 42_000)), allowsAutoSkip = true),
            credits = PlaybackSegmentCandidate(listOf(PlaybackSegment(30_000))))))
    }

    @Test fun startupRetainsLocalScopePrecedenceAndCreditsConflictSafety() {
        val seriesIntro = PlaybackSegment(0, 25_000)
        val local = PlaybackSegmentRules(
            season = PlaybackSegmentMarks(intro = PlaybackSegment(0)),
            series = PlaybackSegmentMarks(intro = seriesIntro))
        val localFirst = PlaybackSegmentSourcePreferences(intro = PlaybackSegmentSourceOrder(
            order = listOf(PlaybackSegmentSource.Local, PlaybackSegmentSource.Emby)))
        assertEquals(seriesIntro, startup(local = local, preferences = localFirst))
        assertNull(startup(local = local.copy(season = PlaybackSegmentMarks(credits = PlaybackSegment(20_000))),
            preferences = localFirst))
    }

    @Test fun confirmedSeasonMarkerSetsStartupWithoutOptionalLookupsOrEmbyRuntime() {
        val marker = PlaybackSegment(0, 141_000)
        val season = PlaybackSegmentRules(season = PlaybackSegmentMarks(intro = marker))
        val defaults = PlaybackSegmentSourcePreferences()
        val ranges = requireNotNull(savedStartupIntros(season, defaults))
        assertEquals(marker, ranges.startupRange(0))
        assertEquals(marker, ranges.startupRange(60_000))
        assertNull(ranges.startupRange(141_000))
        assertEquals(emptyList<PlaybackSegment>(), savedStartupIntros(
            season.copy(episodeDisabled = setOf(PlaybackSegmentKind.Intro)), defaults))
        assertNull(savedStartupIntros(season, defaults.copy(intro = defaults.intro.toggle(PlaybackSegmentSource.Local))))
    }

    @Test fun localMarkerDisplayedAtZeroStartsDirectlyButOneSecondOfPrologueRemains() {
        val marker = PlaybackSegment(936, 141_545)
        val season = PlaybackSegmentRules(season = PlaybackSegmentMarks(intro = marker))
        val ranges = requireNotNull(savedStartupIntros(season, PlaybackSegmentSourcePreferences()))
        assertEquals(marker, ranges.startupRange(0, allowLocalOpening = true))
        assertEquals(marker, ranges.startupRange(400, allowLocalOpening = true))
        assertNull(ranges.startupRange(0)) // Provider timestamps still use the exact interval.
        assertNull(listOf(marker.copy(startMs = 1_000)).startupRange(0, allowLocalOpening = true))
        assertNull(ranges.startupRange(141_545, allowLocalOpening = true))
    }

    @Test fun startupDoesNotOutrunAHigherPriorityPendingProvider() {
        val preferences = PlaybackSegmentSourcePreferences(intro = PlaybackSegmentSourceOrder(
            order = listOf(PlaybackSegmentSource.TheIntroDb, PlaybackSegmentSource.Emby)))
        assertNull(startup(preferences = preferences, others = mapOf(
            PlaybackSegmentSource.TheIntroDb to PlaybackSegmentData(status = PlaybackSegmentStatus.Loading))))
    }
}
