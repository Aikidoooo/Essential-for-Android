package jp.essential.app.feature.fastedit

import kotlin.math.ceil
import kotlin.math.roundToLong

internal fun filmFrameMillis(index:Long,fps:Int):Long {
    require(fps>0 && index>=0)
    return (index*1000.0/fps).roundToLong()
}

/** ミリ秒丸めの前後で同じフレームへ止まらず、常に厳密に前後の位置を選ぶ。 */
internal fun filmStepFrame(position:Long,direction:Int,fps:Int,duration:Long):Long {
    require(fps>0 && direction!=0)
    val current=position.coerceIn(0,duration.coerceAtLeast(0))
    val index=(current*fps/1000.0).roundToLong()
    val frame=filmFrameMillis(index,fps)
    val next=if(direction>0)index+(if(frame>current)0 else 1) else index-(if(frame<current)0 else 1)
    if(next<0)return current
    val target=filmFrameMillis(next,fps)
    return if(target<duration)target else current
}

internal fun filmMinimumSourceFrame(speed:Float,fps:Int):Long {
    require(speed.isFinite() && speed>0 && fps>0)
    return ceil(1000.0*speed/fps).toLong().coerceAtLeast(1)
}
internal fun filmMinimumFraction(duration:Long,speed:Float,fps:Int):Float=
    (filmMinimumSourceFrame(speed,fps).toFloat()/duration.coerceAtLeast(1)).coerceAtMost(1f)

internal fun filmSnapTrim(value:FastEditSettings,baseline:FastEditSettings,duration:Long,fps:Int):FastEditSettings {
    require(duration>0)
    filmMinimumSourceFrame(value.speed,fps)
    val frame=1000.0*value.speed/fps
    fun snap(fraction:Float)=((fraction*duration/frame).roundToLong()*frame/duration.coerceAtLeast(1)).toFloat().coerceIn(0f,1f)
    var start=if(value.start!=baseline.start)snap(value.start) else value.start
    var end=if(value.end!=baseline.end)snap(value.end) else value.end
    val minimum=filmMinimumFraction(duration,value.speed,fps).coerceAtMost(value.end-value.start)
    if(end-start<minimum) {
        if(value.start!=baseline.start)start=(end-minimum).coerceAtLeast(0f)
        else end=(start+minimum).coerceAtMost(1f)
    }
    return value.copy(start=start,end=end)
}

internal fun filmFrameTime(position:Long,fps:Int):String {
    require(fps>0)
    val frame=(position.coerceAtLeast(0)*fps/1000.0).roundToLong()
    val seconds=frame/fps
    return java.lang.String.format(java.util.Locale.ROOT,"%02d:%02d:%02d:%02d",seconds/3600,seconds/60%60,seconds%60,frame%fps)
}
