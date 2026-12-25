package jp.essential.app.feature.run

import android.graphics.Bitmap
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.click
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeLeft
import androidx.compose.ui.test.swipeRight
import androidx.compose.ui.unit.dp
import androidx.test.platform.app.InstrumentationRegistry
import jp.essential.app.ui.theme.EssentialTheme
import org.junit.Rule
import org.junit.Test
import java.io.File
import java.io.FileOutputStream
import java.time.LocalDate

/**
 * 矢印ボタンによる期間移動後にバーをタップすると、
 * その日の詳細吹き出し（数値と日付）が確実に表示されることを検証する回帰テスト。
 */
class HealthBarChartNavigationTest {

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun arrowNavigationFollowedByBarTapShowsDetailCallout() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val today = LocalDate.of(2026, 12, 22)
        // 先週（2026-12-09〜12-15）の中央日（2026-12-12, インデックス 3）に 12,345 歩を設定
        val records = listOf(
            RunRecord("2026-12-12", steps = 12_345, distanceMeters = 8_600.0, calories = 300.0),
            RunRecord("2026-12-18", steps = 20_000, distanceMeters = 14_000.0, calories = 480.0),
            RunRecord("2026-12-20", steps = 34_329, distanceMeters = 24_030.0, calories = 810.0),
        )
        val weeklyHighlight = HealthAnalytics.buildHighlights(records, HealthMetric.Steps, today).weekly!!

        composeRule.setContent {
            EssentialTheme(darkTheme = true) {
                var offset by remember { mutableIntStateOf(0) }
                val chartData = remember(offset) {
                    HealthAnalytics.buildChartData(records, HealthMetric.Steps, HealthPeriod.Week, today, offset)
                }
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(Color.Black)
                        .padding(horizontal = 16.dp, vertical = 48.dp),
                    verticalArrangement = Arrangement.spacedBy(20.dp),
                ) {
                    HealthBarChart(
                        data = chartData,
                        dark = true,
                        onPeriodOffsetChange = { offset = it.coerceAtMost(0) },
                    )
                    HealthWeeklyAverageCard(highlight = weeklyHighlight, dark = true)
                }
            }
        }

        // 「<」矢印で先週へ移動
        composeRule.onNodeWithTag("health-period-prev").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithText("2026年12月9日〜15日").assertIsDisplayed()

        // 移動後の先週グラフ中央バー（2026/12/12）をタップして詳細吹き出しを表示
        composeRule.onNodeWithTag("health-bar-chart-canvas").performTouchInput {
            click(Offset(width * 0.5f, height * 0.6f))
        }
        composeRule.waitForIdle()
        composeRule.onNodeWithText("12,345").assertIsDisplayed()
        composeRule.onNodeWithText("2026/12/12").assertIsDisplayed()

        // スクリーンショット保存（吹き出し＋平均歩数カードの線と文字の非重複確認用）
        val bmp = InstrumentationRegistry.getInstrumentation().uiAutomation.takeScreenshot()
        FileOutputStream(File(context.getExternalFilesDir(null), "health-arrow-tap-and-avg.png")).use {
            bmp.compress(Bitmap.CompressFormat.PNG, 100, it)
        }
        bmp.recycle()
    }

    @Test
    fun summarySwipeSwitchesPeriodAndDismissRestoresAverageCleanly() {
        val today = LocalDate.of(2026, 12, 22)
        val records = listOf(
            RunRecord("2026-12-12", steps = 12_345, distanceMeters = 8_600.0, calories = 300.0),
            RunRecord("2026-12-20", steps = 34_329, distanceMeters = 24_030.0, calories = 810.0),
        )

        composeRule.setContent {
            EssentialTheme(darkTheme = true) {
                var offset by remember { mutableIntStateOf(0) }
                val chartData = remember(offset) {
                    HealthAnalytics.buildChartData(records, HealthMetric.Steps, HealthPeriod.Week, today, offset)
                }
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(Color.Black)
                        .padding(horizontal = 16.dp, vertical = 48.dp),
                ) {
                    HealthBarChart(
                        data = chartData,
                        dark = true,
                        onPeriodOffsetChange = { offset = it.coerceAtMost(0) },
                    )
                }
            }
        }

        // 平均サマリー欄を右スワイプして先週へ移動
        composeRule.onNodeWithTag("health-summary-swipe-area").performTouchInput { swipeRight() }
        composeRule.waitForIdle()
        composeRule.onNodeWithText("2026年12月9日〜15日").assertIsDisplayed()

        // 平均サマリー欄を左スワイプして今週へ戻る
        composeRule.onNodeWithTag("health-summary-swipe-area").performTouchInput { swipeLeft() }
        composeRule.waitForIdle()
        composeRule.onNodeWithText("2026年12月16日〜22日").assertIsDisplayed()
    }

    @Test
    fun barChartSwipeSwitchesPeriodForWeekAndDayAndSelectedDragScrubs() {
        val today = LocalDate.of(2026, 12, 22)
        val records = listOf(
            RunRecord("2026-12-12", steps = 12_345, distanceMeters = 8_600.0, calories = 300.0),
            RunRecord("2026-12-15", steps = 9_876, distanceMeters = 6_900.0, calories = 240.0),
            RunRecord("2026-12-21", steps = 5_432, distanceMeters = 3_800.0, calories = 130.0),
            RunRecord("2026-12-22", steps = 8_765, distanceMeters = 6_100.0, calories = 210.0),
        )

        composeRule.setContent {
            EssentialTheme(darkTheme = true) {
                var period by remember { androidx.compose.runtime.mutableStateOf(HealthPeriod.Week) }
                var offset by remember(period) { mutableIntStateOf(0) }
                val chartData = remember(period, offset) {
                    HealthAnalytics.buildChartData(records, HealthMetric.Steps, period, today, offset)
                }
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(Color.Black)
                        .padding(horizontal = 16.dp, vertical = 48.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    HealthPeriodSelector(
                        selected = period,
                        dark = true,
                        onSelect = { period = it },
                    )
                    HealthBarChart(
                        data = chartData,
                        dark = true,
                        onPeriodOffsetChange = { offset = it.coerceAtMost(0) },
                    )
                }
            }
        }

        // 1) 週：未選択時に棒グラフの黒い部分を右スワイプ → 先週、左スワイプ → 今週
        composeRule.onNodeWithTag("health-bar-chart-canvas").performTouchInput { swipeRight() }
        composeRule.waitForIdle()
        composeRule.onNodeWithText("2026年12月9日〜15日").assertIsDisplayed()

        composeRule.onNodeWithTag("health-bar-chart-canvas").performTouchInput { swipeLeft() }
        composeRule.waitForIdle()
        composeRule.onNodeWithText("2026年12月16日〜22日").assertIsDisplayed()

        // 2) 選択中は横ドラッグしても期間移動せず、バーの選択吹き出しが追従する
        composeRule.onNodeWithTag("health-bar-chart-canvas").performTouchInput { swipeRight() }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("health-bar-chart-canvas").performTouchInput {
            click(Offset(width * 0.5f, height * 0.6f))
        }
        composeRule.waitForIdle()
        composeRule.onNodeWithText("12,345").assertIsDisplayed()
        composeRule.onNodeWithText("2026/12/12").assertIsDisplayed()

        composeRule.onNodeWithTag("health-bar-chart-canvas").performTouchInput {
            swipeRight(startX = width * 0.5f, endX = width * 0.93f)
        }
        composeRule.waitForIdle()
        // 右端（2026/12/15）へスクラブしても先週のまま変わらず、9,876 と 2026/12/15 が表示される
        composeRule.onNodeWithText("9,876").assertIsDisplayed()
        composeRule.onNodeWithText("2026/12/15").assertIsDisplayed()

        // 3) 日：未選択時に棒グラフの黒い部分を右スワイプ → 前日、左スワイプ → 今日
        composeRule.onNodeWithTag("health-period-日").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithText("2026年12月22日").assertIsDisplayed()

        composeRule.onNodeWithTag("health-bar-chart-canvas").performTouchInput { swipeRight() }
        composeRule.waitForIdle()
        composeRule.onNodeWithText("2026年12月21日").assertIsDisplayed()

        composeRule.onNodeWithTag("health-bar-chart-canvas").performTouchInput { swipeLeft() }
        composeRule.waitForIdle()
        composeRule.onNodeWithText("2026年12月22日").assertIsDisplayed()
    }
}
