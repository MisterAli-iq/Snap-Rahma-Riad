package com.example.ui

import android.annotation.SuppressLint
import android.graphics.Bitmap
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.view.ViewGroup
import android.webkit.CookieManager
import android.webkit.JavascriptInterface
import android.webkit.RenderProcessGoneDetail
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.OpenInNew
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.CleaningServices
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.Language
import androidx.compose.material.icons.rounded.Login
import androidx.compose.material.icons.rounded.Person
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.WarningAmber
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import com.example.R
import com.example.data.DomMediaEntry
import com.example.data.SnapchatCookieBridge
import com.example.data.SniffedCdnUrl
import com.example.ui.theme.MistInk
import com.example.ui.theme.ObsidianCanvas
import com.example.ui.theme.ObsidianCard
import com.example.ui.theme.ObsidianElevated
import com.example.ui.theme.ObsidianOutline
import com.example.ui.theme.ObsidianSurface
import com.example.ui.theme.SpotlightGold
import com.example.update.AppUpdateManager
import org.json.JSONArray
import org.json.JSONObject
import org.json.JSONTokener
import java.util.Collections
import java.util.Locale
import java.util.WeakHashMap
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicReference

data class WebSessionCaptureBundle(
    val nextDataJson: String?,
    val capturedChunks: List<String>,
    val domMedia: List<DomMediaEntry>,
    val sniffedMediaUrls: List<SniffedCdnUrl>,
    val pageHtml: String?,
    val isDedicatedStoryPage: Boolean,
    val importAsActiveStories: Boolean = false,
)

private enum class WebSessionTab {
    PROFILE,
    STORIES,
    WEB_LOGIN,
}

private data class WebSessionHttpError(
    val url: String,
    val statusCode: Int,
)

@OptIn(ExperimentalMaterial3Api::class)
@SuppressLint("SetJavaScriptEnabled")
@Composable
fun SnapchatWebSessionScreen(
    activeUsername: String,
    initialUrl: String?,
    isSessionConnected: Boolean = false,
    onClose: () -> Unit,
    onClearSession: (() -> Unit)? = null,
    onImportCaptured: (WebSessionCaptureBundle) -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val mainHandler = remember { Handler(Looper.getMainLooper()) }
    val cleanUser = remember(activeUsername) {
        activeUsername.trim().removePrefix("@").lowercase(Locale.US)
    }
    val profileUrl = remember(cleanUser) { "https://www.snapchat.com/@$cleanUser" }
    val storiesUrl = remember(cleanUser) { "https://story.snapchat.com/s/$cleanUser" }
    val webLoginUrl = "https://web.snapchat.com"

    val startUrl = remember(initialUrl, profileUrl) {
        initialUrl?.takeIf { it.startsWith("http", ignoreCase = true) } ?: profileUrl
    }

    var selectedTab by remember(startUrl) {
        mutableStateOf(
            when {
                startUrl.contains("web.snapchat.com", ignoreCase = true) -> WebSessionTab.WEB_LOGIN
                startUrl.contains("story.snapchat.com", ignoreCase = true) -> WebSessionTab.STORIES
                else -> WebSessionTab.PROFILE
            }
        )
    }

    var currentUrl by remember { mutableStateOf(startUrl) }
    var loadingProgress by remember { mutableIntStateOf(0) }
    var isLoadingPage by remember { mutableStateOf(true) }
    var rendererCrashed by remember { mutableStateOf(false) }
    var httpError by remember { mutableStateOf<WebSessionHttpError?>(null) }
    var webViewGeneration by remember { mutableIntStateOf(0) }
    var capturedSignalCount by remember { mutableIntStateOf(0) }
    var capturedVideoCount by remember { mutableIntStateOf(0) }
    var capturedPhotoCount by remember { mutableIntStateOf(0) }

    val autoFallbackAttemptedUrls = remember { Collections.synchronizedSet(mutableSetOf<String>()) }
    val deadWebViews = remember {
        Collections.synchronizedSet(Collections.newSetFromMap(WeakHashMap<WebView, Boolean>()))
    }
    val destroyedWebViews = remember {
        Collections.synchronizedSet(Collections.newSetFromMap(WeakHashMap<WebView, Boolean>()))
    }
    val currentUrlRef = remember { AtomicReference(startUrl) }
    val selectedTabRef = remember { AtomicReference(selectedTab) }
    val isStoryOverlayActive = remember { AtomicBoolean(selectedTab == WebSessionTab.STORIES) }
    val captureClockSec = remember { AtomicLong(System.currentTimeMillis() / 1000L) }
    val nextDataRef = remember { AtomicReference<String?>(null) }
    val pageHtmlRef = remember { AtomicReference<String?>(null) }
    val domMediaJsonRef = remember { AtomicReference<String?>(null) }
    val capturedChunks = remember { Collections.synchronizedList(mutableListOf<String>()) }
    val sniffedMap = remember { Collections.synchronizedMap(LinkedHashMap<String, SniffedCdnUrl>()) }
    val webViewRef = remember { mutableStateOf<WebView?>(null) }

    fun nextCaptureTimestampSec(): Long {
        val now = System.currentTimeMillis() / 1000L
        return captureClockSec.updateAndGet { prev -> if (now > prev) now else prev + 1L }
    }

    fun isActualStoryUrl(url: String): Boolean {
        val lower = url.lowercase(Locale.US)
        return lower.contains("story.snapchat.com") ||
            lower.contains("/story") ||
            lower.contains("/stories/") ||
            lower.contains("/p/") ||
            lower.contains("web.snapchat.com")
    }

    fun isCurrentlyInStoryContext(): Boolean {
        return selectedTabRef.get() == WebSessionTab.STORIES ||
            isStoryOverlayActive.get() ||
            isActualStoryUrl(currentUrlRef.get().orEmpty())
    }

    fun recomputeCaptureCounters() {
        val (videos, photos, chunksSize) = synchronized(sniffedMap) {
            var v = 0
            var p = 0
            sniffedMap.values.forEach { entry ->
                if (entry.isVideo) v++ else p++
            }
            Triple(v, p, capturedChunks.size)
        }
        val hasNext = !nextDataRef.get().isNullOrBlank()
        val totalSignals = videos + photos + chunksSize + (if (hasNext) 1 else 0)
        mainHandler.post {
            capturedVideoCount = videos
            capturedPhotoCount = photos
            capturedSignalCount = totalSignals
        }
    }

    fun upsertSniffedMedia(
        rawUrl: String,
        explicitIsVideo: Boolean?,
        requestHeaders: Map<String, String>?,
        isStoryContext: Boolean,
    ) {
        val addedOrUpdated = recordInteractiveCdnUrl(
            rawUrl = rawUrl,
            explicitIsVideo = explicitIsVideo,
            requestHeaders = requestHeaders,
            isStoryContext = isStoryContext,
            capturedAtSec = nextCaptureTimestampSec(),
            outMap = sniffedMap,
        )
        if (addedOrUpdated) {
            recomputeCaptureCounters()
        }
    }

    fun buildCaptureBundle(
        snapshotNextData: String? = null,
        snapshotChunks: List<String> = emptyList(),
        snapshotDomItems: List<DomMediaEntry> = emptyList(),
        snapshotHtml: String? = null,
        snapshotStoryOpen: Boolean = false,
    ): WebSessionCaptureBundle {
        val inActiveStoriesTab = selectedTabRef.get() == WebSessionTab.STORIES
        val isStoryNow = inActiveStoriesTab || snapshotStoryOpen || isCurrentlyInStoryContext()
        val storedDom = parseInteractiveDomJson(
            raw = domMediaJsonRef.get(),
            defaultStoryHint = isStoryNow,
            fallbackTimestampSec = System.currentTimeMillis() / 1000L,
        )
        val mergedDom = LinkedHashMap<String, DomMediaEntry>()
        storedDom.forEach { entry ->
            mergedDom[entry.mediaUrl] = if (inActiveStoriesTab) {
                entry.copy(isStoryHint = true)
            } else {
                entry
            }
        }
        snapshotDomItems.forEach { entry ->
            val adjusted = if (inActiveStoriesTab) entry.copy(isStoryHint = true) else entry
            val existing = mergedDom[adjusted.mediaUrl]
            mergedDom[adjusted.mediaUrl] = if (existing == null) {
                adjusted
            } else {
                existing.copy(
                    isVideo = existing.isVideo || adjusted.isVideo,
                    isStoryHint = existing.isStoryHint || adjusted.isStoryHint,
                    thumbnailUrl = adjusted.thumbnailUrl ?: existing.thumbnailUrl,
                    capturedAtSec = maxOf(existing.capturedAtSec, adjusted.capturedAtSec),
                )
            }
        }

        val allChunks = synchronized(capturedChunks) {
            (capturedChunks + snapshotChunks).distinct()
        }
        val allSniffed = synchronized(sniffedMap) {
            sniffedMap.values.map { item ->
                if (inActiveStoriesTab) item.copy(isFromStoryContext = true) else item
            }
        }

        return WebSessionCaptureBundle(
            nextDataJson = snapshotNextData?.takeIf { it.isNotBlank() } ?: nextDataRef.get(),
            capturedChunks = allChunks,
            domMedia = mergedDom.values.toList(),
            sniffedMediaUrls = allSniffed,
            pageHtml = snapshotHtml?.takeIf { it.isNotBlank() } ?: pageHtmlRef.get(),
            isDedicatedStoryPage = isStoryNow,
            importAsActiveStories = isStoryNow,
        )
    }

    fun triggerImport() {
        SnapchatCookieBridge.markSessionConnected(context)
        val wv = webViewRef.value
        if (wv != null && !rendererCrashed && wv !in deadWebViews && wv !in destroyedWebViews) {
            runCatching {
                wv.evaluateJavascript(INTERACTIVE_SNAPSHOT_JS) { rawJsResult ->
                    val parsedSnap = parseSyncSnapshotPayload(
                        rawJsResult = rawJsResult,
                        defaultStoryHint = isCurrentlyInStoryContext(),
                        fallbackTimestampSec = System.currentTimeMillis() / 1000L,
                    )
                    if (parsedSnap != null) {
                        if (!parsedSnap.nextData.isNullOrBlank()) {
                            nextDataRef.set(parsedSnap.nextData)
                        }
                        if (!parsedSnap.html.isNullOrBlank()) {
                            pageHtmlRef.set(parsedSnap.html.take(1_200_000))
                        }
                        if (parsedSnap.isStoryOpen) {
                            isStoryOverlayActive.set(true)
                        }
                        onImportCaptured(
                            buildCaptureBundle(
                                snapshotNextData = parsedSnap.nextData,
                                snapshotChunks = parsedSnap.chunks,
                                snapshotDomItems = parsedSnap.domItems,
                                snapshotHtml = parsedSnap.html,
                                snapshotStoryOpen = parsedSnap.isStoryOpen,
                            )
                        )
                    } else {
                        onImportCaptured(buildCaptureBundle())
                    }
                }
            }.onFailure {
                onImportCaptured(buildCaptureBundle())
            }
        } else {
            onImportCaptured(buildCaptureBundle())
        }
    }

    BackHandler {
        val wv = webViewRef.value
        if (wv != null && !rendererCrashed && wv !in deadWebViews && wv !in destroyedWebViews && wv.canGoBack()) {
            wv.goBack()
        } else {
            onClose()
        }
    }

    DisposableEffect(Unit) {
        onDispose {
            val wv = webViewRef.value
            if (wv != null && destroyedWebViews.add(wv)) {
                safeTeardownInteractiveWebView(wv, wv in deadWebViews, mainHandler)
                webViewRef.value = null
            }
        }
    }

    val totalCapturedMedia = capturedVideoCount + capturedPhotoCount

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(ObsidianCanvas)
            .testTag("snapchat_web_session_screen"),
    ) {
        Scaffold(
            containerColor = ObsidianCanvas,
            contentWindowInsets = WindowInsets.statusBars,
            topBar = {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(ObsidianSurface),
                ) {
                    TopAppBar(
                        colors = TopAppBarDefaults.topAppBarColors(
                            containerColor = ObsidianSurface,
                            titleContentColor = MaterialTheme.colorScheme.onSurface,
                        ),
                        navigationIcon = {
                            IconButton(
                                onClick = onClose,
                                modifier = Modifier.testTag("web_session_close_button"),
                            ) {
                                Icon(
                                    imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                                    contentDescription = stringResource(R.string.action_close),
                                    tint = MaterialTheme.colorScheme.onSurface,
                                )
                            }
                        },
                        title = {
                            Column {
                                Text(
                                    text = stringResource(R.string.web_session_title),
                                    style = MaterialTheme.typography.titleMedium,
                                    fontWeight = FontWeight.Bold,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                Text(
                                    text = "\u200E@$cleanUser",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = SpotlightGold,
                                    maxLines = 1,
                                )
                            }
                        },
                        actions = {
                            if (isSessionConnected && onClearSession != null) {
                                IconButton(
                                    onClick = {
                                        onClearSession()
                                        synchronized(sniffedMap) { sniffedMap.clear() }
                                        synchronized(capturedChunks) { capturedChunks.clear() }
                                        recomputeCaptureCounters()
                                    },
                                    modifier = Modifier.testTag("web_session_clear_button"),
                                ) {
                                    Icon(
                                        imageVector = Icons.Rounded.DeleteOutline,
                                        contentDescription = stringResource(R.string.action_clear_web_session),
                                        tint = MistInk,
                                    )
                                }
                            }
                            IconButton(
                                onClick = {
                                    httpError = null
                                    autoFallbackAttemptedUrls.remove(currentUrlRef.get().orEmpty())
                                    if (rendererCrashed) {
                                        rendererCrashed = false
                                        webViewGeneration++
                                    } else {
                                        webViewRef.value?.reload()
                                    }
                                },
                                modifier = Modifier.testTag("web_session_reload_button"),
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.Refresh,
                                    contentDescription = stringResource(R.string.action_refresh),
                                    tint = SpotlightGold,
                                )
                            }
                        },
                    )

                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState())
                            .padding(horizontal = 12.dp, vertical = 6.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        FilterChip(
                            selected = selectedTab == WebSessionTab.PROFILE,
                            onClick = {
                                selectedTab = WebSessionTab.PROFILE
                                selectedTabRef.set(WebSessionTab.PROFILE)
                                currentUrl = profileUrl
                                currentUrlRef.set(profileUrl)
                                isStoryOverlayActive.set(false)
                                httpError = null
                                autoFallbackAttemptedUrls.remove(profileUrl)
                                if (rendererCrashed) {
                                    rendererCrashed = false
                                    webViewGeneration++
                                } else {
                                    webViewRef.value?.loadUrl(profileUrl)
                                }
                            },
                            label = { Text(stringResource(R.string.web_session_tab_profile)) },
                            leadingIcon = {
                                Icon(
                                    imageVector = Icons.Rounded.Person,
                                    contentDescription = null,
                                    modifier = Modifier.size(16.dp),
                                )
                            },
                            colors = FilterChipDefaults.filterChipColors(
                                selectedContainerColor = SpotlightGold,
                                selectedLabelColor = ObsidianCanvas,
                                selectedLeadingIconColor = ObsidianCanvas,
                                containerColor = ObsidianCard,
                                labelColor = MaterialTheme.colorScheme.onSurface,
                            ),
                            modifier = Modifier
                                .heightIn(min = 48.dp)
                                .testTag("web_session_tab_profile"),
                        )

                        FilterChip(
                            selected = selectedTab == WebSessionTab.STORIES,
                            onClick = {
                                val switchingFromOtherTab = selectedTabRef.get() != WebSessionTab.STORIES
                                selectedTab = WebSessionTab.STORIES
                                selectedTabRef.set(WebSessionTab.STORIES)
                                currentUrl = storiesUrl
                                currentUrlRef.set(storiesUrl)
                                isStoryOverlayActive.set(true)
                                httpError = null
                                autoFallbackAttemptedUrls.remove(storiesUrl)
                                if (switchingFromOtherTab) {
                                    synchronized(sniffedMap) {
                                        val iter = sniffedMap.entries.iterator()
                                        while (iter.hasNext()) {
                                            if (!iter.next().value.isFromStoryContext) {
                                                iter.remove()
                                            }
                                        }
                                    }
                                    domMediaJsonRef.set(null)
                                    recomputeCaptureCounters()
                                }
                                if (rendererCrashed) {
                                    rendererCrashed = false
                                    webViewGeneration++
                                } else {
                                    webViewRef.value?.loadUrl(storiesUrl)
                                }
                            },
                            label = { Text(stringResource(R.string.web_session_tab_stories)) },
                            leadingIcon = {
                                Icon(
                                    imageVector = Icons.Rounded.AutoAwesome,
                                    contentDescription = null,
                                    modifier = Modifier.size(16.dp),
                                )
                            },
                            colors = FilterChipDefaults.filterChipColors(
                                selectedContainerColor = SpotlightGold,
                                selectedLabelColor = ObsidianCanvas,
                                selectedLeadingIconColor = ObsidianCanvas,
                                containerColor = ObsidianCard,
                                labelColor = MaterialTheme.colorScheme.onSurface,
                            ),
                            modifier = Modifier
                                .heightIn(min = 48.dp)
                                .testTag("web_session_tab_stories"),
                        )

                        FilterChip(
                            selected = selectedTab == WebSessionTab.WEB_LOGIN,
                            onClick = {
                                selectedTab = WebSessionTab.WEB_LOGIN
                                selectedTabRef.set(WebSessionTab.WEB_LOGIN)
                                currentUrl = webLoginUrl
                                currentUrlRef.set(webLoginUrl)
                                httpError = null
                                autoFallbackAttemptedUrls.remove(webLoginUrl)
                                if (rendererCrashed) {
                                    rendererCrashed = false
                                    webViewGeneration++
                                } else {
                                    webViewRef.value?.loadUrl(webLoginUrl)
                                }
                            },
                            label = { Text(stringResource(R.string.web_session_tab_login)) },
                            leadingIcon = {
                                Icon(
                                    imageVector = Icons.Rounded.Login,
                                    contentDescription = null,
                                    modifier = Modifier.size(16.dp),
                                )
                            },
                            colors = FilterChipDefaults.filterChipColors(
                                selectedContainerColor = SpotlightGold,
                                selectedLabelColor = ObsidianCanvas,
                                selectedLeadingIconColor = ObsidianCanvas,
                                containerColor = ObsidianCard,
                                labelColor = MaterialTheme.colorScheme.onSurface,
                            ),
                            modifier = Modifier
                                .heightIn(min = 48.dp)
                                .testTag("web_session_tab_login"),
                        )
                    }

                    if (isLoadingPage && loadingProgress in 1..99) {
                        LinearProgressIndicator(
                            progress = { loadingProgress / 100f },
                            color = SpotlightGold,
                            trackColor = ObsidianElevated,
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(3.dp),
                        )
                    }
                }
            },
            bottomBar = {
                Surface(
                    color = ObsidianSurface,
                    tonalElevation = 6.dp,
                    border = BorderStroke(1.dp, ObsidianOutline),
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .navigationBarsPadding()
                            .padding(horizontal = 14.dp, vertical = 10.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Language,
                                contentDescription = null,
                                tint = SpotlightGold,
                                modifier = Modifier.size(18.dp),
                            )
                            Text(
                                text = when {
                                    totalCapturedMedia > 0 -> stringResource(
                                        R.string.web_session_captured_media_breakdown,
                                        capturedVideoCount,
                                        capturedPhotoCount,
                                    )
                                    capturedSignalCount > 0 -> stringResource(R.string.web_session_captured_ready)
                                    else -> stringResource(R.string.web_session_hint)
                                },
                                style = MaterialTheme.typography.bodySmall,
                                color = if (capturedSignalCount > 0 || totalCapturedMedia > 0) SpotlightGold else MistInk,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }

                        Button(
                            onClick = ::triggerImport,
                            shape = RoundedCornerShape(14.dp),
                            colors = ButtonDefaults.buttonColors(
                                containerColor = SpotlightGold,
                                contentColor = ObsidianCanvas,
                            ),
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(min = 50.dp)
                                .testTag("web_session_import_button"),
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Download,
                                contentDescription = null,
                                modifier = Modifier.size(20.dp),
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Text(
                                text = if (totalCapturedMedia > 0) {
                                    stringResource(R.string.action_web_session_import_count, totalCapturedMedia)
                                } else {
                                    stringResource(R.string.action_web_session_save_and_refresh)
                                },
                                style = MaterialTheme.typography.labelLarge,
                                fontWeight = FontWeight.Bold,
                            )
                        }
                    }
                }
            },
        ) { innerPadding ->
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding),
            ) {
                if (rendererCrashed) {
                    Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(24.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.Center,
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.WarningAmber,
                            contentDescription = null,
                            tint = SpotlightGold,
                            modifier = Modifier.size(44.dp),
                        )
                        Spacer(modifier = Modifier.height(12.dp))
                        Text(
                            text = stringResource(R.string.web_session_renderer_recovered_title),
                            style = MaterialTheme.typography.titleMedium,
                            color = MaterialTheme.colorScheme.onSurface,
                        )
                        Spacer(modifier = Modifier.height(6.dp))
                        Text(
                            text = stringResource(R.string.web_session_renderer_recovered_subtitle),
                            style = MaterialTheme.typography.bodySmall,
                            color = MistInk,
                        )
                        Spacer(modifier = Modifier.height(16.dp))
                        OutlinedButton(
                            onClick = {
                                rendererCrashed = false
                                webViewGeneration++
                            },
                            shape = RoundedCornerShape(14.dp),
                            border = BorderStroke(1.dp, SpotlightGold),
                            modifier = Modifier
                                .heightIn(min = 48.dp)
                                .testTag("web_session_recover_button"),
                        ) {
                            Text(
                                text = stringResource(R.string.action_retry),
                                color = SpotlightGold,
                            )
                        }
                    }
                } else {
                    val jsBridge = remember(webViewGeneration) {
                        object {
                            @JavascriptInterface
                            fun onNextData(json: String?) {
                                if (!json.isNullOrBlank() && json.length <= 1_200_000) {
                                    nextDataRef.set(json)
                                    recomputeCaptureCounters()
                                }
                            }

                            @JavascriptInterface
                            fun onNetworkChunk(payload: String?) {
                                if (payload.isNullOrBlank() || payload.length > 500_000) return
                                if (capturedChunks.size < 60) {
                                    capturedChunks.add(payload)
                                    recomputeCaptureCounters()
                                }
                            }

                            @JavascriptInterface
                            fun onMediaResource(url: String?, isVideo: Boolean, isStoryOpen: Boolean) {
                                if (url.isNullOrBlank()) return
                                if (isStoryOpen) {
                                    isStoryOverlayActive.set(true)
                                }
                                upsertSniffedMedia(
                                    rawUrl = url,
                                    explicitIsVideo = isVideo,
                                    requestHeaders = null,
                                    isStoryContext = isStoryOpen || isCurrentlyInStoryContext(),
                                )
                            }

                            @JavascriptInterface
                            fun onStoryOverlayState(isOpen: Boolean) {
                                isStoryOverlayActive.set(isOpen)
                            }

                            @JavascriptInterface
                            fun onDomSnapshot(domJson: String?, html: String?) {
                                if (!domJson.isNullOrBlank()) {
                                    domMediaJsonRef.set(domJson)
                                }
                                if (!html.isNullOrBlank()) {
                                    pageHtmlRef.set(html.take(1_200_000))
                                }
                                recomputeCaptureCounters()
                            }
                        }
                    }

                    androidx.compose.runtime.key(webViewGeneration) {
                        AndroidView(
                            modifier = Modifier.fillMaxSize(),
                            factory = { ctx ->
                                SnapchatCookieBridge.sanitizeWebViewVariationsSeed(ctx)
                                WebView(ctx).apply {
                                    layoutParams = ViewGroup.LayoutParams(
                                        ViewGroup.LayoutParams.MATCH_PARENT,
                                        ViewGroup.LayoutParams.MATCH_PARENT,
                                    )
                                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                                        runCatching {
                                            setRendererPriorityPolicy(WebView.RENDERER_PRIORITY_IMPORTANT, true)
                                        }
                                    }
                                    runCatching {
                                        SnapchatCookieBridge.applyPendingWebViewCookieClearIfNeeded(ctx)
                                        val cm = CookieManager.getInstance()
                                        cm.setAcceptCookie(true)
                                        cm.setAcceptThirdPartyCookies(this, true)
                                        SnapchatCookieBridge.markWebViewActive()
                                    }
                                    settings.apply {
                                        javaScriptEnabled = true
                                        domStorageEnabled = true
                                        databaseEnabled = true
                                        useWideViewPort = true
                                        loadWithOverviewMode = true
                                        mediaPlaybackRequiresUserGesture = false
                                        javaScriptCanOpenWindowsAutomatically = false
                                        setSupportMultipleWindows(false)
                                        setSupportZoom(true)
                                        builtInZoomControls = true
                                        displayZoomControls = false
                                        mixedContentMode = WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE
                                        // Keep the device's real Android & Chromium version so
                                        // User-Agent matches Sec-CH-UA* Client Hints (avoids HTTP 400).
                                        userAgentString = buildCompatibleWebViewUserAgent(userAgentString)
                                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                                            safeBrowsingEnabled = false
                                        }
                                    }
                                    addJavascriptInterface(jsBridge, INTERACTIVE_BRIDGE_NAME)
                                    webChromeClient = object : WebChromeClient() {
                                        override fun onProgressChanged(view: WebView?, newProgress: Int) {
                                            loadingProgress = newProgress
                                            isLoadingPage = newProgress < 100
                                        }
                                    }
                                    webViewClient = object : WebViewClient() {
                                        override fun shouldOverrideUrlLoading(
                                            view: WebView?,
                                            request: WebResourceRequest?,
                                        ): Boolean {
                                            val target = request?.url?.toString().orEmpty()
                                            return shouldBlockAppDeepLink(target)
                                        }

                                        @Deprecated("Deprecated in Java")
                                        override fun shouldOverrideUrlLoading(
                                            view: WebView?,
                                            url: String?,
                                        ): Boolean {
                                            return shouldBlockAppDeepLink(url.orEmpty())
                                        }

                                        override fun onPageStarted(view: WebView?, url: String?, favicon: Bitmap?) {
                                            super.onPageStarted(view, url, favicon)
                                            if (!url.isNullOrBlank() && url.startsWith("http", ignoreCase = true)) {
                                                if (httpError?.url != url) {
                                                    httpError = null
                                                }
                                                currentUrl = url
                                                currentUrlRef.set(url)
                                                if (isActualStoryUrl(url)) {
                                                    isStoryOverlayActive.set(true)
                                                }
                                            }
                                            isLoadingPage = true
                                            if (view != null && view !in deadWebViews && view !in destroyedWebViews) {
                                                runCatching { view.evaluateJavascript(INTERACTIVE_HOOK_JS, null) }
                                            }
                                        }

                                        override fun onPageFinished(view: WebView?, url: String?) {
                                            super.onPageFinished(view, url)
                                            if (!url.isNullOrBlank()) {
                                                currentUrl = url
                                                currentUrlRef.set(url)
                                            }
                                            isLoadingPage = false
                                            if (view != null && view !in deadWebViews && view !in destroyedWebViews) {
                                                runCatching {
                                                    view.evaluateJavascript(INTERACTIVE_HOOK_JS, null)
                                                    view.evaluateJavascript(INTERACTIVE_SNAPSHOT_JS, null)
                                                    SnapchatCookieBridge.snapshotCookiesFromWebView(context)
                                                }
                                            }
                                        }

                                        override fun onReceivedHttpError(
                                            view: WebView?,
                                            request: WebResourceRequest?,
                                            errorResponse: WebResourceResponse?,
                                        ) {
                                            super.onReceivedHttpError(view, request, errorResponse)
                                            if (request?.isForMainFrame != true) return
                                            val statusCode = errorResponse?.statusCode ?: return
                                            if (statusCode != 400 && statusCode != 431) return

                                            val failedUrl = request.url?.toString().orEmpty()
                                            val fallbackUrl = resolveHttp400FallbackUrl(failedUrl, cleanUser)
                                            if (fallbackUrl != null && autoFallbackAttemptedUrls.add(failedUrl)) {
                                                mainHandler.post {
                                                    currentUrl = fallbackUrl
                                                    currentUrlRef.set(fallbackUrl)
                                                    httpError = null
                                                    view?.loadUrl(fallbackUrl)
                                                }
                                            } else {
                                                mainHandler.post {
                                                    isLoadingPage = false
                                                    httpError = WebSessionHttpError(
                                                        url = failedUrl.ifBlank { currentUrlRef.get().orEmpty() },
                                                        statusCode = statusCode,
                                                    )
                                                }
                                            }
                                        }

                                        override fun onReceivedError(
                                            view: WebView?,
                                            request: WebResourceRequest?,
                                            error: WebResourceError?,
                                        ) {
                                            super.onReceivedError(view, request, error)
                                            if (request?.isForMainFrame != true) return
                                            val failedUrl = request.url?.toString().orEmpty()
                                            if (!failedUrl.startsWith("http", ignoreCase = true) ||
                                                error?.errorCode == ERROR_UNSUPPORTED_SCHEME
                                            ) {
                                                mainHandler.post { isLoadingPage = false }
                                            }
                                        }

                                        override fun shouldInterceptRequest(
                                            view: WebView?,
                                            request: WebResourceRequest?,
                                        ): WebResourceResponse? {
                                            val reqUrl = request?.url?.toString()
                                            if (!reqUrl.isNullOrBlank()) {
                                                upsertSniffedMedia(
                                                    rawUrl = reqUrl,
                                                    explicitIsVideo = null,
                                                    requestHeaders = request.requestHeaders,
                                                    isStoryContext = isCurrentlyInStoryContext(),
                                                )
                                            }
                                            return super.shouldInterceptRequest(view, request)
                                        }

                                        override fun onRenderProcessGone(
                                            view: WebView?,
                                            detail: RenderProcessGoneDetail?,
                                        ): Boolean {
                                            if (view != null) {
                                                deadWebViews.add(view)
                                            }
                                            rendererCrashed = true
                                            isLoadingPage = false
                                            return true
                                        }
                                    }
                                    webViewRef.value = this
                                    loadUrl(currentUrl)
                                }
                            },
                            onRelease = { wv ->
                                if (destroyedWebViews.add(wv)) {
                                    safeTeardownInteractiveWebView(wv, wv in deadWebViews, mainHandler)
                                    if (webViewRef.value === wv) {
                                        webViewRef.value = null
                                    }
                                }
                            },
                        )
                    }

                    val activeHttpError = httpError
                    if (activeHttpError != null) {
                        val altUrl = resolveAlternateRecoveryUrl(activeHttpError.url, cleanUser)
                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .background(ObsidianCanvas.copy(alpha = 0.97f))
                                .padding(24.dp)
                                .testTag("web_session_http_error_overlay"),
                            contentAlignment = Alignment.Center,
                        ) {
                            Surface(
                                shape = RoundedCornerShape(22.dp),
                                color = ObsidianCard,
                                border = BorderStroke(1.dp, SpotlightGold.copy(alpha = 0.45f)),
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Column(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(20.dp),
                                    horizontalAlignment = Alignment.CenterHorizontally,
                                    verticalArrangement = Arrangement.spacedBy(12.dp),
                                ) {
                                    Icon(
                                        imageVector = Icons.Rounded.WarningAmber,
                                        contentDescription = null,
                                        tint = SpotlightGold,
                                        modifier = Modifier.size(40.dp),
                                    )
                                    Text(
                                        text = stringResource(
                                            R.string.web_session_bad_request_title,
                                            activeHttpError.statusCode,
                                        ),
                                        style = MaterialTheme.typography.titleMedium,
                                        color = MaterialTheme.colorScheme.onSurface,
                                        fontWeight = FontWeight.Bold,
                                        textAlign = TextAlign.Center,
                                    )
                                    Text(
                                        text = stringResource(R.string.web_session_bad_request_subtitle),
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MistInk,
                                        textAlign = TextAlign.Center,
                                    )

                                    Button(
                                        onClick = {
                                            val targetAfterReset = altUrl
                                            httpError = null
                                            autoFallbackAttemptedUrls.clear()
                                            SnapchatCookieBridge.clearSession(context)
                                            onClearSession?.invoke()
                                            runCatching {
                                                val cm = CookieManager.getInstance()
                                                cm.removeAllCookies {
                                                    runCatching { cm.flush() }
                                                    mainHandler.post {
                                                        currentUrl = targetAfterReset
                                                        currentUrlRef.set(targetAfterReset)
                                                        webViewGeneration++
                                                    }
                                                }
                                            }.onFailure {
                                                currentUrl = targetAfterReset
                                                currentUrlRef.set(targetAfterReset)
                                                webViewGeneration++
                                            }
                                        },
                                        shape = RoundedCornerShape(14.dp),
                                        colors = ButtonDefaults.buttonColors(
                                            containerColor = SpotlightGold,
                                            contentColor = ObsidianCanvas,
                                        ),
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .heightIn(min = 48.dp)
                                            .testTag("web_session_clear_cookies_retry_button"),
                                    ) {
                                        Icon(
                                            imageVector = Icons.Rounded.CleaningServices,
                                            contentDescription = null,
                                            modifier = Modifier.size(18.dp),
                                        )
                                        Spacer(modifier = Modifier.width(8.dp))
                                        Text(
                                            text = stringResource(R.string.action_web_session_clear_cookies_retry),
                                            style = MaterialTheme.typography.labelLarge,
                                            fontWeight = FontWeight.Bold,
                                        )
                                    }

                                    OutlinedButton(
                                        onClick = {
                                            httpError = null
                                            autoFallbackAttemptedUrls.remove(altUrl)
                                            currentUrl = altUrl
                                            currentUrlRef.set(altUrl)
                                            webViewRef.value?.loadUrl(altUrl)
                                        },
                                        shape = RoundedCornerShape(14.dp),
                                        border = BorderStroke(1.dp, SpotlightGold.copy(alpha = 0.65f)),
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .heightIn(min = 48.dp)
                                            .testTag("web_session_try_alternate_button"),
                                    ) {
                                        Icon(
                                            imageVector = Icons.Rounded.Refresh,
                                            contentDescription = null,
                                            tint = SpotlightGold,
                                            modifier = Modifier.size(18.dp),
                                        )
                                        Spacer(modifier = Modifier.width(8.dp))
                                        Text(
                                            text = stringResource(R.string.action_web_session_try_alternate),
                                            style = MaterialTheme.typography.labelLarge,
                                            color = SpotlightGold,
                                        )
                                    }

                                    OutlinedButton(
                                        onClick = {
                                            AppUpdateManager.openUrlSafely(context, altUrl)
                                        },
                                        shape = RoundedCornerShape(14.dp),
                                        border = BorderStroke(1.dp, ObsidianOutline),
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .heightIn(min = 48.dp)
                                            .testTag("web_session_open_external_button"),
                                    ) {
                                        Icon(
                                            imageVector = Icons.AutoMirrored.Rounded.OpenInNew,
                                            contentDescription = null,
                                            tint = MistInk,
                                            modifier = Modifier.size(18.dp),
                                        )
                                        Spacer(modifier = Modifier.width(8.dp))
                                        Text(
                                            text = stringResource(R.string.action_web_session_open_external),
                                            style = MaterialTheme.typography.labelLarge,
                                            color = MistInk,
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

private fun safeTeardownInteractiveWebView(
    wv: WebView,
    rendererAlreadyDead: Boolean,
    mainHandler: Handler,
) {
    runCatching {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            runCatching {
                wv.setRendererPriorityPolicy(WebView.RENDERER_PRIORITY_WAIVED, true)
            }
        }
        if (!rendererAlreadyDead) {
            wv.stopLoading()
            wv.onPause()
        }
        wv.removeJavascriptInterface(INTERACTIVE_BRIDGE_NAME)
        wv.webChromeClient = null
        wv.webViewClient = SafeWebSessionTeardownClient
        (wv.parent as? ViewGroup)?.removeView(wv)
        wv.removeAllViews()
        mainHandler.post {
            runCatching { wv.destroy() }
        }
    }
}

private object SafeWebSessionTeardownClient : WebViewClient() {
    override fun onRenderProcessGone(view: WebView?, detail: RenderProcessGoneDetail?): Boolean = true
}

private const val INTERACTIVE_BRIDGE_NAME = "SnapInteractiveBridge"
private const val FALLBACK_MOBILE_CHROME_UA =
    "Mozilla/5.0 (Linux; Android 14; Mobile) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Mobile Safari/537.36"

/**
 * Strips WebView-only tokens (`; wv`, `Version/x.y`) while keeping the device's real Android
 * version and Chromium major version so `User-Agent` matches `Sec-CH-UA*` Client Hints sent by
 * the system WebView engine (preventing Snapchat/edge HTTP 400 Bad Request rejections).
 */
internal fun buildCompatibleWebViewUserAgent(defaultUserAgent: String?): String {
    val raw = defaultUserAgent?.trim().orEmpty()
    if (raw.isBlank()) return FALLBACK_MOBILE_CHROME_UA
    return raw
        .replace(Regex(";\\s*wv(?=\\s*[;)])", RegexOption.IGNORE_CASE), "")
        .replace(Regex("\\s*Version/\\d+(?:\\.\\d+)*", RegexOption.IGNORE_CASE), "")
        .replace(Regex("\\s{2,}"), " ")
        .trim()
}

internal fun resolveHttp400FallbackUrl(failedUrl: String, cleanUsername: String): String? {
    val lower = failedUrl.lowercase(Locale.US)
    val user = cleanUsername.trim().removePrefix("@")
    return when {
        user.isNotBlank() && lower.contains("story.snapchat.com/s/") -> "https://www.snapchat.com/@$user"
        lower.contains("web.snapchat.com") -> "https://accounts.snapchat.com/accounts/v2/login"
        else -> null
    }
}

private fun resolveAlternateRecoveryUrl(failedUrl: String, cleanUsername: String): String {
    val lower = failedUrl.lowercase(Locale.US)
    val user = cleanUsername.trim().removePrefix("@")
    if (user.isBlank()) return "https://www.snapchat.com"
    return when {
        lower.contains("story.snapchat.com") -> "https://www.snapchat.com/@$user"
        lower.contains("snapchat.com/@") -> "https://www.snapchat.com/add/$user"
        lower.contains("web.snapchat.com") -> "https://accounts.snapchat.com/accounts/v2/login"
        else -> "https://www.snapchat.com/@$user"
    }
}

private fun shouldBlockAppDeepLink(rawUrl: String): Boolean {
    if (rawUrl.isBlank()) return false
    val lower = rawUrl.trim().lowercase(Locale.US)
    if (!lower.startsWith("https://") && !lower.startsWith("http://")) {
        return true
    }
    if (lower.contains("play.google.com/store/apps") ||
        lower.contains("apps.apple.com/") ||
        lower.contains("itunes.apple.com/")
    ) {
        return true
    }
    return false
}

internal fun classifyInteractiveCdnMedia(
    rawUrl: String,
    explicitIsVideo: Boolean?,
    requestHeaders: Map<String, String>?,
): Boolean? {
    val lower = rawUrl.lowercase(Locale.US)
    val isSnapCdn = lower.contains("bolt-gcdn.sc-cdn.net") ||
        lower.contains("cf-st.sc-cdn.net/d/") ||
        lower.contains("cf-st.sc-cdn.net/p/") ||
        lower.contains("cf-media.snapchat.com")
    if (!isSnapCdn) return null

    if (lower.contains("bitmoji") ||
        lower.contains("snapcode") ||
        lower.contains("avatar") ||
        lower.contains("favicon") ||
        lower.contains("/aps/bolt/") ||
        lower.contains("/static/") ||
        lower.endsWith(".js") ||
        lower.endsWith(".css") ||
        lower.endsWith(".svg") ||
        lower.endsWith(".woff") ||
        lower.endsWith(".woff2")
    ) {
        return null
    }

    if (explicitIsVideo != null) {
        return explicitIsVideo
    }

    val secFetchDest = requestHeaders?.entries
        ?.firstOrNull { it.key.equals("Sec-Fetch-Dest", ignoreCase = true) }
        ?.value?.lowercase(Locale.US).orEmpty()
    val hasRangeHeader = requestHeaders?.keys?.any { it.equals("Range", ignoreCase = true) } == true
    val acceptHeader = requestHeaders?.entries
        ?.firstOrNull { it.key.equals("Accept", ignoreCase = true) }
        ?.value?.lowercase(Locale.US).orEmpty()

    if (secFetchDest == "video" || secFetchDest == "audio" || hasRangeHeader) {
        return true
    }
    if (secFetchDest == "image") {
        return false
    }

    val isPhotoHint = lower.contains(".400.") ||
        lower.contains(".1023.") ||
        lower.contains(".256.") ||
        lower.contains(".410.") ||
        lower.contains("_fmjpeg") ||
        lower.contains("_fmpng") ||
        lower.contains("_fmwebp") ||
        lower.endsWith(".jpg") ||
        lower.endsWith(".jpeg") ||
        lower.endsWith(".png") ||
        lower.endsWith(".webp")

    if (isPhotoHint) return false

    val isVideoHint = lower.contains("bolt-gcdn.sc-cdn.net") ||
        lower.contains(".1322.") ||
        lower.contains(".1034.") ||
        lower.contains(".27.") ||
        lower.contains("irzxsoy") ||
        lower.contains(".mp4") ||
        lower.contains(".m3u8") ||
        lower.contains(".webm") ||
        lower.contains(".mov")

    if (isVideoHint) return true

    if (acceptHeader.contains("video/")) return true
    if (acceptHeader.contains("image/") && !acceptHeader.contains("*/*")) return false

    // Modern opaque Snapchat CDN URLs (`cf-st.sc-cdn.net/d/<hash>?bo=...&uc=8`) without extension:
    // accept them as Photo by default and allow upgrade to Video if fetch/Range/<video> confirms video.
    return false
}

private fun recordInteractiveCdnUrl(
    rawUrl: String,
    explicitIsVideo: Boolean?,
    requestHeaders: Map<String, String>?,
    isStoryContext: Boolean,
    capturedAtSec: Long,
    outMap: MutableMap<String, SniffedCdnUrl>,
): Boolean {
    val classifiedVideo = classifyInteractiveCdnMedia(
        rawUrl = rawUrl,
        explicitIsVideo = explicitIsVideo,
        requestHeaders = requestHeaders,
    ) ?: return false

    synchronized(outMap) {
        val existing = outMap[rawUrl]
        if (existing == null) {
            outMap[rawUrl] = SniffedCdnUrl(
                url = rawUrl,
                isVideo = classifiedVideo,
                isFromStoryContext = isStoryContext,
                capturedAtSec = capturedAtSec,
            )
            return true
        }
        val upgradedVideo = if (explicitIsVideo != null) {
            explicitIsVideo
        } else {
            existing.isVideo || classifiedVideo
        }
        val upgradedStory = existing.isFromStoryContext || isStoryContext
        if (upgradedVideo != existing.isVideo || upgradedStory != existing.isFromStoryContext) {
            outMap[rawUrl] = existing.copy(
                isVideo = upgradedVideo,
                isFromStoryContext = upgradedStory,
                capturedAtSec = maxOf(existing.capturedAtSec, capturedAtSec),
            )
            return true
        }
    }
    return false
}

private data class SyncSnapshotPayload(
    val nextData: String?,
    val chunks: List<String>,
    val domItems: List<DomMediaEntry>,
    val html: String?,
    val isStoryOpen: Boolean,
)

private fun parseSyncSnapshotPayload(
    rawJsResult: String?,
    defaultStoryHint: Boolean,
    fallbackTimestampSec: Long,
): SyncSnapshotPayload? {
    if (rawJsResult.isNullOrBlank() || rawJsResult == "null") return null
    return runCatching {
        val decoded = when (val token = JSONTokener(rawJsResult).nextValue()) {
            is String -> token
            is JSONObject -> token.toString()
            else -> return null
        }
        if (decoded.isBlank()) return null
        val root = JSONObject(decoded)
        val isStoryOpen = root.optBoolean("isStoryOpen", defaultStoryHint)
        val nextData = root.optString("nextData").takeIf { it.isNotBlank() }
        val html = root.optString("html").takeIf { it.isNotBlank() }
        val chunks = mutableListOf<String>()
        val chunksArr = root.optJSONArray("chunks")
        if (chunksArr != null) {
            for (i in 0 until chunksArr.length()) {
                val c = chunksArr.optString(i)
                if (c.isNotBlank()) chunks.add(c)
            }
        }
        val itemsArr = root.optJSONArray("items")
        val domItems = if (itemsArr != null) {
            parseInteractiveDomArray(
                arr = itemsArr,
                defaultStoryHint = isStoryOpen || defaultStoryHint,
                fallbackTimestampSec = fallbackTimestampSec,
            )
        } else {
            emptyList()
        }
        SyncSnapshotPayload(
            nextData = nextData,
            chunks = chunks,
            domItems = domItems,
            html = html,
            isStoryOpen = isStoryOpen,
        )
    }.getOrNull()
}

private fun parseInteractiveDomJson(
    raw: String?,
    defaultStoryHint: Boolean,
    fallbackTimestampSec: Long,
): List<DomMediaEntry> {
    if (raw.isNullOrBlank()) return emptyList()
    return runCatching {
        parseInteractiveDomArray(
            arr = JSONArray(raw),
            defaultStoryHint = defaultStoryHint,
            fallbackTimestampSec = fallbackTimestampSec,
        )
    }.getOrDefault(emptyList())
}

private fun parseInteractiveDomArray(
    arr: JSONArray,
    defaultStoryHint: Boolean,
    fallbackTimestampSec: Long,
): List<DomMediaEntry> {
    val list = ArrayList<DomMediaEntry>(arr.length())
    for (i in 0 until arr.length()) {
        val obj = arr.optJSONObject(i) ?: continue
        val mediaUrl = obj.optString("url").takeIf { it.startsWith("http") } ?: continue
        val thumb = obj.optString("thumb").takeIf { it.startsWith("http") }
        val isVideo = obj.optBoolean("isVideo", false)
        val isStory = obj.optBoolean("isStory", defaultStoryHint)
        val title = obj.optString("title").takeIf { it.isNotBlank() }
        val ts = obj.optLong("capturedAtSec", 0L).takeIf { it > 0L } ?: (fallbackTimestampSec + i)
        list.add(
            DomMediaEntry(
                mediaUrl = mediaUrl,
                thumbnailUrl = thumb,
                isVideo = isVideo,
                title = title,
                isStoryHint = isStory,
                capturedAtSec = ts,
            )
        )
    }
    return list
}

private const val INTERACTIVE_HOOK_JS = """
    (function() {
      try {
        if (window.__snapInteractiveHooked) return;
        window.__snapInteractiveHooked = true;
        var B = window.$INTERACTIVE_BRIDGE_NAME;
        if (!B) return;

        var isSnapMediaUrl = function(u) {
          if (!u || typeof u !== 'string') return false;
          var l = u.toLowerCase();
          if (l.indexOf('bitmoji') !== -1 || l.indexOf('snapcode') !== -1 || l.indexOf('avatar') !== -1 || l.indexOf('/aps/bolt/') !== -1) return false;
          return l.indexOf('bolt-gcdn.sc-cdn.net') !== -1 ||
                 l.indexOf('cf-st.sc-cdn.net/d/') !== -1 ||
                 l.indexOf('cf-st.sc-cdn.net/p/') !== -1 ||
                 l.indexOf('cf-media.snapchat.com') !== -1;
        };

        var detectStoryOverlay = function() {
          try {
            var href = (location.href || '').toLowerCase();
            if (href.indexOf('story.snapchat.com') !== -1 || href.indexOf('/story') !== -1 || href.indexOf('/stories/') !== -1 || href.indexOf('/p/') !== -1) {
              return true;
            }
            var modal = document.querySelector('[role="dialog"] video, [role="dialog"] img[src*="sc-cdn.net"], [class*="StoryPlayer" i], [class*="story-player" i], [data-testid*="story-player" i], [data-testid*="storyPlayer" i]');
            if (modal) return true;
            var videos = document.querySelectorAll('video');
            for (var i = 0; i < videos.length; i++) {
              var r = videos[i].getBoundingClientRect();
              if (r && r.height >= window.innerHeight * 0.55) return true;
            }
          } catch (e) {}
          return false;
        };

        var lastStoryState = null;
        var syncStoryState = function() {
          var open = detectStoryOverlay();
          if (open !== lastStoryState) {
            lastStoryState = open;
            try { B.onStoryOverlayState(open); } catch (e) {}
          }
          return open;
        };
        syncStoryState();

        try {
          var mo = new MutationObserver(function() { syncStoryState(); });
          if (document.documentElement) {
            mo.observe(document.documentElement, { childList: true, subtree: true });
          }
        } catch (e) {}

        document.addEventListener('click', function(ev) {
          try {
            var t = ev.target;
            if (t && t.closest && (t.closest('[data-testid*="story" i]') || t.closest('[aria-label*="Story" i]') || t.closest('[aria-label*="قصة"]') || t.closest('[class*="StoryRing" i]'))) {
              B.onStoryOverlayState(true);
            }
            setTimeout(syncStoryState, 350);
          } catch (e) {}
        }, true);

        var isInteresting = function(text) {
          if (!text || text.length < 40) return false;
          return text.indexOf('snapList') !== -1 ||
                 text.indexOf('snapUrls') !== -1 ||
                 text.indexOf('publicStory') !== -1 ||
                 text.indexOf('curatedHighlights') !== -1 ||
                 text.indexOf('spotlightHighlights') !== -1 ||
                 text.indexOf('mediaUrl') !== -1 ||
                 text.indexOf('bolt-gcdn.sc-cdn.net') !== -1 ||
                 text.indexOf('cf-st.sc-cdn.net/d/') !== -1;
        };

        if (window.fetch) {
          var origFetch = window.fetch;
          window.fetch = function() {
            var reqUrl = '';
            try {
              reqUrl = typeof arguments[0] === 'string' ? arguments[0] : (arguments[0] && arguments[0].url ? arguments[0].url : '');
            } catch (e) {}
            var p = origFetch.apply(this, arguments);
            try {
              p.then(function(resp) {
                try {
                  var finalUrl = (resp && resp.url) ? resp.url : reqUrl;
                  var ct = (resp && resp.headers && resp.headers.get) ? (resp.headers.get('content-type') || '').toLowerCase() : '';
                  if (isSnapMediaUrl(finalUrl)) {
                    if (ct.indexOf('video/') !== -1 || ct.indexOf('mpegurl') !== -1) {
                      B.onMediaResource(finalUrl, true, detectStoryOverlay());
                      return;
                    }
                    if (ct.indexOf('image/') !== -1) {
                      B.onMediaResource(finalUrl, false, detectStoryOverlay());
                      return;
                    }
                  }
                  if (ct.indexOf('video/') === -1 && ct.indexOf('image/') === -1 && ct.indexOf('audio/') === -1) {
                    resp.clone().text().then(function(txt) {
                      if (isInteresting(txt)) B.onNetworkChunk(txt);
                    }).catch(function(){});
                  }
                } catch (e) {}
              }).catch(function(){});
            } catch (e) {}
            return p;
          };
        }

        if (window.XMLHttpRequest) {
          var origOpen = XMLHttpRequest.prototype.open;
          XMLHttpRequest.prototype.open = function(method, url) {
            try { this.__snapUrl = url; } catch (e) {}
            return origOpen.apply(this, arguments);
          };
          var origSend = XMLHttpRequest.prototype.send;
          XMLHttpRequest.prototype.send = function() {
            try {
              this.addEventListener('load', function() {
                try {
                  var finalUrl = this.responseURL || this.__snapUrl || '';
                  var ct = (this.getResponseHeader && this.getResponseHeader('content-type')) ? this.getResponseHeader('content-type').toLowerCase() : '';
                  if (isSnapMediaUrl(finalUrl)) {
                    if (ct.indexOf('video/') !== -1) {
                      B.onMediaResource(finalUrl, true, detectStoryOverlay());
                      return;
                    }
                    if (ct.indexOf('image/') !== -1) {
                      B.onMediaResource(finalUrl, false, detectStoryOverlay());
                      return;
                    }
                  }
                  if (typeof this.responseText === 'string' && isInteresting(this.responseText)) {
                    B.onNetworkChunk(this.responseText);
                  }
                } catch (e) {}
              });
            } catch (e) {}
            return origSend.apply(this, arguments);
          };
        }

        // Recover any already-fetched Snapchat CDN resources from browser performance timeline
        try {
          if (window.performance && performance.getEntriesByType) {
            var entries = performance.getEntriesByType('resource') || [];
            var storyNow = detectStoryOverlay();
            for (var k = 0; k < entries.length; k++) {
              var name = entries[k] && entries[k].name;
              if (isSnapMediaUrl(name)) {
                var initType = (entries[k].initiatorType || '').toLowerCase();
                var isVid = initType === 'video' || name.toLowerCase().indexOf('bolt-gcdn.sc-cdn.net') !== -1 || name.toLowerCase().indexOf('.1322.') !== -1 || name.toLowerCase().indexOf('.1034.') !== -1 || name.toLowerCase().indexOf('.mp4') !== -1;
                B.onMediaResource(name, isVid, storyNow);
              }
            }
          }
        } catch (e) {}
      } catch (e) {}
    })();
"""

private const val INTERACTIVE_SNAPSHOT_JS = """
    (function() {
      try {
        var B = window.$INTERACTIVE_BRIDGE_NAME;
        var nextData = '';
        var nextEl = document.getElementById('__NEXT_DATA__');
        if (nextEl && nextEl.textContent) {
          nextData = nextEl.textContent;
          if (B) try { B.onNextData(nextData); } catch (e) {}
        } else if (window.__NEXT_DATA__) {
          nextData = JSON.stringify(window.__NEXT_DATA__);
          if (B) try { B.onNextData(nextData); } catch (e) {}
        }

        var chunks = [];
        if (Array.isArray(self.__next_f)) {
          for (var i = 0; i < self.__next_f.length; i++) {
            try {
              var entry = self.__next_f[i];
              var txt = typeof entry === 'string' ? entry : JSON.stringify(entry);
              if (txt && txt.length < 400000 && (txt.indexOf('snapList') !== -1 || txt.indexOf('snapUrls') !== -1 || txt.indexOf('bolt-gcdn') !== -1 || txt.indexOf('cf-st.sc-cdn.net/d/') !== -1)) {
                chunks.push(txt);
                if (B) try { B.onNetworkChunk(txt); } catch (e) {}
              }
            } catch (e) {}
          }
        }

        var href = (location.href || '').toLowerCase();
        var isStoryOpen = href.indexOf('story.snapchat.com') !== -1 ||
                          href.indexOf('/story') !== -1 ||
                          href.indexOf('/stories/') !== -1 ||
                          href.indexOf('/p/') !== -1 ||
                          !!document.querySelector('[role="dialog"] video, [role="dialog"] img[src*="sc-cdn.net"], [class*="StoryPlayer" i], [class*="story-player" i], [data-testid*="story-player" i]');

        var items = [];
        var seen = {};
        var nowSec = Math.floor(Date.now() / 1000);
        var seq = 0;
        var pushItem = function(url, thumb, isVideo, isStory, title) {
          if (!url || typeof url !== 'string' || seen[url]) return;
          var l = url.toLowerCase();
          if (l.indexOf('sc-cdn.net') === -1 && l.indexOf('cf-media.snapchat.com') === -1) return;
          if (l.indexOf('bitmoji') !== -1 || l.indexOf('snapcode') !== -1 || l.indexOf('avatar') !== -1 || l.indexOf('/aps/bolt/') !== -1) return;
          seen[url] = true;
          items.push({
            url: url,
            thumb: thumb || '',
            isVideo: !!isVideo,
            isStory: !!isStory,
            title: title || '',
            capturedAtSec: nowSec + (seq++)
          });
        };

        var isNodeInStory = function(el) {
          if (isStoryOpen) return true;
          if (!el || !el.closest) return false;
          return !!(el.closest('[role="dialog"]') || el.closest('[data-testid*="story" i]') || el.closest('[class*="StoryPlayer" i]') || el.closest('[class*="story-player" i]'));
        };

        var videos = document.querySelectorAll('video');
        for (var vIdx = 0; vIdx < videos.length; vIdx++) {
          var v = videos[vIdx];
          var src = v.currentSrc || v.src || (v.querySelector('source') ? v.querySelector('source').src : '');
          var vInStory = isNodeInStory(v);
          if (vInStory) isStoryOpen = true;
          pushItem(src, v.poster || '', true, vInStory, '');
        }

        var imgs = document.querySelectorAll('img');
        for (var j = 0; j < imgs.length; j++) {
          var img = imgs[j];
          var u = img.currentSrc || img.src || '';
          if (u.indexOf('/d/') !== -1 || u.indexOf('/p/') !== -1) {
            var rect = img.getBoundingClientRect ? img.getBoundingClientRect() : null;
            if (rect && rect.width > 0 && rect.width < 48 && rect.height < 48) continue;
            pushItem(u, u, false, isNodeInStory(img), img.alt || '');
          }
        }

        // Also scan elements with CSS background-image pointing to Snapchat CDN
        var styled = document.querySelectorAll('[style*="sc-cdn.net"]');
        for (var sIdx = 0; sIdx < styled.length; sIdx++) {
          var st = styled[sIdx].getAttribute('style') || '';
          var m = st.match(/url\(["']?(https:\/\/[^"')]+sc-cdn\.net[^"')]+)["']?\)/i);
          if (m && m[1]) {
            pushItem(m[1], m[1], false, isNodeInStory(styled[sIdx]), '');
          }
        }

        var html = document.documentElement ? document.documentElement.outerHTML : '';
        if (html.length > 250000) html = html.substring(0, 250000);
        if (B) {
          try { B.onDomSnapshot(JSON.stringify(items), html); } catch (e) {}
        }

        // Omit html here since onDomSnapshot already delivered it, avoiding doubled IPC payloads.
        return JSON.stringify({
          nextData: nextData,
          chunks: chunks.slice(0, 20),
          items: items,
          html: '',
          isStoryOpen: isStoryOpen
        });
      } catch (e) {
        return '';
      }
    })();
"""
