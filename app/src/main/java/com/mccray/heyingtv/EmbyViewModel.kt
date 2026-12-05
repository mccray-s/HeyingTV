package com.mccray.heyingtv

import android.annotation.SuppressLint
import android.app.Application
import android.os.Build
import android.provider.Settings
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import javax.net.ssl.SSLHandshakeException
import java.io.IOException
import java.net.SocketTimeoutException

internal sealed class EmbyRoute(val key: Int) {
    var focusAnchor by mutableStateOf<com.mccray.heyingtv.ui.FocusAnchor?>(null)

    class Home(key: Int) : EmbyRoute(key) {
        var data by mutableStateOf(Dashboard())
        var lastContentFocus: com.mccray.heyingtv.ui.FocusAnchor? = null
        val sectionCursors = mutableMapOf<String, PageCursor>()
        val sectionJobs = mutableMapOf<String, Job>()
    }

    class Browse(key: Int, val library: EmbyItem? = null, val search: Boolean = false, val latest: Boolean = false,
        initialQuery: LibraryQuery = LibraryQuery(),
    ) : EmbyRoute(key) {
        var libraryQuery by mutableStateOf(initialQuery)
        var hasCollections by mutableStateOf(false)
        var hasFavorites by mutableStateOf(false)
        val libraryViews by derivedStateOf {
            buildList {
                add(LibraryView.Media)
                if (hasCollections || libraryQuery.view == LibraryView.Collections) add(LibraryView.Collections)
                if (hasFavorites || libraryQuery.view == LibraryView.Favorites) add(LibraryView.Favorites)
                add(LibraryView.Folders)
            }
        }
        val filtersByView = mutableMapOf<LibraryView, LibraryFilters>()
        var libraryFacets by mutableStateOf<LibraryFacets?>(null)
        var libraryFacetsLoading by mutableStateOf(false)
        var libraryFacetsError by mutableStateOf<String?>(null)
        var libraryViewsRequest: Job? = null
        var libraryFacetsRequest: Job? = null
        var favoritesChanged = false
        val canChooseView get() = library != null && !latest
        var page by mutableStateOf(BrowsePage())
        val pagination = PageLedger()
        var pageRequest: Job? = null
    }

    class Details(key: Int, val entry: EmbyItem) : EmbyRoute(key) {
        var page by mutableStateOf(DetailPage(entry))
        val episodePagination = PageLedger()
        var episodeRequest: Job? = null
        var detailRequest: Job? = null
        var seasonsRequest: Job? = null
        var similarRequest: Job? = null
        var favoriteRequest: Job? = null
        var playedRequest: Job? = null
        var versionRequest: Job? = null
    }

    class Settings(key: Int) : EmbyRoute(key)
}

internal data class PlaybackPrompt(
    val item: EmbyItem,
    val sourceId: String,
    val reason: String?,
    val choice: EmbyTrackChoice,
    val offers: List<EmbyOffer>,
)

internal enum class SessionPhase { Restoring, SignedOut, SignedIn, RestoreFailed }

internal class EmbyViewModel(application: Application) : AndroidViewModel(application) {
    val appearance = AppearanceSettings(application)
    val danmaku = DanmakuSettings(application)
    val playbackSettings = PlaybackSettings(application)
    val playbackSegments = PlaybackSegmentStore(application)
    val segmentDiscovery = PlaybackSegmentDiscovery()
    private val libraryPreferences = LibraryBrowsePreferences(application)
    private val trackPreferences = PlaybackTrackPreferences(application)

    private fun subtitleSeries(item: EmbyItem): String? =
        item.subtitleSeriesId ?: playbackQueue.items.firstOrNull { it.id == item.id }?.subtitleSeriesId

    private fun rememberedTracks(connected: EmbyClient, item: EmbyItem): (String, List<EmbyTrack>) -> EmbyTrackChoice =
        { source, tracks -> trackPreferences.resolve(connected.danmakuNamespace, item.id, source, tracks, subtitleSeries(item)) }

    fun preferredPlaybackSource(itemId: String): String? = client?.let {
        trackPreferences.source(it.danmakuNamespace, itemId)
    }

    val playbackDiskCache = PlaybackDiskCache.get(application)
    var client by mutableStateOf<EmbyClient?>(null)
        private set
    var sessionPhase by mutableStateOf(SessionPhase.Restoring)
        private set
    var busy by mutableStateOf(false)
        private set
    var error by mutableStateOf<String?>(null)
        private set
    var phoneSetup by mutableStateOf<PhoneSetupUiState>(PhoneSetupUiState.Closed)
        private set
    val versionUnavailable get() = error == VersionUnavailable
    var route by mutableStateOf<EmbyRoute>(EmbyRoute.Home(0))
        private set
    var prompt by mutableStateOf<PlaybackPrompt?>(null)
        private set
    var openingPlayback by mutableStateOf<EmbyItem?>(null)
        private set
    var playback by mutableStateOf<PlaybackRun?>(null)
        private set
    var playbackReplacement by mutableStateOf<PlaybackRun?>(null)
        private set
    var playbackNotice by mutableStateOf<String?>(null)
        private set
    var playbackQueue by mutableStateOf(PlaybackQueue())
        private set
    private var queueJob: Job? = null
    private var queueGeneration = 0
    private var swap by mutableStateOf<PlaybackSwap?>(null)
    val playbackSwitching get() = swap != null
    private var swapJob: Job? = null
    private var resumeRefresh: Job? = null
    private var reportOrder: Pair<EmbyClient, PlaybackReportOrder>? = null
    private var nextPlaybackId = 1
    private val consentedSources = mutableSetOf<Pair<String, String>>()

    private val devicePlaybackProfile = viewModelScope.async(Dispatchers.Default, start = CoroutineStart.LAZY) { deviceProfile() }
    private val backStack = ArrayDeque<EmbyRoute>()
    private var nextKey = 1
    private var requestJob: Job? = null
    private var phoneSetupJob: Job? = null
    private var homeRequest: Job? = null
    private var expirationRequest: Job? = null
    private val sectionSlots = Semaphore(2)
    private val sessions = EmbySessionStore(application)

    @SuppressLint("HardwareIds") // Emby 用应用签名作用域的 ID 区分播放设备。
    private val deviceId = Settings.Secure.getString(application.contentResolver, Settings.Secure.ANDROID_ID)

    init { restoreSession() }

    fun retryRestore() {
        if (sessionPhase == SessionPhase.RestoreFailed) restoreSession()
    }

    private fun restoreSession() {
        sessionPhase = SessionPhase.Restoring
        error = null
        viewModelScope.launch {
            val session = try {
                withContext(Dispatchers.IO) { sessions.read() }
            } catch (failure: EmbySessionStorageException) {
                error = failure.message
                sessionPhase = SessionPhase.RestoreFailed
                return@launch
            }
            if (session == null) {
                sessionPhase = SessionPhase.SignedOut
            } else {
                val connected = EmbyClient.restore(session, deviceId, Build.MODEL)
                client = connected
                sessionPhase = SessionPhase.SignedIn
                devicePlaybackProfile.start()
                requestHome(connected, route as EmbyRoute.Home)
            }
        }
    }

    fun connect(host: String, port: String, useHttps: Boolean, path: String, username: String, password: String) = request {
        signIn(host, port, useHttps, path, username, password)
    }

    fun openPhoneSetup() {
        if (sessionPhase != SessionPhase.SignedOut || busy || phoneSetup == PhoneSetupUiState.Starting) return
        phoneSetupJob?.cancel()
        phoneSetup = PhoneSetupUiState.Starting
        phoneSetupJob = viewModelScope.launch {
            val app = getApplication<Application>()
            val address = phoneSetupAddress(app)
            if (address == null) {
                phoneSetup = PhoneSetupUiState.Unavailable("电视尚未连接可用的局域网，请检查 Wi-Fi 或网线。")
                return@launch
            }
            try {
                val page = withContext(Dispatchers.IO) { app.assets.open("phone_setup.html").use { it.readBytes() } }
                val accepted = servePhoneSetup(address, page, PhoneSetupLifetimeMs, onReady = { url ->
                    val qr = phoneSetupQr(url)
                    withContext(Dispatchers.Main.immediate) { phoneSetup = PhoneSetupUiState.Ready(qr) }
                }, onLogin = ::connectFromPhone)
                phoneSetup = if (accepted || sessionPhase == SessionPhase.SignedIn) PhoneSetupUiState.Closed else
                    PhoneSetupUiState.Unavailable("二维码已过期，请重新生成。")
            } catch (_: IOException) {
                currentCoroutineContext().ensureActive()
                phoneSetup = PhoneSetupUiState.Unavailable("无法打开扫码设置，请重试。")
            }
        }
    }

    fun closePhoneSetup() {
        phoneSetupJob?.cancel()
        phoneSetupJob = null
        phoneSetup = PhoneSetupUiState.Closed
    }

    private suspend fun connectFromPhone(fields: PhoneLoginFields): PhoneLoginResult = withContext(Dispatchers.Main.immediate) {
        if (busy || sessionPhase != SessionPhase.SignedOut) return@withContext PhoneLoginResult.Busy
        busy = true
        error = null
        try {
            signIn(fields.host, fields.port, fields.useHttps, fields.path, fields.username, fields.password)
            PhoneLoginResult.Accepted(error ?: "登录成功，电视已进入鹤映。")
        } catch (failure: IOException) {
            PhoneLoginResult.Rejected(failure.safeNetworkMessage())
        } finally {
            busy = false
        }
    }

    private suspend fun signIn(host: String, port: String, useHttps: Boolean, path: String, username: String, password: String) {
        val address = embyLoginAddress(host, port, useHttps, path)
        val authenticated = EmbyClient.connect(address, username, password, deviceId, Build.MODEL)
        // 认证成功后一次性提交会话；关闭扫码窗口不能让本地存储与页面状态分离。
        withContext(NonCancellable) {
            val saveWarning = try {
                withContext(Dispatchers.IO) { sessions.save(authenticated.session()) }
                null
            } catch (failure: EmbySessionStorageException) {
                failure.message
            }
            client = authenticated
            sessionPhase = SessionPhase.SignedIn
            devicePlaybackProfile.start()
            error = saveWarning
            requestHome(authenticated, route as EmbyRoute.Home)
        }
    }

    fun openEntry(item: EmbyItem) {
        when (item.kind) {
            EmbyKind.LIBRARY -> {
                val connected = client ?: return
                val key = connected.libraryBrowseKey(item.id)
                val fallback = if (route is EmbyRoute.Browse) LibraryView.Folders else LibraryView.Media
                val view = libraryPreferences.view(key, fallback).let {
                    if (it == LibraryView.Collections && item.collectionType != "movies") fallback else it
                }
                val query = storedLibraryQuery(connected, item, view)
                val browse = EmbyRoute.Browse(nextKey++, library = item, initialQuery = query)
                enter(browse)
                if (route === browse) loadLibraryViews(connected, browse)
            }
            else -> enter(EmbyRoute.Details(nextKey++, item))
        }
    }

    fun openBrowse(search: Boolean = false) {
        enter(EmbyRoute.Browse(nextKey++, search = search))
    }

    fun openLatestLibrary(library: EmbyItem) {
        enter(EmbyRoute.Browse(nextKey++, library = library, latest = true))
    }

    fun openSettings() = enter(EmbyRoute.Settings(nextKey++))

    fun back(): Int? {
        if (route is EmbyRoute.Settings && busy) return null
        val previous = backStack.removeLastOrNull() ?: return null
        cancelRequest()
        cancelRoute(route)
        error = null
        val popped = route.key
        route = previous
        if (previous is EmbyRoute.Browse && previous.favoritesChanged) {
            previous.favoritesChanged = false
            client?.let { connected ->
                if (previous.libraryQuery.view == LibraryView.Favorites)
                    startBrowse(connected, previous, "", keepFocus = true)
                loadLibraryViews(connected, previous, includeCollections = false)
            }
        }
        return popped
    }

    fun refresh() {
        val connected = client ?: return
        val current = route
        when (current) {
            is EmbyRoute.Home -> requestHome(connected, current)
            is EmbyRoute.Browse -> if (!current.search || current.page.query.isNotBlank()) {
                if (current.page.initial != LoadPhase.Loading) startBrowse(connected, current, current.page.query)
            }
            is EmbyRoute.Details -> loadDetails(connected, current)
            is EmbyRoute.Settings -> Unit
        }
    }

    fun search(term: String) {
        val connected = client ?: return
        val current = route as? EmbyRoute.Browse ?: return
        if (!current.search) return
        val query = term.trim()
        if (query == current.page.query && current.page.initial in setOf(LoadPhase.Loading, LoadPhase.Ready)) return
        startBrowse(connected, current, query)
    }

    private fun storedLibraryQuery(connected: EmbyClient, library: EmbyItem, view: LibraryView): LibraryQuery {
        val (sort, descending) = libraryPreferences.sort(connected.libraryBrowseKey(library.id), view)
        return LibraryQuery(view, sort, descending, collectionType = library.collectionType)
    }

    fun chooseLibraryView(view: LibraryView) {
        val connected = client ?: return
        val current = route as? EmbyRoute.Browse ?: return
        val library = current.library ?: return
        if (!current.canChooseView || current.libraryQuery.view == view || view !in current.libraryViews) return
        switchLibraryView(connected, current, library, view)
    }

    private fun switchLibraryView(connected: EmbyClient, browse: EmbyRoute.Browse, library: EmbyItem, view: LibraryView) {
        browse.libraryQuery = storedLibraryQuery(connected, library, view)
            .copy(filters = browse.filtersByView[view] ?: LibraryFilters())
        libraryPreferences.storeView(connected.libraryBrowseKey(library.id), view)
        startBrowse(connected, browse, "")
    }

    fun setLibrarySort(sort: LibrarySort, descending: Boolean) {
        val connected = client ?: return
        val current = route as? EmbyRoute.Browse ?: return
        val library = current.library ?: return
        val query = current.libraryQuery
        if (!current.canChooseView || sort !in query.view.sortOptions() ||
            (query.sort == sort && query.descending == descending)) return
        current.libraryQuery = query.copy(sort = sort, descending = descending)
        libraryPreferences.storeSort(connected.libraryBrowseKey(library.id), current.libraryQuery)
        startBrowse(connected, current, "")
    }

    fun setLibraryFilters(filters: LibraryFilters) {
        val connected = client ?: return
        val current = route as? EmbyRoute.Browse ?: return
        val query = current.libraryQuery
        if (!current.canChooseView || !query.view.supportsFilters || query.filters == filters) return
        current.filtersByView[query.view] = filters
        current.libraryQuery = query.copy(filters = filters)
        startBrowse(connected, current, "")
    }

    fun loadLibraryFacets() {
        val connected = client ?: return
        val current = route as? EmbyRoute.Browse ?: return
        val library = current.library ?: return
        if (!current.canChooseView || !current.libraryQuery.view.supportsFilters ||
            current.libraryFacets != null || current.libraryFacetsLoading) return
        current.libraryFacetsLoading = true
        current.libraryFacetsError = null
        current.libraryFacetsRequest = viewModelScope.launch {
            try {
                current.libraryFacets = connected.libraryFacets(library.id, library.collectionType)
            } catch (failure: IOException) {
                if (!handleAuthentication(connected, failure)) current.libraryFacetsError = failure.safeNetworkMessage()
            } finally {
                current.libraryFacetsLoading = false
            }
        }
    }

    private fun loadLibraryViews(connected: EmbyClient, browse: EmbyRoute.Browse, includeCollections: Boolean = true) {
        val library = browse.library ?: return
        browse.libraryViewsRequest?.cancel()
        browse.libraryViewsRequest = viewModelScope.launch {
            suspend fun available(view: LibraryView): Boolean? = try {
                connected.libraryHasItems(library.id, LibraryQuery(view = view, collectionType = library.collectionType))
            } catch (failure: IOException) {
                handleAuthentication(connected, failure)
                null
            }
            val collections = if (includeCollections && library.collectionType == "movies") {
                async { available(LibraryView.Collections) }
            } else null
            val favorites = available(LibraryView.Favorites)
            val hasCollections = collections?.await()
            if (client !== connected) return@launch
            hasCollections?.let { browse.hasCollections = it }
            favorites?.let { browse.hasFavorites = it }
            val selected = browse.libraryQuery.view
            val empty = selected == LibraryView.Collections && hasCollections == false ||
                selected == LibraryView.Favorites && favorites == false
            if (empty && route === browse) {
                browse.focusAnchor = null
                switchLibraryView(connected, browse, library, LibraryView.Media)
            }
        }
    }

    fun loadMore() = nextPage(retry = false)
    fun retryMore() = nextPage(retry = true)

    private fun nextPage(retry: Boolean) {
        val connected = client ?: return
        val phase = if (retry) AppendPhase.Failed else AppendPhase.Idle
        when (val current = route) {
            is EmbyRoute.Browse -> if (current.page.append == phase) loadBrowse(connected, current, append = true)
            is EmbyRoute.Details -> if (current.page.episodesAppend == phase) loadEpisodes(connected, current, append = true)
            else -> Unit
        }
    }

    fun loadHomeSection(id: String) = requestHomeSection(id, retry = false)
    fun retryHomeSection(id: String) = requestHomeSection(id, retry = true)

    private fun requestHomeSection(id: String, retry: Boolean) {
        val home = route as? EmbyRoute.Home ?: return
        val connected = client ?: return
        val section = home.data.sections.firstOrNull { it.id == id } ?: return
        if (section.loading || (section.error != null) != retry || section.loaded && !section.hasMore && !retry) return
        updateSection(home, id) { it.copy(loading = true, error = null) }
        home.sectionJobs[id] = viewModelScope.launch(start = CoroutineStart.LAZY) {
            try {
                val limit = if (section.kind == EmbySectionKind.SPOTLIGHT) 8 else HomePageSize
                val result = sectionSlots.withPermit {
                    nextVisiblePage(section.items, home.sectionCursors[id] ?: PageCursor()) { start ->
                        connected.sectionItems(section, start, limit)
                    }
                }
                if (client !== connected) return@launch
                home.sectionCursors[id] = result.cursor
                val updated = section.copy(items = result.items, loaded = true, loading = false, error = null,
                    hasMore = section.kind != EmbySectionKind.SPOTLIGHT && result.hasMore,
                    totalCount = result.totalCount)
                home.data = home.data.copy(sections = applyHomeSection(home.data, updated))
            } catch (failure: IOException) {
                if (!handleAuthentication(connected, failure) && client === connected) {
                    updateSection(home, id) { it.copy(loading = false, error = failure.safeNetworkMessage()) }
                }
            } finally {
                if (home.sectionJobs[id] === currentCoroutineContext()[Job]) home.sectionJobs.remove(id)
            }
        }.also { it.start() }
    }

    fun toggleFavorite() {
        val connected = client ?: return
        val current = route as? EmbyRoute.Details ?: return
        val item = current.page.item
        if (current.favoriteRequest?.isActive == true) return
        current.page = current.page.copy(favoriteBusy = true, favoriteError = null)
        current.favoriteRequest = viewModelScope.launch {
            try {
                val favorite = connected.setFavorite(item.id, !item.favorite)
                if (client !== connected) return@launch
                fun update(screen: EmbyRoute) {
                    updateItem(screen, item.id) { it.copy(favorite = favorite) }
                    if (favorite != item.favorite && screen is EmbyRoute.Browse && screen.canChooseView)
                        screen.favoritesChanged = true
                }
                backStack.forEach(::update)
                update(route)
                if (favorite == item.favorite) current.page = current.page.copy(favoriteError = "Emby 未更新收藏状态。")
            } catch (failure: IOException) {
                if (!handleAuthentication(connected, failure)) current.page = current.page.copy(favoriteError = failure.safeNetworkMessage())
            } finally {
                current.page = current.page.copy(favoriteBusy = false)
            }
        }
    }

    fun togglePlayed() {
        val connected = client ?: return
        val current = route as? EmbyRoute.Details ?: return
        val item = current.page.playItem ?: return
        if (current.page.playedBusy) return
        current.page = current.page.copy(playedBusy = true, playedError = null)
        current.playedRequest = viewModelScope.launch {
            try {
                val state = connected.setPlayed(item.id, !item.played)
                if (client !== connected) return@launch
                fun update(screen: EmbyRoute) {
                    when (screen) {
                        is EmbyRoute.Home -> screen.data = screen.data.copy(
                            sections = screen.data.sections.map { it.withPlayedState(item.id, state) })
                        is EmbyRoute.Details -> screen.page = screen.page.withPlayedState(item.id, state)
                        else -> updateItem(screen, item.id, state::applyTo)
                    }
                }
                backStack.forEach(::update)
                update(route)
                if (current.page.playItem?.id == item.id && state.played == item.played)
                    current.page = current.page.copy(playedError = "Emby 未更新观看状态。")
            } catch (failure: IOException) {
                if (!handleAuthentication(connected, failure) && client === connected &&
                    current.page.playItem?.id == item.id)
                    current.page = current.page.copy(playedError = failure.safeNetworkMessage())
            } finally {
                current.page = current.page.copy(playedBusy = false)
            }
        }
    }

    fun selectSeason(seasonId: String) {
        val connected = client ?: return
        val current = route as? EmbyRoute.Details ?: return
        if (current.page.seasonId == seasonId || current.page.seasons.none { it.id == seasonId }) return
        startEpisodes(connected, current, seasonId)
    }

    fun selectEpisodeRange(start: Int) {
        val connected = client ?: return
        val current = route as? EmbyRoute.Details ?: return
        val page = current.page
        if (page.episodeRangeStart == start || !page.canSelectEpisodeRange(start)) return
        loadEpisodeRange(connected, current, start)
    }

    fun selectEpisode(episodeId: String) {
        val connected = client ?: return
        val details = route as? EmbyRoute.Details ?: return
        val old = details.page
        val selected = old.withEpisodeSelected(episodeId)
        if (selected === old) return
        details.versionRequest?.cancel()
        details.versionRequest = null
        details.page = selected
        if (versionUnavailable) error = null
        discoverVersions(connected, details)
    }

    private fun enter(destination: EmbyRoute) {
        if (playback != null || openingPlayback != null || prompt != null) return
        cancelRequest()
        backStack.addLast(route)
        route = destination
        error = null
        if (destination !is EmbyRoute.Browse || !destination.search) refresh()
    }

    fun selectVideoVersion(id: String?) {
        val details = route as? EmbyRoute.Details ?: return
        val versions = details.page.videoVersions ?: return
        if (versions.itemId == details.page.playItem?.id && (id == null || versions.options.any { it.id == id })) {
            val connected = client ?: return
            trackPreferences.rememberSource(connected.danmakuNamespace, versions.itemId, id)
            val selected = versions.copy(selectedId = id, explicitTrackChoice = EmbyTrackChoice())
            val source = selected.confirmedSource
            details.page = details.page.copy(videoVersions = selected.copy(trackChoice =
                source?.let { trackPreferences.resolve(connected.danmakuNamespace, versions.itemId, it.id, it.tracks,
                    details.page.playItem?.subtitleSeriesId) }
                    ?: EmbyTrackChoice()))
            if (versionUnavailable) error = null
        }
    }

    fun selectDetailTrack(group: PlaybackOptionGroup, optionId: String) {
        val details = route as? EmbyRoute.Details ?: return
        val versions = details.page.videoVersions?.takeIf { it.itemId == details.page.playItem?.id } ?: return
        val options = versions.detailTrackOptions()
        val choices = when (group) {
            PlaybackOptionGroup.AUDIO -> options.audio
            PlaybackOptionGroup.SUBTITLE -> options.subtitles
            PlaybackOptionGroup.VERSION -> return
        }
        if (choices.none { it.id == optionId }) return
        val index = optionId.toIntOrNull()
        val connected = client ?: return
        val source = versions.confirmedSource ?: return
        trackPreferences.remember(connected.danmakuNamespace, versions.itemId, source.id, group, index, source.tracks,
            details.page.playItem?.subtitleSeriesId)
        fun EmbyTrackChoice.withSelection() = if (group == PlaybackOptionGroup.AUDIO) copy(audioIndex = index)
            else copy(subtitleIndex = index)
        details.page = details.page.copy(videoVersions = versions.copy(
            trackChoice = versions.trackChoice.withSelection(),
            explicitTrackChoice = versions.explicitTrackChoice.withSelection(),
        ))
    }

    private class PlaybackSwap(val run: PlaybackRun, val from: PlaybackCheckpoint,
        val initialPosition: PlaybackCheckpoint, val fallback: Boolean, val recover: Boolean,
        val item: EmbyItem = run.stream.item,
        var offers: List<EmbyOffer> = run.offers,
        val timing: PlaybackTiming = PlaybackTiming(),
        val trackIntent: PlaybackTrackIntent? = null,
        val segmentReturn: PlaybackSegmentReturn? = null,
        val restoredRange: PlaybackSegment? = null,
        val automaticSegment: Boolean = false,
        var warmed: PreparedNextEpisode? = null)

    fun select(item: EmbyItem, fromBeginning: Boolean = false) {
        val connected = client ?: return
        if (playback != null || prompt != null) return
        val requested = if (fromBeginning && item.positionMs != 0L) item.copy(positionMs = 0) else item
        val versions = (route as? EmbyRoute.Details)?.page?.videoVersions?.takeIf { it.itemId == item.id }
        val choice = versions?.validTrackChoice(versions.explicitTrackChoice) ?: EmbyTrackChoice()
        val pinned = versions?.confirmedSource?.id?.takeIf { choice != EmbyTrackChoice() }
        val preferred = trackPreferences.source(connected.danmakuNamespace, item.id)
        val timing = PlaybackTiming()
        request(opening = requested) {
            val profile = playbackProfile()
            val diskCacheEnabled = playbackSettings.value.cacheSize != PlaybackCacheSize.Off
            val negotiated = connected.offers(requested, profile, sourceId = pinned, choice = choice,
                diskCacheEnabled = diskCacheEnabled, timing = timing, preferredSourceId = preferred,
                rememberedTracks = rememberedTracks(connected, item))
            currentCoroutineContext().ensureActive()
            val selected = negotiated.first()
            val versionsForSession = if (pinned == null) negotiated else versions.options.map {
                if (it.id == pinned) selected else EmbyOffer(it.id, it.label, null, null, it.sourceItemId)
            }
            if (selected.stream == null) prompt = PlaybackPrompt(requested, selected.sourceId, selected.reason, choice, versionsForSession)
            else openPlayback(connected, selected.stream, versionsForSession, timing)
        }
    }

    fun confirmTranscode(confirmation: PlaybackPrompt) {
        val connected = client ?: return
        if (prompt !== confirmation) return
        val pending = swap
        if (pending == null) {
            request(opening = confirmation.item) {
                val timing = PlaybackTiming()
                prompt = null
                val result = connected.offers(confirmation.item, playbackProfile(), confirmation.sourceId,
                    EmbyMethod.Transcode, confirmation.choice, timing = timing,
                    rememberedTracks = rememberedTracks(connected, confirmation.item)).single()
                currentCoroutineContext().ensureActive()
                val stream = result.stream ?: throw EmbyException(result.reason ?: "Emby 未提供可用的视频转码流。")
                openPlayback(connected, stream, confirmation.offers, timing)
                consentedSources.add(stream.item.id to stream.sourceId)
            }
        } else {
            prompt = null
            negotiateSwap(connected, pending, confirmation.sourceId, EmbyMethod.Transcode, confirmation.choice)
        }
    }

    fun requestPlaybackSwitch(runId: Int, checkpoint: PlaybackCheckpoint, sourceId: String, choice: EmbyTrackChoice,
        remember: PlaybackOptionGroup): Boolean {
        val connected = client ?: return false
        val active = playback?.takeIf { it.id == runId } ?: return false
        if (swap != null || prompt != null || active.offers.none { it.sourceId == sourceId }) return false
        val intentChoice = when (remember) {
            PlaybackOptionGroup.AUDIO -> EmbyTrackChoice(audioIndex = choice.audioIndex)
            PlaybackOptionGroup.SUBTITLE -> EmbyTrackChoice(subtitleIndex = choice.subtitleIndex)
            PlaybackOptionGroup.VERSION -> EmbyTrackChoice()
        }
        val pending = PlaybackSwap(active, checkpoint, checkpoint, fallback = false, recover = false,
            trackIntent = PlaybackTrackIntent(remember, intentChoice))
        swap = pending
        val minimum = if (checkpoint.sourceId == sourceId) checkpoint.method else EmbyMethod.DirectPlay
        negotiateSwap(connected, pending, sourceId, minimum, choice)
        return true
    }

    fun requestPlaybackItem(runId: Int, checkpoint: PlaybackCheckpoint, itemId: String,
        prepared: PreparedNextEpisode? = null, previousEndAtMs: Long? = null,
        segmentReturn: PlaybackSegmentReturn? = null, resumeCheckpoint: PlaybackSegmentReturn? = null,
        automaticSegment: Boolean = false): Boolean {
        val connected = client ?: return false
        val active = playback?.takeIf { it.id == runId } ?: return false
        if (checkpoint.sourceId != active.stream.sourceId) return false
        if (swap != null || prompt != null || active.recovery != null || itemId == active.stream.item.id) return false
        val item = playbackQueue.items.firstOrNull { it.id == itemId && it.playable } ?: return false
        val resume = resumeCheckpoint?.takeIf { it.itemId == itemId }?.checkpoint
        val start = if (resume == null) item.forQueuePlayback() else item.copy(positionMs = resume.positionMs)
        val initial = resume ?: checkpoint.copy(positionMs = start.positionMs, choice = EmbyTrackChoice())
        val pending = PlaybackSwap(active, checkpoint, initial, fallback = false, recover = false, item = start,
            timing = PlaybackTiming(previousEndAtMs), segmentReturn = segmentReturn, restoredRange = resumeCheckpoint?.range,
            automaticSegment = automaticSegment)
        swap = pending
        if (prepared != null && resume == null && preparedMatches(connected, pending, prepared)) {
            playbackNotice = null
            pending.offers = prepared.offers
            pending.warmed = prepared
            publishReplacement(pending, prepared.stream, PlaybackStartupPlan(prepared.startupIntro, prepared.segmentSeed))
        } else {
            if (resume == null) pending.timing.markColdStart(
                if (prepared == null) PlaybackColdStart.NoWarmSource else PlaybackColdStart.RulesChanged,
            )
            negotiateSwap(connected, pending, resume?.sourceId, resume?.method ?: EmbyMethod.DirectPlay, initial.choice)
        }
        return true
    }

    private fun preparedMatches(connected: EmbyClient, pending: PlaybackSwap, plan: PreparedNextEpisode): Boolean {
        val target = nextEpisodeTarget(pending.run) ?: return false
        val stream = plan.stream
        return plan.owner === connected && pending.item.id == target.itemId &&
            plan.matches(target, pending.initialPosition.positionMs, pending.initialPosition.play) &&
            stream.choice == rememberedTracks(connected, pending.item)(stream.sourceId, stream.tracks) &&
            playbackSidecarTrack(stream) == null
    }

    fun revalidatePreparedReplacement(runId: Int, replacementId: Int): Boolean {
        val pending = swap?.takeIf { it.run.id == runId && playback?.id == runId } ?: return false
        val connected = client ?: return false
        if (playbackReplacement?.id != replacementId) return false
        val warmed = pending.warmed ?: return true
        if (preparedMatches(connected, pending, warmed)) return true
        pending.warmed = null
        pending.timing.markColdStart(PlaybackColdStart.RulesChanged)
        playbackReplacement = null
        negotiateSwap(connected, pending, null, EmbyMethod.DirectPlay, pending.initialPosition.choice)
        return false
    }

    fun discardPlaybackReplacement(runId: Int, replacementId: Int) {
        if (swap?.run?.id == runId && playbackReplacement?.id == replacementId) clearSwap()
    }

    internal fun nextEpisodeTarget(active: PlaybackRun): NextEpisodeTarget? {
        val prefs = playbackSettings.value
        if (!prefs.autoplayNextEpisode || prefs.nextEpisodePreload.thresholdPercent == 0 ||
            active.stream.item.kind != EmbyKind.EPISODE) return null
        val next = playbackQueue.nextAfter(active.stream.item.id)?.takeIf { it.playable } ?: return null
        return NextEpisodeTarget(active.id, next.id, prefs.nextEpisodePreload, prefs.cacheSize, playbackSegments.revision,
            prefs.introMode, active.stream.sourceId, preferredPlaybackSource(next.id), prefs.episodeCreditsMode,
            prefs.autoplayNextEpisode, prefs.segmentSources)
    }

    suspend fun prepareNextEpisode(target: NextEpisodeTarget): PreparedNextEpisode? {
        val connected = client ?: return null
        val active = playback?.takeIf { nextEpisodeTarget(it) == target } ?: return null
        val next = playbackQueue.nextAfter(active.stream.item.id) ?: return null
        // A background failure must not interrupt the current video or prompt for transcoding.
        val offers = try {
            connected.offers(next.forQueuePlayback(), playbackProfile(),
                diskCacheEnabled = target.cacheSize != PlaybackCacheSize.Off, forPreload = true,
                preferredSourceId = target.preferredSourceId,
                rememberedTracks = rememberedTracks(connected, next))
        } catch (_: IOException) {
            return null
        }
        val stream = offers.firstOrNull()?.stream?.takeIf { it.preloadEligible && playbackSidecarTrack(it) == null } ?: return null
        val startup = startupPlan(connected, stream, offers.size, target)
        if (client !== connected || playback?.let(::nextEpisodeTarget) != target ||
            stream.choice != rememberedTracks(connected, next)(stream.sourceId, stream.tracks)) return null
        return PreparedNextEpisode(target, stream, offers, startup.intro, startup.seed, connected)
    }

    private suspend fun startupPlan(client: EmbyClient, stream: EmbyStream, sourceCount: Int,
        target: NextEpisodeTarget): PlaybackStartupPlan {
        val duration = stream.sourceDurationMs
        if (target.introMode != PlaybackSegmentMode.Auto || duration <= 0) return PlaybackStartupPlan()
        val position = stream.startPositionMs
        val sources = target.segmentSources
        val isEpisode = stream.item.kind == EmbyKind.EPISODE
        val useCommunity = PlaybackSegmentSource.TheIntroDb !in sources.intro.disabled
        val providers = mutableMapOf<PlaybackSegmentSource, PlaybackSegmentData>()
        val loading = PlaybackSegmentData(status = PlaybackSegmentStatus.Loading)
        val negotiated = stream.negotiatedSegments(duration)
        val identityKnown = !isEpisode || stream.item.seriesId != null && stream.item.seasonNumber != null
        if (PlaybackSegmentSource.Emby !in sources.intro.disabled) {
            providers[PlaybackSegmentSource.Emby] =
                negotiated?.takeIf { identityKnown && it.intro?.allowsPrompt == true } ?: loading
        }
        if (useCommunity) providers[PlaybackSegmentSource.TheIntroDb] = loading
        suspend fun rules(item: EmbyItem) = playbackSegments.load(
            item.segmentKey(client.danmakuNamespace, stream.sourceId, duration, duration))
        fun selected(local: PlaybackSegmentRules): PlaybackResolvedSegments =
            resolvePlaybackSegments(duration, local, providers, sources, localLoaded = true,
                allowSharedAuto = sourceCount == 1, isEpisode = isEpisode)
        fun intro(resolved: PlaybackResolvedSegments): PlaybackStartupIntro? {
            val action = resolved.actionAt(position, isEpisode, autoplayNextEpisode = false, hasPlayableSuccessor = false)
                ?.takeIf { it.kind == PlaybackSegmentKind.Intro && it.automatic } ?: return null
            if (action.range.endMs == duration) return null
            return PlaybackStartupIntro(action.range, duration, target.segmentRevision, sources,
                checkNotNull(resolved.intro).source)
        }
        return withTimeoutOrNull(1_500L) {
            val local = rules(stream.item)
            val initial = selected(local)
            if (initial.intro?.candidate?.allowsAutoSkip == true) {
                return@withTimeoutOrNull PlaybackStartupPlan(intro(initial))
            }
            val metadata = segmentDiscovery.metadata(client, stream, sourceCount, sources, lookupCommunityIds = useCommunity)
            var seed = PlaybackSegmentSeed(metadata, sources, useCommunity, duration).takeUnless { metadata.unavailable }
            val enriched = if (metadata.item == stream.item) local else rules(metadata.item)
            if (PlaybackSegmentSource.Emby in providers) {
                providers[PlaybackSegmentSource.Emby] = checkNotNull(
                    negotiatedAndDiscoveredSegments(negotiated, metadata.embyFor(duration)),
                )
            }
            val beforeCommunity = selected(enriched)
            if (useCommunity && beforeCommunity.introStatus == PlaybackSegmentStatus.Loading) {
                val community = segmentDiscovery.external(PlaybackSegmentSource.TheIntroDb, metadata, duration)
                providers[PlaybackSegmentSource.TheIntroDb] = community
                seed = seed?.copy(communityIntro = community)
            }
            PlaybackStartupPlan(intro(selected(enriched)), seed)
        } ?: PlaybackStartupPlan()
    }

    fun retryPlaybackQueue() {
        if (playbackQueue.loading || playbackQueue.error == null) return
        playback?.let { loadQueue(it.stream.item, preserve = true) }
    }

    private fun loadQueue(item: EmbyItem, preserve: Boolean = false) {
        val connected = client ?: return
        queueJob?.cancel()
        val generation = ++queueGeneration
        playbackQueue = PlaybackQueue(if (preserve) playbackQueue.items else listOf(item),
            loading = item.kind == EmbyKind.EPISODE)
        if (item.kind != EmbyKind.EPISODE) return
        queueJob = viewModelScope.launch {
            try {
                loadPlaybackQueue(item, connected::details,
                    { series, start, limit -> connected.episodes(series, null, start, limit) }) { items ->
                    if (generation == queueGeneration && client === connected && playback != null) {
                        playbackQueue = PlaybackQueue(items, loading = true)
                    }
                }
                if (generation == queueGeneration && client === connected && playback != null) {
                    playbackQueue = playbackQueue.copy(loading = false)
                }
            } catch (failure: IOException) {
                if (generation == queueGeneration && client === connected && playback != null &&
                    !handleAuthentication(connected, failure)) {
                    playbackQueue = playbackQueue.copy(loading = false, error = failure.safeNetworkMessage())
                }
            }
        }
    }

    private fun clearPlaybackQueue() {
        ++queueGeneration
        queueJob?.cancel()
        queueJob = null
        playbackQueue = PlaybackQueue()
    }

    fun playbackSourceFailed(runId: Int, checkpoint: PlaybackCheckpoint) {
        val connected = client ?: return
        val active = playback?.takeIf { it.id == runId } ?: return
        if (swap != null || active.recovery != null && active.segmentReturn == null ||
            checkpoint.method == EmbyMethod.Transcode) return
        val pending = PlaybackSwap(active, checkpoint, checkpoint, fallback = true, recover = false)
        swap = pending
        if (checkpoint.method == EmbyMethod.DirectPlay) {
            negotiateSwap(connected, pending, checkpoint.sourceId, EmbyMethod.DirectStream, checkpoint.choice)
        } else if ((active.stream.item.id to checkpoint.sourceId) in consentedSources) {
            negotiateSwap(connected, pending, checkpoint.sourceId, EmbyMethod.Transcode, checkpoint.choice)
        } else prompt = PlaybackPrompt(active.stream.item.copy(positionMs = checkpoint.positionMs), checkpoint.sourceId,
            "保留原视频的播放方式仍不可用。", checkpoint.choice, active.offers)
    }

    fun retryPlaybackSource(runId: Int, checkpoint: PlaybackCheckpoint): Boolean {
        val connected = client ?: return false
        val active = playback?.takeIf { it.id == runId } ?: return false
        if (swap != null || prompt != null) return false
        val target = active.recovery ?: checkpoint
        val pending = PlaybackSwap(active, checkpoint, target, fallback = false, recover = true,
            item = active.recoveryItem ?: active.stream.item, offers = active.recoveryOffers ?: active.offers,
            restoredRange = active.segmentReturn?.takeIf {
                active.recoveryItem?.id == it.itemId && target.sourceId == it.checkpoint.sourceId
            }?.range)
        swap = pending
        negotiateSwap(connected, pending, target.sourceId, target.method, target.choice)
        return true
    }

    private fun negotiateSwap(connected: EmbyClient, pending: PlaybackSwap, sourceId: String?,
        method: EmbyMethod, choice: EmbyTrackChoice) {
        playbackNotice = null
        swapJob = viewModelScope.launch {
            val item = pending.item.copy(positionMs = pending.initialPosition.positionMs)
            try {
                val profile = playbackProfile()
                val offers = connected.offers(item, profile, sourceId, method, choice,
                    diskCacheEnabled = playbackSettings.value.cacheSize != PlaybackCacheSize.Off, timing = pending.timing,
                    preferredSourceId = if (sourceId == null) trackPreferences.source(connected.danmakuNamespace, item.id) else null,
                    rememberedTracks = if (pending.restoredRange == null) rememberedTracks(connected, item) else null)
                if (sourceId == null || pending.restoredRange != null) pending.offers = offers
                var offer = if (sourceId == null) offers.first() else offers.single()
                val consent = item.id to offer.sourceId
                if (offer.stream == null && method != EmbyMethod.Transcode && consent in consentedSources) {
                    offer = connected.offers(item, profile, offer.sourceId, EmbyMethod.Transcode, choice, timing = pending.timing,
                        rememberedTracks = if (pending.restoredRange == null) rememberedTracks(connected, item) else null).single()
                }
                if (swap !== pending || client !== connected) return@launch
                val stream = offer.stream
                if (stream != null) {
                    if (pending.segmentReturn != null && playbackQueue.nextAfter(pending.run.stream.item.id)?.id != item.id) {
                        swap = null
                        return@launch
                    }
                    if (item.id != pending.run.stream.item.id && playbackSidecarTrack(stream) != null) {
                        pending.timing.markColdStart(PlaybackColdStart.ExternalSubtitle)
                    }
                    if (stream.method == EmbyMethod.Transcode) consentedSources.add(consent)
                    pending.offers = pending.offers.map { if (it.sourceId == offer.sourceId) offer else it }
                    publishReplacement(pending, stream)
                } else if (pending.automaticSegment) {
                    swap = null
                } else if (method == EmbyMethod.Transcode || consent in consentedSources) {
                    throw EmbyException(offer.reason ?: "Emby 未提供可用的视频转码流。")
                } else {
                    prompt = PlaybackPrompt(item, offer.sourceId, offer.reason, choice, pending.offers)
                }
            } catch (failure: IOException) {
                if (swap === pending && !handleAuthentication(connected, failure)) {
                    if (!pending.automaticSegment) playbackNotice = failure.safeNetworkMessage()
                    swap = null
                }
            }
        }
    }

    private fun publishReplacement(pending: PlaybackSwap, stream: EmbyStream, startup: PlaybackStartupPlan = PlaybackStartupPlan()) {
        val recovery = pending.run.recovery ?: pending.from.takeUnless { pending.fallback || pending.recover }
        val fallbackRun = pending.run.takeIf {
            pending.fallback && stream.item.id == it.stream.item.id && stream.sourceId == it.stream.sourceId
        }
        playbackReplacement = PlaybackRun(nextPlaybackId++, stream, pending.offers, pending.initialPosition.play,
            recovery, if (recovery == null) null else pending.run.recoveryItem ?: pending.run.stream.item,
            if (recovery == null) null else pending.run.recoveryOffers ?: pending.run.offers,
            startupIntro = startup.intro, segmentSeed = startup.seed, timing = pending.timing, trackIntent = pending.trackIntent,
            segmentReturn = pending.segmentReturn ?: fallbackRun?.segmentReturn,
            restoredRange = pending.restoredRange ?: fallbackRun?.restoredRange)
    }

    fun cancelPlaybackSwitch(runId: Int) {
        if (swap?.run?.id != runId || playbackReplacement != null) return
        clearSwap()
    }

    fun commitPlaybackSwitch(runId: Int, replacementId: Int) {
        val replacement = playbackReplacement?.takeIf { it.id == replacementId } ?: return
        if (playback?.id != runId || swap?.run?.id != runId) return
        clearSwap()
        playback = replacement
        if (playbackQueue.items.none { it.id == replacement.stream.item.id }) loadQueue(replacement.stream.item)
    }

    fun rememberPlaybackTrack(runId: Int, group: PlaybackOptionGroup, index: Int?) {
        val connected = client ?: return
        val stream = playback?.takeIf { it.id == runId }?.stream ?: return
        if (index == null) return // Unmapped player rows are not the detail page's explicit Default.
        trackPreferences.remember(connected.danmakuNamespace, stream.item.id, stream.sourceId, group, index, stream.tracks,
            subtitleSeries(stream.item))
    }

    fun rememberOnlineSubtitle(runId: Int, releaseKey: String?) {
        val connected = client ?: return
        val stream = playback?.takeIf { it.id == runId }?.stream ?: return
        trackPreferences.rememberOnline(connected.danmakuNamespace, stream.item.id, stream.sourceId, releaseKey, subtitleSeries(stream.item))
    }

    fun preferredOnlineSubtitle(runId: Int): String? {
        val connected = client ?: return null
        val stream = playback?.takeIf { it.id == runId }?.stream ?: return null
        return trackPreferences.preferredOnline(connected.danmakuNamespace, stream.item.id, stream.sourceId,
            stream.tracks, subtitleSeries(stream.item))
    }

    fun playbackReady(runId: Int) {
        val current = playback?.takeIf { it.id == runId } ?: return
        val connected = client ?: return
        current.trackIntent?.let { intent ->
            if (intent.group == PlaybackOptionGroup.VERSION) {
                trackPreferences.rememberSource(connected.danmakuNamespace, current.stream.item.id, current.stream.sourceId)
            } else {
                val index = if (intent.group == PlaybackOptionGroup.AUDIO) intent.choice.audioIndex else intent.choice.subtitleIndex
                rememberPlaybackTrack(runId, intent.group, index)
            }
        }
        if (current.stream.choice == rememberedTracks(connected, current.stream.item)(current.stream.sourceId, current.stream.tracks)) {
            trackPreferences.seedSeries(connected.danmakuNamespace, current.stream.item.id, current.stream.sourceId,
                current.stream.tracks, subtitleSeries(current.stream.item))
        }
        if (current.recovery != null || current.trackIntent != null) {
            playback = current.copy(recovery = null, recoveryItem = null, recoveryOffers = null, trackIntent = null)
        }
    }

    fun playbackReports(owner: EmbyClient): PlaybackReportOrder =
        reportOrder?.takeIf { it.first === owner }?.second
            ?: PlaybackReportOrder().also { reportOrder = owner to it }

    fun playbackAuthenticationFailed(owner: EmbyClient) {
        if (client === owner) expireSession()
    }

    fun closePlayback(runId: Int, positionMs: Long?, reportsDone: Deferred<Unit>) {
        val itemId = playback?.takeIf { it.id == runId }?.stream?.item?.id ?: return
        clearSwap()
        clearPlaybackQueue()
        playback = null
        playbackNotice = null
        consentedSources.clear()
        if (positionMs != null) {
            fun update(screen: EmbyRoute) = updateItem(screen, itemId) { it.copy(positionMs = positionMs) }
            backStack.forEach(::update)
            update(route)
        }
        val connected = client ?: return
        val detailRoute = route as? EmbyRoute.Details
        detailRoute?.page?.videoVersions?.let { versions ->
            detailRoute.page = detailRoute.page.copy(videoVersions = trackPreferences.restoreVersions(connected.danmakuNamespace,
                versions, detailRoute.page.playItem?.subtitleSeriesId))
        }
        resumeRefresh?.cancel()
        resumeRefresh = viewModelScope.launch {
            // Leave the player immediately; only the authoritative Emby refresh needs the ordered STOP.
            reportsDone.await()
            if (client !== connected || playback != null) return@launch
            coroutineScope {
                val fresh = async {
                    try { connected.details(itemId) }
                    catch (failure: IOException) { handleAuthentication(connected, failure); null }
                }
                val home = (route as? EmbyRoute.Home) ?: backStack.filterIsInstance<EmbyRoute.Home>().firstOrNull()
                val resume = home?.data?.sections.orEmpty().filter {
                    it.kind == EmbySectionKind.CONTINUE && it.loaded && !it.loading
                }.associateWith { section ->
                    async {
                        try { sectionSlots.withPermit { connected.sectionItems(section, 0, HomePageSize) } }
                        catch (failure: IOException) {
                            handleAuthentication(connected, failure)
                            null
                        }
                    }
                }
                val details = route as? EmbyRoute.Details
                val previousPlayItem = details?.page?.playItem?.id
                fresh.await()?.let { updated ->
                    if (client !== connected) return@coroutineScope
                    fun update(screen: EmbyRoute) = updateItem(screen, updated.id) {
                        it.copy(positionMs = updated.positionMs, played = updated.played, favorite = updated.favorite)
                    }
                    backStack.forEach(::update)
                    update(route)
                    if (details != null && details.page.playItem?.id != previousPlayItem) discoverVersions(connected, details)
                }
                if (home != null) for ((section, response) in resume) {
                    val first = response.await() ?: continue
                    updateSection(home, section.id) {
                        if (!it.loading && (home.sectionCursors[it.id]?.start ?: 0) <= HomePageSize) {
                            home.sectionCursors[it.id] = PageCursor(first.consumed, first.rawIds)
                            it.copy(items = first.items, hasMore = first.hasMore, totalCount = first.totalCount)
                        } else it.copy(items = appendDistinct(first.items, it.items.filterNot { existing ->
                            existing.id == itemId && first.items.none { row -> row.id == itemId }
                        }))
                    }
                }
            }
        }
    }

    fun dismissPrompt() {
        swap?.run?.id?.let(::cancelPlaybackSwitch) ?: run { prompt = null }
    }

    fun disconnect() {
        val connected = client ?: return
        request {
            withContext(Dispatchers.IO) { sessions.clear() }
            resetSession()
            viewModelScope.launch {
                try {
                    connected.logout()
                } catch (_: IOException) {
                    // 本地已退出；不能把失败的服务器响应或请求地址写进日志。
                }
            }
        }
    }

    private fun openPlayback(connected: EmbyClient, stream: EmbyStream, offers: List<EmbyOffer>,
        timing: PlaybackTiming) {
        if (client !== connected) return
        prompt = null
        error = null
        playbackNotice = null
        consentedSources.clear()
        resumeRefresh?.cancel()
        playback = PlaybackRun(nextPlaybackId++, stream, offers, timing = timing)
        loadQueue(stream.item)
    }

    private fun clearSwap() {
        swapJob?.cancel()
        swapJob = null
        swap = null
        playbackReplacement = null
        prompt = null
    }

    private fun requestHome(connected: EmbyClient, home: EmbyRoute.Home) {
        if (homeRequest?.isActive == true) return
        if (home.data.sections.isEmpty()) home.data = home.data.copy(initial = LoadPhase.Loading, initialError = null)
        homeRequest = viewModelScope.launch {
            try {
                loadHome(connected, home)
            } catch (failure: IOException) {
                if (client !== connected) return@launch
                if (!handleAuthentication(connected, failure)) {
                    home.data = if (home.data.sections.isEmpty()) {
                        home.data.copy(initial = LoadPhase.Failed, initialError = failure.safeNetworkMessage())
                    } else home.data.copy(warning = failure.safeNetworkMessage())
                }
            }
        }
    }

    private suspend fun loadHome(connected: EmbyClient, home: EmbyRoute.Home) {
        val configuration = connected.homeSections()
        cancelSections(home)
        home.sectionCursors.clear()
        home.data = Dashboard(configuration.sections, configuration.warning, LoadPhase.Ready, defaultLayout = configuration.defaultLayout)
    }

    private fun startBrowse(connected: EmbyClient, browse: EmbyRoute.Browse, term: String, keepFocus: Boolean = false) {
        browse.pageRequest?.cancel()
        browse.pagination.reset(PageScope(browse.key, term))
        if (!keepFocus && browse.focusAnchor?.itemId != null) browse.focusAnchor = null
        browse.page = BrowsePage(query = term)
        if (!browse.search || term.isNotEmpty()) loadBrowse(connected, browse, append = false)
    }

    private fun loadBrowse(connected: EmbyClient, browse: EmbyRoute.Browse, append: Boolean) {
        val term = browse.page.query
        val request = browse.pagination.begin(PageScope(browse.key, term)) ?: return
        browse.page = if (append) browse.page.copy(pageError = null, append = AppendPhase.Loading)
        else browse.page.copy(initial = LoadPhase.Loading, initialError = null)
        val previous = browse.page.items
        val libraryQuery = browse.libraryQuery.takeIf { browse.canChooseView }
        browse.pageRequest = viewModelScope.launch {
            try {
                val result = nextVisiblePage(previous, request.cursor) { start ->
                    connected.browse(start, PageSize, term = term, parentId = browse.library?.id, recent = browse.latest,
                        libraryQuery = libraryQuery)
                }
                if (client === connected && browse.pagination.commit(request, result)) {
                    browse.page = BrowsePage(items = result.items, query = term, totalCount = result.totalCount,
                        initial = LoadPhase.Ready, append = if (result.hasMore) AppendPhase.Idle else AppendPhase.End)
                }
            } catch (failure: IOException) {
                if (!handleAuthentication(connected, failure) && client === connected && browse.pagination.fail(request)) {
                    val message = failure.safeNetworkMessage()
                    browse.page = if (append) browse.page.copy(pageError = message, append = AppendPhase.Failed)
                    else browse.page.copy(initial = LoadPhase.Failed, initialError = message)
                }
            }
        }
    }

    private fun loadDetails(connected: EmbyClient, details: EmbyRoute.Details) {
        val id = details.entry.id
        if (details.detailRequest?.isActive != true) {
            details.page = details.page.copy(detailError = null)
            val itemAtRequest = details.page.item
            details.detailRequest = viewModelScope.launch {
                try {
                    val info = connected.detailPage(id)
                    if (!owns(connected, details)) return@launch
                    val old = details.page.videoVersions
                    val versions = info.videoVersions
                        ?.takeIf { details.entry.kind != EmbyKind.SERIES || it.itemId == details.page.playItem?.id }
                        ?.let { fresh -> trackPreferences.restoreVersions(connected.danmakuNamespace, fresh,
                            (details.page.playItem?.takeIf { it.id == fresh.itemId } ?: info.playItem)?.subtitleSeriesId) }
                    val current = details.page
                    val watchedChanged = current.item.played != itemAtRequest.played ||
                        current.item.positionMs != itemAtRequest.positionMs
                    val favoriteChanged = current.favoriteBusy || current.item.favorite != itemAtRequest.favorite
                    val item = if (watchedChanged || favoriteChanged) info.item.copy(
                        favorite = if (favoriteChanged) current.item.favorite else info.item.favorite,
                        played = if (watchedChanged) current.item.played else info.item.played,
                        positionMs = if (watchedChanged) current.item.positionMs else info.item.positionMs,
                    ) else info.item
                    details.page = current.copy(item = item, cast = info.cast, officialRating = info.officialRating,
                        videoVersions = versions ?: old)
                    discoverVersions(connected, details)
                } catch (failure: IOException) {
                    if (!handleAuthentication(connected, failure)) {
                        details.page = details.page.copy(detailError = failure.safeNetworkMessage())
                        discoverVersions(connected, details)
                    }
                }
            }
        }
        if (details.entry.kind == EmbyKind.SERIES && details.seasonsRequest?.isActive != true && details.page.seasons.isEmpty()) {
            details.page = details.page.copy(episodesInitial = LoadPhase.Loading, episodesInitialError = null)
            details.seasonsRequest = viewModelScope.launch {
                try {
                    val seasons = connected.seasons(id).distinctBy { it.id }
                    if (!owns(connected, details)) return@launch
                    val seasonId = details.page.seasonId?.takeIf { current -> seasons.any { it.id == current } }
                        ?: seasons.firstOrNull { it.seasonNumber != 0 }?.id ?: seasons.firstOrNull()?.id
                    details.page = details.page.copy(seasons = seasons)
                    startEpisodes(connected, details, seasonId)
                } catch (failure: IOException) {
                    if (!handleAuthentication(connected, failure)) details.page = details.page.copy(
                        episodesInitial = LoadPhase.Failed, episodesInitialError = failure.safeNetworkMessage())
                }
            }
        }
        if (details.similarRequest?.isActive != true && details.page.similar.isEmpty()) {
            details.similarRequest = viewModelScope.launch {
                try {
                    val items = connected.similar(id).distinctBy { it.id }
                    if (owns(connected, details)) details.page = details.page.copy(similar = items)
                } catch (failure: IOException) {
                    handleAuthentication(connected, failure)
                }
            }
        }
    }

    private fun owns(connected: EmbyClient, details: EmbyRoute.Details) =
        client === connected && (route === details || details in backStack)

    private fun discoverVersions(connected: EmbyClient, details: EmbyRoute.Details) {
        val item = details.page.playItem ?: return
        val current = details.page.videoVersions?.takeIf { it.itemId == item.id }
        if (details.versionRequest != null || current?.options?.all { it.tracks.isNotEmpty() } == true) return
        details.versionRequest = viewModelScope.launch {
            try {
                val versions = withTimeoutOrNull(8_000) { connected.videoVersions(item.id) } ?: return@launch
                val page = details.page
                if (owns(connected, details) && page.playItem?.id == item.id && versions.isNotEmpty()) {
                    val discovered = trackPreferences.restoreVersions(connected.danmakuNamespace, VideoVersions(item.id, versions),
                        item.subtitleSeriesId)
                    details.page = page.copy(videoVersions = discovered)
                }
            } catch (failure: IOException) {
                handleAuthentication(connected, failure)
                // Optional metadata; never block the main play action.
            }
        }
    }

    fun retryEpisodes() {
        val current = route as? EmbyRoute.Details ?: return
        val connected = client ?: return
        if (current.page.episodesInitial != LoadPhase.Failed) return
        if (current.page.seasons.isEmpty() && current.episodeRequest == null) loadDetails(connected, current)
        else loadEpisodes(connected, current, append = false)
    }

    private fun startEpisodes(connected: EmbyClient, details: EmbyRoute.Details, seasonId: String?) {
        details.versionRequest?.cancel()
        details.versionRequest = null
        details.page = details.page.copy(seasonId = seasonId, selectedEpisode = null, videoVersions = null,
            episodeTotalCount = null, playedError = null)
        loadEpisodeRange(connected, details, 0)
    }

    private fun loadEpisodeRange(connected: EmbyClient, details: EmbyRoute.Details, start: Int) {
        details.episodeRequest?.cancel()
        details.episodePagination.reset(PageScope(details.key, details.page.seasonId), start)
        details.page = details.page.copy(episodeRangeStart = start, episodes = emptyList(),
            episodesPageError = null, episodesAppend = AppendPhase.End)
        loadEpisodes(connected, details, append = false)
    }

    private fun loadEpisodes(connected: EmbyClient, details: EmbyRoute.Details, append: Boolean) {
        val seasonId = details.page.seasonId
        val request = details.episodePagination.begin(PageScope(details.key, seasonId)) ?: return
        details.page = if (append) details.page.copy(episodesPageError = null, episodesAppend = AppendPhase.Loading)
        else details.page.copy(episodesInitial = LoadPhase.Loading, episodesInitialError = null)
        val page = details.page
        val end = if (page.episodeRangeCount > 1)
            (page.episodeRangeStart.toLong() + EpisodeRangeSize).coerceAtMost(checkNotNull(page.episodeTotalCount).toLong()).toInt()
        else Int.MAX_VALUE
        details.episodeRequest = viewModelScope.launch {
            try {
                val result = nextVisiblePage(page.episodes, request.cursor, end) { start ->
                    connected.episodes(details.entry.id, seasonId, start, minOf(EpisodeRangeSize, end - start))
                }
                if (client === connected && details.episodePagination.commit(request, result)) {
                    val previous = details.page
                    val total = result.totalCount ?: previous.episodeTotalCount
                    if (previous.episodeRangeStart > 0 && total != null && total <= previous.episodeRangeStart) {
                        details.page = previous.copy(episodeTotalCount = total)
                        loadEpisodeRange(connected, details, 0)
                        return@launch
                    }
                    val episodes = if (append && page.episodes !== previous.episodes)
                        appendDistinct(previous.episodes, result.items) else result.items
                    val updated = previous.copy(episodes = episodes, episodesInitial = LoadPhase.Ready,
                        episodeTotalCount = total)
                    val hasMore = result.hasMore && (updated.episodeRangeCount <= 1 ||
                        result.cursor.start - updated.episodeRangeStart < EpisodeRangeSize)
                    val selected = updated.selectedEpisode
                    details.page = updated.copy(
                        episodesAppend = if (hasMore) AppendPhase.Idle else AppendPhase.End,
                        selectedEpisode = if (selected == null) updated.playItem
                        else episodes.firstOrNull { it.id == selected.id } ?: selected)
                    discoverVersions(connected, details)
                }
            } catch (failure: IOException) {
                if (!handleAuthentication(connected, failure) && client === connected && details.episodePagination.fail(request)) {
                    val message = failure.safeNetworkMessage()
                    details.page = if (append) details.page.copy(episodesPageError = message,
                        episodesAppend = AppendPhase.Failed)
                    else details.page.copy(episodesInitial = LoadPhase.Failed, episodesInitialError = message)
                }
            }
        }
    }

    private fun appendDistinct(previous: List<EmbyItem>, next: List<EmbyItem>): List<EmbyItem> =
        if (previous.isEmpty()) next.distinctBy { it.id } else if (next.isEmpty()) previous
        else (previous + next).distinctBy { it.id }

    private fun updateItem(screen: EmbyRoute, id: String, change: (EmbyItem) -> EmbyItem) {
        fun List<EmbyItem>.updated(): List<EmbyItem> {
            val index = indexOfFirst { it.id == id }
            if (index < 0) return this
            val updated = change(this[index])
            return if (this[index] == updated) this else toMutableList().apply { this[index] = updated }
        }
        when (screen) {
            is EmbyRoute.Home -> screen.data = screen.data.copy(sections = screen.data.sections.map { section ->
                section.copy(items = section.items.updated())
            })
            is EmbyRoute.Browse -> screen.page = screen.page.copy(items = screen.page.items.updated())
            is EmbyRoute.Details -> screen.page = screen.page.let {
                it.copy(item = if (it.item.id == id) change(it.item) else it.item, episodes = it.episodes.updated(),
                    similar = it.similar.updated(), selectedEpisode = it.selectedEpisode?.let { episode ->
                        if (episode.id == id) change(episode) else episode
                    })
            }
            is EmbyRoute.Settings -> Unit
        }
    }

    private fun updateSection(home: EmbyRoute.Home, id: String, change: (EmbyHomeSection) -> EmbyHomeSection) {
        val sections = home.data.sections
        val index = sections.indexOfFirst { it.id == id }
        if (index >= 0) home.data = home.data.copy(sections = sections.toMutableList().apply { this[index] = change(this[index]) })
    }

    private fun cancelSections(home: EmbyRoute.Home) {
        val jobs = home.sectionJobs.values.toList()
        home.sectionJobs.clear()
        jobs.forEach { it.cancel() }
    }

    private fun cancelRoute(screen: EmbyRoute) {
        when (screen) {
            is EmbyRoute.Home -> cancelSections(screen)
            is EmbyRoute.Browse -> {
                screen.pageRequest?.cancel()
                screen.libraryViewsRequest?.cancel()
                screen.libraryFacetsRequest?.cancel()
            }
            is EmbyRoute.Details -> {
                screen.episodeRequest?.cancel()
                screen.detailRequest?.cancel()
                screen.seasonsRequest?.cancel()
                screen.similarRequest?.cancel()
                screen.favoriteRequest?.cancel()
                screen.playedRequest?.cancel()
                screen.versionRequest?.cancel()
            }
            is EmbyRoute.Settings -> Unit
        }
    }

    private fun handleAuthentication(connected: EmbyClient, failure: IOException): Boolean {
        if (failure !is EmbyMediaAuthenticationException && (failure !is EmbyException || failure.status != 401)) return false
        if (client === connected) expireSession()
        return true
    }

    private suspend fun playbackProfile() = devicePlaybackProfile.await()

    fun cancelOpeningPlayback() {
        if (openingPlayback != null) cancelRequest()
    }

    private fun cancelRequest() {
        requestJob?.cancel()
        requestJob = null
        openingPlayback = null
        busy = false
    }

    private fun request(opening: EmbyItem? = null, work: suspend () -> Unit) {
        if (busy) return
        busy = true
        openingPlayback = opening
        error = null
        val job = viewModelScope.launch(start = CoroutineStart.LAZY) {
            try {
                work()
            } catch (failure: IOException) {
                currentCoroutineContext().ensureActive()
                if (client?.let { handleAuthentication(it, failure) } != true) {
                    error = failure.safeNetworkMessage()
                }
            } finally {
                if (requestJob === currentCoroutineContext()[Job]) {
                    requestJob = null
                    openingPlayback = null
                    busy = false
                }
            }
        }
        requestJob = job
        job.start()
    }

    private fun expireSession() {
        val expired = client ?: return
        if (expirationRequest?.isActive == true) return
        expirationRequest = viewModelScope.launch {
            val message = try {
                withContext(Dispatchers.IO) { sessions.clear() }
                "Emby 登录已失效，请重新登录。"
            } catch (failure: EmbySessionStorageException) {
                failure.message
            }
            if (client === expired) {
                resetSession()
                error = message
            }
        }
    }

    private fun resetSession() {
        homeRequest?.cancel()
        homeRequest = null
        cancelRequest()
        cancelRoute(route)
        backStack.forEach(::cancelRoute)
        client = null
        sessionPhase = SessionPhase.SignedOut
        backStack.clear()
        route = EmbyRoute.Home(nextKey++)
        clearSwap()
        clearPlaybackQueue()
        playback = null
        playbackNotice = null
        consentedSources.clear()
        reportOrder = null
        resumeRefresh?.cancel()
        resumeRefresh = null
        error = null
    }

    private companion object {
        const val PhoneSetupLifetimeMs = 180_000L
        const val PageSize = 36
        const val HomePageSize = 18
        const val VersionUnavailable = "所选媒体版本已不可用。"
    }
}

private fun IOException.safeNetworkMessage(): String = when (this) {
    is EmbyException -> message
    is EmbySessionStorageException -> message ?: "无法保存 Emby 登录状态。"
    is SSLHandshakeException -> "HTTPS 证书验证失败，请检查服务器域名和证书。"
    is SocketTimeoutException -> "连接 Emby 超时，请检查地址和网络。"
    else -> "无法连接 Emby，请检查地址和网络。"
}
