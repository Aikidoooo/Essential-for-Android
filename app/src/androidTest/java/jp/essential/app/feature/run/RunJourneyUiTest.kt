package jp.essential.app.feature.run

import android.content.Context
import android.content.ContextWrapper
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.Surface
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.test.core.app.ApplicationProvider
import androidx.test.platform.app.InstrumentationRegistry
import jp.essential.app.ui.theme.EssentialTheme
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import java.io.File
import kotlin.math.PI
import kotlin.math.sqrt

class RunJourneyUiTest {
    @get:Rule val compose = createComposeRule()
    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val regions by lazy { runBlocking { loadRunMap(context) } }
    private val prefectures get() = regions.map { it.prefecture }
    private val tokyo get() = prefectures.first { it.id == 13 }
    private fun screenshot(name: String) {
        compose.waitForIdle()
        Thread.sleep(450)
        val bitmap = InstrumentationRegistry.getInstrumentation().uiAutomation.takeScreenshot()
        File(context.getExternalFilesDir(null), name).outputStream().use { bitmap.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it) }
        bitmap.recycle()
    }
    @Test fun partialCircleAndDashboardDark() {
        assertEquals(47, regions.size)
        assertTrue(regions.all { it.prefecture.areaKm2 > 100 && !it.path.isEmpty && it.radii.size == 101 })
        val journey = RunJourney(distanceKm = sqrt(4 * PI * tokyo.areaKm2 * .62))
        compose.setContent {
            EssentialTheme(darkTheme = true) {
                Surface {
                    LazyColumn(Modifier.fillMaxSize().padding(16.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                        item { RunDashboard(RunRecord("2026-10-24", 2214, 1328.0, 100.0, activeMillis = 19 * 60000)) }
                        item { RunMapPanel(regions, journey) {} }
                    }
                }
            }
        }
        compose.onNodeWithText("2214").assertIsDisplayed()
        compose.onNodeWithText("28%").assertIsDisplayed()
        compose.onNodeWithText("19").assertIsDisplayed()
        compose.onNodeWithText("62.0%").assertIsDisplayed()
        compose.onNodeWithText("神奈川県 →").assertDoesNotExist()
        screenshot("run-game-partial-dark.png")
        compose.onNodeWithContentDescription("日本地図", substring = true).performTouchInput {
            pinch(center + Offset(-35f, 0f), center + Offset(35f, 0f),
                center + Offset(-100f, 0f), center + Offset(100f, 0f), 400)
        }
        compose.onNodeWithText("全体").assertIsDisplayed().performClick()
        compose.onNodeWithText("全体").assertDoesNotExist()
        val map = compose.onNodeWithContentDescription("日本地図", substring = true)
        // 等倍でも一本指だけで動き、二本指に切り替えた後も同じ操作を継続できる。
        map.performTouchInput { swipe(center, center + Offset(65f, -80f), 400) }
        assertEquals(1f, map.fetchSemanticsNode().config[RunMapZoom], .001f)
        assertTrue(map.fetchSemanticsNode().config[RunMapPan].getDistance() > 40f)
        map.performTouchInput {
            pinch(center + Offset(-35f, 0f), center + Offset(35f, 0f),
                center + Offset(-90f, 0f), center + Offset(90f, 0f), 400)
        }
        val zoom = map.fetchSemanticsNode().config[RunMapZoom]
        val pan = map.fetchSemanticsNode().config[RunMapPan]
        assertTrue(zoom > 1.1f)
        map.performTouchInput { swipe(center, center + Offset(-70f, 60f), 400) }
        assertEquals(zoom, map.fetchSemanticsNode().config[RunMapZoom], .001f)
        assertTrue((map.fetchSemanticsNode().config[RunMapPan] - pan).getDistance() > 40f)
        compose.onNodeWithText("全体").performClick()
        assertEquals(Offset.Zero, map.fetchSemanticsNode().config[RunMapPan])
    }
    @Test fun completedTokyoUnlocksOnlyNeighborsAndAllowsTravelLight() {
        var state by mutableStateOf(RunJourney(distanceKm = sqrt(4 * PI * tokyo.areaKm2 * 1.01)).settle(prefectures))
        compose.setContent {
            EssentialTheme(darkTheme = false) {
                Surface {
                    LazyColumn(Modifier.fillMaxSize().padding(16.dp)) {
                        item { RunMapPanel(regions, state) { state = state.move(it, prefectures) } }
                    }
                }
            }
        }
        compose.onNodeWithText("1 / 47").assertIsDisplayed()
        compose.onNodeWithText("北海道 →").assertDoesNotExist()
        compose.onNodeWithText("神奈川県 →").performScrollTo().performClick()
        compose.onNodeWithText("神奈川県").assertIsDisplayed()
        compose.onNodeWithText("東京都 ↩").assertDoesNotExist()
        assertEquals(setOf(13), state.completed)
        screenshot("run-game-kanagawa-light.png")
    }
    @Test fun migrationKeepsAllDaysAndSavingSameStepsCannotAwardTwice() {
        val name = "run_journey_test_${java.util.UUID.randomUUID()}"
        val isolated = object : ContextWrapper(context) {
            override fun getSharedPreferences(ignored: String, mode: Int) = context.getSharedPreferences(name, mode)
        }
        try {
            val store = RunStore(isolated)
            repeat(35) { index -> store.save(RunRecord(java.time.LocalDate.of(2026, 9, 1).plusDays(index.toLong()).toString(),
                distanceMeters = 1000.0, memo = "保持")) }
            val migrated = store.journey(prefectures)
            assertEquals(35.0, migrated.distanceKm, .000001)
            store.saveJourney(migrated)
            val today = RunRecord("2026-10-24", distanceMeters = 1328.0, activeMillis = 1140000)
            val state = store.saveWalking(today, prefectures)
            assertEquals(36.328, state.distanceKm, .000001)
            assertEquals(state, store.saveWalking(today, prefectures))
            val restored = RunStore(isolated)
            assertEquals(state, restored.journey(prefectures))
            assertEquals(1140000L, restored.read(today.date).activeMillis)
            assertEquals("保持", restored.read("2026-09-01").memo)
            val selected = RunJourney(distanceKm = sqrt(4 * PI * tokyo.areaKm2 * 1.01))
                .settle(prefectures).move(14, prefectures)
            restored.saveJourney(selected)
            assertEquals(selected, RunStore(isolated).journey(prefectures))
        } finally { context.deleteSharedPreferences(name) }
    }

    @Test fun twoThousandStepsShowsQuarterOf8000Goal() {
        val sample = RunRecord("2026-11-29", activeMillis = 20 * 60_000L)
            .addSteps(2000L, strideCm = 70.0, weightKg = 60.0)
        compose.setContent {
            EssentialTheme(darkTheme = false) {
                Surface {
                    Box(Modifier.fillMaxWidth().padding(16.dp)) {
                        RunDashboard(sample)
                    }
                }
            }
        }
        compose.onNodeWithText("2000").assertIsDisplayed()
        compose.onNodeWithText("25%").assertIsDisplayed()
        compose.onNodeWithText("20").assertIsDisplayed()
        compose.onNodeWithText("42").assertIsDisplayed()
        compose.onNodeWithText("1400").assertIsDisplayed()
        compose.onNodeWithContentDescription("2000 steps、目標8000歩").assertIsDisplayed()
    }
}
