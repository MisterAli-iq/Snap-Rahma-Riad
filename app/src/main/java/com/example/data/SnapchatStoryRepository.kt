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
import java.io.IOException
import java.text.SimpleDateFormat
import java.util.Locale
import java.util.TimeZone
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit

class SnapchatStoryRepository(
    private val context: Context? = null,
    val httpClient: OkHttpClient = defaultHttpClient(),
) {

    private val fastMetadataClient: OkHttpClient = httpClient.newBuilder()
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(14, TimeUnit.SECONDS)
        .writeTimeout(10, TimeUnit.SECONDS)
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
    ): Result<StoriesPayload> = withContext(Dispatchers.IO) {
        val targetUsername = username.trim().removePrefix("@").lowercase(Locale.US)
            .ifBlank { ArtistProfile.RAHMA_USERNAME }

        val cleanAddUrl = "https://www.snapchat.com/add/$targetUsername"
        val atUrl = "https://www.snapchat.com/@$targetUsername"
        val storySubdomainUrl = "https://story.snapchat.com/s/$targetUsername"
        val storiesPathUrl = "https://www.snapchat.com/stories/$targetUsername"

        val primaryRequests = listOf(
            EndpointRequest(cleanAddUrl, DESKTOP_CHROME_UA),
            EndpointRequest(cleanAddUrl, IOS_SAFARI_UA),
            EndpointRequest(atUrl, DESKTOP_CHROME_UA),
            EndpointRequest(atUrl, MOBILE_CHROME_UA),
            EndpointRequest("$atUrl/highlights", DESKTOP_CHROME_UA),
            EndpointRequest(storySubdomainUrl, MOBILE_CHROME_UA, isDedicatedStoryPage = true),
            EndpointRequest(storiesPathUrl, MOBILE_CHROME_UA, isDedicatedStoryPage = true),
            EndpointRequest("$atUrl/story", MOBILE_CHROME_UA, isDedicatedStoryPage = true),
        )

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

        // Batch 1: Fire ALL primary profile, highlights, and active story endpoints in parallel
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

        // Batch 1.5: ALWAYS run Next.js _next/data JSON & alternate SSR hydration routes so nothing is skipped
        run {
            val hydrationFallbacks = mutableListOf(
                EndpointRequest("$cleanAddUrl?locale=en-US", GOOGLEBOT_UA),
                EndpointRequest(storySubdomainUrl, IOS_SAFARI_UA, isDedicatedStoryPage = true),
            )
            discoveredBuildIds.firstOrNull()?.let { buildId ->
                hydrationFallbacks.add(
                    EndpointRequest(
                        url = "https://www.snapchat.com/_next/data/$buildId/add/$targetUsername.json",
                        userAgent = DESKTOP_CHROME_UA,
                        acceptJson = true,
                    )
                )
                hydrationFallbacks.add(
                    EndpointRequest(
                        url = "https://www.snapchat.com/_next/data/$buildId/@$targetUsername.json",
                        userAgent = DESKTOP_CHROME_UA,
                        acceptJson = true,
                    )
                )
                hydrationFallbacks.add(
                    EndpointRequest(
                        url = "https://www.snapchat.com/_next/data/$buildId/@$targetUsername/highlights.json",
                        userAgent = DESKTOP_CHROME_UA,
                        acceptJson = true,
                    )
                )
                hydrationFallbacks.add(
                    EndpointRequest(
                        url = "https://story.snapchat.com/_next/data/$buildId/s/$targetUsername.json",
                        userAgent = MOBILE_CHROME_UA,
                        isDedicatedStoryPage = true,
                        acceptJson = true,
                    )
                )
            }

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

        // Batch 2: Expand ALL discovered Highlight / Saved Story albums ("أبرز القصص") in parallel chunks
        if (discoveredHighlightIds.isNotEmpty()) {
            val buildId = discoveredBuildIds.firstOrNull()
            val allHighlights = discoveredHighlightIds.take(60)
            for (chunk in allHighlights.chunked(10)) {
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
                EndpointRequest(storiesPathUrl, DESKTOP_CHROME_UA, isDedicatedStoryPage = true),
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
            return@withContext Result.success(
                StoriesPayload(
                    profile = bestProfile,
                    stories = finalActiveStories,
                    pinnedStories = finalPinnedStories,
                    posts = finalPosts,
                )
            )
        }

        Result.failure(
            lastError ?: IOException("تعذّر تحميل محتوى الحساب (@$targetUsername). تأكد من صحة اليوزر والإنترنت وحاول مجدداً.")
        )
    }

    /**
     * Resolves short Snapchat share URLs (`t.snapchat.com/...` or `snapchat.com/t/...`)
     * to their final destination URL so we can tell if it's a Profile or a Post/Spotlight/Highlight.
     */
    suspend fun resolveShortShareUrl(shortUrl: String): String = withContext(Dispatchers.IO) {
        runCatching {
            val req = Request.Builder()
                .url(shortUrl)
                .header("User-Agent", MOBILE_CHROME_UA)
                .header("Accept", "text/html,application/xhtml+xml,*/*;q=0.8")
                .header("Accept-Language", "ar-EG,ar;q=0.9,en-US;q=0.8")
                .build()
            fastMetadataClient.newCall(req).execute().use { response ->
                response.request.url.toString()
            }
        }.getOrDefault(shortUrl)
    }

    /**
     * Fetches and extracts video(s) and/or photo(s) from any shared Snapchat Post, Spotlight,
     * Highlight, Story, or direct CDN URL so the user can preview and download immediately.
     */
    suspend fun fetchSharedPostMedia(
        rawUrl: String,
        hintUsername: String? = null,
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
        var detectedUsername = hintUsername
        var detectedDisplayName: String? = null
        var lastError: Throwable? = null

        val requests = listOf(
            cleanUrl to MOBILE_CHROME_UA,
            cleanUrl to DESKTOP_CHROME_UA,
        )

        val responses = coroutineScope {
            requests.map { (url, ua) ->
                async(Dispatchers.IO) {
                    runCatching { downloadHtml(url, ua) }
                }
            }.awaitAll()
        }

        responses.forEach { result ->
            result.fold(
                onSuccess = { html ->
                    val parsed = parseHtmlDocument(html, detectedUsername ?: ArtistProfile.RAHMA_USERNAME)
                    if (parsed != null) {
                        if (detectedDisplayName.isNullOrBlank() &&
                            parsed.profile.displayName.isNotBlank() &&
                            parsed.profile.displayName != "رحمة رياض" &&
                            !parsed.profile.displayName.startsWith("@")
                        ) {
                            detectedDisplayName = parsed.profile.displayName
                        }
                        if (detectedUsername.isNullOrBlank()) {
                            detectedUsername = extractAuthorUsernameFromHtml(html)
                        }
                        (parsed.stories + parsed.pinnedStories + parsed.posts).forEach { item ->
                            val existing = collected[item.mediaUrl]
                            collected[item.mediaUrl] = if (existing == null) item else pickBetterItem(existing, item)
                        }
                    }
                    parseOpenGraphMedia(html, ContentSection.POSTS, StorySubSection.ACTIVE).forEach { ogItem ->
                        collected.putIfAbsent(ogItem.mediaUrl, ogItem)
                    }
                },
                onFailure = { err -> lastError = err },
            )
        }

        val items = finalizeItems(
            items = collected.values.toList(),
            section = ContentSection.POSTS,
            subSection = StorySubSection.ACTIVE,
            targetUsername = detectedUsername.orEmpty(),
        )
        if (items.isNotEmpty()) {
            Result.success(
                SharedPostPayload(
                    sourceUrl = cleanUrl,
                    items = items,
                    authorUsername = detectedUsername,
                    authorDisplayName = detectedDisplayName,
                )
            )
        } else {
            Result.failure(
                lastError ?: IOException("تعذّر استخراج الفيديو أو الصورة من الرابط المشارَك.")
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
                        timestampSec = 0L,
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
                    timestampSec = 0L,
                    section = targetSection,
                    storySubSection = targetSubSection,
                )
            )
        }
        return out
    }

    /**
     * Parses any live extraction capture (used in unit tests and supplemental extraction paths).
     */
    fun parseLiveBrowserCapture(
        nextDataJson: String?,
        capturedChunks: List<String>,
        domMedia: List<DomMediaEntry>,
        sniffedMediaUrls: List<SniffedCdnUrl>,
        pageHtml: String?,
    ): StoriesPayload {
        var profile = ArtistProfile()
        val activeStories = LinkedHashMap<String, StoryItem>()
        val pinnedStories = LinkedHashMap<String, StoryItem>()
        val posts = LinkedHashMap<String, StoryItem>()

        fun absorb(payload: StoriesPayload?) {
            if (payload == null) return
            profile = mergeProfiles(profile, payload.profile)
            payload.stories.forEach { activeStories.putIfAbsent(it.mediaUrl, it) }
            payload.pinnedStories.forEach { item ->
                if (!activeStories.containsKey(item.mediaUrl)) {
                    pinnedStories.putIfAbsent(item.mediaUrl, item)
                }
            }
            payload.posts.forEach { item ->
                if (!activeStories.containsKey(item.mediaUrl) && !pinnedStories.containsKey(item.mediaUrl)) {
                    posts.putIfAbsent(item.mediaUrl, item)
                }
            }
        }

        if (!nextDataJson.isNullOrBlank()) {
            runCatching { parseNextData(nextDataJson) }.onSuccess { absorb(it) }
        }

        for (chunk in capturedChunks) {
            val unescaped = unescapeEmbeddedJson(chunk)
            absorb(parseLooseTextForStoriesAndPosts(unescaped, profile))
        }

        if (!pageHtml.isNullOrBlank()) {
            absorb(parseHtmlDocument(pageHtml))
        }

        domMedia.forEachIndexed { idx, entry ->
            val cleanUrl = normalizeMediaUrl(entry.mediaUrl) ?: return@forEachIndexed
            if (isIgnoredAssetUrl(cleanUrl)) return@forEachIndexed
            if (activeStories.containsKey(cleanUrl) ||
                pinnedStories.containsKey(cleanUrl) ||
                posts.containsKey(cleanUrl)
            ) return@forEachIndexed

            val mediaType = if (entry.isVideo || isLikelySnapchatVideoUrl(cleanUrl)) {
                MediaType.VIDEO
            } else {
                MediaType.PHOTO
            }
            val thumb = normalizeMediaUrl(entry.thumbnailUrl) ?: cleanUrl
            val targetSection = if (entry.isStoryHint) ContentSection.STORIES else ContentSection.POSTS

            val item = StoryItem(
                id = "dom_${targetSection.name.lowercase()}_${idx}_${cleanUrl.hashCode()}",
                index = idx,
                mediaUrl = cleanUrl,
                thumbnailUrl = thumb,
                mediaType = mediaType,
                timestampSec = 0L,
                section = targetSection,
                storySubSection = StorySubSection.ACTIVE,
                title = entry.title,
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
            if (activeStories.containsKey(cleanUrl) ||
                pinnedStories.containsKey(cleanUrl) ||
                posts.containsKey(cleanUrl)
            ) return@forEachIndexed

            val mediaType = when {
                isLikelySnapchatPhotoUrl(cleanUrl) -> MediaType.PHOTO
                sniffed.isVideo || isLikelySnapchatVideoUrl(cleanUrl) -> MediaType.VIDEO
                else -> MediaType.PHOTO
            }
            val section = if (sniffed.isFromStoryContext) ContentSection.STORIES else ContentSection.POSTS
            val item = StoryItem(
                id = "cdn_${section.name.lowercase()}_${idx}_${cleanUrl.hashCode()}",
                index = idx,
                mediaUrl = cleanUrl,
                thumbnailUrl = cleanUrl,
                mediaType = mediaType,
                timestampSec = 0L,
                section = section,
                storySubSection = StorySubSection.ACTIVE,
                title = if (section == ContentSection.POSTS) {
                    if (mediaType == MediaType.VIDEO) "فيديو" else "صورة"
                } else null,
            )
            if (section == ContentSection.STORIES) {
                activeStories[cleanUrl] = item
            } else {
                posts[cleanUrl] = item
            }
        }

        val finalActive = finalizeItems(activeStories.values.toList(), ContentSection.STORIES, StorySubSection.ACTIVE)
        val activeUrlSet = finalActive.map { it.mediaUrl }.toSet()
        val finalPinned = finalizeItems(
            pinnedStories.values.filterNot { it.mediaUrl in activeUrlSet },
            ContentSection.STORIES,
            StorySubSection.PINNED,
        )
        val allStoryUrls = activeUrlSet + finalPinned.map { it.mediaUrl }
        val finalPosts = finalizeItems(
            posts.values.filterNot { it.mediaUrl in allStoryUrls },
            ContentSection.POSTS,
            StorySubSection.ACTIVE,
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

    private fun downloadHtml(
        url: String,
        userAgent: String,
        acceptJson: Boolean = false,
    ): String {
        val cookieHeader = SnapchatCookieBridge.getCookieIfWebViewActive(url)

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
            .header("Accept-Language", "en-US,en;q=0.9,ar-EG;q=0.8,ar;q=0.7")

        if (acceptJson) {
            requestBuilder.header("x-nextjs-data", "1")
        } else {
            requestBuilder.header("Upgrade-Insecure-Requests", "1")
        }

        if (!cookieHeader.isNullOrBlank()) {
            requestBuilder.header("Cookie", cookieHeader)
        }

        fastMetadataClient.newCall(requestBuilder.build()).execute().use { response ->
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

        // 2. Parse Next.js App Router RSC chunks (`self.__next_f.push`) & inline escaped JSON BEFORE JSON-LD
        // so clean unwatermarked `snapUrls.mediaUrl` always wins over watermarked JSON-LD `VideoObject.contentUrl`.
        val normalized = unescapeEmbeddedJson(html)
        parseLooseTextForStoriesAndPosts(
            text = normalized,
            fallbackProfile = profile,
            isDedicatedStoryPage = isDedicatedStoryPage,
            skippedDuplicateUrls = skippedDuplicateUrls,
        )?.let { inlinePayload ->
            absorbIntoMaps(inlinePayload)
        }

        // 3. Parse <script type="application/ld+json"> ADDITIVELY (never drops additional videos/photos;
        // only skips exact URL or identical-thumbnail duplicates of already-extracted clean snaps).
        val ldSection = if (isDedicatedStoryPage) ContentSection.STORIES else ContentSection.POSTS
        val existingThumbs = (activeStories.values + pinnedStories.values + posts.values)
            .map { it.thumbnailUrl }
            .toSet()
        val ldJsonItems = parseJsonLdMedia(html, targetSection = ldSection)
        ldJsonItems.forEach { item ->
            val duplicateByThumb = item.thumbnailUrl != item.mediaUrl && item.thumbnailUrl in existingThumbs
            if (duplicateByThumb) {
                skippedDuplicateUrls.add(item.mediaUrl)
                skippedDuplicateUrls.add(item.thumbnailUrl)
            } else if (isDedicatedStoryPage) {
                activeStories.putIfAbsent(item.mediaUrl, item)
            } else if (
                !activeStories.containsKey(item.mediaUrl) &&
                !pinnedStories.containsKey(item.mediaUrl)
            ) {
                posts.putIfAbsent(item.mediaUrl, item)
            }
        }

        // 4. Capture OpenGraph media additively
        val ogSection = if (isDedicatedStoryPage) ContentSection.STORIES else ContentSection.POSTS
        parseOpenGraphMedia(html, ogSection, StorySubSection.ACTIVE).forEach { ogItem ->
            if (isDedicatedStoryPage) {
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
            targetSection = if (isDedicatedStoryPage) ContentSection.STORIES else ContentSection.POSTS,
        ).forEach { harvested ->
            if (isDedicatedStoryPage) {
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
            results.add(
                StoryItem(
                    id = "raw_${targetSection.name.lowercase(Locale.US)}_${results.size}_${url.hashCode().toUInt().toString(16)}",
                    index = results.size,
                    mediaUrl = url,
                    thumbnailUrl = url,
                    mediaType = mediaType,
                    timestampSec = 0L,
                    section = targetSection,
                    storySubSection = StorySubSection.ACTIVE,
                )
            )
        }
        return results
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
                            val ts = parseIsoTimestampSec(node.optString("uploadDate"))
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
                            results.add(
                                StoryItem(
                                    id = "ld_${targetSection.name.lowercase()}_photo_${results.size}_${contentUrl.hashCode()}",
                                    index = results.size,
                                    mediaUrl = contentUrl,
                                    thumbnailUrl = contentUrl,
                                    mediaType = MediaType.PHOTO,
                                    timestampSec = parseIsoTimestampSec(node.optString("uploadDate")),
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
        val patterns = listOf(
            "yyyy-MM-dd'T'HH:mm:ss.SSS'Z'",
            "yyyy-MM-dd'T'HH:mm:ss'Z'",
            "yyyy-MM-dd'T'HH:mm:ssXXX",
        )
        for (pattern in patterns) {
            runCatching {
                val sdf = SimpleDateFormat(pattern, Locale.US).apply {
                    timeZone = TimeZone.getTimeZone("UTC")
                }
                val date = sdf.parse(raw)
                if (date != null) return date.time / 1000L
            }
        }
        return 0L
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
            pageProps.optJSONObject("userStory"),
            pageProps.optJSONObject("liveStory"),
            pageProps.optJSONObject("activeStory"),
            pageProps.optJSONObject("webStory"),
            pageProps.optJSONObject("storyMetadata"),
            pageProps.optJSONObject("preselectedStory"),
            pageProps.optJSONObject("preselectedStory")?.optJSONObject("premiumStory")?.optJSONObject("playerStory"),
            pageProps.optJSONObject("userProfile")?.optJSONObject("story"),
            pageProps.optJSONObject("userProfile")?.optJSONObject("publicStory"),
            pageProps.optJSONObject("userProfile")?.optJSONObject("user")?.optJSONObject("story"),
            pageProps.optJSONObject("userProfile")?.optJSONObject("publicProfileInfo")?.optJSONObject("story"),
            pageProps.optJSONObject("userProfile")?.optJSONObject("userInfo")?.optJSONObject("story"),
            pageProps.optJSONObject("publicProfileInfo")?.optJSONObject("story"),
            pageProps.optJSONObject("initialData")?.optJSONObject("story"),
            pageProps.optJSONObject("data")?.optJSONObject("story"),
            pageProps.optJSONObject("data")?.optJSONObject("publicStory"),
        )

        for (container in storyContainers) {
            extractSnapsDeepFromStoryObject(container, rawActiveStorySnaps)
        }

        // Also support plural active story arrays (`stories`, `publicStories`, `liveStories`)
        listOf("stories", "publicStories", "liveStories").forEach { arrayKey ->
            val arr = pageProps.optJSONArray(arrayKey)
                ?: pageProps.optJSONObject("userProfile")?.optJSONArray(arrayKey)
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
                val hasCleanSibling = node.has("snapList") || node.has("snaps") || node.has("snapUrls")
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

        // Support nested array of stories inside a story wrapper
        val nestedStoriesArr = storyObj.optJSONArray("stories")
        if (nestedStoriesArr != null) {
            for (i in 0 until nestedStoriesArr.length()) {
                val child = nestedStoriesArr.optJSONObject(i) ?: continue
                extractSnapsDeepFromStoryObject(child, out, depth + 1)
            }
        }

        // If this object itself looks like a single direct snap item
        if (storyObj.has("snapUrls") || storyObj.has("mediaUrl") || storyObj.has("encodedMediaUrl")) {
            out.add(TaggedSnap(storyObj, null))
        }

        val nestedKeys = listOf("playerStory", "premiumStory", "story", "publicStory", "encodedStory", "storyData", "highlight")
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

        for (container in containers) {
            for (key in PINNED_HIGHLIGHT_KEYS) {
                val arr = container.optJSONArray(key) ?: continue
                parseHighlightArray(
                    array = arr,
                    defaultTitle = null,
                    isSpotlight = false,
                    out = out,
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

        // Pre-index engagement/view counts from spotlightStoryMetadata so clean spotlightHighlights inherit real view counts
        val metaViewsByStoryId = HashMap<String, Long>()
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
                }
            }
        }

        // Pass 1: Extract CLEAN unwatermarked `snapUrls.mediaUrl` from spotlightHighlights first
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
                )
            }
        }

        // Pass 2: Also include ALL `spotlightStoryMetadata` entries whose storyId wasn't already extracted cleanly
        for (container in containers) {
            for (key in fallbackMetadataKeys) {
                val arr = container.optJSONArray(key) ?: continue
                parseHighlightArray(
                    array = arr,
                    defaultTitle = "أضواء",
                    isSpotlight = true,
                    out = out,
                    skipStoryIds = cleanStoryIds,
                    skipVideoMetadataFallback = false,
                    skippedDuplicateUrls = skippedDuplicateUrls,
                    engagementByStoryId = metaViewsByStoryId,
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
        skipVideoMetadataFallback: Boolean = false,
        skippedDuplicateUrls: MutableSet<String>? = null,
        engagementByStoryId: Map<String, Long> = emptyMap(),
    ) {
        for (i in 0 until array.length()) {
            val entry = array.optJSONObject(i) ?: continue
            val entryStoryId = readNestedString(entry, "storyId")
                ?: readNestedString(entry, "highlightId")
                ?: readNestedString(entry, "id")
            if (!entryStoryId.isNullOrBlank() && entryStoryId in skipStoryIds) {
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

            val snapList = entry.optJSONArray("snapList")
                ?: entry.optJSONArray("snaps")
                ?: entry.optJSONArray("storySnaps")
                ?: entry.optJSONObject("story")?.optJSONArray("snapList")
                ?: entry.optJSONObject("highlight")?.optJSONArray("snapList")
                ?: entry.optJSONObject("savedStory")?.optJSONArray("snapList")
                ?: entry.optJSONObject("playerStory")?.optJSONArray("snapList")

            if (snapList != null && snapList.length() > 0) {
                if (!entryStoryId.isNullOrBlank()) collectedStoryIds?.add(entryStoryId)
                extractTaggedSnaps(
                    array = snapList,
                    title = entryTitle,
                    out = out,
                    defaultToVideo = isSpotlight,
                    inheritedEngagement = entryEngagement,
                )
            } else if (
                entry.has("snapUrls") ||
                entry.has("mediaUrl") ||
                entry.has("encodedMediaUrl") ||
                entry.has("videoMetadata") ||
                entry.has("contentUrl")
            ) {
                val videoMeta = entry.optJSONObject("videoMetadata")
                val videoContentUrl = normalizeMediaUrl(videoMeta?.optString("contentUrl"))
                if (videoMeta != null && videoContentUrl != null) {
                    if (skipVideoMetadataFallback) continue
                    val synth = JSONObject().apply {
                        put("snapId", entryStoryId ?: "spot_$i")
                        put("mediaUrl", videoContentUrl)
                        put("thumbnailUrl", videoMeta.optString("thumbnailUrl"))
                        put("snapMediaType", "VIDEO")
                        put("timestampInSec", videoMeta.optLong("uploadDateMs", 0L))
                    }
                    out.add(TaggedSnap(synth, entryTitle, defaultToVideo = true, engagementCount = entryEngagement))
                } else {
                    if (!entryStoryId.isNullOrBlank()) collectedStoryIds?.add(entryStoryId)
                    out.add(TaggedSnap(entry, entryTitle, defaultToVideo = isSpotlight, engagementCount = entryEngagement))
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
                    }
                    out.add(TaggedSnap(coverSnap, entryTitle, defaultToVideo = false, engagementCount = entryEngagement))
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
            "story", "publicStory", "publicProfileStory", "userStory",
            "liveStory", "activeStory", "preselectedStory", "playerStory", "webStory",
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
            val builtTemp = buildStoryItems(temp, ContentSection.STORIES, StorySubSection.ACTIVE)
            temp.forEachIndexed { i, taggedSnap ->
                val url = builtTemp.getOrNull(i)?.mediaUrl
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

    private fun extractJsonObjectsForKey(text: String, key: String): List<JSONObject> {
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

            val rawMediaUrl = readNestedString(snapUrls, "mediaUrl")
                ?: readNestedString(snapUrls, "encodedMediaUrl")
                ?: readNestedString(snapUrls, "streamingMediaUrl")
                ?: readNestedString(snapUrls, "boltMediaUrl")
                ?: readNestedString(snap, "mediaUrl")
                ?: readNestedString(snap, "encodedMediaUrl")
                ?: readNestedString(snap, "streamingMediaUrl")
                ?: readNestedString(snap, "boltMediaUrl")
                ?: readNestedString(snap, "contentUrl")
                ?: readNestedString(snap, "videoUrl")
                ?: readNestedString(snap, "imageUrl")
                ?: readNestedString(mediaObj, "mediaUrl")
                ?: readNestedString(mediaObj, "videoUrl")
                ?: readNestedString(mediaObj, "imageUrl")
                ?: readNestedString(mediaObj, "url")
                ?: readNestedString(snapUrls, "mediaPreviewUrl")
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
            val timestampSec = resolveTimestampSec(snap)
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

    private fun normalizeMediaUrl(raw: String?): String? {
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

    private fun readNestedString(obj: JSONObject?, key: String): String? {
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

    private fun resolveTimestampSec(snap: JSONObject): Long {
        val candidates = listOf(
            snap.opt("timestampInSec"),
            snap.opt("timestamp"),
            snap.opt("creationTimestampMs"),
            snap.opt("uploadDateMs"),
        )
        for (candidate in candidates) {
            val numeric = when (candidate) {
                is Number -> candidate.toLong()
                is String -> candidate.toLongOrNull() ?: parseIsoTimestampSec(candidate).takeIf { it > 0L }
                is JSONObject -> {
                    val v = candidate.opt("value")
                    when (v) {
                        is Number -> v.toLong()
                        is String -> v.toLongOrNull()
                        else -> null
                    }
                }

                else -> null
            }
            if (numeric != null && numeric > 0L) {
                return if (numeric > 10_000_000_000L) numeric / 1000L else numeric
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

        private const val DESKTOP_CHROME_UA =
            "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36"
        private const val MOBILE_CHROME_UA =
            "Mozilla/5.0 (Linux; Android 14; Pixel 8 Pro) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Mobile Safari/537.36"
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
)

/**
 * Prevents calling `CookieManager.getInstance()` before a WebView has actually been initialized,
 * avoiding premature Chromium WebView bootstrap (and `variations_seed_loader` errors) on cold start.
 */
object SnapchatCookieBridge {
    private val webViewActive = java.util.concurrent.atomic.AtomicBoolean(false)

    fun markWebViewActive() {
        webViewActive.set(true)
    }

    fun getCookieIfWebViewActive(url: String): String? {
        if (!webViewActive.get()) return null
        return runCatching {
            CookieManager.getInstance().getCookie(url)
        }.getOrNull()
    }
}
