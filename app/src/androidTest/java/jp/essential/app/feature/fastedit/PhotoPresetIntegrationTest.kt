package jp.essential.app.feature.fastedit

import android.content.Context
import android.content.Intent
import androidx.activity.compose.setContent
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import jp.essential.app.MainActivity
import jp.essential.app.ui.theme.EssentialTheme
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class PhotoPresetIntegrationTest {
    @get:Rule val compose = createEmptyComposeRule()
    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val name = "D2-Preset-${System.nanoTime()}"

    @After fun cleanup() { runBlocking { PhotoPresetStore(context).deleteByName(name) } }

    @Test fun storeSavesLoadsAndDeletes() = runBlocking<Unit> {
        val store = PhotoPresetStore(context)
        store.save(PhotoPreset(name = name, exposure = .37f, contrast = 1.2f))
        val loaded = store.load().single { it.name == name }
        assertEquals(.37f, loaded.exposure, 0f)
        assertEquals(1.2f, loaded.contrast, 0f)
        val updated = store.update(loaded.id, loaded.copy(exposure = .5f)).single { it.id == loaded.id }
        assertEquals(name, updated.name)
        assertEquals(.5f, updated.exposure, 0f)
        val exported = store.exportJson(store.load())
        assertTrue(exported.contains(name))
        assertTrue(store.importJson(exported).any { it.name == name })
        val after = store.delete(loaded.id)
        assertTrue(after.none { it.name == name })
    }

    @Test fun savedPresetAppliesToCurrentPhoto() = runBlocking<Unit> {
        PhotoPresetStore(context).save(PhotoPreset(name = name, exposure = .37f))
        var latest = PhotoDocument()
        val (source, reference) = PhotoEditFixture.file(context)
        val scenario = ActivityScenario.launch<MainActivity>(Intent(context, MainActivity::class.java))
        try {
            scenario.onActivity { activity -> activity.setContent { EssentialTheme(darkTheme = true) {
                PhotoEditWorkspace(reference, {}, {}, initialDocument = latest, onDocumentChanged = { latest = it })
            } } }
            compose.waitUntil(8000) { compose.onAllNodesWithTag("photo-canvas").fetchSemanticsNodes().isNotEmpty() }
            compose.onNodeWithContentDescription("その他").performClick()
            compose.onNodeWithTag("photo-preset-open").performClick()
            compose.waitUntil(8000) { compose.onAllNodesWithText(name).fetchSemanticsNodes().isNotEmpty() }
            compose.onNodeWithTag("photo-preset-apply-0").performClick()
            compose.runOnIdle { assertEquals(.37f, latest.all.exposure, 0f) }
        } finally {
            scenario.close()
            source.delete()
        }
    }
}
