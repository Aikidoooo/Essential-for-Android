package jp.essential.app.feature.run

import android.content.Context
import android.content.Intent
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import androidx.test.platform.app.InstrumentationRegistry
import jp.essential.app.MainActivity
import jp.essential.app.ui.GlisseButton
import jp.essential.app.ui.GlisseButtonVariant
import jp.essential.app.ui.GlisseControlSize
import jp.essential.app.ui.GlisseIconButton
import jp.essential.app.ui.theme.EssentialTheme
import org.junit.Assert.assertNotNull
import org.junit.Rule
import org.junit.Test
import java.io.File
import java.time.LocalDate

/**
 * Health 詳細画面（日・月・6か月・年 × 未選択／選択）および Glisse ボタン／セグメント、
 * どすこいの背景描画をエミュレーターの実スクリーンショットで目視検証するテスト。
 */
class HealthVisualSnapshotTest {
    @get:Rule val compose = createEmptyComposeRule()

    @Test fun capturesAllHealthPeriodsUnselectedAndSelected() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val today = LocalDate.of(2026, 12, 21)
        val fixture = listOf(
            RunRecord("2025-06-10", steps = 5_044, distanceMeters = 3_300.0, calories = 100.0),
            RunRecord("2026-01-12", steps = 4_400),
            RunRecord("2026-02-15", steps = 4_900),
            RunRecord("2026-03-10", steps = 9_600),
            RunRecord("2026-04-08", steps = 5_100),
            RunRecord("2026-05-14", steps = 7_400),
            RunRecord("2026-06-20", steps = 3_000),
            RunRecord("2026-07-02", steps = 5_600),
            RunRecord("2026-07-09", steps = 4_400),
            RunRecord("2026-07-16", steps = 6_200),
            RunRecord("2026-07-23", steps = 10_600),
            RunRecord("2026-07-30", steps = 4_800),
            RunRecord("2026-08-06", steps = 5_200),
            RunRecord("2026-08-13", steps = 13_000),
            RunRecord("2026-08-20", steps = 3_200),
            RunRecord("2026-08-27", steps = 3_100),
            RunRecord("2026-09-03", steps = 11_400),
            RunRecord("2026-09-10", steps = 5_600),
            RunRecord("2026-09-17", steps = 12_200),
            RunRecord("2026-09-24", steps = 4_700),
            RunRecord("2026-10-01", steps = 1_500),
            RunRecord("2026-10-08", steps = 6_000),
            RunRecord("2026-10-15", steps = 5_100),
            RunRecord("2026-11-05", steps = 13_800),
            RunRecord("2026-11-12", steps = 7_800),
            RunRecord("2026-11-21", steps = 8_200),
            RunRecord("2026-11-22", steps = 3_900),
            RunRecord("2026-12-03", steps = 28_600),
            RunRecord("2026-12-12", steps = 29_100),
            RunRecord("2026-12-15", steps = 3_900),
            RunRecord("2026-12-18", steps = 29_600),
            RunRecord("2026-12-20", steps = 34_201, distanceMeters = 21_500.0, calories = 610.0),
            RunRecord(
                date = "2026-12-21",
                steps = 15_143,
                distanceMeters = 9_900.0,
                calories = 285.0,
                hourlySteps = mapOf(
                    17 to 1_800L,
                    18 to 2_600L,
                    19 to 4_300L,
                    20 to 3_400L,
                    21 to 1_973L,
                    23 to 1_070L,
                ),
            ),
        )
        val highlights = HealthAnalytics.buildHighlights(fixture, HealthMetric.Steps, today)

        data class Shot(val name: String, val period: HealthPeriod, val dark: Boolean, val selectedIndex: Int?)
        val shots = listOf(
            Shot("health-ref-day-unselected.png", HealthPeriod.Day, true, null),
            Shot("health-ref-day-selected.png", HealthPeriod.Day, true, 23),
            Shot("health-ref-month-unselected.png", HealthPeriod.Month, true, null),
            Shot("health-ref-month-selected.png", HealthPeriod.Month, true, 29),
            Shot("health-ref-6m-unselected.png", HealthPeriod.SixMonths, true, null),
            Shot("health-ref-6m-selected.png", HealthPeriod.SixMonths, true, 25),
            Shot("health-ref-year-unselected.png", HealthPeriod.Year, true, null),
            Shot("health-ref-year-selected.png", HealthPeriod.Year, true, 11),
            Shot("health-ref-light.png", HealthPeriod.SixMonths, false, 25),
        )

        ActivityScenario.launch<MainActivity>(Intent(context, MainActivity::class.java)).use { scenario ->
            for (shot in shots) {
                val chart = HealthAnalytics.buildChartData(fixture, HealthMetric.Steps, shot.period, today)
                val dark = shot.dark
                scenario.onActivity { activity ->
                    activity.setContent {
                        EssentialTheme(darkTheme = dark) {
                            Box(
                                Modifier
                                    .fillMaxSize()
                                    .background(HealthPalette.screenBackground(dark))
                                    .statusBarsPadding(),
                            ) {
                                Column(Modifier.fillMaxSize()) {
                                    // Glisse トップバー
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(horizontal = 16.dp, vertical = 10.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                    ) {
                                        GlisseIconButton(onClick = {}, dark = dark) {
                                            Text("<", fontSize = 18.sp, fontWeight = FontWeight.Medium, color = HealthPalette.primaryInk(dark))
                                        }
                                        Text(
                                            text = "歩数",
                                            fontSize = 17.sp,
                                            fontWeight = FontWeight.SemiBold,
                                            color = HealthPalette.primaryInk(dark),
                                            textAlign = TextAlign.Center,
                                            modifier = Modifier.weight(1f),
                                        )
                                        GlisseIconButton(onClick = {}, dark = dark) {
                                            Text("+", fontSize = 20.sp, fontWeight = FontWeight.Medium, color = HealthPalette.primaryInk(dark))
                                        }
                                    }
                                    LazyColumn(
                                        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 24.dp),
                                        verticalArrangement = Arrangement.spacedBy(14.dp),
                                    ) {
                                        item {
                                            HealthPeriodSelector(shot.period, dark, onSelect = {})
                                        }
                                        item {
                                            HealthBarChart(chart, dark, initialSelectedIndex = shot.selectedIndex)
                                        }
                                        item {
                                            val pillShape = RoundedCornerShape(999.dp)
                                            Row(
                                                modifier = Modifier
                                                    .fillMaxWidth()
                                                    .clip(pillShape)
                                                    .background(HealthPalette.screenBackground(dark), pillShape)
                                                    .border(1.dp, HealthPalette.hairline(dark), pillShape)
                                                    .padding(horizontal = 20.dp, vertical = 14.dp),
                                                verticalAlignment = Alignment.CenterVertically,
                                                horizontalArrangement = Arrangement.SpaceBetween,
                                            ) {
                                                Text("トレンド", fontSize = 15.sp, fontWeight = FontWeight.Medium, color = HealthPalette.primaryInk(dark))
                                                Text(
                                                    text = chart.trendStatus.label,
                                                    fontSize = 15.sp,
                                                    fontWeight = FontWeight.Medium,
                                                    color = HealthPalette.secondaryInk(dark),
                                                )
                                            }
                                        }
                                        item {
                                            Row(
                                                modifier = Modifier.fillMaxWidth(),
                                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                                            ) {
                                                GlisseButton(
                                                    onClick = {},
                                                    dark = dark,
                                                    variant = GlisseButtonVariant.Glass,
                                                    controlSize = GlisseControlSize.Md,
                                                    modifier = Modifier.weight(1f),
                                                ) { Text("ガラスボタン") }
                                                GlisseButton(
                                                    onClick = {},
                                                    dark = dark,
                                                    variant = GlisseButtonVariant.Filled,
                                                    controlSize = GlisseControlSize.Md,
                                                    tint = HealthPalette.activityCoral,
                                                    modifier = Modifier.weight(1f),
                                                ) { Text("レポートを共有", color = Color.White) }
                                            }
                                        }
                                        item {
                                            Text(
                                                text = "ハイライト",
                                                fontSize = 22.sp,
                                                fontWeight = FontWeight.Bold,
                                                color = HealthPalette.primaryInk(dark),
                                            )
                                        }
                                        highlights.yearly?.let {
                                            item { HealthComparisonHighlightCard(it, dark) }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
                compose.waitForIdle()
                Thread.sleep(360)
                capture(context, shot.name)
            }
        }
        assertNotNull(highlights.weekly)
    }

    @Test fun capturesHeroWidgetDarkAndLight() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val sample = RunRecord(
            date = "2026-12-22",
            steps = 36L,
            distanceMeters = 25.0,
            calories = 1.0,
            activeMillis = 0L,
        )
        ActivityScenario.launch<MainActivity>(Intent(context, MainActivity::class.java)).use { scenario ->
            for (dark in listOf(true, false)) {
                scenario.onActivity { activity ->
                    activity.setContent {
                        EssentialTheme(darkTheme = dark) {
                            Box(
                                Modifier
                                    .fillMaxSize()
                                    .background(HealthPalette.screenBackground(dark))
                                    .statusBarsPadding()
                                    .padding(16.dp),
                            ) {
                                HealthOverviewHeroWidget(
                                    record = sample,
                                    dailyGoal = 8_000L,
                                    dark = dark,
                                    onOpenMetric = {},
                                )
                            }
                        }
                    }
                }
                compose.waitForIdle()
                Thread.sleep(400)
                capture(context, if (dark) "health-hero-dark.png" else "health-hero-light.png")
            }
        }
    }

    private fun capture(context: Context, name: String) {
        compose.waitForIdle()
        val bitmap = InstrumentationRegistry.getInstrumentation().uiAutomation.takeScreenshot()
        File(context.getExternalFilesDir(null), name).outputStream().use {
            bitmap.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it)
        }
        bitmap.recycle()
    }
}
