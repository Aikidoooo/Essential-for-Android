package jp.essential.app.feature.fastedit

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.net.Uri
import androidx.activity.compose.setContent
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import jp.essential.app.MainActivity
import jp.essential.app.feature.files.FfmpegRunner
import jp.essential.app.feature.files.ReferencedFile
import jp.essential.app.feature.files.ReferencedMediaType
import jp.essential.app.ui.theme.EssentialTheme
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import java.io.File

class FilmFontIntegrationTest {
    @get:Rule val compose = createEmptyComposeRule()
    private val context = ApplicationProvider.getApplicationContext<Context>()

    private fun temporaryLibrary() = FilmFontLibraryStore(context, File(context.cacheDir, "film-font-test-${System.nanoTime()}"))

    private fun systemFonts(): List<File> = File("/system/fonts").listFiles().orEmpty()
        .filter { it.isFile && (it.name.endsWith(".ttf", true) || it.name.endsWith(".otf", true)) }
        .sortedBy { it.name }

    private fun distinctiveFont(): File? = systemFonts().firstOrNull { it.name.contains("Serif", true) }
        ?: systemFonts().firstOrNull { it.name.contains("Mono", true) }

    @Test fun importedFontsAreHashedStoredResolvedAndRejectInvalidFiles() = runBlocking<Unit> {
        val source = systemFonts().firstOrNull()
        assumeTrue("端末にフォントがありません", source != null)
        val root = File(context.cacheDir, "film-font-test-${System.nanoTime()}")
        val store = FilmFontLibraryStore(context, root)
        try {
            val entry = store.importFile(source!!, "見本フォント.ttf")
            assertEquals("見本フォント", entry.name)
            assertEquals(32, entry.id.length)
            assertEquals(entry.id, filmCustomFontId(entry.fontKey))
            assertNotNull("読み込んだ書体を解決できません", store.resolve(entry.fontKey))
            assertNull(store.resolve("custom:00000000000000000000000000000000"))
            assertTrue(store.entries().any { it.id == entry.id && it.name == "見本フォント" })
            val again = store.importFile(source, "別名.ttf")
            assertEquals("同じ内容は同じIDへ統合する", entry.id, again.id)
            assertEquals("既存の表示名を維持する", "見本フォント", again.name)
            assertNotNull(store.file(entry.id))

            val invalid = File(context.cacheDir, "film-font-invalid-${System.nanoTime()}.ttf")
            invalid.writeBytes(ByteArray(4096) { 0x41 })
            val failed = runCatching { store.importFile(invalid, "壊れたフォント.ttf") }.exceptionOrNull()
            assertTrue("壊れたフォントを拒否していません: $failed", failed is IllegalArgumentException)
            invalid.delete()
        } finally { root.deleteRecursively() }
    }

    @Test fun painterUsesTheImportedTypefaceInsteadOfTheFallbackFamily() = runBlocking<Unit> {
        val source = distinctiveFont()
        assumeTrue("比較できるセリフ／等幅フォントがありません", source != null)
        val root = File(context.cacheDir, "film-font-test-${System.nanoTime()}")
        val store = FilmFontLibraryStore(context, root)
        try {
            val entry = store.importFile(source!!, "比較用.ttf")
            fun inkBounds(font: String): IntArray {
                val bitmap = Bitmap.createBitmap(400, 200, Bitmap.Config.ARGB_8888)
                try {
                    val title = FilmTitle("Font", 0, 1000, x = .5f, y = .5f, size = .3f, color = Color.WHITE,
                        bold = false, font = font)
                    FilmTitlePainter { store.resolve(it) }.draw(Canvas(bitmap), 400, 200, listOf(title))
                    var left = bitmap.width; var top = bitmap.height; var right = 0; var bottom = 0
                    for (y in 0 until bitmap.height) for (x in 0 until bitmap.width) {
                        if (bitmap.getPixel(x, y) ushr 24 != 0) {
                            left = minOf(left, x); top = minOf(top, y); right = maxOf(right, x); bottom = maxOf(bottom, y)
                        }
                    }
                    return intArrayOf(left, top, right, bottom)
                } finally { bitmap.recycle() }
            }
            val custom = inkBounds(entry.fontKey)
            val fallback = inkBounds("sans-serif")
            assertTrue("読み込み書体が描画されていません", custom[2] > custom[0] && custom[3] > custom[1])
            assertFalse("標準書体と同じ描画結果です: ${custom.contentToString()}", custom.contentEquals(fallback))
        } finally { root.deleteRecursively() }
    }

    @Test fun projectSaveAndLoadKeepTheFontReference() = runBlocking<Unit> {
        val video = File(context.cacheDir, "film-font-project-${System.nanoTime()}.mp4")
        var saved: EditorProjectEntry? = null
        val fontId = "a".repeat(32)
        try {
            FfmpegRunner.execute(context, listOf("-f", "lavfi", "-i", "color=c=black:s=64x36:r=24", "-t", "1",
                "-c:v", "mpeg4", "-y", video.absolutePath))
            val media = ReferencedFile(Uri.fromFile(video), video.name, "video/mp4", ReferencedMediaType.Video,
                video.length(), 1000, 24f, 64, 36)
            val project = FilmProject(listOf(FilmClip(media)),
                titles = listOf(FilmTitle("書体", 0, 1000, font = "custom:$fontId")))
            saved = EditorProjectStore(context).saveFilm(project)
            val restored = EditorProjectStore(context).load(saved!!.id).film!!
            assertEquals("custom:$fontId", restored.titles.single().font)
            val bmp = Bitmap.createBitmap(160, 90, Bitmap.Config.ARGB_8888)
            try {
                // フォント未登録でも標準書体へ落ち、書き出しを失敗させない。
                FilmTitlePainter().draw(Canvas(bmp), 160, 90, restored.titles)
            } finally { bmp.recycle() }
        } finally {
            video.delete()
            saved?.let { File(context.filesDir, "fast-edit-projects/${it.id}").deleteRecursively() }
        }
    }

    @Test fun titleSheetListsAndAppliesTheImportedFontChip() {
        val fontId = "f".repeat(32)
        var titles by mutableStateOf(listOf(FilmTitle("A", 0, 3000)))
        val scenario = ActivityScenario.launch<MainActivity>(Intent(context, MainActivity::class.java))
        try {
            scenario.onActivity { activity -> activity.setContent { EssentialTheme(darkTheme = true) {
                FilmTitleSheet(titles, 3000, 0, { titles = it }, {}, {}, fonts = listOf(FilmFontEntry(fontId, "見本フォント")))
            } } }
            compose.onNodeWithTag("film-title-font-$fontId").performClick()
            compose.runOnIdle { assertEquals("custom:$fontId", titles.single().font) }
            compose.onNodeWithTag("film-title-import-font").assertExists()
        } finally { scenario.close() }
    }
}
