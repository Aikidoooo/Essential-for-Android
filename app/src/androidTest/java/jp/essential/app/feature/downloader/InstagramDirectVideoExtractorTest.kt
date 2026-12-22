package jp.essential.app.feature.downloader

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class InstagramDirectVideoExtractorTest {
    private fun embedPage(post: String): String {
        val context = JSONObject("""{"context":{"shortcode":"reel1","type":"GraphVideo"},"gql_data":{"shortcode_media":$post}}""")
        val escaped = JSONObject.quote(context.toString())
        return """<script>requireLazy([],function(){s.handle({"contextJSON":$escaped});});</script>"""
    }

    @Test fun extractsReelVideoUrlAndCaptionTitle() {
        val post = """{
            "shortcode":"reel1",
            "id":"123456",
            "is_video":true,
            "video_url":"https://scontent.cdninstagram.com/o1/v/t2/sample.mp4?sig=1",
            "edge_media_to_caption":{"edges":[{"node":{"text":"ピアノ演奏\n2行目"}}]},
            "owner":{"username":"artist"}
        }"""
        val video = InstagramDirectVideoExtractor.parseVideo(embedPage(post), "reel1")
        assertNotNull(video)
        assertEquals("123456", video!!.id)
        assertEquals("ピアノ演奏", video.title)
        assertEquals(listOf("https://scontent.cdninstagram.com/o1/v/t2/sample.mp4?sig=1"), video.streamUrls)
    }

    @Test fun extractsVideoFromSidecarChildrenAndSortsVideoVersions() {
        val post = """{
            "shortcode":"reel1",
            "id":"777",
            "__typename":"GraphSidecar",
            "edge_sidecar_to_children":{"edges":[
                {"node":{"id":"img1","is_video":false,"display_url":"https://example.com/1.jpg"}},
                {"node":{"id":"vid1","is_video":true,"video_versions":[
                    {"width":720,"height":1280,"url":"https://cdn.example.com/720.mp4"},
                    {"width":1080,"height":1920,"url":"https://cdn.example.com/1080.mp4"}
                ]}}
            ]}
        }"""
        val video = InstagramDirectVideoExtractor.parseVideo(embedPage(post), "reel1")
        assertNotNull(video)
        assertEquals(
            listOf("https://cdn.example.com/1080.mp4", "https://cdn.example.com/720.mp4"),
            video!!.streamUrls,
        )
    }

    @Test fun rejectsInsecureOrMismatchedShortcode() {
        val post = """{
            "shortcode":"reel1",
            "is_video":true,
            "video_url":"http://insecure.example.com/video.mp4"
        }"""
        assertNull(InstagramDirectVideoExtractor.parseVideo(embedPage(post), "reel1"))
        assertNull(InstagramDirectVideoExtractor.parseVideo(embedPage(post), "other"))
        assertTrue(InstagramDirectVideoExtractor.extractShortcode("https://www.instagram.com/reels/DhHLu5jS99P/?foo=1") == "DhHLu5jS99P")
    }

    @Test fun extractsVideoFromCarouselMediaWithCodeField() {
        val post = """{
            "code":"reel2",
            "id":"888",
            "carousel_media":[
                {"id":"img1","media_type":1},
                {"id":"vid2","media_type":2,"video_versions":[
                    {"width":720,"height":1280,"url":"https://cdn.example.com/c720.mp4"},
                    {"width":1080,"height":1920,"url":"https://cdn.example.com/c1080.mp4"}
                ]}
            ]
        }"""
        val video = InstagramDirectVideoExtractor.parseVideo(embedPage(post), "reel2")
        assertNotNull(video)
        assertEquals(
            listOf("https://cdn.example.com/c1080.mp4", "https://cdn.example.com/c720.mp4"),
            video!!.streamUrls,
        )
    }
}
