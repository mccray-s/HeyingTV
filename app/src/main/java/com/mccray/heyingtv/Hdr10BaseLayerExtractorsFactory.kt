package com.mccray.heyingtv

import android.net.Uri
import androidx.media3.common.C
import androidx.media3.common.DataReader
import androidx.media3.common.Format
import androidx.media3.common.ParserException
import androidx.media3.common.util.ParsableByteArray
import androidx.media3.common.util.UnstableApi
import androidx.media3.extractor.DefaultExtractorsFactory
import androidx.media3.extractor.Extractor
import androidx.media3.extractor.ExtractorOutput
import androidx.media3.extractor.ExtractorsFactory
import androidx.media3.extractor.TrackOutput
import androidx.media3.extractor.mkv.MatroskaExtractor
import androidx.media3.extractor.mp4.FragmentedMp4Extractor
import androidx.media3.extractor.mp4.Mp4Extractor
import androidx.media3.extractor.text.SubtitleParser
import java.io.EOFException

// Bound temporary storage before allocating from untrusted container sizes.
private const val MAX_BUFFERED_VIDEO_BYTES = 32 * 1024 * 1024

/** Used only by the explicitly selected local HDR10 retry, never by HLS extraction. */
@UnstableApi
internal class Hdr10BaseLayerExtractorsFactory(
    private val delegate: ExtractorsFactory = DefaultExtractorsFactory(),
    private val onBaseLayerOutput: () -> Unit = {},
) : ExtractorsFactory {
    override fun createExtractors(): Array<Extractor> = wrap(delegate.createExtractors())

    override fun createExtractors(uri: Uri, responseHeaders: Map<String, List<String>>): Array<Extractor> =
        wrap(delegate.createExtractors(uri, responseHeaders))

    @Suppress("DEPRECATION", "OVERRIDE_DEPRECATION")
    override fun experimentalSetTextTrackTranscodingEnabled(enabled: Boolean): ExtractorsFactory {
        delegate.experimentalSetTextTrackTranscodingEnabled(enabled)
        return this
    }

    override fun setSubtitleParserFactory(factory: SubtitleParser.Factory): ExtractorsFactory {
        delegate.setSubtitleParserFactory(factory)
        return this
    }

    override fun experimentalSetCodecsToParseWithinGopSampleDependencies(codecs: Int): ExtractorsFactory {
        delegate.experimentalSetCodecsToParseWithinGopSampleDependencies(codecs)
        return this
    }

    private fun wrap(extractors: Array<Extractor>): Array<Extractor> {
        for (index in extractors.indices) {
            val extractor = extractors[index]
            when (extractor.underlyingImplementation) {
                is MatroskaExtractor, is Mp4Extractor, is FragmentedMp4Extractor ->
                    extractors[index] = Hdr10BaseLayerExtractor(extractor, onBaseLayerOutput)
            }
        }
        return extractors
    }
}

@UnstableApi
private class Hdr10BaseLayerExtractor(
    private val delegate: Extractor,
    private val onBaseLayerOutput: () -> Unit,
) : Extractor by delegate {
    private val tracks = mutableMapOf<Int, Hdr10BaseLayerTrackOutput>()

    override fun init(output: ExtractorOutput) {
        delegate.init(object : ExtractorOutput by output {
            override fun track(id: Int, type: Int): TrackOutput {
                if (type != C.TRACK_TYPE_VIDEO) return output.track(id, type)
                return tracks.getOrPut(id) {
                    Hdr10BaseLayerTrackOutput(output.track(id, type), onBaseLayerOutput)
                }
            }
        })
    }

    override fun seek(position: Long, timeUs: Long) {
        for (track in tracks.values) track.resetSampleData()
        delegate.seek(position, timeUs)
    }

    override fun release() {
        for (track in tracks.values) track.resetSampleData()
        delegate.release()
    }
}

/** Buffers only adapted video. Byte positions and part runs remain in extractor coordinates. */
@UnstableApi
internal class Hdr10BaseLayerTrackOutput(
    private val delegate: TrackOutput,
    private val onBaseLayerOutput: () -> Unit = {},
) : TrackOutput by delegate {
    private var adapted = false
    private var bytes = ByteArray(0)
    private var length = 0
    private var consumed = 0
    private var partEnds = IntArray(0)
    private var partTypes = IntArray(0)
    private var partCount = 0
    private val sample = ParsableByteArray()

    override fun format(format: Format) {
        resetSampleData()
        val replacement = hdr10FallbackFormat(format)
        adapted = replacement != null
        if (replacement != null) onBaseLayerOutput()
        delegate.format(replacement ?: format)
    }

    fun resetSampleData() {
        length = 0
        consumed = 0
        partCount = 0
    }

    override fun sampleData(input: DataReader, length: Int, allowEndOfInput: Boolean): Int =
        sampleData(input, length, allowEndOfInput, TrackOutput.SAMPLE_DATA_PART_MAIN)

    override fun sampleData(data: ParsableByteArray, length: Int) =
        sampleData(data, length, TrackOutput.SAMPLE_DATA_PART_MAIN)

    override fun sampleData(input: DataReader, length: Int, allowEndOfInput: Boolean, sampleDataPart: Int): Int {
        if (!adapted) return delegate.sampleData(input, length, allowEndOfInput, sampleDataPart)
        prepareAppend(length, sampleDataPart)
        if (length == 0) return 0
        val read = input.read(bytes, this.length, length)
        if (read == C.RESULT_END_OF_INPUT) {
            if (!allowEndOfInput) throw EOFException()
            return C.RESULT_END_OF_INPUT
        }
        recordAppend(read, sampleDataPart)
        return read
    }

    override fun sampleData(data: ParsableByteArray, length: Int, sampleDataPart: Int) {
        if (!adapted) {
            delegate.sampleData(data, length, sampleDataPart)
            return
        }
        if (length > data.bytesLeft()) invalidSample()
        prepareAppend(length, sampleDataPart)
        data.readBytes(bytes, this.length, length)
        recordAppend(length, sampleDataPart)
    }

    override fun sampleMetadata(timeUs: Long, flags: Int, size: Int, offset: Int, cryptoData: TrackOutput.CryptoData?) {
        if (!adapted) {
            delegate.sampleMetadata(timeUs, flags, size, offset, cryptoData)
            return
        }
        if (cryptoData != null || flags and C.BUFFER_FLAG_ENCRYPTED != 0) unsupportedEncryption()
        if (size <= 0 || offset < 0 || offset > length - consumed || size != length - consumed - offset) {
            invalidSample()
        }
        val end = length - offset
        var mainFrom = -1
        var mainTo = -1
        var prefixSize = 0
        var suffix = false
        var runFrom = 0
        for (index in 0 until partCount) {
            val runTo = partEnds[index]
            val from = maxOf(runFrom, consumed)
            val to = minOf(runTo, end)
            runFrom = runTo
            if (from >= to) continue
            when (partTypes[index]) {
                TrackOutput.SAMPLE_DATA_PART_MAIN -> {
                    if (suffix) invalidSample()
                    if (mainFrom < 0) mainFrom = from
                    mainTo = to
                }
                TrackOutput.SAMPLE_DATA_PART_SUPPLEMENTAL -> {
                    if (mainFrom < 0) prefixSize += to - from else suffix = true
                }
                else -> unsupportedEncryption()
            }
        }
        val hasSupplemental = flags and C.BUFFER_FLAG_HAS_SUPPLEMENTAL_DATA != 0
        // Matroska's four-byte supplemental prefix describes the pre-Annex-B input size,
        // which can differ from the emitted size when NAL length fields are not four bytes.
        if (mainFrom < 0 || (hasSupplemental && prefixSize != 4) ||
            (!hasSupplemental && (prefixSize != 0 || suffix))) invalidSample()
        val retained = stripDolbyVisionNalUnits(bytes, mainFrom, mainTo) ?: invalidSample()
        if (retained > 0) {
            sample.reset(bytes, mainFrom + retained)
            sample.position = mainFrom
            delegate.sampleData(sample, retained, TrackOutput.SAMPLE_DATA_PART_MAIN)
            // Future laced samples remain here, not in the downstream queue.
            delegate.sampleMetadata(timeUs, flags and C.BUFFER_FLAG_HAS_SUPPLEMENTAL_DATA.inv(), retained, 0, null)
        }
        consumed = end
        if (consumed == length) resetSampleData()
    }

    private fun prepareAppend(size: Int, part: Int) {
        if (part == TrackOutput.SAMPLE_DATA_PART_ENCRYPTION) unsupportedEncryption()
        if (part != TrackOutput.SAMPLE_DATA_PART_MAIN && part != TrackOutput.SAMPLE_DATA_PART_SUPPLEMENTAL) {
            invalidSample()
        }
        if (size < 0 || size > MAX_BUFFERED_VIDEO_BYTES - (length - consumed)) invalidSample()
        if (size <= bytes.size - length) return
        // Reclaim committed prefixes only when capacity is needed, not per laced sample.
        if (consumed > 0) {
            bytes.copyInto(bytes, 0, consumed, length)
            var kept = 0
            for (index in 0 until partCount) {
                if (partEnds[index] > consumed) {
                    partEnds[kept] = partEnds[index] - consumed
                    partTypes[kept++] = partTypes[index]
                }
            }
            partCount = kept
            length -= consumed
            consumed = 0
        }
        val required = length + size
        if (required > bytes.size) {
            val grown = maxOf(4096, bytes.size * 2).coerceAtMost(MAX_BUFFERED_VIDEO_BYTES)
            bytes = bytes.copyOf(maxOf(required, grown))
        }
    }

    private fun recordAppend(size: Int, part: Int) {
        if (size == 0) return
        length += size
        if (partCount > 0 && partTypes[partCount - 1] == part) {
            partEnds[partCount - 1] = length
            return
        }
        if (partCount == partEnds.size) {
            val capacity = maxOf(8, partCount * 2)
            partEnds = partEnds.copyOf(capacity)
            partTypes = partTypes.copyOf(capacity)
        }
        partEnds[partCount] = length
        partTypes[partCount++] = part
    }

    private fun invalidSample(): Nothing =
        throw ParserException.createForMalformedContainer("Invalid HDR10 base-layer sample layout", null)

    private fun unsupportedEncryption(): Nothing =
        throw ParserException.createForUnsupportedContainerFeature("Encrypted HDR10 base-layer samples are unsupported")
}
