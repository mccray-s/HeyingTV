package com.mccray.heyingtv

import com.mccray.heyingtv.ui.SegmentPreviewWindow
import com.mccray.heyingtv.ui.stepSegmentPreview
import org.junit.Assert.assertEquals
import org.junit.Test

class SegmentPreviewWindowTest {
    @Test fun padScrubCanReachBothEndsWithoutMovingTheWindowAtThePriorBoundary() {
        val first = SegmentPreviewWindow.around(84_000, 2_400_000, local = true)
        assertEquals(SegmentPreviewWindow(0, 120_000), first)
        assertEquals(0L, first.positionAt(-0.2))
        assertEquals(12_000L, first.positionAt(0.1))
        assertEquals(120_000L, first.positionAt(1.2))
        assertEquals(first, SegmentPreviewWindow.around(120_000, 2_400_000, local = true))
        assertEquals(SegmentPreviewWindow(120_000, 240_000), SegmentPreviewWindow.around(121_000, 2_400_000, local = true))
        assertEquals(SegmentPreviewWindow(0, 100_000), SegmentPreviewWindow.around(84_000, 100_000, local = true))
    }

    @Test fun remoteFineAndWholeStepsKeepFirstAndLastFramesReachable() {
        assertEquals(0L, stepSegmentPreview(250, 100_000, -1, local = true))
        assertEquals(83_000L, stepSegmentPreview(84_000, 100_000, -1, local = true))
        assertEquals(85_000L, stepSegmentPreview(84_000, 100_000, 1, local = true))
        assertEquals(99_000L, stepSegmentPreview(84_000, 100_000, 1, local = false))
        assertEquals(100_000L, stepSegmentPreview(99_900, 100_000, 1, local = false))
        val tail = SegmentPreviewWindow.around(2_549_000, 2_550_000, local = true)
        assertEquals(SegmentPreviewWindow(2_430_000, 2_550_000), tail)
        assertEquals(0.5f, tail.fractionOf(2_490_000), 0.00001f)
        assertEquals(SegmentPreviewWindow(0, 2_550_000), SegmentPreviewWindow.around(2_549_000, 2_550_000, local = false))
    }
}
