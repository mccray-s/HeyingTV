package com.mccray.heyingtv

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PlaybackSegmentPolicyTest {
    private val marks = PlaybackSegmentMarks(
        intro = PlaybackSegment(18_000, 42_000), credits = PlaybackSegment(340_000, 365_000),
    )

    @Test fun savedRangesStopAtTheExactEndAndLeaveTheFollowingScene() {
        assertNull(marks.cueAt(17_999, true))
        assertEquals(PlaybackSegmentCue.SkipIntro, marks.cueAt(18_000, true))
        assertNull(marks.cueAt(42_000, true))
        assertEquals(PlaybackSegmentCue.SkipCredits, marks.cueAt(364_999, true))
        assertNull(marks.cueAt(365_000, true))
    }

    @Test fun startOnlyCreditsOfferAdvanceButNeverAnInferredSeek() {
        val draft = PlaybackSegmentMarks(intro = PlaybackSegment(18_000), credits = PlaybackSegment(340_000))
        assertNull(draft.cueAt(19_000, true))
        assertNull(draft.cueAt(339_999, true))
        assertEquals(PlaybackSegmentCue.NextEpisode, draft.cueAt(340_000, true))
        assertNull(draft.cueAt(341_000, false))
    }

    @Test fun autoIntroRespectsPauseSettingAndDoesNotRepeatAfterUndo() {
        val pass = PlaybackIntroPass()
        val cue = marks.cueAt(20_000, true)
        assertFalse(pass.shouldSkip(cue, enabled = false, playing = true))
        assertFalse(pass.shouldSkip(cue, enabled = true, playing = false))
        assertFalse(pass.shouldSkip(marks.cueAt(350_000, true), enabled = true, playing = true))
        assertTrue(pass.shouldSkip(cue, enabled = true, playing = true))
        pass.suppress()
        assertFalse(pass.shouldSkip(cue, enabled = true, playing = true))
    }

    @Test fun deliberateSeekIntoOrBeforeIntroPreservesReplay() {
        val cue = marks.cueAt(20_000, false)
        val rewind = PlaybackIntroPass()
        rewind.onUserSeek(100_000, 4_000, marks.intro)
        assertFalse(rewind.shouldSkip(cue, enabled = true, playing = true))
        val scrub = PlaybackIntroPass()
        scrub.onUserSeek(0, 20_000, marks.intro)
        assertFalse(scrub.shouldSkip(cue, enabled = true, playing = true))
        val forward = PlaybackIntroPass()
        forward.onUserSeek(0, 4_000, marks.intro)
        assertTrue(forward.shouldSkip(cue, enabled = true, playing = true))
    }
}
