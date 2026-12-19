package jp.essential.app

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class AppIconManagerTest {
    @Test
    fun legacyDefaultsResolveToCoolMistLightBackground() {
        val default = AppIconManager.defaultBackground
        assertEquals(listOf(default), AppIconManager.options.filter { it.unlockLevel == 0 })
        assertEquals(default, AppIconManager.optionForId("default_light"))
        assertEquals(default, AppIconManager.optionForId("default_dark"))
        assertArrayEquals(intArrayOf(0xFFF5F7FC.toInt(), 0xFFE8EEF7.toInt()), default.backgroundColors(dark = false))
    }

    @Test
    fun launcherClassNameUsesManifestNamespace() {
        assertEquals(
            "jp.essential.app.LightLauncher",
            AppIconManager.launcherClassName(".LightLauncher"),
        )
    }

    @Test
    fun launcherClassNameRejectsRelativeNameWithoutDot() {
        assertThrows(IllegalArgumentException::class.java) {
            AppIconManager.launcherClassName("LightLauncher")
        }
    }

    @Test
    fun taskDescriptionIconResMatchesAppearanceMode() {
        assertEquals(R.drawable.essential_icon, AppIconManager.taskDescriptionIconRes(dark = false))
        assertEquals(R.drawable.essential_icon_dark, AppIconManager.taskDescriptionIconRes(dark = true))
        assertEquals(R.mipmap.ic_essential_app, AppIconManager.launcherIconRes(dark = false))
        assertEquals(R.mipmap.ic_essential_app_dark, AppIconManager.launcherIconRes(dark = true))
    }
}
