package com.example.data

enum class MediaType {
    VIDEO,
    PHOTO,
}

enum class ContentSection {
    ALL,
    STORIES,
    POSTS,
}

enum class StorySubSection {
    ACTIVE,
    PINNED,
}

enum class MediaSortOrder {
    NEWEST,
    OLDEST,
    MOST_POPULAR,
}

data class StoryItem(
    val id: String,
    val index: Int,
    val mediaUrl: String,
    val thumbnailUrl: String,
    val mediaType: MediaType,
    val timestampSec: Long,
    val durationSec: Int? = null,
    val section: ContentSection = ContentSection.STORIES,
    val storySubSection: StorySubSection = StorySubSection.ACTIVE,
    val title: String? = null,
    val viewCount: Long = 0L,
)

data class ArtistProfile(
    val username: String = RAHMA_USERNAME,
    val displayName: String = "رحمة رياض",
    val bio: String = "",
    val avatarUrl: String? = null,
    val heroUrl: String? = null,
    val subscriberCount: String? = null,
    val profileUrl: String = RAHMA_PROFILE_URL,
) {
    val isDefaultRahma: Boolean
        get() = username.equals(RAHMA_USERNAME, ignoreCase = true)

    companion object {
        const val RAHMA_USERNAME = "rahmariad"
        const val RAHMA_PROFILE_URL =
            "https://www.snapchat.com/add/rahmariad?share_id=wYQisVCM0c8&locale=ar-EG"
        const val RAHMA_AT_URL = "https://www.snapchat.com/@rahmariad"

        fun profileUrlFor(username: String): String {
            val clean = username.trim().removePrefix("@").lowercase()
            return if (clean == RAHMA_USERNAME) {
                RAHMA_PROFILE_URL
            } else {
                "https://www.snapchat.com/add/$clean?locale=ar-EG"
            }
        }

        fun forUsername(username: String, customLabel: String? = null): ArtistProfile {
            val clean = username.trim().removePrefix("@").lowercase().ifBlank { RAHMA_USERNAME }
            val fallbackName = when {
                !customLabel.isNullOrBlank() -> customLabel.trim()
                clean == RAHMA_USERNAME -> "رحمة رياض"
                else -> "@$clean"
            }
            return ArtistProfile(
                username = clean,
                displayName = fallbackName,
                profileUrl = profileUrlFor(clean),
            )
        }
    }
}

data class StoriesPayload(
    val profile: ArtistProfile,
    val stories: List<StoryItem>,
    val pinnedStories: List<StoryItem> = emptyList(),
    val posts: List<StoryItem> = emptyList(),
    val fetchedAtMs: Long = System.currentTimeMillis(),
)

data class SharedPostPayload(
    val sourceUrl: String,
    val items: List<StoryItem>,
    val authorUsername: String? = null,
    val authorDisplayName: String? = null,
)

data class DomMediaEntry(
    val mediaUrl: String,
    val thumbnailUrl: String?,
    val isVideo: Boolean,
    val title: String?,
    val isStoryHint: Boolean,
)
