package jp.essential.app.feature.downloader

import android.content.Context
import java.net.URI
import java.security.SecureRandom

/** TikTok / TikTok Lite のモバイルAPI設定、URL正規化、失敗判定と日本語メッセージ変換を管理する。 */
internal object TikTokRequestPolicy {
    private const val PREFERENCES_NAME = "downloader_runtime"
    private const val INSTALL_ID_KEY = "tiktok_install_id"
    private const val APP_NAME = "musical_ly"
    private const val APP_VERSION = "35.1.3"
    private const val MANIFEST_APP_VERSION = "2023501030"
    private const val APP_ID = "1233"
    private const val API_HOSTNAME = "api16-normal-c-useast1a.tiktokv.com"
    private const val INSTALL_ID_MIN = 7_250_000_000_000_000_000L
    private const val INSTALL_ID_MAX = 7_325_099_999_999_994_577L
    private val installIdPattern = Regex("\\d{19}")
    private val videoIdPatterns = listOf(
        Regex("/(?:photo|video)/(\\d+)"),
        Regex("/v/(\\d+)(?:\\.html)?"),
        Regex("/(?:embed/v2|embed/v3|player/v1)/(\\d+)"),
    )

    private data class MobileApiProfile(
        val appName: String,
        val appVersion: String,
        val manifestVersion: String,
        val appId: String,
        val apiHostname: String,
    )

    private val fallbackProfiles = listOf(
        MobileApiProfile("trill", "37.0.4", "370004", "1180", "api16-normal-c-alisg.tiktokv.com"),
        MobileApiProfile("musical_ly", "37.0.4", "2023700040", "1233", "api16-normal-c-alisg.tiktokv.com"),
        MobileApiProfile("musical_ly", "37.0.4", "2023700040", "1233", "api22-normal-c-useast2a.tiktokv.com"),
    )

    private val accessRestrictionMarkers = listOf(
        "private account",
        "account is private",
        "status code 10202",
        "video has been removed",
        "deleted",
    )

    private val recoverableMarkers = listOf(
        "unable to extract webpage video data",
        "failed to parse json",
        "expecting value",
        "no working app info",
        "unable to extract sigi state",
        "may not be comfortable for some audiences",
        "content classification",
        "log in for access",
        "login required",
        "impersonat",
        "no video formats found",
        "http error 403",
        "http error 429",
        "video is currently unavailable",
        "unable to download webpage",
    )

    private val tiktokCdnSuffixes = listOf(
        "tiktokcdn.com",
        "tiktokcdn-us.com",
        "tiktokcdn-eu.com",
        "tiktokv.com",
        "ibytedtos.com",
        "ibyteimg.com",
    )

    /** URLがTikTok / TikTok Lite公式ドメインかどうかを判定する。 */
    fun isTikTokUrl(rawUrl: String): Boolean {
        val host = runCatching { URI(rawUrl).host?.lowercase() }.getOrNull() ?: return false
        return host == "tiktok.com" || host.endsWith(".tiktok.com")
    }

    /** ホスト名がTikTok関連CDNドメインかどうかを判定する。 */
    fun isTikTokCdnHost(rawHost: String): Boolean {
        val host = rawHost.trim().lowercase()
        return tiktokCdnSuffixes.any { suffix -> host == suffix || host.endsWith(".$suffix") }
    }

    /** 各種TikTok URL形式から数値の動画/投稿IDを抽出する。 */
    fun extractVideoId(rawUrl: String): String? {
        if (!isTikTokUrl(rawUrl)) return null
        val path = runCatching { URI(rawUrl).path }.getOrNull().orEmpty()
        for (pattern in videoIdPatterns) {
            val id = pattern.find(path)?.groupValues?.get(1)
            if (!id.isNullOrBlank()) return id
        }
        return null
    }

    /** yt-dlpがTikTokモバイルAPIを選択するextractor-argsを返す。 */
    fun extractorArgs(context: Context): String = extractorArgsFor(getOrCreateInstallId(context))

    /** プライマリAPIが失敗した際に順次試行する代替モバイルAPI設定一覧を返す。 */
    fun fallbackExtractorArgs(context: Context): List<String> {
        val installId = getOrCreateInstallId(context)
        return fallbackProfiles.map { profile ->
            "tiktok:app_info=$installId/${profile.appName}/${profile.appVersion}/${profile.manifestVersion}/${profile.appId};api_hostname=${profile.apiHostname}"
        }
    }

    private fun getOrCreateInstallId(context: Context): String {
        val preferences = context.applicationContext.getSharedPreferences(PREFERENCES_NAME, Context.MODE_PRIVATE)
        return preferences.getString(INSTALL_ID_KEY, null)
            ?.takeIf(installIdPattern::matches)
            ?: newInstallId().toString().also {
                preferences.edit().putString(INSTALL_ID_KEY, it).apply()
            }
    }

    private fun newInstallId(): Long {
        val random = SecureRandom().nextLong().ushr(1)
        return INSTALL_ID_MIN + random % (INSTALL_ID_MAX - INSTALL_ID_MIN)
    }

    internal fun extractorArgsFor(installId: String): String {
        require(installIdPattern.matches(installId)) { "TikTokのインストールIDが不正です" }
        return "tiktok:app_info=$installId/$APP_NAME/$APP_VERSION/$MANIFEST_APP_VERSION/$APP_ID;api_hostname=$API_HOSTNAME"
    }

    internal fun isShortShareUrl(rawUrl: String): Boolean {
        val uri = runCatching { URI(rawUrl) }.getOrNull() ?: return false
        val host = uri.host?.lowercase().orEmpty()
        return host in setOf("vt.tiktok.com", "vm.tiktok.com", "lite.tiktok.com") ||
            (host == "tiktok.com" || host.endsWith(".tiktok.com")) && uri.path.orEmpty().startsWith("/t/")
    }

    /** TikTokのAPI仕様変更・コンテンツ制限・ボット判定等による復旧可能な失敗かどうかを判定する。 */
    internal fun isRecoverableExtractorFailure(rawMessage: String): Boolean {
        val message = rawMessage.lowercase()
        if (accessRestrictionMarkers.any(message::contains)) return false
        return recoverableMarkers.any(message::contains)
    }

    /** TikTok URLの場合のみ、生ログを簡潔な日本語エラーメッセージへ変換する。 */
    internal fun userFacingFailure(url: String, rawMessage: String): String? {
        if (!isTikTokUrl(url)) return null
        return userFacingFailure(rawMessage)
    }

    /** TikTokの取得失敗理由をユーザー向けの短い日本語メッセージに変換する。 */
    internal fun userFacingFailure(rawMessage: String): String? {
        val message = rawMessage.lowercase()
        return when {
            "may not be comfortable for some audiences" in message ||
                "content classification" in message ||
                "log in for access" in message ->
                "TikTokがこの投稿の公開アクセスを制限しているため取得できませんでした。VPNをオフにするか、しばらく置いてから再試行してください"
            "private account" in message || "account is private" in message ->
                "非公開アカウントのTikTok投稿は保存できません"
            "video is currently unavailable" in message || "removed" in message || "deleted" in message ->
                "このTikTok投稿は削除されたか、現在利用できません"
            "http error 429" in message ->
                "TikTokのアクセス制限が一時的にかかっています。しばらく待ってから再試行してください"
            "failed to parse json" in message ||
                "unable to extract" in message ||
                "no video formats found" in message ||
                "impersonat" in message ||
                "expecting value" in message ->
                "TikTokの動画情報を取得できませんでした。yt-dlpを更新するか、しばらく置いてから再試行してください"
            else -> null
        }
    }
}
