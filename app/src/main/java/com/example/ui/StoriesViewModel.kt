package com.example.ui

import android.app.Application
import android.content.Context
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.data.AlternateSortMode
import com.example.data.AlternateVideoCandidate
import com.example.data.AlternateVideoFinder
import com.example.data.ArtistProfile
import com.example.data.ContentSection
import com.example.data.DownloadLocationConfig
import com.example.data.DownloadLocationPreset
import com.example.data.DownloadLocationStore
import com.example.data.DownloadedMediaItem
import com.example.data.MediaGallerySaver
import com.example.data.MediaSortOrder
import com.example.data.MediaType
import com.example.data.MergeProgress
import com.example.data.MergeStage
import com.example.data.ParsedSnapchatInput
import com.example.data.RecentSnapchatAccount
import com.example.data.SavedAccountsStore
import com.example.data.SavedSnapchatAccount
import com.example.data.SeamlessVideoMerger
import com.example.data.SharedPostPayload
import com.example.data.SnapchatCookieBridge
import com.example.data.SnapchatLinkParser
import com.example.data.SnapchatStoryRepository
import com.example.data.StoriesPayload
import com.example.data.StoryCacheStore
import com.example.data.StoryItem
import com.example.data.StorySubSection
import com.example.update.AppUpdateCheckState
import com.example.update.AppUpdateManager
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.util.Locale

enum class MediaFilter {
    ALL,
    VIDEOS,
    PHOTOS,
}

sealed interface BatchOperationState {
    data object Idle : BatchOperationState

    data class Downloading(
        val current: Int,
        val total: Int,
    ) : BatchOperationState

    data class Merging(
        val progress: MergeProgress,
    ) : BatchOperationState
}

sealed interface SharedPostDialogState {
    data object Hidden : SharedPostDialogState
    data class Loading(val sourceUrl: String) : SharedPostDialogState
    data class Loaded(val payload: SharedPostPayload) : SharedPostDialogState
    data class Error(val sourceUrl: String, val message: String) : SharedPostDialogState
}

data class StoriesUiState(
    val activeUsername: String = ArtistProfile.RAHMA_USERNAME,
    val isTemporaryAccount: Boolean = false,
    val savedAccounts: List<SavedSnapchatAccount> = emptyList(),
    val recentAccounts: List<RecentSnapchatAccount> = emptyList(),
    val isAccountSwitcherOpen: Boolean = false,
    val sharedPostState: SharedPostDialogState = SharedPostDialogState.Hidden,
    val profile: ArtistProfile = ArtistProfile(),
    val stories: List<StoryItem> = emptyList(), // Active 24h stories (القصص النشطة)
    val pinnedStories: List<StoryItem> = emptyList(), // Pinned/Saved stories & highlights (القصص المثبتة)
    val posts: List<StoryItem> = emptyList(), // Spotlight & profile posts (المنشورات)
    val activeSection: ContentSection = ContentSection.ALL,
    val activeStorySubSection: StorySubSection = StorySubSection.ACTIVE,
    val filter: MediaFilter = MediaFilter.ALL,
    val sortOrder: MediaSortOrder = MediaSortOrder.NEWEST,
    val isLoading: Boolean = true,
    val isRefreshing: Boolean = false,
    val isCheckingActiveStories: Boolean = false,
    val errorMessage: String? = null,
    val isSelectionMode: Boolean = false,
    val selectedIds: List<String> = emptyList(),
    val savedIds: Set<String> = emptySet(),
    val viewerIndex: Int? = null,
    val operationState: BatchOperationState = BatchOperationState.Idle,
    val isDownloadsOpen: Boolean = false,
    val isSettingsOpen: Boolean = false,
    val isWebSessionOpen: Boolean = false,
    val webSessionInitialUrl: String? = null,
    val isWebSessionConnected: Boolean = false,
    val downloadedItems: List<DownloadedMediaItem> = emptyList(),
    val isLoadingDownloads: Boolean = false,
    val downloadsFilter: MediaFilter = MediaFilter.ALL,
    val downloadsViewerIndex: Int? = null,
    val downloadLocation: DownloadLocationConfig = DownloadLocationConfig(),
    val showOnboardingGuide: Boolean = false,
    val alternateVideoSheetState: AlternateVideoSheetState = AlternateVideoSheetState(),
) {
    val totalStoriesCount: Int
        get() = stories.size + pinnedStories.size

    val allAccountItems: List<StoryItem>
        get() {
            val combined = LinkedHashMap<String, StoryItem>()
            stories.forEach { combined.putIfAbsent(it.mediaUrl, it) }
            pinnedStories.forEach { combined.putIfAbsent(it.mediaUrl, it) }
            posts.forEach { combined.putIfAbsent(it.mediaUrl, it) }
            return combined.values.toList()
        }

    val totalAllCount: Int
        get() = allAccountItems.size

    val hasAnyContent: Boolean
        get() = stories.isNotEmpty() || pinnedStories.isNotEmpty() || posts.isNotEmpty()

    val activeSavedAccount: SavedSnapchatAccount?
        get() = savedAccounts.firstOrNull { it.username.equals(activeUsername, ignoreCase = true) }

    val isCurrentAccountPinned: Boolean
        get() = activeSavedAccount?.isPinned == true

    val activeAccountDisplayTitle: String
        get() {
            val custom = activeSavedAccount?.customName?.trim().orEmpty()
            if (custom.isNotBlank()) return custom
            if (profile.displayName.isNotBlank()) return profile.displayName
            return if (activeUsername.equals(ArtistProfile.RAHMA_USERNAME, ignoreCase = true)) {
                "رحمة رياض"
            } else {
                "@$activeUsername"
            }
        }

    val activeSectionItems: List<StoryItem>
        get() = when (activeSection) {
            ContentSection.ALL -> allAccountItems
            ContentSection.STORIES -> when (activeStorySubSection) {
                StorySubSection.ACTIVE -> stories
                StorySubSection.PINNED -> pinnedStories
            }
            ContentSection.POSTS -> posts
        }

    val filteredStories: List<StoryItem>
        get() {
            val base = when (filter) {
                MediaFilter.ALL -> activeSectionItems
                MediaFilter.VIDEOS -> activeSectionItems.filter { it.mediaType == MediaType.VIDEO }
                MediaFilter.PHOTOS -> activeSectionItems.filter { it.mediaType == MediaType.PHOTO }
            }
            return sortMediaItems(base, sortOrder)
        }

    private fun sortMediaItems(
        items: List<StoryItem>,
        order: MediaSortOrder,
    ): List<StoryItem> {
        if (items.size <= 1) return items
        return when (order) {
            MediaSortOrder.NEWEST -> {
                items.withIndex()
                    .sortedWith(
                        compareByDescending<IndexedValue<StoryItem>> { it.value.timestampSec > 0L }
                            .thenByDescending { it.value.timestampSec }
                            .thenBy {
                                if (it.value.section == ContentSection.STORIES &&
                                    it.value.storySubSection == StorySubSection.ACTIVE
                                ) {
                                    -it.index
                                } else {
                                    it.index
                                }
                            }
                    )
                    .map { it.value }
            }

            MediaSortOrder.OLDEST -> {
                items.withIndex()
                    .sortedWith(
                        compareByDescending<IndexedValue<StoryItem>> { it.value.timestampSec > 0L }
                            .thenBy { it.value.timestampSec }
                            .thenBy {
                                if (it.value.section == ContentSection.STORIES &&
                                    it.value.storySubSection == StorySubSection.ACTIVE
                                ) {
                                    it.index
                                } else {
                                    -it.index
                                }
                            }
                    )
                    .map { it.value }
            }

            MediaSortOrder.MOST_POPULAR -> {
                items.withIndex()
                    .sortedWith(
                        compareByDescending<IndexedValue<StoryItem>> { it.value.viewCount }
                            .thenByDescending { item ->
                                when {
                                    item.value.section == ContentSection.POSTS && !item.value.id.startsWith("raw_") -> 3
                                    item.value.storySubSection == StorySubSection.PINNED -> 2
                                    item.value.section == ContentSection.STORIES -> 1
                                    else -> 0
                                }
                            }
                            .thenByDescending { if (it.value.mediaType == MediaType.VIDEO) 1 else 0 }
                            .thenBy { it.value.index }
                            .thenByDescending { it.value.durationSec ?: 0 }
                            .thenByDescending { it.value.timestampSec }
                    )
                    .map { it.value }
            }
        }
    }

    val videoCount: Int
        get() = activeSectionItems.count { it.mediaType == MediaType.VIDEO }

    val photoCount: Int
        get() = activeSectionItems.count { it.mediaType == MediaType.PHOTO }

    val selectedItemsInOrder: List<StoryItem>
        get() {
            val byId = (stories + pinnedStories + posts).associateBy { it.id }
            return selectedIds.mapNotNull { byId[it] }
        }

    val selectedVideosInOrder: List<StoryItem>
        get() = selectedItemsInOrder.filter { it.mediaType == MediaType.VIDEO }

    val allVisibleSelected: Boolean
        get() {
            val visible = filteredStories
            return visible.isNotEmpty() && visible.all { it.id in selectedIds }
        }

    val filteredDownloads: List<DownloadedMediaItem>
        get() = when (downloadsFilter) {
            MediaFilter.ALL -> downloadedItems
            MediaFilter.VIDEOS -> downloadedItems.filter { it.mediaType == MediaType.VIDEO }
            MediaFilter.PHOTOS -> downloadedItems.filter { it.mediaType == MediaType.PHOTO }
        }
}

sealed interface UiEvent {
    data class ShowMessage(val message: String, val isError: Boolean = false) : UiEvent
}

class StoriesViewModel(application: Application) : AndroidViewModel(application) {

    private val repository = SnapchatStoryRepository(context = application.applicationContext)
    private val alternateVideoFinder = AlternateVideoFinder(repository)
    private val cacheStore = StoryCacheStore(application.applicationContext)
    private val savedAccountsStore = SavedAccountsStore(application.applicationContext)
    private val downloadLocationStore = DownloadLocationStore(application.applicationContext)
    private val gallerySaver = MediaGallerySaver(
        context = application.applicationContext,
        httpClient = repository.httpClient,
        locationStore = downloadLocationStore,
    )
    private val videoMerger = SeamlessVideoMerger(application.applicationContext, gallerySaver)
    private val onboardingPrefs = application.applicationContext
        .getSharedPreferences(ONBOARDING_PREFS_NAME, Context.MODE_PRIVATE)

    private val _uiState = MutableStateFlow(StoriesUiState())
    val uiState: StateFlow<StoriesUiState> = _uiState.asStateFlow()

    private val _events = MutableSharedFlow<UiEvent>(extraBufferCapacity = 8)
    val events: SharedFlow<UiEvent> = _events.asSharedFlow()

    val updateState: StateFlow<AppUpdateCheckState> = AppUpdateManager.updateState
    val autoCheckUpdatesEnabled: StateFlow<Boolean> = AppUpdateManager.autoCheckEnabled
    val lastUpdateCheckedAtMs: StateFlow<Long> = AppUpdateManager.lastCheckedAtMs

    private var activeFetchJob: Job? = null
    private var activeWebFallbackJob: Job? = null
    private var activeBatchJob: Job? = null
    private var activeShareJob: Job? = null
    private var activeAlternateSearchJob: Job? = null
    private var activeAlternateTarget: StoryItem? = null
    private var hasAutoSwitchedSection = false

    init {
        AppUpdateManager.initialize(application.applicationContext)
        viewModelScope.launch {
            AppUpdateManager.checkForUpdatesIfDue(application.applicationContext)
        }
        viewModelScope.launch {
            val saved = savedAccountsStore.loadAccounts()
            val recent = savedAccountsStore.loadRecentAccounts()
            val pinned = saved.firstOrNull { it.isPinned }
            val startUsername = pinned?.username ?: ArtistProfile.RAHMA_USERNAME
            val initialProfile = ArtistProfile.forUsername(
                username = startUsername,
                customLabel = pinned?.customName.orEmpty(),
            )

            val webConnected = SnapchatCookieBridge.restoreSessionIfConnected(application.applicationContext)
            val savedDownloadLocation = downloadLocationStore.load()
            val shouldShowGuide = !onboardingPrefs.getBoolean(KEY_HAS_SEEN_ONBOARDING, false)
            _uiState.update {
                it.copy(
                    activeUsername = startUsername,
                    isTemporaryAccount = false,
                    savedAccounts = saved,
                    recentAccounts = recent,
                    profile = initialProfile,
                    isWebSessionConnected = webConnected,
                    downloadLocation = savedDownloadLocation,
                    showOnboardingGuide = shouldShowGuide,
                )
            }

            val cached = cacheStore.load(startUsername)
            if (cached != null && (cached.stories.isNotEmpty() || cached.pinnedStories.isNotEmpty() || cached.posts.isNotEmpty())) {
                mergePayloadIntoState(
                    expectedUsername = startUsername,
                    incoming = cached,
                    clearLoading = true,
                    persistToCache = false,
                )
                applyInitialTabSelectionIfNeeded()
            }
            loadStories(isRefresh = cached != null)
        }
        refreshDownloads()
    }

    private fun applyInitialTabSelectionIfNeeded() {
        if (hasAutoSwitchedSection) return
        val current = _uiState.value
        if (current.hasAnyContent) {
            hasAutoSwitchedSection = true
        }
    }

    fun loadStories(
        isRefresh: Boolean = true,
        extraSourceUrl: String? = null,
    ) {
        val targetUsername = _uiState.value.activeUsername
        activeFetchJob?.cancel()
        activeWebFallbackJob?.cancel()
        activeFetchJob = viewModelScope.launch {
            _uiState.update { state ->
                state.copy(
                    isLoading = !isRefresh && !state.hasAnyContent,
                    isRefreshing = isRefresh,
                    isCheckingActiveStories = false,
                    errorMessage = null,
                )
            }

            val result = repository.fetchAccountContent(
                username = targetUsername,
                extraSourceUrl = extraSourceUrl,
            )
            if (_uiState.value.activeUsername != targetUsername) return@launch

            result.fold(
                onSuccess = { payload ->
                    mergePayloadIntoState(
                        expectedUsername = targetUsername,
                        incoming = payload,
                        clearLoading = true,
                        replaceFromLiveFetch = true,
                    )
                    applyInitialTabSelectionIfNeeded()
                    _uiState.update { state ->
                        if (state.activeUsername != targetUsername) return@update state
                        state.copy(
                            isLoading = false,
                            isRefreshing = false,
                        )
                    }
                },
                onFailure = { error ->
                    _uiState.update { state ->
                        if (state.activeUsername != targetUsername) return@update state
                        state.copy(
                            isLoading = false,
                            isRefreshing = false,
                            errorMessage = if (!state.hasAnyContent) {
                                error.localizedMessage
                            } else {
                                null
                            },
                        )
                    }
                }
            )
        }
    }

    /**
     * Explicit on-demand deep check for 24-hour Active Stories (`القصص النشطة`).
     * Never invoked automatically on cold start to avoid premature Chromium WebView startup.
     */
    fun deepCheckActiveStories() {
        val targetUsername = _uiState.value.activeUsername
        activeWebFallbackJob?.cancel()
        activeWebFallbackJob = viewModelScope.launch {
            _uiState.update { state ->
                if (!state.activeUsername.equals(targetUsername, ignoreCase = true)) return@update state
                state.copy(isCheckingActiveStories = true)
            }
            val webResult = repository.fetchActiveStoriesViaWebFallback(targetUsername)
            if (!_uiState.value.activeUsername.equals(targetUsername, ignoreCase = true)) return@launch

            var foundNewActive = false
            webResult.onSuccess { webPayload ->
                if (webPayload.stories.isNotEmpty() ||
                    webPayload.pinnedStories.isNotEmpty() ||
                    webPayload.posts.isNotEmpty()
                ) {
                    foundNewActive = webPayload.stories.isNotEmpty()
                    mergePayloadIntoState(
                        expectedUsername = targetUsername,
                        incoming = webPayload,
                        clearLoading = true,
                    )
                    applyInitialTabSelectionIfNeeded()
                }
            }
            _uiState.update { state ->
                if (!state.activeUsername.equals(targetUsername, ignoreCase = true)) return@update state
                state.copy(isCheckingActiveStories = false)
            }
            if (!foundNewActive && _uiState.value.stories.isEmpty()) {
                _events.emit(
                    UiEvent.ShowMessage("لم يتم العثور على قصص نشطة عامة خلال آخر 24 ساعة. يمكنك لصق رابط الستوري (/t/...) مباشرة.")
                )
            }
        }
    }

    // --- Account Switcher & Saved / Pinned Accounts ---

    fun openAccountSwitcher() {
        _uiState.update { it.copy(isAccountSwitcherOpen = true) }
    }

    fun closeAccountSwitcher() {
        _uiState.update { it.copy(isAccountSwitcherOpen = false) }
    }

    /**
     * Switches to any Snapchat username (or profile link) temporarily.
     * Unless pinned via [togglePinAccount], exiting and reopening the app returns to @rahmariad.
     */
    fun switchToUsername(
        rawInput: String,
        customName: String = "",
        saveAccount: Boolean = false,
        pinAccount: Boolean = false,
        fromShareIntent: Boolean = false,
        extraSourceUrl: String? = null,
        preExtractedPayload: StoriesPayload? = null,
    ) {
        val parsedInput = SnapchatLinkParser.parse(rawInput)
        if (parsedInput is ParsedSnapchatInput.ShortShareLink || parsedInput is ParsedSnapchatInput.PostUrl) {
            _uiState.update { it.copy(isAccountSwitcherOpen = false) }
            handleIncomingSharedInput(rawInput)
            return
        }

        val resolvedSourceUrl = extraSourceUrl ?: (parsedInput as? ParsedSnapchatInput.Profile)?.sourceUrl
        val normalized = (parsedInput as? ParsedSnapchatInput.Profile)?.username
            ?: SnapchatLinkParser.normalizeUsername(rawInput)
        if (normalized == null) {
            viewModelScope.launch {
                _events.emit(UiEvent.ShowMessage("يرجى إدخال يوزر سناب شات صحيح أو رابط حساب/ستوري", isError = true))
            }
            return
        }

        viewModelScope.launch {
            var updatedSaved = _uiState.value.savedAccounts
            if (saveAccount || pinAccount) {
                updatedSaved = savedAccountsStore.saveOrUpdate(
                    username = normalized,
                    customName = customName.takeIf { it.isNotBlank() },
                    pin = if (pinAccount) true else null,
                )
            }

            val savedMatch = updatedSaved.firstOrNull { it.username.equals(normalized, ignoreCase = true) }
            val isDefault = normalized.equals(ArtistProfile.RAHMA_USERNAME, ignoreCase = true)
            val isPinned = savedMatch?.isPinned == true
            val isTemp = !isDefault && !isPinned

            // Always persist every added/viewed username into "Recently Viewed" history (تم عرضها مؤخراً)
            val updatedRecent = if (!isDefault) {
                savedAccountsStore.recordRecentView(
                    username = normalized,
                    displayName = customName.ifBlank { savedMatch?.customName.orEmpty() },
                )
            } else {
                _uiState.value.recentAccounts
            }

            hasAutoSwitchedSection = false
            activeFetchJob?.cancel()
            activeWebFallbackJob?.cancel()

            _uiState.update { state ->
                state.copy(
                    activeUsername = normalized,
                    isTemporaryAccount = isTemp,
                    savedAccounts = updatedSaved,
                    recentAccounts = updatedRecent,
                    isAccountSwitcherOpen = false,
                    isDownloadsOpen = false,
                    profile = ArtistProfile.forUsername(
                        username = normalized,
                        customLabel = savedMatch?.customName.orEmpty(),
                    ),
                    stories = emptyList(),
                    pinnedStories = emptyList(),
                    posts = emptyList(),
                    activeSection = if (preExtractedPayload?.stories?.isNotEmpty() == true) {
                        ContentSection.STORIES
                    } else {
                        ContentSection.ALL
                    },
                    activeStorySubSection = StorySubSection.ACTIVE,
                    filter = MediaFilter.ALL,
                    isLoading = true,
                    isRefreshing = false,
                    isCheckingActiveStories = false,
                    errorMessage = null,
                    isSelectionMode = false,
                    selectedIds = emptyList(),
                    viewerIndex = null,
                )
            }

            // Load local cache for this username for instant UI while refreshing live
            val cached = cacheStore.load(normalized)
            if (cached != null && (cached.stories.isNotEmpty() || cached.pinnedStories.isNotEmpty() || cached.posts.isNotEmpty())) {
                mergePayloadIntoState(
                    expectedUsername = normalized,
                    incoming = cached,
                    clearLoading = true,
                    persistToCache = false,
                )
                applyInitialTabSelectionIfNeeded()
            }

            // Immediately absorb any stories already captured while resolving a `/t/...` share link
            if (preExtractedPayload != null &&
                (preExtractedPayload.stories.isNotEmpty() ||
                    preExtractedPayload.pinnedStories.isNotEmpty() ||
                    preExtractedPayload.posts.isNotEmpty())
            ) {
                mergePayloadIntoState(
                    expectedUsername = normalized,
                    incoming = preExtractedPayload,
                    clearLoading = true,
                )
                applyInitialTabSelectionIfNeeded()
            }

            loadStories(
                isRefresh = cached != null || preExtractedPayload != null,
                extraSourceUrl = resolvedSourceUrl,
            )

            val toastMsg = when {
                fromShareIntent -> "تم التبديل مؤقتاً إلى @$normalized — يمكنك تثبيته"
                pinAccount -> "تم تثبيت الحساب @$normalized كحساب أساسي"
                saveAccount -> "تم حفظ الحساب والتبديل إلى @$normalized"
                isDefault -> "تمت العودة إلى حساب رحمة رياض (@rahmariad)"
                isTemp -> "تبديل مؤقت إلى @$normalized (يعود لـ @rahmariad عند الخروج)"
                else -> "تم التبديل إلى @$normalized"
            }
            _events.emit(UiEvent.ShowMessage(toastMsg))
        }
    }

    fun returnToDefaultRahma(unpinCurrent: Boolean = true) {
        viewModelScope.launch {
            val updatedSaved = if (unpinCurrent) {
                savedAccountsStore.unpinAll()
            } else {
                _uiState.value.savedAccounts
            }
            _uiState.update { it.copy(savedAccounts = updatedSaved) }
            switchToUsername(
                rawInput = ArtistProfile.RAHMA_USERNAME,
                saveAccount = false,
                pinAccount = false,
            )
        }
    }

    fun saveAccount(username: String, customName: String, pin: Boolean = false) {
        val normalized = SnapchatLinkParser.normalizeUsername(username) ?: return
        viewModelScope.launch {
            val updated = savedAccountsStore.saveOrUpdate(
                username = normalized,
                customName = customName,
                pin = if (pin) true else null,
            )
            syncSavedAccountsState(updated)
            val msg = if (pin) {
                "تم حفظ وتثبيت @$normalized"
            } else {
                "تم حفظ الحساب @$normalized"
            }
            _events.emit(UiEvent.ShowMessage(msg))
        }
    }

    fun renameSavedAccount(username: String, newName: String) {
        val normalized = SnapchatLinkParser.normalizeUsername(username) ?: return
        viewModelScope.launch {
            val updated = savedAccountsStore.rename(normalized, newName)
            syncSavedAccountsState(updated)
            _events.emit(UiEvent.ShowMessage("تم تحديث اسم الحساب @$normalized"))
        }
    }

    fun togglePinAccount(username: String, defaultNameIfNew: String = "") {
        val normalized = SnapchatLinkParser.normalizeUsername(username) ?: return
        viewModelScope.launch {
            val updated = savedAccountsStore.togglePin(
                username = normalized,
                defaultNameIfNew = defaultNameIfNew,
            )
            val nowPinned = updated.firstOrNull {
                it.username.equals(normalized, ignoreCase = true)
            }?.isPinned == true
            syncSavedAccountsState(updated)
            val msg = if (nowPinned) {
                "تم تثبيت @$normalized — سيبقى محفوظاً بعد إغلاق التطبيق"
            } else {
                "تم إلغاء تثبيت @$normalized (سيعود إلى @rahmariad عند الخروج)"
            }
            _events.emit(UiEvent.ShowMessage(msg))
        }
    }

    fun deleteSavedAccount(username: String) {
        val normalized = username.trim().lowercase(Locale.US)
        viewModelScope.launch {
            val updated = savedAccountsStore.delete(normalized)
            syncSavedAccountsState(updated)
            _events.emit(UiEvent.ShowMessage("تم حذف @$normalized من المحفوظات"))
        }
    }

    fun removeRecentAccount(username: String) {
        val normalized = username.trim().lowercase(Locale.US)
        viewModelScope.launch {
            val updated = savedAccountsStore.removeRecentAccount(normalized)
            _uiState.update { it.copy(recentAccounts = updated) }
        }
    }

    fun clearRecentAccounts() {
        viewModelScope.launch {
            val updated = savedAccountsStore.clearRecentAccounts()
            _uiState.update { it.copy(recentAccounts = updated) }
            _events.emit(UiEvent.ShowMessage("تم مسح سجل الحسابات التي تم عرضها مؤخراً"))
        }
    }

    private fun syncSavedAccountsState(updated: List<SavedSnapchatAccount>) {
        _uiState.update { state ->
            val currentSaved = updated.firstOrNull {
                it.username.equals(state.activeUsername, ignoreCase = true)
            }
            val isDefault = state.activeUsername.equals(ArtistProfile.RAHMA_USERNAME, ignoreCase = true)
            state.copy(
                savedAccounts = updated,
                isTemporaryAccount = !isDefault && currentSaved?.isPinned != true,
            )
        }
    }

    // --- Incoming Android Share Intent Handling ---

    fun handleIncomingSharedInput(rawText: String) {
        activeShareJob?.cancel()
        activeShareJob = viewModelScope.launch {
            when (val parsed = SnapchatLinkParser.parse(rawText)) {
                is ParsedSnapchatInput.Profile -> {
                    _uiState.update { it.copy(sharedPostState = SharedPostDialogState.Hidden) }
                    switchToUsername(
                        rawInput = parsed.username,
                        fromShareIntent = true,
                        extraSourceUrl = parsed.sourceUrl,
                    )
                }

                is ParsedSnapchatInput.PostUrl -> {
                    loadSharedPostIntoPopup(parsed.url, parsed.hintUsername)
                }

                is ParsedSnapchatInput.ShortShareLink -> {
                    _uiState.update {
                        it.copy(sharedPostState = SharedPostDialogState.Loading(parsed.url))
                    }
                    val resolved = repository.resolveShortShareLink(parsed.url)
                    when (val resolvedParsed = SnapchatLinkParser.parseUrl(resolved.resolvedUrl)) {
                        is ParsedSnapchatInput.Profile -> {
                            _uiState.update { it.copy(sharedPostState = SharedPostDialogState.Hidden) }
                            switchToUsername(
                                rawInput = resolvedParsed.username,
                                fromShareIntent = true,
                                extraSourceUrl = resolvedParsed.sourceUrl ?: resolved.resolvedUrl,
                                preExtractedPayload = resolved.extractedPayload,
                            )
                        }

                        is ParsedSnapchatInput.PostUrl -> {
                            loadSharedPostIntoPopup(
                                url = resolvedParsed.url,
                                hintUsername = resolvedParsed.hintUsername ?: resolved.detectedUsername,
                                preResolvedPayload = resolved.extractedPayload,
                            )
                        }

                        else -> {
                            loadSharedPostIntoPopup(
                                url = resolved.resolvedUrl,
                                hintUsername = resolved.detectedUsername,
                                preResolvedPayload = resolved.extractedPayload,
                            )
                        }
                    }
                }

                ParsedSnapchatInput.Unknown -> {
                    _events.emit(
                        UiEvent.ShowMessage(
                            message = "لم يتم التعرف على رابط أو يوزر سناب شات من المشاركة",
                            isError = true,
                        )
                    )
                }
            }
        }
    }

    fun retrySharedPost() {
        val current = _uiState.value.sharedPostState
        val url = when (current) {
            is SharedPostDialogState.Error -> current.sourceUrl
            is SharedPostDialogState.Loaded -> current.payload.sourceUrl
            is SharedPostDialogState.Loading -> current.sourceUrl
            SharedPostDialogState.Hidden -> return
        }
        activeShareJob?.cancel()
        activeShareJob = viewModelScope.launch {
            loadSharedPostIntoPopup(url, hintUsername = null)
        }
    }

    private suspend fun loadSharedPostIntoPopup(
        url: String,
        hintUsername: String?,
        preResolvedPayload: StoriesPayload? = null,
    ) {
        _uiState.update {
            it.copy(sharedPostState = SharedPostDialogState.Loading(url))
        }
        val result = repository.fetchSharedPostMedia(
            rawUrl = url,
            hintUsername = hintUsername,
            preResolvedPayload = preResolvedPayload,
        )
        result.fold(
            onSuccess = { payload ->
                // If this shared link extracted active stories belonging to the currently open account,
                // merge them directly into the account's Active Stories ("القصص النشطة") tab too!
                if (payload.isStory && payload.items.isNotEmpty()) {
                    val activeUser = _uiState.value.activeUsername
                    val author = payload.authorUsername
                    if (author == null || author.equals(activeUser, ignoreCase = true)) {
                        mergePayloadIntoState(
                            expectedUsername = activeUser,
                            incoming = StoriesPayload(
                                profile = _uiState.value.profile,
                                stories = payload.items.map {
                                    it.copy(
                                        section = ContentSection.STORIES,
                                        storySubSection = StorySubSection.ACTIVE,
                                    )
                                },
                            ),
                            clearLoading = true,
                        )
                    }
                }
                _uiState.update {
                    it.copy(sharedPostState = SharedPostDialogState.Loaded(payload))
                }
            },
            onFailure = { error ->
                _uiState.update {
                    it.copy(
                        sharedPostState = SharedPostDialogState.Error(
                            sourceUrl = url,
                            message = error.localizedMessage ?: "تعذّر استخراج الستوري أو الفيديو من الرابط المشارَك",
                        )
                    )
                }
            }
        )
    }

    fun downloadSharedItems(items: List<StoryItem>) {
        if (items.isEmpty() || _uiState.value.operationState !is BatchOperationState.Idle) return
        val locationName = _uiState.value.downloadLocation.displayTitle()
        activeBatchJob = viewModelScope.launch {
            var successCount = 0
            val newlySaved = mutableSetOf<String>()
            try {
                items.forEachIndexed { idx, story ->
                    _uiState.update {
                        it.copy(
                            operationState = BatchOperationState.Downloading(
                                current = idx + 1,
                                total = items.size,
                            )
                        )
                    }
                    runCatching {
                        gallerySaver.saveStoryToGallery(
                            story = story,
                            hideVideoWatermark = false,
                        )
                    }.onSuccess {
                        successCount++
                        newlySaved.add(story.id)
                    }
                }
                _uiState.update {
                    it.copy(
                        savedIds = it.savedIds + newlySaved,
                        operationState = BatchOperationState.Idle,
                    )
                }
                if (successCount > 0) {
                    refreshDownloads()
                }
                val msg = when {
                    successCount == items.size && items.size == 1 ->
                        "تم الحفظ في $locationName بجودة عالية"
                    successCount == items.size ->
                        "تم حفظ $successCount ستوري في $locationName بجودة عالية"
                    successCount > 0 ->
                        "تم حفظ $successCount من أصل ${items.size} ملف"
                    else ->
                        "فشل تنزيل الستوريات المحددة، يرجى المحاولة مرة أخرى"
                }
                _events.emit(UiEvent.ShowMessage(msg, isError = successCount == 0))
            } catch (ce: CancellationException) {
                _uiState.update { it.copy(operationState = BatchOperationState.Idle) }
                throw ce
            }
        }
    }

    fun dismissSharedPostDialog() {
        activeShareJob?.cancel()
        _uiState.update { it.copy(sharedPostState = SharedPostDialogState.Hidden) }
    }

    fun openSharedPostAuthorTemporarily(username: String) {
        dismissSharedPostDialog()
        switchToUsername(username, fromShareIntent = true)
    }

    private fun mergePayloadIntoState(
        expectedUsername: String,
        incoming: StoriesPayload,
        clearLoading: Boolean,
        persistToCache: Boolean = true,
        replaceFromLiveFetch: Boolean = false,
    ) {
        var snapshotToCache: StoriesPayload? = null
        _uiState.update { state ->
            if (!state.activeUsername.equals(expectedUsername, ignoreCase = true)) {
                return@update state
            }

            val nowSec = System.currentTimeMillis() / 1000L
            val manualPinnedMap = LinkedHashMap<String, StoryItem>()
            state.pinnedStories.filter { it.isManuallyPinned }.forEach { item ->
                manualPinnedMap[item.mediaUrl] = item.copy(
                    section = ContentSection.STORIES,
                    storySubSection = StorySubSection.PINNED,
                    expiresAtSec = 0L,
                    isManuallyPinned = true,
                )
            }
            incoming.pinnedStories.filter { it.isManuallyPinned }.forEach { item ->
                manualPinnedMap.putIfAbsent(
                    item.mediaUrl,
                    item.copy(
                        section = ContentSection.STORIES,
                        storySubSection = StorySubSection.PINNED,
                        expiresAtSec = 0L,
                        isManuallyPinned = true,
                    ),
                )
            }
            val manualPinnedUrls = manualPinnedMap.keys

            val activeMap = LinkedHashMap<String, StoryItem>()
            // Always preserve unexpired active stories (including imported ones) across live refreshes
            // until their 24-hour lifetime expires, unless permanently moved to highlights.
            state.stories
                .filterNot { it.isActiveStoryExpired(nowSec) || it.mediaUrl in manualPinnedUrls }
                .forEach { existing ->
                    activeMap[existing.mediaUrl] = existing.copy(
                        expiresAtSec = existing.resolvedActiveStoryExpirySec(nowSec),
                    )
                }
            incoming.stories
                .filterNot { it.isActiveStoryExpired(nowSec) || it.mediaUrl in manualPinnedUrls }
                .forEach { item ->
                    val stamped = item.copy(
                        section = ContentSection.STORIES,
                        storySubSection = StorySubSection.ACTIVE,
                        expiresAtSec = item.resolvedActiveStoryExpirySec(nowSec),
                    )
                    val existing = activeMap[stamped.mediaUrl]
                    activeMap[stamped.mediaUrl] = if (existing == null) stamped else pickRicherItem(existing, stamped)
                }
            val mergedActiveStories = activeMap.values.toList().mapIndexed { idx, item ->
                item.copy(
                    index = idx,
                    section = ContentSection.STORIES,
                    storySubSection = StorySubSection.ACTIVE,
                    expiresAtSec = item.resolvedActiveStoryExpirySec(nowSec),
                )
            }
            val activeUrls = mergedActiveStories.map { it.mediaUrl }.toSet()

            val pinnedMap = LinkedHashMap<String, StoryItem>()
            manualPinnedMap.values.forEach { pinnedMap[it.mediaUrl] = it }
            if (!replaceFromLiveFetch) {
                state.pinnedStories.forEach {
                    if (it.mediaUrl !in activeUrls && it.mediaUrl !in manualPinnedUrls) {
                        pinnedMap[it.mediaUrl] = it
                    }
                }
            }
            incoming.pinnedStories.forEach { item ->
                if (item.mediaUrl !in activeUrls && item.mediaUrl !in manualPinnedUrls) {
                    val existing = pinnedMap[item.mediaUrl]
                    pinnedMap[item.mediaUrl] = if (existing == null) item else pickRicherItem(existing, item)
                }
            }
            val mergedPinnedStories = pinnedMap.values.toList().mapIndexed { idx, item ->
                item.copy(
                    index = idx,
                    section = ContentSection.STORIES,
                    storySubSection = StorySubSection.PINNED,
                    expiresAtSec = if (item.isManuallyPinned) 0L else item.expiresAtSec,
                )
            }
            val allStoryUrls = activeUrls + mergedPinnedStories.map { it.mediaUrl }

            val postMap = LinkedHashMap<String, StoryItem>()
            if (!replaceFromLiveFetch) {
                state.posts.forEach { if (it.mediaUrl !in allStoryUrls) postMap[it.mediaUrl] = it }
            }
            incoming.posts.forEach { item ->
                if (item.mediaUrl !in allStoryUrls) {
                    val existing = postMap[item.mediaUrl]
                    postMap[item.mediaUrl] = if (existing == null) item else pickRicherItem(existing, item)
                }
            }
            val mergedPosts = postMap.values.toList().mapIndexed { idx, item ->
                item.copy(index = idx, section = ContentSection.POSTS, storySubSection = StorySubSection.ACTIVE)
            }

            val defaultDisplay = if (expectedUsername.equals(ArtistProfile.RAHMA_USERNAME, ignoreCase = true)) {
                "رحمة رياض"
            } else {
                "@$expectedUsername"
            }
            val mergedDisplayName = incoming.profile.displayName
                .takeIf { it.isNotBlank() && it != "@$expectedUsername" && (expectedUsername != ArtistProfile.RAHMA_USERNAME || it != "رحمة رياض") }
                ?: state.profile.displayName.takeIf { it.isNotBlank() && it != "@$expectedUsername" }
                ?: incoming.profile.displayName.ifBlank { defaultDisplay }

            val mergedProfile = ArtistProfile(
                username = expectedUsername,
                displayName = mergedDisplayName,
                bio = incoming.profile.bio.ifBlank { state.profile.bio },
                avatarUrl = incoming.profile.avatarUrl ?: state.profile.avatarUrl,
                heroUrl = incoming.profile.heroUrl ?: state.profile.heroUrl,
                subscriberCount = incoming.profile.subscriberCount ?: state.profile.subscriberCount,
                profileUrl = ArtistProfile.profileUrlFor(expectedUsername),
            )

            val hasContent = mergedActiveStories.isNotEmpty() ||
                mergedPinnedStories.isNotEmpty() ||
                mergedPosts.isNotEmpty()
            if (persistToCache && hasContent) {
                snapshotToCache = StoriesPayload(
                    profile = mergedProfile,
                    stories = mergedActiveStories,
                    pinnedStories = mergedPinnedStories,
                    posts = mergedPosts,
                )
            }

            state.copy(
                profile = mergedProfile,
                stories = mergedActiveStories,
                pinnedStories = mergedPinnedStories,
                posts = mergedPosts,
                isLoading = if (clearLoading && hasContent) false else state.isLoading,
                errorMessage = if (hasContent) null else state.errorMessage,
            )
        }

        snapshotToCache?.let { payload ->
            viewModelScope.launch {
                cacheStore.save(expectedUsername, payload)
                if (!expectedUsername.equals(ArtistProfile.RAHMA_USERNAME, ignoreCase = true) &&
                    payload.profile.displayName.isNotBlank() &&
                    !payload.profile.displayName.equals("@$expectedUsername", ignoreCase = true)
                ) {
                    val updatedRecent = savedAccountsStore.updateRecentDisplayName(
                        username = expectedUsername,
                        displayName = payload.profile.displayName,
                    )
                    _uiState.update { it.copy(recentAccounts = updatedRecent) }
                }
            }
        }
    }

    private fun pickRicherItem(existing: StoryItem, incoming: StoryItem): StoryItem {
        fun isCleanStructured(id: String): Boolean =
            !id.startsWith("cdn_") &&
                !id.startsWith("dom_") &&
                !id.startsWith("ld_") &&
                !id.startsWith("vm_")

        val existingIsStructured = isCleanStructured(existing.id)
        val incomingIsStructured = isCleanStructured(incoming.id)

        val preferredType = when {
            incomingIsStructured && !existingIsStructured -> incoming.mediaType
            existingIsStructured && !incomingIsStructured -> existing.mediaType
            else -> incoming.mediaType
        }
        val preferredThumb = when {
            incoming.thumbnailUrl != incoming.mediaUrl -> incoming.thumbnailUrl
            existing.thumbnailUrl != existing.mediaUrl -> existing.thumbnailUrl
            else -> existing.thumbnailUrl
        }
        val preferredTimestamp = when {
            incomingIsStructured && !existingIsStructured && incoming.timestampSec > 0L -> incoming.timestampSec
            existingIsStructured && !incomingIsStructured && existing.timestampSec > 0L -> existing.timestampSec
            existing.timestampSec > 0L && incoming.timestampSec > 0L -> maxOf(existing.timestampSec, incoming.timestampSec)
            existing.timestampSec > 0L -> existing.timestampSec
            else -> incoming.timestampSec
        }
        val preferredExpiry = when {
            existing.expiresAtSec > 0L && incoming.expiresAtSec > 0L -> maxOf(existing.expiresAtSec, incoming.expiresAtSec)
            incoming.expiresAtSec > 0L -> incoming.expiresAtSec
            else -> existing.expiresAtSec
        }
        return existing.copy(
            id = if (incomingIsStructured && !existingIsStructured) incoming.id else existing.id,
            mediaType = preferredType,
            thumbnailUrl = preferredThumb,
            timestampSec = preferredTimestamp,
            durationSec = existing.durationSec ?: incoming.durationSec,
            title = existing.title?.takeIf { it.isNotBlank() && it != "منشور" && it != "فيديو" && it != "صورة" }
                ?: incoming.title
                ?: existing.title,
            viewCount = maxOf(existing.viewCount, incoming.viewCount),
            expiresAtSec = preferredExpiry,
        )
    }

    fun selectSection(section: ContentSection) {
        hasAutoSwitchedSection = true
        val nowSec = System.currentTimeMillis() / 1000L
        _uiState.update { state ->
            val prunedStories = state.stories.filterNot { it.isActiveStoryExpired(nowSec) }
            if (state.activeSection == section && prunedStories.size == state.stories.size) return@update state
            state.copy(
                stories = prunedStories,
                activeSection = section,
                filter = MediaFilter.ALL,
                isSelectionMode = false,
                selectedIds = emptyList(),
                viewerIndex = null,
            )
        }
    }

    fun selectStorySubSection(subSection: StorySubSection) {
        hasAutoSwitchedSection = true
        val nowSec = System.currentTimeMillis() / 1000L
        _uiState.update { state ->
            val prunedStories = state.stories.filterNot { it.isActiveStoryExpired(nowSec) }
            if (state.activeSection == ContentSection.STORIES &&
                state.activeStorySubSection == subSection &&
                prunedStories.size == state.stories.size
            ) {
                return@update state
            }
            state.copy(
                stories = prunedStories,
                activeSection = ContentSection.STORIES,
                activeStorySubSection = subSection,
                filter = MediaFilter.ALL,
                isSelectionMode = false,
                selectedIds = emptyList(),
                viewerIndex = null,
            )
        }
    }

    fun setFilter(filter: MediaFilter) {
        _uiState.update { it.copy(filter = filter, viewerIndex = null) }
    }

    fun setSortOrder(order: MediaSortOrder) {
        _uiState.update { state ->
            if (state.sortOrder == order) return@update state
            state.copy(sortOrder = order, viewerIndex = null)
        }
    }

    fun toggleSelectionMode() {
        _uiState.update { state ->
            if (state.isSelectionMode) {
                state.copy(isSelectionMode = false, selectedIds = emptyList())
            } else {
                state.copy(isSelectionMode = true)
            }
        }
    }

    fun clearSelection() {
        _uiState.update { it.copy(isSelectionMode = false, selectedIds = emptyList()) }
    }

    fun toggleSelectAll() {
        _uiState.update { state ->
            val visible = state.filteredStories
            if (visible.isEmpty()) return@update state
            val allSelected = visible.all { it.id in state.selectedIds }
            if (allSelected) {
                state.copy(
                    selectedIds = emptyList(),
                    isSelectionMode = false,
                )
            } else {
                state.copy(
                    selectedIds = visible.map { it.id },
                    isSelectionMode = true,
                )
            }
        }
    }

    fun toggleItemSelection(storyId: String) {
        _uiState.update { state ->
            val updated = state.selectedIds.toMutableList()
            if (storyId in updated) {
                updated.remove(storyId)
            } else {
                updated.add(storyId)
            }
            state.copy(
                selectedIds = updated,
                isSelectionMode = updated.isNotEmpty() || state.isSelectionMode,
            )
        }
    }

    fun onGridItemClick(story: StoryItem) {
        val current = _uiState.value
        if (current.isSelectionMode) {
            toggleItemSelection(story.id)
        } else {
            val indexInVisible = current.filteredStories.indexOfFirst { it.id == story.id }
            if (indexInVisible >= 0) {
                _uiState.update { it.copy(viewerIndex = indexInVisible) }
            }
        }
    }

    fun onGridItemLongClick(story: StoryItem) {
        _uiState.update { state ->
            val updated = state.selectedIds.toMutableList()
            if (story.id !in updated) {
                updated.add(story.id)
            }
            state.copy(
                isSelectionMode = true,
                selectedIds = updated,
            )
        }
    }

    /**
     * Moves selected Active Stories permanently into Highlights ("أبرز القصص").
     * Moved items are stored separately with no expiry so they never vanish after 24h or refreshes.
     */
    fun moveSelectedToHighlights() {
        val snapshot = _uiState.value
        val activeToMove = snapshot.selectedItemsInOrder.filter {
            it.section == ContentSection.STORIES && it.storySubSection == StorySubSection.ACTIVE
        }
        if (activeToMove.isEmpty()) return

        val targetUsername = snapshot.activeUsername
        val movedUrls = activeToMove.map { it.mediaUrl }.toSet()
        val promoted = activeToMove.map { item ->
            item.copy(
                section = ContentSection.STORIES,
                storySubSection = StorySubSection.PINNED,
                expiresAtSec = 0L,
                isManuallyPinned = true,
            )
        }

        var updatedPayloadToCache: StoriesPayload? = null
        _uiState.update { state ->
            val remainingActive = state.stories
                .filterNot { it.mediaUrl in movedUrls }
                .mapIndexed { idx, item -> item.copy(index = idx) }

            val mergedPinnedMap = LinkedHashMap<String, StoryItem>()
            promoted.forEach { mergedPinnedMap[it.mediaUrl] = it }
            state.pinnedStories.forEach { existing ->
                mergedPinnedMap.putIfAbsent(existing.mediaUrl, existing)
            }
            val updatedPinned = mergedPinnedMap.values.toList().mapIndexed { idx, item ->
                item.copy(
                    index = idx,
                    section = ContentSection.STORIES,
                    storySubSection = StorySubSection.PINNED,
                    expiresAtSec = if (item.isManuallyPinned) 0L else item.expiresAtSec,
                )
            }

            updatedPayloadToCache = StoriesPayload(
                profile = state.profile,
                stories = remainingActive,
                pinnedStories = updatedPinned,
                posts = state.posts,
            )

            state.copy(
                stories = remainingActive,
                pinnedStories = updatedPinned,
                isSelectionMode = false,
                selectedIds = emptyList(),
            )
        }

        viewModelScope.launch {
            cacheStore.addPermanentHighlights(targetUsername, promoted)
            updatedPayloadToCache?.let { cacheStore.save(targetUsername, it) }
            val count = promoted.size
            val message = if (count == 1) {
                "تم نقل قصة واحدة إلى أبرز القصص بشكل دائم"
            } else {
                "تم نقل $count عناصر إلى أبرز القصص بشكل دائم"
            }
            _events.emit(UiEvent.ShowMessage(message))
        }
    }

    fun closeViewer() {
        activeAlternateSearchJob?.cancel()
        activeAlternateTarget = null
        _uiState.update {
            it.copy(
                viewerIndex = null,
                alternateVideoSheetState = AlternateVideoSheetState(),
            )
        }
    }

    fun openAlternateVideoSearch(target: StoryItem) {
        activeAlternateTarget = target
        val currentSheet = _uiState.value.alternateVideoSheetState
        val deepMode = if (currentSheet.targetItemId == target.id) currentSheet.deepSearchEnabled else false
        val cached = alternateVideoFinder.getCachedResult(target, deepSearch = deepMode)
        _uiState.update {
            it.copy(
                alternateVideoSheetState = currentSheet.copy(
                    isOpen = true,
                    isLoading = cached == null,
                    targetItemId = target.id,
                    result = cached?.copy(usedCache = true),
                    deepSearchEnabled = deepMode,
                )
            )
        }
        if (cached == null) {
            runAlternateVideoSearch(target = target, deepSearch = deepMode, forceRefresh = false)
        }
    }

    fun dismissAlternateVideoSheet() {
        _uiState.update {
            it.copy(
                alternateVideoSheetState = it.alternateVideoSheetState.copy(isOpen = false)
            )
        }
    }

    fun setAlternateSortMode(sortMode: AlternateSortMode) {
        _uiState.update {
            it.copy(
                alternateVideoSheetState = it.alternateVideoSheetState.copy(sortMode = sortMode)
            )
        }
    }

    fun toggleAlternateDeepSearch() {
        val target = activeAlternateTarget ?: return
        val nextDeep = !_uiState.value.alternateVideoSheetState.deepSearchEnabled
        val cached = alternateVideoFinder.getCachedResult(target, deepSearch = nextDeep)
        _uiState.update {
            it.copy(
                alternateVideoSheetState = it.alternateVideoSheetState.copy(
                    deepSearchEnabled = nextDeep,
                    isLoading = cached == null,
                    result = cached?.copy(usedCache = true) ?: it.alternateVideoSheetState.result,
                )
            )
        }
        if (cached == null) {
            runAlternateVideoSearch(target = target, deepSearch = nextDeep, forceRefresh = false)
        }
    }

    fun refreshAlternateVideoSearch() {
        val target = activeAlternateTarget ?: return
        val deepMode = _uiState.value.alternateVideoSheetState.deepSearchEnabled
        runAlternateVideoSearch(target = target, deepSearch = deepMode, forceRefresh = true)
    }

    private fun runAlternateVideoSearch(
        target: StoryItem,
        deepSearch: Boolean,
        forceRefresh: Boolean,
    ) {
        activeAlternateSearchJob?.cancel()
        val snapshot = _uiState.value
        val targetUsername = snapshot.activeUsername
        val loadedItems = snapshot.allAccountItems
        _uiState.update {
            it.copy(
                alternateVideoSheetState = it.alternateVideoSheetState.copy(
                    isLoading = true,
                    targetItemId = target.id,
                    deepSearchEnabled = deepSearch,
                )
            )
        }
        activeAlternateSearchJob = viewModelScope.launch {
            try {
                val result = alternateVideoFinder.findAlternates(
                    target = target,
                    username = targetUsername,
                    loadedItems = loadedItems,
                    deepSearch = deepSearch,
                    forceRefresh = forceRefresh,
                )
                if (activeAlternateTarget?.id == target.id) {
                    _uiState.update {
                        it.copy(
                            alternateVideoSheetState = it.alternateVideoSheetState.copy(
                                isLoading = false,
                                result = result,
                            )
                        )
                    }
                }
            } catch (ce: CancellationException) {
                throw ce
            } catch (e: Exception) {
                if (activeAlternateTarget?.id == target.id) {
                    _uiState.update {
                        it.copy(
                            alternateVideoSheetState = it.alternateVideoSheetState.copy(isLoading = false)
                        )
                    }
                    _events.emit(
                        UiEvent.ShowMessage(
                            message = e.localizedMessage ?: "تعذّر البحث عن نسخ بديلة للفيديو",
                            isError = true,
                        )
                    )
                }
            }
        }
    }

    fun previewAlternateCandidate(candidate: AlternateVideoCandidate) {
        _uiState.update {
            it.copy(
                alternateVideoSheetState = it.alternateVideoSheetState.copy(
                    isOpen = false,
                    previewUrl = candidate.url,
                )
            )
        }
    }

    fun clearAlternatePreview() {
        _uiState.update {
            it.copy(
                alternateVideoSheetState = it.alternateVideoSheetState.copy(previewUrl = null)
            )
        }
    }

    fun adoptAlternateCandidate(target: StoryItem, newUrl: String, newThumbnailUrl: String? = null) {
        val cleanNewUrl = newUrl.trim()
        if (cleanNewUrl.isBlank() || cleanNewUrl == target.mediaUrl) {
            clearAlternatePreview()
            return
        }
        val oldUrl = target.mediaUrl
        val targetUsername = _uiState.value.activeUsername
        var updatedItemForPermanent: StoryItem? = null
        var updatedPayloadToCache: StoriesPayload? = null

        fun replaceInList(list: List<StoryItem>): List<StoryItem> = list.map { item ->
            if (item.id == target.id || item.mediaUrl == oldUrl) {
                val replaced = item.copy(
                    mediaUrl = cleanNewUrl,
                    thumbnailUrl = newThumbnailUrl?.takeIf { it.isNotBlank() } ?: item.thumbnailUrl,
                )
                if (item.isManuallyPinned) {
                    updatedItemForPermanent = replaced
                }
                replaced
            } else {
                item
            }
        }

        _uiState.update { state ->
            val newStories = replaceInList(state.stories)
            val newPinned = replaceInList(state.pinnedStories)
            val newPosts = replaceInList(state.posts)
            updatedPayloadToCache = StoriesPayload(
                profile = state.profile,
                stories = newStories,
                pinnedStories = newPinned,
                posts = newPosts,
            )
            state.copy(
                stories = newStories,
                pinnedStories = newPinned,
                posts = newPosts,
                alternateVideoSheetState = AlternateVideoSheetState(),
            )
        }

        alternateVideoFinder.clearCacheFor(target)
        activeAlternateTarget = target.copy(
            mediaUrl = cleanNewUrl,
            thumbnailUrl = newThumbnailUrl?.takeIf { it.isNotBlank() } ?: target.thumbnailUrl,
        )

        viewModelScope.launch {
            updatedItemForPermanent?.let { replaced ->
                cacheStore.replacePermanentHighlightUrl(targetUsername, oldUrl, replaced)
            }
            updatedPayloadToCache?.let { cacheStore.save(targetUsername, it) }
            _events.emit(UiEvent.ShowMessage("تم اعتماد النسخة الجديدة للتشغيل والتنزيل بنجاح"))
        }
    }

    fun openWebSessionForAlternateSearch() {
        val username = _uiState.value.activeUsername
        _uiState.update {
            it.copy(
                viewerIndex = null,
                alternateVideoSheetState = AlternateVideoSheetState(),
                isWebSessionOpen = true,
                webSessionInitialUrl = "https://www.snapchat.com/@$username",
                isSettingsOpen = false,
                isDownloadsOpen = false,
            )
        }
    }

    fun dismissOnboardingGuide() {
        onboardingPrefs.edit().putBoolean(KEY_HAS_SEEN_ONBOARDING, true).apply()
        _uiState.update { it.copy(showOnboardingGuide = false) }
    }

    fun openUsageGuide() {
        _uiState.update { it.copy(showOnboardingGuide = true) }
    }

    fun selectDownloadLocationPreset(preset: DownloadLocationPreset) {
        val updated = downloadLocationStore.setPreset(preset)
        _uiState.update { it.copy(downloadLocation = updated) }
        refreshDownloads()
        viewModelScope.launch {
            _events.emit(UiEvent.ShowMessage("تم تغيير مكان حفظ التنزيلات إلى: ${updated.displayTitle()}"))
        }
    }

    fun selectCustomDownloadFolder(treeUri: Uri) {
        val updated = downloadLocationStore.setCustomFolder(treeUri)
        _uiState.update { it.copy(downloadLocation = updated) }
        refreshDownloads()
        viewModelScope.launch {
            _events.emit(UiEvent.ShowMessage("تم اختيار مجلد التنزيلات: ${updated.displayTitle()}"))
        }
    }

    fun downloadSingle(story: StoryItem) {
        if (_uiState.value.operationState !is BatchOperationState.Idle) return
        val locationName = _uiState.value.downloadLocation.displayTitle()
        activeBatchJob = viewModelScope.launch {
            _uiState.update {
                it.copy(operationState = BatchOperationState.Downloading(current = 1, total = 1))
            }
            try {
                gallerySaver.saveStoryToGallery(
                    story = story,
                    hideVideoWatermark = false,
                )
                _uiState.update {
                    it.copy(
                        savedIds = it.savedIds + story.id,
                        operationState = BatchOperationState.Idle,
                    )
                }
                refreshDownloads()
                _events.emit(UiEvent.ShowMessage("تم الحفظ في $locationName بجودة عالية"))
            } catch (ce: CancellationException) {
                _uiState.update { it.copy(operationState = BatchOperationState.Idle) }
                throw ce
            } catch (e: Exception) {
                _uiState.update { it.copy(operationState = BatchOperationState.Idle) }
                _events.emit(
                    UiEvent.ShowMessage(
                        message = e.localizedMessage ?: "فشل التنزيل، يرجى المحاولة مرة أخرى",
                        isError = true,
                    )
                )
            }
        }
    }

    fun downloadSelected() {
        val state = _uiState.value
        if (state.operationState !is BatchOperationState.Idle) return
        val items = state.selectedItemsInOrder
        if (items.isEmpty()) return

        val locationName = state.downloadLocation.displayTitle()
        activeBatchJob = viewModelScope.launch {
            var successCount = 0
            val newlySaved = mutableSetOf<String>()
            try {
                items.forEachIndexed { idx, story ->
                    _uiState.update {
                        it.copy(
                            operationState = BatchOperationState.Downloading(
                                current = idx + 1,
                                total = items.size,
                            )
                        )
                    }
                    runCatching {
                        gallerySaver.saveStoryToGallery(
                            story = story,
                            hideVideoWatermark = false,
                        )
                    }
                        .onSuccess {
                            successCount++
                            newlySaved.add(story.id)
                        }
                }
                _uiState.update {
                    it.copy(
                        savedIds = it.savedIds + newlySaved,
                        selectedIds = emptyList(),
                        isSelectionMode = false,
                        operationState = BatchOperationState.Idle,
                    )
                }
                if (successCount > 0) {
                    refreshDownloads()
                }
                val msg = when {
                    successCount == items.size && items.size == 1 ->
                        "تم الحفظ في $locationName بجودة عالية"
                    successCount == items.size ->
                        "تم حفظ $successCount ملف في $locationName بجودة عالية"
                    successCount > 0 ->
                        "تم حفظ $successCount من أصل ${items.size} ملف"
                    else ->
                        "فشل تنزيل الملفات المحددة، يرجى المحاولة مرة أخرى"
                }
                _events.emit(UiEvent.ShowMessage(msg, isError = successCount == 0))
            } catch (ce: CancellationException) {
                _uiState.update { it.copy(operationState = BatchOperationState.Idle) }
                throw ce
            }
        }
    }

    fun mergeAndDownloadSelected() {
        val state = _uiState.value
        if (state.operationState !is BatchOperationState.Idle) return

        val orderedVideos = state.selectedVideosInOrder
        if (orderedVideos.size < 2) {
            viewModelScope.launch {
                _events.emit(
                    UiEvent.ShowMessage(
                        message = "اختر فيديوهين على الأقل للدمج والتنزيل",
                        isError = true,
                    )
                )
            }
            return
        }

        val locationName = state.downloadLocation.displayTitle()
        activeBatchJob = viewModelScope.launch {
            _uiState.update {
                it.copy(
                    operationState = BatchOperationState.Merging(
                        MergeProgress(
                            stage = MergeStage.DOWNLOADING_CLIPS,
                            currentClip = 1,
                            totalClips = orderedVideos.size,
                            percent = 0,
                        )
                    )
                )
            }
            try {
                videoMerger.mergeAndSaveVideos(
                    orderedVideos = orderedVideos,
                    hideVideoWatermark = false,
                    onProgress = { progress ->
                        _uiState.update {
                            it.copy(operationState = BatchOperationState.Merging(progress))
                        }
                    },
                )
                _uiState.update {
                    it.copy(
                        savedIds = it.savedIds + orderedVideos.map { v -> v.id },
                        selectedIds = emptyList(),
                        isSelectionMode = false,
                        operationState = BatchOperationState.Idle,
                    )
                }
                refreshDownloads()
                _events.emit(
                    UiEvent.ShowMessage(
                        "تم دمج ${orderedVideos.size} فيديو في ملف واحد وحفظه في $locationName"
                    )
                )
            } catch (ce: CancellationException) {
                _uiState.update { it.copy(operationState = BatchOperationState.Idle) }
                _events.emit(UiEvent.ShowMessage("تم إلغاء عملية الدمج"))
                throw ce
            } catch (e: Exception) {
                _uiState.update { it.copy(operationState = BatchOperationState.Idle) }
                _events.emit(
                    UiEvent.ShowMessage(
                        message = "تعذّر دمج الفيديوهات: ${e.localizedMessage ?: "خطأ غير متوقع"}",
                        isError = true,
                    )
                )
            }
        }
    }

    fun cancelActiveOperation() {
        activeBatchJob?.cancel()
        activeBatchJob = null
        _uiState.update { it.copy(operationState = BatchOperationState.Idle) }
    }

    fun openDownloads() {
        _uiState.update {
            it.copy(
                isDownloadsOpen = true,
                isSettingsOpen = false,
                downloadsViewerIndex = null,
            )
        }
        refreshDownloads()
    }

    fun closeDownloads() {
        _uiState.update {
            it.copy(
                isDownloadsOpen = false,
                downloadsViewerIndex = null,
            )
        }
    }

    fun openSettings() {
        AppUpdateManager.initialize(getApplication<Application>().applicationContext)
        _uiState.update {
            it.copy(
                isSettingsOpen = true,
                isDownloadsOpen = false,
            )
        }
    }

    fun closeSettings() {
        _uiState.update { it.copy(isSettingsOpen = false) }
    }

    fun openWebSession(initialUrl: String? = null) {
        _uiState.update {
            it.copy(
                isWebSessionOpen = true,
                webSessionInitialUrl = initialUrl,
                isSettingsOpen = false,
                isDownloadsOpen = false,
            )
        }
    }

    fun closeWebSession() {
        val connected = SnapchatCookieBridge.isSessionConnected(getApplication<Application>().applicationContext)
        _uiState.update {
            it.copy(
                isWebSessionOpen = false,
                webSessionInitialUrl = null,
                isWebSessionConnected = connected,
            )
        }
    }

    fun onWebSessionCaptured(bundle: WebSessionCaptureBundle) {
        val targetUsername = _uiState.value.activeUsername
        _uiState.update {
            it.copy(
                isWebSessionOpen = false,
                webSessionInitialUrl = null,
                isWebSessionConnected = true,
            )
        }

        viewModelScope.launch {
            val rawParsed = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) {
                repository.parseLiveBrowserCapture(
                    nextDataJson = bundle.nextDataJson,
                    capturedChunks = bundle.capturedChunks,
                    domMedia = bundle.domMedia,
                    sniffedMediaUrls = bundle.sniffedMediaUrls,
                    pageHtml = bundle.pageHtml,
                    targetUsername = targetUsername,
                    isDedicatedStoryPage = bundle.isDedicatedStoryPage,
                    forceCapturedMediaAsActiveStories = bundle.importAsActiveStories,
                )
            }
            val enriched = repository.enrichMissingTimestamps(rawParsed, allowHeadOnCaptured = true)
            val nowSec = System.currentTimeMillis() / 1000L

            // When importing from the Active Stories tab, guarantee captured media lands in Active Stories
            // (with 24h persistence) and does not get diverted into Posts.
            val parsed = if (bundle.importAsActiveStories) {
                val existingPostUrls = _uiState.value.posts.map { it.mediaUrl }.toSet()
                val existingPinnedUrls = _uiState.value.pinnedStories.map { it.mediaUrl }.toSet()
                val promotedFromPosts = mutableListOf<StoryItem>()
                val keptPosts = mutableListOf<StoryItem>()
                enriched.posts.forEach { item ->
                    val isNewlyCaptured = item.id.startsWith("cdn_") ||
                        item.id.startsWith("dom_") ||
                        item.id.startsWith("raw_")
                    if (isNewlyCaptured &&
                        item.mediaUrl !in existingPostUrls &&
                        item.mediaUrl !in existingPinnedUrls
                    ) {
                        val activeItem = item.copy(
                            section = ContentSection.STORIES,
                            storySubSection = StorySubSection.ACTIVE,
                            title = item.title?.takeUnless { it == "فيديو" || it == "صورة" },
                            expiresAtSec = item.copy(
                                section = ContentSection.STORIES,
                                storySubSection = StorySubSection.ACTIVE,
                            ).resolvedActiveStoryExpirySec(nowSec),
                        )
                        promotedFromPosts.add(activeItem)
                    } else {
                        keptPosts.add(item)
                    }
                }
                val combinedActive = (enriched.stories + promotedFromPosts)
                    .distinctBy { it.mediaUrl }
                    .mapIndexed { idx, item ->
                        item.copy(
                            index = idx,
                            section = ContentSection.STORIES,
                            storySubSection = StorySubSection.ACTIVE,
                            expiresAtSec = item.resolvedActiveStoryExpirySec(nowSec),
                        )
                    }
                enriched.copy(
                    stories = combinedActive,
                    posts = keptPosts,
                )
            } else {
                enriched.copy(
                    stories = enriched.stories.map { item ->
                        item.copy(expiresAtSec = item.resolvedActiveStoryExpirySec(nowSec))
                    }
                )
            }

            val importedActiveCount = parsed.stories.size
            val allImported = parsed.stories + parsed.pinnedStories + parsed.posts
            val importedTotalCount = allImported.size
            val importedVideos = if (importedActiveCount > 0 && bundle.importAsActiveStories) {
                parsed.stories.count { it.mediaType == MediaType.VIDEO }
            } else {
                allImported.count { it.mediaType == MediaType.VIDEO }
            }
            val importedPhotos = if (importedActiveCount > 0 && bundle.importAsActiveStories) {
                parsed.stories.count { it.mediaType == MediaType.PHOTO }
            } else {
                allImported.count { it.mediaType == MediaType.PHOTO }
            }

            if (importedTotalCount > 0) {
                mergePayloadIntoState(
                    expectedUsername = targetUsername,
                    incoming = parsed,
                    clearLoading = true,
                )
                if (importedActiveCount > 0) {
                    _uiState.update { state ->
                        if (!state.activeUsername.equals(targetUsername, ignoreCase = true)) return@update state
                        state.copy(
                            activeSection = ContentSection.STORIES,
                            activeStorySubSection = StorySubSection.ACTIVE,
                            filter = MediaFilter.ALL,
                        )
                    }
                    _events.emit(
                        UiEvent.ShowMessage(
                            "تمت إضافة $importedActiveCount قصة إلى القصص النشطة ($importedVideos فيديو، $importedPhotos صورة) وستبقى لحين انتهاء مدتها"
                        )
                    )
                } else {
                    _uiState.update { state ->
                        if (!state.activeUsername.equals(targetUsername, ignoreCase = true)) return@update state
                        val shouldSwitchToAll = state.activeSection == ContentSection.STORIES &&
                            state.activeStorySubSection == StorySubSection.ACTIVE &&
                            state.stories.isEmpty()
                        state.copy(
                            activeSection = if (shouldSwitchToAll) ContentSection.ALL else state.activeSection,
                            filter = MediaFilter.ALL,
                        )
                    }
                    _events.emit(
                        UiEvent.ShowMessage(
                            "تم استيراد $importedVideos فيديو و $importedPhotos صورة وترتيب الأحدث أولاً"
                        )
                    )
                }
            } else {
                _events.emit(UiEvent.ShowMessage("تم حفظ جلسة سناب ويب، جاري تحديث القصص الآن…"))
                loadStories(isRefresh = true)
            }
        }
    }

    fun clearWebSession() {
        SnapchatCookieBridge.clearSession(getApplication<Application>().applicationContext)
        _uiState.update { it.copy(isWebSessionConnected = false) }
        viewModelScope.launch {
            _events.emit(UiEvent.ShowMessage("تم مسح جلسة سناب ويب وملفات الارتباط"))
        }
    }

    fun checkForUpdatesManually() {
        viewModelScope.launch {
            AppUpdateManager.checkForUpdates(
                context = getApplication<Application>().applicationContext,
                silent = false,
            )
        }
    }

    fun setAutoCheckUpdates(enabled: Boolean) {
        AppUpdateManager.setAutoCheckEnabled(
            context = getApplication<Application>().applicationContext,
            enabled = enabled,
        )
    }

    fun setDownloadsFilter(filter: MediaFilter) {
        _uiState.update { it.copy(downloadsFilter = filter, downloadsViewerIndex = null) }
    }

    fun openDownloadViewer(index: Int) {
        _uiState.update { it.copy(downloadsViewerIndex = index) }
    }

    fun closeDownloadViewer() {
        _uiState.update { it.copy(downloadsViewerIndex = null) }
    }

    fun refreshDownloads() {
        viewModelScope.launch {
            _uiState.update { it.copy(isLoadingDownloads = true) }
            val items = runCatching { gallerySaver.listSavedDownloads() }.getOrDefault(emptyList())
            _uiState.update { state ->
                state.copy(
                    downloadedItems = items,
                    isLoadingDownloads = false,
                )
            }
        }
    }

    fun deleteDownload(item: DownloadedMediaItem) {
        viewModelScope.launch {
            val deleted = gallerySaver.deleteDownloadedItem(item)
            if (deleted) {
                _uiState.update { state ->
                    val remaining = state.downloadedItems.filterNot { it.id == item.id }
                    val newFiltered = when (state.downloadsFilter) {
                        MediaFilter.ALL -> remaining
                        MediaFilter.VIDEOS -> remaining.filter { it.mediaType == MediaType.VIDEO }
                        MediaFilter.PHOTOS -> remaining.filter { it.mediaType == MediaType.PHOTO }
                    }
                    val adjustedIndex = state.downloadsViewerIndex?.let { cur ->
                        if (newFiltered.isEmpty()) null else cur.coerceAtMost(newFiltered.lastIndex)
                    }
                    state.copy(
                        downloadedItems = remaining,
                        downloadsViewerIndex = adjustedIndex,
                    )
                }
                _events.emit(UiEvent.ShowMessage("تم حذف الملف بنجاح"))
            } else {
                _events.emit(UiEvent.ShowMessage("تعذّر حذف الملف", isError = true))
            }
        }
    }

    companion object {
        private const val ONBOARDING_PREFS_NAME = "app_onboarding_prefs"
        private const val KEY_HAS_SEEN_ONBOARDING = "has_seen_onboarding_v1"
    }
}
