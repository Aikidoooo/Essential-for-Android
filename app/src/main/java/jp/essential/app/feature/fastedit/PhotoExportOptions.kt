package jp.essential.app.feature.fastedit

/**
 * 写真の書き出しフォーマット。
 */
internal enum class PhotoExportFormat(val extension: String, val mimeType: String, val label: String) {
    Png("png", "image/png", "PNG"),
    Jpeg("jpg", "image/jpeg", "JPG"),
    Tiff("tif", "image/tiff", "TIFF"),
    Avif("avif", "image/avif", "AVIF"),
    Psd("psd", "image/vnd.adobe.photoshop", "PSD"),
}

/**
 * TIFF 書き出し時の圧縮方式。
 */
internal enum class PhotoTiffCompression(val argument: String, val label: String) {
    PackBits("packbits", "PackBits"),
    Lzw("lzw", "LZW"),
    Deflate("deflate", "ZIP"),
    Uncompressed("raw", "なし"),
}

/**
 * 書き出しファイルへ埋め込むメタデータの範囲。
 */
internal enum class PhotoMetadataExport(val label: String) {
    All("すべて"),
    CopyrightOnly("著作権のみ"),
    None("なし"),
}

/**
 * 写真書き出しオプション。
 */
internal data class PhotoExportOptions(
    val format: PhotoExportFormat = PhotoExportFormat.Png,
    val quality: Int = 90,
    val watermark: PhotoExportWatermark? = null,
    val longSide: Int = 4096,
    val tiffCompression: PhotoTiffCompression = PhotoTiffCompression.PackBits,
    val tiffPreserveTransparency: Boolean = true,
    val customFileName: String? = null,
    val metadataExport: PhotoMetadataExport = PhotoMetadataExport.All,
    val graphicWatermark: PhotoGraphicWatermarkSettings? = null,
) {
    init {
        require(quality in QUALITY_RANGE) { "品質は10〜100で指定してください" }
        require(longSide in LONG_SIDE_RANGE) { "長辺は512〜4096pxで指定してください" }
    }

    companion object {
        val QUALITY_RANGE = 10..100
        val LONG_SIDE_RANGE = 512..4096
        val LONG_SIDE_PRESETS = listOf(1024, 2048, 4096)
    }

    // 既定の品質90では、従来のAVIFと同じCRF 20を使う。
    val avifCrf: Int get() = 65 - quality / 2

    /** カスタムファイル名を安全なベース名へ正規化し、フォーマットの拡張子を付与して返す。 */
    fun resolvedFileName(fallbackBaseName: String): String {
        val raw = customFileName?.trim().orEmpty()
        val sanitized = sanitizeBaseName(raw).removeSuffix(".${format.extension}").trim('.')
        val safeFallback = sanitizeBaseName(fallbackBaseName).ifBlank { "PhotoEdit" }
        val base = sanitized.ifBlank { safeFallback }
        return "$base.${format.extension}"
    }

    private fun sanitizeBaseName(input: String): String = input
        .replace(Regex("[\\\\/:*?\"<>|\\p{Cntrl}]"), "_")
        .replace("..", "_")
        .trim()
        .trim('.')
}
