package com.mccray.heyingtv

import okhttp3.HttpUrl.Companion.toHttpUrl
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class DetailTrackOptionsTest {
    private val complete = VideoVersion("complete", "第一版", emptyList(), listOf(
        audio(1, "英语"), audio(2, "国语"),
        EmbyTrack(3, true, "中文字幕", "srt", "zho", null, null,
            subtitleMime("srt"), true, "https://example.invalid/subtitle.srt".toHttpUrl()),
    ))
    private val sparse = VideoVersion("sparse", "第二版", emptyList())

    @Test fun automaticMultiVersionAndSparseSelectionNeverBorrowOtherTracks() {
        val versions = VideoVersions("episode", listOf(complete, sparse), trackChoice = EmbyTrackChoice(2, 3))
        for (source in listOf(versions, versions.copy(selectedId = sparse.id))) {
            assertTrue(source.detailTrackOptions().audio.isEmpty())
            assertTrue(source.detailTrackOptions().subtitles.isEmpty())
            assertEquals(EmbyTrackChoice(), source.validTrackChoice())
        }
        val source = versions.copy(selectedId = complete.id)
        assertEquals(listOf("默认", "英语", "国语"), source.detailTrackOptions().audio.map { it.label })
        assertEquals("2", source.detailTrackOptions().audio.single { it.selected }.id)
        assertEquals("3", source.detailTrackOptions().subtitles.single { it.selected }.id)
        assertEquals(EmbyTrackChoice(2, 3), source.validTrackChoice())
    }

    @Test fun confirmedSingleVersionOnlyShowsUsableTrackAlternatives() {
        val unsupported = EmbyTrack(4, true, "外挂位图", "pgs", null, null, null,
            subtitleMime("pgs"), true, null)
        val loneAudio = complete.copy(tracks = listOf(complete.tracks[0], unsupported))
        val unselectable = VideoVersions("episode", listOf(loneAudio))
        assertTrue(unselectable.detailTrackOptions().audio.isEmpty())
        assertTrue(unselectable.detailTrackOptions().subtitles.isEmpty())
        val changed = unselectable.copy(options = listOf(complete), trackChoice = EmbyTrackChoice(subtitleIndex = SubtitleOff))
        assertEquals(listOf("默认", "关闭字幕", "中文字幕"), changed.detailTrackOptions().subtitles.map { it.label })
        assertEquals(SubtitleOff.toString(), changed.detailTrackOptions().subtitles.single { it.selected }.id)
    }

    private fun audio(index: Int, label: String) =
        EmbyTrack(index, false, label, "aac", null, 2, null, audioMime("aac"), false, null)
}
