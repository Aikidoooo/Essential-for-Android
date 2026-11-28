package jp.essential.app.feature.fastedit

import org.junit.Assert.*
import org.junit.Test

class PhotoSelectionOutlineTest {
    private fun alpha(color:Int)=color ushr 24
    private fun red(color:Int)=color ushr 16 and 255
    private fun blue(color:Int)=color and 255

    @Test fun selectedEdgeUsesHighContrastAndInteriorKeepsMostImageVisible() {
        val edge=photoSelectionOutlinePixel(255,255,0,255,255)
        val interior=photoSelectionOutlinePixel(255,255,255,255,255)
        assertEquals(232,alpha(edge))
        assertTrue(blue(edge)>red(edge))
        assertEquals(24,alpha(interior))
        assertTrue(blue(interior)>red(interior))
    }

    @Test fun featherBoundaryUsesFinalCoverageThresholdAndOutsideStaysTransparent() {
        val feathered=photoSelectionOutlinePixel(160,255,80,255,255)
        val belowThreshold=photoSelectionOutlinePixel(127,255,0,255,255)
        assertEquals(232,alpha(feathered))
        assertEquals(0,belowThreshold)
    }
}
