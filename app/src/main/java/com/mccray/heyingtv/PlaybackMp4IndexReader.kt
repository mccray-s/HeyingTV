package com.mccray.heyingtv

import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.ParserException
import androidx.media3.common.util.ParsableByteArray
import androidx.media3.common.util.UnstableApi
import androidx.media3.container.Mp4Box
import androidx.media3.extractor.GaplessInfoHolder
import androidx.media3.extractor.mp4.BoxParser
import androidx.media3.extractor.mp4.TrackSampleTable

/** Includes every framing read, not just retained metadata. Shared with the HTTP admission budget. */
internal const val PlaybackMp4MetadataReadLimit: Long = 8L * 1024 * 1024
// Includes retained metadata copies, parser/edit tables and the four coverage arrays.
internal const val PlaybackMp4HeapLimit: Long = 64L * 1024 * 1024

/** Reads metadata only. Transport failures deliberately escape so callers can back off. */
@OptIn(UnstableApi::class)
internal fun readPlaybackMp4Tables(
    length: Long,
    readAt: (Long, Int) -> ByteArray,
): List<TrackSampleTable>? {
    val reader = PlaybackMp4Reader(length, readAt)
    // Do not catch IOException here: ParserException is caught only around the local parser below.
    return try {
        reader.read()
    } catch (_: InvalidPlaybackMp4) {
        null
    }
}

private class InvalidPlaybackMp4 : RuntimeException()
private fun mp4Require(condition: Boolean) {
    if (!condition) throw InvalidPlaybackMp4()
}

@OptIn(UnstableApi::class)
private class PlaybackMp4Reader(
    private val length: Long,
    private val readAt: (Long, Int) -> ByteArray,
) {
    private var requested = 0L
    private var atomCount = 0
    private var totalSamples = 0L
    private var metadataBytes = 0L

    private data class Header(val type: Int, val size: Long, val headerSize: Int)

    fun read(): List<TrackSampleTable>? {
        mp4Require(length >= 8)
        var position = 0L
        var moviePosition = -1L
        var movieHeader: Header? = null
        var topLevelAtoms = 0
        // Finish scanning framing before parsing, including fragments/QuickTime brands after moov.
        while (position < length) {
            mp4Require(++topLevelAtoms <= 64 && length - position >= 8)
            val first = bytes(position, 8)
            val size32 = uint(first, 0)
            val headerSize = if (size32 == 1L) 16 else 8
            mp4Require(length - position >= headerSize)
            val size = when (size32) {
                0L -> length - position
                1L -> {
                    val large = bytes(position + 8, 8)
                    mp4Require(large[0] >= 0)
                    (uint(large, 0) shl 32) or uint(large, 4)
                }
                else -> size32
            }
            mp4Require(size >= headerSize && size <= length - position)
            val type = int(first, 4)
            mp4Require(type != Mp4Box.TYPE_moof && type != Mp4Box.TYPE_pssh)
            if (type == Mp4Box.TYPE_ftyp) {
                mp4Require(headerSize == 8 && size in 16..4096 && (size - 16) % 4 == 0L)
                val brands = bytes(position + 8, (size - 8).toInt())
                for (offset in brands.indices step 4) {
                    if (offset != 4) mp4Require(int(brands, offset) != fourcc("qt  "))
                }
            } else if (type == Mp4Box.TYPE_moov) {
                mp4Require(movieHeader == null && size <= PlaybackMp4MetadataReadLimit)
                moviePosition = position
                movieHeader = Header(type, size, headerSize)
            }
            position += size // In particular, never read an mdat payload.
        }
        val header = movieHeader ?: return null
        val bodySize = header.size - header.headerSize
        mp4Require(bodySize > 0 && bodySize <= PlaybackMp4MetadataReadLimit - requested)
        // One validated contiguous metadata request: no per-256 KiB temporary arrays/copies.
        val data = bytes(moviePosition + header.headerSize, bodySize.toInt())
        metadataBytes = bodySize
        val moov = container(Mp4Box.TYPE_moov, data, 0, data.size, 0)
        mp4Require(moov.getLeafBoxOfType(Mp4Box.TYPE_mvhd) != null)
        val tracks = moov.containerChildren
        mp4Require(tracks.size in 1..16)
        val iterator = tracks.iterator()
        var audioVideoTracks = 0
        while (iterator.hasNext()) {
            val track = iterator.next()
            val mdia = track.getContainerBoxOfType(Mp4Box.TYPE_mdia) ?: throw InvalidPlaybackMp4()
            val handler = mdia.getLeafBoxOfType(Mp4Box.TYPE_hdlr)?.data?.data ?: throw InvalidPlaybackMp4()
            mp4Require(handler.size >= 20)
            val type = int(handler, 16)
            if (type != fourcc("soun") && type != fourcc("vide")) {
                iterator.remove() // These samples are not required for A/V coverage.
                continue
            }
            validateTrack(track, type == fourcc("vide"))
            audioVideoTracks++
        }
        mp4Require(audioVideoTracks > 0)
        val tables = try {
            BoxParser.parseTraks(moov, GaplessInfoHolder(), C.TIME_UNSET, null, false, false) { it }
        } catch (_: ParserException) {
            return null
        } catch (_: RuntimeException) {
            // Public parser rejects malformed codec/sample metadata with several runtime types.
            return null
        }
        mp4Require(tables.size == audioVideoTracks)
        for (table in tables) {
            mp4Require(table.sampleCount > 0 && table.sampleCount <= MaxSamples && table.durationUs > 0)
            mp4Require(table.track.format.drmInitData == null)
            for (i in 0 until table.sampleCount) {
                val offset = table.offsets[i]
                val size = table.sizes[i]
                mp4Require(offset >= 0 && size > 0 && offset <= length && size.toLong() <= length - offset)
            }
        }
        return tables
    }

    private fun bytes(position: Long, count: Int): ByteArray {
        mp4Require(position >= 0 && count > 0 && count.toLong() <= PlaybackMp4MetadataReadLimit &&
            position <= length && count.toLong() <= length - position)
        mp4Require(count.toLong() <= PlaybackMp4MetadataReadLimit - requested)
        requested += count
        return readAt(position, count).also { mp4Require(it.size == count) }
    }

    private fun container(type: Int, data: ByteArray, start: Int, end: Int, depth: Int): Mp4Box.ContainerBox {
        mp4Require(depth <= 5)
        val result = Mp4Box.ContainerBox(type, end.toLong())
        val seen = HashSet<Int>()
        var p = start
        while (p < end) {
            mp4Require(++atomCount <= 4096 && end - p >= 8)
            val size = uint(data, p)
            // Extended child headers are unsupported by BoxParser's leaf readers (8-byte offsets).
            mp4Require(size >= 8 && size <= end - p)
            val next = p + size.toInt()
            val child = int(data, p + 4)
            mp4Require(child != Mp4Box.TYPE_mvex && child != Mp4Box.TYPE_pssh && child != Mp4Box.TYPE_moof)
            val isContainer = when (type) {
                Mp4Box.TYPE_moov -> child == Mp4Box.TYPE_trak
                Mp4Box.TYPE_trak -> child == Mp4Box.TYPE_mdia || child == Mp4Box.TYPE_edts
                Mp4Box.TYPE_mdia -> child == Mp4Box.TYPE_minf
                Mp4Box.TYPE_minf -> child == Mp4Box.TYPE_stbl
                else -> false
            }
            val isLeaf = when (type) {
                Mp4Box.TYPE_moov -> child == Mp4Box.TYPE_mvhd
                Mp4Box.TYPE_trak -> child == Mp4Box.TYPE_tkhd
                Mp4Box.TYPE_mdia -> child == Mp4Box.TYPE_mdhd || child == Mp4Box.TYPE_hdlr
                Mp4Box.TYPE_edts -> child == Mp4Box.TYPE_elst
                Mp4Box.TYPE_stbl -> child in SampleLeaves
                else -> false
            }
            if (isContainer || isLeaf) {
                mp4Require(child == Mp4Box.TYPE_trak || seen.add(child))
                if (isContainer) {
                    if (child == Mp4Box.TYPE_trak) mp4Require(result.containerChildren.size < 16)
                    result.add(container(child, data, p + 8, next, depth + 1))
                } else {
                    result.add(Mp4Box.LeafBox(child, ParsableByteArray(data.copyOfRange(p, next))))
                }
            }
            p = next
        }
        return result
    }

    private fun validateTrack(track: Mp4Box.ContainerBox, video: Boolean) {
        val mdia = track.getContainerBoxOfType(Mp4Box.TYPE_mdia) ?: throw InvalidPlaybackMp4()
        val stbl = mdia.getContainerBoxOfType(Mp4Box.TYPE_minf)?.getContainerBoxOfType(Mp4Box.TYPE_stbl)
            ?: throw InvalidPlaybackMp4()
        fun leaf(type: Int): ByteArray = stbl.getLeafBoxOfType(type)?.data?.data ?: throw InvalidPlaybackMp4()
        val stsz = stbl.getLeafBoxOfType(Mp4Box.TYPE_stsz)?.data?.data
        val stz2 = stbl.getLeafBoxOfType(Mp4Box.TYPE_stz2)?.data?.data
        mp4Require((stsz == null) != (stz2 == null))
        val sizes = stsz ?: stz2!!
        mp4Require(sizes.size >= 20)
        val count = uint(sizes, 16)
        mp4Require(count in 1..MaxSamples.toLong())
        if (stsz != null) {
            val fixed = uint(sizes, 12)
            mp4Require(fixed <= Int.MAX_VALUE)
            if (fixed == 0L) mp4Require(20 + count * 4 == sizes.size.toLong())
        } else {
            val bits = int(sizes, 12) and 255
            mp4Require(bits == 4 || bits == 8 || bits == 16)
            mp4Require(20 + (count * bits + 7) / 8 == sizes.size.toLong())
        }
        val edits = track.getContainerBoxOfType(Mp4Box.TYPE_edts)?.getLeafBoxOfType(Mp4Box.TYPE_elst)?.data?.data
        var editCount = 1L
        if (edits != null) {
            mp4Require(edits.size >= 16 && (edits[8].toInt() == 0 || edits[8].toInt() == 1))
            editCount = uint(edits, 12)
            mp4Require(editCount <= 16)
            mp4Require(16 + editCount * (if (edits[8].toInt() == 1) 20 else 12) == edits.size.toLong())
        }
        // Repeated edits can duplicate the whole sample table; bound that allocation too.
        totalSamples += count * maxOf(1, editCount)
        mp4Require(totalSamples <= MaxSamples)
        // Bound original + edited tables, parser scratch and coverage before parser allocations.
        mp4Require(metadataBytes * 3 + totalSamples * 128 + 256 * 1024 <= PlaybackMp4HeapLimit)
        val descriptions = validateDescriptions(leaf(Mp4Box.TYPE_stsd), video)
        val stco = stbl.getLeafBoxOfType(Mp4Box.TYPE_stco)?.data?.data
        val co64 = stbl.getLeafBoxOfType(Mp4Box.TYPE_co64)?.data?.data
        mp4Require((stco == null) != (co64 == null))
        val chunks = entries(stco ?: co64!!, if (stco != null) 4 else 8)
        mp4Require(chunks in 1..count)
        val stsc = leaf(Mp4Box.TYPE_stsc)
        val mappings = entries(stsc, 12)
        mp4Require(mappings in 1..chunks)
        var mappedSamples = 0L
        for (i in 0 until mappings.toInt()) {
            val offset = 16 + i * 12
            val first = uint(stsc, offset)
            val next = if (i + 1 < mappings) uint(stsc, offset + 12) else chunks + 1
            val perChunk = uint(stsc, offset + 4)
            mp4Require((i != 0 || first == 1L) && first in 1..chunks && next > first && next <= chunks + 1)
            mp4Require(perChunk in 1..count && uint(stsc, offset + 8) in 1..descriptions.toLong())
            mappedSamples += (next - first) * perChunk
        }
        mp4Require(mappedSamples == count)
        for (type in intArrayOf(Mp4Box.TYPE_stts, Mp4Box.TYPE_ctts)) {
            val data = stbl.getLeafBoxOfType(type)?.data?.data
            if (data == null) {
                mp4Require(type != Mp4Box.TYPE_stts)
                continue
            }
            val runs = entries(data, 8)
            mp4Require(runs in 1..count)
            var samples = 0L
            for (i in 0 until runs.toInt()) samples += uint(data, 16 + i * 8)
            mp4Require(samples == count)
        }
        stbl.getLeafBoxOfType(Mp4Box.TYPE_stss)?.data?.data?.let { data ->
            val sync = entries(data, 4)
            mp4Require(sync <= count)
            var previous = 0L
            for (i in 0 until sync.toInt()) {
                val sample = uint(data, 16 + i * 4)
                mp4Require(sample > previous && sample <= count)
                previous = sample
            }
        }
    }

    private fun entries(data: ByteArray, width: Int): Long {
        mp4Require(data.size >= 16)
        val count = uint(data, 12)
        mp4Require(count <= MaxSamples && 16 + count * width == data.size.toLong())
        return count
    }

    private fun validateDescriptions(data: ByteArray, video: Boolean): Int {
        mp4Require(data.size >= 16)
        val count = uint(data, 12)
        mp4Require(count in 1..16)
        var p = 16
        repeat(count.toInt()) {
            mp4Require(data.size - p >= 8)
            val size = uint(data, p)
            val type = int(data, p + 4)
            val fixed = if (video) 86 else 36
            mp4Require(size >= fixed && size <= data.size - p)
            mp4Require(type in if (video) VideoEntries else AudioEntries)
            // Versioned QuickTime sound sample descriptions cannot be interpreted as ISO entries.
            if (!video) mp4Require(data[p + 16].toInt() == 0 && data[p + 17].toInt() == 0)
            validateCodecChildren(data, p + fixed, p + size.toInt(), 0)
            p += size.toInt()
        }
        mp4Require(p == data.size)
        return count.toInt()
    }

    private fun validateCodecChildren(data: ByteArray, start: Int, end: Int, depth: Int) {
        mp4Require(depth <= 4)
        var p = start
        while (p < end) {
            mp4Require(++atomCount <= 4096 && end - p >= 8)
            val size = uint(data, p)
            mp4Require(size >= 8 && size <= end - p)
            val next = p + size.toInt()
            val type = int(data, p + 4)
            mp4Require(type != Mp4Box.TYPE_sinf && type != Mp4Box.TYPE_pssh)
            when (type) {
                Mp4Box.TYPE_esds -> validateEsds(data, p + 12, next)
                // These are nested box lists read by the public codec metadata parsers.
                fourcc("wave"), fourcc("sv3d"), fourcc("vexu"), fourcc("eyes") ->
                    validateCodecChildren(data, p + 8, next, depth + 1)
                fourcc("iacb") -> {
                    var cursor = p + 9
                    var value = 0L
                    var shift = 0
                    var b: Int
                    do {
                        mp4Require(cursor < next && shift <= 28)
                        b = data[cursor++].toInt() and 255
                        value = value or ((b and 127).toLong() shl shift)
                        shift += 7
                    } while (b and 128 != 0)
                    mp4Require(value <= next - cursor)
                }
            }
            p = next
        }
    }

    /** Descriptor framing only: prevent an unchecked esds allocation from its variable-size field. */
    private fun validateEsds(data: ByteArray, start: Int, end: Int) {
        var p = start
        fun byte(): Int {
            mp4Require(p < end)
            return data[p++].toInt() and 255
        }
        fun descriptor(): Int {
            byte() // tag
            var size = 0L
            var groups = 0
            var b: Int
            do {
                mp4Require(++groups <= 4)
                b = byte()
                size = (size shl 7) or (b and 127).toLong()
            } while (b and 128 != 0)
            mp4Require(size <= end - p)
            return (p + size).toInt()
        }
        descriptor()
        byte(); byte() // ES_ID
        val flags = byte()
        if (flags and 128 != 0) { byte(); byte() }
        if (flags and 64 != 0) { val size = byte(); repeat(size) { byte() } }
        if (flags and 32 != 0) { byte(); byte() }
        descriptor()
        val objectType = byte()
        if (objectType == 0x69 || objectType == 0x6b || objectType in 0xa9..0xac) return
        repeat(12) { byte() }
        descriptor()
    }

    companion object {
        // Caps both fixed-size stsz and potentially duplicated, edited table allocations.
        private const val MaxSamples = 1_000_000
        private val VideoEntries = setOf(
            "avc1", "avc3", "m1v ", "mp4v", "hvc1", "hev1", "s263", "H263", "h263",
            "vp08", "vp09", "av01", "dvav", "dva1", "dvhe", "dvh1", "apv1",
        ).map(::fourcc).toSet()
        private val AudioEntries = setOf(
            "mp4a", "ac-3", "ec-3", "ac-4", "mlpa", "dtsc", "dtse", "dtsh", "dtsl", "dtsx",
            "samr", "sawb", "lpcm", "sowt", "twos", ".mp2", ".mp3", "mha1", "mhm1", "alac",
            "alaw", "ulaw", "Opus", "fLaC", "iamf", "ipcm", "fpcm",
        ).map(::fourcc).toSet()
        private val SampleLeaves = setOf(
            Mp4Box.TYPE_stsd, Mp4Box.TYPE_stsz, Mp4Box.TYPE_stz2, Mp4Box.TYPE_stco,
            Mp4Box.TYPE_co64, Mp4Box.TYPE_stsc, Mp4Box.TYPE_stts, Mp4Box.TYPE_ctts, Mp4Box.TYPE_stss,
        )
    }
}

private fun uint(data: ByteArray, offset: Int): Long {
    mp4Require(offset >= 0 && data.size - offset >= 4)
    return ((data[offset].toLong() and 255) shl 24) or
        ((data[offset + 1].toLong() and 255) shl 16) or
        ((data[offset + 2].toLong() and 255) shl 8) or (data[offset + 3].toLong() and 255)
}
private fun int(data: ByteArray, offset: Int): Int = uint(data, offset).toInt()
private fun fourcc(value: String): Int =
    (value[0].code shl 24) or (value[1].code shl 16) or (value[2].code shl 8) or value[3].code
