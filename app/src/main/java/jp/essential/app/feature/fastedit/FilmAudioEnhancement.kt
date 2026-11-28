package jp.essential.app.feature.fastedit

import java.util.Locale

internal data class FilmAudioEnhancement(
    val enabled: Boolean = false,
    val clarity: Float = 0f,
    val noiseReduction: Float = 0.5f,
) {
    init {
        require(clarity.isFinite() && clarity in 0f..1f)
        require(noiseReduction.isFinite() && noiseReduction in 0f..1f)
    }
}

/** FFmpeg標準の定常ノイズ抑制と高域調整を組み合わせる。 */
internal fun filmAudioEnhancementFilter(value: FilmAudioEnhancement): String {
    if (!value.enabled) return ""
    val filters = mutableListOf<String>()
    if (value.noiseReduction > 0f) {
        val reduction = String.format(Locale.ROOT, "%.2f", 6f + value.noiseReduction * 18f)
        filters += "afftdn=nr=$reduction:nf=-50:tn=1"
    }
    if (value.clarity > 0f) {
        val cutoff = (60f + 40f * value.clarity).toInt()
        val gain = String.format(Locale.ROOT, "%.2f", value.clarity * 4f)
        filters += "highpass=f=$cutoff"
        filters += "equalizer=f=3000:t=q:w=1:g=$gain"
    }
    return filters.joinToString(",")
}
