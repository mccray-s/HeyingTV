package com.mccray.heyingtv

import android.content.Context
import android.content.SharedPreferences
import java.util.Locale

/** Stores opaque version IDs and semantic track hashes, not stream indexes or delivery URLs. */
internal class PlaybackTrackPreferences(private val prefs: SharedPreferences) {
    constructor(context: Context) : this(context.getSharedPreferences("playback_track_preferences", Context.MODE_PRIVATE))

    private fun key(namespace: String, item: String, source: String? = null): String =
        danmakuBindingKey("playback-tracks-v1", namespace, item, source.orEmpty())

    fun source(namespace: String, item: String): String? = prefs.getString("version.${key(namespace, item)}", null)

    fun rememberSource(namespace: String, item: String, source: String?) {
        val edit = prefs.edit()
        val key = "version.${key(namespace, item)}"
        if (source == null) edit.remove(key) else edit.putString(key, source)
        edit.apply()
    }

    fun remember(namespace: String, item: String, source: String, group: PlaybackOptionGroup,
        index: Int?, tracks: List<EmbyTrack>) {
        if (group == PlaybackOptionGroup.VERSION) return
        val value = if (group == PlaybackOptionGroup.SUBTITLE && index == SubtitleOff) "off" else {
            val subtitle = group == PlaybackOptionGroup.SUBTITLE
            tracks.singleOrNull { it.index == index && it.subtitle == subtitle }
                ?.let { selected -> trackFingerprint(selected)?.takeIf { fingerprint ->
                    tracks.count { it.subtitle == subtitle && trackFingerprint(it) == fingerprint } == 1
                } }
        }
        val key = "${group.name}.${key(namespace, item, source)}"
        val edit = prefs.edit()
        if (value == null) edit.remove(key) else edit.putString(key, value)
        edit.apply()
    }

    fun resolve(namespace: String, item: String, source: String, tracks: List<EmbyTrack>): EmbyTrackChoice {
        fun index(group: PlaybackOptionGroup): Int? {
            val saved = prefs.getString("${group.name}.${key(namespace, item, source)}", null) ?: return null
            if (group == PlaybackOptionGroup.SUBTITLE && saved == "off") return SubtitleOff
            return tracks.singleOrNull {
                it.subtitle == (group == PlaybackOptionGroup.SUBTITLE) && trackFingerprint(it) == saved
            }?.index
        }
        return EmbyTrackChoice(index(PlaybackOptionGroup.AUDIO), index(PlaybackOptionGroup.SUBTITLE))
    }

    fun restoreVersions(namespace: String, versions: VideoVersions): VideoVersions {
        val saved = source(namespace, versions.itemId)
        val selection = saved?.let { id -> versions.options.singleOrNull { it.id == id } }
        val confirmed = selection ?: versions.options.singleOrNull()
        val choice = confirmed?.let { resolve(namespace, versions.itemId, it.id, it.tracks) } ?: EmbyTrackChoice()
        return versions.copy(selectedId = selection?.id, trackChoice = choice, explicitTrackChoice = EmbyTrackChoice())
    }
}

internal fun trackFingerprint(track: EmbyTrack): String? {
    fun String?.normalized() = this?.trim()?.lowercase(Locale.ROOT).orEmpty()
    // A generated display label often contains the stream index. Do not use it as identity.
    if (track.codec.isBlank() || (track.language.isNullOrBlank() && track.title.isNullOrBlank())) return null
    return danmakuBindingKey("track-v1", track.subtitle.toString(), track.codec.normalized(),
        track.language.normalized(), track.channels?.toString().orEmpty(), track.title.normalized(),
        track.mime.normalized(), track.external.toString())
}

internal data class ManualTrackSelection(val index: Int?)

internal data class PlaybackTrackIntent(val group: PlaybackOptionGroup, val choice: EmbyTrackChoice)
