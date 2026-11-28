package jp.essential.app.feature.fastedit

/** 写真の長押し比較を使える画面状態か判定する。 */
internal fun photoBeforeAfterPressEnabled(
    isViewMode: Boolean,
    isBusy: Boolean,
    hasSource: Boolean,
    isPreviewCurrent: Boolean,
    isPinnedComparison: Boolean,
    hasOverlay: Boolean
): Boolean = isViewMode && !isBusy && hasSource && isPreviewCurrent && !isPinnedComparison && !hasOverlay

/** 固定比較と一時比較を同じ表示条件へまとめる。 */
internal fun photoBeforeAfterShowsOriginal(isPinnedComparison: Boolean, isHeld: Boolean): Boolean =
    isPinnedComparison || isHeld
