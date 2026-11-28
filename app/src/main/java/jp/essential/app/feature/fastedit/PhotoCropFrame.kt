package jp.essential.app.feature.fastedit

/** 比率固定時は反対の角・辺を支点にし、画像の端でも比率を崩さない。 */
internal fun dragPhotoCropFrame(region:PhotoRegion,handle:Int,origin:PhotoPoint,target:PhotoPoint,sourceAspect:Float,rotation:Int,outputRatio:Float?):PhotoRegion {
    require(handle in -1..7 && sourceAspect.isFinite() && sourceAspect>0)
    require(outputRatio==null || outputRatio.isFinite() && outputRatio>0)
    if(outputRatio==null || handle<0)return dragPhotoMaskFrame(region,handle,origin,target)
    val ratio=(if(rotation.mod(2)==0)outputRatio else 1/outputRatio)/sourceAspect
    val dx=target.x-origin.x;val dy=target.y-origin.y
    val width=region.right-region.left;val height=region.bottom-region.top
    val minimumWidth=maxOf(minOf(.005f,width),minOf(.005f,height)*ratio)
    val cx=(region.left+region.right)/2;val cy=(region.top+region.bottom)/2
    if(handle<4) {
        val right=handle==1 || handle==2;val bottom=handle==2 || handle==3
        val anchorX=if(right)region.left else region.right;val anchorY=if(bottom)region.top else region.bottom
        val wantedWidth=width+if(right)dx else -dx;val wantedHeight=height+if(bottom)dy else -dy
        val squareAspect=sourceAspect*sourceAspect
        val projected=(wantedWidth*squareAspect+wantedHeight/ratio)/(squareAspect+1/(ratio*ratio))
        val available=minOf(if(right)1-anchorX else anchorX,(if(bottom)1-anchorY else anchorY)*ratio)
        val w=projected.coerceIn(minOf(minimumWidth,available),available);val h=w/ratio
        return PhotoRegion(if(right)anchorX else anchorX-w,if(bottom)anchorY else anchorY-h,if(right)anchorX+w else anchorX,if(bottom)anchorY+h else anchorY)
    }
    if(handle==4 || handle==6) {
        val bottom=handle==6;val anchor=if(bottom)region.top else region.bottom
        val available=minOf(if(bottom)1-anchor else anchor,2*minOf(cx,1-cx)/ratio)
        val h=(height+if(bottom)dy else -dy).coerceIn(minOf(minimumWidth/ratio,available),available);val w=h*ratio
        return PhotoRegion(cx-w/2,if(bottom)anchor else anchor-h,cx+w/2,if(bottom)anchor+h else anchor)
    }
    val right=handle==5;val anchor=if(right)region.left else region.right
    val available=minOf(if(right)1-anchor else anchor,2*minOf(cy,1-cy)*ratio)
    val w=(width+if(right)dx else -dx).coerceIn(minOf(minimumWidth,available),available);val h=w/ratio
    return PhotoRegion(if(right)anchor else anchor-w,cy-h/2,if(right)anchor+w else anchor,cy+h/2)
}
