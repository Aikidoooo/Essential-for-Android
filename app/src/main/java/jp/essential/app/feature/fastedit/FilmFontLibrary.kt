package jp.essential.app.feature.fastedit

import android.content.Context
import android.graphics.Typeface
import android.net.Uri
import android.provider.OpenableColumns
import android.util.LruCache
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File
import java.security.MessageDigest

internal data class FilmFontEntry(val id: String, val name: String) {
    val fontKey get() = filmCustomFontKey(id)
}

/**
 * 読み込んだ書体をアプリ内へ保管し、ハッシュIDでタイトルから参照する。
 * プロジェクトはIDだけを保存するため、アプリのデータ削除後は標準書体へ戻る。
 */
internal class FilmFontLibraryStore(private val context: Context, private val root: File = File(context.filesDir, "film-fonts")) {
    private val typefaces = LruCache<String, Typeface>(8)
    private val files = HashMap<String, File>()
    private var indexed = false

    internal suspend fun import(uri: Uri): FilmFontEntry = withContext(Dispatchers.IO) {
        val name = runCatching {
            context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
                if (cursor.moveToFirst()) cursor.getString(0) else null
            }
        }.getOrNull()
        val temporary = File.createTempFile("film-font-import-", ".bin", context.cacheDir)
        try {
            val job = currentCoroutineContext()
            context.contentResolver.openInputStream(uri)?.use { input ->
                temporary.outputStream().use { output ->
                    val buffer = ByteArray(128 * 1024)
                    var total = 0L
                    var count = input.read(buffer)
                    while (count >= 0) {
                        job.ensureActive()
                        if (count > 0) {
                            total += count
                            require(total <= MAX_FONT_BYTES) { "フォントは20MBまでです" }
                            output.write(buffer, 0, count)
                        }
                        count = input.read(buffer)
                    }
                }
            } ?: error("フォントを開けませんでした")
            importFile(temporary, name ?: "読み込みフォント")
        } finally { temporary.delete() }
    }

    internal suspend fun importFile(source: File, displayName: String): FilmFontEntry = withContext(Dispatchers.IO) {
        require(source.isFile && source.length() in 1..MAX_FONT_BYTES) { "フォントは20MBまでです" }
        val name = normalizeName(displayName)
        val id = hash(source)
        val existing = findEntry(id)
        if (existing != null) return@withContext existing
        require(looksLikeFont(source)) { "フォントの形式を確認してください" }
        // 壊れたファイルを保管前に弾き、描画時のフォールバックを避ける。
        runCatching { Typeface.createFromFile(source) }.getOrElse { error("フォントを読み込めませんでした") }
        check(root.isDirectory || root.mkdirs())
        val extension = when {
            source.name.endsWith(".otf", ignoreCase = true) -> "otf"
            source.name.endsWith(".ttf", ignoreCase = true) -> "ttf"
            else -> detectExtension(source)
        }
        val target = File(root, "$id.$extension")
        if (!target.isFile) {
            val job = currentCoroutineContext()
            source.inputStream().buffered().use { input ->
                target.outputStream().buffered().use { output ->
                    val buffer = ByteArray(128 * 1024)
                    var count = input.read(buffer)
                    while (count >= 0) {
                        job.ensureActive()
                        if (count > 0) output.write(buffer, 0, count)
                        count = input.read(buffer)
                    }
                }
            }
            require(target.length() == source.length()) { "フォントを保存できませんでした" }
        }
        val metadata = JSONObject().put("id", id).put("name", name).put("extension", extension)
        writeMetadata(File(root, "$id.json"), metadata)
        synchronized(this@FilmFontLibraryStore) { files[id] = target }
        FilmFontEntry(id, name)
    }

    internal suspend fun entries(): List<FilmFontEntry> = withContext(Dispatchers.IO) {
        ensureIndex()
        synchronized(this@FilmFontLibraryStore) {
            files.keys.mapNotNull(::readEntry).sortedBy { it.name.lowercase() }
        }
    }

    internal suspend fun file(id: String): File? = withContext(Dispatchers.IO) {
        ensureIndex()
        synchronized(this@FilmFontLibraryStore) { files[id] }
    }

    /** カスタム書体IDだけを解決する。システム書体名はnullを返し、Painterが標準解決へ回す。 */
    fun resolve(font: String): Typeface? {
        val id = filmCustomFontId(font) ?: return null
        typefaces.get(id)?.let { return it }
        ensureIndex()
        val file = synchronized(this) { files[id] } ?: return null
        val typeface = runCatching { Typeface.createFromFile(file) }.getOrNull() ?: return null
        typefaces.put(id, typeface)
        return typeface
    }

    fun resolver(): (String) -> Typeface? = { font -> resolve(font) }

    @Synchronized
    private fun ensureIndex() {
        if (indexed) return
        root.listFiles().orEmpty().forEach { candidate ->
            if (!candidate.isFile) return@forEach
            if (!candidate.name.endsWith(".ttf", true) && !candidate.name.endsWith(".otf", true)) return@forEach
            val id = candidate.name.substringBefore('.')
            if (FILM_CUSTOM_FONT_ID.matches(id)) files[id] = candidate
        }
        indexed = true
    }

    private fun findEntry(id: String): FilmFontEntry? {
        ensureIndex()
        val file = synchronized(this) { files[id] } ?: return null
        if (!file.isFile) return null
        return readEntry(id) ?: FilmFontEntry(id, "読み込みフォント")
    }

    @Synchronized
    private fun readEntry(id: String): FilmFontEntry? {
        val font = files[id] ?: return null
        if (!font.isFile) return null
        val name = runCatching {
            val json = JSONObject(File(root, "$id.json").readText())
            normalizeName(json.optString("name", "読み込みフォント"))
        }.getOrDefault("読み込みフォント")
        return FilmFontEntry(id, name)
    }

    private fun writeMetadata(target: File, value: JSONObject) {
        val temporary = File(target.parentFile, "${target.name}.tmp")
        temporary.writeText(value.toString())
        check(temporary.renameTo(target) || runCatching { temporary.copyTo(target, overwrite = true); temporary.delete() }.isSuccess) {
            "フォント情報を保存できませんでした"
        }
    }

    private fun normalizeName(value: String): String {
        val trimmed = value.trim().replace(Regex("\\s+"), " ")
        val withoutExtension = trimmed.replace(Regex("(?i)\\.(ttf|otf|ttc)$"), "").ifBlank { "読み込みフォント" }
        return withoutExtension.take(40).map { if (it.isISOControl()) ' ' else it }.joinToString("").trim().ifBlank { "読み込みフォント" }
    }

    private fun hash(source: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        source.inputStream().buffered().use { input ->
            val buffer = ByteArray(128 * 1024)
            var count = input.read(buffer)
            while (count >= 0) {
                if (count > 0) digest.update(buffer, 0, count)
                count = input.read(buffer)
            }
        }
        return digest.digest().take(16).joinToString("") { (it.toInt() and 0xff).toString(16).padStart(2, '0') }
    }

    private fun detectExtension(source: File): String {
        val header = ByteArray(4)
        val count = source.inputStream().use { it.read(header) }
        return if (count == 4 && String(header, Charsets.US_ASCII) == "OTTO") "otf" else "ttf"
    }

    private fun looksLikeFont(source: File): Boolean {
        val header = ByteArray(4)
        if (source.inputStream().use { it.read(header) } != 4) return false
        val tag = String(header, Charsets.US_ASCII)
        val scalar = ((header[0].toInt() and 0xff) shl 24) or ((header[1].toInt() and 0xff) shl 16) or
            ((header[2].toInt() and 0xff) shl 8) or (header[3].toInt() and 0xff)
        return tag == "OTTO" || tag == "true" || tag == "ttcf" || scalar == 0x00010000
    }

    private companion object {
        const val MAX_FONT_BYTES = 20L * 1024 * 1024
    }
}

/** プレビューの描画ごとにライブラリを引き直さず、同じ解決器を使い回す。 */
@Composable
internal fun rememberFilmFontResolver(): (String) -> Typeface? {
    val context = LocalContext.current.applicationContext
    val store = remember(context) { FilmFontLibraryStore(context) }
    return remember(store) { store.resolver() }
}
