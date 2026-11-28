package jp.essential.app.feature.fastedit

import android.net.Uri
import jp.essential.app.feature.files.ReferencedFile
import jp.essential.app.feature.files.ReferencedMediaType
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Homeの写真選択を新しいPhoto documentの素材へ変換する。 */
internal suspend fun resolvePickedPhotoForNewDocument(
    uri: Uri?,
    inspect: (Uri) -> ReferencedFile,
): ReferencedFile? {
    if (uri == null) return null
    val selected = withContext(Dispatchers.IO) { inspect(uri) }
    require(selected.type == ReferencedMediaType.Image) { "画像だけを新しいPhoto documentにできます" }
    return selected
}
