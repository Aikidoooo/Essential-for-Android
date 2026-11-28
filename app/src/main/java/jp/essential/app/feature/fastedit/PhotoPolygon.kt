package jp.essential.app.feature.fastedit

import kotlin.math.sqrt

/** 偶奇規則で内外を求め、画素比で補正した辺への最短距離をぼかしに使う。 */
internal fun photoPolygonDistance(points:List<PhotoPoint>,x:Float,y:Float,aspect:Float):Float {
    var inside=false;var closest=Float.POSITIVE_INFINITY
    var previous=points.last()
    for(current in points) {
        if((current.y>y)!=(previous.y>y) && x<(previous.x-current.x)*(y-current.y)/(previous.y-current.y)+current.x)inside=!inside
        val dx=(current.x-previous.x)*aspect;val dy=current.y-previous.y
        val px=(x-previous.x)*aspect;val py=y-previous.y
        val length=dx*dx+dy*dy
        val t=if(length>0f)((px*dx+py*dy)/length).coerceIn(0f,1f) else 0f
        val ex=px-t*dx;val ey=py-t*dy
        closest=minOf(closest,ex*ex+ey*ey);previous=current
    }
    val distance=sqrt(closest)
    return if(inside || distance<=.000001f)distance else -distance
}
