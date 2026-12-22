package jp.essential.app.feature.lovepdf

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.test.platform.app.InstrumentationRegistry
import jp.essential.app.ui.theme.EssentialTheme
import jp.essential.app.ui.theme.LocalEssentialDark
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import java.io.File
import java.io.FileOutputStream

/**
 * QuadCropEditor が LazyColumn 内でも親スクロールに奪われず連続ドラッグ追従できること、
 * および操作ボタンが文字切れせず並ぶことを検証するテスト。
 */
class QuadCropEditorDragTest {

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun quadCropEditorSupportsContinuousDragInsideLazyColumn() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val bmp = Bitmap.createBitmap(600, 800, Bitmap.Config.ARGB_8888).apply {
            val c = Canvas(this)
            c.drawColor(Color.rgb(42, 48, 62))
            c.drawRect(80f, 120f, 520f, 680f, Paint().apply { color = Color.rgb(245, 240, 236) })
            val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.BLACK; textSize = 28f }
            c.drawText("Focus Gold", 130f, 190f, p)
            c.drawLine(120f, 230f, 480f, 230f, Paint().apply { color = Color.DKGRAY; strokeWidth = 3f })
        }

        val initial = NormalizedQuad(0.15f, 0.15f, 0.85f, 0.15f, 0.85f, 0.85f, 0.15f, 0.85f)
        var currentQuad by mutableStateOf(initial)

        composeRule.setContent {
            EssentialTheme(darkTheme = true) {
                CompositionLocalProvider(LocalEssentialDark provides true) {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .background(androidx.compose.ui.graphics.Color(0xFF14131A))
                            .padding(16.dp),
                    ) {
                        LazyColumn(modifier = Modifier.fillMaxSize()) {
                            item(key = "crop") {
                                LovePdfGlassSection {
                                    Text("範囲・傾き調整", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    ) {
                                        LovePdfSelectableTile(
                                            label = "自動枠",
                                            selected = false,
                                            onClick = {},
                                            modifier = Modifier.weight(1f).testTag("btn-auto"),
                                        )
                                        LovePdfSelectableTile(
                                            label = "全体",
                                            selected = false,
                                            onClick = {},
                                            modifier = Modifier.weight(1f).testTag("btn-full"),
                                        )
                                        LovePdfSelectableTile(
                                            label = "90°回転",
                                            selected = false,
                                            onClick = {},
                                            modifier = Modifier.weight(1f).testTag("btn-rot"),
                                        )
                                    }
                                    QuadCropEditor(
                                        bitmap = bmp,
                                        quad = currentQuad,
                                        onQuadChange = { currentQuad = it },
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }

        composeRule.onNodeWithTag("btn-rot").assertIsDisplayed()
        composeRule.waitForIdle()
        Thread.sleep(200)
        val beforeBmp = InstrumentationRegistry.getInstrumentation().uiAutomation.takeScreenshot()
        FileOutputStream(File(context.getExternalFilesDir(null), "lovepdf-crop-editor.png")).use {
            beforeBmp.compress(Bitmap.CompressFormat.PNG, 100, it)
        }
        beforeBmp.recycle()

        // 左上ハンドル (0.15, 0.15) を斜め右下へ複数ステップに分けてドラッグし、1フレームで切れないことを確認する。
        composeRule.onNodeWithTag("lovepdf-scanpro-crop-editor").performTouchInput {
            val start = Offset(width * 0.15f, height * 0.15f)
            down(start)
            repeat(8) { step ->
                moveTo(Offset(start.x + width * 0.025f * (step + 1), start.y + height * 0.03f * (step + 1)))
                advanceEventTime(16)
            }
            up()
        }
        composeRule.waitForIdle()

        assertTrue(
            "左上Xが期待通り大きく移動していない: ${currentQuad.topLeftX}",
            currentQuad.topLeftX > initial.topLeftX + 0.12f,
        )
        assertTrue(
            "左上Yが期待通り大きく移動していない（LazyColumnに奪われた可能性）: ${currentQuad.topLeftY}",
            currentQuad.topLeftY > initial.topLeftY + 0.15f,
        )

        // 右下ハンドル (0.85, 0.85) を上へドラッグし、縦方向にも連続追従できることを確認する。
        val beforeBrY = currentQuad.bottomRightY
        composeRule.onNodeWithTag("lovepdf-scanpro-crop-editor").performTouchInput {
            val start = Offset(width * 0.85f, height * 0.85f)
            down(start)
            repeat(6) { step ->
                moveTo(Offset(start.x - width * 0.01f * (step + 1), start.y - height * 0.03f * (step + 1)))
                advanceEventTime(16)
            }
            up()
        }
        composeRule.waitForIdle()
        assertTrue(
            "右下Yが上方向へ追従していない: before=$beforeBrY after=${currentQuad.bottomRightY}",
            currentQuad.bottomRightY < beforeBrY - 0.12f,
        )
        val afterBmp = InstrumentationRegistry.getInstrumentation().uiAutomation.takeScreenshot()
        FileOutputStream(File(context.getExternalFilesDir(null), "lovepdf-crop-editor-after.png")).use {
            afterBmp.compress(Bitmap.CompressFormat.PNG, 100, it)
        }
        afterBmp.recycle()
        bmp.recycle()
    }
}
