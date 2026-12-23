package jp.essential.app.profile

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class AppProgressRulesTest {
    @Test
    fun `Block Blastは最終スコアの10分の1を四捨五入する`() {
        assertEquals(12, blockBlastXp(123))
        assertEquals(13, blockBlastXp(125))
        assertEquals(0, blockBlastXp(0))
    }

    @Test
    fun `マインスイーパーは盤面サイズごとのXPを返す`() {
        assertEquals(35, minesweeperXp(8, 8))
        assertEquals(42, minesweeperXp(9, 9))
        assertEquals(50, minesweeperXp(12, 12))
        assertEquals(100, minesweeperXp(12, 24))
        assertEquals(0, minesweeperXp(10, 10))
    }

    @Test
    fun `最大レベルは70で同じ計算式で69まで必要XPが増え70にカスタム背景報酬がある`() {
        assertEquals(70, MAX_APP_LEVEL)
        assertTrue(requiredAppXp(60) > 0)
        assertTrue(requiredAppXp(69) > requiredAppXp(60))
        assertEquals(0, requiredAppXp(70))
        val level70 = calculateAppLevel(maxAppLevelMinXp)
        assertEquals(70, level70.level)
        assertEquals(1f, level70.progress, 0.0001f)
        assertTrue(appRewards.any { it.level == 70 })
    }
}
