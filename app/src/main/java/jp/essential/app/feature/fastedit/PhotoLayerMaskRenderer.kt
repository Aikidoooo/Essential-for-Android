package jp.essential.app.feature.fastedit

import android.graphics.*
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlin.math.roundToInt

/** アルファだけを保持し、同じ寸法・範囲のマスクを再生成しない。 */
internal class PhotoLayerMaskCache {
    private data class Key(val mask:PhotoLayerMask,val width:Int,val height:Int,val transform:PhotoMaskTransform?,val source:Bitmap?,val generation:Int)
    private var luminancePlane:PhotoMaskLuminancePlane?=null
    private var colorPlane:PhotoMaskColorPlane?=null
    private val cache=object:android.util.LruCache<Key,Bitmap>(16*1024*1024) {
        override fun sizeOf(key:Key,value:Bitmap)=value.allocationByteCount
    }
    fun clear() { cache.evictAll();luminancePlane=null;colorPlane=null }
    suspend fun bitmap(mask:PhotoLayerMask,width:Int,height:Int,transform:PhotoMaskTransform?=null,source:Bitmap?=null):Bitmap {
        val frame=if(mask.enabled && mask.linked)transform else null
        val sampled=if(mask.enabled && mask.needsImageSamples)requireNotNull(source) { "色域／輝度範囲には元画像が必要です" } else null
        val key=Key(mask,width,height,frame,sampled,sampled?.generationId ?: 0)
        cache.get(key)?.let { return it }
        val output=Bitmap.createBitmap(width,height,Bitmap.Config.ALPHA_8)
        var rasterSource:Bitmap?=null
        var rasterBitmap:Bitmap?=null
        try {
            if(mask.enabled)mask.rasterAlpha?.let { value ->
                rasterSource=value.decode()
                rasterBitmap=if(rasterSource!!.width==width && rasterSource!!.height==height)rasterSource
                    else Bitmap.createScaledBitmap(rasterSource!!,width,height,true)
            }
            val row=IntArray(width)
            val rasterRow=IntArray(width)
            val aspect=width.toFloat()/height
            // 選択の最終反転は8bit化の後に行い、丸めの同値でも必ず元alphaとの合計を255にする。
            val coverageMask=if(mask.outputInverted)mask.copy(outputInverted=false) else mask
            val sampler=PhotoMaskSampler(coverageMask,aspect,frame)
            val job=currentCoroutineContext()
            val finishLater=mask.brushes.isNotEmpty() || mask.components.isNotEmpty() || mask.luminance!=null || mask.colorRange!=null || mask.rasterAlpha!=null
            for(y in 0 until height) {
                job.ensureActive()
                rasterBitmap?.getPixels(rasterRow,0,width,0,y,width,1)
                for(x in 0 until width) {
                    val u=(x+.5f)/width;val v=(y+.5f)/height
                    val alpha=if(mask.enabled)sampler.rawCoverage(u,v)*(if(rasterBitmap==null)1f else (rasterRow[x] ushr 24)/255f) else 1f
                    val coverage=if(finishLater)alpha else if(mask.enabled)coverageMask.finishCoverage(alpha) else 1f
                    row[x]=(coverage*255).roundToInt() shl 24
                }
                output.setPixels(row,0,width,0,y,width,1)
            }
            if(mask.brushes.isNotEmpty()) {
                val canvas=Canvas(output)
                val brushPlane=sampler.planeToCanvas
                val paint=Paint(Paint.ANTI_ALIAS_FLAG).apply { color=Color.WHITE;style=Paint.Style.STROKE;strokeCap=Paint.Cap.ROUND;strokeJoin=Paint.Join.ROUND }
                mask.brushes.forEach { stroke ->
                    job.ensureActive()
                    if(brushPlane!=null && stroke.width*minOf(width,height)*(1f-stroke.hardness)*.5f>.01f) {
                        drawPhotoProjectiveSoftBrush(canvas,stroke,width,height,brushPlane)
                        return@forEach
                    }
                    val saved=if(brushPlane!=null)canvas.save().also { canvas.concat(brushPlane.pixelMatrix(width,height)) } else null
                    paint.alpha=(stroke.opacity*255).roundToInt()
                    paint.strokeWidth=stroke.width*minOf(width,height)/(if(brushPlane!=null)1f else sampler.anchorScale)
                    paint.xfermode=if(stroke.erase)PorterDuffXfermode(PorterDuff.Mode.DST_OUT) else null
                    val radius=(paint.strokeWidth*(1f-stroke.hardness)*.5f).coerceAtMost(maxOf(width,height).toFloat())
                    paint.maskFilter=if(radius>.01f)BlurMaskFilter(radius,BlurMaskFilter.Blur.NORMAL) else null
                    val points=stroke.points
                    val first=if(brushPlane!=null)points[0] else sampler.canvasPoint(points[0].x,points[0].y)
                    if(points.size==1)canvas.drawCircle(first.x*width,first.y*height,paint.strokeWidth/2,Paint(paint).apply { style=Paint.Style.FILL })
                    else {
                        val path=Path().apply { moveTo(first.x*width,first.y*height) }
                        for(index in 1 until points.size) { val point=if(brushPlane!=null)points[index] else sampler.canvasPoint(points[index].x,points[index].y);path.lineTo(point.x*width,point.y*height) }
                        canvas.drawPath(path,paint)
                    }
                    if(saved!=null)canvas.restoreToCount(saved)
                }
            }
            if(mask.enabled)mask.components.filter { it.mask.enabled }.forEach { component ->
                val area=bitmap(component.mask.copy(linked=mask.linked,origin=mask.origin,pose=mask.pose),width,height,transform,source)
                val other=IntArray(width)
                for(y in 0 until height) {
                    job.ensureActive();output.getPixels(row,0,width,0,y,width,1);area.getPixels(other,0,width,0,y,width,1)
                    for(x in row.indices)row[x]=(combinePhotoMaskCoverage((row[x] ushr 24)/255f,(other[x] ushr 24)/255f,component.operation)*255).roundToInt() shl 24
                    output.setPixels(row,0,width,0,y,width,1)
                }
            }
            if(mask.enabled && (mask.luminance!=null || mask.colorRange!=null)) {
                val bitmap=requireNotNull(source)
                val light=mask.luminance?.let { luminancePlane?.takeIf { it.source===bitmap && it.generation==bitmap.generationId }
                    ?: PhotoMaskLuminancePlane.create(bitmap).also { luminancePlane=it } }
                val colors=mask.colorRange?.let { colorPlane?.takeIf { it.source===bitmap && it.generation==bitmap.generationId }
                    ?: PhotoMaskColorPlane.create(bitmap).also { colorPlane=it } }
                for(y in 0 until height) {
                    job.ensureActive();output.getPixels(row,0,width,0,y,width,1)
                    for(x in row.indices) {
                        val u=(x+.5f)/width;val v=(y+.5f)/height
                        val px=sampler.anchorX(u,v);val py=sampler.anchorY(u,v)
                        val amount=(if(light!=null)light.coverage(px,py,mask.luminance!!) else 1f)*(if(colors!=null)colors.coverage(px,py,mask.colorRange!!) else 1f)
                        row[x]=((row[x] ushr 24)*amount).roundToInt() shl 24
                    }
                    output.setPixels(row,0,width,0,y,width,1)
                }
            }
            if(finishLater) {
                for(y in 0 until height) {
                    job.ensureActive();output.getPixels(row,0,width,0,y,width,1)
                    for(x in row.indices)row[x]=((if(mask.enabled)coverageMask.finishCoverage((row[x] ushr 24)/255f) else 1f)*255).roundToInt() shl 24
                    output.setPixels(row,0,width,0,y,width,1)
                }
            }
            if(mask.enabled && mask.outputInverted)for(y in 0 until height) {
                job.ensureActive();output.getPixels(row,0,width,0,y,width,1)
                for(x in row.indices)row[x]=(255-(row[x] ushr 24)) shl 24
                output.setPixels(row,0,width,0,y,width,1)
            }
            cache.put(key,output)
            return output
        } catch(error:Throwable) { output.recycle();throw error }
        finally {
            rasterBitmap?.takeIf { it!==rasterSource }?.recycle()
            rasterSource?.recycle()
        }
    }
}

/** 色補正を濃度で混ぜても、下層にあった透明度は変えない。 */
internal fun blendPhotoAdjustment(original:Int,adjusted:Int,weight:Float,mode:PhotoBlendMode,x:Int=0,y:Int=0,seed:Int=0):Int {
    val amount=weight.coerceIn(0f,1f)
    if(amount==0f)return original
    if(mode==PhotoBlendMode.Dissolve) return compositePhotoDissolve(original,adjusted,(amount*255).roundToInt(),x,y,seed,preserveDestinationAlpha=true)
    val rgb=if(mode.usesRgbBlend)photoBlendRgb(original,adjusted,mode) else 0L
    fun channel(shift:Int):Int {
        val base=(original ushr shift and 255)/255f
        val next=(adjusted ushr shift and 255)/255f
        val blend=if(mode.usesRgbBlend)photoBlendRgbChannel(rgb,shift) else photoBlendChannel(base,next,mode)
        return ((base+(blend-base)*amount)*255).roundToInt().coerceIn(0,255)
    }
    return (original and -0x1000000) or (channel(16) shl 16) or (channel(8) shl 8) or channel(0)
}
/** 古いAndroidでも、乗算の透明部分にあった下層を保持する。 */
internal fun compositePhotoMultiply(destination:Int,source:Int):Int {
    val sa=(source ushr 24)/255f
    if(sa==0f)return destination
    val da=(destination ushr 24)/255f
    val alpha=sa+da-sa*da
    if(alpha<=0f)return 0
    fun channel(shift:Int):Int {
        val s=(source ushr shift and 255)/255f
        val d=(destination ushr shift and 255)/255f
        return ((s*sa*(1f-da)+d*da*(1f-sa)+s*d*sa*da)/alpha*255).roundToInt().coerceIn(0,255)
    }
    return ((alpha*255).roundToInt() shl 24) or (channel(16) shl 16) or (channel(8) shl 8) or channel(0)
}
