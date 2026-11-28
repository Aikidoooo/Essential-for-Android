package jp.essential.app.feature.fastedit

import android.graphics.Bitmap
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.AnimationVector1D
import androidx.compose.animation.core.exponentialDecay
import androidx.compose.animation.core.spring
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsPropertyKey
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import jp.essential.app.ui.LocalSystemMotionScale
import jp.essential.app.ui.scaledSpringStiffness
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

private data class PhotoQuickSelectDab(val x:Float,val y:Float,val seed:Int,val radius:Float)

internal val PhotoQuickSelectPanXKey = SemanticsPropertyKey<Float>("PhotoQuickSelectPanX")

/** 筆跡上の複数地点から、近似色が連続する領域を選び、硬さを外周alphaへ反映する。 */
internal suspend fun photoQuickSelectAlpha(width:Int,height:Int,points:List<PhotoPoint>,diameterPx:Float,hardness:Float,
    tolerance:Float=.14f,readRow:(Int,IntArray)->Unit):ByteArray = withContext(Dispatchers.Default) {
    require(width in 1..4096 && height in 1..4096 && width.toLong()*height<=16_777_216L)
    require(points.isNotEmpty() && points.size<=2048 && points.all { it.x.isFinite() && it.y.isFinite() })
    require(diameterPx.isFinite() && diameterPx in 1f..max(width,height).toFloat()*2f)
    require(hardness.isFinite() && hardness in 0f..1f && tolerance.isFinite() && tolerance in 0f..1f)
    val radius=diameterPx*.5f
    val spacing=max(1f,radius*.4f)
    val dabs=ArrayList<PhotoQuickSelectDab>()
    val seedPixels=IntArray(width)
    var cachedSeedRow=-1
    fun append(x:Float,y:Float) {
        require(dabs.size<8192) { "筆跡が長すぎます" }
        val px=x.coerceIn(0f,1f)*(width-1)
        val py=y.coerceIn(0f,1f)*(height-1)
        val seedY=py.roundToInt().coerceIn(0,height-1)
        if(seedY!=cachedSeedRow) {
            readRow(seedY,seedPixels)
            cachedSeedRow=seedY
        }
        val seedX=px.roundToInt().coerceIn(0,width-1)
        val seed=seedPixels[seedX]
        if(seed ushr 24>0)dabs.add(PhotoQuickSelectDab(px,py,seed,radius))
    }
    append(points.first().x,points.first().y)
    for(index in 1 until points.size) {
        val from=points[index-1];val to=points[index]
        val dx=(to.x-from.x)*(width-1);val dy=(to.y-from.y)*(height-1)
        val steps=ceil(hypot(dx,dy)/spacing).toInt().coerceAtLeast(1)
        require(dabs.size+steps<=8192) { "筆跡が長すぎます" }
        for(step in 1..steps) {
            val fraction=step.toFloat()/steps
            append(from.x+(to.x-from.x)*fraction,from.y+(to.y-from.y)*fraction)
        }
    }
    require(dabs.isNotEmpty()) { "透明部分からは選択できません" }
    // 長い筆跡も、等間隔に抽出した色見本を使って画像全体を一回だけ分類する。
    val sampleStep=ceil(dabs.size/64f).toInt().coerceAtLeast(1)
    val samples=dabs.indices.filter { it%sampleStep==0 }.map { dabs[it].seed }.toIntArray()
    val acceptedColors=BooleanArray(32*32*32)
    val quantizationTolerance=(tolerance+.05f).coerceAtMost(1f)
    for(red in 0 until 32)for(green in 0 until 32)for(blue in 0 until 32) {
        val color=0xff000000.toInt() or ((red*8+4) shl 16) or ((green*8+4) shl 8) or (blue*8+4)
        if(samples.any { photoMagicWandColorMatches(color,it,quantizationTolerance) })
            acceptedColors[(red shl 10) or (green shl 5) or blue]=true
    }
    val pixelCount=width*height
    val matching=ByteArray((pixelCount+7)/8)
    val rowPixels=IntArray(width)
    val context=currentCoroutineContext()
    for(y in 0 until height) {
        context.ensureActive()
        readRow(y,rowPixels)
        for(x in rowPixels.indices) {
            val color=rowPixels[x]
            if(color ushr 24==0)continue
            val key=(((color ushr 16 and 255) ushr 3) shl 10) or (((color ushr 8 and 255) ushr 3) shl 5) or ((color and 255) ushr 3)
            if(acceptedColors[key]) {
                val pixel=y*width+x
                matching[pixel ushr 3]=(matching[pixel ushr 3].toInt() or (1 shl (pixel and 7))).toByte()
            }
        }
    }
    val seeds=IntArray(dabs.size)
    var seedCount=0
    dabs.forEach { dab ->
        val color=dab.seed
        val key=(((color ushr 16 and 255) ushr 3) shl 10) or (((color ushr 8 and 255) ushr 3) shl 5) or ((color and 255) ushr 3)
        val index=dab.y.roundToInt().coerceIn(0,height-1)*width+dab.x.roundToInt().coerceIn(0,width-1)
        if(acceptedColors[key] && photoMagicWandMatches(matching,index))seeds[seedCount++]=index
    }
    require(seedCount>0) { "筆跡上に選択できる画素がありません" }
    val states=photoMagicWandComponents(width,height,matching,seeds.copyOf(seedCount))
    val featherRadius=((1f-hardness)*min(12f,radius)).roundToInt()
    val distance=ByteArray(pixelCount) { 255.toByte() }
    if(featherRadius>0) {
        val limit=featherRadius*3
        for(y in 0 until height) {
            context.ensureActive()
            for(x in 0 until width) {
                val index=y*width+x
                if(photoMagicWandState(states,index)!=2)continue
                if(x==0 || x==width-1 || y==0 || y==height-1 ||
                    photoMagicWandState(states,index-1)!=2 || photoMagicWandState(states,index+1)!=2 ||
                    photoMagicWandState(states,index-width)!=2 || photoMagicWandState(states,index+width)!=2)distance[index]=0
            }
        }
        fun relax(index:Int,neighbor:Int,weight:Int) {
            if(neighbor !in 0 until pixelCount || photoMagicWandState(states,neighbor)!=2)return
            val candidate=(distance[neighbor].toInt() and 255)+weight
            if(candidate<(distance[index].toInt() and 255))distance[index]=candidate.coerceAtMost(255).toByte()
        }
        for(y in 0 until height)for(x in 0 until width) {
            val index=y*width+x
            if(photoMagicWandState(states,index)!=2)continue
            if(x>0)relax(index,index-1,3)
            if(y>0)relax(index,index-width,3)
            if(x>0 && y>0)relax(index,index-width-1,4)
            if(x+1<width && y>0)relax(index,index-width+1,4)
        }
        for(y in height-1 downTo 0)for(x in width-1 downTo 0) {
            val index=y*width+x
            if(photoMagicWandState(states,index)!=2)continue
            if(x+1<width)relax(index,index+1,3)
            if(y+1<height)relax(index,index+width,3)
            if(x+1<width && y+1<height)relax(index,index+width+1,4)
            if(x>0 && y+1<height)relax(index,index+width-1,4)
        }
        val maxDistance=limit.toFloat()
        return@withContext ByteArray(pixelCount) { index ->
            if(photoMagicWandState(states,index)!=2)0 else {
                val progress=((distance[index].toInt() and 255)/maxDistance).coerceIn(0f,1f)
                val smooth=progress*progress*(3f-2f*progress)
                (smooth*255f).roundToInt().toByte()
            }
        }
    }
    ByteArray(pixelCount) { index -> if(photoMagicWandState(states,index)==2)0xff.toByte() else 0 }
}

/** Bitmap行読み込みを使い、画素全体のInt配列を追加で確保しない。 */
internal suspend fun photoQuickSelectSelection(source:Bitmap,points:List<PhotoPoint>,diameterPx:Float,hardness:Float):PhotoLayerMask {
    val alpha=photoQuickSelectAlpha(source.width,source.height,points,diameterPx,hardness) { y,row ->
        source.getPixels(row,0,source.width,0,y,source.width,1)
    }
    return PhotoLayerMask(rasterAlpha=PhotoRasterAlpha.fromAlpha(source.width,source.height,alpha))
}

/** ズームに応じ、画面固定ブラシのsource pixel径を算出する。 */
internal fun photoQuickSelectBrushDiameterInSource(brushSizePx:Float,viewportWidth:Float,imageWidth:Int,zoom:Float,smartScale:Boolean):Float {
    require(brushSizePx.isFinite() && brushSizePx>0f && viewportWidth.isFinite() && viewportWidth>0f && imageWidth>0)
    require(zoom.isFinite() && zoom>0f)
    return brushSizePx/(viewportWidth*(if(smartScale)zoom else 1f))*imageWidth
}

/** Photo選択シートから使う、筆跡追従式の境界選択画面。 */
@Composable
internal fun PhotoQuickSelectEditor(source:Bitmap,initialSelection:PhotoLayerMask?,onCancel:()->Unit,onApply:(PhotoLayerMask)->Unit) {
    var brushSize by remember(source) { mutableFloatStateOf(44f) }
    var hardness by remember(source) { mutableFloatStateOf(.7f) }
    var brushSmartScale by remember(source) { mutableStateOf(true) }
    var zoom by remember(source) { mutableFloatStateOf(1f) }
    var pan by remember(source) { mutableStateOf(Offset.Zero) }
    val panX=remember(source) { Animatable(0f) }
    val panY=remember(source) { Animatable(0f) }
    var panMotionJob by remember(source) { mutableStateOf<Job?>(null) }
    val panDecay=remember { exponentialDecay<Float>(frictionMultiplier=1.15f) }
    var selection by remember(source,initialSelection) { mutableStateOf(initialSelection) }
    var mergeMode by remember(source,initialSelection) { mutableStateOf(PhotoSelectionMergeMode.Replace) }
    var preview by remember { mutableStateOf<Bitmap?>(null) }
    var selecting by remember(source,initialSelection) { mutableStateOf(initialSelection!=null) }
    var error by remember { mutableStateOf<String?>(null) }
    val live=remember { mutableStateListOf<PhotoPoint>() }
    val undo=remember(source,initialSelection) { mutableStateListOf<PhotoLayerMask?>() }
    val redo=remember(source,initialSelection) { mutableStateListOf<PhotoLayerMask?>() }
    val scope=rememberCoroutineScope()
    val image=remember(source) { source.asImageBitmap() }
    val currentZoom by rememberUpdatedState(zoom)
    val currentSelecting by rememberUpdatedState(selecting)
    val currentSelection by rememberUpdatedState(selection)
    val currentMergeMode by rememberUpdatedState(mergeMode)
    val currentHardness by rememberUpdatedState(hardness)
    val currentSmartScale by rememberUpdatedState(brushSmartScale)
    val currentMotionScale by rememberUpdatedState(LocalSystemMotionScale.current)
    val density=androidx.compose.ui.platform.LocalDensity.current
    val brushSizePx=with(density) { brushSize.dp.toPx() }
    val currentBrushSizePx by rememberUpdatedState(brushSizePx)

    LaunchedEffect(source,initialSelection) {
        val mask=initialSelection ?: return@LaunchedEffect
        try { preview=renderPhotoMagicWandPreview(source,mask) }
        catch(exception:CancellationException) { throw exception }
        catch(exception:Exception) { error=exception.message ?: "選択を表示できませんでした" }
        finally { selecting=false }
    }
    DisposableEffect(preview) {
        val bitmap=preview
        onDispose { bitmap?.takeUnless { it.isRecycled }?.recycle() }
    }

    EditorToolSheet(onDismissRequest=onCancel) {
        Column(Modifier.fillMaxWidth().heightIn(max=680.dp).padding(horizontal=18.dp,vertical=8.dp)
            .testTag("photo-selection-quick-select"),verticalArrangement=Arrangement.spacedBy(8.dp)) {
            Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.SpaceBetween) {
                Box(Modifier.weight(1f),contentAlignment=Alignment.Center) { EditorPanelTitle("クイック選択") }
                Row {
                    TextButton(onClick={
                        if(undo.isNotEmpty()) {
                            val target=undo.removeAt(undo.lastIndex);redo.add(selection);selecting=true
                            scope.launch {
                                try { preview=target?.let { renderPhotoMagicWandPreview(source,it) };selection=target }
                                catch(exception:CancellationException) { throw exception }
                                catch(exception:Exception) { error=exception.message ?: "選択を表示できませんでした" }
                                finally { selecting=false }
                            }
                        }
                    },enabled=undo.isNotEmpty() && !selecting,modifier=Modifier.testTag("photo-selection-quick-select-undo")) { Text("戻す") }
                    TextButton(onClick={
                        if(redo.isNotEmpty()) {
                            val target=redo.removeAt(redo.lastIndex);undo.add(selection);selecting=true
                            scope.launch {
                                try { preview=target?.let { renderPhotoMagicWandPreview(source,it) };selection=target }
                                catch(exception:CancellationException) { throw exception }
                                catch(exception:Exception) { error=exception.message ?: "選択を表示できませんでした" }
                                finally { selecting=false }
                            }
                        }
                    },enabled=redo.isNotEmpty() && !selecting,modifier=Modifier.testTag("photo-selection-quick-select-redo")) { Text("やり直す") }
                }
            }
            BoxWithConstraints(Modifier.fillMaxWidth().height(260.dp),contentAlignment=Alignment.Center) {
                val aspect=source.width.toFloat()/source.height
                val width=minOf(maxWidth,maxHeight*aspect)
                Box(Modifier.width(width).aspectRatio(aspect).clipToBounds().testTag("photo-selection-quick-select-canvas")
                    .pointerInput(source) {
                        awaitEachGesture {
                            val down=awaitFirstDown();down.consume()
                            panMotionJob?.cancel();panMotionJob=null
                            live.clear()
                            var wasTransform=false
                            var previousCentroid:Offset?=null
                            var previousSpan=0f
                            val velocityTracker=VelocityTracker()
                            val zoomAtGestureStart=currentZoom
                            var gestureZoom=currentZoom
                            var gesturePan=pan
                            fun sourcePoint(position:Offset):PhotoPoint {
                                val center=Offset(size.width*.5f,size.height*.5f)
                                val point=(position-center-gesturePan)/gestureZoom+center
                                return PhotoPoint((point.x/size.width).coerceIn(0f,1f),(point.y/size.height).coerceIn(0f,1f))
                            }
                            fun add(position:Offset) {
                                val point=sourcePoint(position)
                                if(live.lastOrNull()!=point) {
                                    if(live.size>=2048) {
                                        val reduced=live.filterIndexed { index,_->index%2==0 }
                                        live.clear();live.addAll(reduced)
                                    }
                                    live.add(point)
                                }
                            }
                            add(down.position)
                            try {
                                while(true) {
                                    val event=awaitPointerEvent()
                                    val pressed=event.changes.filter { it.pressed }
                                    if(pressed.size>=2) {
                                        wasTransform=true
                                        val centroid=Offset(pressed.sumOf { it.position.x.toDouble() }.toFloat()/pressed.size,
                                            pressed.sumOf { it.position.y.toDouble() }.toFloat()/pressed.size)
                                        val span=pressed.map {
                                            val delta=it.position-centroid
                                            hypot(delta.x.toDouble(),delta.y.toDouble())
                                        }.average().toFloat().coerceAtLeast(1f)
                                        val prior=previousCentroid
                                        if(prior!=null) {
                                            val nextZoom=(gestureZoom*(span/previousSpan.coerceAtLeast(1f))).coerceIn(1f,4f)
                                            val center=Offset(size.width*.5f,size.height*.5f)
                                            val imageFocus=(prior-center-gesturePan)/gestureZoom
                                            val nextPan=centroid-center-imageFocus*nextZoom
                                            val maxX=(nextZoom-1f)*size.width*.5f
                                            val maxY=(nextZoom-1f)*size.height*.5f
                                            gestureZoom=nextZoom
                                            gesturePan=Offset(nextPan.x.coerceIn(-maxX,maxX),nextPan.y.coerceIn(-maxY,maxY))
                                            pan=gesturePan;zoom=gestureZoom
                                        }
                                        if(prior==null)velocityTracker.resetTracking()
                                        velocityTracker.addPosition(pressed.first().uptimeMillis,centroid)
                                        previousCentroid=centroid;previousSpan=span
                                        event.changes.forEach { it.consume() }
                                    } else {
                                        previousCentroid=null
                                        if(pressed.size==1 && !wasTransform) {
                                            add(pressed.first().position)
                                            event.changes.forEach { it.consume() }
                                        }
                                    }
                                    if(pressed.isEmpty()) {
                                        if(wasTransform && abs(gestureZoom-zoomAtGestureStart)<=zoomAtGestureStart*.015f) {
                                            val velocity=velocityTracker.calculateVelocity()
                                            val maxX=(gestureZoom-1f)*size.width*.5f
                                            val maxY=(gestureZoom-1f)*size.height*.5f
                                            val edge=with(density) { 14.dp.toPx() }
                                            val minimumVelocity=with(density) { 56.dp.toPx() }
                                            val maximumVelocity=with(density) { 6000.dp.toPx() }
                                            val motionScale=currentMotionScale
                                            val panAtRelease=gesturePan
                                            panMotionJob=scope.launch {
                                                panX.snapTo(panAtRelease.x);panY.snapTo(panAtRelease.y)
                                                suspend fun settleAxis(animatable:Animatable<Float,AnimationVector1D>,speed:Float,limit:Float,
                                                    update:(Float)->Unit) {
                                                    val lower=-limit;val upper=limit
                                                    if(motionScale<=0f || limit<=.5f) {
                                                        animatable.updateBounds(lower,upper)
                                                        animatable.snapTo(animatable.value.coerceIn(lower,upper))
                                                        update(animatable.value)
                                                        return
                                                    }
                                                    animatable.updateBounds(lower-edge,upper+edge)
                                                    val safeSpeed=speed.coerceIn(-maximumVelocity,maximumVelocity)
                                                    if(abs(safeSpeed)>=minimumVelocity)animatable.animateDecay(safeSpeed,panDecay) { update(value) }
                                                    val target=animatable.value.coerceIn(lower,upper)
                                                    if(animatable.value!=target)animatable.animateTo(target,spring(dampingRatio=.9f,
                                                        stiffness=scaledSpringStiffness(420f,motionScale))) { update(value) }
                                                    animatable.updateBounds(lower,upper)
                                                    update(animatable.value)
                                                }
                                                launch { settleAxis(panX,velocity.x,maxX) { pan=Offset(it,panY.value) } }
                                                launch { settleAxis(panY,velocity.y,maxY) { pan=Offset(panX.value,it) } }
                                            }
                                        } else if(!wasTransform && live.isNotEmpty() && !currentSelecting) {
                                            val points=live.toList()
                                            val widthInSource=photoQuickSelectBrushDiameterInSource(currentBrushSizePx,size.width.toFloat(),source.width,
                                                gestureZoom,currentSmartScale)
                                            selecting=true;error=null
                                            scope.launch {
                                                try {
                                                    val area=photoQuickSelectSelection(source,points,widthInSource,currentHardness)
                                                    val next=when(currentMergeMode) {
                                                        PhotoSelectionMergeMode.Replace -> area
                                                        PhotoSelectionMergeMode.Add -> currentSelection?.let { mergePhotoMagicWandSelection(it,area,PhotoMaskOperation.Add) } ?: area
                                                        PhotoSelectionMergeMode.Subtract -> currentSelection?.let { mergePhotoMagicWandSelection(it,area,PhotoMaskOperation.Subtract) } ?: area
                                                        PhotoSelectionMergeMode.Intersect -> area
                                                    }
                                                    val nextPreview=renderPhotoMagicWandPreview(source,next)
                                                    undo.add(currentSelection);redo.clear();selection=next;preview=nextPreview
                                                } catch(exception:CancellationException) { throw exception }
                                                catch(exception:Exception) { error=exception.message ?: "選択を更新できませんでした" }
                                                finally { selecting=false;live.clear() }
                                            }
                                        } else live.clear()
                                        break
                                    }
                                }
                            } finally { if(wasTransform || selecting)live.clear() }
                        }
                    }) {
                    Box(Modifier.fillMaxSize().graphicsLayer {
                        scaleX=zoom;scaleY=zoom;translationX=pan.x;translationY=pan.y
                    }.semantics { this[PhotoQuickSelectPanXKey]=pan.x }.testTag("photo-selection-quick-select-transformed")) {
                        Image(image,null,Modifier.fillMaxSize(),contentScale=ContentScale.FillBounds)
                        preview?.let { bitmap ->
                            Image(bitmap.asImageBitmap(),null,Modifier.fillMaxSize().testTag("photo-selection-quick-select-preview"),
                                contentScale=ContentScale.FillBounds,colorFilter=ColorFilter.tint(Color(0x995AC8FA),BlendMode.SrcIn))
                        }
                        Canvas(Modifier.fillMaxSize()) {
                            if(live.isNotEmpty()) {
                                val strokeWidth=currentBrushSizePx/if(brushSmartScale)zoom else 1f
                                val points=live.map { Offset(it.x*size.width,it.y*size.height) }
                                if(points.size==1)drawCircle(Color(0xAA72E5A3),strokeWidth*.5f,points.first())
                                else for(index in 1 until points.size)drawLine(Color(0xAA72E5A3),points[index-1],points[index],strokeWidth,
                                    cap=androidx.compose.ui.graphics.StrokeCap.Round)
                            }
                        }
                    }
                    if(selecting)CircularProgressIndicator(Modifier.align(Alignment.Center).testTag("photo-selection-quick-select-progress"))
                }
            }
            error?.let { Text(it,Modifier.testTag("photo-selection-quick-select-error")) }
            PhotoAdjustmentControl("サイズ","${brushSize.roundToInt()}dp",brushSize,8f..120f,"photo-selection-quick-select-size") { brushSize=it }
            PhotoAdjustmentControl("硬さ","${(hardness*100).roundToInt()}%",hardness,0f..1f,"photo-selection-quick-select-hardness") { hardness=it }
            Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),horizontalArrangement=Arrangement.spacedBy(6.dp),verticalAlignment=Alignment.CenterVertically) {
                FilterChip(selected=brushSmartScale,onClick={brushSmartScale=!brushSmartScale},enabled=!selecting,
                    label={Text("画面固定")},modifier=Modifier.testTag("photo-selection-quick-select-smart-scale"))
                Text("${(zoom*100).roundToInt()}%",Modifier.testTag("photo-selection-quick-select-zoom"))
                listOf(PhotoSelectionMergeMode.Replace,PhotoSelectionMergeMode.Add,PhotoSelectionMergeMode.Subtract).forEach { mode ->
                    FilterChip(selected=mergeMode==mode,onClick={mergeMode=mode},enabled=!selecting && (mode==PhotoSelectionMergeMode.Replace || selection!=null),
                        label={Text(mode.label)},modifier=Modifier.testTag("photo-selection-quick-select-mode-${mode.name.lowercase()}"))
                }
            }
            EditorPanelActions(onCancel,{selection?.let(onApply)},"photo-selection-quick-select-apply",enabled=selection!=null && !selecting,
                cancelTag="photo-selection-quick-select-cancel")
        }
    }
}
