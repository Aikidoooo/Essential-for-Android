package jp.essential.app.feature.fastedit

import android.content.Context
import android.media.MediaPlayer
import android.net.Uri
import android.util.AtomicFile
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import jp.essential.app.feature.files.ReferencedFile
import jp.essential.app.feature.files.ReferencedMediaType
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileNotFoundException
import java.util.UUID

internal data class FilmSoundtrackEntry(
    val id: String,
    val name: String,
    val mimeType: String,
    val durationMillis: Long,
    val sizeBytes: Long,
    val available: Boolean,
)

internal data class FilmSoundtrackProjectCopy(val media: ReferencedFile, val temporaryFile: File)

internal class FilmSoundtrackLibraryLimitException : IllegalStateException()

/** ユーザーが選んだ音源だけをアプリ内へ保存し、複数プロジェクトから再利用する。 */
internal class FilmSoundtrackLibraryStore(private val context: Context) {
    private val root = File(context.filesDir, "film-soundtrack-library")
    private val indexFile = File(root, "index.json")

    companion object {
        const val MaximumEntries = 256
        private const val MaximumIndexBytes = 512 * 1024
        private val mutex = Mutex()
        private val idPattern = Regex("[a-f0-9-]{36}")
    }

    suspend fun load(): List<FilmSoundtrackEntry> = withContext(Dispatchers.IO) {
        mutex.withLock { readIndex() }
    }

    suspend fun save(source: ReferencedFile): FilmSoundtrackEntry = withContext(Dispatchers.IO) {
        require(source.type == ReferencedMediaType.Audio && source.mimeType.startsWith("audio/") && source.durationMillis > 0L)
        mutex.withLock {
            val entries = readIndex()
            if (entries.size >= MaximumEntries) throw FilmSoundtrackLibraryLimitException()
            require(root.isDirectory || root.mkdirs())
            val id = UUID.randomUUID().toString()
            val target = assetFile(id)
            val partial = File(root, "$id.part")
            try {
                var total = 0L
                val input = context.contentResolver.openInputStream(source.uri) ?: throw FileNotFoundException()
                val taskContext = currentCoroutineContext()
                input.use { sourceStream ->
                    partial.outputStream().buffered(128 * 1024).use { destination ->
                        val buffer = ByteArray(128 * 1024)
                        while (true) {
                            taskContext.ensureActive()
                            val count = sourceStream.read(buffer)
                            if (count < 0) break
                            if (count > 0) {
                                destination.write(buffer, 0, count)
                                total += count
                            }
                        }
                    }
                }
                require(total > 0L)
                check(partial.renameTo(target))
                val cleanName = source.name.filterNot(Char::isISOControl).trim().take(160).ifEmpty { "音源" }
                val entry = FilmSoundtrackEntry(id, cleanName, source.mimeType, source.durationMillis, total, true)
                writeIndex(entries + entry)
                entry
            } catch (error: Throwable) {
                partial.delete()
                target.delete()
                throw error
            }
        }
    }

    suspend fun remove(id: String): List<FilmSoundtrackEntry> = withContext(Dispatchers.IO) {
        require(idPattern.matches(id))
        mutex.withLock {
            val entries = readIndex()
            val updated = entries.filterNot { it.id == id }
            if (updated.size != entries.size) {
                writeIndex(updated)
                assetFile(id).delete()
            }
            updated
        }
    }

    suspend fun copyToProject(entry: FilmSoundtrackEntry): FilmSoundtrackProjectCopy = withContext(Dispatchers.IO) {
        require(idPattern.matches(entry.id))
        mutex.withLock {
            val stored = readIndex().firstOrNull { it.id == entry.id } ?: error("保存済み音源がありません")
            val source = assetFile(stored.id)
            check(source.isFile && source.length() == stored.sizeBytes) { "保存済み音源を読み取れません" }
            val temporary = File(context.cacheDir, "film-soundtrack-${UUID.randomUUID()}.bin")
            try {
                source.inputStream().buffered(128 * 1024).use { input ->
                    temporary.outputStream().buffered(128 * 1024).use { output -> input.copyTo(output) }
                }
                check(temporary.length() == stored.sizeBytes)
                val media = ReferencedFile(
                    Uri.fromFile(temporary), stored.name, stored.mimeType, ReferencedMediaType.Audio,
                    stored.sizeBytes, stored.durationMillis,
                )
                FilmSoundtrackProjectCopy(media, temporary)
            } catch (error: Throwable) {
                temporary.delete()
                throw error
            }
        }
    }

    private fun assetFile(id: String) = File(root, "$id.bin")

    private fun readIndex(): List<FilmSoundtrackEntry> {
        val bytes = try {
            AtomicFile(indexFile).openRead().use { input ->
                val buffer = ByteArray(MaximumIndexBytes + 1)
                var length = 0
                while (length < buffer.size) {
                    val count = input.read(buffer, length, buffer.size - length)
                    if (count < 0) break
                    length += count
                }
                require(length <= MaximumIndexBytes)
                buffer.copyOf(length)
            }
        } catch (error: FileNotFoundException) {
            if (!indexFile.exists()) return emptyList() else throw error
        }
        val json = JSONObject(bytes.toString(Charsets.UTF_8))
        require(json.getInt("version") == 1)
        val array = json.getJSONArray("entries")
        require(array.length() <= MaximumEntries)
        val entries = List(array.length()) { index ->
            val item = array.getJSONObject(index)
            val id = item.getString("id")
            val name = item.getString("name")
            val mimeType = item.getString("mime")
            val duration = item.getLong("duration")
            val size = item.getLong("size")
            require(idPattern.matches(id) && name.isNotBlank() && name.length <= 160)
            require(mimeType.startsWith("audio/") && duration > 0L && size > 0L)
            val file = assetFile(id)
            FilmSoundtrackEntry(id, name, mimeType, duration, size, file.isFile && file.length() == size)
        }
        require(entries.map { it.id }.distinct().size == entries.size)
        return entries
    }

    private fun writeIndex(entries: List<FilmSoundtrackEntry>) {
        require(entries.size <= MaximumEntries)
        if (!root.isDirectory) require(root.mkdirs())
        val json = JSONObject().put("version", 1).put("entries", JSONArray().apply {
            entries.forEach { entry ->
                put(JSONObject().put("id", entry.id).put("name", entry.name).put("mime", entry.mimeType)
                    .put("duration", entry.durationMillis).put("size", entry.sizeBytes))
            }
        })
        val atomic = AtomicFile(indexFile)
        val output = atomic.startWrite()
        try {
            output.write(json.toString().toByteArray(Charsets.UTF_8))
            atomic.finishWrite(output)
        } catch (error: Throwable) {
            atomic.failWrite(output)
            throw error
        }
    }
}

internal enum class FilmSoundtrackDurationFilter(val label: String) {
    All("すべて"), Under15("15秒未満"), From15To30("15〜30秒"), From30To60("30〜60秒"), Over60("60秒以上");

    fun includes(durationMillis: Long): Boolean = when (this) {
        All -> true
        Under15 -> durationMillis < 15_000L
        From15To30 -> durationMillis in 15_000L until 30_000L
        From30To60 -> durationMillis in 30_000L until 60_000L
        Over60 -> durationMillis >= 60_000L
    }
}

@Composable
internal fun FilmSoundtrackLibrarySheet(
    entries: List<FilmSoundtrackEntry>,
    loading: Boolean,
    canAdd: Boolean,
    message: String?,
    onImport: () -> Unit,
    onAdd: (FilmSoundtrackEntry) -> Unit,
    onRemove: (FilmSoundtrackEntry) -> Unit,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    val owner = LocalLifecycleOwner.current
    var query by remember { mutableStateOf("") }
    var durationFilter by remember { mutableStateOf(FilmSoundtrackDurationFilter.All) }
    var previewId by remember { mutableStateOf<String?>(null) }
    var previewPlaying by remember { mutableStateOf(false) }
    var previewLoading by remember { mutableStateOf(false) }
    val previewer = remember {
        FilmSoundtrackPreviewer { id, playing, loadingState ->
            previewId = id
            previewPlaying = playing
            previewLoading = loadingState
        }
    }
    DisposableEffect(previewer, owner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_STOP) previewer.stop()
        }
        owner.lifecycle.addObserver(observer)
        onDispose {
            owner.lifecycle.removeObserver(observer)
            previewer.release()
        }
    }
    val filtered = remember(entries, query, durationFilter) {
        entries.filter { entry ->
            (query.isBlank() || entry.name.contains(query.trim(), ignoreCase = true)) && durationFilter.includes(entry.durationMillis)
        }
    }
    EditorToolSheet(onDismissRequest = { previewer.stop(); onDismiss() }) {
        Column(Modifier.fillMaxWidth().padding(20.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            EditorPanelTitle("音源ライブラリ")
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                Button(onClick = onImport, enabled = !loading, modifier = Modifier.testTag("film-soundtrack-import")) { Text("音源を保存") }
            }
            OutlinedTextField(
                value = query,
                onValueChange = { query = it },
                singleLine = true,
                label = { Text("検索") },
                enabled = !loading,
                modifier = Modifier.fillMaxWidth().testTag("film-soundtrack-search"),
            )
            Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                FilmSoundtrackDurationFilter.entries.forEach { filter ->
                    FilterChip(
                        selected = durationFilter == filter,
                        onClick = { durationFilter = filter },
                        label = { Text(filter.label) },
                        modifier = Modifier.testTag("film-soundtrack-filter-${filter.name}"),
                    )
                }
            }
            if (loading) CircularProgressIndicator(Modifier.testTag("film-soundtrack-loading"))
            if (message != null) Text(message, fontSize = 12.sp)
            if (!loading && entries.isEmpty()) Text("保存済み音源はありません", fontSize = 13.sp, modifier = Modifier.testTag("film-soundtrack-empty"))
            else if (!loading && filtered.isEmpty()) Text("該当する音源はありません", fontSize = 13.sp, modifier = Modifier.testTag("film-soundtrack-no-results"))
            LazyColumn(Modifier.fillMaxWidth().heightIn(max = 390.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                items(filtered, key = { it.id }) { entry ->
                    Column(Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                            Column(Modifier.weight(1f)) {
                                Text(entry.name, maxLines = 1)
                                Text("${filmTime(entry.durationMillis)}  ·  ${formatSoundtrackBytes(entry.sizeBytes)}", fontSize = 12.sp)
                            }
                            TextButton(
                                onClick = { if (previewId == entry.id && previewLoading) previewer.stop() else previewer.toggle(entry, libraryFile(context, entry)) },
                                enabled = entry.available,
                                modifier = Modifier.testTag("film-soundtrack-preview-${entry.id}"),
                            ) {
                                Text(when {
                                    previewId == entry.id && previewLoading -> "準備中"
                                    previewId == entry.id && previewPlaying -> "一時停止"
                                    else -> "試聴"
                                })
                            }
                        }
                        if (previewId == entry.id && previewPlaying) Text("再生中", fontSize = 12.sp, modifier = Modifier.testTag("film-soundtrack-playing-${entry.id}"))
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                            TextButton(onClick = { previewer.stop(); onRemove(entry) }, modifier = Modifier.testTag("film-soundtrack-remove-${entry.id}")) { Text("削除") }
                            TextButton(onClick = { previewer.stop(); onAdd(entry) }, enabled = canAdd && entry.available, modifier = Modifier.testTag("film-soundtrack-add-${entry.id}")) { Text("タイムラインに追加") }
                        }
                        HorizontalDivider()
                    }
                }
            }
        }
    }
}

private fun libraryFile(context: Context, entry: FilmSoundtrackEntry) =
    File(File(context.filesDir, "film-soundtrack-library"), "${entry.id}.bin")

private fun formatSoundtrackBytes(sizeBytes: Long): String = when {
    sizeBytes >= 1_048_576L -> "${sizeBytes / 1_048_576L} MB"
    sizeBytes >= 1024L -> "${sizeBytes / 1024L} KB"
    else -> "$sizeBytes B"
}

internal class FilmSoundtrackPreviewer(private val onState: (String?, Boolean, Boolean) -> Unit) {
    private var player: MediaPlayer? = null
    private var currentId: String? = null
    private var prepared = false

    fun toggle(entry: FilmSoundtrackEntry, file: File) {
        if (currentId == entry.id && player != null) {
            if (!prepared) {
                stop()
            } else {
                val current = player ?: return
                try {
                    if (current.isPlaying) {
                        current.pause()
                        onState(currentId, false, false)
                    } else {
                        current.start()
                        onState(currentId, true, false)
                    }
                } catch (_: IllegalStateException) {
                    stop()
                }
            }
            return
        }
        stop()
        val next = MediaPlayer()
        player = next
        currentId = entry.id
        prepared = false
        onState(currentId, false, true)
        try {
            next.setDataSource(file.absolutePath)
            next.setOnPreparedListener { ready ->
                if (player !== ready) {
                    ready.release()
                    return@setOnPreparedListener
                }
                prepared = true
                try {
                    ready.start()
                    onState(currentId, true, false)
                } catch (_: IllegalStateException) {
                    stop()
                }
            }
            next.setOnCompletionListener { completed ->
                if (player === completed) {
                    try { completed.seekTo(0) } catch (_: IllegalStateException) { stop() }
                    onState(currentId, false, false)
                }
            }
            next.setOnErrorListener { failed, _, _ ->
                if (player === failed) stop()
                true
            }
            next.prepareAsync()
        } catch (_: Exception) {
            stop()
        }
    }

    fun stop() {
        val previous = player
        player = null
        currentId = null
        prepared = false
        try { previous?.setOnPreparedListener(null); previous?.setOnCompletionListener(null); previous?.setOnErrorListener(null) } catch (_: IllegalStateException) { }
        try { previous?.release() } catch (_: IllegalStateException) { }
        onState(null, false, false)
    }

    fun release() = stop()
}
