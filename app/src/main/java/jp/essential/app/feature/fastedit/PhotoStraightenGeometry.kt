package jp.essential.app.feature.fastedit

import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin

/** 回転後も四隅を画像で満たす倍率を、描画と入力の逆変換で共用する。 */
internal class PhotoStraightenGeometry(aspect:Float,angle:Float) {
    init { require(aspect.isFinite() && aspect>0 && angle.isFinite() && angle in -45f..45f) }
    private val radians=Math.toRadians(angle.toDouble())
    val cosine=cos(radians).toFloat()
    val sine=sin(radians).toFloat()
    val scale=maxOf(abs(cosine)+abs(sine)/aspect,abs(cosine)+abs(sine)*aspect)
}

internal fun photoStraightenScale(document:PhotoDocument,sourceAspect:Float):Float =
    if(document.straighten==0f)1f else PhotoStraightenGeometry(sourceAspect*(document.crop.right-document.crop.left)/(document.crop.bottom-document.crop.top),document.straighten).scale

/** 現在の切り抜きの中心を保ち、指定比率が内側へ収まるよう縮める。 */
internal fun photoAspectCrop(region:PhotoRegion,sourceAspect:Float,outputRatio:Float,rotation:Int):PhotoRegion {
    require(sourceAspect.isFinite() && sourceAspect>0 && outputRatio.isFinite() && outputRatio>0)
    val ratio=if(rotation.mod(2)==0)outputRatio else 1f/outputRatio
    val width=region.right-region.left;val height=region.bottom-region.top
    require(width>0 && height>0)
    val w=minOf(width,height*ratio/sourceAspect)
    val h=minOf(height,width*sourceAspect/ratio)
    val x=(region.left+region.right)/2;val y=(region.top+region.bottom)/2
    return PhotoRegion(x-w/2,y-h/2,x+w/2,y+h/2)
}
