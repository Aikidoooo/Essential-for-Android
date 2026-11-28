package jp.essential.app.feature.fastedit

import android.content.Context
import android.media.MediaMetadataRetriever
import androidx.activity.compose.setContent
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import jp.essential.app.MainActivity
import jp.essential.app.core.withMetadataRetriever
import jp.essential.app.ui.theme.EssentialTheme
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import java.io.File

class PhotoEditReplayIntegrationTest {
    @get:Rule val compose = createEmptyComposeRule()
    private val context = ApplicationProvider.getApplicationContext<Context>()

    @Test fun replayExportContainsOriginalAndEditedFrames() = runBlocking {
        val (source, file) = PhotoEditFixture.file(context)
        val steps = PhotoEditReplay.steps(
            PhotoDocument(all = PhotoAdjustments(exposure = .8f)),
            listOf(
                PhotoDocument(all = PhotoAdjustments(exposure = .2f)),
                PhotoDocument(all = PhotoAdjustments(exposure = .45f)),
            ),
        )
        var movie: File? = null
        var firstFrame: android.graphics.Bitmap? = null
        var lastFrame: android.graphics.Bitmap? = null
        try {
            movie = PhotoEditEngine(context).exportReplay(file, steps, null)
            assertTrue(movie!!.length() > 0L)
            withMetadataRetriever { retriever ->
                retriever.setDataSource(movie!!.absolutePath)
                assertEquals("yes", retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_HAS_VIDEO))
                assertTrue(retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_HAS_AUDIO).let { it == null || it == "no" })
                val duration = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)!!.toLong()
                assertTrue("編集段階数に応じた長さ: ${duration}ms", duration in 3_700L..4_300L)
                firstFrame = retriever.getFrameAtTime(100_000L, MediaMetadataRetriever.OPTION_CLOSEST)
                lastFrame = retriever.getFrameAtTime((duration - 100L) * 1_000L, MediaMetadataRetriever.OPTION_CLOSEST)
            }
            assertTrue(firstFrame != null && lastFrame != null)
            assertEquals(640, firstFrame!!.width)
            assertEquals(420, firstFrame!!.height)
            assertTrue("最後の編集画像が最初の画像と異なる", !firstFrame!!.sameAs(lastFrame))
        } finally {
            firstFrame?.recycle()
            lastFrame?.recycle()
            movie?.delete()
            source.delete()
        }
    }

    @Test fun editedPhotoExposesReplayShareFromMoreAndExport() {
        val (source, file) = PhotoEditFixture.file(context)
        var scenario: ActivityScenario<MainActivity>? = null
        try {
            scenario = ActivityScenario.launch(MainActivity::class.java)
            scenario.onActivity { activity ->
                activity.setContent {
                    EssentialTheme(darkTheme = true) {
                        PhotoEditWorkspace(
                            file,
                            {},
                            {},
                            initialDocument = PhotoDocument(all = PhotoAdjustments(exposure = .3f)),
                        )
                    }
                }
            }
            compose.waitUntil(20_000L) {
                runCatching { compose.onNodeWithTag("photo-rendered-image").assertExists() }.isSuccess
            }
            compose.onNodeWithContentDescription("その他", substring = false).performClick()
            compose.onNodeWithTag("photo-edit-replay-share-menu").assertIsEnabled()
            compose.onNodeWithContentDescription("その他", substring = false).performClick()
            compose.onNodeWithContentDescription("書き出し", substring = false).performClick()
            compose.onNodeWithTag("photo-edit-replay-share").assertIsEnabled()
        } finally {
            scenario?.close()
            source.delete()
        }
    }
}
