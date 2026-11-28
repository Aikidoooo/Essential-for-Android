package jp.essential.app.feature.fastedit

import jp.essential.app.ui.theme.EssentialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.material3.LocalContentColor
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke

import android.Manifest
import android.content.pm.PackageManager
import android.graphics.BitmapFactory
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.hardware.camera2.CaptureRequest
import android.view.ScaleGestureDetector
import android.view.Surface
import android.view.ViewGroup
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.core.Camera
import androidx.camera.core.CameraSelector
import androidx.camera.core.FocusMeteringAction
import androidx.camera.core.ImageCapture
import androidx.camera.core.ImageCaptureException
import androidx.camera.core.Preview
import androidx.camera.camera2.interop.Camera2CameraControl
import androidx.camera.camera2.interop.Camera2CameraInfo
import androidx.camera.camera2.interop.CaptureRequestOptions
import androidx.camera.camera2.interop.ExperimentalCamera2Interop
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.compose.LocalLifecycleOwner
import jp.essential.app.feature.files.ReferencedFile
import jp.essential.app.feature.files.ReferencedMediaType
import jp.essential.app.ui.liquidGlass
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import java.io.File
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.Locale
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.pow
import kotlin.math.roundToLong
import kotlin.math.roundToInt

private data class PhotoCameraWhiteBalance(val mode: Int, val label: String)

private val photoCameraWhiteBalances = listOf(
    PhotoCameraWhiteBalance(CaptureRequest.CONTROL_AWB_MODE_AUTO, "AUTO"),
    PhotoCameraWhiteBalance(CaptureRequest.CONTROL_AWB_MODE_INCANDESCENT, "白熱灯"),
    PhotoCameraWhiteBalance(CaptureRequest.CONTROL_AWB_MODE_FLUORESCENT, "蛍光灯"),
    PhotoCameraWhiteBalance(CaptureRequest.CONTROL_AWB_MODE_DAYLIGHT, "昼光"),
    PhotoCameraWhiteBalance(CaptureRequest.CONTROL_AWB_MODE_CLOUDY_DAYLIGHT, "曇天"),
)

@androidx.annotation.OptIn(ExperimentalCamera2Interop::class)
private fun manualPhotoCaptureOptions(
    iso: Int,
    exposureTimeNanos: Long,
    focusDistanceDiopters: Float,
    whiteBalanceMode: Int,
    manualFocus: Boolean,
): CaptureRequestOptions = CaptureRequestOptions.Builder()
    .setCaptureRequestOption(CaptureRequest.CONTROL_AE_MODE, CaptureRequest.CONTROL_AE_MODE_OFF)
    .setCaptureRequestOption(CaptureRequest.SENSOR_SENSITIVITY, iso)
    .setCaptureRequestOption(CaptureRequest.SENSOR_EXPOSURE_TIME, exposureTimeNanos)
    .setCaptureRequestOption(CaptureRequest.SENSOR_FRAME_DURATION, exposureTimeNanos)
    .setCaptureRequestOption(CaptureRequest.CONTROL_AWB_MODE, whiteBalanceMode)
    .apply {
        if (manualFocus) {
            setCaptureRequestOption(CaptureRequest.CONTROL_AF_MODE, CaptureRequest.CONTROL_AF_MODE_OFF)
            setCaptureRequestOption(CaptureRequest.LENS_FOCUS_DISTANCE, focusDistanceDiopters)
        }
    }
    .build()

private fun shutterTimeAt(progress: Float, range: LongRange): Long {
    val lower = ln(range.first.toDouble())
    val upper = ln(range.last.toDouble())
    return exp(lower + (upper - lower) * progress.coerceIn(0f, 1f)).roundToLong().coerceIn(range.first, range.last)
}

private fun shutterProgress(timeNanos: Long, range: LongRange): Float {
    val lower = ln(range.first.toDouble())
    val upper = ln(range.last.toDouble())
    return ((ln(timeNanos.coerceIn(range.first, range.last).toDouble()) - lower) / (upper - lower))
        .toFloat().coerceIn(0f, 1f)
}

private fun formatShutterTime(timeNanos: Long): String = if (timeNanos < 1_000_000_000L) {
    "1/${(1_000_000_000.0 / timeNanos).roundToInt().coerceAtLeast(1)} s"
} else {
    String.format(Locale.JAPAN, "%.1f s", timeNanos / 1_000_000_000.0)
}

@androidx.annotation.OptIn(ExperimentalCamera2Interop::class)
@Composable
internal fun PhotoCaptureScreen(onBack: () -> Unit, onCaptured: (ReferencedFile, File) -> Unit) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val scope = rememberCoroutineScope()
    var permissionGranted by remember {
        mutableStateOf(ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED)
    }
    var previewView by remember { mutableStateOf<PreviewView?>(null) }
    var camera by remember { mutableStateOf<Camera?>(null) }
    var capture by remember { mutableStateOf<ImageCapture?>(null) }
    var lensFacing by remember { mutableIntStateOf(CameraSelector.LENS_FACING_BACK) }
    var canSwitchCamera by remember { mutableStateOf(false) }
    var hasFlash by remember { mutableStateOf(false) }
    var flashMode by remember { mutableIntStateOf(ImageCapture.FLASH_MODE_OFF) }
    var exposureRange by remember { mutableStateOf(0..0) }
    var exposureIndex by remember { mutableIntStateOf(0) }
    var exposureCompensationStep by remember { mutableFloatStateOf(1f) }
    var proMode by remember { mutableStateOf(false) }
    var hdrMode by remember { mutableStateOf(false) }
    var rawSensorAvailable by remember { mutableStateOf(false) }
    var showGrid by remember { mutableStateOf(true) }
    var showLevel by remember { mutableStateOf(true) }
    var rollAngleDeg by remember { mutableFloatStateOf(0f) }
    var manualSensorAvailable by remember { mutableStateOf(false) }
    var manualFocusAvailable by remember { mutableStateOf(false) }
    var maximumFocusDistanceDiopters by remember { mutableFloatStateOf(0f) }
    var isoRange by remember { mutableStateOf(100..100) }
    var shutterRangeNanos by remember { mutableStateOf(1_000_000L..1_000_000L) }
    var iso by remember { mutableIntStateOf(100) }
    var shutterTimeNanos by remember { mutableLongStateOf(8_000_000L) }
    var manualFocus by remember { mutableStateOf(false) }
    var focusDistanceDiopters by remember { mutableFloatStateOf(0f) }
    var whiteBalances by remember { mutableStateOf(listOf(photoCameraWhiteBalances.first())) }
    var whiteBalanceMode by remember { mutableIntStateOf(CaptureRequest.CONTROL_AWB_MODE_AUTO) }
    var cameraRequestReady by remember { mutableStateOf(false) }
    var zoom by remember { mutableFloatStateOf(1f) }
    var maximumZoom by remember { mutableFloatStateOf(1f) }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    val screenActive = remember { AtomicBoolean(true) }
    val currentProMode by rememberUpdatedState(proMode)
    val currentManualFocus by rememberUpdatedState(manualFocus)
    val permissionLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
        permissionGranted = it
        if (!it) error = "カメラの利用が許可されていません"
    }

    LaunchedEffect(Unit) {
        if (!permissionGranted) permissionLauncher.launch(Manifest.permission.CAMERA)
    }
    DisposableEffect(Unit) {
        screenActive.set(true)
        onDispose { screenActive.set(false) }
    }
    DisposableEffect(context, showLevel) {
        val sensorManager = context.getSystemService(SensorManager::class.java)
        val sensor = sensorManager?.getDefaultSensor(Sensor.TYPE_ROTATION_VECTOR)
            ?: sensorManager?.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)
        if (!showLevel || sensorManager == null || sensor == null) {
            onDispose { }
        } else {
            val rotationMatrix = FloatArray(9)
            val orientation = FloatArray(3)
            val listener = object : SensorEventListener {
                override fun onSensorChanged(event: SensorEvent) {
                    val rawDeg = if (event.sensor.type == Sensor.TYPE_ROTATION_VECTOR) {
                        SensorManager.getRotationMatrixFromVector(rotationMatrix, event.values)
                        SensorManager.getOrientation(rotationMatrix, orientation)
                        Math.toDegrees(orientation[2].toDouble()).toFloat()
                    } else {
                        val ax = event.values.getOrNull(0) ?: 0f
                        val ay = event.values.getOrNull(1) ?: 1f
                        Math.toDegrees(atan2(ax.toDouble(), ay.toDouble())).toFloat()
                    }
                    if (rawDeg.isFinite()) {
                        val clamped = rawDeg.coerceIn(-45f, 45f)
                        rollAngleDeg = rollAngleDeg * 0.78f + clamped * 0.22f
                    }
                }
                override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) = Unit
            }
            sensorManager.registerListener(listener, sensor, SensorManager.SENSOR_DELAY_UI)
            onDispose { sensorManager.unregisterListener(listener) }
        }
    }
    BackHandler(enabled = !busy) { onBack() }

    DisposableEffect(previewView, lifecycleOwner, permissionGranted, lensFacing) {
        val view = previewView
        if (view == null || !permissionGranted) {
            onDispose { }
        } else {
            val bindingActive = AtomicBoolean(true)
            val providerFuture = ProcessCameraProvider.getInstance(context)
            var provider: ProcessCameraProvider? = null
            var boundPreview: Preview? = null
            var boundCapture: ImageCapture? = null
            providerFuture.addListener({
                if (bindingActive.get()) {
                    runCatching {
                        val cameraProvider = providerFuture.get()
                        val cameraManager = context.getSystemService(CameraManager::class.java)
                        val selector = CameraSelector.Builder().requireLensFacing(lensFacing).build()
                        canSwitchCamera = runCatching {
                            cameraProvider.hasCamera(CameraSelector.Builder().requireLensFacing(
                                if (lensFacing == CameraSelector.LENS_FACING_BACK) CameraSelector.LENS_FACING_FRONT
                                else CameraSelector.LENS_FACING_BACK,
                            ).build())
                        }.getOrDefault(false)
                        if (!cameraProvider.hasCamera(selector)) error("このカメラは利用できません")
                        provider = cameraProvider
                        val rotation = view.display?.rotation ?: Surface.ROTATION_0
                        val preview = Preview.Builder().setTargetRotation(rotation).build().apply {
                            surfaceProvider = view.surfaceProvider
                        }
                        val photoCapture = ImageCapture.Builder()
                            .setCaptureMode(ImageCapture.CAPTURE_MODE_MINIMIZE_LATENCY)
                            .setTargetRotation(rotation)
                            .setFlashMode(flashMode)
                            .build()
                        val boundCamera = cameraProvider.bindToLifecycle(lifecycleOwner, selector, preview, photoCapture)
                        boundPreview = preview
                        boundCapture = photoCapture
                        camera = boundCamera
                        capture = photoCapture
                        hasFlash = boundCamera.cameraInfo.hasFlashUnit()
                        boundCamera.cameraInfo.exposureState.let { state ->
                            exposureRange = state.exposureCompensationRange.lower..state.exposureCompensationRange.upper
                            exposureIndex = state.exposureCompensationIndex
                            exposureCompensationStep = state.exposureCompensationStep.numerator.toFloat() /
                                state.exposureCompensationStep.denominator.toFloat()
                        }
                        val cameraId = Camera2CameraInfo.from(boundCamera.cameraInfo).cameraId
                        val characteristics = cameraManager.getCameraCharacteristics(cameraId)
                        val capabilities = characteristics.get(CameraCharacteristics.REQUEST_AVAILABLE_CAPABILITIES) ?: intArrayOf()
                        val sensitivity = characteristics.get(CameraCharacteristics.SENSOR_INFO_SENSITIVITY_RANGE)
                        val exposureTime = characteristics.get(CameraCharacteristics.SENSOR_INFO_EXPOSURE_TIME_RANGE)
                        val supportsManualSensor = capabilities.contains(CameraCharacteristics.REQUEST_AVAILABLE_CAPABILITIES_MANUAL_SENSOR) &&
                            sensitivity != null && exposureTime != null && sensitivity.lower > 0 && exposureTime.lower > 0L
                        rawSensorAvailable = capabilities.contains(CameraCharacteristics.REQUEST_AVAILABLE_CAPABILITIES_RAW)
                        manualSensorAvailable = supportsManualSensor
                        maximumFocusDistanceDiopters = characteristics.get(CameraCharacteristics.LENS_INFO_MINIMUM_FOCUS_DISTANCE) ?: 0f
                        manualFocusAvailable = maximumFocusDistanceDiopters > 0f
                        if (supportsManualSensor) {
                            val sensitivityRange = sensitivity!!
                            val exposureTimeRange = exposureTime!!
                            isoRange = sensitivityRange.lower..sensitivityRange.upper
                            shutterRangeNanos = exposureTimeRange.lower..exposureTimeRange.upper
                            iso = 100.coerceIn(isoRange.first, isoRange.last)
                            shutterTimeNanos = 8_000_000L.coerceIn(shutterRangeNanos.first, shutterRangeNanos.last)
                            whiteBalances = characteristics.get(CameraCharacteristics.CONTROL_AWB_AVAILABLE_MODES)
                                ?.let { modes -> photoCameraWhiteBalances.filter { it.mode in modes } }
                                ?.takeIf { it.isNotEmpty() } ?: listOf(photoCameraWhiteBalances.first())
                            whiteBalanceMode = whiteBalances.first().mode
                        } else {
                            proMode = false
                        }
                        boundCamera.cameraInfo.zoomState.value?.let { state ->
                            maximumZoom = state.maxZoomRatio.coerceAtLeast(1f)
                            zoom = state.zoomRatio.coerceIn(1f, maximumZoom)
                        }
                        error = null
                        val detector = ScaleGestureDetector(context, object : ScaleGestureDetector.SimpleOnScaleGestureListener() {
                            override fun onScale(detector: ScaleGestureDetector): Boolean {
                                val state = camera?.cameraInfo?.zoomState?.value ?: return false
                                zoom = (zoom * detector.scaleFactor).coerceIn(state.minZoomRatio, state.maxZoomRatio)
                                camera?.cameraControl?.setZoomRatio(zoom)
                                return true
                            }
                        })
                        view.setOnTouchListener { _, event ->
                            detector.onTouchEvent(event)
                            if (event.action == android.view.MotionEvent.ACTION_UP && !detector.isInProgress &&
                                (!currentProMode || !currentManualFocus)) {
                                val point = view.meteringPointFactory.createPoint(event.x, event.y)
                                boundCamera.cameraControl.startFocusAndMetering(
                                    FocusMeteringAction.Builder(point).setAutoCancelDuration(3, TimeUnit.SECONDS).build(),
                                )
                            }
                            true
                        }
                    }.onFailure {
                        if (bindingActive.get()) error = "カメラを開始できませんでした"
                    }
                }
            }, ContextCompat.getMainExecutor(context))
            onDispose {
                bindingActive.set(false)
                view.setOnTouchListener(null)
                if (boundPreview != null && boundCapture != null) {
                    provider?.unbind(boundPreview, boundCapture)
                }
                camera = null
                capture = null
                hasFlash = false
                rawSensorAvailable = false
                manualSensorAvailable = false
                manualFocusAvailable = false
                cameraRequestReady = false
            }
        }
    }

    LaunchedEffect(flashMode, proMode) {
        if (proMode && flashMode != ImageCapture.FLASH_MODE_OFF) flashMode = ImageCapture.FLASH_MODE_OFF
        capture?.flashMode = if (proMode) ImageCapture.FLASH_MODE_OFF else flashMode
    }
    LaunchedEffect(camera, proMode, manualSensorAvailable, manualFocus, iso, shutterTimeNanos, focusDistanceDiopters,
        whiteBalanceMode, exposureIndex, exposureCompensationStep, shutterRangeNanos) {
        val activeCamera = camera
        if (activeCamera == null) {
            cameraRequestReady = false
            return@LaunchedEffect
        }
        cameraRequestReady = false
        try {
            withContext(Dispatchers.IO) {
                val cameraControl = Camera2CameraControl.from(activeCamera.cameraControl)
                if (proMode && manualSensorAvailable) {
                    val adjustedExposure = (shutterTimeNanos * 2.0.pow((exposureIndex * exposureCompensationStep).toDouble()))
                        .roundToLong().coerceIn(shutterRangeNanos.first, shutterRangeNanos.last)
                    cameraControl.setCaptureRequestOptions(
                        manualPhotoCaptureOptions(
                            iso = iso.coerceIn(isoRange.first, isoRange.last),
                            exposureTimeNanos = adjustedExposure,
                            focusDistanceDiopters = focusDistanceDiopters,
                            whiteBalanceMode = whiteBalanceMode,
                            manualFocus = manualFocus && manualFocusAvailable,
                        ),
                    ).get()
                } else {
                    cameraControl.clearCaptureRequestOptions().get()
                    activeCamera.cameraControl.setExposureCompensationIndex(exposureIndex).get()
                }
            }
            cameraRequestReady = true
            error = null
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            cameraRequestReady = false
            error = if (proMode) "手動設定をカメラへ適用できませんでした" else "カメラ設定を更新できませんでした"
        }
    }

    val tnumStyle = remember { TextStyle(fontFeatureSettings = "tnum") }
    EssentialTheme(darkTheme = true) {
        CompositionLocalProvider(LocalContentColor provides Color.White) {
    Box(Modifier.fillMaxSize().background(Color.Black)) {
        if (permissionGranted) {
            AndroidView(
                factory = { viewContext ->
                    PreviewView(viewContext).apply {
                        layoutParams = ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
                        implementationMode = PreviewView.ImplementationMode.PERFORMANCE
                        scaleType = PreviewView.ScaleType.FILL_CENTER
                        previewView = this
                    }
                },
                modifier = Modifier.fillMaxSize().testTag("photo-camera-preview"),
            )
            PhotoCaptureViewfinderOverlays(
                showGrid = showGrid,
                showLevel = showLevel,
                rollAngleDeg = rollAngleDeg,
                tnumStyle = tnumStyle,
                modifier = Modifier.fillMaxSize(),
            )
        }
        Box(
            Modifier.fillMaxSize().background(
                Brush.verticalGradient(
                    0f to Color.Black.copy(alpha = 0.52f),
                    0.18f to Color.Transparent,
                    0.68f to Color.Transparent,
                    1f to Color.Black.copy(alpha = 0.72f),
                ),
            ),
        )
        Column(
            Modifier
                .fillMaxSize()
                .editorEdgeToEdgeInsets(includeTop = true, includeBottom = true)
                .padding(start = 16.dp, top = 8.dp, end = 16.dp, bottom = 14.dp),
            verticalArrangement = Arrangement.SpaceBetween,
        ) {
            Row(
                Modifier
                    .fillMaxWidth()
                    .liquidGlass(RoundedCornerShape(999.dp))
                    .editorSpecularRim(RoundedCornerShape(999.dp))
                    .padding(horizontal = 6.dp, vertical = 2.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                TextButton(onClick = onBack, enabled = !busy, modifier = Modifier.semantics { contentDescription = "カメラを閉じる" }) {
                    Text("閉じる", color = Color.White, fontSize = 13.sp, maxLines = 1, softWrap = false)
                }
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Text(
                        when { proMode -> "PRO"; hdrMode -> "HDR"; else -> "AUTO" },
                        color = Color.White,
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        softWrap = false,
                    )
                    if (hdrMode) {
                        DeskTokenPill("DNG+JPG")
                    } else if (proMode && rawSensorAvailable) {
                        DeskTokenPill("RAW")
                    }
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    TextButton(
                        onClick = { showGrid = !showGrid },
                        enabled = !busy,
                        contentPadding = PaddingValues(horizontal = 6.dp),
                        modifier = Modifier.semantics { contentDescription = "グリッド切替" },
                    ) {
                        Text(
                            "3×3",
                            style = tnumStyle,
                            fontSize = 11.sp,
                            maxLines = 1,
                            softWrap = false,
                            color = if (showGrid) EditorAccent else Color.White.copy(alpha = 0.56f),
                        )
                    }
                    TextButton(
                        onClick = { showLevel = !showLevel },
                        enabled = !busy,
                        contentPadding = PaddingValues(horizontal = 6.dp),
                        modifier = Modifier.semantics { contentDescription = "水準器切替" },
                    ) {
                        Text(
                            "水平",
                            fontSize = 11.sp,
                            maxLines = 1,
                            softWrap = false,
                            color = if (showLevel) EditorAccent else Color.White.copy(alpha = 0.56f),
                        )
                    }
                    IconButton(
                        onClick = {
                            flashMode = when (flashMode) {
                                ImageCapture.FLASH_MODE_OFF -> ImageCapture.FLASH_MODE_AUTO
                                ImageCapture.FLASH_MODE_AUTO -> ImageCapture.FLASH_MODE_ON
                                else -> ImageCapture.FLASH_MODE_OFF
                            }
                        },
                        enabled = hasFlash && !busy && !proMode && !hdrMode,
                        modifier = Modifier.size(44.dp).semantics {
                            contentDescription = when (flashMode) {
                                ImageCapture.FLASH_MODE_AUTO -> "フラッシュ自動"
                                ImageCapture.FLASH_MODE_ON -> "フラッシュオン"
                                else -> "フラッシュオフ"
                            }
                        },
                    ) {
                        Canvas(Modifier.size(18.dp)) {
                            val bolt = Path().apply {
                                moveTo(size.width * 0.58f, size.height * 0.1f)
                                lineTo(size.width * 0.24f, size.height * 0.56f)
                                lineTo(size.width * 0.52f, size.height * 0.56f)
                                lineTo(size.width * 0.40f, size.height * 0.92f)
                                lineTo(size.width * 0.78f, size.height * 0.44f)
                                lineTo(size.width * 0.50f, size.height * 0.44f)
                                close()
                            }
                            when (flashMode) {
                                ImageCapture.FLASH_MODE_ON -> drawPath(bolt, Color(0xFFFFD54F))
                                ImageCapture.FLASH_MODE_AUTO -> drawPath(bolt, Color.White.copy(alpha = 0.9f), style = Stroke(width = 1.6.dp.toPx(), join = StrokeJoin.Round))
                                else -> {
                                    drawPath(bolt, Color.White.copy(alpha = 0.45f), style = Stroke(width = 1.4.dp.toPx(), join = StrokeJoin.Round))
                                    drawLine(Color.White.copy(alpha = 0.85f), Offset(size.width * 0.14f, size.height * 0.86f), Offset(size.width * 0.86f, size.height * 0.14f), 1.6.dp.toPx(), StrokeCap.Round)
                                }
                            }
                        }
                    }
                    IconButton(
                        onClick = { lensFacing = if (lensFacing == CameraSelector.LENS_FACING_BACK) CameraSelector.LENS_FACING_FRONT else CameraSelector.LENS_FACING_BACK },
                        enabled = canSwitchCamera && !busy,
                        modifier = Modifier.size(44.dp).semantics { contentDescription = "前後カメラを切り替え" },
                    ) {
                        Canvas(Modifier.size(18.dp)) {
                            val stroke = Stroke(width = 1.7.dp.toPx(), cap = StrokeCap.Round)
                            drawArc(Color.White, startAngle = 25f, sweepAngle = 140f, useCenter = false, style = stroke)
                            drawArc(Color.White, startAngle = 205f, sweepAngle = 140f, useCenter = false, style = stroke)
                        }
                    }
                }
            }

            Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.dp)) {
                val hdrBrackets = remember(exposureRange, exposureCompensationStep, exposureIndex) {
                    photoHdrBracketExposureIndices(exposureRange, exposureCompensationStep, exposureIndex)
                }
                val hdrSupported = hdrBrackets.size >= 2
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    FilterChip(
                        selected = !proMode && !hdrMode,
                        onClick = { proMode = false; hdrMode = false },
                        enabled = !busy,
                        label = { Text("AUTO") },
                        modifier = Modifier.testTag("photo-camera-mode-auto"),
                    )
                    FilterChip(
                        selected = hdrMode && !proMode,
                        onClick = { if (hdrSupported) { proMode = false; hdrMode = true } },
                        enabled = hdrSupported && !busy,
                        label = { Text("HDR") },
                        modifier = Modifier.testTag("photo-camera-mode-hdr").semantics {
                            contentDescription = if (hdrSupported) "HDR" else "このカメラはHDRブラケット撮影に非対応"
                        },
                    )
                    FilterChip(
                        selected = proMode,
                        onClick = { if (manualSensorAvailable) { hdrMode = false; proMode = true } },
                        enabled = manualSensorAvailable && !busy,
                        label = { Text("PRO") },
                        modifier = Modifier.testTag("photo-camera-mode-pro").semantics {
                            contentDescription = if (manualSensorAvailable) "PRO" else "このカメラは手動撮影に非対応"
                        },
                    )
                }
                error?.let {
                    Surface(color = Color.Black.copy(alpha = .72f), contentColor = Color.White, shape = RoundedCornerShape(18.dp)) {
                        Column(Modifier.padding(horizontal = 18.dp, vertical = 12.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                            Text(it)
                            if (!permissionGranted) {
                                TextButton(onClick = { permissionLauncher.launch(Manifest.permission.CAMERA) }) { Text("カメラを許可") }
                            }
                        }
                    }
                }
                if (proMode && manualSensorAvailable) {
                    PhotoProControls(
                        iso = iso,
                        isoRange = isoRange,
                        shutterTimeNanos = shutterTimeNanos,
                        shutterRangeNanos = shutterRangeNanos,
                        exposureIndex = exposureIndex,
                        exposureRange = exposureRange,
                        exposureStep = exposureCompensationStep,
                        manualFocusAvailable = manualFocusAvailable,
                        manualFocus = manualFocus,
                        focusDistanceDiopters = focusDistanceDiopters,
                        maximumFocusDistanceDiopters = maximumFocusDistanceDiopters,
                        whiteBalances = whiteBalances,
                        whiteBalanceMode = whiteBalanceMode,
                        onIsoChange = { iso = it },
                        onShutterChange = { shutterTimeNanos = it },
                        onExposureChange = { exposureIndex = it },
                        onManualFocusChange = { manualFocus = it },
                        onFocusDistanceChange = { focusDistanceDiopters = it },
                        onWhiteBalanceChange = { whiteBalanceMode = it },
                        onReset = {
                            exposureIndex = 0
                            iso = 100.coerceIn(isoRange.first, isoRange.last)
                            shutterTimeNanos = 8_000_000L.coerceIn(shutterRangeNanos.first, shutterRangeNanos.last)
                            manualFocus = false
                            focusDistanceDiopters = 0f
                            whiteBalanceMode = whiteBalances.first().mode
                        },
                    )
                } else if (permissionGranted && exposureRange.first < exposureRange.last) {
                    Surface(
                        color = Color.Black.copy(alpha = .48f),
                        contentColor = Color.White,
                        shape = RoundedCornerShape(18.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .liquidGlass(RoundedCornerShape(18.dp))
                            .editorSpecularRim(RoundedCornerShape(18.dp)),
                    ) {
                        Column(Modifier.padding(horizontal = 18.dp, vertical = 8.dp)) {
                            val exposureValue = exposureIndex * exposureCompensationStep
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                Text("露出", fontSize = 12.sp, color = Color.White.copy(alpha = 0.8f))
                                Text(
                                    "${if (exposureValue > 0f) "+" else ""}${String.format(Locale.JAPAN, "%.1f", exposureValue)} EV",
                                    style = tnumStyle,
                                    fontSize = 12.sp,
                                    color = Color.White,
                                )
                            }
                            Slider(
                                value = exposureIndex.toFloat(),
                                onValueChange = { value ->
                                    val next = value.roundToInt().coerceIn(exposureRange.first, exposureRange.last)
                                    exposureIndex = next
                                    if (!proMode) camera?.cameraControl?.setExposureCompensationIndex(next)
                                },
                                valueRange = exposureRange.first.toFloat()..exposureRange.last.toFloat(),
                                enabled = !busy,
                                modifier = Modifier.testTag("photo-camera-exposure"),
                            )
                        }
                    }
                }
                if (busy) Text("保存中…", color = Color.White, fontSize = 13.sp)
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceEvenly) {
                    Spacer(Modifier.size(54.dp))
                    val shutterInteraction = remember { MutableInteractionSource() }
                    Box(
                        Modifier
                            .size(78.dp)
                            .border(2.5.dp, Color.White.copy(alpha = 0.9f), CircleShape)
                            .padding(5.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Button(
                            onClick = {
                            val imageCapture = capture ?: return@Button
                            if (busy) return@Button
                            busy = true
                            error = null
                            val outputFile = runCatching { File.createTempFile("photo-capture-", ".jpg", context.cacheDir) }.getOrElse {
                                busy = false
                                error = "撮影用の空き容量を確保できませんでした"
                                return@Button
                            }
                            imageCapture.targetRotation = previewView?.display?.rotation ?: Surface.ROTATION_0
                            val activeCamera = camera
                            if (hdrMode && hdrSupported && activeCamera != null) {
                                val baseEvIndex = exposureIndex
                                val bracketsSnapshot = hdrBrackets
                                scope.launch {
                                    val tempFiles = mutableListOf<File>()
                                    try {
                                        val rawFrames = mutableListOf<Pair<Float, File>>()
                                        for ((evIndex, evDelta) in bracketsSnapshot) {
                                            if (!screenActive.get()) throw CancellationException()
                                            activeCamera.cameraControl.setExposureCompensationIndex(evIndex)
                                            delay(180L)
                                            val partFile = File.createTempFile("photo-hdr-part-", ".jpg", context.cacheDir)
                                            tempFiles += partFile
                                            suspendCancellableCoroutine<Unit> { cont ->
                                                imageCapture.takePicture(
                                                    ImageCapture.OutputFileOptions.Builder(partFile).build(),
                                                    ContextCompat.getMainExecutor(context),
                                                    object : ImageCapture.OnImageSavedCallback {
                                                        override fun onImageSaved(output: ImageCapture.OutputFileResults) {
                                                            if (cont.isActive) cont.resume(Unit)
                                                        }
                                                        override fun onError(exception: ImageCaptureException) {
                                                            if (cont.isActive) cont.resumeWithException(exception)
                                                        }
                                                    },
                                                )
                                            }
                                            rawFrames += evDelta to partFile
                                        }
                                        val result = withContext(Dispatchers.Default) {
                                            fuseCapturedHdrBracketToJpeg(rawFrames, outputFile)
                                        }
                                        withContext(Dispatchers.Main) {
                                            if (!screenActive.get()) {
                                                outputFile.delete()
                                            } else if (result == null) {
                                                outputFile.delete()
                                                busy = false
                                                error = "HDR画像を合成できませんでした"
                                            } else {
                                                onCaptured(result, outputFile)
                                            }
                                        }
                                    } catch (e: CancellationException) {
                                        outputFile.delete()
                                        throw e
                                    } catch (_: Exception) {
                                        outputFile.delete()
                                        if (screenActive.get()) {
                                            busy = false
                                            error = "HDR撮影できませんでした。もう一度お試しください"
                                        }
                                    } finally {
                                        runCatching { activeCamera.cameraControl.setExposureCompensationIndex(baseEvIndex) }
                                        tempFiles.forEach { it.delete() }
                                    }
                                }
                                return@Button
                            }
                            imageCapture.takePicture(
                                ImageCapture.OutputFileOptions.Builder(outputFile).build(),
                                ContextCompat.getMainExecutor(context),
                                object : ImageCapture.OnImageSavedCallback {
                                    override fun onImageSaved(output: ImageCapture.OutputFileResults) {
                                        scope.launch(Dispatchers.IO) {
                                            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                                            BitmapFactory.decodeFile(outputFile.absolutePath, bounds)
                                            val result = if (bounds.outWidth > 0 && bounds.outHeight > 0) ReferencedFile(
                                                uri = android.net.Uri.fromFile(outputFile),
                                                name = outputFile.name,
                                                mimeType = "image/jpeg",
                                                type = ReferencedMediaType.Image,
                                                sizeBytes = outputFile.length(),
                                                widthPixels = bounds.outWidth,
                                                heightPixels = bounds.outHeight,
                                            ) else null
                                            withContext(Dispatchers.Main) {
                                                if (!screenActive.get()) {
                                                    outputFile.delete()
                                                } else if (result == null) {
                                                    outputFile.delete()
                                                    busy = false
                                                    error = "撮影画像を読み込めませんでした"
                                                } else {
                                                    onCaptured(result, outputFile)
                                                }
                                            }
                                        }
                                    }

                                    override fun onError(exception: ImageCaptureException) {
                                        outputFile.delete()
                                        if (screenActive.get()) {
                                            busy = false
                                            error = "撮影できませんでした。もう一度お試しください"
                                        }
                                    }
                                },
                            )
                        },
                        enabled = capture != null && cameraRequestReady && !busy,
                        shape = CircleShape,
                        contentPadding = PaddingValues(0.dp),
                        interactionSource = shutterInteraction,
                        colors = ButtonDefaults.buttonColors(
                            containerColor = if (hdrMode) EditorAccent else Color.White,
                            contentColor = if (hdrMode) Color.White else Color.Black,
                        ),
                        modifier = Modifier
                            .size(64.dp)
                            .editorPressMotion(shutterInteraction, enabled = capture != null && cameraRequestReady && !busy, pressedScale = 0.91f, label = "シャッター押下")
                            .testTag("photo-camera-capture")
                            .semantics { contentDescription = "写真を撮影" },
                    ) {
                        Canvas(Modifier.size(20.dp)) {
                            drawCircle(color = if (hdrMode) Color.White else Color.Black.copy(alpha = 0.85f), radius = size.minDimension * 0.34f)
                        }
                    }
                    }
                    Box(
                        Modifier
                            .size(54.dp)
                            .liquidGlass(CircleShape)
                            .clip(CircleShape),
                        contentAlignment = Alignment.Center,
                    ) {
                        IconButton(
                            onClick = { camera?.cameraControl?.setZoomRatio(1f); zoom = 1f },
                            enabled = !busy && maximumZoom > 1f,
                            modifier = Modifier.fillMaxSize().semantics { contentDescription = "ズームをリセット" },
                        ) { Text("${String.format(Locale.JAPAN, "%.1f", zoom)}×", style = tnumStyle, fontSize = 12.sp, color = Color.White) }
                    }
                }
            }
        }
    }
        }
    }
}

/** ファインダー上の三分割グリッドおよびセンサー連動の電子水準器を描画する。 */
@Composable
private fun PhotoCaptureViewfinderOverlays(
    showGrid: Boolean,
    showLevel: Boolean,
    rollAngleDeg: Float,
    tnumStyle: TextStyle,
    modifier: Modifier = Modifier,
) {
    val isLevel = abs(rollAngleDeg) <= 1.2f
    val levelColor by animateColorAsState(
        targetValue = if (isLevel) Color(0xFF4ADE80) else Color.White.copy(alpha = 0.78f),
        animationSpec = spring(dampingRatio = 0.85f, stiffness = 480f),
        label = "水準器色",
    )
    Box(modifier) {
        Canvas(Modifier.fillMaxSize()) {
            if (showGrid) {
                val gridColor = Color.White.copy(alpha = 0.24f)
                val strokeWidth = 0.8.dp.toPx()
                val thirdW = size.width / 3f
                val thirdH = size.height / 3f
                drawLine(gridColor, Offset(thirdW, 0f), Offset(thirdW, size.height), strokeWidth)
                drawLine(gridColor, Offset(thirdW * 2f, 0f), Offset(thirdW * 2f, size.height), strokeWidth)
                drawLine(gridColor, Offset(0f, thirdH), Offset(size.width, thirdH), strokeWidth)
                drawLine(gridColor, Offset(0f, thirdH * 2f), Offset(size.width, thirdH * 2f), strokeWidth)
            }
            if (showLevel) {
                val center = Offset(size.width / 2f, size.height / 2f)
                val refColor = Color.White.copy(alpha = 0.42f)
                val barHalf = 46.dp.toPx()
                val tickOuter = 62.dp.toPx()
                val tickInner = 50.dp.toPx()
                val lineStroke = 1.6.dp.toPx()
                drawLine(refColor, Offset(center.x - tickOuter, center.y), Offset(center.x - tickInner, center.y), lineStroke, StrokeCap.Round)
                drawLine(refColor, Offset(center.x + tickInner, center.y), Offset(center.x + tickOuter, center.y), lineStroke, StrokeCap.Round)
                rotate(degrees = -rollAngleDeg, pivot = center) {
                    drawLine(
                        color = levelColor,
                        start = Offset(center.x - barHalf, center.y),
                        end = Offset(center.x + barHalf, center.y),
                        strokeWidth = if (isLevel) 2.2.dp.toPx() else lineStroke,
                        cap = StrokeCap.Round,
                    )
                }
            }
        }
        if (showLevel) {
            Text(
                text = String.format(Locale.JAPAN, "%.1f°", rollAngleDeg),
                style = tnumStyle,
                fontSize = 11.sp,
                color = levelColor,
                modifier = Modifier
                    .align(Alignment.Center)
                    .padding(top = 28.dp),
            )
        }
    }
}

@Composable
private fun PhotoProControls(
    iso: Int,
    isoRange: IntRange,
    shutterTimeNanos: Long,
    shutterRangeNanos: LongRange,
    exposureIndex: Int,
    exposureRange: IntRange,
    exposureStep: Float,
    manualFocusAvailable: Boolean,
    manualFocus: Boolean,
    focusDistanceDiopters: Float,
    maximumFocusDistanceDiopters: Float,
    whiteBalances: List<PhotoCameraWhiteBalance>,
    whiteBalanceMode: Int,
    onIsoChange: (Int) -> Unit,
    onShutterChange: (Long) -> Unit,
    onExposureChange: (Int) -> Unit,
    onManualFocusChange: (Boolean) -> Unit,
    onFocusDistanceChange: (Float) -> Unit,
    onWhiteBalanceChange: (Int) -> Unit,
    onReset: () -> Unit,
) {
    val tnumStyle = remember { TextStyle(fontFeatureSettings = "tnum") }
    Surface(
        color = Color.Black.copy(alpha = .54f),
        contentColor = Color.White,
        shape = RoundedCornerShape(22.dp),
        modifier = Modifier
            .fillMaxWidth()
            .liquidGlass(RoundedCornerShape(22.dp))
            .editorSpecularRim(RoundedCornerShape(22.dp))
            .testTag("photo-camera-manual-controls"),
    ) {
        Column(
            Modifier.fillMaxWidth().heightIn(max = 340.dp).verticalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(5.dp),
        ) {
            val exposureValue = exposureIndex * exposureStep
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text("露出", fontSize = 13.sp)
                Text(
                    "${if (exposureValue > 0f) "+" else ""}${String.format(Locale.JAPAN, "%.1f", exposureValue)} EV",
                    style = tnumStyle,
                    fontSize = 13.sp,
                )
            }
            if (exposureRange.first < exposureRange.last) {
                Slider(
                    value = exposureIndex.toFloat(),
                    onValueChange = { onExposureChange(it.roundToInt().coerceIn(exposureRange.first, exposureRange.last)) },
                    valueRange = exposureRange.first.toFloat()..exposureRange.last.toFloat(),
                    modifier = Modifier.testTag("photo-camera-exposure"),
                )
            }

            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text("Sec", fontSize = 13.sp)
                Text(
                    formatShutterTime(shutterTimeNanos),
                    style = tnumStyle,
                    fontSize = 13.sp,
                    modifier = Modifier.testTag("photo-camera-shutter-value"),
                )
            }
            if (shutterRangeNanos.first < shutterRangeNanos.last) {
                Slider(
                    value = shutterProgress(shutterTimeNanos, shutterRangeNanos),
                    onValueChange = { onShutterChange(shutterTimeAt(it, shutterRangeNanos)) },
                    valueRange = 0f..1f,
                    modifier = Modifier.testTag("photo-camera-shutter"),
                )
            }

            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text("ISO", fontSize = 13.sp)
                Text(
                    iso.toString(),
                    style = tnumStyle,
                    fontSize = 13.sp,
                    modifier = Modifier.testTag("photo-camera-iso-value"),
                )
            }
            if (isoRange.first < isoRange.last) {
                Slider(
                    value = iso.toFloat(),
                    onValueChange = { onIsoChange(it.roundToInt().coerceIn(isoRange.first, isoRange.last)) },
                    valueRange = isoRange.first.toFloat()..isoRange.last.toFloat(),
                    modifier = Modifier.testTag("photo-camera-iso"),
                )
            }

            if (manualFocusAvailable) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
                    Text("Focus", fontSize = 13.sp)
                    FilterChip(
                        selected = manualFocus,
                        onClick = { onManualFocusChange(!manualFocus) },
                        label = { Text(if (manualFocus) "MF" else "AF") },
                        modifier = Modifier.testTag("photo-camera-focus-mode"),
                    )
                    Text(
                        if (focusDistanceDiopters <= .001f) "∞" else String.format(Locale.JAPAN, "%.2f m", 1f / focusDistanceDiopters),
                        style = tnumStyle,
                        fontSize = 13.sp,
                        modifier = Modifier.testTag("photo-camera-focus-value"),
                    )
                }
                Slider(
                    value = focusDistanceDiopters.coerceIn(0f, maximumFocusDistanceDiopters),
                    onValueChange = { onFocusDistanceChange(it.coerceIn(0f, maximumFocusDistanceDiopters)) },
                    valueRange = 0f..maximumFocusDistanceDiopters,
                    enabled = manualFocus,
                    modifier = Modifier.testTag("photo-camera-focus"),
                )
            }

            Text("WB")
            Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                whiteBalances.forEach { balance ->
                    FilterChip(
                        selected = whiteBalanceMode == balance.mode,
                        onClick = { onWhiteBalanceChange(balance.mode) },
                        label = { Text(balance.label) },
                        modifier = Modifier.testTag("photo-camera-wb-${balance.mode}"),
                    )
                }
            }
            TextButton(onClick = onReset, modifier = Modifier.testTag("photo-camera-reset-pro")) { Text("リセット") }
        }
    }
}

/** 露出ブラケット撮影した複数JPEGを位置合わせ・動体抑制付きで線形HDR合成し、トーンマップ後のJPEGへ保存する。 */
private fun fuseCapturedHdrBracketToJpeg(
    rawFrames: List<Pair<Float, File>>,
    outputFile: File,
): ReferencedFile? {
    if (rawFrames.size < 2) return null
    val bitmaps = mutableListOf<Pair<Float, android.graphics.Bitmap>>()
    try {
        for ((evDelta, file) in rawFrames) {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeFile(file.absolutePath, bounds)
            if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
            var sample = 1
            while (maxOf(bounds.outWidth, bounds.outHeight) / sample > 1920) sample *= 2
            val decoded = BitmapFactory.decodeFile(
                file.absolutePath,
                BitmapFactory.Options().apply {
                    inSampleSize = sample
                    inPreferredConfig = android.graphics.Bitmap.Config.ARGB_8888
                },
            ) ?: return null
            val oriented = applyCapturedExifOrientation(decoded, file)
            if (oriented !== decoded) decoded.recycle()
            bitmaps += evDelta to oriented
        }
        val targetWidth = bitmaps.first().second.width
        val targetHeight = bitmaps.first().second.height
        val pixelCount = targetWidth * targetHeight
        val frames = bitmaps.map { (evDelta, bmp) ->
            val aligned = if (bmp.width == targetWidth && bmp.height == targetHeight) bmp
            else android.graphics.Bitmap.createScaledBitmap(bmp, targetWidth, targetHeight, true)
            val pixels = IntArray(pixelCount)
            aligned.getPixels(pixels, 0, targetWidth, 0, 0, targetWidth, targetHeight)
            if (aligned !== bmp) aligned.recycle()
            PhotoBracketFrame(evDelta, pixels)
        }
        val fused = fusePhotoExposureBracket(
            frames,
            width = targetWidth,
            maximumShift = 12,
            suppressGhosting = true,
            maximumRotationDeg = 2f,
        )
        // 32-bit float線形RGBをLinear DNGとしても併せて保存する（失敗してもJPEG出力は継続）。
        runCatching {
            val dngFile = File(outputFile.parentFile, outputFile.nameWithoutExtension + ".dng")
            dngFile.writeBytes(encodeLinearRgbTo32BitDng(fused, targetWidth, targetHeight))
        }
        val mapped = toneMapFusedHdrToPixels(fused, pixelCount)
        val outBitmap = android.graphics.Bitmap.createBitmap(targetWidth, targetHeight, android.graphics.Bitmap.Config.ARGB_8888)
        try {
            outBitmap.setPixels(mapped, 0, targetWidth, 0, 0, targetWidth, targetHeight)
            outputFile.outputStream().use { stream ->
                if (!outBitmap.compress(android.graphics.Bitmap.CompressFormat.JPEG, 94, stream)) return null
            }
        } finally {
            outBitmap.recycle()
        }
        return ReferencedFile(
            uri = android.net.Uri.fromFile(outputFile),
            name = outputFile.name,
            mimeType = "image/jpeg",
            type = ReferencedMediaType.Image,
            sizeBytes = outputFile.length(),
            widthPixels = targetWidth,
            heightPixels = targetHeight,
        )
    } finally {
        bitmaps.forEach { (_, bmp) -> if (!bmp.isRecycled) bmp.recycle() }
    }
}

private fun applyCapturedExifOrientation(bitmap: android.graphics.Bitmap, file: File): android.graphics.Bitmap {
    val orientation = runCatching {
        androidx.exifinterface.media.ExifInterface(file.absolutePath)
            .getAttributeInt(androidx.exifinterface.media.ExifInterface.TAG_ORIENTATION, androidx.exifinterface.media.ExifInterface.ORIENTATION_NORMAL)
    }.getOrDefault(androidx.exifinterface.media.ExifInterface.ORIENTATION_NORMAL)
    val matrix = android.graphics.Matrix()
    when (orientation) {
        androidx.exifinterface.media.ExifInterface.ORIENTATION_ROTATE_90 -> matrix.postRotate(90f)
        androidx.exifinterface.media.ExifInterface.ORIENTATION_ROTATE_180 -> matrix.postRotate(180f)
        androidx.exifinterface.media.ExifInterface.ORIENTATION_ROTATE_270 -> matrix.postRotate(270f)
        androidx.exifinterface.media.ExifInterface.ORIENTATION_FLIP_HORIZONTAL -> matrix.postScale(-1f, 1f)
        androidx.exifinterface.media.ExifInterface.ORIENTATION_FLIP_VERTICAL -> matrix.postScale(1f, -1f)
        androidx.exifinterface.media.ExifInterface.ORIENTATION_TRANSPOSE -> {
            matrix.postScale(-1f, 1f)
            matrix.postRotate(90f)
        }
        androidx.exifinterface.media.ExifInterface.ORIENTATION_TRANSVERSE -> {
            matrix.postScale(-1f, 1f)
            matrix.postRotate(270f)
        }
        else -> return bitmap
    }
    return android.graphics.Bitmap.createBitmap(bitmap, 0, 0, bitmap.width, bitmap.height, matrix, true)
}
