package jp.essential.app.feature.fastedit

import android.graphics.Paint
import android.graphics.Typeface

/** フォントの計測値を文字サイズ1の座標で保持し、内容をラスタ化せず四隅へ接続する。 */
internal class PhotoTextGeometry(text:PhotoText) {
    private val paint=Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textSize=1000f;typeface=Typeface.create(text.font,if(text.bold)Typeface.BOLD else Typeface.NORMAL)
    }
    val widthUnits=(if(text.spans.isEmpty()) text.text.lines().maxOfOrNull { paint.measureText(it)/1000f } ?: 0f
        else rangedWidthUnits(text)).coerceAtLeast(.1f)
    val leftUnits=when(text.alignment) { PhotoTextAlignment.Left->0f;PhotoTextAlignment.Center->-widthUnits/2;PhotoTextAlignment.Right->-widthUnits }
    val topUnits=paint.fontMetrics.ascent/1000f
    val heightUnits=((text.text.lines().size-1)*text.lineSpacing+paint.fontMetrics.descent/1000f-topUnits).coerceAtLeast(.1f)
    val aspect get()=widthUnits/heightUnits
    private fun rotation(text:PhotoText,aspect:Float)=PhotoPlane.affine(text.x,text.y,1f,text.rotation,aspect)*PhotoPlane.translate(-text.x.toDouble(),-text.y.toDouble())
    private fun box(text:PhotoText,aspect:Float)=PhotoPlane.translate((text.x+leftUnits*text.size).toDouble(),(text.y+topUnits*text.size*aspect).toDouble())*
        PhotoPlane.scale((widthUnits*text.size).toDouble(),(heightUnits*text.size*aspect).toDouble())
    fun pose(text:PhotoText,aspect:Float):PhotoLayerPose {
        val center=rotation(text,aspect).point(PhotoPoint(text.x+(leftUnits+widthUnits/2)*text.size,text.y+(topUnits+heightUnits/2)*text.size*aspect))
        return PhotoLayerPose(center.x,center.y,widthUnits*text.size,text.rotation,text.warp?.copy(imageAspect=this.aspect))
    }
    fun withPose(text:PhotoText,pose:PhotoLayerPose,aspect:Float):PhotoText {
        if(pose==this.pose(text,aspect))return text
        val size=(pose.scale/widthUnits).coerceIn(0f,1f)
        val offset=PhotoPlane.affine(0f,0f,1f,pose.rotation,aspect).point(PhotoPoint((leftUnits+widthUnits/2)*size,(topUnits+heightUnits/2)*size*aspect))
        return text.copy(x=pose.x-offset.x,y=pose.y-offset.y,size=size,rotation=pose.rotation,warp=pose.warp?.copy(imageAspect=this.aspect))
    }
    fun drawPlane(text:PhotoText,aspect:Float):PhotoPlane {
        val rotate=rotation(text,aspect)
        val warp=text.warp ?: return rotate
        if(text.size==0f)return rotate
        val box=box(text,aspect)
        return rotate*box*warp.unitPlane()*box.inverse()
    }
    private fun rangedWidthUnits(text:PhotoText):Float {
        val display=text.rangedDisplayText()
        val segments=text.resolvedTextSegments()
        var lineStart=0
        var maxWidth=0f
        display.split('\n').forEach { rawLine ->
            val line=rawLine.removeSuffix("\r")
            val lineEnd=lineStart+line.length
            val width=segments.filter { it.end>lineStart && it.start<lineEnd }.sumOf { segment ->
                val from=maxOf(segment.start,lineStart);val to=minOf(segment.end,lineEnd)
                Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    textSize=1000f
                    typeface=Typeface.create(text.font, photoTypefaceStyle(segment.style.bold, segment.style.italic))
                }.measureText(display.substring(from,to)).toDouble()
            }.toFloat()
            maxWidth=maxOf(maxWidth,width/1000f)
            lineStart+=rawLine.length+1
        }
        return maxWidth
    }

    fun throughParent(text:PhotoText,parent:PhotoPlane,aspect:Float):PhotoText {
        require(text.size>0f)
        val rotate=rotation(text,aspect)
        val bounds=box(text,aspect)
        val target=parent*drawPlane(text,aspect)
        val localWarp=bounds.inverse()*rotate.inverse()*target*bounds
        return text.copy(warp=PhotoWarp(PhotoWarp.UnitCorners.map(localWarp::point),this.aspect))
    }
}
