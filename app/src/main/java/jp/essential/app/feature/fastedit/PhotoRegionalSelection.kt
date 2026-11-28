package jp.essential.app.feature.fastedit

/** 補正の共通境界を確定する。マスクのない矩形は旧画素中心判定を維持し、両方nullなら独立AIを使う。 */
internal fun PhotoDocument.capturePhotoRegionalSelection()=copy(regionalCaptured=true,
    regionalMask=selectionMask,regionalRectangle=selection.takeIf { selectionMask==null })

/** 一般選択が変わる直前に、旧保存の確定済み被写体／背景補正を固定する。 */
internal fun PhotoDocument.preservePhotoRegionalFrom(previous:PhotoDocument):PhotoDocument {
    val hasRegional=previous.subject!=PhotoAdjustments() || previous.background!=PhotoAdjustments()
    if(regionalCaptured || previous.regionalCaptured || !hasRegional ||
        selection==previous.selection && selectionMask==previous.selectionMask)return this
    return copy(regionalCaptured=true,regionalMask=previous.selectionMask,
        regionalRectangle=previous.selection.takeIf { previous.selectionMask==null })
}

/** 背景除去と補正はそれぞれの確定領域を保ち、選択だけを変更する。 */
internal fun PhotoDocument.preservePhotoEditRegionsFrom(previous:PhotoDocument):PhotoDocument {
    val preserved = preservePhotoCutoutFrom(previous).preservePhotoRegionalFrom(previous)
    if (backgroundBlur.amount <= 0f || backgroundBlurSubjectMask != null || backgroundBlurFallbackMask != null ||
        previous.backgroundBlur.amount <= 0f || previous.backgroundBlurSubjectMask != null ||
        selection == previous.selection && selectionMask == previous.selectionMask) return preserved

    // 旧形式では共通AIマスクが優先されるため、選択由来の次点だけを固定する。
    val previousFallback = previous.backgroundBlurFallbackMask ?: previous.selectionMask ?:
        (if (previous.regionalCaptured) previous.regionalMask ?: previous.regionalRectangle?.let(::PhotoLayerMask)
        else previous.selection?.let(::PhotoLayerMask))
    return preserved.copy(backgroundBlurFallbackMask = previousFallback)
}

/** 現在選択があれば補正領域に指定し、選択解除後の再編集では確定済みの領域を使う。 */
internal fun PhotoDocument.withPhotoRegionalAdjustments(target:PhotoTarget,value:PhotoAdjustments)=
    (if(target==PhotoTarget.All || regionalCaptured && selectionMask==null && selection==null)this
    else capturePhotoRegionalSelection()).withAdjustments(target,value)
