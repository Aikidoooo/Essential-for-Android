package jp.essential.app.feature.fastedit

import kotlin.math.roundToLong

internal enum class FilmExportSize(val edge:Int,val label:String) { Automatic(0,"自動"),Small(640,"640"),Hd(1280,"1280"),FullHd(1920,"1920"),UltraHd(3840,"3840") }
internal enum class FilmExportQuality(val quantizer:Int,val label:String) { High(2,"高画質"),Standard(3,"標準"),Compact(7,"軽量") }
internal enum class FilmCanvasRatio(val widthOverHeight:Float?,val label:String) {
    Original(null,"元の比率"),Landscape(16f/9f,"16:9"),Square(1f,"1:1"),Portrait(9f/16f,"9:16"),Photo(4f/5f,"4:5")
}
internal data class FilmExportSettings(val size:FilmExportSize=FilmExportSize.Automatic,val frameRate:Int=30,
    val quality:FilmExportQuality=FilmExportQuality.Standard,val canvasRatio:FilmCanvasRatio=FilmCanvasRatio.Original) {
    init { require(frameRate in listOf(24,25,30,50,60)) }
}

internal data class FilmExportSizeEstimate(val minimumBytes:Long,val maximumBytes:Long) {
    init { require(minimumBytes>=0L && maximumBytes>=minimumBytes) }
}

private const val FILM_ESTIMATE_HIGH_BITS_PER_PIXEL_FRAME=0.12
private const val FILM_ESTIMATE_STANDARD_BITS_PER_PIXEL_FRAME=0.08
private const val FILM_ESTIMATE_COMPACT_BITS_PER_PIXEL_FRAME=0.045
// 無地と動きの多い素材で実容量が大きく変わるため、幅を広く取る。
private const val FILM_ESTIMATE_MINIMUM_VIDEO_FACTOR=0.075
private const val FILM_ESTIMATE_MAXIMUM_VIDEO_FACTOR=6.0

/** 可変容量のMPEG-4出力を広い係数で見積もる。算出値は実ファイル容量を保証しない。 */
internal fun estimateFilmExportSize(durationMillis:Long,geometry:FilmCanvasGeometry,settings:FilmExportSettings):FilmExportSizeEstimate {
    require(durationMillis>=0L && geometry.width>0 && geometry.height>0)
    val qualityBitsPerPixelFrame=when(settings.quality) {
        FilmExportQuality.High->FILM_ESTIMATE_HIGH_BITS_PER_PIXEL_FRAME
        FilmExportQuality.Standard->FILM_ESTIMATE_STANDARD_BITS_PER_PIXEL_FRAME
        FilmExportQuality.Compact->FILM_ESTIMATE_COMPACT_BITS_PER_PIXEL_FRAME
    }
    val videoBitsPerSecond=geometry.width.toDouble()*geometry.height*settings.frameRate*qualityBitsPerPixelFrame
    val audioBitsPerSecond=192_000.0
    val seconds=durationMillis/1000.0
    fun estimateBytes(videoFactor:Double,audioFactor:Double):Long {
        val bytes=(videoBitsPerSecond*videoFactor+audioBitsPerSecond*audioFactor)*seconds/8.0*1.02
        return bytes.coerceIn(0.0,Long.MAX_VALUE.toDouble()).roundToLong()
    }
    return FilmExportSizeEstimate(
        minimumBytes=estimateBytes(FILM_ESTIMATE_MINIMUM_VIDEO_FACTOR,0.9),
        maximumBytes=estimateBytes(FILM_ESTIMATE_MAXIMUM_VIDEO_FACTOR,1.1),
    )
}
