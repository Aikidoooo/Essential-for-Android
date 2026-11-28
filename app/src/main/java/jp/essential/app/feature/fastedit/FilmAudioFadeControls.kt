package jp.essential.app.feature.fastedit

import androidx.compose.runtime.Composable

/** 対になるフェードを残したまま、聞こえる範囲内で一方の長さを調整する。 */
@Composable
internal fun FilmAudioFadeControls(track:FilmAudioTrack,duration:Long,index:Int,onChange:(FilmAudioTrack)->Unit,onCommit:()->Unit) {
    val envelope=filmAudioEnvelope(track,duration)
    fun formatted(value:Long)=java.lang.String.format(java.util.Locale.ROOT,"%.2f s",value/1000.0)
    PhotoAdjustmentControl("フェードイン",formatted(envelope.fadeInMillis),envelope.fadeInMillis.toFloat(),
        0f..(envelope.duration-envelope.fadeOutMillis).coerceAtLeast(1).toFloat(),"film-audio-fade-in-$index",onCommit) {
        onChange(track.copy(fadeInMillis=it.toLong().coerceAtMost(envelope.duration-envelope.fadeOutMillis),fadeOutMillis=envelope.fadeOutMillis))
    }
    PhotoAdjustmentControl("フェードアウト",formatted(envelope.fadeOutMillis),envelope.fadeOutMillis.toFloat(),
        0f..(envelope.duration-envelope.fadeInMillis).coerceAtLeast(1).toFloat(),"film-audio-fade-out-$index",onCommit) {
        onChange(track.copy(fadeOutMillis=it.toLong().coerceAtMost(envelope.duration-envelope.fadeInMillis),fadeInMillis=envelope.fadeInMillis))
    }
}
