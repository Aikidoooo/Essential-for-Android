package jp.essential.app.feature.fastedit

/** 動画と音声の補間式を共用し、表示と書き出しの途中位置を一致させる。 */
internal enum class FilmKeyframeCurve {
    Linear, Smooth, Hold, EaseIn, EaseOut;
    fun weight(progress:Double):Double {
        val value=progress.coerceIn(0.0,1.0)
        return when(this) {
            Linear->value
            Smooth->value*value*(3-2*value)
            EaseIn->value*value
            EaseOut->value*(2-value)
            Hold->if(value<1)0.0 else 1.0
        }
    }
    fun expression(progress:String):String=when(this) {
        Linear->progress
        Smooth->"($progress*$progress*(3-2*$progress))"
        EaseIn->"($progress*$progress)"
        EaseOut->"($progress*(2-$progress))"
        Hold->"0"
    }
}
