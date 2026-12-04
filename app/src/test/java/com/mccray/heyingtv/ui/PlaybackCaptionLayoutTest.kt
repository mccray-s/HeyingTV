package com.mccray.heyingtv.ui

import com.mccray.heyingtv.PlaybackCaptionBrightness
import com.mccray.heyingtv.PlaybackCaptionPreferences
import com.mccray.heyingtv.PlaybackCaptionSize
import com.mccray.heyingtv.PlaybackCaptionPosition
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PlaybackCaptionLayoutTest {
    @Test fun defaultsPreserveTheExistingSubtitleScaleAndInset() {
        val preferences = PlaybackCaptionPreferences()
        assertEquals(PlaybackCaptionSize.Default, preferences.size)
        assertEquals(1f, preferences.size.scale, 0f)
        assertEquals(0.08f, preferences.position.bottomFraction, 0f)
        assertEquals(PlaybackCaptionBrightness.White, preferences.brightness)
    }

    @Test fun lowerPlacementUsesTheActualWindowViewport() {
        assertEquals(940, captionProtectedTop(120, 1000, PlaybackCaptionPosition.Default.bottomFraction, 100))
        assertEquals(980, captionProtectedTop(120, 1000, PlaybackCaptionPosition.Lower.bottomFraction, 100))
    }

    @Test fun dockTakesPrecedenceOverLowerPlacementAndRetainsItsBottomInset() {
        val top = 120 + captionDockOffset(120, 1000, 800)
        val boundary = captionProtectedTop(top, 1000, PlaybackCaptionPosition.Lower.bottomFraction, 100)
        assertEquals(660, boundary)
        assertTrue(boundary + 100 < 800)
    }

    @Test fun hidingDockRestoresTheSelectedPlacementWithoutAccumulatingOffsets() {
        assertEquals(0, captionDockOffset(120, 1000, 1400))
        assertEquals(-320, captionDockOffset(120, 1000, 800))
        assertEquals(0, captionDockOffset(120, 1000, null))
    }

    @Test fun largerAndMultilineCuesReserveMoreDanmakuSpaceWithinTheViewport() {
        assertEquals(720, captionProtectedTop(120, 1000, 0.1f, 300))
        assertEquals(120, captionProtectedTop(120, 1000, 0.1f, 1200))
        assertEquals(-500, captionDockOffset(120, 1000, 0))
        assertEquals(0, captionDockOffset(120, 0, 0))
    }
}
