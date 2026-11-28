package jp.essential.app.feature.fastedit

import android.graphics.Bitmap
import kotlin.math.max
import kotlin.math.roundToLong

internal data class FilmSubjectBounds(val left:Float,val top:Float,val right:Float,val bottom:Float) {
    init { require(listOf(left,top,right,bottom).all { it.isFinite() } && left in 0f..1f && top in 0f..1f && right in 0f..1f && bottom in 0f..1f && right>left && bottom>top) }
    val centerX get()=(left+right)/2f
    val centerY get()=(top+bottom)/2f
}

internal fun filmSubjectBoundsFromForeground(bitmap:Bitmap,alphaThreshold:Int=48,sampleStep:Int=2):FilmSubjectBounds? {
    require(alphaThreshold in 1..255 && sampleStep in 1..16)
    val row=IntArray(bitmap.width)
    var left=bitmap.width;var top=bitmap.height;var right=-1;var bottom=-1
    for(y in 0 until bitmap.height step sampleStep) {
        bitmap.getPixels(row,0,bitmap.width,0,y,bitmap.width,1)
        for(x in 0 until bitmap.width step sampleStep)if((row[x] ushr 24)>=alphaThreshold) {
            left=minOf(left,x);top=minOf(top,y);right=maxOf(right,x);bottom=maxOf(bottom,y)
        }
    }
    if(right<left || bottom<top)return null
    return FilmSubjectBounds((left.toFloat()/bitmap.width).coerceIn(0f,1f),(top.toFloat()/bitmap.height).coerceIn(0f,1f),
        ((right+sampleStep).toFloat()/bitmap.width).coerceIn(0f,1f),((bottom+sampleStep).toFloat()/bitmap.height).coerceIn(0f,1f))
}

internal fun filmAutoReframeSourceTimes(outputTimes:List<Long>,sourceDurationMillis:Long,start:Float,end:Float,speed:Float):List<Long> {
    require(outputTimes.isNotEmpty() && outputTimes.all { it>=0 } && sourceDurationMillis>0)
    require(start.isFinite() && end.isFinite() && start>=0f && end<=1f && end>start && speed.isFinite() && speed>0f)
    val sourceStart=(start*sourceDurationMillis).toLong()
    val sourceEnd=(end*sourceDurationMillis).toLong()
    return outputTimes.map { time ->
        (sourceStart+(time*speed).roundToLong()).coerceIn(sourceStart,(sourceEnd-1).coerceAtLeast(sourceStart))
    }
}

internal fun filmAutoReframeTransformBounds(bounds:FilmSubjectBounds,rotation:Int,mirror:Boolean,flip:Boolean):FilmSubjectBounds {
    var left=bounds.left;var top=bounds.top;var right=bounds.right;var bottom=bounds.bottom
    if(mirror) { val oldLeft=left;left=1f-right;right=1f-oldLeft }
    if(flip) { val oldTop=top;top=1f-bottom;bottom=1f-oldTop }
    repeat(rotation.mod(4)) {
        val oldLeft=left;val oldTop=top;val oldRight=right;val oldBottom=bottom
        left=1f-oldBottom;top=oldLeft;right=1f-oldTop;bottom=oldRight
    }
    return FilmSubjectBounds(left,top,right,bottom)
}

internal fun filmAutoReframeSampleTimes(durationMillis:Long,intervalMillis:Long=500L,maximumSamples:Int=32):List<Long> {
    require(durationMillis>0 && intervalMillis>0 && maximumSamples in 2..32)
    val count=((durationMillis+intervalMillis-1)/intervalMillis+1).coerceIn(2,maximumSamples.toLong()).toInt()
    return List(count) { index -> durationMillis*index/(count-1) }
}

internal fun filmAutoReframePose(bounds:FilmSubjectBounds,sourceWidth:Int,sourceHeight:Int,targetAspect:Float,padding:Float=1.2f):FilmVisualPose {
    require(sourceWidth>0 && sourceHeight>0 && targetAspect.isFinite() && targetAspect>0f && padding.isFinite() && padding>=1f)
    val sourceAspect=sourceWidth.toFloat()/sourceHeight
    val subjectWidth=(bounds.right-bounds.left)*sourceWidth
    val subjectHeight=(bounds.bottom-bounds.top)*sourceHeight
    val cropWidth=max(subjectWidth*padding,subjectHeight*padding*targetAspect)
    val cropHeight=cropWidth/targetAspect
    val largestCropWidth=minOf(sourceWidth.toFloat(),sourceHeight*targetAspect)
    val largestCropHeight=minOf(sourceHeight.toFloat(),sourceWidth/targetAspect)
    if(cropWidth>largestCropWidth || cropHeight>largestCropHeight)return FilmVisualPose(scale=1f)
    val scale=max(sourceWidth/cropWidth,sourceHeight/cropHeight).coerceIn(FILM_VISUAL_SCALE_MIN,FILM_VISUAL_SCALE_MAX)
    val fittedWidth=minOf(1f,sourceAspect/targetAspect)
    val fittedHeight=minOf(1f,targetAspect/sourceAspect)
    val x=(.5f-scale*(bounds.centerX-.5f)*fittedWidth).coerceIn(FILM_VISUAL_POSITION_MIN,FILM_VISUAL_POSITION_MAX)
    val y=(.5f-scale*(bounds.centerY-.5f)*fittedHeight).coerceIn(FILM_VISUAL_POSITION_MIN,FILM_VISUAL_POSITION_MAX)
    return FilmVisualPose(x,y,scale)
}

internal fun filmAutoReframeKeyframes(bounds:List<FilmSubjectBounds?>,durationMillis:Long,sourceWidth:Int,sourceHeight:Int,targetAspect:Float,padding:Float=1.2f):List<FilmVisualKeyframe> {
    require(bounds.size in 2..32)
    val valid=bounds.filterNotNull()
    require(valid.isNotEmpty()) { "被写体を見つけられませんでした" }
    val times=filmAutoReframeSampleTimes(durationMillis,maximumSamples=bounds.size)
    var last=valid.first()
    return bounds.mapIndexed { index,current ->
        val active=current ?: last
        if(current!=null)last=current
        FilmVisualKeyframe(times[index],filmAutoReframePose(active,sourceWidth,sourceHeight,targetAspect,padding),FilmKeyframeCurve.Smooth)
    }
}
