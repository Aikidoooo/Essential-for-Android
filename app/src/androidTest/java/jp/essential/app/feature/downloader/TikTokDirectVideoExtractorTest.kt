package jp.essential.app.feature.downloader

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TikTokDirectVideoExtractorTest {
    private fun reflowHtml(
        scopeKey: String = "webapp.reflow.video.detail",
        id: String = "7699090430746545428",
        includeImagePost: Boolean = false,
    ): String {
        val imagePart = if (includeImagePost) ""","imagePost":{"images":[{"imageURL":{"urlList":["https://cdn.example.com/1.jpg"]}}]}""" else ""
        return """
            <html><head></head><body>
            <script id="__UNIVERSAL_DATA_FOR_REHYDRATION__" type="application/json">
            {"__DEFAULT_SCOPE__":{"$scopeKey":{"statusCode":0,"itemInfo":{"itemStruct":{
              "id":"$id",
              "desc":"ピアノ演奏テスト #piano",
              "author":{"uniqueId":"do.piano0"},
              "video":{
                "width":1280,"height":720,
                "playAddr":"https://cdn.example.com/clean-default.mp4",
                "downloadAddr":"https://cdn.example.com/watermarked-download.mp4",
                "bitrateInfo":[
                  {"GearName":"normal_720_0","Bitrate":900000,"CodecType":"h264","PlayAddr":{"Width":1280,"Height":720,"UrlList":["https://cdn.example.com/clean-720-h264.mp4"]}},
                  {"GearName":"lower_480_0","Bitrate":450000,"CodecType":"h264","PlayAddr":{"Width":854,"Height":480,"UrlList":["https://cdn.example.com/clean-480-h264.mp4"]}},
                  {"GearName":"hevc_1080_0","Bitrate":1200000,"CodecType":"bytevc1","PlayAddr":{"Width":1920,"Height":1080,"UrlList":["https://cdn.example.com/clean-1080-hevc.mp4"]}}
                ]
              }
              $imagePart
            }}}}}
            </script>
            </body></html>
        """.trimIndent()
    }

    @Test
    fun extractsOnlyWatermarkFreePlayUrlsAndNeverSelectsDownloadAddr() {
        val parsed720 = TikTokDirectVideoExtractor.parseCleanVideo(
            html = reflowHtml(),
            pageUrl = "https://www.tiktok.com/@do.piano0/video/7699090430746545428",
            maxHeight = 720,
            cookieHeader = "tt_chain_token=abc",
        )
        assertNotNull(parsed720)
        assertEquals("7699090430746545428", parsed720!!.id)
        assertEquals("ピアノ演奏テスト #piano", parsed720.title)
        assertEquals("https://cdn.example.com/clean-720-h264.mp4", parsed720.streamUrls.first())
        assertTrue(parsed720.streamUrls.contains("https://cdn.example.com/clean-default.mp4"))
        assertFalse(parsed720.streamUrls.any { it.contains("watermarked-download") })

        val parsed1080 = TikTokDirectVideoExtractor.parseCleanVideo(
            html = reflowHtml("webapp.video-detail"),
            pageUrl = "https://www.tiktok.com/@do.piano0/video/7699090430746545428",
            maxHeight = 1080,
        )
        assertEquals("https://cdn.example.com/clean-1080-hevc.mp4", parsed1080!!.streamUrls.first())
        assertFalse(parsed1080.streamUrls.any { it.contains("watermarked-download") })
    }

    @Test
    fun returnsNullForImageSlideshowOrMismatchedVideoId() {
        assertNull(
            TikTokDirectVideoExtractor.parseCleanVideo(
                html = reflowHtml(includeImagePost = true),
                pageUrl = "https://www.tiktok.com/@do.piano0/photo/7699090430746545428",
                maxHeight = 1080,
            ),
        )
        assertNull(
            TikTokDirectVideoExtractor.parseCleanVideo(
                html = reflowHtml(id = "111"),
                pageUrl = "https://www.tiktok.com/@do.piano0/video/999",
                maxHeight = 1080,
            ),
        )
    }

    @Test
    fun addsReflowQueryOnlyToStandardTikTokUrlsWithoutFlag() {
        assertEquals(
            "https://www.tiktok.com/@user/video/123?_r=1",
            TikTokDirectVideoExtractor.withReflowQuery("https://www.tiktok.com/@user/video/123"),
        )
        assertEquals(
            "https://www.tiktok.com/@user/video/123?lang=ja&_r=1",
            TikTokDirectVideoExtractor.withReflowQuery("https://www.tiktok.com/@user/video/123?lang=ja"),
        )
        assertEquals(
            "https://www.tiktok.com/@user/video/123?_r=1&_t=abc",
            TikTokDirectVideoExtractor.withReflowQuery("https://www.tiktok.com/@user/video/123?_r=1&_t=abc"),
        )
        assertEquals(
            "https://lite.tiktok.com/t/ZSguu7ptE/",
            TikTokDirectVideoExtractor.withReflowQuery("https://lite.tiktok.com/t/ZSguu7ptE/"),
        )
    }

    @Test
    fun parsesSigiStateFallbackWithoutWatermark() {
        val html = """
            <html><body>
            <script id="SIGI_STATE" type="application/json">
            {"ItemModule":{"7721202241490750772":{
              "id":"7721202241490750772",
              "desc":"SIGI fallback test",
              "video":{
                "playAddr":"https://cdn.example.com/sigi-clean.mp4",
                "downloadAddr":"https://cdn.example.com/sigi-watermarked.mp4"
              }
            }}}
            </script>
            </body></html>
        """.trimIndent()
        val parsed = TikTokDirectVideoExtractor.parseCleanVideo(
            html = html,
            pageUrl = "https://www.tiktok.com/@user/video/7721202241490750772",
            maxHeight = 1080,
        )
        assertNotNull(parsed)
        assertEquals(listOf("https://cdn.example.com/sigi-clean.mp4"), parsed!!.streamUrls)
    }

    @Test
    fun parsesTikWmVideoWithoutWatermarkAndRespectsResolution() {
        val json = """
            {"code":0,"msg":"success","data":{
              "id":"7721202241490750772",
              "title":"テスト動画",
              "author":{"unique_id":"sunagimosan27"},
              "hdplay":"https://v16-notes.tiktokcdn-us.com/hd.mp4",
              "play":"https://v16m.tiktokcdn-us.com/sd.mp4",
              "wmplay":"https://v16m.tiktokcdn-us.com/watermarked.mp4"
            }}
        """.trimIndent()
        val hd = TikTokDirectVideoExtractor.parseTikWmVideoJson(json, "7721202241490750772", maxHeight = 1080)
        assertNotNull(hd)
        assertEquals(
            listOf("https://v16-notes.tiktokcdn-us.com/hd.mp4", "https://v16m.tiktokcdn-us.com/sd.mp4"),
            hd!!.streamUrls,
        )
        assertFalse(hd.streamUrls.any { it.contains("watermarked") })

        val sd = TikTokDirectVideoExtractor.parseTikWmVideoJson(json, "7721202241490750772", maxHeight = 720)
        assertEquals("https://v16m.tiktokcdn-us.com/sd.mp4", sd!!.streamUrls.first())

        assertNull(TikTokDirectVideoExtractor.parseTikWmVideoJson(json, "999", maxHeight = 1080))
    }

    @Test
    fun parsesTikWmImagesForSlideshowAndRejectsVideoSlideshowMixup() {
        val json = """
            {"code":0,"msg":"success","data":{
              "id":"555",
              "images":[
                "https://p16.tiktokcdn-us.com/1.jpg",
                "https://p16.tiktokcdn-us.com/2.jpg"
              ],
              "play":"https://v16m.tiktokcdn-us.com/audio-only.mp4"
            }}
        """.trimIndent()
        assertNull(TikTokDirectVideoExtractor.parseTikWmVideoJson(json, "555", maxHeight = 1080))
        val images = TikTokDirectVideoExtractor.parseTikWmImagesJson(json, "555")
        assertEquals(2, images.size)
        assertEquals("https://p16.tiktokcdn-us.com/1.jpg", images[0].url)
        assertEquals("画像 2", images[1].label)
    }
}
