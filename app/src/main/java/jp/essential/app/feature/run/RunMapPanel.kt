package jp.essential.app.feature.run

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.SemanticsPropertyKey
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import jp.essential.app.feature.widgets.WidgetGlass
import jp.essential.app.ui.LocalRadialGestureGate
import java.util.Locale

internal val RunMapZoom = SemanticsPropertyKey<Float>("RunMapZoom")
internal val RunMapPan = SemanticsPropertyKey<Offset>("RunMapPan")

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun RunMapPanel(regions: List<RunMapRegion>, journey: RunJourney, onMove: (Int) -> Unit) {
    val prefectures = remember(regions) { regions.map { it.prefecture } }
    val current = regions.first { it.prefecture.id == journey.currentId }
    val fraction = journey.fraction(prefectures)
    val animated by key(journey.currentId) {
        animateFloatAsState(fraction.toFloat(), spring(dampingRatio = 1f, stiffness = 180f), label = "都道府県の円形開拓")
    }
    val currentColor by animateColorAsState(if (journey.currentId in journey.completed) RunMint else RunOrange,
        spring(dampingRatio = 1f, stiffness = 180f), label = "県の達成色")
    var zoom by remember { mutableFloatStateOf(1f) }
    var pan by remember { mutableStateOf(Offset.Zero) }
    var viewport by remember { mutableStateOf(IntSize.Zero) }
    val radialGestureGate = LocalRadialGestureGate.current
    // 日本横断マップ表示・操作中は、一回転ジェスチャーによるアプリランチャーの誤発火を抑止する。
    DisposableEffect(radialGestureGate) {
        radialGestureGate?.acquireSuppression()
        onDispose { radialGestureGate?.releaseSuppression() }
    }
    WidgetGlass(1) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween) {
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(current.prefecture.name, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                Text(String.format(Locale.getDefault(), "%.1f%%", fraction * 100), color = RunOrange)
            }
            Text("${journey.completed.size} / 47", style = MaterialTheme.typography.labelLarge)
        }
        Box(Modifier.fillMaxWidth().aspectRatio(.92f).clip(RoundedCornerShape(22.dp))
            .background(Color(0xE5101D29)).onSizeChanged { viewport = it }.pointerInput(Unit) {
                // 変形されない表示領域で受け、一本指の移動を親リストへ渡さない。
                detectTransformGestures { centroid, movement, scaleChange, _ ->
                    val nextZoom = (zoom * scaleChange).coerceIn(1f, 4f)
                    val ratio = nextZoom / zoom
                    val focus = centroid - Offset(viewport.width / 2f, viewport.height / 2f)
                    // ピンチの中心にある地点を保ちながら、指の移動へ直接追従させる。
                    val nextPan = focus - (focus - pan) * ratio + movement
                    val limitX = maxOf(viewport.width * .35f, viewport.width * (nextZoom - 1f) / 2)
                    val limitY = maxOf(viewport.height * .35f, viewport.height * (nextZoom - 1f) / 2)
                    zoom = nextZoom
                    pan = Offset(nextPan.x.coerceIn(-limitX, limitX), nextPan.y.coerceIn(-limitY, limitY))
                }
            }) {
            Canvas(Modifier.fillMaxSize().graphicsLayer {
                scaleX = zoom; scaleY = zoom; translationX = pan.x; translationY = pan.y
            }.semantics {
                this[RunMapZoom] = zoom
                this[RunMapPan] = pan
                contentDescription = "日本地図、${current.prefecture.name}、開拓率${(fraction * 100).toInt()}%、${journey.completed.size}都道府県を達成"
            }) {
                val mapScale = minOf(size.width / 1000f, size.height / 1100f)
                scale(mapScale, mapScale, Offset.Zero) {
                    regions.forEach { region ->
                        val id = region.prefecture.id
                        val base = when {
                            id == journey.currentId -> Color(0xFF466B6B)
                            id in journey.completed -> RunMint
                            else -> Color(0xFF29454C)
                        }
                        drawPath(region.path, base)
                        if (id == journey.currentId && animated > 0f) {
                            clipPath(region.path) {
                                drawCircle(currentColor, region.radius(animated), region.center)
                            }
                        }
                        drawPath(region.path, Color(0xFFB5DACD).copy(alpha = if (id == journey.currentId) .95f else .45f),
                            style = Stroke(if (id == journey.currentId) 2.8f else 1.35f))
                    }
                    drawCircle(RunOrange.copy(alpha = .18f), 19f, current.center)
                    drawCircle(RunOrange, 7f, current.center)
                    drawCircle(Color.White, 3f, current.center)
                    // 沖縄の移動図を区切る折れ線。
                    drawLine(Color(0xFF6B8E99), Offset(38f, 335f), Offset(245f, 520f), 1.5f)
                }
            }
            if (zoom > 1.01f || pan != Offset.Zero) TextButton(onClick = { zoom = 1f; pan = Offset.Zero },
                modifier = Modifier.align(Alignment.TopEnd)) { Text("全体", color = Color.White) }
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            val filled = if (journey.currentId in journey.completed) current.prefecture.areaKm2 else
                journey.remainingArea(prefectures).coerceAtMost(current.prefecture.areaKm2)
            Text(String.format(Locale.getDefault(), "%.2f / %,.0f km²", filled, current.prefecture.areaKm2),
                style = MaterialTheme.typography.bodyMedium)
            if (journey.completed.size == 47) Text("全国制覇", color = RunMint, fontWeight = FontWeight.Bold)
        }
        if (journey.currentId in journey.completed && journey.completed.size < 47) {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                RunBorders.neighbors(journey.currentId).forEach { id ->
                    val next = prefectures.first { it.id == id }
                    FilterChip(selected = id in journey.completed, onClick = { onMove(id) },
                        label = { Text(if (id in journey.completed) "${next.name} ↩" else "${next.name} →") })
                }
            }
        }
    }
}
