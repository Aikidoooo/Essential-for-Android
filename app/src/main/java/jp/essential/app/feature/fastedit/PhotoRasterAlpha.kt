package jp.essential.app.feature.fastedit

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.Base64
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import java.io.ByteArrayOutputStream

/** 画像レイヤーの透明度を、選択領域として保存する。 */
internal data class PhotoRasterAlpha(val width:Int,val height:Int,val pngBase64:String) {
    init {
        require(width in 1..4096 && height in 1..4096)
        require(width.toLong()*height<=16_777_216L)
        require(pngBase64.isNotEmpty() && pngBase64.length<=6*1024*1024)
    }

    fun decode():Bitmap {
        val bytes=Base64.decode(pngBase64,Base64.DEFAULT)
        val bounds=BitmapFactory.Options().apply { inJustDecodeBounds=true }
        BitmapFactory.decodeByteArray(bytes,0,bytes.size,bounds)
        require(bounds.outWidth==width && bounds.outHeight==height && bounds.outWidth.toLong()*bounds.outHeight<=16_777_216L)
        return BitmapFactory.decodeByteArray(bytes,0,bytes.size,BitmapFactory.Options().apply {
            inPreferredConfig=Bitmap.Config.ARGB_8888
        }) ?: error("選択alphaを読み込めません")
    }

    companion object {
        /** 8bit alpha配列を既存のPNG選択mask形式へ保存する。 */
        suspend fun fromAlpha(width:Int,height:Int,alphaValues:ByteArray):PhotoRasterAlpha {
            require(width in 1..4096 && height in 1..4096 && width.toLong()*height<=16_777_216L && alphaValues.size==width*height)
            val alphaImage=Bitmap.createBitmap(width,height,Bitmap.Config.ARGB_8888)
            try {
                val output=IntArray(width)
                val context=currentCoroutineContext()
                for(y in 0 until height) {
                    context.ensureActive()
                    for(x in 0 until width)output[x]=((alphaValues[y*width+x].toInt() and 255) shl 24) or 0x00ffffff
                    alphaImage.setPixels(output,0,width,0,y,width,1)
                }
                val bytes=ByteArrayOutputStream().use { stream ->
                    check(alphaImage.compress(Bitmap.CompressFormat.PNG,100,stream))
                    stream.toByteArray()
                }
                val encoded=Base64.encodeToString(bytes,Base64.NO_WRAP)
                require(encoded.length<=6*1024*1024) { "選択alphaが大きすぎます" }
                return PhotoRasterAlpha(width,height,encoded)
            } finally { alphaImage.recycle() }
        }

        suspend fun fromSelectionStates(width:Int,height:Int,states:ByteArray):PhotoRasterAlpha {
            require(width in 1..4096 && height in 1..4096 && width.toLong()*height<=16_777_216L && states.size==(width*height+3)/4)
            val image=Bitmap.createBitmap(width,height,Bitmap.Config.ARGB_8888)
            try {
                val input=IntArray(width)
                val context=currentCoroutineContext()
                for(y in 0 until height) {
                    context.ensureActive()
                    for(x in 0 until width) {
                        val index=y*width+x
                        val shift=(index and 3)*2
                        val selected=(states[index ushr 2].toInt() ushr shift) and 3
                        input[x]=if(selected==2)0xffffffff.toInt() else 0x00ffffff
                    }
                    image.setPixels(input,0,width,0,y,width,1)
                }
                val bytes=ByteArrayOutputStream().use { stream ->
                    check(image.compress(Bitmap.CompressFormat.PNG,100,stream))
                    stream.toByteArray()
                }
                val encoded=Base64.encodeToString(bytes,Base64.NO_WRAP)
                require(encoded.length<=6*1024*1024) { "選択alphaが大きすぎます" }
                return PhotoRasterAlpha(width,height,encoded)
            } finally { image.recycle() }
        }

        suspend fun fromBitmap(source:Bitmap):PhotoRasterAlpha {
            require(source.width in 1..4096 && source.height in 1..4096 && source.width.toLong()*source.height<=16_777_216L)
            val alphaImage=Bitmap.createBitmap(source.width,source.height,Bitmap.Config.ARGB_8888)
            try {
                val input=IntArray(source.width)
                val output=IntArray(source.width)
                val context=currentCoroutineContext()
                for(y in 0 until source.height) {
                    context.ensureActive()
                    source.getPixels(input,0,source.width,0,y,source.width,1)
                    for(x in input.indices)output[x]=((input[x] ushr 24) shl 24) or 0x00ffffff
                    alphaImage.setPixels(output,0,source.width,0,y,source.width,1)
                }
                val bytes=ByteArrayOutputStream().use { stream ->
                    check(alphaImage.compress(Bitmap.CompressFormat.PNG,100,stream))
                    stream.toByteArray()
                }
                val encoded=Base64.encodeToString(bytes,Base64.NO_WRAP)
                require(encoded.length<=6*1024*1024) { "選択alphaが大きすぎます" }
                return PhotoRasterAlpha(source.width,source.height,encoded)
            } finally { alphaImage.recycle() }
        }
    }
}
