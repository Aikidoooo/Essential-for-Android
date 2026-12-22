package jp.essential.app.feature.run

import jp.essential.app.R
import org.junit.Assert.assertEquals
import org.junit.Test

/** Health 歩数ウィジェットの外観モード判定・サイズ別レイアウト解決を検証する単体テスト。 */
class HealthStepWidgetThemeTest {

    @Test
    fun fromIdResolvesKnownModesAndDefaultsToSystem() {
        assertEquals(HealthWidgetThemeMode.System, HealthWidgetThemeMode.fromId("system"))
        assertEquals(HealthWidgetThemeMode.Light, HealthWidgetThemeMode.fromId("light"))
        assertEquals(HealthWidgetThemeMode.Dark, HealthWidgetThemeMode.fromId("dark"))
        assertEquals(HealthWidgetThemeMode.System, HealthWidgetThemeMode.fromId(null))
        assertEquals(HealthWidgetThemeMode.System, HealthWidgetThemeMode.fromId("unknown"))
    }

    @Test
    fun labelsMatchExpectedJapaneseNames() {
        assertEquals("自動", HealthWidgetThemeMode.System.label)
        assertEquals("ライト", HealthWidgetThemeMode.Light.label)
        assertEquals("ダーク", HealthWidgetThemeMode.Dark.label)
    }

    @Test
    fun resolveLayoutResMapsSizeAndThemeAccurately() {
        assertEquals(
            R.layout.widget_health_steps_light,
            HealthStepWidgetUpdater.resolveLayoutRes(HealthWidgetSize.Size4x2, isDark = false),
        )
        assertEquals(
            R.layout.widget_health_steps_dark,
            HealthStepWidgetUpdater.resolveLayoutRes(HealthWidgetSize.Size4x2, isDark = true),
        )
        assertEquals(
            R.layout.widget_health_steps_2x2_light,
            HealthStepWidgetUpdater.resolveLayoutRes(HealthWidgetSize.Size2x2, isDark = false),
        )
        assertEquals(
            R.layout.widget_health_steps_2x2_dark,
            HealthStepWidgetUpdater.resolveLayoutRes(HealthWidgetSize.Size2x2, isDark = true),
        )
    }
}
