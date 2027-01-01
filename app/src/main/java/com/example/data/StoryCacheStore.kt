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

    suspend fun load(username: String = ArtistProfile.RAHMA_USERNAME): StoriesPayload? = withContext(Dispatchers.IO) {
        runCatching {
            val file = cacheFileFor(username)
            if (!file.exists() || file.length() <= 2L) return@withContext null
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
            ).filterNot { it.isActiveStoryExpired(nowSec) }
            val pinnedStories = parseItems(
                array = root.optJSONArray("pinnedStories"),
                fallbackSection = ContentSection.STORIES,
                fallbackSubSection = StorySubSection.PINNED,
                savedAtSec = savedAtSec,
            )
            val posts = parseItems(
                array = root.optJSONArray("posts"),
                fallbackSection = ContentSection.POSTS,
                fallbackSubSection = StorySubSection.ACTIVE,
                savedAtSec = savedAtSec,
            )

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
                    put("expiresAtSec", item.expiresAtSec)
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
            val resolvedExpiresAt = when {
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
                    storySubSection = subSection,
                    title = obj.optString("title").takeIf { it.isNotBlank() },
                    viewCount = obj.optLong("viewCount", 0L).coerceAtLeast(0L),
                    expiresAtSec = resolvedExpiresAt,
                )
            )
        }
        return list
    }
}
