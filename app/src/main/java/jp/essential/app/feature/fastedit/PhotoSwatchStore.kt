package jp.essential.app.feature.fastedit

import android.content.Context
import android.util.AtomicFile
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

internal class PhotoSwatchLimitException:IllegalStateException()

/** 個人パレットを原子的に保存し、複数の色選択画面からの更新も直列化する。 */
internal class PhotoSwatchStore(private val file:File) {
    constructor(context:Context):this(File(context.filesDir,"fast-edit-swatches.json"))
    companion object {
        const val Maximum=32
        private val mutex=Mutex()
    }
    suspend fun load():List<Int> = withContext(Dispatchers.IO) { mutex.withLock { read() } }
    suspend fun save(color:Int):List<Int> = update { colors ->
        if(color !in colors && colors.size>=Maximum)throw PhotoSwatchLimitException()
        listOf(color)+colors.filterNot { it==color }
    }
    suspend fun remove(color:Int):List<Int> = update { colors -> colors.filterNot { it==color } }
    private suspend fun update(change:(List<Int>)->List<Int>):List<Int> = withContext(Dispatchers.IO+NonCancellable) {
        mutex.withLock {
            val previous=read();val next=change(previous)
            if(next!=previous) {
                file.parentFile?.let { require(it.isDirectory || it.mkdirs()) }
                val atomic=AtomicFile(file)
                val stream=atomic.startWrite()
                try {
                    val json=JSONObject().put("version",1).put("colors",JSONArray(next))
                    stream.write(json.toString().toByteArray(Charsets.UTF_8));atomic.finishWrite(stream)
                } catch(error:Throwable) { atomic.failWrite(stream);throw error }
            }
            next
        }
    }
    private fun read():List<Int> {
        val atomic=AtomicFile(file)
        val bytes=try { atomic.openRead().use { input ->
            val buffer=ByteArray(16*1024+1);var count=0
            while(count<buffer.size) { val read=input.read(buffer,count,buffer.size-count);if(read<0)break;count+=read }
            buffer.copyOf(count)
        } }
            catch(error:java.io.FileNotFoundException) { if(!file.exists())return emptyList() else throw error }
        require(bytes.size<=16*1024)
        val json=JSONObject(bytes.toString(Charsets.UTF_8));require(json.getInt("version")==1)
        val colors=json.getJSONArray("colors");require(colors.length()<=Maximum)
        val result=List(colors.length()) { index ->
            val value=colors.get(index).toString().toLongOrNull() ?: error("保存色の値が不正です")
            require(value in Int.MIN_VALUE.toLong()..Int.MAX_VALUE.toLong());value.toInt()
        }
        require(result.distinct().size==result.size)
        return result
    }
}
