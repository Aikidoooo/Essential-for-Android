package jp.essential.app.feature.downloader

import java.net.URI

/**
 * YouTube の動画・音声ダウンロードに必要な URL 判定、復旧条件、ユーザー向けエラー分類をまとめる。
 */
internal object YouTubeRequestPolicy {
    private val recoveryMarkers = listOf(
        "http error 403",
        "unable to download video data",
        "sabr streaming",
        "requested format is not available",
        "no video formats found",
        "nsig extraction failed",
        "n challenge",
        "signature extraction failed",
        "unable to extract",
        "failed to parse json",
        "fragment",
        "did not get any data blocks",
    )

    private val botOrAuthMarkers = listOf(
        "sign in to confirm",
        "confirm you're not a bot",
        "confirm your age",
        "sign in to view",
        "members-only",
        "join this channel",
    )

    private val unavailableMarkers = listOf(
        "video unavailable",
        "private video",
        "this video has been removed",
        "account associated with this video has been terminated",
        "who has blocked it",
        "premieres in",
        "this live event will begin",
    )

    /** YouTube（youtu.be / youtube.com / youtube-nocookie.com）の公式ホストかどうかを判定する。 */
    fun isYouTubeUrl(rawUrl: String): Boolean {
        val host = runCatching { URI(rawUrl).host?.lowercase() }.getOrNull() ?: return false
        return host == "youtu.be" ||
            host.endsWith(".youtu.be") ||
            host == "youtube.com" ||
            host.endsWith(".youtube.com") ||
            host == "youtube-nocookie.com" ||
            host.endsWith(".youtube-nocookie.com")
    }

    /** 旧版や標準 Web クライアントが SABR / 403 で失敗した際に使うフォールバック引数。 */
    fun fallbackExtractorArgs(): String = "youtube:player_client=android"

    /** yt-dlp 更新や別 player_client での再試行によって回復が見込める失敗かを判定する。 */
    fun isRecoverableFailure(rawMessage: String): Boolean {
        val message = rawMessage.lowercase()
        if (botOrAuthMarkers.any(message::contains)) return false
        if (unavailableMarkers.any(message::contains)) return false
        return recoveryMarkers.any(message::contains)
    }

    /** YouTube URL の失敗時に、状況に応じた日本語エラーメッセージを返す。 */
    fun userFacingFailure(url: String, rawMessage: String): String? {
        if (!isYouTubeUrl(url)) return null
        val message = rawMessage.lowercase()
        return when {
            botOrAuthMarkers.any(message::contains) ->
                "YouTubeの年齢制限または確認画面により取得できませんでした。時間をおいて再度お試しください"
            unavailableMarkers.any(message::contains) ->
                "このYouTube動画は非公開・削除済み、または地域制限のため取得できませんでした"
            "http error 429" in message || "too many requests" in message ->
                "YouTubeへのアクセスが集中しています（HTTP 429）。少し時間を空けてから再度お試しください"
            isRecoverableFailure(rawMessage) ->
                "YouTubeの動画を取得できませんでした。設定からyt-dlpを更新するか、画質を変えて再度お試しください"
            else ->
                "YouTubeの動画を取得できませんでした。URLと通信状態を確認して再度お試しください"
        }
    }
}
