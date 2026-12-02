package com.mccray.heyingtv

import android.content.Context

internal enum class LibraryView {
    Media, Collections, Favorites, Folders;

    val supportsFilters: Boolean get() = this == Media || this == Favorites
}

internal enum class LibrarySort { Name, Added, Released, Rating }
internal enum class WatchFilter { All, Unplayed, Played }

private val folderSorts = listOf(LibrarySort.Name, LibrarySort.Added)
internal fun LibraryView.sortOptions(): List<LibrarySort> = if (supportsFilters) LibrarySort.entries else folderSorts

internal data class LibraryFilters(val watch: WatchFilter = WatchFilter.All, val genre: String? = null, val year: Int? = null) {
    val count: Int get() = (if (watch != WatchFilter.All) 1 else 0) + (if (genre != null) 1 else 0) + (if (year != null) 1 else 0)
}

internal data class LibraryQuery(
    val view: LibraryView = LibraryView.Media,
    val sort: LibrarySort = LibrarySort.Name,
    val descending: Boolean = false,
    val filters: LibraryFilters = LibraryFilters(),
    val collectionType: String? = null,
)

internal data class LibraryFacets(val genres: List<String> = emptyList(), val years: List<Int> = emptyList())

internal class LibraryBrowsePreferences(context: Context) {
    private val prefs = context.getSharedPreferences("library_browse_settings", Context.MODE_PRIVATE)

    fun view(library: String, default: LibraryView): LibraryView {
        val saved = prefs.getString("view.$library", null)
        return LibraryView.entries.firstOrNull { it.name == saved } ?: default
    }

    fun sort(library: String, view: LibraryView): Pair<LibrarySort, Boolean> {
        val key = "$library.${view.name}"
        val saved = prefs.getString("sort.$key", null)
        val order = view.sortOptions().firstOrNull { it.name == saved } ?: LibrarySort.Name
        return order to prefs.getBoolean("descending.$key", false)
    }

    fun storeView(library: String, view: LibraryView) {
        prefs.edit().putString("view.$library", view.name).apply()
    }

    fun storeSort(library: String, query: LibraryQuery) {
        val key = "$library.${query.view.name}"
        prefs.edit().putString("sort.$key", query.sort.name).putBoolean("descending.$key", query.descending).apply()
    }
}
