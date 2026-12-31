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
            val nowMs = System.currentTimeMillis()
            val activeStoriesExpired = savedAtMs > 0L && (nowMs - savedAtMs) > ACTIVE_STORIES_TTL_MS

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

            val activeStories = if (activeStoriesExpired) {
                emptyList()
            } else {
                parseItems(root.optJSONArray("stories"), ContentSection.STORIES, StorySubSection.ACTIVE)
            }
            val pinnedStories = parseItems(
                root.optJSONArray("pinnedStories"),
                ContentSection.STORIES,
                StorySubSection.PINNED,
            )
            val posts = parseItems(root.optJSONArray("posts"), ContentSection.POSTS, StorySubSection.ACTIVE)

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
            if (payload.stories.isEmpty() && payload.pinnedStories.isEmpty() && payload.posts.isEmpty()) {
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
                put("stories", encodeItems(payload.stories))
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
                }
            )
        }
        return arr
    }

    private fun parseItems(
        array: JSONArray?,
        fallbackSection: ContentSection,
        fallbackSubSection: StorySubSection,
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

            list.add(
                StoryItem(
                    id = obj.optString("id").ifBlank { "${section.name.lowercase()}_${subSection.name.lowercase()}_$i" },
                    index = i,
                    mediaUrl = url,
                    thumbnailUrl = thumb,
                    mediaType = mediaType,
                    timestampSec = obj.optLong("timestampSec", 0L),
                    durationSec = duration,
                    section = section,
                    storySubSection = subSection,
                    title = obj.optString("title").takeIf { it.isNotBlank() },
                    viewCount = obj.optLong("viewCount", 0L).coerceAtLeast(0L),
                )
            )
        }
        return list
    }

    companion object {
        private const val ACTIVE_STORIES_TTL_MS = 6L * 60L * 60L * 1000L // 6 hours
    }
}
