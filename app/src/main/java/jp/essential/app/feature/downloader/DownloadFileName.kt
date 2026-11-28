package jp.essential.app.feature.downloader

/** 日本語を維持し、保存できない文字と先頭のドットを除去する。 */
internal object DownloadFileName {
    fun sanitize(name: String): String {
        val safe = name.replace(Regex("""[\p{Cc}\p{Cf}<>:"/\\|?*]"""), "_")
            .trim().trimStart('.', ' ')
        val extension = safe.substringAfterLast('.', "").takeIf { it.matches(Regex("[A-Za-z0-9]{1,8}")) }
        val suffix = extension?.let { ".$it" }.orEmpty()
        var base = if (suffix.isEmpty()) safe else safe.dropLast(suffix.length)
        // UTF-8のバイト上限を守り、拡張子とサロゲートペアを保持する。
        while ((base + suffix).toByteArray(Charsets.UTF_8).size > 220) {
            base = base.dropLast(if (base.last().isLowSurrogate() && base.length > 1) 2 else 1)
        }
        return base + suffix
    }
}
