package com.mccray.heyingtv

import android.media.MediaCodecInfo
import android.media.MediaCodecList
import android.os.Build
import org.json.JSONArray
import org.json.JSONObject

internal val playbackCodecInfos: Array<MediaCodecInfo> by lazy {
    MediaCodecList(MediaCodecList.ALL_CODECS).codecInfos
}

/** Decoder declarations are not a claim about display HDR output or successful playback. */
internal fun deviceProfile(): JSONObject {
    val decoders = playbackCodecInfos.filterNot { it.isEncoder }
    fun has(mime: String) = decoders.any { info -> info.supportedTypes.any { it.equals(mime, true) } }
    val videoTypes = linkedMapOf("h264" to "video/avc", "hevc" to "video/hevc", "vp8" to "video/x-vnd.on2.vp8",
        "vp9" to "video/x-vnd.on2.vp9", "av1" to "video/av01", "mpeg2video" to "video/mpeg2",
        "mpeg4" to "video/mp4v-es").filterValues(::has)
    val audioTypes = linkedMapOf("aac" to "audio/mp4a-latm", "mp3" to "audio/mpeg", "ac3" to "audio/ac3",
        "eac3" to "audio/eac3", "dts" to "audio/vnd.dts", "truehd" to "audio/true-hd",
        "flac" to "audio/flac", "opus" to "audio/opus", "vorbis" to "audio/vorbis").filterValues(::has)
    val codecProfiles = JSONArray()
    for ((codec, mime) in videoTypes) {
        val matching = decoders.filter { info -> info.supportedTypes.any { it.equals(mime, true) } }
        // Do not let a software decoder advertise a larger hardware workload for the same codec.
        val hardware = if (Build.VERSION.SDK_INT >= 29) matching.filter { it.isHardwareAccelerated } else emptyList()
        val capabilities = hardware.ifEmpty { matching }.map { it.getCapabilitiesForType(mime) }
        val maxWidth = capabilities.mapNotNull { it.videoCapabilities?.supportedWidths?.upper }.maxOrNull()
        val maxHeight = capabilities.mapNotNull { it.videoCapabilities?.supportedHeights?.upper }.maxOrNull()
        val tenBit = capabilities.any { caps -> caps.profileLevels.any { level ->
            when (codec) {
                "hevc" -> level.profile in setOf(MediaCodecInfo.CodecProfileLevel.HEVCProfileMain10,
                    MediaCodecInfo.CodecProfileLevel.HEVCProfileMain10HDR10,
                    MediaCodecInfo.CodecProfileLevel.HEVCProfileMain10HDR10Plus)
                "vp9" -> level.profile in setOf(MediaCodecInfo.CodecProfileLevel.VP9Profile2,
                    MediaCodecInfo.CodecProfileLevel.VP9Profile2HDR,
                    MediaCodecInfo.CodecProfileLevel.VP9Profile2HDR10Plus)
                "av1" -> level.profile in setOf(MediaCodecInfo.CodecProfileLevel.AV1ProfileMain10,
                    MediaCodecInfo.CodecProfileLevel.AV1ProfileMain10HDR10,
                    MediaCodecInfo.CodecProfileLevel.AV1ProfileMain10HDR10Plus)
                else -> false
            }
        } }
        val conditions = JSONArray()
        fun limit(property: String, value: Int) {
            conditions.put(JSONObject().put("Condition", "LessThanEqual").put("Property", property)
                .put("Value", value.toString()).put("IsRequired", true))
        }
        limit("VideoBitDepth", if (tenBit) 10 else 8)
        maxWidth?.let { limit("Width", it) }
        maxHeight?.let { limit("Height", it) }
        codecProfiles.put(JSONObject().put("Type", "Video").put("Codec", codec).put("Conditions", conditions))
    }
    val direct = JSONArray()
    if (videoTypes.isNotEmpty() && audioTypes.isNotEmpty()) {
        direct.put(JSONObject().put("Type", "Video").put("Container", "mp4,m4v,mov,mkv,webm,ts,mpegts,m2ts,avi,mpeg,mpg")
            .put("VideoCodec", videoTypes.keys.joinToString(",")).put("AudioCodec", audioTypes.keys.joinToString(",")))
    }
    // Media3 locally renders embedded text/PGS. Never advertise Encode/burn-in subtitle delivery.
    val subtitles = JSONArray()
    listOf("srt", "subrip", "ass", "ssa", "vtt", "webvtt", "pgssub", "dvdsub", "dvbsub").forEach {
        subtitles.put(JSONObject().put("Format", it).put("Method", "Embed"))
    }
    listOf("srt", "ass", "ssa", "vtt", "ttml").forEach {
        subtitles.put(JSONObject().put("Format", it).put("Method", "External"))
    }
    val transcoding = JSONArray().put(JSONObject().put("Type", "Video").put("Context", "Streaming")
        .put("Container", "ts").put("Protocol", "hls").put("VideoCodec", "h264").put("AudioCodec", "aac")
        .put("MaxAudioChannels", "2").put("MinSegments", 1).put("SegmentLength", 4)
        .put("BreakOnNonKeyFrames", false).put("AllowInterlacedVideoStreamCopy", false))
    return JSONObject().put("Name", "HeyingTV Android decoder declarations")
        .put("MaxStreamingBitrate", 200_000_000).put("MaxStaticBitrate", 200_000_000)
        .put("DirectPlayProfiles", direct).put("TranscodingProfiles", transcoding)
        .put("CodecProfiles", codecProfiles).put("SubtitleProfiles", subtitles)
}
