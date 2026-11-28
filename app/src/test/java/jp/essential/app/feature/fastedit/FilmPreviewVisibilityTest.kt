package jp.essential.app.feature.fastedit

import org.junit.Assert.assertEquals
import org.junit.Test

class FilmPreviewVisibilityTest {
    @Test fun initialInvisiblePreparationKeepsItsCarrierDrawable() {
        val visibility=FilmPreviewVisibility()
        repeat(3) { assertEquals(1f,visibility.carrierAlpha(0f),0f) }
        assertEquals(.01f,visibility.carrierAlpha(.01f),0f)
    }
    @Test fun hiddenVisibleVideoNeverExposesItsOldOpaqueFrame() {
        val visibility=FilmPreviewVisibility()
        listOf(1f,.2f,.001f,0f,0f,.02f,.6f,0f).forEach { alpha ->
            assertEquals(alpha,visibility.carrierAlpha(alpha),0f)
        }
    }
}
