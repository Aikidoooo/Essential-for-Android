package jp.essential.app.feature.fastedit

/** 元画像のRGBから求めた輝度指標で範囲を絞り、両端を滑らかにつなぐ。 */
internal data class PhotoMaskLuminance(val lower:Float=0f,val upper:Float=1f,val smoothness:Float=.05f) {
    init { require(listOf(lower,upper,smoothness).all { it.isFinite() } && lower in 0f..1f && upper in lower..1f && smoothness in 0f.. .5f) }
    fun coverage(value:Float):Float {
        if(smoothness==0f)return if(value in lower..upper)1f else 0f
        fun smooth(t:Float)=t.coerceIn(0f,1f).let { it*it*(3-2*it) }
        return smooth((value-lower+smoothness)/smoothness)*smooth((upper+smoothness-value)/smoothness)
    }
}

/** 8bitの符号化RGBを用いる独立した輝度指標で、RAW現像の測光値ではない。 */
internal fun photoMaskLuminanceValue(color:Int)=((color ushr 16 and 255)*.2126f+(color ushr 8 and 255)*.7152f+(color and 255)*.0722f)/255f
