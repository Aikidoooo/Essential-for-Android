package jp.essential.app.design

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ImageDecoder
import android.graphics.Matrix
import android.graphics.SurfaceTexture
import android.graphics.drawable.AnimatedImageDrawable
import android.media.MediaMetadataRetriever
import android.media.MediaPlayer
import android.net.Uri
import android.os.Build
import android.view.Surface
import android.view.TextureView
import android.widget.ImageView
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.viewinterop.AndroidView
import androidx.exifinterface.media.ExifInterface
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.util.UUID

/** LV70 報酬で設定できるカスタム背景メディア種別。 */
internal enum class CustomBackgroundKind(val id: String, val label: String) {
    Image("image", "画像"),
    Gif("gif", "GIF"),
    Video("video", "動画"),
    ;

    companion object {
        fun fromId(id: String?): CustomBackgroundKind =
            entries.firstOrNull { it.id == id } ?: Image
    }
}

/** 保存済みカスタム背景メディア情報。 */
internal data class CustomBackgroundMedia(
    val path: String,
    val kind: CustomBackgroundKind,
)

/**
 * LV70 カスタム背景（画像 / GIF / 動画）をアプリ専用領域へ安全にコピー・永続化するストア。
 * 外部ストレージ権限に依存せず、置き換え時はコミット成功後に旧ファイルを削除する。
 */
internal class CustomAppBackgroundStore(context: Context) {
    private val appContext = context.applicationContext
    private val preferences = appContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    fun load(): CustomBackgroundMedia? {
        val path = preferences.getString(KEY_PATH, null) ?: return null
        if (!File(path).isFile) return null
        val kind = CustomBackgroundKind.fromId(preferences.getString(KEY_KIND, null))
        return CustomBackgroundMedia(path, kind)
    }

    /** ユーザー選択 URI をアプリ領域へコピーし、成功時に現在のカスタム背景として保存する。 */
    suspend fun importFromUri(uri: Uri): CustomBackgroundMedia? = withContext(Dispatchers.IO) {
        val mime = appContext.contentResolver.getType(uri)?.lowercase().orEmpty()
        val kind = resolveKind(mime, uri)
        val extension = when (kind) {
            CustomBackgroundKind.Video -> mime.substringAfter('/', "mp4").substringBefore(';').takeIf {
                it in setOf("mp4", "webm", "mov", "mkv", "m4v", "3gp")
            } ?: "mp4"
            CustomBackgroundKind.Gif -> "gif"
            CustomBackgroundKind.Image -> mime.substringAfter('/', "jpg").substringBefore(';').takeIf {
                it in setOf("jpg", "jpeg", "png", "webp")
            } ?: "jpg"
        }
        val directory = File(appContext.filesDir, DIR_NAME).apply { mkdirs() }
        val destination = File(directory, "bg_${UUID.randomUUID()}.$extension")
        val temporary = File(directory, "${destination.name}.part")
        return@withContext runCatching {
            var copied = 0L
            appContext.contentResolver.openInputStream(uri)?.use { input ->
                temporary.outputStream().use { output ->
                    val buffer = ByteArray(64 * 1024)
                    while (true) {
                        val read = input.read(buffer)
                        if (read < 0) break
                        copied += read
                        require(copied <= MAX_FILE_BYTES) { "ファイルサイズが大きすぎます（上限 200 MB）" }
                        output.write(buffer, 0, read)
                    }
                }
            } ?: error("選択したファイルを開けませんでした")
            require(copied > 0L) { "空のファイルです" }
            val verifiedKind = if (kind == CustomBackgroundKind.Image && isGifHeader(temporary)) {
                CustomBackgroundKind.Gif
            } else {
                kind
            }
            check(temporary.renameTo(destination)) { "ファイルを保存できませんでした" }
            val previousPath = preferences.getString(KEY_PATH, null)
            val saved = preferences.edit()
                .putString(KEY_PATH, destination.absolutePath)
                .putString(KEY_KIND, verifiedKind.id)
                .commit()
            check(saved) { "背景設定を保存できませんでした" }
            if (previousPath != null && previousPath != destination.absolutePath) {
                File(previousPath).delete()
            }
            CustomBackgroundMedia(destination.absolutePath, verifiedKind)
        }.getOrElse {
            temporary.delete()
            destination.delete()
            null
        }
    }

    /** 保存済みカスタム背景を削除し、設定をリセットする。 */
    fun clear() {
        val previous = preferences.getString(KEY_PATH, null)
        if (preferences.edit().remove(KEY_PATH).remove(KEY_KIND).commit()) {
            previous?.let { File(it).delete() }
        }
    }

    private fun resolveKind(mime: String, uri: Uri): CustomBackgroundKind {
        if (mime.startsWith("video/")) return CustomBackgroundKind.Video
        if (mime == "image/gif") return CustomBackgroundKind.Gif
        val lower = uri.toString().lowercase()
        return when {
            lower.endsWith(".gif") -> CustomBackgroundKind.Gif
            lower.endsWith(".mp4") || lower.endsWith(".webm") || lower.endsWith(".mov") || lower.endsWith(".mkv") ->
                CustomBackgroundKind.Video
            else -> CustomBackgroundKind.Image
        }
    }

    private fun isGifHeader(file: File): Boolean = runCatching {
        file.inputStream().use { input ->
            val header = ByteArray(6)
            val read = input.read(header)
            read == 6 && String(header, Charsets.US_ASCII).let { it == "GIF87a" || it == "GIF89a" }
        }
    }.getOrDefault(false)

    private companion object {
        const val PREFS_NAME = "appearance"
        const val KEY_PATH = "custom_bg_path"
        const val KEY_KIND = "custom_bg_kind"
        const val DIR_NAME = "custom_bg"
        const val MAX_FILE_BYTES = 200L * 1024L * 1024L
    }
}

/** LV70 カスタム背景（画像 / GIF / 無音ループ動画）を全画面に描画する。 */
@Composable
internal fun CustomMediaBackdrop(
    media: CustomBackgroundMedia,
    motionEnabled: Boolean,
    dark: Boolean,
    modifier: Modifier = Modifier,
) {
    Box(modifier = modifier.fillMaxSize()) {
        when (media.kind) {
            CustomBackgroundKind.Image -> StaticBackgroundImage(media.path, Modifier.fillMaxSize())
            CustomBackgroundKind.Gif -> AnimatedGifBackground(media.path, motionEnabled, Modifier.fillMaxSize())
            CustomBackgroundKind.Video -> LoopingVideoBackground(media.path, motionEnabled, Modifier.fillMaxSize())
        }
        // 文字・ガラスカードの視認性を保つ控えめなベールを重ねる。
        val scrim = if (dark) Color.Black.copy(alpha = 0.34f) else Color.White.copy(alpha = 0.16f)
        Box(Modifier.fillMaxSize().background(scrim))
    }
}

/** 設定画面のプレビュー枠向けに静止フレーム（動画は先頭フレーム）を描画する。 */
@Composable
internal fun CustomMediaPreview(
    media: CustomBackgroundMedia,
    modifier: Modifier = Modifier,
) {
    when (media.kind) {
        CustomBackgroundKind.Image -> StaticBackgroundImage(media.path, modifier)
        CustomBackgroundKind.Gif -> AnimatedGifBackground(media.path, motionEnabled = true, modifier = modifier)
        CustomBackgroundKind.Video -> VideoThumbnailImage(media.path, modifier)
    }
}

@Composable
private fun StaticBackgroundImage(path: String, modifier: Modifier) {
    val bitmap by produceState<Bitmap?>(null, path) {
        value = withContext(Dispatchers.IO) { decodeOrientedBitmap(path, maxDimension = 1920) }
    }
    bitmap?.let {
        Image(
            bitmap = it.asImageBitmap(),
            contentDescription = null,
            modifier = modifier,
            contentScale = ContentScale.Crop,
        )
    } ?: Box(modifier.background(Color(0xFF14161D)))
}

@Composable
private fun VideoThumbnailImage(path: String, modifier: Modifier) {
    val bitmap by produceState<Bitmap?>(null, path) {
        value = withContext(Dispatchers.IO) {
            val retriever = MediaMetadataRetriever()
            try {
                retriever.setDataSource(path)
                retriever.getFrameAtTime(0L, MediaMetadataRetriever.OPTION_CLOSEST_SYNC)
            } catch (_: Exception) {
                null
            } finally {
                runCatching { retriever.release() }
            }
        }
    }
    bitmap?.let {
        Image(
            bitmap = it.asImageBitmap(),
            contentDescription = null,
            modifier = modifier,
            contentScale = ContentScale.Crop,
        )
    } ?: Box(modifier.background(Color(0xFF14161D)))
}

@Composable
private fun AnimatedGifBackground(
    path: String,
    motionEnabled: Boolean,
    modifier: Modifier,
) {
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
        val drawable by produceState<AnimatedImageDrawable?>(null, path) {
            value = withContext(Dispatchers.IO) {
                runCatching {
                    val file = File(path)
                    if (!file.isFile) return@runCatching null
                    val source = ImageDecoder.createSource(file)
                    val decoded = ImageDecoder.decodeDrawable(source)
                    decoded as? AnimatedImageDrawable
                }.getOrNull()
            }
        }
        DisposableEffect(drawable) {
            onDispose { runCatching { drawable?.stop() } }
        }
        if (drawable != null) {
            AndroidView(
                modifier = modifier,
                factory = { ctx ->
                    ImageView(ctx).apply {
                        scaleType = ImageView.ScaleType.CENTER_CROP
                        setImageDrawable(drawable)
                        if (motionEnabled) drawable?.start()
                    }
                },
                update = { view ->
                    if (view.drawable !== drawable) view.setImageDrawable(drawable)
                    if (motionEnabled) {
                        if (drawable?.isRunning != true) runCatching { drawable?.start() }
                    } else {
                        if (drawable?.isRunning == true) runCatching { drawable?.stop() }
                    }
                },
            )
            return
        }
    }
    StaticBackgroundImage(path, modifier)
}

@Composable
private fun LoopingVideoBackground(
    path: String,
    motionEnabled: Boolean,
    modifier: Modifier,
) {
    val currentMotionEnabled by rememberUpdatedState(motionEnabled)
    var playerRef by remember(path) { mutableStateOf<MediaPlayer?>(null) }
    var surfaceRef by remember(path) { mutableStateOf<Surface?>(null) }

    DisposableEffect(path) {
        onDispose {
            val player = playerRef
            playerRef = null
            if (player != null) {
                runCatching { if (player.isPlaying) player.stop() }
                runCatching { player.release() }
            }
            surfaceRef?.release()
            surfaceRef = null
        }
    }

    AndroidView(
        modifier = modifier,
        factory = { ctx ->
            val textureView = TextureView(ctx)
            textureView.apply {
                isOpaque = false
                surfaceTextureListener = object : TextureView.SurfaceTextureListener {
                    override fun onSurfaceTextureAvailable(texture: SurfaceTexture, width: Int, height: Int) {
                        runCatching {
                            val surface = Surface(texture)
                            surfaceRef?.release()
                            surfaceRef = surface
                            val player = MediaPlayer().apply {
                                setSurface(surface)
                                setDataSource(path)
                                isLooping = true
                                setVolume(0f, 0f)
                                setOnVideoSizeChangedListener { mp, videoWidth, videoHeight ->
                                    if (videoWidth > 0 && videoHeight > 0 && textureView.width > 0 && textureView.height > 0) {
                                        textureView.setTransform(
                                            buildCenterCropMatrix(
                                                textureView.width.toFloat(),
                                                textureView.height.toFloat(),
                                                videoWidth.toFloat(),
                                                videoHeight.toFloat(),
                                            ),
                                        )
                                    }
                                    if (currentMotionEnabled && !mp.isPlaying) runCatching { mp.start() }
                                }
                                setOnPreparedListener { mp ->
                                    if (currentMotionEnabled) runCatching { mp.start() }
                                }
                                prepareAsync()
                            }
                            playerRef = player
                        }
                    }

                    override fun onSurfaceTextureSizeChanged(texture: SurfaceTexture, width: Int, height: Int) {
                        val mp = playerRef ?: return
                        if (mp.videoWidth > 0 && mp.videoHeight > 0 && width > 0 && height > 0) {
                            setTransform(
                                buildCenterCropMatrix(
                                    width.toFloat(),
                                    height.toFloat(),
                                    mp.videoWidth.toFloat(),
                                    mp.videoHeight.toFloat(),
                                ),
                            )
                        }
                    }

                    override fun onSurfaceTextureDestroyed(texture: SurfaceTexture): Boolean {
                        val player = playerRef
                        playerRef = null
                        if (player != null) {
                            runCatching { if (player.isPlaying) player.stop() }
                            runCatching { player.release() }
                        }
                        surfaceRef?.release()
                        surfaceRef = null
                        return true
                    }

                    override fun onSurfaceTextureUpdated(texture: SurfaceTexture) = Unit
                }
            }
        },
        update = {
            val player = playerRef ?: return@AndroidView
            runCatching {
                if (currentMotionEnabled) {
                    if (!player.isPlaying) player.start()
                } else {
                    if (player.isPlaying) player.pause()
                }
            }
        },
    )
}

/** 動画を画面全体へ歪みなくフィット（CENTER_CROP）させる変換行列を作成する。 */
internal fun buildCenterCropMatrix(
    viewWidth: Float,
    viewHeight: Float,
    videoWidth: Float,
    videoHeight: Float,
): Matrix {
    val ratioX = videoWidth / viewWidth
    val ratioY = videoHeight / viewHeight
    val minRatio = minOf(ratioX, ratioY)
    val scaledX = ratioX / minRatio
    val scaledY = ratioY / minRatio
    return Matrix().apply {
        setScale(scaledX, scaledY, viewWidth * 0.5f, viewHeight * 0.5f)
    }
}

private fun decodeOrientedBitmap(path: String, maxDimension: Int): Bitmap? = runCatching {
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeFile(path, bounds)
    if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return@runCatching null
    var sample = 1
    while (bounds.outWidth / sample > maxDimension * 2 || bounds.outHeight / sample > maxDimension * 2) {
        sample *= 2
    }
    val raw = BitmapFactory.decodeFile(path, BitmapFactory.Options().apply { inSampleSize = sample })
        ?: return@runCatching null
    val orientation = runCatching {
        ExifInterface(path).getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL)
    }.getOrDefault(ExifInterface.ORIENTATION_NORMAL)
    val matrix = Matrix().apply {
        when (orientation) {
            ExifInterface.ORIENTATION_ROTATE_90 -> postRotate(90f)
            ExifInterface.ORIENTATION_ROTATE_180 -> postRotate(180f)
            ExifInterface.ORIENTATION_ROTATE_270 -> postRotate(270f)
            ExifInterface.ORIENTATION_FLIP_HORIZONTAL -> postScale(-1f, 1f)
            ExifInterface.ORIENTATION_FLIP_VERTICAL -> postScale(1f, -1f)
        }
    }
    if (matrix.isIdentity) raw else Bitmap.createBitmap(raw, 0, 0, raw.width, raw.height, matrix, true).also {
        if (it !== raw) raw.recycle()
    }
}.getOrNull()
