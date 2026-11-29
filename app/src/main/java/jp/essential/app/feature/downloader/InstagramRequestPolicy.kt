package jp.essential.app.feature.downloader

import java.net.URI

/** Instagramの公開動画取得に必要な通信条件と失敗判定をまとめる。 */
internal object InstagramRequestPolicy {
    private const val LEGACY_AMBIGUOUS_FAILURE =
        "requested content is not available, rate-limit reached or login required"
    private val accessRestrictionMarkers = listOf(
        "requested content is not available",
        "rate-limit reached",
        "exceeded the rate-limit",
        "redirected to the login page",
        "login required",
        "private account",
        "restricted video",
        "only available for registered users",
        "http error 403",
        "http error 404",
        "http error 429",
        "not found",
    )

    fun isInstagramUrl(rawUrl: String): Boolean {
        val host = runCatching { URI(rawUrl).host?.lowercase() }.getOrNull() ?: return false
        return host == "instagram.com" || host.endsWith(".instagram.com")
    }

    /** 投稿IDを保ち、共有用パラメーターを取得要求から除く。 */
    fun canonicalUrl(rawUrl: String): String {
        if (!isInstagramUrl(rawUrl)) return rawUrl
        val path = URI(rawUrl).path
        val match = Regex("^/(p|reel|reels|tv)/([A-Za-z0-9_-]+)(?:/|$)").find(path) ?: return rawUrl
        val type = if (match.groupValues[1] == "reels") "reel" else match.groupValues[1]
        return "https://www.instagram.com/$type/${match.groupValues[2]}/"
    }

    /** 旧版の汎用エラーと、抽出処理の不具合が疑われる失敗を更新対象にする。 */
    internal fun isRecoverableExtractorFailure(rawMessage: String): Boolean {
        val message = rawMessage.lowercase().replace(LEGACY_AMBIGUOUS_FAILURE, "")
        if (accessRestrictionMarkers.any(message::contains)) return false
        if (LEGACY_AMBIGUOUS_FAILURE in rawMessage.lowercase()) return true
        return listOf(
            "empty media response",
            "unable to extract",
            "failed to parse json",
            "no video formats found",
            "could not find video",
            "unable to download webpage",
        ).any(message::contains)
    }

    /** Instagram URL の場合のみ、公開動画取得エラーを日本語メッセージへ変換する。 */
    internal fun userFacingFailure(url: String, rawMessage: String): String? {
        if (!isInstagramUrl(url)) return null
        return userFacingFailure(rawMessage)
    }

    /** Instagramが公開動画を返さないときに、ユーザーが確認すべき状態を説明する。 */
    internal fun userFacingFailure(rawMessage: String): String? {
        val message = rawMessage.lowercase()
        return when {
            "empty media response" in message ->
                "Instagramから動画情報を取得できませんでした。ブラウザーで再生できる投稿でも、このアプリから保存できない場合があります。Instagramアプリの共有メニューに「ダウンロード」があれば、そこから保存できます"
            "there is no video in this post" in message ->
                "このInstagram投稿に動画はありません"
            accessRestrictionMarkers.any(message::contains) ->
                "Instagramの動画を取得できませんでした。ブラウザーでログインせずに投稿が開けるか確認してください"
            listOf(
                "unable to extract",
                "failed to parse json",
                "no video formats found",
                "could not find video",
            ).any(message::contains) ->
                "Instagramの動画情報を取得できませんでした。yt-dlpを更新してから、もう一度試してください"
            else -> null
        }
    }
}
