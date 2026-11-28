package jp.essential.app.feature.fastedit

import android.content.Context
import android.net.Uri
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.nio.ByteBuffer
import java.nio.charset.CodingErrorAction

/** 選択した字幕だけを読み、UTF-8／BOM付きUTF-16と日本語の従来SRTを扱う。 */
internal suspend fun readFilmCaptionFile(context:Context,uri:Uri):List<FilmCaption> = withContext(Dispatchers.IO) {
    val bytes=context.contentResolver.openInputStream(uri)?.use { input ->
        val output=java.io.ByteArrayOutputStream();val buffer=ByteArray(8192)
        while(true) {
            currentCoroutineContext().ensureActive();val count=input.read(buffer);if(count<0)break
            require(output.size()+count<=2*1024*1024) { "字幕ファイルは2MBまでです" };output.write(buffer,0,count)
        }
        output.toByteArray()
    } ?: error("字幕を開けませんでした")
    fun decode(name:String)=java.nio.charset.Charset.forName(name).newDecoder().onMalformedInput(CodingErrorAction.REPORT)
        .onUnmappableCharacter(CodingErrorAction.REPORT).decode(ByteBuffer.wrap(bytes)).toString()
    val text=when {
        bytes.size>=2 && ((bytes[0]==0xff.toByte() && bytes[1]==0xfe.toByte()) || (bytes[0]==0xfe.toByte() && bytes[1]==0xff.toByte())) -> decode("UTF-16")
        else -> try { decode("UTF-8") } catch(_:java.nio.charset.CharacterCodingException) { decode("windows-31j") }
    }
    parseFilmSrt(text)
}
internal suspend fun writeFilmCaptionFile(context:Context,uri:Uri,cues:List<FilmCaption>)=withContext(Dispatchers.IO) {
    val bytes=writeFilmSrt(cues).toByteArray(Charsets.UTF_8)
    context.contentResolver.openOutputStream(uri,"wt")?.use { it.write(bytes) } ?: error("字幕を書き込めませんでした")
}
