package com.example.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class SnapchatStoryRepositoryTest {

    private val repo = SnapchatStoryRepository()

    @Test
    fun `separates active stories, pinned stories (highlights), and spotlight posts from NEXT_DATA`() {
        val sampleHtml = """
            <html><head></head><body>
            <script id="__NEXT_DATA__" type="application/json">
            {
              "props": {
                "pageProps": {
                  "userProfile": {
                    "publicProfileInfo": {
                      "title": "رحمة رياض",
                      "profilePictureUrl": "https://cf-st.sc-cdn.net/d/avatar.jpg"
                    }
                  },
                  "story": {
                    "snapList": [
                      {
                        "snapId": {"value": "s2"},
                        "snapMediaType": 1,
                        "timestampInSec": {"value": "1735500200"},
                        "snapUrls": {
                          "mediaUrl": "https://bolt-gcdn.sc-cdn.net/3/AbCdEf.1034.IRZXSOY?mo=Gl123&uc=8",
                          "mediaPreviewUrl": {"value": "https://cf-st.sc-cdn.net/aps/bolt/thumb._RS0,640_FMjpeg"}
                        }
                      },
                      {
                        "snapId": {"value": "s1"},
                        "snapMediaType": 0,
                        "timestampInSec": {"value": "1735500100"},
                        "snapUrls": {
                          "mediaUrl": "https://cf-st.sc-cdn.net/d/story_photo_1.jpg"
                        }
                      }
                    ]
                  },
                  "curatedHighlights": [
                    {
                      "storyTitle": {"value": "حفلات 2026"},
                      "snapList": [
                        {
                          "snapId": {"value": "h1"},
                          "snapUrls": {
                            "mediaUrl": "https://bolt-gcdn.sc-cdn.net/3/HighlightVid.1034.IRZXSOY?mo=Gl999&uc=8",
                            "mediaPreviewUrl": {"value": "https://cf-st.sc-cdn.net/aps/bolt/h1._RS0,640_FMjpeg"}
                          }
                        }
                      ]
                    }
                  ],
                  "spotlightHighlights": [
                    {
                      "storyTitle": {"value": "كواليس"},
                      "snapList": [
                        {
                          "snapId": {"value": "sp1"},
                          "snapUrls": {
                            "mediaUrl": "https://cf-st.sc-cdn.net/d/spotlight_vid?bo=Eg0aABoA&uc=8"
                          }
                        }
                      ]
                    }
                  ]
                }
              }
            }
            </script>
            </body></html>
        """.trimIndent()

        val payload = repo.parseHtmlDocument(sampleHtml)
        assertNotNull(payload)
        payload!!

        assertEquals("رحمة رياض", payload.profile.displayName)
        // Active Stories (القصص النشطة)
        assertEquals(2, payload.stories.size)
        assertEquals(MediaType.PHOTO, payload.stories[0].mediaType)
        assertEquals(MediaType.VIDEO, payload.stories[1].mediaType)
        assertEquals(StorySubSection.ACTIVE, payload.stories[0].storySubSection)

        // Pinned Stories / Highlights (القصص المثبتة)
        assertEquals(1, payload.pinnedStories.size)
        assertEquals(MediaType.VIDEO, payload.pinnedStories[0].mediaType)
        assertEquals(StorySubSection.PINNED, payload.pinnedStories[0].storySubSection)

        // Spotlight Posts (المنشورات)
        assertEquals(1, payload.posts.size)
        assertEquals(MediaType.VIDEO, payload.posts[0].mediaType)
    }

    @Test
    fun `routes JSON-LD and OG media on dedicated story page into active stories`() {
        val dedicatedStoryHtml = """
            <html><head>
            <script type="application/ld+json">
            {
              "@type": "VideoObject",
              "name": "ستوري نشط",
              "contentUrl": "https://bolt-gcdn.sc-cdn.net/3/ActiveStoryLd.1034.IRZXSOY?mo=GlAAA&uc=8",
              "thumbnailUrl": "https://cf-st.sc-cdn.net/aps/bolt/thumb_active._RS0,640_FMjpeg",
              "uploadDate": "2026-12-30T10:00:00Z"
            }
            </script>
            </head><body></body></html>
        """.trimIndent()

        val payload = repo.parseHtmlDocument(
            html = dedicatedStoryHtml,
            targetUsername = "rahmariad",
            isDedicatedStoryPage = true,
        )
        assertNotNull(payload)
        payload!!

        assertEquals(1, payload.stories.size)
        assertEquals(StorySubSection.ACTIVE, payload.stories[0].storySubSection)
        assertEquals(MediaType.VIDEO, payload.stories[0].mediaType)
        assertEquals(0, payload.posts.size)
    }

    @Test
    fun `parses JSON-LD VideoObject posts and escaped RSC story chunks`() {
        val html = """
            <html><head>
            <script type="application/ld+json">
            {
              "@type": "VideoObject",
              "name": "أغنية رحمة رياض",
              "contentUrl": "https://bolt-gcdn.sc-cdn.net/3/Spot123.1034.IRZXSOY?mo=GlABC&uc=8",
              "thumbnailUrl": "https://cf-st.sc-cdn.net/aps/bolt/thumb1._RS0,640_FMjpeg",
              "uploadDate": "2026-12-28T10:00:00Z"
            }
            </script>
            </head><body>
            <script>self.__next_f.push([1,"{\"story\":{\"snapList\":[{\"snapId\":{\"value\":\"rsc1\"},\"snapMediaType\":1,\"snapUrls\":{\"mediaUrl\":\"https:\/\/bolt-gcdn.sc-cdn.net\/3\/StoryRsc.1034.IRZXSOY?mo=GlXYZ\u0026uc=8\"}}]}}"])</script>
            </body></html>
        """.trimIndent()

        val payload = repo.parseHtmlDocument(html)
        assertNotNull(payload)
        payload!!

        assertEquals(1, payload.stories.size)
        assertEquals(MediaType.VIDEO, payload.stories[0].mediaType)
        assertTrue(payload.stories[0].mediaUrl.contains("StoryRsc.1034.IRZXSOY"))

        assertEquals(1, payload.posts.size)
        assertEquals(MediaType.VIDEO, payload.posts[0].mediaType)
        assertEquals("أغنية رحمة رياض", payload.posts[0].title)
    }

    @Test
    fun `parses Next js _next data JSON payload without outer props wrapper`() {
        val nextDataApiJson = """
            {
              "pageProps": {
                "story": {
                  "snapList": [
                    {
                      "snapId": {"value": "api_s1"},
                      "snapMediaType": 1,
                      "snapUrls": {
                        "mediaUrl": "https://bolt-gcdn.sc-cdn.net/3/NextApiStory.1034.IRZXSOY?mo=Gl9&uc=8"
                      }
                    }
                  ]
                }
              }
            }
        """.trimIndent()

        val payload = repo.parseNextData(nextDataApiJson, "rahmariad")
        assertEquals(1, payload.stories.size)
        assertEquals(StorySubSection.ACTIVE, payload.stories[0].storySubSection)
        assertEquals(MediaType.VIDEO, payload.stories[0].mediaType)
    }

    @Test
    fun `does not accept empty query-only NEXT_DATA shell as valid hydrated profile`() {
        val emptyShellHtml = """
            <html><body>
            <script id="__NEXT_DATA__" type="application/json">
            {"props":{"pageProps":{}},"query":{"username":"rahmariad"}}
            </script>
            </body></html>
        """.trimIndent()

        val payload = repo.parseHtmlDocument(emptyShellHtml)
        assertNull(payload)
    }

    @Test
    fun `absorbs both photos and videos cleanly without misclassifying mo= photos as videos`() {
        val payload = repo.parseLiveBrowserCapture(
            nextDataJson = """
            {
              "props": {
                "pageProps": {
                  "publicStory": {
                    "snapList": [
                      {
                        "snapId": {"value": "st_photo_1"},
                        "snapUrls": {
                          "mediaUrl": "https://cf-st.sc-cdn.net/d/PhotoHash.400.IRZXSOY?mo=GlPhoto&uc=8"
                        }
                      },
                      {
                        "snapId": {"value": "st_vid_1"},
                        "snapMediaType": 1,
                        "snapUrls": {
                          "mediaUrl": "https://bolt-gcdn.sc-cdn.net/3/LiveStory1.1034.IRZXSOY?mo=Gl111&uc=8"
                        }
                      }
                    ]
                  }
                }
              }
            }
            """.trimIndent(),
            capturedChunks = emptyList(),
            domMedia = listOf(
                DomMediaEntry(
                    mediaUrl = "https://cf-st.sc-cdn.net/d/PostPhoto1.1023.ABC?mo=GlImg&uc=8",
                    thumbnailUrl = "https://cf-st.sc-cdn.net/d/PostPhoto1.1023.ABC?mo=GlImg&uc=8",
                    isVideo = false,
                    title = "صورة",
                    isStoryHint = false,
                )
            ),
            sniffedMediaUrls = listOf(
                SniffedCdnUrl(
                    url = "https://bolt-gcdn.sc-cdn.net/3/LivePost1.1034.IRZXSOY?mo=Gl222&uc=8",
                    isVideo = true,
                    isFromStoryContext = false,
                ),
            ),
            pageHtml = null,
        )

        assertEquals(2, payload.stories.size)
        assertEquals(MediaType.PHOTO, payload.stories[0].mediaType)
        assertEquals(MediaType.VIDEO, payload.stories[1].mediaType)
        assertEquals(2, payload.posts.size)
        assertEquals(MediaType.PHOTO, payload.posts[0].mediaType)
        assertEquals(MediaType.VIDEO, payload.posts[1].mediaType)
    }

    @Test
    fun `extracts ALL items across NEXT_DATA plus RSC chunks with unique IDs and discovers highlight IDs`() {
        val html = """
            <html><body>
            <script id="__NEXT_DATA__" type="application/json">
            {
              "props": {
                "pageProps": {
                  "story": {
                    "snapList": [
                      {
                        "snapId": {"value": "shared_0"},
                        "snapMediaType": 0,
                        "snapUrls": {"mediaUrl": "https://cf-st.sc-cdn.net/d/story_a.400.ABC?mo=1"}
                      }
                    ]
                  },
                  "curatedHighlights": [
                    {
                      "storyId": {"value": "W7_HighlightAlbum123"},
                      "snapList": [
                        {
                          "snapId": {"value": "shared_0"},
                          "snapMediaType": 0,
                          "snapUrls": {"mediaUrl": "https://cf-st.sc-cdn.net/d/post_a.400.ABC?mo=1"}
                        }
                      ]
                    },
                    {
                      "storyId": {"value": "W7_HighlightAlbum456"},
                      "snapList": [
                        {
                          "snapId": {"value": "shared_0"},
                          "snapMediaType": 1,
                          "snapUrls": {"mediaUrl": "https://bolt-gcdn.sc-cdn.net/3/post_b.1034.IRZXSOY?mo=2"}
                        }
                      ]
                    }
                  ]
                }
              }
            }
            </script>
            <script>self.__next_f.push([1,"{\"publicStory\":{\"snapList\":[{\"snapId\":{\"value\":\"s_rsc_2\"},\"snapMediaType\":1,\"snapUrls\":{\"mediaUrl\":\"https:\/\/bolt-gcdn.sc-cdn.net\/3\/story_b.1034.IRZXSOY?mo=3\"}}]}}"])</script>
            </body></html>
        """.trimIndent()

        val payload = repo.parseHtmlDocument(html)
        assertNotNull(payload)
        payload!!

        // Both story_a (NEXT_DATA) and story_b (RSC chunk) must be in Active Stories!
        assertEquals(2, payload.stories.size)
        // Both highlights must be in Pinned Stories with distinct Compose IDs despite sharing snapId "shared_0"!
        assertEquals(2, payload.pinnedStories.size)
        assertTrue(payload.pinnedStories[0].id != payload.pinnedStories[1].id)

        val highlightIds = repo.extractHighlightIds(html)
        assertEquals(listOf("W7_HighlightAlbum123", "W7_HighlightAlbum456"), highlightIds)
    }

    @Test
    fun `prefers clean unwatermarked spotlight snapUrls over watermarked spotlightStoryMetadata for same storyId while keeping extra videos`() {
        val html = """
            <html><head>
            <script type="application/ld+json">
            {
              "@type": "VideoObject",
              "name": "فيديو إضافي",
              "contentUrl": "https://bolt-gcdn.sc-cdn.net/3/ExtraLdVideo.1034.IRZXSOY?uc=8",
              "thumbnailUrl": "https://cf-st.sc-cdn.net/aps/bolt/thumb_extra.jpg"
            }
            </script>
            </head><body>
            <script id="__NEXT_DATA__" type="application/json">
            {
              "props": {
                "pageProps": {
                  "spotlightHighlights": [
                    {
                      "storyId": {"value": "W7_Spot1"},
                      "storyTitle": {"value": "أضواء نظيفة"},
                      "snapList": [
                        {
                          "snapId": {"value": "clean_sp1"},
                          "snapMediaType": 1,
                          "snapUrls": {
                            "mediaUrl": "https://bolt-gcdn.sc-cdn.net/3/CleanRawVideo.1034.IRZXSOY?uc=8"
                          }
                        }
                      ]
                    }
                  ],
                  "spotlightStoryMetadata": [
                    {
                      "storyId": "W7_Spot1",
                      "videoMetadata": {
                        "contentUrl": "https://bolt-gcdn.sc-cdn.net/3/WatermarkedMeta.1034.IRZXSOY?wm=1",
                        "thumbnailUrl": "https://cf-st.sc-cdn.net/aps/bolt/thumb.jpg"
                      }
                    },
                    {
                      "storyId": "W7_Spot2",
                      "videoMetadata": {
                        "contentUrl": "https://bolt-gcdn.sc-cdn.net/3/SecondSpotMeta.1034.IRZXSOY?uc=8",
                        "thumbnailUrl": "https://cf-st.sc-cdn.net/aps/bolt/thumb2.jpg"
                      }
                    }
                  ]
                }
              }
            }
            </script>
            </body></html>
        """.trimIndent()

        val payload = repo.parseHtmlDocument(html)
        assertNotNull(payload)
        payload!!

        // Must keep CleanRawVideo (not WatermarkedMeta for same W7_Spot1), PLUS SecondSpotMeta (W7_Spot2) and ExtraLdVideo!
        assertEquals(3, payload.posts.size)
        val urls = payload.posts.map { it.mediaUrl }
        assertTrue(urls.any { it.contains("CleanRawVideo") })
        assertTrue(urls.any { it.contains("SecondSpotMeta") })
        assertTrue(urls.any { it.contains("ExtraLdVideo") })
        assertTrue(urls.none { it.contains("WatermarkedMeta") })
    }

    @Test
    fun `harvests raw Snapchat CDN photos and videos plus highlight cover images with zero drops`() {
        val html = """
            <html><body>
            <script id="__NEXT_DATA__" type="application/json">
            {
              "props": {
                "pageProps": {
                  "curatedHighlights": [
                    {
                      "storyId": {"value": "W7_CoverOnlyAlbum"},
                      "storyTitle": {"value": "VOGUE Ball 2026"},
                      "thumbnailUrl": {"value": "https://cf-st.sc-cdn.net/d/vogue_cover_photo.jpg"}
                    }
                  ]
                }
              }
            }
            </script>
            <img src="https://cf-st.sc-cdn.net/d/extra_raw_photo_99.jpg" />
            <video src="https://bolt-gcdn.sc-cdn.net/3/ExtraRawClip.1034.IRZXSOY?uc=8"></video>
            </body></html>
        """.trimIndent()

        val payload = repo.parseHtmlDocument(html)
        assertNotNull(payload)
        payload!!

        assertEquals(1, payload.pinnedStories.size)
        assertTrue(payload.pinnedStories[0].mediaUrl.contains("vogue_cover_photo.jpg"))

        assertEquals(2, payload.posts.size)
        assertTrue(payload.posts.any { it.mediaType == MediaType.PHOTO && it.mediaUrl.contains("extra_raw_photo_99.jpg") })
        assertTrue(payload.posts.any { it.mediaType == MediaType.VIDEO && it.mediaUrl.contains("ExtraRawClip.1034.IRZXSOY") })
    }

    @Test
    fun `discovers pinned story highlight IDs across nested publicProfileInfo, RSC chunks, and links regardless of snap count`() {
        val html = """
            <html><body>
            <script id="__NEXT_DATA__" type="application/json">
            {
              "props": {
                "pageProps": {
                  "userProfile": {
                    "publicProfileInfo": {
                      "curatedHighlights": [
                        {
                          "storyId": {"value": "W7_VogueBall2026"},
                          "storyTitle": {"value": "VOGUE Ball 2026"},
                          "snapList": [
                            {"snapId": "1", "snapUrls": {"mediaUrl": "https://cf-st.sc-cdn.net/d/v1.jpg"}},
                            {"snapId": "2", "snapUrls": {"mediaUrl": "https://cf-st.sc-cdn.net/d/v2.jpg"}},
                            {"snapId": "3", "snapUrls": {"mediaUrl": "https://cf-st.sc-cdn.net/d/v3.jpg"}},
                            {"snapId": "4", "snapUrls": {"mediaUrl": "https://cf-st.sc-cdn.net/d/v4.jpg"}},
                            {"snapId": "5", "snapUrls": {"mediaUrl": "https://cf-st.sc-cdn.net/d/v5.jpg"}},
                            {"snapId": "6", "snapUrls": {"mediaUrl": "https://cf-st.sc-cdn.net/d/v6.jpg"}}
                          ]
                        }
                      ]
                    }
                  }
                }
              }
            }
            </script>
            <script>self.__next_f.push([1,"{\"savedStories\":[{\"highlightId\":\"W7_ElBentElAnida\"}]}"])</script>
            <a href="https://www.snapchat.com/@rahmariad/highlight/W7_LahaBlooms2026">LAHA</a>
            </body></html>
        """.trimIndent()

        val ids = repo.extractHighlightIds(html)
        assertTrue(ids.contains("W7_VogueBall2026"))
        assertTrue(ids.contains("W7_ElBentElAnida"))
        assertTrue(ids.contains("W7_LahaBlooms2026"))
    }

    @Test
    fun `extracts active stories from loose RSC snapList even when earlier snap is invalid or reordered`() {
        val html = """
            <html><body>
            <script>self.__next_f.push([1,"{\"snapList\":[{\"snapId\":\"bad\",\"snapUrls\":{\"mediaUrl\":\"https://static.snapchat.com/favicon.svg\"}},{\"snapId\":\"good_2\",\"snapMediaType\":\"VIDEO\",\"createTime\":\"2026-12-31T12:00:00Z\",\"snapUrls\":{\"mediaUrl\":\"https://bolt-gcdn.sc-cdn.net/3/SecondSnap.1034.IRZXSOY?uc=8\"}},{\"snapId\":\"good_1\",\"snapMediaType\":\"IMAGE\",\"createTime\":\"2026-12-31T10:00:00Z\",\"snapUrls\":{\"mediaUrl\":\"https://cf-st.sc-cdn.net/d/FirstSnap.400.ABC?uc=8\"}}]}"])</script>
            </body></html>
        """.trimIndent()

        val payload = repo.parseHtmlDocument(html, targetUsername = "rahmariad")
        assertNotNull(payload)
        payload!!

        assertEquals(2, payload.stories.size)
        assertTrue(payload.stories.any { it.mediaUrl.contains("FirstSnap.400.ABC") && it.mediaType == MediaType.PHOTO })
        assertTrue(payload.stories.any { it.mediaUrl.contains("SecondSnap.1034.IRZXSOY") && it.mediaType == MediaType.VIDEO })
        assertTrue(payload.stories.all { it.timestampSec > 0L })
    }

    @Test
    fun `parses active stories from live browser capture chunks for any target username`() {
        val payload = repo.parseLiveBrowserCapture(
            nextDataJson = """
            {
              "props": {
                "pageProps": {
                  "linkPreview": {
                    "story": {
                      "snapItems": [
                        {
                          "snapId": "lp_1",
                          "snapMediaType": "VIDEO",
                          "boltMedia": {
                            "mediaUrl": "https://bolt-gcdn.sc-cdn.net/3/LinkPreviewStory.1034.IRZXSOY?uc=8"
                          }
                        }
                      ]
                    }
                  }
                }
              }
            }
            """.trimIndent(),
            capturedChunks = listOf(
                """{"profileStory":{"snapList":[{"snapId":"xhr_1","snapMediaType":0,"snapUrls":{"url":"https://cf-st.sc-cdn.net/d/XhrStoryPhoto.400.XYZ?uc=8"}}]}}"""
            ),
            domMedia = emptyList(),
            sniffedMediaUrls = listOf(
                SniffedCdnUrl(
                    url = "https://bolt-gcdn.sc-cdn.net/3/SniffedStoryClip.1034.IRZXSOY?uc=8",
                    isVideo = true,
                    isFromStoryContext = true,
                )
            ),
            pageHtml = null,
            targetUsername = "testcreator",
            isDedicatedStoryPage = true,
        )

        assertEquals("testcreator", payload.profile.username)
        assertEquals(3, payload.stories.size)
        assertTrue(payload.stories.any { it.mediaUrl.contains("LinkPreviewStory") })
        assertTrue(payload.stories.any { it.mediaUrl.contains("XhrStoryPhoto") })
        assertTrue(payload.stories.any { it.mediaUrl.contains("SniffedStoryClip") })
    }

    @Test
    fun `extracts canonical, og url, and meta refresh redirect targets from short t share HTML`() {
        val canonicalHtml = """
            <html><head>
            <link rel="canonical" href="https://www.snapchat.com/add/rahmariad?share_id=Wq5Zpt8A&amp;locale=ar-EG" />
            </head><body></body></html>
        """.trimIndent()
        assertEquals(
            "https://www.snapchat.com/add/rahmariad?share_id=Wq5Zpt8A&locale=ar-EG",
            repo.extractRedirectOrCanonicalUrlFromHtml(canonicalHtml, "https://snapchat.com/t/Wq5Zpt8A"),
        )

        val metaRefreshHtml = """
            <html><head>
            <meta http-equiv="refresh" content="0;url=https://story.snapchat.com/s/rahmariad" />
            </head><body></body></html>
        """.trimIndent()
        assertEquals(
            "https://story.snapchat.com/s/rahmariad",
            repo.extractRedirectOrCanonicalUrlFromHtml(metaRefreshHtml, "https://snapchat.com/t/Wq5Zpt8A"),
        )

        val jsRedirectHtml = """
            <html><body><script>window.location.replace("https://www.snapchat.com/p/story123/snap456");</script></body></html>
        """.trimIndent()
        assertEquals(
            "https://www.snapchat.com/p/story123/snap456",
            repo.extractRedirectOrCanonicalUrlFromHtml(jsRedirectHtml, "https://snapchat.com/t/Wq5Zpt8A"),
        )
    }

    @Test
    fun `extracts publish timestamps for photos from parent highlight metadata, nearby JSON, and HTTP Last-Modified headers`() {
        val html = """
            <html><body>
            <script id="__NEXT_DATA__" type="application/json">
            {
              "props": {
                "pageProps": {
                  "curatedHighlights": [
                    {
                      "storyId": {"value": "W7_PhotoHighlight1"},
                      "storyTitle": {"value": "جلسة تصوير"},
                      "creationTimestampMs": 1766900000000,
                      "snapList": [
                        {
                          "snapId": {"value": "ph_1"},
                          "snapMediaType": 0,
                          "snapUrls": {"mediaUrl": "https://cf-st.sc-cdn.net/d/highlight_photo_1.jpg"}
                        }
                      ]
                    },
                    {
                      "storyId": {"value": "W7_CoverHighlight2"},
                      "storyTitle": {"value": "ألبوم صور"},
                      "uploadDate": "2026-12-29T12:00:00Z",
                      "thumbnailUrl": {"value": "https://cf-st.sc-cdn.net/d/cover_photo_2.jpg"}
                    }
                  ]
                }
              }
            }
            </script>
            <script>{"uploadDateMs":1767000000000,"url":"https://cf-st.sc-cdn.net/d/raw_photo_with_nearby_ts.jpg"}</script>
            </body></html>
        """.trimIndent()

        val payload = repo.parseHtmlDocument(html)
        assertNotNull(payload)
        payload!!

        assertEquals(2, payload.pinnedStories.size)
        assertEquals(1766900000L, payload.pinnedStories[0].timestampSec)
        assertTrue(payload.pinnedStories[1].timestampSec > 1_766_000_000L)

        val rawPhoto = payload.posts.firstOrNull { it.mediaUrl.contains("raw_photo_with_nearby_ts.jpg") }
        assertNotNull(rawPhoto)
        assertEquals(MediaType.PHOTO, rawPhoto!!.mediaType)
        assertEquals(1767000000L, rawPhoto.timestampSec)

        // Verify RFC-1123 Last-Modified CDN header date parsing
        val parsedHttpDate = repo.parseHttpDateSec("Wed, 30 Dec 2026 14:30:00 GMT")
        assertTrue(parsedHttpDate > 1_798_000_000L)
    }

    @Test
    fun `preserves capture timestamps on live browser videos and photos so newest items sort first`() {
        val payload = repo.parseLiveBrowserCapture(
            nextDataJson = null,
            capturedChunks = emptyList(),
            domMedia = listOf(
                DomMediaEntry(
                    mediaUrl = "https://cf-st.sc-cdn.net/d/captured_photo_new?bo=Eg0aABoA&uc=8",
                    thumbnailUrl = "https://cf-st.sc-cdn.net/d/captured_photo_new?bo=Eg0aABoA&uc=8",
                    isVideo = false,
                    title = null,
                    isStoryHint = true,
                    capturedAtSec = 1798800500L,
                )
            ),
            sniffedMediaUrls = listOf(
                SniffedCdnUrl(
                    url = "https://cf-st.sc-cdn.net/d/captured_video_newest?bo=Eg0aABoA&uc=8",
                    isVideo = true,
                    isFromStoryContext = true,
                    capturedAtSec = 1798800900L,
                )
            ),
            pageHtml = null,
            targetUsername = "rahmariad",
            isDedicatedStoryPage = true,
        )

        assertEquals(2, payload.stories.size)
        assertTrue(payload.stories.all { it.timestampSec > 0L })
        assertTrue(payload.stories.any { it.mediaType == MediaType.PHOTO && it.timestampSec == 1798800500L })
        assertTrue(payload.stories.any { it.mediaType == MediaType.VIDEO && it.timestampSec == 1798800900L })
    }

    @Test
    fun `routes Active Stories tab browser captures to active stories instead of posts and sets 24h expiry`() {
        val nowSec = System.currentTimeMillis() / 1000L
        val payload = repo.parseLiveBrowserCapture(
            nextDataJson = null,
            capturedChunks = emptyList(),
            domMedia = listOf(
                DomMediaEntry(
                    mediaUrl = "https://cf-st.sc-cdn.net/d/story_tab_photo_1?bo=Eg0aABoA&uc=8",
                    thumbnailUrl = "https://cf-st.sc-cdn.net/d/story_tab_photo_1?bo=Eg0aABoA&uc=8",
                    isVideo = false,
                    title = null,
                    isStoryHint = false,
                    capturedAtSec = nowSec - 600L,
                )
            ),
            sniffedMediaUrls = listOf(
                SniffedCdnUrl(
                    url = "https://cf-st.sc-cdn.net/d/story_tab_video_1?bo=Eg0aABoA&uc=8",
                    isVideo = true,
                    isFromStoryContext = false,
                    capturedAtSec = nowSec - 300L,
                )
            ),
            pageHtml = null,
            targetUsername = "rahmariad",
            isDedicatedStoryPage = false,
            forceCapturedMediaAsActiveStories = true,
        )

        assertEquals(2, payload.stories.size)
        assertTrue(payload.posts.isEmpty())
        assertTrue(payload.stories.all { it.section == ContentSection.STORIES && it.storySubSection == StorySubSection.ACTIVE })
        assertTrue(payload.stories.all { it.expiresAtSec > nowSec })
        assertTrue(payload.stories.none { it.isActiveStoryExpired(nowSec) })
        assertTrue(payload.stories.all { it.isActiveStoryExpired(nowSec + StoryItem.ACTIVE_STORY_LIFETIME_SEC + 10L) })
    }

    @Test
    fun `canonicalThumbnailKey matches resize and query variants and prefers clean snapUrls over watermarked contentUrl`() {
        val k1 = repo.canonicalThumbnailKey("https://cf-st.sc-cdn.net/d/AbCdEf123.256.jpg?bo=aaa&uc=8")
        val k2 = repo.canonicalThumbnailKey("https://cf-st.sc-cdn.net/d/AbCdEf123.410.webp?bo=bbb&uc=16")
        assertNotNull(k1)
        assertEquals(k1, k2)

        val html = """
            <html><head>
            <script type="application/ld+json">
            {
              "@type": "VideoObject",
              "name": "فيديو سبوتلايت",
              "contentUrl": "https://cf-st.sc-cdn.net/d/WATERMARKED_LD_VIDEO.mp4",
              "thumbnailUrl": "https://cf-st.sc-cdn.net/d/SharedThumb999.410.jpg?bo=ld"
            }
            </script>
            </head><body>
            <script id="__NEXT_DATA__" type="application/json">
            {
              "props": {
                "pageProps": {
                  "spotlightHighlights": [
                    {
                      "storyId": {"value": "sp_clean_1"},
                      "snapList": [
                        {
                          "snapId": {"value": "sp_snap_1"},
                          "snapMediaType": 1,
                          "snapUrls": {
                            "mediaUrl": "https://bolt-gcdn.sc-cdn.net/3/CLEAN_ORIGINAL.1034.IRZXSOY?mo=GlClean&uc=8",
                            "mediaPreviewUrl": {"value": "https://cf-st.sc-cdn.net/d/SharedThumb999.256.jpg?bo=clean"}
                          }
                        }
                      ]
                    }
                  ],
                  "spotlightStoryMetadata": [
                    {
                      "storyId": {"value": "sp_meta_same_thumb"},
                      "snapUrls": {
                        "mediaUrl": "https://bolt-gcdn.sc-cdn.net/3/CLEAN_SIBLING.1034.IRZXSOY?mo=GlSib&uc=8"
                      },
                      "videoMetadata": {
                        "contentUrl": "https://cf-st.sc-cdn.net/d/WATERMARKED_META.mp4",
                        "thumbnailUrl": "https://cf-st.sc-cdn.net/d/UniqueSiblingThumb777.410.jpg"
                      }
                    }
                  ]
                }
              }
            }
            </script>
            </body></html>
        """.trimIndent()

        val payload = repo.parseHtmlDocument(html)
        assertNotNull(payload)
        payload!!
        val urls = payload.posts.map { it.mediaUrl }
        assertTrue(urls.any { it.contains("CLEAN_ORIGINAL") })
        assertTrue(urls.any { it.contains("CLEAN_SIBLING") })
        assertTrue(urls.none { it.contains("WATERMARKED_LD_VIDEO") })
        assertTrue(urls.none { it.contains("WATERMARKED_META") })
    }
}
