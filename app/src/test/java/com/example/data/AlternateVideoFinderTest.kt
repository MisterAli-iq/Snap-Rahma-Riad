package com.example.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class AlternateVideoFinderTest {

    private val repo = SnapchatStoryRepository()

    @Test
    fun scoreCandidateMatchesByCanonicalThumbAndDuration() {
        val target = StoryItem(
            id = "post_abc123456",
            index = 0,
            mediaUrl = "https://cf-st.sc-cdn.net/d/watermarked_video.1034.mp4?uc=8",
            thumbnailUrl = "https://cf-st.sc-cdn.net/d/thumbXYZ99.410._RS0,640_FMjpeg?uc=8",
            mediaType = MediaType.VIDEO,
            timestampSec = 1_700_000_000L,
            durationSec = 15,
            title = "Rahma live clip",
        )
        val cleanSameVideo = AlternateVideoFinder.RawCandidate(
            url = "https://bolt-gcdn.sc-cdn.net/d/cleanXYZ99.1322.mp4?mo=1",
            thumbnailUrl = "https://cf-st.sc-cdn.net/d/thumbXYZ99.256.jpg?mo=1",
            sourceKind = AlternateSourceKind.CLEAN_SNAP_URLS,
            isLikelyWatermarkFree = true,
            durationSec = 15,
            title = "Rahma live clip",
            timestampSec = 1_700_000_020L,
            idHint = "snap_other999",
        )
        val unrelated = AlternateVideoFinder.RawCandidate(
            url = "https://bolt-gcdn.sc-cdn.net/d/otherClip.1034.mp4",
            thumbnailUrl = "https://cf-st.sc-cdn.net/d/differentThumb.410.jpg",
            sourceKind = AlternateSourceKind.DIRECT_STREAM,
            isLikelyWatermarkFree = true,
            durationSec = 40,
            title = "Completely different",
            timestampSec = 1_700_100_000L,
        )

        val strongScore = AlternateVideoFinder.scoreCandidate(target, cleanSameVideo, repo::canonicalThumbnailKey)
        val weakScore = AlternateVideoFinder.scoreCandidate(target, unrelated, repo::canonicalThumbnailKey)

        assertTrue("Expected strong match score >= 55, got $strongScore", strongScore >= 55)
        assertTrue("Expected unrelated score < 20, got $weakScore", weakScore < 20)
    }

    @Test
    fun sortCandidatesRespectsAllThreeSortModes() {
        val current = AlternateVideoCandidate(
            url = "https://cf-st.sc-cdn.net/d/curr.1034.mp4",
            thumbnailUrl = "",
            sourceKind = AlternateSourceKind.CURRENT_ITEM,
            isLikelyWatermarkFree = false,
            isCurrent = true,
            matchScore = 100,
            isStrongMatch = true,
            resolutionLabel = "720p",
            fileSizeBytes = 2_000_000L,
        )
        val cleanHd = AlternateVideoCandidate(
            url = "https://bolt-gcdn.sc-cdn.net/d/clean.1322.mp4",
            thumbnailUrl = "",
            sourceKind = AlternateSourceKind.CLEAN_SNAP_URLS,
            isLikelyWatermarkFree = true,
            isCurrent = false,
            matchScore = 88,
            isStrongMatch = true,
            resolutionLabel = "1080p",
            fileSizeBytes = 4_500_000L,
        )
        val hugeClose = AlternateVideoCandidate(
            url = "https://bolt-gcdn.sc-cdn.net/d/huge.1034.mp4",
            thumbnailUrl = "",
            sourceKind = AlternateSourceKind.DIRECT_STREAM,
            isLikelyWatermarkFree = true,
            isCurrent = false,
            matchScore = 30,
            isStrongMatch = false,
            resolutionLabel = "720p",
            fileSizeBytes = 9_000_000L,
        )

        val list = listOf(current, hugeClose, cleanHd)

        val best = AlternateVideoFinder.sortCandidates(list, AlternateSortMode.BEST_MATCH)
        assertEquals(cleanHd.url, best.first().url)

        val quality = AlternateVideoFinder.sortCandidates(list, AlternateSortMode.HIGHEST_QUALITY)
        assertEquals(cleanHd.url, quality.first().url)

        val size = AlternateVideoFinder.sortCandidates(list, AlternateSortMode.LARGEST_SIZE)
        assertEquals(hugeClose.url, size.first().url)
    }

    @Test
    fun extractRawVideoCandidatesDistinguishesCleanSnapUrlsFromVideoMetadataAndDeepMode() {
        val sampleHtml = """
            {"snapUrls":{"mediaUrl":"https:\/\/bolt-gcdn.sc-cdn.net\/d\/cleanOne.1322.mp4","mediaPreviewUrl":"https:\/\/cf-st.sc-cdn.net\/d\/thumbOne.410.jpg"},
             "videoMetadata":{"contentUrl":"https:\/\/cf-st.sc-cdn.net\/d\/wmOne.1034.mp4","thumbnailUrl":"https:\/\/cf-st.sc-cdn.net\/d\/thumbOne.410.jpg","name":"Clip"},
             "extra":"https:\/\/cf-st.sc-cdn.net\/d\/opaqueHash987654321?bo=1&uc=8"}
        """.trimIndent()

        val standard = AlternateVideoFinder.extractRawVideoCandidatesFromText(
            text = sampleHtml,
            normalizeUrl = repo::normalizeMediaUrl,
            readNestedString = repo::readNestedString,
            extractObjectsForKey = repo::extractJsonObjectsForKey,
            includeLooseCdnInDeepMode = false,
        )
        val deep = AlternateVideoFinder.extractRawVideoCandidatesFromText(
            text = sampleHtml,
            normalizeUrl = repo::normalizeMediaUrl,
            readNestedString = repo::readNestedString,
            extractObjectsForKey = repo::extractJsonObjectsForKey,
            includeLooseCdnInDeepMode = true,
        )

        val cleanEntry = standard.firstOrNull { it.url.contains("cleanOne") }
        val wmEntry = standard.firstOrNull { it.url.contains("wmOne") }
        assertTrue(cleanEntry?.isLikelyWatermarkFree == true)
        assertFalse(wmEntry?.isLikelyWatermarkFree == true)
        assertFalse(standard.any { it.url.contains("opaqueHash987654321") })
        assertTrue(deep.any { it.url.contains("opaqueHash987654321") })
    }

    @Test
    fun inferResolutionHintsWorkForUrlAndBitrate() {
        assertEquals("1080p", AlternateVideoFinder.inferResolutionHint("https://bolt-gcdn.sc-cdn.net/d/abc.1322.mp4"))
        assertEquals("720p", AlternateVideoFinder.inferResolutionHint("https://bolt-gcdn.sc-cdn.net/d/abc.1034.mp4"))
        assertEquals("1080p+", AlternateVideoFinder.inferResolutionFromSize(bytes = 5_000_000L, durationSec = 10))
        assertEquals("720p+", AlternateVideoFinder.inferResolutionFromSize(bytes = 2_000_000L, durationSec = 10))
    }
}
