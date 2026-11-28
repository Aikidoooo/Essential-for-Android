package jp.essential.app.feature.fastedit

/** 共有シートへ渡すMIMEと、一時ファイル名の接頭辞。 */
internal data class PhotoShareTarget(val mimeType: String, val fileNamePrefix: String)

/** 書き出し形式とアニメーション有無から、共有先へ伝える種別を決める。 */
internal fun photoShareTarget(format: PhotoExportFormat, animate: Boolean): PhotoShareTarget =
    if (animate) PhotoShareTarget("video/mp4", "PhotoReplay")
    else PhotoShareTarget(format.mimeType, "PhotoEdit")
