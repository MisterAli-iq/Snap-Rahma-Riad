package com.example.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SnapchatLinkParserTest {

    @Test
    fun parsesAddProfileUrlWithQueryParamsAndPreservesSourceUrl() {
        val url = "https://www.snapchat.com/add/rahmariad?share_id=wYQisVCM0c8&locale=ar-EG"
        val result = SnapchatLinkParser.parse(url)
        assertEquals(ParsedSnapchatInput.Profile("rahmariad", sourceUrl = url), result)
    }

    @Test
    fun parsesAtHandleProfileUrlAndArabicShareText() {
        val result = SnapchatLinkParser.parse(
            "شاهد هذا الحساب على سناب شات https://www.snapchat.com/@ali_creator123"
        )
        assertEquals(
            ParsedSnapchatInput.Profile(
                username = "ali_creator123",
                sourceUrl = "https://www.snapchat.com/@ali_creator123",
            ),
            result,
        )
    }

    @Test
    fun parsesPlainUsernameWithAndWithoutAtSymbol() {
        assertEquals(ParsedSnapchatInput.Profile("my.user_99"), SnapchatLinkParser.parse("@My.User_99"))
        assertEquals(ParsedSnapchatInput.Profile("testuser"), SnapchatLinkParser.parse("testuser"))
    }

    @Test
    fun parsesSpotlightAndHighlightAndStoryUrls() {
        val spotlight = SnapchatLinkParser.parse("https://www.snapchat.com/spotlight/W7_EDlXWTBiXAEEniNoMPwAAY")
        assertTrue(spotlight is ParsedSnapchatInput.PostUrl)

        val highlight = SnapchatLinkParser.parse("https://www.snapchat.com/@someuser/highlight/abc123")
        assertEquals(
            ParsedSnapchatInput.PostUrl(
                url = "https://www.snapchat.com/@someuser/highlight/abc123",
                hintUsername = "someuser",
                isStoryLink = true,
            ),
            highlight,
        )

        val storyShare = SnapchatLinkParser.parse("https://www.snapchat.com/p/abc123/xyz789")
        assertEquals(
            ParsedSnapchatInput.PostUrl(
                url = "https://www.snapchat.com/p/abc123/xyz789",
                hintUsername = null,
                isStoryLink = true,
            ),
            storyShare,
        )
    }

    @Test
    fun parsesShortShareLinksWithAndWithoutScheme() {
        val short1 = SnapchatLinkParser.parse("https://t.snapchat.com/AbCdEf12")
        assertTrue(short1 is ParsedSnapchatInput.ShortShareLink)

        val short2 = SnapchatLinkParser.parse("https://snapchat.com/t/Wq5Zpt8A")
        assertEquals(ParsedSnapchatInput.ShortShareLink("https://snapchat.com/t/Wq5Zpt8A"), short2)

        val short3 = SnapchatLinkParser.parse("snapchat.com/t/Wq5Zpt8A")
        assertEquals(ParsedSnapchatInput.ShortShareLink("https://snapchat.com/t/Wq5Zpt8A"), short3)

        assertTrue(SnapchatLinkParser.isStoryLikeUrl("https://snapchat.com/t/Wq5Zpt8A"))
    }

    @Test
    fun normalizesProfileUrlPastedInUsernameInput() {
        assertEquals(
            "artist_snap",
            SnapchatLinkParser.normalizeUsername("https://story.snapchat.com/s/Artist_Snap?locale=ar"),
        )
    }
}
