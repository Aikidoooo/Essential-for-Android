package jp.essential.app.feature.fastedit

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.UUID

/** Lightroom albumのローカル最小形。写真は現在のURIで参照し、元素材は複製しない。 */
internal data class PhotoAlbum(
    val name: String,
    val photoUris: List<String> = emptyList(),
    val folder: String = "",
    val coverUri: String? = null,
    val id: String = UUID.randomUUID().toString()
) {
    init {
        require(name.isNotBlank() && name.length <= 80)
        require(folder.length <= 80)
        require(id.isNotBlank() && photoUris.size <= 10000)
        require(photoUris.distinct().size == photoUris.size)
        require(coverUri == null || coverUri in photoUris)
    }

    fun contains(uri: String) = uri in photoUris
    fun add(uri: String) = if (contains(uri)) this else copy(photoUris = photoUris + uri)
    fun remove(uri: String) = copy(photoUris = photoUris - uri,
        coverUri = coverUri.takeUnless { it == uri })
    fun withFolder(value: String) = copy(folder = value.trim().take(80))
    fun withCover(uri: String?) = copy(coverUri = uri?.takeIf(::contains))
}

internal object PhotoAlbumCodec {
    fun encode(albums: List<PhotoAlbum>): String = JSONArray(albums.map { album ->
        JSONObject().put("id", album.id).put("name", album.name).put("folder", album.folder)
            .put("cover", album.coverUri ?: JSONObject.NULL)
            .put("photos", JSONArray(album.photoUris))
    }).toString()

    fun decode(text: String): List<PhotoAlbum> {
        val array = JSONArray(text)
        val result = mutableListOf<PhotoAlbum>()
        for (index in 0 until array.length()) {
            val json = array.optJSONObject(index) ?: continue
            val name = json.optString("name")
            if (name.isBlank()) continue
            val photos = json.optJSONArray("photos") ?: JSONArray()
            val uris = (0 until photos.length()).mapNotNull { photos.optString(it).takeIf(String::isNotBlank) }.distinct()
            val cover = json.optString("cover").takeIf { it.isNotBlank() && it in uris }
            result += PhotoAlbum(name = name.take(80), photoUris = uris,
                folder = json.optString("folder").take(80), coverUri = cover,
                id = json.optString("id").ifBlank { UUID.randomUUID().toString() })
        }
        return result
    }
}

internal class PhotoAlbumStore(private val context: Context) {
    private val file get() = File(context.filesDir, "photo-albums.json")

    suspend fun load(): List<PhotoAlbum> = withContext(Dispatchers.IO) {
        if (!file.isFile) return@withContext emptyList()
        runCatching { PhotoAlbumCodec.decode(file.readText(Charsets.UTF_8)) }.getOrDefault(emptyList())
    }

    suspend fun create(name: String, folder: String = ""): List<PhotoAlbum> = withContext(Dispatchers.IO) {
        val current = load()
        val normalized = name.trim()
        if (normalized.isBlank()) return@withContext current
        val next = current.filterNot { it.name == normalized } + PhotoAlbum(name = normalized, folder = folder.trim())
        write(next)
        next
    }

    suspend fun toggle(albumId: String, uri: String): List<PhotoAlbum> = withContext(Dispatchers.IO) {
        val next = load().map { if (it.id == albumId) (if (it.contains(uri)) it.remove(uri) else it.add(uri)) else it }
        write(next)
        next
    }

    suspend fun setCover(albumId: String, uri: String?): List<PhotoAlbum> = withContext(Dispatchers.IO) {
        val next = load().map { if (it.id == albumId) it.withCover(uri) else it }
        write(next)
        next
    }

    suspend fun rename(albumId: String, name: String): List<PhotoAlbum> = withContext(Dispatchers.IO) {
        val normalized = name.trim()
        if (normalized.isBlank()) return@withContext load()
        val next = load().map { if (it.id == albumId) it.copy(name = normalized.take(80)) else it }
        write(next)
        next
    }

    suspend fun setFolder(albumId: String, folder: String): List<PhotoAlbum> = withContext(Dispatchers.IO) {
        val next = load().map { if (it.id == albumId) it.withFolder(folder) else it }
        write(next)
        next
    }

    suspend fun move(albumId: String, targetId: String, uri: String): List<PhotoAlbum> = withContext(Dispatchers.IO) {
        if (albumId == targetId) return@withContext load()
        val next = load().map { album ->
            when (album.id) {
                albumId -> album.remove(uri)
                targetId -> album.add(uri)
                else -> album
            }
        }
        write(next)
        next
    }

    suspend fun copy(albumId: String, targetId: String, uri: String): List<PhotoAlbum> = withContext(Dispatchers.IO) {
        if (albumId == targetId) return@withContext load()
        val next = load().map { if (it.id == targetId) it.add(uri) else it }
        write(next)
        next
    }

    suspend fun delete(albumId: String): List<PhotoAlbum> = withContext(Dispatchers.IO) {
        val next = load().filterNot { it.id == albumId }
        write(next)
        next
    }

    private fun write(albums: List<PhotoAlbum>) {
        file.parentFile?.mkdirs()
        val temp = File(file.parentFile, "${file.name}.tmp")
        temp.writeText(PhotoAlbumCodec.encode(albums), Charsets.UTF_8)
        if (!temp.renameTo(file)) {
            file.writeText(temp.readText(Charsets.UTF_8), Charsets.UTF_8)
            temp.delete()
        }
    }
}
