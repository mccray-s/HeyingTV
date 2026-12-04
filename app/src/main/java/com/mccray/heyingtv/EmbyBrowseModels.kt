package com.mccray.heyingtv

internal enum class EmbyKind { MOVIE, SERIES, EPISODE, VIDEO, LIBRARY, SEASON }

internal data class EmbyArtworkRef(val itemId: String, val type: String, val tag: String)

internal data class VideoVersion(
    val id: String,
    val label: String,
    val sourceBadges: List<String>,
    val tracks: List<EmbyTrack> = emptyList(),
    val sourceItemId: String? = null,
)

internal data class VideoVersions(
    val itemId: String,
    val options: List<VideoVersion>,
    val selectedId: String? = null,
    val trackChoice: EmbyTrackChoice = EmbyTrackChoice(),
    val explicitTrackChoice: EmbyTrackChoice = EmbyTrackChoice(),
) {
    val confirmedSource: VideoVersion?
        get() = if (selectedId == null) options.singleOrNull() else options.firstOrNull { it.id == selectedId }

    fun detailTrackOptions(): PlaybackOptions {
        val source = confirmedSource ?: return PlaybackOptions()
        val audio = source.tracks.filter { it.isDetailAudio() }
        val subtitles = source.tracks.filter { it.isDetailSubtitle() }
        return PlaybackOptions(
            audio = if (audio.size < 2) emptyList() else buildList {
                add(PlaybackOption("default", "默认", selected = audio.none { it.index == trackChoice.audioIndex }))
                audio.forEach { add(it.detailOption(trackChoice.audioIndex)) }
            },
            subtitles = if (subtitles.isEmpty() && trackChoice.subtitleIndex != SubtitleOff) emptyList() else buildList {
                val index = trackChoice.subtitleIndex
                add(PlaybackOption("default", "默认", selected = index != SubtitleOff && subtitles.none { it.index == index }))
                add(PlaybackOption(SubtitleOff.toString(), "关闭字幕", selected = index == SubtitleOff))
                subtitles.forEach { add(it.detailOption(index)) }
            },
        )
    }

    fun validTrackChoice(choice: EmbyTrackChoice = trackChoice): EmbyTrackChoice {
        if (choice == EmbyTrackChoice()) return choice
        val source = confirmedSource ?: return EmbyTrackChoice()
        return EmbyTrackChoice(
            audioIndex = choice.audioIndex?.takeIf { index ->
                source.tracks.any { it.index == index && it.isDetailAudio() }
            },
            subtitleIndex = choice.subtitleIndex?.takeIf { index ->
                index == SubtitleOff || source.tracks.any { it.index == index && it.isDetailSubtitle() }
            },
        )
    }
}

private fun EmbyTrack.isDetailAudio(): Boolean = !subtitle && !external
private fun EmbyTrack.isDetailSubtitle(): Boolean = subtitle && mime != null && (!external || playableAsSidecar)
private fun EmbyTrack.detailOption(selectedIndex: Int?): PlaybackOption =
    PlaybackOption(index.toString(), label, selected = selectedIndex == index)

internal data class EmbyItem(
    val id: String,
    val title: String,
    val positionMs: Long,
    val kind: EmbyKind = EmbyKind.VIDEO,
    val overview: String? = null,
    val year: Int? = null,
    val durationMs: Long = 0,
    val poster: EmbyArtworkRef? = null,
    val backdrop: EmbyArtworkRef? = null,
    val thumb: EmbyArtworkRef? = null,
    val seriesTitle: String? = null,
    val seasonNumber: Int? = null,
    val episodeNumber: Int? = null,
    val played: Boolean = false,
    val rating: Float? = null,
    val genres: List<String> = emptyList(),
    val favorite: Boolean = false,
    val logo: EmbyArtworkRef? = null,
    val childCount: Int? = null,
    val unplayedEpisodeCount: Int? = null,
    val seriesContinuing: Boolean = false,
    val seriesEndYear: Int? = null,
    val seriesId: String? = null,
    val playable: Boolean = true,
    val collectionType: String? = null,
) {
    val displayTitle: String
        get() = if (kind != EmbyKind.EPISODE || seriesTitle == null) title else buildString {
            append(seriesTitle)
            if (seasonNumber != null && episodeNumber != null) append(" · S${seasonNumber}E$episodeNumber")
            if (title != seriesTitle) append(" · $title")
        }
    val progress: Float
        get() = when {
            durationMs > 0 && positionMs > 0 -> (positionMs.toDouble() / durationMs).coerceIn(0.0, 1.0).toFloat()
            played -> 1f
            else -> 0f
        }
}

internal data class Dashboard(
    val sections: List<EmbyHomeSection> = emptyList(),
    val warning: String? = null,
    val initial: LoadPhase = LoadPhase.Unsubmitted,
    val initialError: String? = null,
    val defaultLayout: Boolean = false,
)

internal enum class EmbySectionKind { SPOTLIGHT, LIBRARIES, CONTINUE, POSTERS, WIDE }

internal data class EmbyHomeSection(
    val id: String,
    val title: String,
    val kind: EmbySectionKind,
    val items: List<EmbyItem> = emptyList(),
    val hasMore: Boolean = false,
    val loaded: Boolean = false,
    val loading: Boolean = false,
    val error: String? = null,
    val vertical: Boolean = false,
    val totalCount: Int? = null,
    val latestLibrary: EmbyItem? = null,
)

internal fun applyHomeSection(dashboard: Dashboard, updated: EmbyHomeSection): List<EmbyHomeSection> {
    val sections = dashboard.sections
    val index = sections.indexOfFirst { it.id == updated.id }
    if (index < 0) return sections
    val isLegacyLatest = updated.id == "legacy:latest"
    val expandDefault = dashboard.defaultLayout && updated.id == "legacy:libraries"
    val result = sections.toMutableList()
    result[index] = updated
    if ((!isLegacyLatest && !expandDefault) || updated.items.isEmpty()) return result
    val previews = updated.items.map { library ->
        EmbyHomeSection("legacy:library:${library.id}", library.title, EmbySectionKind.POSTERS, latestLibrary = library)
    }
    if (isLegacyLatest) {
        result.removeAt(index)
        result.addAll(index, previews)
    } else {
        val resume = result.indexOfFirst { it.id == "legacy:resume" }
        result.addAll(resume + 1, previews)
    }
    return result
}

internal data class EmbyPerson(val id: String, val name: String, val role: String?, val portrait: EmbyArtworkRef?)

internal data class BrowsePage(
    val items: List<EmbyItem> = emptyList(),
    val query: String = "",
    val pageError: String? = null,
    val totalCount: Int? = null,
    val initial: LoadPhase = LoadPhase.Unsubmitted,
    val initialError: String? = null,
    val append: AppendPhase = AppendPhase.End,
)

internal const val EpisodeRangeSize = 30

internal data class EmbyPlayedState(val played: Boolean, val positionMs: Long) {
    fun applyTo(item: EmbyItem): EmbyItem = item.copy(played = played, positionMs = positionMs)
}

internal data class DetailPage(
    val item: EmbyItem,
    val seasons: List<EmbyItem> = emptyList(),
    val seasonId: String? = null,
    val episodes: List<EmbyItem> = emptyList(),
    val cast: List<EmbyPerson> = emptyList(),
    val similar: List<EmbyItem> = emptyList(),
    val favoriteBusy: Boolean = false,
    val favoriteError: String? = null,
    val playedBusy: Boolean = false,
    val playedError: String? = null,
    val episodesPageError: String? = null,
    val officialRating: String? = null,
    val videoVersions: VideoVersions? = null,
    val episodesInitial: LoadPhase = LoadPhase.Unsubmitted,
    val episodesInitialError: String? = null,
    val episodesAppend: AppendPhase = AppendPhase.End,
    val selectedEpisode: EmbyItem? = null,
    val episodeTotalCount: Int? = null,
    val episodeRangeStart: Int = 0,
    val detailError: String? = null,
) {
    val episodeRangeCount: Int
        get() = (episodeTotalCount ?: 0).let { if (it == 0) 0 else (it - 1) / EpisodeRangeSize + 1 }

    fun canSelectEpisodeRange(start: Int): Boolean =
        episodeRangeCount > 1 && start in 0 until (episodeTotalCount ?: 0) && start % EpisodeRangeSize == 0

    val playItem: EmbyItem?
        get() {
            if (item.isPlayableVideo()) return item
            selectedEpisode?.let { return it }
            if (episodeRangeStart != 0) return null
            return episodes.firstOrNull { it.isPlayableVideo() && it.resumePositionMs != null }
                ?: episodes.firstOrNull { it.isPlayableVideo() && !it.played }
                ?: episodes.firstOrNull { it.isPlayableVideo() }
        }

    fun withEpisodeSelected(id: String): DetailPage {
        if (item.kind != EmbyKind.SERIES || selectedEpisode?.id == id) return this
        val episode = episodes.firstOrNull { it.id == id && it.isPlayableVideo() } ?: return this
        return copy(selectedEpisode = episode, videoVersions = null, playedError = null)
    }

    fun withPlayedState(id: String, state: EmbyPlayedState): DetailPage {
        fun EmbyItem.updated() = if (this.id == id) state.applyTo(this) else this
        val target = selectedEpisode ?: playItem?.takeIf { !item.isPlayableVideo() && it.id == id }
        return copy(item = item.updated(), episodes = episodes.map { it.updated() },
            similar = similar.map { it.updated() }, selectedEpisode = target?.updated())
    }
}

internal fun EmbyHomeSection.withPlayedState(id: String, state: EmbyPlayedState): EmbyHomeSection {
    val index = items.indexOfFirst { it.id == id }
    if (index < 0) return this
    val updated = state.applyTo(items[index])
    return copy(items = items.toMutableList().apply {
        if (kind == EmbySectionKind.CONTINUE && updated.resumePositionMs == null) removeAt(index)
        else this[index] = updated
    })
}

internal fun EmbyItem.isPlayableVideo(): Boolean =
    playable && (kind == EmbyKind.MOVIE || kind == EmbyKind.EPISODE || kind == EmbyKind.VIDEO)

internal val EmbyItem.resumePositionMs: Long?
    get() = positionMs.takeIf { it > 0 && !played && (durationMs <= 0 || it < durationMs) }
