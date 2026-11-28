package jp.essential.app.feature.fastedit

import android.content.Context
import android.graphics.*
import android.net.Uri
import jp.essential.app.feature.files.*
import java.io.File

internal object PhotoEditFixture {
    fun bitmap(): Bitmap = Bitmap.createBitmap(640, 420, Bitmap.Config.ARGB_8888).apply {
        val canvas = Canvas(this)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { shader = LinearGradient(0f,0f,640f,420f,intArrayOf(Color.rgb(55,80,130),Color.rgb(155,125,100)),null,Shader.TileMode.CLAMP) }
        canvas.drawRect(0f,0f,640f,420f,paint)
        paint.shader = null; paint.color=Color.rgb(195,155,115)
        canvas.drawCircle(340f,200f,95f,paint)
        paint.color=Color.rgb(50,85,65); canvas.drawRoundRect(100f,300f,540f,380f,18f,18f,paint)
        paint.color=Color.rgb(175,180,190); canvas.drawCircle(475f,100f,40f,paint)
    }
    fun file(context: Context): Pair<File, ReferencedFile> {
        val source=File(context.cacheDir,"photo-test-${System.nanoTime()}.png")
        val bitmap=bitmap()
        source.outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG,100,it) }; bitmap.recycle()
        return source to ReferencedFile(Uri.fromFile(source),source.name,"image/png",ReferencedMediaType.Image,source.length(),widthPixels=640,heightPixels=420)
    }
    fun mask(width:Int,height:Int):Bitmap=Bitmap.createBitmap(width,height,Bitmap.Config.ARGB_8888).apply {
        Canvas(this).drawRect(width*.25f,height*.25f,width*.75f,height*.75f,Paint().apply{color=Color.WHITE})
    }
}
