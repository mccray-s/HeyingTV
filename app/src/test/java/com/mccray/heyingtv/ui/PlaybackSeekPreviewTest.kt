package com.mccray.heyingtv.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PlaybackSeekPreviewTest {
    @Test fun onlyFirstTouchStartupReleaseMayRecoverAMissingDown() {
        val preview = PlaybackSeekPreview(touchStartMs = 1_000)
        assertTrue(preview.recoverFirstPress(1_150))
        preview.keyDown(true, 0, 1_150, 0, 90_000, 15)
        assertEquals(15_000L, preview.keyUp(true, 1_150))
        assertFalse(preview.recoverFirstPress(1_250))
        assertFalse(PlaybackSeekPreview().recoverFirstPress(1_150))
        assertFalse(PlaybackSeekPreview(1_000).recoverFirstPress(999))
        assertFalse(PlaybackSeekPreview(1_000).recoverFirstPress(4_001))
        val canceled = PlaybackSeekPreview(1_000)
        canceled.cancel()
        assertFalse(canceled.recoverFirstPress(1_150))
    }

    @Test fun earlyPressCanFinishAfterTimelineArrives() {
        val preview = PlaybackSeekPreview()
        preview.keyDown(true, 0, 1, 20_000, Long.MAX_VALUE, 15)
        preview.keyDown(true, 1, 1, 21_000, 90_000, 15)
        assertEquals(50_000L, preview.keyUp(true, 1))
        assertNull(preview.keyUp(true, 1))
    }

    @Test fun earlyShortPressAccumulatesUntilOneCommitOrCancellation() {
        val preview = PlaybackSeekPreview()
        fun press(forward: Boolean, id: Long) {
            preview.keyDown(forward, 0, id, 10_000, 100_000, 15)
            preview.queue(requireNotNull(preview.keyUp(forward, id)))
        }
        press(true, 1)
        press(true, 2)
        assertEquals(40_000L, preview.queuedMs)
        press(false, 3)
        assertEquals(25_000L, preview.takeQueued())
        assertNull(preview.takeQueued())
        press(false, 4)
        assertEquals(0L, preview.queuedMs)
        assertTrue(preview.cancel())
        assertNull(preview.takeQueued())
    }

    @Test fun shortPressCommitsOneStepOnlyOnMatchingRelease() {
        val preview = PlaybackSeekPreview()
        preview.keyDown(true, 0, 1, 25_000, 100_000, 15)
        assertEquals(40_000L, preview.positionMs)
        assertNull(preview.keyUp(false, 1))
        assertEquals(40_000L, preview.keyUp(true, 1))
        assertNull(preview.positionMs)
        assertNull(preview.keyUp(true, 1))
    }

    @Test fun repeatsPreviewAgainstPressBaselineAndCommitExactlyOnce() {
        val preview = PlaybackSeekPreview()
        val commits = mutableListOf<Long>()
        preview.keyDown(true, 0, 1, 20_000, 100_000, 15)
        preview.keyDown(true, 1, 1, 21_000, 100_000, 15)
        preview.keyDown(true, 2, 1, 22_000, 100_000, 15)
        assertEquals(65_000L, preview.positionMs)
        assertTrue(commits.isEmpty())
        preview.keyUp(true, 1)?.let(commits::add)
        preview.keyUp(true, 1)?.let(commits::add)
        assertEquals(listOf(65_000L), commits)
    }

    @Test fun cancellationRejectsReleaseAndOrphanRepeatsButAllowsNewPress() {
        val preview = PlaybackSeekPreview()
        preview.keyDown(true, 0, 1, 20_000, 100_000, 15)
        assertTrue(preview.cancel())
        assertFalse(preview.cancel())
        preview.keyDown(true, 1, 1, 20_000, 100_000, 60)
        assertNull(preview.positionMs)
        assertNull(preview.keyUp(true, 1))
        preview.keyDown(false, 0, 2, 20_000, 100_000, 15)
        assertNull(preview.keyUp(false, 1))
        assertEquals(5_000L, preview.keyUp(false, 2))
    }

    @Test fun canceledAndroidReleaseDoesNotCommit() {
        val preview = PlaybackSeekPreview()
        preview.keyDown(true, 0, 1, 20_000, 100_000, 15)
        assertNull(preview.keyUp(true, 1, canceled = true))
        preview.keyDown(true, 1, 1, 20_000, 100_000, 60)
        assertNull(preview.positionMs)
    }

    @Test fun endpointsClampWithoutOverflowOrRebasing() {
        val preview = PlaybackSeekPreview()
        preview.keyDown(true, 0, 1, Long.MAX_VALUE - 5, Long.MAX_VALUE, 60)
        preview.keyDown(true, 1, 1, 0, Long.MAX_VALUE, 60)
        assertEquals(Long.MAX_VALUE, preview.keyUp(true, 1))
        preview.keyDown(false, 0, 2, 5, 100_000, 5)
        preview.keyDown(false, 1, 2, 50_000, 100_000, 5)
        assertEquals(0L, preview.keyUp(false, 2))
    }

    @Test fun supportedStepsApplyInBothDirections() {
        for (step in listOf(5, 10, 15, 30, 60)) {
            val preview = PlaybackSeekPreview()
            preview.keyDown(true, 0, 1, 100_000, 300_000, step)
            assertEquals(100_000L + step.toLong() * 1_000, preview.keyUp(true, 1))
            preview.keyDown(false, 0, 2, 100_000, 300_000, step)
            assertEquals(100_000L - step.toLong() * 1_000, preview.keyUp(false, 2))
        }
    }

    @Test fun stepAndDurationStayLatchedUntilRelease() {
        val preview = PlaybackSeekPreview()
        preview.keyDown(true, 0, 1, 20_000, 100_000, 5)
        preview.keyDown(true, 1, 1, 80_000, 30_000, 60)
        assertEquals(30_000L, preview.keyUp(true, 1))
        preview.keyDown(true, 0, 2, 20_000, 100_000, 60)
        assertEquals(80_000L, preview.keyUp(true, 2))
    }

    @Test fun outOfRangeStepsClampWithoutIntegerOverflow() {
        val preview = PlaybackSeekPreview()
        preview.keyDown(true, 0, 1, 0, Long.MAX_VALUE, Int.MAX_VALUE)
        assertEquals(60_000L, preview.keyUp(true, 1))
        preview.keyDown(false, 0, 2, 100_000, 200_000, Int.MIN_VALUE)
        assertEquals(95_000L, preview.keyUp(false, 2))
    }

    @Test fun canceledTouchCannotBeRevivedByMovesOrUpAndOldUpCannotFinishNewTouch() {
        val preview = PlaybackSeekPreview()
        val old = preview.touchDown(40_000, 100_000)
        preview.cancel()
        preview.touchMove(old, 60_000)
        assertNull(preview.touchUp(old))
        assertNull(preview.positionMs)
        val current = preview.touchDown(90_000, 100_000)
        assertNull(preview.touchUp(old))
        preview.touchCancel(old)
        preview.touchMove(current, 110_000)
        assertEquals(100_000L, preview.touchUp(current))
        assertNull(preview.touchUp(current))
    }

    @Test fun losingRemoteFocusDoesNotCancelAnActiveTouchDrag() {
        val preview = PlaybackSeekPreview()
        val touch = preview.touchDown(20_000, 100_000)
        preview.cancelRemote()
        preview.touchMove(touch, 70_000)
        assertEquals(70_000L, preview.touchUp(touch))
    }

    @Test fun touchReplacesKeyPreviewWithoutCommittingOldKey() {
        val preview = PlaybackSeekPreview()
        preview.keyDown(true, 0, 1, 20_000, 100_000, 15)
        val touch = preview.touchDown(80_000, 100_000)
        assertNull(preview.keyUp(true, 1))
        assertEquals(80_000L, preview.touchUp(touch))
    }
}
