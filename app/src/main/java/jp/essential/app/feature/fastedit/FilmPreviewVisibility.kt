package jp.essential.app.feature.fastedit

/** 初回の透明準備だけを描画対象に残し、表示済み映像の非表示化では古い画素を露出させない。 */
internal class FilmPreviewVisibility {
    private var hasBeenVisible=false
    fun carrierAlpha(alpha:Float):Float {
        require(alpha.isFinite() && alpha in 0f..1f)
        if(alpha>0f)hasBeenVisible=true
        return if(alpha==0f && !hasBeenVisible)1f else alpha
    }
}
