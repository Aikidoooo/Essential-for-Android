package jp.essential.app.feature.fastedit

import android.graphics.Bitmap
import android.graphics.Canvas
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import java.io.File
import java.util.Locale

/** 字幕の変化点だけをPNGへ描き、一つの入力ストリームとして動画へ渡す。 */
internal suspend fun prepareFilmCaptionSequence(directory:File,track:FilmCaptions,duration:Long,width:Int,height:Int):File? {
    val cues=track.cues.filter { it.text.isNotBlank() && it.startMillis<duration }
    if(!track.enabled || cues.isEmpty())return null
    val active=track.copy(cues=cues)
    val times=(listOf(0L,duration)+cues.flatMap { listOf(it.startMillis,it.endMillis.coerceAtMost(duration)) }).distinct().sorted()
    val painter=FilmCaptionPainter();val images=mutableMapOf<String,String>()
    val digest=java.security.MessageDigest.getInstance("SHA-256")
    val bitmap=Bitmap.createBitmap(width,height,Bitmap.Config.ARGB_8888)
    val listing=File(directory,"captions.ffconcat")
    try {
        listing.bufferedWriter(Charsets.UTF_8).use { writer ->
            writer.appendLine("ffconcat version 1.0")
            for((index,time) in times.withIndex()) {
                currentCoroutineContext().ensureActive()
                val text=if(time==duration)"" else active.activeText(time)
                // 長い重複字幕の全文を全変化点のキーとして保持しない。
                val state=digest.digest(text.toByteArray(Charsets.UTF_8)).joinToString("") { "%02x".format(it.toInt() and 255) }
                val name=images[state] ?: run {
                    val name="caption-${images.size}.png"
                    bitmap.eraseColor(android.graphics.Color.TRANSPARENT)
                    if(text.isNotEmpty())painter.draw(Canvas(bitmap),width,height,active,time)
                    File(directory,name).outputStream().use { check(bitmap.compress(Bitmap.CompressFormat.PNG,100,it)) }
                    images[state]=name;name
                }
                writer.appendLine("file '$name'")
                writer.appendLine("option framerate 1000")
                if(index<times.lastIndex)writer.appendLine("duration "+String.format(Locale.ROOT,"%.6f",(times[index+1]-time)/1000.0))
            }
        }
    } finally { bitmap.recycle() }
    return listing
}
