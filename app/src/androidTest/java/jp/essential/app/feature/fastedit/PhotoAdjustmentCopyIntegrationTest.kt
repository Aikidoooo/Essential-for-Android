package jp.essential.app.feature.fastedit

import android.content.Context
import android.content.Intent
import androidx.activity.compose.setContent
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.pressKey
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import jp.essential.app.MainActivity
import jp.essential.app.ui.theme.EssentialTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import java.util.concurrent.atomic.AtomicReference

@OptIn(ExperimentalTestApi::class)
class PhotoAdjustmentCopyIntegrationTest {
    @get:Rule val compose = createEmptyComposeRule()
    private val context = ApplicationProvider.getApplicationContext<Context>()

    @Test fun copiesBetweenPhotosPreviewsCancelsAppliesAndSupportsUndoRedo() {
        val (sourceBitmap, sourceFile) = PhotoEditFixture.file(context)
        val (targetBitmap, targetFile) = PhotoEditFixture.file(context)
        val sourceDocument = PhotoDocument(
            all = PhotoAdjustments(exposure = .62f, temperature = .31f, saturation = .78f)
        )
        val targetDocument = PhotoDocument(
            all = PhotoAdjustments(exposure = -.3f, saturation = .4f),
            subject = PhotoAdjustments(shadows = .24f),
            background = PhotoAdjustments(highlights = -.35f),
            selection = PhotoRegion(.12f, .18f, .7f, .82f),
            removeBackground = true,
            regionalCaptured = true,
            regionalRectangle = PhotoRegion(.2f, .22f, .78f, .88f)
        )
        val committed = AtomicReference(targetDocument)
        val preview = AtomicReference<PhotoDocument?>(null)
        val scenario = ActivityScenario.launch<MainActivity>(Intent(context, MainActivity::class.java))
        try {
            scenario.onActivity { activity ->
                activity.setContent {
                    EssentialTheme(darkTheme = false) {
                        PhotoEditWorkspace(sourceFile, {}, {}, initialDocument = sourceDocument)
                    }
                }
            }
            compose.waitUntil(8000) { compose.onAllNodesWithTag("photo-canvas").fetchSemanticsNodes().isNotEmpty() }
            compose.onNodeWithContentDescription("その他").performClick()
            compose.onNodeWithTag("photo-copy-settings-open").assertIsEnabled().performClick()
            compose.onNodeWithTag("photo-copy-preset-1").assertIsDisplayed().performClick()
            compose.onNodeWithTag("photo-apply").performClick()
            compose.waitUntil(8000) { compose.onAllNodesWithTag("photo-apply").fetchSemanticsNodes().isEmpty() }

            scenario.onActivity { activity ->
                activity.setContent {
                    EssentialTheme(darkTheme = false) {
                        PhotoEditWorkspace(
                            targetFile,
                            {},
                            {},
                            initialDocument = targetDocument,
                            onDocumentChanged = { committed.set(it) },
                            onPreviewDocumentChanged = { preview.set(it) }
                        )
                    }
                }
            }
            compose.waitUntil(8000) { compose.onAllNodesWithTag("photo-canvas").fetchSemanticsNodes().isNotEmpty() }

            fun openPasteSheet() {
                compose.onNodeWithContentDescription("その他").performClick()
                compose.waitUntil(8000) {
                    runCatching { compose.onNodeWithTag("photo-paste-settings-open").assertIsEnabled() }.isSuccess
                }
                compose.onNodeWithTag("photo-paste-settings-open").performClick()
            }

            openPasteSheet()
            compose.waitUntil(8000) {
                preview.get()?.all?.let { it.exposure == sourceDocument.all.exposure && it.temperature == sourceDocument.all.temperature } == true
            }
            assertEquals(targetDocument.subject, preview.get()?.subject)
            assertEquals(targetDocument.background, preview.get()?.background)
            assertEquals(targetDocument.selection, preview.get()?.selection)
            assertEquals(targetDocument.regionalRectangle, preview.get()?.regionalRectangle)
            compose.onNodeWithText("キャンセル").performClick()
            compose.waitUntil(8000) { preview.get() == null }
            assertEquals(targetDocument, committed.get())

            val workspace = compose.onNodeWithTag("photo-edit-workspace")
            workspace.performSemanticsAction(SemanticsActions.RequestFocus) { it() }
            workspace.performKeyInput {
                keyDown(Key.CtrlLeft)
                pressKey(Key.V)
                keyUp(Key.CtrlLeft)
            }
            compose.onNodeWithText("調整を貼り付け").assertIsDisplayed()
            assertEquals(targetDocument, committed.get())
            compose.onNodeWithTag("photo-apply").performClick()
            compose.waitUntil(8000) {
                committed.get().all.let { it.exposure == sourceDocument.all.exposure && it.saturation == sourceDocument.all.saturation }
            }
            assertEquals(targetDocument.subject, committed.get().subject)
            assertEquals(targetDocument.background, committed.get().background)
            assertEquals(targetDocument.selection, committed.get().selection)
            assertEquals(targetDocument.regionalRectangle, committed.get().regionalRectangle)
            assertNull(preview.get())

            compose.onNodeWithContentDescription("元に戻す").performClick()
            compose.waitUntil(8000) { committed.get().all == targetDocument.all }
            compose.onNodeWithContentDescription("やり直す").performClick()
            compose.waitUntil(8000) { committed.get().all == sourceDocument.all }
            assertEquals(targetDocument.subject, committed.get().subject)
            assertEquals(targetDocument.regionalRectangle, committed.get().regionalRectangle)
        } finally {
            scenario.close()
            sourceBitmap.delete()
            targetBitmap.delete()
        }
    }
}
