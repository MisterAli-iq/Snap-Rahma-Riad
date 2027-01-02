package com.example.data

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.View
import android.view.ViewGroup
import android.webkit.CookieManager
import android.webkit.JavascriptInterface
import android.webkit.RenderProcessGoneDetail
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONArray
import java.io.ByteArrayInputStream
import java.io.IOException
import java.util.Collections
import java.util.Locale
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicReference

/**
 * On-demand, crash-proof Chromium WebView extractor used ONLY when explicitly requested by the user
 * (or as a last-resort fallback for `/t/...` share links that return a JS-only shell over HTTP).
 *
 * Hardened against renderer crashes (`aw_browser_terminator` code -1):
 * - Never runs automatically on cold start.
 * - Overrides `onRenderProcessGone` (returning `true`) with a cooldown circuit-breaker so a dying
 *   renderer never crashes the app or spawns back-to-back failing renderers.
 * - Uses `LAYER_TYPE_SOFTWARE`, `setWillNotDraw(true)`, `RENDERER_PRIORITY_IMPORTANT`, and
 *   `mediaPlaybackRequiresUserGesture = true`.
 * - Sniffs `sc-cdn.net` media URLs in `shouldInterceptRequest` and then short-circuits heavy
 *   binary media/images/CSS/fonts/analytics so the renderer uses minimal RAM and never invokes
 *   video decoders.
 * - Cleanly stops and destroys the WebView without queueing an extra `about:blank` navigation.
 */
internal object SnapchatWebStoryExtractor {

    private const val BRIDGE_NAME = "SnapStoryExtractorBridge"
    private const val ROUTE_TIMEOUT_MS = 7_500L
    private const val RENDERER_CRASH_COOLDOWN_MS = 60_000L
    private const val MAX_CHUNKS = 40
    private const val MAX_CHUNK_LENGTH = 500_000
    private const val MAX_HTML_LENGTH = 250_000

    private val mainHandler = Handler(Looper.getMainLooper())
    private val lastRendererCrashElapsedMs = AtomicLong(0L)

    private fun isRunningInUnitTest(): Boolean {
        val fingerprint = Build.FINGERPRINT.orEmpty().lowercase(Locale.US)
        val model = Build.MODEL.orEmpty().lowercase(Locale.US)
        return fingerprint.contains("robolectric") || model.contains("robolectric")
    }

    private fun isInRendererCrashCooldown(): Boolean {
        val lastCrash = lastRendererCrashElapsedMs.get()
        if (lastCrash == 0L) return false
        return (SystemClock.elapsedRealtime() - lastCrash) < RENDERER_CRASH_COOLDOWN_MS
    }

    suspend fun extractActiveStories(
        context: Context,
        username: String,
        repository: SnapchatStoryRepository,
    ): Result<StoriesPayload> {
        val cleanUser = username.trim().removePrefix("@").lowercase(Locale.US)
            .ifBlank { ArtistProfile.RAHMA_USERNAME }

        val routes = listOf(
            "https://www.snapchat.com/@$cleanUser" to false,
            "https://story.snapchat.com/s/$cleanUser" to true,
        )
        return extractFromRoutes(
            context = context,
            routes = routes,
            usernameHint = cleanUser,
            repository = repository,
            stopOnAnyMedia = false,
        )
    }

    /**
     * Runs real Chromium WebView hydration for arbitrary Snapchat share/story URLs
     * (such as `https://snapchat.com/t/Wq5Zpt8A`, `story.snapchat.com/p/...`, `/@user/story`)
     * when anonymous HTTP requests receive only a JS shell.
     */
    suspend fun extractFromUrls(
        context: Context,
        urls: List<String>,
        usernameHint: String = ArtistProfile.RAHMA_USERNAME,
        repository: SnapchatStoryRepository,
    ): Result<StoriesPayload> {
        val routes = urls
            .map { it.trim() }
            .filter { it.startsWith("http", ignoreCase = true) }
            .distinct()
            .take(2)
            .map { url -> url to SnapchatLinkParser.isStoryLikeUrl(url) }

        if (routes.isEmpty()) {
            return Result.failure(IOException("لا يوجد رابط صالح لاستخراج المحتوى"))
        }

        val cleanUser = usernameHint.trim().removePrefix("@").lowercase(Locale.US)
            .ifBlank { ArtistProfile.RAHMA_USERNAME }

        return extractFromRoutes(
            context = context,
            routes = routes,
            usernameHint = cleanUser,
            repository = repository,
            stopOnAnyMedia = true,
        )
    }

    private suspend fun extractFromRoutes(
        context: Context,
        routes: List<Pair<String, Boolean>>,
        usernameHint: String,
        repository: SnapchatStoryRepository,
        stopOnAnyMedia: Boolean,
    ): Result<StoriesPayload> {
        if (isRunningInUnitTest()) {
            return Result.failure(IllegalStateException("WebView extractor skipped in unit tests"))
        }
        if (isInRendererCrashCooldown()) {
            return Result.failure(IOException("محرك المتصفح في وضع الحماية مؤقتاً"))
        }

        var bestPayload: StoriesPayload? = null
        var lastError: Throwable? = null

        routes.forEachIndexed { idx, (url, isDedicatedStoryPage) ->
            if (isInRendererCrashCooldown()) return@forEachIndexed
            if (idx > 0) {
                delay(200L)
            }

            val routeResult = runCatching {
                extractSingleRoute(
                    context = context,
                    url = url,
                    username = usernameHint,
                    isDedicatedStoryPage = isDedicatedStoryPage,
                    repository = repository,
                )
            }
            routeResult.fold(
                onSuccess = { payload ->
                    if (payload != null) {
                        bestPayload = mergePayloads(bestPayload, payload)
                        val current = bestPayload!!
                        val hasEnough = if (stopOnAnyMedia) {
                            current.stories.isNotEmpty() || current.pinnedStories.isNotEmpty() || current.posts.isNotEmpty()
                        } else {
                            current.stories.isNotEmpty()
                        }
                        if (hasEnough) {
                            return Result.success(current)
                        }
                    }
                },
                onFailure = { err -> lastError = err },
            )
        }

        val finalPayload = bestPayload
        return if (finalPayload != null &&
            (finalPayload.stories.isNotEmpty() || finalPayload.pinnedStories.isNotEmpty() || finalPayload.posts.isNotEmpty())
        ) {
            Result.success(finalPayload)
        } else {
            Result.failure(lastError ?: IOException("لم يتم العثور على قصص نشطة حالياً"))
        }
    }

    @SuppressLint("SetJavaScriptEnabled")
    private suspend fun extractSingleRoute(
        context: Context,
        url: String,
        username: String,
        isDedicatedStoryPage: Boolean,
        repository: SnapchatStoryRepository,
    ): StoriesPayload? {
        val nextDataRef = AtomicReference<String?>(null)
        val pageHtmlRef = AtomicReference<String?>(null)
        val domMediaJsonRef = AtomicReference<String?>(null)
        val capturedChunks = Collections.synchronizedList(mutableListOf<String>())
        val sniffedUrls = Collections.synchronizedList(mutableListOf<SniffedCdnUrl>())
        val sniffedSeen = Collections.synchronizedSet(HashSet<String>())
        val storyPlayerTriggered = AtomicBoolean(isDedicatedStoryPage)
        val rendererDied = AtomicBoolean(false)
        val pageLoadedSignal = CompletableDeferred<Unit>()
        val storyChunkSignal = CompletableDeferred<Unit>()
        val finalSnapshotSignal = CompletableDeferred<Unit>()

        val jsBridge = object {
            @JavascriptInterface
            fun onNextData(json: String?) {
                if (!json.isNullOrBlank() && json.length <= MAX_CHUNK_LENGTH) {
                    nextDataRef.compareAndSet(null, json)
                    if (containsActiveStorySignal(json)) {
                        storyChunkSignal.complete(Unit)
                    }
                }
            }

            @JavascriptInterface
            fun onNetworkChunk(payload: String?) {
                if (payload.isNullOrBlank() || payload.length > MAX_CHUNK_LENGTH) return
                if (capturedChunks.size < MAX_CHUNKS) {
                    capturedChunks.add(payload)
                }
                if (containsActiveStorySignal(payload)) {
                    storyChunkSignal.complete(Unit)
                }
            }

            @JavascriptInterface
            fun onStoryRingClicked() {
                storyPlayerTriggered.set(true)
            }

            @JavascriptInterface
            fun onDomSnapshot(domJson: String?, html: String?) {
                if (!domJson.isNullOrBlank()) {
                    domMediaJsonRef.set(domJson)
                }
                if (!html.isNullOrBlank()) {
                    pageHtmlRef.set(html.take(MAX_HTML_LENGTH))
                }
                finalSnapshotSignal.complete(Unit)
            }
        }

        var webView: WebView? = null
        try {
            webView = withContext(Dispatchers.Main.immediate) {
                SnapchatCookieBridge.sanitizeWebViewVariationsSeed(context)
                val wv = WebView(context.applicationContext)
                // Prevent GPU/EGL surface crash & LMK SIGKILL (code -1) on off-screen WebView
                wv.setLayerType(View.LAYER_TYPE_SOFTWARE, null)
                wv.setWillNotDraw(true)
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    runCatching {
                        wv.setRendererPriorityPolicy(WebView.RENDERER_PRIORITY_IMPORTANT, true)
                    }
                }

                runCatching {
                    SnapchatCookieBridge.applyPendingWebViewCookieClearIfNeeded(context)
                    val cm = CookieManager.getInstance()
                    cm.setAcceptCookie(true)
                    cm.setAcceptThirdPartyCookies(wv, true)
                    SnapchatCookieBridge.markWebViewActive()
                }
                wv.settings.apply {
                    javaScriptEnabled = true
                    domStorageEnabled = true
                    loadsImagesAutomatically = false
                    blockNetworkImage = true
                    mediaPlaybackRequiresUserGesture = true
                    javaScriptCanOpenWindowsAutomatically = false
                    setSupportMultipleWindows(false)
                    mixedContentMode = WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE
                    // Match device's real Android/Chromium version to prevent HTTP 400 and heavy desktop bundles.
                    userAgentString = com.example.ui.buildCompatibleWebViewUserAgent(userAgentString)
                    cacheMode = WebSettings.LOAD_NO_CACHE
                    setSupportZoom(false)
                    builtInZoomControls = false
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                        safeBrowsingEnabled = false
                    }
                }
                wv.addJavascriptInterface(jsBridge, BRIDGE_NAME)
                wv.webViewClient = object : WebViewClient() {
                    override fun shouldOverrideUrlLoading(
                        view: WebView?,
                        request: WebResourceRequest?,
                    ): Boolean {
                        val target = request?.url?.toString().orEmpty().lowercase(Locale.US)
                        return !target.startsWith("https://") && !target.startsWith("http://") ||
                            target.contains("play.google.com/store/apps") ||
                            target.contains("apps.apple.com/")
                    }

                    @Deprecated("Deprecated in Java")
                    override fun shouldOverrideUrlLoading(
                        view: WebView?,
                        url: String?,
                    ): Boolean {
                        val target = url.orEmpty().lowercase(Locale.US)
                        return !target.startsWith("https://") && !target.startsWith("http://") ||
                            target.contains("play.google.com/store/apps") ||
                            target.contains("apps.apple.com/")
                    }

                    override fun onPageStarted(view: WebView?, startedUrl: String?, favicon: Bitmap?) {
                        super.onPageStarted(view, startedUrl, favicon)
                        if (!rendererDied.get()) {
                            runCatching { view?.evaluateJavascript(NETWORK_HOOK_JS, null) }
                        }
                    }

                    override fun onPageFinished(view: WebView?, finishedUrl: String?) {
                        super.onPageFinished(view, finishedUrl)
                        if (!rendererDied.get()) {
                            runCatching { view?.evaluateJavascript(NETWORK_HOOK_JS, null) }
                        }
                        pageLoadedSignal.complete(Unit)
                    }

                    override fun shouldInterceptRequest(
                        view: WebView?,
                        request: WebResourceRequest?,
                    ): WebResourceResponse? {
                        val reqUrl = request?.url?.toString() ?: return null
                        recordSniffedCdnIfMedia(
                            rawUrl = reqUrl,
                            requestHeaders = request.requestHeaders,
                            isStoryContext = storyPlayerTriggered.get(),
                            seen = sniffedSeen,
                            out = sniffedUrls,
                        )
                        // Block heavy binary media, images, CSS, fonts, and third-party trackers
                        // so Chromium never decodes video/images or exhausts renderer RAM.
                        if (shouldBlockHeavyResource(reqUrl)) {
                            return emptyOkResponse()
                        }
                        return super.shouldInterceptRequest(view, request)
                    }

                    override fun onRenderProcessGone(
                        view: WebView?,
                        detail: RenderProcessGoneDetail?,
                    ): Boolean {
                        rendererDied.set(true)
                        lastRendererCrashElapsedMs.set(SystemClock.elapsedRealtime())
                        pageLoadedSignal.complete(Unit)
                        storyChunkSignal.complete(Unit)
                        finalSnapshotSignal.complete(Unit)
                        return true
                    }
                }
                wv.loadUrl(url)
                wv
            }

            withTimeoutOrNull(ROUTE_TIMEOUT_MS) {
                withTimeoutOrNull(3_800L) { pageLoadedSignal.await() }
                if (rendererDied.get()) return@withTimeoutOrNull

                withTimeoutOrNull(1_200L) { storyChunkSignal.await() }
                if (rendererDied.get()) return@withTimeoutOrNull

                withContext(Dispatchers.Main.immediate) {
                    if (!rendererDied.get()) {
                        runCatching { webView?.evaluateJavascript(HYDRATE_AND_TRIGGER_STORY_JS, null) }
                    }
                }

                if (!rendererDied.get()) {
                    if (!storyChunkSignal.isCompleted) {
                        withTimeoutOrNull(1_800L) { storyChunkSignal.await() }
                    } else {
                        delay(300L)
                    }
                }

                if (!rendererDied.get()) {
                    withContext(Dispatchers.Main.immediate) {
                        runCatching { webView?.evaluateJavascript(DOM_SNAPSHOT_JS, null) }
                    }
                    withTimeoutOrNull(1_000L) { finalSnapshotSignal.await() }
                }
            }

            SnapchatCookieBridge.snapshotCookiesFromWebView(context)
        } finally {
            val toDestroy = webView
            if (toDestroy != null) {
                val isDead = rendererDied.get()
                withContext(NonCancellable + Dispatchers.Main.immediate) {
                    runCatching {
                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                            runCatching {
                                toDestroy.setRendererPriorityPolicy(WebView.RENDERER_PRIORITY_WAIVED, true)
                            }
                        }
                        if (!isDead) {
                            toDestroy.stopLoading()
                            toDestroy.onPause()
                        }
                        toDestroy.removeJavascriptInterface(BRIDGE_NAME)
                        toDestroy.webChromeClient = null
                        // Keep a crash-safe WebViewClient during teardown; never loadUrl("about:blank") right before destroy()
                        toDestroy.webViewClient = SafeTeardownWebViewClient
                        (toDestroy.parent as? ViewGroup)?.removeView(toDestroy)
                        toDestroy.removeAllViews()
                        // Defer native destroy onto next main looper turn so pending renderer IPC finishes cleanly
                        mainHandler.post {
                            runCatching { toDestroy.destroy() }
                        }
                    }
                }
            }
        }

        val chunksSnapshot = synchronized(capturedChunks) { capturedChunks.toList() }
        val sniffedSnapshot = synchronized(sniffedUrls) { sniffedUrls.toList() }
        val domEntries = parseDomMediaJson(domMediaJsonRef.get(), isDedicatedStoryPage || storyPlayerTriggered.get())

        val hasAnySignal = !nextDataRef.get().isNullOrBlank() ||
            chunksSnapshot.isNotEmpty() ||
            domEntries.isNotEmpty() ||
            sniffedSnapshot.isNotEmpty() ||
            !pageHtmlRef.get().isNullOrBlank()

        if (!hasAnySignal) return null

        return withContext(Dispatchers.Default) {
            repository.parseLiveBrowserCapture(
                nextDataJson = nextDataRef.get(),
                capturedChunks = chunksSnapshot,
                domMedia = domEntries,
                sniffedMediaUrls = sniffedSnapshot,
                pageHtml = pageHtmlRef.get(),
                targetUsername = username,
                isDedicatedStoryPage = isDedicatedStoryPage,
            )
        }
    }

    private object SafeTeardownWebViewClient : WebViewClient() {
        override fun onRenderProcessGone(
            view: WebView?,
            detail: RenderProcessGoneDetail?,
        ): Boolean = true
    }

    private fun emptyOkResponse(): WebResourceResponse =
        WebResourceResponse("text/plain", "utf-8", ByteArrayInputStream(ByteArray(0)))

    private fun shouldBlockHeavyResource(rawUrl: String): Boolean {
        val lower = rawUrl.lowercase(Locale.US)
        val path = lower.substringBefore('?').substringBefore('#')
        if (lower.contains("bolt-gcdn.sc-cdn.net") ||
            lower.contains("cf-st.sc-cdn.net") ||
            lower.contains("cf-media.snapchat.com") ||
            lower.contains("images.bitmoji.com") ||
            lower.contains("sdk.bitmoji.com")
        ) {
            return true
        }
        if (lower.contains("google-analytics.com") ||
            lower.contains("googletagmanager.com") ||
            lower.contains("doubleclick.net") ||
            lower.contains("sentry.io") ||
            lower.contains("datadoghq.com") ||
            lower.contains("facebook.net") ||
            lower.contains("tiktok.com") ||
            lower.contains("fonts.googleapis.com") ||
            lower.contains("fonts.gstatic.com")
        ) {
            return true
        }
        return path.endsWith(".mp4") ||
            path.endsWith(".m3u8") ||
            path.endsWith(".ts") ||
            path.endsWith(".webm") ||
            path.endsWith(".mov") ||
            path.endsWith(".mp3") ||
            path.endsWith(".aac") ||
            path.endsWith(".jpg") ||
            path.endsWith(".jpeg") ||
            path.endsWith(".png") ||
            path.endsWith(".webp") ||
            path.endsWith(".gif") ||
            path.endsWith(".svg") ||
            path.endsWith(".ico") ||
            path.endsWith(".css") ||
            path.endsWith(".woff") ||
            path.endsWith(".woff2") ||
            path.endsWith(".ttf") ||
            path.endsWith(".otf") ||
            path.endsWith(".wasm") ||
            path.endsWith(".map")
    }

    private fun containsActiveStorySignal(text: String): Boolean {
        return text.contains("\"snapList\"", ignoreCase = false) &&
            (text.contains("\"story\"", ignoreCase = false) ||
                text.contains("\"publicStory\"", ignoreCase = false) ||
                text.contains("\"publicProfileStory\"", ignoreCase = false) ||
                text.contains("bolt-gcdn.sc-cdn.net", ignoreCase = true) ||
                text.contains("cf-st.sc-cdn.net/d/", ignoreCase = true))
    }

    private fun recordSniffedCdnIfMedia(
        rawUrl: String,
        requestHeaders: Map<String, String>?,
        isStoryContext: Boolean,
        seen: MutableSet<String>,
        out: MutableList<SniffedCdnUrl>,
    ) {
        val lower = rawUrl.lowercase(Locale.US)
        val isSnapCdn = lower.contains("bolt-gcdn.sc-cdn.net") ||
            lower.contains("cf-st.sc-cdn.net/d/") ||
            lower.contains("cf-st.sc-cdn.net/p/") ||
            lower.contains("cf-media.snapchat.com")
        if (!isSnapCdn) return
        if (lower.contains("bitmoji") ||
            lower.contains("snapcode") ||
            lower.contains("avatar") ||
            lower.contains("favicon") ||
            lower.contains("/aps/bolt/") ||
            lower.endsWith(".js") ||
            lower.endsWith(".css") ||
            lower.endsWith(".svg")
        ) return

        val secFetchDest = requestHeaders?.entries
            ?.firstOrNull { it.key.equals("Sec-Fetch-Dest", ignoreCase = true) }
            ?.value?.lowercase(Locale.US).orEmpty()
        val hasRange = requestHeaders?.keys?.any { it.equals("Range", ignoreCase = true) } == true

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

        val isVideoHint = !isPhotoHint && (
            secFetchDest == "video" ||
                hasRange ||
                lower.contains("bolt-gcdn.sc-cdn.net") ||
                lower.contains(".1322.") ||
                lower.contains(".1034.") ||
                lower.contains(".27.") ||
                lower.contains("irzxsoy") ||
                lower.contains(".mp4") ||
                lower.contains(".m3u8")
            )

        val isVideo = when {
            secFetchDest == "video" || hasRange -> true
            secFetchDest == "image" -> false
            isPhotoHint -> false
            else -> isVideoHint
        }

        if (seen.add(rawUrl)) {
            out.add(
                SniffedCdnUrl(
                    url = rawUrl,
                    isVideo = isVideo,
                    isFromStoryContext = isStoryContext,
                    capturedAtSec = System.currentTimeMillis() / 1000L,
                )
            )
        }
    }

    private fun parseDomMediaJson(raw: String?, defaultStoryHint: Boolean): List<DomMediaEntry> {
        if (raw.isNullOrBlank()) return emptyList()
        return runCatching {
            val arr = JSONArray(raw)
            val list = ArrayList<DomMediaEntry>(arr.length())
            for (i in 0 until arr.length()) {
                val obj = arr.optJSONObject(i) ?: continue
                val mediaUrl = obj.optString("url").takeIf { it.startsWith("http") } ?: continue
                val thumb = obj.optString("thumb").takeIf { it.startsWith("http") }
                val isVideo = obj.optBoolean("isVideo", false)
                val isStory = obj.optBoolean("isStory", defaultStoryHint)
                val title = obj.optString("title").takeIf { it.isNotBlank() }
                list.add(
                    DomMediaEntry(
                        mediaUrl = mediaUrl,
                        thumbnailUrl = thumb,
                        isVideo = isVideo,
                        title = title,
                        isStoryHint = isStory,
                    )
                )
            }
            list
        }.getOrDefault(emptyList())
    }

    private fun mergePayloads(existing: StoriesPayload?, incoming: StoriesPayload): StoriesPayload {
        if (existing == null) return incoming
        val activeMap = LinkedHashMap<String, StoryItem>()
        existing.stories.forEach { activeMap[it.mediaUrl] = it }
        incoming.stories.forEach { activeMap.putIfAbsent(it.mediaUrl, it) }
        val activeUrls = activeMap.keys

        val pinnedMap = LinkedHashMap<String, StoryItem>()
        existing.pinnedStories.forEach { if (it.mediaUrl !in activeUrls) pinnedMap[it.mediaUrl] = it }
        incoming.pinnedStories.forEach { if (it.mediaUrl !in activeUrls) pinnedMap.putIfAbsent(it.mediaUrl, it) }
        val allStoryUrls = activeUrls + pinnedMap.keys

        val postMap = LinkedHashMap<String, StoryItem>()
        existing.posts.forEach { if (it.mediaUrl !in allStoryUrls) postMap[it.mediaUrl] = it }
        incoming.posts.forEach { if (it.mediaUrl !in allStoryUrls) postMap.putIfAbsent(it.mediaUrl, it) }

        return StoriesPayload(
            profile = if (incoming.profile.avatarUrl != null) incoming.profile else existing.profile,
            stories = activeMap.values.toList(),
            pinnedStories = pinnedMap.values.toList(),
            posts = postMap.values.toList(),
        )
    }

    private const val NETWORK_HOOK_JS = """
        (function() {
          try {
            if (window.__snapExtractorHooked) return;
            window.__snapExtractorHooked = true;
            var B = window.$BRIDGE_NAME;
            if (!B) return;

            var isInteresting = function(text) {
              if (!text || text.length < 40) return false;
              return text.indexOf('snapList') !== -1 ||
                     text.indexOf('snapUrls') !== -1 ||
                     text.indexOf('publicStory') !== -1 ||
                     text.indexOf('bolt-gcdn.sc-cdn.net') !== -1 ||
                     text.indexOf('cf-st.sc-cdn.net/d/') !== -1;
            };

            if (window.fetch) {
              var origFetch = window.fetch;
              window.fetch = function() {
                var p = origFetch.apply(this, arguments);
                try {
                  p.then(function(resp) {
                    try {
                      var clone = resp.clone();
                      clone.text().then(function(txt) {
                        if (isInteresting(txt)) {
                          B.onNetworkChunk(txt);
                        }
                      }).catch(function(){});
                    } catch (e) {}
                  }).catch(function(){});
                } catch (e) {}
                return p;
              };
            }

            if (window.XMLHttpRequest) {
              var origSend = XMLHttpRequest.prototype.send;
              XMLHttpRequest.prototype.send = function() {
                try {
                  this.addEventListener('load', function() {
                    try {
                      if (typeof this.responseText === 'string' && isInteresting(this.responseText)) {
                        B.onNetworkChunk(this.responseText);
                      }
                    } catch (e) {}
                  });
                } catch (e) {}
                return origSend.apply(this, arguments);
              };
            }
          } catch (e) {}
        })();
    """

    private const val HYDRATE_AND_TRIGGER_STORY_JS = """
        (function() {
          try {
            var B = window.$BRIDGE_NAME;
            if (!B) return;

            var nextEl = document.getElementById('__NEXT_DATA__');
            if (nextEl && nextEl.textContent) {
              B.onNextData(nextEl.textContent);
            } else if (window.__NEXT_DATA__) {
              B.onNextData(JSON.stringify(window.__NEXT_DATA__));
            }

            if (Array.isArray(self.__next_f)) {
              for (var i = 0; i < self.__next_f.length; i++) {
                try {
                  var entry = self.__next_f[i];
                  var txt = typeof entry === 'string' ? entry : JSON.stringify(entry);
                  if (txt && (txt.indexOf('snapList') !== -1 || txt.indexOf('snapUrls') !== -1 || txt.indexOf('bolt-gcdn') !== -1)) {
                    B.onNetworkChunk(txt);
                  }
                } catch (e) {}
              }
            }

            var selectors = [
              '[data-testid*="story" i]',
              '[data-testid*="Story"]',
              'button[aria-label*="Story" i]',
              'button[aria-label*="قصة"]',
              'a[href*="/story"]',
              'a[href*="story.snapchat.com"]'
            ];
            for (var s = 0; s < selectors.length; s++) {
              var el = document.querySelector(selectors[s]);
              if (el && typeof el.click === 'function') {
                B.onStoryRingClicked();
                el.click();
                break;
              }
            }
          } catch (e) {}
        })();
    """

    private const val DOM_SNAPSHOT_JS = """
        (function() {
          try {
            var B = window.$BRIDGE_NAME;
            if (!B) return;

            var nextEl = document.getElementById('__NEXT_DATA__');
            if (nextEl && nextEl.textContent) {
              B.onNextData(nextEl.textContent);
            }

            var items = [];
            var seen = {};
            var pushItem = function(url, thumb, isVideo, isStory, title) {
              if (!url || seen[url]) return;
              if (url.indexOf('sc-cdn.net') === -1 && url.indexOf('snapchat.com') === -1) return;
              seen[url] = true;
              items.push({url: url, thumb: thumb || '', isVideo: !!isVideo, isStory: !!isStory, title: title || ''});
            };

            var videos = document.querySelectorAll('video');
            for (var i = 0; i < videos.length; i++) {
              var v = videos[i];
              var inStory = !!(v.closest('[data-testid*="story" i]') || v.closest('[class*="Story"]') || location.href.indexOf('story') !== -1);
              var src = v.currentSrc || v.src || (v.querySelector('source') ? v.querySelector('source').src : '');
              pushItem(src, v.poster || '', true, inStory, '');
            }

            var imgs = document.querySelectorAll('img');
            for (var j = 0; j < imgs.length; j++) {
              var img = imgs[j];
              var u = img.currentSrc || img.src || '';
              if (u.indexOf('/d/') !== -1 || u.indexOf('/p/') !== -1) {
                var imgInStory = !!(img.closest('[data-testid*="story" i]') || img.closest('[class*="Story"]') || location.href.indexOf('story') !== -1);
                pushItem(u, u, false, imgInStory, img.alt || '');
              }
            }

            var html = document.documentElement ? document.documentElement.outerHTML : '';
            if (html.length > 250000) html = html.substring(0, 250000);
            B.onDomSnapshot(JSON.stringify(items), html);
          } catch (e) {}
        })();
    """
}
