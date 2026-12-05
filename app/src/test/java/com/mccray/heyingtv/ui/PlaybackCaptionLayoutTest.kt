package com.mccray.heyingtv.ui

import androidx.media3.common.MimeTypes
import com.mccray.heyingtv.PlaybackCaptionPreferences
import com.mccray.heyingtv.PlaybackCaptionTheme
import com.mccray.heyingtv.PlaybackCaptionPosition
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PlaybackCaptionLayoutTest {
    @Test fun plainTextUsesUserStyleRegardlessOfTheAuthoredStyleOverride() {
        for (mime in listOf(MimeTypes.APPLICATION_SUBRIP, MimeTypes.TEXT_VTT, MimeTypes.APPLICATION_MP4VTT)) {
            val track = playbackCaptionTrackStyle(mime)
            assertTrue(track.usesCustomStyle(false))
            assertTrue(track.usesCustomStyle(true))
        }
    }

    @Test fun authoredTextUsesUserStyleOnlyWhenExplicitlyRequested() {
        for (mime in listOf(MimeTypes.TEXT_SSA, MimeTypes.APPLICATION_TTML, MimeTypes.APPLICATION_TX3G)) {
            val track = playbackCaptionTrackStyle(mime)
            assertFalse(track.usesCustomStyle(false))
            assertTrue(track.usesCustomStyle(true))
        }
    }

    @Test fun editingAnAssThemeDuringPlaybackOverridesOnlyTheDraft() {
        val saved = PlaybackCaptionPreferences()
        val track = playbackCaptionTrackStyle(MimeTypes.TEXT_SSA)
        val draft = track.previewAppearanceEdit(saved.copy(theme = PlaybackCaptionTheme.HighContrast))
        assertFalse(track.usesCustomStyle(saved.overrideStyledText))
        assertTrue(track.usesCustomStyle(draft.overrideStyledText))
        assertEquals(PlaybackCaptionTheme.HighContrast, draft.theme)
    }

    @Test fun editingASrtThemeDoesNotEnableGlobalAuthoredStyleOverride() {
        val track = playbackCaptionTrackStyle(MimeTypes.APPLICATION_SUBRIP)
        val edited = PlaybackCaptionPreferences(theme = PlaybackCaptionTheme.HighContrast)
        assertFalse(track.previewAppearanceEdit(edited).overrideStyledText)
    }

    @Test fun imageAndMissingTracksNeverUseTextStyle() {
        for (mime in listOf(MimeTypes.APPLICATION_PGS, MimeTypes.APPLICATION_VOBSUB, MimeTypes.APPLICATION_DVBSUBS, null)) {
            val track = playbackCaptionTrackStyle(mime)
            assertFalse(track.usesCustomStyle(false))
            assertFalse(track.usesCustomStyle(true))
        }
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

    @Test fun stylePreviewReservesOnlyTheOverlapBetweenThePanelAndTheVideo() {
        assertEquals(0, captionPreviewInset(350, 600, 1100))
        assertEquals(250, captionPreviewInset(350, 900, 1000))
        assertEquals(0, captionPreviewInset(350, 900, null))
    }

    @Test fun aNarrowViewportStillLeavesHalfOfTheVideoForText() {
        assertEquals(250, captionPreviewInset(120, 500, 180))
    }

    @Test fun largerAndMultilineCuesReserveMoreDanmakuSpaceWithinTheViewport() {
        assertEquals(720, captionProtectedTop(120, 1000, 0.1f, 300))
        assertEquals(120, captionProtectedTop(120, 1000, 0.1f, 1200))
        assertEquals(-500, captionDockOffset(120, 1000, 0))
        assertEquals(0, captionDockOffset(120, 0, 0))
    }
}
