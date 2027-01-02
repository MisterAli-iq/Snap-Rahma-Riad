package com.example.data

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/**
 * Lightweight on-device per-username JSON cache for active stories, pinned stories (highlights), and posts.
 * Allows the app to render content instantaneously on launch while refreshing live in the background.
 */
class StoryCacheStore(private val context: Context) {

    private fun cacheFileFor(username: String): File {
        val safe = username.lowercase().replace(Regex("[^a-z0-9._-]"), "_")
        return File(context.filesDir, "snap_cache_${safe}_v4.json")
    }

    private fun permanentHighlightsFileFor(username: String): File {
        val safe = username.lowercase().replace(Regex("[^a-z0-9._-]"), "_")
        return File(context.filesDir, "snap_permanent_highlights_${safe}_v1.json")
    }

    suspend fun loadPermanentHighlights(
        username: String = ArtistProfile.RAHMA_USERNAME,
    ): List<StoryItem> = withContext(Dispatchers.IO) {
        loadPermanentHighlightsBlocking(username)
    }

    private fun loadPermanentHighlightsBlocking(username: String): List<StoryItem> {
        return runCatching {
            val file = permanentHighlightsFileFor(username)
            if (!file.exists() || file.length() <= 2L) return emptyList()
            val arr = JSONArray(file.readText())
            parseItems(
                array = arr,
                fallbackSection = ContentSection.STORIES,
                fallbackSubSection = StorySubSection.PINNED,
                savedAtSec = System.currentTimeMillis() / 1000L,
            ).mapIndexed { idx, item ->
                item.copy(
                    index = idx,
                    section = ContentSection.STORIES,
                    storySubSection = StorySubSection.PINNED,
                    expiresAtSec = 0L,
                    isManuallyPinned = true,
                )
            }
        }.getOrDefault(emptyList())
    }

    suspend fun addPermanentHighlights(
        username: String = ArtistProfile.RAHMA_USERNAME,
        newItems: List<StoryItem>,
    ): List<StoryItem> = withContext(Dispatchers.IO) {
        if (newItems.isEmpty()) return@withContext loadPermanentHighlightsBlocking(username)
        val merged = LinkedHashMap<String, StoryItem>()
        newItems.forEach { item ->
            merged[item.mediaUrl] = item.copy(
                section = ContentSection.STORIES,
                storySubSection = StorySubSection.PINNED,
                expiresAtSec = 0L,
                isManuallyPinned = true,
            )
        }
        loadPermanentHighlightsBlocking(username).forEach { existing ->
            merged.putIfAbsent(existing.mediaUrl, existing)
        }
        val finalItems = merged.values.toList().mapIndexed { idx, item ->
            item.copy(
                index = idx,
                section = ContentSection.STORIES,
                storySubSection = StorySubSection.PINNED,
                expiresAtSec = 0L,
                isManuallyPinned = true,
            )
        }
        runCatching {
            val targetFile = permanentHighlightsFileFor(username)
            val tmp = File(context.filesDir, "${targetFile.name}.tmp")
            val json = encodeItems(finalItems).toString()
            tmp.writeText(json)
            if (!tmp.renameTo(targetFile)) {
                targetFile.writeText(json)
                tmp.delete()
            }
        }
        finalItems
    }

    suspend fun replacePermanentHighlightUrl(
        username: String = ArtistProfile.RAHMA_USERNAME,
        oldUrl: String,
        updatedItem: StoryItem,
    ): Unit = withContext(Dispatchers.IO) {
        val current = loadPermanentHighlightsBlocking(username)
        if (current.none { it.mediaUrl == oldUrl }) return@withContext
        val updatedList = current.mapIndexed { idx, item ->
            if (item.mediaUrl == oldUrl) {
                updatedItem.copy(
                    index = idx,
                    section = ContentSection.STORIES,
                    storySubSection = StorySubSection.PINNED,
                    expiresAtSec = 0L,
                    isManuallyPinned = true,
                )
            } else {
                item.copy(index = idx)
            }
        }
        runCatching {
            val targetFile = permanentHighlightsFileFor(username)
            val tmp = File(context.filesDir, "${targetFile.name}.tmp")
            val json = encodeItems(updatedList).toString()
            tmp.writeText(json)
            if (!tmp.renameTo(targetFile)) {
                targetFile.writeText(json)
                tmp.delete()
            }
        }
    }

    suspend fun load(username: String = ArtistProfile.RAHMA_USERNAME): StoriesPayload? = withContext(Dispatchers.IO) {
        runCatching {
            val permanentHighlights = loadPermanentHighlightsBlocking(username)
            val permanentUrls = permanentHighlights.map { it.mediaUrl }.toSet()
            val file = cacheFileFor(username)
            if (!file.exists() || file.length() <= 2L) {
                return@withContext if (permanentHighlights.isNotEmpty()) {
                    StoriesPayload(
                        profile = ArtistProfile.forUsername(username),
                        stories = emptyList(),
                        pinnedStories = permanentHighlights,
                        posts = emptyList(),
                    )
                } else {
                    null
                }
            }
            val root = JSONObject(file.readText())
            val savedAtMs = root.optLong("savedAtMs", 0L)
            val nowSec = System.currentTimeMillis() / 1000L
            val savedAtSec = if (savedAtMs > 0L) savedAtMs / 1000L else nowSec

            val profileJson = root.optJSONObject("profile")
            val defaultName = if (username.equals(ArtistProfile.RAHMA_USERNAME, ignoreCase = true)) {
                "رحمة رياض"
            } else {
                "@$username"
            }
            val profile = if (profileJson != null) {
                ArtistProfile(
                    username = profileJson.optString("username").ifBlank { username },
                    displayName = profileJson.optString("displayName").ifBlank { defaultName },
                    bio = profileJson.optString("bio").orEmpty(),
                    avatarUrl = profileJson.optString("avatarUrl").takeIf { it.isNotBlank() },
                    heroUrl = profileJson.optString("heroUrl").takeIf { it.isNotBlank() },
                    subscriberCount = profileJson.optString("subscriberCount").takeIf { it.isNotBlank() },
                    profileUrl = ArtistProfile.profileUrlFor(username),
                )
            } else {
                ArtistProfile.forUsername(username)
            }

            val activeStories = parseItems(
                array = root.optJSONArray("stories"),
                fallbackSection = ContentSection.STORIES,
                fallbackSubSection = StorySubSection.ACTIVE,
                savedAtSec = savedAtSec,
            ).filterNot { it.isActiveStoryExpired(nowSec) || it.mediaUrl in permanentUrls }

            val pinnedMap = LinkedHashMap<String, StoryItem>()
            permanentHighlights.forEach { pinnedMap[it.mediaUrl] = it }
            parseItems(
                array = root.optJSONArray("pinnedStories"),
                fallbackSection = ContentSection.STORIES,
                fallbackSubSection = StorySubSection.PINNED,
                savedAtSec = savedAtSec,
            ).forEach { item ->
                pinnedMap.putIfAbsent(item.mediaUrl, item)
            }
            val pinnedStories = pinnedMap.values.toList().mapIndexed { idx, item ->
                item.copy(
                    index = idx,
                    section = ContentSection.STORIES,
                    storySubSection = StorySubSection.PINNED,
                    expiresAtSec = 0L,
                )
            }

            val posts = parseItems(
                array = root.optJSONArray("posts"),
                fallbackSection = ContentSection.POSTS,
                fallbackSubSection = StorySubSection.ACTIVE,
                savedAtSec = savedAtSec,
            ).filterNot { it.mediaUrl in permanentUrls }

            if (activeStories.isEmpty() && pinnedStories.isEmpty() && posts.isEmpty() && profile.avatarUrl == null) {
                null
            } else {
                StoriesPayload(
                    profile = profile,
                    stories = activeStories,
                    pinnedStories = pinnedStories,
                    posts = posts,
                )
            }
        }.getOrNull()
    }

    suspend fun save(
        username: String = ArtistProfile.RAHMA_USERNAME,
        payload: StoriesPayload,
    ) = withContext(Dispatchers.IO) {
        runCatching {
            val nowSec = System.currentTimeMillis() / 1000L
            val unexpiredStories = payload.stories
                .filterNot { it.isActiveStoryExpired(nowSec) }
                .map { item ->
                    item.copy(expiresAtSec = item.resolvedActiveStoryExpirySec(nowSec))
                }
            if (unexpiredStories.isEmpty() && payload.pinnedStories.isEmpty() && payload.posts.isEmpty()) {
                return@withContext
            }
            val targetFile = cacheFileFor(username)
            val root = JSONObject().apply {
                put("savedAtMs", System.currentTimeMillis())
                put(
                    "profile",
                    JSONObject().apply {
                        put("username", payload.profile.username)
                        put("displayName", payload.profile.displayName)
                        put("bio", payload.profile.bio)
                        put("avatarUrl", payload.profile.avatarUrl.orEmpty())
                        put("heroUrl", payload.profile.heroUrl.orEmpty())
                        put("subscriberCount", payload.profile.subscriberCount.orEmpty())
                    }
                )
                put("stories", encodeItems(unexpiredStories))
                put("pinnedStories", encodeItems(payload.pinnedStories))
                put("posts", encodeItems(payload.posts))
            }
            val tmp = File(context.filesDir, "${targetFile.name}.tmp")
            tmp.writeText(root.toString())
            if (!tmp.renameTo(targetFile)) {
                targetFile.writeText(root.toString())
                tmp.delete()
            }
        }
    }

    private fun encodeItems(items: List<StoryItem>): JSONArray {
        val arr = JSONArray()
        items.forEach { item ->
            arr.put(
                JSONObject().apply {
                    put("id", item.id)
                    put("index", item.index)
                    put("mediaUrl", item.mediaUrl)
                    put("thumbnailUrl", item.thumbnailUrl)
                    put("mediaType", item.mediaType.name)
                    put("timestampSec", item.timestampSec)
                    put("durationSec", item.durationSec ?: -1)
                    put("section", item.section.name)
                    put("storySubSection", item.storySubSection.name)
                    put("title", item.title.orEmpty())
                    put("viewCount", item.viewCount)
                    put("expiresAtSec", if (item.isManuallyPinned) 0L else item.expiresAtSec)
                    put("isManuallyPinned", item.isManuallyPinned)
                }
            )
        }
        return arr
    }

    private fun parseItems(
        array: JSONArray?,
        fallbackSection: ContentSection,
        fallbackSubSection: StorySubSection,
        savedAtSec: Long,
    ): List<StoryItem> {
        if (array == null) return emptyList()
        val list = ArrayList<StoryItem>(array.length())
        for (i in 0 until array.length()) {
            val obj = array.optJSONObject(i) ?: continue
            val url = obj.optString("mediaUrl").takeIf { it.startsWith("http") } ?: continue
            val thumb = obj.optString("thumbnailUrl").takeIf { it.startsWith("http") } ?: url
            val mediaType = runCatching {
                MediaType.valueOf(obj.optString("mediaType"))
            }.getOrDefault(MediaType.PHOTO)
            val section = runCatching {
                ContentSection.valueOf(obj.optString("section"))
            }.getOrDefault(fallbackSection)
            val subSection = runCatching {
                StorySubSection.valueOf(obj.optString("storySubSection"))
            }.getOrDefault(fallbackSubSection)
            val duration = obj.optInt("durationSec", -1).takeIf { it > 0 }
            val timestampSec = obj.optLong("timestampSec", 0L)
            val rawExpiresAt = obj.optLong("expiresAtSec", 0L)
            val isManuallyPinned = obj.optBoolean("isManuallyPinned", false)
            val resolvedExpiresAt = when {
                isManuallyPinned -> 0L
                section != ContentSection.STORIES || subSection != StorySubSection.ACTIVE -> 0L
                rawExpiresAt > 0L -> rawExpiresAt
                timestampSec > 0L -> timestampSec + StoryItem.ACTIVE_STORY_LIFETIME_SEC
                else -> savedAtSec + StoryItem.ACTIVE_STORY_LIFETIME_SEC
            }

            list.add(
                StoryItem(
                    id = obj.optString("id").ifBlank { "${section.name.lowercase()}_${subSection.name.lowercase()}_$i" },
                    index = i,
                    mediaUrl = url,
                    thumbnailUrl = thumb,
                    mediaType = mediaType,
                    timestampSec = timestampSec,
                    durationSec = duration,
                    section = section,
                    storySubSection = if (isManuallyPinned) StorySubSection.PINNED else subSection,
                    title = obj.optString("title").takeIf { it.isNotBlank() },
                    viewCount = obj.optLong("viewCount", 0L).coerceAtLeast(0L),
                    expiresAtSec = resolvedExpiresAt,
                    isManuallyPinned = isManuallyPinned,
                )
            )
        }
        return list
    }
}
