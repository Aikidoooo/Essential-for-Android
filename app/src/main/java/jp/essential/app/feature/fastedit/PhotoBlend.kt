package jp.essential.app.feature.fastedit

import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.math.sqrt

/** 非乗算済み色の合成式。新モードはOSの描画差を避け、調整レイヤーと画素合成で共用する。 */
internal fun photoBlendChannel(base:Float,source:Float,mode:PhotoBlendMode):Float = when(mode) {
    PhotoBlendMode.Normal -> source
    PhotoBlendMode.Dissolve -> source
    PhotoBlendMode.Multiply -> base*source
    PhotoBlendMode.Screen -> base+source-base*source
    PhotoBlendMode.Overlay -> if(base<=.5f)2*base*source else 1-2*(1-base)*(1-source)
    PhotoBlendMode.Darken -> minOf(base,source)
    PhotoBlendMode.Lighten -> maxOf(base,source)
    PhotoBlendMode.ColorBurn -> if(base>=1f)1f else if(source<=0f)0f else 1-minOf(1f,(1-base)/source)
    PhotoBlendMode.ColorDodge -> if(base<=0f)0f else if(source>=1f)1f else minOf(1f,base/(1-source))
    PhotoBlendMode.SoftLight -> if(source<=.5f)base-(1-2*source)*base*(1-base) else {
        val curve=if(base<=.25f)((16*base-12)*base+4)*base else sqrt(base)
        base+(2*source-1)*(curve-base)
    }
    PhotoBlendMode.HardLight -> if(source<=.5f)2*base*source else 1-2*(1-base)*(1-source)
    PhotoBlendMode.Difference -> abs(base-source)
    PhotoBlendMode.Exclusion -> base+source-2*base*source
    PhotoBlendMode.LinearBurn -> base+source-1
    PhotoBlendMode.LinearDodge -> base+source
    PhotoBlendMode.LinearLight -> base+2*source-1
    PhotoBlendMode.VividLight -> if(source<.5f)photoBlendChannel(base,2*source,PhotoBlendMode.ColorBurn) else photoBlendChannel(base,2*source-1,PhotoBlendMode.ColorDodge)
    PhotoBlendMode.PinLight -> if(source<.5f)minOf(base,2*source) else maxOf(base,2*source-1)
    PhotoBlendMode.HardMix -> if(photoBlendChannel(base,source,PhotoBlendMode.VividLight)<.5f)0f else 1f
    PhotoBlendMode.Subtract -> base-source
    PhotoBlendMode.Divide -> if(source==0f)1f else base/source
    PhotoBlendMode.Hue,PhotoBlendMode.Saturation,PhotoBlendMode.Color,PhotoBlendMode.Luminosity,PhotoBlendMode.DarkerColor,PhotoBlendMode.LighterColor -> error("この合成にはRGB全成分が必要です")
}.coerceIn(0f,1f)

/** W3CのLum／SetSat／SetLum／ClipColorに基づき、色相などをRGB全成分から求める。 */
internal fun photoNonSeparableRgb(base:Int,source:Int,mode:PhotoBlendMode):Long {
    val br=(base ushr 16 and 255)/255f;val bg=(base ushr 8 and 255)/255f;val bb=(base and 255)/255f
    val sr=(source ushr 16 and 255)/255f;val sg=(source ushr 8 and 255)/255f;val sb=(source and 255)/255f
    val baseLum=.3f*br+.59f*bg+.11f*bb;val sourceLum=.3f*sr+.59f*sg+.11f*sb
    var r:Float;var g:Float;var b:Float
    when(mode) {
        PhotoBlendMode.Hue -> { r=sr;g=sg;b=sb }
        PhotoBlendMode.Saturation,PhotoBlendMode.Luminosity -> { r=br;g=bg;b=bb }
        PhotoBlendMode.Color -> { r=sr;g=sg;b=sb }
        else -> error("非分離合成モードを指定してください")
    }
    if(mode==PhotoBlendMode.Hue || mode==PhotoBlendMode.Saturation) {
        val saturation=if(mode==PhotoBlendMode.Hue)maxOf(br,bg,bb)-minOf(br,bg,bb) else maxOf(sr,sg,sb)-minOf(sr,sg,sb)
        val minimum=minOf(r,g,b);val span=maxOf(r,g,b)-minimum
        if(span>0f) { r=(r-minimum)*saturation/span;g=(g-minimum)*saturation/span;b=(b-minimum)*saturation/span }
        else { r=0f;g=0f;b=0f }
    }
    val targetLum=if(mode==PhotoBlendMode.Luminosity)sourceLum else baseLum
    val difference=targetLum-(.3f*r+.59f*g+.11f*b)
    r+=difference;g+=difference;b+=difference
    val minimum=minOf(r,g,b);val maximum=maxOf(r,g,b)
    if(minimum<0f) {
        val factor=targetLum/(targetLum-minimum)
        r=targetLum+(r-targetLum)*factor;g=targetLum+(g-targetLum)*factor;b=targetLum+(b-targetLum)*factor
    }
    if(maximum>1f) {
        val factor=(1-targetLum)/(maximum-targetLum)
        r=targetLum+(r-targetLum)*factor;g=targetLum+(g-targetLum)*factor;b=targetLum+(b-targetLum)*factor
    }
    // 画素ごとの配列生成を避け、alpha合成前の丸めを16bitの中間値に留める。
    fun packed(value:Float)=((value.coerceIn(0f,1f)*65535).roundToInt()).toLong()
    return (packed(r) shl 32) or (packed(g) shl 16) or packed(b)
}
internal fun photoBlendRgbChannel(rgb:Long,shift:Int)=((rgb ushr (shift*2)) and 65535)/65535f

/** 全成分の合計で色を丸ごと選び、同値では下層を保持する。alphaは後段で合成する。 */
internal fun photoBlendRgb(base:Int,source:Int,mode:PhotoBlendMode):Long {
    if(mode!=PhotoBlendMode.DarkerColor && mode!=PhotoBlendMode.LighterColor)return photoNonSeparableRgb(base,source,mode)
    fun total(color:Int)=(color ushr 16 and 255)+(color ushr 8 and 255)+(color and 255)
    val chooseSource=if(mode==PhotoBlendMode.DarkerColor)total(source)<total(base) else total(source)>total(base)
    val color=if(chooseSource)source else base
    return (((color ushr 16 and 255)*257L) shl 32) or (((color ushr 8 and 255)*257L) shl 16) or ((color and 255)*257L)
}

/** 透明度を含むsource-over合成。透明な下層にも元の色を保ち、マスク済み上層を一度だけ混ぜる。 */
internal fun compositePhotoBlend(destination:Int,source:Int,mode:PhotoBlendMode):Int {
    return compositePhotoBlend(destination,source,mode,0,0,0)
}

/** 座標・レイヤーIDに固定した閾値で、ディゾルブの画素置換を再現する。 */
internal fun photoDissolveChoosesSource(coverage:Int,x:Int,y:Int,seed:Int):Boolean {
    val alpha=coverage.coerceIn(0,255)
    if(alpha<=0)return false
    if(alpha>=255)return true
    var hash=seed xor (x*0x9E3779B9.toInt()) xor (y*0x85EBCA6B.toInt())
    hash=(hash xor (hash ushr 16))*0x7FEB352D
    hash=(hash xor (hash ushr 15))*0x846CA68B.toInt()
    hash=hash xor (hash ushr 16)
    val sample=(hash ushr 8) and 0x00ffffff
    val threshold=alpha.toLong()*(1L shl 24)/255L
    return sample.toLong()<threshold
}

/** ディゾルブ画素を選び、通常画素合成時は不透明、クリッピング時は下層alphaを保つ。 */
internal fun compositePhotoDissolve(destination:Int,source:Int,coverage:Int,x:Int,y:Int,seed:Int,preserveDestinationAlpha:Boolean=false):Int {
    if(!photoDissolveChoosesSource(coverage,x,y,seed))return destination
    val alpha=if(preserveDestinationAlpha)destination ushr 24 else 255
    return (alpha shl 24) or (source and 0x00ffffff)
}

internal fun compositePhotoBlend(destination:Int,source:Int,mode:PhotoBlendMode,x:Int,y:Int,seed:Int):Int {
    if(mode==PhotoBlendMode.Dissolve)return compositePhotoDissolve(destination,source,source ushr 24,x,y,seed)
    val sa=(source ushr 24)/255f
    if(sa==0f)return destination
    val da=(destination ushr 24)/255f
    val alpha=sa+da-sa*da
    val rgb=if(mode.usesRgbBlend)photoBlendRgb(destination,source,mode) else 0L
    fun channel(shift:Int):Int {
        val s=(source ushr shift and 255)/255f
        val d=(destination ushr shift and 255)/255f
        val mixed=if(mode.usesRgbBlend)photoBlendRgbChannel(rgb,shift) else photoBlendChannel(d,s,mode)
        return (((s*sa*(1-da)+d*da*(1-sa)+mixed*sa*da)/alpha)*255).roundToInt().coerceIn(0,255)
    }
    return (alpha*255).roundToInt().shl(24) or (channel(16) shl 16) or (channel(8) shl 8) or channel(0)
}

internal val PhotoBlendMode.label get()=when(this) {
    PhotoBlendMode.Normal->"通常";PhotoBlendMode.Multiply->"乗算";PhotoBlendMode.Screen->"スクリーン";PhotoBlendMode.Overlay->"オーバーレイ"
    PhotoBlendMode.Darken->"比較（暗）";PhotoBlendMode.Lighten->"比較（明）";PhotoBlendMode.ColorBurn->"焼き込みカラー";PhotoBlendMode.ColorDodge->"覆い焼きカラー"
    PhotoBlendMode.SoftLight->"ソフトライト";PhotoBlendMode.HardLight->"ハードライト";PhotoBlendMode.Difference->"差の絶対値";PhotoBlendMode.Exclusion->"除外"
    PhotoBlendMode.Hue->"色相";PhotoBlendMode.Saturation->"彩度";PhotoBlendMode.Color->"カラー";PhotoBlendMode.Luminosity->"輝度"
    PhotoBlendMode.LinearBurn->"焼き込み（リニア）";PhotoBlendMode.LinearDodge->"覆い焼き（リニア）"
    PhotoBlendMode.LinearLight->"リニアライト";PhotoBlendMode.VividLight->"ビビッドライト";PhotoBlendMode.PinLight->"ピンライト";PhotoBlendMode.HardMix->"ハードミックス"
    PhotoBlendMode.Subtract->"減算";PhotoBlendMode.Divide->"除算"
    PhotoBlendMode.DarkerColor->"カラー比較（暗）";PhotoBlendMode.LighterColor->"カラー比較（明）"
    PhotoBlendMode.Dissolve->"ディゾルブ"
}
internal val photoBlendModeMenuEntries:List<PhotoBlendMode> = listOf(PhotoBlendMode.Normal,PhotoBlendMode.Dissolve)+
    PhotoBlendMode.entries.filter { it!=PhotoBlendMode.Normal && it!=PhotoBlendMode.Dissolve }
internal val PhotoBlendMode.usesPixelBlend get()=this!=PhotoBlendMode.Normal && this!=PhotoBlendMode.Multiply && this!=PhotoBlendMode.Screen && this!=PhotoBlendMode.Overlay
/** ディゾルブの半透明ソース色を8bitのpremultiplied alphaで丸めない。 */
internal val PhotoBlendMode.requiresFloatIntermediate get()=this==PhotoBlendMode.Dissolve || this==PhotoBlendMode.HardMix || this==PhotoBlendMode.VividLight || this==PhotoBlendMode.Divide || this==PhotoBlendMode.DarkerColor || this==PhotoBlendMode.LighterColor
internal val PhotoBlendMode.usesRgbBlend get()=isNonSeparable || this==PhotoBlendMode.DarkerColor || this==PhotoBlendMode.LighterColor
internal val PhotoBlendMode.isNonSeparable get()=this==PhotoBlendMode.Hue || this==PhotoBlendMode.Saturation || this==PhotoBlendMode.Color || this==PhotoBlendMode.Luminosity
