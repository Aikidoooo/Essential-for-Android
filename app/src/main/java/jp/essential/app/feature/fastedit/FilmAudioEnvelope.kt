package jp.essential.app.feature.fastedit

import kotlin.math.roundToLong

/** 映像内で実際に聞こえる長さへフェードを収め、プレビューと書き出しで共有する。 */
internal class FilmAudioEnvelope(val duration:Long,fadeIn:Long,fadeOut:Long) {
    init { require(duration>=0 && fadeIn>=0 && fadeOut>=0) }
    private val scale=if(fadeIn.toDouble()+fadeOut>duration)duration/(fadeIn.toDouble()+fadeOut) else 1.0
    val fadeInMillis=(fadeIn*scale).roundToLong().coerceIn(0,duration)
    val fadeOutMillis=(fadeOut*scale).roundToLong().coerceIn(0,duration-fadeInMillis)
    fun gain(time:Long):Float {
        if(time<0 || time>=duration)return 0f
        val incoming=if(fadeInMillis==0L)1f else time.toFloat()/fadeInMillis
        val outgoing=if(fadeOutMillis==0L)1f else (duration-time).toFloat()/fadeOutMillis
        return minOf(1f,incoming,outgoing).coerceAtLeast(0f)
    }
    fun filters():String {
        if(fadeInMillis==0L && fadeOutMillis==0L)return ""
        val filters=mutableListOf("asetpts=N/SR/TB")
        if(fadeInMillis>0)filters+="afade=t=in:ss=0:ns=${fadeInMillis*48}:curve=tri"
        if(fadeOutMillis>0)filters+="afade=t=out:ss=${(duration-fadeOutMillis)*48}:ns=${fadeOutMillis*48}:curve=tri"
        return filters.joinToString(",",postfix=",")
    }
}

internal fun filmAudioEnvelope(track:FilmAudioTrack,projectDuration:Long):FilmAudioEnvelope {
    val length=((track.endMillis-track.startMillis)/track.speed.toDouble()).toLong().coerceAtLeast(0)
    return FilmAudioEnvelope(minOf(length,(projectDuration-track.offsetMillis).coerceAtLeast(0)),track.fadeInMillis,track.fadeOutMillis)
}
