package jp.essential.app.feature.downloader

import org.json.JSONObject
import org.jsoup.Jsoup
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.net.HttpCookie
import java.net.HttpURLConnection
import java.net.URI
import java.util.concurrent.CancellationException

/**
 * TikTok / TikTok Lite の Web リフローJSON (`__UNIVERSAL_DATA_FOR_REHYDRATION__`) から
 * ウォーターマークなしの再生用ストリーム (`playAddr` / `bitrateInfo[].PlayAddr`) のみを抽出する。
 * `downloadAddr`（ウォーターマーク入り）は意図的に一切参照しない。
 */
internal data class TikTokCleanVideo(
    val id: String,
    val title: String,
    val streamUrls: List<String>,
    val cookieHeader: String,
)

internal object TikTokDirectVideoExtractor {
    private const val MOBILE_USER_AGENT =
        "Mozilla/5.0 (Linux; Android 15; Pixel 10a) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Mobile Safari/537.36"
    private val videoIdPattern = Regex("/(?:photo|video)/(\\d+)")
    private const val MAX_HTML_BYTES = 8 * 1024 * 1024
    private const val MAX_VIDEO_BYTES = 512L * 1024 * 1024

    /** 投稿ページを取得し、ウォーターマークなし動画ストリームとセッションCookieを返す。 */
    fun resolveCleanVideo(
        rawUrl: String,
        maxHeight: Int,
    ): TikTokCleanVideo? {
        val targetUrl = withReflowQuery(rawUrl)
        val cookies = linkedMapOf<String, String>()
        val connection = PublicUrlPolicy.openVerifiedConnection(
            initialUrl = targetUrl,
            connectTimeoutMs = 15_000,
            readTimeoutMs = 20_000,
            onResponse = { _, conn -> collectResponseCookies(conn, cookies) },
        ) {
            requestMethod = "GET"
            setRequestProperty("User-Agent", MOBILE_USER_AGENT)
            setRequestProperty("Accept", "text/html,application/xhtml+xml,application/xml;q=0.9,*/*;q=0.8")
            setRequestProperty("Accept-Language", "ja-JP,ja;q=0.9,en-US;q=0.8,en;q=0.7")
            setRequestProperty("Referer", "https://www.tiktok.com/")
            if (cookies.isNotEmpty()) {
                setRequestProperty("Cookie", buildCookieHeader(cookies))
            }
        }
        return try {
            if (connection.responseCode != HttpURLConnection.HTTP_OK) return null
            if (!connection.contentType.orEmpty().contains("html")) return null
            val html = readHtml(connection)
            val finalUrl = connection.url.toString()
            parseCleanVideo(
                html = html,
                pageUrl = finalUrl,
                maxHeight = maxHeight,
                cookieHeader = buildCookieHeader(cookies),
            )
        } finally {
            connection.disconnect()
        }
    }

    /** 通常版のTikTok URLにもリフロー詳細JSON (`webapp.reflow.video.detail`) を返させるクエリを補う。 */
    internal fun withReflowQuery(rawUrl: String): String {
        val uri = runCatching { URI(rawUrl) }.getOrNull() ?: return rawUrl
        val host = uri.host?.lowercase().orEmpty()
        if (host != "tiktok.com" && !host.endsWith(".tiktok.com")) return rawUrl
        // 短縮リンクはリダイレクト先で付与される場合が多いためそのまま開く。
        if (TikTokRequestPolicy.isShortShareUrl(rawUrl)) return rawUrl
        val query = uri.rawQuery.orEmpty()
        if (query.split('&').any { it == "_r=1" || it.startsWith("_r=") }) return rawUrl
        val separator = if (query.isEmpty()) "?" else "&"
        val base = rawUrl.substringBefore('#')
        val fragment = rawUrl.substringAfter('#', "")
        val suffix = if (fragment.isEmpty()) "" else "#$fragment"
        return "$base${separator}_r=1$suffix"
    }

    /** 抽出したウォーターマークなしURLリストを順次試行し、一時ファイルへ保存する。 */
    fun downloadCleanVideoToFile(
        video: TikTokCleanVideo,
        destination: File,
        onProgress: (Float?) -> Unit,
    ) {
        var lastError: Throwable? = null
        for (streamUrl in video.streamUrls) {
            try {
                downloadSingleStream(streamUrl, video.cookieHeader, destination, onProgress)
                return
            } catch (error: Throwable) {
                if (error is CancellationException) throw error
                destination.delete()
                lastError = error
            }
        }
        throw lastError ?: IllegalStateException("TikTokのウォーターマークなし動画URLを取得できませんでした")
    }

    /** HTML内の埋め込みJSONからウォーターマークなし動画候補（`playAddr` / `bitrateInfo`）だけを解析する。 */
    internal fun parseCleanVideo(
        html: String,
        pageUrl: String,
        maxHeight: Int,
        cookieHeader: String = "",
    ): TikTokCleanVideo? {
        val document = Jsoup.parse(html, pageUrl)
        val expectedId = runCatching { URI(pageUrl).path }
            .getOrNull()
            ?.let { videoIdPattern.find(it)?.groupValues?.get(1) }
        val script = document.getElementById("__UNIVERSAL_DATA_FOR_REHYDRATION__")?.data().orEmpty()
        if (script.isBlank()) return null
        val scope = runCatching { JSONObject(script).optJSONObject("__DEFAULT_SCOPE__") }.getOrNull()
            ?: return null

        for (key in listOf("webapp.reflow.video.detail", "webapp.video-detail")) {
            val detail = scope.optJSONObject(key) ?: continue
            if (detail.optInt("statusCode", 0) != 0) continue
            val item = detail.optJSONObject("itemInfo")?.optJSONObject("itemStruct") ?: continue
            val itemId = item.optString("id").trim()
            if (expectedId != null && itemId != expectedId) continue
            // 画像スライドショー投稿は動画抽出対象から除外する。
            if (item.optJSONObject("imagePost")?.optJSONArray("images") != null) continue
            val videoObj = item.optJSONObject("video") ?: continue

            val candidates = collectCleanStreamUrls(videoObj, maxHeight)
            if (candidates.isEmpty()) continue

            val rawDesc = item.optString("desc").trim()
            val authorId = item.optJSONObject("author")?.optString("uniqueId")?.trim().orEmpty()
            val title = rawDesc.ifBlank {
                if (authorId.isNotBlank()) "$authorId-$itemId" else "TikTok-$itemId"
            }
            return TikTokCleanVideo(
                id = itemId.ifBlank { expectedId ?: "tiktok" },
                title = title,
                streamUrls = candidates,
                cookieHeader = cookieHeader,
            )
        }
        return null
    }

    private data class StreamVariant(
        val urls: List<String>,
        val height: Int,
        val bitrate: Long,
        val isH264: Boolean,
    )

    private fun collectCleanStreamUrls(videoObj: JSONObject, maxHeight: Int): List<String> {
        val variants = mutableListOf<StreamVariant>()
        val bitrateInfo = videoObj.optJSONArray("bitrateInfo")
        if (bitrateInfo != null) {
            for (index in 0 until bitrateInfo.length()) {
                val entry = bitrateInfo.optJSONObject(index) ?: continue
                val playAddrObj = entry.optJSONObject("PlayAddr") ?: continue
                val urlList = playAddrObj.optJSONArray("UrlList") ?: continue
                val urls = (0 until urlList.length())
                    .mapNotNull { sanitizeStreamUrl(urlList.optString(it)) }
                if (urls.isEmpty()) continue
                val codec = entry.optString("CodecType").lowercase()
                val height = playAddrObj.optInt("Height").takeIf { it > 0 }
                    ?: videoObj.optInt("height").takeIf { it > 0 } ?: 720
                val bitrate = entry.optLong("Bitrate").coerceAtLeast(0L)
                variants += StreamVariant(
                    urls = urls,
                    height = height,
                    bitrate = bitrate,
                    isH264 = codec.contains("h264") || codec.contains("avc"),
                )
            }
        }

        val ordered = mutableListOf<String>()
        val withinLimit = variants.filter { it.height <= maxHeight }
        val pool = if (withinLimit.isNotEmpty()) {
            withinLimit.sortedWith(
                compareByDescending<StreamVariant> { it.height }
                    .thenByDescending { it.isH264 }
                    .thenByDescending { it.bitrate },
            )
        } else {
            variants.sortedWith(
                compareBy<StreamVariant> { it.height }
                    .thenByDescending { it.isH264 }
                    .thenByDescending { it.bitrate },
            )
        }
        pool.forEach { ordered.addAll(it.urls) }

        // 標準の再生用ストリーム (`playAddr` / `playAddrH264`) は透かしなし本体。downloadAddrは絶対に含めない。
        for (field in listOf("playAddrH264", "playAddr")) {
            sanitizeStreamUrl(videoObj.optString(field))?.let { ordered.add(it) }
        }
        return ordered.distinct()
    }

    private fun sanitizeStreamUrl(raw: String): String? {
        val trimmed = raw.trim()
        if (trimmed.isBlank()) return null
        val normalized = if (trimmed.startsWith("//")) "https:$trimmed" else trimmed
        val uri = runCatching { URI(normalized) }.getOrNull() ?: return null
        val host = uri.host?.lowercase().orEmpty()
        if (uri.scheme !in setOf("http", "https") || host.isBlank() || host == "www.tiktok.com") {
            return null
        }
        return runCatching { PublicUrlPolicy.validatePublicUrl(normalized) }.getOrNull()
    }

    private fun downloadSingleStream(
        streamUrl: String,
        cookieHeader: String,
        destination: File,
        onProgress: (Float?) -> Unit,
    ) {
        val streamCookies = linkedMapOf<String, String>()
        if (cookieHeader.isNotBlank()) {
            cookieHeader.split(";").forEach { part ->
                val pair = part.trim().split("=", limit = 2)
                if (pair.size == 2 && pair[0].isNotBlank()) {
                    streamCookies[pair[0].trim()] = pair[1].trim()
                }
            }
        }
        val connection = PublicUrlPolicy.openVerifiedConnection(
            initialUrl = streamUrl,
            connectTimeoutMs = 15_000,
            readTimeoutMs = 45_000,
            onResponse = { _, conn -> collectResponseCookies(conn, streamCookies) },
        ) {
            requestMethod = "GET"
            setRequestProperty("User-Agent", MOBILE_USER_AGENT)
            setRequestProperty("Referer", "https://www.tiktok.com/")
            setRequestProperty("Accept", "*/*")
            if (streamCookies.isNotEmpty()) {
                setRequestProperty("Cookie", buildCookieHeader(streamCookies))
            }
        }
        try {
            val code = connection.responseCode
            check(code == HttpURLConnection.HTTP_OK || code == HttpURLConnection.HTTP_PARTIAL) {
                "TikTokの動画ストリームを取得できません（HTTP $code）"
            }
            val totalBytes = connection.contentLengthLong
            connection.inputStream.use { input ->
                FileOutputStream(destination).use { output ->
                    val buffer = ByteArray(16 * 1024)
                    var readTotal = 0L
                    var lastReportedPct = -1f
                    while (true) {
                        val count = input.read(buffer)
                        if (count < 0) break
                        readTotal += count
                        check(readTotal <= MAX_VIDEO_BYTES) { "動画サイズが上限を超えています" }
                        output.write(buffer, 0, count)
                        if (totalBytes > 0L) {
                            val pct = (readTotal * 100f / totalBytes).coerceIn(0f, 100f)
                            if (pct - lastReportedPct >= 2f || pct >= 99.9f) {
                                lastReportedPct = pct
                                onProgress(pct)
                            }
                        }
                    }
                }
            }
            check(destination.isFile && destination.length() > 1024L) {
                "TikTokの動画データが空または不完全です"
            }
        } finally {
            connection.disconnect()
        }
    }

    private fun collectResponseCookies(connection: HttpURLConnection, store: MutableMap<String, String>) {
        val headers = connection.headerFields ?: return
        for ((key, values) in headers) {
            if (!key.equals("Set-Cookie", ignoreCase = true) || values == null) continue
            for (rawHeader in values) {
                runCatching { HttpCookie.parse(rawHeader) }.getOrNull().orEmpty().forEach { cookie ->
                    if (cookie.name.isNotBlank()) {
                        store[cookie.name] = cookie.value.orEmpty()
                    }
                }
            }
        }
    }

    private fun buildCookieHeader(store: Map<String, String>): String =
        store.entries.joinToString("; ") { "${it.key}=${it.value}" }

    private fun readHtml(connection: HttpURLConnection): String = connection.inputStream.use { input ->
        val output = ByteArrayOutputStream()
        val buffer = ByteArray(16 * 1024)
        while (true) {
            val count = input.read(buffer)
            if (count < 0) break
            check(output.size() + count <= MAX_HTML_BYTES) { "TikTokページが大きすぎます" }
            output.write(buffer, 0, count)
        }
        output.toString("UTF-8")
    }
}
