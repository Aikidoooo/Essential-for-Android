package jp.essential.app.feature.fastedit

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMetadataRetriever
import android.net.Uri
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import jp.essential.app.MainActivity
import jp.essential.app.feature.files.*
import jp.essential.app.ui.theme.EssentialTheme
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import java.io.File
import kotlin.math.abs

class FilmExportSettingsTest {
    @get:Rule val compose=createEmptyComposeRule()
    private val context=ApplicationProvider.getApplicationContext<Context>()
    private fun source(filter: String = "testsrc2=s=160x90:r=60"):Pair<File,ReferencedFile> {
        val file=File(context.cacheDir,"export-source-${System.nanoTime()}.mp4")
        FfmpegRunner.execute(context,listOf("-f","lavfi","-i",filter,"-t","0.6","-c:v","mpeg4","-q:v","2","-an","-y",file.absolutePath))
        return file to ReferencedFile(Uri.fromFile(file),file.name,"video/mp4",ReferencedMediaType.Video,file.length(),600,60f,160,90)
    }

    @Test fun defaultVideoExportDoesNotAddAWatermark() = runBlocking<Unit> {
        // 再圧縮で大きな誤差を生みにくく、端の切り詰めや黒塗りも画素で分かる静止グラデーション。
        val (input, file) = source(
            "nullsrc=s=160x90:r=60,geq=lum='48+96*X/W+32*Y/H':cb='96+64*Y/H':cr='96+64*X/W'",
        )
        val inputReader = MediaMetadataRetriever()
        val outputReader = MediaMetadataRetriever()
        var output: File? = null
        try {
            val rendered = FilmProjectEngine(context).render(FilmProject(listOf(FilmClip(file))))
            output = rendered
            inputReader.setDataSource(input.absolutePath)
            outputReader.setDataSource(rendered.absolutePath)
            val clean = requireNotNull(inputReader.getFrameAtTime(0L, MediaMetadataRetriever.OPTION_CLOSEST))
            try {
                for (timeUs in listOf(0L, 100_000L, 300_000L, 500_000L, 566_667L)) {
                    val frame = requireNotNull(outputReader.getFrameAtTime(timeUs, MediaMetadataRetriever.OPTION_CLOSEST))
                    try {
                        assertCleanExportFrame(clean, frame, timeUs)
                    } finally {
                        frame.recycle()
                    }
                }
            } finally {
                clean.recycle()
            }
        } finally {
            inputReader.release()
            outputReader.release()
            output?.delete()
            input.delete()
        }
    }

    private fun assertCleanExportFrame(clean: Bitmap, exported: Bitmap, timeUs: Long) {
        val width = clean.width
        val height = clean.height
        assertEquals(width, exported.width)
        assertEquals(height, exported.height)
        val reference = IntArray(width * height)
        val actual = IntArray(reference.size)
        clean.getPixels(reference, 0, width, 0, 0, width, height)
        exported.getPixels(actual, 0, width, 0, 0, width, height)
        // 制作時のMPEG-4と既定のMP4書き出しの量子化差を許容し、最大値と局所平均を併用する。
        val tileSize = 8
        val maxPixelDelta = 24
        val maxTileMeanDelta = 8.0
        for (top in 0 until height step tileSize) {
            for (left in 0 until width step tileSize) {
                var sum = 0
                var peak = 0
                val right = minOf(left + tileSize, width)
                val bottom = minOf(top + tileSize, height)
                for (y in top until bottom) {
                    for (x in left until right) {
                        val index = y * width + x
                        val delta = maxOf(
                            abs((reference[index] shr 16 and 255) - (actual[index] shr 16 and 255)),
                            abs((reference[index] shr 8 and 255) - (actual[index] shr 8 and 255)),
                            abs((reference[index] and 255) - (actual[index] and 255)),
                        )
                        sum += delta
                        peak = maxOf(peak, delta)
                    }
                }
                val mean = sum.toDouble() / ((right - left) * (bottom - top))
                assertTrue("時刻 ${timeUs}µs、区画 ($left,$top) の色差が大きい（最大 $peak、平均 $mean）",
                    peak <= maxPixelDelta && mean <= maxTileMeanDelta)
            }
        }
    }

    @Test fun selectedGeometryRateQualityAndCompositionReachRealMp4()=runBlocking<Unit> {
        val (input,file)=source();val before=input.readBytes();val outputs=mutableListOf<File>()
        try {
            for(settings in listOf(FilmExportSettings(FilmExportSize.Small,24),FilmExportSettings(FilmExportSize.Hd,60,FilmExportQuality.High),FilmExportSettings(FilmExportSize.UltraHd,25,FilmExportQuality.Compact),FilmExportSettings(FilmExportSize.Hd,30,FilmExportQuality.Standard,FilmCanvasRatio.Portrait))) {
                val first=FilmClip(file,transition=if(settings.frameRate==60)FilmTransition.Dissolve else FilmTransition.Cut,transitionMillis=100)
                val clips=if(settings.frameRate==60)listOf(first,FilmClip(file)) else listOf(first)
                val project=FilmProject(clips,titles=if(settings.frameRate==60)listOf(FilmTitle("60",endMillis=900)) else emptyList(),exportSettings=settings)
                val output=FilmProjectEngine(context).render(project).also { outputs+=it }
                val extractor=MediaExtractor()
                try {
                    extractor.setDataSource(output.absolutePath)
                    val index=(0 until extractor.trackCount).first { extractor.getTrackFormat(it).getString(MediaFormat.KEY_MIME)!!.startsWith("video/") }
                    val format=extractor.getTrackFormat(index);val geometry=project.canvasGeometry()
                    assertEquals(geometry.width,format.getInteger(MediaFormat.KEY_WIDTH));assertEquals(geometry.height,format.getInteger(MediaFormat.KEY_HEIGHT))
                    extractor.selectTrack(index)
                    var count=0;var firstTime=0L;var last=0L
                    while(extractor.sampleTime>=0 && count<10000) { if(count==0)firstTime=extractor.sampleTime;last=extractor.sampleTime;count++;extractor.advance() }
                    assertTrue(count>2)
                    val fps=(count-1)*1000000.0/(last-firstTime)
                    assertEquals(settings.frameRate.toDouble(),fps,.05)
                    assertTrue(kotlin.math.abs(count*1000.0/settings.frameRate-project.durationMillis)<80)
                } finally { extractor.release() }
                FfmpegRunner.execute(context,listOf("-i",output.absolutePath,"-f","null","-"))
            }
            val high=FilmProjectEngine(context).render(FilmProject(listOf(FilmClip(file)),exportSettings=FilmExportSettings(FilmExportSize.Small,30,FilmExportQuality.High))).also { outputs+=it }
            val compact=FilmProjectEngine(context).render(FilmProject(listOf(FilmClip(file)),exportSettings=FilmExportSettings(FilmExportSize.Small,30,FilmExportQuality.Compact))).also { outputs+=it }
            assertTrue("同じ素材と寸法の軽量設定は高画質設定より小さくなる",high.length()>compact.length())
            assertArrayEquals(before,input.readBytes())
        } finally { outputs.forEach { it.delete() };input.delete() }
    }

    @Test fun exportPanelCancelSelectionAndProjectStorageStayConnected()=runBlocking<Unit> {
        val (input,file)=source();val initial=FilmProject(listOf(FilmClip(file)));var latest=initial
        val scenario=ActivityScenario.launch<MainActivity>(Intent(context,MainActivity::class.java));var folder:File?=null
        try {
            scenario.onActivity { activity -> activity.setContent { EssentialTheme(darkTheme=true) { FilmProjectWorkspace(file,{},initial) { latest=it } } } }
            compose.onNodeWithTag("film-export").performClick()
            compose.onNodeWithTag("film-export-size-Hd").performScrollTo().performClick()
            compose.onNodeWithTag("film-export-ratio-Portrait").performScrollTo().performClick()
            compose.onNodeWithTag("editor-cancel").performClick()
            compose.waitUntil(5000) { compose.onAllNodesWithTag("editor-tool-sheet").fetchSemanticsNodes().isEmpty() }
            compose.runOnIdle { assertEquals(initial,latest) }
            scenario.close()
            var selected:FilmExportSettings?=null
            val sheetScenario=ActivityScenario.launch<MainActivity>(Intent(context,MainActivity::class.java))
            try {
                sheetScenario.onActivity { activity -> activity.setContent { EssentialTheme(darkTheme=true) { Box(Modifier.fillMaxSize()) { FilmExportSheet(initial,{}, { selected=it }) } } } }
                compose.onNodeWithTag("film-export-size-Hd").performScrollTo().performClick()
                compose.onNodeWithTag("film-export-fps-60").performScrollTo().performClick()
                compose.onNodeWithTag("film-export-quality-High").performSemanticsAction(SemanticsActions.OnClick)
                compose.onNodeWithTag("film-export-ratio-Portrait").performScrollTo().performClick()
                compose.onNodeWithTag("film-export-dimensions").assertTextEquals("720 × 1280")
                compose.onNodeWithTag("film-export-start").assertExists()
                runCatching { compose.onNodeWithTag("editor-tool-sheet").captureToImage().asAndroidBitmap() }.getOrNull()?.let { screenshot ->
                    File(context.getExternalFilesDir(null),"film-export-settings-20261026.png").outputStream().use { screenshot.compress(Bitmap.CompressFormat.PNG,100,it) }
                }
                compose.onNodeWithTag("film-export-start").performSemanticsAction(SemanticsActions.OnClick)
                val settings=FilmExportSettings(FilmExportSize.Hd,60,FilmExportQuality.High,FilmCanvasRatio.Portrait)
                compose.runOnIdle { assertEquals(settings,selected) }
            } finally { sheetScenario.close() }
            val settings=FilmExportSettings(FilmExportSize.Hd,60,FilmExportQuality.High,FilmCanvasRatio.Portrait)
            val store=EditorProjectStore(context);val entry=store.saveFilm(initial.copy(exportSettings=settings))
            val directory=File(context.filesDir,"fast-edit-projects/${entry.id}").also { folder=it }
            assertEquals(settings,store.load(entry.id).film!!.exportSettings)
            val manifest=File(directory,"manifest.json");val json=JSONObject(manifest.readText());json.getJSONObject("payload").remove("export");manifest.writeText(json.toString())
            assertEquals(FilmExportSettings(),store.load(entry.id).film!!.exportSettings)
        } finally { scenario.close();folder?.deleteRecursively();input.delete() }
    }
}
