package com.mccray.heyingtv

import androidx.media3.common.C
import androidx.media3.common.ColorInfo
import androidx.media3.common.Format
import androidx.media3.common.MimeTypes
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PlaybackHudTest {
    @Test fun cpuUsesAvailableCapacityAndActualTimeBetweenSamples() {
        // Two cores occupied for 2.5 s, on a device with eight available cores.
        assertEquals(25, playbackHudCpuPercent(5_000, 2_500, 8))
        assertEquals(0, playbackHudCpuPercent(0, 2_500, 8))
        assertEquals(100, playbackHudCpuPercent(20_001, 2_500, 8))
        assertNull(playbackHudCpuPercent(-1, 2_000, 8))
        assertNull(playbackHudCpuPercent(20, 0, 8))
    }

    @Test fun aQuietNetworkIntervalShowsZeroInsteadOfHoldingTheLastSpeed() {
        assertEquals(2_000_000L, playbackHudDownloadRate(5_000_000, 2_500))
        assertEquals(0L, playbackHudDownloadRate(0, 2_500))
        assertNull(playbackHudDownloadRate(300, 0))
        assertNull(playbackHudDownloadRate(-300, 2_500))
    }

    @Test fun cpuHistoryKeepsTheNewestMinuteInDisplayOrder() {
        val telemetry = PlaybackHudTelemetry()
        for (percent in 0..35) telemetry.appendCpu(percent)
        assertEquals((6..35).toList(), telemetry.cpuHistory)
        telemetry.clearCpu()
        telemetry.appendCpu(85)
        assertEquals(listOf(85), telemetry.cpuHistory)
    }

    @Test fun eachSettingCanShowTheHudOnItsOwn() {
        val defaults = PlaybackHudPreferences()
        assertFalse(defaults.any)
        assertTrue(defaults.copy(resolution = true).any)
        assertTrue(defaults.copy(dynamicRange = true).any)
        assertTrue(defaults.copy(playbackRate = true).any)
        assertTrue(defaults.copy(clock = true).any)
        assertTrue(defaults.copy(network = true).any)
        assertTrue(defaults.copy(cpu = true).any)
    }

    @Test fun dolbyVisionIsNotConfusedWithItsHdr10Fallback() {
        val dolby = Format.Builder().setSampleMimeType(MimeTypes.VIDEO_DOLBY_VISION).build()
        assertEquals(PlaybackHudRange.DolbyVision, playbackHudRange(dolby, hdr10BaseLayer = false))
        assertEquals(PlaybackHudRange.Hdr10BaseLayer, playbackHudRange(dolby, hdr10BaseLayer = true))
    }

    @Test fun unspecifiedColorIsNotSdrAndPqAloneIsNotEnoughForHdr10() {
        val video = Format.Builder().setSampleMimeType(MimeTypes.VIDEO_H265)
        assertNull(playbackHudRange(video.build(), hdr10BaseLayer = false))
        val pq = ColorInfo.Builder().setColorSpace(C.COLOR_SPACE_BT2020)
            .setColorTransfer(C.COLOR_TRANSFER_ST2084)
        assertEquals(PlaybackHudRange.HdrPq, playbackHudRange(video.setColorInfo(pq.build()).build(), false))
        assertEquals(PlaybackHudRange.Hdr10,
            playbackHudRange(video.setColorInfo(pq.setHdrStaticInfo(ByteArray(25)).build()).build(), false))
    }
}
