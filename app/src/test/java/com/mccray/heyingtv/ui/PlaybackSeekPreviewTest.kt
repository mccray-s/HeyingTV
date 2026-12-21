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
        assertEquals(35_000L, preview.keyUp(true, 1, eventTimeMs = 201))
        assertNull(preview.keyUp(true, 1))
    }

    @Test fun lateDurationBoundsTheVisibleHoldAndItsRelease() {
        val preview = PlaybackSeekPreview()
        preview.keyDown(true, 0, 100, 10_000, Long.MAX_VALUE, 15)
        preview.advanceHold(1_500)
        assertEquals(55_000L, preview.positionMs)
        preview.limitToDuration(0)
        assertEquals(55_000L, preview.positionMs)
        preview.limitToDuration(40_000)
        assertEquals(40_000L, preview.positionMs)
        assertFalse(preview.advanceHold(2_500))
        assertEquals(40_000L, preview.keyUp(true, 100, eventTimeMs = 2_600))
        assertNull(preview.keyUp(true, 100))
    }

    @Test fun lateDurationMayBeShorterThanTheFirstStepOrQueuedSeek() {
        val preview = PlaybackSeekPreview()
        preview.keyDown(true, 0, 100, 0, Long.MAX_VALUE, 15)
        preview.limitToDuration(8_000)
        assertEquals(8_000L, preview.keyUp(true, 100, eventTimeMs = 1_800))
        preview.queue(50_000)
        preview.limitToDuration(0)
        assertEquals(50_000L, preview.queuedMs)
        preview.limitToDuration(30_000)
        assertEquals(30_000L, preview.takeQueued())
        assertNull(preview.takeQueued())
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

    @Test fun longPressDependsOnTimeNotRemoteRepeatRate() {
        for (repeats in listOf(0, 1, 8, 120)) {
            val preview = PlaybackSeekPreview()
            preview.keyDown(true, 0, 100, 20_000, 600_000, 15)
            repeat(repeats) { preview.keyDown(true, it + 1, 100, 42_000, 600_000, 15) }
            assertEquals(35_000L, preview.positionMs)
            assertFalse(preview.showThumbnail)
            assertTrue(preview.advanceHold(499))
            assertEquals(35_000L, preview.positionMs)
            assertTrue(preview.advanceHold(1_500))
            assertEquals(65_000L, preview.positionMs)
            assertTrue(preview.showThumbnail)
            assertEquals(115_000L, preview.keyUp(true, 100, eventTimeMs = 2_500))
            assertNull(preview.keyUp(true, 100))
            assertNull(preview.positionMs)
            assertFalse(preview.showThumbnail)
            assertFalse(preview.advanceHold(3_000))
        }
    }

    @Test fun heldRewindAcceleratesThenCruisesAndClampsAtStart() {
        val preview = PlaybackSeekPreview()
        preview.keyDown(false, 0, 1_000, 600_000, 900_000, 10)
        preview.advanceHold(2_400)
        assertEquals(560_000L, preview.positionMs)
        preview.advanceHold(5_400)
        assertEquals(350_000L, preview.positionMs)
        preview.advanceHold(6_400)
        assertEquals(250_000L, preview.positionMs)
        assertFalse(preview.advanceHold(9_400))
        assertEquals(0L, preview.keyUp(false, 1_000, eventTimeMs = 9_400))
    }

    @Test fun releaseUsesEventTimeEvenIfClockNeverRanOrRanLate() {
        val preview = PlaybackSeekPreview()
        preview.keyDown(true, 0, 500, 10_000, 120_000, 15)
        assertEquals(55_000L, preview.keyUp(true, 500, eventTimeMs = 1_900))
        preview.keyDown(true, 0, 2_000, 10_000, 120_000, 15)
        preview.advanceHold(3_500)
        assertEquals(25_000L, preview.keyUp(true, 2_000, eventTimeMs = 2_250))
    }

    @Test fun releaseWithRepeatedDownTimestampKeepsTheVisibleTarget() {
        val preview = PlaybackSeekPreview()
        preview.keyDown(true, 0, 1_000, 63_000, 600_000, 15)
        preview.advanceHold(4_800)
        val shown = preview.positionMs
        assertEquals(261_600L, shown)
        assertEquals(shown, preview.keyUp(true, 1_000, eventTimeMs = 1_000))
        assertNull(preview.keyUp(true, 1_000, eventTimeMs = 1_000))
    }

    @Test fun canceledHoldAndTouchNeverCommitOnLaterRelease() {
        val preview = PlaybackSeekPreview()
        preview.keyDown(true, 0, 100, 20_000, 150_000, 15)
        preview.advanceHold(1_500)
        assertTrue(preview.cancel())
        assertFalse(preview.advanceHold(1_600))
        assertNull(preview.keyUp(true, 100, eventTimeMs = 1_700))
        val gesture = preview.touchDown(23_000, 150_000)
        assertTrue(preview.showThumbnail)
        preview.touchMove(gesture, 45_000)
        preview.cancel()
        assertNull(preview.touchUp(gesture))
        assertFalse(preview.showThumbnail)
    }

    @Test fun touchesMapToTheRailWithInsetsAndClampOutsideIt() {
        assertEquals(0L, timelineTargetMs(-3f, 220, 10f, 100_000))
        assertEquals(0L, timelineTargetMs(10f, 220, 10f, 100_000))
        assertEquals(25_000L, timelineTargetMs(60f, 220, 10f, 100_000))
        assertEquals(50_000L, timelineTargetMs(110f, 220, 10f, 100_000))
        assertEquals(100_000L, timelineTargetMs(210f, 220, 10f, 100_000))
        assertEquals(100_000L, timelineTargetMs(240f, 220, 10f, 100_000))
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
        assertEquals(55_000L, preview.keyUp(true, 1, eventTimeMs = 1_401))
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
