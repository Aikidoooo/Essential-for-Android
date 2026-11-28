package jp.essential.app.feature.fastedit

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.charset.StandardCharsets
import java.util.Locale
import kotlin.math.roundToInt

/** RAW取り込み時の既定調整モード（LR-HELP-ADJ-071 / LR-HELP-IMPORT-034）。 */
internal enum class PhotoRawDefaultMode { AdobeDefault, CameraSettings, Preset }

/**
 * アプリ設定・プリファレンス（LR-HELP-UI-016 / 034 / 037 / 071 / 134）。
 */
internal data class PhotoPreferences(
    val autoSaveEdits: Boolean = true,
    val showGridOverlay: Boolean = false,
    val hidePartiallyCompatiblePresets: Boolean = false,
    val autoAddPhotos: Boolean = false,
    val rawDefaultMode: PhotoRawDefaultMode = PhotoRawDefaultMode.AdobeDefault,
    val rawDefaultPresetId: String? = null,
    val snapToGuides: Boolean = true,
    val stylusOnlyPainting: Boolean = false,
    val showHistogram: Boolean = true,
    val showClippingWarnings: Boolean = false,
)

/** アプリ設定の永続化ストア。 */
internal class PhotoPreferencesStore(private val baseDir: File) {
    constructor(context: Context) : this(context.filesDir)

    private val file get() = File(baseDir, "photo-preferences.json")

    suspend fun load(): PhotoPreferences = withContext(Dispatchers.IO) {
        if (!file.exists()) return@withContext PhotoPreferences()
        runCatching {
            val json = PhotoSimpleJson.parseObject(file.readText(Charsets.UTF_8)) ?: return@withContext PhotoPreferences()
            PhotoPreferences(
                autoSaveEdits = json.jsonBoolean("autoSaveEdits", true),
                showGridOverlay = json.jsonBoolean("showGridOverlay", false),
                hidePartiallyCompatiblePresets = json.jsonBoolean("hidePartiallyCompatiblePresets", false),
                autoAddPhotos = json.jsonBoolean("autoAddPhotos", false),
                rawDefaultMode = runCatching {
                    PhotoRawDefaultMode.valueOf(json.jsonString("rawDefaultMode", PhotoRawDefaultMode.AdobeDefault.name))
                }.getOrDefault(PhotoRawDefaultMode.AdobeDefault),
                rawDefaultPresetId = json.jsonNullableString("rawDefaultPresetId"),
                snapToGuides = json.jsonBoolean("snapToGuides", true),
                stylusOnlyPainting = json.jsonBoolean("stylusOnlyPainting", false),
                showHistogram = json.jsonBoolean("showHistogram", true),
                showClippingWarnings = json.jsonBoolean("showClippingWarnings", false),
            )
        }.getOrDefault(PhotoPreferences())
    }

    suspend fun save(preferences: PhotoPreferences) = withContext(Dispatchers.IO) {
        val json = linkedMapOf<String, Any?>(
            "autoSaveEdits" to preferences.autoSaveEdits,
            "showGridOverlay" to preferences.showGridOverlay,
            "hidePartiallyCompatiblePresets" to preferences.hidePartiallyCompatiblePresets,
            "autoAddPhotos" to preferences.autoAddPhotos,
            "rawDefaultMode" to preferences.rawDefaultMode.name,
            "rawDefaultPresetId" to preferences.rawDefaultPresetId,
            "snapToGuides" to preferences.snapToGuides,
            "stylusOnlyPainting" to preferences.stylusOnlyPainting,
            "showHistogram" to preferences.showHistogram,
            "showClippingWarnings" to preferences.showClippingWarnings,
        )
        file.parentFile?.mkdirs()
        file.writeText(PhotoSimpleJson.encode(json), Charsets.UTF_8)
    }
}

private val RAW_EXTENSIONS = setOf("dng", "raw", "arw", "cr2", "cr3", "nef", "orf", "raf", "rw2")
private val IMPORTABLE_IMAGE_EXTENSIONS = RAW_EXTENSIONS + setOf("jpg", "jpeg", "png", "webp", "heic", "heif", "tif", "tiff")

/** 拡張子からRAW画像ファイルかを判定する。 */
internal fun isRawPhotoFile(fileName: String): Boolean =
    fileName.substringAfterLast('.', "").lowercase(Locale.ROOT) in RAW_EXTENSIONS

/** RAWファイル取り込み時に既定設定（LR-HELP-ADJ-071 / 034）を適用する。 */
internal fun applyRawImportDefaults(
    document: PhotoDocument,
    fileName: String,
    preferences: PhotoPreferences,
    presets: List<PhotoPreset> = emptyList(),
): PhotoDocument {
    if (!isRawPhotoFile(fileName)) return document
    return when (preferences.rawDefaultMode) {
        PhotoRawDefaultMode.AdobeDefault -> document
        PhotoRawDefaultMode.CameraSettings -> document.copy(
            all = document.all.copy(contrast = 1.08f, saturation = 1.05f),
        )
        PhotoRawDefaultMode.Preset -> {
            val preset = presets.firstOrNull { it.id == preferences.rawDefaultPresetId } ?: return document
            document.copy(all = preset.applyTo(document.all))
        }
    }
}

/** カメラ・メモリカード等のディレクトリから取り込み可能な写真ファイルを収集する（LR-HELP-IMPORT-035 / 037）。 */
internal fun scanImportablePhotos(directory: File, maxCount: Int = 200): List<File> {
    if (!directory.exists() || !directory.isDirectory) return emptyList()
    return directory.walkTopDown()
        .maxDepth(4)
        .filter { it.isFile && it.extension.lowercase(Locale.ROOT) in IMPORTABLE_IMAGE_EXTENSIONS }
        .sortedByDescending { it.lastModified() }
        .take(maxCount.coerceAtLeast(1))
        .toList()
}

/** DNGの最初のIFDにあるTIFFタグ700からXMPを抽出する（LR-HELP-PRESET-135）。 */
internal fun importPresetFromDng(file: File, presetName: String): PhotoPreset? = RandomAccessFile(file, "r").use { dng ->
    val length = dng.length()
    if (length < 8) return null
    val header = ByteArray(8).also(dng::readFully)
    val order = when {
        header[0] == 'I'.code.toByte() && header[1] == header[0] -> ByteOrder.LITTLE_ENDIAN
        header[0] == 'M'.code.toByte() && header[1] == header[0] -> ByteOrder.BIG_ENDIAN
        else -> return null
    }
    val tiff = ByteBuffer.wrap(header).order(order)
    if (tiff.getShort(2).toInt() != 42) return null
    val ifdOffset = tiff.getInt(4).toLong() and 0xffff_ffffL
    if (ifdOffset !in 8..(length - 2)) return null

    dng.seek(ifdOffset)
    val countBytes = ByteArray(2).also(dng::readFully)
    val count = ByteBuffer.wrap(countBytes).order(order).short.toInt() and 0xffff
    if (ifdOffset + 2 + count * 12L + 4 > length) return null

    var hasDngVersion = false
    var packetOffset = -1L
    var packetSize = 0
    val entry = ByteBuffer.allocate(12).order(order)
    repeat(count) {
        val entryOffset = dng.filePointer
        dng.readFully(entry.array())
        val tag = entry.getShort(0).toInt() and 0xffff
        val type = entry.getShort(2).toInt()
        val size = entry.getInt(4).toLong() and 0xffff_ffffL
        when {
            tag == 50706 && type == 1 && size == 4L -> hasDngVersion = entry.get(8).toInt() != 0
            tag == 700 && (type == 1 || type == 7) && size in 1L..MAX_PRESET_XMP_SIZE.toLong() -> {
                packetOffset = if (size <= 4) entryOffset + 8 else entry.getInt(8).toLong() and 0xffff_ffffL
                packetSize = size.toInt()
            }
        }
    }
    if (!hasDngVersion || packetOffset < 8 || packetOffset + packetSize > length) return null

    dng.seek(packetOffset)
    val packet = ByteArray(packetSize).also(dng::readFully)
    decodePhotoCameraRawPreset(String(packet, StandardCharsets.UTF_8), presetName)
}

private const val MAX_PRESET_XMP_SIZE = 2 * 1024 * 1024

/** Camera Rawの数値調整をEssentialの調整範囲に変換する。 */
internal fun decodePhotoCameraRawPreset(
    xml: String,
    presetName: String,
    preserveFieldScope: Boolean = false,
): PhotoPreset? {
    if (xml.length > MAX_PRESET_XMP_SIZE) return null
    val presentTags = mutableSetOf<String>()
    fun crsFloat(tag: String): Float? {
        val attr = Regex("""\bcrs:$tag\s*=\s*(["'])([^"']+)\1""").find(xml)?.groupValues?.get(2)
            ?: Regex("""<crs:$tag\s*>([^<]+)</crs:$tag\s*>""").find(xml)?.groupValues?.get(1)
        val value = attr?.trim()?.toFloatOrNull()?.takeIf(Float::isFinite)
        if (value != null) presentTags.add(tag)
        return value
    }

    val exposure = (crsFloat("Exposure2012") ?: 0f).coerceIn(-3f, 3f)
    val contrast = (1f + (crsFloat("Contrast2012") ?: 0f) / 100f).coerceIn(0f, 2f)
    val highlights = ((crsFloat("Highlights2012") ?: 0f) / 100f).coerceIn(-1f, 1f)
    val shadows = ((crsFloat("Shadows2012") ?: 0f) / 100f).coerceIn(-1f, 1f)
    val whites = ((crsFloat("Whites2012") ?: 0f) / 100f).coerceIn(-1f, 1f)
    val blacks = ((crsFloat("Blacks2012") ?: 0f) / 100f).coerceIn(-1f, 1f)
    val saturation = (1f + (crsFloat("Saturation") ?: 0f) / 100f).coerceIn(0f, 2f)
    val vibrance = ((crsFloat("Vibrance") ?: 0f) / 100f).coerceIn(-1f, 1f)
    val clarity = ((crsFloat("Clarity2012") ?: 0f) / 100f).coerceIn(-1f, 1f)
    val texture = ((crsFloat("Texture") ?: 0f) / 100f).coerceIn(-1f, 1f)
    val dehaze = ((crsFloat("Dehaze") ?: 0f) / 100f).coerceIn(-1f, 1f)
    val vignette = ((crsFloat("PostCropVignetteAmount") ?: 0f) / 100f).coerceIn(-1f, 1f)
    val grain = ((crsFloat("GrainAmount") ?: 0f) / 100f).coerceIn(0f, 1f)
    if (presentTags.isEmpty()) return null

    return PhotoPreset(
        name = presetName.trim().ifBlank { "DNGプリセット" }.take(80),
        exposure = exposure,
        contrast = contrast,
        highlights = highlights,
        shadows = shadows,
        whites = whites,
        blacks = blacks,
        vibrance = vibrance,
        saturation = saturation,
        clarity = clarity,
        texture = texture,
        dehaze = dehaze,
        vignette = vignette,
        grain = grain,
        includedFields = if (preserveFieldScope) {
            PhotoPresetField.entries.filterTo(mutableSetOf()) { it.xmpTag in presentTags }
        } else null,
    )
}

/** フォトプロファイル定義（LR-HELP-ADJ-073 / 074）。 */
internal data class PhotoProfile(
    val id: String,
    val name: String,
    val category: String,
    val contrastGain: Float = 1f,
    val saturationGain: Float = 1f,
    val warmthShift: Float = 0f,
    val monochrome: Boolean = false,
)

internal object PhotoBuiltInProfiles {
    val all: List<PhotoProfile> = listOf(
        PhotoProfile("adobe_color", "カラー", "基本"),
        PhotoProfile("vivid", "ビビッド", "基本", contrastGain = 1.12f, saturationGain = 1.24f),
        PhotoProfile("flat", "フラット", "基本", contrastGain = 0.86f, saturationGain = 0.92f),
        PhotoProfile("landscape", "風景", "基本", contrastGain = 1.10f, saturationGain = 1.18f, warmthShift = -0.02f),
        PhotoProfile("portrait", "ポートレート", "基本", contrastGain = 0.96f, saturationGain = 0.95f, warmthShift = 0.04f),
        PhotoProfile("monochrome", "モノクロ", "白黒", contrastGain = 1.05f, monochrome = true),
        PhotoProfile("bw_high_contrast", "白黒ハイコントラスト", "白黒", contrastGain = 1.28f, monochrome = true),
    )

    fun find(id: String?): PhotoProfile? = all.firstOrNull { it.id == id }
}

/** プロファイルのお気に入り・表示管理ストア（LR-HELP-ADJ-074）。 */
internal class PhotoProfileStore(private val context: Context) {
    private val file get() = File(context.filesDir, "photo-profiles-state.json")

    data class State(val favoriteIds: Set<String> = emptySet(), val hiddenIds: Set<String> = emptySet())

    suspend fun loadState(): State = withContext(Dispatchers.IO) {
        if (!file.exists()) return@withContext State()
        runCatching {
            val json = PhotoSimpleJson.parseObject(file.readText(Charsets.UTF_8)) ?: return@withContext State()
            fun readSet(key: String): Set<String> {
                val arr = json[key] as? List<*> ?: return emptySet()
                return arr.mapNotNull { (it as? String)?.takeIf(String::isNotBlank) }.toSet()
            }
            State(readSet("favorites"), readSet("hidden"))
        }.getOrDefault(State())
    }

    suspend fun saveState(state: State) = withContext(Dispatchers.IO) {
        val json = linkedMapOf<String, Any?>(
            "favorites" to state.favoriteIds.toList(),
            "hidden" to state.hiddenIds.toList(),
        )
        file.parentFile?.mkdirs()
        file.writeText(PhotoSimpleJson.encode(json), Charsets.UTF_8)
    }
}

/** 画素配列へプロファイル色調を適用する。 */
internal fun applyPhotoProfileToPixels(
    pixels: IntArray,
    profile: PhotoProfile,
    intensity: Float,
) {
    val amount = intensity.coerceIn(0f, 1.5f)
    if (amount == 0f || (profile.contrastGain == 1f && profile.saturationGain == 1f && profile.warmthShift == 0f && !profile.monochrome)) return
    val contrast = 1f + (profile.contrastGain - 1f) * amount
    val sat = 1f + (profile.saturationGain - 1f) * amount
    val warmth = profile.warmthShift * amount * 35f

    for (i in pixels.indices) {
        val p = pixels[i]
        val a = p and 0xFF000000.toInt()
        var r = ((p ushr 16) and 0xFF).toFloat()
        var g = ((p ushr 8) and 0xFF).toFloat()
        var b = (p and 0xFF).toFloat()

        r = (r - 128f) * contrast + 128f + warmth
        g = (g - 128f) * contrast + 128f
        b = (b - 128f) * contrast + 128f - warmth

        val luma = r * 0.299f + g * 0.587f + b * 0.114f
        if (profile.monochrome) {
            val monoMix = amount.coerceIn(0f, 1f)
            r += (luma - r) * monoMix
            g += (luma - g) * monoMix
            b += (luma - b) * monoMix
        } else if (sat != 1f) {
            r = luma + (r - luma) * sat
            g = luma + (g - luma) * sat
            b = luma + (b - luma) * sat
        }

        val ri = r.roundToInt().coerceIn(0, 255)
        val gi = g.roundToInt().coerceIn(0, 255)
        val bi = b.roundToInt().coerceIn(0, 255)
        pixels[i] = a or (ri shl 16) or (gi shl 8) or bi
    }
}

/** Bitmapへプロファイルを適用する（LR-HELP-ADJ-073）。 */
internal fun applyPhotoProfile(bitmap: Bitmap, profileId: String?, intensity: Float = 1f) {
    val profile = PhotoBuiltInProfiles.find(profileId) ?: return
    val pixels = IntArray(bitmap.width * bitmap.height)
    bitmap.getPixels(pixels, 0, bitmap.width, 0, 0, bitmap.width, bitmap.height)
    applyPhotoProfileToPixels(pixels, profile, intensity)
    bitmap.setPixels(pixels, 0, bitmap.width, 0, 0, bitmap.width, bitmap.height)
}

/** HDR編集・書き出し設定（LR-HELP-ADJ-069 / LR-HELP-SHARE-110）。 */
internal data class PhotoHdrSettings(
    val enabled: Boolean = false,
    val headroom: Float = 0.5f,
) {
    init {
        require(headroom.isFinite() && headroom in 0f..1f)
    }

    val isIdentity: Boolean get() = !enabled
}

/** HDRハイライト拡張トーンを画素配列へ適用する。 */
internal fun applyPhotoHdrToneToPixels(pixels: IntArray, hdr: PhotoHdrSettings) {
    if (!hdr.enabled || hdr.headroom <= 0f) return
    val boost = hdr.headroom * 0.35f
    for (i in pixels.indices) {
        val p = pixels[i]
        val a = p and 0xFF000000.toInt()
        val r = (p ushr 16) and 0xFF
        val g = (p ushr 8) and 0xFF
        val b = p and 0xFF
        val luma = (r * 77 + g * 150 + b * 29) / 256f / 255f
        if (luma > 0.55f) {
            val weight = ((luma - 0.55f) / 0.45f).coerceIn(0f, 1f)
            val gain = 1f + boost * weight
            val ri = (r * gain).roundToInt().coerceIn(0, 255)
            val gi = (g * gain).roundToInt().coerceIn(0, 255)
            val bi = (b * gain).roundToInt().coerceIn(0, 255)
            pixels[i] = a or (ri shl 16) or (gi shl 8) or bi
        }
    }
}

/** BitmapへHDRトーンを適用する。 */
internal fun applyPhotoHdrTone(bitmap: Bitmap, hdr: PhotoHdrSettings) {
    if (hdr.isIdentity) return
    val pixels = IntArray(bitmap.width * bitmap.height)
    bitmap.getPixels(pixels, 0, bitmap.width, 0, 0, bitmap.width, bitmap.height)
    applyPhotoHdrToneToPixels(pixels, hdr)
    bitmap.setPixels(pixels, 0, bitmap.width, 0, 0, bitmap.width, bitmap.height)
}

/** HDR書き出し用のXMP GainMapメタデータ断片を生成する（LR-HELP-SHARE-110）。 */
internal fun buildPhotoHdrXmpMetadata(hdr: PhotoHdrSettings): String =
    if (!hdr.enabled) "" else "<rdf:Description xmlns:hdrgm=\"http://ns.adobe.com/hdr-gain-map/1.0/\" hdrgm:Version=\"1.0\" hdrgm:GainMapMax=\"${String.format(Locale.US, "%.2f", 1f + hdr.headroom * 2f)}\"/>"

private val JPEG_XMP_APP1_HEADER = "http://ns.adobe.com/xap/1.0/\u0000".toByteArray(StandardCharsets.US_ASCII)

/**
 * JPEG バイト列の SOI (`FF D8`) 直後に、XMP APP1 (`FF E1`) セグメントとして
 * HDR GainMap 等を含む XMP パケットを挿入または置換する純粋関数。
 * 非 JPEG 入力や空の XMP の場合は元バイト列をそのまま返す。
 */
internal fun embedHdrGainMapXmpInJpeg(jpegBytes: ByteArray, xmpXml: String): ByteArray {
    if (jpegBytes.size < 2 || jpegBytes[0] != 0xFF.toByte() || jpegBytes[1] != 0xD8.toByte()) {
        return jpegBytes
    }
    val trimmed = xmpXml.trim()
    if (trimmed.isEmpty()) return jpegBytes

    val packet = if (trimmed.contains("<x:xmpmeta") || trimmed.contains("<?xpacket")) {
        trimmed
    } else {
        buildString {
            append("<?xpacket begin=\"\uFEFF\" id=\"W5M0MpCehiHzreSzNTczkc9d\"?>")
            append("<x:xmpmeta xmlns:x=\"adobe:ns:meta/\">")
            append("<rdf:RDF xmlns:rdf=\"http://www.w3.org/1999/02/22-rdf-syntax-ns#\">")
            append(trimmed)
            append("</rdf:RDF></x:xmpmeta><?xpacket end=\"w\"?>")
        }
    }
    val packetBytes = packet.toByteArray(StandardCharsets.UTF_8)
    val segmentLength = 2 + JPEG_XMP_APP1_HEADER.size + packetBytes.size
    if (segmentLength > 0xFFFF) return jpegBytes

    val out = ByteArrayOutputStream(jpegBytes.size + segmentLength + 2)
    // SOI (`FF D8`) を書き込み、直後に XMP APP1 セグメントを配置する
    out.write(0xFF)
    out.write(0xD8)
    out.write(0xFF)
    out.write(0xE1)
    out.write((segmentLength ushr 8) and 0xFF)
    out.write(segmentLength and 0xFF)
    out.write(JPEG_XMP_APP1_HEADER)
    out.write(packetBytes)

    var pos = 2
    while (pos < jpegBytes.size) {
        val markerStart = pos
        if (jpegBytes[pos] != 0xFF.toByte()) {
            out.write(jpegBytes, markerStart, jpegBytes.size - markerStart)
            break
        }
        while (pos < jpegBytes.size && jpegBytes[pos] == 0xFF.toByte()) {
            pos++
        }
        if (pos >= jpegBytes.size) {
            out.write(jpegBytes, markerStart, jpegBytes.size - markerStart)
            break
        }
        val marker = jpegBytes[pos].toInt() and 0xFF
        pos++

        // SOS (0xDA) / EOI (0xD9) に達したら残りをそのまま書き出して終了する
        if (marker == 0xDA || marker == 0xD9) {
            out.write(jpegBytes, markerStart, jpegBytes.size - markerStart)
            break
        }
        // 長さフィールドを持たないマーカー
        if (marker == 0x00 || marker == 0x01 || marker in 0xD0..0xD8) {
            out.write(jpegBytes, markerStart, pos - markerStart)
            continue
        }
        if (pos + 1 >= jpegBytes.size) {
            out.write(jpegBytes, markerStart, jpegBytes.size - markerStart)
            break
        }
        val segLen = ((jpegBytes[pos].toInt() and 0xFF) shl 8) or (jpegBytes[pos + 1].toInt() and 0xFF)
        if (segLen < 2 || pos + segLen > jpegBytes.size) {
            out.write(jpegBytes, markerStart, jpegBytes.size - markerStart)
            break
        }
        val payloadStart = pos + 2
        val payloadLen = segLen - 2
        val segEnd = pos + segLen
        val isExistingXmp = marker == 0xE1 &&
            payloadLen >= JPEG_XMP_APP1_HEADER.size &&
            hasPrefixAt(jpegBytes, payloadStart, JPEG_XMP_APP1_HEADER)
        if (!isExistingXmp) {
            out.write(jpegBytes, markerStart, segEnd - markerStart)
        }
        pos = segEnd
    }
    return out.toByteArray()
}

/** JPEG バイト列内の APP1 XMP セグメントから XMP パケット文字列を抽出する。 */
internal fun extractXmpFromJpeg(jpegBytes: ByteArray): String? {
    if (jpegBytes.size < 2 || jpegBytes[0] != 0xFF.toByte() || jpegBytes[1] != 0xD8.toByte()) {
        return null
    }
    var pos = 2
    while (pos < jpegBytes.size) {
        if (jpegBytes[pos] != 0xFF.toByte()) break
        while (pos < jpegBytes.size && jpegBytes[pos] == 0xFF.toByte()) pos++
        if (pos >= jpegBytes.size) break
        val marker = jpegBytes[pos].toInt() and 0xFF
        pos++
        if (marker == 0xDA || marker == 0xD9) break
        if (marker == 0x00 || marker == 0x01 || marker in 0xD0..0xD8) continue
        if (pos + 1 >= jpegBytes.size) break
        val segLen = ((jpegBytes[pos].toInt() and 0xFF) shl 8) or (jpegBytes[pos + 1].toInt() and 0xFF)
        if (segLen < 2 || pos + segLen > jpegBytes.size) break
        val payloadStart = pos + 2
        val payloadLen = segLen - 2
        val segEnd = pos + segLen
        if (marker == 0xE1 && payloadLen >= JPEG_XMP_APP1_HEADER.size && hasPrefixAt(jpegBytes, payloadStart, JPEG_XMP_APP1_HEADER)) {
            val xmlStart = payloadStart + JPEG_XMP_APP1_HEADER.size
            return String(jpegBytes, xmlStart, segEnd - xmlStart, StandardCharsets.UTF_8)
        }
        pos = segEnd
    }
    return null
}

private fun hasPrefixAt(source: ByteArray, offset: Int, prefix: ByteArray): Boolean {
    if (offset < 0 || offset + prefix.size > source.size) return false
    for (i in prefix.indices) {
        if (source[offset + i] != prefix[i]) return false
    }
    return true
}

/**
 * クイックアクション：シーン自動補正（LR-HELP-QA-061）。
 * 輝度分布を解析し、露出・コントラスト・シャドウ・ハイライト・自然な彩度を自動算出する。
 */
internal fun computeSceneEnhancement(bitmap: Bitmap, base: PhotoAdjustments = PhotoAdjustments()): PhotoAdjustments {
    val sample = if (bitmap.width > 96 || bitmap.height > 96) {
        Bitmap.createScaledBitmap(bitmap, 96, 96, true)
    } else bitmap
    val pixels = IntArray(sample.width * sample.height)
    sample.getPixels(pixels, 0, sample.width, 0, 0, sample.width, sample.height)
    if (sample !== bitmap) sample.recycle()

    var sumLuma = 0.0
    val hist = IntArray(256)
    var count = 0
    for (p in pixels) {
        if (Color.alpha(p) > 128) {
            val luma = ((Color.red(p) * 77 + Color.green(p) * 150 + Color.blue(p) * 29) / 256).coerceIn(0, 255)
            hist[luma]++
            sumLuma += luma
            count++
        }
    }
    if (count == 0) return base
    val mean = (sumLuma / count) / 255.0
    val exposureDelta = ((0.5 - mean) * 0.9).toFloat().coerceIn(-0.8f, 0.8f)

    fun percentile(frac: Float): Int {
        var acc = 0
        for (i in hist.indices) {
            acc += hist[i]
            if (acc >= count * frac) return i
        }
        return 255
    }
    val spread = (percentile(0.95f) - percentile(0.05f)).coerceAtLeast(40)
    val contrastBoost = (180f / spread).coerceIn(0.95f, 1.25f)
    return base.copy(
        exposure = (base.exposure + exposureDelta).coerceIn(-3f, 3f),
        contrast = contrastBoost,
        shadows = if (mean < 0.42) 0.22f else 0.08f,
        highlights = if (mean > 0.62) -0.20f else -0.05f,
        vibrance = 0.18f,
    )
}

/**
 * クイックアクション：人物レタッチ（LR-HELP-QA-062）。
 * 検出された顔情報を基に、肌なじみの良いソフトな明瞭度緩和と自然な明るさ補正を適用する。
 */
internal fun applyPeopleQuickRetouch(document: PhotoDocument, faces: List<PhotoFaceLandmarks>): PhotoDocument {
    val entries = if (document.faceLiquify.isNotEmpty()) {
        document.faceLiquify
    } else {
        faces.mapIndexed { idx, lm -> PhotoFaceLiquifyEntry(label = "顔 ${idx + 1}", landmarks = lm) }
    }
    return document.copy(
        faceLiquify = entries,
        all = document.all.copy(
            exposure = (document.all.exposure + 0.12f).coerceIn(-3f, 3f),
            shadows = (document.all.shadows + 0.15f).coerceIn(-1f, 1f),
            effects = document.all.effects.copy(
                texture = -0.18f,
                clarity = -0.10f,
            ),
        ),
    )
}

/** 64ビンRGB／輝度ヒストグラムとハイライト・シャドウのクリッピング統計。 */
internal class PhotoHistogramStats(
    val red: FloatArray,
    val green: FloatArray,
    val blue: FloatArray,
    val luma: FloatArray,
    val highlightClippedFraction: Float,
    val shadowClippedFraction: Float,
    val warningOverlay: Bitmap?,
)

/** ビットマップを高速にサブサンプリングしてヒストグラム統計とクリッピング警告オーバーレイを生成する。 */
internal fun computePhotoHistogramAndClipping(
    bitmap: Bitmap,
    generateWarningOverlay: Boolean,
): PhotoHistogramStats {
    val w = bitmap.width.coerceAtLeast(1)
    val h = bitmap.height.coerceAtLeast(1)
    val step = maxOf(1, maxOf(w, h) / 140)
    val sw = ((w + step - 1) / step).coerceAtLeast(1)
    val sh = ((h + step - 1) / step).coerceAtLeast(1)
    val rowPixels = IntArray(w)
    val redBins = IntArray(64)
    val greenBins = IntArray(64)
    val blueBins = IntArray(64)
    val lumaBins = IntArray(64)
    val overlayPixels = if (generateWarningOverlay) IntArray(sw * sh) else null
    var sampleCount = 0
    var highlightClipped = 0
    var shadowClipped = 0
    for (sy in 0 until sh) {
        val y = (sy * step).coerceAtMost(h - 1)
        bitmap.getPixels(rowPixels, 0, w, 0, y, w, 1)
        val rowOffset = sy * sw
        for (sx in 0 until sw) {
            val x = (sx * step).coerceAtMost(w - 1)
            val argb = rowPixels[x]
            if (Color.alpha(argb) < 16) continue
            val r = Color.red(argb)
            val g = Color.green(argb)
            val b = Color.blue(argb)
            val luma = ((299 * r + 587 * g + 114 * b) / 1000).coerceIn(0, 255)
            redBins[r shr 2]++
            greenBins[g shr 2]++
            blueBins[b shr 2]++
            lumaBins[luma shr 2]++
            sampleCount++
            val isHighlightClipped = r >= 250 || g >= 250 || b >= 250
            val isShadowClipped = r <= 5 && g <= 5 && b <= 5
            if (isHighlightClipped) {
                highlightClipped++
                overlayPixels?.set(rowOffset + sx, 0xB8FF3B30.toInt())
            } else if (isShadowClipped) {
                shadowClipped++
                overlayPixels?.set(rowOffset + sx, 0xB83B82F6.toInt())
            }
        }
    }
    fun normalize(bins: IntArray): FloatArray {
        val peak = bins.maxOrNull()?.coerceAtLeast(1) ?: 1
        return FloatArray(bins.size) { index -> (bins[index].toFloat() / peak).coerceIn(0f, 1f) }
    }
    val overlayBitmap = if (overlayPixels != null) {
        Bitmap.createBitmap(sw, sh, Bitmap.Config.ARGB_8888).apply {
            setPixels(overlayPixels, 0, sw, 0, 0, sw, sh)
        }
    } else null
    val total = sampleCount.coerceAtLeast(1).toFloat()
    return PhotoHistogramStats(
        red = normalize(redBins),
        green = normalize(greenBins),
        blue = normalize(blueBins),
        luma = normalize(lumaBins),
        highlightClippedFraction = highlightClipped / total,
        shadowClippedFraction = shadowClipped / total,
        warningOverlay = overlayBitmap,
    )
}
