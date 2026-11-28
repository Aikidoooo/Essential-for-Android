package jp.essential.app.feature.fastedit

import android.content.Context
import android.content.Intent
import android.net.Uri
import jp.essential.app.feature.files.MediaFileEngine
import jp.essential.app.feature.files.ReferencedFile
import jp.essential.app.feature.files.ReferencedMediaType
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** 選択画像の読み取り権限を保持し、保存前の編集でも素材を参照できるようにする。 */
internal fun retainPickedPhotoReadAccess(context: Context, uri: Uri) {
    if (uri.scheme != "content") return
    try {
        context.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
    } catch (_: SecurityException) {
        // 永続権限を渡さないproviderでは、選択時の一時権限を使ってProject保存まで読み取る。
    } catch (_: IllegalArgumentException) {
        // 永続権限に対応しないproviderでも、選択時の一時権限で読み取る。
    }
}

/** 写真を1枚だけレイヤーとして追加し、選択キャンセルでは文書を変更しない。 */
internal suspend fun appendPickedPhotoLayer(
    document: PhotoDocument,
    uri: Uri?,
    inspect: (Uri) -> ReferencedFile,
): PhotoDocument {
    if (uri == null) return document
    require(document.imageLayers.size < 8) { "画像レイヤーは8件までです" }
    val imported = withContext(Dispatchers.IO) { inspect(uri) }
    require(imported.type == ReferencedMediaType.Image) { "画像だけを追加できます" }
    return document.appendImage(PhotoImageLayer(imported))
}

internal suspend fun appendPickedPhotoLayer(
    context: Context,
    document: PhotoDocument,
    uri: Uri?,
): PhotoDocument = appendPickedPhotoLayer(document, uri) { selected ->
    MediaFileEngine(context.applicationContext).inspect(selected)
}
