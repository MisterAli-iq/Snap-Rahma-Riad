package com.example.data

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import okhttp3.Request
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import kotlin.math.abs

enum class AlternateSourceKind {
    CURRENT_ITEM,
    CLEAN_SNAP_URLS,
    ACCOUNT_CACHE,
    LIVE_REFETCH,
    WATERMARKED_META,
    DIRECT_STREAM,
}

enum class AlternateSortMode {
    BEST_MATCH,
    HIGHEST_QUALITY,
    LARGEST_SIZE,
}

data class AlternateVideoCandidate(
    val url: String,
    val thumbnailUrl: String,
    val sourceKind: AlternateSourceKind,
    val isLikelyWatermarkFree: Boolean,
    val isCurrent: Boolean,
    val matchScore: Int,
    val isStrongMatch: Boolean,
    val resolutionLabel: String? = null,
    val fileSizeBytes: Long? = null,
    val durationSec: Int? = null,
    val title: String? = null,
    val timestampSec: Long = 0L,
)

data class AlternateSearchResult(
    val targetId: String,
    val targetUrl: String,
    val exactMatches: List<AlternateVideoCandidate>,
    val closeMatches: List<AlternateVideoCandidate>,
    val searchedRemote: Boolean,
    val deepSearchUsed: Boolean = false,
    val searchedAtMs: Long = System.currentTimeMillis(),
    val usedCache: Boolean = false,
    val errorMessage: String? = null,
) {
    val totalCount: Int get() = exactMatches.size + closeMatches.size
}

/**
 * Finds higher-quality and watermark-free video candidates for a playing video using:
 * 1) Already-loaded account items (instant local matches),
 * 2) Direct lightweight re-fetch of the same Snapchat account/story pages (capturing both clean
 *    `snapUrls`/`rawMediaUrl` links and alternate `videoMetadata`/raw stream links),
 * 3) Optional "بحث عميق" (deep unfiltered search) that expands endpoint coverage and surfaces
 *    every discovered video stream without strict similarity score cutoffs,
 * 4) Concurrent best-effort HTTP HEAD probes to display real file size / resolution hints,
 * 5) Multi-signal match ranking (asset key, canonical thumbnail key, ID, duration, timestamp, title),
 * 6) In-memory caching per video + search mode so reopening the sheet is instantaneous.
 */
class AlternateVideoFinder(
    private val repository: SnapchatStoryRepository,
) {
    private val resultCache = ConcurrentHashMap<String, AlternateSearchResult>()
    private val headClient by lazy {
        repository.fastMetadataClient.newBuilder()
            .connectTimeout(2500L, TimeUnit.MILLISECONDS)
            .readTimeout(2500L, TimeUnit.MILLISECONDS)
            .callTimeout(3000L, TimeUnit.MILLISECONDS)
            .followRedirects(true)
            .build()
    }

    fun getCachedResult(target: StoryItem, deepSearch: Boolean = false): AlternateSearchResult? {
        return resultCache[cacheKeyFor(target, deepSearch)]
    }

    fun clearCacheFor(target: StoryItem) {
        resultCache.remove(cacheKeyFor(target, deepSearch = false))
        resultCache.remove(cacheKeyFor(target, deepSearch = true))
    }

    suspend fun findAlternates(
        target: StoryItem,
        username: String,
        loadedItems: List<StoryItem>,
        deepSearch: Boolean = false,
        forceRefresh: Boolean = false,
    ): AlternateSearchResult = withContext(Dispatchers.IO) {
        val key = cacheKeyFor(target, deepSearch)
        if (!forceRefresh) {
            resultCache[key]?.let { cached ->
                if (System.currentTimeMillis() - cached.searchedAtMs < CACHE_TTL_MS) {
                    return@withContext cached.copy(usedCache = true)
                }
            }
        }

        val cleanUser = username.trim().removePrefix("@").lowercase(Locale.US)
            .ifBlank { ArtistProfile.RAHMA_USERNAME }

        val candidateMap = LinkedHashMap<String, RawCandidate>()
        fun register(candidate: RawCandidate) {
            val normalizedUrl = candidate.url.trim()
            if (!normalizedUrl.startsWith("http", ignoreCase = true)) return
            val existing = candidateMap[normalizedUrl]
            if (existing == null) {
                candidateMap[normalizedUrl] = candidate.copy(url = normalizedUrl)
            } else {
                candidateMap[normalizedUrl] = mergeRawCandidates(existing, candidate)
            }
        }

        // Always include the currently playing version so the user can compare against it.
        register(
            RawCandidate(
                url = target.mediaUrl,
                thumbnailUrl = target.thumbnailUrl,
                sourceKind = AlternateSourceKind.CURRENT_ITEM,
                isLikelyWatermarkFree = classifyWatermarkFreeHint(target.mediaUrl, isFromVideoMeta = false),
                durationSec = target.durationSec,
                title = target.title,
                timestampSec = target.timestampSec,
                idHint = target.id,
            )
        )

        // Stage 1: Gather all loaded video items from the same account.
        loadedItems.forEach { item ->
            if (item.mediaType == MediaType.VIDEO) {
                val isCurrent = item.mediaUrl == target.mediaUrl
                register(
                    RawCandidate(
                        url = item.mediaUrl,
                        thumbnailUrl = item.thumbnailUrl,
                        sourceKind = if (isCurrent) AlternateSourceKind.CURRENT_ITEM else AlternateSourceKind.ACCOUNT_CACHE,
                        isLikelyWatermarkFree = classifyWatermarkFreeHint(item.mediaUrl, isFromVideoMeta = false),
                        durationSec = item.durationSec,
                        title = item.title,
                        timestampSec = item.timestampSec,
                        idHint = item.id,
                    )
                )
            }
        }

        // Stage 2: Direct lightweight re-fetch of the same Snapchat pages.
        var searchedRemote = false
        var remoteError: String? = null
        val urlsToFetch = buildList {
            add("https://www.snapchat.com/add/$cleanUser" to SnapchatStoryRepository.DESKTOP_CHROME_UA)
            add("https://www.snapchat.com/@$cleanUser" to SnapchatStoryRepository.FIREFOX_DESKTOP_UA)
            add("https://story.snapchat.com/s/$cleanUser" to SnapchatStoryRepository.DESKTOP_CHROME_UA)
            add("https://story.snapchat.com/@$cleanUser" to SnapchatStoryRepository.MOBILE_CHROME_UA)
            if (deepSearch) {
                add("https://www.snapchat.com/stories/$cleanUser" to SnapchatStoryRepository.MOBILE_CHROME_UA)
                add(ArtistProfile.profileUrlFor(cleanUser) to SnapchatStoryRepository.DESKTOP_CHROME_UA)
                add("https://www.snapchat.com/@$cleanUser" to SnapchatStoryRepository.MOBILE_CHROME_UA)
            }
        }.distinctBy { it.first to it.second }

        val rawScanLimit = if (deepSearch) 200 else 60

        val remoteResults = coroutineScope {
            urlsToFetch.map { (endpointUrl, ua) ->
                async(Dispatchers.IO) {
                    runCatching {
                        val html = repository.downloadHtml(endpointUrl, ua)
                        val extracted = extractRawVideoCandidatesFromText(
                            text = html,
                            normalizeUrl = repository::normalizeMediaUrl,
                            readNestedString = repository::readNestedString,
                            extractObjectsForKey = repository::extractJsonObjectsForKey,
                            rawScanLimit = rawScanLimit,
                            includeLooseCdnInDeepMode = deepSearch,
                        )
                        val parsedPayload = repository.parseHtmlDocument(
                            html = html,
                            targetUsername = cleanUser,
                            isDedicatedStoryPage = endpointUrl.contains("story.snapchat.com"),
                        )
                        extracted to parsedPayload
                    }
                }
            }.awaitAll()
        }

        var anyRemoteSuccess = false
        remoteResults.forEach { result ->
            result.fold(
                onSuccess = { (rawExtracted, parsedPayload) ->
                    anyRemoteSuccess = true
                    searchedRemote = true
                    rawExtracted.forEach(::register)
                    if (parsedPayload != null) {
                        val allParsed = parsedPayload.stories + parsedPayload.pinnedStories + parsedPayload.posts
                        allParsed.forEach { item ->
                            if (item.mediaType == MediaType.VIDEO) {
                                register(
                                    RawCandidate(
                                        url = item.mediaUrl,
                                        thumbnailUrl = item.thumbnailUrl,
                                        sourceKind = AlternateSourceKind.LIVE_REFETCH,
                                        isLikelyWatermarkFree = classifyWatermarkFreeHint(item.mediaUrl, isFromVideoMeta = false),
                                        durationSec = item.durationSec,
                                        title = item.title,
                                        timestampSec = item.timestampSec,
                                        idHint = item.id,
                                    )
                                )
                            }
                        }
                    }
                },
                onFailure = { err ->
                    if (remoteError == null) {
                        remoteError = err.localizedMessage
                    }
                },
            )
        }

        // Stage 3: Score & partition candidates using multiple signals.
        val scoredAll = candidateMap.values.map { raw ->
            val isCurrent = raw.url == target.mediaUrl
            val score = scoreCandidate(
                target = target,
                candidate = raw,
                canonicalThumbFn = repository::canonicalThumbnailKey,
            )
            AlternateVideoCandidate(
                url = raw.url,
                thumbnailUrl = raw.thumbnailUrl.ifBlank { target.thumbnailUrl },
                sourceKind = if (isCurrent) AlternateSourceKind.CURRENT_ITEM else raw.sourceKind,
                isLikelyWatermarkFree = raw.isLikelyWatermarkFree,
                isCurrent = isCurrent,
                matchScore = if (isCurrent) 100 else score,
                isStrongMatch = isCurrent || score >= STRONG_MATCH_THRESHOLD,
                resolutionLabel = inferResolutionHint(raw.url),
                fileSizeBytes = null,
                durationSec = raw.durationSec,
                title = raw.title,
                timestampSec = raw.timestampSec,
            )
        }

        val sortedInitial = sortCandidates(scoredAll, AlternateSortMode.BEST_MATCH)

        // Stage 4: Lightweight HEAD probe on top candidates to display real file sizes & resolution hints.
        val probeLimit = if (deepSearch) MAX_DEEP_HEAD_PROBES else MAX_HEAD_PROBES
        val probeTargets = sortedInitial.take(probeLimit)
        val probeMap = coroutineScope {
            probeTargets.map { candidate ->
                async(Dispatchers.IO) {
                    candidate.url to probeMediaMetadata(candidate.url)
                }
            }.awaitAll().toMap()
        }

        val enriched = sortedInitial.map { candidate ->
            val probe = probeMap[candidate.url]
            if (probe == null) {
                candidate
            } else {
                candidate.copy(
                    fileSizeBytes = probe.contentLengthBytes ?: candidate.fileSizeBytes,
                    resolutionLabel = candidate.resolutionLabel ?: inferResolutionFromSize(
                        probe.contentLengthBytes,
                        candidate.durationSec ?: target.durationSec,
                    ),
                )
            }
        }

        val exactMatches = sortCandidates(enriched.filter { it.isStrongMatch }, AlternateSortMode.BEST_MATCH)
        // In deep unfiltered search mode, surface every discovered video stream without strict score cutoffs.
        val closeMatches = sortCandidates(
            if (deepSearch) {
                enriched.filter { !it.isStrongMatch }.take(MAX_DEEP_UNFILTERED_MATCHES)
            } else {
                enriched.filter { !it.isStrongMatch && it.matchScore >= CLOSE_MATCH_THRESHOLD }
                    .take(MAX_CLOSE_MATCHES)
            },
            AlternateSortMode.BEST_MATCH,
        )

        val finalResult = AlternateSearchResult(
            targetId = target.id,
            targetUrl = target.mediaUrl,
            exactMatches = exactMatches,
            closeMatches = closeMatches,
            searchedRemote = searchedRemote,
            deepSearchUsed = deepSearch,
            searchedAtMs = System.currentTimeMillis(),
            usedCache = false,
            errorMessage = if (!anyRemoteSuccess && remoteError != null) remoteError else null,
        )
        resultCache[key] = finalResult
        finalResult
    }

    private data class HeadProbeResult(
        val contentLengthBytes: Long?,
        val contentType: String?,
    )

    private fun probeMediaMetadata(url: String): HeadProbeResult? {
        return runCatching {
            val req = Request.Builder()
                .url(url)
                .head()
                .header("User-Agent", SnapchatStoryRepository.MOBILE_CHROME_UA)
                .build()
            headClient.newCall(req).execute().use { resp ->
                val lenHeader = resp.header("Content-Length")?.toLongOrNull()?.takeIf { it > 0L }
                val contentType = resp.header("Content-Type")
                HeadProbeResult(
                    contentLengthBytes = lenHeader,
                    contentType = contentType,
                )
            }
        }.getOrNull()
    }

    private fun cacheKeyFor(target: StoryItem, deepSearch: Boolean): String {
        val canon = canonicalVideoKey(target.mediaUrl) ?: target.mediaUrl
        val mode = if (deepSearch) "deep" else "smart"
        return "${target.id}|$canon|$mode"
    }

    internal data class RawCandidate(
        val url: String,
        val thumbnailUrl: String,
        val sourceKind: AlternateSourceKind,
        val isLikelyWatermarkFree: Boolean,
        val durationSec: Int? = null,
        val title: String? = null,
        val timestampSec: Long = 0L,
        val idHint: String? = null,
    )

    private fun mergeRawCandidates(existing: RawCandidate, incoming: RawCandidate): RawCandidate {
        val bestKind = when {
            existing.sourceKind == AlternateSourceKind.CURRENT_ITEM || incoming.sourceKind == AlternateSourceKind.CURRENT_ITEM ->
                AlternateSourceKind.CURRENT_ITEM
            existing.sourceKind == AlternateSourceKind.CLEAN_SNAP_URLS || incoming.sourceKind == AlternateSourceKind.CLEAN_SNAP_URLS ->
                AlternateSourceKind.CLEAN_SNAP_URLS
            existing.sourceKind == AlternateSourceKind.LIVE_REFETCH || incoming.sourceKind == AlternateSourceKind.LIVE_REFETCH ->
                AlternateSourceKind.LIVE_REFETCH
            existing.sourceKind == AlternateSourceKind.ACCOUNT_CACHE || incoming.sourceKind == AlternateSourceKind.ACCOUNT_CACHE ->
                AlternateSourceKind.ACCOUNT_CACHE
            existing.sourceKind == AlternateSourceKind.DIRECT_STREAM || incoming.sourceKind == AlternateSourceKind.DIRECT_STREAM ->
                AlternateSourceKind.DIRECT_STREAM
            else -> AlternateSourceKind.WATERMARKED_META
        }
        return existing.copy(
            thumbnailUrl = existing.thumbnailUrl.ifBlank { incoming.thumbnailUrl },
            sourceKind = bestKind,
            isLikelyWatermarkFree = existing.isLikelyWatermarkFree || incoming.isLikelyWatermarkFree,
            durationSec = existing.durationSec ?: incoming.durationSec,
            title = existing.title?.takeIf { it.isNotBlank() } ?: incoming.title,
            timestampSec = maxOf(existing.timestampSec, incoming.timestampSec),
            idHint = existing.idHint ?: incoming.idHint,
        )
    }

    companion object {
        private const val CACHE_TTL_MS = 3L * 60L * 1000L // 3 minutes
        private const val STRONG_MATCH_THRESHOLD = 55
        private const val CLOSE_MATCH_THRESHOLD = 18
        private const val MAX_HEAD_PROBES = 10
        private const val MAX_DEEP_HEAD_PROBES = 18
        private const val MAX_CLOSE_MATCHES = 8
        private const val MAX_DEEP_UNFILTERED_MATCHES = 60

        private val RAW_VIDEO_URL_REGEX = Regex(
            """https?:\\?/\\?/(?:bolt-gcdn\.sc-cdn\.net|cf-st\.sc-cdn\.net|cf-media\.snapchat\.com)(?:\\/|[^"'\s<>\\])+""",
            RegexOption.IGNORE_CASE,
        )

        internal fun canonicalVideoKey(rawUrl: String?): String? {
            if (rawUrl.isNullOrBlank()) return null
            val noQuery = rawUrl.trim().substringBefore('?').substringBefore('#').lowercase(Locale.US)
            val path = noQuery.substringAfter("://").substringAfter('/', missingDelimiterValue = "")
            if (path.isBlank()) return null
            return path
                .replace(Regex("""\.(1322|1034|27|1023|410|400|256)\b"""), "")
                .replace(Regex("""\.(mp4|m3u8|mov|webm)$"""), "")
                .trim('/')
                .takeIf { it.length >= 6 }
        }

        internal fun classifyWatermarkFreeHint(url: String, isFromVideoMeta: Boolean): Boolean {
            if (isFromVideoMeta) return false
            val lower = url.lowercase(Locale.US)
            if (lower.contains("watermark") || lower.contains("_wm") || lower.contains("branded")) {
                return false
            }
            return lower.contains("bolt-gcdn.sc-cdn.net") ||
                lower.contains("cf-st.sc-cdn.net/d/") ||
                lower.contains("cf-media.snapchat.com")
        }

        internal fun inferResolutionHint(url: String): String? {
            val lower = url.lowercase(Locale.US)
            return when {
                lower.contains("1080") || lower.contains("fhd") || lower.contains(".1322.") -> "1080p"
                lower.contains("720") || lower.contains("hd") || lower.contains(".1034.") -> "720p"
                lower.contains("540") || lower.contains(".27.") -> "540p"
                lower.contains("480") || lower.contains("360") -> "SD"
                else -> null
            }
        }

        internal fun inferResolutionFromSize(bytes: Long?, durationSec: Int?): String? {
            if (bytes == null || bytes <= 0L) return null
            val dur = (durationSec ?: 10).coerceIn(2, 120)
            val kbps = (bytes * 8.0) / 1000.0 / dur
            return when {
                kbps >= 2600.0 -> "1080p+"
                kbps >= 1300.0 -> "720p+"
                kbps >= 650.0 -> "540p"
                else -> "SD"
            }
        }

        internal fun scoreCandidate(
            target: StoryItem,
            candidate: RawCandidate,
            canonicalThumbFn: (String?) -> String?,
        ): Int {
            if (candidate.url == target.mediaUrl) return 100
            var score = 0

            val targetVideoKey = canonicalVideoKey(target.mediaUrl)
            val candVideoKey = canonicalVideoKey(candidate.url)
            if (targetVideoKey != null && candVideoKey != null && targetVideoKey == candVideoKey) {
                score += 75
            }

            val targetThumbKey = canonicalThumbFn(target.thumbnailUrl)
            val candThumbKey = canonicalThumbFn(candidate.thumbnailUrl)
            if (targetThumbKey != null && candThumbKey != null && targetThumbKey == candThumbKey) {
                score += 65
            }

            if (!candidate.idHint.isNullOrBlank() && target.id.isNotBlank()) {
                val tId = target.id.substringAfterLast('_')
                val cId = candidate.idHint.substringAfterLast('_')
                if (tId.length >= 6 && tId == cId) {
                    score += 55
                }
            }

            val tDur = target.durationSec
            val cDur = candidate.durationSec
            if (tDur != null && cDur != null && tDur > 0 && cDur > 0) {
                val diff = abs(tDur - cDur)
                when {
                    diff <= 1 -> score += 25
                    diff <= 3 -> score += 14
                    diff <= 6 -> score += 6
                }
            }

            if (target.timestampSec > 0L && candidate.timestampSec > 0L) {
                val diffSec = abs(target.timestampSec - candidate.timestampSec)
                when {
                    diffSec <= 60L -> score += 20
                    diffSec <= 300L -> score += 12
                    diffSec <= 1800L -> score += 5
                }
            }

            val tTitle = target.title?.trim()?.lowercase(Locale.US).orEmpty()
            val cTitle = candidate.title?.trim()?.lowercase(Locale.US).orEmpty()
            if (tTitle.length >= 4 && cTitle.length >= 4) {
                if (tTitle == cTitle) {
                    score += 22
                } else {
                    val tWords = tTitle.split(Regex("\\s+")).filter { it.length >= 3 }.toSet()
                    val cWords = cTitle.split(Regex("\\s+")).filter { it.length >= 3 }.toSet()
                    if (tWords.isNotEmpty() && cWords.isNotEmpty()) {
                        val overlap = tWords.intersect(cWords).size
                        if (overlap > 0) {
                            score += (overlap * 14 / maxOf(tWords.size, cWords.size)).coerceAtLeast(6)
                        }
                    }
                }
            }

            if (candidate.sourceKind == AlternateSourceKind.CLEAN_SNAP_URLS && score > 0) {
                score += 8
            }

            return score.coerceIn(0, 99)
        }

        fun sortCandidates(
            items: List<AlternateVideoCandidate>,
            sortMode: AlternateSortMode = AlternateSortMode.BEST_MATCH,
        ): List<AlternateVideoCandidate> {
            return when (sortMode) {
                AlternateSortMode.BEST_MATCH -> items.sortedWith(
                    compareByDescending<AlternateVideoCandidate> { it.isStrongMatch }
                        .thenByDescending { it.isLikelyWatermarkFree && !it.isCurrent }
                        .thenByDescending { it.matchScore }
                        .thenByDescending { it.fileSizeBytes ?: -1L }
                        .thenByDescending { resolutionRank(it.resolutionLabel) }
                        .thenByDescending { it.isCurrent }
                )
                AlternateSortMode.HIGHEST_QUALITY -> items.sortedWith(
                    compareByDescending<AlternateVideoCandidate> { resolutionRank(it.resolutionLabel) }
                        .thenByDescending { it.fileSizeBytes ?: -1L }
                        .thenByDescending { it.isLikelyWatermarkFree }
                        .thenByDescending { it.matchScore }
                )
                AlternateSortMode.LARGEST_SIZE -> items.sortedWith(
                    compareByDescending<AlternateVideoCandidate> { it.fileSizeBytes ?: -1L }
                        .thenByDescending { resolutionRank(it.resolutionLabel) }
                        .thenByDescending { it.isLikelyWatermarkFree }
                        .thenByDescending { it.matchScore }
                )
            }
        }

        private fun resolutionRank(label: String?): Int = when (label) {
            "1080p+", "1080p" -> 4
            "720p+", "720p" -> 3
            "540p" -> 2
            "SD" -> 1
            else -> 0
        }

        internal fun extractRawVideoCandidatesFromText(
            text: String,
            normalizeUrl: (String?) -> String?,
            readNestedString: (org.json.JSONObject?, String) -> String?,
            extractObjectsForKey: (String, String) -> List<org.json.JSONObject>,
            rawScanLimit: Int = 60,
            includeLooseCdnInDeepMode: Boolean = false,
        ): List<RawCandidate> {
            if (text.isBlank()) return emptyList()
            val out = ArrayList<RawCandidate>()

            // 1. Clean snapUrls objects (highest priority for watermark-free video)
            extractObjectsForKey(text, "snapUrls").forEach { snapUrlsObj ->
                val thumb = normalizeUrl(
                    readNestedString(snapUrlsObj, "mediaPreviewUrl")
                        ?: readNestedString(snapUrlsObj, "thumbnailUrl")
                ).orEmpty()
                val candidates = listOf(
                    readNestedString(snapUrlsObj, "rawMediaUrl"),
                    readNestedString(snapUrlsObj, "originalMediaUrl"),
                    readNestedString(snapUrlsObj, "mediaUrl"),
                    readNestedString(snapUrlsObj, "encodedMediaUrl"),
                    readNestedString(snapUrlsObj, "streamingMediaUrl"),
                    readNestedString(snapUrlsObj, "boltMediaUrl"),
                    readNestedString(snapUrlsObj, "url"),
                )
                candidates.forEach { raw ->
                    val normalized = normalizeUrl(raw) ?: return@forEach
                    if (!isPhotoOnlyUrl(normalized)) {
                        out.add(
                            RawCandidate(
                                url = normalized,
                                thumbnailUrl = thumb,
                                sourceKind = AlternateSourceKind.CLEAN_SNAP_URLS,
                                isLikelyWatermarkFree = classifyWatermarkFreeHint(normalized, isFromVideoMeta = false),
                            )
                        )
                    }
                }
            }

            // 2. videoMetadata objects (usually watermarked fallback, kept visible for comparison)
            val watermarkedUrls = HashSet<String>()
            extractObjectsForKey(text, "videoMetadata").forEach { vm ->
                val contentUrl = normalizeUrl(vm.optString("contentUrl"))
                val thumb = normalizeUrl(vm.optString("thumbnailUrl")).orEmpty()
                val title = vm.optString("name").ifBlank { vm.optString("description") }.takeIf { it.isNotBlank() }
                if (contentUrl != null && !isPhotoOnlyUrl(contentUrl)) {
                    watermarkedUrls.add(contentUrl)
                    out.add(
                        RawCandidate(
                            url = contentUrl,
                            thumbnailUrl = thumb,
                            sourceKind = AlternateSourceKind.WATERMARKED_META,
                            isLikelyWatermarkFree = false,
                            title = title,
                        )
                    )
                }
            }

            // 3. Direct CDN video stream sweep inside page text (expanded when deepSearch is active)
            RAW_VIDEO_URL_REGEX.findAll(text).take(rawScanLimit).forEach { match ->
                val normalized = normalizeUrl(match.value) ?: return@forEach
                if (normalized in watermarkedUrls) return@forEach
                val lower = normalized.lowercase(Locale.US)
                val looksVideo = lower.contains("bolt-gcdn.sc-cdn.net") ||
                    lower.contains(".1322.") ||
                    lower.contains(".1034.") ||
                    lower.contains(".27.") ||
                    lower.contains(".mp4") ||
                    lower.contains(".m3u8") ||
                    lower.contains("irzxsoy") ||
                    (includeLooseCdnInDeepMode && (lower.contains("cf-st.sc-cdn.net/d/") || lower.contains("cf-media.snapchat.com")))
                if (looksVideo && !isPhotoOnlyUrl(normalized)) {
                    out.add(
                        RawCandidate(
                            url = normalized,
                            thumbnailUrl = "",
                            sourceKind = AlternateSourceKind.DIRECT_STREAM,
                            isLikelyWatermarkFree = classifyWatermarkFreeHint(normalized, isFromVideoMeta = false),
                        )
                    )
                }
            }

            return out
        }

        private fun isPhotoOnlyUrl(url: String): Boolean {
            val lower = url.lowercase(Locale.US)
            return lower.contains(".400.") ||
                lower.contains(".1023.") ||
                lower.contains(".256.") ||
                lower.contains(".410.") ||
                lower.contains("_fmjpeg") ||
                lower.contains("_fmpng") ||
                lower.contains("_fmwebp") ||
                lower.endsWith(".jpg") ||
                lower.endsWith(".jpeg") ||
                lower.endsWith(".png") ||
                lower.endsWith(".webp") ||
                lower.contains("bitmoji") ||
                lower.contains("snapcode") ||
                lower.contains("avatar")
        }
    }
}
