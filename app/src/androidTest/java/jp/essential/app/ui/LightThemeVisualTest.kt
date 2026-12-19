package jp.essential.app.ui

import android.content.Intent
import android.graphics.Bitmap
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import jp.essential.app.MainActivity
import jp.essential.app.feature.downloader.DownloaderScreen
import jp.essential.app.feature.downloader.ImageCandidate
import jp.essential.app.feature.downloader.ImageCandidateCard
import jp.essential.app.feature.downloader.ImageSelectionToolbar
import jp.essential.app.ui.theme.EssentialTheme
import org.junit.Rule
import org.junit.Test

class LightThemeVisualTest {
    @get:Rule val compose = createEmptyComposeRule()

    private fun saveShot(name: String) {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        File(instrumentation.targetContext.getExternalFilesDir(null), name).outputStream().use { out ->
            instrumentation.uiAutomation.takeScreenshot().compress(Bitmap.CompressFormat.PNG, 100, out)
        }
    }

    private fun sampleBitmap(color: Int): Bitmap =
        Bitmap.createBitmap(480, 600, Bitmap.Config.ARGB_8888).apply { eraseColor(color) }

    @Test fun capturesRefreshedLightModeScreens() {
        // 1. ホーム画面（ライトモード標準背景）
        ActivityScenario.launch<MainActivity>(Intent(ApplicationProvider.getApplicationContext(), MainActivity::class.java)).use { scenario ->
            scenario.onActivity { activity ->
                activity.setContent {
                    EssentialRoot(
                        initialDarkTheme = false,
                        initialAppIconId = "default",
                        initialSetupRequired = false,
                    )
                }
            }
            compose.waitForIdle()
            Thread.sleep(900)
            saveShot("light-home.png")
        }

        // 2. ダウンローダー画面（ライトモード標準背景 + ガラス）
        ActivityScenario.launch<MainActivity>(Intent(ApplicationProvider.getApplicationContext(), MainActivity::class.java)).use { scenario ->
            scenario.onActivity { activity ->
                activity.setContent {
                    EssentialTheme(darkTheme = false) {
                        GlassBackdropScope(
                            modifier = Modifier.fillMaxSize(),
                            background = { AnimatedBackdrop() },
                        ) {
                            DownloaderScreen(initialUrl = "", onBack = {}, onOpenSettings = {})
                        }
                    }
                }
            }
            compose.onNodeWithText("画像").performClick()
            compose.waitForIdle()
            Thread.sleep(400)
            saveShot("light-downloader.png")
        }

        // 3. 画像選択グリッド（ライトモード）
        val items = listOf(
            ImageCandidate("1", "u1", 3088, 4096, "画像 1"),
            ImageCandidate("2", "u2", 1080, 1350, "画像 2"),
            ImageCandidate("3", "u3", 1080, 1920, "動画のサムネイル 3"),
            ImageCandidate("4", "u4", 1200, 900, "画像 4"),
        )
        val palette = listOf(Color(0xFF28536B), Color(0xFF4A6B4F), Color(0xFF7A4E3B), Color(0xFF4C4366))
        ActivityScenario.launch<MainActivity>(Intent(ApplicationProvider.getApplicationContext(), MainActivity::class.java)).use { scenario ->
            scenario.onActivity { activity ->
                activity.setContent {
                    EssentialTheme(darkTheme = false) {
                        Box(Modifier.fillMaxSize()) {
                            AnimatedBackdrop()
                            Column(
                                modifier = Modifier.fillMaxSize().padding(horizontal = 20.dp, vertical = 56.dp),
                                verticalArrangement = Arrangement.spacedBy(12.dp),
                            ) {
                                ImageSelectionToolbar(
                                    totalCount = items.size,
                                    selectedCount = 2,
                                    enabled = true,
                                    onSelectAll = {},
                                )
                                items.chunked(2).forEach { row ->
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                                    ) {
                                        row.forEach { candidate ->
                                            val idx = items.indexOf(candidate)
                                            val order = when (candidate.id) {
                                                "2" -> 1
                                                "1" -> 2
                                                else -> null
                                            }
                                            ImageCandidateCard(
                                                candidate = candidate,
                                                selected = order != null,
                                                enabled = true,
                                                loadPreview = { sampleBitmap(palette[idx].toArgb()) },
                                                selectionOrder = order,
                                                onToggle = {},
                                                modifier = Modifier.weight(1f),
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
            compose.waitForIdle()
            Thread.sleep(400)
            saveShot("light-picker.png")
        }
    }
}
