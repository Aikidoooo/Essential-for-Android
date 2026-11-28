package jp.essential.app.feature.fastedit

import java.util.Locale

internal typealias FilmAudioCurve = FilmKeyframeCurve
internal data class FilmAudioKeyframe(val timeMillis:Long,val gain:Float=1f,val curve:FilmAudioCurve=FilmAudioCurve.Linear) {
    init { require(timeMillis>=0 && gain.isFinite() && gain in 0f..2f) }
}

/** 点は元素材の時刻へ固定し、トリム・速度・開始位置の変更で別の音へずらさない。 */
internal fun filmAudioKeyframeGain(keys:List<FilmAudioKeyframe>,sourceMillis:Double):Float {
    if(keys.isEmpty())return 1f
    if(sourceMillis<=keys.first().timeMillis)return keys.first().gain
    for(index in 1 until keys.size) {
        val right=keys[index];val left=keys[index-1]
        if(sourceMillis<right.timeMillis) {
            val raw=((sourceMillis-left.timeMillis)/(right.timeMillis-left.timeMillis)).coerceIn(0.0,1.0)
            val weight=left.curve.weight(raw)
            return (left.gain+(right.gain-left.gain)*weight).toFloat()
        }
    }
    return keys.last().gain
}
internal fun FilmAudioTrack.keyframeGain(outputMillis:Long)=filmAudioKeyframeGain(keyframes,startMillis+outputMillis*speed.toDouble())
/** 同じグラフを内蔵音声にも使い、開始位置と点を元素材の座標に保つ。 */
internal fun FilmProject.clipAudioTrack(clip:FilmClip): FilmAudioTrack {
    val start = (clip.settings.start * clip.file.durationMillis).toLong()
    val end = (clip.settings.end * clip.file.durationMillis).toLong().coerceAtLeast(start + 1L)
    return FilmAudioTrack(
        clip.file,
        offsetMillis = offsetOf(clip.id),
        startMillis = start,
        endMillis = end,
        volume = clip.settings.volume,
        id = clip.id,
        speed = clip.settings.speed,
        keyframes = clip.audioKeyframes,
        sourceFade = clip.fades.audio,
        audioEnhancement = clip.settings.audioEnhancement,
    )
}
internal fun FilmAudioTrack.putKeyframe(point:FilmAudioKeyframe):FilmAudioTrack {
    if(keyframes.size>=32 && keyframes.none { it.timeMillis==point.timeMillis })return this
    return copy(keyframes=(keyframes.filterNot { it.timeMillis==point.timeMillis }+point).sortedBy { it.timeMillis })
}

/** 端点と曲線をプレビューと共有し、書き出しでは各音声サンプルで評価する。 */
internal fun filmAudioGainExpression(keys:List<FilmAudioKeyframe>,time:String):String {
    fun number(value:Double)=String.format(Locale.ROOT,"%.9f",value)
    if(keys.isEmpty())return "1"
    var result=number(keys.last().gain.toDouble())
    for(index in keys.lastIndex downTo 1) {
        val left=keys[index-1];val right=keys[index]
        val progress="(($time-${number(left.timeMillis/1000.0)})/${number((right.timeMillis-left.timeMillis)/1000.0)})"
        val weight=left.curve.expression(progress)
        result="if(lt($time,${number(right.timeMillis/1000.0)}),${number(left.gain.toDouble())}+${number((right.gain-left.gain).toDouble())}*$weight,$result)"
    }
    return "if(lt($time,${number(keys.first().timeMillis/1000.0)}),${number(keys.first().gain.toDouble())},$result)"
}
internal fun filmAudioAutomationFilter(keys:List<FilmAudioKeyframe>,startMillis:Long,speed:Float,sourceFade:FilmSourceFade?=null,reverseSourceEndMillis:Long?=null):String {
    if(keys.isEmpty() && sourceFade?.active!=true)return ""
    fun number(value:Double)=String.format(Locale.ROOT,"%.9f",value)
    // 逆再生では出力時刻の進行に対して素材時刻が末尾から先頭へ戻る。
    val time=if(reverseSourceEndMillis!=null)
        "(${number(reverseSourceEndMillis/1000.0)}-t*${number(speed.toDouble())})"
    else "(t*${number(speed.toDouble())}+${number(startMillis/1000.0)})"
    return filmAudioAutomationFilter(keys,time,sourceFade)
}

/** 出力時刻から素材時刻への式を渡し、速度カーブでもキーとフェードを同じ規則で評価する。 */
internal fun filmAudioAutomationFilter(keys:List<FilmAudioKeyframe>,sourceTimeExpression:String,sourceFade:FilmSourceFade?=null):String {
    if(keys.isEmpty() && sourceFade?.active!=true)return ""
    val gain="(${filmAudioGainExpression(keys,sourceTimeExpression)})*(${sourceFade?.expression(sourceTimeExpression) ?: "1"})"
    return "asetpts=N/SR/TB,aeval=exprs='val(0)*($gain)|val(1)*($gain)':c=stereo,"
}

/** 速度カーブでは区間の出力時刻から素材時刻へ戻してからキーを評価する。 */
internal fun filmSpeedAudioAutomationFilter(segments:List<FilmSpeedSegment>,keys:List<FilmAudioKeyframe>,sourceFade:FilmSourceFade?=null):String =
    filmAudioAutomationFilter(keys,filmSpeedSourceTimeExpression(segments),sourceFade)
