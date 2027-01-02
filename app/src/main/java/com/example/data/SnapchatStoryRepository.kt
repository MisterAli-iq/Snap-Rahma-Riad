package com.example.data

import android.content.Context
import android.webkit.CookieManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import okhttp3.Cookie
import okhttp3.CookieJar
import okhttp3.HttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.net.URI
import java.text.SimpleDateFormat
import java.util.Locale
import java.util.TimeZone
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

class SnapchatStoryRepository(
    private val context: Context? = null,
    val httpClient: OkHttpClient = defaultHttpClient(),
) {

    internal val fastMetadataClient: OkHttpClient = httpClient.newBuilder()
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(14, TimeUnit.SECONDS)
        .writeTimeout(10, TimeUnit.SECONDS)
        .build()

    private val headTimestampClient: OkHttpClient = httpClient.newBuilder()
        .connectTimeout(2500, TimeUnit.MILLISECONDS)
        .readTimeout(2500, TimeUnit.MILLISECONDS)
        .writeTimeout(2500, TimeUnit.MILLISECONDS)
        .build()

    private data class EndpointRequest(
        val url: String,
        val userAgent: String,
        val isDedicatedStoryPage: Boolean = false,
        val acceptJson: Boolean = false,
    )

    /**
     * Backward-compatible entry point for Rahma Riad (`rahmariad`).
     */
    suspend fun fetchRahmaContent(): Result<StoriesPayload> =
        fetchAccountContent(ArtistProfile.RAHMA_USERNAME)

    /**
     * Fast PARALLEL HTTP fetch across public Snapchat endpoints for ANY username,
     * cleanly separating:
     * 1) Active 24h Stories (`stories` / القصص النشطة),
     * 2) Pinned / Saved Stories & Highlights (`pinnedStories` / القصص المثبتة), and
     * 3) Spotlight & Profile Posts (`posts` / المنشورات).
     */
    suspend fun fetchAccountContent(
        username: String = ArtistProfile.RAHMA_USERNAME,
        extraSourceUrl: String? = null,
    ): Result<StoriesPayload> = withContext(Dispatchers.IO) {
        val targetUsername = username.trim().removePrefix("@").lowercase(Locale.US)
            .ifBlank { ArtistProfile.RAHMA_USERNAME }

        val cleanAddUrl = "https://www.snapchat.com/add/$targetUsername"
        val profileShareUrl = ArtistProfile.profileUrlFor(targetUsername)
        val atUrl = "https://www.snapchat.com/@$targetUsername"
        val storySubdomainUrl = "https://story.snapchat.com/s/$targetUsername"
        val storyAtSubdomainUrl = "https://story.snapchat.com/@$targetUsername"
        val storiesPathUrl = "https://www.snapchat.com/stories/$targetUsername"

        val primaryRequests = buildList {
            if (!extraSourceUrl.isNullOrBlank() && extraSourceUrl.startsWith("http", ignoreCase = true)) {
                val isExtraStory = SnapchatLinkParser.isStoryLikeUrl(extraSourceUrl)
                add(EndpointRequest(extraSourceUrl, DESKTOP_CHROME_UA, isDedicatedStoryPage = isExtraStory))
                add(EndpointRequest(extraSourceUrl, FIREFOX_DESKTOP_UA, isDedicatedStoryPage = isExtraStory))
            }
            add(EndpointRequest(cleanAddUrl, DESKTOP_CHROME_UA))
            add(EndpointRequest(atUrl, FIREFOX_DESKTOP_UA))
            add(EndpointRequest(storySubdomainUrl, DESKTOP_CHROME_UA, isDedicatedStoryPage = false))
            if (profileShareUrl != cleanAddUrl && profileShareUrl != extraSourceUrl) {
                add(EndpointRequest(profileShareUrl, MOBILE_CHROME_UA))
            }
        }

        var lastError: Throwable? = null
        var bestProfile = ArtistProfile.forUsername(targetUsername)
        var reachedRichProfile = false
        val collectedActiveStories = LinkedHashMap<String, StoryItem>()
        val collectedPinnedStories = LinkedHashMap<String, StoryItem>()
        val collectedPosts = LinkedHashMap<String, StoryItem>()
        val discoveredHighlightIds = LinkedHashSet<String>()
        val discoveredBuildIds = LinkedHashSet<String>()

        fun absorb(payload: StoriesPayload) {
            if (payload.profile.avatarUrl != null || payload.profile.bio.isNotBlank()) {
                reachedRichProfile = true
            }
            bestProfile = mergeProfiles(bestProfile, payload.profile, targetUsername)
            payload.stories.forEach { item ->
                val existing = collectedActiveStories[item.mediaUrl]
                collectedActiveStories[item.mediaUrl] =
                    if (existing == null) item else pickBetterItem(existing, item)
            }
            payload.pinnedStories.forEach { item ->
                if (!collectedActiveStories.containsKey(item.mediaUrl)) {
                    val existing = collectedPinnedStories[item.mediaUrl]
                    collectedPinnedStories[item.mediaUrl] =
                        if (existing == null) item else pickBetterItem(existing, item)
                }
            }
            payload.posts.forEach { item ->
                if (!collectedActiveStories.containsKey(item.mediaUrl) &&
                    !collectedPinnedStories.containsKey(item.mediaUrl)
                ) {
                    val existing = collectedPosts[item.mediaUrl]
                    collectedPosts[item.mediaUrl] =
                        if (existing == null) item else pickBetterItem(existing, item)
                }
            }
        }

        // Phase 1: Clean, WAF-friendly primary profile & story requests (avoids 20+ burst rate limiting)
        val batch1Results = coroutineScope {
            primaryRequests.map { req ->
                async(Dispatchers.IO) {
                    runCatching {
                        val html = downloadHtml(req.url, req.userAgent, acceptJson = req.acceptJson)
                        val parsed = parseHtmlDocument(
                            html = html,
                            targetUsername = targetUsername,
                            isDedicatedStoryPage = req.isDedicatedStoryPage,
                        )
                        val highlightIds = extractHighlightIds(html)
                        val buildId = extractNextBuildId(html)
                        Triple(parsed, highlightIds, buildId)
                    }
                }
            }.awaitAll()
        }

        batch1Results.forEach { result ->
            result.fold(
                onSuccess = { (parsed, highlightIds, buildId) ->
                    if (parsed != null) absorb(parsed)
                    discoveredHighlightIds.addAll(highlightIds)
                    if (!buildId.isNullOrBlank()) discoveredBuildIds.add(buildId)
                },
                onFailure = { err -> lastError = err },
            )
        }

        // Phase 2: Targeted hydration & dedicated story routes (only fire what is still needed)
        val hydrationFallbacks = buildList {
            if (collectedActiveStories.isEmpty()) {
                add(EndpointRequest("$atUrl/story", FIREFOX_DESKTOP_UA, isDedicatedStoryPage = false))
                add(EndpointRequest(storyAtSubdomainUrl, DESKTOP_CHROME_UA, isDedicatedStoryPage = false))
                add(EndpointRequest(storiesPathUrl, MOBILE_CHROME_UA, isDedicatedStoryPage = false))
                discoveredBuildIds.firstOrNull()?.let { buildId ->
                    add(
                        EndpointRequest(
                            url = "https://www.snapchat.com/_next/data/$buildId/@$targetUsername/story.json",
                            userAgent = DESKTOP_CHROME_UA,
                            isDedicatedStoryPage = false,
                            acceptJson = true,
                        )
                    )
                    add(
                        EndpointRequest(
                            url = "https://story.snapchat.com/_next/data/$buildId/s/$targetUsername.json",
                            userAgent = DESKTOP_CHROME_UA,
                            isDedicatedStoryPage = false,
                            acceptJson = true,
                        )
                    )
                }
            }
            if (collectedPinnedStories.isEmpty() && discoveredHighlightIds.isEmpty()) {
                add(EndpointRequest("$atUrl/highlights", DESKTOP_CHROME_UA))
                discoveredBuildIds.firstOrNull()?.let { buildId ->
                    add(
                        EndpointRequest(
                            url = "https://www.snapchat.com/_next/data/$buildId/@$targetUsername/highlights.json",
                            userAgent = DESKTOP_CHROME_UA,
                            acceptJson = true,
                        )
                    )
                }
            }
            if (collectedActiveStories.isEmpty() && collectedPinnedStories.isEmpty() && collectedPosts.isEmpty()) {
                add(EndpointRequest(cleanAddUrl, IOS_SAFARI_UA))
                add(EndpointRequest("$cleanAddUrl?locale=en-US", GOOGLEBOT_UA))
                discoveredBuildIds.firstOrNull()?.let { buildId ->
                    add(
                        EndpointRequest(
                            url = "https://www.snapchat.com/_next/data/$buildId/add/$targetUsername.json",
                            userAgent = DESKTOP_CHROME_UA,
                            acceptJson = true,
                        )
                    )
                    add(
                        EndpointRequest(
                            url = "https://www.snapchat.com/_next/data/$buildId/@$targetUsername.json",
                            userAgent = DESKTOP_CHROME_UA,
                            acceptJson = true,
                        )
                    )
                }
            }
        }

        if (hydrationFallbacks.isNotEmpty()) {
            val hydrationResults = coroutineScope {
                hydrationFallbacks.map { req ->
                    async(Dispatchers.IO) {
                        runCatching {
                            val body = downloadHtml(req.url, req.userAgent, acceptJson = req.acceptJson)
                            val parsed = if (req.acceptJson && body.trimStart().startsWith("{")) {
                                parseNextData(body, targetUsername)
                            } else {
                                parseHtmlDocument(
                                    html = body,
                                    targetUsername = targetUsername,
                                    isDedicatedStoryPage = req.isDedicatedStoryPage,
                                )
                            }
                            val extraHighlightIds = extractHighlightIds(body)
                            parsed to extraHighlightIds
                        }
                    }
                }.awaitAll()
            }

            hydrationResults.forEach { result ->
                result.fold(
                    onSuccess = { (parsed, extraHighlightIds) ->
                        if (parsed != null) absorb(parsed)
                        discoveredHighlightIds.addAll(extraHighlightIds)
                    },
                    onFailure = { err -> lastError = err },
                )
            }
        }

        // Phase 3: Expand discovered Highlight / Saved Story albums ("أبرز القصص") in polite chunks of 5
        if (discoveredHighlightIds.isNotEmpty()) {
            val buildId = discoveredBuildIds.firstOrNull()
            val allHighlights = discoveredHighlightIds.take(60)
            for (chunk in allHighlights.chunked(5)) {
                val highlightResults = coroutineScope {
                    chunk.map { highlightId ->
                        async(Dispatchers.IO) {
                            fetchSingleHighlightAlbum(
                                targetUsername = targetUsername,
                                highlightId = highlightId,
                                buildId = buildId,
                            )
                        }
                    }.awaitAll()
                }
                highlightResults.forEach { extraPinned ->
                    extraPinned.forEach { item ->
                        if (!collectedActiveStories.containsKey(item.mediaUrl)) {
                            val existing = collectedPinnedStories[item.mediaUrl]
                            collectedPinnedStories[item.mediaUrl] =
                                if (existing == null) item else pickBetterItem(existing, item)
                        }
                    }
                }
            }
        }

        // Batch 3 (only if nothing was found at all): try localized fallback routes
        if (collectedActiveStories.isEmpty() && collectedPinnedStories.isEmpty() && collectedPosts.isEmpty()) {
            val fallbackRequests = listOf(
                EndpointRequest(ArtistProfile.profileUrlFor(targetUsername), MOBILE_CHROME_UA),
                EndpointRequest(storiesPathUrl, DESKTOP_CHROME_UA, isDedicatedStoryPage = false),
            )
            val batch3Results = coroutineScope {
                fallbackRequests.map { req ->
                    async(Dispatchers.IO) {
                        runCatching {
                            val html = downloadHtml(req.url, req.userAgent)
                            parseHtmlDocument(
                                html = html,
                                targetUsername = targetUsername,
                                isDedicatedStoryPage = req.isDedicatedStoryPage,
                            )
                        }
                    }
                }.awaitAll()
            }
            batch3Results.forEach { result ->
                result.fold(
                    onSuccess = { parsed -> if (parsed != null) absorb(parsed) },
                    onFailure = { err -> lastError = err },
                )
            }
        }

        val finalActiveStories = finalizeItems(
            items = collectedActiveStories.values.toList(),
            section = ContentSection.STORIES,
            subSection = StorySubSection.ACTIVE,
            targetUsername = targetUsername,
        )
        val activeUrlSet = finalActiveStories.map { it.mediaUrl }.toSet()

        val finalPinnedStories = finalizeItems(
            items = collectedPinnedStories.values.filterNot { it.mediaUrl in activeUrlSet },
            section = ContentSection.STORIES,
            subSection = StorySubSection.PINNED,
            targetUsername = targetUsername,
        )
        val allStoryUrls = activeUrlSet + finalPinnedStories.map { it.mediaUrl }

        val finalPosts = finalizeItems(
            items = collectedPosts.values.filterNot { it.mediaUrl in allStoryUrls },
            section = ContentSection.POSTS,
            subSection = StorySubSection.ACTIVE,
            targetUsername = targetUsername,
        )

        if (finalActiveStories.isNotEmpty() ||
            finalPinnedStories.isNotEmpty() ||
            finalPosts.isNotEmpty() ||
            reachedRichProfile
        ) {
            val rawPayload = StoriesPayload(
                profile = bestProfile,
                stories = finalActiveStories,
                pinnedStories = finalPinnedStories,
                posts = finalPosts,
            )
            return@withContext Result.success(enrichMissingTimestamps(rawPayload))
        }

        Result.failure(
            lastError ?: IOException("تعذّر تحميل محتوى الحساب (@$targetUsername). تأكد من صحة اليوزر والإنترنت وحاول مجدداً.")
        )
    }

    /**
     * Silent real-Chromium WebView fallback for fetching client-hydrated 24h Active Stories
     * (`القصص النشطة`) when Snapchat omits `story.snapList` from anonymous HTTP SSR responses.
     * Automatically skipped under JVM / Robolectric unit tests or when no Android Context is present.
     */
    suspend fun fetchActiveStoriesViaWebFallback(
        username: String = ArtistProfile.RAHMA_USERNAME,
    ): Result<StoriesPayload> {
        val appContext = context?.applicationContext
            ?: return Result.failure(IllegalStateException("لا يتوفر سياق Android لتشغيل محرك الجلب."))
        val targetUsername = username.trim().removePrefix("@").lowercase(Locale.US)
            .ifBlank { ArtistProfile.RAHMA_USERNAME }

        return SnapchatWebStoryExtractor.extractActiveStories(
            context = appContext,
            username = targetUsername,
            repository = this,
        )
    }

    data class ResolvedShareLink(
        val originalUrl: String,
        val resolvedUrl: String,
        val extractedPayload: StoriesPayload? = null,
        val detectedUsername: String? = null,
    )

    /**
     * Resolves short Snapchat share URLs (`t.snapchat.com/...` or `snapchat.com/t/...`)
     * using BOTH Desktop and Mobile Chrome headers, checking HTTP redirects AND embedded HTML
     * canonical / og:url / meta-refresh / JS redirects, while preserving any story media already
     * returned in the destination page.
     */
    suspend fun resolveShortShareLink(shortUrl: String): ResolvedShareLink = withContext(Dispatchers.IO) {
        val cleanShort = shortUrl.trim()
        // Desktop Chrome + Desktop Firefox bypass mobile "Open in Snapchat" interstitials
        val uas = listOf(DESKTOP_CHROME_UA, FIREFOX_DESKTOP_UA)

        val attempts = coroutineScope {
            uas.map { ua ->
                async(Dispatchers.IO) {
                    runCatching {
                        val req = buildBrowserRequest(url = cleanShort, userAgent = ua, acceptJson = false)
                        fastMetadataClient.newCall(req).execute().use { response ->
                            val finalHttpUrl = response.request.url.toString()
                            val body = runCatching { response.body?.string().orEmpty() }.getOrDefault("")
                            Triple(finalHttpUrl, body, response.isSuccessful)
                        }
                    }.getOrNull()
                }
            }.awaitAll().filterNotNull()
        }

        var bestUrl = cleanShort
        var bestHtml: String? = null
        var bestPayload: StoriesPayload? = null
        var detectedUsername: String? = null

        for ((finalHttpUrl, body, _) in attempts) {
            val htmlRedirect = extractRedirectOrCanonicalUrlFromHtml(body, finalHttpUrl)
            val candidateUrl = when {
                htmlRedirect != null && !isShortShareUrl(htmlRedirect) -> htmlRedirect
                !isShortShareUrl(finalHttpUrl) -> finalHttpUrl
                htmlRedirect != null -> htmlRedirect
                else -> finalHttpUrl
            }

            if (isShortShareUrl(bestUrl) && !isShortShareUrl(candidateUrl)) {
                bestUrl = candidateUrl
            } else if (bestUrl == cleanShort && candidateUrl != cleanShort) {
                bestUrl = candidateUrl
            }

            if (detectedUsername.isNullOrBlank()) {
                detectedUsername = SnapchatLinkParser.normalizeUsername(candidateUrl)
                    ?: extractAuthorUsernameFromHtml(body)
            }

            if (body.isNotBlank()) {
                val isStory = SnapchatLinkParser.isStoryLikeUrl(candidateUrl) ||
                    SnapchatLinkParser.isStoryLikeUrl(cleanShort)
                val parsed = parseHtmlDocument(
                    html = body,
                    targetUsername = detectedUsername ?: ArtistProfile.RAHMA_USERNAME,
                    isDedicatedStoryPage = isStory,
                )
                if (parsed != null &&
                    (parsed.stories.isNotEmpty() || parsed.pinnedStories.isNotEmpty() || parsed.posts.isNotEmpty())
                ) {
                    bestPayload = mergeStoriesPayload(bestPayload, parsed, detectedUsername ?: parsed.profile.username)
                }
                if (bestHtml == null || body.length > bestHtml.length) {
                    bestHtml = body
                }
            }
        }

        // If the resolved URL is a concrete snapchat.com URL that differs from the short URL
        // and we didn't get a rich payload yet, keep the resolved canonical URL for fetching.
        ResolvedShareLink(
            originalUrl = cleanShort,
            resolvedUrl = bestUrl,
            extractedPayload = bestPayload,
            detectedUsername = detectedUsername ?: bestHtml?.let(::extractAuthorUsernameFromHtml),
        )
    }

    suspend fun resolveShortShareUrl(shortUrl: String): String =
        resolveShortShareLink(shortUrl).resolvedUrl

    internal fun extractRedirectOrCanonicalUrlFromHtml(html: String, baseUrl: String): String? {
        if (html.isBlank()) return null

        val patterns = listOf(
            // <link rel="canonical" href="https://www.snapchat.com/...">
            Regex("""<link[^>]+rel=["']canonical["'][^>]+href=["']([^"']+)["']""", RegexOption.IGNORE_CASE),
            Regex("""<link[^>]+href=["']([^"']+)["'][^>]+rel=["']canonical["']""", RegexOption.IGNORE_CASE),
            // <meta property="og:url" content="https://www.snapchat.com/...">
            Regex("""<meta[^>]+(?:property|name)=["']og:url["'][^>]+content=["']([^"']+)["']""", RegexOption.IGNORE_CASE),
            Regex("""<meta[^>]+content=["']([^"']+)["'][^>]+(?:property|name)=["']og:url["']""", RegexOption.IGNORE_CASE),
            // <meta http-equiv="refresh" content="0;url=https://www.snapchat.com/...">
            Regex("""<meta[^>]+http-equiv=["']refresh["'][^>]+content=["'][^"']*url=([^"'\s;>]+)""", RegexOption.IGNORE_CASE),
            // JS redirect: window.location.replace("https://...") / location.href = "https://..."
            Regex("""(?:window\.)?location(?:\.href\s*=|\.(?:replace|assign)\s*\()\s*["'](https?://[^"']+)["']""", RegexOption.IGNORE_CASE),
            // Embedded JSON canonical/share URL
            Regex(""""(?:canonicalUrl|webUrl|shareUrl|deepLinkUrl)"\s*:\s*"(https?:\\?/\\?/[^"]*snapchat\.com[^"]*)"""", RegexOption.IGNORE_CASE),
        )

        for (regex in patterns) {
            val raw = regex.find(html)?.groupValues?.getOrNull(1) ?: continue
            val normalized = normalizeMediaUrl(raw)
                ?.replace("&amp;", "&")
                ?: continue
            if (normalized.contains("snapchat.com", ignoreCase = true) &&
                !normalized.equals(baseUrl, ignoreCase = true) &&
                !normalized.endsWith("/snapchat.com", ignoreCase = true) &&
                !normalized.endsWith("/snapchat.com/", ignoreCase = true)
            ) {
                return normalized
            }
        }
        return null
    }

    private fun isShortShareUrl(url: String): Boolean {
        return SnapchatLinkParser.parseUrl(url) is ParsedSnapchatInput.ShortShareLink
    }

    private fun mergeStoriesPayload(
        existing: StoriesPayload?,
        incoming: StoriesPayload,
        targetUsername: String,
    ): StoriesPayload {
        if (existing == null) return incoming
        val activeMap = LinkedHashMap<String, StoryItem>()
        existing.stories.forEach { activeMap[it.mediaUrl] = it }
        incoming.stories.forEach { item ->
            val cur = activeMap[item.mediaUrl]
            activeMap[item.mediaUrl] = if (cur == null) item else pickBetterItem(cur, item)
        }
        val activeUrls = activeMap.keys

        val pinnedMap = LinkedHashMap<String, StoryItem>()
        existing.pinnedStories.forEach { if (it.mediaUrl !in activeUrls) pinnedMap[it.mediaUrl] = it }
        incoming.pinnedStories.forEach { item ->
            if (item.mediaUrl !in activeUrls) {
                val cur = pinnedMap[item.mediaUrl]
                pinnedMap[item.mediaUrl] = if (cur == null) item else pickBetterItem(cur, item)
            }
        }
        val allStoryUrls = activeUrls + pinnedMap.keys

        val postMap = LinkedHashMap<String, StoryItem>()
        existing.posts.forEach { if (it.mediaUrl !in allStoryUrls) postMap[it.mediaUrl] = it }
        incoming.posts.forEach { item ->
            if (item.mediaUrl !in allStoryUrls) {
                val cur = postMap[item.mediaUrl]
                postMap[item.mediaUrl] = if (cur == null) item else pickBetterItem(cur, item)
            }
        }

        return StoriesPayload(
            profile = mergeProfiles(existing.profile, incoming.profile, targetUsername),
            stories = activeMap.values.toList(),
            pinnedStories = pinnedMap.values.toList(),
            posts = postMap.values.toList(),
        )
    }

    /**
     * Fetches and extracts video(s) and/or photo(s) from any shared Snapchat Story (`/t/...`, `/p/...`,
     * `/s/...`, `/stories/...`, `story.snapchat.com`), Post, Spotlight, Highlight, or direct CDN URL.
     * Automatically falls back to real Chromium WebView JS hydration if anonymous HTTP returns 0 items.
     */
    suspend fun fetchSharedPostMedia(
        rawUrl: String,
        hintUsername: String? = null,
        preResolvedPayload: StoriesPayload? = null,
    ): Result<SharedPostPayload> = withContext(Dispatchers.IO) {
        val cleanUrl = rawUrl.trim()
        val lower = cleanUrl.lowercase(Locale.US)

        if (lower.contains("sc-cdn.net") || lower.contains("cf-media.snapchat.com")) {
            val mediaType = if (isLikelySnapchatVideoUrl(cleanUrl)) MediaType.VIDEO else MediaType.PHOTO
            val item = StoryItem(
                id = "shared_direct_${cleanUrl.hashCode().toUInt().toString(16)}",
                index = 0,
                mediaUrl = cleanUrl,
                thumbnailUrl = cleanUrl,
                mediaType = mediaType,
                timestampSec = System.currentTimeMillis() / 1000L,
                section = ContentSection.POSTS,
            )
            return@withContext Result.success(
                SharedPostPayload(
                    sourceUrl = cleanUrl,
                    items = listOf(item),
                    authorUsername = hintUsername,
                )
            )
        }

        val collected = LinkedHashMap<String, StoryItem>()
        var detectedUsername = hintUsername ?: SnapchatLinkParser.normalizeUsername(cleanUrl)
        var detectedDisplayName: String? = null
        var lastError: Throwable? = null
        var hasActiveStoryItems = false
        val candidateUrls = LinkedHashSet<String>()

        fun absorbPayload(payload: StoriesPayload) {
            if (detectedDisplayName.isNullOrBlank() &&
                payload.profile.displayName.isNotBlank() &&
                payload.profile.displayName != "رحمة رياض" &&
                !payload.profile.displayName.startsWith("@")
            ) {
                detectedDisplayName = payload.profile.displayName
            }
            if (payload.stories.isNotEmpty()) {
                hasActiveStoryItems = true
            }
            (payload.stories + payload.pinnedStories + payload.posts).forEach { item ->
                val existing = collected[item.mediaUrl]
                collected[item.mediaUrl] = if (existing == null) item else pickBetterItem(existing, item)
            }
        }

        if (preResolvedPayload != null) {
            absorbPayload(preResolvedPayload)
        }

        // If given a short `/t/` or `t.snapchat.com` link directly, resolve it first to get the canonical story URL
        if (isShortShareUrl(cleanUrl)) {
            val resolved = resolveShortShareLink(cleanUrl)
            if (detectedUsername.isNullOrBlank()) {
                detectedUsername = resolved.detectedUsername
            }
            resolved.extractedPayload?.let(::absorbPayload)
            candidateUrls.add(resolved.resolvedUrl)
        }
        candidateUrls.add(cleanUrl)

        val isStoryContext = candidateUrls.any { SnapchatLinkParser.isStoryLikeUrl(it) }

        val requests = buildList {
            for (url in candidateUrls.take(2)) {
                val isDedicated = SnapchatLinkParser.isStoryLikeUrl(url)
                add(EndpointRequest(url, DESKTOP_CHROME_UA, isDedicatedStoryPage = isDedicated))
                add(EndpointRequest(url, FIREFOX_DESKTOP_UA, isDedicatedStoryPage = isDedicated))
                add(EndpointRequest(url, MOBILE_CHROME_UA, isDedicatedStoryPage = isDedicated))
                add(EndpointRequest(url, IOS_SAFARI_UA, isDedicatedStoryPage = isDedicated))
            }
        }

        val responses = coroutineScope {
            requests.map { req ->
                async(Dispatchers.IO) {
                    runCatching {
                        val html = downloadHtml(req.url, req.userAgent)
                        Triple(req, html, extractRedirectOrCanonicalUrlFromHtml(html, req.url))
                    }
                }
            }.awaitAll()
        }

        val secondaryUrls = LinkedHashSet<String>()
        responses.forEach { result ->
            result.fold(
                onSuccess = { (req, html, redirectedUrl) ->
                    if (!redirectedUrl.isNullOrBlank() && redirectedUrl !in candidateUrls) {
                        secondaryUrls.add(redirectedUrl)
                    }
                    if (detectedUsername.isNullOrBlank()) {
                        detectedUsername = extractAuthorUsernameFromHtml(html)
                    }
                    val parsed = parseHtmlDocument(
                        html = html,
                        targetUsername = detectedUsername ?: ArtistProfile.RAHMA_USERNAME,
                        isDedicatedStoryPage = req.isDedicatedStoryPage,
                    )
                    if (parsed != null) {
                        absorbPayload(parsed)
                    }
                    val ogSection = if (req.isDedicatedStoryPage) ContentSection.STORIES else ContentSection.POSTS
                    parseOpenGraphMedia(html, ogSection, StorySubSection.ACTIVE).forEach { ogItem ->
                        collected.putIfAbsent(ogItem.mediaUrl, ogItem)
                    }
                },
                onFailure = { err -> lastError = err },
            )
        }

        // Follow any newly discovered HTML canonical/meta redirect URLs if needed
        if (collected.isEmpty() && secondaryUrls.isNotEmpty()) {
            val secondaryResponses = coroutineScope {
                secondaryUrls.take(2).flatMap { url ->
                    val isDedicated = SnapchatLinkParser.isStoryLikeUrl(url)
                    listOf(
                        EndpointRequest(url, DESKTOP_CHROME_UA, isDedicatedStoryPage = isDedicated),
                        EndpointRequest(url, MOBILE_CHROME_UA, isDedicatedStoryPage = isDedicated),
                    )
                }.map { req ->
                    async(Dispatchers.IO) {
                        runCatching { req to downloadHtml(req.url, req.userAgent) }
                    }
                }.awaitAll()
            }
            secondaryResponses.forEach { result ->
                result.onSuccess { (req, html) ->
                    if (detectedUsername.isNullOrBlank()) {
                        detectedUsername = extractAuthorUsernameFromHtml(html)
                    }
                    parseHtmlDocument(
                        html = html,
                        targetUsername = detectedUsername ?: ArtistProfile.RAHMA_USERNAME,
                        isDedicatedStoryPage = req.isDedicatedStoryPage,
                    )?.let(::absorbPayload)
                }
            }
        }

        // Critical real-device fallback: if anonymous HTTP got a JS-only shell for `/t/...` or story links,
        // hydrate the link through real Chromium WebView to capture XHR/fetch + __NEXT_DATA__ + CDN media!
        if (collected.isEmpty()) {
            val appContext = context?.applicationContext
            if (appContext != null) {
                val webUrls = (candidateUrls + secondaryUrls).toList()
                val webResult = SnapchatWebStoryExtractor.extractFromUrls(
                    context = appContext,
                    urls = webUrls,
                    usernameHint = detectedUsername ?: ArtistProfile.RAHMA_USERNAME,
                    repository = this@SnapchatStoryRepository,
                )
                webResult.onSuccess { webPayload ->
                    if (detectedUsername.isNullOrBlank() &&
                        webPayload.profile.username.isNotBlank() &&
                        webPayload.profile.username != ArtistProfile.RAHMA_USERNAME
                    ) {
                        detectedUsername = webPayload.profile.username
                    }
                    absorbPayload(webPayload)
                }.onFailure { err ->
                    if (lastError == null) lastError = err
                }
            }
        }

        val finalIsStory = isStoryContext || hasActiveStoryItems
        val targetSection = if (finalIsStory) ContentSection.STORIES else ContentSection.POSTS
        val items = finalizeItems(
            items = collected.values.toList(),
            section = targetSection,
            subSection = StorySubSection.ACTIVE,
            targetUsername = detectedUsername.orEmpty(),
        )
        if (items.isNotEmpty()) {
            val enrichedItems = enrichItemListTimestamps(items)
            Result.success(
                SharedPostPayload(
                    sourceUrl = candidateUrls.firstOrNull() ?: cleanUrl,
                    items = enrichedItems,
                    authorUsername = detectedUsername,
                    authorDisplayName = detectedDisplayName,
                    isStory = finalIsStory,
                )
            )
        } else {
            Result.failure(
                lastError ?: IOException("تعذّر استخراج الستوري أو الفيديو من الرابط. تأكد أن القصة لا تزال نشطة (خلال 24 ساعة) وعامة.")
            )
        }
    }

    private fun extractNextBuildId(html: String): String? {
        val nextData = extractNextDataJson(html)
        if (nextData != null) {
            val id = runCatching { JSONObject(nextData).optString("buildId") }.getOrNull()
            if (!id.isNullOrBlank()) return id
        }
        return Regex(""""buildId"\s*:\s*"([a-zA-Z0-9_-]{6,64})"""")
            .find(html)
            ?.groupValues
            ?.getOrNull(1)
    }

    private fun extractAuthorUsernameFromHtml(html: String): String? {
        val patterns = listOf(
            Regex(""""username"\s*:\s*"([a-zA-Z0-9._-]{2,39})""""),
            Regex("""snapchat\.com/@([a-zA-Z0-9._-]{2,39})"""),
            Regex("""snapchat\.com/add/([a-zA-Z0-9._-]{2,39})"""),
        )
        for (regex in patterns) {
            val match = regex.find(html)?.groupValues?.getOrNull(1)
            val clean = SnapchatLinkParser.normalizeUsername(match)
            if (clean != null && clean != "snapchat") return clean
        }
        return null
    }

    private fun parseOpenGraphMedia(
        html: String,
        targetSection: ContentSection,
        targetSubSection: StorySubSection,
    ): List<StoryItem> {
        val out = mutableListOf<StoryItem>()
        val seen = LinkedHashSet<String>()
        val videoMetaRegex = Regex(
            """<meta[^>]+(?:property|name)=["'](?:og:video(?::secure_url|:url)?|twitter:player:stream)["'][^>]+content=["']([^"']+)["']""",
            RegexOption.IGNORE_CASE,
        )
        val imageMetaRegex = Regex(
            """<meta[^>]+(?:property|name)=["'](?:og:image(?::secure_url|:url)?|twitter:image)["'][^>]+content=["']([^"']+)["']""",
            RegexOption.IGNORE_CASE,
        )
        val dateMetaRegex = Regex(
            """<meta[^>]+(?:property|name)=["'](?:article:published_time|og:updated_time|video:release_date|datePublished|uploadDate)["'][^>]+content=["']([^"']+)["']""",
            RegexOption.IGNORE_CASE,
        )
        val ogTimestampSec = parseIsoTimestampSec(dateMetaRegex.find(html)?.groupValues?.getOrNull(1))
        val thumbUrl = imageMetaRegex.find(html)?.groupValues?.getOrNull(1)?.let(::normalizeMediaUrl)

        videoMetaRegex.findAll(html).forEachIndexed { idx, match ->
            val url = normalizeMediaUrl(match.groupValues.getOrNull(1)) ?: return@forEachIndexed
            if (!isIgnoredAssetUrl(url) && seen.add(url)) {
                out.add(
                    StoryItem(
                        id = "og_${targetSection.name.lowercase()}_vid_${idx}_${url.hashCode().toUInt().toString(16)}",
                        index = out.size,
                        mediaUrl = url,
                        thumbnailUrl = thumbUrl ?: url,
                        mediaType = MediaType.VIDEO,
                        timestampSec = ogTimestampSec,
                        section = targetSection,
                        storySubSection = targetSubSection,
                    )
                )
            }
        }
        if (out.isEmpty() && thumbUrl != null && !isIgnoredAssetUrl(thumbUrl) && thumbUrl.contains("sc-cdn.net")) {
            out.add(
                StoryItem(
                    id = "og_${targetSection.name.lowercase()}_img_${thumbUrl.hashCode().toUInt().toString(16)}",
                    index = 0,
                    mediaUrl = thumbUrl,
                    thumbnailUrl = thumbUrl,
                    mediaType = MediaType.PHOTO,
                    timestampSec = ogTimestampSec,
                    section = targetSection,
                    storySubSection = targetSubSection,
                )
            )
        }
        return out
    }

    /**
     * Parses any live extraction capture (used in real WebView story hydration and unit tests).
     */
    fun parseLiveBrowserCapture(
        nextDataJson: String?,
        capturedChunks: List<String>,
        domMedia: List<DomMediaEntry>,
        sniffedMediaUrls: List<SniffedCdnUrl>,
        pageHtml: String?,
        targetUsername: String = ArtistProfile.RAHMA_USERNAME,
        isDedicatedStoryPage: Boolean = false,
        forceCapturedMediaAsActiveStories: Boolean = false,
    ): StoriesPayload {
        var profile = ArtistProfile.forUsername(targetUsername)
        val activeStories = LinkedHashMap<String, StoryItem>()
        val pinnedStories = LinkedHashMap<String, StoryItem>()
        val posts = LinkedHashMap<String, StoryItem>()
        val structuredPostUrls = HashSet<String>()
        val treatCaptureAsActiveStory = isDedicatedStoryPage || forceCapturedMediaAsActiveStories

        fun absorb(payload: StoriesPayload?, isStructuredSource: Boolean = false) {
            if (payload == null) return
            profile = mergeProfiles(profile, payload.profile, targetUsername)
            payload.stories.forEach { item ->
                val existing = activeStories[item.mediaUrl]
                activeStories[item.mediaUrl] = if (existing == null) item else pickBetterItem(existing, item)
            }
            payload.pinnedStories.forEach { item ->
                if (!activeStories.containsKey(item.mediaUrl)) {
                    val existing = pinnedStories[item.mediaUrl]
                    pinnedStories[item.mediaUrl] = if (existing == null) item else pickBetterItem(existing, item)
                }
            }
            payload.posts.forEach { item ->
                if (!activeStories.containsKey(item.mediaUrl) && !pinnedStories.containsKey(item.mediaUrl)) {
                    val existing = posts[item.mediaUrl]
                    posts[item.mediaUrl] = if (existing == null) item else pickBetterItem(existing, item)
                    if (isStructuredSource) {
                        structuredPostUrls += item.mediaUrl
                    }
                }
            }
        }

        if (!nextDataJson.isNullOrBlank()) {
            runCatching { parseNextData(nextDataJson, targetUsername) }.onSuccess {
                absorb(it, isStructuredSource = true)
            }
        }

        for (chunk in capturedChunks) {
            val unescaped = unescapeEmbeddedJson(chunk)
            absorb(
                parseLooseTextForStoriesAndPosts(
                    text = unescaped,
                    fallbackProfile = profile,
                    isDedicatedStoryPage = treatCaptureAsActiveStory,
                )
            )
        }

        if (!pageHtml.isNullOrBlank()) {
            absorb(
                parseHtmlDocument(
                    html = pageHtml,
                    targetUsername = targetUsername,
                    isDedicatedStoryPage = treatCaptureAsActiveStory,
                )
            )
        }

        val captureBaseSec = System.currentTimeMillis() / 1000L

        domMedia.forEachIndexed { idx, entry ->
            val cleanUrl = normalizeMediaUrl(entry.mediaUrl) ?: return@forEachIndexed
            if (isIgnoredAssetUrl(cleanUrl)) return@forEachIndexed
            if (activeStories.containsKey(cleanUrl) || pinnedStories.containsKey(cleanUrl)) {
                return@forEachIndexed
            }

            val shouldRouteToActiveStories = forceCapturedMediaAsActiveStories ||
                entry.isStoryHint ||
                isDedicatedStoryPage

            if (posts.containsKey(cleanUrl)) {
                // If this URL was only loosely classified into posts while importing from Active Stories,
                // promote it into Active Stories instead of leaving it in Posts.
                if (shouldRouteToActiveStories && cleanUrl !in structuredPostUrls) {
                    val promoted = posts.remove(cleanUrl)
                    if (promoted != null) {
                        val ts = if (promoted.timestampSec > 0L) promoted.timestampSec
                        else if (entry.capturedAtSec > 0L) entry.capturedAtSec
                        else captureBaseSec + idx
                        activeStories[cleanUrl] = promoted.copy(
                            section = ContentSection.STORIES,
                            storySubSection = StorySubSection.ACTIVE,
                            timestampSec = ts,
                            expiresAtSec = promoted.copy(
                                timestampSec = ts,
                                section = ContentSection.STORIES,
                                storySubSection = StorySubSection.ACTIVE,
                            ).resolvedActiveStoryExpirySec(captureBaseSec),
                        )
                    }
                }
                return@forEachIndexed
            }

            val mediaType = if (entry.isVideo || isLikelySnapchatVideoUrl(cleanUrl)) {
                MediaType.VIDEO
            } else {
                MediaType.PHOTO
            }
            val thumb = normalizeMediaUrl(entry.thumbnailUrl) ?: cleanUrl
            val targetSection = if (shouldRouteToActiveStories) ContentSection.STORIES else ContentSection.POSTS
            val ts = if (entry.capturedAtSec > 0L) entry.capturedAtSec else captureBaseSec + idx

            val item = StoryItem(
                id = "dom_${targetSection.name.lowercase()}_${idx}_${cleanUrl.hashCode()}",
                index = idx,
                mediaUrl = cleanUrl,
                thumbnailUrl = thumb,
                mediaType = mediaType,
                timestampSec = ts,
                section = targetSection,
                storySubSection = StorySubSection.ACTIVE,
                title = entry.title,
                expiresAtSec = if (targetSection == ContentSection.STORIES) {
                    ts + StoryItem.ACTIVE_STORY_LIFETIME_SEC
                } else {
                    0L
                },
            )
            if (targetSection == ContentSection.STORIES) {
                activeStories[cleanUrl] = item
            } else {
                posts[cleanUrl] = item
            }
        }

        sniffedMediaUrls.forEachIndexed { idx, sniffed ->
            val cleanUrl = normalizeMediaUrl(sniffed.url) ?: return@forEachIndexed
            if (isIgnoredAssetUrl(cleanUrl)) return@forEachIndexed
            if (activeStories.containsKey(cleanUrl) || pinnedStories.containsKey(cleanUrl)) {
                return@forEachIndexed
            }

            val shouldRouteToActiveStories = forceCapturedMediaAsActiveStories ||
                sniffed.isFromStoryContext ||
                isDedicatedStoryPage

            if (posts.containsKey(cleanUrl)) {
                if (shouldRouteToActiveStories && cleanUrl !in structuredPostUrls) {
                    val promoted = posts.remove(cleanUrl)
                    if (promoted != null) {
                        val ts = if (promoted.timestampSec > 0L) promoted.timestampSec
                        else if (sniffed.capturedAtSec > 0L) sniffed.capturedAtSec
                        else captureBaseSec + idx
                        activeStories[cleanUrl] = promoted.copy(
                            section = ContentSection.STORIES,
                            storySubSection = StorySubSection.ACTIVE,
                            timestampSec = ts,
                            expiresAtSec = promoted.copy(
                                timestampSec = ts,
                                section = ContentSection.STORIES,
                                storySubSection = StorySubSection.ACTIVE,
                            ).resolvedActiveStoryExpirySec(captureBaseSec),
                        )
                    }
                }
                return@forEachIndexed
            }

            val mediaType = when {
                sniffed.isVideo -> MediaType.VIDEO
                isLikelySnapchatPhotoUrl(cleanUrl) -> MediaType.PHOTO
                isLikelySnapchatVideoUrl(cleanUrl) -> MediaType.VIDEO
                else -> MediaType.PHOTO
            }
            val section = if (shouldRouteToActiveStories) ContentSection.STORIES else ContentSection.POSTS
            val ts = if (sniffed.capturedAtSec > 0L) sniffed.capturedAtSec else captureBaseSec + idx
            val item = StoryItem(
                id = "cdn_${section.name.lowercase()}_${idx}_${cleanUrl.hashCode()}",
                index = idx,
                mediaUrl = cleanUrl,
                thumbnailUrl = cleanUrl,
                mediaType = mediaType,
                timestampSec = ts,
                section = section,
                storySubSection = StorySubSection.ACTIVE,
                title = if (section == ContentSection.POSTS) {
                    if (mediaType == MediaType.VIDEO) "فيديو" else "صورة"
                } else null,
                expiresAtSec = if (section == ContentSection.STORIES) {
                    ts + StoryItem.ACTIVE_STORY_LIFETIME_SEC
                } else {
                    0L
                },
            )
            if (section == ContentSection.STORIES) {
                activeStories[cleanUrl] = item
            } else {
                posts[cleanUrl] = item
            }
        }

        val finalActive = finalizeItems(
            items = activeStories.values.toList(),
            section = ContentSection.STORIES,
            subSection = StorySubSection.ACTIVE,
            targetUsername = targetUsername,
        ).map { item ->
            item.copy(expiresAtSec = item.resolvedActiveStoryExpirySec(captureBaseSec))
        }
        val activeUrlSet = finalActive.map { it.mediaUrl }.toSet()
        val finalPinned = finalizeItems(
            items = pinnedStories.values.filterNot { it.mediaUrl in activeUrlSet },
            section = ContentSection.STORIES,
            subSection = StorySubSection.PINNED,
            targetUsername = targetUsername,
        )
        val allStoryUrls = activeUrlSet + finalPinned.map { it.mediaUrl }
        val finalPosts = finalizeItems(
            items = posts.values.filterNot { it.mediaUrl in allStoryUrls },
            section = ContentSection.POSTS,
            subSection = StorySubSection.ACTIVE,
            targetUsername = targetUsername,
        )

        return StoriesPayload(
            profile = profile,
            stories = finalActive,
            pinnedStories = finalPinned,
            posts = finalPosts,
        )
    }

    private fun mergeProfiles(
        current: ArtistProfile,
        incoming: ArtistProfile,
        targetUsername: String = ArtistProfile.RAHMA_USERNAME,
    ): ArtistProfile {
        val defaultPlaceholder = if (targetUsername.equals(ArtistProfile.RAHMA_USERNAME, ignoreCase = true)) {
            "رحمة رياض"
        } else {
            "@$targetUsername"
        }
        return ArtistProfile(
            username = targetUsername,
            displayName = incoming.displayName.takeIf { it.isNotBlank() && it != defaultPlaceholder && it != "@$targetUsername" }
                ?: current.displayName.ifBlank { incoming.displayName.ifBlank { defaultPlaceholder } },
            bio = incoming.bio.ifBlank { current.bio },
            avatarUrl = incoming.avatarUrl ?: current.avatarUrl,
            heroUrl = incoming.heroUrl ?: current.heroUrl,
            subscriberCount = incoming.subscriberCount ?: current.subscriberCount,
            profileUrl = ArtistProfile.profileUrlFor(targetUsername),
        )
    }

    internal fun buildBrowserRequest(
        url: String,
        userAgent: String,
        acceptJson: Boolean = false,
    ): Request {
        val cookieHeader = SnapchatCookieBridge.getCookieIfWebViewActive(url)
        val isChromeDesktop = userAgent == DESKTOP_CHROME_UA
        val isChromeMobile = userAgent == MOBILE_CHROME_UA

        val requestBuilder = Request.Builder()
            .url(url)
            .header("User-Agent", userAgent)
            .header(
                "Accept",
                if (acceptJson) {
                    "application/json, text/plain, */*"
                } else {
                    "text/html,application/xhtml+xml,application/xml;q=0.9,image/avif,image/webp,*/*;q=0.8"
                }
            )
            .header("Accept-Language", "en-US,en;q=0.9,ar;q=0.7")

        if (acceptJson) {
            requestBuilder.header("x-nextjs-data", "1")
            requestBuilder.header("Referer", "https://www.snapchat.com/")
            if (isChromeDesktop || isChromeMobile) {
                requestBuilder.header("Sec-Fetch-Dest", "empty")
                requestBuilder.header("Sec-Fetch-Mode", "cors")
                requestBuilder.header("Sec-Fetch-Site", "same-origin")
            }
        } else if (isChromeDesktop || isChromeMobile) {
            // Authentic direct navigation headers (never pair Referer with Sec-Fetch-Site: none)
            requestBuilder.header("Upgrade-Insecure-Requests", "1")
            requestBuilder.header("Sec-Fetch-Dest", "document")
            requestBuilder.header("Sec-Fetch-Mode", "navigate")
            requestBuilder.header("Sec-Fetch-Site", "none")
            requestBuilder.header("Sec-Fetch-User", "?1")
        }

        if (isChromeDesktop) {
            requestBuilder.header("Sec-Ch-Ua", "\"Chromium\";v=\"133\", \"Not_A Brand\";v=\"24\", \"Google Chrome\";v=\"133\"")
            requestBuilder.header("Sec-Ch-Ua-Mobile", "?0")
            requestBuilder.header("Sec-Ch-Ua-Platform", "\"Windows\"")
        } else if (isChromeMobile) {
            requestBuilder.header("Sec-Ch-Ua", "\"Chromium\";v=\"133\", \"Not_A Brand\";v=\"24\", \"Google Chrome\";v=\"133\"")
            requestBuilder.header("Sec-Ch-Ua-Mobile", "?1")
            requestBuilder.header("Sec-Ch-Ua-Platform", "\"Android\"")
        }

        if (!cookieHeader.isNullOrBlank()) {
            requestBuilder.header("Cookie", cookieHeader)
        }

        return requestBuilder.build()
    }

    internal fun downloadHtml(
        url: String,
        userAgent: String,
        acceptJson: Boolean = false,
    ): String {
        val request = buildBrowserRequest(url = url, userAgent = userAgent, acceptJson = acceptJson)
        fastMetadataClient.newCall(request).execute().use { response ->
            if (!response.isSuccessful) {
                throw IOException("HTTP ${response.code}")
            }
            return response.body?.string()
                ?: throw IOException("استجابة فارغة من سناب شات")
        }
    }

    internal fun parseHtmlDocument(
        html: String,
        targetUsername: String = ArtistProfile.RAHMA_USERNAME,
        isDedicatedStoryPage: Boolean = false,
    ): StoriesPayload? {
        if (html.isBlank()) return null

        var profile = ArtistProfile.forUsername(targetUsername)
        val activeStories = LinkedHashMap<String, StoryItem>()
        val pinnedStories = LinkedHashMap<String, StoryItem>()
        val posts = LinkedHashMap<String, StoryItem>()
        var foundRichProfile = false

        fun absorbIntoMaps(payload: StoriesPayload) {
            profile = mergeProfiles(profile, payload.profile, targetUsername)
            payload.stories.forEach { item ->
                val existing = activeStories[item.mediaUrl]
                activeStories[item.mediaUrl] = if (existing == null) item else pickBetterItem(existing, item)
            }
            payload.pinnedStories.forEach { item ->
                if (!activeStories.containsKey(item.mediaUrl)) {
                    val existing = pinnedStories[item.mediaUrl]
                    pinnedStories[item.mediaUrl] = if (existing == null) item else pickBetterItem(existing, item)
                }
            }
            payload.posts.forEach { item ->
                if (!activeStories.containsKey(item.mediaUrl) && !pinnedStories.containsKey(item.mediaUrl)) {
                    val existing = posts[item.mediaUrl]
                    posts[item.mediaUrl] = if (existing == null) item else pickBetterItem(existing, item)
                }
            }
        }

        val skippedDuplicateUrls = LinkedHashSet<String>()

        // 1. Parse Next.js __NEXT_DATA__
        val nextDataJson = extractNextDataJson(html)
        if (nextDataJson != null) {
            runCatching { parseNextData(nextDataJson, targetUsername, skippedDuplicateUrls) }.onSuccess { payload ->
                absorbIntoMaps(payload)
                if (hasRealProfileInfo(payload.profile, nextDataJson)) {
                    foundRichProfile = true
                }
            }
        }

        // Guard: if Snapchat redirected a story URL onto a full public profile page (which embeds
        // Spotlight posts in JSON-LD / OpenGraph / raw HTML), NEVER misclassify those profile posts as Active Stories!
        val looksLikeFullProfilePage = html.contains("publicProfileInfo", ignoreCase = true) ||
            html.contains("spotlightHighlights", ignoreCase = true) ||
            html.contains("spotlightStoryMetadata", ignoreCase = true) ||
            html.contains("curatedHighlights", ignoreCase = true)
        val effectiveDedicatedStoryPage = isDedicatedStoryPage && !looksLikeFullProfilePage

        // 2. Parse Next.js App Router RSC chunks (`self.__next_f.push`) & inline escaped JSON BEFORE JSON-LD
        // so clean unwatermarked `snapUrls.mediaUrl` always wins over watermarked JSON-LD `VideoObject.contentUrl`.
        val normalized = unescapeEmbeddedJson(html)
        parseLooseTextForStoriesAndPosts(
            text = normalized,
            fallbackProfile = profile,
            isDedicatedStoryPage = effectiveDedicatedStoryPage,
            skippedDuplicateUrls = skippedDuplicateUrls,
        )?.let { inlinePayload ->
            absorbIntoMaps(inlinePayload)
        }

        // 3. Parse <script type="application/ld+json"> ADDITIVELY (never drops additional videos/photos;
        // only skips exact URL or identical-thumbnail duplicates of already-extracted clean snaps).
        val ldSection = if (effectiveDedicatedStoryPage) ContentSection.STORIES else ContentSection.POSTS
        val existingThumbs = (activeStories.values + pinnedStories.values + posts.values)
            .map { it.thumbnailUrl }
            .toSet()
        val existingCanonicalThumbs = (activeStories.values + pinnedStories.values + posts.values)
            .mapNotNull { canonicalThumbnailKey(it.thumbnailUrl) }
            .toSet()
        val ldJsonItems = parseJsonLdMedia(html, targetSection = ldSection)
        ldJsonItems.forEach { item ->
            val canonThumb = canonicalThumbnailKey(item.thumbnailUrl)
            val duplicateByThumb = item.thumbnailUrl != item.mediaUrl && (
                item.thumbnailUrl in existingThumbs ||
                    (canonThumb != null && canonThumb in existingCanonicalThumbs)
                )
            if (duplicateByThumb) {
                skippedDuplicateUrls.add(item.mediaUrl)
                skippedDuplicateUrls.add(item.thumbnailUrl)
            } else if (effectiveDedicatedStoryPage) {
                activeStories.putIfAbsent(item.mediaUrl, item)
            } else if (
                !activeStories.containsKey(item.mediaUrl) &&
                !pinnedStories.containsKey(item.mediaUrl)
            ) {
                posts.putIfAbsent(item.mediaUrl, item)
            }
        }

        // 4. Capture OpenGraph media additively
        val ogSection = if (effectiveDedicatedStoryPage) ContentSection.STORIES else ContentSection.POSTS
        parseOpenGraphMedia(html, ogSection, StorySubSection.ACTIVE).forEach { ogItem ->
            if (effectiveDedicatedStoryPage) {
                activeStories.putIfAbsent(ogItem.mediaUrl, ogItem)
            } else if (!activeStories.containsKey(ogItem.mediaUrl) && !pinnedStories.containsKey(ogItem.mediaUrl)) {
                posts.putIfAbsent(ogItem.mediaUrl, ogItem)
            }
        }

        // 5. Unrestricted raw account media sweep: recover ANY remaining Snapchat CDN video/photo URLs
        // embedded in the account HTML/JSON/RSC/DOM (`bolt-gcdn.sc-cdn.net`, `cf-st.sc-cdn.net/d|p/`, `<video>`, `<img>`)
        val knownMediaUrls = LinkedHashSet<String>().apply {
            addAll(activeStories.keys)
            addAll(pinnedStories.keys)
            addAll(posts.keys)
            addAll(skippedDuplicateUrls)
        }
        val knownVideoThumbs = LinkedHashSet<String>().apply {
            (activeStories.values + pinnedStories.values + posts.values)
                .filter { it.mediaType == MediaType.VIDEO }
                .forEach { add(it.thumbnailUrl) }
            profile.avatarUrl?.let { add(it) }
            profile.heroUrl?.let { add(it) }
        }
        harvestAllAccountMediaUrls(
            normalizedHtml = normalized,
            alreadyCollectedUrls = knownMediaUrls,
            knownThumbnailsToSkip = knownVideoThumbs,
            targetSection = if (effectiveDedicatedStoryPage) ContentSection.STORIES else ContentSection.POSTS,
        ).forEach { harvested ->
            if (effectiveDedicatedStoryPage) {
                activeStories.putIfAbsent(harvested.mediaUrl, harvested)
            } else {
                posts.putIfAbsent(harvested.mediaUrl, harvested)
            }
        }

        val finalActive = finalizeItems(
            items = activeStories.values.toList(),
            section = ContentSection.STORIES,
            subSection = StorySubSection.ACTIVE,
            targetUsername = targetUsername,
        )
        val activeUrlSet = finalActive.map { it.mediaUrl }.toSet()

        val finalPinned = finalizeItems(
            items = pinnedStories.values.filterNot { it.mediaUrl in activeUrlSet },
            section = ContentSection.STORIES,
            subSection = StorySubSection.PINNED,
            targetUsername = targetUsername,
        )
        val allStoryUrls = activeUrlSet + finalPinned.map { it.mediaUrl }

        val finalPosts = finalizeItems(
            items = posts.values.filterNot { it.mediaUrl in allStoryUrls },
            section = ContentSection.POSTS,
            subSection = StorySubSection.ACTIVE,
            targetUsername = targetUsername,
        )

        if (finalActive.isEmpty() && finalPinned.isEmpty() && finalPosts.isEmpty() && !foundRichProfile) {
            return null
        }

        return StoriesPayload(
            profile = profile,
            stories = finalActive,
            pinnedStories = finalPinned,
            posts = finalPosts,
        )
    }

    /**
     * Sweeps the unescaped account HTML/JSON/RSC payload for ANY remaining Snapchat CDN video or photo URL
     * that wasn't wrapped in a known JSON key, ensuring zero media items are left behind.
     */
    private fun harvestAllAccountMediaUrls(
        normalizedHtml: String,
        alreadyCollectedUrls: Set<String>,
        knownThumbnailsToSkip: Set<String>,
        targetSection: ContentSection,
    ): List<StoryItem> {
        if (normalizedHtml.isBlank()) return emptyList()
        val results = mutableListOf<StoryItem>()
        val seen = LinkedHashSet<String>()

        // Match full Snapchat CDN media URLs (videos & photos)
        val cdnRegex = Regex(
            """https://(?:bolt-gcdn\.sc-cdn\.net|cf-st\.sc-cdn\.net|cf-media\.snapchat\.com)/[^\s"'<>\\)\]}]+""",
            RegexOption.IGNORE_CASE,
        )

        cdnRegex.findAll(normalizedHtml).forEach { match ->
            val raw = match.value.trimEnd(',', ';', '.')
            val url = normalizeMediaUrl(raw) ?: return@forEach
            if (isIgnoredAssetUrl(url)) return@forEach
            if (url in alreadyCollectedUrls || url in knownThumbnailsToSkip) return@forEach
            // Skip video preview thumbnails under `/aps/bolt/`, keep full media (`bolt-gcdn`, `/d/`, `/p/`, `.mp4`, `.jpg`)
            val lower = url.lowercase(Locale.US)
            if (lower.contains("/aps/bolt/")) return@forEach
            if (!seen.add(url)) return@forEach

            val isVideo = isLikelySnapchatVideoUrl(url)
            val isPhoto = isLikelySnapchatPhotoUrl(url) || lower.contains("cf-st.sc-cdn.net/d/") || lower.contains("cf-st.sc-cdn.net/p/")
            if (!isVideo && !isPhoto) return@forEach

            val mediaType = if (isVideo) MediaType.VIDEO else MediaType.PHOTO
            val nearbyTs = extractNearbyTimestampSec(normalizedHtml, match.range.first, match.range.last)
            results.add(
                StoryItem(
                    id = "raw_${targetSection.name.lowercase(Locale.US)}_${results.size}_${url.hashCode().toUInt().toString(16)}",
                    index = results.size,
                    mediaUrl = url,
                    thumbnailUrl = url,
                    mediaType = mediaType,
                    timestampSec = nearbyTs,
                    section = targetSection,
                    storySubSection = StorySubSection.ACTIVE,
                )
            )
        }
        return results
    }

    private fun extractNearbyTimestampSec(text: String, startIdx: Int, endIdx: Int): Long {
        val windowStart = (startIdx - 420).coerceAtLeast(0)
        val windowEnd = (endIdx + 420).coerceAtMost(text.length)
        val snippet = text.substring(windowStart, windowEnd)

        val numericRegex = Regex(
            """"(?:timestampInSec|timestampMs|timestampInMs|creationTimestampMs|uploadDateMs|createTimestampMs|createdTimestampMs|updateTimestampMs|publishTimestampMs|timestamp)"\s*:\s*(?:\{\s*"value"\s*:\s*)?"?(\d{9,14})"?""",
            RegexOption.IGNORE_CASE,
        )
        numericRegex.find(snippet)?.groupValues?.getOrNull(1)?.toLongOrNull()?.let { num ->
            val sec = normalizeEpochSeconds(num)
            if (sec > 0L) return sec
        }

        val isoRegex = Regex(
            """"(?:uploadDate|datePublished|dateCreated|createTime|createdAt|publishTime|publishedAt)"\s*:\s*"([^"]{8,40})"""",
            RegexOption.IGNORE_CASE,
        )
        isoRegex.find(snippet)?.groupValues?.getOrNull(1)?.let { iso ->
            val sec = parseIsoTimestampSec(iso)
            if (sec > 0L) return sec
        }
        return 0L
    }

    /**
     * Enriches any photos or videos that lacked an inline JSON timestamp by querying Snapchat CDN's
     * lightweight HTTP `HEAD` `Last-Modified` header in parallel batches.
     * Gracefully skips failures and respects a tight per-request timeout so UI stays fast.
     */
    suspend fun enrichMissingTimestamps(
        payload: StoriesPayload,
        allowHeadOnCaptured: Boolean = false,
    ): StoriesPayload = withContext(Dispatchers.IO) {
        val allMissing = buildList {
            payload.stories.forEach { if (needsCdnTimestampLookup(it, allowHeadOnCaptured)) add(it) }
            payload.pinnedStories.forEach { if (needsCdnTimestampLookup(it, allowHeadOnCaptured)) add(it) }
            payload.posts.forEach { if (needsCdnTimestampLookup(it, allowHeadOnCaptured)) add(it) }
        }
        if (allMissing.isEmpty()) return@withContext payload

        val resolvedMap = fetchCdnLastModifiedTimestamps(allMissing.map { it.mediaUrl }.distinct().take(36))
        if (resolvedMap.isEmpty()) return@withContext payload

        fun applyMap(items: List<StoryItem>): List<StoryItem> = items.map { item ->
            val cdnTs = resolvedMap[item.mediaUrl]
            if (cdnTs != null && cdnTs > 0L && needsCdnTimestampLookup(item, allowHeadOnCaptured)) {
                item.copy(timestampSec = cdnTs)
            } else {
                item
            }
        }

        payload.copy(
            stories = applyMap(payload.stories),
            pinnedStories = applyMap(payload.pinnedStories),
            posts = applyMap(payload.posts),
        )
    }

    private suspend fun enrichItemListTimestamps(items: List<StoryItem>): List<StoryItem> = withContext(Dispatchers.IO) {
        val missingUrls = items.filter { it.timestampSec <= 0L }.map { it.mediaUrl }.distinct().take(16)
        if (missingUrls.isEmpty()) return@withContext items
        val resolved = fetchCdnLastModifiedTimestamps(missingUrls)
        if (resolved.isEmpty()) return@withContext items
        items.map { item ->
            val cdnTs = resolved[item.mediaUrl]
            if (item.timestampSec <= 0L && cdnTs != null && cdnTs > 0L) {
                item.copy(timestampSec = cdnTs)
            } else {
                item
            }
        }
    }

    private fun needsCdnTimestampLookup(item: StoryItem, allowHeadOnCaptured: Boolean): Boolean {
        if (item.timestampSec <= 0L) return true
        return allowHeadOnCaptured && (item.id.startsWith("dom_") || item.id.startsWith("cdn_"))
    }

    private suspend fun fetchCdnLastModifiedTimestamps(urls: List<String>): Map<String, Long> = coroutineScope {
        val out = ConcurrentHashMap<String, Long>()
        for (chunk in urls.chunked(8)) {
            chunk.map { mediaUrl ->
                async(Dispatchers.IO) {
                    runCatching {
                        val req = Request.Builder()
                            .url(mediaUrl)
                            .head()
                            .header("User-Agent", DESKTOP_CHROME_UA)
                            .build()
                        headTimestampClient.newCall(req).execute().use { resp ->
                            val lastMod = resp.header("Last-Modified")
                            val ts = parseHttpDateSec(lastMod)
                            if (ts > 0L) {
                                out[mediaUrl] = ts
                            }
                        }
                    }
                }
            }.awaitAll()
        }
        out
    }

    internal fun parseHttpDateSec(raw: String?): Long {
        if (raw.isNullOrBlank()) return 0L
        val patterns = listOf(
            "EEE, dd MMM yyyy HH:mm:ss zzz",
            "EEEE, dd-MMM-yy HH:mm:ss zzz",
            "EEE MMM d HH:mm:ss yyyy",
        )
        for (pattern in patterns) {
            runCatching {
                val sdf = SimpleDateFormat(pattern, Locale.US).apply {
                    timeZone = TimeZone.getTimeZone("GMT")
                }
                val date = sdf.parse(raw.trim())
                if (date != null) {
                    val sec = date.time / 1000L
                    if (sec > 1_262_304_000L) return sec // Sanity check: after year 2010
                }
            }
        }
        return 0L
    }

    /**
     * Fetches a single Saved Story / Curated Highlight album ("القصص" tab) using multiple Snapchat route fallbacks.
     */
    private fun fetchSingleHighlightAlbum(
        targetUsername: String,
        highlightId: String,
        buildId: String?,
    ): List<StoryItem> {
        val encodedId = runCatching {
            java.net.URLEncoder.encode(highlightId, "UTF-8").replace("+", "%20")
        }.getOrDefault(highlightId)

        val candidateRequests = buildList {
            add(EndpointRequest("https://www.snapchat.com/@$targetUsername/highlight/$encodedId", DESKTOP_CHROME_UA))
            if (!buildId.isNullOrBlank()) {
                add(
                    EndpointRequest(
                        url = "https://www.snapchat.com/_next/data/$buildId/@$targetUsername/highlight/$encodedId.json",
                        userAgent = DESKTOP_CHROME_UA,
                        acceptJson = true,
                    )
                )
            }
            add(EndpointRequest("https://www.snapchat.com/add/$targetUsername/highlight/$encodedId", IOS_SAFARI_UA))
            add(EndpointRequest("https://www.snapchat.com/p/$encodedId", MOBILE_CHROME_UA))
        }

        for (req in candidateRequests) {
            val items = runCatching {
                val body = downloadHtml(req.url, req.userAgent, acceptJson = req.acceptJson)
                parseHighlightDetailDocument(body, targetUsername, isJson = req.acceptJson)
            }.getOrNull().orEmpty()
            if (items.isNotEmpty()) {
                return items
            }
        }
        return emptyList()
    }

    /**
     * Extracts ALL highlight / Saved Story album IDs (`storyId` / `highlightId`) from the
     * profile's "القصص" (Saved Stories / `curatedHighlights`) section across `__NEXT_DATA__`,
     * nested containers, RSC chunks, and direct highlight links.
     */
    internal fun extractHighlightIds(htmlOrJson: String): List<String> {
        if (htmlOrJson.isBlank()) return emptyList()
        val ids = LinkedHashSet<String>()

        fun addCandidateId(rawId: String?) {
            val clean = rawId?.trim().orEmpty()
            if (clean.length >= 6 && !clean.contains(" ") && !clean.startsWith("http")) {
                ids.add(clean)
            }
        }

        fun collectFromArray(arr: JSONArray?) {
            if (arr == null) return
            for (i in 0 until arr.length()) {
                val entry = arr.optJSONObject(i) ?: continue
                val id = readNestedString(entry, "storyId")
                    ?: readNestedString(entry, "highlightId")
                    ?: readNestedString(entry, "savedStoryId")
                    ?: readNestedString(entry, "id")
                    ?: readNestedString(entry.optJSONObject("story"), "storyId")
                    ?: readNestedString(entry.optJSONObject("highlight"), "highlightId")
                addCandidateId(id)
            }
        }

        fun scanJsonNode(rootObj: JSONObject) {
            val pageProps = rootObj.optJSONObject("props")?.optJSONObject("pageProps")
                ?: rootObj.optJSONObject("pageProps")
                ?: rootObj
            val containers = listOfNotNull(
                pageProps,
                pageProps.optJSONObject("userProfile"),
                pageProps.optJSONObject("userProfile")?.optJSONObject("user"),
                pageProps.optJSONObject("userProfile")?.optJSONObject("publicProfileInfo"),
                pageProps.optJSONObject("publicProfileInfo"),
                pageProps.optJSONObject("initialData"),
                pageProps.optJSONObject("data"),
            )
            for (container in containers) {
                for (key in PINNED_HIGHLIGHT_KEYS) {
                    collectFromArray(container.optJSONArray(key))
                }
            }
        }

        val trimmed = htmlOrJson.trim()
        if (trimmed.startsWith("{") && trimmed.endsWith("}")) {
            runCatching { scanJsonNode(JSONObject(trimmed)) }
        } else {
            val nextData = extractNextDataJson(htmlOrJson)
            if (nextData != null) {
                runCatching { scanJsonNode(JSONObject(nextData)) }
            }
        }

        // Also extract highlight IDs from unescaped RSC chunks / embedded JSON arrays
        val normalized = unescapeEmbeddedJson(htmlOrJson)
        for (key in PINNED_HIGHLIGHT_KEYS) {
            extractJsonArraysForKey(normalized, key).forEach { arr ->
                collectFromArray(arr)
            }
        }

        // Also catch direct highlight album links in HTML (`/@user/highlight/<id>` or `/add/user/highlight/<id>`)
        Regex("""/highlight/([A-Za-z0-9_=%+-]{6,120})""")
            .findAll(normalized)
            .forEach { match ->
                val raw = match.groupValues.getOrNull(1)
                val decoded = runCatching {
                    java.net.URLDecoder.decode(raw, "UTF-8")
                }.getOrDefault(raw)
                addCandidateId(decoded)
            }

        return ids.toList()
    }

    /**
     * Parses a dedicated highlight album page (`/@username/highlight/<id>` or its `_next/data` JSON),
     * where the album's full snapList is placed inside `story`, `preselectedStory`, `highlight`, or `curatedHighlights`.
     * All items from a highlight detail page belong strictly to Pinned Stories (`القصص المثبتة`).
     */
    private fun parseHighlightDetailDocument(
        body: String,
        targetUsername: String = ArtistProfile.RAHMA_USERNAME,
        isJson: Boolean = false,
    ): List<StoryItem> {
        val parsed = if (isJson && body.trimStart().startsWith("{")) {
            runCatching { parseNextData(body, targetUsername) }.getOrNull()
        } else {
            parseHtmlDocument(body, targetUsername)
        } ?: return emptyList()

        // Prefer the album's own story/highlight snaps so sidebar Spotlight posts don't leak into Pinned Stories
        val primaryItems = parsed.stories + parsed.pinnedStories
        val source = if (primaryItems.isNotEmpty()) primaryItems else parsed.posts

        val combined = LinkedHashMap<String, StoryItem>()
        source.forEach { item ->
            combined.putIfAbsent(
                item.mediaUrl,
                item.copy(
                    section = ContentSection.STORIES,
                    storySubSection = StorySubSection.PINNED,
                ),
            )
        }
        return combined.values.toList()
    }

    private fun pickBetterItem(existing: StoryItem, incoming: StoryItem): StoryItem {
        val thumb = when {
            existing.thumbnailUrl != existing.mediaUrl -> existing.thumbnailUrl
            incoming.thumbnailUrl != incoming.mediaUrl -> incoming.thumbnailUrl
            else -> existing.thumbnailUrl
        }
        return existing.copy(
            thumbnailUrl = thumb,
            timestampSec = if (existing.timestampSec > 0L) existing.timestampSec else incoming.timestampSec,
            durationSec = existing.durationSec ?: incoming.durationSec,
            title = existing.title ?: incoming.title,
            viewCount = maxOf(existing.viewCount, incoming.viewCount),
        )
    }

    internal fun parseJsonLdMedia(
        html: String,
        targetSection: ContentSection = ContentSection.POSTS,
    ): List<StoryItem> {
        val results = mutableListOf<StoryItem>()
        val seen = LinkedHashSet<String>()
        val regex = Regex(
            pattern = """<script[^>]*type=["']application/ld\+json["'][^>]*>(.*?)</script>""",
            options = setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL),
        )

        fun handleLdNode(node: Any?) {
            when (node) {
                is JSONArray -> {
                    for (i in 0 until node.length()) {
                        handleLdNode(node.opt(i))
                    }
                }

                is JSONObject -> {
                    val type = node.optString("@type")
                    if (type.contains("VideoObject", ignoreCase = true)) {
                        val contentUrl = normalizeMediaUrl(
                            node.optString("contentUrl").ifBlank { node.optString("embedUrl") }
                        )
                        if (contentUrl != null && !isIgnoredAssetUrl(contentUrl) && seen.add(contentUrl)) {
                            val thumb = extractJsonLdThumb(node) ?: contentUrl
                            val title = node.optString("name").takeIf { it.isNotBlank() }
                                ?: node.optString("description").takeIf { it.isNotBlank() }
                                ?: if (targetSection == ContentSection.POSTS) "أضواء" else null
                            val ts = parseIsoTimestampSec(
                                node.optString("uploadDate")
                                    .ifBlank { node.optString("datePublished") }
                                    .ifBlank { node.optString("dateCreated") }
                                    .ifBlank { node.optString("dateModified") }
                            )
                            val views = extractEngagementCount(node)
                            results.add(
                                StoryItem(
                                    id = "ld_${targetSection.name.lowercase()}_video_${results.size}_${contentUrl.hashCode()}",
                                    index = results.size,
                                    mediaUrl = contentUrl,
                                    thumbnailUrl = thumb,
                                    mediaType = MediaType.VIDEO,
                                    timestampSec = ts,
                                    section = targetSection,
                                    storySubSection = StorySubSection.ACTIVE,
                                    title = title,
                                    viewCount = views,
                                )
                            )
                        }
                    } else if (type.contains("ImageObject", ignoreCase = true)) {
                        val contentUrl = normalizeMediaUrl(
                            node.optString("contentUrl").ifBlank { node.optString("url") }
                        )
                        if (contentUrl != null && !isIgnoredAssetUrl(contentUrl) && seen.add(contentUrl)) {
                            val title = node.optString("name").takeIf { it.isNotBlank() }
                                ?: if (targetSection == ContentSection.POSTS) "منشور" else null
                            val imgTs = parseIsoTimestampSec(
                                node.optString("uploadDate")
                                    .ifBlank { node.optString("datePublished") }
                                    .ifBlank { node.optString("dateCreated") }
                                    .ifBlank { node.optString("dateModified") }
                            )
                            results.add(
                                StoryItem(
                                    id = "ld_${targetSection.name.lowercase()}_photo_${results.size}_${contentUrl.hashCode()}",
                                    index = results.size,
                                    mediaUrl = contentUrl,
                                    thumbnailUrl = contentUrl,
                                    mediaType = MediaType.PHOTO,
                                    timestampSec = imgTs,
                                    section = targetSection,
                                    storySubSection = StorySubSection.ACTIVE,
                                    title = title,
                                    viewCount = extractEngagementCount(node),
                                )
                            )
                        }
                    }

                    listOf("@graph", "itemListElement", "item", "video", "mainEntity").forEach { childKey ->
                        if (node.has(childKey)) {
                            handleLdNode(node.opt(childKey))
                        }
                    }
                }
            }
        }

        regex.findAll(html).forEach { match ->
            val raw = match.groupValues.getOrNull(1)?.trim().orEmpty()
            if (raw.startsWith("{")) {
                runCatching { JSONObject(raw) }.onSuccess { handleLdNode(it) }
            } else if (raw.startsWith("[")) {
                runCatching { JSONArray(raw) }.onSuccess { handleLdNode(it) }
            }
        }

        return results
    }

    private fun extractJsonLdThumb(node: JSONObject): String? {
        val raw = node.opt("thumbnailUrl") ?: node.opt("thumbnail") ?: return null
        return when (raw) {
            is String -> normalizeMediaUrl(raw)
            is JSONArray -> {
                for (i in 0 until raw.length()) {
                    val candidate = normalizeMediaUrl(raw.optString(i))
                    if (candidate != null) return candidate
                }
                null
            }

            is JSONObject -> normalizeMediaUrl(raw.optString("url").ifBlank { raw.optString("contentUrl") })
            else -> null
        }
    }

    private fun parseIsoTimestampSec(raw: String?): Long {
        if (raw.isNullOrBlank()) return 0L
        val trimmed = raw.trim()
        trimmed.toLongOrNull()?.let { numeric ->
            val sec = normalizeEpochSeconds(numeric)
            if (sec > 0L) return sec
        }
        val patterns = listOf(
            "yyyy-MM-dd'T'HH:mm:ss.SSS'Z'",
            "yyyy-MM-dd'T'HH:mm:ss'Z'",
            "yyyy-MM-dd'T'HH:mm:ss.SSSXXX",
            "yyyy-MM-dd'T'HH:mm:ssXXX",
            "yyyy-MM-dd",
        )
        for (pattern in patterns) {
            runCatching {
                val sdf = SimpleDateFormat(pattern, Locale.US).apply {
                    timeZone = TimeZone.getTimeZone("UTC")
                }
                val date = sdf.parse(trimmed)
                if (date != null) {
                    val sec = date.time / 1000L
                    if (sec > 1_262_304_000L) return sec
                }
            }
        }
        return 0L
    }

    private fun normalizeEpochSeconds(rawNumeric: Long): Long {
        if (rawNumeric <= 0L) return 0L
        val sec = if (rawNumeric > 10_000_000_000L) rawNumeric / 1000L else rawNumeric
        return if (sec > 1_262_304_000L) sec else 0L
    }

    internal fun extractNextDataJson(html: String): String? {
        val markerIndex = html.indexOf("__NEXT_DATA__")
        if (markerIndex == -1) return null
        val contentStart = html.indexOf('>', startIndex = markerIndex)
        if (contentStart == -1) return null
        val contentEnd = html.indexOf("</script>", startIndex = contentStart + 1)
        if (contentEnd == -1) return null
        val raw = html.substring(contentStart + 1, contentEnd).trim()
        return raw.takeIf { it.startsWith("{") && it.endsWith("}") }
    }

    internal fun parseNextData(
        rawJson: String,
        targetUsername: String = ArtistProfile.RAHMA_USERNAME,
        skippedDuplicateUrls: MutableSet<String>? = null,
    ): StoriesPayload {
        val root = JSONObject(rawJson)
        val pageProps = root.optJSONObject("props")?.optJSONObject("pageProps")
            ?: root.optJSONObject("pageProps")
            ?: root

        val profile = parseArtistProfile(pageProps, targetUsername)

        // 1. Active 24h Public Stories (القصص النشطة)
        val rawActiveStorySnaps = mutableListOf<TaggedSnap>()
        val storyContainers = listOfNotNull(
            pageProps.optJSONObject("story"),
            pageProps.optJSONObject("publicStory"),
            pageProps.optJSONObject("publicProfileStory"),
            pageProps.optJSONObject("profileStory"),
            pageProps.optJSONObject("userStory"),
            pageProps.optJSONObject("liveStory"),
            pageProps.optJSONObject("activeStory"),
            pageProps.optJSONObject("webStory"),
            pageProps.optJSONObject("storyMetadata"),
            pageProps.optJSONObject("storyPlayer"),
            pageProps.optJSONObject("storyInfo"),
            pageProps.optJSONObject("storyCard"),
            pageProps.optJSONObject("encodedStory"),
            pageProps.optJSONObject("linkPreview")?.optJSONObject("story"),
            pageProps.optJSONObject("preselectedStory"),
            pageProps.optJSONObject("preselectedStory")?.optJSONObject("premiumStory")?.optJSONObject("playerStory"),
            pageProps.optJSONObject("userProfile")?.optJSONObject("story"),
            pageProps.optJSONObject("userProfile")?.optJSONObject("publicStory"),
            pageProps.optJSONObject("userProfile")?.optJSONObject("publicProfileStory"),
            pageProps.optJSONObject("userProfile")?.optJSONObject("user")?.optJSONObject("story"),
            pageProps.optJSONObject("userProfile")?.optJSONObject("publicProfileInfo")?.optJSONObject("story"),
            pageProps.optJSONObject("userProfile")?.optJSONObject("publicProfileInfo")?.optJSONObject("publicStory"),
            pageProps.optJSONObject("userProfile")?.optJSONObject("userInfo")?.optJSONObject("story"),
            pageProps.optJSONObject("userProfile")?.optJSONObject("userInfo")?.optJSONObject("publicStory"),
            pageProps.optJSONObject("publicProfileInfo")?.optJSONObject("story"),
            pageProps.optJSONObject("publicProfileInfo")?.optJSONObject("publicStory"),
            pageProps.optJSONObject("initialData")?.optJSONObject("story"),
            pageProps.optJSONObject("data")?.optJSONObject("story"),
            pageProps.optJSONObject("data")?.optJSONObject("publicStory"),
        )

        for (container in storyContainers) {
            extractSnapsDeepFromStoryObject(container, rawActiveStorySnaps)
        }

        // Direct snapList attached to publicProfileInfo or pageProps
        extractTaggedSnaps(pageProps.optJSONArray("snapList"), null, rawActiveStorySnaps)
        extractTaggedSnaps(
            pageProps.optJSONObject("publicProfileInfo")?.optJSONArray("snapList"),
            null,
            rawActiveStorySnaps,
        )

        // Also support plural active story arrays (`stories`, `publicStories`, `liveStories`, `activeStories`)
        listOf("stories", "publicStories", "liveStories", "activeStories").forEach { arrayKey ->
            val arr = pageProps.optJSONArray(arrayKey)
                ?: pageProps.optJSONObject("userProfile")?.optJSONArray(arrayKey)
                ?: pageProps.optJSONObject("userProfile")?.optJSONObject("publicProfileInfo")?.optJSONArray(arrayKey)
            if (arr != null) {
                for (i in 0 until arr.length()) {
                    val itemObj = arr.optJSONObject(i) ?: continue
                    extractSnapsDeepFromStoryObject(itemObj, rawActiveStorySnaps)
                }
            }
        }

        // Recursively scan for any additional active story objects (excluding highlights & spotlights)
        findActiveStoryRecursively(pageProps, rawActiveStorySnaps)

        // 2. Pinned Stories / Curated Highlights & Saved Stories (القصص المثبتة)
        val rawPinnedStorySnaps = mutableListOf<TaggedSnap>()
        collectPinnedHighlights(pageProps, rawPinnedStorySnaps)

        // 3. Spotlight & Profile Posts (المنشورات)
        val rawPostSnaps = mutableListOf<TaggedSnap>()
        val cleanSpotlightIds = collectSpotlights(pageProps, rawPostSnaps, skippedDuplicateUrls)

        // 4. Deep fallback scan: catch any snapLists hidden in wrapper keys and route cleanly into 3 buckets
        deepScanForMissedSnaps(
            node = pageProps,
            activeStoryOut = rawActiveStorySnaps,
            pinnedStoryOut = rawPinnedStorySnaps,
            postOut = rawPostSnaps,
            skipVideoMetaStoryIds = cleanSpotlightIds,
        )

        val activeStoryItems = buildStoryItems(rawActiveStorySnaps, ContentSection.STORIES, StorySubSection.ACTIVE)
        val activeUrlSet = activeStoryItems.map { it.mediaUrl }.toSet()

        val pinnedStoryItems = buildStoryItems(rawPinnedStorySnaps, ContentSection.STORIES, StorySubSection.PINNED)
            .filterNot { it.mediaUrl in activeUrlSet }
            .mapIndexed { idx, item -> item.copy(index = idx) }
        val allStoryUrls = activeUrlSet + pinnedStoryItems.map { it.mediaUrl }

        val postItems = buildStoryItems(rawPostSnaps, ContentSection.POSTS, StorySubSection.ACTIVE)
            .filterNot { it.mediaUrl in allStoryUrls }
            .mapIndexed { idx, item -> item.copy(index = idx) }

        return StoriesPayload(
            profile = profile,
            stories = activeStoryItems,
            pinnedStories = pinnedStoryItems,
            posts = postItems,
        )
    }

    private data class TaggedSnap(
        val json: JSONObject,
        val title: String?,
        val defaultToVideo: Boolean = false,
        val engagementCount: Long = 0L,
        val inheritedTimestampSec: Long = 0L,
    )

    private enum class ScanBranch {
        ACTIVE_STORY,
        PINNED_STORY,
        SPOTLIGHT_POST,
    }

    private fun isUnrelatedCreatorBranch(key: String): Boolean {
        val lower = key.lowercase(Locale.US)
        return lower == "lens" ||
            lower.contains("lenses") ||
            lower.contains("relatedaccount") ||
            lower.contains("recommended") ||
            lower.contains("suggested") ||
            lower.contains("morecreator") ||
            lower.contains("discoverfeed") ||
            lower.contains("trending")
    }

    private fun deepScanForMissedSnaps(
        node: Any?,
        activeStoryOut: MutableList<TaggedSnap>,
        pinnedStoryOut: MutableList<TaggedSnap>,
        postOut: MutableList<TaggedSnap>,
        skipVideoMetaStoryIds: Set<String> = emptySet(),
        branch: ScanBranch = ScanBranch.ACTIVE_STORY,
        inheritedTitle: String? = null,
        depth: Int = 0,
    ) {
        if (depth > 14 || node == null) return
        when (node) {
            is JSONObject -> {
                val localTitle = readNestedString(node, "storyTitle")
                    ?: readNestedString(node, "title")
                    ?: inheritedTitle

                // Extract `videoMetadata.contentUrl` whenever this node itself does not already have a clean sibling snapList/snapUrls
                val nodeStoryId = readNestedString(node, "storyId")
                val hasCleanSibling = node.has("snapList") ||
                    node.has("snaps") ||
                    node.has("snapUrls") ||
                    node.has("boltMedia") ||
                    node.has("rawMediaUrl") ||
                    node.has("originalMediaUrl")
                val videoMeta = node.optJSONObject("videoMetadata")
                val videoUrl = normalizeMediaUrl(videoMeta?.optString("contentUrl"))
                if (!hasCleanSibling &&
                    (nodeStoryId.isNullOrBlank() || nodeStoryId !in skipVideoMetaStoryIds) &&
                    videoMeta != null &&
                    videoUrl != null
                ) {
                    val synth = JSONObject().apply {
                        put("snapId", nodeStoryId ?: "vm_${videoUrl.hashCode()}")
                        put("mediaUrl", videoUrl)
                        put("thumbnailUrl", videoMeta.optString("thumbnailUrl"))
                        put("snapMediaType", "VIDEO")
                        put("timestampInSec", videoMeta.optLong("uploadDateMs", 0L))
                    }
                    postOut.add(TaggedSnap(synth, localTitle ?: "أضواء", defaultToVideo = true))
                }

                val keys = node.keys()
                while (keys.hasNext()) {
                    val key = keys.next()
                    if (isUnrelatedCreatorBranch(key)) continue
                    val child = node.opt(key) ?: continue

                    val nextBranch = when {
                        key.contains("spotlight", ignoreCase = true) -> ScanBranch.SPOTLIGHT_POST
                        key.contains("highlight", ignoreCase = true) ||
                            key.contains("savedStor", ignoreCase = true) ||
                            key.equals("profileStories", ignoreCase = true) -> ScanBranch.PINNED_STORY
                        else -> branch
                    }

                    if ((key == "snapList" || key == "snaps" || key == "storySnaps") && child is JSONArray) {
                        val targetList = when (nextBranch) {
                            ScanBranch.ACTIVE_STORY -> activeStoryOut
                            ScanBranch.PINNED_STORY -> pinnedStoryOut
                            ScanBranch.SPOTLIGHT_POST -> postOut
                        }
                        extractTaggedSnaps(
                            array = child,
                            title = localTitle,
                            out = targetList,
                            defaultToVideo = nextBranch == ScanBranch.SPOTLIGHT_POST,
                        )
                    } else {
                        deepScanForMissedSnaps(
                            node = child,
                            activeStoryOut = activeStoryOut,
                            pinnedStoryOut = pinnedStoryOut,
                            postOut = postOut,
                            skipVideoMetaStoryIds = skipVideoMetaStoryIds,
                            branch = nextBranch,
                            inheritedTitle = localTitle,
                            depth = depth + 1,
                        )
                    }
                }
            }

            is JSONArray -> {
                for (i in 0 until node.length()) {
                    deepScanForMissedSnaps(
                        node = node.opt(i),
                        activeStoryOut = activeStoryOut,
                        pinnedStoryOut = pinnedStoryOut,
                        postOut = postOut,
                        skipVideoMetaStoryIds = skipVideoMetaStoryIds,
                        branch = branch,
                        inheritedTitle = inheritedTitle,
                        depth = depth + 1,
                    )
                }
            }
        }
    }

    private fun extractSnapsDeepFromStoryObject(
        storyObj: JSONObject,
        out: MutableList<TaggedSnap>,
        depth: Int = 0,
    ) {
        if (depth > 5) return
        extractTaggedSnaps(storyObj.optJSONArray("snapList"), null, out)
        extractTaggedSnaps(storyObj.optJSONArray("snaps"), null, out)
        extractTaggedSnaps(storyObj.optJSONArray("storySnaps"), null, out)
        extractTaggedSnaps(storyObj.optJSONArray("snapItems"), null, out)
        extractTaggedSnaps(storyObj.optJSONArray("mediaList"), null, out)

        // Support nested array of stories inside a story wrapper
        val nestedStoriesArr = storyObj.optJSONArray("stories")
        if (nestedStoriesArr != null) {
            for (i in 0 until nestedStoriesArr.length()) {
                val child = nestedStoriesArr.optJSONObject(i) ?: continue
                extractSnapsDeepFromStoryObject(child, out, depth + 1)
            }
        }

        // If this object itself looks like a single direct snap item
        if (storyObj.has("snapUrls") ||
            storyObj.has("mediaUrl") ||
            storyObj.has("encodedMediaUrl") ||
            storyObj.has("snapMediaUrl")
        ) {
            out.add(TaggedSnap(storyObj, null))
        }

        val nestedKeys = listOf(
            "playerStory", "premiumStory", "story", "publicStory", "publicProfileStory",
            "liveStory", "activeStory", "encodedStory", "storyData", "storyMetadata",
            "storyCard", "storyInfo", "highlight",
        )
        for (nestedKey in nestedKeys) {
            val nested = storyObj.optJSONObject(nestedKey)
            if (nested != null) {
                extractSnapsDeepFromStoryObject(nested, out, depth + 1)
            }
        }
    }

    private fun collectPinnedHighlights(
        pageProps: JSONObject,
        out: MutableList<TaggedSnap>,
    ) {
        val containers = listOfNotNull(
            pageProps,
            pageProps.optJSONObject("userProfile"),
            pageProps.optJSONObject("userProfile")?.optJSONObject("user"),
            pageProps.optJSONObject("userProfile")?.optJSONObject("publicProfileInfo"),
            pageProps.optJSONObject("publicProfileInfo"),
            pageProps.optJSONObject("initialData"),
            pageProps.optJSONObject("data"),
        )

        val metaTimestampByStoryId = HashMap<String, Long>()
        for (container in containers) {
            for (key in PINNED_HIGHLIGHT_KEYS) {
                val arr = container.optJSONArray(key) ?: continue
                for (i in 0 until arr.length()) {
                    val entry = arr.optJSONObject(i) ?: continue
                    val sid = readNestedString(entry, "storyId")
                        ?: readNestedString(entry, "highlightId")
                        ?: readNestedString(entry, "id")
                        ?: continue
                    val ts = resolveTimestampSec(entry)
                    if (ts > 0L) {
                        metaTimestampByStoryId[sid] = maxOf(metaTimestampByStoryId[sid] ?: 0L, ts)
                    }
                }
            }
        }

        for (container in containers) {
            for (key in PINNED_HIGHLIGHT_KEYS) {
                val arr = container.optJSONArray(key) ?: continue
                parseHighlightArray(
                    array = arr,
                    defaultTitle = null,
                    isSpotlight = false,
                    out = out,
                    timestampByStoryId = metaTimestampByStoryId,
                )
            }
        }
    }

    private fun collectSpotlights(
        pageProps: JSONObject,
        out: MutableList<TaggedSnap>,
        skippedDuplicateUrls: MutableSet<String>? = null,
    ): Set<String> {
        val cleanSpotlightKeys = listOf(
            "spotlightHighlights",
            "spotlights",
            "spotlightStories",
        )
        val fallbackMetadataKeys = listOf(
            "spotlightStoryMetadata",
        )

        val containers = listOfNotNull(
            pageProps,
            pageProps.optJSONObject("userProfile"),
            pageProps.optJSONObject("userProfile")?.optJSONObject("user"),
            pageProps.optJSONObject("userProfile")?.optJSONObject("publicProfileInfo"),
            pageProps.optJSONObject("publicProfileInfo"),
            pageProps.optJSONObject("spotlightFeed"),
            pageProps.optJSONObject("initialData"),
            pageProps.optJSONObject("data"),
        )

        val cleanStoryIds = LinkedHashSet<String>()

        // Pre-index engagement/view counts AND publish timestamps from spotlightStoryMetadata so clean spotlightHighlights inherit both
        val metaViewsByStoryId = HashMap<String, Long>()
        val metaTimestampByStoryId = HashMap<String, Long>()
        for (container in containers) {
            for (key in fallbackMetadataKeys) {
                val arr = container.optJSONArray(key) ?: continue
                for (i in 0 until arr.length()) {
                    val entry = arr.optJSONObject(i) ?: continue
                    val sid = readNestedString(entry, "storyId")
                        ?: readNestedString(entry, "highlightId")
                        ?: readNestedString(entry, "id")
                        ?: continue
                    val count = extractEngagementCount(entry)
                    if (count > 0L) {
                        metaViewsByStoryId[sid] = maxOf(metaViewsByStoryId[sid] ?: 0L, count)
                    }
                    val ts = resolveTimestampSec(entry)
                    if (ts > 0L) {
                        metaTimestampByStoryId[sid] = maxOf(metaTimestampByStoryId[sid] ?: 0L, ts)
                    }
                }
            }
        }

        // Pass 1: Extract CLEAN unwatermarked `snapUrls.mediaUrl` from spotlightHighlights first
        val cleanBeforeSize = out.size
        for (container in containers) {
            for (key in cleanSpotlightKeys) {
                val arr = container.optJSONArray(key) ?: continue
                parseHighlightArray(
                    array = arr,
                    defaultTitle = "أضواء",
                    isSpotlight = true,
                    out = out,
                    collectedStoryIds = cleanStoryIds,
                    engagementByStoryId = metaViewsByStoryId,
                    timestampByStoryId = metaTimestampByStoryId,
                )
            }
        }

        // Collect both exact and canonical thumbnail keys of clean unwatermarked videos so Pass 2
        // never duplicates them with watermarked `videoMetadata.contentUrl` entries even if
        // storyId formats, query params, or resize suffixes differ.
        val cleanThumbnails = LinkedHashSet<String>()
        val cleanCanonicalThumbs = LinkedHashSet<String>()
        for (idx in cleanBeforeSize until out.size) {
            val snap = out[idx].json
            val snapUrls = snap.optJSONObject("snapUrls")
            val thumb = normalizeMediaUrl(
                readNestedString(snapUrls, "mediaPreviewUrl")
                    ?: readNestedString(snap, "thumbnailUrl")
                    ?: readNestedString(snap, "previewUrl")
            )
            if (thumb != null) {
                cleanThumbnails.add(thumb)
                canonicalThumbnailKey(thumb)?.let { cleanCanonicalThumbs.add(it) }
            }
        }

        // Pass 2: Also include `spotlightStoryMetadata` entries whose storyId AND thumbnail weren't already extracted cleanly
        for (container in containers) {
            for (key in fallbackMetadataKeys) {
                val arr = container.optJSONArray(key) ?: continue
                parseHighlightArray(
                    array = arr,
                    defaultTitle = "أضواء",
                    isSpotlight = true,
                    out = out,
                    skipStoryIds = cleanStoryIds,
                    skipThumbnails = cleanThumbnails,
                    skipCanonicalThumbnails = cleanCanonicalThumbs,
                    skipVideoMetadataFallback = false,
                    skippedDuplicateUrls = skippedDuplicateUrls,
                    engagementByStoryId = metaViewsByStoryId,
                    timestampByStoryId = metaTimestampByStoryId,
                )
            }
        }

        return cleanStoryIds
    }

    private fun parseHighlightArray(
        array: JSONArray,
        defaultTitle: String?,
        isSpotlight: Boolean,
        out: MutableList<TaggedSnap>,
        collectedStoryIds: MutableSet<String>? = null,
        skipStoryIds: Set<String> = emptySet(),
        skipThumbnails: Set<String> = emptySet(),
        skipCanonicalThumbnails: Set<String> = emptySet(),
        skipVideoMetadataFallback: Boolean = false,
        skippedDuplicateUrls: MutableSet<String>? = null,
        engagementByStoryId: Map<String, Long> = emptyMap(),
        timestampByStoryId: Map<String, Long> = emptyMap(),
    ) {
        for (i in 0 until array.length()) {
            val entry = array.optJSONObject(i) ?: continue
            val entryStoryId = readNestedString(entry, "storyId")
                ?: readNestedString(entry, "highlightId")
                ?: readNestedString(entry, "id")
            val entryVideoThumb = normalizeMediaUrl(entry.optJSONObject("videoMetadata")?.optString("thumbnailUrl"))
                ?: normalizeMediaUrl(readNestedString(entry, "thumbnailUrl"))
            val entryCanonThumb = canonicalThumbnailKey(entryVideoThumb)
            val alreadyCleanById = !entryStoryId.isNullOrBlank() && entryStoryId in skipStoryIds
            val alreadyCleanByThumb = entryVideoThumb != null && (
                entryVideoThumb in skipThumbnails ||
                    (entryCanonThumb != null && entryCanonThumb in skipCanonicalThumbnails)
                )
            if (alreadyCleanById || alreadyCleanByThumb) {
                if (skippedDuplicateUrls != null) {
                    val vm = entry.optJSONObject("videoMetadata")
                    normalizeMediaUrl(vm?.optString("contentUrl"))?.let { skippedDuplicateUrls.add(it) }
                    normalizeMediaUrl(vm?.optString("thumbnailUrl"))?.let { skippedDuplicateUrls.add(it) }
                    normalizeMediaUrl(readNestedString(entry, "contentUrl"))?.let { skippedDuplicateUrls.add(it) }
                    normalizeMediaUrl(readNestedString(entry, "mediaUrl"))?.let { skippedDuplicateUrls.add(it) }
                    normalizeMediaUrl(readNestedString(entry, "thumbnailUrl"))?.let { skippedDuplicateUrls.add(it) }
                }
                continue
            }

            val entryTitle = readNestedString(entry, "storyTitle")
                ?: readNestedString(entry, "title")
                ?: entry.optJSONObject("videoMetadata")?.optString("description")?.takeIf { it.isNotBlank() }
                ?: defaultTitle
            val entryEngagement = maxOf(
                extractEngagementCount(entry),
                entryStoryId?.let { engagementByStoryId[it] } ?: 0L,
            )
            val entryTimestampSec = maxOf(
                resolveTimestampSec(entry),
                entryStoryId?.let { timestampByStoryId[it] } ?: 0L,
            )

            val snapList = entry.optJSONArray("snapList")
                ?: entry.optJSONArray("snaps")
                ?: entry.optJSONArray("storySnaps")
                ?: entry.optJSONObject("story")?.optJSONArray("snapList")
                ?: entry.optJSONObject("highlight")?.optJSONArray("snapList")
                ?: entry.optJSONObject("savedStory")?.optJSONArray("snapList")
                ?: entry.optJSONObject("playerStory")?.optJSONArray("snapList")

            if (snapList != null && snapList.length() > 0) {
                if (skippedDuplicateUrls != null) {
                    normalizeMediaUrl(entry.optJSONObject("videoMetadata")?.optString("contentUrl"))
                        ?.let { skippedDuplicateUrls.add(it) }
                }
                if (!entryStoryId.isNullOrBlank()) collectedStoryIds?.add(entryStoryId)
                extractTaggedSnaps(
                    array = snapList,
                    title = entryTitle,
                    out = out,
                    defaultToVideo = isSpotlight,
                    inheritedEngagement = entryEngagement,
                    inheritedTimestampSec = entryTimestampSec,
                )
            } else if (
                entry.has("snapUrls") ||
                entry.has("mediaUrl") ||
                entry.has("encodedMediaUrl") ||
                entry.has("videoMetadata") ||
                entry.has("contentUrl")
            ) {
                val hasCleanEntryUrl = entry.has("snapUrls") ||
                    entry.has("boltMedia") ||
                    entry.has("rawMediaUrl") ||
                    entry.has("originalMediaUrl") ||
                    entry.has("mediaUrl") ||
                    entry.has("encodedMediaUrl")
                val videoMeta = entry.optJSONObject("videoMetadata")
                val videoContentUrl = normalizeMediaUrl(videoMeta?.optString("contentUrl"))
                if (hasCleanEntryUrl) {
                    // Prefer clean unwatermarked `snapUrls`/`mediaUrl` over watermarked `videoMetadata.contentUrl`
                    // and blacklist the watermarked sibling URL so raw CDN sweeps never re-add it.
                    if (skippedDuplicateUrls != null && videoContentUrl != null) {
                        skippedDuplicateUrls.add(videoContentUrl)
                    }
                    if (!entryStoryId.isNullOrBlank()) collectedStoryIds?.add(entryStoryId)
                    out.add(
                        TaggedSnap(
                            json = entry,
                            title = entryTitle,
                            defaultToVideo = isSpotlight,
                            engagementCount = entryEngagement,
                            inheritedTimestampSec = entryTimestampSec,
                        )
                    )
                } else if (videoMeta != null && videoContentUrl != null) {
                    if (skipVideoMetadataFallback) continue
                    val synth = JSONObject().apply {
                        put("snapId", entryStoryId ?: "spot_$i")
                        put("mediaUrl", videoContentUrl)
                        put("thumbnailUrl", videoMeta.optString("thumbnailUrl"))
                        put("snapMediaType", "VIDEO")
                        val metaTs = resolveTimestampSec(videoMeta).takeIf { it > 0L } ?: entryTimestampSec
                        put("timestampInSec", metaTs)
                    }
                    out.add(
                        TaggedSnap(
                            json = synth,
                            title = entryTitle,
                            defaultToVideo = true,
                            engagementCount = entryEngagement,
                            inheritedTimestampSec = entryTimestampSec,
                        )
                    )
                } else {
                    if (!entryStoryId.isNullOrBlank()) collectedStoryIds?.add(entryStoryId)
                    out.add(
                        TaggedSnap(
                            json = entry,
                            title = entryTitle,
                            defaultToVideo = isSpotlight,
                            engagementCount = entryEngagement,
                            inheritedTimestampSec = entryTimestampSec,
                        )
                    )
                }
            } else if (!isSpotlight) {
                // Keep cover image of a Highlight / Saved Story album if no inline snapList was embedded
                val coverUrl = normalizeMediaUrl(
                    readNestedString(entry, "thumbnailUrl")
                        ?: readNestedString(entry, "coverUrl")
                        ?: readNestedString(entry, "mediaPreviewUrl")
                )
                if (coverUrl != null && !isIgnoredAssetUrl(coverUrl)) {
                    val coverSnap = JSONObject().apply {
                        put("snapId", entryStoryId ?: "hl_cover_$i")
                        put("mediaUrl", coverUrl)
                        put("thumbnailUrl", coverUrl)
                        put("snapMediaType", "IMAGE")
                        if (entryTimestampSec > 0L) {
                            put("timestampInSec", entryTimestampSec)
                        }
                    }
                    out.add(
                        TaggedSnap(
                            json = coverSnap,
                            title = entryTitle,
                            defaultToVideo = false,
                            engagementCount = entryEngagement,
                            inheritedTimestampSec = entryTimestampSec,
                        )
                    )
                }
            }
        }
    }

    private fun parseArtistProfile(
        pageProps: JSONObject,
        targetUsername: String = ArtistProfile.RAHMA_USERNAME,
    ): ArtistProfile {
        val userProfile = pageProps.optJSONObject("userProfile")
        val publicInfo = userProfile?.optJSONObject("publicProfileInfo")
            ?: userProfile?.optJSONObject("user")?.optJSONObject("publicProfileInfo")
            ?: pageProps.optJSONObject("publicProfileInfo")
        val userInfo = userProfile?.optJSONObject("userInfo")

        val fallbackName = if (targetUsername.equals(ArtistProfile.RAHMA_USERNAME, ignoreCase = true)) {
            "رحمة رياض"
        } else {
            "@$targetUsername"
        }

        val title = publicInfo?.optString("title")?.takeIf { it.isNotBlank() }
            ?: userInfo?.optString("displayName")?.takeIf { it.isNotBlank() }
            ?: fallbackName

        val bio = publicInfo?.optString("bio")?.takeIf { it.isNotBlank() }.orEmpty()

        val avatar = normalizeMediaUrl(publicInfo?.optString("profilePictureUrl"))
            ?: normalizeMediaUrl(publicInfo?.optString("squareHeroImageUrl"))
            ?: normalizeMediaUrl(
                userInfo?.optJSONObject("bitmoji3d")?.optJSONObject("avatarImage")?.optString("url")
            )

        val hero = normalizeMediaUrl(publicInfo?.optString("squareHeroImageUrl"))
            ?: normalizeMediaUrl(publicInfo?.optString("profilePictureUrl"))

        val subscriberRaw = publicInfo?.optString("subscriberCount")?.takeIf { it.isNotBlank() }
            ?: publicInfo?.optLong("subscriberCount", -1L)
                ?.takeIf { it > 0L }?.toString()

        return ArtistProfile(
            username = targetUsername,
            displayName = title,
            bio = bio,
            avatarUrl = avatar,
            heroUrl = hero,
            subscriberCount = subscriberRaw,
            profileUrl = ArtistProfile.profileUrlFor(targetUsername),
        )
    }

    private fun hasRealProfileInfo(profile: ArtistProfile, rawJson: String): Boolean {
        return profile.avatarUrl != null ||
            profile.bio.isNotBlank() ||
            rawJson.contains("publicProfileInfo", ignoreCase = true)
    }

    private fun findActiveStoryRecursively(
        node: Any?,
        out: MutableList<TaggedSnap>,
        depth: Int = 0,
    ) {
        if (depth > 12 || node == null) return
        when (node) {
            is JSONObject -> {
                val storyKeyNames = setOf(
                    "story", "publicStory", "publicProfileStory", "userStory", "liveStory",
                    "preselectedStory", "playerStory", "activeStory", "webStory"
                )
                val keys = node.keys()
                while (keys.hasNext()) {
                    val key = keys.next()
                    if (isUnrelatedCreatorBranch(key)) continue
                    val value = node.opt(key)
                    if (key in storyKeyNames && value is JSONObject) {
                        extractSnapsDeepFromStoryObject(value, out)
                    }
                }
                val keysSecondPass = node.keys()
                while (keysSecondPass.hasNext()) {
                    val key = keysSecondPass.next()
                    if (isUnrelatedCreatorBranch(key) ||
                        key.contains("spotlight", ignoreCase = true) ||
                        key.contains("highlight", ignoreCase = true) ||
                        key.contains("savedStor", ignoreCase = true)
                    ) {
                        continue
                    }
                    val value = node.opt(key)
                    if ((key == "snapList" || key == "storySnaps") && value is JSONArray) {
                        extractTaggedSnaps(value, null, out)
                    } else {
                        findActiveStoryRecursively(value, out, depth + 1)
                    }
                }
            }

            is JSONArray -> {
                for (i in 0 until node.length()) {
                    findActiveStoryRecursively(node.opt(i), out, depth + 1)
                }
            }
        }
    }

    private fun extractTaggedSnaps(
        array: JSONArray?,
        title: String?,
        out: MutableList<TaggedSnap>,
        defaultToVideo: Boolean = false,
        inheritedEngagement: Long = 0L,
        inheritedTimestampSec: Long = 0L,
    ) {
        if (array == null) return
        for (i in 0 until array.length()) {
            val obj = array.optJSONObject(i) ?: continue
            val snapEngagement = maxOf(inheritedEngagement, extractEngagementCount(obj))
            out.add(
                TaggedSnap(
                    json = obj,
                    title = title,
                    defaultToVideo = defaultToVideo,
                    engagementCount = snapEngagement,
                    inheritedTimestampSec = inheritedTimestampSec,
                )
            )
        }
    }

    private fun extractEngagementCount(obj: JSONObject?, depth: Int = 0): Long {
        if (obj == null || depth > 2) return 0L
        var best = 0L
        val directKeys = listOf(
            "viewCount",
            "views",
            "playCount",
            "watchCount",
            "boostCount",
            "likeCount",
            "shareCount",
            "recommendCount",
            "userInteractionCount",
        )
        for (key in directKeys) {
            val parsed = parsePositiveLong(obj.opt(key))
            if (parsed > best) best = parsed
        }
        val interaction = obj.opt("interactionStatistic")
        when (interaction) {
            is JSONObject -> {
                val count = parsePositiveLong(interaction.opt("userInteractionCount"))
                if (count > best) best = count
            }
            is JSONArray -> {
                for (i in 0 until interaction.length()) {
                    val entry = interaction.optJSONObject(i) ?: continue
                    val count = parsePositiveLong(entry.opt("userInteractionCount"))
                    if (count > best) best = count
                }
            }
        }
        listOf("engagementStats", "stats", "metrics", "videoMetadata", "storyStats").forEach { childKey ->
            val nested = obj.optJSONObject(childKey)
            if (nested != null) {
                val nestedBest = extractEngagementCount(nested, depth + 1)
                if (nestedBest > best) best = nestedBest
            }
        }
        return best
    }

    private fun parsePositiveLong(raw: Any?): Long {
        return when (raw) {
            is Number -> raw.toLong().coerceAtLeast(0L)
            is String -> raw.trim().replace(",", "").toLongOrNull()?.coerceAtLeast(0L) ?: 0L
            is JSONObject -> parsePositiveLong(raw.opt("value"))
            else -> 0L
        }
    }

    private fun parseLooseTextForStoriesAndPosts(
        text: String,
        fallbackProfile: ArtistProfile,
        isDedicatedStoryPage: Boolean = false,
        skippedDuplicateUrls: MutableSet<String>? = null,
    ): StoriesPayload? {
        if (text.isBlank()) return null

        val trimmed = text.trim()
        if (trimmed.startsWith("{") && trimmed.endsWith("}")) {
            runCatching { parseNextData(trimmed, fallbackProfile.username, skippedDuplicateUrls) }.onSuccess { parsed ->
                if (parsed.stories.isNotEmpty() || parsed.pinnedStories.isNotEmpty() || parsed.posts.isNotEmpty()) {
                    return parsed
                }
            }
        }

        val activeStorySnaps = mutableListOf<TaggedSnap>()
        val pinnedStorySnaps = mutableListOf<TaggedSnap>()
        val postSnaps = mutableListOf<TaggedSnap>()

        // 1. Pinned Stories (Saved Stories / "القصص" tab: curatedHighlights, storyHighlights, savedStories...)
        PINNED_HIGHLIGHT_KEYS.forEach { key ->
            extractJsonArraysForKey(text, key).forEach { arr ->
                parseHighlightArray(
                    array = arr,
                    defaultTitle = null,
                    isSpotlight = false,
                    out = pinnedStorySnaps,
                )
            }
        }

        // 2. Spotlight Posts — extract clean `snapUrls` arrays first, only fall back to `spotlightStoryMetadata` if needed
        val looseCleanStoryIds = LinkedHashSet<String>()
        val looseBeforeClean = postSnaps.size
        listOf(
            "spotlightHighlights",
            "spotlights",
            "spotlightStories",
        ).forEach { key ->
            extractJsonArraysForKey(text, key).forEach { arr ->
                parseHighlightArray(
                    array = arr,
                    defaultTitle = "أضواء",
                    isSpotlight = true,
                    out = postSnaps,
                    collectedStoryIds = looseCleanStoryIds,
                )
            }
        }
        val looseHasClean = postSnaps.size > looseBeforeClean
        extractJsonArraysForKey(text, "spotlightStoryMetadata").forEach { arr ->
            parseHighlightArray(
                array = arr,
                defaultTitle = "أضواء",
                isSpotlight = true,
                out = postSnaps,
                skipStoryIds = looseCleanStoryIds,
                skipVideoMetadataFallback = looseHasClean && looseCleanStoryIds.isEmpty(),
                skippedDuplicateUrls = skippedDuplicateUrls,
            )
        }

        // 3. Active 24h Stories
        listOf(
            "story", "publicStory", "publicProfileStory", "profileStory", "userStory",
            "liveStory", "activeStory", "preselectedStory", "playerStory", "webStory",
            "storyPlayer", "storyInfo", "storyCard", "encodedStory",
        ).forEach { key ->
            extractJsonObjectsForKey(text, key).forEach { storyObj ->
                extractSnapsDeepFromStoryObject(storyObj, activeStorySnaps)
            }
        }

        // 4. Remaining `snapList` arrays whose items are NOT already in pinnedStorySnaps or postSnaps
        val pinnedUrlsSoFar = buildStoryItems(pinnedStorySnaps, ContentSection.STORIES, StorySubSection.PINNED)
            .map { it.mediaUrl }.toSet()
        val postUrlsSoFar = buildStoryItems(postSnaps, ContentSection.POSTS, StorySubSection.ACTIVE)
            .map { it.mediaUrl }.toSet()
        val activeUrlsSoFar = buildStoryItems(activeStorySnaps, ContentSection.STORIES, StorySubSection.ACTIVE)
            .map { it.mediaUrl }.toMutableSet()

        extractJsonArraysForKey(text, "snapList").forEach { arr ->
            val temp = mutableListOf<TaggedSnap>()
            extractTaggedSnaps(arr, null, temp)
            temp.forEach { taggedSnap ->
                val builtOne = buildStoryItems(
                    listOf(taggedSnap),
                    ContentSection.STORIES,
                    StorySubSection.ACTIVE,
                ).firstOrNull()
                val url = builtOne?.mediaUrl
                if (url != null && url !in pinnedUrlsSoFar && url !in postUrlsSoFar && activeUrlsSoFar.add(url)) {
                    activeStorySnaps.add(taggedSnap)
                }
            }
        }

        // 5. Recover any stray `snapUrls` objects missed by outer wrappers
        val knownUrls = pinnedUrlsSoFar + postUrlsSoFar + activeUrlsSoFar
        extractJsonObjectsForKey(text, "snapUrls").forEachIndexed { idx, snapUrlsObj ->
            val rawUrl = readNestedString(snapUrlsObj, "mediaUrl")
                ?: readNestedString(snapUrlsObj, "encodedMediaUrl")
                ?: readNestedString(snapUrlsObj, "streamingMediaUrl")
                ?: readNestedString(snapUrlsObj, "boltMediaUrl")
            val norm = normalizeMediaUrl(rawUrl)
            if (norm != null && norm !in knownUrls) {
                val wrapper = JSONObject().apply {
                    put("snapId", "xhr_snap_$idx")
                    put("snapUrls", snapUrlsObj)
                }
                if (isDedicatedStoryPage) {
                    activeStorySnaps.add(TaggedSnap(wrapper, null))
                } else {
                    postSnaps.add(TaggedSnap(wrapper, null))
                }
            }
        }

        val activeStories = buildStoryItems(activeStorySnaps, ContentSection.STORIES, StorySubSection.ACTIVE)
        val activeUrlSet = activeStories.map { it.mediaUrl }.toSet()

        val pinnedStories = buildStoryItems(pinnedStorySnaps, ContentSection.STORIES, StorySubSection.PINNED)
            .filterNot { it.mediaUrl in activeUrlSet }
            .mapIndexed { idx, item -> item.copy(index = idx) }
        val allStoryUrls = activeUrlSet + pinnedStories.map { it.mediaUrl }

        val posts = buildStoryItems(postSnaps, ContentSection.POSTS, StorySubSection.ACTIVE)
            .filterNot { it.mediaUrl in allStoryUrls }
            .mapIndexed { idx, item -> item.copy(index = idx) }

        if (activeStories.isEmpty() && pinnedStories.isEmpty() && posts.isEmpty()) return null
        return StoriesPayload(
            profile = fallbackProfile,
            stories = activeStories,
            pinnedStories = pinnedStories,
            posts = posts,
        )
    }

    private fun extractJsonArraysForKey(text: String, key: String): List<JSONArray> {
        val result = mutableListOf<JSONArray>()
        val token = "\"$key\":"
        var searchFrom = 0
        while (searchFrom < text.length) {
            val idx = text.indexOf(token, startIndex = searchFrom)
            if (idx == -1) break
            val bracketStart = skipWhitespace(text, idx + token.length)
            if (bracketStart < text.length && text[bracketStart] == '[') {
                val end = findMatchingDelimiter(text, bracketStart, '[', ']')
                if (end != -1) {
                    runCatching { JSONArray(text.substring(bracketStart, end + 1)) }
                        .onSuccess { result.add(it) }
                    searchFrom = end + 1
                    continue
                }
            }
            searchFrom = idx + token.length
        }
        return result
    }

    internal fun extractJsonObjectsForKey(text: String, key: String): List<JSONObject> {
        val result = mutableListOf<JSONObject>()
        val token = "\"$key\":"
        var searchFrom = 0
        while (searchFrom < text.length) {
            val idx = text.indexOf(token, startIndex = searchFrom)
            if (idx == -1) break
            val braceStart = skipWhitespace(text, idx + token.length)
            if (braceStart < text.length && text[braceStart] == '{') {
                val end = findMatchingDelimiter(text, braceStart, '{', '}')
                if (end != -1) {
                    runCatching { JSONObject(text.substring(braceStart, end + 1)) }
                        .onSuccess { result.add(it) }
                    searchFrom = end + 1
                    continue
                }
            }
            searchFrom = idx + token.length
        }
        return result
    }

    private fun skipWhitespace(text: String, start: Int): Int {
        var i = start
        while (i < text.length && text[i].isWhitespace()) i++
        return i
    }

    private fun findMatchingDelimiter(text: String, start: Int, open: Char, close: Char): Int {
        var depth = 0
        var inString = false
        var escaped = false
        for (i in start until text.length) {
            val c = text[i]
            if (escaped) {
                escaped = false
                continue
            }
            if (c == '\\' && inString) {
                escaped = true
                continue
            }
            if (c == '"') {
                inString = !inString
                continue
            }
            if (!inString) {
                if (c == open) depth++
                else if (c == close) {
                    depth--
                    if (depth == 0) return i
                }
            }
        }
        return -1
    }

    private fun unescapeEmbeddedJson(raw: String): String {
        var text = raw
        repeat(2) {
            if (text.contains("\\\"snapList\\\"") ||
                text.contains("\\\"snapUrls\\\"") ||
                text.contains("\\\"curatedHighlights\\\"") ||
                text.contains("\\\"savedStories\\\"") ||
                text.contains("\\\"storyHighlights\\\"") ||
                text.contains("\\\"highlightId\\\"") ||
                text.contains("\\\"storyId\\\"") ||
                text.contains("\\\"spotlightHighlights\\\"") ||
                text.contains("\\\"mediaUrl\\\"")
            ) {
                text = text
                    .replace("\\\\\"", "\"")
                    .replace("\\\"", "\"")
                    .replace("\\\\/", "/")
                    .replace("\\/", "/")
            }
        }
        return text
            .replace("\\u0026", "&")
            .replace("\\u002F", "/")
            .replace("\\u002f", "/")
    }

    private fun buildStoryItems(
        taggedSnaps: List<TaggedSnap>,
        section: ContentSection,
        subSection: StorySubSection,
    ): List<StoryItem> {
        val seenUrls = LinkedHashSet<String>()
        val rawItems = mutableListOf<StoryItem>()

        taggedSnaps.forEachIndexed { idx, tagged ->
            val snap = tagged.json
            val snapUrls = snap.optJSONObject("snapUrls")
            val mediaObj = snap.optJSONObject("media") ?: snap.optJSONObject("mediaInfo")
            val boltObj = snap.optJSONObject("boltMedia")

            val rawMediaUrl = readNestedString(snapUrls, "rawMediaUrl")
                ?: readNestedString(snapUrls, "originalMediaUrl")
                ?: readNestedString(snapUrls, "mediaUrl")
                ?: readNestedString(snapUrls, "encodedMediaUrl")
                ?: readNestedString(snapUrls, "streamingMediaUrl")
                ?: readNestedString(snapUrls, "boltMediaUrl")
                ?: readNestedString(snapUrls, "url")
                ?: readNestedString(boltObj, "rawMediaUrl")
                ?: readNestedString(boltObj, "mediaUrl")
                ?: readNestedString(boltObj, "url")
                ?: readNestedString(snap, "rawMediaUrl")
                ?: readNestedString(snap, "originalMediaUrl")
                ?: readNestedString(snap, "mediaUrl")
                ?: readNestedString(snap, "snapMediaUrl")
                ?: readNestedString(snap, "encodedMediaUrl")
                ?: readNestedString(snap, "streamingMediaUrl")
                ?: readNestedString(snap, "boltMediaUrl")
                ?: readNestedString(snap, "videoUrl")
                ?: readNestedString(snap, "imageUrl")
                ?: readNestedString(mediaObj, "rawMediaUrl")
                ?: readNestedString(mediaObj, "originalMediaUrl")
                ?: readNestedString(mediaObj, "mediaUrl")
                ?: readNestedString(mediaObj, "videoUrl")
                ?: readNestedString(mediaObj, "imageUrl")
                ?: readNestedString(mediaObj, "url")
                ?: readNestedString(snap, "contentUrl")
                ?: readNestedString(snapUrls, "mediaPreviewUrl")
                ?: readNestedString(snap, "mediaPreviewUrl")
                ?: return@forEachIndexed

            val mediaUrl = normalizeMediaUrl(rawMediaUrl) ?: return@forEachIndexed
            if (isIgnoredAssetUrl(mediaUrl) || !seenUrls.add(mediaUrl)) {
                return@forEachIndexed
            }

            val rawThumb = readNestedString(snapUrls, "mediaPreviewUrl")
                ?: readNestedString(snap, "thumbnailUrl")
                ?: readNestedString(snap, "previewUrl")
                ?: readNestedString(mediaObj, "thumbnailUrl")

            val thumbUrl = normalizeMediaUrl(rawThumb) ?: mediaUrl

            val snapId = readNestedString(snap, "snapId")
                ?: readNestedString(snap, "id")
                ?: "$idx"

            // Guarantee 100% unique Compose grid key across Active Stories, Pinned Stories, and Posts
            val urlHash = mediaUrl.hashCode().toUInt().toString(16)
            val prefix = if (section == ContentSection.STORIES) {
                "${subSection.name.lowercase(Locale.US)}_story"
            } else {
                "posts"
            }
            val uniqueId = "${prefix}_${snapId}_$urlHash"

            val mediaType = resolveMediaType(snap, mediaUrl, thumbUrl, tagged.defaultToVideo)
            val timestampSec = resolveTimestampSec(snap).takeIf { it > 0L } ?: tagged.inheritedTimestampSec
            val durationSec = resolveDurationSec(snap)
            val viewCount = maxOf(tagged.engagementCount, extractEngagementCount(snap))

            rawItems.add(
                StoryItem(
                    id = uniqueId,
                    index = idx,
                    mediaUrl = mediaUrl,
                    thumbnailUrl = thumbUrl,
                    mediaType = mediaType,
                    timestampSec = timestampSec,
                    durationSec = durationSec,
                    section = section,
                    storySubSection = subSection,
                    title = tagged.title,
                    viewCount = viewCount,
                )
            )
        }

        return finalizeItems(rawItems, section, subSection)
    }

    private fun finalizeItems(
        items: List<StoryItem>,
        section: ContentSection,
        subSection: StorySubSection = StorySubSection.ACTIVE,
        targetUsername: String = ArtistProfile.RAHMA_USERNAME,
    ): List<StoryItem> {
        val ordered = if (
            section == ContentSection.STORIES &&
            subSection == StorySubSection.ACTIVE &&
            items.isNotEmpty() &&
            items.all { it.timestampSec > 0L }
        ) {
            items.sortedBy { it.timestampSec }
        } else {
            items
        }
        return ordered.mapIndexed { orderIdx, item ->
            item.copy(
                index = orderIdx,
                section = section,
                storySubSection = subSection,
                title = sanitizeMediaTitle(item.title, targetUsername),
            )
        }
    }

    private fun sanitizeMediaTitle(raw: String?, targetUsername: String = ArtistProfile.RAHMA_USERNAME): String? {
        if (raw.isNullOrBlank()) return null
        var cleaned = raw.replace(Regex("@?rahmariad", RegexOption.IGNORE_CASE), "")
        if (targetUsername.isNotBlank() && !targetUsername.equals(ArtistProfile.RAHMA_USERNAME, ignoreCase = true)) {
            cleaned = cleaned.replace(Regex("@?${Regex.escape(targetUsername)}", RegexOption.IGNORE_CASE), "")
        }
        cleaned = cleaned
            .replace(Regex("\\s{2,}"), " ")
            .trim(' ', '-', '|', '•', '(', ')')
        return cleaned.takeIf { it.isNotBlank() }
    }

    internal fun normalizeMediaUrl(raw: String?): String? {
        if (raw.isNullOrBlank()) return null
        val cleaned = raw.trim()
            .replace("\\/", "/")
            .replace("\\u0026", "&")
            .replace("\\u002F", "/")
            .replace("\\u002f", "/")
        return cleaned.takeIf {
            it.startsWith("https://", ignoreCase = true) ||
                it.startsWith("http://", ignoreCase = true)
        }
    }

    /**
     * Normalizes a Snapchat CDN thumbnail URL to its underlying asset key so identical clean and
     * watermarked video entries match even when query tokens, resize suffixes (`.256.`, `.410.`,
     * `._RS0,640_FMjpeg`), or image formats differ.
     */
    internal fun canonicalThumbnailKey(rawUrl: String?): String? {
        val normalized = normalizeMediaUrl(rawUrl) ?: return null
        val noQuery = normalized.substringBefore('?').substringBefore('#').lowercase(Locale.US)
        val path = noQuery.substringAfter("://").substringAfter('/', missingDelimiterValue = "")
        if (path.isBlank()) return null
        return path
            .replace(Regex("""\._rs[^/]*$"""), "")
            .replace(Regex("""\.(256|400|410|1023|1034|1322|27)\b"""), "")
            .replace(Regex("""_fm(jpeg|jpg|png|webp)$"""), "")
            .replace(Regex("""\.(jpg|jpeg|png|webp|mp4)$"""), "")
            .trim('/')
            .takeIf { it.length >= 6 }
    }

    private fun isIgnoredAssetUrl(url: String): Boolean {
        val lower = url.lowercase(Locale.US)
        return lower.contains("bitmoji") ||
            lower.contains("snapcode") ||
            lower.contains("favicon") ||
            lower.contains("/static/") ||
            lower.contains("avatar") ||
            lower.endsWith(".js") ||
            lower.endsWith(".css") ||
            lower.endsWith(".svg") ||
            lower.endsWith(".woff2")
    }

    private fun isLikelySnapchatPhotoUrl(url: String): Boolean {
        val lower = url.lowercase(Locale.US)
        return lower.contains(".400.") ||
            lower.contains(".1023.") ||
            lower.contains(".256.") ||
            lower.contains(".410.") ||
            lower.contains("aps/bolt/") ||
            lower.contains("_fmjpeg") ||
            lower.contains("_fmpng") ||
            lower.contains("_fmwebp") ||
            lower.endsWith(".jpg") ||
            lower.endsWith(".jpeg") ||
            lower.endsWith(".png") ||
            lower.endsWith(".webp")
    }

    private fun isLikelySnapchatVideoUrl(url: String): Boolean {
        val lower = url.lowercase(Locale.US)
        if (isLikelySnapchatPhotoUrl(lower)) {
            return false
        }
        return lower.contains(".1322.") ||
            lower.contains(".1034.") ||
            lower.contains(".27.") ||
            lower.contains("irzxsoy") ||
            lower.contains(".mp4") ||
            lower.contains(".m3u8") ||
            lower.contains(".mov") ||
            lower.contains("/video/") ||
            lower.contains("bolt-gcdn.sc-cdn.net")
    }

    internal fun readNestedString(obj: JSONObject?, key: String): String? {
        if (obj == null || !obj.has(key)) return null
        val value = obj.opt(key) ?: return null
        return when (value) {
            is String -> value.takeIf { it.isNotBlank() }
            is JSONObject -> {
                value.optString("value").takeIf { it.isNotBlank() }
                    ?: value.optString("url").takeIf { it.isNotBlank() }
            }
            else -> null
        }
    }

    private fun resolveMediaType(
        snap: JSONObject,
        mediaUrl: String,
        thumbUrl: String,
        defaultToVideo: Boolean = false,
    ): MediaType {
        val rawType = snap.opt("snapMediaType") ?: snap.opt("mediaType")
        when (rawType) {
            is Number -> {
                return when (rawType.toInt()) {
                    1, 2 -> MediaType.VIDEO
                    else -> MediaType.PHOTO
                }
            }

            is String -> {
                val upper = rawType.uppercase(Locale.US)
                if (upper == "1" || upper == "2" || upper.contains("VIDEO")) {
                    return MediaType.VIDEO
                }
                if (upper == "0" || upper.contains("IMAGE") || upper.contains("PHOTO")) {
                    return MediaType.PHOTO
                }
            }
        }

        if (isLikelySnapchatPhotoUrl(mediaUrl)) {
            return MediaType.PHOTO
        }
        if (isLikelySnapchatVideoUrl(mediaUrl)) {
            return MediaType.VIDEO
        }
        if (thumbUrl != mediaUrl && (thumbUrl.contains("aps/bolt/") || thumbUrl.contains(".410."))) {
            return MediaType.VIDEO
        }
        return if (defaultToVideo) MediaType.VIDEO else MediaType.PHOTO
    }

    private fun resolveTimestampSec(snap: JSONObject, depth: Int = 0): Long {
        if (depth > 2) return 0L
        val candidates: List<Any?> = listOf(
            snap.opt("timestampInSec"),
            snap.opt("timestamp"),
            snap.opt("timestampMs"),
            snap.opt("timestampInMs"),
            snap.opt("creationTimestampMs"),
            snap.opt("creationTimestampSec"),
            snap.opt("createTimestampMs"),
            snap.opt("createdTimestampMs"),
            snap.opt("createdTimestampSec"),
            snap.opt("uploadDateMs"),
            snap.opt("uploadDate"),
            snap.opt("datePublished"),
            snap.opt("dateCreated"),
            snap.opt("dateModified"),
            snap.opt("createTime"),
            snap.opt("createdAt"),
            snap.opt("publishTime"),
            snap.opt("publishTimestampMs"),
            snap.opt("publishedAt"),
            snap.opt("postedAt"),
            snap.opt("updateTimestampMs"),
            snap.opt("updatedTimestampMs"),
            snap.opt("lastUpdatedTimestampMs"),
        )
        for (candidate in candidates) {
            val numeric: Long? = when (candidate) {
                is Number -> candidate.toLong()
                is String -> candidate.trim().toLongOrNull() ?: parseIsoTimestampSec(candidate).takeIf { it > 0L }
                is JSONObject -> {
                    when (val v = candidate.opt("value")) {
                        is Number -> v.toLong()
                        is String -> v.trim().toLongOrNull() ?: parseIsoTimestampSec(v).takeIf { it > 0L }
                        else -> null
                    }
                }
                else -> null
            }
            if (numeric != null && numeric > 0L) {
                val sec = normalizeEpochSeconds(numeric)
                if (sec > 0L) return sec
            }
        }
        val nestedContainers = listOf(
            "videoMetadata",
            "imageMetadata",
            "mediaMetadata",
            "metadata",
            "storyMetadata",
            "snapMetadata",
        )
        for (key in nestedContainers) {
            val nested = snap.optJSONObject(key)
            if (nested != null) {
                val nestedTs = resolveTimestampSec(nested, depth + 1)
                if (nestedTs > 0L) return nestedTs
            }
        }
        return 0L
    }

    private fun resolveDurationSec(snap: JSONObject): Int? {
        val raw = snap.opt("durationInSec") ?: snap.opt("duration") ?: snap.opt("durationMs") ?: return null
        val numeric = when (raw) {
            is Number -> raw.toDouble()
            is String -> raw.toDoubleOrNull()
            is JSONObject -> raw.optDouble("value", -1.0).takeIf { it > 0 }
            else -> null
        } ?: return null
        val seconds = if (snap.has("durationMs") && numeric > 100.0) numeric / 1000.0 else numeric
        return seconds.toInt().takeIf { it > 0 }
    }

    companion object {
        private val PINNED_HIGHLIGHT_KEYS = listOf(
            "curatedHighlights",
            "storyHighlights",
            "savedStories",
            "savedStoryHighlights",
            "publicStoryHighlights",
            "profileHighlights",
            "profileStories",
            "highlights",
            "highlightStoryMetadata",
            "curatedHighlightsMetadata",
        )

        internal const val DESKTOP_CHROME_UA =
            "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/133.0.0.0 Safari/537.36"
        internal const val FIREFOX_DESKTOP_UA =
            "Mozilla/5.0 (X11; Linux x86_64; rv:135.0) Gecko/20100101 Firefox/135.0"
        internal const val MOBILE_CHROME_UA =
            "Mozilla/5.0 (Linux; Android 14; Pixel 8 Pro) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/133.0.0.0 Mobile Safari/537.36"
        private const val IOS_SAFARI_UA =
            "Mozilla/5.0 (iPhone; CPU iPhone OS 17_5 like Mac OS X) AppleWebKit/605.1.15 (KHTML, like Gecko) Version/17.5 Mobile/15E148 Safari/604.1"
        private const val GOOGLEBOT_UA =
            "Mozilla/5.0 (compatible; Googlebot/2.1; +http://www.google.com/bot.html)"

        fun defaultHttpClient(): OkHttpClient = OkHttpClient.Builder()
            .cookieJar(InMemoryCookieJar())
            .connectTimeout(25, TimeUnit.SECONDS)
            .readTimeout(45, TimeUnit.SECONDS)
            .writeTimeout(30, TimeUnit.SECONDS)
            .followRedirects(true)
            .followSslRedirects(true)
            .build()
    }
}

private class InMemoryCookieJar : CookieJar {
    private val store = ConcurrentHashMap<String, MutableList<Cookie>>()

    override fun saveFromResponse(url: HttpUrl, cookies: List<Cookie>) {
        if (cookies.isEmpty()) return
        val hostCookies = store.getOrPut(url.host) { mutableListOf() }
        synchronized(hostCookies) {
            cookies.forEach { incoming ->
                hostCookies.removeAll { it.name == incoming.name && it.path == incoming.path }
                if (incoming.expiresAt > System.currentTimeMillis()) {
                    hostCookies.add(incoming)
                }
            }
        }
    }

    override fun loadForRequest(url: HttpUrl): List<Cookie> {
        val now = System.currentTimeMillis()
        val result = mutableListOf<Cookie>()
        store.values.forEach { list ->
            synchronized(list) {
                list.removeAll { it.expiresAt <= now }
                list.forEach { cookie ->
                    if (cookie.matches(url)) {
                        result.add(cookie)
                    }
                }
            }
        }
        return result
    }
}

data class SniffedCdnUrl(
    val url: String,
    val isVideo: Boolean,
    val isFromStoryContext: Boolean,
    val capturedAtSec: Long = 0L,
)

/**
 * Bridges authenticated Snapchat Web cookies to OkHttp/Coil WITHOUT prematurely initializing
 * Android System WebView (`CookieManager.getInstance()`), preventing Chromium startup overhead
 * and `variations_seed_loader.cc(37) Seed missing signature.` errors on cold start.
 *
 * Cookies are snapshotted into SharedPreferences + an in-memory map while a real WebView is
 * already active, and served purely from memory on subsequent app launches.
 */
object SnapchatCookieBridge {
    private const val PREFS_NAME = "snapchat_web_session_prefs"
    private const val KEY_CONNECTED = "web_session_connected"
    private const val KEY_PENDING_COOKIE_CLEAR = "web_session_pending_cookie_clear"

    private val SNAPCHAT_COOKIE_HOSTS = listOf(
        "www.snapchat.com",
        "story.snapchat.com",
        "web.snapchat.com",
        "snapchat.com",
    )

    private val webViewActive = AtomicBoolean(false)
    private val seedSanitized = AtomicBoolean(false)
    private val cachedCookiesByHost = ConcurrentHashMap<String, String>()

    fun markWebViewActive() {
        webViewActive.set(true)
    }

    /**
     * Removes unsigned/corrupt Chromium `variations_seed` files inside `app_webview/` before
     * the first `WebView` is constructed in this process, avoiding
     * `E/chromium: [ERROR:variations_seed_loader.cc(37)] Seed missing signature.`.
     */
    fun sanitizeWebViewVariationsSeed(context: Context) {
        if (!seedSanitized.compareAndSet(false, true)) return
        runCatching {
            val appCtx = context.applicationContext
            val candidateDirs = linkedSetOf<File>()
            appCtx.filesDir?.parentFile?.let { parent ->
                candidateDirs += File(parent, "app_webview")
            }
            if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.N) {
                candidateDirs += File(appCtx.dataDir, "app_webview")
            }
            val seedFileNames = listOf(
                "variations_seed",
                "variations_seed_new",
                "variations_stamp",
            )
            candidateDirs.forEach { dir ->
                if (dir.exists() && dir.isDirectory) {
                    seedFileNames.forEach { name ->
                        val seedFile = File(dir, name)
                        if (seedFile.exists() && seedFile.isFile) {
                            runCatching { seedFile.delete() }
                        }
                    }
                }
            }
        }
    }

    /**
     * Applies any deferred WebView cookie wipe requested while WebView was inactive.
     * Call ONLY immediately after constructing a real `WebView` instance.
     */
    fun applyPendingWebViewCookieClearIfNeeded(context: Context) {
        val prefs = runCatching {
            context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        }.getOrNull() ?: return
        if (!prefs.getBoolean(KEY_PENDING_COOKIE_CLEAR, false)) return
        prefs.edit().putBoolean(KEY_PENDING_COOKIE_CLEAR, false).apply()
        runCatching {
            val cm = CookieManager.getInstance()
            cm.removeAllCookies(null)
            cm.flush()
        }
    }

    fun isSessionConnected(context: Context): Boolean {
        return runCatching {
            context.applicationContext
                .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .getBoolean(KEY_CONNECTED, false)
        }.getOrDefault(false)
    }

    /**
     * Restores cached Snapchat cookie headers from SharedPreferences into memory WITHOUT
     * touching `CookieManager.getInstance()` or starting Chromium WebView.
     */
    fun restoreSessionIfConnected(context: Context): Boolean {
        val prefs = runCatching {
            context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        }.getOrNull() ?: return false
        val connected = prefs.getBoolean(KEY_CONNECTED, false)
        if (connected) {
            SNAPCHAT_COOKIE_HOSTS.forEach { host ->
                val stored = prefs.getString(cookiePrefKey(host), null)?.trim()
                if (!stored.isNullOrBlank()) {
                    cachedCookiesByHost[host] = stored
                }
            }
        } else {
            cachedCookiesByHost.clear()
        }
        return connected
    }

    /**
     * Captures current Snapchat cookies from `CookieManager` into memory and SharedPreferences.
     * No-op if no real `WebView` has been constructed yet in this process.
     */
    fun snapshotCookiesFromWebView(context: Context) {
        if (!webViewActive.get()) return
        runCatching {
            val cm = CookieManager.getInstance()
            val editor = context.applicationContext
                .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .edit()
            SNAPCHAT_COOKIE_HOSTS.forEach { host ->
                val cookie = cm.getCookie("https://$host")?.trim()
                if (!cookie.isNullOrBlank()) {
                    cachedCookiesByHost[host] = cookie
                    editor.putString(cookiePrefKey(host), cookie)
                }
            }
            editor.apply()
            cm.flush()
        }
    }

    fun markSessionConnected(context: Context) {
        runCatching {
            context.applicationContext
                .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .edit()
                .putBoolean(KEY_CONNECTED, true)
                .putBoolean(KEY_PENDING_COOKIE_CLEAR, false)
                .apply()
        }
        if (webViewActive.get()) {
            snapshotCookiesFromWebView(context)
        }
    }

    fun clearSession(context: Context) {
        cachedCookiesByHost.clear()
        val wasActive = webViewActive.getAndSet(false)
        runCatching {
            val editor = context.applicationContext
                .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .edit()
                .putBoolean(KEY_CONNECTED, false)
                .putBoolean(KEY_PENDING_COOKIE_CLEAR, !wasActive)
            SNAPCHAT_COOKIE_HOSTS.forEach { host ->
                editor.remove(cookiePrefKey(host))
            }
            editor.apply()
        }
        if (wasActive) {
            runCatching {
                val cm = CookieManager.getInstance()
                cm.removeAllCookies(null)
                cm.flush()
            }
        }
    }

    /**
     * Returns cached Snapchat cookies purely from memory (zero Chromium bootstrap).
     * Falls back to `CookieManager` ONLY if a real `WebView` is already active in this process.
     */
    fun getCookieIfWebViewActive(url: String): String? {
        val host = runCatching { URI(url).host?.lowercase(Locale.US) }.getOrNull() ?: return null
        val isSnapchatHost = host == "snapchat.com" || host.endsWith(".snapchat.com")
        if (!isSnapchatHost) return null

        cachedCookiesByHost[host]?.takeIf { it.isNotBlank() }?.let { return it }
        cachedCookiesByHost["www.snapchat.com"]?.takeIf { it.isNotBlank() }?.let { return it }
        cachedCookiesByHost["snapchat.com"]?.takeIf { it.isNotBlank() }?.let { return it }

        if (!webViewActive.get()) return null
        return runCatching {
            CookieManager.getInstance().getCookie(url)?.takeIf { it.isNotBlank() }
        }.getOrNull()
    }

    private fun cookiePrefKey(host: String): String =
        "cookie_${host.replace('.', '_')}"
}
