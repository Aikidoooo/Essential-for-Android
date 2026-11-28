package jp.essential.app.feature.files

import java.util.Locale
import kotlin.math.pow

internal object AudioKeyFilter {
    fun create(semitones: Int): String {
        require(semitones in -10..10)
        val ratio = 2.0.pow(semitones / 12.0)
        // 入力のサンプルレートに依存せず、速度変更を逆倍率のテンポ補正で相殺する。
        return "aresample=48000,asetrate=%.8f,aresample=48000,atempo=%.8f".format(Locale.US, 48000 * ratio, 1 / ratio)
    }
}
