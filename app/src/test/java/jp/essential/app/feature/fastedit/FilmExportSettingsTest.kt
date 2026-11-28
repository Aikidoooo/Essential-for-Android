package jp.essential.app.feature.fastedit

import org.junit.Assert.*
import org.junit.Test

class FilmExportSettingsTest {
    @Test fun presetsKeepAspectEvenDimensionsAndLegacyAutomaticSize() {
        assertEquals(FilmCanvasGeometry(320,180),filmExportGeometry(320,180,FilmExportSettings()))
        assertEquals(FilmCanvasGeometry(1920,1080),filmExportGeometry(3840,2160,FilmExportSettings()))
        assertEquals(FilmCanvasGeometry(1280,720),filmExportGeometry(320,180,FilmExportSettings(FilmExportSize.Hd)))
        assertEquals(FilmCanvasGeometry(2160,3840),filmExportGeometry(180,320,FilmExportSettings(FilmExportSize.UltraHd)))
        for(size in FilmExportSize.entries) {
            val geometry=filmExportGeometry(301,193,FilmExportSettings(size))
            assertEquals(0,geometry.width%2);assertEquals(0,geometry.height%2)
        }
    }
    @Test fun unsupportedRatesAreRejectedAndQualityOrderingIsExplicit() {
        assertThrows(IllegalArgumentException::class.java) { FilmExportSettings(frameRate=0) }
        assertThrows(IllegalArgumentException::class.java) { FilmExportSettings(frameRate=120) }
        assertTrue(FilmExportQuality.High.quantizer<FilmExportQuality.Standard.quantizer)
        assertTrue(FilmExportQuality.Standard.quantizer<FilmExportQuality.Compact.quantizer)
    }
    @Test fun aspectRatioPresetsKeepLongEdgeAndLegacySourceRatio() {
        assertEquals(FilmCanvasGeometry(1920,1080),filmExportGeometry(1920,1080,FilmExportSettings(canvasRatio=FilmCanvasRatio.Landscape)))
        assertEquals(FilmCanvasGeometry(1080,1080),filmExportGeometry(1920,1080,FilmExportSettings(canvasRatio=FilmCanvasRatio.Square)))
        assertEquals(FilmCanvasGeometry(1080,1920),filmExportGeometry(1920,1080,FilmExportSettings(canvasRatio=FilmCanvasRatio.Portrait)))
        assertEquals(FilmCanvasGeometry(1536,1920),filmExportGeometry(1920,1080,FilmExportSettings(canvasRatio=FilmCanvasRatio.Photo)))
        assertEquals(FilmCanvasGeometry(1920,1080),filmExportGeometry(1920,1080,FilmExportSettings()))
    }
    @Test fun automaticRatioDoesNotUpscaleSmallSourceAndKeepsEvenPixels() {
        assertEquals(FilmCanvasGeometry(320,180),filmExportGeometry(320,180,FilmExportSettings(canvasRatio=FilmCanvasRatio.Landscape)))
        val geometry=filmExportGeometry(301,193,FilmExportSettings(canvasRatio=FilmCanvasRatio.Photo))
        assertEquals(0,geometry.width%2);assertEquals(0,geometry.height%2);assertTrue(geometry.width<=301 && geometry.height<=301)
    }
    @Test fun exportSizeEstimateIsAnOrderedRangeAndScalesWithDurationAndSettings() {
        val geometry=FilmCanvasGeometry(1920,1080)
        val standard=FilmExportSettings(frameRate=30,quality=FilmExportQuality.Standard)
        val oneMinute=estimateFilmExportSize(60_000,geometry,standard)
        val twoMinutes=estimateFilmExportSize(120_000,geometry,standard)
        val higherRate=estimateFilmExportSize(60_000,geometry,standard.copy(frameRate=60))
        val largerCanvas=estimateFilmExportSize(60_000,FilmCanvasGeometry(3840,2160),standard)
        val highQuality=estimateFilmExportSize(60_000,geometry,standard.copy(quality=FilmExportQuality.High))
        val compactQuality=estimateFilmExportSize(60_000,geometry,standard.copy(quality=FilmExportQuality.Compact))

        assertTrue(oneMinute.minimumBytes>0L)
        assertTrue(oneMinute.maximumBytes>=oneMinute.minimumBytes)
        assertEquals(oneMinute.minimumBytes*2,twoMinutes.minimumBytes)
        assertEquals(oneMinute.maximumBytes*2,twoMinutes.maximumBytes)
        assertTrue(higherRate.minimumBytes>oneMinute.minimumBytes)
        assertTrue(largerCanvas.maximumBytes>oneMinute.maximumBytes)
        assertTrue(highQuality.minimumBytes>oneMinute.minimumBytes)
        assertTrue(compactQuality.maximumBytes<oneMinute.maximumBytes)
        assertEquals(FilmExportSizeEstimate(0L,0L),estimateFilmExportSize(0L,geometry,standard))
    }
    @Test fun exportSizeEstimateSaturatesInsteadOfOverflowing() {
        val estimate=estimateFilmExportSize(Long.MAX_VALUE,FilmCanvasGeometry(3840,2160),FilmExportSettings(frameRate=60,quality=FilmExportQuality.High))
        assertEquals(Long.MAX_VALUE,estimate.minimumBytes)
        assertEquals(Long.MAX_VALUE,estimate.maximumBytes)
    }
}
