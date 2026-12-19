package jp.essential.app.feature.downloader

import android.content.Intent
import android.graphics.Bitmap
import android.provider.MediaStore
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.click
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeDown
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import jp.essential.app.MainActivity
import jp.essential.app.ui.theme.EssentialTheme
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test

class DownloaderImagePickerUiTest {
    @get:Rule val compose = createEmptyComposeRule()

    private fun saveShot(name: String) {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        File(instrumentation.targetContext.getExternalFilesDir(null), name).outputStream().use { out ->
            instrumentation.uiAutomation.takeScreenshot().compress(Bitmap.CompressFormat.PNG, 100, out)
        }
    }

    private fun sampleBitmap(color: Int): Bitmap =
        Bitmap.createBitmap(480, 600, Bitmap.Config.ARGB_8888).apply { eraseColor(color) }

    @Test fun toolbarHasNoClearOrColumnButtonsAndLongPressOpensCleanFullscreen() {
        val items = listOf(
            ImageCandidate("1", "u1", 1080, 1350, "画像 1"),
            ImageCandidate("2", "u2", 3088, 4096, "画像 2"),
            ImageCandidate("3", "u3", 1080, 1920, "動画のサムネイル 3"),
            ImageCandidate("4", "u4", 1200, 900, "画像 4"),
        )
        val palette = listOf(Color(0xFF28536B), Color(0xFF4A6B4F), Color(0xFF7A4E3B), Color(0xFF4C4366))

        ActivityScenario.launch<MainActivity>(Intent(ApplicationProvider.getApplicationContext(), MainActivity::class.java)).use { scenario ->
            scenario.onActivity { activity ->
                activity.setContent {
                    var selectedIds by remember { mutableStateOf(listOf("2", "1")) }
                    var previewIndex by remember { mutableStateOf<Int?>(null) }
                    EssentialTheme(darkTheme = true) {
                        Column(
                            modifier = Modifier.fillMaxSize().padding(horizontal = 20.dp, vertical = 48.dp),
                            verticalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            ImageSelectionToolbar(
                                totalCount = items.size,
                                selectedCount = selectedIds.size,
                                enabled = true,
                                onSelectAll = { selectedIds = items.map(ImageCandidate::id) },
                            )
                            items.chunked(2).forEach { row ->
                                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                    row.forEach { candidate ->
                                        val idx = items.indexOf(candidate)
                                        val order = selectedIds.indexOf(candidate.id).takeIf { it >= 0 }?.plus(1)
                                        ImageCandidateCard(
                                            candidate = candidate,
                                            selected = order != null,
                                            enabled = true,
                                            loadPreview = { sampleBitmap(palette[idx].toArgb()) },
                                            selectionOrder = order,
                                            onOpenGalleryPreview = { previewIndex = idx },
                                            onToggle = {
                                                selectedIds = if (candidate.id in selectedIds) selectedIds - candidate.id
                                                else selectedIds + candidate.id
                                            },
                                            modifier = Modifier.weight(1f),
                                        )
                                    }
                                    repeat(2 - row.size) { Spacer(Modifier.weight(1f)) }
                                }
                            }
                            previewIndex?.let { start ->
                                ImageExpandedPreviewDialog(
                                    candidates = items,
                                    initialIndex = start,
                                    previewKey = "test",
                                    loadExpandedPreview = { target -> sampleBitmap(palette[items.indexOf(target)].toArgb()) },
                                    onDismiss = { previewIndex = null },
                                )
                            }
                        }
                    }
                }
            }
            compose.waitForIdle()
            compose.onNodeWithText("解除").assertDoesNotExist()
            compose.onNodeWithText("2列").assertDoesNotExist()
            compose.onNodeWithContentDescription("拡大表示").assertDoesNotExist()
            Thread.sleep(300)
            saveShot("picker-clean-2col.png")

            // 全選択
            compose.onNodeWithText("全選択").performClick()
            compose.waitForIdle()
            assertEquals(2, compose.onAllNodesWithText("4").fetchSemanticsNodes().size)

            // 画像長押しでUIなし全画面プレビューを開く
            compose.onAllNodesWithContentDescription("画像 1")[0].performTouchInput { longClick() }
            compose.waitForIdle()
            compose.onNodeWithContentDescription("拡大プレビュー").assertIsDisplayed()
            compose.onNodeWithText("閉じる").assertDoesNotExist()
            compose.onNodeWithText("1 / 4").assertDoesNotExist()
            Thread.sleep(250)
            saveShot("picker-clean-fullscreen.png")

            // 空白部分タップで閉じる
            compose.onNodeWithContentDescription("拡大プレビュー").performTouchInput {
                click(Offset(center.x, 8f))
            }
            compose.waitForIdle()
            compose.onNodeWithContentDescription("拡大プレビュー").assertDoesNotExist()

            // 再度長押しで開き、下スワイプで閉じる
            compose.onAllNodesWithContentDescription("画像 1")[0].performTouchInput { longClick() }
            compose.waitForIdle()
            compose.onNodeWithContentDescription("拡大プレビュー").assertIsDisplayed()
            compose.onNodeWithContentDescription("拡大プレビュー").performTouchInput {
                swipeDown(startY = center.y * 0.6f, endY = bottom - 20f, durationMillis = 180)
            }
            compose.waitForIdle()
            compose.onNodeWithContentDescription("拡大プレビュー").assertDoesNotExist()
        }
    }

    @Test fun liveInstagramSinglePhotoDownloadsFullRes() = runBlocking {
        val url = InstrumentationRegistry.getArguments().getString("instagram_photo_url").orEmpty()
        assumeTrue(InstagramRequestPolicy.isInstagramUrl(url))
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()
        val engine = YtDlpDownloadEngine(context)
        val found = engine.analyzeImages(url).getOrThrow()
        assertEquals(1, found.size)
        val preview = engine.preview(found.single())
        assertNotNull(preview)
        assertTrue(preview!!.width >= 300 && preview.height >= 300)

        var lastState: DownloadState = DownloadState.Idle
        val saved = engine.download(
            DownloaderSelection(
                url = url,
                mediaType = DownloadMediaType.Image,
                imageQuality = ImageQuality.P4K,
                imageFormat = ImageFormat.Jpeg,
                selectedImages = found,
            ),
        ) { lastState = it }.getOrThrow()
        assertTrue(lastState is DownloadState.Completed)
        val name = saved.single()
        context.contentResolver.query(
            MediaStore.Images.Media.EXTERNAL_CONTENT_URI,
            arrayOf(MediaStore.MediaColumns.SIZE),
            "${MediaStore.MediaColumns.DISPLAY_NAME} = ?",
            arrayOf(name),
            null,
        )!!.use { cursor ->
            assertTrue(cursor.moveToFirst())
            assertTrue(cursor.getLong(0) > 100_000L)
        }
    }

    @Test fun liveDownloaderScreenShowsCarouselGrid() {
        val url = InstrumentationRegistry.getArguments().getString("instagram_carousel_url").orEmpty()
        assumeTrue(InstagramRequestPolicy.isInstagramUrl(url))
        ActivityScenario.launch<MainActivity>(Intent(ApplicationProvider.getApplicationContext(), MainActivity::class.java)).use { scenario ->
            scenario.onActivity { activity ->
                activity.setContent {
                    EssentialTheme(darkTheme = true) {
                        DownloaderScreen(initialUrl = url, onBack = {}, onOpenSettings = {})
                    }
                }
            }
            compose.onNodeWithText("画像").performClick()
            compose.waitUntil(timeoutMillis = 25_000) {
                runCatching { compose.onNodeWithText("全選択").assertIsDisplayed(); true }.getOrDefault(false)
            }
            compose.waitForIdle()
            compose.onNodeWithText("2列").assertDoesNotExist()
            compose.onNodeWithText("解除").assertDoesNotExist()
            Thread.sleep(3000)
            saveShot("picker-clean-live-carousel.png")
        }
    }
}
