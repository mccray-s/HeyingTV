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
        PlaybackSegmentRules(episode = local), emptyMap(), PlaybackSegmentSourcePreferences(), isEpisode = true)

    @Test fun boundedRangesStopAtTheExactEndAndNeverAdvanceEvenAtFileEnd() {
        assertNull(marks.actionAt(17_999, true, true, true))
        assertEquals(PlaybackSegmentCue.SkipIntro, marks.actionAt(18_000, true, true, true)?.cue)
        assertNull(marks.actionAt(42_000, true, true, true))
        assertEquals(PlaybackSegmentCue.SkipCredits, marks.actionAt(364_999, true, true, true)?.cue)
        assertNull(marks.actionAt(365_000, true, true, true))
        val bounded = resolved(PlaybackSegmentMarks(credits = PlaybackSegment(340_000, 400_000)))
        assertEquals(PlaybackSegmentCue.SkipCredits, bounded.actionAt(350_000, true, true, true)?.cue)
        assertNull(bounded.terminalCredits())
    }

    @Test fun draftsNeverOfferAnActionAndUnknownDurationNeverExecutes() {
        val draft = resolved(PlaybackSegmentMarks(intro = intro.copy(endMs = null), credits = credits.copy(endMs = null)))
        assertNull(draft.actionAt(340_000, true, true, true))
        val unknown = resolvePlaybackSegments(0, PlaybackSegmentRules(episode = PlaybackSegmentMarks(intro)),
            emptyMap(), PlaybackSegmentSourcePreferences())
        assertNull(unknown.actionAt(20_000, true, true, true))
    }

    @Test fun terminalCreditsAdvanceOnlyWithAutoplayAndAPlayableSuccessor() {
        val terminal = resolved(PlaybackSegmentMarks(credits = PlaybackSegment(340_000, toEnd = true)))
        assertEquals(PlaybackSegment(340_000, 400_000, toEnd = true), terminal.terminalCredits())
        assertEquals(PlaybackSegmentCue.NextEpisode, terminal.actionAt(350_000, true, true, true)?.cue)
        assertEquals(PlaybackSegmentCue.FinishEpisode, terminal.actionAt(350_000, true, false, true)?.cue)
        assertEquals(PlaybackSegmentCue.FinishEpisode, terminal.actionAt(350_000, true, true, false)?.cue)
        assertNull(terminal.actionAt(400_000, true, true, true))
        assertNull(terminal.actionAt(350_000, false, true, true))
    }

    @Test fun multipleCreditsPreserveGapsAndDoNotShortenPreparation() {
        val final = PlaybackSegment(392_000, 400_000, toEnd = true)
        val ranges = PlaybackResolvedSegments(credits = PlaybackResolvedSegment(PlaybackSegmentSource.TheIntroDb,
            PlaybackSegmentCandidate(listOf(credits, final), allowsAutoSkip = true)))
        assertNull(ranges.terminalCredits())
        assertEquals(PlaybackSegmentCue.SkipCredits, ranges.actionAt(350_000, true, true, true)?.cue)
        assertNull(ranges.actionAt(380_000, true, true, true))
        assertEquals(PlaybackSegmentCue.NextEpisode, ranges.actionAt(393_000, true, true, true)?.cue)
        val pass = PlaybackSegmentPass()
        pass.suppress(credits)
        assertFalse(pass.canSkip(credits, true, true))
        assertTrue(pass.canSkip(final, true, true))
    }

    @Test fun suppressionCoversLateOverlappingRevisionsButNotIndependentRanges() {
        val pass = PlaybackSegmentPass()
        val action = requireNotNull(marks.actionAt(20_000, true, true, true))
        assertFalse(pass.shouldSkip(action, false, true))
        assertFalse(pass.shouldSkip(action, true, false))
        assertTrue(pass.shouldSkip(action, true, true))
        pass.suppress(intro)
        assertFalse(pass.shouldSkip(action.copy(range = PlaybackSegment(15_000, 49_000)), true, true))
        assertTrue(pass.shouldSkip(action.copy(range = PlaybackSegment(42_000, 60_000)), true, true))
        assertTrue(PlaybackSegmentPass().shouldSkip(action, true, true))
    }

    @Test fun userReplaySurvivesLateResolutionAndSubsequentForwardSeeking() {
        val pass = PlaybackSegmentPass()
        pass.onUserSeek(100_000, 4_000, emptyList())
        pass.onUserSeek(4_000, 5_000, listOf(intro))
        assertTrue(pass.isSuppressed(PlaybackSegment(15_000, 49_000)))
        assertFalse(pass.canSkip(intro, true, true))
        assertTrue(pass.canSkip(credits, true, true))
        val scrub = PlaybackSegmentPass()
        scrub.onUserSeek(0, 20_000, emptyList())
        assertFalse(scrub.canSkip(intro, true, true))
        val forward = PlaybackSegmentPass()
        forward.onUserSeek(0, 4_000, listOf(intro))
        assertTrue(forward.canSkip(intro, true, true))
    }

    @Test fun modesNeverPromoteUntrustedOrMovieCreditsToAutomatic() {
        val preferences = PlaybackPreferences(introMode = PlaybackSegmentMode.Auto,
            episodeCreditsMode = PlaybackSegmentMode.Auto)
        val action = requireNotNull(marks.actionAt(20_000, true, true, true))
        assertEquals(PlaybackSegmentMode.Auto, action.modeFor(preferences, true))
        assertEquals(PlaybackSegmentMode.Prompt, action.copy(automatic = false).modeFor(preferences, true))
        assertEquals(PlaybackSegmentMode.Off, action.modeFor(preferences.copy(introMode = PlaybackSegmentMode.Off), true))
        val ending = requireNotNull(marks.actionAt(350_000, true, true, true))
        assertEquals(PlaybackSegmentMode.Off, ending.modeFor(preferences, false))
        assertEquals(PlaybackSegmentMode.Prompt, ending.modeFor(preferences.copy(movieCreditsPrompt = true), false))
    }

    @Test fun episodePromptOnlyRetainsTheRangeWithoutResurrectingOffMode() {
        val chosen = resolvePlaybackSegments(400_000, PlaybackSegmentRules(
            episode = PlaybackSegmentMarks(intro), episodeDisabled = setOf(PlaybackSegmentKind.Intro)),
            emptyMap(), PlaybackSegmentSourcePreferences())
        val action = requireNotNull(chosen.actionAt(20_000, true, true, true))
        assertFalse(action.automatic)
        assertEquals(PlaybackSegmentMode.Prompt, action.modeFor(PlaybackPreferences(introMode = PlaybackSegmentMode.Auto), true))
        assertEquals(PlaybackSegmentMode.Off, action.modeFor(PlaybackPreferences(introMode = PlaybackSegmentMode.Off), true))
    }

    @Test fun higherPriorityLoadingAndUnreadLocalRulesKeepFallbackPanelOnly() {
        val candidate = PlaybackSegmentCandidate(listOf(intro), allowsAutoSkip = true)
        val sources = mapOf(
            PlaybackSegmentSource.Emby to PlaybackSegmentData(status = PlaybackSegmentStatus.Loading),
            PlaybackSegmentSource.TheIntroDb to PlaybackSegmentData(intro = candidate))
        fun resolve(loaded: Boolean, providers: Map<PlaybackSegmentSource, PlaybackSegmentData>) =
            resolvePlaybackSegments(400_000, null, providers, PlaybackSegmentSourcePreferences(), localLoaded = loaded)
        assertNull(resolve(true, sources).actionAt(20_000, true, true, true))
        assertNull(resolve(false, sources - PlaybackSegmentSource.Emby).actionAt(20_000, true, true, true))
        val failed = sources + (PlaybackSegmentSource.Emby to PlaybackSegmentData(status = PlaybackSegmentStatus.Unavailable))
        assertTrue(requireNotNull(resolve(true, failed).actionAt(20_000, true, true, true)).automatic)
    }

    @Test fun unverifiedSourcesDoNotOverrideTrustedFallbackAndConflictsStayPanelOnly() {
        val unverified = PlaybackSegmentData(intro = PlaybackSegmentCandidate(listOf(PlaybackSegment(0, 50_000))),
            status = PlaybackSegmentStatus.Unverified)
        val trusted = PlaybackSegmentData(intro = PlaybackSegmentCandidate(listOf(intro), allowsAutoSkip = true))
        val chosen = resolvePlaybackSegments(400_000, null, mapOf(
            PlaybackSegmentSource.Emby to unverified, PlaybackSegmentSource.TheIntroDb to trusted),
            PlaybackSegmentSourcePreferences())
        assertEquals(PlaybackSegmentSource.TheIntroDb, chosen.intro?.source)
        val only = resolvePlaybackSegments(400_000, null, mapOf(PlaybackSegmentSource.Emby to unverified),
            PlaybackSegmentSourcePreferences())
        assertNull(only.actionAt(20_000, true, true, true))
        val overlap = resolved(PlaybackSegmentMarks(intro, PlaybackSegment(30_000, 80_000)))
        assertEquals(PlaybackSegmentStatus.Conflict, overlap.introStatus)
        assertNull(overlap.actionAt(20_000, true, true, true))
    }

    @Test fun onlyTrustedAbsenceBlocksTheNextProvider() {
        val fallback = PlaybackSegmentData(intro = PlaybackSegmentCandidate(listOf(intro), allowsAutoSkip = true))
        fun resolve(absent: PlaybackSegmentCandidate) = resolvePlaybackSegments(400_000, null, mapOf(
            PlaybackSegmentSource.Emby to PlaybackSegmentData(intro = absent),
            PlaybackSegmentSource.TheIntroDb to fallback), PlaybackSegmentSourcePreferences())
        assertNull(resolve(PlaybackSegmentCandidate(noSegment = true, allowsAutoSkip = true))
            .actionAt(20_000, true, true, true))
        assertEquals(intro, resolve(PlaybackSegmentCandidate(noSegment = true, allowsPrompt = false))
            .actionAt(20_000, true, true, true)?.range)
    }

    @Test fun malformedTerminalAndOverlappingProviderIntervalsStayPanelOnly() {
        fun resolve(ranges: List<PlaybackSegment>, episode: Boolean = true) = resolvePlaybackSegments(400_000, null,
            mapOf(PlaybackSegmentSource.Emby to PlaybackSegmentData(
                credits = PlaybackSegmentCandidate(ranges, allowsAutoSkip = true))),
            PlaybackSegmentSourcePreferences(), isEpisode = episode)
        assertNull(resolve(listOf(PlaybackSegment(340_000, 390_000, toEnd = true))).actionAt(350_000, true, true, true))
        assertNull(resolve(listOf(PlaybackSegment(340_000, toEnd = true)), episode = false)
            .actionAt(350_000, false, true, true))
        val overlapping = resolve(listOf(credits, PlaybackSegment(360_000, 390_000)))
        assertNull(overlapping.actionAt(350_000, true, true, true))
        assertFalse(requireNotNull(overlapping.credits).candidate.allowsPrompt)
    }

    @Test fun recoveringTheSuccessorDoesNotRestartTheUndoWindow() {
        val window = PlaybackSegmentReturnWindow()
        assertEquals(0L, window.remainingMs(2_000))
        window.onReady(10_000)
        assertEquals(8_000L, window.remainingMs(10_000))
        window.onReady(15_000)
        assertEquals(3_000L, window.remainingMs(15_000))
        assertEquals(0L, window.remainingMs(18_000))
        window.onReady(20_000)
        assertEquals(0L, window.remainingMs(20_000))
    }
}
