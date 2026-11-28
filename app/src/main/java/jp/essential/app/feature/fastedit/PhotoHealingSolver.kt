package jp.essential.app.feature.fastedit

import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

/** 境界の色差を固定し、内部の補正だけを調和補間する共役勾配法。 */
internal suspend fun solvePhotoHealingCorrection(width:Int,height:Int,inside:BooleanArray,boundary:FloatArray,stepX:Float=1f,stepY:Float=1f):FloatArray {
    require(width in 3..192 && height in 3..192 && inside.size==width*height && boundary.size==inside.size && boundary.all { it.isFinite() })
    require((0 until width).all { !inside[it] && !inside[(height-1)*width+it] } && (0 until height).all { !inside[it*width] && !inside[it*width+width-1] })
    require(stepX.isFinite() && stepY.isFinite() && stepX>0 && stepY>0)
    val squareX=stepX.toDouble()*stepX;val squareY=stepY.toDouble()*stepY
    val weightX=2*squareY/(squareX+squareY);val weightY=2*squareX/(squareX+squareY)
    val x=DoubleArray(boundary.size) { boundary[it].toDouble() }
    val residual=DoubleArray(x.size);val direction=DoubleArray(x.size);val product=DoubleArray(x.size)
    val unknown=inside.indices.filter { inside[it] }.toIntArray()
    if(unknown.isEmpty())return boundary.copyOf()
    var norm=0.0
    for(i in unknown) {
        val value=weightX*(x[i-1]+x[i+1])+weightY*(x[i-width]+x[i+width])-4*x[i]
        residual[i]=value;direction[i]=value;norm+=value*value
    }
    val threshold=maxOf(1e-10*norm,1e-8*unknown.size)
    for(iteration in 0 until 512) {
        if(iteration%8==0)currentCoroutineContext().ensureActive()
        if(norm<=threshold)break
        var denominator=0.0
        for(i in unknown) {
            product[i]=4*direction[i]-weightX*(direction[i-1]+direction[i+1])-weightY*(direction[i-width]+direction[i+width])
            denominator+=direction[i]*product[i]
        }
        if(denominator<=1e-24)break
        val step=norm/denominator
        var nextNorm=0.0
        for(i in unknown) {
            x[i]+=step*direction[i];residual[i]-=step*product[i];nextNorm+=residual[i]*residual[i]
        }
        val ratio=nextNorm/norm
        for(i in unknown)direction[i]=residual[i]+ratio*direction[i]
        norm=nextNorm
    }
    return FloatArray(x.size) { x[it].toFloat() }
}
