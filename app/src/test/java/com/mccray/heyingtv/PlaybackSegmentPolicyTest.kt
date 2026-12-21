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

    @Test fun countdownCountsOnlyRealPlayingTimeAndStopsAtZero() {
        val timer = PlaybackSegmentCountdown()
        assertEquals(0L, timer.tick(intro, 0, true, 0))
        assertEquals(5_000L, timer.tick(intro, 5, true, 1_000))
        timer.pause(1_500)
        assertEquals(4_500L, timer.tick(intro, 5, false, 20_000))
        assertEquals(4_500L, timer.tick(intro, 5, true, 21_000))
        assertEquals(2_500L, timer.tick(intro, 5, false, 23_000))
        assertEquals(2_500L, timer.tick(intro, 5, true, 41_000))
        assertEquals(1L, timer.tick(intro, 5, true, 43_499))
        assertEquals(0L, timer.tick(intro, 5, true, 43_500))
        assertEquals(0L, timer.tick(intro, 5, true, 43_800))
    }

    @Test fun countdownRestartsOnlyForANewRangeOrDelayAndClearsOutsideIt() {
        val timer = PlaybackSegmentCountdown()
        assertEquals(3_000L, timer.tick(intro, 3, true, 0))
        assertEquals(2_000L, timer.tick(intro.copy(), 3, true, 1_000))
        assertEquals(5_000L, timer.tick(intro, 5, true, 1_500))
        assertEquals(5_000L, timer.tick(credits, 5, true, 1_600))
        assertEquals(0L, timer.tick(null, 0, true, 1_700))
        assertEquals(5_000L, timer.tick(credits, 5, true, 1_800))
    }

    @Test fun delayChoiceAndPreloadedStartDependOnSegmentKind() {
        val auto = PlaybackPreferences(introMode = PlaybackSegmentMode.Auto)
        assertEquals(PlaybackSegmentMode.Auto, auto.preloadIntroMode)
        val prefs = auto.copy(introDelaySeconds = 2, episodeCreditsDelaySeconds = 5, movieCreditsDelaySeconds = 9)
        assertEquals(2, prefs.segmentDelaySeconds(PlaybackSegmentKind.Intro, false))
        assertEquals(2, prefs.segmentDelaySeconds(PlaybackSegmentKind.Intro, true))
        assertEquals(5, prefs.segmentDelaySeconds(PlaybackSegmentKind.Credits, true))
        assertEquals(9, prefs.segmentDelaySeconds(PlaybackSegmentKind.Credits, false))
        assertEquals(PlaybackSegmentMode.Prompt, prefs.preloadIntroMode)
        assertEquals(PlaybackSegmentMode.Off, prefs.copy(introMode = PlaybackSegmentMode.Off).preloadIntroMode)
        assertEquals(PlaybackSegmentMode.Auto, prefs.copy(introDelaySeconds = 0).preloadIntroMode)
    }

    @Test fun delayedCreditsKeepPlayingDataAndNeverReadPastABoundedSegment() {
        val timer = PlaybackSegmentCountdown()
        assertEquals(credits, timer.forReadAhead(credits, 0, 300_000, 2f))
        assertEquals(350_000L, timer.forReadAhead(credits, 5, 300_000, 2f)?.startMs)
        assertNull(timer.forReadAhead(credits, 30, 300_000, 1f))
        timer.tick(credits, 5, true, 0)
        timer.tick(credits, 5, true, 2_000)
        assertEquals(349_000L, timer.forReadAhead(credits, 5, 343_000, 2f)?.startMs)
        assertNull(timer.forReadAhead(credits, 5, 362_000, 1f))
    }

    @Test fun shortOrLateSegmentsNeverOfferAnImpossibleCountdown() {
        assertNull(intro.delayedSkipPosition(37_000, 5_000, 1f))
        assertNull(intro.delayedSkipPosition(34_000, 5_000, 2f))
        assertEquals(41_999L, intro.delayedSkipPosition(36_999, 5_000, 1f))
        assertEquals(39_500L, intro.delayedSkipPosition(37_000, 5_000, 0.5f))
        val terminal = PlaybackSegment(340_000, 400_000, toEnd = true)
        assertNull(terminal.delayedSkipPosition(398_000, 3_000, 1f))
    }

    @Test fun resettingCountdownForASeekDoesNotReuseElapsedTime() {
        val timer = PlaybackSegmentCountdown()
        timer.tick(credits, 5, true, 1_000)
        assertEquals(1_000L, timer.tick(credits, 5, true, 5_000))
        assertEquals(351_000L, timer.forReadAhead(credits, 7, 344_000, 1f)?.startMs)
        timer.reset()
        assertEquals(5_000L, timer.tick(credits, 5, true, 6_000))
    }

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
        val final = PlaybackSegment(392_000, 400_000)
        val ranges = resolvePlaybackSegments(400_000, null, mapOf(
            PlaybackSegmentSource.TheIntroDb to PlaybackSegmentData(
                credits = PlaybackSegmentCandidate(listOf(credits, final)))),
            PlaybackSegmentSourcePreferences())
        assertNull(ranges.terminalCredits())
        assertEquals(PlaybackSegmentCue.SkipCredits, ranges.actionAt(350_000, true, true, true)?.cue)
        assertNull(ranges.actionAt(380_000, true, true, true))
        assertEquals(PlaybackSegmentCue.SkipCredits, ranges.actionAt(393_000, true, true, true)?.cue)
        assertTrue(requireNotNull(ranges.actionAt(393_000, true, true, true)).automatic)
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

    @Test fun movieAndEpisodeCreditsRespectIndependentModes() {
        val preferences = PlaybackPreferences(introMode = PlaybackSegmentMode.Auto,
            episodeCreditsMode = PlaybackSegmentMode.Auto)
        val action = requireNotNull(marks.actionAt(20_000, true, true, true))
        assertEquals(PlaybackSegmentMode.Auto, action.modeFor(preferences, true))
        assertEquals(PlaybackSegmentMode.Prompt, action.copy(automatic = false).modeFor(preferences, true))
        assertEquals(PlaybackSegmentMode.Off, action.modeFor(preferences.copy(introMode = PlaybackSegmentMode.Off), true))
        val ending = requireNotNull(marks.actionAt(350_000, true, true, true))
        assertEquals(PlaybackSegmentMode.Prompt, ending.modeFor(preferences, false))
        assertEquals(PlaybackSegmentMode.Off, ending.modeFor(preferences.copy(movieCreditsMode = PlaybackSegmentMode.Off), false))
        assertEquals(PlaybackSegmentMode.Auto, ending.modeFor(preferences.copy(movieCreditsMode = PlaybackSegmentMode.Auto), false))
        assertEquals(PlaybackSegmentMode.Prompt, ending.copy(automatic = false)
            .modeFor(preferences.copy(movieCreditsMode = PlaybackSegmentMode.Auto), false))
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
        assertTrue(requireNotNull(chosen.actionAt(20_000, true, true, true)).automatic)
        val only = resolvePlaybackSegments(400_000, null, mapOf(PlaybackSegmentSource.Emby to unverified),
            PlaybackSegmentSourcePreferences())
        assertNull(only.actionAt(20_000, true, true, true))
        val overlap = resolved(PlaybackSegmentMarks(intro, PlaybackSegment(30_000, 80_000)))
        assertEquals(PlaybackSegmentStatus.Conflict, overlap.introStatus)
        assertNull(overlap.actionAt(20_000, true, true, true))
    }

    @Test fun trustedAbsenceConflictingWithAnotherTrustedProviderRemainsAmbiguous() {
        val fallback = PlaybackSegmentData(intro = PlaybackSegmentCandidate(listOf(intro)))
        fun resolve(absent: PlaybackSegmentCandidate, local: PlaybackSegmentRules? = null) =
            resolvePlaybackSegments(400_000, local, mapOf(
                PlaybackSegmentSource.Emby to PlaybackSegmentData(intro = absent),
                PlaybackSegmentSource.TheIntroDb to fallback), PlaybackSegmentSourcePreferences())
        val absent = PlaybackSegmentCandidate(noSegment = true)
        assertNull(resolve(absent).actionAt(20_000, true, true, true))
        assertEquals(PlaybackSegmentStatus.Conflict, resolve(absent).introStatus)
        assertEquals(intro, resolve(absent.copy(allowsPrompt = false)).actionAt(20_000, true, true, true)?.range)
        assertTrue(requireNotNull(resolve(absent, PlaybackSegmentRules(episode = PlaybackSegmentMarks(intro)))
            .actionAt(20_000, true, true, true)).automatic)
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

    @Test fun exactColdOpenWinsConflictingExternalAndSharedTemplate() {
        val exact = PlaybackSegment(18_000, 42_000)
        val template = PlaybackSegment(0, 90_000)
        val external = mapOf(PlaybackSegmentSource.Emby to PlaybackSegmentData(
            intro = PlaybackSegmentCandidate(listOf(PlaybackSegment(0, 60_000))),
            credits = PlaybackSegmentCandidate(listOf(PlaybackSegment(30_000, 80_000)))))
        val rules = PlaybackSegmentRules(episode = PlaybackSegmentMarks(exact),
            season = PlaybackSegmentMarks(template))
        val chosen = resolvePlaybackSegments(400_000, rules, external, PlaybackSegmentSourcePreferences())
        assertNull(chosen.actionAt(0, true, true, true))
        assertEquals(exact, chosen.actionAt(20_000, true, true, true)?.range)
        assertTrue(requireNotNull(chosen.intro).candidate.allowsAutoSkip)
        assertFalse(requireNotNull(chosen.credits).candidate.allowsPrompt)
        val shared = resolvePlaybackSegments(400_000, rules.copy(episode = PlaybackSegmentMarks()),
            emptyMap(), PlaybackSegmentSourcePreferences())
        val sharedAction = requireNotNull(shared.actionAt(20_000, true, true, true))
        assertEquals(template, sharedAction.range)
        assertTrue(sharedAction.automatic)
    }

    @Test fun externalOverlapsConflictAndBoundedLocalMovieCreditsCanAutoSkipToFileEnd() {
        val external = resolvePlaybackSegments(400_000, null, mapOf(
            PlaybackSegmentSource.Emby to PlaybackSegmentData(
                intro = PlaybackSegmentCandidate(listOf(intro)),
                credits = PlaybackSegmentCandidate(listOf(PlaybackSegment(30_000, 80_000))))),
            PlaybackSegmentSourcePreferences())
        assertEquals(PlaybackSegmentStatus.Conflict, external.introStatus)
        assertNull(external.actionAt(20_000, true, true, true))
        val movie = resolvePlaybackSegments(400_000,
            PlaybackSegmentRules(episode = PlaybackSegmentMarks(credits = PlaybackSegment(340_000, 400_000))),
            emptyMap(), PlaybackSegmentSourcePreferences(), isEpisode = false)
        val action = requireNotNull(movie.actionAt(350_000, false, true, true))
        assertEquals(PlaybackSegmentCue.SkipCredits, action.cue)
        assertEquals(PlaybackSegmentMode.Auto, action.modeFor(
            PlaybackPreferences(movieCreditsMode = PlaybackSegmentMode.Auto), false))
        assertNull(movie.terminalCredits())
    }

    @Test fun matchingTrustedProvidersCanAutoSkipButMaterialDisagreementDoesNotChooseAWinner() {
        fun resolve(other: PlaybackSegment, local: PlaybackSegmentRules? = null) =
            resolvePlaybackSegments(400_000, local, mapOf(
                PlaybackSegmentSource.Emby to PlaybackSegmentData(intro = PlaybackSegmentCandidate(listOf(intro))),
                PlaybackSegmentSource.TheIntroDb to PlaybackSegmentData(intro = PlaybackSegmentCandidate(listOf(other)))),
                PlaybackSegmentSourcePreferences())
        val matching = requireNotNull(resolve(intro.copy(startMs = intro.startMs + 1_000))
            .actionAt(20_000, true, true, true))
        assertEquals(PlaybackSegmentMode.Auto, matching.modeFor(
            PlaybackPreferences(introMode = PlaybackSegmentMode.Auto), true))
        assertEquals(PlaybackSegmentMode.Prompt, matching.modeFor(PlaybackPreferences(), true))
        val conflicting = resolve(intro.copy(endMs = intro.endMs!! + 1_001))
        assertNull(conflicting.actionAt(20_000, true, true, true))
        assertEquals(PlaybackSegmentStatus.Conflict, conflicting.introStatus)
        val exact = resolve(PlaybackSegment(0, 90_000),
            PlaybackSegmentRules(episode = PlaybackSegmentMarks(intro)))
        assertEquals(intro, exact.actionAt(20_000, true, true, true)?.range)
        assertTrue(requireNotNull(exact.actionAt(20_000, true, true, true)).automatic)
    }

    @Test fun automaticCreditsRespectExceptionsAndNeverInferAnEnd() {
        val settings = PlaybackPreferences(episodeCreditsMode = PlaybackSegmentMode.Auto,
            movieCreditsMode = PlaybackSegmentMode.Auto)
        val shared = PlaybackSegmentRules(series = PlaybackSegmentMarks(credits = credits))
        fun resolve(rules: PlaybackSegmentRules) = resolvePlaybackSegments(400_000, rules, emptyMap(),
            PlaybackSegmentSourcePreferences()).actionAt(345_000, true, true, true)
        assertEquals(PlaybackSegmentMode.Auto, resolve(shared)?.modeFor(settings, true))
        val disabled = shared.copy(episodeDisabled = setOf(PlaybackSegmentKind.Credits))
        assertEquals(PlaybackSegmentMode.Prompt, resolve(disabled)?.modeFor(settings, true))
        fun external(range: PlaybackSegment) = resolvePlaybackSegments(400_000, null, mapOf(
            PlaybackSegmentSource.TheIntroDb to PlaybackSegmentData(credits = PlaybackSegmentCandidate(listOf(range)))),
            PlaybackSegmentSourcePreferences(), isEpisode = false).actionAt(345_000, false, false, false)
        assertEquals(PlaybackSegmentMode.Auto, external(credits)?.modeFor(settings, false))
        assertNull(external(credits.copy(endMs = null)))
    }
}
