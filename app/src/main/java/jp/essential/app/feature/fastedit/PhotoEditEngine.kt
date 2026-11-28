package jp.essential.app.feature.fastedit

import android.content.Context
import android.graphics.*
import android.net.Uri
import androidx.exifinterface.media.ExifInterface
import jp.essential.app.feature.files.*
import kotlinx.coroutines.*
import java.io.File
import java.util.UUID
import kotlin.math.*

/** すべての編集を元画像から再構成し、元ファイルを書き換えない。 */
private typealias PhotoSampleContext = suspend (Bitmap) -> Bitmap

/** 太字・斜体の組み合わせを Typeface 定数へ変換する。 */
internal fun photoTypefaceStyle(bold: Boolean, italic: Boolean): Int = when {
    bold && italic -> Typeface.BOLD_ITALIC
    bold -> Typeface.BOLD
    italic -> Typeface.ITALIC
    else -> Typeface.NORMAL
}

/** 範囲書式の区間ごとに文字色・書体・線を切り替える。 */
private fun photoTextRangePaint(
    text: PhotoText,
    style: PhotoTextStyle,
    size: Float,
    customTypeface: Typeface? = null,
) = Paint(Paint.ANTI_ALIAS_FLAG).apply {
    val typefaceStyle = photoTypefaceStyle(style.bold, style.italic)
    typeface = customTypeface?.let { Typeface.create(it, typefaceStyle) } ?: Typeface.create(text.font, typefaceStyle)
    textSize = size
    letterSpacing = text.tracking
    isUnderlineText = style.underline
    isStrikeThruText = style.strikethrough
    color = style.color
    alpha = (Color.alpha(style.color) * text.opacity).roundToInt()
    setShadowLayer(2f, 0f, 1f, Color.BLACK)
}

internal class PhotoEditEngine(private val context: Context, private val forceLegacyMultiply: Boolean = false) {
    private val maskCache = PhotoLayerMaskCache()
    private val fontLibrary by lazy { FilmFontLibraryStore(context) }
    private val layerCache = object : android.util.LruCache<String, Bitmap>(32 * 1024) {
        override fun sizeOf(key: String, value: Bitmap) = (value.allocationByteCount / 1024).coerceAtLeast(1)
    }
    fun releaseLayerCache() { layerCache.evictAll(); maskCache.clear() }
    private suspend fun layerBitmap(file: ReferencedFile, edge: Int): Bitmap {
        val key = "${file.uri}:$edge"
        return layerCache.get(key) ?: load(file, edge).also { layerCache.put(key, it) }
    }
    suspend fun load(file: ReferencedFile, edge: Int = 1536): Bitmap = withContext(Dispatchers.IO) {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        context.contentResolver.openInputStream(file.uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) {
            if (file.mimeType.equals("image/tiff", ignoreCase = true) ||
                file.name.substringAfterLast('.', "").lowercase() in setOf("tif", "tiff")) {
                return@withContext loadTiff(file, edge)
            }
            // BitmapFactoryが直接開けない32-bit float Linear DNGをフォールバック復号して再読込する。
            val dngBytes = context.contentResolver.openInputStream(file.uri)?.use { it.readBytes() }
            val decoded = dngBytes?.let(::decodeLinearRgbFrom32BitDng)
            if (decoded != null) {
                val (w, h, linear) = decoded
                val pixels = toneMapFusedHdrToPixels(linear, w * h)
                val full = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888).apply { setPixels(pixels, 0, w, 0, 0, w, h) }
                val longEdge = max(w, h)
                return@withContext if (longEdge > edge) {
                    val scale = edge.toFloat() / longEdge
                    val sw = (w * scale).toInt().coerceAtLeast(1)
                    val sh = (h * scale).toInt().coerceAtLeast(1)
                    Bitmap.createScaledBitmap(full, sw, sh, true).also { if (it !== full) full.recycle() }
                } else full
            }
        }
        require(bounds.outWidth > 0 && bounds.outHeight > 0) { "画像を読み込めませんでした" }
        var sample = 1
        while (max(bounds.outWidth, bounds.outHeight) / sample > edge || bounds.outWidth.toLong() * bounds.outHeight / sample / sample > 16_777_216L) sample *= 2
        val bitmap = context.contentResolver.openInputStream(file.uri)?.use {
            BitmapFactory.decodeStream(it, null, BitmapFactory.Options().apply { inSampleSize = sample; inPreferredConfig = Bitmap.Config.ARGB_8888 })
        } ?: error("画像を開けませんでした")
        val orientation = runCatching { context.contentResolver.openInputStream(file.uri)!!.use { ExifInterface(it).getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL) } }.getOrDefault(1)
        val matrix = Matrix().apply {
            when (orientation) {
                2 -> setScale(-1f, 1f); 3 -> setRotate(180f); 4 -> setScale(1f, -1f)
                5 -> { setRotate(90f); postScale(-1f, 1f) }; 6 -> setRotate(90f)
                7 -> { setRotate(270f); postScale(-1f, 1f) }; 8 -> setRotate(270f)
            }
        }
        if (matrix.isIdentity) bitmap else Bitmap.createBitmap(bitmap, 0, 0, bitmap.width, bitmap.height, matrix, true).also { if (it !== bitmap) bitmap.recycle() }
    }

    /** Androidで直接復号できないTIFFを、透過を保った1フレームとして読み込む。 */
    private suspend fun loadTiff(file: ReferencedFile, edge: Int): Bitmap {
        val input = File.createTempFile("photo-tiff-input-", ".tif", context.cacheDir)
        val output = File(context.cacheDir, "photo-tiff-preview-${UUID.randomUUID()}.png")
        try {
            requireNotNull(context.contentResolver.openInputStream(file.uri)).use { source ->
                input.outputStream().use { destination -> source.copyTo(destination) }
            }
            val limit = edge.coerceIn(1, 4096)
            val scale = "scale=w='min(iw,$limit)':h='min(ih,$limit)':force_original_aspect_ratio=decrease"
            FfmpegRunner.execute(context, listOf("-i", input.absolutePath, "-vf", scale,
                "-frames:v", "1", "-pix_fmt", "rgba", "-y", output.absolutePath))
            return checkNotNull(BitmapFactory.decodeFile(output.absolutePath)) { "TIFFを読み込めませんでした" }
        } finally {
            input.delete()
            output.delete()
        }
    }

    private fun matrix(source: Bitmap, value: PhotoAdjustments): ColorMatrix {
        var contrast = value.contrast * if (value.enhanced) 1.14f else 1f
        var offset = value.brightness * 255f
        val gains = floatArrayOf(1f, 1f, 1f)
        if (value.automatic) {
            val small = Bitmap.createScaledBitmap(source, 64, 64, true)
            val pixels = IntArray(4096); small.getPixels(pixels, 0, 64, 0, 0, 64, 64)
            if (small !== source) small.recycle()
            val histogram = IntArray(256); val sums = DoubleArray(3); var count = 0
            for (pixel in pixels) if (Color.alpha(pixel) > 128) {
                val r = Color.red(pixel); val g = Color.green(pixel); val b = Color.blue(pixel)
                histogram[((r * 77 + g * 150 + b * 29) / 256).coerceIn(0, 255)]++
                sums[0] += r; sums[1] += g; sums[2] += b; count++
            }
            if (count > 0) {
                fun percentile(fraction: Float): Int { var n = 0; for (i in histogram.indices) { n += histogram[i]; if (n >= count * fraction) return i }; return 255 }
                val low = percentile(.01f); val high = percentile(.99f)
                val autoContrast = (225f / (high - low).coerceAtLeast(80)).coerceIn(.9f, 1.6f)
                contrast *= autoContrast
                offset += 128f - (low + high) / 2f * autoContrast
                val average = sums.sum() / 3
                for (i in 0..2) gains[i] = (average / sums[i].coerceAtLeast(1.0)).toFloat().coerceIn(.85f, 1.18f)
            }
        }
        val shift = 128f * (1f - value.contrast) + offset
        val result = ColorMatrix(floatArrayOf(contrast * gains[0], 0f, 0f, 0f, shift, 0f, contrast * gains[1], 0f, 0f, shift,
            0f, 0f, contrast * gains[2], 0f, shift, 0f, 0f, 0f, 1f, 0f))
        result.postConcat(ColorMatrix().apply { setSaturation(value.saturation * if (value.enhanced) 1.08f else 1f) })
        when (value.filter) {
            PhotoFilter.Mono -> result.postConcat(ColorMatrix().apply { setSaturation(0f) })
            PhotoFilter.Warm -> result.postConcat(ColorMatrix(floatArrayOf(1.07f,0f,0f,0f,5f, 0f,1f,0f,0f,0f, 0f,0f,.92f,0f,0f, 0f,0f,0f,1f,0f)))
            PhotoFilter.Cool -> result.postConcat(ColorMatrix(floatArrayOf(.93f,0f,0f,0f,0f, 0f,1f,0f,0f,0f, 0f,0f,1.08f,0f,4f, 0f,0f,0f,1f,0f)))
            PhotoFilter.Sepia -> result.postConcat(ColorMatrix(floatArrayOf(.393f,.769f,.189f,0f,0f, .349f,.686f,.168f,0f,0f, .272f,.534f,.131f,0f,0f, 0f,0f,0f,1f,0f)))
            else -> Unit
        }
        return result
    }

    suspend fun render(source: Bitmap, document: PhotoDocument, mask: Bitmap? = null): Bitmap = withContext(Dispatchers.Default) {
        val output = Bitmap.createBitmap(source.width, source.height, Bitmap.Config.ARGB_8888)
        var transformed:Bitmap?=null
        try {
            val canvas = Canvas(output)
            val bounds = RectF(0f, 0f, source.width.toFloat(), source.height.toFloat())
            val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
            val globalMatrix = matrix(source, document.all)
            paint.colorFilter = ColorMatrixColorFilter(globalMatrix)
            canvas.drawBitmap(source, 0f, 0f, paint); paint.colorFilter = null
            val selectedShape=document.selectionMask?.let { maskCache.bitmap(it,source.width,source.height,source=source) }
            val regionalShape=if(document.regionalCaptured)document.regionalMask?.let { maskCache.bitmap(it,source.width,source.height,source=source) } else selectedShape
            if(document.all.hasToneChanges || document.subject!=PhotoAdjustments() || document.background!=PhotoAdjustments()) {
                // 矩形・AIも同じ混合へ通し、半透明素材の重ね描きでalphaを増やさない。
                val regionalDocument=if(document.regionalCaptured)document.copy(selection=document.regionalRectangle) else document
                applyPhotoRegionalColor(output,if(regionalShape!=null)regionalDocument.copy(selection=null) else regionalDocument,regionalShape ?: mask,
                    matrix(source,document.subject),matrix(source,document.background))
            }
            val regionalEffectMask=regionalShape ?: mask
            val regionalEffectSelection=if(regionalEffectMask==null)if(document.regionalCaptured)document.regionalRectangle else document.selection else null
            applyPhotoEffects(output,document.all.effects,document.subject.effects,document.background.effects,regionalEffectMask,regionalEffectSelection)
            if(document.backgroundBlur.amount>0f) {
                val blurMask=document.backgroundBlurSubjectMask?.let { maskCache.bitmap(it,source.width,source.height,source=source) }
                    ?: mask
                    ?: document.backgroundBlurFallbackMask?.let { maskCache.bitmap(it,source.width,source.height,source=source) }
                    ?: selectedShape
                    ?: (if(document.regionalCaptured)document.regionalMask?.let { maskCache.bitmap(it,source.width,source.height,source=source) } else null)
                    ?: (if(document.regionalCaptured)document.regionalRectangle else document.selection)?.let {
                        maskCache.bitmap(PhotoLayerMask(region=it),source.width,source.height,source=source)
                    }
                blurMask?.let { applyPhotoBackgroundBlur(output, it, document.backgroundBlur) }
            }
            if(document.lensBlur.amount>0f)applyPhotoLensBlur(output,document.lensBlur)
            applyPhotoDetails(output,document.all.details,document.subject.details,document.background.details,regionalEffectMask,regionalEffectSelection)
            val visibleLinear = document.linearMasks.filter { it.visible && !it.adjustments.isIdentity }
            val visibleRadial = document.radialMasks.filter { it.visible && !it.adjustments.isIdentity }
            if (visibleLinear.isNotEmpty() || visibleRadial.isNotEmpty()) {
                val sourceAspect = output.width.toFloat() / output.height.toFloat()
                val gradientAspect = photoGeometryOutputAspect(document, sourceAspect)
                val needsDisplayMap =
                    document.crop != PhotoRegion() ||
                        document.rotation != 0 ||
                        document.mirror ||
                        document.flip ||
                        document.straighten != 0f ||
                        document.guidedWarp != null
                val gradientGeometry = if (needsDisplayMap) {
                    runCatching { PhotoDisplayGeometry(document, sourceAspect) }.getOrNull()
                } else null
                val pointMapper: ((Float, Float, FloatArray) -> Unit)? = gradientGeometry?.let { geo ->
                    { nx, ny, out -> geo.displayInto(nx, ny, out) }
                }
                val pixels = IntArray(output.width * output.height)
                output.getPixels(pixels, 0, output.width, 0, 0, output.width, output.height)
                visibleLinear.forEach { linearMask ->
                    currentCoroutineContext().ensureActive()
                    val coverage = computeLinearGradientMaskArray(linearMask, output.width, output.height, gradientAspect, pointMapper)
                    applyPhotoGradientMaskToPixels(pixels, output.width, output.height, coverage, linearMask.adjustments)
                }
                visibleRadial.forEach { radialMask ->
                    currentCoroutineContext().ensureActive()
                    val coverage = computeRadialGradientMaskArray(radialMask, output.width, output.height, gradientAspect, pointMapper)
                    applyPhotoGradientMaskToPixels(pixels, output.width, output.height, coverage, radialMask.adjustments)
                }
                output.setPixels(pixels, 0, output.width, 0, 0, output.width, output.height)
            }
            applyPhotoFaceLiquify(output,document.faceLiquify)
            if (document.liquifyStrokes.isNotEmpty()) {
                applyPhotoLiquifyStrokes(output, document.liquifyStrokes.map { it.toPixelStroke(output.width, output.height) })
            }
            applyPhotoProfile(output,document.profileId,document.profileIntensity)
            applyPhotoHdrTone(output,document.hdr)
            if (document.removeBackground) {
                // 旧矩形のCLEAR境界は画素中心で判定するマスクと異なるため、その描画方式も保持する。
                val cutoutShape=if(document.cutoutCaptured)document.cutoutMask?.takeUnless { document.cutoutLegacyRectangle }?.let { maskCache.bitmap(it,source.width,source.height,source=source) } else selectedShape
                val selected = if(document.cutoutCaptured)document.cutoutMask?.region?.takeIf { document.cutoutLegacyRectangle } else document.selection
                require(cutoutShape!=null || mask != null || selected != null) { "先に領域を選択してください" }
                if(cutoutShape!=null) {
                    paint.xfermode=PorterDuffXfermode(PorterDuff.Mode.DST_IN)
                    paint.shader=BitmapShader(cutoutShape,Shader.TileMode.CLAMP,Shader.TileMode.CLAMP)
                    canvas.drawRect(bounds,paint);paint.shader=null
                } else if (selected != null) {
                    paint.xfermode = PorterDuffXfermode(PorterDuff.Mode.CLEAR)
                    val l = selected.left * source.width; val t = selected.top * source.height
                    val r = selected.right * source.width; val b = selected.bottom * source.height
                    canvas.drawRect(0f, 0f, bounds.right, t, paint); canvas.drawRect(0f, b, bounds.right, bounds.bottom, paint)
                    canvas.drawRect(0f, t, l, b, paint); canvas.drawRect(r, t, bounds.right, b, paint)
                } else {
                    paint.xfermode = PorterDuffXfermode(PorterDuff.Mode.DST_IN)
                    canvas.drawBitmap(mask!!, null, bounds, paint)
                }
                paint.xfermode = null
            }
            renderLayerStack(output,source,document,document.childrenOf(null))
            paint.clearShadowLayer(); paint.xfermode = null; paint.style = Paint.Style.FILL; paint.alpha = 255
            if (document.all.enhanced) sharpen(output)
            if (document.opacity < 1f) {
                paint.color = Color.argb((document.opacity.coerceIn(0f, 1f) * 255).roundToInt(), 255, 255, 255)
                paint.xfermode = PorterDuffXfermode(PorterDuff.Mode.DST_IN)
                canvas.drawRect(bounds, paint); paint.xfermode = null
            }
            transformed=transformPhotoBitmap(output,document)
            val corrected=applyPhotoOptics(transformed,document.optics)
            transformed=null
            corrected
        } catch (error: Throwable) {
            transformed?.takeUnless { it===output || it.isRecycled }?.recycle()
            if(!output.isRecycled)output.recycle()
            throw error
        }
    }

    /** 確定選択を薄く塗り、coverage境界を強調した表示専用画像へ変換する。 */
    suspend fun selectionOutline(source:Bitmap,document:PhotoDocument):Bitmap?=withContext(Dispatchers.Default) {
        val shape=document.selectionMask ?: document.selection?.let(::PhotoLayerMask) ?: return@withContext null
        val alpha=maskCache.bitmap(shape,source.width,source.height,source=source)
        var output:Bitmap?=Bitmap.createBitmap(source.width,source.height,Bitmap.Config.ARGB_8888)
        var transformed:Bitmap?=null
        try {
            val row=IntArray(source.width);val above=IntArray(source.width);val below=IntArray(source.width)
            val colors=IntArray(source.width)
            for(y in 0 until source.height) {
                currentCoroutineContext().ensureActive()
                alpha.getPixels(row,0,source.width,0,y,source.width,1)
                if(y==0)above.fill(0) else alpha.getPixels(above,0,source.width,0,y-1,source.width,1)
                if(y==source.height-1)below.fill(0) else alpha.getPixels(below,0,source.width,0,y+1,source.width,1)
                for(x in row.indices) {
                    val value=Color.alpha(row[x])
                    val left=if(x==0)0 else Color.alpha(row[x-1])
                    val right=if(x==row.lastIndex)0 else Color.alpha(row[x+1])
                    colors[x]=photoSelectionOutlinePixel(value,left,right,Color.alpha(above[x]),Color.alpha(below[x]))
                }
                output!!.setPixels(colors,0,source.width,0,y,source.width,1)
            }
            transformed=transformPhotoBitmap(output!!,document)
            output=null
            val corrected=applyPhotoOptics(transformed,document.optics)
            transformed=null
            corrected
        } catch(error:Throwable) {
            output?.recycle()
            transformed?.takeUnless { it.isRecycled }?.recycle()
            throw error
        }
    }

    /** 画像レイヤーを透明な文書面へ描き、そのalphaを選択範囲として固定する。 */
    suspend fun loadImageLayerAlphaAsSelection(source:Bitmap,document:PhotoDocument,layerKey:String,
        mergeMode:PhotoSelectionMergeMode=PhotoSelectionMergeMode.Replace):PhotoDocument?=withContext(Dispatchers.Default) {
        val ancestors=document.imageAlphaSelectionAncestorGroups(layerKey) ?: return@withContext null
        val layer=(document.layers().firstOrNull { it.key==layerKey } as? PhotoLayer.Image)?.value ?: return@withContext null
        val currentSelection=document.selectionMask ?: document.selection?.let(::PhotoLayerMask)
        if(mergeMode!=PhotoSelectionMergeMode.Replace && currentSelection==null)return@withContext null
        val output=Bitmap.createBitmap(source.width,source.height,Bitmap.Config.ARGB_8888)
        var projectedOutput:Bitmap?=null
        var layerAlpha:PhotoRasterAlpha?=null
        var layerMaskBitmap:Bitmap?=null
        var mergedBitmap:Bitmap?=null
        try {
            renderSingleLayer(output,source,PhotoLayer.Image(layer.copy(visible=true,blend=PhotoBlendMode.Normal)),document,
                canvas=Canvas(output),paint=Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG))
            var alphaOutput=output
            val aspect=source.width.toFloat()/source.height
            // 全体描画と同じく、子から外側へ親グループの姿勢・mask・不透明度を適用する。
            for(group in ancestors) {
                val next=renderImageAlphaThroughGroup(alphaOutput,source,document,group,aspect)
                if(alphaOutput!==output)alphaOutput.recycle()
                alphaOutput=next
                projectedOutput=next
            }
            layerAlpha=PhotoRasterAlpha.fromBitmap(alphaOutput)
            if(mergeMode==PhotoSelectionMergeMode.Replace)document.loadImageLayerAlphaAsSelection(layerKey,layerAlpha!!)
            else {
                val base=requireNotNull(currentSelection)
                val existing=maskCache.bitmap(base,source.width,source.height,source=source)
                layerMaskBitmap=layerAlpha!!.decode()
                mergedBitmap=Bitmap.createBitmap(source.width,source.height,Bitmap.Config.ARGB_8888)
                val baseRow=IntArray(source.width);val layerRow=IntArray(source.width);val mergedRow=IntArray(source.width)
                val operation=requireNotNull(mergeMode.operation)
                for(y in 0 until source.height) {
                    currentCoroutineContext().ensureActive()
                    existing.getPixels(baseRow,0,source.width,0,y,source.width,1)
                    layerMaskBitmap!!.getPixels(layerRow,0,source.width,0,y,source.width,1)
                    for(x in baseRow.indices) {
                        val baseCoverage=Color.alpha(baseRow[x])/255f
                        val layerCoverage=Color.alpha(layerRow[x])/255f
                        val coverage=combinePhotoMaskCoverage(baseCoverage,layerCoverage,operation)
                        mergedRow[x]=(coverage*255).roundToInt().coerceIn(0,255) shl 24
                    }
                    mergedBitmap!!.setPixels(mergedRow,0,source.width,0,y,source.width,1)
                }
                val mergedAlpha=PhotoRasterAlpha.fromBitmap(mergedBitmap!!)
                document.copy(selection=null,selectionMask=PhotoLayerMask(rasterAlpha=mergedAlpha)).preservePhotoEditRegionsFrom(document)
            }
        } finally {
            projectedOutput?.recycle()
            output.recycle()
            layerMaskBitmap?.recycle()
            mergedBitmap?.recycle()
        }
    }

    /** 親グループの通常描画と同じ順序・座標で、子のalphaへ変形・mask・不透明度を適用する。 */
    private suspend fun renderImageAlphaThroughGroup(input:Bitmap,source:Bitmap,document:PhotoDocument,
        group:PhotoLayerGroup,aspect:Float):Bitmap {
        val output=Bitmap.createBitmap(input.width,input.height,Bitmap.Config.ARGB_8888)
        var transformed:Bitmap?=null
        val layer=PhotoLayer.Group(group)
        try {
            val alphaMask=document.layerMasks[layer.key]?.takeIf { it.enabled }?.let {
                maskCache.bitmap(it,input.width,input.height,layer.maskTransform(aspect),source)
            }
            val plane=group.transform?.plane(aspect)
            if(group.passThrough && plane!=null) {
                val before=Bitmap.createBitmap(input.width,input.height,Bitmap.Config.ARGB_8888)
                try { mixProjectedPhotoGroup(output,before,input,plane,group.opacity,alphaMask) }
                finally { before.recycle() }
            } else if(group.passThrough) {
                mixGroupPixels(output,input,group.opacity,alphaMask)
            } else {
                val content=if(plane!=null)projectPhotoGroupBitmap(input,plane).also { transformed=it }
                    else if(alphaMask!=null)input.copy(Bitmap.Config.ARGB_8888,true).also { transformed=it }
                    else input
                maskGroupBitmap(content,alphaMask)
                compositePixels(output,content,group.blend,group.opacity,seed=group.id.hashCode())
            }
            return output
        } catch(error:Throwable) {
            output.recycle()
            throw error
        } finally {
            transformed?.recycle()
        }
    }

    private suspend fun renderLayerStack(output:Bitmap,source:Bitmap,document:PhotoDocument,items:List<PhotoLayer>,sampleContext:PhotoSampleContext?=null) {
        val canvas=Canvas(output);val paint=Paint(Paint.ANTI_ALIAS_FLAG)
            for(group in document.clippingGroups(items)) {
                currentCoroutineContext().ensureActive()
                val base=group.first()
                if(!base.visible || base.opacity<=0f)continue
                if(group.size==1) {
                    val sampled=if(base is PhotoLayer.Stroke && (base.value.cloneSource!=null || base.value.spotHealing))sampleContext?.invoke(output) else null
                    try { renderSingleLayer(output,source,base,document,cloneSource=sampled ?: output,canvas=canvas,paint=paint,sampleContext=sampleContext) }
                    finally { sampled?.recycle() }
                    continue
                }
                val isolated=Bitmap.createBitmap(source.width,source.height,Bitmap.Config.ARGB_8888)
                try {
                    val normal=base.clippingStyle(opacity=1f)
                    val baseContext:PhotoSampleContext={ local -> sampleComposite(local,output,base.blend,base.opacity,sampleContext,base.key.hashCode()) }
                    val baseSample=if(base is PhotoLayer.Stroke && (base.value.cloneSource!=null || base.value.spotHealing))sampleContext?.invoke(output) else null
                    try { renderSingleLayer(isolated,source,normal,document,baseSample ?: output,sampleContext=baseContext) }
                    finally { baseSample?.recycle() }
                    for(item in group.drop(1)) {
                        if(!item.visible || item.opacity<=0f)continue
                        if(item is PhotoLayer.Adjustment) {
                            applyAdjustment(isolated,item.value,document.layerMasks[item.key]?.takeIf { it.enabled },source)
                            continue
                        }
                        if(item is PhotoLayer.Stroke && item.value.retouch!=null) {
                            val alpha=document.layerMasks[item.key]?.takeIf { it.enabled }?.let {
                                maskCache.bitmap(it,source.width,source.height,item.maskTransform(source.width.toFloat()/source.height),source)
                            }
                            applyPhotoRetouch(isolated,item.value,item.opacity,alpha)
                            continue
                        }
                        val overlay=Bitmap.createBitmap(source.width,source.height,Bitmap.Config.ARGB_8888)
                        var sampled:Bitmap?=null
                        try {
                            // スタンプの採取元は、現在の下層と編集中の列を合成した表示にする。
                            if(item is PhotoLayer.Stroke && (item.value.cloneSource!=null || item.value.spotHealing)) {
                                sampled=baseContext(isolated)
                            }
                            val normalItem=item.clippingStyle()
                            val overlayContext:PhotoSampleContext={ local ->
                                val combined=isolated.copy(Bitmap.Config.ARGB_8888,true)
                                try { compositePixels(combined,local,item.blend,clipped=true,seed=item.key.hashCode());baseContext(combined) }
                                finally { combined.recycle() }
                            }
                            renderSingleLayer(overlay,source,normalItem,document,sampled ?: output,sampleContext=overlayContext)
                            compositePixels(isolated,overlay,item.blend,clipped=true,seed=item.key.hashCode())
                        } finally { sampled?.recycle();overlay.recycle() }
                    }
                    compositePixels(output,isolated,base.blend,base.opacity,seed=base.key.hashCode())
                } finally { isolated.recycle() }
            }
    }

    private suspend fun renderSingleLayer(output:Bitmap,source:Bitmap,item:PhotoLayer,document:PhotoDocument,cloneSource:Bitmap=output,
        canvas:Canvas=Canvas(output),paint:Paint=Paint(Paint.ANTI_ALIAS_FLAG),sampleContext:PhotoSampleContext?=null) {
        val bounds=RectF(0f,0f,source.width.toFloat(),source.height.toFloat())
        currentCoroutineContext().ensureActive()
        if (!item.visible || item.opacity <= 0f) return
        val layerMask = document.layerMasks[item.key]?.takeIf { it.enabled }
        if(item is PhotoLayer.Group) {
            renderGroup(output,source,document,item,sampleContext)
            return
        }
        if (item is PhotoLayer.Adjustment) {
            applyAdjustment(output, item.value, layerMask,source)
            return
        }
        if(item is PhotoLayer.Stroke && item.value.retouch!=null) {
            val alpha=layerMask?.let {
                maskCache.bitmap(it,source.width,source.height,item.maskTransform(source.width.toFloat()/source.height),source)
            }
            applyPhotoRetouch(output,item.value,item.opacity,alpha)
            return
        }
        val layerStyle = document.layerEffects[item.key]?.takeIf { !it.isIdentity }
        val hasLayerEffects = layerStyle != null && !(item is PhotoLayer.Stroke && item.value.erase)
        val legacyMultiply = !(item is PhotoLayer.Stroke && item.value.erase) && item.blend==PhotoBlendMode.Multiply && (android.os.Build.VERSION.SDK_INT<29 || forceLegacyMultiply)
        val pixelBlend = !(item is PhotoLayer.Stroke && item.value.erase) && item.blend.usesPixelBlend
        // 半透明色の8bit乗算丸めでしきい値を跨がないよう、特異点を持つ新モード・非破壊スタイルは中間描画する。
        val temporary = if(legacyMultiply || pixelBlend || hasLayerEffects) Bitmap.createBitmap(output.width,output.height,
            if(item.blend.requiresFloatIntermediate)Bitmap.Config.RGBA_F16 else Bitmap.Config.ARGB_8888) else null
        try {
        val layerCanvas = temporary?.let { Canvas(it) } ?: canvas
        paint.reset()
        paint.isAntiAlias = true; paint.isFilterBitmap = true
        configureLayerBlend(paint,if(temporary!=null)PhotoBlendMode.Normal else item.blend)
        val maskedLayer = if (layerMask != null) {
            val restore = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                if(item is PhotoLayer.Stroke && item.value.erase) xfermode=PorterDuffXfermode(PorterDuff.Mode.DST_OUT)
                else configureLayerBlend(this,if(temporary!=null)PhotoBlendMode.Normal else item.blend)
            }
            layerCanvas.saveLayer(bounds, restore).also { configureLayerBlend(paint,PhotoBlendMode.Normal) }
        } else null
        when (item) {
            is PhotoLayer.Adjustment -> Unit
            is PhotoLayer.Group -> Unit
            is PhotoLayer.Image -> {
                val layer = item.value
                val bitmap = layerBitmap(layer.file, max(source.width, source.height).coerceAtMost(4096))
                val width = source.width * layer.scale
                val height = layer.warp?.let { width/it.imageAspect } ?: (width * bitmap.height / bitmap.width)
                val saved = layerCanvas.save()
                paint.alpha = (layer.opacity * 255).roundToInt()
                if(layer.warp==null) {
                    layerCanvas.translate(source.width * layer.x, source.height * layer.y)
                    layerCanvas.rotate(layer.rotation)
                    layerCanvas.drawBitmap(bitmap, null, RectF(-width/2, -height/2, width/2, height/2), paint)
                }
                else {
                    // 最終の画素座標で四点を確定し、局所行列とCanvas変換を重ねる境界丸めを避ける。
                    val angle=Math.toRadians(layer.rotation.toDouble());val a=cos(angle);val b=sin(angle)
                    val destination=FloatArray(8)
                    layer.warp.corners.forEachIndexed { index,point ->
                        val x=(point.x-.5f)*width;val y=(point.y-.5f)*height
                        destination[index*2]=(source.width*layer.x+a*x-b*y).toFloat()
                        destination[index*2+1]=(source.height*layer.y+b*x+a*y).toFloat()
                    }
                    val mapping=Matrix()
                    require(mapping.setPolyToPoly(floatArrayOf(0f,0f,bitmap.width.toFloat(),0f,bitmap.width.toFloat(),bitmap.height.toFloat(),0f,bitmap.height.toFloat()),0,destination,0,4))
                    layerCanvas.drawBitmap(bitmap,mapping,paint)
                }
                layerCanvas.restoreToCount(saved)
            }
            is PhotoLayer.Stroke -> {
                val stroke = item.value
                val saved=layerCanvas.save()
                try {
                if(stroke.spotHealing) {
                    drawPhotoSpotHealing(layerCanvas,cloneSource,stroke,paint)
                } else if(stroke.cloneSource!=null) {
                    if(stroke.transform!=null)drawPhotoTransformedStamp(layerCanvas,cloneSource,stroke,paint,temporary?.config ?: Bitmap.Config.ARGB_8888)
                    else if(stroke.healing)drawPhotoHealing(layerCanvas,cloneSource,stroke,paint) else drawPhotoClone(layerCanvas,cloneSource,stroke,paint)
                } else if(stroke.colorFill) {
                    paint.color=stroke.color
                    paint.alpha=(Color.alpha(stroke.color)*stroke.opacity).roundToInt()
                    paint.style=Paint.Style.FILL
                    layerCanvas.drawRect(bounds,paint)
                } else {
                stroke.transform?.let { layerCanvas.concat(it.plane(source.width.toFloat()/source.height).pixelMatrix(source.width,source.height)) }
                paint.color = if (stroke.erase) Color.WHITE else stroke.color
                paint.alpha = (paint.alpha * stroke.opacity).roundToInt()
                paint.strokeWidth = stroke.width * min(source.width, source.height)
                paint.style = Paint.Style.STROKE; paint.strokeCap = Paint.Cap.ROUND; paint.strokeJoin = Paint.Join.ROUND
                if (stroke.erase && maskedLayer == null) paint.xfermode = PorterDuffXfermode(PorterDuff.Mode.DST_OUT)
                val points = stroke.points
                val customBrush = stroke.hardness < 0.999f || stroke.roundness < 0.999f
                if (!customBrush) {
                    if (points.size == 1) layerCanvas.drawCircle(points[0].x * source.width, points[0].y * source.height, paint.strokeWidth / 2,
                        Paint(paint).apply { style = Paint.Style.FILL })
                    else if (points.isNotEmpty()) {
                        val path = Path().apply {
                            moveTo(points[0].x * source.width, points[0].y * source.height)
                            for (index in 1 until points.size) lineTo(points[index].x * source.width, points[index].y * source.height)
                        }
                        layerCanvas.drawPath(path, paint)
                    }
                } else if (points.isNotEmpty()) {
                    val major = paint.strokeWidth.coerceAtLeast(1f)
                    val minor = (major * stroke.roundness).coerceAtLeast(1f)
                    val blurRadius = ((minor * 0.5f) * (1f - stroke.hardness)).coerceAtMost(max(source.width, source.height).toFloat())
                    val strokeAlpha = paint.alpha.coerceIn(0, 255)
                    val useIsolatedAlpha = !stroke.erase && points.size > 1 && strokeAlpha < 255
                    val alphaSave = if (useIsolatedAlpha) {
                        layerCanvas.saveLayerAlpha(0f, 0f, source.width.toFloat(), source.height.toFloat(), strokeAlpha)
                    } else null
                    val stampPaint = Paint(paint).apply {
                        style = Paint.Style.FILL
                        if (useIsolatedAlpha) alpha = 255
                        if (blurRadius > 0.01f) maskFilter = BlurMaskFilter(blurRadius, BlurMaskFilter.Blur.NORMAL)
                    }
                    val ovalBounds = RectF()
                    try {
                        fun stamp(nx: Float, ny: Float) {
                            val px = nx * source.width
                            val py = ny * source.height
                            val stampSaved = layerCanvas.save()
                            if (stroke.angle != 0f) layerCanvas.rotate(stroke.angle, px, py)
                            ovalBounds.set(px - major * 0.5f, py - minor * 0.5f, px + major * 0.5f, py + minor * 0.5f)
                            layerCanvas.drawOval(ovalBounds, stampPaint)
                            layerCanvas.restoreToCount(stampSaved)
                        }
                        if (points.size == 1) {
                            stamp(points[0].x, points[0].y)
                        } else {
                            val step = (minor * 0.22f).coerceAtLeast(0.5f)
                            var stampCount = 0
                            for (index in 1 until points.size) {
                                val start = points[index - 1]
                                val end = points[index]
                                val dist = hypot((end.x - start.x) * source.width, (end.y - start.y) * source.height)
                                val count = ceil(dist / step).toInt().coerceIn(1, 8192)
                                for (part in 0..count) {
                                    if (stampCount >= 65536) break
                                    val frac = part.toFloat() / count
                                    stamp(start.x + (end.x - start.x) * frac, start.y + (end.y - start.y) * frac)
                                    stampCount++
                                }
                                if (stampCount >= 65536) break
                            }
                        }
                    } finally {
                        if (alphaSave != null) layerCanvas.restoreToCount(alphaSave)
                    }
                }
                }
                } finally { layerCanvas.restoreToCount(saved) }
            }
            is PhotoLayer.Text -> {
                val text = item.value
                val saved = layerCanvas.save()
                if(text.warp==null)layerCanvas.rotate(text.rotation, text.x * source.width, text.y * source.height)
                else layerCanvas.concat(PhotoTextGeometry(text).drawPlane(text,source.width.toFloat()/source.height).pixelMatrix(source.width,source.height))
                val baseTextSize=text.size*source.width
                val textSize=if(text.verticalPosition==PhotoTextVerticalPosition.Normal)baseTextSize else baseTextSize*.75f
                val scriptOffset=when(text.verticalPosition) {
                    PhotoTextVerticalPosition.Normal -> 0f
                    PhotoTextVerticalPosition.Superscript -> -baseTextSize*.35f
                    PhotoTextVerticalPosition.Subscript -> baseTextSize*.2f
                }
                val resolvedCustomTypeface = fontLibrary.resolve(text.font)
                if(text.spans.isEmpty()) {
                    val typefaceStyle = photoTypefaceStyle(text.bold, text.italic)
                    paint.typeface = resolvedCustomTypeface?.let { Typeface.create(it, typefaceStyle) } ?: Typeface.create(text.font, typefaceStyle)
                    paint.textAlign = when(text.alignment) {
                        PhotoTextAlignment.Left -> Paint.Align.LEFT
                        PhotoTextAlignment.Center -> Paint.Align.CENTER
                        PhotoTextAlignment.Right -> Paint.Align.RIGHT
                    }
                    paint.color = text.color; paint.alpha = (paint.alpha * text.opacity).roundToInt()
                    paint.textSize = textSize
                    paint.letterSpacing=text.tracking
                    paint.isUnderlineText=text.underline
                    paint.isStrikeThruText=text.strikethrough
                    paint.setShadowLayer(2f, 0f, 1f, Color.BLACK)
                    val displayText=if(text.allCaps)text.text.uppercase(java.util.Locale.ROOT) else text.text
                    displayText.lines().forEachIndexed { index, line ->
                        layerCanvas.drawText(line, text.x * source.width, text.y * source.height + scriptOffset + index * baseTextSize * text.lineSpacing, paint)
                    }
                } else {
                    // 範囲書式は行ごとに分割し、行の合計幅から揃え位置を決めてから左から描く。
                    val displayText=text.rangedDisplayText()
                    val segments=text.resolvedTextSegments()
                    var lineStart=0
                    displayText.split('\n').forEachIndexed { index, rawLine ->
                        val line=rawLine.removeSuffix("\r")
                        val lineEnd=lineStart+line.length
                        val pieces=segments.filter { it.end>lineStart && it.start<lineEnd }
                        val paints=pieces.map { photoTextRangePaint(text,it.style,textSize,resolvedCustomTypeface) }
                        val widths=paints.mapIndexed { pieceIndex, piecePaint ->
                            val from=maxOf(pieces[pieceIndex].start,lineStart);val to=minOf(pieces[pieceIndex].end,lineEnd)
                            piecePaint.measureText(displayText.substring(from,to))
                        }
                        val total=widths.sum()
                        var x=text.x * source.width + when(text.alignment) {
                            PhotoTextAlignment.Left -> 0f
                            PhotoTextAlignment.Center -> -total/2f
                            PhotoTextAlignment.Right -> -total
                        }
                        val baseline=text.y * source.height + scriptOffset + index * baseTextSize * text.lineSpacing
                        pieces.forEachIndexed { pieceIndex, piece ->
                            val from=maxOf(piece.start,lineStart);val to=minOf(piece.end,lineEnd)
                            if(from<to)layerCanvas.drawText(displayText.substring(from,to),x,baseline,paints[pieceIndex])
                            x+=widths[pieceIndex]
                        }
                        lineStart+=rawLine.length+1
                    }
                }
                layerCanvas.restoreToCount(saved)
            }
        }
        if (maskedLayer != null && layerMask != null) {
            val alpha = maskCache.bitmap(layerMask, source.width, source.height, item.maskTransform(source.width.toFloat()/source.height),source)
            // A8画像を直接描くと透明部が描画範囲から外れるため、全面を覆うシェーダーとして使う。
            val maskPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                shader = BitmapShader(alpha, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP)
                xfermode = PorterDuffXfermode(PorterDuff.Mode.DST_IN)
            }
            layerCanvas.drawRect(bounds, maskPaint)
            layerCanvas.restoreToCount(maskedLayer)
        }
        if (temporary != null && hasLayerEffects && layerStyle != null) {
            val styled = applyPhotoLayerEffects(temporary, layerStyle)
            if (styled !== temporary) {
                val styledCanvas = Canvas(temporary)
                styledCanvas.drawColor(Color.TRANSPARENT, PorterDuff.Mode.CLEAR)
                styledCanvas.drawBitmap(styled, 0f, 0f, null)
                styled.recycle()
            }
        }
        if(temporary!=null) compositePixels(output,temporary,item.blend,seed=item.key.hashCode())
        } finally { temporary?.recycle() }
    }

    /** 採取が必要なときだけ、現在の階層を親の表示へ戻して合成する。 */
    private suspend fun sampleComposite(local:Bitmap,backdrop:Bitmap,blend:PhotoBlendMode,opacity:Float,parent:PhotoSampleContext?,seed:Int=0):Bitmap {
        val composed=backdrop.copy(Bitmap.Config.ARGB_8888,true)
        try { compositePixels(composed,local,blend,opacity,seed=seed);return rootSample(composed,parent) }
        catch(error:Throwable) { if(!composed.isRecycled)composed.recycle();throw error }
    }
    private suspend fun rootSample(composed:Bitmap,parent:PhotoSampleContext?):Bitmap {
        if(parent==null)return composed
        try { return parent(composed) } finally { composed.recycle() }
    }
    private fun maskGroupBitmap(bitmap:Bitmap,alpha:Bitmap?) {
        if(alpha==null)return
        Canvas(bitmap).drawRect(0f,0f,bitmap.width.toFloat(),bitmap.height.toFloat(),Paint().apply {
            shader=BitmapShader(alpha,Shader.TileMode.CLAMP,Shader.TileMode.CLAMP);xfermode=PorterDuffXfermode(PorterDuff.Mode.DST_IN)
        })
    }
    private suspend fun mixGroupPixels(output:Bitmap,edited:Bitmap,opacity:Float,alpha:Bitmap?) {
        val original=IntArray(output.width);val row=IntArray(output.width);val maskRow=alpha?.let { IntArray(output.width) }
        for(y in 0 until output.height) {
            currentCoroutineContext().ensureActive()
            output.getPixels(original,0,output.width,0,y,output.width,1);edited.getPixels(row,0,output.width,0,y,output.width,1)
            if(maskRow!=null)alpha.getPixels(maskRow,0,output.width,0,y,output.width,1)
            for(x in row.indices)row[x]=interpolatePhotoGroupPixel(original[x],row[x],opacity*(maskRow?.let { (it[x] ushr 24)/255f } ?: 1f))
            output.setPixels(row,0,output.width,0,y,output.width,1)
        }
    }
    private suspend fun renderGroup(output:Bitmap,source:Bitmap,document:PhotoDocument,layer:PhotoLayer.Group,parentSample:PhotoSampleContext?) {
        val group=layer.value
        if(group.transform!=null) {
            renderProjectedGroup(output,source,document,layer,parentSample)
            return
        }
        val mask=document.layerMasks[layer.key]?.takeIf { it.enabled }
        val children=document.childrenOf(layer.key)
        if(group.passThrough && mask==null && group.opacity==1f) {
            renderLayerStack(output,source,document,children,parentSample)
            return
        }
        val alpha=mask?.let { maskCache.bitmap(it,source.width,source.height,layer.maskTransform(source.width.toFloat()/source.height),source) }
        val edited=if(group.passThrough)output.copy(Bitmap.Config.ARGB_8888,true) else Bitmap.createBitmap(output.width,output.height,Bitmap.Config.ARGB_8888)
        try {
            val childSample:PhotoSampleContext={ local ->
                if(group.passThrough) {
                    val composed=output.copy(Bitmap.Config.ARGB_8888,true)
                    try { mixGroupPixels(composed,local,group.opacity,alpha);rootSample(composed,parentSample) }
                    catch(error:Throwable) { if(!composed.isRecycled)composed.recycle();throw error }
                } else {
                    val masked=if(alpha==null)null else local.copy(Bitmap.Config.ARGB_8888,true)
                    try { if(masked!=null)maskGroupBitmap(masked,alpha);sampleComposite(masked ?: local,output,group.blend,group.opacity,parentSample,group.id.hashCode()) }
                    finally { masked?.recycle() }
                }
            }
            renderLayerStack(edited,source,document,children,childSample)
            if(group.passThrough)mixGroupPixels(output,edited,group.opacity,alpha)
            else { maskGroupBitmap(edited,alpha);compositePixels(output,edited,group.blend,group.opacity,seed=group.id.hashCode()) }
        } finally { edited.recycle() }
    }
    private suspend fun renderProjectedGroup(output:Bitmap,source:Bitmap,document:PhotoDocument,layer:PhotoLayer.Group,parentSample:PhotoSampleContext?) {
        val group=layer.value;val plane=requireNotNull(group.transform).plane(source.width.toFloat()/source.height)
        val mask=document.layerMasks[layer.key]?.takeIf { it.enabled }
        val alpha=mask?.let { maskCache.bitmap(it,source.width,source.height,layer.maskTransform(source.width.toFloat()/source.height),source) }
        val before=if(group.passThrough)pullPhotoGroupBitmap(output,plane) else null
        val edited=before?.copy(Bitmap.Config.ARGB_8888,true) ?: Bitmap.createBitmap(output.width,output.height,Bitmap.Config.ARGB_8888)
        suspend fun merge(target:Bitmap,local:Bitmap) {
            if(before!=null)mixProjectedPhotoGroup(target,before,local,plane,group.opacity,alpha)
            else {
                val projected=projectPhotoGroupBitmap(local,plane)
                try { maskGroupBitmap(projected,alpha);compositePixels(target,projected,group.blend,group.opacity,seed=group.id.hashCode()) }
                finally { projected.recycle() }
            }
        }
        try {
            val childSample:PhotoSampleContext={ local ->
                val composed=output.copy(Bitmap.Config.ARGB_8888,true)
                try {
                    merge(composed,local)
                    val rooted=rootSample(composed,parentSample)
                    try { pullPhotoGroupBitmap(rooted,plane) } finally { rooted.recycle() }
                } catch(error:Throwable) { if(!composed.isRecycled)composed.recycle();throw error }
            }
            renderLayerStack(edited,source,document,document.childrenOf(layer.key),childSample)
            merge(output,edited)
        } finally { before?.recycle();edited.recycle() }
    }
    suspend fun maskPreview(source:Bitmap,document:PhotoDocument,layer:PhotoLayer,value:PhotoLayerMask,selectionEditing:Boolean=false):Bitmap=withContext(Dispatchers.Default) {
        val alpha=maskCache.bitmap(value.copy(enabled=true),source.width,source.height,layer.maskTransform(source.width.toFloat()/source.height),source)
        // マスクは子の平面で評価し、祖先ごとに描画と同じ順の再標本化を行う。
        var projected=alpha
        try {
            if(!selectionEditing) {
                var parent=document.parentGroups[layer.key]
                while(parent!=null) {
                    val group=document.groups.first { "group:${it.id}"==parent }
                    group.transform?.let {
                        val next=projectPhotoGroupBitmap(projected,it.plane(source.width.toFloat()/source.height))
                        if(projected!==alpha)projected.recycle()
                        projected=next
                    }
                    parent=document.parentGroups[parent]
                }
            }
        val output=Bitmap.createBitmap(source.width,source.height,Bitmap.Config.ARGB_8888)
        var transformed:Bitmap?=null
        try {
            val row=IntArray(source.width)
            for(y in 0 until source.height) {
                currentCoroutineContext().ensureActive();projected.getPixels(row,0,source.width,0,y,source.width,1)
                for(x in row.indices) { val channel=row[x] ushr 24;row[x]=Color.rgb(channel,channel,channel) }
                output.setPixels(row,0,source.width,0,y,source.width,1)
            }
            transformed=transformPhotoBitmap(output,document)
            val corrected=applyPhotoOptics(transformed,document.optics)
            transformed=null
            corrected
        } catch(error:Throwable) {
            transformed?.takeUnless { it===output || it.isRecycled }?.recycle()
            if(!output.isRecycled)output.recycle()
            throw error
        }
        } finally { if(projected!==alpha)projected.recycle() }
    }
    private fun configureLayerBlend(paint:Paint,mode:PhotoBlendMode) {
        if(mode.usesPixelBlend) { configureLayerBlend(paint,PhotoBlendMode.Normal);return }
        if(android.os.Build.VERSION.SDK_INT>=29 && !forceLegacyMultiply) {
            paint.blendMode=when(mode) {
                PhotoBlendMode.Normal -> BlendMode.SRC_OVER
                PhotoBlendMode.Multiply -> BlendMode.MULTIPLY
                PhotoBlendMode.Screen -> BlendMode.SCREEN
                PhotoBlendMode.Overlay -> BlendMode.OVERLAY
                else -> BlendMode.SRC_OVER
            }
        } else paint.xfermode=when(mode) {
            PhotoBlendMode.Normal,PhotoBlendMode.Multiply -> null
            PhotoBlendMode.Screen -> PorterDuffXfermode(PorterDuff.Mode.SCREEN)
            PhotoBlendMode.Overlay -> PorterDuffXfermode(PorterDuff.Mode.OVERLAY)
            else -> null
        }
    }

    private suspend fun compositePixels(output:Bitmap,layer:Bitmap,mode:PhotoBlendMode,opacity:Float=1f,clipped:Boolean=false,seed:Int=0) {
        val base=IntArray(output.width);val row=IntArray(output.width)
        for(y in 0 until output.height) {
            currentCoroutineContext().ensureActive()
            output.getPixels(base,0,output.width,0,y,output.width,1)
            layer.getPixels(row,0,output.width,0,y,output.width,1)
            for(x in row.indices) {
                val pixel=row[x]
                val scaled=(pixel and 0x00ffffff) or (((pixel ushr 24)*opacity).roundToInt().coerceIn(0,255) shl 24)
                row[x]=when {
                    clipped -> compositePhotoClipped(base[x],scaled,mode,x,y,seed)
                    mode==PhotoBlendMode.Multiply -> compositePhotoMultiply(base[x],scaled)
                    else -> compositePhotoBlend(base[x],scaled,mode,x,y,seed)
                }
            }
            output.setPixels(row,0,output.width,0,y,output.width,1)
        }
    }
    private suspend fun applyAdjustment(output: Bitmap, layer: PhotoAdjustmentLayer, mask: PhotoLayerMask?,source:Bitmap) {
        val adjusted = Bitmap.createBitmap(output.width, output.height, Bitmap.Config.ARGB_8888)
        try {
            val filter = Paint(Paint.ANTI_ALIAS_FLAG).apply { colorFilter = ColorMatrixColorFilter(matrix(output, layer.adjustments)) }
            Canvas(adjusted).drawBitmap(output, 0f, 0f, filter)
            val tone = PhotoToneMapping(layer.adjustments)
            val row = IntArray(output.width)
            for (y in 0 until output.height) {
                currentCoroutineContext().ensureActive()
                adjusted.getPixels(row,0,output.width,0,y,output.width,1)
                for (x in row.indices) row[x]=photoGrainPixel(tone.apply(row[x]),x,y,layer.adjustments.grain,layer.id.hashCode(),layer.adjustments.effects.grainSize,layer.adjustments.effects.grainRoughness)
                adjusted.setPixels(row,0,output.width,0,y,output.width,1)
            }
            applyPhotoEffects(adjusted,layer.adjustments.effects)
            applyPhotoDetails(adjusted,layer.adjustments.details)
            if (layer.adjustments.enhanced) sharpen(adjusted)
            val original = IntArray(output.width)
            val aspect = output.width.toFloat()/output.height
            val sampler = mask?.let { PhotoMaskSampler(it,aspect) }
            val paintedMask = mask?.takeIf { it.brushes.isNotEmpty() || it.components.isNotEmpty() || it.luminance!=null || it.colorRange!=null }?.let { maskCache.bitmap(it,output.width,output.height,source=source) }
            val maskRow = paintedMask?.let { IntArray(output.width) }
            for (y in 0 until output.height) {
                currentCoroutineContext().ensureActive()
                output.getPixels(original,0,output.width,0,y,output.width,1)
                adjusted.getPixels(row,0,output.width,0,y,output.width,1)
                if (paintedMask!=null && maskRow!=null) paintedMask.getPixels(maskRow,0,output.width,0,y,output.width,1)
                for (x in row.indices) {
                    val weight=layer.opacity*(if(maskRow!=null)(maskRow[x] ushr 24)/255f else sampler?.coverage((x+.5f)/output.width,(y+.5f)/output.height) ?: 1f)
                    row[x]=blendPhotoAdjustment(original[x],row[x],weight,layer.blend,x,y,layer.id.hashCode())
                }
                output.setPixels(row,0,output.width,0,y,output.width,1)
            }
        } finally { adjusted.recycle() }
    }

    private suspend fun sharpen(bitmap: Bitmap) {
        val w = bitmap.width; val h = bitmap.height
        if (w < 3 || h < 3) return
        var previous = IntArray(w); var current = IntArray(w); var next = IntArray(w)
        val row = IntArray(w)
        bitmap.getPixels(previous, 0, w, 0, 0, w, 1)
        bitmap.getPixels(current, 0, w, 0, 1, w, 1)
        bitmap.getPixels(next, 0, w, 0, 2, w, 1)
        for (y in 1 until h - 1) {
            currentCoroutineContext().ensureActive()
            current.copyInto(row)
            for (x in 1 until w - 1) {
                val center = current[x]
                fun channel(shift: Int): Int {
                    val c = center shr shift and 255
                    val neighbors = ((current[x - 1] shr shift and 255) + (current[x + 1] shr shift and 255) + (previous[x] shr shift and 255) + (next[x] shr shift and 255)) / 4f
                    return (c + .3f * (c - neighbors)).roundToInt().coerceIn(0, 255)
                }
                row[x] = Color.argb(Color.alpha(center), channel(16), channel(8), channel(0))
            }
            bitmap.setPixels(row, 0, w, 0, y, w, 1)
            val reusable = previous; previous = current; current = next; next = reusable
            if (y + 2 < h) bitmap.getPixels(next, 0, w, 0, y + 2, w, 1)
        }
    }

    suspend fun subjectMask(source: Bitmap): Bitmap = withContext(Dispatchers.IO) {
        val temporary = File.createTempFile("photo-mask-", ".png", context.cacheDir)
        try {
            temporary.outputStream().use { source.compress(Bitmap.CompressFormat.PNG, 100, it) }
            MediaFileEngine(context).foregroundBitmap(ReferencedFile(Uri.fromFile(temporary), temporary.name, "image/png", ReferencedMediaType.Image, temporary.length()))
        } finally { temporary.delete() }
    }

    internal suspend fun subjectAlphaMasks(source:Bitmap)=MediaFileEngine(context).subjectAlphaMasks(source)

    suspend fun export(file: ReferencedFile, document: PhotoDocument, mask: Bitmap?, animate: Boolean = false,
        options: PhotoExportOptions = PhotoExportOptions()): File = withContext(Dispatchers.IO) {
        val source = load(file, 4096)
        var edited: Bitmap? = null
        val format = if (animate) PhotoExportFormat.Png else options.format
        val customOutputRequested = !options.customFileName.isNullOrBlank()
        val output = if (!animate && customOutputRequested) {
            val baseName = file.name.substringBeforeLast('.').ifBlank { "PhotoEdit" }
            val shareDir = File(context.cacheDir, "photo-edit-share").apply { check(isDirectory || mkdirs()) }
            File(shareDir, options.resolvedFileName(baseName)).also { target ->
                check(target.canonicalFile.parentFile == shareDir.canonicalFile) { "無効な出力ファイル名です" }
            }
        } else {
            File(context.cacheDir, "PhotoEdit-${UUID.randomUUID()}.${format.extension}")
        }
        try {
            var rendered = render(source, document, mask)
            edited = rendered
            if (!animate && options.watermark != null) {
                val watermarked = photoApplyExportWatermark(rendered, options.watermark)
                rendered.recycle()
                rendered = watermarked
                edited = watermarked
            }
            val graphicSettings = options.graphicWatermark
            if (!animate && graphicSettings != null && graphicSettings.hasSource) {
                val graphicUri = Uri.parse(graphicSettings.imageUri)
                val graphicBounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                context.contentResolver.openInputStream(graphicUri)?.use { BitmapFactory.decodeStream(it, null, graphicBounds) }
                var gSample = 1
                val maxEdge = max(rendered.width, rendered.height).coerceAtLeast(512)
                if (graphicBounds.outWidth > 0 && graphicBounds.outHeight > 0) {
                    while (max(graphicBounds.outWidth, graphicBounds.outHeight) / gSample > maxEdge) gSample *= 2
                }
                val graphicBitmap = context.contentResolver.openInputStream(graphicUri)
                    ?.use { BitmapFactory.decodeStream(it, null, BitmapFactory.Options().apply { inSampleSize = gSample }) }
                if (graphicBitmap != null) {
                    val watermarked = try {
                        photoApplyGraphicWatermark(rendered, graphicBitmap, graphicSettings)
                    } finally {
                        if (!graphicBitmap.isRecycled) graphicBitmap.recycle()
                    }
                    rendered.recycle()
                    rendered = watermarked
                    edited = watermarked
                }
            }
            if (!animate) {
                val maxSide = max(rendered.width, rendered.height)
                if (maxSide > options.longSide) {
                    val scale = options.longSide / maxSide.toFloat()
                    val width = (rendered.width * scale).roundToInt().coerceAtLeast(1)
                    val height = (rendered.height * scale).roundToInt().coerceAtLeast(1)
                    val scaled = Bitmap.createScaledBitmap(rendered, width, height, true)
                    if (scaled !== rendered) {
                        rendered.recycle()
                        rendered = scaled
                        edited = scaled
                    }
                }
            }
            if (format == PhotoExportFormat.Psd) {
                val outW = rendered.width
                val outH = rendered.height
                val mergedPixels = IntArray(outW * outH).also { rendered.getPixels(it, 0, outW, 0, 0, outW, outH) }
                val baseOnlyDoc = document.copy(
                    imageLayers = emptyList(), strokes = emptyList(), texts = emptyList(),
                    adjustmentLayers = emptyList(), groups = emptyList(), layerOrder = emptyList(),
                    parentGroups = emptyMap(), clippedLayers = emptySet(), layerMasks = emptyMap(),
                )
                val baseBitmap = render(source, baseOnlyDoc, mask)
                val psdLayers = mutableListOf<PhotoPsdLayer>()
                try {
                    val scaledBase = if (baseBitmap.width == outW && baseBitmap.height == outH) baseBitmap else Bitmap.createScaledBitmap(baseBitmap, outW, outH, true)
                    try {
                        val basePixels = IntArray(outW * outH).also { scaledBase.getPixels(it, 0, outW, 0, 0, outW, outH) }
                        psdLayers += PhotoPsdLayer(
                            name = "背景",
                            top = 0, left = 0, bottom = outH, right = outW,
                            opacity = 255,
                            blendMode = PhotoBlendMode.Normal,
                            visible = true,
                            pixels = basePixels,
                        )
                    } finally {
                        if (scaledBase !== baseBitmap) scaledBase.recycle()
                    }
                } finally {
                    baseBitmap.recycle()
                }
                for ((index, layer) in document.layers().withIndex()) {
                    currentCoroutineContext().ensureActive()
                    if (layer is PhotoLayer.Group || layer is PhotoLayer.Adjustment || (layer is PhotoLayer.Stroke && (layer.value.erase || layer.value.retouch != null))) continue
                    val layerCanvasBitmap = Bitmap.createBitmap(source.width, source.height, Bitmap.Config.ARGB_8888)
                    try {
                        val soloItem = layer.withExportOpacityOne()
                        renderSingleLayer(layerCanvasBitmap, source, soloItem, document, source)
                        val transformedLayer = transformPhotoBitmap(layerCanvasBitmap, document)
                        val finalLayer = if (transformedLayer.width == outW && transformedLayer.height == outH) transformedLayer else Bitmap.createScaledBitmap(transformedLayer, outW, outH, true)
                        try {
                            val layerPixels = IntArray(outW * outH).also { finalLayer.getPixels(it, 0, outW, 0, 0, outW, outH) }
                            val layerName = when (layer) {
                                is PhotoLayer.Group -> layer.value.name
                                is PhotoLayer.Adjustment -> layer.value.name
                                is PhotoLayer.Image -> layer.value.file.name.substringBeforeLast('.').ifBlank { "画像 ${index + 1}" }
                                is PhotoLayer.Text -> layer.value.text.lineSequence().firstOrNull().orEmpty().take(24).ifBlank { "テキスト ${index + 1}" }
                                is PhotoLayer.Stroke -> "描画 ${index + 1}"
                            }
                            psdLayers += PhotoPsdLayer(
                                name = layerName,
                                top = 0, left = 0, bottom = outH, right = outW,
                                opacity = (document.effectiveLayerOpacity(layer) * 255f).roundToInt(),
                                blendMode = layer.blend,
                                visible = document.isEffectiveLayerVisible(layer),
                                pixels = layerPixels,
                            )
                        } finally {
                            if (finalLayer !== transformedLayer) finalLayer.recycle()
                            if (transformedLayer !== layerCanvasBitmap) transformedLayer.recycle()
                        }
                    } finally {
                        layerCanvasBitmap.recycle()
                    }
                }
                val psdBytes = encodePhotoPsd(outW, outH, mergedPixels, psdLayers, compression = PhotoPsdCompression.RlePackBits)
                output.writeBytes(psdBytes)
                check(output.length() > 0L) { "PSDを書き出せませんでした" }
                return@withContext output
            }
            if (format == PhotoExportFormat.Tiff || format == PhotoExportFormat.Avif) {
                val intermediate = File.createTempFile("PhotoExport-", ".png", context.cacheDir)
                try {
                    val preserveAlpha = format == PhotoExportFormat.Tiff && options.tiffPreserveTransparency
                    if (!preserveAlpha) {
                        Canvas(rendered).drawColor(Color.WHITE, PorterDuff.Mode.DST_OVER)
                    }
                    intermediate.outputStream().use {
                        check(rendered.compress(Bitmap.CompressFormat.PNG, 100, it)) { "書き出し用の画像を準備できませんでした" }
                    }
                    val encoder = if (format == PhotoExportFormat.Tiff) {
                        listOf("-c:v", "tiff", "-pix_fmt", if (preserveAlpha) "rgba" else "rgb24",
                            "-compression_algo", options.tiffCompression.argument)
                    } else {
                        listOf("-c:v", "libaom-av1", "-pix_fmt", "yuv420p", "-crf", options.avifCrf.toString(), "-cpu-used", "6", "-threads", "2")
                    }
                    FfmpegRunner.execute(context, listOf(
                        "-i", intermediate.absolutePath, "-frames:v", "1",
                    ) + encoder + listOf("-y", output.absolutePath))
                    currentCoroutineContext().ensureActive()
                    check(output.length() > 0) { "${format.label}を書き出せませんでした" }
                    return@withContext output
                } finally {
                    intermediate.delete()
                }
            }
            val compressFormat = if (format == PhotoExportFormat.Jpeg) Bitmap.CompressFormat.JPEG else Bitmap.CompressFormat.PNG
            val quality = if (format == PhotoExportFormat.Png) 100 else options.quality
            if (format == PhotoExportFormat.Jpeg) {
                // JPEGは透過を保持できないため、出力用レンダーの透明部分を白で平坦化する。
                Canvas(rendered).drawColor(Color.WHITE, PorterDuff.Mode.DST_OVER)
            }
            output.outputStream().use { check(rendered.compress(compressFormat, quality, it)) { "この形式で書き出せませんでした" } }
            val exportMetadata = filteredExportMetadata(document.metadata, options.metadataExport)
            if (format == PhotoExportFormat.Png) exportMetadata?.let { PhotoMetadataXmp.embedInPng(output, it) }
            if (format == PhotoExportFormat.Jpeg) {
                if (exportMetadata != null) {
                    val exif = ExifInterface(output.absolutePath)
                    val lat = exportMetadata.latitude
                    val lng = exportMetadata.longitude
                    if (lat != null && lng != null) {
                        exif.setLatLong(lat, lng)
                    }
                    if (exportMetadata.copyright.isNotBlank()) {
                        exif.setAttribute(ExifInterface.TAG_COPYRIGHT, exportMetadata.copyright)
                    }
                    if (exportMetadata.caption.isNotBlank()) {
                        exif.setAttribute(ExifInterface.TAG_IMAGE_DESCRIPTION, exportMetadata.caption)
                    }
                    exif.saveAttributes()
                }
                val xmpPayload = when {
                    document.hdr.enabled && exportMetadata != null -> {
                        val basePacket = PhotoMetadataXmp.packet(exportMetadata)
                        val hdrFragment = buildPhotoHdrXmpMetadata(document.hdr)
                        if (hdrFragment.isNotBlank() && basePacket.contains("</rdf:RDF>")) {
                            basePacket.replace("</rdf:RDF>", "$hdrFragment</rdf:RDF>")
                        } else basePacket
                    }
                    document.hdr.enabled -> buildPhotoHdrXmpMetadata(document.hdr)
                    exportMetadata != null -> PhotoMetadataXmp.packet(exportMetadata)
                    else -> null
                }
                if (xmpPayload != null) {
                    val updatedJpeg = embedHdrGainMapXmpInJpeg(output.readBytes(), xmpPayload)
                    output.writeBytes(updatedJpeg)
                }
            }
            currentCoroutineContext().ensureActive()
            if (!animate) return@withContext output
            val movie = if (customOutputRequested) {
                val baseName = file.name.substringBeforeLast('.').ifBlank { "PhotoEdit" }
                val shareDir = File(context.cacheDir, "photo-edit-share").apply { check(isDirectory || mkdirs()) }
                val resolved = options.resolvedFileName(baseName).substringBeforeLast('.') + ".mp4"
                File(shareDir, resolved)
            } else {
                File(context.cacheDir, "PhotoEdit-${UUID.randomUUID()}.mp4")
            }
            try {
                val scale = min(1f, 1280f / max(edited.width, edited.height))
                val w = ((edited.width * scale).toInt() / 2 * 2).coerceAtLeast(2)
                val h = ((edited.height * scale).toInt() / 2 * 2).coerceAtLeast(2)
                if (edited !== source) edited.recycle()
                edited = null; source.recycle()
                FfmpegRunner.execute(context, listOf("-loop", "1", "-i", output.absolutePath, "-vf", "zoompan=z='min(zoom+0.0015,1.12)':x='iw/2-iw/zoom/2':y='ih/2-ih/zoom/2':d=90:s=${w}x${h}:fps=30", "-t", "3", "-an", "-c:v", "mpeg4", "-q:v", "3", "-pix_fmt", "yuv420p", "-movflags", "+faststart", "-y", movie.absolutePath))
                currentCoroutineContext().ensureActive()
                check(movie.length() > 0)
                movie
            } catch (error: Throwable) { movie.delete(); throw error }
            finally { output.delete() }
        } catch (error: Throwable) { output.delete(); throw error }
        finally { if (edited !== source && edited?.isRecycled == false) edited?.recycle(); if (!source.isRecycled) source.recycle() }
    }

    suspend fun exportOriginal(file: ReferencedFile): File = withContext(Dispatchers.IO) {
        val extension = file.name.substringAfterLast('.', "").takeIf { it.matches(Regex("[A-Za-z0-9]{1,12}")) }
            ?: android.webkit.MimeTypeMap.getSingleton().getExtensionFromMimeType(file.mimeType)
        val output = File.createTempFile("PhotoOriginal-", extension?.let { ".$it" } ?: ".bin", context.cacheDir)
        try {
            requireNotNull(context.contentResolver.openInputStream(file.uri)) { "元画像を開けませんでした" }.use { input ->
                output.outputStream().use { destination -> input.copyTo(destination) }
            }
            currentCoroutineContext().ensureActive()
            check(output.length() > 0) { "元画像のデータがありません" }
            output
        } catch (error: Throwable) {
            output.delete()
            throw error
        }
    }

    suspend fun exportReplay(file: ReferencedFile, steps: List<PhotoDocument>, mask: Bitmap?): File = withContext(Dispatchers.IO) {
        require(steps.size in 2..PhotoEditReplay.MAX_STEPS)
        val source = load(file, 1280)
        val directory = File(context.cacheDir, "PhotoReplay-${UUID.randomUUID()}").apply { check(mkdirs()) }
        val movie = File(context.cacheDir, "PhotoReplay-${UUID.randomUUID()}.mp4")
        val width = (source.width / 2 * 2).coerceAtLeast(2)
        val height = (source.height / 2 * 2).coerceAtLeast(2)
        try {
            val frames = steps.mapIndexed { index, document ->
                currentCoroutineContext().ensureActive()
                var rendered: Bitmap? = null
                try {
                    rendered = render(source, document, mask)
                    File(directory, "frame-${index.toString().padStart(2, '0')}.png").also { frame ->
                        frame.outputStream().use { check(rendered.compress(Bitmap.CompressFormat.PNG, 100, it)) }
                    }
                } finally {
                    if (rendered !== source && rendered?.isRecycled == false) rendered?.recycle()
                }
            }
            val filter = mutableListOf<String>()
            frames.indices.forEach { index ->
                filter += "[$index:v]scale=$width:$height:force_original_aspect_ratio=decrease,pad=$width:$height:(ow-iw)/2:(oh-ih)/2,setsar=1,fps=30,settb=1/30,setpts=PTS-STARTPTS,format=yuv420p[v$index]"
            }
            var previous = "v0"
            for (index in 1 until frames.size) {
                val output = "replay$index"
                val offsetSeconds = index * (REPLAY_FRAME_SECONDS - REPLAY_FADE_SECONDS)
                filter += "[$previous][v$index]xfade=transition=fade:duration=$REPLAY_FADE_SECONDS:offset=$offsetSeconds[$output]"
                previous = output
            }
            val arguments = buildList {
                frames.forEach { frame -> addAll(listOf("-loop", "1", "-framerate", "30", "-t", REPLAY_FRAME_SECONDS.toString(), "-i", frame.absolutePath)) }
                addAll(listOf("-filter_complex", filter.joinToString(";"), "-map", "[$previous]", "-an", "-c:v", "mpeg4", "-q:v", "3", "-r", "30", "-pix_fmt", "yuv420p", "-movflags", "+faststart", "-y", movie.absolutePath))
            }
            FfmpegRunner.execute(context, arguments)
            currentCoroutineContext().ensureActive()
            check(movie.isFile && movie.length() > 0L)
            movie
        } catch (error: Throwable) {
            movie.delete()
            throw error
        } finally {
            if (!source.isRecycled) source.recycle()
            directory.deleteRecursively()
        }
    }

    /** 指定レイヤー群を透明キャンバス上へラスタライズ（または結合）した一時PNGファイルとして保存する。 */
    suspend fun rasterizeLayersToFile(
        file: ReferencedFile,
        document: PhotoDocument,
        keys: List<String>,
        fileName: String = "layer-${UUID.randomUUID()}.png",
    ): ReferencedFile = withContext(Dispatchers.IO) {
        val source = load(file, 4096)
        val bitmap = Bitmap.createBitmap(source.width, source.height, Bitmap.Config.ARGB_8888)
        val target = File(context.cacheDir, fileName)
        try {
            val selectedItems = document.layers().filter { it.key in keys }
            renderLayerStack(bitmap, source, document, selectedItems)
            target.outputStream().use { check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, it)) }
            ReferencedFile(
                uri = Uri.fromFile(target),
                name = fileName,
                mimeType = "image/png",
                type = ReferencedMediaType.Image,
                sizeBytes = target.length(),
                widthPixels = bitmap.width,
                heightPixels = bitmap.height,
            )
        } finally {
            bitmap.recycle()
            source.recycle()
        }
    }

    private fun filteredExportMetadata(metadata: PhotoMetadata?, mode: PhotoMetadataExport): PhotoMetadata? {
        if (metadata == null || mode == PhotoMetadataExport.None) return null
        if (mode == PhotoMetadataExport.All) return metadata
        return PhotoMetadata(copyright = metadata.copyright).takeUnless { it.isEmpty() }
    }

    private fun PhotoLayer.withExportOpacityOne(): PhotoLayer = when (this) {
        is PhotoLayer.Group -> PhotoLayer.Group(value.copy(visible = true, opacity = 1f))
        is PhotoLayer.Adjustment -> PhotoLayer.Adjustment(value.copy(visible = true, opacity = 1f))
        is PhotoLayer.Image -> PhotoLayer.Image(value.copy(visible = true, opacity = 1f))
        is PhotoLayer.Stroke -> PhotoLayer.Stroke(value.copy(visible = true, opacity = 1f))
        is PhotoLayer.Text -> PhotoLayer.Text(value.copy(visible = true, opacity = 1f))
    }

    private companion object {
        const val REPLAY_FRAME_SECONDS = 1.2f
        const val REPLAY_FADE_SECONDS = 0.28f
    }
}






