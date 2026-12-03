package com.mccray.heyingtv.ui

import com.mccray.heyingtv.DanmakuComment
import com.mccray.heyingtv.DanmakuMode
import com.mccray.heyingtv.DanmakuStyle
import org.junit.Assert.*
import org.junit.Test

class DanmakuSchedulerTest {
    @Test fun speedUsesMediaTimeAndPreservesOriginalRgb() {
        val normal = scheduler(listOf(comment(0)))
        val fast = scheduler(listOf(comment(0)), style = DanmakuStyle(
            speedPercent = 200, densityPercent = 100, areaPercent = 100,
        ))
        normal.advance(0)
        fast.advance(0)
        val normalEntry = normal.active.single()
        val fastEntry = fast.active.single()
        assertEquals(normal.x(normalEntry, 2_000), fast.x(fastEntry, 1_000), 0.01f)
        assertEquals(0x123456, fastEntry.comment.rgb)
        assertTrue(fastEntry.endMs < normalEntry.endMs)
    }

    private fun comment(time: Long, mode: DanmakuMode = DanmakuMode.Scroll, text: String = "弹幕") =
        DanmakuComment(time, mode, 0x123456, text)

    private fun scheduler(
        comments: List<DanmakuComment>, start: Long = 0,
        style: DanmakuStyle = DanmakuStyle(densityPercent = 100, areaPercent = 100),
        height: Float = 100f,
    ): DanmakuScheduler = DanmakuScheduler { it.length * 10f }.apply {
        configure(style, 1_000f, height, 20f, start)
        replace(comments, start)
    }

    @Test fun initializeAtCurrentTimeDoesNotReplayEarlierComments() {
        val scheduler = scheduler(listOf(comment(1_000), comment(10_000)), start = 9_000)
        scheduler.advance(9_000)
        assertTrue(scheduler.active.isEmpty())
        assertEquals(10_000L, scheduler.nextChangeMs(9_000))
        scheduler.advance(10_000)
        assertEquals(10_000L, scheduler.active.single().startMs)
    }

    @Test fun forwardSeekDropsSkippedIntervalAndBackwardSeekRepositions() {
        val scheduler = scheduler(listOf(comment(1_000), comment(3_000), comment(20_000)))
        scheduler.advance(1_000)
        scheduler.reset(19_000)
        scheduler.advance(19_000)
        assertTrue(scheduler.active.isEmpty())
        scheduler.advance(20_000)
        assertEquals(20_000L, scheduler.active.single().startMs)
        scheduler.reset(3_000)
        scheduler.advance(3_000)
        assertEquals(3_000L, scheduler.active.single().startMs)
    }

    @Test fun repeatedMediaTimestampFreezesMotionAndExpiry() {
        val scheduler = scheduler(listOf(comment(0)))
        scheduler.advance(0)
        scheduler.advance(500)
        val entry = scheduler.active.single()
        val x = scheduler.x(entry, 500)
        repeat(3) { scheduler.advance(500) }
        assertSame(entry, scheduler.active.single())
        assertEquals(x, scheduler.x(entry, 500), 0f)
        scheduler.advance(1_000)
        assertTrue(scheduler.x(entry, 1_000) < x)
    }

    @Test fun offsetMovesBothAdmissionAndSeekIndex() {
        val scheduler = scheduler(listOf(comment(1_000)), style = DanmakuStyle(
            offsetSeconds = 2, densityPercent = 100, areaPercent = 100,
        ))
        scheduler.advance(2_999)
        assertTrue(scheduler.active.isEmpty())
        scheduler.advance(3_000)
        assertEquals(3_000L, scheduler.active.single().startMs)
        scheduler.reset(3_001)
        scheduler.advance(3_001)
        assertTrue(scheduler.active.isEmpty())
    }

    @Test fun scrollingLaneRejectsOverlapAndAllowsSeparatedText() {
        val scheduler = scheduler(listOf(comment(0), comment(1), comment(1_000)), height = 20f)
        scheduler.advance(0)
        scheduler.advance(1)
        assertEquals(1, scheduler.active.size)
        scheduler.advance(1_000)
        assertEquals(2, scheduler.active.size)
        val first = scheduler.active[0]
        val second = scheduler.active[1]
        assertTrue(scheduler.x(first, 1_000) + first.width < scheduler.x(second, 1_000))
    }

    @Test fun fixedAndScrollingModesNeverShareOccupiedLane() {
        val scheduler = scheduler(listOf(comment(0, DanmakuMode.Top), comment(1)), height = 20f)
        scheduler.advance(0)
        scheduler.advance(1)
        assertEquals(DanmakuMode.Top, scheduler.active.single().comment.mode)
        assertEquals(4_000L, scheduler.nextChangeMs(1))
        scheduler.advance(4_000)
        assertTrue(scheduler.active.isEmpty())
        assertNull(scheduler.nextChangeMs(4_000))
    }

    @Test fun disabledModesAndZeroDensityDoNotRender() {
        val comments = listOf(comment(0), comment(0, DanmakuMode.Top), comment(0, DanmakuMode.Bottom))
        val scheduler = scheduler(comments, style = DanmakuStyle(
            scroll = false, top = false, bottom = true, densityPercent = 100, areaPercent = 100,
        ))
        scheduler.advance(0)
        assertEquals(DanmakuMode.Bottom, scheduler.active.single().comment.mode)
        val empty = scheduler(comments, style = DanmakuStyle(densityPercent = 0))
        empty.advance(0)
        assertTrue(empty.active.isEmpty())
        assertNull(empty.nextChangeMs(0))
    }

    @Test fun burstBoundsMeasurementAndSimultaneousEntries() {
        var measurements = 0
        val scheduler = DanmakuScheduler { measurements++; 10f }
        scheduler.configure(DanmakuStyle(densityPercent = 100, areaPercent = 100), 1_000f, 2_000f, 20f, 0)
        scheduler.replace(List(20_000) { comment(1_000) }, 0)
        scheduler.advance(1_000)
        assertTrue(measurements <= DanmakuScheduler.MAX_CANDIDATES)
        assertEquals(DanmakuScheduler.MAX_ACTIVE, scheduler.active.size)
    }

    @Test fun replacingSourceClearsOldActiveAndDoesNotReplayPast() {
        val scheduler = scheduler(listOf(comment(0)))
        scheduler.advance(0)
        scheduler.replace(listOf(comment(500), comment(2_000)), 1_000)
        scheduler.advance(1_000)
        assertTrue(scheduler.active.isEmpty())
        assertEquals(2_000L, scheduler.nextChangeMs(1_000))
    }

    @Test fun nonzeroAreaKeepsOneLaneWhenLargeTextFits() {
        val renderer = scheduler(listOf(comment(0)), style = DanmakuStyle(areaPercent = 10, densityPercent = 100), height = 20f)
        renderer.advance(1)
        assertEquals(1, renderer.active.size)
    }

    @Test fun controlsClipTheVideoSubtitleSafeRegionWithoutChangingItsLayout() {
        val wide = danmakuViewport(1_920, 1_080, 2.4f)
        assertEquals(140f, wide.top, 0.01f)
        assertEquals(640f, wide.height, 0.01f)
        assertEquals(780f, wide.visibleBottom(1_080, 60), 0.01f)
        assertEquals(580f, wide.visibleBottom(1_080, 500), 0.01f)
        assertEquals(780f, wide.visibleBottom(1_080, 0), 0.01f)
        val unknown = danmakuViewport(1_920, 1_080, 0f)
        assertEquals(0f, unknown.left, 0f)
        assertEquals(864f, unknown.height, 0.01f)
        val covered = danmakuViewport(100, 100, 1f)
        assertEquals(covered.top, covered.visibleBottom(100, 200), 0f)
    }

    @Test fun hudUsesTheTopLetterboxFirstAndPreservesSubtitleClearance() {
        val insideLetterbox = danmakuViewport(1_920, 1_080, 2.4f, topInsetPx = 120)
        assertEquals(140f, insideLetterbox.top, 0.01f)
        val overPicture = danmakuViewport(1_920, 1_080, 2.4f, topInsetPx = 240)
        assertEquals(240f, overPicture.top, 0.01f)
        assertEquals(780f, overPicture.visibleBottom(1_080, 0), 0.01f)
        val covered = danmakuViewport(100, 100, 1f, topInsetPx = 140)
        assertEquals(0f, covered.height, 0f)
    }

    @Test fun opacityAndOutlineChangesKeepTheSameActiveCommentAndCursor() {
        val renderer = scheduler(listOf(comment(0), comment(2_000)))
        renderer.advance(1_000)
        val entry = renderer.active.single()
        val style = DanmakuStyle(opacityPercent = 40, outlineTenths = 30, densityPercent = 100, areaPercent = 100)
        renderer.configure(style, 1_000f, 100f, 25f, 1_000)
        assertSame(entry, renderer.active.single())
        val x = renderer.x(entry, 1_000)
        renderer.advance(2_000)
        assertEquals(listOf(0L, 2_000L), renderer.active.map { it.comment.timeMs })
        assertTrue(renderer.x(entry, 2_000) < x)
    }

    @Test fun changingScrollSpeedDoesNotMoveInFlightTextBackToTheEdge() {
        val renderer = scheduler(listOf(comment(0)))
        renderer.advance(2_000)
        val x = renderer.x(renderer.active.single(), 2_000)
        renderer.configure(DanmakuStyle(speedPercent = 200, densityPercent = 100, areaPercent = 100), 1_000f, 100f, 20f, 2_000)
        val retimed = renderer.active.single()
        assertEquals(x, renderer.x(retimed, 2_000), 1f)
        assertTrue(renderer.x(retimed, 2_500) < x)
    }

    @Test fun overlayMotionAdmitsThirtyFramesOnSixtyAndOneHundredTwentyHertzDisplays() {
        for (refreshHz in listOf(60, 120)) {
            val clock = DanmakuMotionClock()
            val draws = (0 until refreshHz).count { clock.takeFrame(it * 1_000_000_000L / refreshHz) }
            assertEquals(30, draws)
        }
    }

    @Test fun overlayDoesNotBurstAfterUiThreadStall() {
        val clock = DanmakuMotionClock()
        assertTrue(clock.takeFrame(0))
        assertTrue(clock.takeFrame(250_000_000))
        assertFalse(clock.takeFrame(266_666_667))
        assertTrue(clock.takeFrame(283_333_334))
    }

    @Test fun mixedModesKeepLaneOrderAndReuseExpiredFixedTracks() {
        val renderer = scheduler(listOf(
            comment(0, DanmakuMode.Bottom, "底一"),
            comment(0, DanmakuMode.Bottom, "底二"),
            comment(0, DanmakuMode.Top, "顶部"),
            comment(0, text = "滚一"),
            comment(0, text = "滚二"),
            comment(0, text = "挤不下"),
            comment(4_000, DanmakuMode.Bottom, "新底部"),
        ))
        renderer.advance(0)
        assertEquals(listOf(4, 3, 0, 1, 2), renderer.active.map { it.lane })
        renderer.advance(4_000)
        assertEquals(listOf("滚一", "滚二", "新底部"), renderer.active.map { it.text })
        assertEquals(listOf(1, 2, 4), renderer.active.map { it.lane })
    }

    @Test fun boundedDenseBatchKeepsDensityBasedOnOriginalSourceIndices() {
        val comments = List(200) { comment(1_000, text = "候选$it") }
        val renderer = scheduler(comments, height = 2_000f,
            style = DanmakuStyle(densityPercent = 25, areaPercent = 100))
        renderer.advance(1_000)
        val expected = (72 until 200).filter { it * 37 % 100 < 25 }.map { "候选$it" }
        assertEquals(expected, renderer.active.map { it.text })
        assertEquals(expected.indices.toList(), renderer.active.map { it.lane })
    }

    @Test fun invalidFixedWidthsDoNotOccupyTracksAndScrollingTextUsesTruncatedMeasuredWidth() {
        val renderer = scheduler(listOf(
            comment(0, DanmakuMode.Top, "宽".repeat(101)),
            comment(0, DanmakuMode.Top, "合适"),
            comment(0, text = "长".repeat(600)),
            comment(1, text = "碰撞"),
        ), height = 40f)
        renderer.advance(0)
        assertEquals(listOf(0, 1), renderer.active.map { it.lane })
        val scrolling = renderer.active[1]
        assertEquals("长".repeat(500), scrolling.text)
        assertEquals(5_000f, scrolling.width, 0f)
        renderer.advance(1)
        assertEquals(listOf("合适", "长".repeat(500)), renderer.active.map { it.text })
    }

    @Test fun occludedScrollStopsAnimationButRevealUsesCurrentMediaTimeAndExpiry() {
        val renderer = scheduler(listOf(comment(0, DanmakuMode.Top), comment(0)))
        renderer.advance(0)
        val scrolling = renderer.active[1]
        assertEquals(4_000L, renderer.nextChangeMs(0, visibleLanes = 1))
        assertEquals(4_000L, renderer.nextChangeMs(0, visibleLanes = 0))
        renderer.advance(5_000)
        assertSame(scrolling, renderer.active.single())
        assertEquals(375f, renderer.x(scrolling, 5_000), 0f)
        assertEquals(5_000L, renderer.nextChangeMs(5_000, visibleLanes = 2))
        assertEquals(scrolling.endMs, renderer.nextChangeMs(5_000, visibleLanes = 1))
        renderer.advance(scrolling.endMs)
        assertTrue(renderer.active.isEmpty())
        assertNull(renderer.nextChangeMs(scrolling.endMs, visibleLanes = 2))
    }

    @Test fun occlusionStillWakesForUpcomingSourceComments() {
        val renderer = scheduler(listOf(comment(0, DanmakuMode.Top), comment(0), comment(2_000)))
        renderer.advance(0)
        assertEquals(2_000L, renderer.nextChangeMs(0, visibleLanes = 1))
        renderer.advance(2_000)
        assertEquals(listOf(0L, 0L, 2_000L), renderer.active.map { it.comment.timeMs })
    }

    @Test fun callbackDelaySkipsUnusedDisplayFramesAndDoesNotCatchUpAfterStall() {
        val clock = DanmakuMotionClock()
        assertEquals(0L, clock.delayMillis(0))
        assertTrue(clock.takeFrame(0))
        assertEquals(32L, clock.delayMillis(0))
        assertEquals(16L, clock.delayMillis(16_666_667))
        assertEquals(0L, clock.delayMillis(33_333_334))
        assertEquals(0L, clock.delayMillis(250_000_000))
        assertTrue(clock.takeFrame(250_000_000))
        assertEquals(32L, clock.delayMillis(250_000_000))
    }
}
