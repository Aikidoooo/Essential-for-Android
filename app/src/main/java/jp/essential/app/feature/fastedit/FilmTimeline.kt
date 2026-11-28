package jp.essential.app.feature.fastedit

import android.graphics.Bitmap
import android.graphics.Paint
import androidx.compose.foundation.*
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.*
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.sp
import kotlin.math.*

/** 中央の再生ヘッドを固定し、素材と目盛りを指に遅延なく追従させる。 */
@Composable
internal fun FilmTimeline(duration: Long, position: Long, settings: FastEditSettings, thumbnails: List<Bitmap>, waveform: FloatArray?,
    selected: Boolean, enabled: Boolean, zoom: Float, onSelect: () -> Unit, onSeek: (Long) -> Unit,
    onTrimStart: () -> Unit, onTrimChange: (FastEditSettings) -> Unit, onTrimEnd: () -> Unit, onImport: () -> Unit, height: Dp = 206.dp) {
    val scroll = rememberScrollState()
    val density = LocalDensity.current
    val currentSettings by rememberUpdatedState(settings)
    val currentSeek by rememberUpdatedState(onSeek)
    val currentChange by rememberUpdatedState(onTrimChange)
    val currentTrimStart by rememberUpdatedState(onTrimStart)
    val currentTrimEnd by rememberUpdatedState(onTrimEnd)
    BoxWithConstraints(
        Modifier
            .fillMaxWidth()
            .height(height)
            .padding(horizontal = 8.dp)
            .clip(RoundedCornerShape(16.dp))
            .background(Color(0xFF0E1117))
            .border(0.8.dp, Color.White.copy(alpha = 0.09f), RoundedCornerShape(16.dp))
            .testTag("film-timeline"),
    ) {
        val trackTop = (height - 76.dp) / 2 + 12.dp
        val trackWidth = (duration / 1000f * 36f * zoom).coerceIn(220f, 16000f).dp
        val trackPixels = with(density) { trackWidth.toPx() }
        val pixelsPerMillis = trackPixels / duration.coerceAtLeast(1)
        val half = maxWidth / 2
        val halfPixels = with(density) { half.toPx() }
        LaunchedEffect(scroll.value, scroll.isScrollInProgress) {
            if (scroll.isScrollInProgress && enabled) currentSeek((scroll.value / pixelsPerMillis).toLong().coerceIn(0, duration))
        }
        LaunchedEffect(position, trackPixels) {
            if (!scroll.isScrollInProgress) scroll.scrollTo((position * pixelsPerMillis).roundToInt().coerceAtLeast(0))
        }
        Canvas(Modifier.fillMaxSize()) { drawRect(Color(0xFF12161E), Offset(0f, trackTop.toPx()), androidx.compose.ui.geometry.Size(size.width, 76.dp.toPx())) }
        Column(Modifier.horizontalScroll(scroll, enabled = enabled).width(trackWidth + maxWidth)) {
            val rulerPaint = remember(density) {
                Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    color = android.graphics.Color.rgb(166, 176, 194)
                    textSize = with(density) { 10.sp.toPx() }
                    fontFeatureSettings = "tnum"
                }
            }
            Canvas(Modifier.fillMaxWidth().height(32.dp)) {
                drawRect(Color(0xFF12161E))
                val step = max(2000L, (duration / 60 / 2000 + 1) * 2000)
                var time = 0L
                while (time <= duration) {
                    val x = halfPixels + time * pixelsPerMillis
                    drawContext.canvas.nativeCanvas.drawText(filmTime(time), x + 4.dp.toPx(), 19.dp.toPx(), rulerPaint)
                    drawLine(Color(0xFF566278), Offset(x, 22.dp.toPx()), Offset(x, 31.dp.toPx()), 1.2.dp.toPx())
                    time += step
                }
            }
            Row(Modifier.padding(top = (trackTop - 32.dp).coerceAtLeast(0.dp))) {
                Spacer(Modifier.width(half))
                Box(Modifier.width(trackWidth).height(72.dp)
                    .pointerInput(enabled) { if (enabled) detectTapGestures { onSelect() } }
                    .semantics { contentDescription = "動画クリップ。タップで編集ツールを表示" }.testTag("film-clip")) {
                    Column(Modifier.fillMaxSize().clip(RoundedCornerShape(5.dp)).background(Color(0xFF0D3447))) {
                        Row(Modifier.weight(1f).fillMaxWidth()) {
                            if (thumbnails.isEmpty()) Spacer(Modifier.fillMaxSize().background(Color(0xFF222222)))
                            else thumbnails.forEach { bitmap -> Image(bitmap.asImageBitmap(), contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.weight(1f).fillMaxHeight()) }
                        }
                        Canvas(Modifier.fillMaxWidth().height(26.dp)) {
                            drawLine(Color(0xFF63C5EF).copy(alpha = .45f), Offset(0f, size.height / 2), Offset(size.width, size.height / 2), 1.dp.toPx())
                            waveform?.let { peaks ->
                                val path = Path()
                                peaks.forEachIndexed { index, amplitude ->
                                    val x = index * size.width / (peaks.size - 1).coerceAtLeast(1)
                                    val y = size.height * (.5f - amplitude * .43f)
                                    if (index == 0) path.moveTo(x, y) else path.lineTo(x, y)
                                }
                                for (index in peaks.indices.reversed()) path.lineTo(index * size.width / (peaks.size - 1).coerceAtLeast(1), size.height * (.5f + peaks[index] * .43f))
                                path.close()
                                drawPath(path, Color(0xFF3D9CD4).copy(alpha = .7f))
                                drawPath(path, Color(0xFF8BDCFF), style = Stroke(1.dp.toPx()))
                            }
                        }
                    }
                    Canvas(Modifier.fillMaxSize()) {
                        val start = currentSettings.start * size.width
                        val end = currentSettings.end * size.width
                        drawRect(Color.Black.copy(alpha = .66f), size = androidx.compose.ui.geometry.Size(start, size.height))
                        drawRect(Color.Black.copy(alpha = .66f), Offset(end, 0f), androidx.compose.ui.geometry.Size(size.width - end, size.height))
                        drawRect(if (selected) Color.White else Color(0xFF27627A), Offset(start, 0f), androidx.compose.ui.geometry.Size(end - start, size.height), style = Stroke(if (selected) 2.dp.toPx() else 1.dp.toPx()))
                    }
                    if (selected) for (left in listOf(true, false)) {
                        val fraction = if (left) settings.start else settings.end
                        Box(Modifier.offset(x = trackWidth * fraction - 6.dp).width(12.dp).fillMaxHeight().clip(RoundedCornerShape(4.dp)).background(Color.White)
                            .testTag(if (left) "film-trim-start" else "film-trim-end")
                            .semantics { contentDescription = if (left) "トリミング開始位置" else "トリミング終了位置" }
                            .pointerInput(trackPixels, enabled) {
                                var edge = 0f
                                if (enabled) detectHorizontalDragGestures(onDragStart = {
                                    edge = if (left) currentSettings.start else currentSettings.end
                                    currentTrimStart()
                                }, onDragEnd = { currentTrimEnd() }, onDragCancel = { currentTrimEnd() }) { change, amount ->
                                    change.consume()
                                    val current = currentSettings
                                    edge = (edge + amount / trackPixels).coerceIn(if (left) 0f else current.start + .01f, if (left) current.end - .01f else 1f)
                                    currentChange(if (left) current.copy(start = edge) else current.copy(end = edge))
                                }
                            }, contentAlignment = Alignment.Center) {
                            Box(Modifier.width(2.dp).height(20.dp).background(Color.Black))
                        }
                    }
                }
                Spacer(Modifier.width(half))
            }
        }
        Canvas(Modifier.fillMaxSize()) {
            val headX = size.width / 2
            val capTop = 6.dp.toPx()
            val capBottom = 18.dp.toPx()
            val capHalfW = 5.dp.toPx()
            val capPath = Path().apply {
                moveTo(headX - capHalfW, capTop)
                lineTo(headX + capHalfW, capTop)
                lineTo(headX + capHalfW, capBottom - 3.dp.toPx())
                lineTo(headX, capBottom + 2.dp.toPx())
                lineTo(headX - capHalfW, capBottom - 3.dp.toPx())
                close()
            }
            drawLine(Color.Black.copy(alpha = 0.55f), Offset(headX, capBottom), Offset(headX, size.height), 4.dp.toPx())
            drawPath(capPath, EditorAccent)
            drawLine(Color.White, Offset(headX, capBottom), Offset(headX, size.height), 2.dp.toPx())
        }
        Box(
            Modifier
                .align(Alignment.CenterEnd)
                .padding(end = 12.dp)
                .size(40.dp)
                .editorStudioPill(14, accented = true)
                .clickable(enabled = enabled, role = Role.Button, onClick = onImport)
                .semantics { contentDescription = "別の素材を参照" },
            contentAlignment = Alignment.Center,
        ) { FilmIconImage(FilmIcon.Add) }
    }
}

internal fun filmTime(millis: Long): String = java.lang.String.format(java.util.Locale.ROOT, "%d:%02d.%02d", millis.coerceAtLeast(0) / 60000, millis.coerceAtLeast(0) / 1000 % 60, millis.coerceAtLeast(0) / 10 % 100)
