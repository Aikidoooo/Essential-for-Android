package jp.essential.app.feature.fastedit

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import androidx.activity.compose.setContent
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import androidx.test.platform.app.InstrumentationRegistry
import jp.essential.app.MainActivity
import jp.essential.app.ui.theme.EssentialTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import java.io.File
import java.util.concurrent.atomic.AtomicReference

class PhotoColorWorkspaceTest {
    @get:Rule val compose = createEmptyComposeRule()
    private val context = ApplicationProvider.getApplicationContext<Context>()
    private fun image() = compose.onNodeWithTag("photo-canvas").captureToImage().asAndroidBitmap()
    private fun change(tag: String, value: Float) {
        compose.onNodeWithTag(tag).performScrollTo().performSemanticsAction(SemanticsActions.SetProgress) { it(value) }
    }
    @Test fun liveColorCancelApplyUndoAndResetUseOneCommittedHistoryEntry() {
        val (source, file) = PhotoEditFixture.file(context)
        val scenario = ActivityScenario.launch<MainActivity>(Intent(context, MainActivity::class.java))
        try {
            scenario.onActivity { activity -> activity.setContent { EssentialTheme(darkTheme = false) { PhotoEditWorkspace(file, {}, {}) } } }
            compose.waitUntil(8000) { compose.onAllNodesWithTag("photo-canvas").fetchSemanticsNodes().isNotEmpty() }
            val baseline = image()
            compose.onNodeWithContentDescription("色調補正").performScrollTo().performClick()
            compose.onNodeWithTag("editor-tool-sheet").assertIsDisplayed()
            val panelBaseline = image()
            change("photo-exposure", 1f)
            compose.waitUntil(8000) { !panelBaseline.sameAs(image()) }
            val screen = InstrumentationRegistry.getInstrumentation().uiAutomation.takeScreenshot()
            File(context.getExternalFilesDir(null), "photo-color-glass-full-20261024.png").outputStream().use { screen.compress(Bitmap.CompressFormat.PNG, 100, it) }
            compose.onNodeWithText("キャンセル").performClick()
            compose.waitUntil(8000) { baseline.sameAs(image()) }
            compose.onNodeWithContentDescription("元に戻す").assertIsNotEnabled()
            compose.onNodeWithContentDescription("色調補正").performScrollTo().performClick()
            change("photo-exposure", .7f); change("photo-highlights", -.5f)
            change("photo-shadows", .4f); change("photo-temperature", .3f)
            val sheet = compose.onNodeWithTag("editor-tool-sheet").captureToImage().asAndroidBitmap()
            File(context.getExternalFilesDir(null), "photo-color-glass-20261024.png").outputStream().use { sheet.compress(Bitmap.CompressFormat.PNG, 100, it) }
            compose.onNodeWithTag("photo-apply").assertIsDisplayed().performClick()
            compose.waitUntil(8000) { !baseline.sameAs(image()) }
            compose.onNodeWithContentDescription("元に戻す").performClick()
            compose.waitUntil(8000) { baseline.sameAs(image()) }
            compose.onNodeWithContentDescription("元に戻す").assertIsNotEnabled()
            compose.onNodeWithContentDescription("やり直す").performClick()
            compose.waitUntil(8000) { !baseline.sameAs(image()) }
            compose.onNodeWithContentDescription("色調補正").performScrollTo().performClick()
            compose.onNodeWithText("補正をリセット").performScrollTo().performClick()
            compose.onNodeWithTag("photo-apply").performClick()
            compose.waitUntil(8000) { baseline.sameAs(image()) }
        } finally { scenario.close(); source.delete() }
    }

    @Test fun effectsPanelCreatesDraftAppliesAndUsesUndoRedo() {
        val (source,file)=PhotoEditFixture.file(context)
        val preview=AtomicReference<PhotoDocument?>(null)
        val committed=AtomicReference(PhotoDocument())
        val scenario=ActivityScenario.launch<MainActivity>(Intent(context,MainActivity::class.java))
        try {
            scenario.onActivity { activity -> activity.setContent { EssentialTheme(darkTheme=false) {
                PhotoEditWorkspace(file,{}, {},onDocumentChanged={committed.set(it)},onPreviewDocumentChanged={preview.set(it)})
            } } }
            compose.waitUntil(8000) { compose.onAllNodesWithTag("photo-canvas").fetchSemanticsNodes().isNotEmpty() }
            compose.onNodeWithContentDescription("効果").performScrollTo().performClick()
            change("photo-effects-texture",.75f)
            compose.waitUntil(8000) { preview.get()?.all?.effects?.texture==.75f }
            val actual=compose.onNodeWithTag("photo-effects-texture").fetchSemanticsNode().config[SemanticsProperties.ProgressBarRangeInfo].current
            assertEquals(.75f,actual,.02f)
            change("photo-effects-vignette",-.65f)
            change("photo-effects-grain",.8f)
            change("photo-effects-grain-size",.7f)
            change("photo-effects-grain-roughness",.85f)
            change("photo-effects-glow",.6f)
            compose.waitUntil(8000) { preview.get()?.all?.effects?.glowAmount==.6f }
            compose.onNodeWithTag("photo-effects-scroll").performScrollToNode(hasTestTag("photo-effects-glow-style-Halation"))
            compose.onNodeWithTag("photo-effects-glow-style-Halation").assertIsDisplayed().performClick()
            compose.waitForIdle()
            val stylePreview=preview.get()
            assertEquals("Glowスタイルを変更したDraftをPreviewへ反映する: ${stylePreview?.all?.effects}",PhotoGlowStyle.Halation,stylePreview?.all?.effects?.glowStyle)
            assertEquals(.6f,stylePreview?.all?.effects?.glowAmount ?: -1f,.02f)
            compose.onNodeWithTag("photo-effects-glow-style-Halation").performScrollTo().assertIsSelected()
            assertEquals(.8f,preview.get()?.all?.grain!!,.02f)
            compose.onNodeWithText("キャンセル").performClick()
            compose.waitUntil(8000) { preview.get()==null }
            compose.onNodeWithContentDescription("元に戻す").assertIsNotEnabled()
            compose.onNodeWithContentDescription("効果").performScrollTo().performClick()
            change("photo-effects-texture",.75f)
            change("photo-effects-vignette",-.65f)
            change("photo-effects-grain",.8f)
            change("photo-effects-grain-size",.7f)
            change("photo-effects-grain-roughness",.85f)
            change("photo-effects-glow",.6f)
            compose.onNodeWithTag("photo-effects-scroll").performScrollToNode(hasTestTag("photo-effects-glow-style-Halation"))
            compose.onNodeWithTag("photo-effects-glow-style-Halation").assertIsDisplayed().performClick()
            compose.onNodeWithTag("photo-apply").performClick()
            compose.waitUntil(8000) { committed.get().all.effects.texture==.75f && committed.get().all.effects.glowStyle==PhotoGlowStyle.Halation }
            compose.onNodeWithContentDescription("元に戻す").performClick()
            compose.waitUntil(8000) { committed.get().all.effects==PhotoEffects() && committed.get().all.grain==0f }
            compose.onNodeWithContentDescription("やり直す").performClick()
            compose.waitUntil(8000) { committed.get().all.effects.texture==.75f && committed.get().all.grain>.7f }
        } finally { scenario.close();source.delete() }
    }

    @Test fun detailsPanelPreviewsCancelsAppliesAndUsesUndoRedo() {
        val (source,file)=PhotoEditFixture.file(context)
        val preview=AtomicReference<PhotoDocument?>(null)
        val committed=AtomicReference(PhotoDocument())
        val scenario=ActivityScenario.launch<MainActivity>(Intent(context,MainActivity::class.java))
        try {
            scenario.onActivity { activity -> activity.setContent { EssentialTheme(darkTheme=false) {
                PhotoEditWorkspace(file,{}, {},onDocumentChanged={committed.set(it)},onPreviewDocumentChanged={preview.set(it)})
            } } }
            compose.waitUntil(8000) { compose.onAllNodesWithTag("photo-canvas").fetchSemanticsNodes().isNotEmpty() }
            compose.onNodeWithContentDescription("ディテール").performScrollTo().performClick()
            change("photo-details-sharpening",.7f)
            change("photo-details-luminance-noise",.55f)
            change("photo-details-color-noise",.45f)
            compose.waitUntil(8000) {
                preview.get()?.all?.details?.let { it.sharpening>.68f && it.luminanceNoiseReduction>.53f && it.colorNoiseReduction>.43f }==true
            }
            compose.onNodeWithTag("photo-details-scroll").performScrollToNode(hasTestTag("photo-details-color-smoothness"))
            change("photo-details-color-smoothness",.72f)
            compose.waitUntil(8000) { preview.get()?.all?.details?.colorSmoothness?.let { it>.7f }==true }
            compose.onNodeWithText("キャンセル").performClick()
            compose.waitUntil(8000) { preview.get()==null }
            compose.onNodeWithContentDescription("元に戻す").assertIsNotEnabled()

            compose.onNodeWithContentDescription("ディテール").performScrollTo().performClick()
            change("photo-details-sharpening",.7f)
            change("photo-details-luminance-noise",.55f)
            change("photo-details-color-noise",.45f)
            compose.onNodeWithTag("photo-details-scroll").performScrollToNode(hasTestTag("photo-details-color-smoothness"))
            change("photo-details-color-smoothness",.72f)
            compose.onNodeWithTag("photo-apply").performClick()
            compose.waitUntil(8000) {
                committed.get().all.details.let { it.sharpening>.68f && it.luminanceNoiseReduction>.53f && it.colorNoiseReduction>.43f && it.colorSmoothness>.7f }
            }
            val applied=committed.get().all.details
            compose.onNodeWithContentDescription("元に戻す").performClick()
            compose.waitUntil(8000) { committed.get().all.details==PhotoDetailSettings() }
            compose.onNodeWithContentDescription("やり直す").performClick()
            compose.waitUntil(8000) { committed.get().all.details==applied }
        } finally { scenario.close();source.delete() }
    }
}
