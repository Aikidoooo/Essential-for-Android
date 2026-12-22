package jp.essential.app.feature.downloader

import java.net.HttpURLConnection
import java.net.URI
import org.json.JSONObject
import org.jsoup.Jsoup

internal class ImageDiscovery {
    private val appUserAgent = "Mozilla/5.0 (Android) Essential/1.0"
    private val mobileBrowserUserAgent =
        "Mozilla/5.0 (Linux; Android 15; Pixel 10a) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Mobile Safari/537.36"

    fun discover(url: String): List<ImageCandidate> {
        val host = URI(url).host.orEmpty().lowercase()
        if (host == "instagram.com" || host.endsWith(".instagram.com")) {
            val code = Regex("^/(?:p|reel|reels|tv)/([A-Za-z0-9_-]+)(?:/|$)")
                .find(URI(url).path)?.groupValues?.get(1)
                ?: error("Instagramの投稿URLを入力してください")
            // 公開埋め込みページだけを複数UAで試行し、ログイン情報は使用しない。
            for (userAgent in listOf(appUserAgent, mobileBrowserUserAgent)) {
                val parsed = runCatching {
                    val connection = open("https://www.instagram.com/p/$code/embed/captioned/", userAgent)
                    try {
                        if (connection.responseCode == 200) {
                            InstagramImageParser.parse(readText(connection), code)
                        } else emptyList()
                    } finally {
                        connection.disconnect()
                    }
                }.getOrDefault(emptyList())
                if (parsed.isNotEmpty()) return parsed
            }
            // 上位エンジン（yt-dlp等）のフォールバックへ委ねるため空リストを返す。
            return emptyList()
        }
        if (VideoDownloadPolicy.isTwitter(url)) {
            val id = Regex("/(?:status|statuses)/(\\d+)").find(URI(url).path)?.groupValues?.get(1)
                ?: error("Xの投稿URLを入力してください")
            // 公開埋め込みデータのみを使用し、ログイン情報やCookieは送信しない。
            val endpoint = "https://cdn.syndication.twimg.com/tweet-result?id=$id&lang=ja&token=0"
            val connection = open(endpoint, appUserAgent)
            return try {
                check(connection.responseCode == 200) { "Xの公開画像を取得できません（HTTP ${connection.responseCode}）" }
                parseTwitter(JSONObject(readText(connection))).ifEmpty { error("公開画像が見つかりません。画像のある公開投稿を指定してください") }
            } finally { connection.disconnect() }
        }
        if (TikTokRequestPolicy.isTikTokUrl(url)) {
            var resolvedUrl = url
            val targetUrl = TikTokDirectVideoExtractor.withReflowQuery(url)
            val parsed = runCatching {
                val connection = open(targetUrl, mobileBrowserUserAgent)
                try {
                    resolvedUrl = connection.url.toString()
                    if (connection.responseCode == 200 && connection.contentType.orEmpty().contains("html")) {
                        parseTikTok(readText(connection), resolvedUrl)
                    } else emptyList()
                } finally {
                    connection.disconnect()
                }
            }.getOrDefault(emptyList())
            if (parsed.isNotEmpty()) return parsed
            // 公式HTMLが statusCode=10249 やWAFで取得不能な場合は公開フォールバックへ切り替える。
            val fallback = TikTokDirectVideoExtractor.resolveSlideshowImages(resolvedUrl)
                .ifEmpty {
                    if (resolvedUrl != url) TikTokDirectVideoExtractor.resolveSlideshowImages(url) else emptyList()
                }
            if (fallback.isNotEmpty()) return fallback
            return emptyList()
        }
        val connection = open(url, appUserAgent)
        return try {
            check(connection.responseCode == 200) { "ページを読み込めません（HTTP ${connection.responseCode}）" }
            if (connection.contentType.orEmpty().startsWith("image/")) {
                listOf(candidate(url, "画像 1"))
            } else if (connection.contentType.orEmpty().contains("html")) {
                val html = readText(connection)
                val finalUrl = connection.url.toString()
                if (TikTokRequestPolicy.isTikTokUrl(finalUrl)) {
                    parseTikTok(html, finalUrl).ifEmpty {
                        TikTokDirectVideoExtractor.resolveSlideshowImages(finalUrl)
                    }
                } else parseHtml(html, finalUrl)
            } else emptyList()
        } finally { connection.disconnect() }
    }

    private fun open(url: String, userAgent: String) = PublicUrlPolicy.openVerifiedConnection(
        initialUrl = url,
        connectTimeoutMs = 15_000,
        readTimeoutMs = 20_000,
    ) { currentUrl ->
        setRequestProperty("User-Agent", userAgent)
        setRequestProperty("Accept", "text/html,application/xhtml+xml,application/json;q=0.9,*/*;q=0.8")
        setRequestProperty("Accept-Language", "ja-JP,ja;q=0.9,en-US;q=0.8,en;q=0.7")
        if (TikTokRequestPolicy.isTikTokUrl(currentUrl)) setRequestProperty("Referer", "https://www.tiktok.com/")
        if (InstagramRequestPolicy.isInstagramUrl(currentUrl)) setRequestProperty("Referer", "https://www.instagram.com/")
    }

    private fun readText(connection: HttpURLConnection): String = connection.inputStream.use { input ->
        val output = java.io.ByteArrayOutputStream()
        val buffer = ByteArray(8192)
        while (true) {
            val count = input.read(buffer)
            if (count < 0) break
            check(output.size() + count <= 8 * 1024 * 1024) { "ページ情報が大きすぎます" }
            output.write(buffer, 0, count)
        }
        output.toString("UTF-8")
    }

    companion object {
        internal fun parseTikTok(html: String, pageUrl: String): List<ImageCandidate> {
            val document = Jsoup.parse(html, pageUrl)
            val expectedId = Regex("/(?:photo|video)/(\\d+)").find(URI(pageUrl).path)?.groupValues?.get(1)
            val script = document.getElementById("__UNIVERSAL_DATA_FOR_REHYDRATION__")?.data().orEmpty()
            val scope = runCatching { JSONObject(script).optJSONObject("__DEFAULT_SCOPE__") }.getOrNull()
            // おすすめ投稿・カバー・ロゴは混ぜず、表示中の投稿の写真配列だけを読む。
            for (key in listOf("webapp.reflow.video.detail", "webapp.video-detail")) {
                val detail = scope?.optJSONObject(key) ?: continue
                if (detail.optInt("statusCode", 0) != 0) continue
                val item = detail.optJSONObject("itemInfo")?.optJSONObject("itemStruct") ?: continue
                val parsed = parseTikTokItemStruct(item, expectedId)
                if (parsed.isNotEmpty()) return parsed
            }
            // SIGI_STATE と __NEXT_DATA__ もフォールバックとして解析する。
            for (sigiId in listOf("SIGI_STATE", "sigi-persisted-data")) {
                val sigiScript = document.getElementById(sigiId)?.data().orEmpty()
                if (sigiScript.isBlank()) continue
                val itemModule = runCatching { JSONObject(sigiScript).optJSONObject("ItemModule") }.getOrNull() ?: continue
                val keys = if (expectedId != null) listOf(expectedId) else itemModule.keys().asSequence().toList()
                for (key in keys) {
                    val item = itemModule.optJSONObject(key) ?: continue
                    val parsed = parseTikTokItemStruct(item, expectedId)
                    if (parsed.isNotEmpty()) return parsed
                }
            }
            val nextScript = document.getElementById("__NEXT_DATA__")?.data().orEmpty()
            if (nextScript.isNotBlank()) {
                val item = runCatching {
                    JSONObject(nextScript)
                        .optJSONObject("props")
                        ?.optJSONObject("pageProps")
                        ?.optJSONObject("itemInfo")
                        ?.optJSONObject("itemStruct")
                }.getOrNull()
                if (item != null) {
                    val parsed = parseTikTokItemStruct(item, expectedId)
                    if (parsed.isNotEmpty()) return parsed
                }
            }
            return emptyList()
        }

        private fun parseTikTokItemStruct(item: JSONObject, expectedId: String?): List<ImageCandidate> {
            val itemId = item.optString("id")
            if (expectedId != null && itemId != expectedId) return emptyList()
            val images = item.optJSONObject("imagePost")?.optJSONArray("images")
            if (images == null) {
                val video = item.optJSONObject("video") ?: return emptyList()
                val covers = listOf("originCover", "cover", "dynamicCover").mapNotNull {
                    video.optString(it).takeIf { value -> value.startsWith("https://") }
                }.distinct()
                return if (covers.isNotEmpty()) listOf(
                    ImageCandidate(
                        "tiktok-$itemId-cover",
                        covers.first(),
                        video.optInt("width").takeIf { it > 0 },
                        video.optInt("height").takeIf { it > 0 },
                        "動画のサムネイル",
                        covers.drop(1),
                    ),
                ) else emptyList()
            }
            return buildList {
                for (index in 0 until images.length()) {
                    val image = images.optJSONObject(index) ?: continue
                    val list = image.optJSONObject("imageURL")?.optJSONArray("urlList") ?: continue
                    val urls = (0 until list.length()).map { list.optString(it) }.filter { value ->
                        val uri = runCatching { URI(value) }.getOrNull()
                        uri?.scheme == "https" && !uri.host.isNullOrBlank() && uri.userInfo == null
                    }.distinct()
                    if (urls.isEmpty()) continue
                    add(
                        ImageCandidate(
                            "tiktok-$itemId-${index + 1}",
                            urls.first(),
                            image.optInt("imageWidth").takeIf { it > 0 },
                            image.optInt("imageHeight").takeIf { it > 0 },
                            "画像 ${index + 1}",
                            urls.drop(1),
                        ),
                    )
                }
            }
        }

        internal fun parseTwitter(json: JSONObject): List<ImageCandidate> {
            val media = json.optJSONArray("mediaDetails")
            val urls = buildList {
                if (media != null) for (index in 0 until media.length()) {
                    val item = media.optJSONObject(index) ?: continue
                    val type = item.optString("type")
                    if (type !in setOf("photo", "video", "animated_gif")) continue
                    val size = item.optJSONObject("original_info")
                    val raw = item.optString("media_url_https")
                    if (raw.isNotBlank()) add(candidate(originalTwitterImage(raw), if (type == "photo") "画像 ${index + 1}" else "動画のサムネイル ${index + 1}", size?.optInt("width"), size?.optInt("height")))
                }
                if (isEmpty()) {
                    val photos = json.optJSONArray("photos")
                    if (photos != null) for (index in 0 until photos.length()) {
                        val item = photos.optJSONObject(index) ?: continue
                        val raw = item.optString("url")
                        if (raw.isNotBlank()) add(candidate(originalTwitterImage(raw), "画像 ${index + 1}", item.optInt("width"), item.optInt("height")))
                    }
                }
            }
            return urls.distinctBy { it.url }
        }

        private fun originalTwitterImage(raw: String): String {
            val uri = URI(raw)
            return if (uri.host == "pbs.twimg.com" && uri.path.startsWith("/media/")) {
                val format = uri.path.substringAfterLast('.', "jpg")
                "https://pbs.twimg.com${uri.path.substringBeforeLast('.')}?format=$format&name=orig"
            } else raw
        }

        internal fun parseHtml(html: String, pageUrl: String): List<ImageCandidate> {
            val document = Jsoup.parse(html, pageUrl)
            val images = linkedMapOf<String, ImageCandidate>()
            fun add(raw: String, label: String) {
                val resolved = runCatching { URI(pageUrl).resolve(raw).toString() }.getOrNull() ?: return
                val uri = runCatching { URI(resolved) }.getOrNull() ?: return
                if (uri.scheme !in setOf("http", "https") || uri.host == null || uri.userInfo != null) return
                images.putIfAbsent(resolved, candidate(resolved, label.ifBlank { "画像 ${images.size + 1}" }))
            }
            // 動画ページは本文の画像やロゴより、動画の表紙画像を優先する。
            if (document.select("video, meta[property=og:video], meta[property=og:video:url], meta[property=og:video:secure_url]").isNotEmpty() ||
                document.select("meta[property=og:type]").any { it.attr("content").startsWith("video") }) {
                for (element in document.select("video[poster]")) add(element.attr("poster"), "動画のサムネイル")
                for (element in document.select("meta[property=og:image], meta[name=twitter:image]")) {
                    add(element.attr("content"), "動画のサムネイル")
                }
                if (images.isNotEmpty()) return images.values.toList()
            }
            for (element in document.select("img")) {
                val sourceSet = element.attr("data-srcset").ifBlank { element.attr("srcset") }
                val largest = sourceSet.split(',').map { it.trim().split(Regex("\\s+")) }
                    .filter { it.firstOrNull()?.isNotBlank() == true }
                    .maxByOrNull { it.getOrNull(1)?.dropLast(1)?.toDoubleOrNull() ?: 0.0 }?.firstOrNull()
                val raw = largest ?: element.attr("data-src").ifBlank { element.attr("src") }
                if (raw.isNotBlank()) add(raw, element.attr("alt"))
            }
            for (element in document.select("meta[property=og:image], meta[name=twitter:image]")) {
                if (element.attr("content").isNotBlank()) add(element.attr("content"), "ページの画像")
            }
            return images.values.toList()
        }

        private fun candidate(url: String, label: String, width: Int? = null, height: Int? = null) =
            ImageCandidate(url, url, width?.takeIf { it > 0 }, height?.takeIf { it > 0 }, label)
    }
}
