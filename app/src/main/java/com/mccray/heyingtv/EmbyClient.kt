package com.mccray.heyingtv

import java.io.File
import java.io.IOException
import java.io.OutputStream
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.Call
import okhttp3.Callback
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

private const val DefaultHomeLibraryLimit = 30

internal data class EmbyPage(
    val items: List<EmbyItem>, val hasMore: Boolean, val totalCount: Int? = null, val consumed: Int = items.size,
    val rawIds: List<String?> = items.map { it.id }, val rawTotalUnknown: Boolean = totalCount == null,
)
internal data class EmbyHomeConfiguration(
    val sections: List<EmbyHomeSection>, val warning: String? = null, val defaultLayout: Boolean = false,
)
internal enum class EmbyMethod { DirectPlay, DirectStream, Transcode }
internal enum class EmbyReportStage { START, PROGRESS, STOP }
internal data class EmbyOffer(
    val sourceId: String, val label: String, val stream: EmbyStream?, val reason: String?,
    val sourceItemId: String? = stream?.sourceItemId,
)
internal class EmbyException(override val message: String, val status: Int? = null, val invalidJson: Boolean = false) :
    IOException(message)
internal class EmbyMediaAuthenticationException : IOException("Emby 媒体认证已失效")

internal data class EmbySourceVideo(
    val codec: String?,
    val width: Int,
    val height: Int,
    val frameRate: Double?,
    val range: String?,
    val color: String?,
    val bitDepth: Int?,
) {
    fun summary(): String = listOfNotNull(codec,
        if (width > 0 && height > 0) "${width}×${height}" else null,
        frameRate?.let { "$it fps" }, range, color, bitDepth?.let { "$it bit" }).joinToString(" · ")
}

internal class EmbyStream(
    val item: EmbyItem,
    val method: EmbyMethod,
    val url: HttpUrl,
    val hls: Boolean,
    val sourceVideo: EmbySourceVideo?,
    val startPositionMs: Long,
    internal val sourceId: String,
    internal val playSessionId: String,
    internal val liveStreamId: String?,
    internal val audioStreamIndex: Int?,
    internal val tracks: List<EmbyTrack>,
    internal val choice: EmbyTrackChoice,
    internal val diskCacheKey: String? = null,
    internal val preloadEligible: Boolean = false,
    internal val sourceItemId: String? = null,
    internal val sourceDurationMs: Long = 0,
    internal val sourceSegments: PlaybackSegmentData? = null,
)

/** Passwords are only sent during login; session tokens are never added to our URLs or errors. */
internal class EmbyClient private constructor(
    private val base: HttpUrl,
    private val userId: String,
    private val deviceId: String,
    private val credentials: Credentials,
) {
    val serverHost: String get() = base.host
    val danmakuNamespace by lazy { danmakuBindingKey(base.toString(), userId) }
    fun libraryBrowseKey(libraryId: String): String =
        danmakuBindingKey("library-browse-v1", danmakuNamespace, libraryId)

    val mediaClient = scopedClient(base, credentials, media = true)

    // The scoped interceptor follows each hop through this guard, including manifest children.
    fun mediaClientFor(stream: EmbyStream): OkHttpClient =
        if (stream.method == EmbyMethod.Transcode) mediaClient else originalMediaClient

    private val originalMediaClient by lazy {
        mediaClient.newBuilder().addInterceptor { chain ->
            val request = chain.request()
            val url = request.url
            if (sameOrigin(base, url) && (0 until url.querySize).any { index ->
                url.queryParameterName(index).equals("VideoCodec", true) &&
                    !url.queryParameterValue(index).equals("copy", true)
            }) throw EmbyException("未确认视频转码，已阻止该媒体请求。")
            chain.proceed(request)
        }.build()
    }
    private val apiClient = scopedClient(base, credentials, media = false)
        .newBuilder().callTimeout(25, TimeUnit.SECONDS).build()
    private var modernHomeSupported: Boolean? = null
    private val folderArtworkCache = LinkedHashMap<String, EmbyArtworkRef?>(16, 0.75f, true)
    private val folderArtworkQueries = Semaphore(3)
    private data class LibraryTotal(val type: String?, val count: Int?, val checkedAt: Long)
    private val libraryTotals = LinkedHashMap<String, LibraryTotal>(16, 0.75f, true)
    private val libraryTotalQueries = Semaphore(3)

    suspend fun libraries(): List<EmbyItem> = get(
        endpoint("Users", userId, "Views").newBuilder().addQueryParameter("IncludeExternalContent", "false")
            .addQueryParameter("EnableImages", "true").addQueryParameter("Fields", "ChildCount").build(),
    ).items().filterNot { it.optString("CollectionType") in nonVideoCollections }
        .map { it.toEmbyItem(EmbyKind.LIBRARY) }.toList()

    suspend fun homeSections(): EmbyHomeConfiguration {
        if (supportsModernHome() == false) return legacyHomeSections(modernFailed = false)
        val request = Request.Builder().url(endpoint("Users", userId, "HomeSections")).build()
        val sections = try {
            apiClient.decode(request, "[]", ::JSONArray)
        } catch (error: EmbyException) {
            if (error.status == 401) throw error
            return legacyHomeSections(modernFailed = error.status !in setOf(404, 405, 501))
        }
        if (sections.length() == 0) return legacyHomeSections(modernFailed = false)
        return EmbyHomeConfiguration(sections.objects().mapNotNull { it.toHomeSection() }.distinctBy { it.id }.toList())
    }

    private suspend fun supportsModernHome(): Boolean? {
        modernHomeSupported?.let { return it }
        val version = withTimeoutOrNull(3_000) {
            try {
                get(endpoint("System", "Info", "Public")).stringOrNull("Version")
            } catch (failure: EmbyException) {
                if (failure.status == 401) throw failure
                null
            }
        } ?: return null
        val parts = version.split('.', limit = 3)
        val major = parts.firstOrNull()?.toIntOrNull() ?: return null
        val minor = parts.getOrNull(1)?.toIntOrNull() ?: return null
        // Some 4.9 servers return 500 instead of 404 for the unsupported HomeSections API.
        return (major > 4 || major == 4 && minor >= 10).also { modernHomeSupported = it }
    }

    private suspend fun legacyHomeSections(modernFailed: Boolean): EmbyHomeConfiguration {
        var preferencesFailed = false
        val prefs = try {
            val response = get(endpoint("DisplayPreferences", "usersettings").newBuilder()
                .addQueryParameter("UserId", userId).addQueryParameter("Client", "emby").build())
            response.optJSONObject("CustomPrefs").also {
                if (it == null && !response.isNull("CustomPrefs")) throw EmbyException("服务器返回了无效的首页设置。")
            }
        } catch (error: EmbyException) {
            if (error.status == 401) throw error
            preferencesFailed = error.status !in setOf(404, 405, 501)
            null
        }
        val order = if (prefs == null) emptyList() else (0..9).mapNotNull { prefs.stringOrNull("homesection$it") }
        if (order.isEmpty()) {
            val sections = listOf(
                EmbyHomeSection("legacy:spotlight", "精选推荐", EmbySectionKind.SPOTLIGHT),
                EmbyHomeSection("legacy:libraries", "我的媒体", EmbySectionKind.LIBRARIES),
                EmbyHomeSection("legacy:resume", "继续观看", EmbySectionKind.CONTINUE),
            )
            val warning = if (modernFailed || preferencesFailed) "服务器未能提供首页配置，暂时显示默认栏目。" else null
            return EmbyHomeConfiguration(sections, warning, defaultLayout = true)
        }
        val resolved = order.mapNotNull { name ->
            when (name.lowercase()) {
                "spotlight" -> EmbyHomeSection("legacy:spotlight", "精选推荐", EmbySectionKind.SPOTLIGHT)
                "mymedia", "mymediasmall" -> EmbyHomeSection("legacy:libraries", "我的媒体", EmbySectionKind.LIBRARIES)
                "resume", "resumevideo" -> EmbyHomeSection("legacy:resume", "继续观看", EmbySectionKind.CONTINUE)
                "nextup" -> EmbyHomeSection("legacy:nextup", "接下来观看", EmbySectionKind.CONTINUE)
                "latestmedia", "latest" -> EmbyHomeSection("legacy:latest", "最近加入", EmbySectionKind.POSTERS)
                else -> null
            }
        }.distinctBy { it.id }
        return EmbyHomeConfiguration(resolved)
    }

    suspend fun sectionItems(section: EmbyHomeSection, start: Int, limit: Int): EmbyPage {
        section.latestLibrary?.let { library ->
            return browse(0, DefaultHomeLibraryLimit, parentId = library.id, recent = true)
                .let { it.copy(items = it.items.take(DefaultHomeLibraryLimit), hasMore = false) }
        }
        return when (section.id) {
            "legacy:libraries" -> libraries().let { EmbyPage(it, false, it.size) }
            "legacy:resume" -> browse(start, limit, resumable = true)
            "legacy:nextup" -> get(itemQuery(endpoint("Shows", "NextUp"), start, limit).build()).toPage(start, limit)
            "legacy:latest" -> legacyLatestLibraries().let { EmbyPage(it, false, it.size) }
            "legacy:spotlight" -> browse(0, 12, recent = true).let { recent ->
                val items = recent.items.filter { it.backdrop != null }.ifEmpty { recent.items }.take(limit)
                EmbyPage(items, false, items.size)
            }
            else -> get(itemQuery(endpoint("Users", userId, "Sections", section.id, "Items"), start, limit).build())
                .toPage(start, limit, videoOnly = true, librarySection = section.kind == EmbySectionKind.LIBRARIES)
        }
    }

    private suspend fun legacyLatestLibraries(): List<EmbyItem> {
        val excluded = try {
            get(endpoint("Users", userId)).optJSONObject("Configuration")?.optJSONArray("LatestItemsExcludes")
        } catch (failure: EmbyException) {
            if (failure.status == 401) throw failure
            if (failure.status !in setOf(404, 405, 501)) throw failure
            null
        }
        val excludedIds = if (excluded == null) emptySet() else
            (0 until excluded.length()).mapTo(HashSet()) { excluded.optString(it) }
        return libraries().filterNot { it.id in excludedIds }
    }

    suspend fun detailPage(id: String): DetailPage {
        val media = get(endpoint("Users", userId, "Items", id).newBuilder()
            .addQueryParameter("Fields", "People,Overview,Genres,CommunityRating,ProductionYear,RunTimeTicks,OfficialRating,MediaSources,MediaStreams").build())
        return DetailPage(
            item = media.toEmbyItem(),
            cast = media.people(),
            officialRating = media.stringOrNull("OfficialRating")?.let { safeText(it, "").ifBlank { null } },
            videoVersions = media.videoVersions(id).takeIf { it.isNotEmpty() }?.let { VideoVersions(id, it) },
        )
    }

    suspend fun videoVersions(itemId: String): List<VideoVersion> =
        get(endpoint("Items", itemId, "PlaybackInfo").newBuilder().addQueryParameter("UserId", userId).build())
            .videoVersions(itemId)

    suspend fun similar(id: String): List<EmbyItem> =
        get(itemQuery(endpoint("Items", id, "Similar"), 0, 18).build())
            .toPage(0, 18, videoOnly = true).items

    suspend fun setFavorite(id: String, favorite: Boolean): Boolean {
        val url = endpoint("Users", userId, "FavoriteItems", id)
        val result = if (favorite) post(url, JSONObject()) else apiClient.json(Request.Builder().url(url).delete().build())
        if (result.has("IsFavorite")) return result.optBoolean("IsFavorite")
        return details(id).favorite
    }

    suspend fun setPlayed(id: String, played: Boolean): EmbyPlayedState {
        val url = endpoint("Users", userId, "PlayedItems", id)
        val result = if (played) post(url, JSONObject())
            else apiClient.json(Request.Builder().url(url).delete().build())
        return result.playedState()
            ?: get(endpoint("Users", userId, "Items", id)).optJSONObject("UserData")?.playedState()
            ?: throw EmbyException("Emby 未返回完整的观看状态，请重试。")
    }

    suspend fun browse(
        start: Int,
        limit: Int,
        term: String = "",
        parentId: String? = null,
        resumable: Boolean = false,
        recent: Boolean = false,
        folderView: Boolean = parentId != null && !recent,
        libraryQuery: LibraryQuery? = null,
    ): EmbyPage {
        if (libraryQuery != null && parentId != null && term.isBlank() && !resumable && !recent) {
            val builder = libraryItemQuery(itemQuery(endpoint("Items"), start, limit), parentId, libraryQuery)
            return get(builder.build()).toPage(start, limit,
                videoOnly = libraryQuery.view.supportsFilters)
        }
        val flattened = parentId != null && !recent && !folderView
        val types = when {
            resumable -> "Movie,Episode,Video"
            term.isNotBlank() -> "Movie,Series,Episode,Video"
            recent -> "Movie,Series,Video"
            folderView && parentId != null -> "Movie,Series,Video,Episode,Folder,BoxSet"
            else -> "Movie,Series,Video"
        }
        val builder = itemQuery(endpoint("Items"), start, limit)
            .addQueryParameter("Recursive", (parentId == null || recent || flattened).toString())
            .addQueryParameter("IncludeItemTypes", types)
            .addQueryParameter("SortBy", when {
                resumable -> "DatePlayed"
                recent -> "DateCreated"
                else -> "SortName"
            })
            .addQueryParameter("SortOrder", if (resumable || recent) "Descending" else "Ascending")
        parentId?.let { builder.addQueryParameter("ParentId", it) }
        if (flattened) builder.addQueryParameter("GroupItemsIntoCollections", "false")
        if (term.isNotBlank()) builder.addQueryParameter("SearchTerm", term)
        if (resumable) builder.addQueryParameter("Filters", "IsResumable")
        return get(builder.build()).toPage(start, limit, videoOnly = flattened)
    }

    suspend fun libraryHasItems(parentId: String, query: LibraryQuery): Boolean =
        libraryProbe(parentId, query, totalCount = false).items().any()

    /** Home uses the same media scope as the unfiltered Media tab, not ChildCount of its root folder. */
    suspend fun libraryMediaCount(libraryId: String, collectionType: String?): Int? {
        fun cached(): LibraryTotal? = synchronized(libraryTotals) {
            libraryTotals[libraryId]?.takeIf {
                it.type == collectionType && System.nanoTime() - it.checkedAt < TimeUnit.MINUTES.toNanos(2)
            }
        }
        cached()?.let { return it.count }
        return libraryTotalQueries.withPermit {
            cached()?.let { return@withPermit it.count }
            val query = LibraryQuery(collectionType = collectionType)
            val total = libraryProbe(libraryId, query, totalCount = true).toPage(0, 1, videoOnly = true).totalCount
            synchronized(libraryTotals) {
                libraryTotals[libraryId] = LibraryTotal(collectionType, total, System.nanoTime())
                if (libraryTotals.size > 128) {
                    val oldest = libraryTotals.entries.iterator()
                    oldest.next()
                    oldest.remove()
                }
            }
            total
        }
    }

    private suspend fun libraryProbe(parentId: String, query: LibraryQuery, totalCount: Boolean): JSONObject {
        val builder = endpoint("Items").newBuilder()
            .addQueryParameter("UserId", userId)
            .addQueryParameter("Limit", "1")
            .addQueryParameter("EnableTotalRecordCount", totalCount.toString())
            .addQueryParameter("EnableUserData", "false")
            .addQueryParameter("EnableImages", "false")
        return get(libraryItemQuery(builder, parentId, query).build())
    }

    suspend fun libraryFacets(parentId: String, collectionType: String?): LibraryFacets = coroutineScope {
        fun request(vararg path: String) = endpoint(*path).newBuilder()
            .addQueryParameter("UserId", userId)
            .addQueryParameter("ParentId", parentId)
            .addQueryParameter("IncludeItemTypes", libraryMediaTypes(collectionType))

        suspend fun facetJson(url: HttpUrl): JSONObject =
            apiClient.json(Request.Builder().url(url).header("Accept", "application/json").build())

        suspend fun aggregate(name: String): JSONObject? = try {
            facetJson(request("Items", name).build())
        } catch (failure: EmbyException) {
            if (!failure.isFacetEndpointIncompatible()) throw failure
            null
        }

        suspend fun itemsAt(name: String): Sequence<JSONObject> = facetJson(request(name)
            .addQueryParameter("Recursive", "true")
            .addQueryParameter("EnableImages", "false")
            .addQueryParameter("EnableUserData", "false")
            .build()).items()

        val modern = aggregate("Filters2")
        val modernGenres = modern?.optJSONArray("Genres")
        val legacy = if (modernGenres == null) aggregate("Filters") else null
        val genres = async {
            val values = modernGenres ?: legacy?.optJSONArray("Genres")
            val names = if (values != null) (0 until values.length()).asSequence().mapNotNull { index ->
                when (val value = values.opt(index)) {
                    is String -> value
                    is JSONObject -> value.stringOrNull("Name")
                    else -> null
                }
            } else itemsAt("Genres").mapNotNull { it.stringOrNull("Name") }
            names.map(String::trim).filter(String::isNotEmpty).distinct().sorted().toList()
        }
        val years = async {
            val values = modern?.optJSONArray("Years") ?: legacy?.optJSONArray("Years")
            val available = if (values != null) values.facetYears() else try {
                // Filters2 normally omits Years; use the scoped year inventory, not pages of movies.
                itemsAt("Years").mapNotNull {
                    it.optInt("ProductionYear", -1).takeIf { year -> year > 0 }
                        ?: it.stringOrNull("Name")?.toIntOrNull()
                }.toList()
            } catch (failure: EmbyException) {
                if (modernGenres == null || !failure.isFacetEndpointIncompatible()) throw failure
                aggregate("Filters")?.optJSONArray("Years")?.facetYears() ?: throw failure
            }
            available.filter { it > 0 }.distinct().sortedDescending()
        }
        LibraryFacets(genres.await(), years.await())
    }

    private fun EmbyException.isFacetEndpointIncompatible(): Boolean =
        invalidJson || status == 400 || status == 404 || status == 405 || status == 501

    private fun JSONArray.facetYears(): List<Int> = (0 until length()).mapNotNull { index ->
        opt(index)?.toString()?.toIntOrNull()
    }

    private fun libraryMediaTypes(collectionType: String?): String = when (collectionType?.lowercase()) {
        "movies" -> "Movie,Video"
        "tvshows" -> "Series"
        else -> "Movie,Series,Video"
    }

    private fun libraryItemQuery(
        builder: HttpUrl.Builder,
        parentId: String,
        query: LibraryQuery,
    ): HttpUrl.Builder = builder.apply {
        addQueryParameter("ParentId", parentId)
        addQueryParameter("Recursive", (query.view != LibraryView.Folders).toString())
        addQueryParameter("IncludeItemTypes", when (query.view) {
            LibraryView.Folders -> "Movie,Series,Video,Episode,Folder,BoxSet"
            LibraryView.Collections -> "BoxSet"
            else -> libraryMediaTypes(query.collectionType)
        })
        if (query.view != LibraryView.Folders) addQueryParameter("GroupItemsIntoCollections", "false")
        val sort = query.sort.takeIf { it in query.view.sortOptions() } ?: LibrarySort.Name
        val field = when (sort) {
            LibrarySort.Name -> "SortName"
            LibrarySort.Added -> "DateCreated"
            LibrarySort.Released -> "PremiereDate"
            LibrarySort.Rating -> "CommunityRating"
        }
        val order = if (query.descending) "Descending" else "Ascending"
        // Keep equal dates/ratings stable across pages, independently of the primary direction.
        addQueryParameter("SortBy", if (sort == LibrarySort.Name) field else "$field,SortName")
        addQueryParameter("SortOrder", if (sort == LibrarySort.Name) order else "$order,Ascending")
        if (query.view == LibraryView.Favorites) addQueryParameter("IsFavorite", "true")
        if (query.view.supportsFilters) {
            when (query.filters.watch) {
                WatchFilter.All -> Unit
                WatchFilter.Unplayed -> addQueryParameter("Filters", "IsUnplayed")
                WatchFilter.Played -> addQueryParameter("Filters", "IsPlayed")
            }
            query.filters.genre?.let { addQueryParameter("Genres", it) }
            query.filters.year?.let { addQueryParameter("Years", it.toString()) }
        }
    }

    suspend fun details(id: String): EmbyItem = get(endpoint("Users", userId, "Items", id)).toEmbyItem()

    internal suspend fun segmentItem(id: String, chapters: Boolean): JSONObject =
        get(endpoint("Users", userId, "Items", id).newBuilder()
            .addQueryParameter("Fields", if (chapters) "ProviderIds,RunTimeTicks,MediaSources,Chapters" else "ProviderIds,RunTimeTicks")
            .build())

    suspend fun seasons(seriesId: String): List<EmbyItem> = get(
        itemQuery(endpoint("Shows", seriesId, "Seasons")).build(),
    ).items().map { it.toEmbyItem(EmbyKind.SEASON) }.toList()

    suspend fun episodes(seriesId: String, seasonId: String?, start: Int, limit: Int): EmbyPage {
        val query = itemQuery(endpoint("Shows", seriesId, "Episodes"), start, limit)
            .addQueryParameter("EnableTotalRecordCount", "true")
        seasonId?.let { query.addQueryParameter("SeasonId", it) }
        return get(query.build()).toPage(start, limit, episodesOnly = true)
    }

    internal val artworkClient = apiClient

    suspend fun downloadSeekThumbnailArchive(itemId: String, destination: File): Boolean = withContext(Dispatchers.IO) {
        val url = endpoint("Videos", itemId, "index.bif").newBuilder()
            .addQueryParameter("Width", "320").build()
        destination.outputStream().use { apiClient.copySeekThumbnailArchive(url, it) }
    }

    suspend fun folderArtwork(folderId: String): EmbyArtworkRef? {
        synchronized(folderArtworkCache) {
            if (folderArtworkCache.containsKey(folderId)) return folderArtworkCache[folderId]
        }
        return folderArtworkQueries.withPermit {
            synchronized(folderArtworkCache) {
                if (folderArtworkCache.containsKey(folderId)) return@withPermit folderArtworkCache[folderId]
            }
            val url = endpoint("Items").newBuilder()
                .addQueryParameter("UserId", userId)
                .addQueryParameter("ParentId", folderId)
                .addQueryParameter("Recursive", "true")
                .addQueryParameter("GroupItemsIntoCollections", "false")
                .addQueryParameter("IncludeItemTypes", "Movie,Series,Video,Episode")
                .addQueryParameter("Limit", "4")
                .addQueryParameter("EnableTotalRecordCount", "false")
                .addQueryParameter("EnableUserData", "false")
                .addQueryParameter("EnableImages", "true")
                .addQueryParameter("EnableImageTypes", "Primary,Thumb,Backdrop")
                .addQueryParameter("ImageTypeLimit", "1")
                .build()
            val cover = get(url).items().firstNotNullOfOrNull {
                val item = it.toEmbyItem()
                item.poster ?: item.thumb ?: item.backdrop
            }
            synchronized(folderArtworkCache) {
                folderArtworkCache[folderId] = cover
                if (folderArtworkCache.size > 128) {
                    val entries = folderArtworkCache.entries.iterator()
                    entries.next()
                    entries.remove()
                }
            }
            cover
        }
    }

    fun artworkUrl(artwork: EmbyArtworkRef, maxWidth: Int): HttpUrl =
        endpoint("Items", artwork.itemId, "Images", artwork.type).newBuilder().apply {
            if (artwork.type == "Backdrop") addPathSegment("0")
            addQueryParameter("tag", artwork.tag)
            addQueryParameter("maxWidth", maxWidth.toString())
            addQueryParameter("maxHeight", (maxWidth * 3 / 2).toString())
            addQueryParameter("quality", "85")
        }.build()

    private fun itemQuery(url: HttpUrl, start: Int? = null, limit: Int? = null): HttpUrl.Builder =
        url.newBuilder().addQueryParameter("UserId", userId)
            .addQueryParameter("Fields", "Overview,Genres,CommunityRating,ProductionYear,RunTimeTicks,ChildCount,Status,EndDate,SeriesId,MediaSources")
            .addQueryParameter("EnableUserData", "true")
            .addQueryParameter("EnableImages", "true")
            .addQueryParameter("ImageTypeLimit", "1").apply {
                start?.let { addQueryParameter("StartIndex", it.toString()) }
                limit?.let { addQueryParameter("Limit", it.toString()) }
            }

    private suspend fun get(url: HttpUrl): JSONObject = apiClient.json(Request.Builder().url(url).build())

    private suspend fun cacheRevision(itemId: String): String? = withTimeoutOrNull(1_200L) {
        try {
            val url = endpoint("Users", userId, "Items", itemId).newBuilder()
                .addQueryParameter("EnableImages", "false").addQueryParameter("EnableUserData", "false").build()
            val item = get(url)
            if (item.stringOrNull("Id") == itemId) item.stringOrNull("DateModified") ?: item.stringOrNull("Etag") else null
        } catch (error: EmbyException) {
            if (error.status == 401) throw error
            null
        } catch (_: IOException) {
            null
        }
    }

    suspend fun offers(
        item: EmbyItem,
        profile: JSONObject,
        sourceId: String? = null,
        minimumMethod: EmbyMethod = EmbyMethod.DirectPlay,
        choice: EmbyTrackChoice = EmbyTrackChoice(),
        diskCacheEnabled: Boolean = false,
        forPreload: Boolean = false,
        preferredSourceId: String? = null,
        timing: PlaybackTiming? = null,
        rememberedTracks: ((String, List<EmbyTrack>) -> EmbyTrackChoice)? = null,
    ): List<EmbyOffer> = coroutineScope {
        // Negotiate every version first; subsequent attempts can pin the user's chosen source.
        // Copy is an explicit codec, not AllowVideoStreamCopy (which is only permission).
        val transcode = minimumMethod == EmbyMethod.Transcode
        // Emby publishes the revision on BaseItemDto, not on the PlaybackInfo MediaSourceInfo.
        val revision = if (diskCacheEnabled && minimumMethod == EmbyMethod.DirectPlay && !forPreload) {
            async(start = CoroutineStart.LAZY) { cacheRevision(item.id) }
        } else null
        val body = JSONObject().put("UserId", userId).put("DeviceProfile", profile)
            .put("StartTimeTicks", item.positionMs.coerceIn(0, Long.MAX_VALUE / 10_000) * 10_000)
            .put("IsPlayback", true).put("AutoOpenLiveStream", false)
            .put("EnableDirectPlay", minimumMethod == EmbyMethod.DirectPlay)
            .put("EnableDirectStream", !transcode && !forPreload).put("EnableTranscoding", !forPreload)
            .put("AllowVideoStreamCopy", !transcode).put("AllowAudioStreamCopy", true)
            .put("AllowInterlacedVideoStreamCopy", false)
            .put("SubtitleStreamIndex", -1)
        if (sourceId != null) body.put("MediaSourceId", sourceId)
        choice.audioIndex?.let { body.put("AudioStreamIndex", it) }
        val result = post(endpoint("Items", item.id, "PlaybackInfo"), body)
        timing?.markNegotiated()
        val session = result.stringOrNull("PlaySessionId") ?: throw EmbyException("服务器未返回播放会话")
        val sources = result.optJSONArray("MediaSources") ?: throw EmbyException("服务器未返回媒体版本")
        if (sources.length() == 0 && sourceId == null) throw EmbyException("没有可播放的媒体版本")
        val offers = ArrayList<EmbyOffer>(sources.length())
        val explicitChoice = choice
        val ambiguousSources = HashSet<String>()
        for ((i, entry) in sources.playableSources().withIndex()) {
            val (id, source) = entry
            if (sourceId != null && id != sourceId) continue
            val mediaStreams = source.optJSONArray("MediaStreams")
            val video = mediaStreams?.objects()?.firstOrNull { it.optString("Type") == "Video" }
            val tracks = mediaStreams?.objects()?.mapNotNull { it.playbackTrack(item.id, id) }?.toList().orEmpty()
            val remembered = rememberedTracks?.invoke(id, tracks) ?: EmbyTrackChoice()
            var choice = EmbyTrackChoice(explicitChoice.audioIndex ?: remembered.audioIndex,
                explicitChoice.subtitleIndex ?: remembered.subtitleIndex)
            if (choice.audioIndex != null && tracks.none { !it.subtitle && it.index == choice.audioIndex })
                throw EmbyException("所选音轨已不可用。")
            if (choice.subtitleIndex != null && choice.subtitleIndex != SubtitleOff &&
                tracks.none { it.subtitle && it.index == choice.subtitleIndex }) throw EmbyException("所选字幕已不可用。")
            val sourceVideo = video?.sourceVideo()
            val label = safeText(source.optString("Name"), "").ifBlank {
                val description = safeText(sourceVideo?.summary().orEmpty(), "视频格式未知")
                "版本 ${i + 1} · $description"
            }
            val method: EmbyMethod
            val url: HttpUrl
            val hls: Boolean
            val container = source.optString("Container").lowercase()
            val remote = source.optBoolean("IsRemote") || container == "strm" ||
                source.optString("Protocol").let { it.equals("Http", true) || it.equals("Https", true) } ||
                source.optString("Path").let { it.startsWith("http", true) || it.endsWith(".strm", true) }
            val knownFileContainer = container in progressiveContainers
            val mime = source.optString("MimeType").substringBefore(';').trim().lowercase()
            val knownHls = container in setOf("hls", "m3u8") || "mpegurl" in mime
            val knownProgressive = knownFileContainer || mime in progressiveMimeTypes
            if (minimumMethod == EmbyMethod.DirectPlay &&
                (source.optBoolean("SupportsDirectPlay") || remote && source.optBoolean("SupportsDirectStream"))) {
                method = EmbyMethod.DirectPlay
                // Static=true has a documented no-encoding guarantee, unlike an arbitrary DirectStreamUrl.
                url = endpoint("Videos", item.id, "stream").newBuilder()
                    .addQueryParameter("Static", "true").addQueryParameter("MediaSourceId", id)
                    .addQueryParameter("PlaySessionId", session).addQueryParameter("DeviceId", deviceId).build()
                // Classify only the source selected after method ranking, never every version.
                val ambiguous = !knownHls && !knownProgressive && remote
                if (ambiguous && !source.optBoolean("IsInfiniteStream") && !source.optBoolean("IsLooping") &&
                    !source.optBoolean("RequiresOpening") && !source.optBoolean("RequiresClosing") &&
                    source.stringOrNull("LiveStreamId") == null) {
                    ambiguousSources.add(id)
                } else if (forPreload && !knownHls && !knownProgressive) {
                    offers.add(EmbyOffer(id, label, null, "此版本需在播放时确认媒体格式"))
                    continue
                }
                hls = knownHls
            } else {
                if (forPreload) {
                    offers.add(EmbyOffer(id, label, null, "此版本不能直接播放"))
                    continue
                }
                val raw = source.stringOrNull("TranscodingUrl")
                if (raw == null || !source.optBoolean("SupportsTranscoding")) {
                    offers.add(EmbyOffer(id, label, null, "此版本没有可用的${if (transcode) "视频转码" else "视频直拷"}方案"))
                    continue
                }
                val negotiated = resolveMediaUrl(base, raw, credentials.token)
                val path = negotiated.encodedPath.lowercase()
                if (!path.endsWith(".m3u8")) {
                    offers.add(EmbyOffer(id, label, null, "服务器没有提供受支持的 HLS 方案"))
                    continue
                }
                // Copy cannot repair an unsupported video decoder. Only offer it for advertised codecs.
                val supported = profile.optJSONArray("DirectPlayProfiles")?.objects()?.any {
                    it.optString("VideoCodec").split(',').any { codec -> codec.equals(video?.optString("Codec"), true) }
                } == true
                if (!transcode && !supported) {
                    offers.add(EmbyOffer(id, label, null, "设备未声明支持此视频编码；需确认后尝试视频转码"))
                    continue
                }
                method = if (transcode) EmbyMethod.Transcode else EmbyMethod.DirectStream
                val builder = negotiated.newBuilder()
                // No burn-in, offset, scaling, or ambiguous auto-copy. Segments inherit these parameters.
                listOf("VideoCodec", "StartTimeTicks", "SubtitleStreamIndex", "SubtitleMethod",
                    "MediaSourceId", "PlaySessionId", "DeviceId", "AllowVideoStreamCopy",
                    "EnableAutoStreamCopy").forEach { builder.removeQueryIgnoreCase(negotiated, it) }
                if (!transcode) {
                    listOf("Width", "Height", "MaxWidth", "MaxHeight", "VideoBitrate", "MaxVideoBitDepth",
                        "Profile", "Level", "MaxFramerate").forEach { builder.removeQueryIgnoreCase(negotiated, it) }
                }
                builder.addQueryParameter("VideoCodec", if (transcode) "h264" else "copy")
                    .addQueryParameter("AllowVideoStreamCopy", (!transcode).toString())
                    .addQueryParameter("EnableAutoStreamCopy", (!transcode).toString())
                    // This URL uses a zero-based timeline; Media3 seeks exactly to the agreed position.
                    .addQueryParameter("StartTimeTicks", "0").addQueryParameter("SubtitleStreamIndex", "-1")
                    .addQueryParameter("MediaSourceId", id).addQueryParameter("PlaySessionId", session)
                    .addQueryParameter("DeviceId", deviceId)
                choice.audioIndex?.let {
                    builder.removeQueryIgnoreCase(negotiated, "AudioStreamIndex")
                    builder.addQueryParameter("AudioStreamIndex", it.toString())
                }
                url = builder.build()
                hls = true
            }
            val audioIndex = if (method != EmbyMethod.DirectPlay) {
                url.queryParameterNames.firstOrNull { it.equals("AudioStreamIndex", true) }?.let { url.queryParameter(it)?.toIntOrNull() }
            } else null
            // Memory is best effort. An explicit requested track still reports unsupported delivery.
            val rememberedSubtitle = tracks.firstOrNull { it.subtitle && it.index == choice.subtitleIndex }
            if (rememberedSubtitle != null && (method != EmbyMethod.DirectPlay || rememberedSubtitle.external) &&
                !rememberedSubtitle.playableAsSidecar && explicitChoice.subtitleIndex == null) {
                choice = choice.copy(subtitleIndex = null)
            }
            val selectedSubtitle = tracks.firstOrNull { it.subtitle && it.index == choice.subtitleIndex }
            if (selectedSubtitle != null && (method != EmbyMethod.DirectPlay || selectedSubtitle.external) &&
                !selectedSubtitle.playableAsSidecar) throw EmbyException("此供流方式不能单独加载所选字幕。")
            val preloadEligible = method == EmbyMethod.DirectPlay && (knownProgressive || remote || hls) &&
                !source.optBoolean("IsInfiniteStream") && !source.optBoolean("IsLooping") &&
                !source.optBoolean("RequiresOpening") && !source.optBoolean("RequiresClosing") &&
                source.stringOrNull("LiveStreamId") == null
            // The rolling window owns progressive sources; a durable resource key has no reader there.
            val cacheKey = if (revision != null && !preloadEligible && method == EmbyMethod.DirectPlay && !remote && !hls) {
                playbackDiskCacheKey(base, userId, item.id, id, source, method, url, hls)
                    ?: playbackDiskCacheKey(base, userId, item.id, id, source, method, url, hls, revision.await())
            } else null
            offers.add(EmbyOffer(id, label, EmbyStream(item, method, url, hls, sourceVideo,
                item.positionMs.coerceAtLeast(0), id, session, source.stringOrNull("LiveStreamId"),
                audioIndex, tracks, choice, cacheKey, preloadEligible, sourceItemId = source.stringOrNull("ItemId"),
                sourceDurationMs = source.optLong("RunTimeTicks").coerceAtLeast(0) / 10_000,
                sourceSegments = source.optJSONArray("Chapters")?.let {
                    parseEmbySegments(it, isEpisode = item.kind == EmbyKind.EPISODE)
                        .takeIf { data -> data.intro != null || data.credits != null }
                }), null))
        }
        revision?.cancel()
        if (offers.isEmpty()) throw EmbyException(if (sourceId == null) "没有匹配的媒体版本" else "所选媒体版本已不可用。")
        // Don't move an unverified preload default behind a warmable alternate version.
        if (!forPreload) offers.sortBy { it.stream?.method?.ordinal ?: Int.MAX_VALUE }
        val selected = preferredSourceId?.let { preferred ->
            offers.firstOrNull { it.sourceId == preferred }
        } ?: if (forPreload) offers.first() else offers.firstOrNull { it.stream != null }
        val selectedStream = selected?.stream
        val probedHls = if (selectedStream != null && selectedStream.sourceId in ambiguousSources) {
            originalMediaClient.probeHls(selectedStream.url, if (forPreload) 3 else 8).also {
                timing?.markProbed()
            }
        } else null
        for ((index, offer) in offers.withIndex()) {
            if (offer.sourceId !in ambiguousSources) continue
            if (forPreload && (offer !== selected || probedHls == null)) {
                offers[index] = offer.copy(stream = null, reason = "此版本需在播放时确认媒体格式")
                continue
            }
            if (offer !== selected || probedHls != true) continue
            val stream = checkNotNull(offer.stream)
            offers[index] = offer.copy(stream = EmbyStream(stream.item, stream.method, stream.url, true, stream.sourceVideo,
                stream.startPositionMs, stream.sourceId, stream.playSessionId, stream.liveStreamId,
                stream.audioStreamIndex, stream.tracks, stream.choice, stream.diskCacheKey, stream.preloadEligible,
                stream.sourceItemId, stream.sourceDurationMs, stream.sourceSegments))
        }
        if (preferredSourceId != null) {
            val preferred = offers.indexOfFirst { it.sourceId == preferredSourceId }
            if (preferred > 0) offers.add(0, offers.removeAt(preferred))
        }
        offers
    }

    suspend fun report(stream: EmbyStream, stage: EmbyReportStage, positionMs: Long, paused: Boolean,
        seekable: Boolean, event: String? = null, selected: EmbyTrackChoice = EmbyTrackChoice(), playbackRate: Float = 1f) {
        val body = JSONObject().put("ItemId", stream.item.id).put("MediaSourceId", stream.sourceId)
            .put("PlaySessionId", stream.playSessionId).put("PlayMethod", stream.method.name)
            .put("PositionTicks", positionMs.coerceIn(0, Long.MAX_VALUE / 10_000) * 10_000)
            .put("IsPaused", paused).put("CanSeek", seekable)
            .put("QueueableMediaTypes", JSONArray().put("Video"))
            .put("PlaylistIndex", 0).put("PlaylistLength", 1).put("PlaybackRate", playbackRate.toDouble())
        stream.liveStreamId?.let { body.put("LiveStreamId", it) }
        (selected.audioIndex ?: stream.audioStreamIndex)?.let { body.put("AudioStreamIndex", it) }
        selected.subtitleIndex?.let { body.put("SubtitleStreamIndex", it) }
        val endpoint = when (stage) {
            EmbyReportStage.START -> endpoint("Sessions", "Playing")
            EmbyReportStage.PROGRESS -> {
                body.put("EventName", event ?: "TimeUpdate")
                endpoint("Sessions", "Playing", "Progress")
            }
            EmbyReportStage.STOP -> endpoint("Sessions", "Playing", "Stopped")
        }
        post(endpoint, body)
    }

    fun session(): EmbySession = EmbySession(base, userId, checkNotNull(credentials.token))

    suspend fun logout() {
        try { post(endpoint("Sessions", "Logout"), JSONObject()) }
        finally { credentials.token = null; mediaClient.dispatcher.cancelAll(); mediaClient.connectionPool.evictAll() }
    }

    private fun JSONObject.videoVersions(itemId: String): List<VideoVersion> =
        optJSONArray("MediaSources")?.playableSources()?.mapIndexed { index, (id, source) ->
            val streams = source.optJSONArray("MediaStreams")
            val label = safeText(source.optString("Name"), "").ifBlank {
                val video = streams?.objects()?.firstOrNull { it.optString("Type") == "Video" }
                val width = video?.optInt("Width") ?: 0
                val height = video?.optInt("Height") ?: 0
                val summary = listOfNotNull(
                    if (width > 0 && height > 0) "${width}×$height" else null,
                    video?.stringOrNull("Codec"),
                    video?.stringOrNull("VideoRangeType") ?: video?.stringOrNull("VideoRange"),
                ).joinToString(" · ").let { safeText(it, "") }
                if (summary.isEmpty()) "版本 ${index + 1}" else "版本 ${index + 1} · $summary"
            }
            VideoVersion(
                id, label,
                source.sourceBadges(),
                streams?.objects()?.mapNotNull { it.playbackTrack(itemId, id) }?.toList().orEmpty(),
                sourceItemId = source.stringOrNull("ItemId"),
            )
        }?.toList().orEmpty()

    private fun JSONObject.playbackTrack(itemId: String, sourceId: String): EmbyTrack? {
        val subtitle = when (optString("Type")) {
            "Subtitle" -> true
            "Audio" -> false
            else -> return null
        }
        val index = optInt("Index", -1).takeIf { it >= 0 } ?: return null
        val codec = optString("Codec").lowercase().let { safeText(it, "") }
        val language = stringOrNull("Language")?.let { safeText(it, "").ifBlank { null } }
        val channels = optInt("Channels").takeIf { it > 0 }
        val title = stringOrNull("Title")?.let { safeText(it, "").ifBlank { null } }
        val label = optString("DisplayTitle").let { safeText(it, "") }.ifBlank {
            listOfNotNull(title ?: language, codec.uppercase().ifBlank { null }, channels?.let { "$it ch" })
                .joinToString(" · ").ifBlank { "${if (subtitle) "字幕" else "音轨"} $index" }
        }
        val external = optBoolean("IsExternal")
        val canDeliverSeparately = external || optBoolean("SupportsExternalStream") || optString("DeliveryMethod").equals("External", true)
        val extension = if (subtitle && canDeliverSeparately) subtitleExtension(codec) else null
        val sidecar = extension?.let { endpoint("Videos", itemId, sourceId, "Subtitles", index.toString(), "Stream.$it") }
        return EmbyTrack(index, subtitle, label, codec, language, channels, title,
            if (subtitle) subtitleMime(codec) else audioMime(codec), external, sidecar)
    }

    private fun endpoint(vararg segments: String): HttpUrl = base.newBuilder().apply {
        segments.forEach { addPathSegment(it) }
    }.build()
    private suspend fun post(url: HttpUrl, body: JSONObject): JSONObject = apiClient.json(
        Request.Builder().url(url).post(body.toString().toRequestBody(JSON)).build())

    companion object {
        fun restore(session: EmbySession, deviceId: String, deviceName: String): EmbyClient =
            EmbyClient(session.base, session.userId, deviceId, Credentials(identity(deviceId, deviceName)).apply {
                token = session.token
            })

        private fun identity(deviceId: String, deviceName: String) =
            "Emby Client=\"HeyingTV\", Device=\"${headerValue(deviceName)}\", DeviceId=\"${headerValue(deviceId)}\", Version=\"1.0\""

        suspend fun connect(address: String, username: String, password: String, deviceId: String, deviceName: String): EmbyClient {
            if (username.isBlank()) throw EmbyException("请输入用户名")
            val bases = embyBases(address)
            val credentials = Credentials(identity(deviceId, deviceName))
            val api = scopedClient(bases.first(), credentials, media = false)
                .newBuilder().callTimeout(25, TimeUnit.SECONDS).build()
            for ((index, base) in bases.withIndex()) {
                val login = base.newBuilder().addPathSegment("Users").addPathSegment("AuthenticateByName").build()
                try {
                    val result = api.json(Request.Builder().url(login).post(JSONObject()
                        .put("Username", username).put("Pw", password).toString().toRequestBody(JSON)).build())
                    val token = result.stringOrNull("AccessToken") ?: throw EmbyException("服务器未返回登录令牌")
                    val userId = result.optJSONObject("User")?.stringOrNull("Id") ?: throw EmbyException("服务器未返回用户信息")
                    credentials.token = token
                    return EmbyClient(base, userId, deviceId, credentials)
                } catch (error: EmbyException) {
                    if (index == bases.lastIndex || error.status !in listOf(404, 405)) throw error
                }
            }
            throw EmbyException("未找到 Emby 登录接口")
        }
    }
}

private val progressiveContainers = setOf(
    "mp4", "m4v", "mov", "mkv", "webm", "ts", "mpegts", "m2ts", "avi", "mpeg", "mpg",
)

/** Only freshly negotiated, local static files have a reusable byte identity. */
internal fun playbackDiskCacheKey(
    base: HttpUrl,
    userId: String,
    itemId: String,
    sourceId: String,
    source: JSONObject,
    method: EmbyMethod,
    url: HttpUrl,
    hls: Boolean,
    itemRevision: String? = null,
): String? {
    if (method != EmbyMethod.DirectPlay || hls || !sameOrigin(base, url) ||
        url.queryParameter("Static") != "true" || url.queryParameter("MediaSourceId") != sourceId ||
        url.encodedPath != base.newBuilder().addPathSegment("Videos").addPathSegment(itemId)
            .addPathSegment("stream").build().encodedPath) return null
    val container = source.optString("Container").lowercase()
    val path = source.optString("Path")
    if (!source.optString("Protocol").equals("File", true) ||
        source.opt("IsRemote") != false ||
        path.isBlank() || path.startsWith("http", true) || path.endsWith(".strm", true) ||
        container !in progressiveContainers ||
        source.stringOrNull("LiveStreamId") != null || source.optBoolean("IsInfiniteStream") ||
        source.optBoolean("RequiresOpening") || source.optBoolean("RequiresClosing") ||
        source.optBoolean("IsLooping") || source.optLong("RunTimeTicks") <= 0 ||
        source.optString("Type").let { it.isNotEmpty() && !it.equals("Default", true) }) return null
    val size = source.optLong("Size").takeIf { it > 0 } ?: return null
    // Size alone (or a source ID/path alone) cannot detect an in-place file replacement.
    val freshness = source.stringOrNull("ETag") ?: source.stringOrNull("DateModified") ?: itemRevision ?: return null
    val digest = java.security.MessageDigest.getInstance("SHA-256")
    for (part in listOf("heying-video-v1", base.toString(), userId, itemId, sourceId, size.toString(),
        source.optLong("RunTimeTicks").toString(), path, freshness)) {
        val bytes = part.toByteArray(Charsets.UTF_8)
        digest.update((bytes.size ushr 24).toByte())
        digest.update((bytes.size ushr 16).toByte())
        digest.update((bytes.size ushr 8).toByte())
        digest.update(bytes.size.toByte())
        digest.update(bytes)
    }
    val hash = digest.digest()
    val alphabet = "0123456789abcdef"
    val hex = CharArray(hash.size * 2)
    for (index in hash.indices) {
        val value = hash[index].toInt() and 255
        hex[index * 2] = alphabet[value ushr 4]
        hex[index * 2 + 1] = alphabet[value and 15]
    }
    return String(hex)
}

private val JSON = "application/json; charset=utf-8".toMediaType()
private class Credentials(val identity: String) { @Volatile var token: String? = null }

internal fun embyLoginAddress(host: String, port: String, useHttps: Boolean, path: String): String {
    val name = host.trim()
    if (name.isEmpty()) throw EmbyException("请输入服务器 IP 或域名")
    if (name.any { it.isWhitespace() || it.isISOControl() || it in "/\\?#@%" }) {
        throw EmbyException("服务器地址只填 IP 或域名")
    }
    val authority = when {
        name.startsWith('[') && name.endsWith(']') && ':' in name -> name
        '[' in name || ']' in name -> throw EmbyException("服务器 IP 无效")
        ':' !in name -> name
        name.indexOf(':') != name.lastIndexOf(':') -> "[$name]"
        else -> throw EmbyException("请在端口栏单独填写端口")
    }
    val portText = port.trim()
    val number = if (portText.isEmpty()) {
        if (useHttps) 443 else 8096
    } else {
        portText.takeIf { text -> text.all { it in '0'..'9' } }?.toIntOrNull()?.takeIf { it in 1..65535 }
            ?: throw EmbyException("端口须为 1 到 65535 的整数")
    }
    val scheme = if (useHttps) "https" else "http"
    val prefix = path.trim()
    return "$scheme://$authority:$number/${prefix.removePrefix("/")}"
}

/** Only root and the conventional /emby entry point are eligible for route fallback. */
internal fun embyBases(address: String): List<HttpUrl> {
    if (address != address.trim() || address.any { it.isWhitespace() || it.code < 32 } || '\\' in address ||
        !Regex("(?i)^https?://").containsMatchIn(address)) throw EmbyException("地址须为完整的 HTTP 或 HTTPS 网址")
    val url = address.toHttpUrlOrNull() ?: throw EmbyException("服务器地址无效")
    if (url.username.isNotEmpty() || url.password.isNotEmpty() || url.query != null || url.fragment != null)
        throw EmbyException("地址不能包含账号、密码、查询参数或片段")
    // Reject dot segments before HttpUrl normalizes them, including percent-encoded variants.
    val path = address.substringAfter("://").substringAfter('/', "").substringBefore('?').substringBefore('#')
    if (path.split('/').any { it.replace("%2e", ".", true) in listOf(".", "..") } ||
        Regex("(?i)%2f|%5c|%00").containsMatchIn(path)) throw EmbyException("服务器路径无效")
    val canonical = url.newBuilder().encodedPath(url.encodedPath.trimEnd('/') + "/").build()
    return when (canonical.encodedPath.lowercase()) {
        "/" -> listOf(canonical, canonical.newBuilder().addPathSegment("emby").addPathSegment("").build())
        "/emby/" -> listOf(canonical, canonical.newBuilder().encodedPath("/").build())
        else -> listOf(canonical)
    }
}

internal fun resolveMediaUrl(base: HttpUrl, raw: String, token: String? = null): HttpUrl {
    if (raw.any { it.code < 32 } || '\\' in raw) throw EmbyException("服务器返回了不安全的媒体地址")
    val url = base.resolve(raw) ?: throw EmbyException("服务器返回了无效媒体地址")
    validateMediaUrl(base, url)
    return stripKnownToken(url, token)
}

private fun sameOrigin(base: HttpUrl, url: HttpUrl): Boolean =
    base.scheme == url.scheme && base.host == url.host && base.port == url.port

private fun validateMediaUrl(base: HttpUrl, url: HttpUrl) {
    if (base.isHttps && !url.isHttps) throw EmbyException("已阻止 HTTPS 到 HTTP 的不安全降级")
    if (url.username.isNotEmpty() || url.password.isNotEmpty() || url.fragment != null)
        throw EmbyException("媒体地址不能包含身份信息或片段")
}

private fun stripKnownToken(url: HttpUrl, token: String?): HttpUrl {
    if (token.isNullOrEmpty()) return url
    if (url.queryParameterNames.none { name -> url.queryParameterValues(name).any { it == token } }) return url
    // Preserve unrelated signed CDN parameters, including ones named token or api_key.
    val fields = url.encodedQuery!!.split('&')
    val kept = fields.filterIndexed { index, _ -> url.queryParameterValue(index) != token }
    return url.newBuilder().encodedQuery(kept.joinToString("&").takeIf { kept.isNotEmpty() }).build()
}

/** Also used on every redirect and HLS segment; external STRM/CDN requests never receive Emby auth. */
internal fun scopedRequest(origin: HttpUrl, request: Request, token: String?, identity: String, media: Boolean): Request {
    validateMediaUrl(origin, request.url)
    val local = sameOrigin(origin, request.url)
    if (!media && !local) throw EmbyException("已阻止跨服务器的接口请求")
    if (media && request.method !in listOf("GET", "HEAD")) throw EmbyException("媒体客户端只允许读取请求")
    val builder = request.newBuilder().url(stripKnownToken(request.url, token))
        .removeHeader("Authorization").removeHeader("Proxy-Authorization").removeHeader("Cookie")
        .removeHeader("X-Emby-Token").removeHeader("X-Emby-Authorization")
    if (local) {
        builder.header("X-Emby-Authorization", identity)
        token?.let { builder.header("X-Emby-Token", it) }
    }
    return builder.build()
}

private fun scopedClient(origin: HttpUrl, credentials: Credentials, media: Boolean): OkHttpClient = OkHttpClient.Builder()
    .followRedirects(false).followSslRedirects(false)
    .connectTimeout(15, TimeUnit.SECONDS).readTimeout(30, TimeUnit.SECONDS).writeTimeout(20, TimeUnit.SECONDS)
    .addInterceptor { chain ->
        var request = chain.request()
        var hops = 0
        while (true) {
            // Reject before any connection; the network interceptor independently scopes credentials.
            request = scopedRequest(origin, request, credentials.token, credentials.identity, media)
            val response = chain.proceed(request)
            if (response.code !in listOf(301, 302, 303, 307, 308)) {
                if (media && response.code == 401 && sameOrigin(origin, response.request.url) &&
                    response.request.header("X-Emby-Token") != null) {
                    response.close()
                    throw EmbyMediaAuthenticationException()
                }
                return@addInterceptor response
            }
            val location = response.header("Location")
            val code = response.code
            response.close()
            if (++hops > 5 || location == null) throw EmbyException("服务器重定向无效")
            if (request.method !in listOf("GET", "HEAD") && code !in listOf(307, 308))
                throw EmbyException("服务器登录或操作接口发生了不安全的重定向")
            val target = resolveMediaUrl(request.url, location, credentials.token)
            request = request.newBuilder().url(target).build()
        }
        @Suppress("UNREACHABLE_CODE")
        throw EmbyException("服务器重定向无效")
    }
    .addNetworkInterceptor { chain ->
        chain.proceed(scopedRequest(origin, chain.request(), credentials.token, credentials.identity, media))
    }.build()

private val progressiveMimeTypes = setOf(
    "video/mp4", "video/x-m4v", "video/quicktime", "video/x-matroska",
    "video/webm", "video/mp2t", "video/x-msvideo", "video/mpeg",
)

/** A HEAD confirms only explicit format evidence; a generic successful response proves nothing. */
private suspend fun OkHttpClient.probeHls(url: HttpUrl, timeoutSeconds: Long = 8): Boolean? =
    suspendCancellableCoroutine { continuation ->
        val call = newBuilder().callTimeout(timeoutSeconds, TimeUnit.SECONDS).build()
            .newCall(Request.Builder().url(url).head().build())
        continuation.invokeOnCancellation { call.cancel() }
        call.enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) {
                if (continuation.isActive) {
                    if (e is EmbyMediaAuthenticationException) continuation.resumeWithException(e) else continuation.resume(null)
                }
            }
            override fun onResponse(call: Call, response: Response) {
                val result = response.use {
                    val mime = it.header("Content-Type").orEmpty().substringBefore(';').trim().lowercase()
                    val extension = it.request.url.encodedPath.substringAfterLast('.').lowercase()
                    when {
                        !it.isSuccessful -> null
                        "mpegurl" in mime || extension == "m3u8" -> true
                        mime in progressiveMimeTypes || extension in progressiveContainers -> false
                        else -> null
                    }
                }
                if (continuation.isActive) continuation.resume(result)
            }
        })
    }

private suspend fun OkHttpClient.copySeekThumbnailArchive(url: HttpUrl, output: OutputStream): Boolean =
    suspendCancellableCoroutine { continuation ->
        val call = newCall(Request.Builder().url(url).build())
        continuation.invokeOnCancellation { call.cancel() }
        call.enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) {
                if (continuation.isActive) continuation.resume(false)
            }

            override fun onResponse(call: Call, response: Response) {
                val copied = try {
                    response.use { it.copySeekThumbnailArchive(output) { continuation.isActive } }
                } catch (_: IOException) {
                    false
                }
                if (continuation.isActive) continuation.resume(copied)
            }
        })
    }

private inline fun Response.copySeekThumbnailArchive(output: OutputStream, active: () -> Boolean): Boolean {
    val body = body?.takeIf { isSuccessful && it.contentLength() <= MaxSeekThumbnailArchiveBytes } ?: return false
    val source = body.source()
    val header = source.readByteArray(8L)
    if (!isBifHeader(header) || !active()) return false
    output.write(header)
    val buffer = ByteArray(32 * 1_024)
    var count = header.size.toLong()
    while (active()) {
        val read = source.read(buffer)
        if (read == -1) return true
        count += read
        if (count > MaxSeekThumbnailArchiveBytes) return false
        output.write(buffer, 0, read)
    }
    return false
}

private suspend fun OkHttpClient.json(request: Request): JSONObject = decode(request, "{}", ::JSONObject)

private suspend fun <T> OkHttpClient.decode(request: Request, empty: String, parse: (String) -> T): T =
    suspendCancellableCoroutine { continuation ->
    val call = newCall(request)
    continuation.invokeOnCancellation { call.cancel() }
    call.enqueue(object : Callback {
        override fun onFailure(call: Call, e: IOException) {
            if (continuation.isActive) continuation.resumeWithException(
                if (e is EmbyException) e else EmbyException("连接失败或超时，请检查服务器地址和网络"))
        }
        override fun onResponse(call: Call, response: Response) {
            try {
                val json = response.use {
                    if (!it.isSuccessful) throw EmbyException(when (it.code) {
                        401 -> "登录已失效或账号密码错误，请重新登录"
                        403 -> "服务器拒绝访问，请检查账号权限"
                        404, 405 -> "未找到 Emby 接口，请检查地址和反向代理路径"
                        else -> "服务器请求失败（HTTP ${it.code}）"
                    }, it.code)
                    val source = it.body?.source()
                    if (source == null || source.exhausted()) parse(empty)
                    else {
                        val buffer = okio.Buffer()
                        var count = 0L
                        while (count <= 4 * 1024 * 1024) {
                            val read = source.read(buffer, minOf(8192L, 4 * 1024 * 1024 + 1L - count))
                            if (read == -1L) break
                            count += read
                        }
                        if (count > 4 * 1024 * 1024) throw EmbyException("服务器响应过大")
                        val text = buffer.readUtf8()
                        parse(text.ifBlank { empty })
                    }
                }
                if (continuation.isActive) continuation.resume(json)
            } catch (e: Exception) {
                if (continuation.isActive) continuation.resumeWithException(when (e) {
                    is EmbyException -> e
                    is JSONException -> EmbyException("服务器返回了无效数据，请检查 Emby 接口路径", invalidJson = true)
                    else -> EmbyException("读取服务器响应失败或超时")
                })
            }
        }
    })
}

private fun JSONObject.stringOrNull(key: String): String? = if (isNull(key)) null else optString(key).takeIf { it.isNotBlank() }

private val nonVideoCollections = setOf("music", "books", "games", "photos", "playlists", "audiobooks")
private val metadataLink = Regex("(?i)(?:https?://|file://|smb://)\\S+")

private fun JSONObject.items(): Sequence<JSONObject> =
    (optJSONArray("Items") ?: throw EmbyException("服务器未返回媒体列表")).objects()

private fun JSONObject.toPage(
    start: Int,
    limit: Int,
    kind: EmbyKind? = null,
    videoOnly: Boolean = false,
    librarySection: Boolean = false,
    episodesOnly: Boolean = false,
): EmbyPage {
    val entries = optJSONArray("Items") ?: throw EmbyException("服务器未返回媒体列表")
    val items = entries.objects().filter { entry ->
        if (episodesOnly) entry.optString("Type") == "Episode"
        else if (!videoOnly) true else if (librarySection)
            entry.optString("Type") in videoContainerTypes && entry.optString("CollectionType") !in nonVideoCollections
        else entry.optString("Type") in videoTypes
    }.map { it.toEmbyItem(if (librarySection) EmbyKind.LIBRARY else kind) }.toList()
    val consumed = entries.length()
    val total = optInt("TotalRecordCount", -1).takeIf { it >= 0 }
    return EmbyPage(items, consumed != 0 && (total?.let { start.toLong() + consumed < it } ?: (consumed >= limit)),
        total?.takeUnless { videoOnly && consumed != items.size }, consumed,
        (0 until consumed).map { entries.optJSONObject(it)?.stringOrNull("Id") }, rawTotalUnknown = total == null)
}

private val videoTypes = setOf("Movie", "Series", "Episode", "Video", "MusicVideo")
private val videoContainerTypes = setOf("Folder", "CollectionFolder", "UserView", "BoxSet", "ManualPlaylistsFolder")

private fun JSONObject.toHomeSection(): EmbyHomeSection? {
    fun normalized(key: String) = optString(key).lowercase().filter { it.isLetterOrDigit() }
    val section = normalized("SectionType")
    val display = normalized("DisplayMode")
    if (display in setOf("tvmodeoff", "tvdisplaymodeoff", "nontv", "offtv", "desktop", "mobile")) return null
    if (normalized("CollectionType") in nonVideoCollections ||
        section in setOf("livetv", "onnow", "activerecordings", "continuelistening", "resumeaudio", "text", "banner")) return null
    val id = stringOrNull("Id") ?: return null
    val image = normalized("ImageType")
    val kind = when {
        normalized("ViewType") == "spotlight" -> EmbySectionKind.SPOTLIGHT
        section in setOf("userviews", "mymedia", "mymediasmall", "libraries") -> EmbySectionKind.LIBRARIES
        section in setOf("resume", "continuewatching", "nextup", "resumevideo") -> EmbySectionKind.CONTINUE
        image in setOf("thumb", "backdrop") -> EmbySectionKind.WIDE
        else -> EmbySectionKind.POSTERS
    }
    val defaultTitle = when (kind) {
        EmbySectionKind.SPOTLIGHT -> "精选推荐"
        EmbySectionKind.LIBRARIES -> "我的媒体"
        EmbySectionKind.CONTINUE -> "继续观看"
        else -> "媒体"
    }
    val name = stringOrNull("CustomName") ?: stringOrNull("Name") ?: defaultTitle
    return EmbyHomeSection(id, safeText(name, defaultTitle), kind, vertical = normalized("ScrollDirection") == "vertical")
}

private fun JSONObject.people(): List<EmbyPerson> = optJSONArray("People")?.objects()?.mapNotNull { person ->
    val type = person.stringOrNull("Type")
    if (type != null && !type.equals("Actor", true) && !type.equals("GuestStar", true)) return@mapNotNull null
    val id = person.stringOrNull("Id") ?: return@mapNotNull null
    val name = person.stringOrNull("Name")?.let { safeText(it, "") }?.takeIf { it.isNotEmpty() } ?: return@mapNotNull null
    val role = person.stringOrNull("Role")?.let { safeText(it, "").ifBlank { null } }
    val art = person.stringOrNull("PrimaryImageTag")?.let { EmbyArtworkRef(id, "Primary", it) }
    EmbyPerson(id, name, role, art)
}?.distinctBy { it.id }?.take(30)?.toList().orEmpty()

private fun JSONObject.sourceBadges(): List<String> {
    val streams = optJSONArray("MediaStreams") ?: return emptyList()
    val video = streams.objects().firstOrNull { it.optString("Type") == "Video" } ?: return emptyList()
    val range = listOfNotNull(video.stringOrNull("VideoRangeType"), video.stringOrNull("VideoRange"))
        .joinToString(" ").lowercase()
    val tag = range.filter { it.isLetterOrDigit() }
    return buildList {
        if (video.optInt("Width") >= 3840 || video.optInt("Height") >= 2160) add("4K")
        if ("dolbyvision" in tag || "dovi" in tag || tag == "dv") add("Dolby Vision")
        when {
            "hdr10+" in range || "hdr10plus" in tag -> add("HDR10+")
            "hdr10" in tag -> add("HDR10")
            "hlg" in tag -> add("HLG")
            tag == "hdr" || tag == "hdrhdr" -> add("HDR")
        }
        if (streams.objects().any { audio ->
            audio.optString("Type") == "Audio" &&
                listOf("ExtendedCodec", "Profile").any { field ->
                    audio.optString(field).contains("Atmos", ignoreCase = true)
                }
        }) add("Dolby Atmos")
    }
}

private fun JSONArray.playableSources(): Sequence<Pair<String, JSONObject>> = objects()
    // Emby marks alternate versions of the same item as Grouping, including direct-play sources.
    .filterNot { source ->
        source.optString("Type").equals("Placeholder", true) ||
            source.optBoolean("RequiresOpening") || source.optBoolean("RequiresClosing") ||
            playbackCapabilityKeys.all { key -> !source.isNull(key) && !source.optBoolean(key) }
    }.mapNotNull { source -> source.stringOrNull("Id")?.let { it to source } }.distinctBy { it.first }

private val playbackCapabilityKeys = listOf("SupportsDirectPlay", "SupportsDirectStream", "SupportsTranscoding")

private fun JSONObject.playedState(): EmbyPlayedState? {
    val played = opt("Played") as? Boolean ?: return null
    val ticks = opt("PlaybackPositionTicks") as? Number ?: return null
    return EmbyPlayedState(played, ticks.toLong().coerceAtLeast(0) / 10_000)
}

private fun JSONObject.toEmbyItem(overrideKind: EmbyKind? = null): EmbyItem {
    val id = stringOrNull("Id") ?: throw EmbyException("Emby 返回的条目没有标识")
    val kind = overrideKind ?: when (optString("Type")) {
        "Movie" -> EmbyKind.MOVIE
        "Series" -> EmbyKind.SERIES
        "Episode" -> EmbyKind.EPISODE
        "Season" -> EmbyKind.SEASON
        "Folder", "CollectionFolder", "UserView", "BoxSet", "ManualPlaylistsFolder" -> EmbyKind.LIBRARY
        else -> EmbyKind.VIDEO
    }
    val tags = optJSONObject("ImageTags")
    fun art(type: String, itemId: String?, tag: String?) =
        if (itemId.isNullOrBlank() || tag.isNullOrBlank()) null else EmbyArtworkRef(itemId, type, tag)
    val userData = optJSONObject("UserData")
    return EmbyItem(
        id = id,
        title = safeText(optString("Name"), "未命名条目"),
        positionMs = (userData?.optLong("PlaybackPositionTicks") ?: 0L).coerceAtLeast(0) / 10_000,
        kind = kind,
        overview = stringOrNull("Overview")?.replace(metadataLink, "")?.trim()?.take(4_000),
        year = optInt("ProductionYear").takeIf { it > 0 },
        durationMs = optLong("RunTimeTicks").coerceAtLeast(0) / 10_000,
        poster = art("Primary", id, tags?.stringOrNull("Primary"))
            ?: art("Primary", stringOrNull("SeriesId"), stringOrNull("SeriesPrimaryImageTag")),
        backdrop = art("Backdrop", id, optJSONArray("BackdropImageTags")?.stringOrNull(0))
            ?: art("Backdrop", stringOrNull("ParentBackdropItemId"), optJSONArray("ParentBackdropImageTags")?.stringOrNull(0)),
        thumb = art("Thumb", id, tags?.stringOrNull("Thumb"))
            ?: art("Thumb", stringOrNull("ParentThumbItemId"), stringOrNull("ParentThumbImageTag")),
        seriesTitle = stringOrNull("SeriesName")?.let { safeText(it, "").ifBlank { null } },
        seasonNumber = optInt(if (kind == EmbyKind.SEASON) "IndexNumber" else "ParentIndexNumber", -1).takeIf { it >= 0 },
        episodeNumber = optInt("IndexNumber", -1).takeIf { kind == EmbyKind.EPISODE && it >= 0 },
        played = userData?.optBoolean("Played") == true,
        rating = optDouble("CommunityRating").takeIf { it.isFinite() && it > 0 && it <= 10 }?.toFloat(),
        genres = optJSONArray("Genres")?.let { names ->
            (0 until names.length()).mapNotNull { names.stringOrNull(it)?.let { it -> safeText(it, "").ifBlank { null } } }
        }.orEmpty(),
        favorite = userData?.optBoolean("IsFavorite") == true,
        logo = art("Logo", id, tags?.stringOrNull("Logo"))
            ?: art("Logo", stringOrNull("ParentLogoItemId"), stringOrNull("ParentLogoImageTag")),
        childCount = if (kind == EmbyKind.LIBRARY) optInt("ChildCount", -1).takeIf { it > 0 } else null,
        unplayedEpisodeCount = if (kind == EmbyKind.SERIES || kind == EmbyKind.SEASON)
            userData?.optInt("UnplayedItemCount", -1)?.takeIf { it > 0 } else null,
        seriesContinuing = kind == EmbyKind.SERIES && optString("Status").equals("Continuing", ignoreCase = true),
        seriesEndYear = if (kind == EmbyKind.SERIES) stringOrNull("EndDate")?.substringBefore('-')?.toIntOrNull() else null,
        seriesId = stringOrNull("SeriesId"),
        collectionType = stringOrNull("CollectionType")?.lowercase(),
        playable = !optBoolean("IsPlaceHolder") && !optBoolean("IsFolder") && !optBoolean("IsMissing") &&
            !optString("LocationType").equals("Virtual", true) && !optString("MediaType").equals("Audio", true) &&
            (optJSONArray("MediaSources")?.let { it.length() == 0 || it.playableSources().any() } ?: true),
    )
}

private fun JSONArray.stringOrNull(index: Int): String? =
    if (isNull(index)) null else optString(index).takeIf { it.isNotBlank() }
private fun JSONArray.objects(): Sequence<JSONObject> = (0 until length()).asSequence().mapNotNull { optJSONObject(it) }
private fun HttpUrl.Builder.removeQueryIgnoreCase(url: HttpUrl, key: String) {
    url.queryParameterNames.filter { it.equals(key, true) }.forEach { removeAllQueryParameters(it) }
}
private fun headerValue(value: String): String = value.filter { it.code in 32..126 && it != '"' && it != '\\' }.take(100).ifBlank { "Android TV" }
private fun safeText(value: String, fallback: String): String = value
    .takeIf { '/' !in it && '\\' !in it && "://" !in it && !it.contains("api_key", true) && !it.contains("token=", true) }
    ?.filter { !it.isISOControl() }?.take(160)?.takeIf { it.isNotBlank() } ?: fallback

// Only whitelisted fields from this source's video stream; never show a server path or media title.
private fun JSONObject.sourceVideo(): EmbySourceVideo {
    fun token(name: String) = stringOrNull(name)?.let { safeText(it, "").takeIf(String::isNotBlank) }
    fun tokens(vararg names: String) =
        names.mapNotNull(::token).distinct().joinToString(" · ").takeIf(String::isNotBlank)
    return EmbySourceVideo(
        codec = token("Codec"),
        width = optInt("Width", 0),
        height = optInt("Height", 0),
        frameRate = optDouble("RealFrameRate", Double.NaN).takeIf { it.isFinite() && it > 0 }
            ?: optDouble("AverageFrameRate", Double.NaN).takeIf { it.isFinite() && it > 0 },
        range = tokens("VideoRange", "VideoRangeType"),
        color = tokens("ColorTransfer", "ColorPrimaries", "ColorSpace"),
        bitDepth = optInt("BitDepth", 0).takeIf { it > 0 },
    )
}
