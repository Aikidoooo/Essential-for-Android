package jp.essential.app.feature.fastedit

import java.util.Locale

/** 素材時刻へ固定し、分割・トリム・速度変更でも同じ位置の曲線を保つ。 */
internal data class FilmSourceFade(val startMillis:Long,val endMillis:Long,val fadeInMillis:Long=0,val fadeOutMillis:Long=0) {
    init { require(startMillis>=0 && endMillis>startMillis && fadeInMillis>=0 && fadeOutMillis>=0) }
    private val envelope=FilmAudioEnvelope(endMillis-startMillis,fadeInMillis,fadeOutMillis)
    val incoming get()=envelope.fadeInMillis
    val outgoing get()=envelope.fadeOutMillis
    val active get()=incoming>0 || outgoing>0
    fun gain(sourceMillis:Double):Float {
        val first=if(incoming==0L)1.0 else ((sourceMillis-startMillis)/incoming).coerceIn(0.0,1.0)
        val last=if(outgoing==0L)1.0 else ((endMillis-sourceMillis)/outgoing).coerceIn(0.0,1.0)
        return minOf(first,last).toFloat()
    }
    fun expression(time:String):String {
        fun number(value:Long)=String.format(Locale.ROOT,"%.9f",value/1000.0)
        val first=if(incoming==0L)"1" else "clip(($time-${number(startMillis)})/${number(incoming)},0,1)"
        val last=if(outgoing==0L)"1" else "clip((${number(endMillis)}-$time)/${number(outgoing)},0,1)"
        return "min($first,$last)"
    }
}
internal data class FilmClipFades(val video:FilmSourceFade?=null,val audio:FilmSourceFade?=null,val linked:Boolean=true) {
    init { require(!linked || video==audio) }
}

/** フレームを複製せず素材時計へ一時的に移し、分割途中のフェードも再開する。 */
internal fun filmClipVideoFadeFilter(clip:FilmClip,frameRate:Int):String {
    val fade=clip.fades.video?.takeIf { it.active }
    val held=clip.freeze?.gain ?: 1f
    if(fade==null && held==1f)return ""
    if(clip.speedCurve) {
        val curveFilters=mutableListOf<String>()
        if(held<1f) {
            val gain=String.format(Locale.ROOT,"%.9f",held)
            curveFilters+="format=rgba";curveFilters+="colorchannelmixer=rr=$gain:gg=$gain:bb=$gain";curveFilters+="format=yuv420p"
        }
        if(fade!=null) {
            fun outTime(millis:Long)=String.format(Locale.ROOT,"%.9f",clip.localAtSource(millis)/1000.0)
            fun span(start:Long,end:Long)=String.format(Locale.ROOT,"%.9f",(clip.localAtSource(end)-clip.localAtSource(start))/1000.0)
            curveFilters+="format=rgba";curveFilters+="settb=AVTB"
            if(fade.incoming>0)curveFilters+="fade=t=in:st=${outTime(fade.startMillis)}:d=${span(fade.startMillis,fade.startMillis+fade.incoming)}"
            if(fade.outgoing>0)curveFilters+="fade=t=out:st=${outTime(fade.endMillis-fade.outgoing)}:d=${span(fade.endMillis-fade.outgoing,fade.endMillis)}"
            curveFilters+="format=yuv420p";curveFilters+="settb=1/$frameRate"
        }
        return curveFilters.joinToString(",",prefix=",")
    }
    fun seconds(value:Long)=String.format(Locale.ROOT,"%.9f",value/clip.settings.speed.toDouble()/1000)
    val first=(clip.settings.start*clip.sourceDurationMillis).toLong()
    val filters=mutableListOf<String>()
    if(held<1f) {
        val gain=String.format(Locale.ROOT,"%.9f",held)
        filters+="format=rgba";filters+="colorchannelmixer=rr=$gain:gg=$gain:bb=$gain";filters+="format=yuv420p"
    }
    if(fade!=null) {
        // 色補正後の表示色へ黒を重ね、プレビューの暗幕と同じRGBゲインにする。
        filters+="format=rgba"
        filters+="settb=AVTB"
        fun seconds(millis:Double)=String.format(Locale.ROOT,"%.9f",millis/clip.settings.speed.toDouble()/1000)
        if(clip.reverse) {
            // 素材時刻の前後が反転するため、in/outの区間と向きを入れ替える。
            val end=clip.sourceEndMillis
            if(fade.incoming>0)filters+="fade=t=out:st=${seconds(end-(fade.startMillis+fade.incoming).toDouble())}:d=${seconds(fade.incoming.toDouble())}"
            if(fade.outgoing>0)filters+="fade=t=in:st=${seconds(end-fade.endMillis.toDouble())}:d=${seconds(fade.outgoing.toDouble())}"
        } else {
            filters+="setpts=PTS-STARTPTS+${seconds(first)}/TB"
            if(fade.incoming>0)filters+="fade=t=in:st=${seconds(fade.startMillis.toDouble())}:d=${seconds(fade.incoming.toDouble())}"
            if(fade.outgoing>0)filters+="fade=t=out:st=${seconds((fade.endMillis-fade.outgoing).toDouble())}:d=${seconds(fade.outgoing.toDouble())}"
        }
        filters+="setpts=PTS-STARTPTS";filters+="settb=1/$frameRate"
        filters+="format=yuv420p"
    }
    return filters.joinToString(",",prefix=",")
}
internal fun FilmAudioTrack.automationGain(outputMillis:Long)=keyframeGain(outputMillis)*(sourceFade?.gain(startMillis+outputMillis*speed.toDouble()) ?: 1f)
