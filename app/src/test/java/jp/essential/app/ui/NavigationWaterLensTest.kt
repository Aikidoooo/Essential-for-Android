package jp.essential.app.ui

import androidx.compose.ui.geometry.Size
import org.junit.Assert.assertEquals
import org.junit.Test

/** 下部タブバーの水滴レンズ座標が選択枠（タブ数可変）と一致することを検証する。 */
class NavigationWaterLensTest {

    @Test
    fun fourTabsMatchSelectionPillBoundsExactly() {
        val barWidth = 400f
        val barHeight = 74f
        val margin = 20f
        val horizontalInset = 8f
        val verticalInset = 10f
        val expandedSize = Size(barWidth + margin * 2f, barHeight + margin * 2f)
        val cellCount = 4
        val cellWidth = barWidth / cellCount

        for (index in 0 until cellCount) {
            val metrics = computeWaterLensMetrics(
                size = expandedSize,
                margin = margin,
                cellCount = cellCount,
                position = index.toFloat(),
                expansion = 0f,
                horizontalInset = horizontalInset,
                verticalInset = verticalInset,
            )
            val expectedWidth = cellWidth - horizontalInset
            val expectedHeight = barHeight - verticalInset
            val expectedLeft = margin + cellWidth * (index + 0.5f) - expectedWidth / 2f
            val expectedTop = margin + (barHeight - expectedHeight) / 2f

            assertEquals(expectedLeft, metrics.left, 0.001f)
            assertEquals(expectedTop, metrics.top, 0.001f)
            assertEquals(expectedWidth, metrics.width, 0.001f)
            assertEquals(expectedHeight, metrics.height, 0.001f)
        }
    }

    @Test
    fun fiveTabsMatchSelectionPillBoundsExactly() {
        val barWidth = 364f
        val barHeight = 64f
        val margin = 20f
        val horizontalInset = 10f
        val verticalInset = 12f
        val expandedSize = Size(barWidth + margin * 2f, barHeight + margin * 2f)
        val cellCount = 5
        val cellWidth = barWidth / cellCount

        for (index in 0 until cellCount) {
            val metrics = computeWaterLensMetrics(
                size = expandedSize,
                margin = margin,
                cellCount = cellCount,
                position = index.toFloat(),
                expansion = 0f,
                horizontalInset = horizontalInset,
                verticalInset = verticalInset,
            )
            val expectedWidth = cellWidth - horizontalInset
            val expectedHeight = barHeight - verticalInset
            val expectedLeft = margin + cellWidth * (index + 0.5f) - expectedWidth / 2f
            val expectedTop = margin + (barHeight - expectedHeight) / 2f

            assertEquals(expectedLeft, metrics.left, 0.001f)
            assertEquals(expectedTop, metrics.top, 0.001f)
            assertEquals(expectedWidth, metrics.width, 0.001f)
            assertEquals(expectedHeight, metrics.height, 0.001f)
        }
    }

    @Test
    fun expansionScalesSymmetricallyAroundCellCenter() {
        val margin = 20f
        val cellCount = 5
        val expandedSize = Size(364f + margin * 2f, 64f + margin * 2f)

        val rest = computeWaterLensMetrics(expandedSize, margin, cellCount, 2f, 0f, 10f, 12f)
        val held = computeWaterLensMetrics(expandedSize, margin, cellCount, 2f, 1f, 10f, 12f)

        assertEquals(rest.centerX, held.centerX, 0.001f)
        assertEquals(rest.centerY, held.centerY, 0.001f)
        assertEquals(rest.width * 1.2f, held.width, 0.001f)
        assertEquals(rest.height * 1.2f, held.height, 0.001f)
    }
}
