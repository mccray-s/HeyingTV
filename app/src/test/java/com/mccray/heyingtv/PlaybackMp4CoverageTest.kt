package com.mccray.heyingtv

import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.MimeTypes
import androidx.media3.common.util.UnstableApi
import androidx.media3.extractor.mp4.Track
import androidx.media3.extractor.mp4.TrackSampleTable
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

@androidx.annotation.OptIn(UnstableApi::class)
class PlaybackMp4CoverageTest {
    @Test fun boundedReadAheadIncludesThePrecedingSyncAndClipsToClosedWindows() {
        val coverage = coverage(video())
        assertEquals(PlaybackByteWindow(100, 150), coverage.readAhead(30, 160, 50))
        assertEquals(PlaybackByteWindow(100, 120), coverage.readAhead(30, 100, 1_000))
        assertNull(coverage.readAhead(30, 79, 1_000))
        assertNull(coverage.readAhead(160, 200, 1_000))
        assertNull(coverage.readAhead(0, 160, 0))
    }

    @Test fun everyAudioTrackMustExistEvenWhenStoredFarFromTheVideo() {
        val coverage = coverage(video(), audio(2, 1_000), audio(3, 2_000))
        assertEquals(PlaybackByteWindow(100, 2_032), coverage.readAhead(0, 160, 10_000))
        assertEquals(0L, coverage.bufferedEndMs(0, cached(100 to 1_032)))
        assertEquals(80L, coverage.bufferedEndMs(0, cached(100 to 2_016)))
        assertEquals(160L, coverage.bufferedEndMs(0, cached(100 to 2_032)))
    }

    @Test fun partialGopAndInteriorByteHoleNeverInventPartialSeconds() {
        val coverage = coverage(video())
        assertEquals(30L, coverage.bufferedEndMs(30, cached(100 to 119)))
        assertEquals(80L, coverage.bufferedEndMs(0, cached(100 to 120, 200 to 209, 210 to 220)))
        assertEquals(160L, coverage.bufferedEndMs(0, cached(100 to 220)))
        // A seek into the second GOP proves that interval without requiring an unrelated prefix.
        assertEquals(160L, coverage.bufferedEndMs(100, cached(200 to 220)))
    }

    @Test fun vbrOffsetsDoNotInterpolateTimeFromByteFraction() {
        val hugeSecond = video(offsets = longArrayOf(100, 110, 200, 10_000), sizes = intArrayOf(10, 10, 9_800, 10))
        val coverage = coverage(hugeSecond)
        assertEquals(80L, coverage.bufferedEndMs(0, cached(100 to 9_999)))
        assertEquals(160L, coverage.bufferedEndMs(0, cached(100 to 10_010)))
        assertEquals(PlaybackByteWindow(200, 1_200), coverage.readAhead(80, 160, 1_000))
    }

    @Test fun audioFrameStraddlingTheGopBoundaryIsRequiredAgain() {
        val sound = table(2, C.TRACK_TYPE_AUDIO, longArrayOf(0, 30_000, 60_000, 90_000, 120_000, 150_000),
            longArrayOf(1_000, 1_004, 1_008, 1_012, 1_016, 1_020), IntArray(6) { 4 }, 160_000)
        val coverage = coverage(video(offsets = longArrayOf(4_000, 4_010, 5_000, 5_010)), sound)
        assertEquals(80L, coverage.bufferedEndMs(80, cached(1_012 to 5_020)))
        assertEquals(160L, coverage.bufferedEndMs(80, cached(1_008 to 5_020)))
        assertEquals(PlaybackByteWindow(1_008, 5_020), coverage.readAhead(80, 160, 10_000))
    }

    @Test fun audioPrimingIsRequiredButPaddingPastTheEditDoesNotBlockPlayableTime() {
        val times = longArrayOf(-10_000, 20_000, 40_000, 60_000, 80_000, 100_000, 120_000, 140_000, 165_000)
        val sound = table(2, C.TRACK_TYPE_AUDIO, times, LongArray(times.size) { 1_000L + it * 4 },
            IntArray(times.size) { 4 }, 160_000)
        val coverage = coverage(video(), sound)
        assertEquals(PlaybackByteWindow(100, 1_032), coverage.readAhead(0, 160, 10_000))
        assertEquals(0L, coverage.bufferedEndMs(0, cached(100 to 1_000, 1_004 to 1_032)))
        assertEquals(160L, coverage.bufferedEndMs(0, cached(100 to 1_032)))
    }

    @Test fun forwardSamplesWithALeadingEmptyEditStillProveDiskTime() {
        val picture = table(1, C.TRACK_TYPE_VIDEO, longArrayOf(20_000, 40_000, 80_000, 120_000),
            longArrayOf(100, 110, 200, 210), IntArray(4) { 10 }, 160_000, intArrayOf(1, 0, 1, 0),
            editDurations = longArrayOf(20_000, 140_000), editMediaTimes = longArrayOf(-1, 0))
        val proof = coverage(picture, audio(2, 1_000))
        assertNull(proof.readAhead(0, 160, 10_000))
        assertEquals(PlaybackByteWindow(100, 1_032), proof.readAhead(20, 160, 10_000))
        assertEquals(80L, proof.bufferedEndMs(20, cached(100 to 1_016)))
        assertEquals(160L, proof.bufferedEndMs(20, cached(100 to 1_032)))
    }

    @Test fun editsThatReplayEarlierByteRangesCannotProveAForwardWindow() {
        val picture = table(1, C.TRACK_TYPE_VIDEO, longArrayOf(0, 40_000, 80_000, 120_000),
            longArrayOf(100, 110, 100, 110), IntArray(4) { 10 }, 160_000, intArrayOf(1, 0, 1, 0),
            editDurations = longArrayOf(80_000, 80_000), editMediaTimes = longArrayOf(0, 0))
        assertNull(buildPlaybackMp4Coverage(listOf(picture), 20_000))
    }

    @Test fun shortAudioCannotFalselyCloseTheFinalVideoGopEvenWithTheWholeFile() {
        val shortAudio = table(2, C.TRACK_TYPE_AUDIO, longArrayOf(0, 20_000, 40_000, 60_000, 80_000),
            longArrayOf(1_000, 1_004, 1_008, 1_012, 1_016), IntArray(5) { 4 }, 100_000)
        val coverage = coverage(video(), shortAudio)
        assertEquals(80L, coverage.bufferedEndMs(0) { _, length -> length })
        assertEquals(100L, coverage.bufferedEndMs(100) { _, length -> length })
        assertNull(coverage.readAhead(80, 160, 10_000))
    }

    @Test fun lateAudioIsALocalBarrierRatherThanAGlobalFalseEnd() {
        val lateAudio = table(2, C.TRACK_TYPE_AUDIO, longArrayOf(80_000, 100_000, 120_000, 140_000),
            longArrayOf(1_000, 1_004, 1_008, 1_012), IntArray(4) { 4 }, 160_000)
        val coverage = coverage(video(), lateAudio)
        assertEquals(0L, coverage.bufferedEndMs(0) { _, length -> length })
        assertEquals(160L, coverage.bufferedEndMs(80) { _, length -> length })
    }

    @Test fun inGopBFramesWorkButCrossSyncReorderingFailsClosed() {
        val reordered = table(1, C.TRACK_TYPE_VIDEO, longArrayOf(0, 60_000, 20_000, 40_000, 80_000, 120_000),
            longArrayOf(100, 110, 120, 130, 140, 150), IntArray(6) { 10 }, 160_000,
            intArrayOf(1, 0, 0, 0, 1, 0))
        assertEquals(160L, coverage(reordered).bufferedEndMs(0) { _, length -> length })
        reordered.timestampsUs[3] = 90_000
        assertNull(buildPlaybackMp4Coverage(listOf(reordered), 20_000))
        reordered.timestampsUs[3] = 40_000
        reordered.timestampsUs[5] = 70_000
        assertNull(buildPlaybackMp4Coverage(listOf(reordered), 20_000))
    }

    @Test fun malformedAudioAndUnsupportedVideoLayoutsFailClosed() {
        val unsorted = audio(2, 1_000)
        unsorted.timestampsUs[2] = 10_000
        assertNull(buildPlaybackMp4Coverage(listOf(video(), unsorted), 20_000))
        val repeated = audio(2, 1_000)
        repeated.timestampsUs[2] = repeated.timestampsUs[1]
        assertNull(buildPlaybackMp4Coverage(listOf(video(), repeated), 20_000))
        assertNull(buildPlaybackMp4Coverage(listOf(video(), video()), 20_000))
        val noSync = video()
        noSync.flags[0] = 0
        assertNull(buildPlaybackMp4Coverage(listOf(noSync), 20_000))
        val invalid = video()
        invalid.offsets[3] = Long.MAX_VALUE
        assertNull(buildPlaybackMp4Coverage(listOf(invalid), 20_000))
        assertNull(buildPlaybackMp4Coverage(listOf(video()), 219))
        assertNull(buildPlaybackMp4Coverage(emptyList(), 20_000))
    }

    @Test fun constructedIndexDoesNotRetainMutableSampleArrays() {
        val picture = video()
        val sound = audio(2, 1_000)
        val coverage = coverage(picture, sound)
        picture.offsets.fill(Long.MAX_VALUE)
        picture.timestampsUs.fill(Long.MAX_VALUE)
        sound.sizes.fill(Int.MAX_VALUE)
        assertEquals(160L, coverage.bufferedEndMs(0, cached(100 to 1_032)))
    }

    private fun video(offsets: LongArray = longArrayOf(100, 110, 200, 210), sizes: IntArray = IntArray(4) { 10 }) =
        table(1, C.TRACK_TYPE_VIDEO, longArrayOf(0, 40_000, 80_000, 120_000), offsets, sizes, 160_000,
            intArrayOf(1, 0, 1, 0))

    private fun audio(id: Int, offset: Long) = table(id, C.TRACK_TYPE_AUDIO,
        LongArray(8) { it * 20_000L }, LongArray(8) { offset + it * 4 }, IntArray(8) { 4 }, 160_000)

    private fun table(id: Int, type: Int, times: LongArray, offsets: LongArray, sizes: IntArray,
        duration: Long, flags: IntArray = IntArray(times.size) { C.BUFFER_FLAG_KEY_FRAME },
        editDurations: LongArray? = null, editMediaTimes: LongArray? = null): TrackSampleTable {
        val format = Format.Builder().setSampleMimeType(if (type == C.TRACK_TYPE_VIDEO) MimeTypes.VIDEO_H264 else MimeTypes.AUDIO_AAC)
            .setSampleRate(48_000).setChannelCount(2).build()
        val track = Track(id, type, 1_000_000, 1_000_000, duration, duration, format,
            Track.TRANSFORMATION_NONE, null, if (type == C.TRACK_TYPE_VIDEO) 4 else 0, editDurations, editMediaTimes)
        return TrackSampleTable(track, offsets, sizes, sizes.maxOrNull() ?: 0, times, flags, duration)
    }

    private fun coverage(vararg tables: TrackSampleTable): PlaybackMp4Coverage {
        val result = buildPlaybackMp4Coverage(tables.toList(), 20_000)
        assertNotNull(result)
        return result!!
    }

    /** Like Cache.getCachedLength: only the contiguous committed prefix of the requested range. */
    private fun cached(vararg spans: Pair<Int, Int>): (Long, Long) -> Long = { start, length ->
        val span = spans.firstOrNull { start >= it.first && start < it.second }
        if (span == null) -length else minOf(length, span.second - start)
    }
}
