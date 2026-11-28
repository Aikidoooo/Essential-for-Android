package jp.essential.app.feature.fastedit

/** 検索用のProjectサマリー情報（LR-HELP-LIBRARY-SEARCH-050 / 054）。 */
internal data class PhotoLibrarySearchItem(
    val entry: EditorProjectEntry,
    val rating: Int = 0,
    val reviewFlag: PhotoReviewFlag = PhotoReviewFlag.Unflagged,
    val metadata: PhotoMetadata? = null,
)

/** 保存済みProjectを名前・種類・評価・フラグ・メタデータ・位置情報で絞り込み、並べ替えるライブラリ検索。 */
internal object PhotoLibrarySearch {
    enum class Sort { Newest, Oldest, Name, Rating }

    private enum class Field(val key: String, val label: String) {
        Name("name", "名前"),
        Title("title", "タイトル"),
        Caption("caption", "説明"),
        Location("location", "地名"),
        Keyword("keyword", "キーワード");

        fun values(item: PhotoLibrarySearchItem): List<String> = when (this) {
            Name -> listOf(item.entry.name)
            Title -> listOfNotNull(item.metadata?.title)
            Caption -> listOfNotNull(item.metadata?.caption)
            Location -> listOfNotNull(item.metadata?.locationName)
            Keyword -> item.metadata?.keywords.orEmpty()
        }
    }

    private fun fieldFor(query: String): Field? {
        val prefix = query.substringBefore(':').trim()
        return Field.entries.find { it.key.equals(prefix, ignoreCase = true) || it.label == prefix }
    }

    val fieldLabels: List<String> = Field.entries.map { it.label }

    fun suggestions(items: List<PhotoLibrarySearchItem>, query: String): List<String> {
        if (':' !in query) return emptyList()
        val field = fieldFor(query) ?: return emptyList()
        val value = query.substringAfter(':').trim()
        val prefix = query.substringBefore(':').trim()
        return items.asSequence()
            .flatMap { field.values(it).asSequence() }
            .filter { it.isNotBlank() && it.startsWith(value, ignoreCase = true) && !it.equals(value, ignoreCase = true) }
            .map { "$prefix:$it" }
            .filter { it.length <= 80 }
            .distinct()
            .sortedWith(String.CASE_INSENSITIVE_ORDER)
            .take(4)
            .toList()
    }

    fun filter(entries: List<EditorProjectEntry>, query: String, kind: String? = "photo",
               sort: Sort = Sort.Newest, limit: Int = 50): List<EditorProjectEntry> {
        val needle = query.trim()
        val matched = entries.asSequence()
            .filter { kind == null || it.kind == kind }
            .filter { needle.isEmpty() || it.name.contains(needle, ignoreCase = true) }
        val sorted = when (sort) {
            Sort.Newest -> matched.sortedByDescending { it.modified }
            Sort.Oldest -> matched.sortedBy { it.modified }
            Sort.Name -> matched.sortedWith(compareBy(String.CASE_INSENSITIVE_ORDER) { it.name })
            Sort.Rating -> matched.sortedByDescending { it.modified }
        }
        return sorted.take(limit.coerceIn(1, 200)).toList()
    }

    /** 名前・タイトル・説明・キーワード・地名・評価・フラグ・期間で絞り込む。 */
    fun filterDetailed(
        items: List<PhotoLibrarySearchItem>,
        query: String = "",
        kind: String? = "photo",
        minimumRating: Int = 0,
        flag: PhotoReviewFlag? = null,
        modifiedAfter: Long? = null,
        modifiedBefore: Long? = null,
        sort: Sort = Sort.Newest,
        limit: Int = 50,
    ): List<PhotoLibrarySearchItem> {
        val field = if (':' in query) fieldFor(query) else null
        val needle = if (field == null) query.trim() else query.substringAfter(':').trim()
        val matched = items.asSequence()
            .filter { kind == null || it.entry.kind == kind }
            .filter { it.rating >= minimumRating }
            .filter { flag == null || it.reviewFlag == flag }
            .filter { modifiedAfter == null || it.entry.modified >= modifiedAfter }
            .filter { modifiedBefore == null || it.entry.modified <= modifiedBefore }
            .filter { item ->
                if (field != null) field.values(item).any { it.isNotBlank() && it.contains(needle, ignoreCase = true) }
                else if (needle.isEmpty()) true
                else {
                    val m = item.metadata
                    item.entry.name.contains(needle, ignoreCase = true) ||
                        (m != null && (
                            m.title.contains(needle, ignoreCase = true) ||
                                m.caption.contains(needle, ignoreCase = true) ||
                                m.locationName.contains(needle, ignoreCase = true) ||
                                m.keywords.any { kw -> kw.contains(needle, ignoreCase = true) }
                            ))
                }
            }
        val sorted = when (sort) {
            Sort.Newest -> matched.sortedByDescending { it.entry.modified }
            Sort.Oldest -> matched.sortedBy { it.entry.modified }
            Sort.Name -> matched.sortedWith(compareBy(String.CASE_INSENSITIVE_ORDER) { it.entry.name })
            Sort.Rating -> matched.sortedWith(compareByDescending<PhotoLibrarySearchItem> { it.rating }.thenByDescending { it.entry.modified })
        }
        return sorted.take(limit.coerceIn(1, 200)).toList()
    }
}
