package jp.essential.app.feature.fastedit

import android.graphics.Bitmap
import android.graphics.Color
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

internal enum class PhotoSelectionRefinementOperation { Expand, Contract, Feather, Smooth, Border }

/** 一般選択の最終coverageを画素化して境界編集し、保存可能なalpha選択へ変換する。 */
internal suspend fun refinePhotoSelection(source:Bitmap,mask:PhotoLayerMask,
    operation:PhotoSelectionRefinementOperation,radius:Int):PhotoLayerMask=withContext(Dispatchers.Default) {
    require(radius in 1..64)
    val width=source.width;val height=source.height
    require(width in 1..4096 && height in 1..4096 && width.toLong()*height<=16_777_216L)
    val cache=PhotoLayerMaskCache()
    var coverage:Bitmap?=null
    var result:Bitmap?=null
    try {
        coverage=cache.bitmap(mask,width,height,source=source)
        val pixels=ByteArray(width*height)
        val row=IntArray(width)
        for(y in 0 until height) {
            currentCoroutineContext().ensureActive()
            coverage.getPixels(row,0,width,0,y,width,1)
            val offset=y*width
            for(x in 0 until width)pixels[offset+x]=(Color.alpha(row[x])).toByte()
        }
        val refined=refinePhotoCoverage(pixels,width,height,radius,operation)
        result=Bitmap.createBitmap(width,height,Bitmap.Config.ALPHA_8)
        val outputRow=IntArray(width)
        for(y in 0 until height) {
            currentCoroutineContext().ensureActive()
            val offset=y*width
            for(x in 0 until width)outputRow[x]=((refined[offset+x].toInt() and 255) shl 24)
            result.setPixels(outputRow,0,width,0,y,width,1)
        }
        PhotoLayerMask(rasterAlpha=PhotoRasterAlpha.fromBitmap(result))
    } finally {
        result?.recycle()
        cache.clear()
    }
}

/** 半径付きの灰色形態演算と箱型ぼかしを、元配列を変更せずに実行する。 */
internal suspend fun refinePhotoCoverage(input:ByteArray,width:Int,height:Int,radius:Int,
    operation:PhotoSelectionRefinementOperation):ByteArray {
    require(width>0 && height>0 && input.size==width*height && radius in 1..64)
    val scratch=ByteArray(input.size)
    val first=ByteArray(input.size)
    val second=ByteArray(input.size)
    when(operation) {
        PhotoSelectionRefinementOperation.Expand -> filterPhotoMorphology(input,width,height,radius,true,scratch,first)
        PhotoSelectionRefinementOperation.Contract -> filterPhotoMorphology(input,width,height,radius,false,scratch,first)
        PhotoSelectionRefinementOperation.Feather -> filterPhotoBoxBlur(input,width,height,radius,scratch,first)
        PhotoSelectionRefinementOperation.Smooth -> {
            filterPhotoMorphology(input,width,height,radius,false,scratch,first)
            filterPhotoMorphology(first,width,height,radius,true,scratch,second)
            filterPhotoMorphology(second,width,height,radius,true,scratch,first)
            filterPhotoMorphology(first,width,height,radius,false,scratch,second)
        }
        PhotoSelectionRefinementOperation.Border -> {
            filterPhotoMorphology(input,width,height,radius,true,scratch,first)
            filterPhotoMorphology(input,width,height,radius,false,scratch,second)
            for(index in first.indices)first[index]=(first[index].toInt().and(255)-second[index].toInt().and(255)).coerceAtLeast(0).toByte()
        }
    }
    return when(operation) {
        PhotoSelectionRefinementOperation.Smooth -> second
        else -> first
    }
}

private suspend fun filterPhotoMorphology(input:ByteArray,width:Int,height:Int,radius:Int,maximum:Boolean,
    horizontal:ByteArray,output:ByteArray) {
    val context=currentCoroutineContext()
    val deque=IntArray(maxOf(width,height))
    for(y in 0 until height) {
        context.ensureActive()
        filterPhotoLine(input,y*width,1,width,radius,maximum,false,horizontal,y*width,1,deque)
    }
    for(x in 0 until width) {
        context.ensureActive()
        filterPhotoLine(horizontal,x,width,height,radius,maximum,false,output,x,width,deque)
    }
}

private suspend fun filterPhotoBoxBlur(input:ByteArray,width:Int,height:Int,radius:Int,
    horizontal:ByteArray,output:ByteArray) {
    val context=currentCoroutineContext()
    val deque=IntArray(maxOf(width,height))
    for(y in 0 until height) {
        context.ensureActive()
        filterPhotoLine(input,y*width,1,width,radius,false,true,horizontal,y*width,1,deque)
    }
    for(x in 0 until width) {
        context.ensureActive()
        filterPhotoLine(horizontal,x,width,height,radius,false,true,output,x,width,deque)
    }
}

private fun filterPhotoLine(input:ByteArray,inputOffset:Int,inputStride:Int,length:Int,radius:Int,
    maximum:Boolean,average:Boolean,output:ByteArray,outputOffset:Int,outputStride:Int,deque:IntArray) {
    var head=0;var tail=0;var next=0;var sum=0
    val window=radius*2+1
    for(position in 0 until length) {
        val start=position-radius
        val end=minOf(length-1,position+radius)
        if(average) {
            while(next<=end) {
                sum+=input[inputOffset+next*inputStride].toInt() and 255
                next++
            }
            if(position>0) {
                val leaving=position-radius-1
                if(leaving>=0)sum-=input[inputOffset+leaving*inputStride].toInt() and 255
            }
            output[outputOffset+position*outputStride]=(sum/window).toByte()
        } else {
            while(next<=end) {
                val value=input[inputOffset+next*inputStride].toInt() and 255
                while(tail>head) {
                    val previous=input[inputOffset+deque[tail-1]*inputStride].toInt() and 255
                    if(if(maximum)value>=previous else value<=previous)tail-- else break
                }
                deque[tail++]=next++
            }
            while(head<tail && deque[head]<start)head++
            val outside=start<0 || position+radius>=length
            val value=if(!maximum && outside)0 else if(head<tail)input[inputOffset+deque[head]*inputStride].toInt() and 255 else 0
            output[outputOffset+position*outputStride]=value.toByte()
        }
    }
}
