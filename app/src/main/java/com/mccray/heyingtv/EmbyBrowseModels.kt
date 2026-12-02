package com.mccray.heyingtv

internal enum class EmbyKind { MOVIE, SERIES, EPISODE, VIDEO, LIBRARY, SEASON }

internal data class EmbyArtworkRef(val itemId: String, val type: String, val tag: String)

internal data class VideoVersion(val id: String, val label: String, val sourceBadges: List<String>)

internal data class VideoVersions(
    val itemId: String,
    val options: List<VideoVersion>,
    val selectedId: String? = null,
)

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

internal data class DetailPage(
    val item: EmbyItem,
    val seasons: List<EmbyItem> = emptyList(),
    val seasonId: String? = null,
    val episodes: List<EmbyItem> = emptyList(),
    val cast: List<EmbyPerson> = emptyList(),
    val similar: List<EmbyItem> = emptyList(),
    val favoriteBusy: Boolean = false,
    val favoriteError: String? = null,
    val episodesPageError: String? = null,
    val officialRating: String? = null,
    val videoVersions: VideoVersions? = null,
    val episodesInitial: LoadPhase = LoadPhase.Unsubmitted,
    val episodesInitialError: String? = null,
    val episodesAppend: AppendPhase = AppendPhase.End,
    val lockedEpisodeId: String? = null,
    val detailError: String? = null,
) {
    val playItem: EmbyItem?
        get() {
            if (item.isPlayableVideo()) return item
            lockedEpisodeId?.let { id -> episodes.firstOrNull { it.id == id && it.isPlayableVideo() } }?.let { return it }
            return episodes.firstOrNull { it.isPlayableVideo() && !it.played && it.positionMs > 0 }
                ?: episodes.firstOrNull { it.isPlayableVideo() && !it.played }
                ?: episodes.firstOrNull { it.isPlayableVideo() }
        }
}

internal fun EmbyItem.isPlayableVideo(): Boolean =
    kind == EmbyKind.MOVIE || kind == EmbyKind.EPISODE || kind == EmbyKind.VIDEO
