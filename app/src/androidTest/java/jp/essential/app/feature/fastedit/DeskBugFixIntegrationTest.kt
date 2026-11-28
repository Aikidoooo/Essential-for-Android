package jp.essential.app.feature.fastedit

import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.net.Uri
import androidx.activity.compose.setContent
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeUp
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import jp.essential.app.MainActivity
import jp.essential.app.feature.files.ReferencedFile
import jp.essential.app.feature.files.ReferencedMediaType
import jp.essential.app.ui.theme.EssentialTheme
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import java.io.File

/** Videodesk / Photodesk / Lightdesk の追加修正を実機環境で検証する回帰スイート。 */
class DeskBugFixIntegrationTest {
    @get:Rule val compose = createEmptyComposeRule()
    private val context = ApplicationProvider.getApplicationContext<Context>()

    @Test
    fun clipAudioTrackPreventsEmptyRangeOnTightTrim() {
        val file = ReferencedFile(
            uri = Uri.parse("file:///tmp/short.mp4"),
            name = "short.mp4",
            mimeType = "video/mp4",
            type = ReferencedMediaType.Video,
            sizeBytes = 1024L,
            durationMillis = 10L,
            frameRate = 30f,
            widthPixels = 320,
            heightPixels = 180,
        )
        val clip = FilmClip(file, FastEditSettings(start = 0.5f, end = 0.5001f))
        val project = FilmProject(listOf(clip))
        val track = project.clipAudioTrack(clip)
        assertTrue(track.endMillis > track.startMillis)
    }

    @Test
    fun photoStrokeCustomBrushRoundTripsAndRenders() = runBlocking {
        val (original, file) = PhotoEditFixture.file(context)
        val store = EditorProjectStore(context)
        val engine = PhotoEditEngine(context)
        var saved: EditorProjectEntry? = null
        try {
            val stroke = PhotoStroke(
                points = listOf(PhotoPoint(0.2f, 0.2f), PhotoPoint(0.8f, 0.8f)),
                width = 0.08f,
                color = Color.RED,
                hardness = 0.3f,
                roundness = 0.45f,
                angle = 30f,
            )
            val doc = PhotoDocument(strokes = listOf(stroke))
            val entry = store.savePhoto(file, doc)
            saved = entry
            val loaded = store.load(entry.id)
            assertEquals(doc.strokes, loaded.photo!!.strokes)
            val source = engine.load(loaded.file)
            val rendered = engine.render(source, loaded.photo)
            try {
                assertTrue(rendered.width > 0 && rendered.height > 0)
            } finally {
                source.recycle()
                rendered.recycle()
            }
        } finally {
            engine.releaseLayerCache()
            original.delete()
            saved?.let { File(context.filesDir, "fast-edit-projects/${it.id}").deleteRecursively() }
        }
    }

    @Test
    fun photoLayerEffectsStrokeRendersOnLowAlphaLayer() {
        val width = 48
        val height = 48
        val pixels = IntArray(width * height)
        for (y in 18..30) {
            for (x in 18..30) {
                pixels[y * width + x] = 0x1AFFFFFF // 約10%不透明度
            }
        }
        val style = PhotoLayerEffectStyle(
            stroke = PhotoStrokeEffect(
                enabled = true,
                widthPx = 3f,
                position = PhotoStrokePosition.Outside,
                opacity = 1f,
                color = Color.CYAN,
            ),
        )
        val effected = applyPhotoLayerEffectsToPixels(pixels, width, height, style)
        val outsideBorder = effected[16 * width + 24]
        assertTrue((outsideBorder ushr 24) > 0)
    }

    @Test
    fun videodeskHomeShowsVdBadgeAndPreferencesShowsPresetSelector() {
        val presetStore = PhotoPresetStore(context)
        val addedPreset = PhotoPreset(
            name = "テストRAWプリセット",
            exposure = 0.2f,
            group = "カスタム",
            id = "test-raw-default-preset",
        )
        runBlocking {
            presetStore.delete(addedPreset.id)
            presetStore.save(addedPreset)
        }
        try {
            ActivityScenario.launch<MainActivity>(Intent(context, MainActivity::class.java)).use { scenario ->
                scenario.onActivity { activity ->
                    activity.setContent {
                        EssentialTheme(darkTheme = true) {
                            DeskHomeScreen(
                                launchMode = FastEditLaunchMode.Premiere,
                                editorTitle = "Videodesk",
                                busy = false,
                                hasFile = false,
                                projectEntries = emptyList(),
                                adjustmentClipboard = null,
                                batchPasteMode = false,
                                selectedBatchProjects = emptySet(),
                                batchPasteGroups = emptySet(),
                                message = null,
                                onBack = {},
                                onImportFile = {},
                                onCreatePhotoFromPhotos = {},
                                onOpenCamera = {},
                                onCreateBlankFilm = {},
                                onCreateNewCanvas = { _, _, _ -> },
                                onOpenScannedPhoto = { _, _ -> },
                                onOpenProject = {},
                                onRenameProject = {},
                                onDuplicateProject = {},
                                onDeleteProject = {},
                                onStartBatchPaste = {},
                                onCancelBatchPaste = {},
                                onToggleBatchProject = { _, _ -> },
                                onBatchGroupsChange = {},
                                onConfirmBatchPaste = {},
                            )
                        }
                    }
                }
                compose.onNodeWithText("Vd").assertIsDisplayed()
            }

            ActivityScenario.launch<MainActivity>(Intent(context, MainActivity::class.java)).use { scenario ->
                scenario.onActivity { activity ->
                    activity.setContent {
                        EssentialTheme(darkTheme = true) {
                            PhotoPreferencesSheet(
                                preferences = PhotoPreferences(rawDefaultMode = PhotoRawDefaultMode.Preset),
                                onPreferencesChange = {},
                                onDismiss = {},
                            )
                        }
                    }
                }
                compose.waitUntil(5000) {
                    compose.onAllNodesWithTag("photo-pref-raw-preset-${addedPreset.id}").fetchSemanticsNodes().isNotEmpty()
                }
                compose.onNodeWithTag("photo-preferences-sheet").performTouchInput { swipeUp() }
                compose.onNodeWithTag("photo-pref-raw-preset-${addedPreset.id}")
                    .performScrollTo()
                    .assertIsDisplayed()
            }
        } finally {
            runBlocking {
                presetStore.delete(addedPreset.id)
            }
        }
    }
}
