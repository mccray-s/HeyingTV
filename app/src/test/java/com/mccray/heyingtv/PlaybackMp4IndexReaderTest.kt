package com.mccray.heyingtv

import androidx.annotation.OptIn
import androidx.media3.common.util.UnstableApi
import java.io.IOException
import java.nio.ByteBuffer
import org.junit.Assert.*
import org.junit.Test

@OptIn(UnstableApi::class)
class PlaybackMp4IndexReaderTest {
    @Test fun frontMoovPreservesActualAudioAndLengthPrefixedAvcSampleRanges() {
        val ftyp = atom("ftyp", text("isom"), ints(0), text("isom"))
        val preliminary = movie(0)
        val payload = ftyp.size + preliminary.size + 8L
        val file = ftyp + movie(payload) + atom("mdat", ByteArray(30))
        var requested = 0L
        val tables = readPlaybackMp4Tables(file.size.toLong()) { offset, count ->
            requested += count
            file.copyOfRange(offset.toInt(), offset.toInt() + count)
        }!!
        assertEquals(2, tables.size)
        assertEquals("video/avc", tables[0].track.format.sampleMimeType)
        assertEquals(4, tables[0].track.nalUnitLengthFieldLength)
        assertEquals("audio/mpeg", tables[1].track.format.sampleMimeType)
        for ((index, table) in tables.withIndex()) {
            val start = payload + index * 15
            assertArrayEquals(longArrayOf(start, start + 4, start + 9), table.offsets)
            assertArrayEquals(intArrayOf(4, 5, 6), table.sizes)
            assertArrayEquals(longArrayOf(0, 1_000_000, 2_000_000), table.timestampsUs)
            assertEquals(3_000_000L, table.durationUs)
        }
        assertTrue(requested <= PlaybackMp4MetadataReadLimit)
    }

    @Test fun largeValidatedMovieMetadataUsesOneBodyRequestWithoutReadingMediaPayload() {
        val padding = atom("free", ByteArray(600 * 1024))
        val preliminary = movie(0)
        val moovSize = preliminary.size + padding.size
        val payload = moovSize + 8L
        val actual = movie(payload)
        val file = atom("moov", actual.copyOfRange(8, actual.size), padding) + atom("mdat", ByteArray(30))
        val reads = mutableListOf<Pair<Long, Int>>()
        val tables = readPlaybackMp4Tables(file.size.toLong()) { offset, count ->
            reads += offset to count
            assertTrue(offset + count <= moovSize || offset == moovSize.toLong() && count == 8)
            file.copyOfRange(offset.toInt(), offset.toInt() + count)
        }!!
        assertEquals(payload, tables[0].offsets[0])
        assertEquals(listOf(0L to 8, moovSize.toLong() to 8, 8L to (moovSize - 8)), reads)
    }

    @Test fun compactMetadataCannotAuthorizeExcessiveParserAndCoverageHeap() {
        // Both tables are structurally valid and below the per-track sample-count ceiling.
        // Their combined parser/edit/coverage allocation, not their tiny stsz, exceeds the cap.
        val sizes = atom("stsz", ints(0, 1, 300_000))
        val mapping = atom("stsc", ints(0, 1, 1, 300_000, 1))
        fun metadata(payload: Long) = movie(payload, sizes = sizes, stsc = mapping, sampleCount = 300_000)
        val header = metadata(0)
        val file = metadata(header.size + 8L) + atom("mdat", ByteArray(600_000))
        assertNull(read(file))
    }

    @Test fun tailMoovSkipsMultiGigabyteMdatWithExtendedHeader() {
        val mdatSize = 5L * 1024 * 1024 * 1024
        val moov = movie(16)
        val header = ints(1) + text("mdat") + longs(mdatSize)
        val reads = mutableListOf<Pair<Long, Int>>()
        val tables = readPlaybackMp4Tables(mdatSize + moov.size) { offset, count ->
            reads += offset to count
            when {
                offset < 16 -> header.copyOfRange(offset.toInt(), offset.toInt() + count)
                offset >= mdatSize -> moov.copyOfRange((offset - mdatSize).toInt(), (offset - mdatSize).toInt() + count)
                else -> error("Reader requested media payload")
            }
        }!!
        assertEquals(2, tables.size)
        assertEquals(16L, tables[0].offsets[0])
        assertTrue(reads.all { (offset, _) -> offset < 16 || offset >= mdatSize })
        assertTrue(reads.sumOf { it.second.toLong() } <= PlaybackMp4MetadataReadLimit)
    }

    @Test fun oversizedMoovIsRejectedFromItsHeaderWithoutBulkRead() {
        val size = PlaybackMp4MetadataReadLimit + 8
        var requested = 0
        assertNull(readPlaybackMp4Tables(size) { offset, count ->
            assertEquals(0L, offset)
            assertEquals(8, count)
            requested += count
            ints(size.toInt()) + text("moov")
        })
        assertEquals(8, requested)
    }

    @Test fun framingBytesAreIncludedInTheSharedMetadataBudget() {
        val movieSize = PlaybackMp4MetadataReadLimit
        var requested = 0L
        assertNull(readPlaybackMp4Tables(movieSize + 8) { offset, count ->
            requested += count
            assertEquals(8, count)
            when (offset) {
                0L -> ints(movieSize.toInt()) + text("moov")
                movieSize -> atom("free")
                else -> error("Over-budget moov body must not be requested")
            }
        })
        assertEquals(16L, requested)
    }

    @Test fun invalidDeclaredTopLevelSizesNeverRequestTheirPayloads() {
        val cases = listOf(
            ints(4) + text("moov"),
            ints(100) + text("moov"),
            ints(1) + text("moov") + longs(7),
            ints(1) + text("moov") + longs(Long.MIN_VALUE),
            ints(1) + text("moov"),
        )
        for (file in cases) {
            var requested = 0
            assertNull(readPlaybackMp4Tables(file.size.toLong()) { offset, count ->
                requested += count
                assertTrue(count <= 8)
                file.copyOfRange(offset.toInt(), offset.toInt() + count)
            })
            assertTrue(requested <= 16)
        }
    }

    @Test fun malformedChildSizesAndDuplicateTablesAreNotPassedToParser() {
        assertNull(read(atom("moov", ints(Int.MAX_VALUE), text("trak"))))
        assertNull(read(atom("moov", atom("mvhd", ByteArray(100)), atom("mvhd", ByteArray(100)))))
        assertNull(read(movie(8, extraSampleLeaf = atom("stsz", ints(0, 0, 3, 4, 5, 6))) + atom("mdat", ByteArray(30))))
    }

    @Test fun hugeFixedAndCompactSampleCountsAreRefusedBeforeParserAllocations() {
        for (sizes in listOf(
            atom("stsz", ints(0, 1, Int.MAX_VALUE)),
            atom("stz2", ints(0, 8, Int.MAX_VALUE)),
            atom("stz2", ints(0, 3, 3), byteArrayOf(0)),
        )) {
            assertNull(read(movie(8, sizes = sizes) + atom("mdat", ByteArray(30))))
        }
    }

    @Test fun compactFourBitSizesUseActualSampleOffsets() {
        val compact = atom("stz2", ints(0, 4, 3), byteArrayOf(0x45, 0x60))
        val moov = movie(8, sizes = compact)
        val tables = read(moov + atom("mdat", ByteArray(30)))!!
        assertArrayEquals(intArrayOf(4, 5, 6), tables[0].sizes)
        assertArrayEquals(longArrayOf(8, 12, 17), tables[0].offsets)
    }

    @Test fun badSampleRangesAndInconsistentChunkMappingsAreRejected() {
        assertNull(read(movie(Long.MAX_VALUE) + atom("mdat", ByteArray(30))))
        assertNull(read(movie(8, stsc = atom("stsc", ints(0, 1, 1, 2, 1))) + atom("mdat", ByteArray(30))))
        assertNull(read(movie(8, stsc = atom("stsc", ints(0, 1, 1, 3, 2))) + atom("mdat", ByteArray(30))))
    }

    @Test fun quickTimeFragmentedAndEncryptedFilesRemainUnsupported() {
        val moov = movie(8)
        assertNull(read(atom("ftyp", text("qt  "), ints(0)) + moov))
        assertNull(read(moov + atom("ftyp", text("isom"), ints(0), text("qt  "))))
        assertNull(read(moov + atom("moof")))
        assertNull(read(atom("moov", atom("mvex"))))
        assertNull(read(atom("pssh") + moov))
        assertNull(read(movie(8, encrypted = true)))
    }

    @Test fun maliciousCodecDescriptorSizesAreRefusedWithoutAllocatingDeclaredSize() {
        // ES_ID=1, no flags, then decoder config whose size claims 256 MiB.
        val esds = atom("esds", ints(0), byteArrayOf(3, 8, 0, 1, 0, 4, 0xff.toByte(), 0xff.toByte(), 0xff.toByte(), 0x7f))
        assertNull(read(movie(8, audioConfig = esds)))
        val brokenChild = ints(Int.MAX_VALUE) + text("avcC")
        assertNull(read(movie(8, videoConfig = brokenChild)))
    }

    @Test fun excessiveFramingIsBoundedEvenForTinyAtoms() {
        val free = atom("free")
        var calls = 0
        assertNull(readPlaybackMp4Tables(8L * 5000) { _, count ->
            calls++
            assertEquals(8, count)
            free
        })
        assertTrue(calls <= 64)
    }

    @Test fun ioFailurePropagatesUnchangedForCallerBackoff() {
        val failure = IOException("test transport unavailable")
        try {
            readPlaybackMp4Tables(100) { _, _ -> throw failure }
            fail("Expected IOException")
        } catch (actual: IOException) {
            assertSame(failure, actual)
        }
        val moov = movie(8)
        try {
            readPlaybackMp4Tables(moov.size.toLong()) { offset, count ->
                if (offset > 0) throw failure
                moov.copyOfRange(0, count)
            }
            fail("Expected bulk-read IOException")
        } catch (actual: IOException) {
            assertSame(failure, actual)
        }
    }

    private fun read(file: ByteArray) = readPlaybackMp4Tables(file.size.toLong()) { offset, count ->
        file.copyOfRange(offset.toInt(), offset.toInt() + count)
    }

    private fun movie(
        payload: Long,
        sizes: ByteArray = atom("stsz", ints(0, 0, 3, 4, 5, 6)),
        stsc: ByteArray = atom("stsc", ints(0, 1, 1, 3, 1)),
        extraSampleLeaf: ByteArray = byteArrayOf(),
        encrypted: Boolean = false,
        audioConfig: ByteArray = byteArrayOf(),
        videoConfig: ByteArray = atom("avcC", byteArrayOf(1, 66, 0, 30, 0xff.toByte(), 0xe0.toByte(), 0)),
        sampleCount: Int = 3,
    ): ByteArray {
        fun track(video: Boolean): ByteArray {
            val tkhd = ByteBuffer.allocate(84).apply {
                position(12); putInt(if (video) 1 else 2)
                position(20); putInt(3000)
                position(40); putInt(65536)
                position(56); putInt(65536)
                position(72); putInt(0x40000000)
                putInt(16 shl 16); putInt(16 shl 16)
            }.array()
            val mdhd = ByteBuffer.allocate(24).apply {
                // The fixture tests sample layout, not Android's normalization of language tags.
                position(12); putInt(1000); putInt(3000)
            }.array()
            val entry = if (video) {
                val fields = ByteBuffer.allocate(78).apply {
                    position(6); putShort(1)
                    position(24); putShort(16); putShort(16)
                }.array()
                // avc3 permits parameter sets in-band; a 4-byte NAL length is still explicit.
                atom(if (encrypted) "encv" else "avc3", fields, videoConfig)
            } else {
                val fields = ByteBuffer.allocate(28).apply {
                    position(6); putShort(1)
                    position(16); putShort(2); putShort(16)
                    position(24); putInt(48000 shl 16)
                }.array()
                atom(".mp3", fields, audioConfig)
            }
            val sampleTable = atom("stbl",
                atom("stsd", ints(0, 1), entry), sizes, stsc,
                atom("co64", ints(0, 1), longs(payload + if (video) 0 else 15)),
                atom("stts", ints(0, 1, sampleCount, 1000)), extraSampleLeaf,
            )
            return atom("trak", atom("tkhd", tkhd), atom("mdia", atom("mdhd", mdhd),
                atom("hdlr", ints(0, 0), text(if (video) "vide" else "soun")), atom("minf", sampleTable)))
        }
        return atom("moov", atom("mvhd", ints(0, 0, 0, 1000, 3000)), track(true), track(false))
    }

    private fun atom(type: String, vararg payload: ByteArray): ByteArray {
        val size = 8 + payload.sumOf { it.size }
        return ByteBuffer.allocate(size).apply {
            putInt(size); put(text(type)); payload.forEach { put(it) }
        }.array()
    }
    private fun ints(vararg values: Int): ByteArray = ByteBuffer.allocate(values.size * 4).apply {
        values.forEach { putInt(it) }
    }.array()
    private fun longs(vararg values: Long): ByteArray = ByteBuffer.allocate(values.size * 8).apply {
        values.forEach { putLong(it) }
    }.array()
    private fun text(value: String) = value.toByteArray(Charsets.US_ASCII)
}
