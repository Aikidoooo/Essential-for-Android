package jp.essential.app

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class AppIconManagerTest {
    @Test
    fun legacyDefaultsResolveToCoolMistLightAndPureBlackDarkBackground() {
        val default = AppIconManager.defaultBackground
        assertEquals(listOf(default), AppIconManager.options.filter { it.unlockLevel == 0 })
        assertEquals(default, AppIconManager.optionForId("default_light"))
        assertEquals(default, AppIconManager.optionForId("default_dark"))
        assertArrayEquals(intArrayOf(0xFFF5F7FC.toInt(), 0xFFE8EEF7.toInt()), default.backgroundColors(dark = false))
        assertArrayEquals(intArrayOf(0xFF000000.toInt(), 0xFF000000.toInt()), default.backgroundColors(dark = true))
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
    fun taskDescriptionIconResMatchesSelectedLauncherIcon() {
        assertEquals(R.drawable.essential_icon, AppIconManager.taskDescriptionIconRes(AppLauncherIcon.Light))
        assertEquals(R.drawable.essential_icon_dark, AppIconManager.taskDescriptionIconRes(AppLauncherIcon.Dark))
        assertEquals(R.mipmap.ic_essential_app, AppIconManager.launcherIconRes(AppLauncherIcon.Light))
        assertEquals(R.mipmap.ic_essential_app_dark, AppIconManager.launcherIconRes(AppLauncherIcon.Dark))
        assertEquals(AppLauncherIcon.Light, AppLauncherIcon.fromId("light"))
        assertEquals(AppLauncherIcon.Dark, AppLauncherIcon.fromId("dark"))
        assertEquals(".LightLauncher", AppLauncherIcon.Light.aliasName)
        assertEquals(".DarkLauncher", AppLauncherIcon.Dark.aliasName)
    }
}
