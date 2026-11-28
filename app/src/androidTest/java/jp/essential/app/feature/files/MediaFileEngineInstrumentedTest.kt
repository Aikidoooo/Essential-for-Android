package jp.essential.app.feature.files

import android.content.ContentUris
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.net.Uri
import android.os.Build
import android.os.ParcelFileDescriptor
import android.os.SystemClock
import android.provider.MediaStore
import android.util.Log
import androidx.activity.compose.setContent
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import java.io.FileOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.sin
import jp.essential.app.MainActivity
import jp.essential.app.core.EssentialCore
import jp.essential.app.ui.theme.EssentialTheme
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class MediaFileEngineInstrumentedTest {
    @get:Rule
    val compose = createEmptyComposeRule()
    @Test
    fun ffmpegで音声を切り取り保存できる() = runBlocking {
        assumeTrue(Build.SUPPORTED_ABIS.firstOrNull() in setOf("arm64-v8a", "x86_64"))
        val context = ApplicationProvider.getApplicationContext<Context>()
        val source = File(context.cacheDir, "engine-test.wav")
        writeTestWave(source)
        val engine = MediaFileEngine(context)
        val referenced = ReferencedFile(
            uri = Uri.fromFile(source),
            name = source.name,
            mimeType = "audio/wav",
            type = ReferencedMediaType.Audio,
            sizeBytes = source.length(),
            durationMillis = 1_000L,
        )

        val savedName = engine.trimAudio(referenced, 100L, 700L)

        assertTrue(savedName.endsWith(".wav"))
        source.delete()
        Unit
    }

    @Test
    fun 動画からフレームとmp3とgifを生成できる() = runBlocking {
        assumeTrue(Build.SUPPORTED_ABIS.firstOrNull() in setOf("arm64-v8a", "x86_64"))
        val context = ApplicationProvider.getApplicationContext<Context>()
        val source = File(context.cacheDir, "engine-video-test.mp4")
        FfmpegRunner.execute(
            context,
            listOf(
                "-f", "lavfi", "-i", "color=c=orange:s=320x180:r=30",
                "-f", "lavfi", "-i", "sine=frequency=440:sample_rate=44100",
                "-t", "1", "-c:v", "mpeg4", "-c:a", "aac", "-shortest", "-y", source.absolutePath,
            ),
        )
        val referenced = ReferencedFile(
            uri = Uri.fromFile(source),
            name = source.name,
            mimeType = "video/mp4",
            type = ReferencedMediaType.Video,
            sizeBytes = source.length(),
            durationMillis = 1_000L,
            frameRate = 30f,
        )
        val engine = MediaFileEngine(context)

        val frame = engine.extractFrame(referenced, 500L)
        val mp3 = engine.convertVideoToMp3(referenced)
        val gif = engine.makeGif(referenced, GifPreset.Compact)

        assertTrue(frame.endsWith(".png"))
        assertTrue(mp3.endsWith(".mp3"))
        assertTrue(gif.endsWith(".gif"))
        source.delete()
        Unit
    }

    @Test
    fun aiで画像の背景を透明化できる() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val source = File(context.cacheDir, "segmentation-test.png")
        val bitmap = Bitmap.createBitmap(512, 512, Bitmap.Config.ARGB_8888)
        Canvas(bitmap).apply {
            drawColor(Color.WHITE)
            drawCircle(256f, 240f, 150f, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.rgb(255, 120, 30) })
            drawRect(180f, 330f, 332f, 480f, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.rgb(70, 70, 75) })
        }
        FileOutputStream(source).use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
        bitmap.recycle()
        val referenced = ReferencedFile(
            uri = Uri.fromFile(source),
            name = source.name,
            mimeType = "image/png",
            type = ReferencedMediaType.Image,
            sizeBytes = source.length(),
        )

        val savedName = MediaFileEngine(context).removeBackground(referenced)

        assertTrue(savedName.endsWith(".png"))
        source.delete()
        Unit
    }

    @Test
    fun 動画を目標サイズへ圧縮できる() = runBlocking {
        assumeTrue(Build.SUPPORTED_ABIS.firstOrNull() in setOf("arm64-v8a", "x86_64"))
        val context = ApplicationProvider.getApplicationContext<Context>()
        val source = File(context.cacheDir, "compression-test.mp4")
        FfmpegRunner.execute(
            context,
            listOf(
                "-f", "lavfi", "-i", "testsrc2=size=640x360:rate=30",
                "-f", "lavfi", "-i", "sine=frequency=440:sample_rate=44100",
                "-t", "4", "-c:v", "mpeg4", "-b:v", "8M", "-c:a", "aac", "-y", source.absolutePath,
            ),
        )
        assertTrue(source.length() > 1024L * 1024L)
        val referenced = ReferencedFile(
            uri = Uri.fromFile(source),
            name = source.name,
            mimeType = "video/mp4",
            type = ReferencedMediaType.Video,
            sizeBytes = source.length(),
            durationMillis = 4_000L,
            frameRate = 30f,
        )

        val savedName = MediaFileEngine(context).compress(referenced, 1)

        val savedSize = context.contentResolver.query(
            MediaStore.Downloads.EXTERNAL_CONTENT_URI,
            arrayOf(MediaStore.MediaColumns.SIZE),
            "${MediaStore.MediaColumns.DISPLAY_NAME}=?",
            arrayOf(savedName),
            null,
        )?.use { cursor -> if (cursor.moveToFirst()) cursor.getLong(0) else 0L } ?: 0L
        assertTrue(savedSize in 1..(1024L * 1024L))
        source.delete()
        Unit
    }

    @Test
    fun 動画拡張子をmp4とmovとmkv間で変換しドルビービジョン解除も実行できる() = runBlocking {
        assumeTrue(Build.SUPPORTED_ABIS.firstOrNull() in setOf("arm64-v8a", "x86_64"))
        val context = ApplicationProvider.getApplicationContext<Context>()
        val source = File(context.cacheDir, "container-source.mp4")
        FfmpegRunner.execute(
            context,
            listOf(
                "-f", "lavfi", "-i", "color=c=dodgerblue:s=320x180:r=30",
                "-f", "lavfi", "-i", "sine=frequency=440:sample_rate=44100",
                "-t", "1", "-c:v", "mpeg4", "-c:a", "aac", "-shortest", "-y", source.absolutePath,
            ),
        )
        val engine = MediaFileEngine(context)
        val mp4Ref = ReferencedFile(
            uri = Uri.fromFile(source),
            name = source.name,
            mimeType = "video/mp4",
            type = ReferencedMediaType.Video,
            sizeBytes = source.length(),
            durationMillis = 1_000L,
            frameRate = 30f,
            widthPixels = 320,
            heightPixels = 180,
        )

        val movName = engine.convertVideoExtension(mp4Ref, VideoContainerFormat.MOV)
        assertTrue(movName.endsWith(".mov"))
        val movUri = findDownloadUri(context, movName)
        val inspectedMov = engine.inspect(movUri)
        assertTrue(inspectedMov.type == ReferencedMediaType.Video)

        val mkvName = engine.convertVideoExtension(inspectedMov, VideoContainerFormat.MKV)
        assertTrue(mkvName.endsWith(".mkv"))
        val mkvUri = findDownloadUri(context, mkvName)
        val inspectedMkv = engine.inspect(mkvUri)
        assertTrue(inspectedMkv.type == ReferencedMediaType.Video)

        val backToMp4 = engine.convertVideoExtension(inspectedMkv, VideoContainerFormat.MP4)
        assertTrue(backToMp4.endsWith(".mp4"))

        val mp3FromExt = engine.convertVideoExtension(mp4Ref, VideoContainerFormat.MP3)
        assertTrue(mp3FromExt.endsWith(".mp3"))
        val m4aFromExt = engine.convertVideoExtension(mp4Ref, VideoContainerFormat.M4A)
        assertTrue(m4aFromExt.endsWith(".m4a"))
        val wavFromExt = engine.convertVideoExtension(mp4Ref, VideoContainerFormat.WAV)
        assertTrue(wavFromExt.endsWith(".wav"))
        val webmFromExt = engine.convertVideoExtension(mp4Ref, VideoContainerFormat.WEBM)
        assertTrue(webmFromExt.endsWith(".webm"))

        // Dolby Vision メタ（dvcCボックス）を含む仮想入力を作って検出・標準変換を検証する。
        val dvSource = File(context.cacheDir, "dolby-sample.mp4")
        val baseBytes = source.readBytes()
        val dvMarker = byteArrayOf(0, 0, 0, 12) + "dvcC".toByteArray() + byteArrayOf(1, 0, 5, 0)
        dvSource.writeBytes(baseBytes + dvMarker)
        val inspectedDv = engine.inspect(Uri.fromFile(dvSource))
        assertTrue("dvcCを含む動画でDolby Visionが検出されること", inspectedDv.isDolbyVision)

        val sdrName = engine.convertDolbyVisionToStandard(inspectedDv, VideoContainerFormat.MP4)
        assertTrue(sdrName.endsWith(".mp4"))
        val sdrUri = findDownloadUri(context, sdrName)
        val inspectedSdr = engine.inspect(sdrUri)
        assertFalse("変換後の標準動画ではDolby Visionが解除されていること", inspectedSdr.isDolbyVision)

        source.delete()
        dvSource.delete()
        deleteDownload(context, movUri)
        deleteDownload(context, mkvUri)
        deleteDownload(context, findDownloadUri(context, backToMp4))
        deleteDownload(context, findDownloadUri(context, mp3FromExt))
        deleteDownload(context, findDownloadUri(context, m4aFromExt))
        deleteDownload(context, findDownloadUri(context, wavFromExt))
        deleteDownload(context, findDownloadUri(context, webmFromExt))
        deleteDownload(context, sdrUri)
    }

    @Test
    fun fileReferenceScreenShowsVideoExtensionAndDolbyVisionTools() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val source = File(context.cacheDir, "ui-sample-dv.mp4")
        FfmpegRunner.execute(
            context,
            listOf(
                "-f", "lavfi", "-i", "color=c=teal:s=320x180:r=30",
                "-t", "1", "-c:v", "mpeg4", "-y", source.absolutePath,
            ),
        )
        val dvRef = ReferencedFile(
            uri = Uri.fromFile(source),
            name = source.name,
            mimeType = "video/mp4",
            type = ReferencedMediaType.Video,
            sizeBytes = source.length(),
            durationMillis = 1_000L,
            frameRate = 30f,
            widthPixels = 320,
            heightPixels = 180,
            videoCodec = "HEVC",
            isDolbyVision = true,
            colorFormatLabel = "Dolby Vision",
        )
        val scenario = ActivityScenario.launch<MainActivity>(Intent(context, MainActivity::class.java))
        try {
            scenario.onActivity { activity ->
                activity.setContent {
                    EssentialTheme(darkTheme = true) {
                        FileReferenceScreen(initialFile = dvRef, onBack = {})
                    }
                }
            }
            compose.waitUntil(8_000) {
                runCatching { compose.onAllNodesWithText(source.name).fetchSemanticsNodes().isNotEmpty() }.getOrDefault(false)
            }
            // 「動画・...」のメタ情報がトッププレビューへ統合され、「別のファイルを参照」と3枚目カードが消えていること。
            compose.onNodeWithTag("media-preview-summary").assertIsDisplayed()
            compose.onAllNodesWithText("別のファイルを参照").assertCountEquals(0)

            // スライダー横の数字入力とチェック保存を確認する。
            compose.onNodeWithTag("file-tool-compress").performClick()
            compose.waitForIdle()
            compose.onNodeWithTag("file-compress-number-input").assertIsDisplayed()

            compose.onNodeWithTag("file-reference-list").performScrollToNode(hasTestTag("file-tool-video-extension"))
            compose.onNodeWithText("拡張子を変更").assertIsDisplayed()
            // 初期状態（未チェック）では詳細が隠れていること。
            compose.onAllNodesWithText(".mkv").assertCountEquals(0)
            // MP3変換は拡張子変更へ統合されたため独立項目が存在しないこと。
            compose.onAllNodesWithText("MP3変換").assertCountEquals(0)

            // 「拡張子を変更」と「Dolby Vision 変換」にチェックを入れると、下に詳細が展開され 7 拡張子が出ること。
            compose.onNodeWithTag("file-tool-video-extension").performClick()
            compose.waitForIdle()
            listOf(".mp4", ".mov", ".mkv", ".WebM", ".mp3", ".m4a", ".wav").forEach { ext ->
                compose.onNodeWithText(ext).assertExists()
            }

            compose.onNodeWithTag("file-reference-list").performScrollToNode(hasTestTag("file-tool-dolby-vision"))
            compose.onNodeWithTag("file-tool-dolby-vision").performClick()
            compose.waitForIdle()
            compose.onNodeWithText("Dolby Vision 検出").assertIsDisplayed()

            // 「ボーカル・楽器ミキサー」を選択すると他項目が無効（ただしチェック維持）になり、外すと復元すること。
            compose.onNodeWithTag("file-reference-list").performScrollToNode(hasTestTag("file-tool-audio-mixer"))
            compose.onNodeWithTag("file-tool-audio-mixer").performClick()
            compose.waitForIdle()
            compose.onNodeWithTag("file-reference-list").performScrollToNode(hasTestTag("file-tool-compress"))
            compose.onNodeWithTag("file-tool-compress").assertIsNotEnabled()
            compose.onNodeWithTag("file-tool-compress").assertIsOn()

            compose.onNodeWithTag("file-reference-list").performScrollToNode(hasTestTag("file-tool-audio-mixer"))
            compose.onNodeWithTag("file-tool-audio-mixer").performClick()
            compose.waitForIdle()
            compose.onNodeWithTag("file-reference-list").performScrollToNode(hasTestTag("file-tool-compress"))
            compose.onNodeWithTag("file-tool-compress").assertIsEnabled()
            compose.onNodeWithTag("file-tool-compress").assertIsOn()

            compose.onNodeWithTag("file-reference-list").performScrollToNode(hasTestTag("file-execute-batch"))
            compose.onNodeWithText("実行（3件）").assertIsDisplayed()
            compose.waitForIdle()
            val shot = InstrumentationRegistry.getInstrumentation().uiAutomation.takeScreenshot()
            try {
                File(context.getExternalFilesDir(null), "file-reference-video-tools.png").outputStream().use {
                    shot.compress(Bitmap.CompressFormat.PNG, 100, it)
                }
            } finally {
                shot.recycle()
            }
            val listBounds = compose.onNodeWithTag("file-reference-list").fetchSemanticsNode().boundsInRoot
            val scrolledHeaderBounds = compose.onNodeWithTag("fixed-feature-header").fetchSemanticsNode().boundsInRoot
            assertTrue(
                "スクロール後も固定ヘッダーが時計領域と重ならないこと (headerTop=${scrolledHeaderBounds.top}, listTop=${listBounds.top})",
                scrolledHeaderBounds.top > 100f,
            )

            // 動画ファイルからも「音声切り取り」を選択し、Filmstrip Timeline 編集画面へ遷移できること。
            compose.onNodeWithTag("file-reference-list").performScrollToNode(hasTestTag("file-tool-audio-trim"))
            compose.onNodeWithTag("file-tool-audio-trim").performClick()
            compose.waitForIdle()
            compose.onNodeWithTag("file-reference-list").performScrollToNode(hasTestTag("file-open-audio-trim"))
            compose.onNodeWithTag("file-open-audio-trim").performClick()
            compose.onNodeWithTag("media-editor").assertIsDisplayed()
            compose.onNodeWithText("Filmstrip Timeline").assertIsDisplayed()
            compose.onNodeWithTag("trim-start-number-input").assertIsDisplayed()
            compose.onNodeWithTag("trim-end-number-input").assertIsDisplayed()
            compose.onNodeWithTag("media-position-number-input").assertIsDisplayed()
        } finally {
            scenario.close()
            source.delete()
        }
    }

    @Test
    fun rustとkotlin高速化パスが低オーバーヘッドで正確に動作する() = runBlocking {
        assumeTrue(Build.SUPPORTED_ABIS.firstOrNull() in setOf("arm64-v8a", "x86_64"))
        assertTrue("libessential_core.so must be loaded", EssentialCore.isAvailable)
        assertTrue("EssentialCore version >= 2 required", EssentialCore.version() >= 2)

        val context = ApplicationProvider.getApplicationContext<Context>()
        val mp4 = File(context.cacheDir, "rust-bench-${System.nanoTime()}.mp4")
        val wav = File(context.cacheDir, "rust-bench-${System.nanoTime()}.wav")
        val wav2 = File(context.cacheDir, "rust-bench-acmp-${System.nanoTime()}.wav")
        val png = File(context.cacheDir, "rust-bench-${System.nanoTime()}.png")
        try {
            FfmpegRunner.execute(
                context,
                listOf(
                    "-f", "lavfi", "-i", "color=c=blue:s=320x180:r=24",
                    "-f", "lavfi", "-i", "sine=frequency=440:sample_rate=44100",
                    "-t", "1", "-c:v", "mpeg4", "-c:a", "aac", "-shortest", "-y", mp4.absolutePath,
                ),
            )
            writeTestWave(wav)
            writeTestWave(wav2)
            val w = 1600
            val h = 1200
            val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
            val row = IntArray(w)
            for (y in 0 until h) {
                for (x in 0 until w) {
                    val v = ((x * 73856093 xor y * 19349663) ushr 8)
                    row[x] = Color.rgb((v ushr 16) and 0xFF, (v ushr 8) and 0xFF, v and 0xFF)
                }
                bmp.setPixels(row, 0, w, 0, y, w, 1)
            }
            FileOutputStream(png).use { out -> bmp.compress(Bitmap.CompressFormat.PNG, 100, out) }
            bmp.recycle()
            assertTrue("Test PNG should exceed 1 MiB to exercise compressImage", png.length() > 1_048_576L)

            // 1. Rust コンテナ検査の精度・速度計測
            val inspectStartNs = SystemClock.elapsedRealtimeNanos()
            val probe = ParcelFileDescriptor.open(mp4, ParcelFileDescriptor.MODE_READ_ONLY).use { pfd ->
                EssentialCore.inspectContainer(pfd)
            }
            val inspectMs = (SystemClock.elapsedRealtimeNanos() - inspectStartNs) / 1_000_000.0
            assertNotNull("MP4 probe should succeed via Rust", probe)
            assertEquals("video", probe!!.mediaType)
            assertEquals(320, probe.width)
            assertEquals(180, probe.height)
            assertFalse(probe.isDolbyVision)

            // 2. Rust WAV 波形抽出・MediaEditEngine 波形抽出
            val editEngine = MediaEditEngine(context)
            val wavRef = ReferencedFile(
                uri = Uri.fromFile(wav),
                name = wav.name,
                mimeType = "audio/wav",
                type = ReferencedMediaType.Audio,
                sizeBytes = wav.length(),
                durationMillis = 1_000L,
            )
            val waveStartNs = SystemClock.elapsedRealtimeNanos()
            val peaks = editEngine.waveform(wavRef)
            val waveMs = (SystemClock.elapsedRealtimeNanos() - waveStartNs) / 1_000_000.0
            assertEquals(180, peaks.size)
            assertTrue("Waveform peak should be non-zero", peaks.maxOrNull() ?: 0f > 0.05f)

            // 3. Rust WAV 切り出し + 2本ミックス 1パス出力
            val engine = MediaFileEngine(context)
            val trimStartNs = SystemClock.elapsedRealtimeNanos()
            val trimmedName = engine.trimAudio(wavRef, 150L, 650L)
            val trimMs = (SystemClock.elapsedRealtimeNanos() - trimStartNs) / 1_000_000.0
            assertTrue(trimmedName.endsWith(".wav"))

            val outVocals = File(context.cacheDir, "out-vocals-${System.nanoTime()}.wav")
            val outAcmp = File(context.cacheDir, "out-acmp-${System.nanoTime()}.wav")
            val outMix = File(context.cacheDir, "out-mix-${System.nanoTime()}.wav")
            val mixStartNs = SystemClock.elapsedRealtimeNanos()
            val mixed = EssentialCore.mixTwoWavStems(
                wav.absolutePath,
                wav2.absolutePath,
                outVocals.absolutePath,
                outAcmp.absolutePath,
                outMix.absolutePath,
                0.8f,
                0.6f,
            )
            val mixMs = (SystemClock.elapsedRealtimeNanos() - mixStartNs) / 1_000_000.0
            assertTrue("1-pass Rust stem mix should succeed", mixed)
            assertTrue(outMix.length() > 44L)
            outVocals.delete(); outAcmp.delete(); outMix.delete()

            // 4. Kotlin Bitmap メモリ内圧縮
            val imgRef = ReferencedFile(
                uri = Uri.fromFile(png),
                name = png.name,
                mimeType = "image/png",
                type = ReferencedMediaType.Image,
                sizeBytes = png.length(),
                widthPixels = 1600,
                heightPixels = 1200,
            )
            val compressStartNs = SystemClock.elapsedRealtimeNanos()
            val compressedName = engine.compress(imgRef, 1)
            val compressMs = (SystemClock.elapsedRealtimeNanos() - compressStartNs) / 1_000_000.0
            assertTrue(compressedName.endsWith(".jpg"))

            Log.i(
                "FileRefPerf",
                "inspectMs=${"%.2f".format(inspectMs)} waveMs=${"%.2f".format(waveMs)} trimMs=${"%.2f".format(trimMs)} mixMs=${"%.2f".format(mixMs)} compressMs=${"%.2f".format(compressMs)}",
            )
        } finally {
            mp4.delete(); wav.delete(); wav2.delete(); png.delete()
        }
        Unit
    }

    private fun findDownloadUri(context: Context, displayName: String): Uri {
        val id = context.contentResolver.query(
            MediaStore.Downloads.EXTERNAL_CONTENT_URI,
            arrayOf(MediaStore.MediaColumns._ID),
            "${MediaStore.MediaColumns.DISPLAY_NAME}=?",
            arrayOf(displayName),
            "${MediaStore.MediaColumns.DATE_ADDED} DESC",
        )?.use { cursor -> if (cursor.moveToFirst()) cursor.getLong(0) else null }
        return ContentUris.withAppendedId(MediaStore.Downloads.EXTERNAL_CONTENT_URI, requireNotNull(id))
    }

    private fun deleteDownload(context: Context, uri: Uri) {
        runCatching { context.contentResolver.delete(uri, null, null) }
    }

    private fun writeTestWave(file: File) {
        val sampleRate = 8_000
        val sampleCount = sampleRate
        val dataSize = sampleCount * 2
        val header = ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN).apply {
            put("RIFF".toByteArray())
            putInt(36 + dataSize)
            put("WAVEfmt ".toByteArray())
            putInt(16)
            putShort(1)
            putShort(1)
            putInt(sampleRate)
            putInt(sampleRate * 2)
            putShort(2)
            putShort(16)
            put("data".toByteArray())
            putInt(dataSize)
        }.array()
        FileOutputStream(file).use { output ->
            output.write(header)
            repeat(sampleCount) { index ->
                val sample = (sin(index * 2.0 * Math.PI * 440.0 / sampleRate) * Short.MAX_VALUE * 0.2).toInt().toShort()
                output.write(sample.toInt() and 0xff)
                output.write((sample.toInt() shr 8) and 0xff)
            }
        }
    }
}
