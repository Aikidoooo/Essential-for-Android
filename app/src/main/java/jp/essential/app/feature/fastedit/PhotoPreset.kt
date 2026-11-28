package jp.essential.app.feature.fastedit

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.util.UUID

internal enum class PhotoPresetFieldGroup(val label: String) {
    Light("ライト"), Color("カラー"), Effects("効果"),
}

internal enum class PhotoPresetField(
    val label: String,
    val group: PhotoPresetFieldGroup,
    val xmpTag: String,
    val defaultValue: Float = 0f,
    val read: (PhotoPreset) -> Float,
) {
    Exposure("露光量", PhotoPresetFieldGroup.Light, "Exposure2012", read = { it.exposure }),
    Contrast("コントラスト", PhotoPresetFieldGroup.Light, "Contrast2012", 1f, read = { it.contrast }),
    Highlights("ハイライト", PhotoPresetFieldGroup.Light, "Highlights2012", read = { it.highlights }),
    Shadows("シャドウ", PhotoPresetFieldGroup.Light, "Shadows2012", read = { it.shadows }),
    Whites("白レベル", PhotoPresetFieldGroup.Light, "Whites2012", read = { it.whites }),
    Blacks("黒レベル", PhotoPresetFieldGroup.Light, "Blacks2012", read = { it.blacks }),
    Vibrance("自然な彩度", PhotoPresetFieldGroup.Color, "Vibrance", read = { it.vibrance }),
    Saturation("彩度", PhotoPresetFieldGroup.Color, "Saturation", 1f, read = { it.saturation }),
    Clarity("明瞭度", PhotoPresetFieldGroup.Effects, "Clarity2012", read = { it.clarity }),
    Texture("テクスチャ", PhotoPresetFieldGroup.Effects, "Texture", read = { it.texture }),
    Dehaze("かすみの除去", PhotoPresetFieldGroup.Effects, "Dehaze", read = { it.dehaze }),
    Vignette("周辺光量補正", PhotoPresetFieldGroup.Effects, "PostCropVignetteAmount", read = { it.vignette }),
    Grain("粒子", PhotoPresetFieldGroup.Effects, "GrainAmount", read = { it.grain }),
}

internal enum class PhotoPresetFieldScope(val label: String) {
    All("すべて"), Default("初期設定"), Modified("変更済み"), None("なし");

    fun fields(preset: PhotoPreset): Set<PhotoPresetField> = when (this) {
        All, Default -> PhotoPresetField.entries.toSet()
        Modified -> PhotoPresetField.entries.filterTo(mutableSetOf()) { it.read(preset) != it.defaultValue }
        None -> emptySet()
    }
}

/**
 * Lightroomのユーザープリセット相当。全体補正のうち、プリセットとして持ち運ぶ値を固定する。
 * マスク・レイヤー・クロップ・ローカル補正は対象外。
 */
internal data class PhotoPreset(
    val name: String,
    val exposure: Float = 0f,
    val contrast: Float = 1f,
    val highlights: Float = 0f,
    val shadows: Float = 0f,
    val whites: Float = 0f,
    val blacks: Float = 0f,
    val temperature: Float = 0f,
    val tint: Float = 0f,
    val vibrance: Float = 0f,
    val saturation: Float = 1f,
    val clarity: Float = 0f,
    val texture: Float = 0f,
    val dehaze: Float = 0f,
    val vignette: Float = 0f,
    val grain: Float = 0f,
    val id: String = UUID.randomUUID().toString(),
    val requiresRaw: Boolean = false,
    val requiresHdr: Boolean = false,
    val group: String = "ユーザー",
    val hidden: Boolean = false,
    val includedFields: Set<PhotoPresetField>? = null,
) {
    /** 部分互換プリセット非表示設定（LR-HELP-PRESET-134）向けの互換判定。 */
    fun isFullyCompatible(isRaw: Boolean, hdrEnabled: Boolean): Boolean =
        (!requiresRaw || isRaw) && (!requiresHdr || hdrEnabled)
    init {
        require(name.isNotBlank() && name.length <= 80 && id.isNotBlank())
        require(group.isNotBlank() && group.length <= 40)
        require(exposure.isFinite() && exposure in -3f..3f)
        require(listOf(highlights, shadows, whites, blacks, temperature, tint, vibrance, clarity, texture, dehaze, vignette, grain).all { it.isFinite() && it in -1f..1f })
        require(contrast.isFinite() && contrast in 0f..2f)
        require(saturation.isFinite() && saturation in 0f..2f)
    }

    fun applyTo(value: PhotoAdjustments): PhotoAdjustments = applyTo(value, 1f)

    /** 指定した適用量（0..2、標準1.0）で調整値へ適用する（LR-HELP-PRESET-130）。 */
    fun applyTo(value: PhotoAdjustments, amount: Float): PhotoAdjustments {
        val k = amount.coerceIn(0f, 2f)
        fun scaleZero(target: Float, min: Float, max: Float) = (target * k).coerceIn(min, max)
        fun scaleOne(target: Float, min: Float, max: Float) = (1f + (target - 1f) * k).coerceIn(min, max)
        fun selected(field: PhotoPresetField) = includedFields?.contains(field) != false
        return value.copy(
            exposure = if (selected(PhotoPresetField.Exposure)) scaleZero(exposure, -3f, 3f) else value.exposure,
            contrast = if (selected(PhotoPresetField.Contrast)) scaleOne(contrast, 0f, 2f) else value.contrast,
            highlights = if (selected(PhotoPresetField.Highlights)) scaleZero(highlights, -1f, 1f) else value.highlights,
            shadows = if (selected(PhotoPresetField.Shadows)) scaleZero(shadows, -1f, 1f) else value.shadows,
            whites = if (selected(PhotoPresetField.Whites)) scaleZero(whites, -1f, 1f) else value.whites,
            blacks = if (selected(PhotoPresetField.Blacks)) scaleZero(blacks, -1f, 1f) else value.blacks,
            temperature = if (includedFields == null) scaleZero(temperature, -1f, 1f) else value.temperature,
            tint = if (includedFields == null) scaleZero(tint, -1f, 1f) else value.tint,
            vibrance = if (selected(PhotoPresetField.Vibrance)) scaleZero(vibrance, -1f, 1f) else value.vibrance,
            saturation = if (selected(PhotoPresetField.Saturation)) scaleOne(saturation, 0f, 2f) else value.saturation,
            grain = if (selected(PhotoPresetField.Grain)) scaleZero(grain, 0f, 1f) else value.grain,
            effects = value.effects.copy(
                texture = if (selected(PhotoPresetField.Texture)) scaleZero(texture, -1f, 1f) else value.effects.texture,
                clarity = if (selected(PhotoPresetField.Clarity)) scaleZero(clarity, -1f, 1f) else value.effects.clarity,
                dehaze = if (selected(PhotoPresetField.Dehaze)) scaleZero(dehaze, -1f, 1f) else value.effects.dehaze,
                vignette = if (selected(PhotoPresetField.Vignette)) scaleZero(vignette, -1f, 1f) else value.effects.vignette,
            ),
        )
    }

    companion object {
        fun from(value: PhotoAdjustments, name: String): PhotoPreset = PhotoPreset(
            name = name.trim(),
            exposure = value.exposure,
            contrast = value.contrast,
            highlights = value.highlights,
            shadows = value.shadows,
            whites = value.whites,
            blacks = value.blacks,
            temperature = value.temperature,
            tint = value.tint,
            vibrance = value.vibrance,
            saturation = value.saturation,
            clarity = value.effects.clarity,
            texture = value.effects.texture,
            dehaze = value.effects.dehaze,
            vignette = value.effects.vignette,
            grain = value.grain
        )
    }
}

/**
 * Android フレームワーク（org.json）に依存せず JVM 単体テストでも動作する軽量 JSON コーデック。
 */
internal object PhotoSimpleJson {
    fun encode(value: Any?): String = buildString { appendValue(this, value) }

    fun parseObject(text: String): Map<String, Any?>? {
        val parser = Parser(text)
        parser.skipWhitespace()
        val value = parser.readObject() ?: return null
        parser.skipWhitespace()
        return if (parser.isAtEnd()) value else null
    }

    fun parseArray(text: String): List<Any?>? {
        val parser = Parser(text)
        parser.skipWhitespace()
        val value = parser.readArray() ?: return null
        parser.skipWhitespace()
        return if (parser.isAtEnd()) value else null
    }

    private fun appendValue(sb: StringBuilder, value: Any?) {
        when (value) {
            null -> sb.append("null")
            is Boolean -> sb.append(if (value) "true" else "false")
            is Byte, is Short, is Int, is Long -> sb.append(value.toString())
            is Float -> {
                if (value.isFinite()) sb.append(value.toString()) else sb.append("null")
            }
            is Double -> {
                if (value.isFinite()) sb.append(value.toString()) else sb.append("null")
            }
            is Number -> sb.append(value.toString())
            is String -> appendString(sb, value)
            is Map<*, *> -> {
                sb.append('{')
                var first = true
                for ((k, v) in value) {
                    if (k == null) continue
                    if (!first) sb.append(',')
                    first = false
                    appendString(sb, k.toString())
                    sb.append(':')
                    appendValue(sb, v)
                }
                sb.append('}')
            }
            is Iterable<*> -> {
                sb.append('[')
                var first = true
                for (item in value) {
                    if (!first) sb.append(',')
                    first = false
                    appendValue(sb, item)
                }
                sb.append(']')
            }
            else -> appendString(sb, value.toString())
        }
    }

    private fun appendString(sb: StringBuilder, text: String) {
        sb.append('"')
        for (ch in text) {
            when (ch) {
                '"' -> sb.append("\\\"")
                '\\' -> sb.append("\\\\")
                '\b' -> sb.append("\\b")
                '\u000C' -> sb.append("\\f")
                '\n' -> sb.append("\\n")
                '\r' -> sb.append("\\r")
                '\t' -> sb.append("\\t")
                else -> if (ch.code < 0x20) {
                    sb.append(String.format(java.util.Locale.US, "\\u%04x", ch.code))
                } else {
                    sb.append(ch)
                }
            }
        }
        sb.append('"')
    }

    private class Parser(private val src: String) {
        private var pos = 0

        fun isAtEnd(): Boolean = pos >= src.length

        fun skipWhitespace() {
            while (pos < src.length && src[pos].isWhitespace()) pos++
        }

        fun readValue(): Any? {
            skipWhitespace()
            if (pos >= src.length) return null
            return when (src[pos]) {
                '{' -> readObject()
                '[' -> readArray()
                '"' -> readString()
                't', 'f' -> readBoolean()
                'n' -> readNull()
                '-', in '0'..'9' -> readNumber()
                else -> throw IllegalArgumentException("不正なJSONトークン: ${src[pos]}")
            }
        }

        fun readObject(): Map<String, Any?>? {
            if (pos >= src.length || src[pos] != '{') return null
            pos++
            val map = linkedMapOf<String, Any?>()
            skipWhitespace()
            if (pos < src.length && src[pos] == '}') {
                pos++
                return map
            }
            while (pos < src.length) {
                skipWhitespace()
                if (pos >= src.length || src[pos] != '"') return null
                val key = readString() ?: return null
                skipWhitespace()
                if (pos >= src.length || src[pos] != ':') return null
                pos++
                val value = runCatching { readValue() }.getOrElse { return null }
                map[key] = value
                skipWhitespace()
                if (pos >= src.length) return null
                when (src[pos]) {
                    ',' -> pos++
                    '}' -> {
                        pos++
                        return map
                    }
                    else -> return null
                }
            }
            return null
        }

        fun readArray(): List<Any?>? {
            if (pos >= src.length || src[pos] != '[') return null
            pos++
            val list = mutableListOf<Any?>()
            skipWhitespace()
            if (pos < src.length && src[pos] == ']') {
                pos++
                return list
            }
            while (pos < src.length) {
                val value = runCatching { readValue() }.getOrElse { return null }
                list += value
                skipWhitespace()
                if (pos >= src.length) return null
                when (src[pos]) {
                    ',' -> pos++
                    ']' -> {
                        pos++
                        return list
                    }
                    else -> return null
                }
            }
            return null
        }

        private fun readString(): String? {
            if (pos >= src.length || src[pos] != '"') return null
            pos++
            val sb = StringBuilder()
            while (pos < src.length) {
                val ch = src[pos++]
                when (ch) {
                    '"' -> return sb.toString()
                    '\\' -> {
                        if (pos >= src.length) return null
                        when (val esc = src[pos++]) {
                            '"' -> sb.append('"')
                            '\\' -> sb.append('\\')
                            '/' -> sb.append('/')
                            'b' -> sb.append('\b')
                            'f' -> sb.append('\u000C')
                            'n' -> sb.append('\n')
                            'r' -> sb.append('\r')
                            't' -> sb.append('\t')
                            'u' -> {
                                if (pos + 4 > src.length) return null
                                val code = src.substring(pos, pos + 4).toIntOrNull(16) ?: return null
                                sb.append(code.toChar())
                                pos += 4
                            }
                            else -> sb.append(esc)
                        }
                    }
                    else -> sb.append(ch)
                }
            }
            return null
        }

        private fun readBoolean(): Boolean {
            return if (src.startsWith("true", pos)) {
                pos += 4
                true
            } else if (src.startsWith("false", pos)) {
                pos += 5
                false
            } else {
                throw IllegalArgumentException("不正な真偽値")
            }
        }

        private fun readNull(): Any? {
            if (src.startsWith("null", pos)) {
                pos += 4
                return null
            }
            throw IllegalArgumentException("不正なnull")
        }

        private fun readNumber(): Number {
            val start = pos
            if (src[pos] == '-') pos++
            while (pos < src.length && (src[pos].isDigit() || src[pos] in setOf('.', 'e', 'E', '+', '-'))) {
                pos++
            }
            val token = src.substring(start, pos)
            return if ('.' in token || 'e' in token || 'E' in token) {
                token.toDouble()
            } else {
                token.toLongOrNull() ?: token.toDouble()
            }
        }
    }
}

internal fun Map<String, Any?>.jsonString(key: String, default: String = ""): String =
    (this[key] as? String) ?: default

internal fun Map<String, Any?>.jsonNullableString(key: String): String? =
    (this[key] as? String)?.takeIf(String::isNotBlank)

internal fun Map<String, Any?>.jsonBoolean(key: String, default: Boolean = false): Boolean =
    (this[key] as? Boolean) ?: default

internal fun Map<String, Any?>.jsonInt(key: String, default: Int = 0): Int =
    (this[key] as? Number)?.toInt() ?: default

internal fun Map<String, Any?>.jsonDouble(key: String, default: Double = 0.0): Double =
    (this[key] as? Number)?.toDouble() ?: default

@Suppress("UNCHECKED_CAST")
internal fun Map<String, Any?>.jsonObject(key: String): Map<String, Any?>? =
    this[key] as? Map<String, Any?>

internal object PhotoPresetCodec {
    fun encode(presets: List<PhotoPreset>): String = PhotoSimpleJson.encode(
        presets.map { preset ->
            linkedMapOf<String, Any?>(
                "id" to preset.id,
                "name" to preset.name,
                "exposure" to preset.exposure,
                "contrast" to preset.contrast,
                "highlights" to preset.highlights,
                "shadows" to preset.shadows,
                "whites" to preset.whites,
                "blacks" to preset.blacks,
                "temperature" to preset.temperature,
                "tint" to preset.tint,
                "vibrance" to preset.vibrance,
                "saturation" to preset.saturation,
                "clarity" to preset.clarity,
                "texture" to preset.texture,
                "dehaze" to preset.dehaze,
                "vignette" to preset.vignette,
                "grain" to preset.grain,
                "requiresRaw" to preset.requiresRaw,
                "requiresHdr" to preset.requiresHdr,
                "group" to preset.group,
                "hidden" to preset.hidden,
                "includedFields" to preset.includedFields?.map { it.name }?.sorted(),
            )
        },
    )

    /** Lightroom互換のXMP（crs:*）形式で単体プリセットを書き出す（LR-HELP-PRESET-132）。 */
    fun encodeXmp(preset: PhotoPreset): String {
        fun pct(v: Float) = (v * 100f).toInt()
        fun pctOne(v: Float) = ((v - 1f) * 100f).toInt()
        val attributes = PhotoPresetField.entries.filter { preset.includedFields?.contains(it) != false }
            .joinToString("\n    ") { field ->
                val value = when (field) {
                    PhotoPresetField.Exposure -> String.format(java.util.Locale.US, "%.2f", preset.exposure)
                    PhotoPresetField.Contrast, PhotoPresetField.Saturation -> pctOne(field.read(preset)).toString()
                    else -> pct(field.read(preset)).toString()
                }
                "crs:${field.xmpTag}=\"$value\""
            }
        return """
            <x:xmpmeta xmlns:x="adobe:ns:meta/">
              <rdf:RDF xmlns:rdf="http://www.w3.org/1999/02/22-rdf-syntax-ns#">
                <rdf:Description xmlns:crs="http://ns.adobe.com/camera-raw-settings/1.0/"
                  $attributes/>
              </rdf:RDF>
            </x:xmpmeta>
        """.trimIndent()
    }

    /** XMP文字列からプリセットを取り込む（LR-HELP-PRESET-132）。 */
    fun decodeXmp(text: String, fallbackName: String = "XMPプリセット"): PhotoPreset? =
        decodePhotoCameraRawPreset(text, fallbackName, preserveFieldScope = true)

    @Suppress("UNCHECKED_CAST")
    fun decode(text: String): List<PhotoPreset> {
        val array = PhotoSimpleJson.parseArray(text) ?: return emptyList()
        val result = mutableListOf<PhotoPreset>()
        for (item in array) {
            val json = item as? Map<String, Any?> ?: continue
            val name = json.jsonString("name")
            if (name.isBlank()) continue
            result += PhotoPreset(
                name = name.take(80),
                exposure = json.jsonDouble("exposure", 0.0).toFloat(),
                contrast = json.jsonDouble("contrast", 1.0).toFloat(),
                highlights = json.jsonDouble("highlights", 0.0).toFloat(),
                shadows = json.jsonDouble("shadows", 0.0).toFloat(),
                whites = json.jsonDouble("whites", 0.0).toFloat(),
                blacks = json.jsonDouble("blacks", 0.0).toFloat(),
                temperature = json.jsonDouble("temperature", 0.0).toFloat(),
                tint = json.jsonDouble("tint", 0.0).toFloat(),
                vibrance = json.jsonDouble("vibrance", 0.0).toFloat(),
                saturation = json.jsonDouble("saturation", 1.0).toFloat(),
                clarity = json.jsonDouble("clarity", 0.0).toFloat(),
                texture = json.jsonDouble("texture", 0.0).toFloat(),
                dehaze = json.jsonDouble("dehaze", 0.0).toFloat(),
                vignette = json.jsonDouble("vignette", 0.0).toFloat(),
                grain = json.jsonDouble("grain", 0.0).toFloat(),
                id = json.jsonString("id").ifBlank { UUID.randomUUID().toString() },
                requiresRaw = json.jsonBoolean("requiresRaw", false),
                requiresHdr = json.jsonBoolean("requiresHdr", false),
                group = json.jsonString("group", "ユーザー").ifBlank { "ユーザー" }.take(40),
                hidden = json.jsonBoolean("hidden", false),
                includedFields = (json["includedFields"] as? List<*>)?.mapNotNull { name ->
                    PhotoPresetField.entries.firstOrNull { it.name == name }
                }?.toSet(),
            )
        }
        return result
    }
}

internal class PhotoPresetStore(private val baseDir: File) {
    constructor(context: Context) : this(context.filesDir)

    private val file get() = File(baseDir, "photo-presets.json")

    suspend fun load(): List<PhotoPreset> = withContext(Dispatchers.IO) {
        if (!file.isFile) return@withContext emptyList()
        runCatching { PhotoPresetCodec.decode(file.readText(Charsets.UTF_8)) }.getOrDefault(emptyList())
    }

    suspend fun save(preset: PhotoPreset): List<PhotoPreset> = withContext(Dispatchers.IO) {
        val current = load()
        val next = current.filterNot { it.name == preset.name } + preset
        write(next)
        next
    }

    suspend fun update(id: String, preset: PhotoPreset): List<PhotoPreset> = withContext(Dispatchers.IO) {
        val current = load()
        val previous = current.firstOrNull { it.id == id } ?: return@withContext current
        val next = current.map { if (it.id == id) preset.copy(id = id, name = previous.name) else it }
        write(next)
        next
    }

    suspend fun importJson(text: String): List<PhotoPreset> = withContext(Dispatchers.IO) {
        val current = load()
        val imported = runCatching { PhotoPresetCodec.decode(text) }.getOrDefault(emptyList())
        if (imported.isEmpty()) return@withContext current
        val byName = current.associateBy { it.name }.toMutableMap()
        imported.forEach { byName[it.name] = it }
        val next = byName.values.toList()
        write(next)
        next
    }

    suspend fun importXmp(xmpText: String, name: String = "XMPプリセット"): List<PhotoPreset> = withContext(Dispatchers.IO) {
        val parsed = PhotoPresetCodec.decodeXmp(xmpText, name) ?: return@withContext load()
        save(parsed)
    }

    /** 指定IDのプリセット名を変更する。 */
    suspend fun rename(id: String, newName: String): List<PhotoPreset> = withContext(Dispatchers.IO) {
        val normalized = newName.filterNot(Char::isISOControl).trim().take(80)
        if (normalized.isEmpty()) return@withContext load()
        val next = load().map { if (it.id == id) it.copy(name = normalized) else it }
        write(next)
        next
    }

    /** 指定IDのプリセット所属グループを変更する。 */
    suspend fun setGroup(id: String, groupName: String): List<PhotoPreset> = withContext(Dispatchers.IO) {
        val normalized = groupName.filterNot(Char::isISOControl).trim().ifBlank { "ユーザー" }.take(40)
        val next = load().map { if (it.id == id) it.copy(group = normalized) else it }
        write(next)
        next
    }

    /** 指定IDのプリセットの表示／非表示を設定する。 */
    suspend fun setHidden(id: String, hidden: Boolean): List<PhotoPreset> = withContext(Dispatchers.IO) {
        val next = load().map { if (it.id == id) it.copy(hidden = hidden) else it }
        write(next)
        next
    }

    /** 指定IDのプリセットの非表示状態を反転する。 */
    suspend fun toggleHidden(id: String): List<PhotoPreset> = withContext(Dispatchers.IO) {
        val next = load().map { if (it.id == id) it.copy(hidden = !it.hidden) else it }
        write(next)
        next
    }

    /** すべての非表示プリセットを再表示状態へ戻す。 */
    suspend fun unhideAll(): List<PhotoPreset> = withContext(Dispatchers.IO) {
        val next = load().map { if (it.hidden) it.copy(hidden = false) else it }
        write(next)
        next
    }

    fun exportJson(presets: List<PhotoPreset>): String = PhotoPresetCodec.encode(presets)

    suspend fun delete(id: String): List<PhotoPreset> = withContext(Dispatchers.IO) {
        val next = load().filterNot { it.id == id }
        write(next)
        next
    }

    suspend fun deleteByName(name: String): List<PhotoPreset> = withContext(Dispatchers.IO) {
        val next = load().filterNot { it.name == name }
        write(next)
        next
    }

    private fun write(presets: List<PhotoPreset>) {
        file.parentFile?.mkdirs()
        val temp = File(file.parentFile, "${file.name}.tmp")
        temp.writeText(PhotoPresetCodec.encode(presets), Charsets.UTF_8)
        if (!temp.renameTo(file)) {
            file.writeText(temp.readText(Charsets.UTF_8), Charsets.UTF_8)
            temp.delete()
        }
    }
}

/**
 * 組み込みプリセットカタログ（ポートレート／風景／シネマ／モノクロ／ビンテージ／HDRビビッド）。
 * すべて PhotoAdjustments と相互変換可能な PhotoPreset として提供する。
 */
internal object PhotoBuiltInPresets {
    val all: List<PhotoPreset> = listOf(
        PhotoPreset(
            id = "builtin_portrait_soft",
            name = "ポートレート・ソフト",
            group = "ポートレート",
            exposure = 0.18f,
            contrast = 0.94f,
            highlights = -0.18f,
            shadows = 0.24f,
            temperature = 0.08f,
            vibrance = 0.12f,
            saturation = 0.96f,
            clarity = -0.14f,
            texture = -0.18f,
        ),
        PhotoPreset(
            id = "builtin_portrait_natural",
            name = "ポートレート・ナチュラル",
            group = "ポートレート",
            exposure = 0.10f,
            contrast = 1.04f,
            highlights = -0.12f,
            shadows = 0.15f,
            temperature = 0.05f,
            tint = 0.04f,
            vibrance = 0.10f,
            saturation = 1.00f,
            clarity = -0.05f,
        ),
        PhotoPreset(
            id = "builtin_landscape_vivid",
            name = "風景・鮮やか",
            group = "風景",
            exposure = 0.05f,
            contrast = 1.16f,
            highlights = -0.22f,
            shadows = 0.20f,
            whites = 0.12f,
            blacks = -0.10f,
            vibrance = 0.34f,
            saturation = 1.14f,
            clarity = 0.22f,
            dehaze = 0.18f,
        ),
        PhotoPreset(
            id = "builtin_landscape_clear",
            name = "風景・クリア",
            group = "風景",
            contrast = 1.12f,
            highlights = -0.15f,
            shadows = 0.18f,
            temperature = -0.04f,
            vibrance = 0.20f,
            saturation = 1.05f,
            clarity = 0.28f,
            texture = 0.16f,
            dehaze = 0.26f,
        ),
        PhotoPreset(
            id = "builtin_cinema_teal",
            name = "シネマ・ティール",
            group = "シネマ",
            exposure = -0.05f,
            contrast = 1.24f,
            highlights = -0.25f,
            shadows = 0.12f,
            blacks = -0.18f,
            temperature = -0.14f,
            tint = -0.06f,
            vibrance = 0.16f,
            saturation = 0.90f,
            clarity = 0.14f,
            vignette = -0.22f,
        ),
        PhotoPreset(
            id = "builtin_cinema_moody",
            name = "シネマ・ムーディ",
            group = "シネマ",
            exposure = -0.15f,
            contrast = 1.30f,
            highlights = -0.32f,
            shadows = 0.08f,
            blacks = -0.24f,
            temperature = 0.08f,
            saturation = 0.82f,
            clarity = 0.18f,
            dehaze = 0.12f,
            vignette = -0.30f,
            grain = 0.15f,
        ),
        PhotoPreset(
            id = "builtin_mono_classic",
            name = "モノクロ・クラシック",
            group = "モノクロ",
            contrast = 1.18f,
            highlights = -0.10f,
            shadows = 0.12f,
            saturation = 0f,
            clarity = 0.18f,
            grain = 0.12f,
        ),
        PhotoPreset(
            id = "builtin_mono_contrast",
            name = "モノクロ・ハイコントラスト",
            group = "モノクロ",
            contrast = 1.42f,
            highlights = -0.16f,
            shadows = -0.12f,
            whites = 0.18f,
            blacks = -0.26f,
            saturation = 0f,
            clarity = 0.30f,
            vignette = -0.18f,
        ),
        PhotoPreset(
            id = "builtin_vintage_film",
            name = "ビンテージ・フィルム",
            group = "ビンテージ",
            exposure = 0.08f,
            contrast = 0.92f,
            highlights = -0.18f,
            shadows = 0.22f,
            blacks = 0.14f,
            temperature = 0.18f,
            tint = 0.06f,
            saturation = 0.84f,
            vignette = -0.24f,
            grain = 0.28f,
        ),
        PhotoPreset(
            id = "builtin_vintage_warm",
            name = "ビンテージ・ウォーム",
            group = "ビンテージ",
            exposure = 0.12f,
            contrast = 1.04f,
            highlights = -0.14f,
            shadows = 0.16f,
            temperature = 0.24f,
            vibrance = -0.10f,
            saturation = 0.92f,
            grain = 0.18f,
        ),
        PhotoPreset(
            id = "builtin_hdr_vivid",
            name = "HDRビビッド",
            group = "HDR",
            exposure = 0.14f,
            contrast = 1.22f,
            highlights = -0.34f,
            shadows = 0.36f,
            whites = 0.22f,
            blacks = -0.12f,
            vibrance = 0.38f,
            saturation = 1.16f,
            clarity = 0.26f,
            dehaze = 0.16f,
            requiresHdr = true,
        ),
    )

    /** 組み込みプリセットのグループ名一覧を重複なく返す。 */
    val groups: List<String> = all.map { it.group }.distinct()

    /** ID で組み込みプリセットを検索する。 */
    fun find(id: String?): PhotoPreset? = all.firstOrNull { it.id == id }

    /** グループ名で絞り込んだ組み込みプリセット一覧を返す。 */
    fun byGroup(group: String): List<PhotoPreset> = all.filter { it.group == group }

    /** RAW / HDR 環境との互換性を考慮したプリセット一覧を返す。 */
    fun compatible(isRaw: Boolean, hdrEnabled: Boolean, includePartial: Boolean = true): List<PhotoPreset> =
        if (includePartial) all else all.filter { it.isFullyCompatible(isRaw, hdrEnabled) }

    /** 指定IDの組み込みプリセットを PhotoAdjustments へ適用する。 */
    fun toAdjustments(
        id: String,
        base: PhotoAdjustments = PhotoAdjustments(),
        amount: Float = 1f,
    ): PhotoAdjustments? = find(id)?.applyTo(base, amount)
}
