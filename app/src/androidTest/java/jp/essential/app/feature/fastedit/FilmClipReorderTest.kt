package jp.essential.app.feature.fastedit

import android.content.Context
import android.content.Intent
import androidx.activity.compose.setContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import androidx.test.platform.app.InstrumentationRegistry
import android.graphics.Bitmap
import android.net.Uri
import android.os.SystemClock
import java.io.File
import jp.essential.app.MainActivity
import jp.essential.app.feature.files.FfmpegRunner
import jp.essential.app.feature.files.ReferencedFile
import jp.essential.app.feature.files.ReferencedMediaType
import jp.essential.app.ui.theme.EssentialTheme
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test

class FilmClipReorderTest {
    @get:Rule val compose=createEmptyComposeRule()
    private val context=ApplicationProvider.getApplicationContext<Context>()
    @Test fun longPressDragChangesOrderOnceAndUndoRestoresSourceWindows() {
        val (source,file)=FilmEditFixture.video(context)
        val bytes=source.readBytes()
        val clips=List(3) { index -> FilmClip(file.copy(name="動画${index+1}"),FastEditSettings(end=.3f)) }
        val initial=FilmProject(clips)
        var latest=initial
        val scenario=ActivityScenario.launch<MainActivity>(Intent(context,MainActivity::class.java))
        try {
            scenario.onActivity { activity -> activity.setContent { EssentialTheme(darkTheme=true) {
                FilmProjectWorkspace(file,{},initial) { latest=it }
            } } }
            val width=compose.onNodeWithTag("film-project-clip-0").fetchSemanticsNode().boundsInRoot.width
            compose.onNodeWithTag("film-project-clip-0").performTouchInput {
                down(center);advanceEventTime(700);moveBy(Offset(width*1.1f,0f),200);up()
            }
            compose.runOnIdle {
                assertEquals(listOf(clips[1],clips[0],clips[2]),latest.clips)
                assertEquals(clips[0].id,latest.selectedId)
                assertEquals(initial.durationMillis,latest.durationMillis)
            }
            compose.onNodeWithContentDescription("元に戻す").performClick()
            compose.runOnIdle { assertEquals(initial,latest) }
            compose.onNodeWithContentDescription("元に戻す").assertIsNotEnabled()
            compose.onNodeWithContentDescription("やり直す").performClick()
            compose.runOnIdle { assertEquals(clips[1],latest.clips.first()) }
            assertArrayEquals(bytes,source.readBytes())
        } finally { scenario.close();source.delete() }
    }
    @Test fun directionReversalAndPointerCancellationKeepOriginalOrder() {
        val (source,file)=FilmEditFixture.video(context)
        val clips=List(3) { FilmClip(file,FastEditSettings(end=.3f)) }
        val initial=FilmProject(clips)
        var latest=initial
        val scenario=ActivityScenario.launch<MainActivity>(Intent(context,MainActivity::class.java))
        try {
            scenario.onActivity { activity -> activity.setContent { EssentialTheme(darkTheme=true) {
                FilmProjectWorkspace(file,{},initial) { latest=it }
            } } }
            val width=compose.onNodeWithTag("film-project-clip-0").fetchSemanticsNode().boundsInRoot.width
            compose.onNodeWithTag("film-project-clip-0").performTouchInput {
                down(center);advanceEventTime(700);moveBy(Offset(width*1.1f,0f),150)
                moveBy(Offset(-width*1.1f,0f),150);up()
            }
            compose.runOnIdle { assertEquals(initial,latest) }
            compose.onNodeWithContentDescription("元に戻す").assertIsNotEnabled()
            compose.onNodeWithTag("film-project-clip-0").performTouchInput {
                down(center);advanceEventTime(700);moveBy(Offset(width*1.1f,0f),150);cancel()
            }
            compose.runOnIdle { assertEquals(initial,latest) }
            compose.onNodeWithContentDescription("元に戻す").assertIsNotEnabled()
        } finally { scenario.close();source.delete() }
    }
    @Test fun fixedOriginAccountsForScrollSpeedWindowsAndTransitionOverlap() {
        val (source,file)=FilmEditFixture.video(context)
        try {
            val clips=listOf(FilmClip(file,FastEditSettings(end=.5f,speed=2f),transition=FilmTransition.Dissolve),
                FilmClip(file),FilmClip(file,FastEditSettings(start=.5f)))
            val project=FilmProject(clips)
            val drag=FilmClipDrag(project,clips[0].id,.1f,100,200f)
            assertEquals(0,drag.destination(100))
            assertEquals(1,drag.copy(delta=250f).destination(100))
            assertEquals(1,drag.destination(350))
            assertEquals(0,drag.copy(delta=-1000f).destination(100))
            assertEquals(2,drag.copy(delta=10000f).destination(100))
            assertEquals(project.audio,project.move(clips[0].id,2).audio)
        } finally { source.delete() }
    }
    @Test fun holdingNearViewportEdgeScrollsToOffscreenDestination() {
        val (source,file)=FilmEditFixture.video(context)
        val clips=List(6) { index -> FilmClip(file.copy(name="動画${index+1}"),FastEditSettings(end=.3f)) }
        val initial=FilmProject(clips)
        var latest=initial
        val scenario=ActivityScenario.launch<MainActivity>(Intent(context,MainActivity::class.java))
        try {
            scenario.onActivity { activity -> activity.setContent { EssentialTheme(darkTheme=true) {
                FilmProjectWorkspace(file,{},initial) { latest=it }
            } } }
            val clipBounds=compose.onNodeWithTag("film-project-clip-0").fetchSemanticsNode().boundsInRoot
            val viewport=compose.onNodeWithTag("film-timeline").fetchSemanticsNode().boundsInRoot
            compose.mainClock.autoAdvance=false
            compose.onNodeWithTag("film-project-clip-0").performTouchInput {
                down(center);advanceEventTime(700)
                moveBy(Offset(viewport.right-30f-clipBounds.center.x,0f),150)
            }
            compose.mainClock.advanceTimeBy(2500)
            compose.runOnIdle { assertEquals(initial.clips,latest.clips) }
            val screenshot=InstrumentationRegistry.getInstrumentation().uiAutomation.takeScreenshot()
            try { File(context.getExternalFilesDir(null),"film-reorder-20261026.png").outputStream().use { screenshot.compress(Bitmap.CompressFormat.PNG,100,it) } }
            finally { screenshot.recycle() }
            compose.onNodeWithTag("film-project-clip-0").performTouchInput { up() }
            compose.mainClock.autoAdvance=true
            compose.runOnIdle { assertEquals(clips[0],latest.clips.last()) }
            compose.onNodeWithContentDescription("元に戻す").performClick()
            compose.runOnIdle { assertEquals(initial,latest) }
        } finally { compose.mainClock.autoAdvance=true;scenario.close();source.delete() }
    }

    @Test fun movingClipFromSecondToFirstAndScrubbingShowsNoBlackFlash() {
        val orange = File.createTempFile("clip-orange-", ".mp4", context.cacheDir)
        val cyan = File.createTempFile("clip-cyan-", ".mp4", context.cacheDir)
        FfmpegRunner.execute(context, listOf("-f", "lavfi", "-i", "color=c=0xff8c24:s=320x180:r=30", "-t", "2", "-c:v", "mpeg4", "-q:v", "1", "-y", orange.absolutePath))
        FfmpegRunner.execute(context, listOf("-f", "lavfi", "-i", "color=c=0x2cc8ff:s=320x180:r=30", "-t", "2", "-c:v", "mpeg4", "-q:v", "1", "-y", cyan.absolutePath))
        val file1 = ReferencedFile(Uri.fromFile(orange), "clip1.mp4", "video/mp4", ReferencedMediaType.Video, orange.length(), 2_000L, 30f, 320, 180)
        val file2 = ReferencedFile(Uri.fromFile(cyan), "clip2.mp4", "video/mp4", ReferencedMediaType.Video, cyan.length(), 2_000L, 30f, 320, 180)
        val clip1 = FilmClip(file1, FastEditSettings(end = 0.5f))
        val clip2 = FilmClip(file2, FastEditSettings(end = 0.5f))
        val initial = FilmProject(listOf(clip1, clip2), selectedId = clip2.id)
        var latest = initial
        val scenario = ActivityScenario.launch<MainActivity>(Intent(context, MainActivity::class.java))
        try {
            scenario.onActivity { activity ->
                activity.setContent {
                    EssentialTheme(darkTheme = true) {
                        FilmProjectWorkspace(file1, {}, initial) { latest = it }
                    }
                }
            }
            compose.waitUntil(10_000) {
                compose.onAllNodesWithText("2/2 · 30fps").fetchSemanticsNodes().isNotEmpty()
            }
            // 2/2 の映像フレームが描画完了するまで待つ。
            compose.waitForIdle()
            SystemClock.sleep(500)

            fun samplePreviewLuma(): Int {
                val bounds = compose.onNodeWithTag("film-preview-content").fetchSemanticsNode().boundsInRoot
                val shot = InstrumentationRegistry.getInstrumentation().uiAutomation.takeScreenshot()
                return try {
                    val cx = bounds.center.x.toInt().coerceIn(0, shot.width - 1)
                    val cy = bounds.center.y.toInt().coerceIn(0, shot.height - 1)
                    val pixel = shot.getPixel(cx, cy)
                    maxOf(android.graphics.Color.red(pixel), android.graphics.Color.green(pixel), android.graphics.Color.blue(pixel))
                } finally {
                    shot.recycle()
                }
            }

            assertTrue("移動前の2/2プレビューが明るいこと", samplePreviewLuma() > 100)

            // 手で 2/2 から 1/2 へ長押しドラッグ移動し、直後も暗転しないことと順序変更を検証する。
            // 1/2 を選択したままタイムラインを少し進めて非選択の 2/2 を画面内へ出し、手で 1/2 へドラッグする。
            compose.onNodeWithTag("film-timeline").performTouchInput {
                swipeLeft(startX = width * 0.7f, endX = width * 0.2f, durationMillis = 200)
            }
            compose.waitForIdle()
            val clipNode = compose.onNodeWithTag("film-project-clip-1").fetchSemanticsNode()
            val clipWidth = clipNode.size.width.toFloat()
            val visibleStartOffset = (clipNode.boundsInRoot.width * 0.5f).coerceIn(16f, clipWidth * 0.45f)
            compose.onNodeWithTag("film-project-clip-1").performTouchInput {
                down(Offset(visibleStartOffset, centerY))
                advanceEventTime(700)
                moveBy(Offset(-clipWidth * 1.25f, 0f), 200)
                up()
            }
            val postReorderLumas = List(4) {
                compose.waitForIdle()
                val lum = samplePreviewLuma()
                SystemClock.sleep(80)
                lum
            }
            assertTrue("2/2→1/2 移動中にプレビューが暗転しないこと: $postReorderLumas", postReorderLumas.all { it > 80 })
            compose.runOnIdle {
                assertEquals(listOf(clip2.id, clip1.id), latest.clips.map { it.id })
                assertEquals(clip2.id, latest.selectedId)
            }
            val shot1 = InstrumentationRegistry.getInstrumentation().uiAutomation.takeScreenshot()
            try {
                File(context.getExternalFilesDir(null), "videodesk-premiere-reordered.png").outputStream().use { shot1.compress(Bitmap.CompressFormat.PNG, 100, it) }
            } finally { shot1.recycle() }

            // さらにタイムラインで 1/2 から 2/2（他クリップ）へ切替えた際も暗転しないこと。
            compose.onNodeWithTag("film-project-clip-1").performClick()
            val postSwitchLumas = List(5) {
                compose.waitForIdle()
                val lum = samplePreviewLuma()
                SystemClock.sleep(80)
                lum
            }
            assertTrue("別クリップへ切替中もプレビューが暗転しないこと: $postSwitchLumas", postSwitchLumas.all { it > 80 })
            val shot2 = InstrumentationRegistry.getInstrumentation().uiAutomation.takeScreenshot()
            try {
                File(context.getExternalFilesDir(null), "videodesk-premiere-timeline.png").outputStream().use { shot2.compress(Bitmap.CompressFormat.PNG, 100, it) }
            } finally { shot2.recycle() }
        } finally {
            compose.mainClock.autoAdvance = true
            scenario.close()
            orange.delete()
            cyan.delete()
        }
    }

    @Test fun movingUnselectedDifferentAspectClipFromSecondToFirstShowsNoBlackFlash() {
        val orange = File.createTempFile("clip-wide-", ".mp4", context.cacheDir)
        val cyan = File.createTempFile("clip-tall-", ".mp4", context.cacheDir)
        FfmpegRunner.execute(context, listOf("-f", "lavfi", "-i", "color=c=0xff8c24:s=320x180:r=30", "-t", "2", "-c:v", "mpeg4", "-q:v", "1", "-y", orange.absolutePath))
        FfmpegRunner.execute(context, listOf("-f", "lavfi", "-i", "color=c=0x2cc8ff:s=240x320:r=30", "-t", "2", "-c:v", "mpeg4", "-q:v", "1", "-y", cyan.absolutePath))
        val file1 = ReferencedFile(Uri.fromFile(orange), "wide.mp4", "video/mp4", ReferencedMediaType.Video, orange.length(), 2_000L, 30f, 320, 180)
        val file2 = ReferencedFile(Uri.fromFile(cyan), "tall.mp4", "video/mp4", ReferencedMediaType.Video, cyan.length(), 2_000L, 30f, 240, 320)
        val clip1 = FilmClip(file1, FastEditSettings(end = 0.5f))
        val clip2 = FilmClip(file2, FastEditSettings(end = 0.5f))
        // 1/2 が選択中の状態から、非選択の 2/2（別アスペクト比）を手で 1/2 へ移動するケースを検証する。
        val initial = FilmProject(listOf(clip1, clip2), selectedId = clip1.id)
        var latest = initial
        val scenario = ActivityScenario.launch<MainActivity>(Intent(context, MainActivity::class.java))
        try {
            scenario.onActivity { activity ->
                activity.setContent {
                    EssentialTheme(darkTheme = true) {
                        FilmProjectWorkspace(file1, {}, initial) { latest = it }
                    }
                }
            }
            compose.waitUntil(10_000) {
                compose.onAllNodesWithText("1/2 · 30fps").fetchSemanticsNodes().isNotEmpty()
            }
            compose.waitForIdle()
            SystemClock.sleep(500)

            fun samplePreviewLuma(): Int {
                val bounds = compose.onNodeWithTag("film-preview-content").fetchSemanticsNode().boundsInRoot
                val shot = InstrumentationRegistry.getInstrumentation().uiAutomation.takeScreenshot()
                return try {
                    val cx = bounds.center.x.toInt().coerceIn(0, shot.width - 1)
                    val cy = bounds.center.y.toInt().coerceIn(0, shot.height - 1)
                    val pixel = shot.getPixel(cx, cy)
                    maxOf(android.graphics.Color.red(pixel), android.graphics.Color.green(pixel), android.graphics.Color.blue(pixel))
                } finally {
                    shot.recycle()
                }
            }

            // 1/2 を選択したままタイムラインを少し進めて非選択の 2/2 を画面内へ出し、手で 1/2 へドラッグする。
            compose.onNodeWithTag("film-timeline").performTouchInput {
                swipeLeft(startX = width * 0.7f, endX = width * 0.2f, durationMillis = 200)
            }
            compose.waitForIdle()
            val clipNode = compose.onNodeWithTag("film-project-clip-1").fetchSemanticsNode()
            val clipWidth = clipNode.size.width.toFloat()
            val visibleStartOffset = (clipNode.boundsInRoot.width * 0.5f).coerceIn(16f, clipWidth * 0.45f)
            compose.onNodeWithTag("film-project-clip-1").performTouchInput {
                down(Offset(visibleStartOffset, centerY))
                advanceEventTime(700)
                moveBy(Offset(-clipWidth * 1.25f, 0f), 200)
                up()
            }
            val postReorderLumas = List(5) {
                compose.waitForIdle()
                val lum = samplePreviewLuma()
                SystemClock.sleep(70)
                lum
            }
            assertTrue("非選択2/2→1/2（別アスペクト）移動中に暗転しないこと: $postReorderLumas", postReorderLumas.all { it > 80 })
            compose.runOnIdle {
                assertEquals(listOf(clip2.id, clip1.id), latest.clips.map { it.id })
                assertEquals(clip2.id, latest.selectedId)
            }
        } finally {
            compose.mainClock.autoAdvance = true
            scenario.close()
            orange.delete()
            cyan.delete()
        }
    }
}
