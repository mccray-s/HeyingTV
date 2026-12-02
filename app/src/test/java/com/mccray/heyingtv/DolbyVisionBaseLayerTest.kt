@file:androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)

package com.mccray.heyingtv

import androidx.media3.common.C
import androidx.media3.common.ColorInfo
import androidx.media3.common.DataReader
import androidx.media3.common.DrmInitData
import androidx.media3.common.Format
import androidx.media3.common.MimeTypes
import androidx.media3.common.ParserException
import androidx.media3.common.util.ParsableByteArray
import androidx.media3.extractor.TrackOutput
import java.io.ByteArrayOutputStream
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertThrows
import org.junit.Test

class DolbyVisionBaseLayerTest {
    @Test
    fun profile7RetainsVerifiedHdr10CsdAndStaticMetadata() {
        val hdrStaticInfo = byteArrayOf(0, 1, 2, 3, 4)
        val csd = vps + hdrSps + pps
        val original = format(csd).buildUpon()
            .setId("video-track")
            .setFrameRate(23.976f)
            .setSubsampleOffsetUs(123456L)
            .setColorInfo(ColorInfo.Builder().setHdrStaticInfo(hdrStaticInfo).build())
            .build()
        val converted = requireNotNull(hdr10FallbackFormat(original))
        assertEquals(MimeTypes.VIDEO_H265, converted.sampleMimeType)
        assertNull(converted.codecs)
        assertEquals(3840, converted.width)
        assertEquals(2160, converted.height)
        assertEquals(C.COLOR_SPACE_BT2020, converted.colorInfo!!.colorSpace)
        assertEquals(C.COLOR_TRANSFER_ST2084, converted.colorInfo!!.colorTransfer)
        assertEquals(C.COLOR_RANGE_LIMITED, converted.colorInfo!!.colorRange)
        assertEquals(10, converted.colorInfo!!.lumaBitdepth)
        assertEquals(10, converted.colorInfo!!.chromaBitdepth)
        assertArrayEquals(hdrStaticInfo, converted.colorInfo!!.hdrStaticInfo)
        assertEquals(original.id, converted.id)
        assertEquals(original.frameRate, converted.frameRate, 0f)
        assertEquals(original.subsampleOffsetUs, converted.subsampleOffsetUs)
        assertSame(csd, converted.initializationData.single())
        assertEquals(MimeTypes.VIDEO_DOLBY_VISION, original.sampleMimeType)
    }

    @Test
    fun bothProfile7CodecEntriesWorkWithoutInventingStaticHdrMetadata() {
        for (codec in listOf("dvhe.07.06", "dvh1.07.06")) {
            val converted = requireNotNull(hdr10FallbackFormat(format(vps + hdrSps + pps, codec)))
            assertNull(converted.colorInfo!!.hdrStaticInfo)
        }
    }

    @Test
    fun rejectsOtherProfilesMimeTypesAndEncryptedContent() {
        for (codec in listOf("dvhe.05.06", "dvh1.08.06", "dvhe.08.06", "hvc1.2.4.L153.B0", "dvhe.7.6")) {
            assertNull(hdr10FallbackFormat(format(vps + hdrSps + pps, codec)))
        }
        val original = format(vps + hdrSps + pps)
        assertNull(hdr10FallbackFormat(original.buildUpon().setCodecs(null).build()))
        assertNull(hdr10FallbackFormat(original.buildUpon().setSampleMimeType(MimeTypes.VIDEO_H265).build()))
        assertNull(hdr10FallbackFormat(original.buildUpon().setCryptoType(C.CRYPTO_TYPE_FRAMEWORK).build()))
        assertNull(hdr10FallbackFormat(original.buildUpon().setDrmInitData(DrmInitData(emptyList())).build()))
    }

    @Test
    fun rejectsIncompleteMalformedOrNonHdr10Initialization() {
        for (csd in listOf(byteArrayOf(), vps + pps, hdrSps + pps, vps + hdrSps,
            vps + hdrSps.copyOf(12) + pps, vps + nal(33, payload = byteArrayOf(0)) + pps,
            vps + rewriteSpsBits(339, 8, 1) + pps, // BT.709 transfer, not PQ.
            vps + rewriteSpsBits(331, 8, 1) + pps, // BT.709 primaries, not BT.2020.
            vps + rewriteSpsBits(155, 3, 2) + pps, // 9-bit luma.
            vps + rewriteSpsBits(158, 3, 2) + pps, // 9-bit chroma.
            vps + nal(33, layer = 1, payload = hdrSps.copyOfRange(6, hdrSps.size)) + pps)) {
            assertNull(hdr10FallbackFormat(format(csd)))
        }
        assertNull(hdr10FallbackFormat(format(vps + hdrSps + pps).buildUpon().setInitializationData(emptyList()).build()))
        // A container's HDR claim cannot substitute for a missing or SDR SPS.
        val sdr = format(vps + rewriteSpsBits(339, 8, 1) + pps).buildUpon()
            .setColorInfo(ColorInfo.Builder().setColorSpace(C.COLOR_SPACE_BT2020)
                .setColorTransfer(C.COLOR_TRANSFER_ST2084).build()).build()
        assertNull(hdr10FallbackFormat(sdr))
    }

    @Test
    fun checksVisibleDimensionsAndUsesSpsColorRange() {
        val original = format(vps + hdrSps + pps)
        assertNull(hdr10FallbackFormat(original.buildUpon().setWidth(1920).build()))
        assertNull(hdr10FallbackFormat(original.buildUpon().setHeight(1080).build()))
        val unknownDimensions = original.buildUpon().setWidth(Format.NO_VALUE).setHeight(Format.NO_VALUE).build()
        val converted = requireNotNull(hdr10FallbackFormat(unknownDimensions))
        assertEquals(3840, converted.width)
        assertEquals(2160, converted.height)
        val fullRange = requireNotNull(hdr10FallbackFormat(format(vps + rewriteSpsBits(329, 1, 1) + pps)))
        assertEquals(C.COLOR_RANGE_FULL, fullRange.colorInfo!!.colorRange)
    }

    @Test
    fun filtersCsdAcrossBuffersWithoutMutatingSource() {
        val first = vps + nal(62)
        val second = hdrSps + nal(33, layer = 1) + nal(63) + pps + nal(39)
        val beforeFirst = first.clone()
        val beforeSecond = second.clone()
        val original = format(first).buildUpon().setInitializationData(listOf(first, second, nal(62))).build()
        val converted = requireNotNull(hdr10FallbackFormat(original))
        assertEquals(2, converted.initializationData.size)
        assertArrayEquals(vps, converted.initializationData[0])
        assertArrayEquals(hdrSps + pps + nal(39), converted.initializationData[1])
        assertArrayEquals(beforeFirst, first)
        assertArrayEquals(beforeSecond, second)
    }

    @Test
    fun compactsMixedStartCodesAndKeepsPayloadPrefixAndSuffixUntouched() {
        val prefix = byteArrayOf(91, 92, 93)
        val suffix = byteArrayOf(94, 95, 96)
        val aud = nal(35, threeBytePrefix = true)
        val slice = nal(19, payload = byteArrayOf(11, 0, 0, 3, 1, 12))
        val sei = nal(39, threeBytePrefix = true, payload = byteArrayOf(17, 18, 19))
        val sample = nal(62) + aud + nal(63, threeBytePrefix = true) +
            nal(20, layer = 1) + slice + nal(1, layer = 32) + sei
        val data = prefix + sample + suffix
        val retained = requireNotNull(stripDolbyVisionNalUnits(data, prefix.size, prefix.size + sample.size))
        assertEquals(aud.size + slice.size + sei.size, retained)
        assertArrayEquals(aud + slice + sei, data.copyOfRange(prefix.size, prefix.size + retained))
        assertArrayEquals(prefix, data.copyOfRange(0, prefix.size))
        assertArrayEquals(suffix, data.copyOfRange(prefix.size + sample.size, data.size))
    }

    @Test
    fun allDiscardedReturnsZeroAndOrdinaryHevcIsUnchanged() {
        val discarded = nal(62) + nal(63) + nal(1, layer = 1)
        assertEquals(0, stripDolbyVisionNalUnits(discarded, 0, discarded.size))
        val retained = nal(35) + nal(1) + nal(40)
        val original = retained.clone()
        assertEquals(retained.size, stripDolbyVisionNalUnits(retained, 0, retained.size))
        assertArrayEquals(original, retained)
    }

    @Test
    fun malformedSamplesReturnNullWithoutPartialCompaction() {
        val malformed = listOf(
            byteArrayOf(), byteArrayOf(0, 0, 1), byteArrayOf(0, 0, 0, 1, 2),
            byteArrayOf(0, 0, 0, 3, 2, 1, 4), // Length-prefixed, not Annex B.
            nal(1).also { it[4] = 0x80.toByte() }, // forbidden_zero_bit.
            nal(1).also { it[5] = 0 }, // nuh_temporal_id_plus1 is zero.
            nal(62) + nal(1) + byteArrayOf(0, 0, 1),
            nal(62) + byteArrayOf(0, 0, 1, 2, 1), // Header but no RBSP.
        )
        for (data in malformed) {
            val before = data.clone()
            assertNull(stripDolbyVisionNalUnits(data, 0, data.size))
            assertArrayEquals(before, data)
        }
        val data = nal(1)
        for ((from, to) in listOf(-1 to data.size, 0 to data.size + 1, 4 to 3,
            0 to 0, Int.MIN_VALUE to Int.MAX_VALUE)) {
            assertNull(stripDolbyVisionNalUnits(data, from, to))
        }
    }

    @Test
    fun preservesLacedFramesAndTimestampsWhileRemovingSupplementalAndEnhancementData() {
        val output = CaptureTrack()
        val adapter = Hdr10BaseLayerTrackOutput(output)
        adapter.format(format(vps + hdrSps + pps))

        val key = nal(19)
        val delta = nal(1)
        val rpu = nal(62)
        val enhancement = nal(63)
        val supplementalPrefix = byteArrayOf(0, 0, 0, 4)
        val supplementalSuffix = byteArrayOf(5, 6, 7)
        fun append(data: ByteArray, part: Int = TrackOutput.SAMPLE_DATA_PART_MAIN) =
            adapter.sampleData(ParsableByteArray(data), data.size, part)
        append(supplementalPrefix, TrackOutput.SAMPLE_DATA_PART_SUPPLEMENTAL)
        val firstSize = supplementalPrefix.size + key.size + rpu.size
        append(key + rpu)
        val secondSize = delta.size + enhancement.size + supplementalPrefix.size + supplementalSuffix.size
        append(supplementalPrefix, TrackOutput.SAMPLE_DATA_PART_SUPPLEMENTAL)
        append(delta + enhancement)
        append(supplementalSuffix, TrackOutput.SAMPLE_DATA_PART_SUPPLEMENTAL)
        val supplemental = C.BUFFER_FLAG_HAS_SUPPLEMENTAL_DATA
        adapter.sampleMetadata(100L, C.BUFFER_FLAG_KEY_FRAME or supplemental, firstSize, secondSize, null)
        adapter.sampleMetadata(200L, supplemental, secondSize, 0, null)

        assertEquals(listOf(100L to C.BUFFER_FLAG_KEY_FRAME, 200L to 0), output.points)
        assertArrayEquals(key, output.payloads[0])
        assertArrayEquals(delta, output.payloads[1])
    }

    @Test
    fun seekingClearsPartialBytesAndAnEnhancementOnlySampleDoesNotEmitAFrame() {
        val output = CaptureTrack()
        val adapter = Hdr10BaseLayerTrackOutput(output)
        adapter.format(format(vps + hdrSps + pps))
        adapter.sampleData(ParsableByteArray(byteArrayOf(0, 0)), 2)
        adapter.resetSampleData()
        val rpu = nal(62)
        adapter.sampleData(ParsableByteArray(rpu), rpu.size)
        adapter.sampleMetadata(80L, 0, rpu.size, 0, null)
        val next = nal(19)
        adapter.sampleData(ParsableByteArray(next), next.size)
        adapter.sampleMetadata(100L, C.BUFFER_FLAG_KEY_FRAME, next.size, 0, null)

        assertEquals(listOf(100L to C.BUFFER_FLAG_KEY_FRAME), output.points)
        assertArrayEquals(next, output.payloads.single())
    }

    @Test
    fun rejectsOversizedContainerSampleBeforeReadingOrAllocatingIt() {
        val adapter = Hdr10BaseLayerTrackOutput(CaptureTrack())
        adapter.format(format(vps + hdrSps + pps))
        val unreadable = DataReader { _, _, _ -> error("oversized sample must not be read") }
        assertThrows(ParserException::class.java) {
            adapter.sampleData(unreadable, Int.MAX_VALUE, false)
        }
    }

    private class CaptureTrack : TrackOutput {
        val payloads = mutableListOf<ByteArray>()
        val points = mutableListOf<Pair<Long, Int>>()
        private val pending = ByteArrayOutputStream()

        override fun format(format: Format) = Unit

        override fun sampleData(input: DataReader, length: Int, allowEndOfInput: Boolean, sampleDataPart: Int): Int =
            error("Expected normalized buffered video samples")

        override fun sampleData(data: ParsableByteArray, length: Int, sampleDataPart: Int) {
            val buffer = ByteArray(length)
            data.readBytes(buffer, 0, length)
            pending.write(buffer)
        }

        override fun sampleMetadata(timeUs: Long, flags: Int, size: Int, offset: Int, cryptoData: TrackOutput.CryptoData?) {
            check(offset == 0 && size == pending.size())
            points += timeUs to flags
            payloads += pending.toByteArray()
            pending.reset()
        }
    }

    private fun format(csd: ByteArray, codec: String = "dvhe.07.06"): Format = Format.Builder()
        .setSampleMimeType(MimeTypes.VIDEO_DOLBY_VISION)
        .setCodecs(codec)
        .setWidth(3840).setHeight(2160)
        .setInitializationData(listOf(csd)).build()

    private fun nal(type: Int, layer: Int = 0, threeBytePrefix: Boolean = false,
        payload: ByteArray = byteArrayOf(0x55, 0x66)): ByteArray =
        (if (threeBytePrefix) byteArrayOf(0, 0, 1) else byteArrayOf(0, 0, 0, 1)) +
            byteArrayOf(((type shl 1) or (layer ushr 5)).toByte(), (((layer and 31) shl 3) or 1).toByte()) + payload

    // Public Media3 NalUnitUtilTest exoghi_10316 regression fixture, not private media.
    // 3840x2160 Main10, BT.2020/PQ, limited range. Payload starts after the NAL header.
    private val spsPayload = hex("01022000000300900000030000030096a001e020021c4d9e5792429185164aaacb9b9ebce40977eb9978f016a1220136c2000007d20000bb81f455ef7e00e3801c7801c70038f1")
    private val hdrSps = nal(33, payload = spsPayload)
    // Public Media3 NalUnitUtilTest / HevcConfigTest parameter-set fixtures.
    private val vps = byteArrayOf(0, 0, 0, 1) + hex("40010c01ffff222000000300b000000300000300992c09")
    private val pps = byteArrayOf(0, 0, 1) + hex("4401c0e30f08b06030180c730840")

    /** Change a known syntax field in the real SPS, maintaining emulation-prevention escaping. */
    private fun rewriteSpsBits(offset: Int, length: Int, value: Int): ByteArray {
        val rbsp = ArrayList<Byte>()
        var zeros = 0
        for (byte in spsPayload) {
            if (zeros == 2 && byte == 3.toByte()) {
                zeros = 0
                continue
            }
            rbsp.add(byte)
            zeros = if (byte == 0.toByte()) zeros + 1 else 0
        }
        for (bit in 0 until length) {
            val index = offset + bit
            val mask = 1 shl (7 - index % 8)
            rbsp[index / 8] = ((rbsp[index / 8].toInt() and mask.inv()) or
                (((value ushr (length - bit - 1)) and 1) * mask)).toByte()
        }
        val escaped = ArrayList<Byte>()
        zeros = 0
        for (byte in rbsp) {
            if (zeros == 2 && (byte.toInt() and 0xff) <= 3) {
                escaped.add(3)
                zeros = 0
            }
            escaped.add(byte)
            zeros = if (byte == 0.toByte()) zeros + 1 else 0
        }
        return nal(33, payload = escaped.toByteArray())
    }

    private fun hex(text: String): ByteArray = ByteArray(text.length / 2) {
        text.substring(it * 2, it * 2 + 2).toInt(16).toByte()
    }
}
