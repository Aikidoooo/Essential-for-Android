package jp.essential.app.feature.fastedit

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import jp.essential.app.feature.files.ReferencedFile
import java.util.Locale

private val filmSourceDimensionCache = object : android.util.LruCache<android.net.Uri, Pair<Int, Int>>(64) {}

@Composable
internal fun rememberFilmSourceDimensions(file: ReferencedFile): Pair<Int, Int> {
    val context = LocalContext.current
    val initial = if (file.widthPixels > 0 && file.heightPixels > 0) {
        file.widthPixels to file.heightPixels
    } else {
        filmSourceDimensionCache.get(file.uri) ?: (file.widthPixels to file.heightPixels)
    }
    var dimensions by remember(file.uri) { mutableStateOf(initial) }
    LaunchedEffect(context, file) {
        val resolved = filmSourceDimensions(context, file)
        if (resolved.first > 0 && resolved.second > 0) {
            filmSourceDimensionCache.put(file.uri, resolved)
        }
        dimensions = resolved
    }
    return dimensions
}

/** バイト数を概算サイズ表示向けの MB / KB 表記（tnum 前提）へ整形する。 */
private fun formatFilmEstimatedSizeBadge(bytes: Long): String {
    val safe = bytes.coerceAtLeast(0L)
    val kb = safe / 1024.0
    val mb = kb / 1024.0
    val gb = mb / 1024.0
    return when {
        gb >= 1.0 -> String.format(Locale.ROOT, "約 %.2f GB", gb)
        mb >= 1.0 -> String.format(Locale.ROOT, "約 %.1f MB", mb)
        else -> String.format(Locale.ROOT, "約 %d KB", kb.toInt().coerceAtLeast(1))
    }
}

/** 解像度・フレームレート・画質を同じパネルで選び、概算出力サイズを確認して書き出す。 */
@Composable
internal fun FilmExportSheet(project: FilmProject, onCancel: () -> Unit, onExport: (FilmExportSettings) -> Unit) {
    var draft by remember { mutableStateOf(project.exportSettings) }
    val context = LocalContext.current
    val sourceDimensions = rememberFilmSourceDimensions(project.clips.first().file)
    val geometry = project.canvasGeometry(draft, sourceDimensions)
    val sizeEstimate = estimateFilmExportSize(project.durationMillis, geometry, draft)
    val estimatedMidBytes = remember(sizeEstimate) {
        // 最小値と最大値の相乗平均に近い代表値で体感に近い容量目安を出す。
        val min = sizeEstimate.minimumBytes.toDouble().coerceAtLeast(1.0)
        val max = sizeEstimate.maximumBytes.toDouble().coerceAtLeast(min)
        kotlin.math.sqrt(min * max).toLong()
    }

    EditorToolSheet(onDismissRequest = onCancel) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(max = 520.dp)
                .navigationBarsPadding()
                .padding(horizontal = 24.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            EditorPanelTitle("書き出し")
            Column(
                modifier = Modifier
                    .weight(1f, fill = false)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                // 出力解像度とリアルタイム概算容量をガラスサマリーへ集約
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .editorGlass(16)
                        .padding(horizontal = 14.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(
                            text = "${geometry.width} × ${geometry.height}",
                            fontSize = 16.sp,
                            fontWeight = FontWeight.SemiBold,
                            style = TextStyle(fontFeatureSettings = "tnum"),
                            modifier = Modifier.testTag("film-export-dimensions"),
                        )
                        Text(
                            text = "${android.text.format.Formatter.formatShortFileSize(context, sizeEstimate.minimumBytes)}〜${android.text.format.Formatter.formatShortFileSize(context, sizeEstimate.maximumBytes)}",
                            fontSize = 12.sp,
                            color = EditorTextSecondary,
                            style = TextStyle(fontFeatureSettings = "tnum"),
                            modifier = Modifier.testTag("film-export-size-estimate"),
                        )
                    }
                    Surface(
                        color = Color(0xFF223047),
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier.testTag("film-export-size-badge"),
                    ) {
                        Text(
                            text = formatFilmEstimatedSizeBadge(estimatedMidBytes),
                            color = Color(0xFFD1DFFF),
                            fontSize = 13.sp,
                            fontWeight = FontWeight.SemiBold,
                            style = TextStyle(fontFeatureSettings = "tnum"),
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                        )
                    }
                }

                Text("画面比率", fontSize = 13.sp, color = Color.White.copy(alpha = 0.9f))
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    FilmCanvasRatio.entries.forEach { ratio ->
                        FilterChip(
                            selected = draft.canvasRatio == ratio,
                            onClick = { draft = draft.copy(canvasRatio = ratio) },
                            label = { Text(ratio.label) },
                            modifier = Modifier.testTag("film-export-ratio-${ratio.name}"),
                        )
                    }
                }

                Text("解像度", fontSize = 13.sp, color = Color.White.copy(alpha = 0.9f))
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    FilmExportSize.entries.forEach { size ->
                        FilterChip(
                            selected = draft.size == size,
                            onClick = { draft = draft.copy(size = size) },
                            label = {
                                Text(
                                    text = size.label,
                                    style = TextStyle(fontFeatureSettings = "tnum"),
                                )
                            },
                            modifier = Modifier.testTag("film-export-size-${size.name}"),
                        )
                    }
                }

                Text("フレームレート", fontSize = 13.sp, color = Color.White.copy(alpha = 0.9f))
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    listOf(24, 25, 30, 50, 60).forEach { fps ->
                        FilterChip(
                            selected = draft.frameRate == fps,
                            onClick = { draft = draft.copy(frameRate = fps) },
                            label = {
                                Text(
                                    text = "$fps",
                                    style = TextStyle(fontFeatureSettings = "tnum"),
                                )
                            },
                            modifier = Modifier.testTag("film-export-fps-$fps"),
                        )
                    }
                }

                Text("画質", fontSize = 13.sp, color = Color.White.copy(alpha = 0.9f))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceEvenly,
                ) {
                    FilmExportQuality.entries.forEach { quality ->
                        FilterChip(
                            selected = draft.quality == quality,
                            onClick = { draft = draft.copy(quality = quality) },
                            label = { Text(quality.label) },
                            modifier = Modifier.testTag("film-export-quality-${quality.name}"),
                        )
                    }
                }
            }
            EditorPanelActions(onCancel, { onExport(draft) }, "film-export-start", applyLabel = "書き出し")
        }
    }
}
