package jp.essential.app.feature.fastedit

import java.util.Locale

/** シャドウ・中間調・ハイライトが動かせる輝度幅。書き出しとプレビューで同じ値を使う。 */
internal const val FILM_SHADOWS_MAX_LUMA = 64f
internal const val FILM_MIDTONES_MAX_LUMA = 32f
internal const val FILM_HIGHLIGHTS_MAX_LUMA = 64f

/** SDR limited-rangeの中間輝度を支点に明るさ・コントラストを掛け、輝度帯ごとの補正を足して8bit範囲へ収める。 */
internal fun filmAdjustedLuma(luma:Float,brightness:Float,contrast:Float,shadows:Float=0f,midtones:Float=0f,highlights:Float=0f):Float {
    require(listOf(luma,brightness,contrast,shadows,midtones,highlights).all { it.isFinite() })
    val base=((luma-125.5f)*contrast+125.5f+brightness*255f).coerceIn(0f,255f)
    if(shadows==0f && midtones==0f && highlights==0f) return base
    val t=base/255f
    val adjusted=base+shadows*FILM_SHADOWS_MAX_LUMA*(1f-t)*(1f-t)+
        highlights*FILM_HIGHLIGHTS_MAX_LUMA*t*t+
        midtones*FILM_MIDTONES_MAX_LUMA*4f*t*(1f-t)
    return adjusted.coerceIn(0f,255f)
}

private fun filmNumber(value:Float)=String.format(Locale.US,"%.4f",value)

/**
 * FFmpegのlutyuvで`filmAdjustedLuma`と同じ輝度補正を行う式を返す。
 * 中間結果を`st`/`ld`へ置き、帯ごとの重みを1回だけ計算する。
 */
internal fun filmLumaExpression(settings:FastEditSettings):String {
    val luma=if(settings.contrast==1f)"val" else "(val-125.5)*${filmNumber(settings.contrast)}+125.5"
    val base="$luma+${filmNumber(settings.brightness*255f)}"
    if(settings.shadows==0f && settings.midtones==0f && settings.highlights==0f) return base
    val shadows=filmNumber(settings.shadows*FILM_SHADOWS_MAX_LUMA)
    val midtones=filmNumber(settings.midtones*FILM_MIDTONES_MAX_LUMA)
    val highlights=filmNumber(settings.highlights*FILM_HIGHLIGHTS_MAX_LUMA)
    return "clip(st(0,clip($base,0,255))"+
        "+$shadows*(1-ld(0)/255)*(1-ld(0)/255)"+
        "+$highlights*(ld(0)/255)*(ld(0)/255)"+
        "+$midtones*4*(ld(0)/255)*(1-ld(0)/255),0,255)"
}
