package jp.essential.app.feature.downloader

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class YouTubeRequestPolicyTest {
    @Test fun identifiesOnlyOfficialYouTubeHosts() {
        assertTrue(YouTubeRequestPolicy.isYouTubeUrl("https://youtu.be/dJIYm9ad49Q?si=vo9MGHrSIfyBTc5q"))
        assertTrue(YouTubeRequestPolicy.isYouTubeUrl("https://www.youtube.com/watch?v=dJIYm9ad49Q"))
        assertTrue(YouTubeRequestPolicy.isYouTubeUrl("https://m.youtube.com/shorts/dJIYm9ad49Q"))
        assertTrue(YouTubeRequestPolicy.isYouTubeUrl("https://www.youtube-nocookie.com/embed/dJIYm9ad49Q"))
        assertFalse(YouTubeRequestPolicy.isYouTubeUrl("https://youtu.be.example.org/dJIYm9ad49Q"))
        assertFalse(YouTubeRequestPolicy.isYouTubeUrl("https://www.instagram.com/reel/ABC123/"))
    }

    @Test fun recoverableHttp403AndSabrNeverShowInstagram() {
        val youtubeUrl = "https://youtu.be/dJIYm9ad49Q?si=vo9MGHrSIfyBTc5q"
        val rawError = "WARNING: YouTube is forcing SABR streaming for this client.\nERROR: unable to download video data: HTTP Error 403: Forbidden"

        assertTrue(YouTubeRequestPolicy.isRecoverableFailure(rawError))
        assertNull(InstagramRequestPolicy.userFacingFailure(youtubeUrl, rawError))

        val mapped = YouTubeRequestPolicy.userFacingFailure(youtubeUrl, rawError).orEmpty()
        assertTrue(mapped.contains("YouTube"))
        assertFalse(mapped.contains("Instagram"))
    }

    @Test fun restrictedOrPrivateVideosReturnClearYouTubeGuidance() {
        val youtubeUrl = "https://www.youtube.com/watch?v=dJIYm9ad49Q"
        val botError = "ERROR: [youtube] dJIYm9ad49Q: Sign in to confirm you're not a bot."
        assertFalse(YouTubeRequestPolicy.isRecoverableFailure(botError))
        assertEquals(
            "YouTubeの年齢制限または確認画面により取得できませんでした。時間をおいて再度お試しください",
            YouTubeRequestPolicy.userFacingFailure(youtubeUrl, botError),
        )

        val privateError = "ERROR: [youtube] dJIYm9ad49Q: Private video"
        assertFalse(YouTubeRequestPolicy.isRecoverableFailure(privateError))
        assertEquals(
            "このYouTube動画は非公開・削除済み、または地域制限のため取得できませんでした",
            YouTubeRequestPolicy.userFacingFailure(youtubeUrl, privateError),
        )
    }
}
