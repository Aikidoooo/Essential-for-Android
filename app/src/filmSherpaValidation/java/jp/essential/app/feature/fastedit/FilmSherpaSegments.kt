package jp.essential.app.feature.fastedit

/** 認識器が返す区間の本文と、現在のPCM窓を基準とした秒数。 */
internal data class FilmSherpaNativeSegment(val utf8: ByteArray, val startSeconds: Float, val durationSeconds: Float)

internal object FilmSherpaSegments {
    val available: Boolean by lazy {
        try {
            System.loadLibrary("film_sherpa_segments")
            true
        } catch (_: UnsatisfiedLinkError) {
            false
        }
    }
    external fun open(encoder: String, decoder: String, tokens: String, language: String): Long
    external fun decode(handle: Long, waveform: FloatArray): Array<FilmSherpaNativeSegment?>?
    external fun close(handle: Long)
}
