package jp.essential.app.feature.fastedit

import kotlin.math.abs

internal enum class PhotoGuideAxis { Horizontal, Vertical }

internal data class PhotoGuidedLine(val start: PhotoPoint, val end: PhotoPoint, val axis: PhotoGuideAxis) {
    init {
        require(start.x in 0f..1f && start.y in 0f..1f && end.x in 0f..1f && end.y in 0f..1f)
        require(start != end)
    }
}

internal enum class PhotoGuidedStatus { NeedMore, Invalid, Ready }
internal data class PhotoGuidedResolution(val status: PhotoGuidedStatus, val warp: PhotoWarp? = null)

/** 指定したガイド線が水平・垂直になるよう、最小二乗で射影面を求める。 */
internal fun resolvePhotoGuides(lines: List<PhotoGuidedLine>, aspect: Float): PhotoGuidedResolution {
    require(aspect.isFinite() && aspect > 0f)
    if (lines.size < 2) return PhotoGuidedResolution(PhotoGuidedStatus.NeedMore)
    if (lines.size > 4) return PhotoGuidedResolution(PhotoGuidedStatus.Invalid)
    if(lines.any { kotlin.math.hypot((it.end.x-it.start.x)*aspect,it.end.y-it.start.y)<.01 })return PhotoGuidedResolution(PhotoGuidedStatus.Invalid)

    val horizontal = lines.count { it.axis == PhotoGuideAxis.Horizontal }
    val vertical = lines.size - horizontal
    val supported = (horizontal == 2 && vertical in 0..2) || (vertical == 2 && horizontal in 0..1) ||
        (horizontal == 1 && vertical == 1)
    if (!supported) return PhotoGuidedResolution(PhotoGuidedStatus.Invalid)

    val rows = mutableListOf<DoubleArray>()
    val targets = mutableListOf<Double>()
    lines.forEach { line ->
        val center = when (line.axis) {
            PhotoGuideAxis.Horizontal -> (line.start.y + line.end.y) / 2.0
            PhotoGuideAxis.Vertical -> (line.start.x + line.end.x) / 2.0
        }
        listOf(line.start, line.end).forEach { source ->
            val targetX = if (line.axis == PhotoGuideAxis.Vertical) center else source.x.toDouble()
            val targetY = if (line.axis == PhotoGuideAxis.Horizontal) center else source.y.toDouble()
            rows += doubleArrayOf(source.x.toDouble(), source.y.toDouble(), 1.0, 0.0, 0.0, 0.0,
                -targetX * source.x, -targetX * source.y)
            targets += targetX
            rows += doubleArrayOf(0.0, 0.0, 0.0, source.x.toDouble(), source.y.toDouble(), 1.0,
                -targetY * source.x, -targetY * source.y)
            targets += targetY
        }
    }

    val coefficients = solveLeastSquares(rows, targets) ?: return PhotoGuidedResolution(PhotoGuidedStatus.Invalid)
    fun map(x: Float, y: Float): PhotoPoint? {
        val denominator = coefficients[6] * x + coefficients[7] * y + 1.0
        if (!denominator.isFinite() || abs(denominator) < 1e-7) return null
        val mappedX = (coefficients[0] * x + coefficients[1] * y + coefficients[2]) / denominator
        val mappedY = (coefficients[3] * x + coefficients[4] * y + coefficients[5]) / denominator
        if (!mappedX.isFinite() || !mappedY.isFinite()) return null
        return PhotoPoint(mappedX.toFloat(), mappedY.toFloat())
    }

    val corners = PhotoWarp.UnitCorners.map { map(it.x, it.y) ?: return PhotoGuidedResolution(PhotoGuidedStatus.Invalid) }
    if (corners.any { it.x !in -4f..5f || it.y !in -4f..5f }) return PhotoGuidedResolution(PhotoGuidedStatus.Invalid)
    val warp = try { PhotoWarp(corners, aspect) } catch (_: IllegalArgumentException) { return PhotoGuidedResolution(PhotoGuidedStatus.Invalid) }
    return PhotoGuidedResolution(PhotoGuidedStatus.Ready, warp)
}

private fun solveLeastSquares(rows: List<DoubleArray>, targets: List<Double>): DoubleArray? {
    if (rows.size != targets.size || rows.size < 8) return null
    val normal = Array(8) { DoubleArray(9) }
    rows.forEachIndexed { index, row ->
        val target = targets[index]
        for (i in 0 until 8) {
            for (j in 0 until 8) normal[i][j] += row[i] * row[j]
            normal[i][8] += row[i] * target
        }
    }
    for (column in 0 until 8) {
        val pivot = (column until 8).maxByOrNull { abs(normal[it][column]) } ?: return null
        if (abs(normal[pivot][column]) < 1e-11) return null
        val swap = normal[column]
        normal[column] = normal[pivot]
        normal[pivot] = swap
        val divisor = normal[column][column]
        for (index in column..8) normal[column][index] /= divisor
        for (row in 0 until 8) {
            if (row == column) continue
            val factor = normal[row][column]
            for (index in column..8) normal[row][index] -= factor * normal[column][index]
        }
    }
    return DoubleArray(8) { normal[it][8] }.takeIf { values -> values.all { it.isFinite() } }
}

/** 画面上のガイド位置を、現在の射影を除いたプレビュー座標へ戻す。 */
internal fun photoGuideBasePoint(point: PhotoPoint, document: PhotoDocument,sourceAspect:Float): PhotoPoint {
    val warp=effectivePhotoGuidedWarp(document,photoGeometryOutputAspect(document,sourceAspect))
    val base = warp?.unitPlane()?.inverse()?.point(point) ?: point
    return PhotoPoint(base.x.coerceIn(0f, 1f), base.y.coerceIn(0f, 1f))
}
