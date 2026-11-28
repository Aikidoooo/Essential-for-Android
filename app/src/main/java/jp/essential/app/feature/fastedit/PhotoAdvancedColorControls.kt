package jp.essential.app.feature.fastedit

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.*
import androidx.compose.ui.unit.dp
import kotlin.math.min
import kotlin.math.roundToInt

/** 共通の補正パネル内でRGBと各チャンネルの制御点を直接操作する。 */
@Composable
internal fun PhotoCurveControls(value: PhotoCurves, onChange: (PhotoCurves) -> Unit) {
    var parametricMode by remember { mutableStateOf(false) }
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.Center) {
        FilterChip(selected=!parametricMode,onClick={parametricMode=false},label={Text("ポイント")},modifier=Modifier.testTag("photo-curve-mode-point"))
        Spacer(Modifier.width(8.dp))
        FilterChip(selected=parametricMode,onClick={parametricMode=true},label={Text("パラメトリック")},modifier=Modifier.testTag("photo-curve-mode-parametric"))
    }
    if(parametricMode) {
        PhotoParametricCurveControls(value.parametric) { onChange(value.copy(parametric=it)) }
        return
    }
    var channel by remember { mutableIntStateOf(0) }
    var selectedPoint by remember { mutableIntStateOf(2) }
    val curve = value.channel(channel)
    val selectedIndex = selectedPoint.coerceIn(0, curve.controlPoints.lastIndex)
    val selected = curve.controlPoints[selectedIndex]
    val latestCurves = rememberUpdatedState(value)
    val latestChange = rememberUpdatedState(onChange)
    val color = listOf(Color.White, Color(0xFFFF6E78), Color(0xFF71D599), Color(0xFF75A5FF))[channel]
    val hitRadius = with(androidx.compose.ui.platform.LocalDensity.current) { 24.dp.toPx() }
    val doubleTapSlop = android.view.ViewConfiguration.get(androidx.compose.ui.platform.LocalView.current.context)
        .scaledDoubleTapSlop.toFloat()
    val doubleTapRadius = min(doubleTapSlop, hitRadius)
    fun updatePoint(index: Int, input: Float, output: Float) {
        val latest = latestCurves.value
        val liveCurve = latest.channel(channel)
        latestChange.value(latest.withChannel(channel, liveCurve.movePoint(index.coerceIn(0, liveCurve.controlPoints.lastIndex), input, output)))
    }
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
        listOf("RGB", "R", "G", "B").forEachIndexed { index, label ->
            FilterChip(selected = channel == index, onClick = { channel = index }, label = { Text(label) }, modifier = Modifier.testTag("photo-curve-channel-$index"))
        }
    }
    Canvas(Modifier.fillMaxWidth().height(172.dp).testTag("photo-curve-graph")
        .semantics { contentDescription = "トーンカーブ"; stateDescription = "${curve.controlPoints.size}点" }
        .pointerInput(channel, hitRadius, doubleTapRadius) {
            var previousTapTime = 0L
            var previousTapPosition: Offset? = null
            awaitEachGesture {
                val down = awaitFirstDown(requireUnconsumed = false)
                var currentCurves = latestCurves.value
                var movingIndex: Int? = null
                val liveCurve = currentCurves.channel(channel)
                val nearest = nearestPhotoCurvePoint(liveCurve, down.position, size.width.toFloat(), size.height.toFloat())
                val lastTap = previousTapPosition
                val deltaFromLastTap = lastTap?.let { down.position - it }
                val doubleTap = down.uptimeMillis - previousTapTime <= viewConfiguration.doubleTapTimeoutMillis &&
                    deltaFromLastTap != null &&
                    deltaFromLastTap.x * deltaFromLastTap.x + deltaFromLastTap.y * deltaFromLastTap.y <=
                    doubleTapRadius * doubleTapRadius
                var doubleTapIndex: Int? = null
                if (nearest.second <= hitRadius * hitRadius) {
                    movingIndex = nearest.first
                    selectedPoint = nearest.first
                    if (doubleTap) doubleTapIndex = nearest.first
                } else if (photoCurveDistanceSquared(liveCurve, down.position, size.width.toFloat(), size.height.toFloat()) <= hitRadius * hitRadius) {
                    val input = (down.position.x / size.width).coerceIn(0f, 1f)
                    val next = liveCurve.addPoint(input)
                    if (next.controlPoints.size > liveCurve.controlPoints.size) {
                        movingIndex = next.controlPoints.indexOfFirst { kotlin.math.abs(it.x - input) <= PhotoCurve.MIN_POINT_GAP }
                            .coerceAtLeast(0)
                        selectedPoint = movingIndex!!
                        currentCurves = currentCurves.withChannel(channel, next)
                        latestChange.value(currentCurves)
                    }
                }
                val slop = viewConfiguration.touchSlop
                val slopSquared = slop * slop
                var dragging = false
                var change = down
                while (change.pressed) {
                    change = awaitPointerEvent().changes.firstOrNull { it.id == down.id } ?: break
                    if (!change.pressed) break
                    val deltaX = change.position.x - down.position.x
                    val deltaY = change.position.y - down.position.y
                    if (!dragging && deltaX * deltaX + deltaY * deltaY > slopSquared) dragging = true
                    if (dragging) {
                        movingIndex?.let { index ->
                            val curveAtIndex = currentCurves.channel(channel)
                            val moved = curveAtIndex.movePoint(index, change.position.x / size.width, 1f - change.position.y / size.height)
                            currentCurves = currentCurves.withChannel(channel, moved)
                            latestChange.value(currentCurves)
                            change.consume()
                        }
                    }
                }
                if (doubleTapIndex != null && !dragging) {
                    val index = doubleTapIndex!!
                    val curveAtIndex = currentCurves.channel(channel)
                    if (index in 1 until curveAtIndex.controlPoints.lastIndex) {
                        currentCurves = currentCurves.withChannel(channel, curveAtIndex.removePoint(index))
                        latestChange.value(currentCurves)
                        selectedPoint = (index - 1).coerceAtLeast(0)
                    }
                    previousTapTime = 0L
                    previousTapPosition = null
                } else if (dragging) {
                    previousTapTime = 0L
                    previousTapPosition = null
                } else {
                    previousTapTime = down.uptimeMillis
                    previousTapPosition = down.position
                }
            }
        }) {
        for (index in 0..4) {
            val fraction = index / 4f
            drawLine(Color(0xFF39424D), Offset(size.width * fraction, 0f), Offset(size.width * fraction, size.height))
            drawLine(Color(0xFF39424D), Offset(0f, size.height * fraction), Offset(size.width, size.height * fraction))
        }
        drawLine(Color.Gray.copy(alpha = .4f), Offset(0f, size.height), Offset(size.width, 0f))
        val path = Path()
        for (step in 0..128) {
            val input = step / 128f
            val point = Offset(input * size.width, (1f - curve.sample(input)) * size.height)
            if (step == 0) path.moveTo(point.x, point.y) else path.lineTo(point.x, point.y)
        }
        drawPath(path, color, style = Stroke(2.dp.toPx()))
        curve.controlPoints.forEachIndexed { index, point ->
            drawCircle(color, if (selectedIndex == index) 6.dp.toPx() else 4.dp.toPx(), Offset(point.x * size.width, (1f-point.y) * size.height))
        }
    }
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        Text("入力 ${(selected.x * 255).roundToInt()}")
    TextButton(onClick = {
        val index = selectedIndex
        if (index in 1 until curve.controlPoints.lastIndex) {
            val nextCurve = curve.removePoint(index)
            onChange(value.withChannel(channel, nextCurve))
            selectedPoint = (index - 1).coerceAtLeast(0)
        }
    }, enabled = selectedIndex in 1 until curve.controlPoints.lastIndex,
            modifier = Modifier.testTag("photo-curve-delete-point")) { Text("点を削除") }
    }
    PhotoAdjustmentControl("出力", "${(selected.y*255).roundToInt()}", selected.y, 0f..1f, "photo-curve-output") {
        updatePoint(selectedIndex, selected.x, it)
    }
    TextButton(onClick = { onChange(value.withChannel(channel, PhotoCurve())) }) { Text("カーブをリセット") }
}

@Composable
private fun PhotoParametricCurveControls(value: PhotoParametricCurve, onChange: (PhotoParametricCurve) -> Unit) {
    var selectedRegion by remember { mutableIntStateOf(0) }
    val labels=remember { listOf("シャドウ","ダーク","ライト","ハイライト") }
    val latestValue=rememberUpdatedState(value)
    val latestChange=rememberUpdatedState(onChange)
    val hitRadius=with(androidx.compose.ui.platform.LocalDensity.current) { 24.dp.toPx() }
    val controlPositions=remember { floatArrayOf(.2f,.4f,.6f,.8f) }
    val amount=value.value(selectedRegion)
    Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.SpaceEvenly) {
        labels.forEachIndexed { index,label ->
            FilterChip(selected=selectedRegion==index,onClick={selectedRegion=index},label={Text(label)},modifier=Modifier.testTag("photo-parametric-region-$index"))
        }
    }
    Canvas(Modifier.fillMaxWidth().height(172.dp).testTag("photo-curve-graph")
        .semantics { contentDescription="パラメトリックカーブ";stateDescription="${labels[selectedRegion]} ${(amount*100).roundToInt()}%" }
        .pointerInput(hitRadius) {
            awaitEachGesture {
                val down=awaitFirstDown(requireUnconsumed=false)
                val x=(down.position.x/size.width).coerceIn(0f,1f)
                val live=latestValue.value
                val nearest=controlPositions.indices.minByOrNull { index ->
                    val dx=controlPositions[index]*size.width-down.position.x
                    val dy=(1f-live.sample(controlPositions[index]))*size.height-down.position.y
                    dx*dx+dy*dy
                } ?: 0
                val dx=controlPositions[nearest]*size.width-down.position.x
                val dy=(1f-live.sample(controlPositions[nearest]))*size.height-down.position.y
                val region=if(dx*dx+dy*dy<=hitRadius*hitRadius)nearest else ((x*5f).toInt()-1).coerceIn(0,3)
                selectedRegion=region
                val startAmount=live.value(region)
                val slop=viewConfiguration.touchSlop
                var dragging=false
                var change=down
                while(change.pressed) {
                    change=awaitPointerEvent().changes.firstOrNull { it.id==down.id } ?: break
                    if(!change.pressed)break
                    val deltaX=change.position.x-down.position.x
                    val deltaY=change.position.y-down.position.y
                    if(!dragging && deltaX*deltaX+deltaY*deltaY>slop*slop)dragging=true
                    if(dragging) {
                        val deltaAmount=(down.position.y-change.position.y)/size.height/PhotoParametricCurve.MAX_OUTPUT_OFFSET
                        latestChange.value(latestValue.value.withValue(region,startAmount+deltaAmount))
                        change.consume()
                    }
                }
            }
        }) {
        for(index in 0..4) {
            val fraction=index/4f
            drawLine(Color(0xFF39424D),Offset(size.width*fraction,0f),Offset(size.width*fraction,size.height))
            drawLine(Color(0xFF39424D),Offset(0f,size.height*fraction),Offset(size.width,size.height*fraction))
        }
        drawLine(Color.Gray.copy(alpha=.4f),Offset(0f,size.height),Offset(size.width,0f))
        val path=Path()
        for(step in 0..128) {
            val tone=step/128f
            val point=Offset(tone*size.width,(1f-value.sample(tone))*size.height)
            if(step==0)path.moveTo(point.x,point.y) else path.lineTo(point.x,point.y)
        }
        drawPath(path,Color.White,style=Stroke(2.dp.toPx()))
        controlPositions.forEachIndexed { index,position ->
            drawCircle(Color.White,if(selectedRegion==index)6.dp.toPx() else 4.dp.toPx(),Offset(position*size.width,(1f-value.sample(position))*size.height))
        }
    }
    PhotoAdjustmentControl("量","${(amount*100).roundToInt()}",amount,-1f..1f,"photo-curve-parametric-amount") {
        onChange(value.withValue(selectedRegion,it))
    }
    TextButton(onClick={onChange(PhotoParametricCurve())},modifier=Modifier.testTag("photo-curve-parametric-reset")) { Text("カーブをリセット") }
}

private fun nearestPhotoCurvePoint(curve: PhotoCurve, location: Offset, width: Float, height: Float): Pair<Int, Float> {
    val index = curve.controlPoints.indices.minByOrNull { pointIndex ->
        val point = curve.controlPoints[pointIndex]
        val dx = point.x * width - location.x
        val dy = (1f - point.y) * height - location.y
        dx * dx + dy * dy
    } ?: 0
    val point = curve.controlPoints[index]
    val dx = point.x * width - location.x
    val dy = (1f - point.y) * height - location.y
    return index to (dx * dx + dy * dy)
}

private fun photoCurveDistanceSquared(curve: PhotoCurve, location: Offset, width: Float, height: Float): Float {
    var minimum = Float.POSITIVE_INFINITY
    var previous = Offset(0f, (1f - curve.sample(0f)) * height)
    for (step in 1..128) {
        val input = step / 128f
        val next = Offset(input * width, (1f - curve.sample(input)) * height)
        minimum = min(minimum, photoSegmentDistanceSquared(location, previous, next))
        previous = next
    }
    return minimum
}

private fun photoSegmentDistanceSquared(point: Offset, start: Offset, end: Offset): Float {
    val dx = end.x - start.x
    val dy = end.y - start.y
    val lengthSquared = dx * dx + dy * dy
    if (lengthSquared == 0f) {
        val offset = point - start
        return offset.x * offset.x + offset.y * offset.y
    }
    val progress = (((point.x - start.x) * dx + (point.y - start.y) * dy) / lengthSquared).coerceIn(0f, 1f)
    val offsetX = point.x - (start.x + progress * dx)
    val offsetY = point.y - (start.y + progress * dy)
    return offsetX * offsetX + offsetY * offsetY
}

/** 色域をスウォッチで選び、同じ位置の3操作で色相・彩度・輝度を編集する。 */
@Composable
internal fun PhotoMixerControls(
    value: PhotoColorMixer,
    onTargetAdjust: ((PhotoMixerParameter) -> Unit)? = null,
    onChange: (PhotoColorMixer) -> Unit
) {
    var selectedBand by remember { mutableIntStateOf(0) }
    var targetParameter by remember { mutableStateOf(PhotoMixerParameter.Hue) }
    val names = listOf("レッド", "オレンジ", "イエロー", "グリーン", "アクア", "ブルー", "パープル", "マゼンタ")
    val colors = listOf(0xFFFF5668, 0xFFFFA44F, 0xFFFFE16C, 0xFF72D992, 0xFF67D9D2, 0xFF6C9AFF, 0xFFAF83EF, 0xFFED7DC0)
    val band = value.bands[selectedBand]
    fun update(next: PhotoColorBand) = onChange(PhotoColorMixer(value.bands.toMutableList().apply { set(selectedBand, next) }))
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
        colors.forEachIndexed { index, color ->
            Box(Modifier.size(30.dp).clip(CircleShape).background(Color(color))
                .border(if(selectedBand == index) 3.dp else 0.dp, Color.White, CircleShape)
                .clickable { selectedBand = index }.semantics { contentDescription = names[index]; selected = selectedBand == index }
                .testTag("photo-mixer-band-$index"))
        }
    }
    if (onTargetAdjust != null) {
        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            PhotoMixerParameter.values().forEach { parameter ->
                FilterChip(
                    selected = targetParameter == parameter,
                    onClick = { targetParameter = parameter },
                    label = { Text(parameter.label) },
                    modifier = Modifier.testTag("photo-mixer-target-${parameter.name.lowercase()}")
                )
            }
        }
        TextButton(
            onClick = { onTargetAdjust(targetParameter) },
            modifier = Modifier.fillMaxWidth().testTag("photo-mixer-target-start")
        ) { Text("画像上で調整") }
    }
    PhotoAdjustmentControl("色相", "${(band.hue*30).roundToInt()}°", band.hue, -1f..1f, "photo-mixer-hue") { update(band.copy(hue=it)) }
    PhotoAdjustmentControl("彩度", "${(band.saturation*100).roundToInt()}", band.saturation, -1f..1f, "photo-mixer-saturation") { update(band.copy(saturation=it)) }
    PhotoAdjustmentControl("輝度", "${(band.luminance*100).roundToInt()}", band.luminance, -1f..1f, "photo-mixer-luminance") { update(band.copy(luminance=it)) }
    TextButton(onClick = { onChange(PhotoColorMixer()) }) { Text("ミキサーをリセット") }
}
