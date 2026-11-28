package jp.essential.app.feature.fastedit

import android.content.Context
import android.net.Uri
import android.util.AtomicFile
import jp.essential.app.feature.files.ReferencedFile
import jp.essential.app.feature.files.ReferencedMediaType
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.security.MessageDigest
import java.util.UUID

internal data class EditorProjectEntry(val id: String, val kind: String, val name: String, val modified: Long)
internal data class LoadedEditorProject(val file: ReferencedFile, val film: FilmProject? = null, val photo: PhotoDocument? = null, val mask: ReferencedFile? = null, val projectId: String? = null)
internal data class PhotoAdjustmentBatchResult(val appliedIds: List<String>, val unchangedIds: List<String>, val failedIds: List<String>)
private val photoAutoVersionsMutex=Mutex()
internal const val PHOTO_ADJUSTMENT_CLIPBOARD_FILE = "photo-adjustments-clipboard.json"
private const val MAX_PHOTO_ADJUSTMENT_CLIPBOARD_BYTES = 64 * 1024

/** 元素材を触らず独立したスナップショットを保存し、最後にmanifestを原子的に確定する。 */
internal class EditorProjectStore(private val context: Context) {
    private val root get() = File(context.filesDir, "fast-edit-projects")
    private val autoRoot get() = File(context.filesDir, "fast-edit-photo-auto-versions")
    private val photoAdjustmentClipboardMutex = Mutex()
    private val photoAdjustmentBatchMutex = Mutex()

    suspend fun savePhotoAdjustmentClipboard(clipboard: PhotoAdjustmentClipboard) =
        photoAdjustmentClipboardMutex.withLock { withContext(Dispatchers.IO) {
            require(clipboard.groups.isNotEmpty() && clipboard.groups.all { it in PhotoAdjustmentCopy.allGroups })
            val payload = JSONObject()
                .put("version", 1)
                .put("groups", JSONArray(clipboard.groups.sortedBy { it.ordinal }.map { it.name }))
                .put("adjustments", adjustments(clipboard.adjustments))
                .put("optics", JSONObject()
                    .put("distortion", clipboard.optics.distortion)
                    .put("chromaticAberration", clipboard.optics.chromaticAberration)
                    .put("vignette", clipboard.optics.vignette)
                    .put("removeChromaticAberration", clipboard.optics.removeChromaticAberration))
            val bytes = payload.toString().toByteArray(Charsets.UTF_8)
            require(bytes.size in 1..MAX_PHOTO_ADJUSTMENT_CLIPBOARD_BYTES) { "コピーした調整が大きすぎます" }
            val atomic = AtomicFile(File(context.noBackupFilesDir, PHOTO_ADJUSTMENT_CLIPBOARD_FILE))
            val stream = atomic.startWrite()
            try {
                stream.write(bytes)
                atomic.finishWrite(stream)
            } catch (error: Throwable) {
                atomic.failWrite(stream)
                throw error
            }
        } }

    suspend fun loadPhotoAdjustmentClipboard(): PhotoAdjustmentClipboard? =
        photoAdjustmentClipboardMutex.withLock { withContext(Dispatchers.IO) {
            val file = File(context.noBackupFilesDir, PHOTO_ADJUSTMENT_CLIPBOARD_FILE)
            if (!file.exists()) return@withContext null
            require(file.length() in 1..MAX_PHOTO_ADJUSTMENT_CLIPBOARD_BYTES.toLong()) { "コピーした調整を読み込めません" }
            val bytes = AtomicFile(file).openRead().use { it.readBytes() }
            require(bytes.size in 1..MAX_PHOTO_ADJUSTMENT_CLIPBOARD_BYTES) { "コピーした調整を読み込めません" }
            val payload = JSONObject(bytes.toString(Charsets.UTF_8))
            require(payload.getInt("version") == 1)
            val groupValues = payload.getJSONArray("groups")
            require(groupValues.length() in 1..PhotoAdjustmentCopy.allGroups.size)
            val groups = List(groupValues.length()) { index ->
                PhotoAdjustmentCopyGroup.valueOf(groupValues.getString(index))
            }.toSet()
            require(groups.size == groupValues.length())
            val optics = payload.getJSONObject("optics")
            PhotoAdjustmentClipboard(
                adjustments = readAdjustments(payload.getJSONObject("adjustments")),
                optics = PhotoOptics(
                    optics.getDouble("distortion").toFloat(),
                    optics.getDouble("chromaticAberration").toFloat(),
                    optics.getDouble("vignette").toFloat(),
                    optics.getBoolean("removeChromaticAberration")
                ),
                groups = groups
            )
        } }

    suspend fun pastePhotoAdjustments(
        projectIds: Collection<String>,
        clipboard: PhotoAdjustmentClipboard,
        groups: Set<PhotoAdjustmentCopyGroup>
    ): PhotoAdjustmentBatchResult = photoAdjustmentBatchMutex.withLock { withContext(Dispatchers.IO) {
        val targetIds = projectIds.distinct()
        require(targetIds.isNotEmpty())
        require(groups.isNotEmpty() && groups.all { it in clipboard.groups })
        val appliedIds = mutableListOf<String>()
        val unchangedIds = mutableListOf<String>()
        val failedIds = mutableListOf<String>()
        for (id in targetIds) {
            currentCoroutineContext().ensureActive()
            try {
                requireProjectId(id)
                val directory = File(root, id)
                val manifest = readManifest(directory)
                require(manifest.getString("kind") == "photo") { "写真プロジェクトではありません" }
                val document = requireNotNull(load(id).photo)
                val pasted = PhotoAdjustmentCopy.apply(document, clipboard, groups)
                if (pasted.copy(versions = emptyList()) == document.copy(versions = emptyList())) {
                    unchangedIds += id
                    continue
                }

                val createdAt = maxOf(System.currentTimeMillis(), (document.versions.maxOfOrNull { it.createdAt } ?: 0L) + 1L)
                val beforePaste = document.createAutomaticVersion(createdAt)
                val versions = (document.versions.filter { it.kind == PhotoEditVersionKind.Named } +
                    (document.versions.filter { it.kind == PhotoEditVersionKind.Auto } + beforePaste)
                        .sortedBy { it.createdAt }.takeLast(MAX_PHOTO_AUTO_VERSIONS))
                val updatedDocument = pasted.copy(versions = versions)

                val assetDescriptions = linkedMapOf<String, JSONObject>()
                fun collectAssets(value: Any?) {
                    when (value) {
                        is JSONObject -> {
                            if (value.has("asset")) {
                                val filename = value.optString("asset")
                                if (filename.matches(Regex("[a-f0-9-]{36}\\.bin"))) {
                                    val assetFile = File(directory, filename)
                                    if (assetFile.isFile) assetDescriptions[Uri.fromFile(assetFile).toString()] = JSONObject(value.toString())
                                }
                            }
                            val keys = value.keys()
                            while (keys.hasNext()) collectAssets(value.opt(keys.next()))
                        }
                        is JSONArray -> for (index in 0 until value.length()) collectAssets(value.opt(index))
                    }
                }
                collectAssets(manifest.getJSONObject("payload"))
                val encodeStoredAsset: (ReferencedFile) -> JSONObject = { referenced ->
                    assetDescriptions[referenced.uri.toString()]?.let { JSONObject(it.toString()) }
                        ?: error("保存素材を見つけられません")
                }

                val updatedManifest = JSONObject(manifest.toString())
                val documentJson = updatedManifest.getJSONObject("payload").getJSONObject("document")
                documentJson.put("all", adjustments(updatedDocument.all))
                documentJson.put("optics", optics(updatedDocument.optics))
                documentJson.put("versions", array(updatedDocument.versions) { version ->
                    JSONObject().put("id", version.id).put("name", version.name).put("createdAt", version.createdAt)
                        .put("kind", version.kind.name).put("snapshot", photo(version.snapshot, encodeStoredAsset, false))
                })
                var requiredVersion = maxOf(updatedManifest.getInt("version"), 13)
                if (updatedDocument.requiresPhotoGrainSchema17()) requiredVersion = maxOf(requiredVersion, 17)
                if (updatedDocument.requiresPhotoEffectsSchema18()) requiredVersion = maxOf(requiredVersion, 18)
                if (updatedDocument.requiresPhotoDetailSchema19()) requiredVersion = maxOf(requiredVersion, 19)
                updatedManifest.put("version", requiredVersion)
                    .put("modified", System.currentTimeMillis())
                currentCoroutineContext().ensureActive()
                writeManifest(directory, updatedManifest)
                appliedIds += id
            } catch (error: CancellationException) {
                throw error
            } catch (_: Exception) {
                failedIds += id
            }
        }
        PhotoAdjustmentBatchResult(appliedIds, unchangedIds, failedIds)
    } }

    suspend fun rename(id: String, name: String): EditorProjectEntry = withContext(Dispatchers.IO) {
        requireProjectId(id)
        val normalizedName = normalizeName(name)
        val directory = File(root, id)
        val manifest = readManifest(directory)
        manifest.put("name", normalizedName).put("modified", System.currentTimeMillis())
        writeManifest(directory, manifest)
        EditorProjectEntry(id, manifest.getString("kind"), normalizedName, manifest.getLong("modified"))
    }
    suspend fun duplicate(id: String): EditorProjectEntry = withContext(Dispatchers.IO) {
        requireProjectId(id)
        val source = File(root, id)
        val manifest = readManifest(source)
        val suffix = " (コピー)"
        var prefix = manifest.getString("name").take(80 - suffix.length)
        if (prefix.lastOrNull()?.let(Character::isHighSurrogate) == true) prefix = prefix.dropLast(1)
        val duplicateName = normalizeName(prefix + suffix)
        val duplicateId = UUID.randomUUID().toString()
        val target = File(root, duplicateId)
        check(target.mkdir()) { "複製先を作成できませんでした" }
        val job = currentCoroutineContext()
        try {
            source.listFiles().orEmpty().filter { it.isFile && it.name != "manifest.json" && it.name != "manifest.json.bak" }.forEach { asset ->
                val copy = File(target, asset.name)
                asset.inputStream().buffered().use { input ->
                    copy.outputStream().buffered().use { output ->
                        val buffer = ByteArray(128 * 1024)
                        while (true) {
                            job.ensureActive()
                            val count = input.read(buffer)
                            if (count < 0) break
                            if (count > 0) output.write(buffer, 0, count)
                        }
                    }
                }
                require(copy.length() == asset.length()) { "素材を複製できませんでした" }
            }
            val modified = System.currentTimeMillis()
            writeManifest(target, manifest.put("name", duplicateName).put("modified", modified))
            EditorProjectEntry(duplicateId, manifest.getString("kind"), duplicateName, modified)
        } catch (error: Throwable) {
            target.deleteRecursively()
            throw error
        }
    }
    suspend fun entries(): List<EditorProjectEntry> = withContext(Dispatchers.IO) {
        root.listFiles().orEmpty().mapNotNull { directory ->
            runCatching {
                val json = readManifest(directory)
                val kind=json.getString("kind")
                if(kind !in setOf("photo","film"))null else EditorProjectEntry(directory.name,kind,json.getString("name"),json.getLong("modified"))
            }.getOrNull()
        }.sortedByDescending { it.modified }
    }
    suspend fun librarySearchItems(): List<PhotoLibrarySearchItem> = withContext(Dispatchers.IO) {
        root.listFiles().orEmpty().mapNotNull { directory ->
            runCatching {
                val manifest = readManifest(directory)
                val kind = manifest.getString("kind")
                if (kind != "photo" && kind != "film") return@mapNotNull null
                val entry = EditorProjectEntry(directory.name, kind, manifest.getString("name"), manifest.getLong("modified"))
                val document = manifest.optJSONObject("payload")?.optJSONObject("document")
                if (kind != "photo" || document == null) return@mapNotNull PhotoLibrarySearchItem(entry)
                val flag = PhotoReviewFlag.entries.find { it.name == document.optString("reviewFlag") }
                PhotoLibrarySearchItem(
                    entry,
                    document.optInt("rating").coerceIn(0, 5),
                    flag ?: PhotoReviewFlag.Unflagged,
                    readPhotoMetadata(document.optJSONObject("metadata")),
                )
            }.getOrNull()
        }
    }

    private fun readPhotoMetadata(value: JSONObject?): PhotoMetadata? = value?.let {
        val keywords = it.optJSONArray("keywords") ?: JSONArray()
        require(keywords.length() <= 64)
        PhotoMetadata(
            it.optString("title"), it.optString("caption"), it.optString("copyright"),
            List(keywords.length()) { index -> keywords.getString(index) },
            if (it.isNull("latitude")) null else it.optDouble("latitude"),
            if (it.isNull("longitude")) null else it.optDouble("longitude"),
            it.optString("locationName"),
        )
    }
    suspend fun saveFilm(project: FilmProject, existingId: String? = null): EditorProjectEntry {
        val displayName = if (isFilmBlankClip(project.selected.file)) "無題プロジェクト" else project.selected.file.name
        return save("film", displayName, existingId = existingId) { asset ->
        JSONObject().put("selectedId", project.selectedId).put("export",JSONObject().put("size",project.exportSettings.size.name).put("fps",project.exportSettings.frameRate).put("quality",project.exportSettings.quality.name).put("canvasRatio",project.exportSettings.canvasRatio.name))
            .put("introTransition", project.introTransition.name)
            .put("outroTransition", project.outroTransition.name)
            .put("introTransitionSec", project.introTransitionSec)
            .put("outroTransitionSec", project.outroTransitionSec)
            .put("clips", array(project.clips) { clip -> JSONObject().put("id",clip.id).put("file",asset(clip.file)).put("settings",settings(clip.settings)).put("transition",clip.transition.name).put("transitionMillis",clip.transitionMillis)
                .apply { clip.mainVisualLayerId?.let { put("mainVisualLayerId",it) };if(clip.replacementRemainder)put("replacementRemainder",true);clip.sourcePhoto?.let { put("sourcePhoto",asset(it)) };if(clip.reverse)put("reverse",true) }
                .put("freeze",clip.freeze?.let { JSONObject().put("frame",it.frameMillis).put("duration",it.durationMillis).put("gain",it.gain) })
                .put("fades",JSONObject().put("video",clip.fades.video?.let(::sourceFade) ?: JSONObject.NULL).put("audio",clip.fades.audio?.let(::sourceFade) ?: JSONObject.NULL).put("linked",clip.fades.linked))
                .put("audioKeyframes",array(clip.audioKeyframes) { JSONObject().put("time",it.timeMillis).put("gain",it.gain).put("curve",it.curve.name) }) })
            .put("audio",array(project.audio) { track -> JSONObject().put("id",track.id).put("file",asset(track.file))
                .put("offset",track.offsetMillis).put("start",track.startMillis).put("end",track.endMillis).put("volume",track.volume).put("speed",track.speed)
                .put("fadeIn",track.fadeInMillis).put("fadeOut",track.fadeOutMillis)
                .put("sourceFade",track.sourceFade?.let(::sourceFade) ?: JSONObject.NULL)
                .put("audioEnhancement",audioEnhancement(track.audioEnhancement))
                .put("keyframes",array(track.keyframes) { JSONObject().put("time",it.timeMillis).put("gain",it.gain).put("curve",it.curve.name) }) })
            .put("captions",captions(project.captions)).put("titles",array(project.titles) { title -> JSONObject().put("id",title.id).put("text",title.text).put("start",title.startMillis).put("end",title.endMillis)
                .put("x",title.x).put("y",title.y).put("size",title.size).put("color",title.color).put("background",title.background).put("bold",title.bold).put("font",title.font)
                .put("alignment",title.alignment.name).put("textWidth",title.textWidth) })
            .put("visuals",array(project.visuals) { layer -> JSONObject().put("id",layer.id).put("file",asset(layer.file)).put("offset",layer.offsetMillis).put("imageDuration",layer.imageDurationMillis)
                .put("settings",settings(layer.settings)).put("x",layer.x).put("y",layer.y).put("scale",layer.scale).put("opacity",layer.opacity).put("visible",layer.visible).put("rotation",layer.rotation)
                .apply {
                    layer.linkedMainClipId?.let { put("linkedMainClipId",it) }
                    if(layer.mainTrackContent)put("mainTrackContent",true)
                    layer.cutoutFile?.let { put("cutout",asset(it)) }
                    layer.videoCutoutFile?.let { put("videoCutout",asset(it)) }
                }
                .put("keyframes",array(layer.keyframes) { JSONObject().put("time",it.time).put("x",it.pose.x).put("y",it.pose.y).put("scale",it.pose.scale).put("opacity",it.pose.opacity).put("rotation",it.pose.rotation).put("curve",it.curve.name) }) })
        }
    }
    suspend fun savePhoto(file: ReferencedFile, document: PhotoDocument, mask: android.graphics.Bitmap? = null):EditorProjectEntry = withContext(Dispatchers.IO) {
        var maskFile:File?=null
        try {
            val savedMask=mask?.let { bitmap ->
                val target=File.createTempFile("photo-project-mask-",".png",context.cacheDir).also { maskFile=it }
                target.outputStream().use { check(bitmap.compress(android.graphics.Bitmap.CompressFormat.PNG,100,it)) }
                ReferencedFile(Uri.fromFile(target),"mask.png","image/png",ReferencedMediaType.Image,target.length(),widthPixels=bitmap.width,heightPixels=bitmap.height)
            }
            save("photo",file.name,schemaVersion=when { document.requiresPhotoDesktopExtensionsSchema25() -> 25;document.requiresPhotoTextRangeSchema24() -> 24;document.requiresPhotoSpotHealingSchema23() -> 23;document.requiresPhotoLensBlurSchema22() -> 22;document.requiresPhotoLensBlurSchema21() -> 21;document.requiresPhotoBackgroundBlurSchema20() -> 20;document.requiresPhotoDetailSchema19() -> 19;document.requiresPhotoEffectsSchema18() -> 18;document.requiresPhotoGrainSchema17() -> 17;document.strokes.any { it.retouch!=null } -> 16;document.texts.any { it.usesTextOptionsV15 } -> 15;document.strokes.any { it.colorFill } -> 14;document.versions.isNotEmpty() -> 13;document.optics.removeChromaticAberration -> 12;document.lockedLayers.isNotEmpty() -> 11;document.metadata!=null -> 10;document.rating>0 || document.reviewFlag!=PhotoReviewFlag.Unflagged -> 9;!document.optics.isIdentity -> 8;document.constrainCrop -> 7;document.guidedLines.isEmpty().not() || document.guidedWarp!=null -> 6;document.groups.any { it.transform!=null } -> 5;document.strokes.any { it.transform!=null } -> 4;document.texts.any { it.warp!=null } -> 3;document.requiresProjectiveFormat() -> 2;else -> 1 }) { asset ->
                JSONObject().put("file",asset(file)).put("document",photo(document,asset)).put("mask",savedMask?.let(asset) ?: JSONObject.NULL)
            }
        } finally { maskFile?.delete() }
    }
    suspend fun loadAutomaticVersions(sourceUri:Uri):List<PhotoEditVersion> = photoAutoVersionsMutex.withLock { withContext(Dispatchers.IO) {
        val sourceKey=photoVersionSourceKey(sourceUri)
        val directory=autoRoot.listFiles().orEmpty().sortedByDescending { it.lastModified() }.firstOrNull { candidate ->
            runCatching { val manifest=readManifest(candidate);manifest.getString("kind")=="photo-auto" && manifest.getString("name")==sourceKey }.getOrDefault(false)
        } ?: return@withContext emptyList()
        val versions=readManifest(directory).getJSONObject("payload").getJSONArray("versions")
        require(versions.length()<=MAX_PHOTO_AUTO_VERSIONS)
        fun asset(json:JSONObject):ReferencedFile {
            val filename=json.getString("asset");require(filename.matches(Regex("[a-f0-9-]{36}\\.bin")))
            val assetFile=File(directory,filename);require(assetFile.isFile && assetFile.length()>0) { "自動バージョンの素材が見つかりません" }
            return ReferencedFile(Uri.fromFile(assetFile),json.getString("name"),json.getString("mime"),ReferencedMediaType.valueOf(json.getString("type")),assetFile.length(),
                json.getLong("duration"),json.getDouble("fps").toFloat(),json.getInt("width"),json.getInt("height"))
        }
        List(versions.length()) { index ->
            val value=versions.getJSONObject(index)
            PhotoEditVersion(value.getString("id"),"",value.getLong("createdAt"),readPhoto(value.getJSONObject("snapshot"),::asset,false),PhotoEditVersionKind.Auto)
        }
    } }
    suspend fun saveAutomaticVersions(sourceUri:Uri,versions:List<PhotoEditVersion>)=photoAutoVersionsMutex.withLock { withContext(Dispatchers.IO) {
        require(versions.size<=MAX_PHOTO_AUTO_VERSIONS && versions.all { it.kind==PhotoEditVersionKind.Auto })
        check(autoRoot.isDirectory || autoRoot.mkdirs())
        val sourceKey=photoVersionSourceKey(sourceUri)
        val previous=autoRoot.listFiles().orEmpty().filter { directory ->
            runCatching { val manifest=readManifest(directory);manifest.getString("kind")=="photo-auto" && manifest.getString("name")==sourceKey }.getOrDefault(false)
        }
        if(versions.isEmpty()) {
            previous.forEach { it.deleteRecursively() }
            return@withContext
        }
        val entry=save("photo-auto",sourceKey,destinationRoot=autoRoot) { asset ->
            JSONObject().put("versions",array(versions) { version ->
                JSONObject().put("id",version.id).put("createdAt",version.createdAt)
                    .put("snapshot",photo(version.snapshot.copy(versions=emptyList()),asset,false))
            })
        }
        val newest=File(autoRoot,entry.id)
        previous.filter { it.absolutePath!=newest.absolutePath }.forEach { it.deleteRecursively() }
    } }
    private suspend fun save(kind: String, name: String, schemaVersion:Int=1,destinationRoot:File=root,existingId:String?=null,content: suspend ((ReferencedFile)->JSONObject)->JSONObject): EditorProjectEntry = withContext(Dispatchers.IO) {
        check(destinationRoot.isDirectory || destinationRoot.mkdirs())
        val targetId = existingId?.also { require(it.matches(Regex("[a-f0-9-]{36}"))) }
        val id = targetId ?: UUID.randomUUID().toString()
        val finalDirectory = File(destinationRoot, id)
        val directory = if (targetId != null && finalDirectory.exists()) {
            File(destinationRoot, ".staging-${UUID.randomUUID()}")
        } else finalDirectory
        check(directory.mkdir())
        val copies=mutableMapOf<String,String>()
        val job=currentCoroutineContext()
        try {
            val asset: (ReferencedFile)->JSONObject = { file ->
                if (isFilmBlankClip(file)) {
                    JSONObject().put("blank", true).put("uri", file.uri.toString())
                        .put("name", file.name).put("mime", file.mimeType).put("type", file.type.name)
                        .put("size", file.sizeBytes).put("duration", file.durationMillis).put("fps", file.frameRate)
                        .put("width", file.widthPixels).put("height", file.heightPixels)
                } else {
                    val key=file.uri.toString()
                    val filename=copies.getOrPut(key) {
                        val target=File(directory,"${UUID.randomUUID()}.bin")
                        context.contentResolver.openInputStream(file.uri)?.use { input ->
                            target.outputStream().use { output ->
                                val buffer=ByteArray(128*1024)
                                var count=input.read(buffer)
                                while(count>=0) {
                                    job.ensureActive()
                                    if(count>0)output.write(buffer,0,count)
                                    count=input.read(buffer)
                                }
                            }
                        } ?: error("素材を開けませんでした")
                        check(target.length()>0);target.name
                    }
                    JSONObject().put("asset",filename).put("name",file.name).put("mime",file.mimeType).put("type",file.type.name)
                        .put("size",File(directory,filename).length()).put("duration",file.durationMillis).put("fps",file.frameRate)
                        .put("width",file.widthPixels).put("height",file.heightPixels).put("sourceUri",file.uri.toString())
                }
            }
            currentCoroutineContext().ensureActive()
            val payload=content(asset)
            currentCoroutineContext().ensureActive()
            val modified=System.currentTimeMillis()
            val json=JSONObject().put("version",schemaVersion).put("kind",kind).put("name",name).put("modified",modified).put("payload",payload)
            writeManifest(directory, json)
            if (directory !== finalDirectory) {
                finalDirectory.deleteRecursively()
                check(directory.renameTo(finalDirectory)) { "プロジェクトを更新できませんでした" }
            }
            EditorProjectEntry(id,kind,name,modified)
        } catch(error:Throwable) { directory.deleteRecursively();throw error }
    }
    suspend fun load(id:String):LoadedEditorProject=withContext(Dispatchers.IO) {
        require(id.matches(Regex("[a-f0-9-]{36}")))
        val directory=File(root,id);val manifest=readManifest(directory);val payload=manifest.getJSONObject("payload")
        fun asset(json:JSONObject):ReferencedFile {
            if (json.optBoolean("blank", false) || json.optString("mime") == FILM_BLANK_CLIP_MIME_TYPE) {
                val uriStr = json.optString("uri", "").ifBlank { "essential://blank/000000/Landscape" }
                return ReferencedFile(
                    Uri.parse(uriStr),
                    json.getString("name"),
                    json.optString("mime", FILM_BLANK_CLIP_MIME_TYPE),
                    ReferencedMediaType.valueOf(json.getString("type")),
                    json.optLong("size", 0L),
                    json.getLong("duration"),
                    json.getDouble("fps").toFloat(),
                    json.getInt("width"),
                    json.getInt("height"),
                )
            }
            val filename=json.getString("asset");require(filename.matches(Regex("[a-f0-9-]{36}\\.bin")))
            val file=File(directory,filename);require(file.isFile && file.length()>0) { "保存素材が見つかりません" }
            return ReferencedFile(Uri.fromFile(file),json.getString("name"),json.getString("mime"),ReferencedMediaType.valueOf(json.getString("type")),file.length(),
                json.getLong("duration"),json.getDouble("fps").toFloat(),json.getInt("width"),json.getInt("height"))
        }
        if(manifest.getString("kind")=="film") {
            val clips=list(payload.getJSONArray("clips"),64) { json -> FilmClip(asset(json.getJSONObject("file")),readSettings(json.getJSONObject("settings")),json.getString("id"),
                FilmTransition.valueOf(json.optString("transition","Cut")),json.optLong("transitionMillis",300L),
                json.optJSONObject("freeze")?.let { FilmFreeze(it.getLong("frame"),it.getLong("duration"),it.optionalFloat("gain",1f)) },
                list(json.optJSONArray("audioKeyframes") ?: JSONArray(),32) { FilmAudioKeyframe(it.getLong("time"),it.f("gain"),FilmAudioCurve.valueOf(it.optString("curve","Linear"))) },
                json.optJSONObject("fades")?.let { FilmClipFades(readSourceFade(it.optJSONObject("video")),readSourceFade(it.optJSONObject("audio")),it.optBoolean("linked",true)) } ?: FilmClipFades(),
                json.optString("mainVisualLayerId").takeIf { it.isNotBlank() && it!="null" },json.optBoolean("replacementRemainder",false),
                json.optJSONObject("sourcePhoto")?.let(::asset),json.optBoolean("reverse",false)) }
            val audio=list(payload.getJSONArray("audio"),8) { json -> FilmAudioTrack(asset(json.getJSONObject("file")),json.getLong("offset"),json.getLong("start"),json.getLong("end"),json.getDouble("volume").toFloat(),json.getString("id"),json.getDouble("speed").toFloat(),json.optLong("fadeIn",0),json.optLong("fadeOut",0),
                list(json.optJSONArray("keyframes") ?: JSONArray(),32) { FilmAudioKeyframe(it.getLong("time"),it.f("gain"),FilmAudioCurve.valueOf(it.optString("curve","Linear"))) },readSourceFade(json.optJSONObject("sourceFade")),
                readAudioEnhancement(json.optJSONObject("audioEnhancement"))) }
            val titles=list(payload.optJSONArray("titles") ?: JSONArray(),32) { j -> FilmTitle(j.getString("text"),j.getLong("start"),j.getLong("end"),j.f("x"),j.f("y"),j.f("size"),j.getInt("color"),j.getInt("background"),j.getBoolean("bold"),j.getString("font"),j.getString("id"),
                FilmTitleAlignment.valueOf(j.optString("alignment",FilmTitleAlignment.Center.name)),j.optDouble("textWidth",1.0).toFloat()) }
            val visuals=list(payload.optJSONArray("visuals") ?: JSONArray(),8) { j -> FilmVisualLayer(asset(j.getJSONObject("file")),j.getLong("offset"),j.getLong("imageDuration"),readSettings(j.getJSONObject("settings")),j.f("x"),j.f("y"),j.f("scale"),j.f("opacity"),j.getBoolean("visible"),j.getString("id"),
                list(j.optJSONArray("keyframes") ?: JSONArray(),32) { FilmVisualKeyframe(it.getLong("time"),FilmVisualPose(it.f("x"),it.f("y"),it.f("scale"),it.f("opacity"),it.optDouble("rotation",0.0).toFloat()),FilmKeyframeCurve.valueOf(it.optString("curve","Linear"))) },j.optDouble("rotation",0.0).toFloat(),j.optString("linkedMainClipId").takeIf { it.isNotBlank() && it!="null" },j.optBoolean("mainTrackContent",false),j.optJSONObject("cutout")?.let(::asset),
                j.optJSONObject("videoCutout")?.let(::asset)) }
            val output=payload.optJSONObject("export")?.let { FilmExportSettings(FilmExportSize.valueOf(it.getString("size")),it.getInt("fps"),FilmExportQuality.valueOf(it.getString("quality")),FilmCanvasRatio.valueOf(it.optString("canvasRatio",FilmCanvasRatio.Original.name))) } ?: FilmExportSettings()
            val project=FilmProject(
                clips,audio,payload.getString("selectedId"),titles,visuals,output,readCaptions(payload.optJSONObject("captions")),
                introTransition = FilmTransition.valueOf(payload.optString("introTransition", FilmTransition.Cut.name)),
                outroTransition = FilmTransition.valueOf(payload.optString("outroTransition", FilmTransition.Cut.name)),
                introTransitionSec = payload.optionalFloat("introTransitionSec", 0.5f),
                outroTransitionSec = payload.optionalFloat("outroTransitionSec", 0.5f),
            )
            require(project.visuals.all { layer -> layer.linkedMainClipId==null || project.clips.any { it.id==layer.linkedMainClipId } })
            require(project.clips.all { clip -> clip.mainVisualLayerId==null || project.visuals.any { it.id==clip.mainVisualLayerId && it.linkedMainClipId==clip.id } })
            require(project.visuals.all { layer -> !layer.mainTrackContent || project.clips.any { it.mainVisualLayerId==layer.id && it.id==layer.linkedMainClipId } })
            LoadedEditorProject(project.selected.file,film=project,projectId=id)
        } else {
            require(manifest.getString("kind")=="photo")
            val photo=readPhoto(payload.getJSONObject("document"),::asset)
            require(manifest.getInt("version")>=2 || !photo.requiresProjectiveFormat()) { "射影変形には新しい保存形式が必要です" }
            require(manifest.getInt("version")>=3 || photo.texts.none { it.warp!=null }) { "文字の射影変形には新しい保存形式が必要です" }
            require(manifest.getInt("version")>=4 || photo.strokes.none { it.transform!=null }) { "描画の自由変形には新しい保存形式が必要です" }
            require(manifest.getInt("version")>=5 || photo.groups.none { it.transform!=null }) { "グループの変形には新しい保存形式が必要です" }
            require(manifest.getInt("version")>=6 || photo.guidedLines.isEmpty() && photo.guidedWarp==null) { "ガイド付き遠近補正には新しい保存形式が必要です" }
            require(manifest.getInt("version")>=7 || !photo.constrainCrop) { "空白の自動切り取りには新しい保存形式が必要です" }
            require(manifest.getInt("version")>=8 || photo.optics.isIdentity) { "光学補正には新しい保存形式が必要です" }
            require(manifest.getInt("version")>=9 || photo.rating==0 && photo.reviewFlag==PhotoReviewFlag.Unflagged) { "写真の評価には新しい保存形式が必要です" }
            require(manifest.getInt("version")>=10 || photo.metadata==null) { "写真情報には新しい保存形式が必要です" }
            require(manifest.getInt("version")>=11 || photo.lockedLayers.isEmpty()) { "レイヤーロックには新しい保存形式が必要です" }
            require(manifest.getInt("version")>=12 || !photo.optics.removeChromaticAberration) { "色収差の自動除去には新しい保存形式が必要です" }
            require(manifest.getInt("version")>=13 || photo.versions.isEmpty()) { "編集バージョンには新しい保存形式が必要です" }
            require(manifest.getInt("version")>=14 || photo.strokes.none { it.colorFill }) { "選択色塗りには新しい保存形式が必要です" }
            require(manifest.getInt("version")>=15 || photo.texts.none { it.usesTextOptionsV15 }) { "文字の追加書式には新しい保存形式が必要です" }
            require(manifest.getInt("version")>=16 || photo.strokes.none { it.retouch!=null }) { "明暗レタッチには新しい保存形式が必要です" }
            require(manifest.getInt("version")>=17 || !photo.requiresPhotoGrainSchema17()) { "粒子効果には新しい保存形式が必要です" }
            require(manifest.getInt("version")>=18 || !photo.requiresPhotoEffectsSchema18()) { "効果パネルの設定には新しい保存形式が必要です" }
            require(manifest.getInt("version")>=19 || !photo.requiresPhotoDetailSchema19()) { "ディテールには新しい保存形式が必要です" }
            require(manifest.getInt("version")>=20 || !photo.requiresPhotoBackgroundBlurSchema20()) { "背景ぼかしには新しい保存形式が必要です" }
            require(manifest.getInt("version")>=21 || !photo.requiresPhotoLensBlurSchema21()) { "レンズぼかしには新しい保存形式が必要です" }
            require(manifest.getInt("version")>=22 || !photo.requiresPhotoLensBlurSchema22()) { "ボケ形状には新しい保存形式が必要です" }
            require(manifest.getInt("version")>=23 || !photo.requiresPhotoSpotHealingSchema23()) { "スポット修復には新しい保存形式が必要です" }
            require(manifest.getInt("version")>=24 || !photo.requiresPhotoTextRangeSchema24()) { "文字の範囲書式には新しい保存形式が必要です" }
            require(manifest.getInt("version")>=25 || !photo.requiresPhotoDesktopExtensionsSchema25()) { "拡張デスクトップ機能には新しい保存形式が必要です" }
            LoadedEditorProject(asset(payload.getJSONObject("file")),photo=photo,
                mask=if(payload.isNull("mask"))null else asset(payload.getJSONObject("mask")))
        }
    }
    private fun readManifest(directory:File):JSONObject {
        val file=File(directory,"manifest.json");require(file.isFile && file.length() in 1..8*1024*1024)
        return JSONObject(AtomicFile(file).openRead().bufferedReader(Charsets.UTF_8).use { it.readText() }).also {
            require(it.getInt("version")==1 || it.getInt("version") in 2..25 && it.getString("kind")=="photo")
        }
    }
    private fun writeManifest(directory: File, manifest: JSONObject) {
        val bytes = manifest.toString().toByteArray(Charsets.UTF_8)
        require(bytes.size <= 8 * 1024 * 1024) { "プロジェクトが大きすぎます" }
        val atomic = AtomicFile(File(directory, "manifest.json"))
        val stream = atomic.startWrite()
        try {
            stream.write(bytes)
            atomic.finishWrite(stream)
        } catch (error: Throwable) {
            atomic.failWrite(stream)
            throw error
        }
    }
    private fun requireProjectId(id: String) {
        require(id.matches(Regex("[a-f0-9-]{36}")))
    }
    private fun photoVersionSourceKey(uri:Uri):String=MessageDigest.getInstance("SHA-256").digest(uri.toString().toByteArray(Charsets.UTF_8))
        .joinToString("") { byte -> "%02x".format(byte.toInt() and 0xff) }
    private fun normalizeName(name: String): String {
        val normalized = name.trim()
        require(normalized.isNotEmpty() && normalized.length <= 80 && normalized.none(Char::isISOControl)) { "プロジェクト名を確認してください" }
        return normalized
    }
    private fun sourceFade(value:FilmSourceFade)=JSONObject().put("start",value.startMillis).put("end",value.endMillis).put("in",value.fadeInMillis).put("out",value.fadeOutMillis)
    private fun readSourceFade(value:JSONObject?)=value?.let { FilmSourceFade(it.getLong("start"),it.getLong("end"),it.getLong("in"),it.getLong("out")) }
    private fun audioEnhancement(value:FilmAudioEnhancement)=JSONObject().put("enabled",value.enabled).put("clarity",value.clarity).put("noiseReduction",value.noiseReduction)
    private fun readAudioEnhancement(value:JSONObject?)=value?.let { FilmAudioEnhancement(it.optBoolean("enabled",false),it.optDouble("clarity",0.0).toFloat(),it.optDouble("noiseReduction",.5).toFloat()) } ?: FilmAudioEnhancement()
    private fun settings(v:FastEditSettings)=JSONObject().put("start",v.start).put("end",v.end).put("rotation",v.rotation).put("brightness",v.brightness)
        .put("saturation",v.saturation).put("volume",v.volume).put("mirror",v.mirror).put("flip",v.flip).put("speed",v.speed).put("contrast",v.contrast)
        .put("filterPreset",v.filterPreset.name).put("filterIntensity",v.filterIntensity).put("videoStabilization",v.videoStabilization)
        .put("vignette",v.vignette).put("grain",v.grain).put("scaleMode",v.scaleMode.name)
        .put("shadows",v.shadows).put("midtones",v.midtones).put("highlights",v.highlights)
        .put("clipEffect",v.clipEffect.name).put("clipEffectIntensity",v.clipEffectIntensity)
        .put("manualCrop",JSONObject().put("left",v.manualCrop.left).put("top",v.manualCrop.top)
            .put("right",v.manualCrop.right).put("bottom",v.manualCrop.bottom)
            .put("straightenDeg", v.manualCrop.straightenDeg)
            .put("panX", v.manualCrop.panX)
            .put("panY", v.manualCrop.panY)
            .put("zoom", v.manualCrop.zoom))
        .put("speedKeyframes",JSONArray(v.speedKeyframes.map { JSONObject().put("time",it.sourceMillis).put("speed",it.speed) }))
        .put("audioEnhancement",audioEnhancement(v.audioEnhancement))
        .put("opacity", v.opacity).put("grading", grading(v.grading))
        .put("mixer", array(v.mixer.bands) { JSONObject().put("hue", it.hue).put("saturation", it.saturation).put("luminance", it.luminance) })
    private fun readSettings(j:JSONObject)=FastEditSettings(j.f("start"),j.f("end"),j.getInt("rotation"),j.f("brightness"),j.f("saturation"),j.f("volume"),j.getBoolean("mirror"),j.getBoolean("flip"),j.f("speed"),if(j.has("contrast"))j.f("contrast") else 1f,
        if(j.has("filterPreset"))FilmFilterPreset.valueOf(j.getString("filterPreset")) else FilmFilterPreset.Original,
        if(j.has("filterIntensity"))j.f("filterIntensity") else 0f, j.optBoolean("videoStabilization", false),
        readAudioEnhancement(j.optJSONObject("audioEnhancement")),j.optDouble("vignette",0.0).toFloat(),j.optDouble("grain",0.0).toFloat(),
        if(j.has("scaleMode"))FilmScaleMode.valueOf(j.getString("scaleMode")) else FilmScaleMode.Fit,
        list(j.optJSONArray("speedKeyframes") ?: JSONArray(),FILM_SPEED_KEYFRAME_MAXIMUM) { FilmSpeedKeyframe(it.getLong("time"),it.f("speed")) },
        j.optDouble("shadows",0.0).toFloat(),j.optDouble("midtones",0.0).toFloat(),j.optDouble("highlights",0.0).toFloat(),
        FilmClipEffect.valueOf(j.optString("clipEffect",FilmClipEffect.None.name)),j.optDouble("clipEffectIntensity",0.0).toFloat(),
        j.optJSONObject("manualCrop")?.let { FilmManualCrop(it.f("left"),it.f("top"),it.f("right"),it.f("bottom"),
            it.optionalFloat("straightenDeg",0f),it.optionalFloat("panX",0f),it.optionalFloat("panY",0f),it.optionalFloat("zoom",1f)) }
            ?: FilmManualCrop(),
        j.optionalFloat("opacity", 1f),
        readGrading(j.optJSONObject("grading")),
        j.optJSONArray("mixer")?.let { arr ->
            PhotoColorMixer(list(arr, 8) { PhotoColorBand(it.f("hue"), it.f("saturation"), it.f("luminance")) })
        } ?: PhotoColorMixer(),
    ).also {
        require(it.start.isFinite() && it.end.isFinite() && it.start>=0 && it.end<=1 && it.end>it.start && it.speed in FILM_SPEED_MINIMUM..FILM_SPEED_MAXIMUM)
    }
    private fun adjustments(v:PhotoAdjustments)=JSONObject().put("brightness",v.brightness).put("contrast",v.contrast).put("saturation",v.saturation)
        .put("automatic",v.automatic).put("enhanced",v.enhanced).put("filter",v.filter.name).put("exposure",v.exposure).put("temperature",v.temperature)
        .put("highlights",v.highlights).put("shadows",v.shadows).put("curves",JSONArray(listOf(v.curves.rgb,v.curves.red,v.curves.green,v.curves.blue).map { JSONArray(it.values) }))
        .put("curveControlPoints",JSONArray(listOf(v.curves.rgb,v.curves.red,v.curves.green,v.curves.blue).map { curve ->
            JSONArray(curve.controlPoints.map { point -> JSONArray(listOf(point.x,point.y)) })
        }))
        .put("parametricCurve",JSONArray(listOf(v.curves.parametric.shadows,v.curves.parametric.darks,v.curves.parametric.lights,v.curves.parametric.highlights)))
        .put("mixer",array(v.mixer.bands) { JSONObject().put("hue",it.hue).put("saturation",it.saturation).put("luminance",it.luminance) })
        .put("whites",v.whites).put("blacks",v.blacks).put("tint",v.tint).put("vibrance",v.vibrance)
        .put("grain",v.grain)
        .put("effects",JSONObject().put("texture",v.effects.texture).put("clarity",v.effects.clarity).put("dehaze",v.effects.dehaze)
            .put("vignette",v.effects.vignette).put("vignetteMidpoint",v.effects.vignetteMidpoint).put("vignetteRoundness",v.effects.vignetteRoundness)
            .put("vignetteFeather",v.effects.vignetteFeather).put("vignetteHighlights",v.effects.vignetteHighlights)
            .put("grainSize",v.effects.grainSize).put("grainRoughness",v.effects.grainRoughness)
            .put("glowAmount",v.effects.glowAmount).put("glowStyle",v.effects.glowStyle.name).put("glowRange",v.effects.glowRange)
            .put("glowSpread",v.effects.glowSpread).put("glowWarmth",v.effects.glowWarmth).put("glowDirection",v.effects.glowDirection).put("glowSoftness",v.effects.glowSoftness))
        .put("details",JSONObject().put("sharpening",v.details.sharpening).put("sharpeningRadius",v.details.sharpeningRadius)
            .put("sharpeningDetail",v.details.sharpeningDetail).put("sharpeningMasking",v.details.sharpeningMasking)
            .put("luminanceNoiseReduction",v.details.luminanceNoiseReduction).put("luminanceDetail",v.details.luminanceDetail)
            .put("luminanceContrast",v.details.luminanceContrast).put("colorNoiseReduction",v.details.colorNoiseReduction)
            .put("colorDetail",v.details.colorDetail).put("colorSmoothness",v.details.colorSmoothness))
        .put("grading",grading(v.grading))
    private fun optics(v:PhotoOptics)=JSONObject().put("distortion",v.distortion).put("chromaticAberration",v.chromaticAberration)
        .put("vignette",v.vignette).put("removeChromaticAberration",v.removeChromaticAberration)
    private fun readEffects(j:JSONObject?):PhotoEffects {
        if(j==null)return PhotoEffects()
        return PhotoEffects(j.optDouble("texture",0.0).toFloat(),j.optDouble("clarity",0.0).toFloat(),j.optDouble("dehaze",0.0).toFloat(),
            j.optDouble("vignette",0.0).toFloat(),j.optDouble("vignetteMidpoint",.5).toFloat(),j.optDouble("vignetteRoundness",.5).toFloat(),
            j.optDouble("vignetteFeather",.5).toFloat(),j.optDouble("vignetteHighlights",0.0).toFloat(),j.optDouble("grainSize",.5).toFloat(),
            j.optDouble("grainRoughness",.5).toFloat(),j.optDouble("glowAmount",0.0).toFloat(),
            PhotoGlowStyle.valueOf(j.optString("glowStyle",PhotoGlowStyle.Bloom.name)),j.optDouble("glowRange",.5).toFloat(),j.optDouble("glowSpread",.5).toFloat(),
            j.optDouble("glowWarmth",0.0).toFloat(),j.optDouble("glowDirection",0.0).toFloat(),j.optDouble("glowSoftness",.5).toFloat())
    }
    private fun readDetails(j:JSONObject?):PhotoDetailSettings {
        if(j==null)return PhotoDetailSettings()
        return PhotoDetailSettings(j.optDouble("sharpening",0.0).toFloat(),j.optDouble("sharpeningRadius",.5).toFloat(),
            j.optDouble("sharpeningDetail",.5).toFloat(),j.optDouble("sharpeningMasking",0.0).toFloat(),
            j.optDouble("luminanceNoiseReduction",0.0).toFloat(),j.optDouble("luminanceDetail",.5).toFloat(),
            j.optDouble("luminanceContrast",0.0).toFloat(),j.optDouble("colorNoiseReduction",0.0).toFloat(),
            j.optDouble("colorDetail",.5).toFloat(),j.optDouble("colorSmoothness",.5).toFloat())
    }
    private fun grading(value: PhotoColorGrading) = JSONObject()
        .put("bands", array(List(4) { value.band(it) }) {
            JSONObject().put("hue", it.hue).put("saturation", it.saturation).put("luminance", it.luminance)
        })
        .put("blending", value.blending).put("balance", value.balance)

    private fun readGrading(j:JSONObject?):PhotoColorGrading {
        if(j==null)return PhotoColorGrading()
        val bands=j.getJSONArray("bands");require(bands.length()==4)
        fun band(index:Int)=bands.getJSONObject(index).let { PhotoGrade(it.f("hue"),it.f("saturation"),it.f("luminance")) }
        return PhotoColorGrading(band(0),band(1),band(2),band(3),j.f("blending"),j.f("balance"))
    }
    private fun readAdjustments(j:JSONObject):PhotoAdjustments {
        require(!j.has("grading") || j.isNull("grading") || j.optJSONObject("grading")!=null)
        require(!j.has("details") || j.isNull("details") || j.optJSONObject("details")!=null)
        require(!j.has("curveControlPoints") || j.optJSONArray("curveControlPoints")!=null)
        require(!j.has("parametricCurve") || j.optJSONArray("parametricCurve")!=null)
        val curves=j.getJSONArray("curves");require(curves.length()==4)
        val storedControlPoints=j.optJSONArray("curveControlPoints")
        require(storedControlPoints==null || storedControlPoints.length()==4)
        fun curve(index:Int):PhotoCurve {
            val stored=curves.getJSONArray(index);require(stored.length()==5)
            val sampled=List(5) { stored.getDouble(it).toFloat() }
            val controlPoints=storedControlPoints?.getJSONArray(index)
            if(controlPoints==null)return PhotoCurve(sampled)
            require(controlPoints.length() in 2..PhotoCurve.MAX_CONTROL_POINTS)
            val result=PhotoCurve.fromControlPoints(List(controlPoints.length()) { pointIndex ->
                val point=controlPoints.getJSONArray(pointIndex);require(point.length()==2)
                PhotoCurvePoint(point.getDouble(0).toFloat(),point.getDouble(1).toFloat())
            })
            require(sampled.indices.all { kotlin.math.abs(sampled[it]-result.values[it])<=0.00001f })
            return result
        }
        val storedParametric=j.optJSONArray("parametricCurve")
        require(storedParametric==null || storedParametric.length()==4)
        val parametric=storedParametric?.let { PhotoParametricCurve(
            it.getDouble(0).toFloat(),it.getDouble(1).toFloat(),it.getDouble(2).toFloat(),it.getDouble(3).toFloat())
        } ?: PhotoParametricCurve()
        val mixer=PhotoColorMixer(list(j.getJSONArray("mixer"),8) { PhotoColorBand(it.f("hue"),it.f("saturation"),it.f("luminance")) })
        return PhotoAdjustments(j.f("brightness"),j.f("contrast"),j.f("saturation"),j.getBoolean("automatic"),j.getBoolean("enhanced"),PhotoFilter.valueOf(j.getString("filter")),j.f("exposure"),j.f("temperature"),j.f("highlights"),j.f("shadows"),PhotoCurves(curve(0),curve(1),curve(2),curve(3),parametric),mixer,
            j.optDouble("whites",0.0).toFloat(),j.optDouble("blacks",0.0).toFloat(),j.optDouble("tint",0.0).toFloat(),j.optDouble("vibrance",0.0).toFloat(),readGrading(j.optJSONObject("grading")),j.optDouble("grain",0.0).toFloat(),readEffects(j.optJSONObject("effects")),readDetails(j.optJSONObject("details")))
    }
    private fun PhotoDocument.requiresPhotoDetailSchema19():Boolean = listOf(all,subject,background).any { it.details!=PhotoDetailSettings() } ||
        adjustmentLayers.any { it.adjustments.details!=PhotoDetailSettings() } || versions.any { it.snapshot.requiresPhotoDetailSchema19() }
    private fun PhotoDocument.requiresPhotoBackgroundBlurSchema20():Boolean = backgroundBlur.amount>0f ||
        backgroundBlurSubjectMask!=null || backgroundBlurFallbackMask!=null ||
        versions.any { it.snapshot.requiresPhotoBackgroundBlurSchema20() }
    private fun PhotoDocument.requiresPhotoLensBlurSchema21():Boolean = lensBlur!=PhotoLensBlur() || versions.any { it.snapshot.requiresPhotoLensBlurSchema21() }
    private fun PhotoDocument.requiresPhotoLensBlurSchema22():Boolean = lensBlur.bokeh!=PhotoLensBlurBokeh.Circle || versions.any { it.snapshot.requiresPhotoLensBlurSchema22() }
    private fun PhotoDocument.requiresPhotoSpotHealingSchema23():Boolean = strokes.any { it.spotHealing } || versions.any { it.snapshot.requiresPhotoSpotHealingSchema23() }
    private fun PhotoDocument.requiresPhotoTextRangeSchema24():Boolean = texts.any { it.spans.isNotEmpty() } || versions.any { it.snapshot.requiresPhotoTextRangeSchema24() }
    private fun PhotoDocument.requiresPhotoEffectsSchema18():Boolean = listOf(all,subject,background).any { it.effects!=PhotoEffects() } ||
        adjustmentLayers.any { it.adjustments.effects!=PhotoEffects() } || versions.any { it.snapshot.requiresPhotoEffectsSchema18() }
    private fun PhotoDocument.requiresPhotoGrainSchema17():Boolean = all.grain!=0f || subject.grain!=0f || background.grain!=0f ||
        adjustmentLayers.any { it.adjustments.grain!=0f } || versions.any { it.snapshot.requiresPhotoGrainSchema17() }
    private fun region(v:PhotoRegion)=JSONObject().put("left",v.left).put("top",v.top).put("right",v.right).put("bottom",v.bottom)
    private fun readRegion(j:JSONObject)=PhotoRegion(j.f("left"),j.f("top"),j.f("right"),j.f("bottom"))
    private fun captions(value:FilmCaptions)=JSONObject().put("enabled",value.enabled)
        .put("style",JSONObject().put("size",value.style.size).put("y",value.style.y).put("color",value.style.color).put("background",value.style.background).put("bold",value.style.bold).put("font",value.style.font))
        .put("cues",array(value.cues) { JSONObject().put("id",it.id).put("text",it.text).put("start",it.startMillis).put("end",it.endMillis) })
    private fun readCaptions(value:JSONObject?):FilmCaptions {
        if(value==null)return FilmCaptions()
        val style=value.getJSONObject("style")
        return FilmCaptions(list(value.getJSONArray("cues"),1000) { FilmCaption(it.getString("text"),it.getLong("start"),it.getLong("end"),it.getString("id")) },
            FilmCaptionStyle(style.f("size"),style.f("y"),style.getInt("color"),style.getInt("background"),style.getBoolean("bold"),style.getString("font")),value.optBoolean("enabled",true))
    }
    private fun photo(v:PhotoDocument,asset:(ReferencedFile)->JSONObject,includeVersions:Boolean=true):JSONObject=JSONObject().put("all",adjustments(v.all)).put("subject",adjustments(v.subject)).put("background",adjustments(v.background))
        .put("crop",region(v.crop)).put("selection",v.selection?.let(::region) ?: JSONObject.NULL).put("selectionMask",v.selectionMask?.let(::layerMask) ?: JSONObject.NULL).put("opacity",v.opacity).put("rotation",v.rotation).put("mirror",v.mirror).put("flip",v.flip).put("removeBackground",v.removeBackground).put("straighten",v.straighten).put("clippedLayers",JSONArray(v.clippedLayers.toList()))
        .put("groups",array(v.groups) { JSONObject().put("id",it.id).put("name",it.name).put("visible",it.visible).put("opacity",it.opacity).put("blend",it.blend.name).put("passThrough",it.passThrough).put("transform",it.transform?.let(::strokeTransform) ?: JSONObject.NULL) })
        .put("cutoutCaptured",v.cutoutCaptured).put("cutoutMask",v.cutoutMask?.let(::layerMask) ?: JSONObject.NULL)
        .put("cutoutLegacyRectangle",v.cutoutLegacyRectangle)
        .put("regionalCaptured",v.regionalCaptured).put("regionalMask",v.regionalMask?.let(::layerMask) ?: JSONObject.NULL)
        .put("regionalRectangle",v.regionalRectangle?.let(::region) ?: JSONObject.NULL)
        .put("guidedLines",array(v.guidedLines) { line -> JSONObject().put("start",JSONArray(listOf(line.start.x,line.start.y))).put("end",JSONArray(listOf(line.end.x,line.end.y))).put("axis",line.axis.name) })
        .put("guidedWarp",v.guidedWarp?.let(::warp) ?: JSONObject.NULL).put("constrainCrop",v.constrainCrop)
        .put("optics",JSONObject().put("distortion",v.optics.distortion).put("chromaticAberration",v.optics.chromaticAberration).put("vignette",v.optics.vignette).put("removeChromaticAberration",v.optics.removeChromaticAberration))
        .put("rating",v.rating).put("reviewFlag",v.reviewFlag.name)
        .put("metadata",v.metadata?.let { JSONObject().put("title",it.title).put("caption",it.caption).put("copyright",it.copyright).put("keywords",JSONArray(it.keywords))
            .put("latitude",it.latitude ?: JSONObject.NULL).put("longitude",it.longitude ?: JSONObject.NULL).put("locationName",it.locationName) } ?: JSONObject.NULL)
        .put("lockedLayers",JSONArray(v.lockedLayers.sorted()))
        .put("backgroundBlur",JSONObject().put("amount",v.backgroundBlur.amount).put("exposure",v.backgroundBlur.exposure)
            .put("saturation",v.backgroundBlur.saturation).put("preset",v.backgroundBlur.preset.name))
        .put("backgroundBlurSubjectMask",v.backgroundBlurSubjectMask?.let(::layerMask) ?: JSONObject.NULL)
        .put("backgroundBlurFallbackMask",v.backgroundBlurFallbackMask?.let(::layerMask) ?: JSONObject.NULL)
        .put("lensBlur",JSONObject().put("amount",v.lensBlur.amount).put("focusX",v.lensBlur.focusX)
            .put("focusY",v.lensBlur.focusY).put("focusRange",v.lensBlur.focusRange).put("bokeh",v.lensBlur.bokeh.name))
        .put("faceLiquify",array(v.faceLiquify) { face ->
            val lm=face.landmarks
            JSONObject().put("id",face.id).put("label",face.label)
                .put("faceWidth",face.faceWidth).put("eyeSize",face.eyeSize).put("noseWidth",face.noseWidth)
                .put("mouthWidth",face.mouthWidth).put("smile",face.smile).put("jawline",face.jawline)
                .put("eyeDistance",face.eyeDistance).put("leftEyeSize",face.leftEyeSize).put("rightEyeSize",face.rightEyeSize)
                .put("foreheadHeight",face.foreheadHeight).put("chinHeight",face.chinHeight)
                .put("upperLip",face.upperLip).put("lowerLip",face.lowerLip).put("mouthHeight",face.mouthHeight)
                .put("noseHeight",face.noseHeight).put("symmetricEyes",face.symmetricEyes)
                .put("landmarks",JSONObject()
                    .put("faceCenterX",lm.faceCenterX).put("faceCenterY",lm.faceCenterY).put("faceWidth",lm.faceWidth).put("faceHeight",lm.faceHeight)
                    .put("leftEyeX",lm.leftEyeX).put("leftEyeY",lm.leftEyeY).put("rightEyeX",lm.rightEyeX).put("rightEyeY",lm.rightEyeY)
                    .put("noseX",lm.noseX).put("noseY",lm.noseY)
                    .put("mouthLeftX",lm.mouthLeftX).put("mouthLeftY",lm.mouthLeftY).put("mouthRightX",lm.mouthRightX).put("mouthRightY",lm.mouthRightY)
                    .put("mouthCenterX",lm.mouthCenterX).put("mouthCenterY",lm.mouthCenterY).put("chinX",lm.chinX).put("chinY",lm.chinY))
        })
        .put("profileId",v.profileId ?: JSONObject.NULL)
        .put("profileIntensity",v.profileIntensity)
        .put("hdr",JSONObject().put("enabled",v.hdr.enabled).put("headroom",v.hdr.headroom))
        .put("parents",JSONArray(v.parentGroups.map { (child,parent) -> JSONObject().put("child",child).put("parent",parent) }))
        .put("strokes",array(v.strokes) { stroke -> JSONObject().put("width",stroke.width).put("color",stroke.color).put("erase",stroke.erase).put("id",stroke.id).put("visible",stroke.visible).put("opacity",stroke.opacity).put("blend",stroke.blend.name).put("points",JSONArray(stroke.points.map { JSONArray(listOf(it.x,it.y)) }))
            .put("clone",stroke.cloneSource?.let { JSONObject().put("x",it.x).put("y",it.y).put("hardness",stroke.cloneHardness).put("healing",stroke.healing) }).put("transform",stroke.transform?.let(::strokeTransform) ?: JSONObject.NULL)
            .put("spotHealing",stroke.spotHealing).apply { if(stroke.spotHealing)put("spotHardness",stroke.cloneHardness); if(stroke.hardness!=1f)put("brushHardness",stroke.hardness); if(stroke.roundness!=1f)put("brushRoundness",stroke.roundness); if(stroke.angle!=0f)put("brushAngle",stroke.angle) }
            .put("colorFill",stroke.colorFill).put("retouch",stroke.retouch?.let { JSONObject().put("direction",it.direction.name).put("range",it.range.name).put("exposure",it.exposure).put("hardness",it.hardness).put("roundness",it.roundness).put("angle",it.angle).put("protectTones",it.protectTones) } ?: JSONObject.NULL) })
        .put("texts",array(v.texts) { text -> JSONObject().put("text",text.text).put("x",text.x).put("y",text.y).put("size",text.size).put("color",text.color).put("id",text.id).put("visible",text.visible).put("opacity",text.opacity).put("blend",text.blend.name).put("rotation",text.rotation).put("font",text.font).put("bold",text.bold).put("alignment",text.alignment.name).put("lineSpacing",text.lineSpacing).put("warp",text.warp?.let(::warp) ?: JSONObject.NULL)
            .put("italic",text.italic).put("allCaps",text.allCaps).put("tracking",text.tracking).put("verticalPosition",text.verticalPosition.name).put("underline",text.underline).put("strikethrough",text.strikethrough)
            .apply { if(text.spans.isNotEmpty())put("spans",JSONArray(text.spans.map { span -> JSONObject().put("start",span.start).put("end",span.end)
                .put("color",span.color ?: JSONObject.NULL).put("bold",span.bold ?: JSONObject.NULL).put("italic",span.italic ?: JSONObject.NULL)
                .put("underline",span.underline ?: JSONObject.NULL).put("strikethrough",span.strikethrough ?: JSONObject.NULL) })) } })
        .put("layers",array(v.imageLayers) { JSONObject().put("file",asset(it.file)).put("id",it.id).put("x",it.x).put("y",it.y).put("scale",it.scale).put("rotation",it.rotation).put("opacity",it.opacity).put("visible",it.visible).put("blend",it.blend.name).put("warp",it.warp?.let(::warp) ?: JSONObject.NULL) })
    .put("order",JSONArray(v.layers().map { it.key }))
        .put("adjustmentLayers",array(v.adjustmentLayers) { JSONObject().put("id",it.id).put("name",it.name).put("visible",it.visible).put("opacity",it.opacity).put("blend",it.blend.name).put("adjustments",adjustments(it.adjustments)) })
        .put("layerMasks",JSONArray().apply { v.layerMasks.forEach { (key,value) -> put(layerMask(value).put("key",key)) } })
        .put("versions",if(includeVersions)array(v.versions) { version -> JSONObject().put("id",version.id).put("name",version.name).put("createdAt",version.createdAt).put("kind",version.kind.name).put("snapshot",photo(version.snapshot,asset,false)) } else JSONArray())
        .apply {
            if (v.layerEffects.isNotEmpty()) {
                put("layerEffects", JSONArray().apply {
                    v.layerEffects.forEach { (key, style) ->
                        put(layerEffectStyle(style).put("key", key))
                    }
                })
            }
            if (v.linearMasks.isNotEmpty()) {
                put("linearMasks", array(v.linearMasks) { mask ->
                    JSONObject().put("id", mask.id).put("name", mask.name)
                        .put("startX", mask.startX).put("startY", mask.startY)
                        .put("endX", mask.endX).put("endY", mask.endY)
                        .put("feather", mask.feather).put("inverted", mask.inverted).put("visible", mask.visible)
                        .put("adjustments", maskAdjustments(mask.adjustments))
                })
            }
            if (v.radialMasks.isNotEmpty()) {
                put("radialMasks", array(v.radialMasks) { mask ->
                    JSONObject().put("id", mask.id).put("name", mask.name)
                        .put("centerX", mask.centerX).put("centerY", mask.centerY)
                        .put("radiusX", mask.radiusX).put("radiusY", mask.radiusY)
                        .put("rotationDeg", mask.rotationDeg)
                        .put("feather", mask.feather).put("inverted", mask.inverted).put("visible", mask.visible)
                        .put("adjustments", maskAdjustments(mask.adjustments))
                })
            }
            if (v.liquifyStrokes.isNotEmpty()) {
                put("liquifyStrokes", array(v.liquifyStrokes) { s ->
                    JSONObject().put("mode", s.mode.name).put("x", s.x).put("y", s.y)
                        .put("radiusRatio", s.radiusRatio).put("strength", s.strength)
                        .put("toX", s.toX).put("toY", s.toY)
                })
            }
        }
    private fun readPhoto(j:JSONObject,asset:(JSONObject)->ReferencedFile,readVersions:Boolean=true):PhotoDocument=PhotoDocument(readAdjustments(j.getJSONObject("all")),readAdjustments(j.getJSONObject("subject")),readAdjustments(j.getJSONObject("background")),readRegion(j.getJSONObject("crop")),
        if(j.isNull("selection"))null else readRegion(j.getJSONObject("selection")),j.f("opacity"),j.getInt("rotation"),j.getBoolean("mirror"),j.getBoolean("flip"),j.getBoolean("removeBackground"),
        list(j.getJSONArray("strokes"),10000) { stroke ->
            val points=stroke.getJSONArray("points");require(points.length()<=100000)
            val clone=stroke.optJSONObject("clone")
            val spotHealing=stroke.optBoolean("spotHealing",false)
            val cloneHardness=if(spotHealing)stroke.optionalFloat("spotHardness",1f) else clone?.optionalFloat("hardness",1f) ?: 1f
            val retouch=stroke.optJSONObject("retouch")?.let { PhotoRetouchSettings(PhotoRetouchDirection.valueOf(it.getString("direction")),PhotoRetouchRange.valueOf(it.getString("range")),it.optionalFloat("exposure",.5f),it.optionalFloat("hardness",1f),it.optionalFloat("roundness",1f),it.optionalFloat("angle",0f),it.optBoolean("protectTones",false)) }
            PhotoStroke(List(points.length()) { index -> val p=points.getJSONArray(index);PhotoPoint(p.getDouble(0).toFloat(),p.getDouble(1).toFloat()) },stroke.f("width"),stroke.getInt("color"),stroke.getBoolean("erase"),stroke.optString("id",UUID.randomUUID().toString()),stroke.optBoolean("visible",true),stroke.optionalFloat("opacity",1f),PhotoBlendMode.valueOf(stroke.optString("blend","Normal")),clone?.let { PhotoPoint(it.f("x"),it.f("y")) },cloneHardness,clone?.optBoolean("healing",false) ?: false,readStrokeTransform(stroke.optionalObject("transform")),stroke.optBoolean("colorFill",false),retouch,spotHealing,stroke.optionalFloat("brushHardness",1f).coerceIn(0f,1f),stroke.optionalFloat("brushRoundness",1f).coerceIn(.05f,1f),stroke.optionalFloat("brushAngle",0f).coerceIn(-180f,180f))
        },list(j.getJSONArray("texts"),1000) { PhotoText(it.getString("text"),it.f("x"),it.f("y"),it.f("size"),it.getInt("color"),it.optString("id",UUID.randomUUID().toString()),it.optBoolean("visible",true),it.optionalFloat("opacity",1f),PhotoBlendMode.valueOf(it.optString("blend","Normal")),it.optionalFloat("rotation",0f),it.optString("font","sans-serif"),it.optBoolean("bold",true),PhotoTextAlignment.valueOf(it.optString("alignment","Center")),it.optionalFloat("lineSpacing",1.2f),readWarp(it.optionalObject("warp")),it.optBoolean("italic",false),it.optBoolean("allCaps",false),it.optionalFloat("tracking",0f),PhotoTextVerticalPosition.valueOf(it.optString("verticalPosition","Normal")),it.optBoolean("underline",false),it.optBoolean("strikethrough",false),
            normalizePhotoTextSpans(it.optJSONArray("spans")?.let { spans -> list(spans,256) { span ->
                PhotoTextSpan(span.getInt("start"),span.getInt("end"),if(span.isNull("color"))null else span.getInt("color"),
                    if(span.isNull("bold"))null else span.getBoolean("bold"),if(span.isNull("italic"))null else span.getBoolean("italic"),
                    if(span.isNull("underline"))null else span.getBoolean("underline"),if(span.isNull("strikethrough"))null else span.getBoolean("strikethrough")) }
            } ?: emptyList(),it.getString("text").length)) },
        list(j.getJSONArray("layers"),8) { PhotoImageLayer(asset(it.getJSONObject("file")),it.getString("id"),it.f("x"),it.f("y"),it.f("scale"),it.f("rotation"),it.f("opacity"),it.getBoolean("visible"),PhotoBlendMode.valueOf(it.getString("blend")),readWarp(it.optionalObject("warp"))) },j.optJSONArray("order")?.let { order -> require(order.length()<=11088);List(order.length()) { index -> order.getString(index).also { require(it.length<=256) } } } ?: emptyList(),
        list(j.optJSONArray("adjustmentLayers") ?: JSONArray(),16) { PhotoAdjustmentLayer(readAdjustments(it.getJSONObject("adjustments")),it.getString("id"),it.getString("name"),it.getBoolean("visible"),it.f("opacity"),PhotoBlendMode.valueOf(it.getString("blend"))) },
        list(j.optJSONArray("layerMasks") ?: JSONArray(),11088) {
            val key=it.getString("key").also { value -> require(value.length<=256) }
            key to readLayerMask(it)
                }.toMap(),j.optionalFloat("straighten",0f),j.optJSONArray("clippedLayers")?.let { values ->
            require(values.length()<=11088)
            List(values.length()) { index -> values.getString(index).also { require(it.isNotEmpty() && it.length<=256) } }.toSet()
        } ?: emptySet(),list(j.optJSONArray("groups") ?: JSONArray(),64) {
            PhotoLayerGroup(it.getString("id"),it.getString("name"),it.getBoolean("visible"),it.f("opacity"),PhotoBlendMode.valueOf(it.getString("blend")),it.optBoolean("passThrough",true),readStrokeTransform(it.optionalObject("transform")))
        },list(j.optJSONArray("parents") ?: JSONArray(),11088) { it.getString("child") to it.getString("parent") }.toMap(),j.optJSONObject("selectionMask")?.let { readLayerMask(it) },
        j.optBoolean("cutoutCaptured",false),j.optJSONObject("cutoutMask")?.let { readLayerMask(it) },j.optBoolean("cutoutLegacyRectangle",false),
        j.optBoolean("regionalCaptured",false),j.optJSONObject("regionalMask")?.let { readLayerMask(it) },j.optJSONObject("regionalRectangle")?.let { readRegion(it) },
        list(j.optJSONArray("guidedLines") ?: JSONArray(),4) { line ->
            val start=line.getJSONArray("start");val end=line.getJSONArray("end");require(start.length()==2 && end.length()==2)
            PhotoGuidedLine(PhotoPoint(start.getDouble(0).toFloat(),start.getDouble(1).toFloat()),PhotoPoint(end.getDouble(0).toFloat(),end.getDouble(1).toFloat()),PhotoGuideAxis.valueOf(line.getString("axis")))
        },readWarp(j.optionalObject("guidedWarp")),j.optBoolean("constrainCrop",false),j.optJSONObject("optics")?.let {
            PhotoOptics(it.optionalFloat("distortion",0f),it.optionalFloat("chromaticAberration",0f),it.optionalFloat("vignette",0f),it.optBoolean("removeChromaticAberration",false))
        } ?: PhotoOptics(),j.optInt("rating",0),PhotoReviewFlag.valueOf(j.optString("reviewFlag","Unflagged")),
        readPhotoMetadata(j.optJSONObject("metadata")),j.optJSONArray("lockedLayers")?.let { values ->
            require(values.length()<=11088)
            List(values.length()) { index -> values.getString(index).also { require(it.isNotEmpty() && it.length<=256) } }.toSet()
        } ?: emptySet(),if(readVersions)list(j.optJSONArray("versions") ?: JSONArray(),MAX_PHOTO_EDIT_VERSIONS) { version ->
            val kind=PhotoEditVersionKind.valueOf(version.optString("kind",PhotoEditVersionKind.Named.name))
            val name=if(kind==PhotoEditVersionKind.Named)normalizePhotoVersionName(version.getString("name")) else ""
            PhotoEditVersion(version.getString("id"),name,version.getLong("createdAt"),readPhoto(version.getJSONObject("snapshot"),asset,false),kind)
        } else {
            require(j.optJSONArray("versions")?.length().let { it==null || it==0 })
            emptyList()
        },j.optJSONObject("backgroundBlur")?.let { value ->
            PhotoBackgroundBlur(value.optionalFloat("amount",0f),value.optionalFloat("exposure",0f),value.optionalFloat("saturation",1f),
                PhotoBackgroundBlurPreset.valueOf(value.optString("preset",PhotoBackgroundBlurPreset.Balanced.name)))
        } ?: PhotoBackgroundBlur(),j.optJSONObject("backgroundBlurSubjectMask")?.let(::readLayerMask),j.optJSONObject("lensBlur")?.let { value ->
            PhotoLensBlur(value.optionalFloat("amount",0f),value.optionalFloat("focusX",.5f),value.optionalFloat("focusY",.5f),value.optionalFloat("focusRange",.2f),PhotoLensBlurBokeh.valueOf(value.optString("bokeh",PhotoLensBlurBokeh.Circle.name)))
        } ?: PhotoLensBlur(),
        list(j.optJSONArray("faceLiquify") ?: JSONArray(),16) { face ->
            val lm=face.getJSONObject("landmarks")
            PhotoFaceLiquifyEntry(
                id=face.optString("id",UUID.randomUUID().toString()),
                label=face.optString("label","顔 1"),
                landmarks=PhotoFaceLandmarks(
                    lm.f("faceCenterX"),lm.f("faceCenterY"),lm.f("faceWidth"),lm.f("faceHeight"),
                    lm.f("leftEyeX"),lm.f("leftEyeY"),lm.f("rightEyeX"),lm.f("rightEyeY"),
                    lm.f("noseX"),lm.f("noseY"),
                    lm.f("mouthLeftX"),lm.f("mouthLeftY"),lm.f("mouthRightX"),lm.f("mouthRightY"),
                    lm.f("mouthCenterX"),lm.f("mouthCenterY"),lm.f("chinX"),lm.f("chinY")),
                faceWidth=face.optionalFloat("faceWidth",0f),
                eyeSize=face.optionalFloat("eyeSize",0f),
                noseWidth=face.optionalFloat("noseWidth",0f),
                mouthWidth=face.optionalFloat("mouthWidth",0f),
                smile=face.optionalFloat("smile",0f),
                jawline=face.optionalFloat("jawline",0f),
                eyeDistance=face.optionalFloat("eyeDistance",0f),
                leftEyeSize=face.optionalFloat("leftEyeSize",0f),
                rightEyeSize=face.optionalFloat("rightEyeSize",0f),
                foreheadHeight=face.optionalFloat("foreheadHeight",0f),
                chinHeight=face.optionalFloat("chinHeight",0f),
                upperLip=face.optionalFloat("upperLip",0f),
                lowerLip=face.optionalFloat("lowerLip",0f),
                mouthHeight=face.optionalFloat("mouthHeight",0f),
                noseHeight=face.optionalFloat("noseHeight",0f),
                symmetricEyes=face.optBoolean("symmetricEyes",true))
        },
        if(j.isNull("profileId"))null else j.optString("profileId","").takeIf { it.isNotBlank() },
        j.optionalFloat("profileIntensity",1f),
        j.optJSONObject("hdr")?.let { value -> PhotoHdrSettings(value.optBoolean("enabled",false),value.optionalFloat("headroom",.5f)) } ?: PhotoHdrSettings(),
        j.optJSONObject("backgroundBlurFallbackMask")?.let(::readLayerMask),
        list(j.optJSONArray("layerEffects") ?: JSONArray(), 11088) { entry ->
            val key = entry.getString("key").also { value -> require(value.isNotEmpty() && value.length <= 256) }
            key to readLayerEffectStyle(entry)
        }.toMap(),
        list(j.optJSONArray("linearMasks") ?: JSONArray(), 16) { entry ->
            PhotoLinearGradientMask(
                id = entry.getString("id"),
                name = entry.optString("name", "線形グラデーション"),
                startX = entry.f("startX"),
                startY = entry.f("startY"),
                endX = entry.f("endX"),
                endY = entry.f("endY"),
                feather = entry.optionalFloat("feather", 0.5f),
                inverted = entry.optBoolean("inverted", false),
                visible = entry.optBoolean("visible", true),
                adjustments = readMaskAdjustments(entry.optJSONObject("adjustments")),
            )
        },
        list(j.optJSONArray("radialMasks") ?: JSONArray(), 16) { entry ->
            PhotoRadialGradientMask(
                id = entry.getString("id"),
                name = entry.optString("name", "円形グラデーション"),
                centerX = entry.f("centerX"),
                centerY = entry.f("centerY"),
                radiusX = entry.f("radiusX"),
                radiusY = entry.f("radiusY"),
                rotationDeg = entry.optionalFloat("rotationDeg", 0f),
                feather = entry.optionalFloat("feather", 0.5f),
                inverted = entry.optBoolean("inverted", false),
                visible = entry.optBoolean("visible", true),
                adjustments = readMaskAdjustments(entry.optJSONObject("adjustments")),
            )
        },
        list(j.optJSONArray("liquifyStrokes") ?: JSONArray(), 512) { entry ->
            PhotoLiquifyBrushAction(
                mode = PhotoLiquifyMode.valueOf(entry.getString("mode")),
                x = entry.f("x"),
                y = entry.f("y"),
                radiusRatio = entry.f("radiusRatio"),
                strength = entry.optionalFloat("strength", 0.5f),
                toX = entry.optionalFloat("toX", entry.f("x")),
                toY = entry.optionalFloat("toY", entry.f("y")),
            )
        })
    private fun layerEffectStyle(v: PhotoLayerEffectStyle): JSONObject = JSONObject()
        .put("dropShadow", JSONObject().put("enabled", v.dropShadow.enabled).put("angleDegrees", v.dropShadow.angleDegrees)
            .put("distancePx", v.dropShadow.distancePx).put("blurPx", v.dropShadow.blurPx)
            .put("opacity", v.dropShadow.opacity).put("color", v.dropShadow.color))
        .put("outerGlow", JSONObject().put("enabled", v.outerGlow.enabled).put("blurPx", v.outerGlow.blurPx)
            .put("spread", v.outerGlow.spread).put("opacity", v.outerGlow.opacity).put("color", v.outerGlow.color))
        .put("stroke", JSONObject().put("enabled", v.stroke.enabled).put("widthPx", v.stroke.widthPx)
            .put("position", v.stroke.position.name).put("opacity", v.stroke.opacity).put("color", v.stroke.color))
        .put("colorOverlay", JSONObject().put("enabled", v.colorOverlay.enabled).put("color", v.colorOverlay.color)
            .put("opacity", v.colorOverlay.opacity).put("blendMode", v.colorOverlay.blendMode.name))

    private fun readLayerEffectStyle(j: JSONObject): PhotoLayerEffectStyle {
        val ds = j.optJSONObject("dropShadow")?.let {
            PhotoDropShadowEffect(it.optBoolean("enabled", false), it.optionalFloat("angleDegrees", 120f),
                it.optionalFloat("distancePx", 12f), it.optionalFloat("blurPx", 16f),
                it.optionalFloat("opacity", 0.45f), it.optInt("color", 0xFF000000.toInt()))
        } ?: PhotoDropShadowEffect()
        val og = j.optJSONObject("outerGlow")?.let {
            PhotoOuterGlowEffect(it.optBoolean("enabled", false), it.optionalFloat("blurPx", 18f),
                it.optionalFloat("spread", 0.2f), it.optionalFloat("opacity", 0.6f), it.optInt("color", 0xFFFFFFFF.toInt()))
        } ?: PhotoOuterGlowEffect()
        val st = j.optJSONObject("stroke")?.let {
            PhotoStrokeEffect(it.optBoolean("enabled", false), it.optionalFloat("widthPx", 4f),
                PhotoStrokePosition.valueOf(it.optString("position", PhotoStrokePosition.Outside.name)),
                it.optionalFloat("opacity", 1f), it.optInt("color", 0xFFFFFFFF.toInt()))
        } ?: PhotoStrokeEffect()
        val co = j.optJSONObject("colorOverlay")?.let {
            PhotoColorOverlayEffect(it.optBoolean("enabled", false), it.optInt("color", 0xFF3B82F6.toInt()),
                it.optionalFloat("opacity", 0.5f), PhotoBlendMode.valueOf(it.optString("blendMode", PhotoBlendMode.Normal.name)))
        } ?: PhotoColorOverlayEffect()
        return PhotoLayerEffectStyle(ds, og, st, co)
    }

    private fun maskAdjustments(v: PhotoMaskAdjustments): JSONObject = JSONObject()
        .put("exposure", v.exposure).put("contrast", v.contrast).put("highlights", v.highlights)
        .put("shadows", v.shadows).put("saturation", v.saturation).put("temperature", v.temperature)
        .put("tint", v.tint).put("clarity", v.clarity).put("blur", v.blur)

    private fun readMaskAdjustments(j: JSONObject?): PhotoMaskAdjustments = j?.let {
        PhotoMaskAdjustments(
            exposure = it.optionalFloat("exposure", 0f),
            contrast = it.optionalFloat("contrast", 1f),
            highlights = it.optionalFloat("highlights", 0f),
            shadows = it.optionalFloat("shadows", 0f),
            saturation = it.optionalFloat("saturation", 1f),
            temperature = it.optionalFloat("temperature", 0f),
            tint = it.optionalFloat("tint", 0f),
            clarity = it.optionalFloat("clarity", 0f),
            blur = it.optionalFloat("blur", 0f),
        )
    } ?: PhotoMaskAdjustments()
    private fun layerMask(value:PhotoLayerMask):JSONObject=JSONObject().put("region",region(value.region)).put("shape",value.shape.name)
        .put("inverted",value.inverted).put("feather",value.feather).put("density",value.density).put("enabled",value.enabled).put("linked",value.linked)
        .put("outputInverted",value.outputInverted)
        .put("origin",value.origin?.let(::maskTransform) ?: JSONObject.NULL).put("pose",value.pose?.let(::maskTransform) ?: JSONObject.NULL)
        .put("polygon",JSONArray(value.polygon.map { JSONArray(listOf(it.x,it.y)) }))
        .put("brushes",array(value.brushes) { stroke -> JSONObject().put("width",stroke.width).put("opacity",stroke.opacity).put("hardness",stroke.hardness).put("erase",stroke.erase)
            .put("points",JSONArray(stroke.points.map { JSONArray(listOf(it.x,it.y)) })) })
        .put("components",array(value.components) { JSONObject().put("id",it.id).put("operation",it.operation.name).put("mask",layerMask(it.mask)) })
        .put("luminance",value.luminance?.let { JSONObject().put("lower",it.lower).put("upper",it.upper).put("smoothness",it.smoothness) } ?: JSONObject.NULL)
        .put("colorRange",value.colorRange?.let { JSONObject().put("samples",JSONArray(it.samples)).put("tolerance",it.tolerance).put("smoothness",it.smoothness) } ?: JSONObject.NULL)
        .put("rasterAlpha",value.rasterAlpha?.let { JSONObject().put("width",it.width).put("height",it.height).put("png",it.pngBase64) } ?: JSONObject.NULL)
    private fun readLayerMask(value:JSONObject,allowComponents:Boolean=true):PhotoLayerMask {
        val components=value.optJSONArray("components") ?: JSONArray()
        require(allowComponents || components.length()==0)
        return PhotoLayerMask(readRegion(value.getJSONObject("region")),value.getBoolean("inverted"),value.f("feather"),value.f("density"),
        value.optBoolean("enabled",true),value.optBoolean("linked",false),readMaskTransform(value.optJSONObject("origin")),readMaskTransform(value.optJSONObject("pose")),
        readMaskBrushes(value),readMaskPolygon(value),PhotoMaskShape.valueOf(value.optString("shape","Rectangle")),
        list(components,16) { PhotoMaskComponent(readLayerMask(it.getJSONObject("mask"),false),PhotoMaskOperation.valueOf(it.getString("operation")),it.getString("id")) },
        value.optJSONObject("luminance")?.let { PhotoMaskLuminance(it.f("lower"),it.f("upper"),it.f("smoothness")) },
        value.optJSONObject("colorRange")?.let { color -> val samples=color.getJSONArray("samples");require(samples.length() in 1..8)
            PhotoMaskColorRange(List(samples.length()) { samples.getInt(it) },color.f("tolerance"),color.f("smoothness")) },value.optBoolean("outputInverted",false),
        value.optJSONObject("rasterAlpha")?.let { PhotoRasterAlpha(it.getInt("width"),it.getInt("height"),it.getString("png")) })
    }
    private fun readMaskPolygon(j:JSONObject):List<PhotoPoint> {
        val points=j.optJSONArray("polygon") ?: return emptyList()
        require(points.length()<=128)
        return List(points.length()) { index -> val p=points.getJSONArray(index);PhotoPoint(p.getDouble(0).toFloat(),p.getDouble(1).toFloat()) }
    }
    private fun readMaskBrushes(j:JSONObject)=list(j.optJSONArray("brushes") ?: JSONArray(),512) {
        val points=it.getJSONArray("points");require(points.length()<=2048)
        PhotoMaskBrushStroke(List(points.length()) { index -> val point=points.getJSONArray(index);PhotoPoint(point.getDouble(0).toFloat(),point.getDouble(1).toFloat()) },it.f("width"),it.f("opacity"),it.f("hardness"),it.getBoolean("erase"))
    }
    private fun warp(v:PhotoWarp)=JSONObject().put("aspect",v.imageAspect).put("corners",JSONArray(v.corners.map { JSONArray(listOf(it.x,it.y)) }))
    private fun strokeTransform(v:PhotoStrokeTransform)=JSONObject().put("bounds",region(v.bounds)).put("x",v.pose.x).put("y",v.pose.y)
        .put("scale",v.pose.scale).put("rotation",v.pose.rotation).put("warp",v.pose.warp?.let(::warp) ?: JSONObject.NULL)
    private fun readStrokeTransform(j:JSONObject?)=j?.let { PhotoStrokeTransform(readRegion(it.getJSONObject("bounds")),
        PhotoLayerPose(it.f("x"),it.f("y"),it.f("scale"),it.f("rotation"),readWarp(it.optionalObject("warp")))) }
    private fun readWarp(j:JSONObject?)=j?.let {
        val corners=it.getJSONArray("corners");require(corners.length()==4)
        PhotoWarp(List(4) { index -> val point=corners.getJSONArray(index);require(point.length()==2);PhotoPoint(point.getDouble(0).toFloat(),point.getDouble(1).toFloat()) },it.f("aspect"))
    }
    private fun maskTransform(v:PhotoMaskTransform)=JSONObject().put("x",v.x).put("y",v.y).put("scale",v.scale).put("rotation",v.rotation)
        .put("plane",v.plane?.let { JSONArray(it.values) } ?: JSONObject.NULL)
    private fun readMaskTransform(j:JSONObject?)=j?.let {
        val array=if(it.has("plane") && !it.isNull("plane"))it.getJSONArray("plane") else null
        val plane=array?.let { values -> require(values.length()==9);PhotoPlane(List(9) { index -> values.getDouble(index) }) }
        PhotoMaskTransform(it.f("x"),it.f("y"),it.f("scale"),it.f("rotation"),plane)
    }
    private fun JSONObject.optionalObject(key:String)=if(has(key) && !isNull(key))getJSONObject(key) else null
    private fun JSONObject.optionalFloat(key:String,fallback:Float)=if(has(key))f(key) else fallback
    private fun JSONObject.f(key:String)=getDouble(key).toFloat().also { require(it.isFinite()) }
    private fun <T> array(values:List<T>,encode:(T)->JSONObject)=JSONArray().apply { values.forEach { put(encode(it)) } }
    private fun <T> list(array:JSONArray,maximum:Int,decode:(JSONObject)->T):List<T> { require(array.length()<=maximum);return List(array.length()) { decode(array.getJSONObject(it)) } }
}










