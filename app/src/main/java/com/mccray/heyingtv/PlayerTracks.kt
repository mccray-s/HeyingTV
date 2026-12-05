package com.mccray.heyingtv

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.net.toUri
import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.Player
import androidx.media3.common.TrackSelectionOverride
import androidx.media3.common.Tracks
import androidx.media3.common.util.UnstableApi
import java.util.Locale
import java.util.MissingResourceException

private fun EmbyTrack.canAttachTo(stream: EmbyStream): Boolean =
    playableAsSidecar && (stream.method != EmbyMethod.DirectPlay || external)

internal fun playbackSidecarTrack(stream: EmbyStream): EmbyTrack? =
    stream.tracks.firstOrNull { it.index == stream.choice.subtitleIndex && it.canAttachTo(stream) }

@UnstableApi
internal class PlayerTracks(private val stream: EmbyStream) {
    private var rows by mutableStateOf<List<TrackRow>>(emptyList())
    private var initial = true
    private val audioOverride = stream.choice.audioIndex.takeIf { stream.method == EmbyMethod.DirectPlay }
    private val subtitleOverride = stream.choice.subtitleIndex?.takeUnless { it == SubtitleOff }
    private var applyingInitialChoice = false
    private var onlineAttached = false
    private var reloadChoice: ReloadChoice? = null
    private var previousText: ReloadTrack? = null
    private var previousTextDisabled = false

    private data class ReloadTrack(val group: String, val index: Int)
    private data class ReloadChoice(val audio: ReloadTrack?, val text: ReloadTrack?)
    val waitingForInitialChoice: Boolean
        get() = applyingInitialChoice || (initial && (audioOverride != null || subtitleOverride != null))

    var actual = EmbyTrackChoice()
        private set

    val attachedSidecar = playbackSidecarTrack(stream)

    fun canLoadSidecar(track: EmbyTrack): Boolean = track.canAttachTo(stream)

    fun mediaSubtitles(): List<MediaItem.SubtitleConfiguration> = listOfNotNull(attachedSidecar?.let { track ->
        val url = checkNotNull(track.sidecar)
        MediaItem.SubtitleConfiguration.Builder(url.toString().toUri())
            .setId("$SidecarPrefix${track.index}")
            .setMimeType(track.mime)
            .setLanguage(track.language)
            .setLabel(track.label)
            .build()
    })

    fun prepare(player: Player) {
        if (stream.choice.subtitleIndex == SubtitleOff) disableSubtitles(player)
    }

    fun reloadOnlineSubtitle(player: Player, attach: Boolean) {
        val audio = rows.firstOrNull { it.type == C.TRACK_TYPE_AUDIO && it.selected }?.reloadKey(onlineAttached)
        if (attach && !onlineAttached) {
            previousText = rows.firstOrNull { it.type == C.TRACK_TYPE_TEXT && it.selected }?.reloadKey(onlineAttached)
            previousTextDisabled = C.TRACK_TYPE_TEXT in player.trackSelectionParameters.disabledTrackTypes
        }
        reloadChoice = ReloadChoice(audio, previousText.takeUnless { attach })
        onlineAttached = attach
        if (!attach) {
            player.trackSelectionParameters = player.trackSelectionParameters.buildUpon()
                .clearOverridesOfType(C.TRACK_TYPE_TEXT)
                .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, previousTextDisabled).build()
        }
    }

    private fun TrackRow.reloadKey(outerMerge: Boolean): ReloadTrack {
        val id = group.mediaTrackGroup.id
        // Strip only the online-subtitle merge; any existing Emby sidecar remains in the base source.
        return ReloadTrack(if (outerMerge) id.substringAfter(':') else id, index)
    }

    fun update(player: Player, tracks: Tracks): String? {
        rows = buildList {
            for ((groupIndex, group) in tracks.groups.withIndex()) {
                if (group.type != C.TRACK_TYPE_AUDIO && group.type != C.TRACK_TYPE_TEXT) continue
                for (i in 0 until group.length) add(TrackRow("local:$groupIndex:$i", group, i))
            }
        }
        val previous = actual
        val renderedAudio = rows.firstOrNull { it.type == C.TRACK_TYPE_AUDIO && it.selected }
        val renderedText = rows.firstOrNull { it.type == C.TRACK_TYPE_TEXT && it.selected }
        actual = EmbyTrackChoice(
            audioIndex = renderedAudio?.let { stream.audioStreamIndex ?: sourceFor(it)?.index },
            subtitleIndex = if (renderedText != null) sourceFor(renderedText)?.index
                else if (!tracks.isEmpty) SubtitleOff else null,
        )
        if (previous.audioIndex != actual.audioIndex) audioChanged = true
        if (previous.subtitleIndex != actual.subtitleIndex) subtitleChanged = true
        if (tracks.isEmpty) return null
        reloadChoice?.let { pending ->
            val local = rows.singleOrNull { it.type == C.TRACK_TYPE_TEXT && it.online }
            if (onlineAttached != (local != null)) return null
            reloadChoice = null
            val audio = pending.audio?.let { key ->
                rows.singleOrNull { it.type == C.TRACK_TYPE_AUDIO && it.supported && it.reloadKey(onlineAttached) == key }
            }
            val text = if (onlineAttached) local?.takeIf { it.supported }
                else pending.text?.let { key ->
                    rows.singleOrNull { it.type == C.TRACK_TYPE_TEXT && it.supported && it.reloadKey(onlineAttached) == key }
                }
            if (audio?.selected == false || text?.selected == false) {
                val builder = player.trackSelectionParameters.buildUpon()
                if (audio?.selected == false) apply(builder, audio)
                if (text?.selected == false) apply(builder, text)
                player.trackSelectionParameters = builder.build()
            }
            if (onlineAttached && text == null) return "无法启用在线字幕，视频继续播放。"
        }
        if (!initial) {
            applyingInitialChoice = false
            return null
        }
        initial = false
        if (audioOverride == null && subtitleOverride == null) return null
        var failed = false
        val builder = player.trackSelectionParameters.buildUpon()
        fun applyInitial(type: Int, id: Int) {
            val row = rows.singleOrNull { it.type == type && it.supported && sourceFor(it)?.index == id }
            if (row == null) {
                failed = true
                return
            }
            if (!row.selected) applyingInitialChoice = true
            apply(builder, row)
        }
        audioOverride?.let { applyInitial(C.TRACK_TYPE_AUDIO, it) }
        subtitleOverride?.let { applyInitial(C.TRACK_TYPE_TEXT, it) }
        player.trackSelectionParameters = builder.build()
        return if (failed) "所选轨道无法与实际流唯一匹配，正在使用播放器默认选项。" else null
    }

    var audioChanged = false
        private set
    var subtitleChanged = false
        private set

    fun consumeEvents(onChange: (String) -> Unit) {
        if (audioChanged) onChange("AudioTrackChange")
        if (subtitleChanged) onChange("SubtitleTrackChange")
        audioChanged = false
        subtitleChanged = false
    }

    fun options(versions: List<EmbyOffer>, observed: Boolean = true): PlaybackOptions {
        val rendered = rows.filter { it.type == C.TRACK_TYPE_AUDIO && it.supported }
        val sourceAudio = stream.tracks.filterNot { it.subtitle }
        val audio = if (stream.method != EmbyMethod.DirectPlay && rendered.size <= 1 && sourceAudio.isNotEmpty()) {
            sourceAudio.map {
                PlaybackOption("server:${it.index}", it.optionLabel(), it.optionDetail("切换后从当前位置继续"),
                    selected = observed && actual.audioIndex == it.index)
            }
        } else rendered.mapIndexed { index, row -> option(row, index, "音轨", observed) }
        val subtitles = rows.filter { it.type == C.TRACK_TYPE_TEXT && it.supported }
        val external = stream.tracks.filter { canLoadSidecar(it) && it.index != attachedSidecar?.index }
        val hasSubtitleChoice = subtitles.isNotEmpty() || external.isNotEmpty() || attachedSidecar != null
        return PlaybackOptions(
            versions = versions.versionOptions(stream.sourceId.takeIf { observed }),
            audio = audio,
            subtitles = if (!hasSubtitleChoice) emptyList() else
                listOf(PlaybackOption(SubtitleOff.toString(), "关闭字幕",
                    selected = observed && subtitles.none { it.selected } && (attachedSidecar == null || actual.subtitleIndex == SubtitleOff))) +
                    subtitles.mapIndexed { index, row -> option(row, index, "字幕", observed) } +
                    external.map { PlaybackOption("sidecar:${it.index}", it.optionLabel(), it.optionDetail("外挂字幕 · 从当前位置继续")) },
        )
    }

    fun select(player: Player, group: PlaybackOptionGroup, id: String): ManualTrackSelection? {
        if (group == PlaybackOptionGroup.SUBTITLE && id == SubtitleOff.toString()) {
            disableSubtitles(player)
            return ManualTrackSelection(SubtitleOff)
        }
        if (group == PlaybackOptionGroup.VERSION) return null
        val type = if (group == PlaybackOptionGroup.AUDIO) C.TRACK_TYPE_AUDIO else C.TRACK_TYPE_TEXT
        val row = rows.firstOrNull { it.id == id && it.type == type && it.supported } ?: return null
        if (!row.selected) player.trackSelectionParameters = apply(player.trackSelectionParameters.buildUpon(), row).build()
        return ManualTrackSelection(sourceFor(row)?.index, online = row.online)
    }

    private fun option(row: TrackRow, index: Int, fallback: String, observed: Boolean): PlaybackOption {
        val format = row.format
        val source = sourceFor(row)
        val label = source?.optionLabel() ?: listOfNotNull(safeTrackValue(format.label), safeTrackValue(format.language))
            .distinct().joinToString(" · ").ifBlank { "$fallback ${index + 1}" }
        val detail = listOfNotNull(safeTrackValue(sourceMime(format)?.substringAfter('/')),
            format.channelCount.takeIf { it > 0 }?.let { "$it ch" }).joinToString(" · ").ifBlank { null }
        return PlaybackOption(row.id, label, detail, selected = observed && row.selected)
    }

    private fun sourceFor(row: TrackRow): EmbyTrack? {
        if (row.online) return null
        val id = row.format.id?.let { if (onlineAttached) it.substringAfter(':') else it }
        val sidecarIndex = (id?.takeIf { it.startsWith(SidecarPrefix) } ?: id?.substringAfter(':'))
            ?.takeIf { it.startsWith(SidecarPrefix) }?.removePrefix(SidecarPrefix)?.toIntOrNull()
        if (sidecarIndex != null) return stream.tracks.firstOrNull { it.subtitle && it.index == sidecarIndex }
        return matchRenderedServerTrack(row.format, row.type == C.TRACK_TYPE_TEXT, stream.tracks, rows) {
            if (it.type == row.type) it.format else null
        }
    }
}

private const val SidecarPrefix = "emby-subtitle:"
internal const val OnlineSubtitleFormatId = "heying-online-subtitle"

// Container track IDs are not FFmpeg/Emby indexes. Only map a unique rendered match.
@UnstableApi
internal inline fun <T> matchRenderedServerTrack(
    format: Format,
    subtitle: Boolean,
    tracks: List<EmbyTrack>,
    rows: List<T>,
    formatOfSameType: (T) -> Format?,
): EmbyTrack? {
    val matching = tracks.filter { track ->
        track.subtitle == subtitle && (!track.external || track.playableAsSidecar) && matches(format, track)
    }
    val titled = format.label?.let { label -> matching.singleOrNull { it.hasLabel(label) } }
    val match = titled ?: matching.singleOrNull() ?: return null
    return match.takeIf {
        rows.count { row ->
            val rendered = formatOfSameType(row) ?: return@count false
            !rendered.isOnlineSubtitle && matches(rendered, match) && (titled == null || match.hasLabel(rendered.label))
        } == 1
    }
}

private fun EmbyTrack.hasLabel(label: String?): Boolean =
    !label.isNullOrBlank() && (title.equals(label, true) || this.label.equals(label, true))

private val Format.isOnlineSubtitle: Boolean get() =
    id == OnlineSubtitleFormatId || id?.substringAfter(':') == OnlineSubtitleFormatId

@UnstableApi
private class TrackRow(val id: String, val group: Tracks.Group, val index: Int) {
    val format: Format get() = group.getTrackFormat(index)
    val online: Boolean get() = format.isOnlineSubtitle
    val type: Int get() = group.type
    val selected: Boolean get() = group.isTrackSelected(index)
    val supported: Boolean get() = group.isTrackSupported(index)
}

@UnstableApi
private fun apply(builder: androidx.media3.common.TrackSelectionParameters.Builder, row: TrackRow) =
    builder.setTrackTypeDisabled(row.type, false).setOverrideForType(TrackSelectionOverride(row.group.mediaTrackGroup, row.index))

private fun disableSubtitles(player: Player) {
    player.trackSelectionParameters = player.trackSelectionParameters.buildUpon().clearOverridesOfType(C.TRACK_TYPE_TEXT)
        .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, true).build()
}

@UnstableApi
private fun sourceMime(format: Format): String? =
    if (format.sampleMimeType == MimeTypes.APPLICATION_MEDIA3_CUES) format.codecs else format.sampleMimeType

@UnstableApi
private fun matches(format: Format, track: EmbyTrack): Boolean {
    val mime = sourceMime(format) ?: return false
    if (track.mime != mime && !((track.codec == "dts" || track.codec == "dca") && mime.startsWith("audio/vnd.dts"))) return false
    val language = normalizedTrackLanguage(format.language)
    val expected = normalizedTrackLanguage(track.language)
    if (language != null && expected != null && language != expected) return false
    return track.channels == null || format.channelCount <= 0 || track.channels == format.channelCount
}

internal fun normalizedTrackLanguage(language: String?): String? {
    val code = language?.trim()?.lowercase(Locale.ROOT)?.substringBefore('-')?.substringBefore('_')
        ?.takeUnless { it == "und" || it.isEmpty() } ?: return null
    return if (code.length == 2) try { Locale.forLanguageTag(code).isO3Language } catch (_: MissingResourceException) { code }
    else when (code) { "chi" -> "zho"; "ger" -> "deu"; "fre" -> "fra"; else -> code }
}

private fun EmbyTrack.optionLabel(): String {
    val role = safeTrackValue(title) ?: return label
    val code = safeTrackValue(language)?.takeUnless { it.equals("und", ignoreCase = true) }
    val name = code?.let {
        Locale.forLanguageTag(it).displayLanguage.ifBlank { it }
    }
    return if (name == null || role.contains(name, ignoreCase = true)) role else "$name · $role"
}

private fun EmbyTrack.optionDetail(hint: String) = listOfNotNull(
    safeTrackValue(codec)?.uppercase(Locale.ROOT),
    channels?.let { "$it ch" },
    hint,
).joinToString(" · ")

private fun safeTrackValue(value: String?): String? = value?.takeIf {
    it.isNotBlank() && '/' !in it && '\\' !in it && "token=" !in it && "api_key" !in it
}?.filterNot { it.isISOControl() }?.take(100)
