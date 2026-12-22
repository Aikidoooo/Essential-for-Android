package jp.essential.app.feature.downloader

import java.net.URI
import org.json.JSONArray
import org.json.JSONObject
import org.jsoup.Jsoup

internal object InstagramImageParser {
    private val srcsetPattern = Regex("([^,\\s]+)\\s+(\\d+)w")
    private val cropParamPattern = Regex("[?&]stp=[^&]*c\\d+(?:\\.\\d+)+a_")
    private val sidecarFlagPattern = Regex("\"isSidecar\"\\s*:\\s*true")

    fun parse(html: String, code: String): List<ImageCandidate> {
        var result = emptyList<ImageCandidate>()
        var isSidecarDeclared = false
        val document = Jsoup.parse(html)
        // 埋め込みJSONのラッパーだけを探索し、対象投稿と一致したデータを採用する。
        fun visit(value: Any?, depth: Int) {
            if (depth > 48) return
            when (value) {
                is JSONObject -> {
                    if (value.optBoolean("isSidecar")) {
                        isSidecarDeclared = true
                    }
                    if ((value.optString("shortcode") == code || value.optString("code") == code) &&
                        (value.has("display_url") ||
                            value.has("edge_sidecar_to_children") ||
                            value.has("carousel_media") ||
                            value.has("image_versions2"))) {
                        val photos = photos(value)
                        if (photos.size > result.size) result = photos
                    }
                    for (key in value.keys()) {
                        val child = value.opt(key)
                        if (key == "contextJSON" && child is String) {
                            visit(runCatching { JSONObject(child) }.getOrNull(), depth + 1)
                        } else visit(child, depth + 1)
                    }
                }
                is JSONArray -> for (index in 0 until value.length()) visit(value.opt(index), depth + 1)
            }
        }
        for (script in document.select("script")) {
            val data = script.data()
            if (script.attr("type") == "application/json") {
                visit(runCatching { JSONObject(data) }.getOrNull(), 0)
            }
            if (sidecarFlagPattern.containsMatchIn(data)) {
                isSidecarDeclared = true
            }
            // JavaScriptは実行せず、ServerJS内のJSON文字列だけを安全に復号する。
            for (match in Regex("\"contextJSON\"\\s*:\\s*(\"(?:\\\\.|[^\"\\\\])*\")").findAll(data)) {
                val context = runCatching {
                    JSONObject(JSONObject("{\"value\":${match.groupValues[1]}}").getString("value"))
                }.getOrNull()
                visit(context, 0)
            }
        }
        if (result.isNotEmpty()) return result
        // 単一写真投稿で contextJSON が null になった場合のみ、埋め込み本体の高解像度画像を採用する。
        // カルーセル（isSidecar=true / GraphSidecar）欠落時は表紙だけを全件として返さない。
        if (isSidecarDeclared) return emptyList()
        return parseEmbeddedSingleMedia(document, code)
    }

    /** embed/captioned の DOM 本体から、対象投稿に一致する単一メディアの高解像度URLを抽出する。 */
    private fun parseEmbeddedSingleMedia(document: org.jsoup.nodes.Document, code: String): List<ImageCandidate> {
        val embedRoot = document.selectFirst("div.Embed") ?: return emptyList()
        val mediaType = embedRoot.attr("data-media-type")
        if (mediaType == "GraphSidecar") return emptyList()
        val permalink = embedRoot.attr("data-permalink")
        val mediaLink = embedRoot.selectFirst("a.EmbeddedMedia")?.attr("href").orEmpty()
        val targetPathMatch = listOf(permalink, mediaLink)
            .filter { it.isNotBlank() }
            .any { raw -> raw.contains("/$code/") || raw.endsWith("/$code") }
        if (!targetPathMatch) return emptyList()

        val imageElement = embedRoot.selectFirst("img.EmbeddedMediaImage") ?: return emptyList()
        val srcsetEntries = srcsetPattern.findAll(imageElement.attr("srcset"))
            .map { match -> match.groupValues[1] to (match.groupValues[2].toIntOrNull() ?: 0) }
            .filter { (raw, _) -> isSafeHttpsUrl(raw) }
            .toList()
        val srcUrl = imageElement.attr("src").takeIf(::isSafeHttpsUrl)

        // クロップ指定（stp=c...a_）を含まない原本・最大幅を優先する。
        val rankedUrls = buildList {
            srcsetEntries
                .filter { (url, _) -> !cropParamPattern.containsMatchIn(url) }
                .sortedByDescending { it.second }
                .forEach { add(it.first) }
            srcUrl?.let { add(it) }
            srcsetEntries
                .filter { (url, _) -> cropParamPattern.containsMatchIn(url) }
                .sortedByDescending { it.second }
                .forEach { add(it.first) }
        }.distinct()
        if (rankedUrls.isEmpty()) return emptyList()

        val width = srcsetEntries
            .filter { (url, _) -> !cropParamPattern.containsMatchIn(url) }
            .maxByOrNull { it.second }
            ?.second
            ?.takeIf { it > 0 }
        val isVideo = mediaType == "GraphVideo"
        val mediaId = embedRoot.attr("data-media-id").ifBlank { code }
        return listOf(
            ImageCandidate(
                id = "instagram-$mediaId",
                url = rankedUrls.first(),
                width = width,
                height = null,
                label = if (isVideo) "動画のサムネイル 1" else "画像 1",
                alternateUrls = rankedUrls.drop(1),
            ),
        )
    }

    private fun isSafeHttpsUrl(raw: String): Boolean = runCatching {
        val uri = URI(raw)
        uri.scheme == "https" && !uri.host.isNullOrBlank() && uri.userInfo == null
    }.getOrDefault(false)

    private fun photos(post: JSONObject): List<ImageCandidate> {
        val edges = post.optJSONObject("edge_sidecar_to_children")?.optJSONArray("edges")
        val carousel = post.optJSONArray("carousel_media")
        val nodes = when {
            edges != null -> (0 until edges.length()).mapNotNull {
                edges.optJSONObject(it)?.optJSONObject("node")
            }
            carousel != null && carousel.length() > 0 -> (0 until carousel.length()).mapNotNull {
                carousel.optJSONObject(it)
            }
            else -> {
                // 複数写真の本体が欠けた場合、表紙だけを全件取得済みとして返さない。
                if (post.optString("__typename") == "GraphSidecar") return emptyList()
                listOf(post)
            }
        }
        return nodes.mapIndexedNotNull { index, node ->
            val video = node.optBoolean("is_video") ||
                node.optString("__typename") == "GraphVideo" ||
                node.optInt("media_type") == 2
            val resources = node.optJSONArray("display_resources") ?: JSONArray()
            val variants = (0 until resources.length()).mapNotNull { resources.optJSONObject(it) }
                .sortedByDescending { it.optLong("config_width") * it.optLong("config_height") }
            val imageVersions = node.optJSONObject("image_versions2")?.optJSONArray("candidates") ?: JSONArray()
            val versionVariants = (0 until imageVersions.length()).mapNotNull { imageVersions.optJSONObject(it) }
                .sortedByDescending { it.optLong("width") * it.optLong("height") }
            val urls = (
                variants.map { it.optString("src") } +
                    versionVariants.map { it.optString("url") } +
                    node.optString("display_url")
                )
                .filter(::isSafeHttpsUrl)
                .distinct()
            if (urls.isEmpty()) error("Instagramの写真情報が不足しています。画像一覧を再読み込みしてください")
            val dimensions = node.optJSONObject("dimensions")
            val bestVersion = versionVariants.firstOrNull()
            val width = dimensions?.optInt("width")?.takeIf { it > 0 }
                ?: bestVersion?.optInt("width")?.takeIf { it > 0 }
                ?: node.optInt("original_width").takeIf { it > 0 }
            val height = dimensions?.optInt("height")?.takeIf { it > 0 }
                ?: bestVersion?.optInt("height")?.takeIf { it > 0 }
                ?: node.optInt("original_height").takeIf { it > 0 }
            ImageCandidate(
                "instagram-${node.optString("id", index.toString())}",
                urls.first(),
                width,
                height,
                if (video) "動画のサムネイル ${index + 1}" else "画像 ${index + 1}",
                urls.drop(1),
            )
        }.distinctBy { it.id }
    }
}
