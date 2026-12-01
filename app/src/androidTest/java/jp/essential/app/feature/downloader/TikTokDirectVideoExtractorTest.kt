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
}
