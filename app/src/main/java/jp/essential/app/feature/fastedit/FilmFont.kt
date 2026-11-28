package jp.essential.app.feature.fastedit

/** システム書体は従来の3種を維持し、読み込みフォントは`custom:<32桁hex>`で参照する。 */
internal val FILM_SYSTEM_FONTS = setOf("sans-serif", "serif", "monospace")
internal const val FILM_CUSTOM_FONT_PREFIX = "custom:"
internal val FILM_CUSTOM_FONT_ID = Regex("[0-9a-f]{32}")

internal fun filmCustomFontKey(id: String): String {
    require(FILM_CUSTOM_FONT_ID.matches(id)) { "フォントIDを確認してください" }
    return FILM_CUSTOM_FONT_PREFIX + id
}

internal fun filmCustomFontId(font: String): String? =
    font.removePrefix(FILM_CUSTOM_FONT_PREFIX)
        .takeIf { font.startsWith(FILM_CUSTOM_FONT_PREFIX) && FILM_CUSTOM_FONT_ID.matches(it) }

internal fun isFilmSystemFont(font: String) = font in FILM_SYSTEM_FONTS

/** 書体名として保存できる値か。未知の文字列は描画時に標準書体へ落とす。 */
internal fun isFilmFontReference(font: String) = isFilmSystemFont(font) || filmCustomFontId(font) != null
