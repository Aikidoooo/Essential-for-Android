package jp.essential.app.feature.fastedit

/** 元の時間軸を固定基準にし、方向反転で目的位置が飛ばないようにする。 */
internal data class FilmClipDrag(val project:FilmProject,val id:String,val scale:Float,
    val initialScroll:Int,val pointerStart:Float,val delta:Float=0f) {
    init { require(scale.isFinite() && scale>0 && project.clips.any { it.id==id }) }
    fun displacement(scroll:Int)=delta+scroll-initialScroll
    fun destination(scroll:Int):Int {
        val clip=project.clips.first { it.id==id }
        val center=project.offsetOf(id)+clip.durationMillis/2.0+displacement(scroll)/scale
        return project.clips.count { it.id!=id && project.offsetOf(it.id)+it.durationMillis/2.0<center }
    }
    fun pointerInViewport()=pointerStart+delta
}
