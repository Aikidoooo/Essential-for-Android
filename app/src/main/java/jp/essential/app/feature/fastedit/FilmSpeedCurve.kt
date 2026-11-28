package jp.essential.app.feature.fastedit

import java.util.Locale
import kotlin.math.roundToLong

internal const val FILM_SPEED_KEYFRAME_MAXIMUM = 8

/** 速度カーブのプリセット種別。 */
internal enum class FilmSpeedCurvePreset(val label: String) {
    Uniform("標準"),
    Montage("モンタージュ"),
    HeroMoment("ヒーロー"),
    Bullet("バレット"),
    JumpCut("ジャンプカット"),
    FlashIn("フラッシュイン"),
    FlashOut("フラッシュアウト"),
}

/** 元素材時刻における速度。次の点まではこの速度を保つ段階カーブとして扱う。 */
internal data class FilmSpeedKeyframe(val sourceMillis: Long, val speed: Float) {
    init {
        require(sourceMillis >= 0)
        require(speed.isFinite() && speed in FILM_SPEED_MINIMUM..FILM_SPEED_MAXIMUM)
    }
}

internal data class FilmSpeedSegment(
    val startMillis: Long,
    val endMillis: Long,
    val speed: Float,
    val outputStartMillis: Long,
    val outputEndMillis: Long,
) {
    val outputDurationMillis get() = outputEndMillis - outputStartMillis
}

/** トリム窓と速度キーから、出力尺を確定した区間列を作る。 */
internal fun filmSpeedSegments(windowStartMillis: Long, windowEndMillis: Long, keyframes: List<FilmSpeedKeyframe>, fallbackSpeed: Float): List<FilmSpeedSegment> {
    require(windowEndMillis > windowStartMillis)
    require(fallbackSpeed in FILM_SPEED_MINIMUM..FILM_SPEED_MAXIMUM)
    val keys = keyframes.sortedBy { it.sourceMillis }
    require(keys.size <= FILM_SPEED_KEYFRAME_MAXIMUM)
    require(keys.zipWithNext().all { (a, b) -> a.sourceMillis < b.sourceMillis })
    val boundaries = buildList {
        add(windowStartMillis)
        keys.filter { it.sourceMillis > windowStartMillis && it.sourceMillis < windowEndMillis }.forEach { add(it.sourceMillis) }
        add(windowEndMillis)
    }
    val result = mutableListOf<FilmSpeedSegment>()
    var output = 0L
    boundaries.zipWithNext().forEach { (start, end) ->
        if (end <= start) return@forEach
        val speed = keys.lastOrNull { it.sourceMillis <= start }?.speed ?: keys.firstOrNull()?.speed ?: fallbackSpeed
        val duration = ((end - start) / speed.toDouble()).roundToLong().coerceAtLeast(1L)
        result += FilmSpeedSegment(start, end, speed, output, output + duration)
        output += duration
    }
    return result
}

internal fun filmSpeedOutputDuration(windowStartMillis: Long, windowEndMillis: Long, keyframes: List<FilmSpeedKeyframe>, fallbackSpeed: Float): Long =
    filmSpeedSegments(windowStartMillis, windowEndMillis, keyframes, fallbackSpeed).last().outputEndMillis

internal fun filmSpeedAtSource(windowStartMillis: Long, windowEndMillis: Long, keyframes: List<FilmSpeedKeyframe>, fallbackSpeed: Float, sourceMillis: Long): Float {
    if (keyframes.isEmpty()) return fallbackSpeed
    val source = sourceMillis.coerceIn(windowStartMillis, windowEndMillis)
    val segments = filmSpeedSegments(windowStartMillis, windowEndMillis, keyframes, fallbackSpeed)
    return segments.firstOrNull { source >= it.startMillis && source < it.endMillis }?.speed ?: segments.last().speed
}

internal fun filmSpeedSourceAtLocal(windowStartMillis: Long, windowEndMillis: Long, keyframes: List<FilmSpeedKeyframe>, fallbackSpeed: Float, localMillis: Long): Long {
    if (keyframes.isEmpty()) {
        val duration = filmSpeedOutputDuration(windowStartMillis, windowEndMillis, keyframes, fallbackSpeed)
        return (windowStartMillis + localMillis.coerceIn(0, duration) * fallbackSpeed.toDouble()).roundToLong().coerceIn(windowStartMillis, windowEndMillis)
    }
    val segments = filmSpeedSegments(windowStartMillis, windowEndMillis, keyframes, fallbackSpeed)
    val local = localMillis.coerceIn(0, segments.last().outputEndMillis)
    val segment = segments.firstOrNull { local >= it.outputStartMillis && local < it.outputEndMillis } ?: segments.last()
    return (segment.startMillis + (local - segment.outputStartMillis) * segment.speed.toDouble()).roundToLong().coerceIn(windowStartMillis, windowEndMillis)
}

internal fun filmSpeedLocalAtSource(windowStartMillis: Long, windowEndMillis: Long, keyframes: List<FilmSpeedKeyframe>, fallbackSpeed: Float, sourceMillis: Long): Long {
    if (keyframes.isEmpty()) {
        val duration = filmSpeedOutputDuration(windowStartMillis, windowEndMillis, keyframes, fallbackSpeed)
        return ((sourceMillis.coerceIn(windowStartMillis, windowEndMillis) - windowStartMillis) / fallbackSpeed.toDouble()).roundToLong().coerceIn(0, duration)
    }
    return filmSpeedLocalAtSource(filmSpeedSegments(windowStartMillis, windowEndMillis, keyframes, fallbackSpeed), sourceMillis)
}

internal fun filmSpeedLocalAtSource(segments: List<FilmSpeedSegment>, sourceMillis: Long): Long {
    val source = sourceMillis.coerceIn(segments.first().startMillis, segments.last().endMillis)
    val segment = segments.firstOrNull { source < it.endMillis } ?: segments.last()
    return (segment.outputStartMillis + (source - segment.startMillis) / segment.speed.toDouble()).roundToLong().coerceIn(0, segments.last().outputEndMillis)
}

/** 出力時刻から素材時刻への式。音声オートメーションの`t`（秒）を素材時計へ戻す。 */
internal fun filmSpeedSourceTimeExpression(segments: List<FilmSpeedSegment>): String {
    require(segments.isNotEmpty())
    fun number(value: Double) = String.format(Locale.ROOT, "%.9f", value)
    var result = "${number(segments.last().startMillis / 1000.0)}+(t-${number(segments.last().outputStartMillis / 1000.0)})*${number(segments.last().speed.toDouble())}"
    for (index in segments.lastIndex - 1 downTo 0) {
        val segment = segments[index]
        val expression = "${number(segment.startMillis / 1000.0)}+(t-${number(segment.outputStartMillis / 1000.0)})*${number(segment.speed.toDouble())}"
        result = "if(lt(t,${number(segment.outputEndMillis / 1000.0)}),$expression,$result)"
    }
    return result
}

/** 書き出しの`setpts`用。入力は0始まりのトリム窓なので、素材時刻から窓先頭を引く。 */
internal fun filmSpeedSetptsExpression(windowStartMillis: Long, segments: List<FilmSpeedSegment>): String {
    require(segments.isNotEmpty())
    fun number(value: Double) = String.format(Locale.ROOT, "%.9f", value)
    fun outputSeconds(segment: FilmSpeedSegment) = segment.outputStartMillis / 1000.0
    fun sourceSeconds(millis: Long) = (millis - windowStartMillis) / 1000.0
    var result = "${number(outputSeconds(segments.last()))}+(T-${number(sourceSeconds(segments.last().startMillis))})/${number(segments.last().speed.toDouble())}"
    for (index in segments.lastIndex - 1 downTo 0) {
        val segment = segments[index]
        val expression = "${number(outputSeconds(segment))}+(T-${number(sourceSeconds(segment.startMillis))})/${number(segment.speed.toDouble())}"
        result = "if(lt(T,${number(sourceSeconds(segment.endMillis))}),$expression,$result)"
    }
    return "setpts=PTS-STARTPTS,setpts='($result)/TB'"
}

/** プレビューで速度キーを追加したときの初期カーブ。最初と最後は現在の速度を保つ。 */
internal fun defaultFilmSpeedKeyframes(windowStartMillis: Long, windowEndMillis: Long, speed: Float): List<FilmSpeedKeyframe> {
    if (windowEndMillis <= windowStartMillis) return emptyList()
    val span = windowEndMillis - windowStartMillis
    val first = span / 3
    val second = span * 2 / 3
    if (first <= 0 || second <= first) return emptyList()
    return listOf(
        FilmSpeedKeyframe(windowStartMillis, speed),
        FilmSpeedKeyframe(windowStartMillis + first, (speed * .5f).coerceIn(FILM_SPEED_MINIMUM, FILM_SPEED_MAXIMUM)),
        FilmSpeedKeyframe(windowStartMillis + second, (speed * 2f).coerceIn(FILM_SPEED_MINIMUM, FILM_SPEED_MAXIMUM)),
    )
}

/**
 * 速度カーブプリセットからキーフレーム列を生成する。
 * `smooth = true` のときはアンカー間をスムーズステップ補間して最大8点の滑らかな遷移列を返す。
 */
internal fun generateSpeedCurveKeyframes(
    preset: FilmSpeedCurvePreset,
    smooth: Boolean = true,
    windowStartMillis: Long = 0L,
    windowEndMillis: Long = 3000L,
): List<FilmSpeedKeyframe> {
    if (windowEndMillis <= windowStartMillis || windowStartMillis < 0L) return emptyList()
    val span = windowEndMillis - windowStartMillis
    val anchors: List<Pair<Float, Float>> = when (preset) {
        FilmSpeedCurvePreset.Uniform -> listOf(0f to 1f)
        FilmSpeedCurvePreset.Montage -> listOf(0f to 2.0f, 0.25f to 0.5f, 0.55f to 2.5f, 0.80f to 1.0f)
        FilmSpeedCurvePreset.HeroMoment -> listOf(0f to 1.5f, 0.30f to 0.35f, 0.70f to 1.5f)
        FilmSpeedCurvePreset.Bullet -> listOf(0f to 3.0f, 0.25f to 0.25f, 0.75f to 3.0f)
        FilmSpeedCurvePreset.JumpCut -> listOf(0f to 1.0f, 0.20f to 3.5f, 0.40f to 0.8f, 0.60f to 3.5f, 0.80f to 1.0f)
        FilmSpeedCurvePreset.FlashIn -> listOf(0f to 4.0f, 0.35f to 1.0f)
        FilmSpeedCurvePreset.FlashOut -> listOf(0f to 1.0f, 0.65f to 4.0f)
    }
    if (anchors.size == 1 || !smooth) {
        return dedupeSpeedKeyframes(
            anchors.map { (fraction, speed) ->
                FilmSpeedKeyframe(
                    sourceMillis = windowStartMillis + (span * fraction).roundToLong().coerceIn(0L, span - 1L),
                    speed = speed.coerceIn(FILM_SPEED_MINIMUM, FILM_SPEED_MAXIMUM),
                )
            },
        )
    }
    val sampleCount = FILM_SPEED_KEYFRAME_MAXIMUM
    val sampled = (0 until sampleCount).map { index ->
        val fraction = index.toFloat() / sampleCount.toFloat()
        val speed = sampleSmoothSpeed(anchors, fraction)
        FilmSpeedKeyframe(
            sourceMillis = windowStartMillis + (span * fraction).roundToLong().coerceIn(0L, span - 1L),
            speed = speed.coerceIn(FILM_SPEED_MINIMUM, FILM_SPEED_MAXIMUM),
        )
    }
    return dedupeSpeedKeyframes(sampled)
}

private fun sampleSmoothSpeed(anchors: List<Pair<Float, Float>>, fraction: Float): Float {
    if (fraction <= anchors.first().first) return anchors.first().second
    if (fraction >= anchors.last().first) return anchors.last().second
    for (index in 0 until anchors.lastIndex) {
        val (f0, s0) = anchors[index]
        val (f1, s1) = anchors[index + 1]
        if (fraction in f0..f1) {
            val t = ((fraction - f0) / (f1 - f0).coerceAtLeast(1e-6f)).coerceIn(0f, 1f)
            val eased = t * t * (3f - 2f * t)
            return s0 + (s1 - s0) * eased
        }
    }
    return anchors.last().second
}

private fun dedupeSpeedKeyframes(keyframes: List<FilmSpeedKeyframe>): List<FilmSpeedKeyframe> {
    val result = mutableListOf<FilmSpeedKeyframe>()
    keyframes.sortedBy { it.sourceMillis }.forEach { key ->
        if (result.isEmpty() || key.sourceMillis > result.last().sourceMillis) {
            result += key
        }
    }
    return result.take(FILM_SPEED_KEYFRAME_MAXIMUM)
}
