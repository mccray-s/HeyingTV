package com.mccray.heyingtv

import java.io.IOException
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONArray
import org.json.JSONObject

internal data class PlaybackSegmentMetadata(
    val item: EmbyItem,
    val ids: PlaybackSegmentIds? = null,
    val episode: PlaybackSegmentEpisode? = null,
    val emby: PlaybackSegmentData = PlaybackSegmentData(),
    val unavailable: Boolean = false,
    val embyDurationMs: Long = 0,
    val ambiguousCut: Boolean = false,
) {
    fun lookup(durationMs: Long): PlaybackSegmentLookup? = ids?.let {
        if (item.kind == EmbyKind.MOVIE || episode != null) PlaybackSegmentLookup(it, durationMs, episode) else null
    }

    fun embyFor(durationMs: Long): PlaybackSegmentData = emby.forEmbyDuration(embyDurationMs, durationMs)
}

/** PlaybackInfo chapters come from the selected MediaSourceId, not the item's default cut. */
internal fun EmbyStream.negotiatedSegments(
    durationMs: Long, declaredDurationMs: Long = sourceDurationMs,
): PlaybackSegmentData? = sourceSegments?.forEmbyDuration(declaredDurationMs, durationMs)

// A metadata fetch may supply a missing kind; never splice ranges or discard a verified negotiation.
internal fun negotiatedAndDiscoveredSegments(
    negotiated: PlaybackSegmentData?, discovered: PlaybackSegmentData?,
): PlaybackSegmentData? {
    if (negotiated == null) return discovered
    if (discovered == null) return negotiated
    fun choose(kind: PlaybackSegmentKind): PlaybackSegmentCandidate? =
        negotiated[kind]?.takeIf { it.allowsPrompt } ?: discovered[kind] ?: negotiated[kind]
    val intro = choose(PlaybackSegmentKind.Intro)
    val credits = choose(PlaybackSegmentKind.Credits)
    val status = if (intro?.allowsPrompt == true || credits?.allowsPrompt == true) PlaybackSegmentStatus.NoData
        else discovered.status
    return PlaybackSegmentData(intro, credits, status)
}

private fun PlaybackSegmentData.forEmbyDuration(declared: Long, actual: Long): PlaybackSegmentData {
    if (intro == null && credits == null || actual > 0 && declared > 0 && kotlin.math.abs(actual - declared) <= 1_000) return this
    return copy(
        intro = intro?.copy(allowsAutoSkip = false, allowsPrompt = false),
        credits = credits?.copy(allowsAutoSkip = false, allowsPrompt = false),
        status = PlaybackSegmentStatus.Unverified,
    )
}

internal class PlaybackSegmentDiscovery(private val providers: PlaybackSegmentProviders = PlaybackSegmentProviders()) {
    suspend fun metadata(client: EmbyClient, stream: EmbyStream, sourceCount: Int, order: PlaybackSegmentSourcePreferences,
        lookupCommunityIds: Boolean = true,
    ): PlaybackSegmentMetadata = coroutineScope {
        val item = stream.item
        val embyEnabled = order.enabled(PlaybackSegmentSource.Emby)
        val externalEnabled = lookupCommunityIds && (item.kind == EmbyKind.EPISODE || item.kind == EmbyKind.MOVIE) &&
            (order.enabled(PlaybackSegmentSource.TheIntroDb) || order.enabled(PlaybackSegmentSource.IntroDb))
        if (!embyEnabled && !externalEnabled && (item.kind != EmbyKind.EPISODE ||
                (item.seriesId != null && item.seasonNumber != null))) return@coroutineScope PlaybackSegmentMetadata(item)
        suspend fun fetch(id: String, chapters: Boolean): JSONObject? = withTimeoutOrNull(1_250L) {
            try { client.segmentItem(id, chapters) } catch (_: IOException) { null }
        }
        val raw = fetch(item.id, embyEnabled) ?: return@coroutineScope PlaybackSegmentMetadata(item,
            emby = PlaybackSegmentData(status = PlaybackSegmentStatus.Unavailable), unavailable = true)
        val resolved = item.withSegmentIdentity(raw)
        val series = async { resolved.seriesId?.takeIf { externalEnabled && item.kind == EmbyKind.EPISODE }
            ?.let { fetch(it, chapters = false) } }
        val selected = raw.mediaSource(stream.sourceId)
        val sourceChapters = selected?.optJSONArray("Chapters")
        val linked = if (embyEnabled && sourceChapters == null) {
            stream.sourceItemId?.takeUnless { it == item.id }?.let { fetch(it, chapters = true) }
        } else null
        val linkedSource = linked?.mediaSource(stream.sourceId)
        val linkedSingleSource = linked?.takeIf { it.matchesSingleSource(stream.sourceId) }
        val singleSource = raw.takeIf { sourceCount == 1 && it.matchesSingleSource(stream.sourceId) }
        val parent = series.await()
        val ids = when {
            !externalEnabled -> null
            item.kind == EmbyKind.MOVIE -> raw.segmentIds()
            else -> parent?.segmentIds()
        }
        val episode = if (resolved.kind == EmbyKind.EPISODE && parent != null) segmentEpisode(raw, parent, resolved) else null
        val chapters = if (!embyEnabled) PlaybackSegmentData() else {
            val primary = sourceChapters ?: linkedSource?.optJSONArray("Chapters") ?:
                linkedSingleSource?.optJSONArray("Chapters") ?: singleSource?.optJSONArray("Chapters")
            parseEmbySegments(primary, isEpisode = resolved.kind == EmbyKind.EPISODE)
        }
        val selectedDuration = selected?.runtimeMs() ?: linkedSource?.runtimeMs() ?:
            linkedSingleSource?.runtimeMs() ?: singleSource?.runtimeMs() ?: stream.sourceDurationMs
        PlaybackSegmentMetadata(resolved, ids, episode, chapters,
            unavailable = externalEnabled && resolved.seriesId != null && resolved.kind == EmbyKind.EPISODE && parent == null,
            embyDurationMs = selectedDuration,
            ambiguousCut = externalEnabled && raw.ambiguousCut(stream.sourceId, selectedDuration, sourceCount))
    }

    suspend fun external(source: PlaybackSegmentSource, metadata: PlaybackSegmentMetadata, durationMs: Long): PlaybackSegmentData {
        val lookup = metadata.lookup(durationMs) ?: return PlaybackSegmentData(status = if (metadata.unavailable)
            PlaybackSegmentStatus.Unavailable else PlaybackSegmentStatus.MissingIdentity)
        val result = providers.lookup(source, lookup)
        if (!metadata.ambiguousCut) return result
        return result.copy(intro = result.intro?.copy(allowsAutoSkip = false, allowsPrompt = false),
            credits = result.credits?.copy(allowsAutoSkip = false, allowsPrompt = false),
            status = PlaybackSegmentStatus.Unverified)
    }
}

private fun JSONObject.ambiguousCut(selectedId: String, selectedDuration: Long, sourceCount: Int): Boolean {
    val sources = optJSONArray("MediaSources")
    if (sources == null || sources.length() == 0) return sourceCount > 1
    if (sourceCount <= 1 && sources.length() == 1) return sources.optJSONObject(0)?.optString("Id") != selectedId
    if (selectedDuration <= 0) return true
    val seen = HashSet<String>()
    for (i in 0 until sources.length()) {
        val source = sources.optJSONObject(i) ?: return true
        val id = source.optString("Id").takeIf(String::isNotBlank) ?: return true
        if (!seen.add(id) || id == selectedId) continue
        val duration = source.optLong("RunTimeTicks") / 10_000
        // The external match knows the runtime group, not which of two similarly long cuts is playing.
        if (duration <= 0 || kotlin.math.abs(selectedDuration - duration) <= minOf(30_000L, selectedDuration / 50)) return true
    }
    return selectedId !in seen || seen.size < sourceCount
}

private fun EmbyItem.withSegmentIdentity(raw: JSONObject): EmbyItem = if (kind != EmbyKind.EPISODE) this else copy(
    seriesId = raw.optString("SeriesId").takeIf(String::isNotBlank) ?: seriesId,
    seasonNumber = raw.optInt("ParentIndexNumber", -1).takeIf { it >= 0 } ?: seasonNumber,
    episodeNumber = raw.optInt("IndexNumber", -1).takeIf { it >= 0 } ?: episodeNumber,
)

private fun JSONObject.segmentIds(): PlaybackSegmentIds? {
    val ids = optJSONObject("ProviderIds") ?: return null
    fun id(name: String): String? = ids.keys().asSequence().firstOrNull { it.equals(name, ignoreCase = true) }
        ?.let { ids.optString(it).trim().takeIf(String::isNotEmpty) }
    return PlaybackSegmentIds(id("Tvdb")?.toLongOrNull()?.takeIf { it > 0 },
        id("Tmdb")?.toLongOrNull()?.takeIf { it > 0 }, id("Imdb")?.takeIf { imdbIdPattern.matches(it) })
        .takeIf { it.tvdb != null || it.tmdb != null || it.imdb != null }
}

private val imdbIdPattern = Regex("tt[0-9]{7,8}")

private fun segmentEpisode(raw: JSONObject, parent: JSONObject, item: EmbyItem): PlaybackSegmentEpisode? {
    val season = item.seasonNumber ?: return null
    val episode = item.episodeNumber ?: return null
    val tvdbEpisode = raw.segmentIds()?.tvdb
    val mapping = when (parent.optString("DisplayOrder").trim().lowercase()) {
        "", "default", "aired", "airedorder", "official" -> "default"
        "dvd", "dvdorder" -> "dvd"
        "absolute", "absoluteorder" -> "absolute"
        "alternate" -> "alternate"
        "regional" -> "regional"
        else -> null
    }
    // Wrong numbering is worse than no result. An exact TVDB episode id can disambiguate it.
    if (mapping == null && (tvdbEpisode == null || parent.segmentIds()?.tvdb == null)) return null
    return PlaybackSegmentEpisode(season, episode, tvdbEpisode, mapping?.takeUnless { it == "default" }, mapping == "default")
}

private fun JSONObject.runtimeMs(): Long? = (optLong("RunTimeTicks") / 10_000).takeIf { it > 0 }

private fun JSONObject.mediaSource(sourceId: String): JSONObject? {
    val sources = optJSONArray("MediaSources") ?: return null
    for (i in 0 until sources.length()) {
        val row = sources.optJSONObject(i) ?: continue
        if (row.optString("Id") == sourceId) return row
    }
    return null
}

private fun JSONObject.matchesSingleSource(sourceId: String): Boolean {
    val sources = optJSONArray("MediaSources") ?: return true
    if (sources.length() == 0) return true
    val only = sources.optJSONObject(0) ?: return false
    return sources.length() == 1 && only.optString("Id") == sourceId
}

internal fun parseEmbySegments(chapters: JSONArray?, isEpisode: Boolean): PlaybackSegmentData {
    if (chapters == null) return PlaybackSegmentData()
    val markers = (0 until chapters.length()).mapNotNull { index ->
        val raw = chapters.optJSONObject(index) ?: return@mapNotNull null
        val type = raw.optString("MarkerType")
        if (type != "IntroStart" && type != "IntroEnd" && type != "CreditsStart") return@mapNotNull null
        val position = raw.opt("StartPositionTicks")
        val ticks = when (position) { is Long -> position; is Int -> position.toLong(); else -> return@mapNotNull null }
        if (ticks < 0) null else type to ticks / 10_000
    }.sortedBy { it.second }
    val intro = mutableListOf<PlaybackSegment>()
    var open: Long? = null
    var duplicateStart = false
    var creditStart: Long? = null
    var duplicateCredits = false
    for ((type, time) in markers) when (type) {
        "IntroStart" -> if (open == null) open = time else duplicateStart = true
        "IntroEnd" -> {
            open?.takeIf { !duplicateStart && time > it }?.let { intro.add(PlaybackSegment(it, time)) }
            open = null
            duplicateStart = false
        }
        "CreditsStart" -> if (creditStart == null) creditStart = time else duplicateCredits = true
    }
    return PlaybackSegmentData(
        intro = intro.takeIf { it.isNotEmpty() }?.let { PlaybackSegmentCandidate(it, allowsAutoSkip = true) },
        credits = creditStart?.let {
            val trusted = isEpisode && !duplicateCredits
            PlaybackSegmentCandidate(listOf(PlaybackSegment(it, toEnd = trusted)),
                allowsAutoSkip = trusted, allowsPrompt = trusted)
        },
    )
}
