package com.mccray.heyingtv.ui

import org.junit.Assert.assertEquals
import org.junit.Test

class PlaybackPictureGesturesTest {
    @Test fun doubleTapAtRegionBoundariesUsesANonOverlappingAction() {
        assertEquals(PictureTapZone.Left, pictureTapZone(199f, 600))
        assertEquals(PictureTapZone.Center, pictureTapZone(200f, 600))
        assertEquals(PictureTapZone.Center, pictureTapZone(399f, 600))
        assertEquals(PictureTapZone.Right, pictureTapZone(400f, 600))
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
