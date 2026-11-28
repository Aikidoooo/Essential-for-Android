package jp.essential.app.core

import android.os.ParcelFileDescriptor

/** Rust 側バイナリ検査（ISO BMFF / Matroska）から取得したコンテナ情報。 */
data class ContainerProbeResult(
    val mediaType: String,
    val codec: String,
    val isDolbyVision: Boolean,
    val width: Int,
    val height: Int,
    val durationMillis: Long,
    val frameRate: Float,
)

/** タブ区切りの Rust 解析結果を構造化オブジェクトへ変換する。 */
internal fun parseContainerProbeWire(wire: String): ContainerProbeResult? {
    if (wire.isBlank()) return null
    var mediaType = ""
    var codec = ""
    var dolby = false
    var width = 0
    var height = 0
    var duration = 0L
    var fps = 0f
    wire.split('\t').forEach { token ->
        val sep = token.indexOf('=')
        if (sep <= 0) return@forEach
        val key = token.substring(0, sep)
        val value = token.substring(sep + 1)
        when (key) {
            "type" -> mediaType = value
            "codec" -> codec = value
            "dv" -> dolby = value == "1"
            "w" -> width = value.toIntOrNull()?.coerceAtLeast(0) ?: 0
            "h" -> height = value.toIntOrNull()?.coerceAtLeast(0) ?: 0
            "dur" -> duration = value.toLongOrNull()?.coerceAtLeast(0L) ?: 0L
            "fps" -> fps = value.toFloatOrNull()?.takeIf { it.isFinite() && it > 0f } ?: 0f
        }
    }
    if (mediaType != "video" && mediaType != "audio") return null
    return ContainerProbeResult(
        mediaType = mediaType,
        codec = codec,
        isDolbyVision = dolby,
        width = width,
        height = height,
        durationMillis = duration,
        frameRate = fps,
    )
}

object EssentialCore {
    private val isLoaded = runCatching {
        System.loadLibrary("essential_core")
        true
    }.getOrDefault(false)

    val isAvailable: Boolean get() = isLoaded

    fun version(): Int = if (isLoaded) {
        runCatching { nativeCoreVersion() }.getOrDefault(0)
    } else {
        0
    }

    /** ParcelFileDescriptor の複製FDを Rust パーサーへ渡し、ゼロコピーでコンテナ情報を解析する。 */
    fun inspectContainer(pfd: ParcelFileDescriptor): ContainerProbeResult? {
        if (!isLoaded) return null
        val detached = runCatching { pfd.dup().detachFd() }.getOrNull() ?: return null
        val wire = runCatching { nativeInspectContainerFd(detached) }.getOrNull() ?: return null
        return parseContainerProbeWire(wire)
    }

    /** WAV または生 s16le ファイルから直接波形ピークバケットを抽出する。 */
    fun waveformFromFile(path: String, channelsHint: Int, outPeaks: FloatArray): Boolean {
        if (!isLoaded || path.isBlank() || outPeaks.isEmpty()) return false
        return runCatching { nativeWaveformFromFile(path, channelsHint.coerceAtLeast(1), outPeaks) }.getOrDefault(false)
    }

    /** PCM16 WAV ファイルの指定区間を FFmpeg 起動なしで切り出す。 */
    fun trimWav(srcPath: String, dstPath: String, startMillis: Long, endMillis: Long): Boolean {
        if (!isLoaded || endMillis <= startMillis || startMillis < 0L) return false
        return runCatching { nativeTrimWav(srcPath, dstPath, startMillis, endMillis) }.getOrDefault(false)
    }

    /** 2本の PCM16 WAV を 1パスでゲイン適用＆ミックスし、3ファイルへ同時出力する。 */
    fun mixTwoWavStems(
        vocalsPath: String,
        accompanimentPath: String,
        outVocalsPath: String,
        outAccompanimentPath: String,
        outMixPath: String,
        vocalGain: Float,
        accompanimentGain: Float,
    ): Boolean {
        if (!isLoaded) return false
        return runCatching {
            nativeMixTwoWavStems(
                vocalsPath,
                accompanimentPath,
                outVocalsPath,
                outAccompanimentPath,
                outMixPath,
                vocalGain,
                accompanimentGain,
            )
        }.getOrDefault(false)
    }

    /** 複数の PCM16 WAV を 1パスで音量調整・ソフトリミッター合成する。 */
    fun mixMultiWavStems(paths: Array<String>, gains: FloatArray, limit: Float, outPath: String): Boolean {
        if (!isLoaded || paths.isEmpty() || paths.size != gains.size) return false
        return runCatching { nativeMixMultiWavStems(paths, gains, limit, outPath) }.getOrDefault(false)
    }

    /** Videodesk 用：MediaCodec デコード済み PCM（s16le / f32le）を全サンプル高密度で時間バケット波形へ集計する。 */
    fun updateTimedPcmPeaks(
        bytes: ByteArray,
        offset: Int,
        byteCount: Int,
        isFloat: Boolean,
        ptsUs: Long,
        durationUs: Long,
        rateChannels: Long,
        outPeaks: FloatArray,
    ): Boolean {
        if (!isLoaded || byteCount <= 0 || outPeaks.isEmpty()) return false
        return runCatching {
            nativeUpdateTimedPcmPeaks(
                bytes,
                offset,
                byteCount,
                isFloat,
                ptsUs,
                durationUs,
                rateChannels,
                outPeaks,
            )
        }.getOrDefault(false)
    }

    /** Photodesk / Lightdesk 用：YCbCr 近傍計算を 1 パス展開して高速ディテール補正を行う。 */
    fun applyPhotoDetails(
        pixels: IntArray,
        width: Int,
        height: Int,
        maskPixels: IntArray?,
        mw: Int,
        mh: Int,
        selection: FloatArray?,
        params: FloatArray,
    ): Boolean {
        if (!isLoaded || width <= 0 || height <= 0 || pixels.size < width * height || params.size < 30) return false
        return runCatching {
            nativeApplyPhotoDetails(pixels, width, height, maskPixels, mw, mh, selection, params)
        }.getOrDefault(false)
    }

    /** Photodesk / Lightdesk 用：前計算輝度平面を用いて Texture / Clarity / Dehaze / Vignette / Glow を一括適用する。 */
    fun applyPhotoEffects(
        pixels: IntArray,
        width: Int,
        height: Int,
        maskPixels: IntArray?,
        mw: Int,
        mh: Int,
        selection: FloatArray?,
        params: FloatArray,
        glowAll: IntArray?,
        gaw: Int,
        gah: Int,
        glowSubj: IntArray?,
        gsw: Int,
        gsh: Int,
        glowBg: IntArray?,
        gbw: Int,
        gbh: Int,
    ): Boolean {
        if (!isLoaded || width <= 0 || height <= 0 || pixels.size < width * height || params.size < 27) return false
        return runCatching {
            nativeApplyPhotoEffects(
                pixels, width, height,
                maskPixels, mw, mh,
                selection, params,
                glowAll, gaw, gah,
                glowSubj, gsw, gsh,
                glowBg, gbw, gbh,
            )
        }.getOrDefault(false)
    }

    /** 分離スライディングウィンドウによる O(W*H) ARGB Box Blur。 */
    fun boxBlurArgb(pixels: IntArray, width: Int, height: Int, radius: Int): Boolean {
        if (!isLoaded || width <= 0 || height <= 0 || radius <= 0 || pixels.size < width * height) return false
        return runCatching { nativeBoxBlurArgb(pixels, width, height, radius) }.getOrDefault(false)
    }

    /** フル解像度・縮小ぼかし面・被写体マスクを 1 パスバイリニア補間合成する。 */
    fun upsampleBlendBackgroundBlur(
        fullPixels: IntArray,
        width: Int,
        height: Int,
        blurredPixels: IntArray,
        bw: Int,
        bh: Int,
        maskPixels: IntArray,
        mw: Int,
        mh: Int,
        amount: Float,
        exposureGain: Float,
        saturation: Float,
    ): Boolean {
        if (!isLoaded || width <= 0 || height <= 0 || bw <= 0 || bh <= 0 || mw <= 0 || mh <= 0) return false
        return runCatching {
            nativeUpsampleBlendBackgroundBlur(
                fullPixels, width, height,
                blurredPixels, bw, bh,
                maskPixels, mw, mh,
                amount, exposureGain, saturation,
            )
        }.getOrDefault(false)
    }

    /** PSD 書き出し用：チャンネル分離と PackBits RLE 圧縮をネイティブで一括生成する。 */
    fun psdEncodePackBitsPlanes(pixels: IntArray, width: Int, height: Int, channelIds: IntArray): ByteArray? {
        if (!isLoaded || width <= 0 || height <= 0 || channelIds.isEmpty()) return null
        return runCatching { nativePsdEncodePackBitsPlanes(pixels, width, height, channelIds) }.getOrNull()
    }

    /** HDR ブラケット露出群を位置合わせ＋ゴースト抑制付きで線形融合する。 */
    fun fuseExposureBracket(
        flatPixels: IntArray,
        exposures: FloatArray,
        width: Int,
        height: Int,
        maxShift: Int,
        suppressGhosting: Boolean,
        maxRotationDeg: Float,
        outLinear: FloatArray,
    ): Boolean {
        if (!isLoaded || exposures.size < 2 || width <= 0 || height <= 0) return false
        return runCatching {
            nativeFuseExposureBracket(
                flatPixels, exposures, width, height,
                maxShift, suppressGhosting, maxRotationDeg, outLinear,
            )
        }.getOrDefault(false)
    }

    /** 線形 HDR RGB 配列へ拡張 Reinhard トーンマップを適用し sRGB ARGB へ変換する。 */
    fun toneMapHdrPixels(linearRgb: FloatArray, outPixels: IntArray): Boolean {
        if (!isLoaded || outPixels.isEmpty() || linearRgb.size < outPixels.size * 3) return false
        return runCatching { nativeToneMapHdrPixels(linearRgb, outPixels) }.getOrDefault(false)
    }

    private external fun nativeCoreVersion(): Int
    private external fun nativeInspectContainerFd(fd: Int): String?
    private external fun nativeWaveformFromFile(path: String, channelsHint: Int, outPeaks: FloatArray): Boolean
    private external fun nativeTrimWav(srcPath: String, dstPath: String, startMillis: Long, endMillis: Long): Boolean
    private external fun nativeMixTwoWavStems(
        vocalsPath: String,
        accompanimentPath: String,
        outVocalsPath: String,
        outAccompanimentPath: String,
        outMixPath: String,
        vocalGain: Float,
        accompanimentGain: Float,
    ): Boolean
    private external fun nativeMixMultiWavStems(paths: Array<String>, gains: FloatArray, limit: Float, outPath: String): Boolean
    private external fun nativeUpdateTimedPcmPeaks(
        bytes: ByteArray,
        offset: Int,
        byteCount: Int,
        isFloat: Boolean,
        ptsUs: Long,
        durationUs: Long,
        rateChannels: Long,
        outPeaks: FloatArray,
    ): Boolean
    private external fun nativeApplyPhotoDetails(
        pixels: IntArray,
        width: Int,
        height: Int,
        maskPixels: IntArray?,
        mw: Int,
        mh: Int,
        selection: FloatArray?,
        params: FloatArray,
    ): Boolean
    private external fun nativeApplyPhotoEffects(
        pixels: IntArray,
        width: Int,
        height: Int,
        maskPixels: IntArray?,
        mw: Int,
        mh: Int,
        selection: FloatArray?,
        params: FloatArray,
        glowAll: IntArray?,
        gaw: Int,
        gah: Int,
        glowSubj: IntArray?,
        gsw: Int,
        gsh: Int,
        glowBg: IntArray?,
        gbw: Int,
        gbh: Int,
    ): Boolean
    private external fun nativeBoxBlurArgb(pixels: IntArray, width: Int, height: Int, radius: Int): Boolean
    private external fun nativeUpsampleBlendBackgroundBlur(
        fullPixels: IntArray,
        width: Int,
        height: Int,
        blurredPixels: IntArray,
        bw: Int,
        bh: Int,
        maskPixels: IntArray,
        mw: Int,
        mh: Int,
        amount: Float,
        exposureGain: Float,
        saturation: Float,
    ): Boolean
    private external fun nativePsdEncodePackBitsPlanes(
        pixels: IntArray,
        width: Int,
        height: Int,
        channelIds: IntArray,
    ): ByteArray?
    private external fun nativeFuseExposureBracket(
        flatPixels: IntArray,
        exposures: FloatArray,
        width: Int,
        height: Int,
        maxShift: Int,
        suppressGhosting: Boolean,
        maxRotationDeg: Float,
        outLinear: FloatArray,
    ): Boolean
    private external fun nativeToneMapHdrPixels(linearRgb: FloatArray, outPixels: IntArray): Boolean
}
