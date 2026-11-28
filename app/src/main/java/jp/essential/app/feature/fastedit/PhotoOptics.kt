package jp.essential.app.feature.fastedit

import android.graphics.Bitmap
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlin.math.hypot
import kotlin.math.roundToInt

/** 手動で調整する光学補正値を保持する。 */
internal data class PhotoOptics(
    val distortion:Float=0f,
    val chromaticAberration:Float=0f,
    val vignette:Float=0f,
    val removeChromaticAberration:Boolean=false
) {
    init {
        require(listOf(distortion,chromaticAberration,vignette).all { it.isFinite() && it in -1f..1f })
    }
    val isIdentity get()=distortion==0f && chromaticAberration==0f && vignette==0f && !removeChromaticAberration
}

/** 写真表示と入力で共通する、光学補正後の座標変換を提供する。 */
internal object PhotoOpticsGeometry {
    fun displayPoint(source:PhotoPoint,optics:PhotoOptics,aspect:Float):PhotoPoint {
        if(optics.distortion==0f)return source
        require(aspect.isFinite() && aspect>0f)
        val coefficient=boundedRadialCoefficient(optics.distortion*.08f,aspect)
        val x=(source.x-.5f)*aspect
        val y=source.y-.5f
        val factor=1f+coefficient*(x*x+y*y)
        return PhotoPoint(.5f+x*factor/aspect,.5f+y*factor)
    }

    fun sourcePoint(display:PhotoPoint,optics:PhotoOptics,aspect:Float):PhotoPoint {
        if(optics.distortion==0f)return display
        require(aspect.isFinite() && aspect>0f)
        val normalizedX=(display.x-.5f)*aspect
        val normalizedY=display.y-.5f
        val radius=hypot(normalizedX,normalizedY)
        if(radius<1e-7f)return display
        val coefficient=boundedRadialCoefficient(optics.distortion*.08f,aspect)
        val sourceRadius=inverseRadialRadius(radius,coefficient,maxOpticsRadius(aspect)*1.5f)
        val scale=sourceRadius/radius
        return PhotoPoint(.5f+normalizedX*scale/aspect,.5f+normalizedY*scale)
    }
}

private fun maxOpticsRadius(aspect:Float)=hypot(aspect*.5f,.5f)

private fun boundedRadialCoefficient(value:Float,aspect:Float):Float {
    val radiusSquared=(aspect*aspect+1f)*.25f
    val monotonicMinimum=-.6f/(3f*radiusSquared*2.25f)
    return maxOf(value,monotonicMinimum)
}

private fun inverseRadialRadius(target:Float,coefficient:Float,maxSourceRadius:Float):Float {
    if(target<1e-7f || coefficient==0f)return target
    var radius=target
    repeat(8) {
        val radiusSquared=radius*radius
        val derivative=1f+3f*coefficient*radiusSquared
        if(derivative<.35f)return@repeat
        val mapped=radius*(1f+coefficient*radiusSquared)
        radius=(radius-(mapped-target)/derivative).coerceIn(0f,maxSourceRadius)
    }
    return radius
}

internal data class PhotoChromaticOffsets(val redPixels:Float=0f,val bluePixels:Float=0f) {
    val isZero get()=redPixels==0f && bluePixels==0f
}

private data class PhotoChromaticEdgeSample(
    val x:Float,
    val y:Float,
    val radialX:Float,
    val radialY:Float,
    val radiusWeight:Float,
    val greenX:Float,
    val greenY:Float,
    val greenMagnitude:Float
)

/** RGBエッジのずれを放射方向の標本から推定する。 */
internal object PhotoChromaticAberrationEstimator {
    fun estimate(pixels:IntArray,width:Int,height:Int):PhotoChromaticOffsets {
        require(width>0 && height>0 && pixels.size==Math.multiplyExact(width,height))
        if(minOf(width,height)<12)return PhotoChromaticOffsets()
        val centerX=(width-1)*.5f
        val centerY=(height-1)*.5f
        val maximumRadius=hypot(width*.5f,height*.5f).toFloat()
        val step=kotlin.math.ceil(kotlin.math.sqrt(width.toDouble()*height/6000.0)).toInt().coerceAtLeast(1)
        val samples=ArrayList<PhotoChromaticEdgeSample>(6000)
        for(y in 2 until height-2 step step) {
            for(x in 2 until width-2 step step) {
                val index=y*width+x
                if(pixels[index] ushr 24<240)continue
                val greenX=((pixels[index+1] ushr 8 and 255)-(pixels[index-1] ushr 8 and 255)).toFloat()
                val greenY=((pixels[index+width] ushr 8 and 255)-(pixels[index-width] ushr 8 and 255)).toFloat()
                val greenMagnitude=hypot(greenX.toDouble(),greenY.toDouble()).toFloat()
                if(greenMagnitude<10f)continue
                val dx=x-centerX
                val dy=y-centerY
                val radius=hypot(dx.toDouble(),dy.toDouble()).toFloat()
                if(radius<maximumRadius*.12f)continue
                samples+=PhotoChromaticEdgeSample(x.toFloat(),y.toFloat(),dx/radius,dy/radius,
                    (radius/maximumRadius).coerceIn(0f,1f),greenX,greenY,greenMagnitude)
            }
        }
        if(samples.size<24)return PhotoChromaticOffsets()
        val maxShift=(minOf(width,height)*.04f).coerceIn(.5f,4f)
        val candidates=FloatArray(17) { index -> -maxShift+2f*maxShift*index/16f }
        return PhotoChromaticOffsets(
            estimateChannel(pixels,width,height,samples,16,candidates,maxShift),
            estimateChannel(pixels,width,height,samples,0,candidates,maxShift)
        )
    }

    private fun estimateChannel(
        pixels:IntArray,
        width:Int,
        height:Int,
        samples:List<PhotoChromaticEdgeSample>,
        channelShift:Int,
        candidates:FloatArray,
        maxShift:Float
    ):Float {
        val losses=FloatArray(candidates.size)
        val weights=FloatArray(candidates.size)
        for(candidateIndex in candidates.indices) {
            val candidate=candidates[candidateIndex]
            for(sample in samples) {
                val shift=candidate*sample.radiusWeight
                val shiftedX=sample.x+sample.radialX*shift
                val shiftedY=sample.y+sample.radialY*shift
                if(shiftedX<1f || shiftedX>width-2f || shiftedY<1f || shiftedY>height-2f)continue
                val channelX=sampleChromaticChannel(pixels,width,height,shiftedX+1f,shiftedY,channelShift)-
                    sampleChromaticChannel(pixels,width,height,shiftedX-1f,shiftedY,channelShift)
                val channelY=sampleChromaticChannel(pixels,width,height,shiftedX,shiftedY+1f,channelShift)-
                    sampleChromaticChannel(pixels,width,height,shiftedX,shiftedY-1f,channelShift)
                val channelMagnitude=hypot(channelX.toDouble(),channelY.toDouble()).toFloat()
                val alignment=if(channelMagnitude<1e-3f)0f else
                    ((channelX*sample.greenX+channelY*sample.greenY)/(channelMagnitude*sample.greenMagnitude)).coerceIn(-1f,1f)
                val contrastPenalty=kotlin.math.abs(channelMagnitude-sample.greenMagnitude)/
                    (channelMagnitude+sample.greenMagnitude).coerceAtLeast(1f)
                val weight=sample.greenMagnitude.coerceAtMost(96f)
                losses[candidateIndex]+=(1f-alignment+contrastPenalty*.08f)*weight
                weights[candidateIndex]+=weight
            }
        }
        if(weights.all { it<=0f })return 0f
        for(index in losses.indices)losses[index]=if(weights[index]>0f)losses[index]/weights[index] else Float.POSITIVE_INFINITY
        val bestIndex=losses.indices.minByOrNull { losses[it] } ?: return 0f
        val baseline=losses[candidates.indices.minByOrNull { kotlin.math.abs(candidates[it]) } ?: 0]
        if(!baseline.isFinite() || baseline<=1e-5f || bestIndex==candidates.size/2)return 0f
        if((baseline-losses[bestIndex])/baseline<.015f)return 0f
        var shift=candidates[bestIndex]
        if(bestIndex in 1 until candidates.lastIndex) {
            val previous=losses[bestIndex-1]
            val center=losses[bestIndex]
            val next=losses[bestIndex+1]
            val curvature=previous-2f*center+next
            if(curvature>1e-5f) {
                val correction=(.5f*(previous-next)/curvature).coerceIn(-.5f,.5f)
                shift+=correction*(candidates[1]-candidates[0])
            }
        }
        return (shift*.85f).coerceIn(-maxShift,maxShift)
    }
}

private fun sampleChromaticChannel(pixels:IntArray,width:Int,height:Int,x:Float,y:Float,shift:Int):Float {
    val left=x.toInt().coerceIn(0,width-1)
    val top=y.toInt().coerceIn(0,height-1)
    val right=(left+1).coerceAtMost(width-1)
    val bottom=(top+1).coerceAtMost(height-1)
    val horizontal=x-left
    val vertical=y-top
    fun channel(px:Int,py:Int)=pixels[py*width+px] ushr shift and 255
    val upper=channel(left,top)+(channel(right,top)-channel(left,top))*horizontal
    val lower=channel(left,bottom)+(channel(right,bottom)-channel(left,bottom))*horizontal
    return upper+(lower-upper)*vertical
}

/** 描画済み画像へ歪み・色ずれ・周辺光量の手動補正を適用する。 */
internal suspend fun applyPhotoOptics(bitmap:Bitmap,optics:PhotoOptics):Bitmap {
    if(optics.isIdentity)return bitmap
    require(bitmap.config==Bitmap.Config.ARGB_8888)
    val width=bitmap.width
    val height=bitmap.height
    val aspect=width.toFloat()/height
    val sourcePixels=IntArray(Math.multiplyExact(width,height))
    bitmap.getPixels(sourcePixels,0,width,0,0,width,height)
    val row=IntArray(width)
    val distortion=boundedRadialCoefficient(optics.distortion*.08f,aspect)
    val fringe=optics.chromaticAberration*.015f
    val hasFringe=fringe!=0f
    val baseMap=if(distortion!=0f)PhotoRadialLookup(distortion,aspect) else null
    val redMap=if(hasFringe)PhotoRadialLookup(boundedRadialCoefficient(distortion+fringe,aspect),aspect) else null
    val blueMap=if(hasFringe)PhotoRadialLookup(boundedRadialCoefficient(distortion-fringe,aspect),aspect) else null
    val baseCoordinates=baseMap?.let { FloatArray(width*2) }
    val redCoordinates=redMap?.let { FloatArray(width*2) }
    val blueCoordinates=blueMap?.let { FloatArray(width*2) }
    val automaticOffsets=if(optics.removeChromaticAberration)PhotoChromaticAberrationEstimator.estimate(sourcePixels,width,height) else null
    val maximumRadius=maxOpticsRadius(aspect)
    val maxRadiusSquared=maxOpticsRadius(aspect).let { it*it }
    for(y in 0 until height) {
        currentCoroutineContext().ensureActive()
        val destinationY=(y+.5f)/height
        for(x in 0 until width) {
            val destinationX=(x+.5f)/width
            val offset=x*2
            val normalizedX=(destinationX-.5f)*aspect
            val normalizedY=destinationY-.5f
            val radius=hypot(normalizedX,normalizedY)
            baseMap?.writeSourceCoordinate(normalizedX,normalizedY,radius,aspect,baseCoordinates!!,offset)
            val baseColor=if(baseMap==null)sourcePixels[y*width+x]
                else samplePixel(sourcePixels,width,height,baseCoordinates!![offset],baseCoordinates[offset+1])
            val alpha=baseColor ushr 24 and 255
            if(alpha==0) {
                row[x]=0
                continue
            }
            var red=baseColor ushr 16 and 255
            var green=baseColor ushr 8 and 255
            var blue=baseColor and 255
            if(redMap!=null && blueMap!=null) {
                redMap.writeSourceCoordinate(normalizedX,normalizedY,radius,aspect,redCoordinates!!,offset)
                blueMap.writeSourceCoordinate(normalizedX,normalizedY,radius,aspect,blueCoordinates!!,offset)
            }
            if(redMap!=null || blueMap!=null || automaticOffsets?.isZero==false) {
                val baseX=baseCoordinates?.get(offset) ?: destinationX
                val baseY=baseCoordinates?.get(offset+1) ?: destinationY
                var redX=redCoordinates?.get(offset) ?: baseX
                var redY=redCoordinates?.get(offset+1) ?: baseY
                var blueX=blueCoordinates?.get(offset) ?: baseX
                var blueY=blueCoordinates?.get(offset+1) ?: baseY
                automaticOffsets?.takeUnless { it.isZero }?.let { offsets ->
                    val radialX=(baseX-.5f)*aspect
                    val radialY=baseY-.5f
                    val sourceRadius=hypot(radialX.toDouble(),radialY.toDouble()).toFloat()
                    if(sourceRadius>1e-7f) {
                        val radiusWeight=(sourceRadius/maximumRadius).coerceIn(0f,1f)
                        val redShift=offsets.redPixels*radiusWeight
                        val blueShift=offsets.bluePixels*radiusWeight
                        redX+=redShift*radialX/sourceRadius/width
                        redY+=redShift*radialY/sourceRadius/height
                        blueX+=blueShift*radialX/sourceRadius/width
                        blueY+=blueShift*radialY/sourceRadius/height
                    }
                }
                red=sampleChannel(sourcePixels,width,height,redX,redY,16)
                blue=sampleChannel(sourcePixels,width,height,blueX,blueY,0)
            }
            val edgeWeight=(radius*radius/maxRadiusSquared).coerceIn(0f,1f)
            val brightness=1f+optics.vignette*edgeWeight
            red=(red*brightness).roundToInt().coerceIn(0,255)
            green=(green*brightness).roundToInt().coerceIn(0,255)
            blue=(blue*brightness).roundToInt().coerceIn(0,255)
            row[x]=(alpha shl 24) or (red shl 16) or (green shl 8) or blue
        }
        bitmap.setPixels(row,0,width,0,y,width,1)
    }
    return bitmap
}

private class PhotoRadialLookup(private val coefficient:Float,aspect:Float) {
    private val maxRadius=maxOpticsRadius(aspect)
    private val radii=FloatArray(4097)

    init {
        val maxSourceRadius=maxRadius*1.5f
        for(index in radii.indices) {
            val target=maxRadius*index/(radii.lastIndex)
            radii[index]=inverseRadialRadius(target,coefficient,maxSourceRadius)
        }
    }

    fun writeSourceCoordinate(normalizedX:Float,normalizedY:Float,targetRadius:Float,aspect:Float,result:FloatArray,offset:Int) {
        if(targetRadius<1e-7f) {
            result[offset]=.5f
            result[offset+1]=.5f
            return
        }
        val position=(targetRadius/maxRadius)*radii.lastIndex
        val lower=position.toInt().coerceIn(0,radii.lastIndex-1)
        val fraction=position-lower
        val sourceRadius=radii[lower]+(radii[lower+1]-radii[lower])*fraction
        val scale=sourceRadius/targetRadius
        result[offset]=.5f+normalizedX*scale/aspect
        result[offset+1]=.5f+normalizedY*scale
    }
}

private fun samplePixel(pixels:IntArray,width:Int,height:Int,x:Float,y:Float):Int {
    val pixelX=x*(width-1)
    val pixelY=y*(height-1)
    if(pixelX<0f || pixelX>width-1f || pixelY<0f || pixelY>height-1f)return 0
    val left=pixelX.toInt().coerceIn(0,width-1)
    val top=pixelY.toInt().coerceIn(0,height-1)
    val right=(left+1).coerceAtMost(width-1)
    val bottom=(top+1).coerceAtMost(height-1)
    val horizontal=pixelX-left
    val vertical=pixelY-top
    val topLeft=pixels[top*width+left]
    val topRight=pixels[top*width+right]
    val bottomLeft=pixels[bottom*width+left]
    val bottomRight=pixels[bottom*width+right]
    val alphaTop=interpolate(topLeft ushr 24 and 255,topRight ushr 24 and 255,horizontal)
    val alphaBottom=interpolate(bottomLeft ushr 24 and 255,bottomRight ushr 24 and 255,horizontal)
    val alpha=interpolate(alphaTop,alphaBottom,vertical)
    val red=interpolatePremultiplied(topLeft ushr 16 and 255,topRight ushr 16 and 255,
        bottomLeft ushr 16 and 255,bottomRight ushr 16 and 255,
        topLeft ushr 24 and 255,topRight ushr 24 and 255,bottomLeft ushr 24 and 255,bottomRight ushr 24 and 255,horizontal,vertical)
    val green=interpolatePremultiplied(topLeft ushr 8 and 255,topRight ushr 8 and 255,
        bottomLeft ushr 8 and 255,bottomRight ushr 8 and 255,
        topLeft ushr 24 and 255,topRight ushr 24 and 255,bottomLeft ushr 24 and 255,bottomRight ushr 24 and 255,horizontal,vertical)
    val blue=interpolatePremultiplied(topLeft and 255,topRight and 255,bottomLeft and 255,bottomRight and 255,
        topLeft ushr 24 and 255,topRight ushr 24 and 255,bottomLeft ushr 24 and 255,bottomRight ushr 24 and 255,horizontal,vertical)
    return (alpha shl 24) or (red shl 16) or (green shl 8) or blue
}

private fun sampleChannel(pixels:IntArray,width:Int,height:Int,x:Float,y:Float,shift:Int):Int {
    val pixelX=x*(width-1)
    val pixelY=y*(height-1)
    if(pixelX<0f || pixelX>width-1f || pixelY<0f || pixelY>height-1f)return 0
    val left=pixelX.toInt().coerceIn(0,width-1)
    val top=pixelY.toInt().coerceIn(0,height-1)
    val right=(left+1).coerceAtMost(width-1)
    val bottom=(top+1).coerceAtMost(height-1)
    val horizontal=pixelX-left
    val vertical=pixelY-top
    val topLeft=pixels[top*width+left];val topRight=pixels[top*width+right]
    val bottomLeft=pixels[bottom*width+left];val bottomRight=pixels[bottom*width+right]
    return interpolatePremultiplied(topLeft ushr shift and 255,topRight ushr shift and 255,
        bottomLeft ushr shift and 255,bottomRight ushr shift and 255,
        topLeft ushr 24 and 255,topRight ushr 24 and 255,bottomLeft ushr 24 and 255,bottomRight ushr 24 and 255,horizontal,vertical)
}

private fun interpolatePremultiplied(
    topLeft:Int,topRight:Int,bottomLeft:Int,bottomRight:Int,
    alphaTopLeft:Int,alphaTopRight:Int,alphaBottomLeft:Int,alphaBottomRight:Int,
    horizontal:Float,vertical:Float
):Int {
    val upperAlpha=alphaTopLeft+(alphaTopRight-alphaTopLeft)*horizontal
    val lowerAlpha=alphaBottomLeft+(alphaBottomRight-alphaBottomLeft)*horizontal
    val alpha=upperAlpha+(lowerAlpha-upperAlpha)*vertical
    if(alpha<1e-4f)return 0
    val upperColor=topLeft*alphaTopLeft+(topRight*alphaTopRight-topLeft*alphaTopLeft)*horizontal
    val lowerColor=bottomLeft*alphaBottomLeft+(bottomRight*alphaBottomRight-bottomLeft*alphaBottomLeft)*horizontal
    return ((upperColor+(lowerColor-upperColor)*vertical)/alpha).roundToInt().coerceIn(0,255)
}

private fun interpolate(first:Int,second:Int,fraction:Float)=
    (first+(second-first)*fraction).roundToInt().coerceIn(0,255)

@Composable
internal fun PhotoOpticsControls(optics:PhotoOptics,onChange:(PhotoOptics)->Unit) {
    Row(Modifier.fillMaxWidth().padding(vertical=4.dp),horizontalArrangement=Arrangement.SpaceBetween) {
        Text("色収差を自動除去",fontSize=14.sp)
        Switch(optics.removeChromaticAberration,{onChange(optics.copy(removeChromaticAberration=it))},
            modifier=Modifier.testTag("photo-optics-auto-chromatic-aberration"))
    }
    PhotoAdjustmentControl("歪み補正","${(optics.distortion*100).roundToInt()}%",optics.distortion,-1f..1f,"photo-optics-distortion") {
        onChange(optics.copy(distortion=it))
    }
    PhotoAdjustmentControl("色収差補正","${(optics.chromaticAberration*100).roundToInt()}%",optics.chromaticAberration,-1f..1f,"photo-optics-chromatic-aberration") {
        onChange(optics.copy(chromaticAberration=it))
    }
    PhotoAdjustmentControl("周辺光量補正","${(optics.vignette*100).roundToInt()}%",optics.vignette,-1f..1f,"photo-optics-vignette") {
        onChange(optics.copy(vignette=it))
    }
}
