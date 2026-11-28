package jp.essential.app.feature.fastedit

import android.graphics.Bitmap
import android.graphics.Color
import jp.essential.app.core.EssentialCore
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlin.math.*

private data class PhotoGlowField(val width:Int,val height:Int,val pixels:IntArray)
private val photoTextureOffsets=intArrayOf(1,0,-1,0,0,1,0,-1)
private val photoClarityOffsets=intArrayOf(2,0,-2,0,0,2,0,-2,1,1,-1,1,1,-1,-1,-1)

private fun createPhotoGlowField(source:Bitmap,effects:PhotoEffects):PhotoGlowField? {
    if(effects.glowAmount<=0f)return null
    val width=(source.width/12).coerceIn(24,360)
    val height=(source.height/12).coerceIn(24,360)
    val scaled=Bitmap.createScaledBitmap(source,width,height,true)
    val sourcePixels=IntArray(width*height)
    scaled.getPixels(sourcePixels,0,width,0,0,width,height)
    if(scaled!==source)scaled.recycle()
    val field=FloatArray(sourcePixels.size*3)
    for(index in sourcePixels.indices) {
        val pixel=sourcePixels[index]
        val red=Color.red(pixel)/255f;val green=Color.green(pixel)/255f;val blue=Color.blue(pixel)/255f
        val luminance=.2126f*red+.7152f*green+.0722f*blue
        val threshold=.25f+effects.glowRange*.65f
        val highlight=((luminance-threshold)/(1f-threshold).coerceAtLeast(.01f)).coerceIn(0f,1f)
        val weight=when(effects.glowStyle) {
            PhotoGlowStyle.Diffusion -> .22f+.48f*luminance
            else -> highlight*highlight
        }
        val warmth=effects.glowWarmth
        field[index*3]=red*weight*(1f+warmth.coerceAtLeast(0f)*.45f)
        field[index*3+1]=green*weight*(1f-abs(warmth)*.08f)
        field[index*3+2]=blue*weight*(1f+(-warmth).coerceAtLeast(0f)*.45f)
        if(effects.glowStyle==PhotoGlowStyle.Halation) {
            field[index*3]*=1.35f
            field[index*3+2]*=.42f
        }
    }
    val directionalStyle=effects.glowStyle==PhotoGlowStyle.Motion || effects.glowStyle==PhotoGlowStyle.Streak
    val radius=(1+effects.glowSpread*7+(if(directionalStyle)effects.glowSoftness*5 else 0f)).roundToInt()
    val angle=Math.toRadians(effects.glowDirection.toDouble())
    val directions=when(effects.glowStyle) {
        PhotoGlowStyle.Motion -> listOf(angle)
        PhotoGlowStyle.Streak -> listOf(angle,angle+Math.PI/2)
        else -> emptyList()
    }
    if(directions.isEmpty()) {
        blurPhotoGlow(field,width,height,radius)
    } else {
        val original=field.copyOf()
        for(index in field.indices)field[index]=0f
        for(direction in directions) {
            val dx=cos(direction);val dy=sin(direction)
            for(y in 0 until height)for(x in 0 until width) {
                val target=(y*width+x)*3
                var total=0f
                var red=0f;var green=0f;var blue=0f
                for(step in -radius..radius) {
                    val sampleX=(x+dx*step).roundToInt().coerceIn(0,width-1)
                    val sampleY=(y+dy*step).roundToInt().coerceIn(0,height-1)
                    val weight=(radius+1-abs(step)).toFloat()
                    val sample=(sampleY*width+sampleX)*3
                    red+=original[sample]*weight;green+=original[sample+1]*weight;blue+=original[sample+2]*weight
                    total+=weight
                }
                field[target]+=red/(total*directions.size);field[target+1]+=green/(total*directions.size);field[target+2]+=blue/(total*directions.size)
            }
        }
    }
    return PhotoGlowField(width,height,IntArray(sourcePixels.size) { index ->
        val offset=index*3
        Color.rgb((field[offset]*255).roundToInt().coerceIn(0,255),(field[offset+1]*255).roundToInt().coerceIn(0,255),(field[offset+2]*255).roundToInt().coerceIn(0,255))
    })
}

private fun blurPhotoGlow(values:FloatArray,width:Int,height:Int,radius:Int) {
    if(radius<=0)return
    val horizontal=FloatArray(values.size)
    for(y in 0 until height)for(x in 0 until width) {
        val target=(y*width+x)*3
        var count=0
        for(offset in -radius..radius) {
            val sampleX=(x+offset).coerceIn(0,width-1);val sample=(y*width+sampleX)*3
            for(channel in 0..2)horizontal[target+channel]+=values[sample+channel]
            count++
        }
        for(channel in 0..2)horizontal[target+channel]/=count
    }
    java.util.Arrays.fill(values,0f)
    for(y in 0 until height)for(x in 0 until width) {
        val target=(y*width+x)*3
        var count=0
        for(offset in -radius..radius) {
            val sampleY=(y+offset).coerceIn(0,height-1);val sample=(sampleY*width+x)*3
            for(channel in 0..2)values[target+channel]+=horizontal[sample+channel]
            count++
        }
        for(channel in 0..2)values[target+channel]/=count
    }
}

private fun photoLuminance(pixel:Int):Float=(.2126f*Color.red(pixel)+.7152f*Color.green(pixel)+.0722f*Color.blue(pixel))/255f

private fun photoVignetteFactor(x:Int,y:Int,width:Int,height:Int,amount:Float,midpoint:Float,roundness:Float,feather:Float,highlights:Float,pixel:Int):Float {
    if(amount==0f)return 1f
    val nx=((x+.5f)/width-.5f)*2f
    val ny=((y+.5f)/height-.5f)*2f
    val aspect=width.toFloat()/height
    val distance=sqrt(nx*nx*(1f-roundness*.55f)+ny*ny*(1f+roundness*.55f)*aspect.coerceIn(.25f,4f).let { it*it })
    val edge=(distance-(.3f+midpoint*.55f)).coerceAtLeast(0f)
    val amountFactor=(edge/(.015f+feather*.65f)).coerceIn(0f,1f)*abs(amount)
    val protected=if(amount<0f)highlights*photoLuminance(pixel) else 0f
    return if(amount<0f)1f-amountFactor*(1f-protected*.8f) else 1f+amountFactor*.55f
}

private fun photoGlowPixel(field:PhotoGlowField?,x:Int,y:Int,width:Int,height:Int):Int {
    if(field==null)return 0
    val gx=(x.toLong()*field.width/width).toInt().coerceIn(0,field.width-1)
    val gy=(y.toLong()*field.height/height).toInt().coerceIn(0,field.height-1)
    return field.pixels[gy*field.width+gx]
}

internal suspend fun applyPhotoEffects(bitmap:Bitmap,all:PhotoEffects,subject:PhotoEffects=PhotoEffects(),background:PhotoEffects=PhotoEffects(),
    mask:Bitmap?=null,selection:PhotoRegion?=null) {
    if(all.isIdentity && subject.isIdentity && background.isIdentity)return
    require(!(subject.isIdentity.not() || background.isIdentity.not()) || mask!=null || selection!=null) { "先に被写体または領域を選択してください" }
    val width=bitmap.width;val height=bitmap.height
    val glowAll=createPhotoGlowField(bitmap,all)
    val glowSubject=createPhotoGlowField(bitmap,subject)
    val glowBackground=createPhotoGlowField(bitmap,background)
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
        fun fillEffectParams(e: PhotoEffects, out: FloatArray, base: Int) {
            out[base] = e.texture
            out[base + 1] = e.clarity
            out[base + 2] = e.dehaze
            out[base + 3] = e.vignette
            out[base + 4] = e.vignetteMidpoint
            out[base + 5] = e.vignetteRoundness
            out[base + 6] = e.vignetteFeather
            out[base + 7] = e.vignetteHighlights
            out[base + 8] = e.glowAmount
        }
        val params = FloatArray(27)
        fillEffectParams(all, params, 0)
        fillEffectParams(subject, params, 9)
        fillEffectParams(background, params, 18)
        if (EssentialCore.applyPhotoEffects(
                pixels = full,
                width = width,
                height = height,
                maskPixels = maskPixels,
                mw = mask?.width ?: 0,
                mh = mask?.height ?: 0,
                selection = sel,
                params = params,
                glowAll = glowAll?.pixels,
                gaw = glowAll?.width ?: 0,
                gah = glowAll?.height ?: 0,
                glowSubj = glowSubject?.pixels,
                gsw = glowSubject?.width ?: 0,
                gsh = glowSubject?.height ?: 0,
                glowBg = glowBackground?.pixels,
                gbw = glowBackground?.width ?: 0,
                gbh = glowBackground?.height ?: 0,
            )
        ) {
            bitmap.setPixels(full, 0, width, 0, 0, width, height)
            return
        }
    }
    val radius=2;val ringSize=radius*2+1
    val rows=Array(ringSize) { IntArray(width) }
    fun readRow(row:Int) { bitmap.getPixels(rows[row%ringSize],0,width,0,row,width,1) }
    for(row in 0..min(radius,height-1))readRow(row)
    val maskUpper=IntArray(mask?.width ?: 0);val maskLower=IntArray(mask?.width ?: 0)
    val sourceX=FloatArray(width) { ((it+.5f)*(mask?.width ?: 1)/width-.5f).coerceIn(0f,((mask?.width ?: 1)-1).coerceAtLeast(0).toFloat()) }
    val out=IntArray(width)
    fun pixelAt(x:Int,y:Int):Int=rows[y.coerceIn(0,height-1)%ringSize][x.coerceIn(0,width-1)]
    for(y in 0 until height) {
        currentCoroutineContext().ensureActive()
        val future=y+radius
        if(future<height && future>radius)readRow(future)
        val row=rows[y%ringSize]
        val upperRow:Float=if(mask!=null) {
            val sourceY=((y+.5f)*mask.height/height-.5f).coerceIn(0f,(mask.height-1).toFloat())
            val top=floor(sourceY).toInt();val lower=(top+1).coerceAtMost(mask.height-1)
            mask.getPixels(maskUpper,0,mask.width,0,top,mask.width,1)
            mask.getPixels(maskLower,0,mask.width,0,lower,mask.width,1)
            sourceY-top
        } else 0f
        for(x in 0 until width) {
            val original=row[x]
            if(original ushr 24==0) { out[x]=original;continue }
            val regionWeight=if(selection!=null && mask==null) {
                val u=(x+.5f)/width;val v=(y+.5f)/height
                if(u>=selection.left && u<selection.right && v>=selection.top && v<selection.bottom)1f else 0f
            } else if(mask!=null) {
                val position=sourceX[x];val left=position.toInt();val right=(left+1).coerceAtMost(mask.width-1);val blendX=position-left
                val lower=(maskLower[left] ushr 24)*(1f-blendX)+(maskLower[right] ushr 24)*blendX
                val upper=(maskUpper[left] ushr 24)*(1f-blendX)+(maskUpper[right] ushr 24)*blendX
                (upper*(1f-upperRow)+lower*upperRow)/255f
            } else 0f
            val texture=(all.texture+subject.texture*regionWeight+background.texture*(1f-regionWeight)).coerceIn(-1f,1f)
            val clarity=(all.clarity+subject.clarity*regionWeight+background.clarity*(1f-regionWeight)).coerceIn(-1f,1f)
            val dehaze=(all.dehaze+subject.dehaze*regionWeight+background.dehaze*(1f-regionWeight)).coerceIn(-1f,1f)
            val vignette=(all.vignette+subject.vignette*regionWeight+background.vignette*(1f-regionWeight)).coerceIn(-1f,1f)
            var vignetteSource=all;var vignetteStrength=abs(all.vignette)
            val subjectVignetteStrength=abs(subject.vignette)*regionWeight
            if(subjectVignetteStrength>vignetteStrength) { vignetteSource=subject;vignetteStrength=subjectVignetteStrength }
            val backgroundVignetteStrength=abs(background.vignette)*(1f-regionWeight)
            if(backgroundVignetteStrength>vignetteStrength)vignetteSource=background
            var red=Color.red(original).toFloat();var green=Color.green(original).toFloat();var blue=Color.blue(original).toFloat()
            if(texture!=0f || clarity!=0f) {
                val center=photoLuminance(original)*255f
                var textureTotal=0f;var textureCount=0
                var offsetIndex=0
                while(offsetIndex<photoTextureOffsets.size) {
                    textureTotal+=photoLuminance(pixelAt(x+photoTextureOffsets[offsetIndex],y+photoTextureOffsets[offsetIndex+1]))*255f
                    textureCount++;offsetIndex+=2
                }
                var clarityTotal=0f;var clarityCount=0
                offsetIndex=0
                while(offsetIndex<photoClarityOffsets.size) {
                    clarityTotal+=photoLuminance(pixelAt(x+photoClarityOffsets[offsetIndex],y+photoClarityOffsets[offsetIndex+1]))*255f
                    clarityCount++;offsetIndex+=2
                }
                val detail=(center-textureTotal/textureCount)*texture*.8f+(center-clarityTotal/clarityCount)*clarity*1.25f
                red+=detail;green+=detail;blue+=detail
            }
            if(dehaze!=0f) {
                val amount=dehaze
                if(amount>0f) {
                    val gain=1f+amount*.65f
                    red=128f+(red-128f)*gain;green=128f+(green-128f)*gain;blue=128f+(blue-128f)*gain
                    val luma=.2126f*red+.7152f*green+.0722f*blue;val saturation=1f+amount*.22f
                    red=luma+(red-luma)*saturation;green=luma+(green-luma)*saturation;blue=luma+(blue-luma)*saturation
                } else {
                    val veil=-amount*.32f
                    red=red*(1f-veil)+128f*veil;green=green*(1f-veil)+128f*veil;blue=blue*(1f-veil)+128f*veil
                }
            }
            val vignetteFactor=photoVignetteFactor(x,y,width,height,vignette,vignetteSource.vignetteMidpoint,vignetteSource.vignetteRoundness,
                vignetteSource.vignetteFeather,vignetteSource.vignetteHighlights,original)
            red*=vignetteFactor;green*=vignetteFactor;blue*=vignetteFactor
            val allGlow=photoGlowPixel(glowAll,x,y,width,height)
            val subjectGlow=photoGlowPixel(glowSubject,x,y,width,height)
            val backgroundGlow=photoGlowPixel(glowBackground,x,y,width,height)
            val localGlow=subject.glowAmount*regionWeight
            val backgroundGlowAmount=background.glowAmount*(1f-regionWeight)
            red+=(Color.red(allGlow)*all.glowAmount+Color.red(subjectGlow)*localGlow+Color.red(backgroundGlow)*backgroundGlowAmount)*.55f
            green+=(Color.green(allGlow)*all.glowAmount+Color.green(subjectGlow)*localGlow+Color.green(backgroundGlow)*backgroundGlowAmount)*.55f
            blue+=(Color.blue(allGlow)*all.glowAmount+Color.blue(subjectGlow)*localGlow+Color.blue(backgroundGlow)*backgroundGlowAmount)*.55f
            out[x]=Color.argb(Color.alpha(original),red.roundToInt().coerceIn(0,255),green.roundToInt().coerceIn(0,255),blue.roundToInt().coerceIn(0,255))
        }
        bitmap.setPixels(out,0,width,0,y,width,1)
    }
}
