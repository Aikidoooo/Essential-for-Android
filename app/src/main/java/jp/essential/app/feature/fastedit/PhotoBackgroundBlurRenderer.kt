package jp.essential.app.feature.fastedit

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import jp.essential.app.core.EssentialCore
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlin.math.floor
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.PI
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sqrt

/** 被写体maskを保ったまま、背景だけを縮小画像上でぼかして合成する。 */
internal suspend fun applyPhotoBackgroundBlur(bitmap:Bitmap,subjectMask:Bitmap,settings:PhotoBackgroundBlur,bokeh:PhotoLensBlurBokeh?=null) {
    if(settings.amount<=0f)return
    val width=bitmap.width
    val height=bitmap.height
    val scale=minOf(1f,768f/maxOf(width,height))
    val blurWidth=(width*scale).roundToInt().coerceAtLeast(1)
    val blurHeight=(height*scale).roundToInt().coerceAtLeast(1)
    val reduced=if(blurWidth==width && blurHeight==height)bitmap else Bitmap.createScaledBitmap(bitmap,blurWidth,blurHeight,true)
    try {
        val pixelCount=blurWidth*blurHeight
        val pixels=IntArray(pixelCount)
        val horizontal=IntArray(pixelCount)
        reduced.getPixels(pixels,0,blurWidth,0,0,blurWidth,blurHeight)
        val highlightSource=if(bokeh!=null)pixels.copyOf() else null
        val radius=(1f+settings.amount*23f).roundToInt()
        val diameter=radius*2+1
        val context=currentCoroutineContext()
        if (!EssentialCore.boxBlurArgb(pixels, blurWidth, blurHeight, radius)) {
            for(y in 0 until blurHeight) {
                context.ensureActive()
                var red=0;var green=0;var blue=0
                for(offset in -radius..radius) {
                    val pixel=pixels[y*blurWidth+offset.coerceIn(0,blurWidth-1)]
                    red+=Color.red(pixel);green+=Color.green(pixel);blue+=Color.blue(pixel)
                }
                for(x in 0 until blurWidth) {
                    val center=pixels[y*blurWidth+x]
                    horizontal[y*blurWidth+x]=Color.argb(Color.alpha(center),red/diameter,green/diameter,blue/diameter)
                    val leaving=pixels[y*blurWidth+(x-radius).coerceIn(0,blurWidth-1)]
                    val entering=pixels[y*blurWidth+(x+radius+1).coerceIn(0,blurWidth-1)]
                    red+=Color.red(entering)-Color.red(leaving)
                    green+=Color.green(entering)-Color.green(leaving)
                    blue+=Color.blue(entering)-Color.blue(leaving)
                }
            }
            for(x in 0 until blurWidth) {
                context.ensureActive()
                var red=0;var green=0;var blue=0
                for(offset in -radius..radius) {
                    val pixel=horizontal[offset.coerceIn(0,blurHeight-1)*blurWidth+x]
                    red+=Color.red(pixel);green+=Color.green(pixel);blue+=Color.blue(pixel)
                }
                for(y in 0 until blurHeight) {
                    val index=y*blurWidth+x
                    val center=horizontal[index]
                    pixels[index]=Color.argb(Color.alpha(center),red/diameter,green/diameter,blue/diameter)
                    val leaving=horizontal[(y-radius).coerceIn(0,blurHeight-1)*blurWidth+x]
                    val entering=horizontal[(y+radius+1).coerceIn(0,blurHeight-1)*blurWidth+x]
                    red+=Color.red(entering)-Color.red(leaving)
                    green+=Color.green(entering)-Color.green(leaving)
                    blue+=Color.blue(entering)-Color.blue(leaving)
                }
            }
        }
        if(bokeh!=null && highlightSource!=null)drawLensBokeh(pixels,highlightSource,blurWidth,blurHeight,bokeh,settings.amount)
        val exposure=2.0.pow(settings.exposure.toDouble()).toFloat()
        val fullTotal = width.toLong() * height.toLong()
        val maskTotal = subjectMask.width.toLong() * subjectMask.height.toLong()
        if (EssentialCore.isAvailable && fullTotal in 1L..16_777_216L && maskTotal in 1L..16_777_216L) {
            context.ensureActive()
            val fullPixels = IntArray(fullTotal.toInt())
            val maskPixels = IntArray(maskTotal.toInt())
            bitmap.getPixels(fullPixels, 0, width, 0, 0, width, height)
            subjectMask.getPixels(maskPixels, 0, subjectMask.width, 0, 0, subjectMask.width, subjectMask.height)
            if (EssentialCore.upsampleBlendBackgroundBlur(
                    fullPixels = fullPixels,
                    width = width,
                    height = height,
                    blurredPixels = pixels,
                    bw = blurWidth,
                    bh = blurHeight,
                    maskPixels = maskPixels,
                    mw = subjectMask.width,
                    mh = subjectMask.height,
                    amount = settings.amount,
                    exposureGain = exposure,
                    saturation = settings.saturation,
                )
            ) {
                bitmap.setPixels(fullPixels, 0, width, 0, 0, width, height)
                return
            }
        }
        val maskUpper=IntArray(subjectMask.width)
        val maskLower=IntArray(subjectMask.width)
        val sourceRow=IntArray(width)
        val outputRow=IntArray(width)
        val blurredRow=IntArray(blurWidth)
        for(y in 0 until height) {
            context.ensureActive()
            val maskY=((y+.5f)*subjectMask.height/height-.5f).coerceIn(0f,(subjectMask.height-1).toFloat())
            val maskTop=floor(maskY).toInt()
            val maskBottom=(maskTop+1).coerceAtMost(subjectMask.height-1)
            val maskBlend=maskY-maskTop
            subjectMask.getPixels(maskUpper,0,subjectMask.width,0,maskTop,subjectMask.width,1)
            subjectMask.getPixels(maskLower,0,subjectMask.width,0,maskBottom,subjectMask.width,1)
            bitmap.getPixels(sourceRow,0,width,0,y,width,1)
            val blurY=((y+.5f)*blurHeight/height-.5f).coerceIn(0f,(blurHeight-1).toFloat())
            val blurTop=floor(blurY).toInt()
            val blurBottom=(blurTop+1).coerceAtMost(blurHeight-1)
            val blurBlend=blurY-blurTop
            for(x in 0 until blurWidth) {
                val top=pixels[blurTop*blurWidth+x]
                val bottom=pixels[blurBottom*blurWidth+x]
                blurredRow[x]=interpolate(top,bottom,blurBlend)
            }
            for(x in 0 until width) {
                val maskX=((x+.5f)*subjectMask.width/width-.5f).coerceIn(0f,(subjectMask.width-1).toFloat())
                val maskLeft=floor(maskX).toInt()
                val maskRight=(maskLeft+1).coerceAtMost(subjectMask.width-1)
                val horizontalBlend=maskX-maskLeft
                val top=(Color.alpha(maskUpper[maskLeft])*(1f-horizontalBlend)+Color.alpha(maskUpper[maskRight])*horizontalBlend)
                val bottom=(Color.alpha(maskLower[maskLeft])*(1f-horizontalBlend)+Color.alpha(maskLower[maskRight])*horizontalBlend)
                val subjectAlpha=(top*(1f-maskBlend)+bottom*maskBlend)/255f
                val blurX=((x+.5f)*blurWidth/width-.5f).coerceIn(0f,(blurWidth-1).toFloat())
                val left=floor(blurX).toInt()
                val right=(left+1).coerceAtMost(blurWidth-1)
                val blurred=adjust(interpolate(blurredRow[left],blurredRow[right],blurX-left),exposure,settings.saturation)
                val original=sourceRow[x]
                val weight=(1f-subjectAlpha)*settings.amount
                outputRow[x]=Color.argb(Color.alpha(original),
                    mix(Color.red(original),Color.red(blurred),weight),
                    mix(Color.green(original),Color.green(blurred),weight),
                    mix(Color.blue(original),Color.blue(blurred),weight))
            }
            bitmap.setPixels(outputRow,0,width,0,y,width,1)
        }
    } finally {
        if(reduced!==bitmap && !reduced.isRecycled)reduced.recycle()
    }
}

/** 写真中心からの距離を簡易深度として扱い、選択した焦点範囲の外側をぼかす。 */
internal suspend fun applyPhotoLensBlur(bitmap:Bitmap,settings:PhotoLensBlur) {
    if(settings.amount<=0f)return
    val scale=minOf(1f,768f/maxOf(bitmap.width,bitmap.height))
    val width=(bitmap.width*scale).roundToInt().coerceAtLeast(1)
    val height=(bitmap.height*scale).roundToInt().coerceAtLeast(1)
    val aspect=bitmap.width.toFloat()/bitmap.height
    val maximumDistance=listOf(0f to 0f,1f to 0f,0f to 1f,1f to 1f).maxOf { (x,y) ->
        sqrt(((x-settings.focusX)*aspect).pow(2)+ (y-settings.focusY).pow(2))
    }.coerceAtLeast(.0001f)
    val mask=Bitmap.createBitmap(width,height,Bitmap.Config.ARGB_8888)
    try {
        val row=IntArray(width)
        val feather=maxOf(.025f,(1f-settings.focusRange)*.18f)
        for(y in 0 until height) {
            currentCoroutineContext().ensureActive()
            val normalizedY=(y+.5f)/height
            for(x in 0 until width) {
                val normalizedX=(x+.5f)/width
                val distance=sqrt(((normalizedX-settings.focusX)*aspect).pow(2)+ (normalizedY-settings.focusY).pow(2))/maximumDistance
                val t=((distance-settings.focusRange)/feather).coerceIn(0f,1f)
                val focusCoverage=1f-t*t*(3f-2f*t)
                val alpha=(focusCoverage*255f).roundToInt().coerceIn(0,255)
                row[x]=alpha shl 24 or 0x00ffffff
            }
            mask.setPixels(row,0,width,0,y,width,1)
        }
        applyPhotoBackgroundBlur(bitmap,mask,PhotoBackgroundBlur(amount=settings.amount),settings.bokeh)
    } finally {
        if(!mask.isRecycled)mask.recycle()
    }
}

/** 明るい点光源を選び、ぼけた光へ選択した開口形状を重ねる。 */
private suspend fun drawLensBokeh(pixels:IntArray,source:IntArray,width:Int,height:Int,bokehStyle:PhotoLensBlurBokeh,amount:Float) {
    val layer=Bitmap.createBitmap(width,height,Bitmap.Config.ARGB_8888)
    try {
        layer.setPixels(pixels,0,width,0,0,width,height)
        val canvas=Canvas(layer)
        val fill=Paint(Paint.ANTI_ALIAS_FLAG).apply { this.style=Paint.Style.FILL }
        val stroke=Paint(Paint.ANTI_ALIAS_FLAG).apply { this.style=Paint.Style.STROKE;strokeCap=Paint.Cap.ROUND;strokeJoin=Paint.Join.ROUND }
        val path=Path()
        val tileSize=maxOf(5,minOf(width,height)/10)
        val radiusBase=1.5f+amount*5.5f
        var drawn=0
        for(top in 0 until height step tileSize) {
            currentCoroutineContext().ensureActive()
            for(left in 0 until width step tileSize) {
                var bestIndex=-1
                var bestLight=179f
                val right=minOf(width,left+tileSize)
                val bottom=minOf(height,top+tileSize)
                for(y in top until bottom)for(x in left until right) {
                    val index=y*width+x
                    val pixel=source[index]
                    val light=.2126f*Color.red(pixel)+.7152f*Color.green(pixel)+.0722f*Color.blue(pixel)
                    if(light>bestLight) { bestLight=light;bestIndex=index }
                }
                if(bestIndex<0)continue
                val x=(bestIndex%width).toFloat()
                val y=(bestIndex/width).toFloat()
                val color=source[bestIndex]
                var neighborLight=0f
                var neighborCount=0
                for(neighborY in maxOf(0,y.toInt()-3)..minOf(height-1,y.toInt()+3)) {
                    for(neighborX in maxOf(0,x.toInt()-3)..minOf(width-1,x.toInt()+3)) {
                        if(neighborX==x.toInt() && neighborY==y.toInt())continue
                        val neighbor=source[neighborY*width+neighborX]
                        neighborLight+=.2126f*Color.red(neighbor)+.7152f*Color.green(neighbor)+.0722f*Color.blue(neighbor)
                        neighborCount++
                    }
                }
                val localContrast=bestLight-neighborLight/neighborCount.coerceAtLeast(1)
                if(localContrast<26f)continue
                val brightness=(localContrast/170f).coerceIn(0f,1f)
                val alpha=((.14f+brightness*.46f)*amount*255f).roundToInt().coerceIn(0,170)
                val radius=radiusBase*(.72f+brightness*.48f)
                fill.color=Color.argb(alpha,Color.red(color),Color.green(color),Color.blue(color))
                stroke.color=Color.argb((alpha*.92f).roundToInt(),Color.red(color),Color.green(color),Color.blue(color))
                stroke.strokeWidth=maxOf(.8f,radius*.22f)
                when(bokehStyle) {
                    PhotoLensBlurBokeh.Circle -> canvas.drawCircle(x,y,radius,fill)
                    PhotoLensBlurBokeh.Bubble -> {
                        fill.alpha=(alpha*.22f).roundToInt();canvas.drawCircle(x,y,radius,fill)
                        stroke.alpha=(alpha*.92f).roundToInt();canvas.drawCircle(x,y,radius*.9f,stroke)
                        fill.alpha=(alpha*.78f).roundToInt();canvas.drawCircle(x-radius*.32f,y-radius*.34f,maxOf(.7f,radius*.13f),fill)
                    }
                    PhotoLensBlurBokeh.FiveBlade -> {
                        path.reset()
                        for(point in 0 until 5) {
                            val angle=(-PI/2.0+point*2.0*PI/5.0).toFloat()
                            val px=x+cos(angle.toDouble()).toFloat()*radius;val py=y+sin(angle.toDouble()).toFloat()*radius
                            if(point==0)path.moveTo(px,py) else path.lineTo(px,py)
                        }
                        path.close();canvas.drawPath(path,fill)
                    }
                    PhotoLensBlurBokeh.Ring -> canvas.drawCircle(x,y,radius*.78f,stroke)
                    PhotoLensBlurBokeh.Oval -> canvas.drawOval(x-radius*1.45f,y-radius*.88f,x+radius*1.45f,y+radius*.88f,fill)
                    PhotoLensBlurBokeh.CatEye -> canvas.drawOval(x-radius*1.7f,y-radius*.55f,x+radius*1.7f,y+radius*.55f,fill)
                }
                drawn++
                if(drawn>=320)break
            }
            if(drawn>=320)break
        }
        layer.getPixels(pixels,0,width,0,0,width,height)
    } finally {
        if(!layer.isRecycled)layer.recycle()
    }
}

private fun interpolate(start:Int,end:Int,fraction:Float):Int {
    val amount=fraction.coerceIn(0f,1f)
    return Color.argb(
        mix(Color.alpha(start),Color.alpha(end),amount),
        mix(Color.red(start),Color.red(end),amount),
        mix(Color.green(start),Color.green(end),amount),
        mix(Color.blue(start),Color.blue(end),amount))
}

private fun adjust(pixel:Int,exposure:Float,saturation:Float):Int {
    val red=Color.red(pixel).toFloat()*exposure
    val green=Color.green(pixel).toFloat()*exposure
    val blue=Color.blue(pixel).toFloat()*exposure
    val luminance=.2126f*red+.7152f*green+.0722f*blue
    return Color.rgb(
        mix(luminance,red,saturation).roundToInt().coerceIn(0,255),
        mix(luminance,green,saturation).roundToInt().coerceIn(0,255),
        mix(luminance,blue,saturation).roundToInt().coerceIn(0,255))
}

private fun mix(start:Int,end:Int,amount:Float):Int=
    (start+(end-start)*amount.coerceIn(0f,1f)).roundToInt().coerceIn(0,255)

private fun mix(start:Float,end:Float,amount:Float):Float=start+(end-start)*amount
