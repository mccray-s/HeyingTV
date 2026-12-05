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

    private fun seriesKey(namespace: String, seriesId: String): String =
        "subtitle-series.${key(namespace, seriesId)}"

    fun remember(namespace: String, item: String, source: String, group: PlaybackOptionGroup,
        index: Int?, tracks: List<EmbyTrack>, seriesId: String? = null) {
        if (group == PlaybackOptionGroup.VERSION) return
        val subtitle = group == PlaybackOptionGroup.SUBTITLE
        val selected = tracks.singleOrNull { it.index == index && it.subtitle == subtitle }
        val value = when {
            index == null -> "default"
            subtitle && index == SubtitleOff -> "off"
            else -> selected?.let { trackFingerprint(it) }?.takeIf { fingerprint ->
                tracks.count { it.subtitle == subtitle && trackFingerprint(it) == fingerprint } == 1
            } ?: return // A player row without a unique server identity is not a reset.
        }
        val edit = prefs.edit().putString("${group.name}.${key(namespace, item, source)}", value)
        if (subtitle && !seriesId.isNullOrBlank()) {
            val semantic = when (value) {
                "off", "default" -> value
                else -> selected?.let(::seriesTrackFingerprint)?.takeIf { fingerprint ->
                    tracks.count { it.subtitle && seriesTrackFingerprint(it) == fingerprint } == 1
                }
            }
            if (semantic != null) edit.putString(seriesKey(namespace, seriesId), semantic)
        }
        edit.apply()
    }

    private fun savedSubtitle(namespace: String, item: String, source: String, tracks: List<EmbyTrack>,
        seriesId: String?): String? {
        val itemChoice = prefs.getString("${PlaybackOptionGroup.SUBTITLE.name}.${key(namespace, item, source)}", null)
        val series = seriesId?.takeIf { it.isNotBlank() }?.let { prefs.getString(seriesKey(namespace, it), null) }
        // A remembered online pick for this cut takes precedence over a release inherited from another episode.
        if (series?.startsWith("online:") == true &&
            (itemChoice?.startsWith("online:") == true || itemChoice?.startsWith("online-exact:") == true)) return itemChoice
        if (series != null && (series == "off" || series == "default" ||
                series.startsWith("online:") ||
                series == exactOnline(item, source) ||
                tracks.count { it.subtitle && seriesTrackFingerprint(it) == series } == 1)) return series
        return itemChoice
    }

    fun resolve(namespace: String, item: String, source: String, tracks: List<EmbyTrack>,
        seriesId: String? = null): EmbyTrackChoice {
        val audio = prefs.getString("${PlaybackOptionGroup.AUDIO.name}.${key(namespace, item, source)}", null)
        val subtitle = savedSubtitle(namespace, item, source, tracks, seriesId)
        return EmbyTrackChoice(
            if (audio == null) null else tracks.singleOrNull { !it.subtitle && trackFingerprint(it) == audio }?.index,
            if (subtitle == "off") SubtitleOff else if (subtitle == null) null else tracks.singleOrNull {
                it.subtitle && (matchesStoredFingerprint(it, subtitle) || seriesTrackFingerprint(it) == subtitle)
            }?.index,
        )
    }

    private fun exactOnline(item: String, source: String) = "online-exact:${key("", item, source)}"

    fun rememberOnline(namespace: String, item: String, source: String, releaseKey: String?, seriesId: String?) {
        val value = releaseKey?.takeIf { !seriesId.isNullOrBlank() && it.isNotEmpty() }?.let { "online:$it" } ?: exactOnline(item, source)
        val edit = prefs.edit().putString("${PlaybackOptionGroup.SUBTITLE.name}.${key(namespace, item, source)}", value)
        seriesId?.takeIf { it.isNotBlank() }?.let { edit.putString(seriesKey(namespace, it), value) }
        edit.apply()
    }

    fun preferredOnline(namespace: String, item: String, source: String, tracks: List<EmbyTrack>,
        seriesId: String?): String? {
        val value = savedSubtitle(namespace, item, source, tracks, seriesId) ?: return null
        return when {
            value.startsWith("online:") -> value.removePrefix("online:")
            value == exactOnline(item, source) -> ""
            else -> null
        }
    }

    /** Only call for a foreground choice, never while preparing a speculative next episode. */
    fun seedSeries(namespace: String, item: String, source: String, tracks: List<EmbyTrack>, seriesId: String?) {
        if (seriesId.isNullOrBlank() || prefs.getString(seriesKey(namespace, seriesId), null) != null) return
        val saved = prefs.getString("${PlaybackOptionGroup.SUBTITLE.name}.${key(namespace, item, source)}", null) ?: return
        val index = if (saved == "off") SubtitleOff else tracks.singleOrNull {
            it.subtitle && matchesStoredFingerprint(it, saved)
        }?.index
        if (saved == "default" || index != null)
            remember(namespace, item, source, PlaybackOptionGroup.SUBTITLE, index, tracks, seriesId)
    }

    fun restoreVersions(namespace: String, versions: VideoVersions, seriesId: String? = null): VideoVersions {
        val saved = source(namespace, versions.itemId)
        val selection = saved?.let { id -> versions.options.singleOrNull { it.id == id } }
        val confirmed = selection ?: versions.options.singleOrNull()
        val choice = confirmed?.let { resolve(namespace, versions.itemId, it.id, it.tracks, seriesId) } ?: EmbyTrackChoice()
        return versions.copy(selectedId = selection?.id, trackChoice = choice, explicitTrackChoice = EmbyTrackChoice())
    }
}

internal fun trackFingerprint(track: EmbyTrack): String? =
    trackFingerprint(track, if (track.subtitle) subtitleIdentityLabel(track) else track.title)

private fun matchesStoredFingerprint(track: EmbyTrack, saved: String): Boolean =
    trackFingerprint(track) == saved || track.subtitle && track.title.isNullOrBlank() &&
        trackFingerprint(track, track.title) == saved

private fun trackFingerprint(track: EmbyTrack, title: String?): String? {
    fun String?.normalized() = this?.trim()?.lowercase(Locale.ROOT).orEmpty()
    if (track.codec.isBlank() || (track.language.isNullOrBlank() && title.isNullOrBlank())) return null
    return danmakuBindingKey("track-v1", track.subtitle.toString(), track.codec.normalized(),
        track.language.normalized(), track.channels?.toString().orEmpty(), title.normalized(),
        track.mime.normalized(), track.external.toString())
}

private val generatedSubtitleLabel = Regex("(?i)^(?:字幕|subtitle|subtitles|track)[ ._#-]*\\d+$")
private val titleSeparators = Regex("[\\s._-]+")
internal val subtitleEpisodeCoordinates = Regex(
    "(?i)s(\\d{1,3})[ ._-]*e(\\d{1,4})(?!\\d)|(?<!\\d)(\\d{1,3})x(\\d{1,4})(?!\\d)|第(\\d{1,3})季[ ._-]*第?(\\d{1,4})[集话]",
)

private fun subtitleIdentityLabel(track: EmbyTrack): String? = track.title?.trim()?.takeIf(String::isNotEmpty)
    ?: track.label.trim().takeUnless { it.isEmpty() || generatedSubtitleLabel.matches(it) ||
        it.equals(track.codec, true) || it.equals(track.language, true) }

private fun seriesTrackFingerprint(track: EmbyTrack): String? {
    if (!track.subtitle || track.codec.isBlank()) return null
    val label = subtitleIdentityLabel(track)
    val language = normalizedTrackLanguage(track.language)
    if (language == null && label == null) return null
    val chineseScript = if (language == "zho") {
        val tags = track.language.orEmpty().lowercase(Locale.ROOT).replace('_', '-').split('-')
        when {
            tags.any { it == "hans" || it == "cn" || it == "sg" } -> "hans"
            tags.any { it == "hant" || it == "tw" || it == "hk" || it == "mo" } -> "hant"
            else -> ""
        }
    } else ""
    val title = label?.let {
        val ext = it.substringAfterLast('.', "").lowercase(Locale.ROOT)
        val name = if (subtitleMime(ext) != null) it.substringBeforeLast('.') else it
        subtitleEpisodeCoordinates.replace(name, " ").lowercase(Locale.ROOT).replace(titleSeparators, " ").trim()
    }.orEmpty()
    return danmakuBindingKey("subtitle-series-v1", track.codec.trim().lowercase(Locale.ROOT),
        language.orEmpty(), chineseScript, title, track.mime.orEmpty().trim().lowercase(Locale.ROOT), track.external.toString())
}

internal val EmbyItem.subtitleSeriesId: String?
    get() = seriesId?.takeIf { kind == EmbyKind.EPISODE && it.isNotBlank() }

internal data class ManualTrackSelection(val index: Int?, val online: Boolean = false)

internal data class PlaybackTrackIntent(val group: PlaybackOptionGroup, val choice: EmbyTrackChoice)
