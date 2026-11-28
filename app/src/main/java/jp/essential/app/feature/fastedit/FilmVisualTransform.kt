package jp.essential.app.feature.fastedit

import kotlin.math.*

/** 実際に適用できた倍率と角度で、指の中心を支点とした変形を求める。 */
internal fun transformFilmVisual(pose:FilmVisualPose,previous:PhotoPoint,current:PhotoPoint,zoom:Float,rotation:Float,aspect:Float,expandedBounds:Boolean=false):FilmVisualPose {
    require(zoom.isFinite() && zoom>0 && rotation.isFinite() && aspect.isFinite() && aspect>0)
    val minimumScale=if(expandedBounds)FILM_VISUAL_SCALE_MIN else .1f
    val maximumScale=if(expandedBounds)FILM_VISUAL_SCALE_MAX else 2f
    val minimumPosition=if(expandedBounds)FILM_VISUAL_POSITION_MIN else 0f
    val maximumPosition=if(expandedBounds)FILM_VISUAL_POSITION_MAX else 1f
    val scale=(pose.scale*zoom).coerceIn(minimumScale,maximumScale);val ratio=scale/pose.scale
    val angleValue=(pose.rotation+rotation).coerceIn(-360f,360f)
    val angle=Math.toRadians((angleValue-pose.rotation).toDouble());val a=cos(angle).toFloat();val b=sin(angle).toFloat()
    val x=pose.x-previous.x;val y=(pose.y-previous.y)/aspect
    return pose.copy(x=(current.x+(a*x-b*y)*ratio).coerceIn(minimumPosition,maximumPosition),y=(current.y+(b*x+a*y)*ratio*aspect).coerceIn(minimumPosition,maximumPosition),scale=scale,rotation=angleValue)
}
internal fun filmVisualCorners(pose:FilmVisualPose,aspect:Float,layerAspect:Float):List<PhotoPoint> {
    val angle=Math.toRadians(pose.rotation.toDouble());val a=cos(angle).toFloat();val b=sin(angle).toFloat()
    return listOf(-1f to -1f,1f to -1f,1f to 1f,-1f to 1f).map { (u,v) ->
        val x=u*pose.scale/2;val y=v*pose.scale/layerAspect/2
        PhotoPoint(pose.x+a*x-b*y,pose.y+(b*x+a*y)*aspect)
    }
}
/** 対角を保つ均等拡大。中心の値域に当たった場合も、可能な倍率の範囲へ収める。 */
internal fun filmVisualCornerPose(pose:FilmVisualPose,anchor:PhotoPoint,corner:PhotoPoint,target:PhotoPoint,aspect:Float,expandedBounds:Boolean=false):FilmVisualPose {
    val vx=corner.x-anchor.x;val vy=(corner.y-anchor.y)/aspect
    val denominator=vx*vx+vy*vy
    if(denominator<=1e-12f)return pose
    val minimumScale=if(expandedBounds)FILM_VISUAL_SCALE_MIN else .1f
    val maximumScale=if(expandedBounds)FILM_VISUAL_SCALE_MAX else 2f
    val minimumPosition=if(expandedBounds)FILM_VISUAL_POSITION_MIN else 0f
    val maximumPosition=if(expandedBounds)FILM_VISUAL_POSITION_MAX else 1f
    var low=minimumScale/pose.scale;var high=maximumScale/pose.scale
    fun constrain(origin:Float,direction:Float) {
        if(abs(direction)>1e-8f) {
            val first=(minimumPosition-origin)/direction;val second=(maximumPosition-origin)/direction
            low=maxOf(low,minOf(first,second));high=minOf(high,maxOf(first,second))
        }
    }
    constrain(anchor.x,pose.x-anchor.x);constrain(anchor.y,pose.y-anchor.y)
    if(low>high)return pose
    val ratio=(((target.x-anchor.x)*vx+(target.y-anchor.y)/aspect*vy)/denominator).coerceIn(low,high)
    return pose.copy(x=(anchor.x+(pose.x-anchor.x)*ratio).coerceIn(minimumPosition,maximumPosition),y=(anchor.y+(pose.y-anchor.y)*ratio).coerceIn(minimumPosition,maximumPosition),scale=(pose.scale*ratio).coerceIn(minimumScale,maximumScale))
}
