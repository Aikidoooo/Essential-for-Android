package jp.essential.app.feature.downloader

import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URI
import java.util.concurrent.CancellationException
import org.json.JSONArray
import org.json.JSONObject
import org.jsoup.Jsoup

/**
 * Instagramの公開埋め込みページ（embed/captioned）から抽出した動画ストリーム情報。
 */
internal data class InstagramDirectVideo(
    val id: String,
    val title: String,
    val streamUrls: List<String>,
)

/**
 * Instagramの公開投稿・リールからログイン情報やCookieを使わずに動画直リンクを抽出する。
 * `embed/captioned/` 内の `contextJSON`（`gql_data.shortcode_media.video_url` 等）のみを安全に解析する。
 */
internal object InstagramDirectVideoExtractor {
    private const val APP_USER_AGENT = "Mozilla/5.0 (Android) Essential/1.0"
    private const val MOBILE_BROWSER_USER_AGENT =
        "Mozilla/5.0 (Linux; Android 15; Pixel 10a) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Mobile Safari/537.36"
    private val userAgents = listOf(APP_USER_AGENT, MOBILE_BROWSER_USER_AGENT)
    private const val MAX_HTML_BYTES = 6 * 1024 * 1024
    private const val MAX_VIDEO_BYTES = 512L * 1024 * 1024
    private val shortcodePattern = Regex("^/(?:p|reel|reels|tv)/([A-Za-z0-9_-]+)(?:/|$)")
    private val contextJsonPattern = Regex("\"contextJSON\"\\s*:\\s*(\"(?:\\\\.|[^\"\\\\])*\")")

    /** 投稿・リールURLから公開埋め込みページを複数パターンで取得し、動画直リンクを返す。 */
    fun resolveVideo(rawUrl: String): InstagramDirectVideo? {
        val shortcode = extractShortcode(rawUrl) ?: return null
        val embedUrls = listOf(
            "https://www.instagram.com/p/$shortcode/embed/captioned/",
            "https://www.instagram.com/reel/$shortcode/embed/captioned/",
        )
        for (userAgent in userAgents) {
            for (embedUrl in embedUrls) {
                val html = runCatching { fetchEmbedHtml(embedUrl, userAgent) }.getOrElse { error ->
                    if (error is CancellationException) throw error
                    null
                } ?: continue
                val video = parseVideo(html, shortcode)
                if (video != null) return video
            }
        }
        return null
    }

    /** URLパスからInstagramの投稿shortcodeを抽出する。 */
    internal fun extractShortcode(rawUrl: String): String? {
        if (!InstagramRequestPolicy.isInstagramUrl(rawUrl)) return null
        val path = runCatching { URI(rawUrl).path }.getOrNull() ?: return null
        return shortcodePattern.find(path)?.groupValues?.get(1)
    }

    /** 抽出した動画URL候補を順番に試行し、一時ファイルへ書き出す。 */
    fun downloadVideoToFile(
        video: InstagramDirectVideo,
        destination: File,
        onProgress: (Float?) -> Unit,
    ) {
        var lastError: Throwable? = null
        for (streamUrl in video.streamUrls) {
            try {
                downloadSingleStream(streamUrl, destination, onProgress)
                return
            } catch (error: Throwable) {
                if (error is CancellationException) throw error
                destination.delete()
                lastError = error
            }
        }
        throw lastError ?: IllegalStateException("Instagramの動画URLを取得できませんでした")
    }

    /** HTML内の埋め込みJSONから対象shortcodeと一致する動画直リンクを抽出する。 */
    internal fun parseVideo(html: String, shortcode: String): InstagramDirectVideo? {
        var bestVideo: InstagramDirectVideo? = null

        fun matchesShortcode(node: JSONObject): Boolean =
            node.optString("shortcode") == shortcode || node.optString("code") == shortcode

        fun inspectPost(post: JSONObject) {
            if (!matchesShortcode(post)) return
            val urls = collectVideoUrls(post)
            if (urls.isEmpty()) return
            val id = post.optString("id").ifBlank { shortcode }
            val title = extractTitle(post, shortcode)
            val candidate = InstagramDirectVideo(id = id, title = title, streamUrls = urls)
            if (bestVideo == null || candidate.streamUrls.size > bestVideo!!.streamUrls.size) {
                bestVideo = candidate
            }
        }

        fun visit(value: Any?, depth: Int) {
            if (depth > 48) return
            when (value) {
                is JSONObject -> {
                    if (matchesShortcode(value) &&
                        (value.has("video_url") ||
                            value.has("video_versions") ||
                            value.has("edge_sidecar_to_children") ||
                            value.has("carousel_media"))
                    ) {
                        inspectPost(value)
                    }
                    for (key in value.keys()) {
                        val child = value.opt(key)
                        if (key == "contextJSON" && child is String) {
                            visit(runCatching { JSONObject(child) }.getOrNull(), depth + 1)
                        } else {
                            visit(child, depth + 1)
                        }
                    }
                }
                is JSONArray -> {
                    for (index in 0 until value.length()) {
                        visit(value.opt(index), depth + 1)
                    }
                }
            }
        }

        for (script in Jsoup.parse(html).select("script")) {
            val data = script.data()
            if (script.attr("type") == "application/json") {
                visit(runCatching { JSONObject(data) }.getOrNull(), 0)
            }
            // JavaScriptは実行せず、ServerJS内のJSON文字列だけを安全に復号する。
            for (match in contextJsonPattern.findAll(data)) {
                val context = runCatching {
                    JSONObject(JSONObject("{\"value\":${match.groupValues[1]}}").getString("value"))
                }.getOrNull()
                visit(context, 0)
            }
        }
        return bestVideo
    }

    private fun collectVideoUrls(post: JSONObject): List<String> {
        val urls = linkedSetOf<String>()
        fun addIfSafe(raw: String?) {
            val trimmed = raw?.trim().orEmpty()
            if (trimmed.isEmpty()) return
            val uri = runCatching { URI(trimmed) }.getOrNull() ?: return
            if (uri.scheme == "https" && !uri.host.isNullOrBlank() && uri.userInfo == null) {
                urls += trimmed
            }
        }

        // 複数候補がある場合は解像度の高い順に追加し、単一動画URLも必ず保持する。
        fun collectFromNode(node: JSONObject) {
            val versions = node.optJSONArray("video_versions")
            if (versions != null) {
                (0 until versions.length())
                    .mapNotNull { versions.optJSONObject(it) }
                    .sortedByDescending { it.optLong("width") * it.optLong("height") }
                    .forEach { addIfSafe(it.optString("url")) }
            }
            addIfSafe(node.optString("video_url"))
        }

        collectFromNode(post)
        if (urls.isEmpty()) {
            val edges = post.optJSONObject("edge_sidecar_to_children")?.optJSONArray("edges")
            if (edges != null) {
                for (index in 0 until edges.length()) {
                    val node = edges.optJSONObject(index)?.optJSONObject("node") ?: continue
                    if (node.optBoolean("is_video") || node.optString("__typename") == "GraphVideo") {
                        collectFromNode(node)
                        if (urls.isNotEmpty()) break
                    }
                }
            }
        }
        if (urls.isEmpty()) {
            val carousel = post.optJSONArray("carousel_media")
            if (carousel != null) {
                for (index in 0 until carousel.length()) {
                    val item = carousel.optJSONObject(index) ?: continue
                    if (item.has("video_versions") || item.has("video_url") || item.optInt("media_type") == 2) {
                        collectFromNode(item)
                        if (urls.isNotEmpty()) break
                    }
                }
            }
        }
        return urls.toList()
    }

    private fun extractTitle(post: JSONObject, shortcode: String): String {
        val caption = post.optJSONObject("edge_media_to_caption")
            ?.optJSONArray("edges")
            ?.optJSONObject(0)
            ?.optJSONObject("node")
            ?.optString("text")
            ?.lineSequence()
            ?.map(String::trim)
            ?.firstOrNull { it.isNotEmpty() }
        val owner = post.optJSONObject("owner")?.optString("username")?.takeIf { it.isNotBlank() }
        return when {
            !caption.isNullOrBlank() -> caption.take(80)
            owner != null -> "${owner}_$shortcode"
            else -> "Instagram_$shortcode"
        }
    }

    private fun fetchEmbedHtml(embedUrl: String, userAgent: String = APP_USER_AGENT): String? {
        val connection = PublicUrlPolicy.openVerifiedConnection(
            initialUrl = embedUrl,
            connectTimeoutMs = 15_000,
            readTimeoutMs = 20_000,
        ) {
            requestMethod = "GET"
            setRequestProperty("User-Agent", userAgent)
            setRequestProperty("Accept", "text/html,application/xhtml+xml")
            setRequestProperty("Accept-Language", "ja,en-US;q=0.8,en;q=0.6")
            setRequestProperty("Referer", "https://www.instagram.com/")
        }
        return try {
            if (connection.responseCode != HttpURLConnection.HTTP_OK) return null
            if (!connection.contentType.orEmpty().contains("html", ignoreCase = true)) return null
            connection.inputStream.use { input ->
                val output = ByteArrayOutputStream()
                val buffer = ByteArray(8192)
                while (true) {
                    val count = input.read(buffer)
                    if (count < 0) break
                    if (output.size() + count > MAX_HTML_BYTES) return null
                    output.write(buffer, 0, count)
                }
                output.toString("UTF-8")
            }
        } finally {
            connection.disconnect()
        }
    }

    private fun downloadSingleStream(
        streamUrl: String,
        destination: File,
        onProgress: (Float?) -> Unit,
    ) {
        val connection = PublicUrlPolicy.openVerifiedConnection(
            initialUrl = streamUrl,
            connectTimeoutMs = 15_000,
            readTimeoutMs = 45_000,
        ) {
            requestMethod = "GET"
            setRequestProperty("User-Agent", APP_USER_AGENT)
            setRequestProperty("Referer", "https://www.instagram.com/")
        }
        try {
            check(connection.responseCode == HttpURLConnection.HTTP_OK) {
                "Instagramの動画を取得できませんでした（HTTP ${connection.responseCode}）"
            }
            check(!connection.contentType.orEmpty().contains("text/html", ignoreCase = true)) {
                "Instagramのストリーム応答が動画ではありません"
            }
            val totalBytes = connection.contentLengthLong.takeIf { it > 0L }
            connection.inputStream.use { input ->
                FileOutputStream(destination).use { output ->
                    val buffer = ByteArray(16 * 1024)
                    var downloaded = 0L
                    var lastReportedPct = -1
                    while (true) {
                        val count = input.read(buffer)
                        if (count < 0) break
                        downloaded += count
                        check(downloaded <= MAX_VIDEO_BYTES) { "動画がサイズ上限（512MB）を超えています" }
                        output.write(buffer, 0, count)
                        if (totalBytes != null) {
                            val pct = ((downloaded.toDouble() / totalBytes) * 100.0).toFloat().coerceIn(0f, 100f)
                            val bucket = pct.toInt()
                            if (bucket != lastReportedPct) {
                                lastReportedPct = bucket
                                onProgress(pct)
                            }
                        }
                    }
                }
            }
            check(destination.length() > 0L) { "Instagramの動画データが空でした" }
            onProgress(100f)
        } finally {
            connection.disconnect()
        }
    }
}
