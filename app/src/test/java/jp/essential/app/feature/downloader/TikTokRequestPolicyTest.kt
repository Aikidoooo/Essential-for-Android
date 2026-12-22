package jp.essential.app.feature.downloader

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TikTokRequestPolicyTest {
    @Test fun 通常版とLite版の短縮URLを判定する() {
        assertTrue(TikTokRequestPolicy.isShortShareUrl("https://vt.tiktok.com/ZSqKX8ssW/"))
        assertTrue(TikTokRequestPolicy.isShortShareUrl("https://lite.tiktok.com/t/ZSqcAG2vG/"))
        assertFalse(TikTokRequestPolicy.isShortShareUrl("https://www.tiktok.com/@user/video/1234567890"))
    }

    @Test fun モバイルAPI用のextractorArgsを生成する() {
        assertEquals(
            "tiktok:app_info=1234567890123456789/musical_ly/35.1.3/2023501030/1233;api_hostname=api16-normal-c-useast1a.tiktokv.com",
            TikTokRequestPolicy.extractorArgsFor("1234567890123456789"),
        )
    }

    @Test fun 不正なインストールIDを拒否する() {
        assertTrue(runCatching { TikTokRequestPolicy.extractorArgsFor("123") }.isFailure)
        assertTrue(runCatching { TikTokRequestPolicy.extractorArgsFor("12345678901234567890") }.isFailure)
    }

    @Test fun 各種TikTokUrlから動画IDを抽出できる() {
        assertEquals("7721202241490750772", TikTokRequestPolicy.extractVideoId("https://www.tiktok.com/@sunagimosan27/video/7721202241490750772?_r=1"))
        assertEquals("7699090430746545428", TikTokRequestPolicy.extractVideoId("https://www.tiktok.com/@user/photo/7699090430746545428"))
        assertEquals("1234567890", TikTokRequestPolicy.extractVideoId("https://m.tiktok.com/v/1234567890.html"))
        assertEquals("7721202241490750772", TikTokRequestPolicy.extractVideoId("https://www.tiktok.com/player/v1/7721202241490750772"))
        assertEquals(null, TikTokRequestPolicy.extractVideoId("https://example.com/@user/video/123"))
    }

    @Test fun TikTok関連CDNホストを広く判定する() {
        assertTrue(TikTokRequestPolicy.isTikTokCdnHost("v16m.tiktokcdn-us.com"))
        assertTrue(TikTokRequestPolicy.isTikTokCdnHost("v16-webapp-prime.tiktokcdn.com"))
        assertTrue(TikTokRequestPolicy.isTikTokCdnHost("p16-sign-sg.tiktokcdn-eu.com"))
        assertTrue(TikTokRequestPolicy.isTikTokCdnHost("p16.ibyteimg.com"))
        assertFalse(TikTokRequestPolicy.isTikTokCdnHost("tiktokcdn.com.evil.example"))
    }

    @Test fun コンテンツ制限やJSON解析失敗を再試行対象として日本語化する() {
        val raw = "WARNING: [TikTok] 7721202241490750772: Failed to parse JSON (caused by JSONDecodeError(\"Expecting value\")); ERROR: This post may not be comfortable for some audiences. Log in for access."
        assertTrue(TikTokRequestPolicy.isRecoverableExtractorFailure(raw))
        val msg = TikTokRequestPolicy.userFacingFailure("https://lite.tiktok.com/t/ZSGnQwJWv/", raw)
        assertTrue(msg.orEmpty().contains("公開アクセスを制限"))
        assertFalse(TikTokRequestPolicy.isRecoverableExtractorFailure("ERROR: This account is private"))
        assertEquals(null, TikTokRequestPolicy.userFacingFailure("https://example.com/video", raw))
    }
}
