package com.mccray.heyingtv.ui

import org.junit.Assert.assertEquals
import org.junit.Test

class PlaybackPictureGesturesTest {
    @Test fun topAndMiddleOfThePictureTogglePlaybackEvenAtTheSides() {
        for (x in listOf(1f, 300f, 599f)) {
            for (y in listOf(1f, 200f, 299f)) {
                assertEquals(PictureDoubleTapAction.TogglePlayback, pictureDoubleTapAction(x, y, 600, 400))
            }
        }
    }

    @Test fun onlyTheBottomCornersSeekAndTheBottomCenterStillToggles() {
        assertEquals(PictureDoubleTapAction.Rewind, pictureDoubleTapAction(149f, 300f, 600, 400))
        for (x in listOf(150f, 199f, 300f, 400f, 449f)) {
            assertEquals(PictureDoubleTapAction.TogglePlayback, pictureDoubleTapAction(x, 300f, 600, 400))
            assertEquals(PictureDoubleTapAction.TogglePlayback, pictureDoubleTapAction(x, 399f, 600, 400))
        }
        assertEquals(PictureDoubleTapAction.FastForward, pictureDoubleTapAction(450f, 300f, 600, 400))
        assertEquals(PictureDoubleTapAction.FastForward, pictureDoubleTapAction(599f, 399f, 600, 400))
    }

    @Test fun horizontalMovementSeeksFromEitherEdgeButVerticalMovementUsesTheStartingSide() {
        assertEquals(PictureDragKind.Seek, pictureDragKind(1f, 600, 24f, -8f))
        assertEquals(PictureDragKind.Seek, pictureDragKind(599f, 600, -24f, 8f))
        assertEquals(PictureDragKind.Seek, pictureDragKind(300f, 600, -32f, 8f))
        assertEquals(PictureDragKind.Brightness, pictureDragKind(299f, 600, 4f, -32f))
        assertEquals(PictureDragKind.Volume, pictureDragKind(300f, 600, -4f, 32f))
    }

    @Test fun dragIsRelativeToThePressBaselineAndClampsToBothEnds() {
        assertEquals(58_000L, pictureSeekTarget(40_000, 180_000, 0.4f))
        assertEquals(22_000L, pictureSeekTarget(40_000, 180_000, -0.4f))
        assertEquals(0L, pictureSeekTarget(3_000, 180_000, -1f))
        assertEquals(180_000L, pictureSeekTarget(176_000, 180_000, 1f))
    }
}
