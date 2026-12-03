package com.mccray.heyingtv.ui

import com.mccray.heyingtv.DanmakuComment
import com.mccray.heyingtv.DanmakuMode
import com.mccray.heyingtv.parseDanmakuComments
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import java.util.concurrent.CancellationException
import org.junit.Test

class DanmakuHeatmapTest {
    private val duration = 120_000L

    @Test fun sparseAndDenseIntervalsStayAtTheirVideoPositions() {
        val comments = parseDanmakuComments("""{"comments":[
            {"p":"20.5,1,16777215,source","m":"稀疏时段"},
            {"p":"85.4,1,16777215,source","m":"密集时段滚动"},
            {"p":"85.5,4,16777215,source","m":"密集时段底部"},
            {"p":"85.6,5,16777215,source","m":"密集时段顶部"}
        ]}""")
        val curve = checkNotNull(buildDanmakuHeatmap(comments, duration, 0))
        val first = curve.at(20_500)
        assertTrue(first > 0f && first < curve.at(85_500))
        assertEquals(curve.indexAt(85_500), curve.peak())
        assertEquals(0f, curve.at(50_000), 0f)
    }

    @Test fun localImportPeakFollowsPositiveAndNegativePlaybackOffsets() {
        val comments = parseDanmakuComments("""<i><d p="45.5,1,25,16777215">本地弹幕</d></i>""")
        for (offset in listOf(-12_000L, 0L, 18_000L)) {
            val curve = checkNotNull(buildDanmakuHeatmap(comments, duration, offset))
            assertEquals(curve.indexAt(45_500 + offset), curve.peak())
        }
    }

    @Test fun onlyInRangeCommentsProduceACurve() {
        val comment = DanmakuComment(1_000, DanmakuMode.Scroll, 0xFFFFFF, "边界")
        assertNull(buildDanmakuHeatmap(emptyList(), duration, 0))
        assertNull(buildDanmakuHeatmap(listOf(comment), 0, 0))
        assertNull(buildDanmakuHeatmap(listOf(comment), duration, -1_001))
        assertNull(buildDanmakuHeatmap(listOf(comment), duration, duration - 999))
        val atStart = checkNotNull(buildDanmakuHeatmap(listOf(comment), duration, -1_000))
        val atEnd = checkNotNull(buildDanmakuHeatmap(listOf(comment), duration, duration - 1_000))
        assertEquals(0, atStart.peak())
        assertEquals(atEnd.lastIndex, atEnd.peak())
    }

    @Test fun supersededCurveStopsBeforeScanningTheRemainingComments() {
        var reads = 0
        val comments = object : AbstractList<DanmakuComment>() {
            override val size = 10_000
            override fun get(index: Int): DanmakuComment {
                reads++
                return DanmakuComment(index.toLong(), DanmakuMode.Scroll, 0xFFFFFF, "弹幕")
            }
        }
        val cancellation = CancellationException("Superseded curve")
        var checkpoints = 0
        try {
            buildDanmakuHeatmap(comments, duration, 0) {
                if (++checkpoints == 2) throw cancellation
            }
            fail("A cancelled source must not produce a curve")
        } catch (failure: CancellationException) {
            assertTrue(failure === cancellation)
        }
        assertTrue("A superseded pass must stop within one batch", reads in 1..256)
    }
    private fun FloatArray.at(time: Long): Float = this[indexAt(time)]
    private fun FloatArray.indexAt(time: Long): Int = (time * size / duration).toInt()
    private fun FloatArray.peak(): Int = indices.maxBy { this[it] }
}
