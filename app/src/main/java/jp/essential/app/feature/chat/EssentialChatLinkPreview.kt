package jp.essential.app.feature.chat

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.jsoup.Jsoup
import java.net.HttpURLConnection
import java.net.InetAddress
import java.net.URI
import java.net.URL
import java.util.Collections

/**
 * チャット本文の URL 抽出および安全な OG リンクプレビュー取得ヘルパー。
 * - E2EE 維持: プレビュー取得は Essential Chat サーバーを経由せず端末から公開 URL へのみ直接行う。
 * - SSRF 防止: `http`/`https` かつパブリックなホスト/IP のみを許可し、Cookie/トークンは送らない。
 * - 省電力: メモリ LRU キャッシュ＋失敗負キャッシュで同一 URL の再取得を行わない。
 */
internal object EssentialChatLinkPreview {
    private const val MAX_META_CACHE = 48
    private const val MAX_BITMAP_CACHE = 16
    private const val MAX_THUMB_EDGE_PX = 720
    private const val MAX_IMAGE_BYTES = 2 * 1024 * 1024
    private const val CONNECT_TIMEOUT_MS = 5_000
    private const val READ_TIMEOUT_MS = 5_000

    val urlRegex = Regex("""https?://[^\s<>"]+""", RegexOption.IGNORE_CASE)
    private val youtubeIdRegex = Regex(
        """(?:youtu\.be/|youtube\.com/(?:watch\?(?:.*&)?v=|shorts/|embed/|live/))([A-Za-z0-9_-]{11})""",
        RegexOption.IGNORE_CASE,
    )

    data class PreviewData(
        val url: String,
        val title: String,
        val description: String,
        val imageUrl: String?,
        val domain: String,
        val isYouTube: Boolean,
    )

    private val metaCache = Collections.synchronizedMap(
        object : LinkedHashMap<String, PreviewData?>(32, 0.75f, true) {
            override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, PreviewData?>?): Boolean =
                size > MAX_META_CACHE
        },
    )

    private val bitmapCache = Collections.synchronizedMap(
        object : LinkedHashMap<String, Bitmap?>(16, 0.75f, true) {
            override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Bitmap?>?): Boolean =
                size > MAX_BITMAP_CACHE
        },
    )

    fun extractFirstUrl(text: String): String? =
        urlRegex.find(text)?.value?.trimEnd('.', ',', ')', ']', '。', '、', '！', '？')

    fun extractYouTubeId(url: String): String? =
        youtubeIdRegex.find(url)?.groupValues?.getOrNull(1)

    fun isSafePublicHttpUrl(rawUrl: String): Boolean {
        val uri = runCatching { URI(rawUrl) }.getOrNull() ?: return false
        val scheme = uri.scheme?.lowercase() ?: return false
        if (scheme != "http" && scheme != "https") return false
        if (uri.rawUserInfo != null) return false
        val host = uri.host?.lowercase() ?: return false
        if (host.isBlank() || host == "localhost" || host.endsWith(".local") || host.endsWith(".invalid")) {
            return false
        }
        val port = uri.port
        if (port != -1 && port != 80 && port != 443) return false
        return runCatching {
            val addrs = InetAddress.getAllByName(host)
            addrs.isNotEmpty() && addrs.none {
                it.isAnyLocalAddress ||
                    it.isLoopbackAddress ||
                    it.isLinkLocalAddress ||
                    it.isSiteLocalAddress ||
                    it.isMulticastAddress
            }
        }.getOrDefault(false)
    }

    suspend fun fetchPreview(rawUrl: String): PreviewData? {
        synchronized(metaCache) {
            if (metaCache.containsKey(rawUrl)) return metaCache[rawUrl]
        }
        return withContext(Dispatchers.IO) {
            if (!isSafePublicHttpUrl(rawUrl)) {
                metaCache[rawUrl] = null
                return@withContext null
            }
            val ytId = extractYouTubeId(rawUrl)
            val fallbackThumb = ytId?.let { "https://i.ytimg.com/vi/$it/hqdefault.jpg" }
            val domain = runCatching { URI(rawUrl).host.orEmpty().removePrefix("www.") }.getOrDefault("")
            val parsed = runCatching {
                val doc = Jsoup.connect(rawUrl)
                    .userAgent("Mozilla/5.0 (Linux; Android 15) EssentialChat/1.0")
                    .timeout(CONNECT_TIMEOUT_MS)
                    .maxBodySize(512 * 1024)
                    .followRedirects(true)
                    .ignoreContentType(false)
                    .get()
                val title = doc.selectFirst("meta[property=og:title]")?.attr("content")?.trim()
                    ?.takeIf { it.isNotEmpty() }
                    ?: doc.selectFirst("meta[name=twitter:title]")?.attr("content")?.trim()
                        ?.takeIf { it.isNotEmpty() }
                    ?: doc.title().trim()
                val desc = doc.selectFirst("meta[property=og:description]")?.attr("content")?.trim()
                    ?.takeIf { it.isNotEmpty() }
                    ?: doc.selectFirst("meta[name=twitter:description]")?.attr("content")?.trim()
                        ?.takeIf { it.isNotEmpty() }
                    ?: doc.selectFirst("meta[name=description]")?.attr("content")?.trim()
                        .orEmpty()
                val rawImg = doc.selectFirst("meta[property=og:image]")?.attr("abs:content")?.trim()
                    ?.takeIf { it.isNotEmpty() }
                    ?: doc.selectFirst("meta[name=twitter:image]")?.attr("abs:content")?.trim()
                        ?.takeIf { it.isNotEmpty() }
                    ?: fallbackThumb
                val safeImg = rawImg?.takeIf { it.startsWith("https://", ignoreCase = true) }
                if (title.isBlank() && safeImg == null) null else PreviewData(
                    url = rawUrl,
                    title = title.ifBlank { domain },
                    description = desc,
                    imageUrl = safeImg,
                    domain = domain,
                    isYouTube = ytId != null,
                )
            }.getOrElse {
                // HTML 取得に失敗しても YouTube なら軽量サムネイル＋ドメインで表示可能にする。
                if (ytId != null) {
                    PreviewData(
                        url = rawUrl,
                        title = "YouTube",
                        description = rawUrl,
                        imageUrl = fallbackThumb,
                        domain = "youtu.be",
                        isYouTube = true,
                    )
                } else null
            }
            metaCache[rawUrl] = parsed
            parsed
        }
    }

    suspend fun fetchThumbnail(imageUrl: String): Bitmap? {
        synchronized(bitmapCache) {
            if (bitmapCache.containsKey(imageUrl)) return bitmapCache[imageUrl]
        }
        return withContext(Dispatchers.IO) {
            if (!isSafePublicHttpUrl(imageUrl)) {
                bitmapCache[imageUrl] = null
                return@withContext null
            }
            val bitmap = runCatching {
                val conn = (URL(imageUrl).openConnection() as HttpURLConnection).apply {
                    requestMethod = "GET"
                    connectTimeout = CONNECT_TIMEOUT_MS
                    readTimeout = READ_TIMEOUT_MS
                    instanceFollowRedirects = true
                    useCaches = true
                }
                try {
                    if (conn.responseCode !in 200..299) return@runCatching null
                    val ct = conn.contentType?.lowercase().orEmpty()
                    if (ct.isNotEmpty() && !ct.startsWith("image/")) return@runCatching null
                    val bytes = conn.inputStream.use { input ->
                        val out = java.io.ByteArrayOutputStream()
                        val buf = ByteArray(8192)
                        var total = 0
                        while (true) {
                            val r = input.read(buf)
                            if (r <= 0) break
                            total += r
                            if (total > MAX_IMAGE_BYTES) return@use null
                            out.write(buf, 0, r)
                        }
                        out.toByteArray()
                    } ?: return@runCatching null
                    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                    BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
                    if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return@runCatching null
                    var sample = 1
                    while (maxOf(bounds.outWidth, bounds.outHeight) / sample > MAX_THUMB_EDGE_PX) {
                        sample *= 2
                    }
                    BitmapFactory.decodeByteArray(bytes, 0, bytes.size, BitmapFactory.Options().apply { inSampleSize = sample })
                } finally {
                    conn.disconnect()
                }
            }.getOrNull()
            bitmapCache[imageUrl] = bitmap
            bitmap
        }
    }
}
