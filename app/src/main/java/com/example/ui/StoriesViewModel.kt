package com.example.ui

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.data.ArtistProfile
import com.example.data.ContentSection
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
    val errorMessage: String? = null,
    val isSelectionMode: Boolean = false,
    val selectedIds: List<String> = emptyList(),
    val savedIds: Set<String> = emptySet(),
    val viewerIndex: Int? = null,
    val operationState: BatchOperationState = BatchOperationState.Idle,
    val isDownloadsOpen: Boolean = false,
    val isSettingsOpen: Boolean = false,
    val downloadedItems: List<DownloadedMediaItem> = emptyList(),
    val isLoadingDownloads: Boolean = false,
    val downloadsFilter: MediaFilter = MediaFilter.ALL,
    val downloadsViewerIndex: Int? = null,
    val hideVideoWatermark: Boolean = true,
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
    private val cacheStore = StoryCacheStore(application.applicationContext)
    private val savedAccountsStore = SavedAccountsStore(application.applicationContext)
    private val gallerySaver = MediaGallerySaver(application.applicationContext, repository.httpClient)
    private val videoMerger = SeamlessVideoMerger(application.applicationContext, gallerySaver)

    private val _uiState = MutableStateFlow(StoriesUiState())
    val uiState: StateFlow<StoriesUiState> = _uiState.asStateFlow()

    private val _events = MutableSharedFlow<UiEvent>(extraBufferCapacity = 8)
    val events: SharedFlow<UiEvent> = _events.asSharedFlow()

    val updateState: StateFlow<AppUpdateCheckState> = AppUpdateManager.updateState
    val autoCheckUpdatesEnabled: StateFlow<Boolean> = AppUpdateManager.autoCheckEnabled
    val lastUpdateCheckedAtMs: StateFlow<Long> = AppUpdateManager.lastCheckedAtMs

    private var activeFetchJob: Job? = null
    private var activeBatchJob: Job? = null
    private var activeShareJob: Job? = null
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

            _uiState.update {
                it.copy(
                    activeUsername = startUsername,
                    isTemporaryAccount = false,
                    savedAccounts = saved,
                    recentAccounts = recent,
                    profile = initialProfile,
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

    fun loadStories(isRefresh: Boolean = true) {
        val targetUsername = _uiState.value.activeUsername
        activeFetchJob?.cancel()
        activeFetchJob = viewModelScope.launch {
            _uiState.update { state ->
                state.copy(
                    isLoading = !isRefresh && !state.hasAnyContent,
                    isRefreshing = isRefresh,
                    errorMessage = null,
                )
            }

            val result = repository.fetchAccountContent(targetUsername)
            if (_uiState.value.activeUsername != targetUsername) return@launch

            result.fold(
                onSuccess = { payload ->
                    mergePayloadIntoState(
                        expectedUsername = targetUsername,
                        incoming = payload,
                        clearLoading = true,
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
    ) {
        val normalized = SnapchatLinkParser.normalizeUsername(rawInput)
        if (normalized == null) {
            viewModelScope.launch {
                _events.emit(UiEvent.ShowMessage("يرجى إدخال يوزر سناب شات صحيح أو رابط ملف شخصي", isError = true))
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
                    activeSection = ContentSection.ALL,
                    activeStorySubSection = StorySubSection.ACTIVE,
                    filter = MediaFilter.ALL,
                    isLoading = true,
                    isRefreshing = false,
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

            loadStories(isRefresh = cached != null)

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
                    )
                }

                is ParsedSnapchatInput.PostUrl -> {
                    loadSharedPostIntoPopup(parsed.url, parsed.hintUsername)
                }

                is ParsedSnapchatInput.ShortShareLink -> {
                    _uiState.update {
                        it.copy(sharedPostState = SharedPostDialogState.Loading(parsed.url))
                    }
                    val resolvedUrl = repository.resolveShortShareUrl(parsed.url)
                    when (val resolvedParsed = SnapchatLinkParser.parseUrl(resolvedUrl)) {
                        is ParsedSnapchatInput.Profile -> {
                            _uiState.update { it.copy(sharedPostState = SharedPostDialogState.Hidden) }
                            switchToUsername(
                                rawInput = resolvedParsed.username,
                                fromShareIntent = true,
                            )
                        }

                        is ParsedSnapchatInput.PostUrl -> {
                            loadSharedPostIntoPopup(resolvedParsed.url, resolvedParsed.hintUsername)
                        }

                        else -> {
                            loadSharedPostIntoPopup(resolvedUrl, null)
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

    private suspend fun loadSharedPostIntoPopup(url: String, hintUsername: String?) {
        _uiState.update {
            it.copy(sharedPostState = SharedPostDialogState.Loading(url))
        }
        val result = repository.fetchSharedPostMedia(url, hintUsername)
        result.fold(
            onSuccess = { payload ->
                _uiState.update {
                    it.copy(sharedPostState = SharedPostDialogState.Loaded(payload))
                }
            },
            onFailure = { error ->
                _uiState.update {
                    it.copy(
                        sharedPostState = SharedPostDialogState.Error(
                            sourceUrl = url,
                            message = error.localizedMessage ?: "تعذّر استخراج الفيديو أو الصورة من الرابط المشارَك",
                        )
                    )
                }
            }
        )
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
    ) {
        var snapshotToCache: StoriesPayload? = null
        _uiState.update { state ->
            if (!state.activeUsername.equals(expectedUsername, ignoreCase = true)) {
                return@update state
            }

            val activeMap = LinkedHashMap<String, StoryItem>()
            state.stories.forEach { activeMap[it.mediaUrl] = it }
            incoming.stories.forEach { item ->
                val existing = activeMap[item.mediaUrl]
                activeMap[item.mediaUrl] = if (existing == null) item else pickRicherItem(existing, item)
            }
            val mergedActiveStories = activeMap.values.toList().mapIndexed { idx, item ->
                item.copy(index = idx, section = ContentSection.STORIES, storySubSection = StorySubSection.ACTIVE)
            }
            val activeUrls = mergedActiveStories.map { it.mediaUrl }.toSet()

            val pinnedMap = LinkedHashMap<String, StoryItem>()
            state.pinnedStories.forEach { if (it.mediaUrl !in activeUrls) pinnedMap[it.mediaUrl] = it }
            incoming.pinnedStories.forEach { item ->
                if (item.mediaUrl !in activeUrls) {
                    val existing = pinnedMap[item.mediaUrl]
                    pinnedMap[item.mediaUrl] = if (existing == null) item else pickRicherItem(existing, item)
                }
            }
            val mergedPinnedStories = pinnedMap.values.toList().mapIndexed { idx, item ->
                item.copy(index = idx, section = ContentSection.STORIES, storySubSection = StorySubSection.PINNED)
            }
            val allStoryUrls = activeUrls + mergedPinnedStories.map { it.mediaUrl }

            val postMap = LinkedHashMap<String, StoryItem>()
            state.posts.forEach { if (it.mediaUrl !in allStoryUrls) postMap[it.mediaUrl] = it }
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
        val existingIsStructured = !existing.id.startsWith("cdn_") && !existing.id.startsWith("dom_")
        val incomingIsStructured = !incoming.id.startsWith("cdn_") && !incoming.id.startsWith("dom_")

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
        return existing.copy(
            id = if (incomingIsStructured && !existingIsStructured) incoming.id else existing.id,
            mediaType = preferredType,
            thumbnailUrl = preferredThumb,
            timestampSec = if (existing.timestampSec > 0L) existing.timestampSec else incoming.timestampSec,
            durationSec = existing.durationSec ?: incoming.durationSec,
            title = existing.title?.takeIf { it.isNotBlank() && it != "منشور" && it != "فيديو" && it != "صورة" }
                ?: incoming.title
                ?: existing.title,
            viewCount = maxOf(existing.viewCount, incoming.viewCount),
        )
    }

    fun selectSection(section: ContentSection) {
        hasAutoSwitchedSection = true
        _uiState.update { state ->
            if (state.activeSection == section) return@update state
            state.copy(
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
        _uiState.update { state ->
            if (state.activeSection == ContentSection.STORIES && state.activeStorySubSection == subSection) {
                return@update state
            }
            state.copy(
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

    fun closeViewer() {
        _uiState.update { it.copy(viewerIndex = null) }
    }

    fun toggleHideVideoWatermark() {
        val nextValue = !_uiState.value.hideVideoWatermark
        _uiState.update { it.copy(hideVideoWatermark = nextValue) }
        viewModelScope.launch {
            val msg = if (nextValue) {
                "تم تفعيل إخفاء يوزر الحساب في العرض والتنزيل"
            } else {
                "تم عرض الفيديو بالإطار الأصلي الكامل"
            }
            _events.emit(UiEvent.ShowMessage(msg))
        }
    }

    fun downloadSingle(story: StoryItem) {
        if (_uiState.value.operationState !is BatchOperationState.Idle) return
        val hideWatermark = _uiState.value.hideVideoWatermark
        activeBatchJob = viewModelScope.launch {
            _uiState.update {
                it.copy(operationState = BatchOperationState.Downloading(current = 1, total = 1))
            }
            try {
                gallerySaver.saveStoryToGallery(
                    story = story,
                    hideVideoWatermark = hideWatermark,
                )
                _uiState.update {
                    it.copy(
                        savedIds = it.savedIds + story.id,
                        operationState = BatchOperationState.Idle,
                    )
                }
                refreshDownloads()
                _events.emit(UiEvent.ShowMessage("تم الحفظ في المعرض بجودة عالية"))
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

        val hideWatermark = state.hideVideoWatermark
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
                            hideVideoWatermark = hideWatermark,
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
                        "تم الحفظ في المعرض بجودة عالية"
                    successCount == items.size ->
                        "تم حفظ $successCount ملف في المعرض بجودة عالية"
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

        val hideWatermark = state.hideVideoWatermark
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
                    hideVideoWatermark = hideWatermark,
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
                        "تم دمج ${orderedVideos.size} فيديو في ملف واحد بدون قص وحفظه في المعرض"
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
                _events.emit(UiEvent.ShowMessage("تم حذف الملف من المعرض"))
            } else {
                _events.emit(UiEvent.ShowMessage("تعذّر حذف الملف", isError = true))
            }
        }
    }
}
