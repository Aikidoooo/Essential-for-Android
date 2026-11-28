package jp.essential.app.feature.fastedit

/** Androidの単一画像共有（content:// URI）だけをPhoto Editへの受け渡し対象にする。 */
internal fun sharedPhotoUriFromIntent(action: String?, mimeType: String?, uri: String?): String? {
    if (action != "android.intent.action.SEND" || mimeType?.startsWith("image/") != true) return null
    val trimmed = uri?.trim()?.takeIf { it.isNotEmpty() } ?: return null
    // JVM単体テストのandroid.net.Uriスタブに依存せず、file://等を弾いてcontent:// + authorityのみ許可する。
    val schemeSeparator = trimmed.indexOf("://")
    if (schemeSeparator <= 0) return null
    if (!trimmed.substring(0, schemeSeparator).equals("content", ignoreCase = true)) return null
    val afterScheme = trimmed.substring(schemeSeparator + 3)
    val authorityEnd = afterScheme.indexOfAny(charArrayOf('/', '?', '#')).let { if (it < 0) afterScheme.length else it }
    if (afterScheme.substring(0, authorityEnd).isBlank()) return null
    return trimmed
}
