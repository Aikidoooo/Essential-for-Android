package jp.essential.app.feature.fastedit

import android.graphics.Bitmap
import android.graphics.RuntimeShader
import android.os.Build
import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.graphics.asComposeRenderEffect
import jp.essential.app.feature.files.ReferencedFile
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

/** 色だけを元画像から再計算する。表示中のBitmapは変更せず、変形は既存の描画へ任せる。 */
internal suspend fun filmRenderImageColor(source: Bitmap, brightness: Float, saturation: Float,contrast:Float=1f,
    filterPreset:FilmFilterPreset=FilmFilterPreset.Original,filterIntensity:Float=0f,
    shadows:Float=0f,midtones:Float=0f,highlights:Float=0f): Bitmap = withContext(Dispatchers.Default) {
    require(brightness.isFinite() && saturation.isFinite())
    ensureActive()
    val look=filmYuvLook(filterPreset,filterIntensity)
    if(brightness==0f && saturation==1f && contrast==1f && shadows==0f && midtones==0f && highlights==0f &&
        look.saturationMultiplier==1f && look.uOffset==0f && look.vOffset==0f)return@withContext source
    val lumaTable=IntArray(256) { (filmAdjustedLuma(it.toFloat(),brightness,contrast,shadows,midtones,highlights).toInt()-16)*76309 }
    val adjustedSaturation=saturation*look.saturationMultiplier
    val uTable=IntArray(256) { (((it-128)*adjustedSaturation+128+look.uOffset).coerceIn(0f,255f).toInt()-128) }
    val vTable=IntArray(256) { (((it-128)*adjustedSaturation+128+look.vOffset).coerceIn(0f,255f).toInt()-128) }
    val redTable=IntArray(256) { vTable[it]*104597 }
    val greenBlueTable=IntArray(256) { uTable[it]*25675 }
    val greenRedTable=IntArray(256) { vTable[it]*53279 }
    val blueTable=IntArray(256) { uTable[it]*132201 }
    val output=Bitmap.createBitmap(source.width,source.height,Bitmap.Config.ARGB_8888)
    val row=IntArray(source.width)
    try {
        for(y in 0 until source.height) {
            if(y%16==0)ensureActive()
            source.getPixels(row,0,row.size,0,y,row.size,1)
            for(x in row.indices) {
                val color=row[x];val alpha=color ushr 24
                if(alpha==0) { row[x]=0;continue }
                val red=(color ushr 16) and 255;val green=(color ushr 8) and 255;val blue=color and 255
                // 16bit固定小数点と成分別の表で、画素ごとの浮動小数点除算を避ける。
                val luma=16+((16829*red+33039*green+6416*blue+32768) shr 16)
                val chromaBlue=128+((-9714*red-19070*green+28784*blue+32768) shr 16)
                val chromaRed=128+((28784*red-24103*green-4681*blue+32768) shr 16)
                val adjustedLuma=lumaTable[luma]
                val resultRed=((adjustedLuma+redTable[chromaRed]+32768) shr 16).coerceIn(0,255)
                val resultGreen=((adjustedLuma-greenBlueTable[chromaBlue]-greenRedTable[chromaRed]+32768) shr 16).coerceIn(0,255)
                val resultBlue=((adjustedLuma+blueTable[chromaBlue]+32768) shr 16).coerceIn(0,255)
                row[x]=(alpha shl 24) or (resultRed shl 16) or (resultGreen shl 8) or resultBlue
            }
            output.setPixels(row,0,row.size,0,y,row.size,1)
        }
        ensureActive()
        output
    } catch(error:Throwable) { output.recycle();throw error }
}

internal data class FilmImageColorPreview(val bitmap: Bitmap?, val effect: androidx.compose.ui.graphics.RenderEffect?)

/** 元画像はURIごとに読み、GPU利用時は画像を作り直さず、旧OSでは取消可能な仕事へ分ける。 */
@Composable
internal fun rememberFilmImageColorPreview(file: ReferencedFile, brightness: Float, saturation: Float,contrast:Float=1f,
    filterPreset:FilmFilterPreset=FilmFilterPreset.Original,filterIntensity:Float=0f,
    shadows:Float=0f,midtones:Float=0f,highlights:Float=0f,onError: () -> Unit): FilmImageColorPreview {
    val context=LocalContext.current
    val failed by rememberUpdatedState(onError)
    var source by remember(file.uri) { mutableStateOf<Bitmap?>(null) }
    var image by remember(file.uri) { mutableStateOf<Bitmap?>(null) }
    val shader=remember(file.uri) {
        if(Build.VERSION.SDK_INT>=33)runCatching { RuntimeShader(FILM_YUV_PREVIEW_SHADER) }.getOrNull() else null
    }
    val look=remember(filterPreset,filterIntensity) { filmYuvLook(filterPreset,filterIntensity) }
    val effectiveBrightness=(brightness+look.brightnessOffset).coerceIn(-1f,1f)
    val effectiveContrast=(contrast*look.contrastMultiplier).coerceIn(0f,2f)
    val neutral=effectiveBrightness==0f && saturation==1f && effectiveContrast==1f && shadows==0f && midtones==0f && highlights==0f &&
        look.saturationMultiplier==1f && look.uOffset==0f && look.vOffset==0f
    val effect=remember(shader,brightness,saturation,contrast,shadows,midtones,highlights,filterPreset,filterIntensity) {
        if(Build.VERSION.SDK_INT>=33 && shader!=null && !neutral)runCatching {
            listOf("gradeShadows","gradeMidtones","gradeHighlights","gradeGlobal").forEach { uniform ->
                shader.setFloatUniform(uniform,0f,0f,0f,0f)
            }
            shader.setFloatUniform("gradeSettings",0.5f,0f,0f,0f)
            shader.setFloatUniform("mixerEnabled",0f)
            for(bandIndex in 0 until 8) {
                shader.setFloatUniform("mixerBand$bandIndex",0f,0f,0f,0f)
            }
            shader.setFloatUniform("brightness",effectiveBrightness);shader.setFloatUniform("saturation",saturation);shader.setFloatUniform("contrast",effectiveContrast)
            shader.setFloatUniform("shadows",shadows);shader.setFloatUniform("midtones",midtones);shader.setFloatUniform("highlights",highlights)
            shader.setFloatUniform("lookSaturation",look.saturationMultiplier);shader.setFloatUniform("lookUOffset",look.uOffset);shader.setFloatUniform("lookVOffset",look.vOffset)
            shader.setFloatUniform("vignette",0f);shader.setFloatUniform("grain",0f);shader.setFloatUniform("opacity",1f)
            shader.setFloatUniform("cropTransform",0f,0f,1f,0f)
            shader.setFloatUniform("clipEffect",0f,0f,0f,1f)
            shader.setFloatUniform("clipSampleBounds",0f,0f,1f,1f)
            shader.setFloatUniform("clipEffectParams0",0f,0f,0f,0f)
            shader.setFloatUniform("clipEffectParams1",0f,0f,0f,0f)
            shader.setFloatUniform("clipEffectParams2",0f,0f,0f,0f)
            shader.setFloatUniform("clipEffectParams3",0f,0f,0f,0f)
            shader.setFloatUniform("resolution",0f,0f)
            android.graphics.RenderEffect.createRuntimeShaderEffect(shader,"contents").asComposeRenderEffect()
        }.getOrNull() else null
    }
    val useGpu=shader!=null && (neutral || effect!=null)
    LaunchedEffect(file.uri) {
        try { source=PhotoEditEngine(context).load(file,1280) }
        catch(error:CancellationException) { throw error }
        catch(_:Exception) { failed() }
    }
    LaunchedEffect(source,brightness,saturation,contrast,shadows,midtones,highlights,filterPreset,filterIntensity,useGpu) {
        val input=source?:return@LaunchedEffect
        try { image=if(useGpu)input else filmRenderImageColor(input,brightness,saturation,contrast,filterPreset,filterIntensity,shadows,midtones,highlights) }
        catch(error:CancellationException) { throw error }
        catch(_:Exception) { failed() }
    }
    // 描画側が参照しているBitmapを途中でrecycleせず、所有参照が消えた後にGCへ返す。
    val displayed=if(useGpu)source else image
    return remember(displayed,effect) { FilmImageColorPreview(displayed,effect) }
}
