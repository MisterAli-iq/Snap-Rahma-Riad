package com.example.ui

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.DownloadForOffline
import androidx.compose.material.icons.rounded.Language
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.SwitchAccount
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Snackbar
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.material3.pulltorefresh.PullToRefreshDefaults
import androidx.compose.material3.pulltorefresh.rememberPullToRefreshState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.R
import com.example.data.ContentSection
import com.example.data.DownloadLocationPreset
import com.example.data.DownloadedMediaItem
import com.example.data.StoryItem
import com.example.data.StorySubSection
import com.example.ui.theme.ObsidianCanvas
import com.example.ui.theme.ObsidianCard
import com.example.ui.theme.ObsidianSurface
import com.example.ui.theme.SpotlightGold
import com.example.update.AppUpdateCheckState
import com.example.update.AppUpdateManager
import kotlinx.coroutines.flow.collectLatest

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun RahmaStoriesScreen(
    viewModel: StoriesViewModel,
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val updateState by viewModel.updateState.collectAsStateWithLifecycle()
    val autoCheckUpdatesEnabled by viewModel.autoCheckUpdatesEnabled.collectAsStateWithLifecycle()
    val lastUpdateCheckedAtMs by viewModel.lastUpdateCheckedAtMs.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val snackbarHostState = remember { SnackbarHostState() }
    val imageLoader = remember(context) { buildStoryImageLoader(context) }

    // Quick rename/save dialog triggered directly from the profile banner
    var showBannerRenameDialog by remember { mutableStateOf(false) }

    // Pending action gated by legacy WRITE_EXTERNAL_STORAGE only on API 24-28 (API 29+ needs zero permissions)
    var pendingStorageAction by remember { mutableStateOf<(() -> Unit)?>(null) }
    val storagePermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission(),
    ) { granted ->
        val action = pendingStorageAction
        pendingStorageAction = null
        if (granted) {
            action?.invoke()
        } else {
            viewModel.cancelActiveOperation()
        }
    }

    fun runWithGalleryWriteAccess(action: () -> Unit) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q ||
            uiState.downloadLocation.preset == DownloadLocationPreset.CUSTOM_FOLDER
        ) {
            action()
        } else {
            val granted = ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.WRITE_EXTERNAL_STORAGE,
            ) == PackageManager.PERMISSION_GRANTED
            if (granted) {
                action()
            } else {
                pendingStorageAction = action
                storagePermissionLauncher.launch(Manifest.permission.WRITE_EXTERNAL_STORAGE)
            }
        }
    }

    fun openSnapchatProfile() {
        val intent = Intent(Intent.ACTION_VIEW, Uri.parse(uiState.profile.profileUrl))
        runCatching { context.startActivity(intent) }
    }

    fun shareStory(story: StoryItem) {
        val sendIntent = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_TEXT, story.mediaUrl)
        }
        runCatching {
            context.startActivity(Intent.createChooser(sendIntent, context.getString(R.string.action_share)))
        }
    }

    fun shareLocalMedia(item: DownloadedMediaItem) {
        val sendIntent = Intent(Intent.ACTION_SEND).apply {
            type = item.mimeType
            putExtra(Intent.EXTRA_STREAM, item.uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        runCatching {
            context.startActivity(Intent.createChooser(sendIntent, context.getString(R.string.action_share_file)))
        }
    }

    LaunchedEffect(viewModel) {
        viewModel.events.collectLatest { event ->
            when (event) {
                is UiEvent.ShowMessage -> {
                    snackbarHostState.showSnackbar(
                        message = event.message,
                        duration = SnackbarDuration.Short,
                    )
                }
            }
        }
    }

    // Back press clears selection mode when active (and viewer has its own BackHandler)
    BackHandler(enabled = uiState.isSelectionMode && uiState.viewerIndex == null) {
        viewModel.clearSelection()
    }

    val visibleStories = uiState.filteredStories
    val hasSelection = uiState.selectedIds.isNotEmpty()

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(
                Brush.verticalGradient(
                    listOf(ObsidianSurface, ObsidianCanvas, ObsidianCanvas)
                )
            ),
    ) {
        Scaffold(
            modifier = Modifier.zIndex(1f),
            containerColor = androidx.compose.ui.graphics.Color.Transparent,
            contentWindowInsets = WindowInsets.statusBars,
            topBar = {
                TopAppBar(
                    colors = TopAppBarDefaults.topAppBarColors(
                        containerColor = ObsidianSurface.copy(alpha = 0.94f),
                        titleContentColor = MaterialTheme.colorScheme.onSurface,
                    ),
                    navigationIcon = {
                        if (uiState.isSelectionMode) {
                            IconButton(
                                onClick = { viewModel.clearSelection() },
                                modifier = Modifier.testTag("clear_selection_button"),
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.Close,
                                    contentDescription = stringResource(R.string.action_cancel),
                                    tint = MaterialTheme.colorScheme.onSurface,
                                )
                            }
                        }
                    },
                    title = {
                        Column {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                Text(
                                    text = if (uiState.isSelectionMode) {
                                        stringResource(R.string.label_selected_count, uiState.selectedIds.size)
                                    } else if (uiState.profile.isDefaultRahma) {
                                        stringResource(R.string.app_name)
                                    } else {
                                        uiState.activeAccountDisplayTitle
                                    },
                                    style = MaterialTheme.typography.titleLarge,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f, fill = false),
                                )
                                if (!uiState.isSelectionMode && !uiState.profile.isDefaultRahma) {
                                    AccountStatusBadge(
                                        isPinned = uiState.isCurrentAccountPinned,
                                        isTemporary = uiState.isTemporaryAccount,
                                    )
                                }
                            }
                            if (!uiState.isSelectionMode) {
                                Text(
                                    text = "@${uiState.activeUsername} • ${stringResource(R.string.developer_rights_badge)}",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = SpotlightGold,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                    },
                    actions = {
                        if (uiState.isSelectionMode) {
                            // Top "تحديد الكل" (Select All) button appears only during selection mode
                            SelectAllTopPill(
                                allSelected = uiState.allVisibleSelected,
                                enabled = visibleStories.isNotEmpty(),
                                onClick = { viewModel.toggleSelectAll() },
                            )
                            Spacer(modifier = Modifier.size(8.dp))
                        } else {
                            // Interactive Snapchat Web Session button (placed next to Switch Account)
                            IconButton(
                                onClick = {
                                    val targetUrl = if (uiState.activeSection == ContentSection.STORIES &&
                                        uiState.activeStorySubSection == StorySubSection.ACTIVE
                                    ) {
                                        "https://story.snapchat.com/s/${uiState.activeUsername}"
                                    } else {
                                        "https://www.snapchat.com/@${uiState.activeUsername}"
                                    }
                                    viewModel.openWebSession(targetUrl)
                                },
                                modifier = Modifier.testTag("open_web_session_top_button"),
                            ) {
                                BadgedBox(
                                    badge = {
                                        if (uiState.isWebSessionConnected) {
                                            Badge(containerColor = SpotlightGold)
                                        }
                                    },
                                ) {
                                    Icon(
                                        imageVector = Icons.Rounded.Language,
                                        contentDescription = stringResource(R.string.action_web_session_top),
                                        tint = if (uiState.isWebSessionConnected) {
                                            SpotlightGold
                                        } else {
                                            MaterialTheme.colorScheme.onSurfaceVariant
                                        },
                                    )
                                }
                            }

                            // Temporary Snapchat Username Switcher button
                            IconButton(
                                onClick = viewModel::openAccountSwitcher,
                                modifier = Modifier.testTag("switch_username_button"),
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.SwitchAccount,
                                    contentDescription = stringResource(R.string.action_switch_username),
                                    tint = if (!uiState.profile.isDefaultRahma) {
                                        SpotlightGold
                                    } else {
                                        MaterialTheme.colorScheme.onSurfaceVariant
                                    },
                                )
                            }

                            // Top Downloads button ("التنزيلات")
                            IconButton(
                                onClick = viewModel::openDownloads,
                                modifier = Modifier.testTag("open_downloads_button"),
                            ) {
                                BadgedBox(
                                    badge = {
                                        if (uiState.downloadedItems.isNotEmpty()) {
                                            Badge(
                                                containerColor = SpotlightGold,
                                                contentColor = ObsidianCanvas,
                                            ) {
                                                Text(
                                                    text = if (uiState.downloadedItems.size > 99) {
                                                        "99+"
                                                    } else {
                                                        uiState.downloadedItems.size.toString()
                                                    },
                                                    style = MaterialTheme.typography.labelSmall,
                                                )
                                            }
                                        }
                                    },
                                ) {
                                    Icon(
                                        imageVector = Icons.Rounded.DownloadForOffline,
                                        contentDescription = stringResource(R.string.action_downloads),
                                        tint = SpotlightGold,
                                    )
                                }
                            }

                            // Settings button with dot badge when a GitHub Release update is available
                            IconButton(
                                onClick = viewModel::openSettings,
                                modifier = Modifier.testTag("open_settings_button"),
                            ) {
                                BadgedBox(
                                    badge = {
                                        if (updateState is AppUpdateCheckState.UpdateAvailable) {
                                            Badge(containerColor = SpotlightGold)
                                        }
                                    },
                                ) {
                                    Icon(
                                        imageVector = Icons.Rounded.Settings,
                                        contentDescription = stringResource(R.string.action_settings),
                                        tint = if (updateState is AppUpdateCheckState.UpdateAvailable) {
                                            SpotlightGold
                                        } else {
                                            MaterialTheme.colorScheme.onSurfaceVariant
                                        },
                                    )
                                }
                            }
                        }
                    },
                )
            },
            snackbarHost = {
                SnackbarHost(
                    hostState = snackbarHostState,
                    modifier = Modifier.padding(bottom = if (hasSelection) 118.dp else 16.dp),
                ) { data ->
                    Snackbar(
                        snackbarData = data,
                        containerColor = ObsidianCard,
                        contentColor = MaterialTheme.colorScheme.onSurface,
                        actionColor = SpotlightGold,
                        shape = RoundedCornerShape(16.dp),
                    )
                }
            },
        ) { innerPadding ->
            val pullRefreshState = rememberPullToRefreshState()
            PullToRefreshBox(
                isRefreshing = uiState.isRefreshing,
                onRefresh = { viewModel.loadStories(isRefresh = true) },
                state = pullRefreshState,
                indicator = {
                    PullToRefreshDefaults.Indicator(
                        state = pullRefreshState,
                        isRefreshing = uiState.isRefreshing,
                        containerColor = ObsidianCard,
                        color = SpotlightGold,
                        modifier = Modifier.align(Alignment.TopCenter),
                    )
                },
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding)
                    .testTag("stories_pull_to_refresh"),
            ) {
                BoxWithConstraints(
                    modifier = Modifier.fillMaxSize(),
                    contentAlignment = Alignment.TopCenter,
                ) {
                    val columns = when {
                        maxWidth >= 840.dp -> 5
                        maxWidth >= 600.dp -> 4
                        else -> 3
                    }

                    val bottomListPadding = if (hasSelection) 140.dp else 28.dp

                    LazyVerticalGrid(
                        columns = GridCells.Fixed(columns),
                        modifier = Modifier
                            .fillMaxSize()
                            .widthIn(max = 1040.dp)
                            .testTag("stories_grid"),
                        contentPadding = PaddingValues(
                            start = 12.dp,
                            end = 12.dp,
                            top = 12.dp,
                            bottom = bottomListPadding,
                        ),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        item(span = { GridItemSpan(maxLineSpan) }) {
                            ArtistProfileBanner(
                                profile = uiState.profile,
                                displayTitle = uiState.activeAccountDisplayTitle,
                                isTemporaryAccount = uiState.isTemporaryAccount,
                                isCurrentPinned = uiState.isCurrentAccountPinned,
                                totalStories = uiState.totalStoriesCount,
                                totalPosts = uiState.posts.size,
                                imageLoader = imageLoader,
                                onOpenSnapchat = ::openSnapchatProfile,
                                onTogglePinCurrent = {
                                    viewModel.togglePinAccount(
                                        username = uiState.activeUsername,
                                        defaultNameIfNew = uiState.activeAccountDisplayTitle
                                            .takeUnless { it == "@${uiState.activeUsername}" }
                                            .orEmpty(),
                                    )
                                },
                                onSaveAndNameCurrent = { showBannerRenameDialog = true },
                                onReturnToDefaultRahma = { viewModel.returnToDefaultRahma(unpinCurrent = true) },
                            )
                        }

                        // Main switcher between All Media (الكل), Stories (الستوريات), and Posts (المنشورات)
                        item(span = { GridItemSpan(maxLineSpan) }) {
                            SectionSwitcherBar(
                                activeSection = uiState.activeSection,
                                allCount = uiState.totalAllCount,
                                storiesCount = uiState.totalStoriesCount,
                                postsCount = uiState.posts.size,
                                onSelectSection = viewModel::selectSection,
                                modifier = Modifier.padding(top = 4.dp),
                            )
                        }

                        // Dedicated sub-tabs inside Stories: Active Stories (القصص النشطة) & Highlights (أبرز القصص)
                        if (uiState.activeSection == ContentSection.STORIES) {
                            item(span = { GridItemSpan(maxLineSpan) }) {
                                StorySubSectionBar(
                                    activeSubSection = uiState.activeStorySubSection,
                                    activeCount = uiState.stories.size,
                                    pinnedCount = uiState.pinnedStories.size,
                                    onSelectSubSection = viewModel::selectStorySubSection,
                                    modifier = Modifier.padding(top = 2.dp),
                                )
                            }
                        }

                        if (uiState.activeSectionItems.isNotEmpty()) {
                            item(span = { GridItemSpan(maxLineSpan) }) {
                                FilterChipsRow(
                                    selectedFilter = uiState.filter,
                                    selectedSort = uiState.sortOrder,
                                    allCount = uiState.activeSectionItems.size,
                                    videoCount = uiState.videoCount,
                                    photoCount = uiState.photoCount,
                                    onFilterSelected = viewModel::setFilter,
                                    onSortSelected = viewModel::setSortOrder,
                                    modifier = Modifier.padding(top = 2.dp, bottom = 4.dp),
                                )
                            }
                        }

                        val otherSection = when (uiState.activeSection) {
                            ContentSection.ALL -> ContentSection.STORIES
                            ContentSection.STORIES -> ContentSection.POSTS
                            ContentSection.POSTS -> ContentSection.STORIES
                        }
                        val otherSectionCount = when (uiState.activeSection) {
                            ContentSection.ALL -> 0
                            ContentSection.STORIES -> uiState.posts.size
                            ContentSection.POSTS -> uiState.totalStoriesCount
                        }
                        val otherStorySubSection = if (uiState.activeStorySubSection == StorySubSection.ACTIVE) {
                            StorySubSection.PINNED
                        } else {
                            StorySubSection.ACTIVE
                        }
                        val otherStorySubSectionCount = if (uiState.activeStorySubSection == StorySubSection.ACTIVE) {
                            uiState.pinnedStories.size
                        } else {
                            uiState.stories.size
                        }

                        when {
                            uiState.isLoading -> {
                                item(span = { GridItemSpan(maxLineSpan) }) {
                                    LoadingStoriesState(
                                        activeUsername = uiState.activeUsername,
                                        modifier = Modifier.padding(top = 40.dp),
                                    )
                                }
                            }

                            uiState.errorMessage != null && !uiState.hasAnyContent -> {
                                item(span = { GridItemSpan(maxLineSpan) }) {
                                    EmptyOrErrorState(
                                        isError = true,
                                        activeUsername = uiState.activeUsername,
                                        activeSection = uiState.activeSection,
                                        activeStorySubSection = uiState.activeStorySubSection,
                                        otherSubSectionCount = 0,
                                        otherSectionCount = 0,
                                        errorMessage = uiState.errorMessage,
                                        onRetry = { viewModel.loadStories(isRefresh = true) },
                                        onSwitchOtherStorySubSection = {},
                                        onSwitchOtherSection = {},
                                        onOpenSnapchat = ::openSnapchatProfile,
                                    )
                                }
                            }

                            visibleStories.isEmpty() -> {
                                item(span = { GridItemSpan(maxLineSpan) }) {
                                    EmptyOrErrorState(
                                        isError = false,
                                        activeUsername = uiState.activeUsername,
                                        activeSection = uiState.activeSection,
                                        activeStorySubSection = uiState.activeStorySubSection,
                                        otherSubSectionCount = otherStorySubSectionCount,
                                        otherSectionCount = otherSectionCount,
                                        errorMessage = null,
                                        onRetry = { viewModel.loadStories(isRefresh = true) },
                                        onSwitchOtherStorySubSection = { viewModel.selectStorySubSection(otherStorySubSection) },
                                        onSwitchOtherSection = { viewModel.selectSection(otherSection) },
                                        onOpenSnapchat = ::openSnapchatProfile,
                                        isCheckingActiveStories = uiState.isCheckingActiveStories,
                                        onDeepCheckActiveStories = { viewModel.deepCheckActiveStories() },
                                        onOpenWebSession = {
                                            viewModel.openWebSession("https://story.snapchat.com/s/${uiState.activeUsername}")
                                        },
                                    )
                                }
                            }

                            else -> {
                                itemsIndexed(
                                    items = visibleStories,
                                    key = { _, item -> item.id },
                                ) { idx, story ->
                                    val orderIndex = uiState.selectedIds
                                        .indexOf(story.id)
                                        .takeIf { it >= 0 }
                                        ?.plus(1)
                                    StoryGridTile(
                                        story = story,
                                        displayPosition = idx + 1,
                                        selectionOrder = orderIndex,
                                        isSelectionMode = uiState.isSelectionMode,
                                        isSaved = story.id in uiState.savedIds,
                                        imageLoader = imageLoader,
                                        onClick = { viewModel.onGridItemClick(story) },
                                        onLongClick = { viewModel.onGridItemLongClick(story) },
                                        onToggleSelect = { viewModel.toggleItemSelection(story.id) },
                                    )
                                }
                            }
                        }

                        item(span = { GridItemSpan(maxLineSpan) }) {
                            DeveloperRightsFooter()
                        }
                    }
                }
            }
        }

        // Bottom Selection Action Bar: optional "نقل إلى أبرز القصص" + "تنزيل المحدد" beside "دمج وتنزيل"
        val canMoveToHighlights =
            uiState.activeSection == ContentSection.STORIES &&
                uiState.activeStorySubSection == StorySubSection.ACTIVE &&
                uiState.selectedItemsInOrder.any {
                    it.section == ContentSection.STORIES && it.storySubSection == StorySubSection.ACTIVE
                }
        SelectionBottomActionBar(
            visible = hasSelection && uiState.viewerIndex == null && !uiState.isDownloadsOpen && !uiState.isSettingsOpen && !uiState.isWebSessionOpen,
            selectedCount = uiState.selectedIds.size,
            selectedVideoCount = uiState.selectedVideosInOrder.size,
            onDownloadSelected = {
                runWithGalleryWriteAccess { viewModel.downloadSelected() }
            },
            onMergeAndDownload = {
                runWithGalleryWriteAccess { viewModel.mergeAndDownloadSelected() }
            },
            showMoveToHighlights = canMoveToHighlights,
            onMoveToHighlights = viewModel::moveSelectedToHighlights,
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .zIndex(2f),
        )

        // Full-Screen Swipeable Natural Media Viewer (Stories / Posts)
        val activeViewerIndex = uiState.viewerIndex
        if (activeViewerIndex != null && visibleStories.isNotEmpty() && !uiState.isDownloadsOpen) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .zIndex(5f),
            ) {
                val altSheetState = uiState.alternateVideoSheetState
                FullScreenStoryViewer(
                    stories = visibleStories,
                    initialIndex = activeViewerIndex,
                    selectedIds = uiState.selectedIds,
                    savedIds = uiState.savedIds,
                    imageLoader = imageLoader,
                    onClose = viewModel::closeViewer,
                    onDownloadStory = { story ->
                        runWithGalleryWriteAccess { viewModel.downloadSingle(story) }
                    },
                    onToggleSelect = viewModel::toggleItemSelection,
                    onShareStory = ::shareStory,
                    onFindAlternateVideos = viewModel::openAlternateVideoSearch,
                    alternatePreviewUrl = altSheetState.previewUrl,
                    alternatePreviewItemId = altSheetState.targetItemId,
                    onRestorePreview = viewModel::clearAlternatePreview,
                    onAdoptPreview = { story, newUrl ->
                        viewModel.adoptAlternateCandidate(story, newUrl)
                    },
                )

                if (altSheetState.isOpen) {
                    val activeTarget = visibleStories.firstOrNull { it.id == altSheetState.targetItemId }
                        ?: visibleStories.getOrNull(activeViewerIndex)
                    AlternateVideoSheet(
                        state = altSheetState,
                        imageLoader = imageLoader,
                        onDismiss = viewModel::dismissAlternateVideoSheet,
                        onSelectSortMode = viewModel::setAlternateSortMode,
                        onToggleDeepSearch = viewModel::toggleAlternateDeepSearch,
                        onRefresh = viewModel::refreshAlternateVideoSearch,
                        onPreviewCandidate = viewModel::previewAlternateCandidate,
                        onAdoptCandidate = { candidate ->
                            if (activeTarget != null) {
                                viewModel.adoptAlternateCandidate(
                                    target = activeTarget,
                                    newUrl = candidate.url,
                                    newThumbnailUrl = candidate.thumbnailUrl,
                                )
                            }
                        },
                        onOpenWebSessionFallback = viewModel::openWebSessionForAlternateSearch,
                    )
                }
            }
        }

        // Downloads Screen ("التنزيلات") showing saved photos, videos & merged videos
        if (uiState.isDownloadsOpen) {
            val filteredDownloads = uiState.filteredDownloads
            DownloadsOverlayScreen(
                allItems = uiState.downloadedItems,
                filteredItems = filteredDownloads,
                selectedFilter = uiState.downloadsFilter,
                isLoading = uiState.isLoadingDownloads,
                imageLoader = imageLoader,
                snackbarHostState = snackbarHostState,
                onClose = viewModel::closeDownloads,
                onRefresh = viewModel::refreshDownloads,
                onSelectFilter = viewModel::setDownloadsFilter,
                onOpenItem = viewModel::openDownloadViewer,
                onShareItem = ::shareLocalMedia,
                onDeleteItem = viewModel::deleteDownload,
                modifier = Modifier.zIndex(6f),
            )

            val downloadViewerIdx = uiState.downloadsViewerIndex
            if (downloadViewerIdx != null && filteredDownloads.isNotEmpty()) {
                val viewerStories = remember(filteredDownloads) {
                    filteredDownloads.mapIndexed { idx, item -> item.toViewerStoryItem(idx) }
                }
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .zIndex(7f),
                ) {
                    FullScreenStoryViewer(
                        stories = viewerStories,
                        initialIndex = downloadViewerIdx,
                        selectedIds = emptyList(),
                        savedIds = viewerStories.map { it.id }.toSet(),
                        imageLoader = imageLoader,
                        onClose = viewModel::closeDownloadViewer,
                        onDownloadStory = {},
                        onToggleSelect = {},
                        onShareStory = { story ->
                            filteredDownloads.find { it.id == story.id }?.let(::shareLocalMedia)
                        },
                        isLocalDownloadMode = true,
                        onDeleteStory = { story ->
                            filteredDownloads.find { it.id == story.id }?.let(viewModel::deleteDownload)
                        },
                    )
                }
            }
        }

        // Settings Screen ("الإعدادات") with Download Location, Updates & Developer Rights
        if (uiState.isSettingsOpen) {
            SettingsScreen(
                updateState = updateState,
                autoCheckUpdatesEnabled = autoCheckUpdatesEnabled,
                lastCheckedAtMs = lastUpdateCheckedAtMs,
                downloadLocation = uiState.downloadLocation,
                onClose = viewModel::closeSettings,
                onCheckForUpdates = viewModel::checkForUpdatesManually,
                onDownloadUpdate = { release ->
                    AppUpdateManager.openApkDownload(context, release)
                },
                onOpenReleasesPage = { url ->
                    AppUpdateManager.openReleasesPage(context, url)
                },
                onToggleAutoCheckUpdates = viewModel::setAutoCheckUpdates,
                onSelectDownloadLocationPreset = viewModel::selectDownloadLocationPreset,
                onSelectCustomDownloadFolder = viewModel::selectCustomDownloadFolder,
                onOpenUsageGuide = viewModel::openUsageGuide,
                modifier = Modifier.zIndex(6f),
            )
        }

        // Interactive Snapchat Web Session & Live Story Capture Screen
        if (uiState.isWebSessionOpen) {
            SnapchatWebSessionScreen(
                activeUsername = uiState.activeUsername,
                initialUrl = uiState.webSessionInitialUrl,
                isSessionConnected = uiState.isWebSessionConnected,
                onClose = viewModel::closeWebSession,
                onClearSession = viewModel::clearWebSession,
                onImportCaptured = viewModel::onWebSessionCaptured,
                modifier = Modifier.zIndex(7f),
            )
        }

        // Temporary Snapchat Username Switcher & Saved/Pinned/Recent Accounts Sheet
        if (uiState.isAccountSwitcherOpen) {
            AccountSwitcherSheet(
                activeUsername = uiState.activeUsername,
                activeDisplayTitle = uiState.activeAccountDisplayTitle,
                isTemporaryAccount = uiState.isTemporaryAccount,
                isCurrentPinned = uiState.isCurrentAccountPinned,
                savedAccounts = uiState.savedAccounts,
                recentAccounts = uiState.recentAccounts,
                onDismiss = viewModel::closeAccountSwitcher,
                onSwitchTemporary = { rawInput ->
                    viewModel.switchToUsername(rawInput = rawInput, saveAccount = false)
                },
                onSaveAndSwitch = { rawInput, customName ->
                    viewModel.switchToUsername(
                        rawInput = rawInput,
                        customName = customName,
                        saveAccount = true,
                    )
                },
                onSelectSaved = { username ->
                    viewModel.switchToUsername(rawInput = username, saveAccount = false)
                },
                onSelectRecent = { username ->
                    viewModel.switchToUsername(rawInput = username, saveAccount = false)
                },
                onRemoveRecent = viewModel::removeRecentAccount,
                onClearRecent = viewModel::clearRecentAccounts,
                onTogglePin = viewModel::togglePinAccount,
                onRenameAccount = viewModel::renameSavedAccount,
                onDeleteAccount = viewModel::deleteSavedAccount,
                onReturnToDefaultRahma = { viewModel.returnToDefaultRahma(unpinCurrent = true) },
            )
        }

        // Quick Rename/Save dialog from the Profile Banner
        if (showBannerRenameDialog) {
            RenameAccountDialog(
                username = uiState.activeUsername,
                initialName = uiState.activeSavedAccount?.customName.orEmpty(),
                onDismiss = { showBannerRenameDialog = false },
                onConfirm = { newName ->
                    viewModel.saveAccount(
                        username = uiState.activeUsername,
                        customName = newName,
                    )
                    showBannerRenameDialog = false
                },
            )
        }

        // Dedicated in-app popup window for shared Snapchat posts (video/photo preview + direct download)
        SharedPostPreviewDialog(
            state = uiState.sharedPostState,
            savedIds = uiState.savedIds,
            imageLoader = imageLoader,
            onDismiss = viewModel::dismissSharedPostDialog,
            onRetry = viewModel::retrySharedPost,
            onDownloadItem = { item ->
                runWithGalleryWriteAccess { viewModel.downloadSingle(item) }
            },
            onDownloadAll = { items ->
                runWithGalleryWriteAccess { viewModel.downloadSharedItems(items) }
            },
            onViewAuthorAccount = viewModel::openSharedPostAuthorTemporarily,
        )

        // First-launch Usage Guide & Developer Rights Dialog
        if (uiState.showOnboardingGuide) {
            OnboardingGuideDialog(
                onDismiss = viewModel::dismissOnboardingGuide,
            )
        }

        // Progress overlay during download or seamless video merge
        BatchOperationDialog(
            operationState = uiState.operationState,
            onCancel = viewModel::cancelActiveOperation,
        )
    }
}
