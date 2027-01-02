package com.example.data

import android.content.Context
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.test.core.app.ApplicationProvider
import com.example.R
import com.example.ui.SelectionBottomActionBar
import com.example.ui.theme.RahmaStoriesTheme
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class PermanentHighlightsTest {

    @get:Rule
    val composeTestRule = createComposeRule()

    @Test
    fun `manually pinned story never expires regardless of age`() {
        val oldTimestampSec = 1_500_000_000L
        val nowSec = oldTimestampSec + (365L * 24L * 3600L * 5L) // 5 years later
        val pinned = StoryItem(
            id = "s1",
            index = 0,
            mediaUrl = "https://bolt-gcdn.sc-cdn.net/s1.mp4",
            thumbnailUrl = "https://cf-st.sc-cdn.net/d/s1.jpg",
            mediaType = MediaType.VIDEO,
            timestampSec = oldTimestampSec,
            section = ContentSection.STORIES,
            storySubSection = StorySubSection.PINNED,
            expiresAtSec = 0L,
            isManuallyPinned = true,
        )
        assertFalse(pinned.isActiveStoryExpired(nowSec))
        assertEquals(0L, pinned.resolvedActiveStoryExpirySec(nowSec))
    }

    @Test
    fun `permanent highlights survive cache load and are excluded from active stories`() = runTest {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val store = StoryCacheStore(context)
        val user = "perm_highlight_test_user"

        val activeItem = StoryItem(
            id = "a1",
            index = 0,
            mediaUrl = "https://bolt-gcdn.sc-cdn.net/keep_forever.mp4",
            thumbnailUrl = "https://cf-st.sc-cdn.net/d/keep_forever.jpg",
            mediaType = MediaType.VIDEO,
            timestampSec = System.currentTimeMillis() / 1000L,
            section = ContentSection.STORIES,
            storySubSection = StorySubSection.ACTIVE,
        )
        val regularActive = StoryItem(
            id = "a2",
            index = 1,
            mediaUrl = "https://bolt-gcdn.sc-cdn.net/normal_active.mp4",
            thumbnailUrl = "https://cf-st.sc-cdn.net/d/normal_active.jpg",
            mediaType = MediaType.VIDEO,
            timestampSec = System.currentTimeMillis() / 1000L,
            section = ContentSection.STORIES,
            storySubSection = StorySubSection.ACTIVE,
        )

        store.save(
            username = user,
            payload = StoriesPayload(
                profile = ArtistProfile.forUsername(user),
                stories = listOf(activeItem, regularActive),
                pinnedStories = emptyList(),
                posts = emptyList(),
            ),
        )
        store.addPermanentHighlights(user, listOf(activeItem))

        val loaded = store.load(user)
        assertNotNull(loaded)
        loaded!!
        assertEquals(listOf(activeItem.mediaUrl), loaded.pinnedStories.map { it.mediaUrl })
        assertTrue(loaded.pinnedStories.first().isManuallyPinned)
        assertEquals(0L, loaded.pinnedStories.first().expiresAtSec)
        assertEquals(listOf(regularActive.mediaUrl), loaded.stories.map { it.mediaUrl })
    }

    @Test
    fun `selection bottom action bar shows move to highlights button only when enabled`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        assertEquals("✪•Snap RahmaRiad", context.getString(R.string.app_name))

        composeTestRule.setContent {
            RahmaStoriesTheme(darkTheme = true) {
                SelectionBottomActionBar(
                    visible = true,
                    selectedCount = 2,
                    selectedVideoCount = 1,
                    onDownloadSelected = {},
                    onMergeAndDownload = {},
                    showMoveToHighlights = true,
                    onMoveToHighlights = {},
                )
            }
        }
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("move_to_highlights_button").assertIsDisplayed()
    }
}
