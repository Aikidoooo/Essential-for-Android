package jp.essential.app.feature.fastedit

import android.accessibilityservice.AccessibilityService
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.activity.compose.setContent
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.core.content.FileProvider
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import androidx.test.platform.app.InstrumentationRegistry
import jp.essential.app.MainActivity
import jp.essential.app.feature.files.FfmpegRunner
import jp.essential.app.ui.theme.EssentialTheme
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import java.io.File

class FastEditNavigationTest {
    @get:Rule val compose = createEmptyComposeRule()
    @Test fun opensDedicatedStudio() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        ActivityScenario.launch<MainActivity>(Intent(context, MainActivity::class.java).putExtra("open_feature", "fast_edit")).use {
            val automation = InstrumentationRegistry.getInstrumentation().uiAutomation
            compose.waitUntil(8000) {
                val packageName = automation.rootInActiveWindow?.packageName?.toString().orEmpty()
                packageName.contains("photopicker") || packageName.contains("documentsui")
            }
            assertTrue(automation.performGlobalAction(AccessibilityService.GLOBAL_ACTION_BACK))
            compose.waitUntil(8000) {
                runCatching { compose.onAllNodesWithText("Videodesk").fetchSemanticsNodes().isNotEmpty() }.getOrDefault(false)
            }
            compose.onNodeWithText("Videodesk").assertExists()
            compose.onNodeWithText("Film Edit").assertDoesNotExist()
            compose.onNodeWithText("Photo Edit").assertDoesNotExist()
            compose.onNodeWithText("ファイルを参照").assertIsDisplayed().assertIsEnabled()
            compose.onNodeWithText("↑").assertIsDisplayed()
            compose.onNodeWithText("＋").assertDoesNotExist()
            compose.onNodeWithText("ひらく。整える。つくる。").assertDoesNotExist()
            compose.onNodeWithText("動画・画像・音声のためのクイック編集スタジオ").assertDoesNotExist()
            compose.onNodeWithText("初版：", substring = true).assertDoesNotExist()
        }
    }

    @Test fun referencingImageInVideodeskOpensVideoEditor() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        var fileTypes: Array<String>? = null
        var fileResult: ((Uri?) -> Unit)? = null
        val (source, _) = PhotoEditFixture.file(context)
        val shareDirectory = File(context.cacheDir, "photo-edit-share").also { check(it.isDirectory || it.mkdirs()) }
        val pickerSource = File(shareDirectory, "videodesk-still-${System.nanoTime()}.png")
        source.copyTo(pickerSource)
        val pickedUri = FileProvider.getUriForFile(context, "${context.packageName}.qr-images", pickerSource)
        try {
            ActivityScenario.launch<MainActivity>(Intent(context, MainActivity::class.java)).use { scenario ->
                scenario.onActivity { activity ->
                    activity.setContent {
                        EssentialTheme(darkTheme = true) {
                            FastEditScreenForPickerTest(
                                onBack = {},
                                overrides = FastEditPickerLaunchOverrides(
                                    photos = { _, _ -> },
                                    files = { types, complete -> fileTypes = types; fileResult = complete },
                                ),
                                launchMode = FastEditLaunchMode.Premiere,
                            )
                        }
                    }
                }
                compose.onNodeWithText("Videodesk").assertIsDisplayed()
                compose.onNodeWithTag("fastedit-import-file").assertIsDisplayed().performClick()
                compose.runOnIdle {
                    assertArrayEquals(arrayOf("video/*", "image/*"), fileTypes)
                    assertNotNull(fileResult)
                }
                fileResult?.invoke(pickedUri)
                compose.waitUntil(30_000) {
                    compose.onAllNodesWithTag("film-project-controls").fetchSemanticsNodes().isNotEmpty()
                }
                compose.onNodeWithTag("film-project-controls").assertIsDisplayed()
                compose.onNodeWithTag("film-project-time").assertIsDisplayed()
                compose.onAllNodesWithTag("photo-edit-workspace").assertCountEquals(0)
            }
        } finally {
            source.delete()
            pickerSource.delete()
        }
    }

    @Test fun lightdeskRestrictsToImagesAndRejectsVideo() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val shareDirectory = File(context.cacheDir, "photo-edit-share").also { check(it.isDirectory || it.mkdirs()) }
        val videoSource = File(shareDirectory, "lightdesk-video-${System.nanoTime()}.mp4")
        val (imageSource, _) = PhotoEditFixture.file(context)
        val imagePickerSource = File(shareDirectory, "lightdesk-image-${System.nanoTime()}.png")
        imageSource.copyTo(imagePickerSource)
        var pickedTypes: Array<String>? = null
        var pickResult: ((Uri?) -> Unit)? = null
        try {
            runBlocking {
                FfmpegRunner.execute(context, listOf(
                    "-f", "lavfi", "-i", "color=c=blue:s=160x90:r=30",
                    "-t", "1", "-c:v", "mpeg4", "-y", videoSource.absolutePath,
                ))
            }
            val videoUri = FileProvider.getUriForFile(context, "${context.packageName}.qr-images", videoSource)
            val imageUri = FileProvider.getUriForFile(context, "${context.packageName}.qr-images", imagePickerSource)
            ActivityScenario.launch<MainActivity>(Intent(context, MainActivity::class.java)).use { scenario ->
                scenario.onActivity { activity ->
                    activity.setContent {
                        EssentialTheme(darkTheme = true) {
                            FastEditScreenForPickerTest(
                                onBack = {},
                                overrides = FastEditPickerLaunchOverrides(
                                    photos = { _, _ -> },
                                    files = { types, complete -> pickedTypes = types; pickResult = complete },
                                ),
                                launchMode = FastEditLaunchMode.Lightroom,
                            )
                        }
                    }
                }
                compose.onNodeWithTag("fastedit-import-file").performClick()
                compose.runOnIdle {
                    assertArrayEquals(arrayOf("image/*"), pickedTypes)
                    requireNotNull(pickResult)(videoUri)
                }
                compose.waitUntil(8_000) {
                    compose.onAllNodesWithText("画像ファイルを選択してください").fetchSemanticsNodes().isNotEmpty()
                }
                compose.onAllNodesWithTag("film-project-controls").assertCountEquals(0)
                compose.onNodeWithTag("fastedit-import-file").performClick()
                compose.runOnIdle {
                    requireNotNull(pickResult)(imageUri)
                }
                compose.waitUntil(30_000) {
                    compose.onAllNodesWithTag("photo-edit-workspace").fetchSemanticsNodes().isNotEmpty()
                }
                compose.onNodeWithTag("photo-edit-workspace").assertExists()
                compose.onAllNodesWithTag("film-project-controls").assertCountEquals(0)
            }
        } finally {
            imageSource.delete()
            imagePickerSource.delete()
            videoSource.delete()
        }
    }
}
