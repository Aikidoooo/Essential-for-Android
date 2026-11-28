package jp.essential.app.feature.run

import android.content.Context
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathFillType
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray

internal data class RunMapRegion(val prefecture: RunPrefecture, val path: Path, val center: Offset, val radii: List<Float>) {
    fun radius(fraction: Float): Float {
        val index = (fraction.coerceIn(0f, 1f) * 100).coerceIn(0f, 100f)
        val lower = index.toInt()
        val upper = (lower + 1).coerceAtMost(100)
        return radii[lower] + (radii[upper] - radii[lower]) * (index - lower)
    }
}

internal suspend fun loadRunMap(context: Context): List<RunMapRegion> = withContext(Dispatchers.IO) {
    val json = context.assets.open("run/japan.json").bufferedReader(Charsets.UTF_8).use { JSONArray(it.readText()) }
    (0 until json.length()).map { index ->
        val item = json.getJSONObject(index)
        val rings = item.getJSONArray("rings")
        val path = Path().apply {
            fillType = PathFillType.EvenOdd
            for (ringIndex in 0 until rings.length()) {
                val ring = rings.getJSONArray(ringIndex)
                for (pointIndex in 0 until ring.length()) {
                    val point = ring.getJSONArray(pointIndex)
                    val x = point.getDouble(0).toFloat(); val y = point.getDouble(1).toFloat()
                    if (pointIndex == 0) moveTo(x, y) else lineTo(x, y)
                }
                close()
            }
        }
        val center = item.getJSONArray("center")
        val radii = item.getJSONArray("radii")
        RunMapRegion(RunPrefecture(item.getInt("id"), item.getString("name"), item.getDouble("area")),
            path, Offset(center.getDouble(0).toFloat(), center.getDouble(1).toFloat()),
            (0 until radii.length()).map { radii.getDouble(it).toFloat() })
    }
}
