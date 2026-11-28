package jp.essential.app.feature.fastedit

import android.graphics.*
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlin.math.*

/** 対象の境界色に近い近傍を選び、手動採取を使わない修復用の局所anchorを返す。 */
internal fun photoSpotHealingSource(bitmap:Bitmap,points:List<PhotoPoint>,diameter:Float,hardness:Float):PhotoPoint? {
    if(bitmap.width<4 || bitmap.height<4 || points.isEmpty() || !diameter.isFinite() || diameter<=0f || !hardness.isFinite())return null
    val first=points.first()
    val centerX=first.x.coerceIn(0f,1f)*bitmap.width
    val centerY=first.y.coerceIn(0f,1f)*bitmap.height
    val radius=diameter*.5f
    val ringRadius=max(radius*1.25f,2f)
    val padding=radius+diameter*(1-hardness.coerceIn(0f,1f))*1.5f+2f
    val offsetRadius=max(diameter*3.2f,8f)
    val pathPoints=points.map { PhotoPoint(it.x*bitmap.width,it.y*bitmap.height) }
    val minPathX=pathPoints.minOf { it.x }-centerX
    val maxPathX=pathPoints.maxOf { it.x }-centerX
    val minPathY=pathPoints.minOf { it.y }-centerY
    val maxPathY=pathPoints.maxOf { it.y }-centerY
    val pathSamples=if(pathPoints.size<=8)pathPoints else List(8) { index -> pathPoints[index*(pathPoints.lastIndex)/(7)] }
    fun pointSegmentDistance(point:PhotoPoint,start:PhotoPoint,end:PhotoPoint):Float {
        val dx=end.x-start.x;val dy=end.y-start.y;val lengthSquared=dx*dx+dy*dy
        if(lengthSquared<=.0001f)return hypot(point.x-start.x,point.y-start.y)
        val fraction=(((point.x-start.x)*dx+(point.y-start.y)*dy)/lengthSquared).coerceIn(0f,1f)
        return hypot(point.x-(start.x+dx*fraction),point.y-(start.y+dy*fraction))
    }
    fun segmentDistance(firstStart:PhotoPoint,firstEnd:PhotoPoint,secondStart:PhotoPoint,secondEnd:PhotoPoint):Float {
        val firstX=firstEnd.x-firstStart.x;val firstY=firstEnd.y-firstStart.y
        val secondX=secondEnd.x-secondStart.x;val secondY=secondEnd.y-secondStart.y
        val cross=firstX*secondY-firstY*secondX
        if(abs(cross)>.0001f) {
            val dx=secondStart.x-firstStart.x;val dy=secondStart.y-firstStart.y
            val firstFraction=(dx*secondY-dy*secondX)/cross
            val secondFraction=(dx*firstY-dy*firstX)/cross
            if(firstFraction in 0f..1f && secondFraction in 0f..1f)return 0f
        }
        return minOf(pointSegmentDistance(firstStart,secondStart,secondEnd),pointSegmentDistance(firstEnd,secondStart,secondEnd),
            pointSegmentDistance(secondStart,firstStart,firstEnd),pointSegmentDistance(secondEnd,firstStart,firstEnd))
    }
    val directions=arrayOf(0f to -1f,1f to -1f,1f to 0f,1f to 1f,0f to 1f,-1f to 1f,-1f to 0f,-1f to -1f)
    var selected:PhotoPoint?=null
    var selectedScore=Float.POSITIVE_INFINITY
    for((directionX,directionY) in directions) {
        val length=hypot(directionX,directionY)
        val candidateX=centerX+directionX/length*offsetRadius
        val candidateY=centerY+directionY/length*offsetRadius
        val donorLeft=candidateX+minPathX-padding;val donorTop=candidateY+minPathY-padding
        val donorRight=candidateX+maxPathX+padding;val donorBottom=candidateY+maxPathY+padding
        if(donorLeft<0f || donorTop<0f || donorRight>bitmap.width || donorBottom>bitmap.height)continue
        val offsetX=candidateX-centerX;val offsetY=candidateY-centerY
        val donorPoints=pathPoints.map { PhotoPoint(it.x+offsetX,it.y+offsetY) }
        val separation=padding+radius+2f
        var overlaps=false
        if(pathPoints.size==1)overlaps=hypot(donorPoints.single().x-pathPoints.single().x,donorPoints.single().y-pathPoints.single().y)<separation
        else for(donorIndex in 0 until donorPoints.lastIndex) {
            val donorStart=donorPoints[donorIndex];val donorEnd=donorPoints[donorIndex+1]
            for(targetIndex in 0 until pathPoints.lastIndex) {
                if(segmentDistance(donorStart,donorEnd,pathPoints[targetIndex],pathPoints[targetIndex+1])<separation) {
                    overlaps=true;break
                }
            }
            if(overlaps)break
        }
        if(overlaps)continue
        var score=0f;var samples=0
        for(pathPoint in pathSamples) {
            val targetX=pathPoint.x;val targetY=pathPoint.y
            val donorX=candidateX+(targetX-centerX);val donorY=candidateY+(targetY-centerY)
            for(index in 0 until 16) {
                val angle=index*(PI.toFloat()/8f)
                val xOffset=cos(angle)*ringRadius
                val yOffset=sin(angle)*ringRadius
                val sampleTargetX=(targetX+xOffset).roundToInt();val sampleTargetY=(targetY+yOffset).roundToInt()
                if(sampleTargetX !in 0 until bitmap.width || sampleTargetY !in 0 until bitmap.height)continue
                val sampleDonorX=(donorX+xOffset).roundToInt();val sampleDonorY=(donorY+yOffset).roundToInt()
                if(sampleDonorX !in 0 until bitmap.width || sampleDonorY !in 0 until bitmap.height)continue
                val before=bitmap.getPixel(sampleTargetX,sampleTargetY);val donor=bitmap.getPixel(sampleDonorX,sampleDonorY)
                if(Color.alpha(before)==0 || Color.alpha(donor)==0)continue
                val red=Color.red(before)-Color.red(donor);val green=Color.green(before)-Color.green(donor);val blue=Color.blue(before)-Color.blue(donor)
                score+=(red*red+green*green+blue*blue)/3f
                samples++
            }
        }
        if(samples<4)continue
        score/=samples
        if(score<selectedScore) {
            selectedScore=score
            selected=PhotoPoint(candidateX/bitmap.width,candidateY/bitmap.height)
        }
    }
    return selected
}

/** 合成画像の近傍を自動採取して、既存の色差補正でスポットをなじませる。 */
internal suspend fun drawPhotoSpotHealing(canvas:Canvas,composite:Bitmap,stroke:PhotoStroke,base:Paint) {
    val first=stroke.points.firstOrNull() ?: return
    val source=photoSpotHealingSource(composite,stroke.points,stroke.width*min(composite.width,composite.height),stroke.cloneHardness) ?: return
    drawPhotoHealing(canvas,composite,stroke.copy(cloneSource=source,healing=true,spotHealing=false),base)
}

/** 行を再利用して、元の合成から乗算済みalphaの双線形サンプルを得る。 */
private class HealingRows(private val bitmap:Bitmap) {
    private val upper=IntArray(bitmap.width);private val lower=IntArray(bitmap.width)
    private var cachedTop=-1;private var cachedBottom=-1;private var blend=0f
    fun prepare(y:Float) {
        val position=y.coerceIn(0f,(bitmap.height-1).toFloat());val top=position.toInt();val bottom=(top+1).coerceAtMost(bitmap.height-1)
        if(cachedTop!=top) { bitmap.getPixels(upper,0,bitmap.width,0,top,bitmap.width,1);cachedTop=top }
        if(cachedBottom!=bottom) { bitmap.getPixels(lower,0,bitmap.width,0,bottom,bitmap.width,1);cachedBottom=bottom }
        blend=position-top
    }
    fun sample(x:Float):Int {
        val position=x.coerceIn(0f,(bitmap.width-1).toFloat());val left=position.toInt();val right=(left+1).coerceAtMost(bitmap.width-1);val fraction=position-left
        val a=upper[left];val b=upper[right];val c=lower[left];val d=lower[right]
        val wa=(1-fraction)*(1-blend);val wb=fraction*(1-blend);val wc=(1-fraction)*blend;val wd=fraction*blend
        val aa=(a ushr 24)*wa;val ab=(b ushr 24)*wb;val ac=(c ushr 24)*wc;val ad=(d ushr 24)*wd
        val alpha=aa+ab+ac+ad
        if(alpha<=0f)return 0
        fun channel(shift:Int)=(((a ushr shift and 255)*aa+(b ushr shift and 255)*ab+(c ushr shift and 255)*ac+(d ushr shift and 255)*ad)/alpha).roundToInt().coerceIn(0,255)
        return (alpha.roundToInt().coerceIn(0,255) shl 24) or (channel(16) shl 16) or (channel(8) shl 8) or channel(0)
    }
}

/** 色差だけを小さな格子で補間し、細部は元解像度の採取画像へ戻して残す。 */
internal suspend fun drawPhotoHealing(canvas:Canvas,composite:Bitmap,stroke:PhotoStroke,base:Paint) {
    val anchor=requireNotNull(stroke.cloneSource);val first=stroke.points.first();val width=composite.width;val height=composite.height
    val dx=(first.x-anchor.x)*width;val dy=(first.y-anchor.y)*height
    val diameter=stroke.width*min(width,height);val blur=diameter*(1-stroke.cloneHardness)*.5f
    val padding=diameter*.5f+blur*3+2
    val left=maxOf(0,floor(stroke.points.minOf { it.x }*width-padding).toInt(),floor(dx).toInt())
    val top=maxOf(0,floor(stroke.points.minOf { it.y }*height-padding).toInt(),floor(dy).toInt())
    val right=minOf(width,ceil(stroke.points.maxOf { it.x }*width+padding).toInt(),ceil(dx+width).toInt())
    val bottom=minOf(height,ceil(stroke.points.maxOf { it.y }*height+padding).toInt(),ceil(dy+height).toInt())
    val patchWidth=right-left;val patchHeight=bottom-top
    if(patchWidth<3 || patchHeight<3)return
    val scale=minOf(1f,191f/max(patchWidth-1,patchHeight-1))
    val columns=(ceil((patchWidth-1)*scale).toInt()+1).coerceIn(3,192)
    val rows=(ceil((patchHeight-1)*scale).toInt()+1).coerceIn(3,192)
    val stepX=(patchWidth-1).toFloat()/(columns-1);val stepY=(patchHeight-1).toFloat()/(rows-1)
    val mask=Bitmap.createBitmap(columns,rows,Bitmap.Config.ALPHA_8)
    val inside=BooleanArray(columns*rows);val difference=Array(3) { FloatArray(inside.size) }
    val source=HealingRows(composite);val target=HealingRows(composite)
    try {
        val maskCanvas=Canvas(mask)
        maskCanvas.translate(.5f,.5f);maskCanvas.scale(1/stepX,1/stepY);maskCanvas.translate(-left-.5f,-top-.5f)
        maskCanvas.clipRect(dx,dy,dx+width,dy+height)
        paintPhotoStampPath(maskCanvas,stroke,width,height,photoStampPaint(Paint(Paint.ANTI_ALIAS_FLAG),stroke.copy(opacity=1f),width,height))
        val maskRow=IntArray(columns)
        for(y in 0 until rows) {
            currentCoroutineContext().ensureActive()
            val py=top+y*stepY;target.prepare(py);source.prepare(py-dy);mask.getPixels(maskRow,0,columns,0,y,columns,1)
            for(x in 0 until columns) {
                val px=left+x*stepX;val before=target.sample(px);val sampled=source.sample(px-dx);val index=y*columns+x
                val valid=before ushr 24>0 && sampled ushr 24>0
                inside[index]=x>0 && y>0 && x<columns-1 && y<rows-1 && (maskRow[x] ushr 24)>8 && valid
                for(channel in 0..2) { val shift=(2-channel)*8;difference[channel][index]=if(valid)((before ushr shift and 255)-(sampled ushr shift and 255)).toFloat() else 0f }
            }
        }
    } finally { mask.recycle() }
    val correction=Array(3) { FloatArray(0) }
    for(channel in 0..2)correction[channel]=solvePhotoHealingCorrection(columns,rows,inside,difference[channel],stepX,stepY)
    val patch=Bitmap.createBitmap(patchWidth,patchHeight,Bitmap.Config.ARGB_8888)
    try {
        val pixels=IntArray(patchWidth)
        for(y in 0 until patchHeight) {
            currentCoroutineContext().ensureActive()
            val py=top+y;target.prepare(py.toFloat());source.prepare(py-dy)
            val gy=y/stepY;val upper=gy.toInt().coerceIn(0,rows-1);val lower=(upper+1).coerceAtMost(rows-1);val fy=(gy-upper).coerceIn(0f,1f)
            for(x in 0 until patchWidth) {
                val px=left+x;val sampled=source.sample(px-dx);val before=target.sample(px.toFloat())
                if(before ushr 24==0 || sampled ushr 24==0) { pixels[x]=0;continue }
                val gx=x/stepX;val from=gx.toInt().coerceIn(0,columns-1);val until=(from+1).coerceAtMost(columns-1);val fx=(gx-from).coerceIn(0f,1f)
                var pixel=sampled and -0x1000000
                for(channel in 0..2) {
                    val field=correction[channel]
                    val a=field[upper*columns+from]*(1-fx)+field[upper*columns+until]*fx
                    val b=field[lower*columns+from]*(1-fx)+field[lower*columns+until]*fx
                    val shift=(2-channel)*8;val value=((sampled ushr shift and 255)+a*(1-fy)+b*fy).roundToInt().coerceIn(0,255)
                    pixel=pixel or (value shl shift)
                }
                pixels[x]=pixel
            }
            patch.setPixels(pixels,0,patchWidth,0,y,patchWidth,1)
        }
        val shader=BitmapShader(patch,Shader.TileMode.CLAMP,Shader.TileMode.CLAMP).apply { setLocalMatrix(Matrix().apply { setTranslate(left.toFloat(),top.toFloat()) }) }
        val paint=photoStampPaint(base,stroke,width,height,shader)
        val saved=canvas.save()
        try { canvas.clipRect(dx,dy,dx+width,dy+height);canvas.clipRect(left,top,right,bottom);paintPhotoStampPath(canvas,stroke,width,height,paint) }
        finally { canvas.restoreToCount(saved) }
    } finally { patch.recycle() }
}
