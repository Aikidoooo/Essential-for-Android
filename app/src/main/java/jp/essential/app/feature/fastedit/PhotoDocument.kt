package jp.essential.app.feature.fastedit

internal data class PhotoPoint(val x: Float, val y: Float) { init { require(x.isFinite() && y.isFinite()) } }
internal data class PhotoRegion(val left: Float = 0f, val top: Float = 0f, val right: Float = 1f, val bottom: Float = 1f)
internal enum class PhotoTarget { All, Subject, Background }
internal enum class PhotoFilter { Original, Mono, Warm, Cool, Sepia }
internal enum class PhotoGlowStyle(val label:String) { Bloom("Bloom"),Diffusion("Diffusion"),Halation("Halation"),Motion("Motion"),Streak("Streak") }
internal enum class PhotoBackgroundBlurPreset(val label:String,val amount:Float) {
    Soft("ソフト",.35f),Balanced("標準",.62f),Strong("強め",.9f)
}
internal enum class PhotoLensBlurBokeh(val label:String) {
    Circle("Circle"),Bubble("Bubble"),FiveBlade("5-blade"),Ring("Ring"),Oval("Oval"),CatEye("Cat eye")
}
internal data class PhotoBackgroundBlur(
    val amount:Float=0f,
    val exposure:Float=0f,
    val saturation:Float=1f,
    val preset:PhotoBackgroundBlurPreset=PhotoBackgroundBlurPreset.Balanced
) {
    init {
        require(amount.isFinite() && amount in 0f..1f)
        require(exposure.isFinite() && exposure in -2f..2f)
        require(saturation.isFinite() && saturation in 0f..2f)
    }
}
internal data class PhotoLensBlur(
    val amount:Float=0f,
    val focusX:Float=.5f,
    val focusY:Float=.5f,
    val focusRange:Float=.2f,
    val bokeh:PhotoLensBlurBokeh=PhotoLensBlurBokeh.Circle
) {
    init {
        require(amount.isFinite() && amount in 0f..1f)
        require(focusX.isFinite() && focusX in 0f..1f)
        require(focusY.isFinite() && focusY in 0f..1f)
        require(focusRange.isFinite() && focusRange in .04f..1f)
    }
}
internal data class PhotoEffects(
    val texture:Float=0f,val clarity:Float=0f,val dehaze:Float=0f,
    val vignette:Float=0f,val vignetteMidpoint:Float=.5f,val vignetteRoundness:Float=.5f,val vignetteFeather:Float=.5f,val vignetteHighlights:Float=0f,
    val grainSize:Float=.5f,val grainRoughness:Float=.5f,
    val glowAmount:Float=0f,val glowStyle:PhotoGlowStyle=PhotoGlowStyle.Bloom,val glowRange:Float=.5f,val glowSpread:Float=.5f,
    val glowWarmth:Float=0f,val glowDirection:Float=0f,val glowSoftness:Float=.5f
) {
    init {
        require(listOf(texture,clarity,dehaze,vignette).all { it.isFinite() && it in -1f..1f })
        require(listOf(vignetteMidpoint,vignetteRoundness,vignetteFeather,vignetteHighlights,grainSize,grainRoughness,
            glowRange,glowSpread,glowSoftness).all { it.isFinite() && it in 0f..1f })
        require(glowAmount.isFinite() && glowAmount in 0f..1f && glowWarmth.isFinite() && glowWarmth in -1f..1f &&
            glowDirection.isFinite() && glowDirection in -180f..180f)
    }
    val isIdentity get()=texture==0f && clarity==0f && dehaze==0f && vignette==0f && glowAmount==0f
}
internal data class PhotoCurvePoint(val x: Float, val y: Float) {
    init { require(x.isFinite() && x in 0f..1f && y.isFinite() && y in 0f..1f) }
}

/** 4領域の操作量から、端点を保つ独立したパラメトリックカーブを作る。 */
internal data class PhotoParametricCurve(
    val shadows: Float = 0f,
    val darks: Float = 0f,
    val lights: Float = 0f,
    val highlights: Float = 0f
) {
    init { require(listOf(shadows, darks, lights, highlights).all { it.isFinite() && it in -1f..1f }) }

    val isIdentity get() = shadows == 0f && darks == 0f && lights == 0f && highlights == 0f

    fun value(region: Int): Float {
        require(region in 0..3) { "領域番号が範囲外です" }
        return when (region) { 0 -> shadows; 1 -> darks; 2 -> lights; else -> highlights }
    }

    fun withValue(region: Int, value: Float): PhotoParametricCurve {
        require(region in 0..3) { "領域番号が範囲外です" }
        require(value.isFinite())
        val amount = value.coerceIn(-1f, 1f)
        return when (region) {
            0 -> copy(shadows = amount)
            1 -> copy(darks = amount)
            2 -> copy(lights = amount)
            3 -> copy(highlights = amount)
            else -> error("領域番号が範囲外です")
        }
    }

    fun sample(input: Float): Float {
        val x = input.coerceIn(0f, 1f)
        if (isIdentity || x == 0f || x == 1f) return x
        val position = x * REGION_COUNT
        val segment = position.toInt().coerceIn(0, REGION_COUNT - 1)
        val progress = position - segment
        val eased = progress * progress * (3f - 2f * progress)
        val left = if (segment == 0) 0f else value(segment - 1)
        val right = if (segment == REGION_COUNT - 1) 0f else value(segment)
        val amount = left * (1f - eased) + right * eased
        return (x + amount * MAX_OUTPUT_OFFSET).coerceIn(0f, 1f)
    }

    companion object {
        private const val REGION_COUNT = 5
        const val MAX_OUTPUT_OFFSET = .16f
    }
}

/** 既存の5点保存を保ちながら、任意位置の制御点を持つ形状保持トーンカーブ。 */
internal data class PhotoCurve(
    val values: List<Float> = listOf(0f, .25f, .5f, .75f, 1f),
    val controlPoints: List<PhotoCurvePoint> = pointsFromValues(values)
) {
    private val slopes: List<Float>

    init {
        require(values.size == 5 && values.all { it.isFinite() && it in 0f..1f })
        require(controlPoints.size in 2..MAX_CONTROL_POINTS)
        require(controlPoints.first().x == 0f && controlPoints.last().x == 1f)
        require(controlPoints.zipWithNext().all { (left, right) -> right.x - left.x >= MIN_POINT_GAP })
        slopes = calculateSlopes(controlPoints)
        require(values.indices.all { index ->
            kotlin.math.abs(values[index] - sample(controlPoints, slopes, index / 4f, values)) <= SAMPLE_TOLERANCE
        })
    }

    val isIdentity get() = controlPoints.all { kotlin.math.abs(it.x - it.y) <= IDENTITY_TOLERANCE }

    fun sample(input: Float): Float = sample(controlPoints, slopes, input, values)

    fun addPoint(input: Float): PhotoCurve {
        if (controlPoints.size >= MAX_CONTROL_POINTS || input <= 0f || input >= 1f) return this
        if (controlPoints.any { kotlin.math.abs(it.x - input) < MIN_POINT_GAP }) return this
        val index = controlPoints.indexOfFirst { it.x > input }.let { if (it < 0) controlPoints.size else it }
        val points = controlPoints.toMutableList().apply { add(index, PhotoCurvePoint(input, sample(input))) }
        return fromControlPoints(points)
    }

    fun movePoint(index: Int, input: Float, output: Float): PhotoCurve {
        require(index in controlPoints.indices)
        val previous = controlPoints[index]
        val x = when (index) {
            0 -> 0f
            controlPoints.lastIndex -> 1f
            else -> input.coerceIn(controlPoints[index - 1].x + MIN_POINT_GAP, controlPoints[index + 1].x - MIN_POINT_GAP)
        }
        val next = PhotoCurvePoint(x, output.coerceIn(0f, 1f))
        if (next == previous) return this
        return fromControlPoints(controlPoints.toMutableList().apply { set(index, next) })
    }

    fun removePoint(index: Int): PhotoCurve {
        require(index in controlPoints.indices)
        if (index == 0 || index == controlPoints.lastIndex) return this
        return fromControlPoints(controlPoints.toMutableList().apply { removeAt(index) })
    }

    companion object {
        const val MAX_CONTROL_POINTS = 128
        internal const val MIN_POINT_GAP = 1f / 4096f
        private const val SAMPLE_TOLERANCE = .00001f
        private const val IDENTITY_TOLERANCE = .000001f

        fun fromControlPoints(points: List<PhotoCurvePoint>): PhotoCurve {
            require(points.size in 2..MAX_CONTROL_POINTS)
            require(points.first().x == 0f && points.last().x == 1f)
            require(points.zipWithNext().all { (left, right) -> right.x - left.x >= MIN_POINT_GAP })
            val stablePoints = points.toList()
            val slopes = calculateSlopes(stablePoints)
            val values = List(5) { index -> sample(stablePoints, slopes, index / 4f, null) }
            return PhotoCurve(values, stablePoints)
        }

        private fun pointsFromValues(values: List<Float>): List<PhotoCurvePoint> {
            require(values.size == 5 && values.all { it.isFinite() && it in 0f..1f })
            return values.mapIndexed { index, output -> PhotoCurvePoint(index / 4f, output) }
        }

        private fun calculateSlopes(points: List<PhotoCurvePoint>): List<Float> {
            val intervals = FloatArray(points.lastIndex) { index -> points[index + 1].x - points[index].x }
            val secants = FloatArray(points.lastIndex) { index ->
                (points[index + 1].y - points[index].y) / intervals[index]
            }
            if (points.size == 2) return listOf(secants[0], secants[0])

            fun endpointSlope(firstWidth: Float, nextWidth: Float, firstSecant: Float, nextSecant: Float): Float {
                val slope = ((2f * firstWidth + nextWidth) * firstSecant - firstWidth * nextSecant) / (firstWidth + nextWidth)
                if (slope == 0f || firstSecant == 0f || (slope > 0f) != (firstSecant > 0f)) return 0f
                if ((firstSecant > 0f) != (nextSecant > 0f) && kotlin.math.abs(slope) > 3f * kotlin.math.abs(firstSecant)) {
                    return 3f * firstSecant
                }
                return slope
            }

            val result = FloatArray(points.size)
            result[0] = endpointSlope(intervals[0], intervals[1], secants[0], secants[1])
            val lastInterval = intervals.lastIndex
            result[points.lastIndex] = endpointSlope(
                intervals[lastInterval], intervals[lastInterval - 1], secants[lastInterval], secants[lastInterval - 1]
            )
            for (index in 1 until points.lastIndex) {
                val previousSecant = secants[index - 1]
                val nextSecant = secants[index]
                if (previousSecant == 0f || nextSecant == 0f || (previousSecant > 0f) != (nextSecant > 0f)) {
                    result[index] = 0f
                } else {
                    val previousWidth = intervals[index - 1]
                    val nextWidth = intervals[index]
                    val firstWeight = 2f * nextWidth + previousWidth
                    val secondWeight = nextWidth + 2f * previousWidth
                    result[index] = (firstWeight + secondWeight) /
                        (firstWeight / previousSecant + secondWeight / nextSecant)
                }
            }
            return result.toList()
        }

        private fun sample(points: List<PhotoCurvePoint>, slopes: List<Float>, input: Float, legacyValues: List<Float>?): Float {
            val x = input.coerceIn(0f, 1f)
            val legacyGrid = points.size == 5 && points.indices.all { points[it].x == it / 4f }
            if (legacyGrid) {
                val values = legacyValues ?: points.map { it.y }
                val position = x * 4f
                val segment = position.toInt().coerceAtMost(3)
                val fraction = position - segment
                return values[segment] * (1f - fraction) + values[segment + 1] * fraction
            }
            var low = 0
            var high = points.lastIndex
            while (high - low > 1) {
                val middle = (low + high) / 2
                if (points[middle].x <= x) low = middle else high = middle
            }
            if (x <= points.first().x) return points.first().y
            if (x >= points.last().x) return points.last().y

            val left = points[low]
            val right = points[low + 1]
            val width = right.x - left.x
            val t = (x - left.x) / width
            val t2 = t * t
            val t3 = t2 * t
            val leftWeight = 2f * t3 - 3f * t2 + 1f
            val leftSlopeWeight = t3 - 2f * t2 + t
            val rightWeight = -2f * t3 + 3f * t2
            val rightSlopeWeight = t3 - t2
            return (leftWeight * left.y + leftSlopeWeight * width * slopes[low] +
                rightWeight * right.y + rightSlopeWeight * width * slopes[low + 1]).coerceIn(0f, 1f)
        }
    }
}
internal data class PhotoCurves(val rgb: PhotoCurve = PhotoCurve(), val red: PhotoCurve = PhotoCurve(),
    val green: PhotoCurve = PhotoCurve(), val blue: PhotoCurve = PhotoCurve(),
    val parametric: PhotoParametricCurve = PhotoParametricCurve()) {
    val isIdentity get() = rgb.isIdentity && red.isIdentity && green.isIdentity && blue.isIdentity && parametric.isIdentity
    fun channel(index: Int) = when(index) { 1 -> red; 2 -> green; 3 -> blue; else -> rgb }
    fun withChannel(index: Int, curve: PhotoCurve) = when(index) {
        1 -> copy(red = curve); 2 -> copy(green = curve); 3 -> copy(blue = curve); else -> copy(rgb = curve)
    }
}
internal data class PhotoColorBand(val hue: Float = 0f, val saturation: Float = 0f, val luminance: Float = 0f) {
    init { require(listOf(hue, saturation, luminance).all { it.isFinite() && it in -1f..1f }) }
}
internal data class PhotoColorMixer(val bands: List<PhotoColorBand> = List(8) { PhotoColorBand() }) {
    init { require(bands.size == 8) }
    val isIdentity get() = bands.all { it == PhotoColorBand() }
}
internal data class PhotoDetailSettings(
    val sharpening:Float=0f,val sharpeningRadius:Float=.5f,val sharpeningDetail:Float=.5f,val sharpeningMasking:Float=0f,
    val luminanceNoiseReduction:Float=0f,val luminanceDetail:Float=.5f,val luminanceContrast:Float=0f,
    val colorNoiseReduction:Float=0f,val colorDetail:Float=.5f,val colorSmoothness:Float=.5f
) {
    init { require(listOf(sharpening,sharpeningRadius,sharpeningDetail,sharpeningMasking,luminanceNoiseReduction,luminanceDetail,
        luminanceContrast,colorNoiseReduction,colorDetail,colorSmoothness).all { it.isFinite() && it in 0f..1f }) }
    val isIdentity get()=sharpening==0f && luminanceNoiseReduction==0f && colorNoiseReduction==0f
}
internal data class PhotoAdjustments(val brightness: Float = 0f, val contrast: Float = 1f, val saturation: Float = 1f,
    val automatic: Boolean = false, val enhanced: Boolean = false, val filter: PhotoFilter = PhotoFilter.Original,
    val exposure: Float = 0f, val temperature: Float = 0f, val highlights: Float = 0f, val shadows: Float = 0f,
    val curves: PhotoCurves = PhotoCurves(), val mixer: PhotoColorMixer = PhotoColorMixer(),
    val whites: Float = 0f, val blacks: Float = 0f, val tint: Float = 0f, val vibrance: Float = 0f,
    val grading:PhotoColorGrading=PhotoColorGrading(),val grain:Float=0f,val effects:PhotoEffects=PhotoEffects(),val details:PhotoDetailSettings=PhotoDetailSettings()) {
    init { require(listOf(whites,blacks,tint,vibrance).all { it.isFinite() && it in -1f..1f }) }
    init { require(grain.isFinite() && grain in 0f..1f) }
    val hasToneChanges get() = exposure != 0f || temperature != 0f || highlights != 0f || shadows != 0f || !curves.isIdentity || !mixer.isIdentity || whites!=0f || blacks!=0f || tint!=0f || vibrance!=0f || !grading.isIdentity || grain!=0f || !effects.isIdentity || !details.isIdentity
}
internal enum class PhotoRetouchDirection { Lighten, Darken }
internal enum class PhotoRetouchRange { Midtones, Shadows, Highlights }
internal data class PhotoRetouchSettings(val direction:PhotoRetouchDirection,val range:PhotoRetouchRange=PhotoRetouchRange.Midtones,
    val exposure:Float=.5f,val hardness:Float=1f,val roundness:Float=1f,val angle:Float=0f,val protectTones:Boolean=false) {
    init { require(exposure.isFinite() && exposure in 0f..2f && hardness.isFinite() && hardness in 0f..1f &&
        roundness.isFinite() && roundness in .05f..1f && angle.isFinite() && angle in -180f..180f) }
}
internal data class PhotoStroke(val points: List<PhotoPoint>, val width: Float, val color: Int, val erase: Boolean = false,
    val id: String = java.util.UUID.randomUUID().toString(), val visible: Boolean = true, val opacity: Float = 1f,
    val blend: PhotoBlendMode = PhotoBlendMode.Normal,val cloneSource:PhotoPoint?=null,val cloneHardness:Float=1f,val healing:Boolean=false,
    val transform:PhotoStrokeTransform?=null,val colorFill:Boolean=false,val retouch:PhotoRetouchSettings?=null,val spotHealing:Boolean=false,
    val hardness:Float=1f,val roundness:Float=1f,val angle:Float=0f) {
    init { require(!healing || cloneSource!=null) }
    init { require(width.isFinite() && width in 0f..1f && opacity.isFinite() && opacity in 0f..1f && id.isNotEmpty() && id.length<=128) }
    init { require(hardness.isFinite() && hardness in 0f..1f && roundness.isFinite() && roundness in .05f..1f && angle.isFinite() && angle in -180f..180f) }
    init { require(cloneHardness.isFinite() && cloneHardness in 0f..1f && (cloneSource==null || (!erase && width>0 && points.isNotEmpty() && points.size<=2048))) }
    init { require(!colorFill || points.isEmpty() && width==0f && !erase && cloneSource==null && !healing && !spotHealing && transform==null) }
    init { require(retouch==null || !erase && cloneSource==null && !healing && !spotHealing && !colorFill && transform==null && width>0f && points.isNotEmpty() && points.size<=2048) }
    init { require(!spotHealing || !erase && cloneSource==null && !healing && !colorFill && retouch==null && transform==null && width>0f && points.isNotEmpty() && points.size<=64) }
}
internal enum class PhotoTextAlignment { Left, Center, Right }
internal enum class PhotoTextVerticalPosition { Normal, Superscript, Subscript }
internal data class PhotoText(val text: String, val x: Float = .5f, val y: Float = .5f, val size: Float = .08f, val color: Int = -1,
    val id: String = java.util.UUID.randomUUID().toString(), val visible: Boolean = true, val opacity: Float = 1f,
    val blend: PhotoBlendMode = PhotoBlendMode.Normal, val rotation: Float = 0f, val font: String = "sans-serif", val bold: Boolean = true,
    val alignment: PhotoTextAlignment = PhotoTextAlignment.Center, val lineSpacing: Float = 1.2f,val warp:PhotoWarp?=null,
    val italic:Boolean=false,val allCaps:Boolean=false,val tracking:Float=0f,
    val verticalPosition:PhotoTextVerticalPosition=PhotoTextVerticalPosition.Normal,val underline:Boolean=false,val strikethrough:Boolean=false,
    val spans:List<PhotoTextSpan> = emptyList()) {
    init { require(lineSpacing.isFinite() && lineSpacing in .5f..3f) }
    init { require(tracking.isFinite() && tracking in -.1f..1f) }
    init { require(listOf(x,y,size,opacity,rotation).all { it.isFinite() } && size in 0f..1f && opacity in 0f..1f &&
        text.length<=10000 && id.isNotEmpty() && id.length<=128 && isFilmFontReference(font)) }
    init { require(spans.size<=256 && spans.zipWithNext().all { (first,second) -> first.end<=second.start } &&
        spans.all { it.end<=text.length && it.hasOverride }) }
    val usesTextOptionsV15 get() = italic || allCaps || tracking!=0f || verticalPosition!=PhotoTextVerticalPosition.Normal || underline || strikethrough
    val usesTextRangeSchema24 get() = spans.isNotEmpty()
    val usesCustomFontSchema25 get() = !isFilmSystemFont(font)
}
internal enum class PhotoBlendMode { Normal, Multiply, Screen, Overlay, Darken, Lighten, ColorBurn, ColorDodge, SoftLight, HardLight, Difference, Exclusion, Hue, Saturation, Color, Luminosity,
    LinearBurn, LinearDodge, LinearLight, VividLight, PinLight, HardMix, Subtract, Divide, DarkerColor, LighterColor, Dissolve }
internal data class PhotoMaskBrushStroke(val points:List<PhotoPoint>,val width:Float,val opacity:Float=1f,
    val hardness:Float=1f,val erase:Boolean=true) {
    init { require(points.isNotEmpty() && points.size<=2048 && width.isFinite() && width>0f && width<=1000f &&
        opacity.isFinite() && opacity in 0f..1f && hardness.isFinite() && hardness in 0f..1f) }
}
internal enum class PhotoMaskShape { Rectangle, Ellipse }
internal enum class PhotoMaskOperation { Add, Subtract, Intersect }
internal data class PhotoMaskComponent(val mask:PhotoLayerMask,val operation:PhotoMaskOperation=PhotoMaskOperation.Add,val id:String=java.util.UUID.randomUUID().toString()) {
    init { require(mask.components.isEmpty() && !mask.linked && mask.origin==null && mask.pose==null);require(id.isNotEmpty() && id.length<=128) }
}
/** 柔らかい境界もアルファとして結合し、交差や差分の順序を保持する。 */
internal fun combinePhotoMaskCoverage(base:Float,area:Float,operation:PhotoMaskOperation)=when(operation) {
    PhotoMaskOperation.Add -> base+area-base*area
    PhotoMaskOperation.Subtract -> base*(1-area)
    PhotoMaskOperation.Intersect -> base*area
}.coerceIn(0f,1f)
internal data class PhotoLayerMask(val region: PhotoRegion = PhotoRegion(), val inverted: Boolean = false,
    val feather: Float = 0f, val density: Float = 1f, val enabled: Boolean = true, val linked: Boolean = false,
    val origin: PhotoMaskTransform? = null, val pose: PhotoMaskTransform? = null,
    val brushes:List<PhotoMaskBrushStroke> = emptyList(),val polygon:List<PhotoPoint> = emptyList(),val shape:PhotoMaskShape=PhotoMaskShape.Rectangle,
    val components:List<PhotoMaskComponent> = emptyList(),val luminance:PhotoMaskLuminance?=null,val colorRange:PhotoMaskColorRange?=null,
    val outputInverted:Boolean=false,val rasterAlpha:PhotoRasterAlpha?=null) {
    init {
        require(listOf(region.left,region.top,region.right,region.bottom,feather,density).all { it.isFinite() })
        require(region.left in 0f..1f && region.top in 0f..1f && region.right in 0f..1f && region.bottom in 0f..1f &&
            region.right>region.left && region.bottom>region.top && feather in 0f.. .25f && density in 0f..1f)
        require((origin==null)==(pose==null) && (!linked || origin!=null))
        require(brushes.size<=512)
        require(polygon.isEmpty() || polygon.size in 3..128)
        require(polygon.all { kotlin.math.abs(it.x)<=1000000f && kotlin.math.abs(it.y)<=1000000f })
        require(components.size<=16 && components.map { it.id }.distinct().size==components.size)
    }
    val needsLuminance get()=luminance!=null || components.any { it.mask.enabled && it.mask.luminance!=null }
    val needsColor get()=colorRange!=null || components.any { it.mask.enabled && it.mask.colorRange!=null }
    val needsImageSamples get()=needsLuminance || needsColor
    fun coverage(x: Float, y: Float, aspect: Float = 1f): Float {
        if (!enabled) return 1f
        require(rasterAlpha==null) { "画像由来の選択alphaはマスクキャッシュで評価してください" }
        require(!needsImageSamples) { "色域／輝度範囲の評価には元画像のあるマスクキャッシュを使用してください" }
        var value=rawCoverage(x,y,aspect)
        for(component in components)if(component.mask.enabled)value=combinePhotoMaskCoverage(value,component.mask.coverage(x,y,aspect),component.operation)
        return finishCoverage(value)
    }
    fun rawCoverage(x:Float,y:Float,aspect:Float=1f):Float {
        val distance = when {
            polygon.isNotEmpty() -> photoPolygonDistance(polygon,x,y,aspect)
            shape==PhotoMaskShape.Ellipse -> {
                val rx=(region.right-region.left)*aspect/2;val ry=(region.bottom-region.top)/2
                val dx=(x-(region.left+region.right)/2)*aspect/rx;val dy=(y-(region.top+region.bottom)/2)/ry
                (1-kotlin.math.sqrt(dx*dx+dy*dy))*minOf(rx,ry)
            }
            else -> minOf(minOf((x-region.left)*aspect,(region.right-x)*aspect),minOf(y-region.top,region.bottom-y))
        }
        val radius = feather * minOf(aspect,1f)
        val value = if (radius<=0f) if(distance>=0f)1f else 0f else {
            val t=((distance+radius)/(2f*radius)).coerceIn(0f,1f)
            t*t*(3f-2f*t)
        }
        return value
    }
    fun finishCoverage(value:Float):Float {
        val coverage=(1f-density)+density*(if(inverted)1f-value else value)
        return if(outputInverted)1f-coverage else coverage
    }
}
internal data class PhotoAdjustmentLayer(val adjustments: PhotoAdjustments = PhotoAdjustments(),
    val id: String = java.util.UUID.randomUUID().toString(), val name: String = "色調補正",
    val visible: Boolean = true, val opacity: Float = 1f, val blend: PhotoBlendMode = PhotoBlendMode.Normal) {
    init { require(id.isNotEmpty() && id.length<=128 && name.length<=100 && opacity.isFinite() && opacity in 0f..1f) }
}
internal data class PhotoImageLayer(val file: jp.essential.app.feature.files.ReferencedFile,
    val id: String = java.util.UUID.randomUUID().toString(), val x: Float = .5f, val y: Float = .5f,
    val scale: Float = .5f, val rotation: Float = 0f, val opacity: Float = 1f, val visible: Boolean = true,
    val blend: PhotoBlendMode = PhotoBlendMode.Normal,val warp:PhotoWarp?=null) {
    init { require(x.isFinite() && y.isFinite() && scale.isFinite() && scale in .05f..2f && rotation.isFinite() && opacity.isFinite() && opacity in 0f..1f) }
}
internal enum class PhotoReviewFlag { Picked, Unflagged, Rejected }

internal data class PhotoMetadata(
    val title: String = "",
    val caption: String = "",
    val copyright: String = "",
    val keywords: List<String> = emptyList(),
    val latitude: Double? = null,
    val longitude: Double? = null,
    val locationName: String = "",
) {
    init {
        require(title.length <= 256 && caption.length <= 2048 && copyright.length <= 256)
        require(keywords.size <= 64 && keywords.all { it.isNotBlank() && it == it.trim() && it.length <= 128 })
        require(keywords.sumOf(String::length) <= 4096)
        require(latitude == null || (latitude.isFinite() && latitude in -90.0..90.0))
        require(longitude == null || (longitude.isFinite() && longitude in -180.0..180.0))
        require(locationName.length <= 256)
    }

    fun isEmpty(): Boolean = title.isEmpty() && caption.isEmpty() && copyright.isEmpty() &&
        keywords.isEmpty() && latitude == null && longitude == null && locationName.isEmpty()
}

internal enum class PhotoEditVersionKind { Auto, Named }

internal data class PhotoEditVersion(
    val id:String,
    val name:String,
    val createdAt:Long,
    val snapshot:PhotoDocument,
    val kind:PhotoEditVersionKind=PhotoEditVersionKind.Named
) {
    init {
        require(id.isNotBlank() && id.length<=64)
        if(kind==PhotoEditVersionKind.Named)require(name==normalizePhotoVersionName(name)) else require(name.isEmpty())
        require(createdAt>=0L)
        require(snapshot.versions.isEmpty())
    }
}

internal data class PhotoDocument(val all: PhotoAdjustments = PhotoAdjustments(), val subject: PhotoAdjustments = PhotoAdjustments(),
    val background: PhotoAdjustments = PhotoAdjustments(), val crop: PhotoRegion = PhotoRegion(), val selection: PhotoRegion? = null,
    val opacity: Float = 1f, val rotation: Int = 0, val mirror: Boolean = false, val flip: Boolean = false, val removeBackground: Boolean = false,
    val strokes: List<PhotoStroke> = emptyList(), val texts: List<PhotoText> = emptyList(),
    val imageLayers: List<PhotoImageLayer> = emptyList(), val layerOrder: List<String> = emptyList(),
    val adjustmentLayers: List<PhotoAdjustmentLayer> = emptyList(), val layerMasks: Map<String,PhotoLayerMask> = emptyMap(),
    val straighten: Float = 0f, val clippedLayers: Set<String> = emptySet(),
    val groups: List<PhotoLayerGroup> = emptyList(), val parentGroups: Map<String,String> = emptyMap(),val selectionMask:PhotoLayerMask?=null,
    val cutoutCaptured:Boolean=false,val cutoutMask:PhotoLayerMask?=null,val cutoutLegacyRectangle:Boolean=false,
    val regionalCaptured:Boolean=false,val regionalMask:PhotoLayerMask?=null,val regionalRectangle:PhotoRegion?=null,
    val guidedLines:List<PhotoGuidedLine> = emptyList(),val guidedWarp:PhotoWarp?=null,val constrainCrop:Boolean=false,val optics:PhotoOptics=PhotoOptics(),
    val rating:Int=0,val reviewFlag:PhotoReviewFlag=PhotoReviewFlag.Unflagged,val metadata:PhotoMetadata?=null,
    val lockedLayers:Set<String> = emptySet(),val versions:List<PhotoEditVersion> = emptyList(),
    val backgroundBlur:PhotoBackgroundBlur=PhotoBackgroundBlur(),val backgroundBlurSubjectMask:PhotoLayerMask?=null,
    val lensBlur:PhotoLensBlur=PhotoLensBlur(),
    val faceLiquify:List<PhotoFaceLiquifyEntry> = emptyList(),
    val profileId:String? = null,
    val profileIntensity:Float = 1f,
    val hdr:PhotoHdrSettings = PhotoHdrSettings(),
    val backgroundBlurFallbackMask:PhotoLayerMask? = null,
    val layerEffects: Map<String, PhotoLayerEffectStyle> = emptyMap(),
    val linearMasks: List<PhotoLinearGradientMask> = emptyList(),
    val radialMasks: List<PhotoRadialGradientMask> = emptyList(),
    val liquifyStrokes: List<PhotoLiquifyBrushAction> = emptyList()) {
    init { require(clippedLayers.size<=11088 && clippedLayers.all { it.isNotEmpty() && it.length<=256 });validatePhotoGroups(this) }
    init { require(lockedLayers.size<=11088 && lockedLayers.all { it.isNotEmpty() && it.length<=256 }) }
    init { require(layerEffects.size <= 11088 && layerEffects.keys.all { it.isNotEmpty() && it.length <= 256 }) }
    init { require(linearMasks.size <= 16 && linearMasks.map { it.id }.distinct().size == linearMasks.size) }
    init { require(radialMasks.size <= 16 && radialMasks.map { it.id }.distinct().size == radialMasks.size) }
    init { require(liquifyStrokes.size <= 512) }
    init { require(straighten.isFinite() && straighten in -45f..45f) }
    init { require(cutoutCaptured || cutoutMask==null) }
    init { require(regionalCaptured || regionalMask==null && regionalRectangle==null);require(regionalMask==null || regionalRectangle==null) }
    init { require(!cutoutLegacyRectangle || cutoutCaptured && cutoutMask==PhotoLayerMask(requireNotNull(cutoutMask).region)) }
    init { require(guidedLines.size<=4 && (guidedWarp==null || guidedLines.size>=2)) }
    init { require(!constrainCrop || guidedWarp!=null) }
    init { require(rating in 0..5) }
    init {
        require(versions.size<=MAX_PHOTO_EDIT_VERSIONS && versions.map { it.id }.distinct().size==versions.size)
        require(versions.count { it.kind==PhotoEditVersionKind.Named }<=MAX_PHOTO_NAMED_VERSIONS)
        require(versions.count { it.kind==PhotoEditVersionKind.Auto }<=MAX_PHOTO_AUTO_VERSIONS)
        val named=versions.filter { it.kind==PhotoEditVersionKind.Named }
        require(named.map { it.name.lowercase(java.util.Locale.ROOT) }.distinct().size==named.size)
    }
    fun adjustments(target: PhotoTarget) = when (target) { PhotoTarget.All -> all; PhotoTarget.Subject -> subject; PhotoTarget.Background -> background }
    fun withAdjustments(target: PhotoTarget, value: PhotoAdjustments) = when (target) {
        PhotoTarget.All -> copy(all = value); PhotoTarget.Subject -> copy(subject = value); PhotoTarget.Background -> copy(background = value)
    }
}

/**
 * 正規化座標で保存される非破壊リキッド（自由変形ブラシ）の単一ストローク。
 */
internal data class PhotoLiquifyBrushAction(
    val mode: PhotoLiquifyMode,
    val x: Float,
    val y: Float,
    val radiusRatio: Float,
    val strength: Float = 0.5f,
    val toX: Float = x,
    val toY: Float = y,
) {
    init {
        require(listOf(x, y, toX, toY).all { it.isFinite() && it in -1f..2f }) { "座標は有効範囲内で指定してください" }
        require(radiusRatio.isFinite() && radiusRatio in 0.01f..1f) { "半径比は0.01〜1で指定してください" }
        require(strength.isFinite() && strength in -1f..1f) { "強さは-1〜1で指定してください" }
    }

    /** 描画時のキャンバス実寸法に応じたピクセル単位ストロークへ変換する。 */
    fun toPixelStroke(width: Int, height: Int): PhotoLiquifyStroke =
        PhotoLiquifyStroke.fromNormalized(mode, x, y, radiusRatio, strength, toX, toY, width, height)
}

/** スキーマ v25 以降の拡張機能（レイヤースタイル・グラデーションマスク・自由リキッド・15軸顔リキッド・カスタム書体）を要するか判定する。 */
internal fun PhotoDocument.requiresPhotoDesktopExtensionsSchema25(): Boolean =
    layerEffects.isNotEmpty() ||
        linearMasks.isNotEmpty() ||
        radialMasks.isNotEmpty() ||
        liquifyStrokes.isNotEmpty() ||
        texts.any { it.usesCustomFontSchema25 } ||
        faceLiquify.any { face ->
            face.eyeDistance != 0f || face.leftEyeSize != 0f || face.rightEyeSize != 0f ||
                face.foreheadHeight != 0f || face.chinHeight != 0f || face.upperLip != 0f ||
                face.lowerLip != 0f || face.mouthHeight != 0f || face.noseHeight != 0f || !face.symmetricEyes
        } ||
        versions.any { it.snapshot.requiresPhotoDesktopExtensionsSchema25() }

internal const val MAX_PHOTO_NAMED_VERSIONS=12
internal const val MAX_PHOTO_AUTO_VERSIONS=12
internal const val MAX_PHOTO_EDIT_VERSIONS=MAX_PHOTO_NAMED_VERSIONS+MAX_PHOTO_AUTO_VERSIONS

internal fun normalizePhotoVersionName(name:String):String {
    val normalized=name.trim()
    require(normalized.isNotEmpty() && normalized.length<=40 && normalized.none(Char::isISOControl)) { "バージョン名を確認してください" }
    return normalized
}

internal fun PhotoDocument.createNamedVersion(name:String,createdAt:Long=System.currentTimeMillis()):PhotoDocument {
    require(versions.count { it.kind==PhotoEditVersionKind.Named }<MAX_PHOTO_NAMED_VERSIONS) { "名前付きバージョンは12件までです" }
    val normalized=normalizePhotoVersionName(name)
    require(versions.none { it.kind==PhotoEditVersionKind.Named && it.name.equals(normalized,ignoreCase=true) }) { "同じ名前のバージョンがあります" }
    val version=PhotoEditVersion(java.util.UUID.randomUUID().toString(),normalized,createdAt,copy(versions=emptyList()),PhotoEditVersionKind.Named)
    return copy(versions=versions+version)
}

internal fun PhotoDocument.createNamedVersionFrom(id:String,name:String,createdAt:Long=System.currentTimeMillis()):PhotoDocument {
    val source=versions.firstOrNull { it.id==id } ?: error("バージョンが見つかりません")
    require(versions.count { it.kind==PhotoEditVersionKind.Named }<MAX_PHOTO_NAMED_VERSIONS) { "名前付きバージョンは12件までです" }
    val normalized=normalizePhotoVersionName(name)
    require(versions.none { it.kind==PhotoEditVersionKind.Named && it.name.equals(normalized,ignoreCase=true) }) { "同じ名前のバージョンがあります" }
    val named=PhotoEditVersion(java.util.UUID.randomUUID().toString(),normalized,createdAt,source.snapshot.copy(versions=emptyList()),PhotoEditVersionKind.Named)
    return copy(versions=versions+named)
}

internal fun PhotoDocument.createAutomaticVersion(createdAt:Long=System.currentTimeMillis()):PhotoEditVersion =
    PhotoEditVersion(java.util.UUID.randomUUID().toString(),"",createdAt,copy(versions=emptyList()),PhotoEditVersionKind.Auto)

internal fun PhotoDocument.renameVersion(id:String,name:String):PhotoDocument {
    require(versions.any { it.id==id && it.kind==PhotoEditVersionKind.Named })
    val normalized=normalizePhotoVersionName(name)
    require(versions.none { it.id!=id && it.kind==PhotoEditVersionKind.Named && it.name.equals(normalized,ignoreCase=true) }) { "同じ名前のバージョンがあります" }
    return copy(versions=versions.map { if(it.id==id)it.copy(name=normalized) else it })
}

internal fun PhotoDocument.deleteVersion(id:String):PhotoDocument {
    require(versions.any { it.id==id })
    return copy(versions=versions.filterNot { it.id==id })
}

internal fun PhotoDocument.restoreVersion(id:String):PhotoDocument {
    val version=versions.firstOrNull { it.id==id } ?: error("バージョンが見つかりません")
    return version.snapshot.copy(versions=versions)
}

/** 表示上の座標を、回転・反転・切り抜き前の元画像座標へ戻す。 */
internal fun photoSourcePoint(point: PhotoPoint, document: PhotoDocument, sourceAspect:Float=1f,clamp:Boolean=true): PhotoPoint {
    val outputAspect=photoGeometryOutputAspect(document,sourceAspect)
    val correctedPoint=PhotoOpticsGeometry.sourcePoint(point,document.optics,outputAspect)
    val basePoint=effectivePhotoGuidedWarp(document,outputAspect)?.unitPlane()?.inverse()?.point(correctedPoint) ?: correctedPoint
    val (u, v) = when (document.rotation.mod(4)) {
        1 -> basePoint.y to 1f - basePoint.x
        2 -> 1f - basePoint.x to 1f - basePoint.y
        3 -> 1f - basePoint.y to basePoint.x
        else -> basePoint.x to basePoint.y
    }
    var x = if (document.mirror) 1f - u else u
    var y = if (document.flip) 1f - v else v
    if(document.straighten!=0f) {
        val aspect=sourceAspect*(document.crop.right-document.crop.left)/(document.crop.bottom-document.crop.top)
        val geometry=PhotoStraightenGeometry(aspect,document.straighten)
        val dx=x-.5f;val dy=y-.5f
        x=.5f+(geometry.cosine*dx+geometry.sine*dy/aspect)/geometry.scale
        y=.5f+(-geometry.sine*dx*aspect+geometry.cosine*dy)/geometry.scale
    }
    val result=PhotoPoint(document.crop.left+x*(document.crop.right-document.crop.left),document.crop.top+y*(document.crop.bottom-document.crop.top))
    return if(clamp)PhotoPoint(result.x.coerceIn(0f,1f),result.y.coerceIn(0f,1f)) else result
}

/** 元画像座標を、切り抜き・角度・反転・回転・ガイド射影後の表示位置へ進める。 */
internal fun photoDisplayPoint(sourcePoint:PhotoPoint,document:PhotoDocument,sourceAspect:Float=1f):PhotoPoint {
    var x=(sourcePoint.x-document.crop.left)/(document.crop.right-document.crop.left)
    var y=(sourcePoint.y-document.crop.top)/(document.crop.bottom-document.crop.top)
    if(document.straighten!=0f) {
        val aspect=sourceAspect*(document.crop.right-document.crop.left)/(document.crop.bottom-document.crop.top)
        val geometry=PhotoStraightenGeometry(aspect,document.straighten)
        val u=(x-.5f)*geometry.scale
        val v=(y-.5f)*geometry.scale
        x=.5f+geometry.cosine*u-geometry.sine*v/aspect
        y=.5f+geometry.sine*u*aspect+geometry.cosine*v
    }
    if(document.mirror)x=1f-x
    if(document.flip)y=1f-y
    val point=when(document.rotation.mod(4)) {
        1 -> PhotoPoint(1f-y,x)
        2 -> PhotoPoint(1f-x,1f-y)
        3 -> PhotoPoint(y,1f-x)
        else -> PhotoPoint(x,y)
    }
    val outputAspect=photoGeometryOutputAspect(document,sourceAspect)
    val guidedPoint=effectivePhotoGuidedWarp(document,outputAspect)?.unitPlane()?.point(point) ?: point
    return PhotoOpticsGeometry.displayPoint(guidedPoint,document.optics,outputAspect)
}
