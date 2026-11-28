package jp.essential.app.feature.fastedit

import java.util.Locale
import kotlin.math.abs

internal fun filmGradeVector(grade: PhotoGrade): FloatArray {
    val hue = grade.hue.mod(360f) / 60f
    val secondary = 1f - abs(hue % 2f - 1f)
    val rgb = when (hue.toInt()) {
        0 -> floatArrayOf(1f, secondary, 0f)
        1 -> floatArrayOf(secondary, 1f, 0f)
        2 -> floatArrayOf(0f, 1f, secondary)
        3 -> floatArrayOf(0f, secondary, 1f)
        4 -> floatArrayOf(secondary, 0f, 1f)
        else -> floatArrayOf(1f, 0f, secondary)
    }
    val luma = .2126f * rgb[0] + .7152f * rgb[1] + .0722f * rgb[2]
    return FloatArray(4) { channel ->
        if (channel == 3) grade.luminance * .35f else (rgb[channel] - luma) * grade.saturation * .35f
    }
}

/** RGBの各画素に輝度帯ウェイトを適用する。中立設定では追加フィルターを作らない。 */
internal fun filmGradingFilter(grading: PhotoColorGrading): String? {
    if (grading.isIdentity) return null
    fun number(value: Float) = String.format(Locale.US, "%.6f", value)
    val grades = List(4) { filmGradeVector(grading.band(it)) }
    val light = "clip((.2126*r(X,Y)+.7152*g(X,Y)+.0722*b(X,Y))/255+(${number(grading.balance * .25f)}),0,1)"
    val power = number(.7f + (1f - grading.blending) * 3f)
    val weights = "st(0,$light);st(1,pow(1-ld(0),$power));st(2,pow(1-abs(2*ld(0)-1),$power));" +
        "st(3,pow(ld(0),$power));st(4,ld(1)+ld(2)+ld(3));"
    fun mix(channel: Int) =
        "(${number(grades[3][channel])}+(${number(grades[0][channel])}*ld(1)+" +
            "${number(grades[1][channel])}*ld(2)+${number(grades[2][channel])}*ld(3))/ld(4))"
    fun expression(channel: Int, name: String): String {
        val original = "$name(X,Y)/255"
        return "${weights}st(5,${mix(3)});255*clip($original+if(gte(ld(5),0),1-$original,$original)*ld(5)+${mix(channel)},0,1)"
    }
    return "format=gbrp,geq=r='${expression(0, "r")}':g='${expression(1, "g")}':b='${expression(2, "b")}',format=yuv444p"
}

/** OpenGLとAGSLに同じ輝度帯計算を組み込む。 */
internal fun filmGradingShader(vector: String, grade: String): String = """
uniform $grade gradeShadows;
uniform $grade gradeMidtones;
uniform $grade gradeHighlights;
uniform $grade gradeGlobal;
uniform $grade gradeSettings;

$vector applyFilmGrading($vector rgb) {
    if (gradeSettings.w == 0.0) return rgb;
    float light = clamp(dot(rgb, $vector(0.2126, 0.7152, 0.0722)) + gradeSettings.y * 0.25, 0.0, 1.0);
    float power = 0.7 + (1.0 - gradeSettings.x) * 3.0;
    float shadow = pow(1.0 - light, power);
    float midtone = pow(1.0 - abs(2.0 * light - 1.0), power);
    float highlight = pow(light, power);
    $grade adjust = gradeGlobal + (gradeShadows * shadow + gradeMidtones * midtone + gradeHighlights * highlight) / (shadow + midtone + highlight);
    $vector tone = adjust.w >= 0.0 ? 1.0 - rgb : rgb;
    return clamp(rgb + tone * adjust.w + adjust.xyz, 0.0, 1.0);
}
"""

private val FILM_MIXER_CENTERS = floatArrayOf(0f, 30f, 60f, 120f, 180f, 240f, 270f, 330f)

/** 8色相帯の色相・彩度・輝度補正を FFmpeg の映像フィルタ式へ変換する（中立時は null）。 */
internal fun filmColorMixerFilter(mixer: PhotoColorMixer): String? {
    if (mixer.isIdentity) return null
    fun num(value: Float) = String.format(Locale.US, "%.6f", value)
    // 各帯域中心からの角度差に基づき、有効な帯域だけの連続線形ウェイト式を組み立てる。
    fun bandWeightExpr(index: Int): String {
        val c = FILM_MIXER_CENTERS[index]
        val prev = FILM_MIXER_CENTERS[(index + 7) % 8]
        val next = FILM_MIXER_CENTERS[(index + 1) % 8]
        val prevSpan = ((c - prev + 360f) % 360f).coerceAtLeast(1f)
        val nextSpan = ((next - c + 360f) % 360f).coerceAtLeast(1f)
        val s = "(mod(ld(3)-${num(c)}+540,360)-180)"
        val span = "if(lt($s,0),${num(prevSpan)},${num(nextSpan)})"
        return "max(0,1-abs($s)/$span)"
    }
    fun weightedSum(extract: (PhotoColorBand) -> Float): String {
        val terms = mixer.bands.mapIndexedNotNull { index, band ->
            val v = extract(band)
            if (abs(v) < 1e-6f) null else "${num(v)}*${bandWeightExpr(index)}"
        }
        return if (terms.isEmpty()) "0" else terms.joinToString("+")
    }
    val hueExpr = weightedSum { it.hue }
    val satExpr = weightedSum { it.saturation }
    val lumExpr = weightedSum { it.luminance }
    val pre = "st(0,max(r(X,Y),max(g(X,Y),b(X,Y)))/255);" +
        "st(1,min(r(X,Y),min(g(X,Y),b(X,Y)))/255);" +
        "st(2,max(ld(0)-ld(1),0.000001));" +
        "st(3,mod((if(eq(ld(0),r(X,Y)/255),(g(X,Y)-b(X,Y))/255/ld(2),if(eq(ld(0),g(X,Y)/255),(b(X,Y)-r(X,Y))/255/ld(2)+2,(r(X,Y)-g(X,Y))/255/ld(2)+4))*60)+360,360));" +
        "st(4,mod(ld(3)+($hueExpr)*30+360,360));" +
        "st(5,clip(ld(2)/max(ld(0),0.000001)*(1+($satExpr)),0,1));" +
        "st(6,ld(0)*ld(5));" +
        "st(7,ld(6)*(1-abs(mod(ld(4)/60,2)-1)));" +
        "st(8,ld(0)-ld(6));" +
        "st(9,($lumExpr)*0.5);"
    fun channelExpr(original: String, sectorExpr: String): String {
        val shifted = "(($sectorExpr)+ld(8))"
        val toned = "if(gte(ld(9),0),$shifted+(1-$shifted)*ld(9),$shifted*(1+ld(9)))"
        return "${pre}if(lte(ld(0)-ld(1),0.00001),$original,255*clip($toned,0,1))"
    }
    val rSector = "if(lt(ld(4),60),ld(6),if(lt(ld(4),120),ld(7),if(lt(ld(4),240),0,if(lt(ld(4),300),ld(7),ld(6)))))"
    val gSector = "if(lt(ld(4),60),ld(7),if(lt(ld(4),180),ld(6),if(lt(ld(4),240),ld(7),0)))"
    val bSector = "if(lt(ld(4),120),0,if(lt(ld(4),180),ld(7),if(lt(ld(4),300),ld(6),ld(7))))"
    return "format=gbrp,geq=r='${channelExpr("r(X,Y)", rSector)}':g='${channelExpr("g(X,Y)", gSector)}':b='${channelExpr("b(X,Y)", bSector)}',format=yuv444p"
}

/** OpenGL / AGSL 両対応の 8帯域 Color Mix シェーダー断片を生成する。 */
internal fun filmColorMixerShader(vector: String, vec4Type: String): String = """
uniform float mixerEnabled;
uniform $vec4Type mixerBand0;
uniform $vec4Type mixerBand1;
uniform $vec4Type mixerBand2;
uniform $vec4Type mixerBand3;
uniform $vec4Type mixerBand4;
uniform $vec4Type mixerBand5;
uniform $vec4Type mixerBand6;
uniform $vec4Type mixerBand7;

$vector applyFilmColorMixer($vector rgb) {
    if (mixerEnabled == 0.0) return rgb;
    float high = max(rgb.r, max(rgb.g, rgb.b));
    float low = min(rgb.r, min(rgb.g, rgb.b));
    float delta = high - low;
    if (delta <= 0.00001) return rgb;
    float rawHue = (high == rgb.r)
        ? (rgb.g - rgb.b) / delta
        : ((high == rgb.g) ? (rgb.b - rgb.r) / delta + 2.0 : (rgb.r - rgb.g) / delta + 4.0);
    float hue = mod(rawHue * 60.0 + 360.0, 360.0);

    float w0 = max(0.0, 1.0 - abs(mod(hue - 0.0 + 540.0, 360.0) - 180.0) / 30.0);
    float s1 = mod(hue - 30.0 + 540.0, 360.0) - 180.0;
    float w1 = max(0.0, 1.0 - abs(s1) / 30.0);
    float s2 = mod(hue - 60.0 + 540.0, 360.0) - 180.0;
    float w2 = max(0.0, 1.0 - abs(s2) / (s2 < 0.0 ? 30.0 : 60.0));
    float w3 = max(0.0, 1.0 - abs(mod(hue - 120.0 + 540.0, 360.0) - 180.0) / 60.0);
    float w4 = max(0.0, 1.0 - abs(mod(hue - 180.0 + 540.0, 360.0) - 180.0) / 60.0);
    float s5 = mod(hue - 240.0 + 540.0, 360.0) - 180.0;
    float w5 = max(0.0, 1.0 - abs(s5) / (s5 < 0.0 ? 60.0 : 30.0));
    float s6 = mod(hue - 270.0 + 540.0, 360.0) - 180.0;
    float w6 = max(0.0, 1.0 - abs(s6) / (s6 < 0.0 ? 30.0 : 60.0));
    float s7 = mod(hue - 330.0 + 540.0, 360.0) - 180.0;
    float w7 = max(0.0, 1.0 - abs(s7) / (s7 < 0.0 ? 60.0 : 30.0));

    float totalWeight = max(1.0, w0 + w1 + w2 + w3 + w4 + w5 + w6 + w7);
    $vector adjust = (mixerBand0.xyz * w0 + mixerBand1.xyz * w1 + mixerBand2.xyz * w2 + mixerBand3.xyz * w3 +
        mixerBand4.xyz * w4 + mixerBand5.xyz * w5 + mixerBand6.xyz * w6 + mixerBand7.xyz * w7) / totalWeight;

    float h = mod(hue + adjust.x * 30.0 + 360.0, 360.0);
    float s = clamp(delta / high * (1.0 + adjust.y), 0.0, 1.0);
    float chroma = high * s;
    float x = chroma * (1.0 - abs(mod(h / 60.0, 2.0) - 1.0));
    float m = high - chroma;
    $vector sector = (h < 60.0) ? $vector(chroma, x, 0.0)
        : ((h < 120.0) ? $vector(x, chroma, 0.0)
        : ((h < 180.0) ? $vector(0.0, chroma, x)
        : ((h < 240.0) ? $vector(0.0, x, chroma)
        : ((h < 300.0) ? $vector(x, 0.0, chroma) : $vector(chroma, 0.0, x)))));
    $vector outRgb = sector + m;
    float light = adjust.z * 0.5;
    outRgb = (light >= 0.0) ? (outRgb + (1.0 - outRgb) * light) : (outRgb * (1.0 + light));
    return clamp(outRgb, 0.0, 1.0);
}
"""
