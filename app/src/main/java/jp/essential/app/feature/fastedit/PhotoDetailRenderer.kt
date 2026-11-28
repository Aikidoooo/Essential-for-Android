package jp.essential.app.feature.fastedit

import android.graphics.Bitmap
import android.graphics.Color
import jp.essential.app.core.EssentialCore
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.roundToInt

private const val photoDetailRadius=4
private const val photoDetailRing=photoDetailRadius*2+1

internal suspend fun applyPhotoDetails(bitmap:Bitmap,all:PhotoDetailSettings,subject:PhotoDetailSettings=PhotoDetailSettings(),
    background:PhotoDetailSettings=PhotoDetailSettings(),mask:Bitmap?=null,selection:PhotoRegion?=null) {
    if(all.isIdentity && subject.isIdentity && background.isIdentity)return
    require((subject.isIdentity && background.isIdentity) || mask!=null || selection!=null) { "先に被写体または領域を選択してください" }
    val width=bitmap.width;val height=bitmap.height
    val pixelTotal = width.toLong() * height.toLong()
    if (EssentialCore.isAvailable && pixelTotal in 1L..16_777_216L) {
        currentCoroutineContext().ensureActive()
        val full = IntArray(pixelTotal.toInt())
        bitmap.getPixels(full, 0, width, 0, 0, width, height)
        val maskPixels = mask?.let { m ->
            val mt = m.width.toLong() * m.height.toLong()
            if (mt in 1L..16_777_216L) IntArray(mt.toInt()).also { m.getPixels(it, 0, m.width, 0, 0, m.width, m.height) } else null
        }
        val sel = selection?.let { floatArrayOf(it.left, it.top, it.right, it.bottom) }
        fun fillParams(s: PhotoDetailSettings, out: FloatArray, base: Int) {
            out[base] = s.sharpening
            out[base + 1] = s.sharpeningRadius
            out[base + 2] = s.sharpeningDetail
            out[base + 3] = s.sharpeningMasking
            out[base + 4] = s.luminanceNoiseReduction
            out[base + 5] = s.luminanceDetail
            out[base + 6] = s.luminanceContrast
            out[base + 7] = s.colorNoiseReduction
            out[base + 8] = s.colorDetail
            out[base + 9] = s.colorSmoothness
        }
        val params = FloatArray(30)
        fillParams(all, params, 0)
        fillParams(subject, params, 10)
        fillParams(background, params, 20)
        if (EssentialCore.applyPhotoDetails(full, width, height, maskPixels, mask?.width ?: 0, mask?.height ?: 0, sel, params)) {
            bitmap.setPixels(full, 0, width, 0, 0, width, height)
            return
        }
    }
    val rows=Array(photoDetailRing) { IntArray(width) }
    fun readRow(y:Int) { bitmap.getPixels(rows[y%photoDetailRing],0,width,0,y,width,1) }
    for(y in 0..minOf(photoDetailRadius,height-1))readRow(y)
    val maskUpper=IntArray(mask?.width ?: 0);val maskLower=IntArray(mask?.width ?: 0)
    val sourceX=FloatArray(width) { ((it+.5f)*(mask?.width ?: 1)/width-.5f).coerceIn(0f,((mask?.width ?: 1)-1).coerceAtLeast(0).toFloat()) }
    val output=IntArray(width)
    fun pixelAt(x:Int,y:Int)=rows[y.coerceIn(0,height-1)%photoDetailRing][x.coerceIn(0,width-1)]
    fun luminance(pixel:Int)=(.2126f*Color.red(pixel)+.7152f*Color.green(pixel)+.0722f*Color.blue(pixel))/255f
    fun chromaBlue(pixel:Int)=(.5f-.168736f*Color.red(pixel)/255f-.331264f*Color.green(pixel)/255f+.5f*Color.blue(pixel)/255f)
    fun chromaRed(pixel:Int)=(.5f+.5f*Color.red(pixel)/255f-.418688f*Color.green(pixel)/255f-.081312f*Color.blue(pixel)/255f)
    for(y in 0 until height) {
        currentCoroutineContext().ensureActive()
        val future=y+photoDetailRadius
        if(future<height && future>photoDetailRadius)readRow(future)
        val row=rows[y%photoDetailRing]
        val maskFraction=if(mask==null)0f else {
            val sourceY=((y+.5f)*mask.height/height-.5f).coerceIn(0f,(mask.height-1).toFloat())
            val top=sourceY.toInt();val bottom=(top+1).coerceAtMost(mask.height-1)
            mask.getPixels(maskUpper,0,mask.width,0,top,mask.width,1)
            mask.getPixels(maskLower,0,mask.width,0,bottom,mask.width,1)
            sourceY-top
        }
        for(x in 0 until width) {
            val original=row[x]
            if(original ushr 24==0) { output[x]=original;continue }
            val regionWeight=if(mask!=null) {
                val position=sourceX[x];val left=position.toInt();val right=(left+1).coerceAtMost(mask.width-1);val blendX=position-left
                val top=(Color.alpha(maskUpper[left])*(1f-blendX)+Color.alpha(maskUpper[right])*blendX)
                val bottom=(Color.alpha(maskLower[left])*(1f-blendX)+Color.alpha(maskLower[right])*blendX)
                (top*(1f-maskFraction)+bottom*maskFraction)/255f
            } else if(selection!=null) {
                val u=(x+.5f)/width;val v=(y+.5f)/height
                if(u>=selection.left && u<selection.right && v>=selection.top && v<selection.bottom)1f else 0f
            } else 0f
            val backgroundWeight=1f-regionWeight
            val sharpening=(all.sharpening+subject.sharpening*regionWeight+background.sharpening*backgroundWeight).coerceIn(0f,1f)
            val sharpeningRadius=(all.sharpeningRadius+subject.sharpeningRadius*regionWeight+background.sharpeningRadius*backgroundWeight).coerceIn(0f,1f)
            val sharpeningDetail=(all.sharpeningDetail+subject.sharpeningDetail*regionWeight+background.sharpeningDetail*backgroundWeight).coerceIn(0f,1f)
            val sharpeningMasking=(all.sharpeningMasking+subject.sharpeningMasking*regionWeight+background.sharpeningMasking*backgroundWeight).coerceIn(0f,1f)
            val luminanceReduction=(all.luminanceNoiseReduction+subject.luminanceNoiseReduction*regionWeight+background.luminanceNoiseReduction*backgroundWeight).coerceIn(0f,1f)
            val luminanceDetail=(all.luminanceDetail+subject.luminanceDetail*regionWeight+background.luminanceDetail*backgroundWeight).coerceIn(0f,1f)
            val luminanceContrast=(all.luminanceContrast+subject.luminanceContrast*regionWeight+background.luminanceContrast*backgroundWeight).coerceIn(0f,1f)
            val colorReduction=(all.colorNoiseReduction+subject.colorNoiseReduction*regionWeight+background.colorNoiseReduction*backgroundWeight).coerceIn(0f,1f)
            val colorDetail=(all.colorDetail+subject.colorDetail*regionWeight+background.colorDetail*backgroundWeight).coerceIn(0f,1f)
            val colorSmoothness=(all.colorSmoothness+subject.colorSmoothness*regionWeight+background.colorSmoothness*backgroundWeight).coerceIn(0f,1f)
            if(sharpening==0f && luminanceReduction==0f && colorReduction==0f) { output[x]=original;continue }
            val centerLuminance=luminance(original)
            var luminanceTotal=0f;var blueTotal=0f;var redTotal=0f;var edgeStrength=0f;var colorEdge=0f
            for(dy in -1..1)for(dx in -1..1)if(dx!=0 || dy!=0) {
                val neighbor=pixelAt(x+dx,y+dy)
                val neighborLuminance=luminance(neighbor)
                luminanceTotal+=neighborLuminance
                blueTotal+=chromaBlue(neighbor);redTotal+=chromaRed(neighbor)
                edgeStrength=max(edgeStrength,abs(centerLuminance-neighborLuminance))
                colorEdge=max(colorEdge,max(abs(chromaBlue(original)-chromaBlue(neighbor)),abs(chromaRed(original)-chromaRed(neighbor))))
            }
            val averageLuminance=luminanceTotal/8f
            val preserveLuminance=(1f-(luminanceDetail*.55f+luminanceContrast*.45f)*((edgeStrength*8f).coerceIn(0f,1f)))
            var adjustedLuminance=centerLuminance+(averageLuminance-centerLuminance)*luminanceReduction*preserveLuminance
            var adjustedBlue=chromaBlue(original)+(blueTotal/8f-chromaBlue(original))*colorReduction*(.4f+colorSmoothness*.6f)*(1f-colorDetail*colorEdge*8f*.75f).coerceIn(0f,1f)
            var adjustedRed=chromaRed(original)+(redTotal/8f-chromaRed(original))*colorReduction*(.4f+colorSmoothness*.6f)*(1f-colorDetail*colorEdge*8f*.75f).coerceIn(0f,1f)
            if(sharpening>0f) {
                val step=(1f+sharpeningRadius*3f).roundToInt().coerceIn(1,photoDetailRadius)
                var surrounding=0f
                surrounding+=luminance(pixelAt(x-step,y));surrounding+=luminance(pixelAt(x+step,y))
                surrounding+=luminance(pixelAt(x,y-step));surrounding+=luminance(pixelAt(x,y+step))
                surrounding+=luminance(pixelAt(x-step,y-step));surrounding+=luminance(pixelAt(x+step,y-step))
                surrounding+=luminance(pixelAt(x-step,y+step));surrounding+=luminance(pixelAt(x+step,y+step))
                val edgeMask=if(sharpeningMasking==0f)1f else ((edgeStrength-sharpeningMasking*.12f)/.12f).coerceIn(0f,1f)
                val strength=sharpening*(.4f+sharpeningDetail*1.2f)*edgeMask
                adjustedLuminance+=(centerLuminance-surrounding/8f)*strength
            }
            val blue=adjustedBlue-.5f;val red=adjustedRed-.5f
            output[x]=Color.argb(Color.alpha(original),((adjustedLuminance+1.402f*red)*255f).roundToInt().coerceIn(0,255),
                ((adjustedLuminance-.344136f*blue-.714136f*red)*255f).roundToInt().coerceIn(0,255),
                ((adjustedLuminance+1.772f*blue)*255f).roundToInt().coerceIn(0,255))
        }
        bitmap.setPixels(output,0,width,0,y,width,1)
    }
}
