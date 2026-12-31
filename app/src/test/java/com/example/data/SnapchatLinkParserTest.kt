package com.example.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SnapchatLinkParserTest {

    @Test
    fun parsesAddProfileUrlWithQueryParams() {
        val result = SnapchatLinkParser.parse(
            "https://www.snapchat.com/add/rahmariad?share_id=wYQisVCM0c8&locale=ar-EG"
        )
        assertEquals(ParsedSnapchatInput.Profile("rahmariad"), result)
    }

    @Test
    fun parsesAtHandleProfileUrlAndArabicShareText() {
        val result = SnapchatLinkParser.parse(
            "شاهد هذا الحساب على سناب شات https://www.snapchat.com/@ali_creator123"
        )
        assertEquals(ParsedSnapchatInput.Profile("ali_creator123"), result)
    }

    @Test
    fun parsesPlainUsernameWithAndWithoutAtSymbol() {
        assertEquals(ParsedSnapchatInput.Profile("my.user_99"), SnapchatLinkParser.parse("@My.User_99"))
        assertEquals(ParsedSnapchatInput.Profile("testuser"), SnapchatLinkParser.parse("testuser"))
    }

    @Test
    fun parsesSpotlightAndHighlightPostUrls() {
        val spotlight = SnapchatLinkParser.parse("https://www.snapchat.com/spotlight/W7_EDlXWTBiXAEEniNoMPwAAY")
        assertTrue(spotlight is ParsedSnapchatInput.PostUrl)

        val highlight = SnapchatLinkParser.parse("https://www.snapchat.com/@someuser/highlight/abc123")
        assertEquals(
            ParsedSnapchatInput.PostUrl(
                url = "https://www.snapchat.com/@someuser/highlight/abc123",
                hintUsername = "someuser",
            ),
            highlight,
        )
    }

    @Test
    fun parsesShortShareLinksForRedirectResolution() {
        val short1 = SnapchatLinkParser.parse("https://t.snapchat.com/AbCdEf12")
        assertTrue(short1 is ParsedSnapchatInput.ShortShareLink)

        val short2 = SnapchatLinkParser.parse("https://www.snapchat.com/t/XyZ98765")
        assertTrue(short2 is ParsedSnapchatInput.ShortShareLink)
    }

    @Test
    fun normalizesProfileUrlPastedInUsernameInput() {
        assertEquals(
            "artist_snap",
            SnapchatLinkParser.normalizeUsername("https://story.snapchat.com/s/Artist_Snap?locale=ar"),
        )
    }
}
