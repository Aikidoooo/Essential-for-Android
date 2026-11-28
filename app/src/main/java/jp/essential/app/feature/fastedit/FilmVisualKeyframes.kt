package jp.essential.app.feature.fastedit

internal const val FILM_VISUAL_POSITION_MIN = -4f
internal const val FILM_VISUAL_POSITION_MAX = 5f
internal const val FILM_VISUAL_SCALE_MIN = .1f
internal const val FILM_VISUAL_SCALE_MAX = 10f

internal data class FilmVisualPose(val x:Float=.5f,val y:Float=.5f,val scale:Float=.5f,val opacity:Float=1f,val rotation:Float=0f) {
    init { require(listOf(x,y,scale,opacity).all { it.isFinite() } && x in FILM_VISUAL_POSITION_MIN..FILM_VISUAL_POSITION_MAX && y in FILM_VISUAL_POSITION_MIN..FILM_VISUAL_POSITION_MAX && scale in FILM_VISUAL_SCALE_MIN..FILM_VISUAL_SCALE_MAX && opacity in 0f..1f) }
    init { require(rotation.isFinite() && rotation in -360f..360f) }
    fun value(property:Int)=when(property) { 0->x;1->y;2->scale;4->rotation;else->opacity }
}
internal data class FilmVisualKeyframe(val time:Long,val pose:FilmVisualPose,val curve:FilmKeyframeCurve=FilmKeyframeCurve.Linear) { init { require(time>=0) } }

/** 左の点が持つ曲線で区間を補間し、範囲外は端の姿勢を保つ。 */
internal fun filmVisualPose(keys:List<FilmVisualKeyframe>,time:Long,fallback:FilmVisualPose):FilmVisualPose {
    if(keys.isEmpty())return fallback
    if(time<=keys.first().time)return keys.first().pose
    for(index in 1 until keys.size) {
        val right=keys[index];val left=keys[index-1]
        if(time<=right.time) {
            val progress=left.curve.weight((time-left.time).toDouble()/(right.time-left.time))
            fun mix(a:Float,b:Float)=(a+(b-a)*progress).toFloat()
            return FilmVisualPose(mix(left.pose.x,right.pose.x),mix(left.pose.y,right.pose.y),mix(left.pose.scale,right.pose.scale),mix(left.pose.opacity,right.pose.opacity),mix(left.pose.rotation,right.pose.rotation))
        }
    }
    return keys.last().pose
}
internal fun FilmVisualLayer.poseAt(time:Long)=filmVisualPose(keyframes,time,FilmVisualPose(x,y,scale,opacity,rotation))
internal fun FilmVisualLayer.withPose(time:Long,pose:FilmVisualPose):FilmVisualLayer {
    if(keyframes.isEmpty())return copy(x=pose.x,y=pose.y,scale=pose.scale,opacity=pose.opacity,rotation=pose.rotation)
    return putKeyframe(time,pose)
}
internal fun FilmVisualLayer.putKeyframe(time:Long,pose:FilmVisualPose=poseAt(time)):FilmVisualLayer {
    if(keyframes.size>=32 && keyframes.none { it.time==time })return this
    return copy(keyframes=(keyframes.filterNot { it.time==time }+FilmVisualKeyframe(time,pose,keyframes.firstOrNull { it.time==time }?.curve ?: FilmKeyframeCurve.Linear)).sortedBy { it.time })
}
internal fun FilmVisualLayer.atPosition(position:Long):FilmVisualLayer {
    val pose=poseAt(position-offsetMillis)
    return copy(x=pose.x,y=pose.y,scale=pose.scale,opacity=pose.opacity,rotation=pose.rotation,keyframes=emptyList())
}
internal val FilmVisualLayer.hasVisiblePose get()=if(keyframes.isEmpty())opacity>0 else keyframes.any { it.pose.opacity>0 }

/** FFmpeg側にも同じ区間と端点を渡し、UIだけで動く疑似キーフレームにしない。 */
internal fun filmVisualExpression(keys:List<FilmVisualKeyframe>,property:Int,fallback:Float,time:String):String {
    fun number(value:Double)=java.lang.String.format(java.util.Locale.ROOT,"%.8f",value)
    if(keys.isEmpty())return number(fallback.toDouble())
    var expression=number(keys.last().pose.value(property).toDouble())
    for(index in keys.lastIndex downTo 1) {
        val left=keys[index-1];val right=keys[index]
        val start=number(left.time/1000.0);val end=number(right.time/1000.0)
        val first=number(left.pose.value(property).toDouble());val delta=number((right.pose.value(property)-left.pose.value(property)).toDouble())
        val progress="(($time-($start))/(${number((right.time-left.time)/1000.0)}))"
        expression="if(lt($time,$end),$first+($delta)*${left.curve.expression(progress)},$expression)"
    }
    return "if(lt($time,${number(keys.first().time/1000.0)}),${number(keys.first().pose.value(property).toDouble())},$expression)"
}
