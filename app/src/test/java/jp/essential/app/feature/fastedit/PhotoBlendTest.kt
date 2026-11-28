package jp.essential.app.feature.fastedit

import org.junit.Assert.*
import org.junit.Test

class PhotoBlendTest {
    @Test fun dissolveAppearsBesideNormalWithoutReorderingSavedModes() {
        assertEquals(listOf(PhotoBlendMode.Normal,PhotoBlendMode.Dissolve),photoBlendModeMenuEntries.take(2))
        assertEquals(PhotoBlendMode.entries,photoBlendModeMenuEntries.sortedBy { PhotoBlendMode.entries.indexOf(it) })
        assertTrue(PhotoBlendMode.Dissolve.usesPixelBlend)
        assertFalse(PhotoBlendMode.Dissolve.usesRgbBlend)
    }
    @Test fun totalColorComparisonKeepsOneRgbAndUsesBaseForEqualTotals() {
        val green=0xff00c800.toInt();val purple=0xff780078.toInt()
        assertEquals(green,compositePhotoBlend(green,purple,PhotoBlendMode.DarkerColor))
        assertEquals(purple,compositePhotoBlend(green,purple,PhotoBlendMode.LighterColor))
        assertNotEquals(green,compositePhotoBlend(green,purple,PhotoBlendMode.Darken))
        val sameTotal=0xff640064.toInt()
        for(mode in listOf(PhotoBlendMode.DarkerColor,PhotoBlendMode.LighterColor)) {
            assertEquals(green,compositePhotoBlend(green,sameTotal,mode))
            assertTrue(mode.usesRgbBlend);assertFalse(mode.isNonSeparable)
            assertEquals(0x80780078.toInt(),compositePhotoBlend(0,0x80780078.toInt(),mode))
        }
    }
    @Test fun nonSeparableChromaticVectorsAndClippedColorsMatchKnownValues() {
        val base=0xff336699.toInt();val source=0xffcc3366.toInt()
        val expected=mapOf(PhotoBlendMode.Hue to 0xffa03a5c.toInt(),PhotoBlendMode.Saturation to 0xff1e6bb7.toInt(),
            PhotoBlendMode.Color to 0xffc2295c.toInt(),PhotoBlendMode.Luminosity to 0xff3d70a3.toInt())
        fun near(expected:Int,actual:Int) { for(shift in listOf(16,8,0))assertEquals((expected ushr shift and 255).toDouble(),(actual ushr shift and 255).toDouble(),1.0) }
        expected.forEach { (mode,color) -> near(color,compositePhotoBlend(base,source,mode)) }
        near(0xff8a8aff.toInt(),compositePhotoBlend(0xff00ff00.toInt(),0xff0000ff.toInt(),PhotoBlendMode.Color))
        near(0xff5e0000.toInt(),compositePhotoBlend(0xff0000ff.toInt(),0xffff0000.toInt(),PhotoBlendMode.Color))
    }
    @Test fun nonSeparableModesPreserveRequestedLuminanceForCornersAndGray() {
        fun lum(color:Int)=.3*(color ushr 16 and 255)+.59*(color ushr 8 and 255)+.11*(color and 255)
        val colors=listOf(0xff000000,0xffffffff,0xffff0000,0xff00ff00,0xff0000ff,0xff808080,0xff336699).map { it.toInt() }
        for(base in colors)for(source in colors)for(mode in PhotoBlendMode.entries.filter { it.isNonSeparable }) {
            val result=compositePhotoBlend(base,source,mode)
            assertEquals(255,result ushr 24)
            assertEquals(mode.name,lum(if(mode==PhotoBlendMode.Luminosity)source else base),lum(result),.6)
        }
    }
    @Test fun channelExamplesAndSingularEndpointsStayFinite() {
        val expected=listOf(.75f,.1875f,.8125f,.375f,.25f,.75f,0f,1f,.375f,.625f,.5f,.625f)
        PhotoBlendMode.entries.take(12).forEachIndexed { index,mode ->
            assertEquals(mode.name,expected[index],photoBlendChannel(.25f,.75f,mode),.00001f)
            for(base in listOf(0f,.1f,.25f,.5f,.9f,1f))for(source in listOf(0f,.1f,.5f,.9f,1f))
                assertTrue(mode.name,photoBlendChannel(base,source,mode).let { it.isFinite() && it in 0f..1f })
        }
        assertEquals(1f,photoBlendChannel(1f,0f,PhotoBlendMode.ColorBurn),0f)
        assertEquals(0f,photoBlendChannel(0f,1f,PhotoBlendMode.ColorDodge),0f)
    }
    @Test fun transparentEdgesAndPartialAlphaUseSourceOver() {
        for(mode in PhotoBlendMode.entries) {
            assertEquals(0x80554433.toInt(),compositePhotoBlend(0x80554433.toInt(),0x00ffffff,mode))
            val onTransparent=compositePhotoBlend(0,0x80aabbcc.toInt(),mode)
            if(mode==PhotoBlendMode.Dissolve)assertTrue(onTransparent==0 || onTransparent==0xffaabbcc.toInt())
            else assertEquals(0x80aabbcc.toInt(),onTransparent)
            val mixed=compositePhotoBlend(0x80000000.toInt(),0x80ffffff.toInt(),mode)
            if(mode==PhotoBlendMode.Dissolve)assertTrue(mixed==0x80000000.toInt() || mixed==0xffffffff.toInt())
            else assertEquals(192,mixed ushr 24)
        }
        val mixed=compositePhotoBlend(0x80000000.toInt(),0x80ffffff.toInt(),PhotoBlendMode.Difference)
        assertEquals(170,mixed and 255)
    }
    @Test fun dissolveUsesStableSpatialNoiseAndOpacityAsCoverage() {
        assertFalse(photoDissolveChoosesSource(0,10,20,30))
        assertTrue(photoDissolveChoosesSource(255,10,20,30))
        assertEquals(photoDissolveChoosesSource(128,10,20,30),photoDissolveChoosesSource(128,10,20,30))
        assertNotEquals(photoDissolveChoosesSource(128,10,20,30),photoDissolveChoosesSource(128,11,20,30))
        var selected=0
        for(y in 0 until 256)for(x in 0 until 256)if(photoDissolveChoosesSource(128,x,y,0x52a9))selected++
        assertTrue("分布が偏りすぎています: $selected",selected in 31500..34036)
        val base=0x80406080.toInt();val source=0x80a0c0e0.toInt()
        for(y in 0 until 32)for(x in 0 until 32) {
            val expected=if(photoDissolveChoosesSource(128,x,y,77))0xffa0c0e0.toInt() else base
            assertEquals(expected,compositePhotoBlend(base,source,PhotoBlendMode.Dissolve,x,y,77))
        }
    }
    @Test fun extendedModesHaveKnownMidpointsNeutralValuesAndFiniteEndpoints() {
        val expected=mapOf(PhotoBlendMode.LinearBurn to 0f,PhotoBlendMode.LinearDodge to 1f,
            PhotoBlendMode.LinearLight to .75f,PhotoBlendMode.VividLight to .5f,PhotoBlendMode.PinLight to .5f,
            PhotoBlendMode.HardMix to 1f,PhotoBlendMode.Subtract to 0f,PhotoBlendMode.Divide to 1f/3)
        for((mode,value) in expected) {
            assertFalse(mode.isNonSeparable);assertTrue(mode.usesPixelBlend)
            assertEquals(mode.name,value,photoBlendChannel(.25f,.75f,mode),.00001f)
            for(base in listOf(0f,.25f,.5f,.75f,1f))for(source in listOf(0f,.25f,.5f,.75f,1f))
                assertTrue(mode.name,photoBlendChannel(base,source,mode).let { it.isFinite() && it in 0f..1f })
        }
        for(base in listOf(0f,.25f,.5f,1f)) {
            assertEquals(base,photoBlendChannel(base,.5f,PhotoBlendMode.LinearLight),0f)
            assertEquals(base,photoBlendChannel(base,.5f,PhotoBlendMode.VividLight),0f)
            assertEquals(base,photoBlendChannel(base,1f,PhotoBlendMode.Divide),0f)
        }
    }
}
