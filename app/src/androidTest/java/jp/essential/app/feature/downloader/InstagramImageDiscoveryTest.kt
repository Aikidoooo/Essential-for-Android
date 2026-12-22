package jp.essential.app.feature.downloader

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test

class InstagramImageDiscoveryTest {
    private fun photo(index: Int) = """{"id":"$index","is_video":false,"display_url":"https://example.com/$index.jpg?sig=a%2Fb","dimensions":{"width":1080,"height":1350}}"""
    private fun page(post: String): String {
        val context = JSONObject("""{"context":{"shortcode":"abc","type":"GraphSidecar"},"gql_data":{"shortcode_media":$post}}""")
        val wrapper = JSONObject().put("contextJSON", context.toString())
        return "<img src='https://example.com/avatar.jpg'><script type='application/json'>$wrapper</script>"
    }

    @Test fun extractsEveryPhotoAndVideoThumbnailWithoutUnrelatedCover() {
        val edges = (1..20).joinToString(",") { """{"node":${photo(it)}}""" }
        val post = """{"shortcode":"abc","__typename":"GraphSidecar","display_url":"https://example.com/cover.jpg","edge_sidecar_to_children":{"edges":[$edges,{"node":{"id":"video","is_video":true,"display_url":"https://example.com/video.jpg"}}]}}"""
        val images = InstagramImageParser.parse(page(post), "abc")
        assertEquals(21, images.size)
        assertEquals("画像 20", images[19].label)
        assertEquals("動画のサムネイル 21", images.last().label)
        assertEquals("https://example.com/1.jpg?sig=a%2Fb", images.first().url)
        assertEquals(1350, images.first().height)
        assertTrue(InstagramImageParser.parse(page(post), "different").isEmpty())
    }

    @Test fun supportsSinglePhotoAndRejectsMissingCarouselData() {
        assertEquals(1, InstagramImageParser.parse(page("""{"shortcode":"abc","display_url":"https://example.com/photo.jpg"}"""), "abc").size)
        assertTrue(InstagramImageParser.parse(page("""{"shortcode":"abc","__typename":"GraphSidecar","display_url":"https://example.com/cover.jpg"}"""), "abc").isEmpty())
        assertTrue(InstagramImageParser.parse("<meta property='og:image' content='https://example.com/cover.jpg'>", "abc").isEmpty())
    }

    @Test fun readsServerJsContextWithoutExecutingJavaScript() {
        val html = page("""{"shortcode":"abc","display_url":"https://example.com/photo.jpg?sig=x%2Fy&next=1"}""")
            .replace("<script type='application/json'>", "<script>requireLazy([],function(){s.handle(")
            .replace("</script>", ");});</script>")
        val images = InstagramImageParser.parse(html, "abc")
        assertEquals(1, images.size)
        assertEquals("https://example.com/photo.jpg?sig=x%2Fy&next=1", images.single().url)
    }

    @Test fun fallsBackToEmbeddedSingleMediaWhenContextJsonIsNull() {
        val html = """
            <script>["PolarisEmbedSimple","init",[],[{"isSidecar":false,"contextJSON":null}]]</script>
            <div class="Embed" data-media-type="GraphImage" data-media-id="40548" data-permalink="https://www.instagram.com/p/DhFluO6x6Kx/?utm_source=ig_embed">
              <a class="EmbeddedMedia" href="https://www.instagram.com/p/DhFluO6x6Kx/?utm_source=ig_embed">
                <img class="EmbeddedMediaImage"
                     src="https://scontent.cdninstagram.com/full.jpg?stp=dst-jpg_e35_tt6"
                     srcset="https://scontent.cdninstagram.com/crop.jpg?stp=c0.504.3088.3088a_dst-jpg_s1080x1080 1080w,https://scontent.cdninstagram.com/full.jpg?stp=dst-jpg_e35_tt6 3088w,https://scontent.cdninstagram.com/small.jpg?stp=dst-jpg_p720x720 720w" />
              </a>
            </div>
        """.trimIndent()
        val images = InstagramImageParser.parse(html, "DhFluO6x6Kx")
        assertEquals(1, images.size)
        assertEquals("instagram-40548", images.single().id)
        assertEquals("https://scontent.cdninstagram.com/full.jpg?stp=dst-jpg_e35_tt6", images.single().url)
        assertEquals(3088, images.single().width)
        assertEquals("画像 1", images.single().label)
        assertTrue(InstagramImageParser.parse(html, "different").isEmpty())
    }

    @Test fun rejectsEmbeddedFallbackWhenSidecarIsDeclared() {
        val sidecarFlagHtml = """
            <script>["PolarisEmbedSimple","init",[],[{"isSidecar":true,"contextJSON":null}]]</script>
            <div class="Embed" data-media-type="GraphImage" data-permalink="https://www.instagram.com/p/abc/">
              <img class="EmbeddedMediaImage" src="https://scontent.cdninstagram.com/cover.jpg" />
            </div>
        """.trimIndent()
        assertTrue(InstagramImageParser.parse(sidecarFlagHtml, "abc").isEmpty())

        val sidecarTypeHtml = """
            <div class="Embed" data-media-type="GraphSidecar" data-permalink="https://www.instagram.com/p/abc/">
              <img class="EmbeddedMediaImage" src="https://scontent.cdninstagram.com/cover.jpg" />
            </div>
        """.trimIndent()
        assertTrue(InstagramImageParser.parse(sidecarTypeHtml, "abc").isEmpty())
    }

    @Test fun labelsEmbeddedVideoThumbnailCorrectly() {
        val html = """
            <div class="Embed" data-media-type="GraphVideo" data-media-id="vid99" data-permalink="https://www.instagram.com/reel/xyz/">
              <img class="EmbeddedMediaImage" src="https://scontent.cdninstagram.com/thumb.jpg" />
            </div>
        """.trimIndent()
        val images = InstagramImageParser.parse(html, "xyz")
        assertEquals(1, images.size)
        assertEquals("動画のサムネイル 1", images.single().label)
    }

    @Test fun supportsPolarisCodeAndCarouselMediaImageVersions2() {
        val post = """{
            "code":"pol1",
            "carousel_media":[
                {"id":"p1","media_type":1,"image_versions2":{"candidates":[
                    {"width":640,"height":800,"url":"https://scontent.cdninstagram.com/p1-640.jpg"},
                    {"width":1080,"height":1350,"url":"https://scontent.cdninstagram.com/p1-1080.jpg"}
                ]}},
                {"id":"v2","media_type":2,"image_versions2":{"candidates":[
                    {"width":720,"height":1280,"url":"https://scontent.cdninstagram.com/v2-720.jpg"}
                ]}}
            ]
        }"""
        val images = InstagramImageParser.parse(page(post), "pol1")
        assertEquals(2, images.size)
        assertEquals("https://scontent.cdninstagram.com/p1-1080.jpg", images[0].url)
        assertEquals(1080, images[0].width)
        assertEquals("動画のサムネイル 2", images[1].label)
    }

    @Test fun providedPublicPostLoadsAllTenPreviews() = runBlocking {
        // 実通信は明示指定時だけ実行し、ログイン情報は使用しない。
        assumeTrue(InstrumentationRegistry.getArguments().getString("instagramLive") == "true")
        val engine = YtDlpDownloadEngine(ApplicationProvider.getApplicationContext<Context>())
        val images = engine.analyzeImages("https://www.instagram.com/p/DcqT5raE6-9/?igsi=azRmOTZjdWtxeG9n").getOrThrow()
        assertEquals(10, images.size)
        for (image in images) {
            val bitmap = engine.preview(image)
            assertNotNull(image.label, bitmap)
            assertTrue(bitmap!!.width > 100 && bitmap.height > 100)
        }
    }
}
