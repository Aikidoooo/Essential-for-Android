package jp.essential.app.feature.fastedit

import android.content.Context
import android.content.Intent
import androidx.activity.compose.setContent
import androidx.compose.runtime.*
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import androidx.test.platform.app.InstrumentationRegistry
import jp.essential.app.MainActivity
import jp.essential.app.ui.theme.EssentialTheme
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import java.io.File

class FilmEditWorkspaceTest {
    @get:Rule val compose = createEmptyComposeRule()
    private val context = ApplicationProvider.getApplicationContext<Context>()
    private fun capture(name: String) {
        compose.waitForIdle()
        val bitmap = compose.onNodeWithTag("film-edit-workspace").captureToImage().asAndroidBitmap()
        File(context.getExternalFilesDir(null), name).outputStream().use { bitmap.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it) }
    }
    @OptIn(ExperimentalTestApi::class)
    @Test fun previewTimelineSelectionHistoryAndExportStayConnected() {
        val (source, file) = FilmEditFixture.video(context)
        var settings by mutableStateOf(FastEditSettings())
        var busy by mutableStateOf(false)
        var exports = 0
        val scenario = ActivityScenario.launch<MainActivity>(Intent(context, MainActivity::class.java))
        try {
            scenario.onActivity { activity -> activity.setContent { EssentialTheme(darkTheme = true) {
                FilmEditWorkspace(file, settings, busy, null, { settings = it }, {}, {}, { exports++; busy = true }, {})
            } } }
            compose.waitUntil(8000) { compose.onAllNodesWithContentDescription("再生").fetchSemanticsNodes().singleOrNull()?.config?.contains(SemanticsProperties.Disabled) == false }
            compose.onNodeWithTag("film-export").assertIsDisplayed()
            compose.onNodeWithTag("film-timeline").assertIsDisplayed()
            Thread.sleep(1000)
            capture("film-edit-timeline.png")
            compose.onNodeWithTag("film-clip").performClick()
            compose.onNodeWithTag("film-trim-start").assertExists()
            capture("film-edit-selected.png")
            compose.onNodeWithContentDescription("ミラー").performScrollTo().performClick()
            compose.runOnIdle { assertTrue(settings.mirror) }
            compose.onNodeWithContentDescription("元に戻す").performClick()
            compose.runOnIdle { assertFalse(settings.mirror) }
            compose.onNodeWithContentDescription("やり直す").performClick()
            compose.runOnIdle { assertTrue(settings.mirror) }
            val before = settings
            compose.onNodeWithTag("film-trim-start").performTouchInput { swipe(center, center + Offset(100f, 0f), 300) }
            compose.runOnIdle { assertTrue(settings.start > 0f) }
            compose.onNodeWithContentDescription("元に戻す").performClick()
            compose.runOnIdle { assertEquals(before, settings) }
            compose.onNodeWithContentDescription("プレビューを拡大").performClick()
            compose.onNodeWithTag("film-tools").assertDoesNotExist()
            compose.onNodeWithContentDescription("編集画面に戻す").performClick()
            compose.onNodeWithContentDescription("範囲の先頭へ").performClick()
            compose.mainClock.autoAdvance = false
            compose.onNodeWithTag("film-edit-workspace")
                .performSemanticsAction(SemanticsActions.RequestFocus) { it() }
                .performKeyInput { pressKey(Key.Spacebar) }
            compose.mainClock.advanceTimeByFrame()
            compose.onNodeWithContentDescription("一時停止").assertExists().performClick()
            compose.mainClock.advanceTimeByFrame()
            compose.mainClock.autoAdvance = true
            compose.onNodeWithTag("film-export").performClick()
            compose.runOnIdle { assertEquals(1, exports) }
            compose.onNodeWithContentDescription("編集を閉じる").assertIsNotEnabled()
        } finally { compose.mainClock.autoAdvance = true; scenario.close(); source.delete() }
    }
    @Test fun clipSpeedSliderUsesFullRangeAndRecalculatesDurationAtBothLimits() {
        val (source,file)=FilmEditFixture.video(context)
        var settings by mutableStateOf(FastEditSettings())
        val scenario=ActivityScenario.launch<MainActivity>(Intent(context,MainActivity::class.java))
        try {
            scenario.onActivity { activity -> activity.setContent { EssentialTheme(darkTheme=true) {
                FilmEditWorkspace(file,settings,false,null,{settings=it},{},{},{},{})
            } } }
            compose.onNodeWithContentDescription("速度").assertExists().performScrollTo().performClick()
            val range=compose.onNodeWithTag("film-speed-slider").fetchSemanticsNode().config[SemanticsProperties.ProgressBarRangeInfo].range
            assertEquals(FILM_SPEED_MINIMUM,range.start,0f)
            assertEquals(FILM_SPEED_MAXIMUM,range.endInclusive,0f)
            compose.onNodeWithText("0.1×",substring=false).performClick()
            compose.onNodeWithTag("film-apply-adjustment").performClick()
            compose.runOnIdle {
                assertEquals(.1f,settings.speed,0f)
                assertEquals(30_000L,FilmClip(file,settings).durationMillis)
            }
            compose.onNodeWithContentDescription("速度").performScrollTo().performClick()
            compose.onNodeWithText("10.0×",substring=false).performClick()
            compose.onNodeWithTag("film-apply-adjustment").performClick()
            compose.runOnIdle {
                assertEquals(10f,settings.speed,0f)
                assertEquals(300L,FilmClip(file,settings).durationMillis)
            }
        } finally { scenario.close();source.delete() }
    }
    @Test fun stabilizationControlAppliesCancelsAndReversesThroughHistory() {
        val (source,file)=FilmEditFixture.video(context)
        var settings by mutableStateOf(FastEditSettings())
        val scenario=ActivityScenario.launch<MainActivity>(Intent(context,MainActivity::class.java))
        try {
            scenario.onActivity { activity -> activity.setContent { EssentialTheme(darkTheme=true) {
                FilmEditWorkspace(file,settings,false,null,{settings=it},{},{},{},{})
            } } }
            compose.waitUntil(8000) { compose.onAllNodesWithTag("film-clip").fetchSemanticsNodes().isNotEmpty() }
            compose.onNodeWithTag("film-clip").performClick()
            compose.onNodeWithContentDescription("調整").performClick()
            compose.onNodeWithTag("film-stabilization-toggle").performScrollTo().assertIsOff().performClick()
            compose.onNodeWithText("キャンセル").performClick()
            compose.runOnIdle { assertFalse(settings.videoStabilization) }
            compose.onNodeWithContentDescription("調整").performClick()
            compose.onNodeWithTag("film-stabilization-toggle").performScrollTo().assertIsOff().performClick()
            compose.onNodeWithTag("film-apply-adjustment").performClick()
            compose.runOnIdle { assertTrue(settings.videoStabilization) }
            compose.onNodeWithContentDescription("元に戻す").performClick()
            compose.runOnIdle { assertFalse(settings.videoStabilization) }
            compose.onNodeWithContentDescription("やり直す").performClick()
            compose.runOnIdle { assertTrue(settings.videoStabilization) }
        } finally { scenario.close();source.delete() }
    }
    @Test fun audioEnhancementCanBeCanceledAndAppliedAsOneEdit() {
        val (source,file)=FilmEditFixture.video(context)
        var settings by mutableStateOf(FastEditSettings())
        val scenario=ActivityScenario.launch<MainActivity>(Intent(context,MainActivity::class.java))
        try {
            scenario.onActivity { activity -> activity.setContent { EssentialTheme(darkTheme=true) {
                FilmEditWorkspace(file,settings,false,null,{settings=it},{},{},{},{})
            } } }
            compose.onNodeWithContentDescription("オーディオ").assertExists().performClick()
            compose.onNodeWithTag("film-audio-enhancement-toggle").assertIsOff().performClick()
            compose.onNodeWithTag("film-audio-enhancement-noise-reduction").assertExists()
            compose.onNodeWithText("キャンセル").performClick()
            compose.runOnIdle { assertFalse(settings.audioEnhancement.enabled) }
            compose.onNodeWithContentDescription("オーディオ").performClick()
            compose.onNodeWithTag("film-audio-enhancement-toggle").performClick()
            compose.onNodeWithTag("film-apply-adjustment").performClick()
            compose.runOnIdle { assertTrue(settings.audioEnhancement.enabled) }
        } finally { scenario.close();source.delete() }
    }

    @Test fun audioAndColorPanelsApplyOnceAndCanBeUndone() {
        val (source, file) = FilmEditFixture.video(context)
        var settings by mutableStateOf(FastEditSettings())
        val scenario = ActivityScenario.launch<MainActivity>(Intent(context, MainActivity::class.java))
        fun previewColor(brightness: Float, saturation: Float) {
            compose.waitForIdle()
            scenario.onActivity { activity ->
                fun find(view: android.view.View): android.view.TextureView? {
                    if (view is android.view.TextureView) return view
                    if (view is android.view.ViewGroup) for (index in 0 until view.childCount) {
                        find(view.getChildAt(index))?.let { return it }
                    }
                    return null
                }
                val texture = find(activity.window.decorView)
                assertNotNull(texture)
                val key=texture!!.tag as? FilmPreviewColorKey
                assertNotNull(key)
                assertEquals(brightness,key!!.brightness,0f)
                assertEquals(saturation,key.saturation,0f)
            }
        }
        try {
            scenario.onActivity { activity -> activity.setContent { EssentialTheme(darkTheme = true) {
                FilmEditWorkspace(file, settings, false, null, { settings = it }, {}, {}, {}, {})
            } } }
            compose.onNodeWithContentDescription("オーディオ").performClick()
            compose.onNodeWithText("消音", substring = false).performClick()
            compose.onNodeWithText("キャンセル").performClick()
            compose.runOnIdle { assertEquals(1f, settings.volume) }
            compose.onNodeWithContentDescription("オーディオ").performClick()
            compose.onNodeWithText("消音", substring = false).performClick()
            compose.onNodeWithTag("film-apply-adjustment").performClick()
            compose.runOnIdle { assertEquals(0f, settings.volume) }
            compose.onNodeWithContentDescription("元に戻す").performClick()
            compose.runOnIdle { assertEquals(1f, settings.volume) }
            compose.onNodeWithContentDescription("調整").performClick()
            compose.onNodeWithTag("film-brightness-slider").performSemanticsAction(SemanticsActions.SetProgress) { it(.3f) }
            previewColor(.3f, 1f)
            compose.onNodeWithTag("film-contrast-slider").performSemanticsAction(SemanticsActions.SetProgress) { it(1.5f) }
            compose.runOnIdle { assertEquals(1f,settings.contrast,0f) }
            val panelImage=InstrumentationRegistry.getInstrumentation().uiAutomation.takeScreenshot()
            try { File(context.getExternalFilesDir(null),"film-color-panel-ui.png").outputStream().use { panelImage.compress(android.graphics.Bitmap.CompressFormat.PNG,100,it) } }
            finally { panelImage.recycle() }
            compose.runOnIdle { assertEquals(0f, settings.brightness) }
            compose.onNodeWithText("キャンセル").performClick()
            previewColor(0f, 1f)
            compose.runOnIdle { assertEquals(1f,settings.contrast,0f) }
            compose.onNodeWithContentDescription("調整").performClick()
            compose.onNodeWithTag("film-brightness-slider").performSemanticsAction(SemanticsActions.SetProgress) { it(.2f) }
            previewColor(.2f, 1f)
            compose.onNodeWithTag("film-contrast-slider").performSemanticsAction(SemanticsActions.SetProgress) { it(.5f) }
            compose.onNodeWithTag("film-apply-adjustment").performClick()
            compose.runOnIdle { assertTrue(settings.brightness > .1f) }
            compose.runOnIdle { assertEquals(.5f,settings.contrast,0f) }
            compose.onNodeWithContentDescription("元に戻す").performClick()
            compose.runOnIdle { assertEquals(0f, settings.brightness) }
            previewColor(0f, 1f)
        } finally { scenario.close(); source.delete() }
    }

    @Test fun filterPanelPreviewsCancelApplyUndoAndRedoTheSelectedLook() {
        val (source,file)=FilmEditFixture.video(context)
        var settings by mutableStateOf(FastEditSettings())
        val scenario=ActivityScenario.launch<MainActivity>(Intent(context,MainActivity::class.java))
        fun previewLook(preset:FilmFilterPreset,intensity:Float) {
            compose.waitForIdle()
            scenario.onActivity { activity ->
                fun find(view:android.view.View):android.view.TextureView? {
                    if(view is android.view.TextureView)return view
                    if(view is android.view.ViewGroup)for(index in 0 until view.childCount)find(view.getChildAt(index))?.let { return it }
                    return null
                }
                val key=find(activity.window.decorView)?.tag as? FilmPreviewColorKey
                assertNotNull("プレビューへフィルターが届く",key)
                assertEquals(preset,key!!.filterPreset)
                assertEquals(intensity,key.filterIntensity,0f)
            }
        }
        try {
            scenario.onActivity { activity -> activity.setContent { EssentialTheme(darkTheme=true) {
                FilmEditWorkspace(file,settings,false,null,{settings=it},{},{},{},{})
            } } }
            compose.waitUntil(8000) { compose.onAllNodesWithContentDescription("再生").fetchSemanticsNodes().singleOrNull()?.config?.contains(SemanticsProperties.Disabled)==false }
            compose.onNodeWithContentDescription("フィルター").performScrollTo().performClick()
            compose.onNodeWithTag("film-filter-Warm").performClick()
            compose.onNodeWithTag("film-filter-intensity").performSemanticsAction(SemanticsActions.SetProgress) { it(40f) }
            previewLook(FilmFilterPreset.Warm,40f)
            compose.runOnIdle { assertEquals(FastEditSettings(),settings) }
            compose.onNodeWithText("キャンセル",substring=false).performClick()
            previewLook(FilmFilterPreset.Original,0f)
            compose.runOnIdle { assertEquals(FastEditSettings(),settings) }

            compose.onNodeWithContentDescription("フィルター").performScrollTo().performClick()
            compose.onNodeWithTag("film-filter-Cool").performClick()
            compose.onNodeWithTag("film-filter-intensity").performSemanticsAction(SemanticsActions.SetProgress) { it(60f) }
            previewLook(FilmFilterPreset.Cool,60f)
            compose.onNodeWithTag("film-apply-adjustment").performClick()
            compose.runOnIdle {
                assertEquals(FilmFilterPreset.Cool,settings.filterPreset)
                assertEquals(60f,settings.filterIntensity,0f)
            }
            compose.onNodeWithContentDescription("元に戻す").performClick()
            compose.runOnIdle { assertEquals(FastEditSettings(),settings) }
            compose.onNodeWithContentDescription("やり直す").performClick()
            compose.runOnIdle {
                assertEquals(FilmFilterPreset.Cool,settings.filterPreset)
                assertEquals(60f,settings.filterIntensity,0f)
            }
            previewLook(FilmFilterPreset.Cool,60f)
        } finally { scenario.close();source.delete() }
    }
    @Test fun clipEffectsUseDraftsAndCommitOneUndoStep() {
        val (source, file) = FilmEditFixture.video(context)
        val initial = FastEditSettings()
        var settings by mutableStateOf(initial)
        val scenario = ActivityScenario.launch<MainActivity>(Intent(context, MainActivity::class.java))
        fun open() = compose.onNodeWithTag("film-clip-effect").performScrollTo().performClick()
        try {
            scenario.onActivity { activity ->
                activity.setContent {
                    EssentialTheme(darkTheme = true) {
                        FilmEditWorkspace(file, settings, false, null, { settings = it }, {}, {}, {}, {})
                    }
                }
            }
            compose.waitUntil(8000) {
                compose.onAllNodesWithContentDescription("再生").fetchSemanticsNodes()
                    .singleOrNull()?.config?.contains(SemanticsProperties.Disabled) == false
            }
            open()
            for (effect in listOf(FilmClipEffect.Glitch, FilmClipEffect.EasyShake, FilmClipEffect.Blur, FilmClipEffect.Glow, FilmClipEffect.HorizontalBlur, FilmClipEffect.VerticalBlur, FilmClipEffect.Pixelate, FilmClipEffect.GaussianBlur)) {
                compose.onNodeWithTag("film-clip-effect-${effect.name}").performScrollTo().performClick().assertIsSelected()
            }
            compose.onNodeWithTag("film-clip-effect-intensity")
                .performSemanticsAction(SemanticsActions.SetProgress) { it(63f) }
            compose.runOnIdle { assertEquals(initial, settings) }
            compose.onNodeWithText("キャンセル").performClick()
            compose.runOnIdle { assertEquals(initial, settings) }

            open()
            compose.onNodeWithTag("film-clip-effect-None").assertIsSelected()
            compose.onNodeWithTag("film-clip-effect-GaussianBlur").performScrollTo().performClick()
            compose.onNodeWithTag("film-clip-effect-intensity")
                .performSemanticsAction(SemanticsActions.SetProgress) { it(63f) }
            compose.onNodeWithTag("film-apply-adjustment").performClick()
            val expected = initial.copy(clipEffect = FilmClipEffect.GaussianBlur, clipEffectIntensity = 63f)
            compose.runOnIdle { assertEquals(expected, settings) }
            compose.onNodeWithContentDescription("元に戻す").performClick()
            compose.runOnIdle { assertEquals(initial, settings) }
            compose.onNodeWithContentDescription("やり直す").performClick()
            compose.runOnIdle { assertEquals(expected, settings) }
        } finally {
            scenario.close()
            source.delete()
        }
    }
}
