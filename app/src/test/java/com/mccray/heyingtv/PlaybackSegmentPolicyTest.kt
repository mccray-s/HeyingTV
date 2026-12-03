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
}
