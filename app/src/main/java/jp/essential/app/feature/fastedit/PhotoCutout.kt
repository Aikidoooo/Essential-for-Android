package jp.essential.app.feature.fastedit

/** 選択編集と背景除去の確定範囲を分ける。nullの確定マスクは保存済みのAIマスクを参照する。 */
internal fun PhotoDocument.capturePhotoCutout()=copy(removeBackground=true,cutoutCaptured=true,
    cutoutMask=selectionMask ?: selection?.let { PhotoLayerMask(it) },cutoutLegacyRectangle=selectionMask==null && selection!=null)

/** 旧保存の連動状態は、初めて選択を変更する直前の範囲で固定する。 */
internal fun PhotoDocument.preservePhotoCutoutFrom(previous:PhotoDocument):PhotoDocument {
    if(!removeBackground || !previous.removeBackground || cutoutCaptured || previous.cutoutCaptured ||
        selection==previous.selection && selectionMask==previous.selectionMask)return this
    return copy(cutoutCaptured=true,cutoutMask=previous.selectionMask ?: previous.selection?.let { PhotoLayerMask(it) },
        cutoutLegacyRectangle=previous.selectionMask==null && previous.selection!=null)
}
