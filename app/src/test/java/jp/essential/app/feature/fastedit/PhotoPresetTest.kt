package jp.essential.app.feature.fastedit

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PhotoPresetTest {
    @Test fun capturesAndAppliesOnlyGlobalPresetFields() {
        val source = PhotoAdjustments(
            exposure = .4f, contrast = 1.2f, highlights = -.3f, shadows = .25f,
            whites = .1f, blacks = -.15f, temperature = .2f, tint = -.1f,
            vibrance = .5f, saturation = 1.3f, grain = .2f,
            effects = PhotoEffects(texture = .3f, clarity = .4f, dehaze = .1f, vignette = -.2f),
            curves = PhotoCurves(rgb = PhotoCurve(listOf(0f, .2f, .5f, .8f, 1f)))
        )
        val preset = PhotoPreset.from(source, "  Warm  ")
        assertEquals("Warm", preset.name)
        assertEquals(.4f, preset.exposure, 0f)
        assertEquals(1.2f, preset.contrast, 0f)
        assertEquals(.4f, preset.clarity, 0f)

        val base = PhotoAdjustments(
            exposure = -1f, contrast = .5f, saturation = .5f,
            curves = PhotoCurves(rgb = PhotoCurve(listOf(0f, .1f, .2f, .3f, 1f))),
            details = PhotoDetailSettings(sharpening = .8f)
        )
        val applied = preset.applyTo(base)
        assertEquals(.4f, applied.exposure, 0f)
        assertEquals(1.2f, applied.contrast, 0f)
        assertEquals(1.3f, applied.saturation, 0f)
        assertEquals(.4f, applied.effects.clarity, 0f)
        assertEquals(-.2f, applied.effects.vignette, 0f)
        // プリセット対象外のカーブ・ディテールは元の文書を保持する。
        assertEquals(base.curves, applied.curves)
        assertEquals(base.details, applied.details)
    }

    @Test(expected = IllegalArgumentException::class)
    fun rejectsBlankName() {
        PhotoPreset(name = " ")
    }

    @Test(expected = IllegalArgumentException::class)
    fun rejectsOutOfRangeContrast() {
        PhotoPreset(name = "bad", contrast = 3f)
    }
}
