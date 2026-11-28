package jp.essential.app.feature.fastedit

import android.graphics.Color
import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.roundToInt

private fun photoGrainRandom(x:Int,y:Int,seed:Int):Float {
    var hash=x* -1640531527 + y* -2048144777 + seed
    hash=(hash xor (hash ushr 16))* -2048144789
    hash=(hash xor (hash ushr 13))* -1028477387
    hash=hash xor (hash ushr 16)
    return ((hash ushr 24) and 255)/255f
}

internal fun photoGrainPixel(pixel:Int,x:Int,y:Int,amount:Float,seed:Int=0,size:Float=.5f,roughness:Float=.5f):Int {
    if(amount<=0f || pixel ushr 24==0)return pixel
    val cell=1+(size*7).roundToInt()
    val cellX=floor(x.toFloat()/cell);val cellY=floor(y.toFloat()/cell)
    val x0=cellX.toInt();val y0=cellY.toInt();val fx=x.toFloat()/cell-cellX;val fy=y.toFloat()/cell-cellY
    val top=photoGrainRandom(x0,y0,seed)*(1f-fx)+photoGrainRandom(x0+1,y0,seed)*fx
    val bottom=photoGrainRandom(x0,y0+1,seed)*(1f-fx)+photoGrainRandom(x0+1,y0+1,seed)*fx
    val clustered=top*(1f-fy)+bottom*fy
    val random=clustered*(1f-roughness)+photoGrainRandom(x,y,seed)*roughness
    val luminance=(.299f*Color.red(pixel)+.587f*Color.green(pixel)+.114f*Color.blue(pixel))/255f
    val midtoneWeight=.65f+.35f*(1f-abs(2f*luminance-1f))
    val delta=((random*2f-1f)*30f*amount*midtoneWeight*(.75f+.5f*roughness)).roundToInt()
    return Color.argb(Color.alpha(pixel),(Color.red(pixel)+delta).coerceIn(0,255),
        (Color.green(pixel)+delta).coerceIn(0,255),(Color.blue(pixel)+delta).coerceIn(0,255))
}
