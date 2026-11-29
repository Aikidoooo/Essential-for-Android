package jp.essential.app.feature.downloader

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class InstagramRequestPolicyTest {
    @Test fun stripsShareParametersWithoutChangingPostId() {
        assertEquals("https://www.instagram.com/reel/DeDnoKlhZ8u/",
            InstagramRequestPolicy.canonicalUrl("https://www.instagram.com/reel/DeDnoKlhZ8u/?stkn=MWtoZmJpYmE5MHdy"))
        assertEquals("https://example.com/?stkn=a", InstagramRequestPolicy.canonicalUrl("https://example.com/?stkn=a"))
    }
    @Test fun Instagramの公式ホストだけを判定する() {
        assertTrue(InstagramRequestPolicy.isInstagramUrl("https://www.instagram.com/reel/ABC123/"))
        assertTrue(InstagramRequestPolicy.isInstagramUrl("https://instagram.com/p/ABC123/"))
        assertFalse(InstagramRequestPolicy.isInstagramUrl("https://instagram.com.example.org/reel/ABC123/"))
        assertFalse(InstagramRequestPolicy.isInstagramUrl("https://example.com/reel/ABC123/"))
    }

    @Test fun 旧版の汎用エラーは更新再試行する() {
        val message = "Requested content is not available, rate-limit reached or login required"
        assertTrue(InstagramRequestPolicy.isRecoverableExtractorFailure(message))
        assertEquals(
            "Instagramの動画を取得できませんでした。ブラウザーでログインせずに投稿が開けるか確認してください",
            InstagramRequestPolicy.userFacingFailure(message),
        )
    }

    @Test fun 明示的なアクセス制限は更新再試行しない() {
        for (message in listOf(
            "Login required",
            "The webpage request was redirected to the login page",
            "Unable to download webpage: HTTP Error 429",
            "Requested content is not available, rate-limit reached or login required\nHTTP Error 403",
        )) {
            assertFalse(message, InstagramRequestPolicy.isRecoverableExtractorFailure(message))
        }
    }

    @Test fun extractor仕様変更らしいエラーは更新再試行する() {
        assertTrue(InstagramRequestPolicy.isRecoverableExtractorFailure("Instagram sent an empty media response"))
        assertTrue(InstagramRequestPolicy.isRecoverableExtractorFailure("Unable to extract video data"))
        assertEquals(
            "Instagramの動画情報を取得できませんでした。yt-dlpを更新してから、もう一度試してください",
            InstagramRequestPolicy.userFacingFailure("Unable to extract video data"),
        )
    }

    @Test fun 動画情報が空の場合はInstagram公式の保存方法を案内する() {
        val message = InstagramRequestPolicy.userFacingFailure("Instagram sent an empty media response")
        assertTrue(message.orEmpty().contains("ブラウザーで再生できる投稿でも"))
        assertTrue(message.orEmpty().contains("共有メニューに「ダウンロード」があれば"))
    }

    @Test fun 非InstagramURLでは403エラーをInstagramメッセージへ変換しない() {
        val result = InstagramRequestPolicy.userFacingFailure(
            url = "https://youtu.be/dJIYm9ad49Q?si=vo9MGHrSIfyBTc5q",
            rawMessage = "ERROR: unable to download video data: HTTP Error 403: Forbidden",
        )
        org.junit.Assert.assertNull(result)
    }
}
