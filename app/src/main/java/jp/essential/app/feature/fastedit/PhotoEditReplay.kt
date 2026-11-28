package jp.essential.app.feature.fastedit

internal object PhotoEditReplay {
    const val MAX_STEPS = 6

    fun steps(document: PhotoDocument, undoHistory: List<PhotoDocument>): List<PhotoDocument> {
        val current = document.copy(versions = emptyList())
        val candidates = buildList {
            addAll(document.versions.sortedWith(compareBy<PhotoEditVersion> { it.createdAt }.thenBy { it.id }).map { it.snapshot })
            addAll(undoHistory)
        }.map { it.copy(versions = emptyList()) }
        val ordered = mutableListOf(PhotoDocument())
        candidates.forEach { state ->
            if (state != current && state !in ordered) ordered.add(state)
        }
        if (current != ordered.last() || ordered.size == 1 && current != PhotoDocument()) ordered.add(current)
        if (ordered.size <= MAX_STEPS) return ordered
        return List(MAX_STEPS) { index ->
            val sourceIndex = (index.toFloat() * (ordered.lastIndex) / (MAX_STEPS - 1)).toInt()
            ordered[sourceIndex]
        }.distinct()
    }
}
