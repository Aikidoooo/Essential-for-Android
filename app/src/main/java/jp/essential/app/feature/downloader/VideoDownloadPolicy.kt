package jp.essential.app.feature.downloader

import java.net.URI

internal object VideoDownloadPolicy {
    // TikTokのyt-dlp抽出でウォーターマーク付き(download_addr / download / watermarked)を除外する。
    private const val TIKTOK_NO_WATERMARK_FILTER = "[format_id!*=download][format_note!*=?watermark]"

    fun isTwitter(url: String): Boolean {
        val host = runCatching { URI(url).host?.lowercase() }.getOrNull() ?: return false
        return host == "x.com" || host.endsWith(".x.com") || host == "twitter.com" || host.endsWith(".twitter.com")
    }

    fun format(selection: DownloaderSelection, separateFiles: Boolean): String {
        val limits = "[height<=?${selection.videoResolution.maxHeight}][fps<=?${selection.frameRate.maxFps}]"
        val wmFilter = if (isTikTok(selection.url)) TIKTOK_NO_WATERMARK_FILTER else ""
        val video = "bv$limits"
        val audio = "ba"
        val preferred = if (selection.videoFormat == VideoFormat.Mp4) "[ext=mp4]" else ""
        // CDNが単一MP4を返せるサイトでは、音声付きファイルを優先して結合失敗を減らす。
        val combinedPreferred = "b$limits$preferred$wmFilter"
        val combinedFallback = "b$limits$wmFilter"
        val videoPreferred = "$video$preferred$wmFilter"
        val videoFallback = "$video$wmFilter"
        val audioSelector = if (isTikTok(selection.url)) "$audio[format_id!*=download]" else audio
        val separatePair = if (isDirectMp4Site(selection.url)) {
            "$combinedPreferred/$videoPreferred,$audioSelector"
        } else {
            "($videoPreferred,$audioSelector)"
        }
        val fallbackSeparatePair = if (isDirectMp4Site(selection.url)) {
            "$combinedFallback/$videoFallback,$audioSelector"
        } else {
            "($videoFallback,$audioSelector)"
        }
        val pair = if (separateFiles) separatePair else "$videoPreferred+$audioSelector"
        val fallbackPair = if (separateFiles) fallbackSeparatePair else "$videoFallback+$audioSelector"
        val general = "$pair/$combinedPreferred/$fallbackPair/$combinedFallback/$videoFallback"
        // Xの分割HLSより、映像と音声が同じ時間軸の直接配信MP4を優先する。
        return if (isTwitter(selection.url)) {
            "b$limits[ext=mp4][protocol=https]/$video[ext=mp4][protocol=https]/$general"
        } else {
            general
        }
    }

    /** 解像度とフレームレートの優先順位を保ったまま、同一帯域でH.264 (AVC) を最優先に選択するソート指定を返す。 */
    fun formatSort(): String = "vcodec:h264"

    fun audioFormat(url: String): String =
        if (isTikTok(url)) {
            "bestaudio[format_id!*=download][format_note!*=?watermark]/best[format_id!*=download][format_note!*=?watermark]/bestaudio/best"
        } else {
            "bestaudio/best"
        }

    private fun isDirectMp4Site(url: String): Boolean = isTikTok(url) || InstagramRequestPolicy.isInstagramUrl(url)

    internal fun isTikTok(url: String): Boolean {
        val host = runCatching { URI(url).host?.lowercase() }.getOrNull() ?: return false
        return host == "tiktok.com" || host.endsWith(".tiktok.com")
    }
}
