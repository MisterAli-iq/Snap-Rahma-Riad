package com.example.update

import android.content.Context
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.core.app.ApplicationProvider
import com.example.data.ContentSection
import com.example.data.MediaSortOrder
import com.example.data.MediaType
import com.example.data.StoryItem
import com.example.ui.SettingsUpdatesSection
import com.example.ui.StoriesUiState
import com.example.ui.buildCompatibleWebViewUserAgent
import com.example.ui.resolveHttp400FallbackUrl
import com.example.ui.theme.RahmaStoriesTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class AppUpdateManagerTest {

    @get:Rule
    val composeTestRule = createComposeRule()

    @Before
    fun setUp() {
        AppUpdateManager.resetForTest()
    }

    @Test
    fun `semantic version comparison handles numeric segments and v prefix accurately`() {
        assertTrue(AppUpdateManager.isRemoteNewer("v1.10", "1.2"))
        assertTrue(AppUpdateManager.isRemoteNewer("V2.0.1", "2.0"))
        assertTrue(AppUpdateManager.isRemoteNewer("1.2.1", "1.2.0"))
        assertFalse(AppUpdateManager.isRemoteNewer("v1.1.0", "1.1"))
        assertFalse(AppUpdateManager.isRemoteNewer("1.2", "1.10"))
        assertEquals(0, AppUpdateManager.compareVersions("v1.5.0", "1.5"))
    }

    @Test
    fun `parseReleaseJson ignores drafts and picks first https apk asset`() {
        val draftJson = """
            {
              "tag_name": "v2.0",
              "name": "Draft Release",
              "draft": true,
              "assets": [
                {"name": "RahmaRiadStories-v2.0.apk", "browser_download_url": "https://example.com/app.apk", "size": 1048576}
              ]
            }
        """.trimIndent()
        assertNull(AppUpdateManager.parseReleaseJson(draftJson))

        val validJson = """
            {
              "tag_name": "v1.2",
              "name": "RahmaRiadStories v1.2",
              "body": "تحسينات جديدة",
              "published_at": "2026-12-31T10:00:00Z",
              "html_url": "https://github.com/MisterAli-iq/RahmaRiadStories/releases/tag/v1.2",
              "draft": false,
              "assets": [
                {"name": "notes.txt", "browser_download_url": "https://example.com/notes.txt", "size": 500},
                {"name": "insecure.apk", "browser_download_url": "http://example.com/insecure.apk", "size": 500},
                {"name": "RahmaRiadStories-v1.2.apk", "browser_download_url": "https://github.com/MisterAli-iq/RahmaRiadStories/releases/download/v1.2/RahmaRiadStories-v1.2.apk", "size": 19293798}
              ]
            }
        """.trimIndent()

        val parsed = AppUpdateManager.parseReleaseJson(validJson)
        assertNotNull(parsed)
        parsed!!
        assertEquals("v1.2", parsed.tagName)
        assertEquals("1.2", parsed.versionName)
        assertEquals("RahmaRiadStories-v1.2.apk", parsed.apkFileName)
        assertEquals(19293798L, parsed.apkSizeBytes)
        assertTrue(parsed.apkDownloadUrl!!.startsWith("https://"))
    }

    @Test
    fun `formats apk size and Arabic relative last checked time`() {
        assertEquals("18.4 MB", AppUpdateManager.formatApkSize(19_293_798L))
        assertEquals("512 KB", AppUpdateManager.formatApkSize(524_288L))
        assertEquals("", AppUpdateManager.formatApkSize(0L))

        val now = 1_700_000_000_000L
        assertEquals("لم يتم الفحص بعد", AppUpdateManager.formatLastCheckedArabic(0L, now))
        assertEquals("الآن", AppUpdateManager.formatLastCheckedArabic(now - 20_000L, now))
        assertEquals("منذ دقيقة واحدة", AppUpdateManager.formatLastCheckedArabic(now - 60_000L, now))
        assertEquals("منذ 5 دقائق", AppUpdateManager.formatLastCheckedArabic(now - 5 * 60_000L, now))
        assertEquals("منذ ساعتين", AppUpdateManager.formatLastCheckedArabic(now - 2 * 3_600_000L, now))
    }

    @Test
    fun `auto check preference defaults to true and persists changes`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        assertTrue(AppUpdateManager.isAutoCheckEnabled(context))
        AppUpdateManager.setAutoCheckEnabled(context, false)
        assertFalse(AppUpdateManager.isAutoCheckEnabled(context))
        AppUpdateManager.setAutoCheckEnabled(context, true)
        assertTrue(AppUpdateManager.isAutoCheckEnabled(context))
    }

    @Test
    fun `media sort order sorts by newest oldest and most popular accurately`() {
        val items = listOf(
            StoryItem("a", 0, "https://a", "https://a", MediaType.VIDEO, timestampSec = 100L, section = ContentSection.POSTS, viewCount = 500L),
            StoryItem("b", 1, "https://b", "https://b", MediaType.VIDEO, timestampSec = 300L, section = ContentSection.POSTS, viewCount = 100L),
            StoryItem("c", 2, "https://c", "https://c", MediaType.VIDEO, timestampSec = 200L, section = ContentSection.POSTS, viewCount = 9_000L),
        )
        val newest = StoriesUiState(posts = items, activeSection = ContentSection.POSTS, sortOrder = MediaSortOrder.NEWEST).filteredStories
        assertEquals(listOf("b", "c", "a"), newest.map { it.id })

        val oldest = StoriesUiState(posts = items, activeSection = ContentSection.POSTS, sortOrder = MediaSortOrder.OLDEST).filteredStories
        assertEquals(listOf("a", "c", "b"), oldest.map { it.id })

        val popular = StoriesUiState(posts = items, activeSection = ContentSection.POSTS, sortOrder = MediaSortOrder.MOST_POPULAR).filteredStories
        assertEquals(listOf("c", "a", "b"), popular.map { it.id })
    }

    @Test
    fun `settings updates card starts collapsed and shows update available details when expanded`() {
        val release = AppUpdateReleaseInfo(
            tagName = "v2.0",
            versionName = "2.0",
            title = "RahmaRiadStories v2.0",
            changelog = "ميزات جديدة وتحسينات في الأداء",
            publishedAtIso = "2026-12-31T10:00:00Z",
            apkDownloadUrl = "https://github.com/MisterAli-iq/RahmaRiadStories/releases/download/v2.0/RahmaRiadStories-v2.0.apk",
            apkFileName = "RahmaRiadStories-v2.0.apk",
            apkSizeBytes = 15_728_640L,
            releasePageUrl = AppUpdateManager.RELEASES_PAGE_URL,
        )

        var openedUrl: String? = null
        composeTestRule.setContent {
            RahmaStoriesTheme(darkTheme = true) {
                androidx.compose.foundation.layout.Column(
                    modifier = androidx.compose.ui.Modifier.verticalScroll(
                        androidx.compose.foundation.rememberScrollState()
                    )
                ) {
                    SettingsUpdatesSection(
                        updateState = AppUpdateCheckState.UpdateAvailable(
                            currentVersionName = "1.1",
                            release = release,
                        ),
                        autoCheckEnabled = true,
                        lastCheckedAtMs = System.currentTimeMillis(),
                        onCheckForUpdates = {},
                        onDownloadUpdate = {},
                        onOpenReleasesPage = { openedUrl = it },
                        onToggleAutoCheck = {},
                    )
                }
            }
        }
        composeTestRule.waitForIdle()

        // Collapsed by default: header and status badge visible, body not shown
        composeTestRule.onNodeWithTag("updates_section_header").assertIsDisplayed()
        composeTestRule.onNodeWithTag("updates_status_badge", useUnmergedTree = true).assertIsDisplayed()
        composeTestRule.onNodeWithTag("check_updates_button").assertDoesNotExist()

        // Expand card
        composeTestRule.onNodeWithTag("updates_section_header").performClick()
        composeTestRule.waitForIdle()

        composeTestRule.onNodeWithTag("check_updates_button").performScrollTo().assertIsDisplayed()
        composeTestRule.onNodeWithTag("update_available_card").performScrollTo().assertIsDisplayed()
        composeTestRule.onNodeWithTag("download_update_button").performScrollTo().assertIsDisplayed()
        composeTestRule.onNodeWithTag("open_releases_button").performScrollTo().assertIsDisplayed()
        // Editable input & save button must be gone; read-only link card opens official releases page
        composeTestRule.onNodeWithTag("updates_repo_url_input").assertDoesNotExist()
        composeTestRule.onNodeWithTag("updates_save_repo_button").assertDoesNotExist()
        composeTestRule.onNodeWithTag("updates_releases_link_card").performScrollTo().assertIsDisplayed()
        composeTestRule.onNodeWithTag("updates_view_releases_button").performScrollTo().performClick()
        assertEquals(AppUpdateManager.RELEASES_PAGE_URL, openedUrl)
        composeTestRule.onNodeWithTag("auto_check_updates_switch").performScrollTo().assertIsDisplayed()
    }

    @Test
    fun `parseGitHubRepoSlug validates and normalizes repo URLs accurately`() {
        assertEquals("owner/my-repo", AppUpdateManager.parseGitHubRepoSlug("owner/my-repo"))
        assertEquals("owner/my-repo", AppUpdateManager.parseGitHubRepoSlug("https://github.com/owner/my-repo"))
        assertEquals("owner/my-repo", AppUpdateManager.parseGitHubRepoSlug("https://github.com/owner/my-repo/releases/latest"))
        assertEquals("owner/my-repo", AppUpdateManager.parseGitHubRepoSlug("https://www.github.com/owner/my-repo.git?tab=1#top"))
        assertEquals("owner/my-repo", AppUpdateManager.parseGitHubRepoSlug("github.com/owner/my-repo/"))

        assertNull(AppUpdateManager.parseGitHubRepoSlug(""))
        assertNull(AppUpdateManager.parseGitHubRepoSlug("https://google.com/owner/repo"))
        assertNull(AppUpdateManager.parseGitHubRepoSlug("https://github.com/onlyowner"))
        assertNull(AppUpdateManager.parseGitHubRepoSlug("javascript:alert(1)"))
    }

    @Test
    fun `initialize clears any stale custom repo slug and locks to official releases URL`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        context.getSharedPreferences("app_update_prefs_v1", Context.MODE_PRIVATE)
            .edit()
            .putString("github_repo_slug", "bad-owner/bad-repo")
            .apply()

        AppUpdateManager.initialize(context)
        assertEquals(AppUpdateManager.DEFAULT_REPO_SLUG, AppUpdateManager.getConfiguredRepoSlug(context))
        assertEquals(
            "https://github.com/MisterAli-iq/Snap-Rahma-Riad/releases",
            AppUpdateManager.releasesPageUrl(),
        )
        assertEquals(
            "https://api.github.com/repos/MisterAli-iq/Snap-Rahma-Riad/releases/latest",
            AppUpdateManager.latestReleaseApiUrl(),
        )
    }

    @Test
    fun `buildCompatibleWebViewUserAgent strips wv markers while preserving real Android Chromium version`() {
        val defaultUa = "Mozilla/5.0 (Linux; Android 14; Pixel 8 Build/AP2A; wv) AppleWebKit/537.36 (KHTML, like Gecko) Version/4.0 Chrome/131.0.6778.135 Mobile Safari/537.36"
        val cleaned = buildCompatibleWebViewUserAgent(defaultUa)
        assertFalse(cleaned.contains("; wv"))
        assertFalse(cleaned.contains("Version/4.0"))
        assertTrue(cleaned.contains("Android 14"))
        assertTrue(cleaned.contains("Chrome/131.0.6778.135"))

        val fallback = buildCompatibleWebViewUserAgent("")
        assertTrue(fallback.contains("Android"))
        assertTrue(fallback.contains("Chrome/"))
    }

    @Test
    fun `resolveHttp400FallbackUrl redirects story and web login pages cleanly`() {
        assertEquals(
            "https://www.snapchat.com/@rahmariad",
            resolveHttp400FallbackUrl("https://story.snapchat.com/s/rahmariad", "rahmariad"),
        )
        assertEquals(
            "https://accounts.snapchat.com/accounts/v2/login",
            resolveHttp400FallbackUrl("https://web.snapchat.com", "rahmariad"),
        )
        assertNull(resolveHttp400FallbackUrl("https://www.snapchat.com/@rahmariad", "rahmariad"))
    }
}
