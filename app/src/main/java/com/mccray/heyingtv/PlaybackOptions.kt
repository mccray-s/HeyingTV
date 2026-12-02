package com.mccray.heyingtv

import okhttp3.HttpUrl

internal enum class PlaybackOptionGroup { VERSION, AUDIO, SUBTITLE }

internal data class PlaybackOption(
    val id: String,
    val label: String,
    val detail: String? = null,
    val selected: Boolean = false,
    val enabled: Boolean = true,
)

internal data class PlaybackOptions(
    val versions: List<PlaybackOption> = emptyList(),
    val audio: List<PlaybackOption> = emptyList(),
    val subtitles: List<PlaybackOption> = emptyList(),
)

internal data class EmbyTrackChoice(val audioIndex: Int? = null, val subtitleIndex: Int? = null)

internal class EmbyTrack(
    val index: Int,
    val subtitle: Boolean,
    val label: String,
    val codec: String,
    val language: String?,
    val channels: Int?,
    val title: String?,
    val mime: String?,
    val external: Boolean,
    val sidecar: HttpUrl?,
) {
    val playableAsSidecar: Boolean get() = sidecar != null && mime != null
}

internal const val SubtitleOff = -1

internal fun List<EmbyOffer>.versionOptions(active: String?): List<PlaybackOption> =
    if (size < 2) emptyList() else map {
        PlaybackOption(it.sourceId, it.label, it.reason, it.sourceId == active)
    }


internal fun subtitleMime(codec: String): String? = when (codec) {
    "srt", "subrip" -> "application/x-subrip"
    "ass", "ssa" -> "text/x-ssa"
    "vtt", "webvtt" -> "text/vtt"
    "ttml" -> "application/ttml+xml"
    "pgssub", "hdmv_pgs_subtitle", "pgs" -> "application/pgs"
    "dvdsub", "dvd_subtitle" -> "application/vobsub"
    "dvbsub", "dvb_subtitle" -> "application/dvbsubs"
    "mov_text", "tx3g" -> "application/x-quicktime-tx3g"
    else -> null
}

internal fun subtitleExtension(codec: String): String? = when (codec) {
    "srt", "subrip" -> "srt"
    "ass", "ssa" -> codec
    "vtt", "webvtt" -> "vtt"
    "ttml" -> codec
    else -> null
}

internal fun audioMime(codec: String): String? = when (codec) {
    "aac" -> "audio/mp4a-latm"
    "ac3" -> "audio/ac3"
    "eac3" -> "audio/eac3"
    "dts", "dca" -> "audio/vnd.dts"
    "truehd" -> "audio/true-hd"
    "mp3", "mp2" -> "audio/mpeg"
    "opus", "vorbis", "flac", "alac" -> "audio/$codec"
    else -> if (codec.startsWith("pcm_")) "audio/raw" else null
}
