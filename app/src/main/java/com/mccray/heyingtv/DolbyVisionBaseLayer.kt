@file:androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)

package com.mccray.heyingtv

import androidx.media3.common.C
import androidx.media3.common.ColorInfo
import androidx.media3.common.Format
import androidx.media3.common.MimeTypes
import androidx.media3.container.NalUnitUtil

/** Only profile 7 with a verified HDR10 base layer can take this local, lossless path. */
internal fun hdr10FallbackFormat(format: Format): Format? {
    if (format.sampleMimeType != MimeTypes.VIDEO_DOLBY_VISION || format.drmInitData != null ||
        format.cryptoType != C.CRYPTO_TYPE_NONE ||
        !(format.codecs?.startsWith("dvhe.07.") == true || format.codecs?.startsWith("dvh1.07.") == true)
    ) return null

    var hasVps = false
    var hasPps = false
    var baseSps: NalUnitUtil.H265SpsData? = null
    val initializationData = ArrayList<ByteArray>(format.initializationData.size)
    for (data in format.initializationData) {
        var validSps = true
        val valid = visitAnnexBNals(data, 0, data.size) { _, header, limit ->
            if (keepBaseLayerNal(data, header)) {
                when ((data[header].toInt() and 0x7e) ushr 1) {
                    32 -> hasVps = true
                    34 -> hasPps = true
                    33 -> {
                        // Malformed/untrusted CSD must never enable fallback or escape into playback.
                        val sps = try {
                            NalUnitUtil.parseH265SpsNalUnit(data, header, limit, null)
                        } catch (_: RuntimeException) {
                            null
                        }
                        val previousSps = baseSps
                        if (sps == null || sps.bitDepthLumaMinus8 != 2 || sps.bitDepthChromaMinus8 != 2 ||
                            sps.colorSpace != C.COLOR_SPACE_BT2020 || sps.colorTransfer != C.COLOR_TRANSFER_ST2084 ||
                            sps.width <= 0 || sps.height <= 0 ||
                            (format.width != Format.NO_VALUE && format.width != sps.width) ||
                            (format.height != Format.NO_VALUE && format.height != sps.height) ||
                            (previousSps != null && (previousSps.width != sps.width || previousSps.height != sps.height ||
                                previousSps.colorRange != sps.colorRange))
                        ) validSps = false else baseSps = sps
                    }
                }
            }
        }
        if (!valid || !validSps) return null
        var retained = 0
        visitAnnexBNals(data, 0, data.size) { start, header, limit ->
            if (keepBaseLayerNal(data, header)) retained += limit - start
        }
        if (retained == data.size) initializationData.add(data)
        else if (retained > 0) {
            val filtered = ByteArray(retained)
            var destination = 0
            visitAnnexBNals(data, 0, data.size) { start, header, limit ->
                if (keepBaseLayerNal(data, header)) {
                    data.copyInto(filtered, destination, start, limit)
                    destination += limit - start
                }
            }
            initializationData.add(filtered)
        }
    }
    val sps = baseSps ?: return null
    if (!hasVps || !hasPps) return null
    val colorInfo = ColorInfo.Builder()
        .setColorSpace(sps.colorSpace)
        .setColorRange(sps.colorRange)
        .setColorTransfer(sps.colorTransfer)
        .setLumaBitdepth(10)
        .setChromaBitdepth(10)
        .setHdrStaticInfo(format.colorInfo?.hdrStaticInfo)
        .build()
    return format.buildUpon()
        .setSampleMimeType(MimeTypes.VIDEO_H265)
        .setCodecs(null)
        .setWidth(sps.width)
        .setHeight(sps.height)
        .setPixelWidthHeightRatio(sps.pixelWidthHeightRatio)
        .setColorInfo(colorInfo)
        .setInitializationData(initializationData)
        .build()
}

/** Returns the retained length, or null without modifying the input if framing is invalid. */
internal fun stripDolbyVisionNalUnits(data: ByteArray, from: Int, to: Int): Int? {
    if (!visitAnnexBNals(data, from, to) { _, _, _ -> }) return null
    var destination = from
    visitAnnexBNals(data, from, to) { start, header, limit ->
        if (keepBaseLayerNal(data, header)) {
            if (destination != start) data.copyInto(data, destination, start, limit)
            destination += limit - start
        }
    }
    return destination - from
}

private fun keepBaseLayerNal(data: ByteArray, header: Int): Boolean {
    val first = data[header].toInt() and 0xff
    val second = data[header + 1].toInt() and 0xff
    val type = (first and 0x7e) ushr 1
    return type != 62 && type != 63 && (first and 1) == 0 && (second and 0xf8) == 0
}

/** No length-prefixed input, forbidden bit, zero temporal ID, empty or truncated NALs. */
private inline fun visitAnnexBNals(
    data: ByteArray,
    from: Int,
    to: Int,
    visit: (start: Int, header: Int, limit: Int) -> Unit,
): Boolean {
    if (from < 0 || to > data.size || from >= to) return false
    var start = from
    while (start < to) {
        val prefix = annexBPrefixLength(data, start, to)
        if (prefix == 0) return false
        val header = start + prefix
        if (to - header < 3 || (data[header].toInt() and 0x80) != 0 ||
            (data[header + 1].toInt() and 7) == 0
        ) return false
        var limit = header + 2
        while (limit < to && annexBPrefixLength(data, limit, to) == 0) limit++
        if (limit - header < 3) return false
        visit(start, header, limit)
        start = limit
    }
    return true
}

private fun annexBPrefixLength(data: ByteArray, offset: Int, limit: Int): Int {
    if (limit - offset < 3 || data[offset] != 0.toByte() || data[offset + 1] != 0.toByte()) return 0
    if (data[offset + 2] == 1.toByte()) return 3
    return if (limit - offset >= 4 && data[offset + 2] == 0.toByte() && data[offset + 3] == 1.toByte()) 4 else 0
}
