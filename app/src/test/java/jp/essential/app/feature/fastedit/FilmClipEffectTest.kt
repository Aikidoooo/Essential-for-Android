package jp.essential.app.feature.fastedit

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class FilmClipEffectTest {
    @Test fun pixelateUsesShortSideAndClampsBlockToEncoderLimit() {
        assertEquals("", filmClipEffectFilter(FilmClipEffect.Pixelate, 0f, 240))
        assertEquals("pixelize=w=9:h=9", filmClipEffectFilter(FilmClipEffect.Pixelate, 50f, 240))
        assertEquals("pixelize=w=1024:h=1024", filmClipEffectFilter(FilmClipEffect.Pixelate, 100f, 20_000))
    }

    @Test fun cropScalesSpatialRadiusWithoutChangingIntensity() {
        val glow = FilmClipEffectFrame(FilmClipEffect.Glow, .6f, 1f)
        val bounds = FilmClipSampleBounds(.25f, .125f, .75f, .375f)
        val cropped = glow.forCrop(1920f, 720f, bounds, 0, false, false)
        assertEquals(glow.copy(spatialScale = .25f, sampleBounds = bounds), cropped)
        val shake = glow.copy(effect = FilmClipEffect.EasyShake)
        assertEquals(shake, shake.forCrop(1920f, 720f, bounds, 0, false, false))
    }

    @Test fun samplingBoundsUndoRotationAndReflection() {
        val bounds = FilmClipSampleBounds(1f / 8, 2f / 8, 4f / 8, 5f / 8)
        // 各行は回転ごとの左・上・右・下。列の順序は反転なし、左右、上下、両方。
        val expected = listOf(
            listOf("1245", "4275", "1346", "4376"),
            listOf("2457", "3467", "2154", "3164"),
            listOf("4376", "1346", "4275", "1245"),
            listOf("3164", "2154", "3467", "2457"),
        )
        expected.forEachIndexed { rotation, combinations ->
            combinations.forEachIndexed { reflections, edges ->
                val (left, top, right, bottom) = edges.map { it.digitToInt() / 8f }
                assertEquals(
                    "回転=$rotation、反転=$reflections",
                    FilmClipSampleBounds(left, top, right, bottom),
                    bounds.toSource(rotation, mirror = reflections and 1 != 0, flip = reflections and 2 != 0),
                )
            }
        }
    }

    @Test fun directionalBlurKeepsOutputAxisAfterRotationAndReflection() {
        val bounds = FilmClipSampleBounds(.25f, .125f, .75f, .375f)
        val effects = listOf(FilmClipEffect.HorizontalBlur, FilmClipEffect.VerticalBlur)
        for (rotation in 0..3) for (mirror in listOf(false, true)) for (flip in listOf(false, true)) {
            for ((index, effect) in effects.withIndex()) {
                val transformed = FilmClipEffectFrame(effect, .75f).forCrop(640f, 480f, bounds, rotation, mirror, flip)
                assertEquals(effects[(index + rotation) % 2], transformed.effect)
                assertEquals(bounds.toSource(rotation, mirror, flip), transformed.sampleBounds)
                assertEquals(.25f, transformed.spatialScale, 0f)
                assertEquals(.75f, transformed.intensity, 0f)
            }
        }
    }

    @Test fun glowUsesIntensityAndKeepsTheAlphaPlane() {
        assertEquals("", filmClipEffectFilter(FilmClipEffect.Glow, 0f))
        val glow = filmClipEffectFilter(FilmClipEffect.Glow, 40f, 160)
        assertTrue(glow.contains("avgblur=sizeX=4:sizeY=4"))
        assertTrue(glow.contains("0.55*0.400000"))
        assertTrue(glow.endsWith(":c3_expr=A"))
    }

    @Test fun finishingFiltersKeepGrainAndVignetteAfterClipEffect() {
        val settings = FastEditSettings(
            clipEffect = FilmClipEffect.Blur, clipEffectIntensity = 80f, vignette = .5f, grain = .5f,
        )
        assertEquals(listOf(
            filmClipEffectFilter(FilmClipEffect.Blur, 80f), filmVignetteFilter(.5f), filmGrainFilter(.5f),
        ), filmClipFinishingFilters(settings))
        assertEquals(emptyList<String>(), filmClipFinishingFilters(FastEditSettings()))
    }

    @Test
    fun blurUsesClipIntensityInPreviewAndExport() {
        val settings = FastEditSettings(clipEffect = FilmClipEffect.Blur, clipEffectIntensity = 50f)
        assertEquals(FilmClipEffectFrame(FilmClipEffect.Blur, .5f, 0f), filmClipEffectAtOutput(settings, 0f))
        assertEquals(
            "avgblur=sizeX=9:sizeY=9",
            filmClipEffectFilter(settings.clipEffect, settings.clipEffectIntensity)
        )
        assertEquals("", filmClipEffectFilter(FilmClipEffect.Blur, 0f))
    }

    @Test fun disabledEffectDoesNotAlterPreviewOrExport() {
        assertEquals("", filmClipEffectFilter(FilmClipEffect.None, 100f))
        assertEquals("", filmClipEffectFilter(FilmClipEffect.Glitch, 0f))
        assertEquals(FilmClipEffectFrame(), filmClipEffectFrame(
            FastEditSettings(clipEffect = FilmClipEffect.Glitch), 800, 100, 1_100, false))
    }

    @Test fun trimAndReverseUseClipLocalOutputTime() {
        val settings = FastEditSettings(speed = 2f, clipEffect = FilmClipEffect.EasyShake, clipEffectIntensity = 45f)
        assertEquals(FilmClipEffectFrame(FilmClipEffect.EasyShake, .45f, .25f),
            filmClipEffectFrame(settings, 600, 100, 1_300, false))
        assertEquals(.35f, filmClipEffectFrame(settings, 600, 100, 1_300, true).seconds, .0001f)
        // 2倍速でもタイムライン上の2秒は書き出しの2秒に対応する。
        assertEquals(2f, filmClipEffectAtTimelineMillis(settings, 2_000).seconds, .0001f)
        assertEquals(0f, filmClipEffectAtTimelineMillis(settings, -100).seconds, 0f)
    }

    @Test fun speedCurveAccumulatesEarlierOutputTime() {
        val settings = FastEditSettings(clipEffect = FilmClipEffect.Glitch, clipEffectIntensity = 100f,
            speedKeyframes = listOf(FilmSpeedKeyframe(100, .5f), FilmSpeedKeyframe(600, 2f)))
        assertEquals(1.25f, filmClipEffectFrame(settings, 1_100, 100, 1_300, false).seconds, .0001f)
    }

    @Test fun catalogCoversLegacyOrderAndAllClipEffects() {
        val legacyNames = listOf(
            "None", "Glitch", "EasyShake", "Blur", "Glow",
            "HorizontalBlur", "VerticalBlur", "Pixelate", "GaussianBlur",
        )
        assertEquals(legacyNames, FilmClipEffect.entries.take(9).map { it.name })
        val activeEffects = FilmClipEffect.entries.filter { it != FilmClipEffect.None }
        assertTrue(activeEffects.size >= 37)
        val descriptors = allFilmClipEffectDescriptors()
        assertEquals(activeEffects.size, descriptors.size)
        activeEffects.forEach { effect ->
            val descriptor = filmClipEffectDescriptor(effect)
            assertNotNull(descriptor.category)
            assertTrue(descriptor.label.isNotBlank())
            assertEquals(descriptor.label, filmClipEffectLabel(effect))
            assertTrue(filmClipEffectFilter(effect, 60f).isNotBlank())
            assertEquals("", filmClipEffectFilter(effect, 0f))
        }
    }

    @Test fun opacityValidationAndBuildFastEditFilter() {
        assertEquals(1f, FastEditSettings().opacity, 0f)
        assertThrows(IllegalArgumentException::class.java) { FastEditSettings(opacity = -0.1f) }
        assertThrows(IllegalArgumentException::class.java) { FastEditSettings(opacity = 1.1f) }
        val opaqueFilter = buildFastEditFilter(FastEditSettings(opacity = 1f))
        assertFalse(opaqueFilter.contains("colorchannelmixer"))
        val videoSemiFilter = buildFastEditFilter(FastEditSettings(opacity = 0.5f), hasAlphaSource = false)
        assertTrue(videoSemiFilter.contains("colorchannelmixer=rr=0.5000:gg=0.5000:bb=0.5000"))
        val alphaSemiFilter = buildFastEditFilter(FastEditSettings(opacity = 0.5f), hasAlphaSource = true)
        assertTrue(alphaSemiFilter.contains("colorchannelmixer=aa=0.5000"))
    }

    @Test fun extendedFilterPresetsProduceExpectedLooks() {
        assertEquals(
            listOf("Original", "Colorful", "Warm", "Cool"),
            FilmFilterPreset.entries.take(4).map { it.name },
        )
        assertEquals(9, FilmFilterPreset.entries.size)
        val noir = filmYuvLook(FilmFilterPreset.Noir, 100f)
        assertEquals(0f, noir.saturationMultiplier, 0.001f)
        assertTrue(noir.contrastMultiplier > 1f)
        assertTrue(noir.vignetteAmount > 0f)
        val aged = filmYuvLook(FilmFilterPreset.AgedFilm, 80f)
        assertTrue(aged.uOffset < 0f && aged.vOffset > 0f && aged.grainAmount > 0f)
        val vcr = filmYuvLook(FilmFilterPreset.VcrRetro, 50f)
        assertTrue(vcr.grainAmount > 0f && vcr.contrastMultiplier < 1f)
        val tealOrange = filmYuvLook(FilmFilterPreset.TealOrange, 100f)
        assertTrue(tealOrange.saturationMultiplier > 1f && tealOrange.contrastMultiplier > 1f)
        val vivid = filmYuvLook(FilmFilterPreset.VividPop, 100f)
        assertTrue(vivid.saturationMultiplier > 1.4f)
    }
}
