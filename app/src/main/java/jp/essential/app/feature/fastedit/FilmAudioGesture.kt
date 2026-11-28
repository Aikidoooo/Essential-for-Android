package jp.essential.app.feature.fastedit

import kotlin.math.roundToLong

internal enum class FilmAudioEdge { Move, Start, End }

/** 操作開始時の縮尺と範囲を固定し、速度変更済み音声でも指と時刻を対応させる。 */
internal class FilmAudioGesture(private val original:FilmAudioTrack,private val edge:FilmAudioEdge,
    private val pixelsPerMillis:Float,private val duration:Long) {
    init { require(pixelsPerMillis.isFinite() && pixelsPerMillis>0 && duration>0 && original.speed>0 && original.speed.isFinite()) }
    fun value(pixels:Float):FilmAudioTrack {
        require(pixels.isFinite())
        val time=(pixels/pixelsPerMillis).roundToLong()
        val minimum=minOf(100L,original.endMillis-original.startMillis).coerceAtLeast(1)
        return when(edge) {
            FilmAudioEdge.Move -> original.copy(offsetMillis=(original.offsetMillis+time).coerceIn(0,duration-1))
            FilmAudioEdge.Start -> {
                val earliest=maxOf(0L,original.startMillis-(original.offsetMillis*original.speed).roundToLong())
                val start=(original.startMillis+(time*original.speed).roundToLong()).coerceIn(earliest,original.endMillis-minimum)
                original.copy(startMillis=start,offsetMillis=(original.offsetMillis+((start-original.startMillis)/original.speed).roundToLong()).coerceAtLeast(0))
            }
            FilmAudioEdge.End -> original.copy(endMillis=(original.endMillis+(time*original.speed).roundToLong())
                .coerceIn(original.startMillis+minimum,original.file.durationMillis))
        }
    }
}
