package com.mccray.heyingtv

import androidx.media3.common.Format
import androidx.media3.common.MimeTypes
import androidx.media3.common.util.UnstableApi
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

@androidx.annotation.OptIn(UnstableApi::class)
class PlayerTracksTest {
    @Test fun anOnlineSubtitleDoesNotMakeTheSelectedServerTrackUnmappable() {
        for (label in listOf(null, "简体中文字幕")) {
            val embedded = EmbyTrack(7, true, "内嵌字幕", "srt", null, null, label,
                MimeTypes.APPLICATION_SUBRIP, false, null)
            val serverFormat = format("server", label)
            val onlineFormat = format("1:$OnlineSubtitleFormatId", label)
            val rendered = listOf(serverFormat, onlineFormat)

            val selected = matchRenderedServerTrack(serverFormat, true, listOf(embedded), rendered) { it }
            assertEquals(7, selected?.index)
            assertNull(matchRenderedServerTrack(serverFormat, true, listOf(embedded),
                rendered + format("another-server-track", label)) { it })
            if (label != null) {
                assertEquals(7, matchRenderedServerTrack(serverFormat, true, listOf(embedded),
                    rendered + format("unnamed-server-track", null)) { it }?.index)
            }
        }
    }

    private fun format(id: String, label: String?): Format = Format.Builder().setId(id).setLabel(label)
        .setSampleMimeType(MimeTypes.APPLICATION_MEDIA3_CUES).setCodecs(MimeTypes.APPLICATION_SUBRIP).build()
}
