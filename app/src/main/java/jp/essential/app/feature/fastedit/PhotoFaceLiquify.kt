package jp.essential.app.feature.fastedit

import android.graphics.Bitmap
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.face.FaceDetection
import com.google.mlkit.vision.face.FaceDetectorOptions
import com.google.mlkit.vision.face.FaceLandmark
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import java.util.UUID
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlin.math.*

/**
 * 画像正規化座標（0..1）で表す顔ランドマーク群。
 * 顔検出が利用できない場合の手動フォールバック座標もこのモデルで扱う。
 */
internal data class PhotoFaceLandmarks(
    val faceCenterX: Float,
    val faceCenterY: Float,
    val faceWidth: Float,
    val faceHeight: Float,
    val leftEyeX: Float,
    val leftEyeY: Float,
    val rightEyeX: Float,
    val rightEyeY: Float,
    val noseX: Float,
    val noseY: Float,
    val mouthLeftX: Float,
    val mouthLeftY: Float,
    val mouthRightX: Float,
    val mouthRightY: Float,
    val mouthCenterX: Float,
    val mouthCenterY: Float,
    val chinX: Float,
    val chinY: Float,
) {
    init {
        require(listOf(
            faceCenterX, faceCenterY, faceWidth, faceHeight,
            leftEyeX, leftEyeY, rightEyeX, rightEyeY,
            noseX, noseY, mouthLeftX, mouthLeftY, mouthRightX, mouthRightY,
            mouthCenterX, mouthCenterY, chinX, chinY,
        ).all { it.isFinite() })
        require(faceWidth > 0f && faceHeight > 0f)
    }

    companion object {
        /** 顔検出できない場合の中央手動配置用ランドマークを返す。 */
        fun centered(): PhotoFaceLandmarks = PhotoFaceLandmarks(
            faceCenterX = 0.5f,
            faceCenterY = 0.48f,
            faceWidth = 0.36f,
            faceHeight = 0.44f,
            leftEyeX = 0.42f,
            leftEyeY = 0.42f,
            rightEyeX = 0.58f,
            rightEyeY = 0.42f,
            noseX = 0.50f,
            noseY = 0.50f,
            mouthLeftX = 0.44f,
            mouthLeftY = 0.58f,
            mouthRightX = 0.56f,
            mouthRightY = 0.58f,
            mouthCenterX = 0.50f,
            mouthCenterY = 0.58f,
            chinX = 0.50f,
            chinY = 0.67f,
        )
    }
}

/**
 * Liquifyの顔カテゴリ（目・輪郭・鼻・口）の1人分の調整値（全15項目）。
 */
internal data class PhotoFaceLiquifyEntry(
    val id: String = UUID.randomUUID().toString(),
    val label: String = "顔 1",
    val landmarks: PhotoFaceLandmarks = PhotoFaceLandmarks.centered(),
    val faceWidth: Float = 0f,
    val eyeSize: Float = 0f,
    val noseWidth: Float = 0f,
    val mouthWidth: Float = 0f,
    val smile: Float = 0f,
    val jawline: Float = 0f,
    val eyeDistance: Float = 0f,
    val leftEyeSize: Float = 0f,
    val rightEyeSize: Float = 0f,
    val foreheadHeight: Float = 0f,
    val chinHeight: Float = 0f,
    val upperLip: Float = 0f,
    val lowerLip: Float = 0f,
    val mouthHeight: Float = 0f,
    val noseHeight: Float = 0f,
    val symmetricEyes: Boolean = true,
) {
    init {
        require(id.isNotBlank())
        require(
            listOf(
                faceWidth, eyeSize, noseWidth, mouthWidth, smile, jawline,
                eyeDistance, leftEyeSize, rightEyeSize, foreheadHeight, chinHeight,
                upperLip, lowerLip, mouthHeight, noseHeight,
            ).all { it.isFinite() && it in -1f..1f },
        )
    }

    val isIdentity: Boolean
        get() = faceWidth == 0f && eyeSize == 0f && noseWidth == 0f &&
            mouthWidth == 0f && smile == 0f && jawline == 0f &&
            eyeDistance == 0f && leftEyeSize == 0f && rightEyeSize == 0f &&
            foreheadHeight == 0f && chinHeight == 0f && upperLip == 0f &&
            lowerLip == 0f && mouthHeight == 0f && noseHeight == 0f
}

/** 拡張後の顔Liquify設定エイリアス。 */
internal typealias PhotoFaceLiquifySettings = PhotoFaceLiquifyEntry

/** ML Kit Face Detectionでオフラインの顔ランドマークを検出する。 */
internal suspend fun detectPhotoFaces(bitmap: Bitmap): List<PhotoFaceLandmarks> {
    val options = FaceDetectorOptions.Builder()
        .setPerformanceMode(FaceDetectorOptions.PERFORMANCE_MODE_ACCURATE)
        .setLandmarkMode(FaceDetectorOptions.LANDMARK_MODE_ALL)
        .build()
    val detector = FaceDetection.getClient(options)
    return try {
        val image = InputImage.fromBitmap(bitmap, 0)
        val faces = suspendCancellableCoroutine { continuation ->
            detector.process(image)
                .addOnSuccessListener { result -> if (continuation.isActive) continuation.resume(result) }
                .addOnFailureListener { error -> if (continuation.isActive) continuation.resumeWithException(error) }
        }
        val w = bitmap.width.coerceAtLeast(1).toFloat()
        val h = bitmap.height.coerceAtLeast(1).toFloat()
        faces.map { face ->
            val box = face.boundingBox
            val cx = (box.exactCenterX() / w).coerceIn(0f, 1f)
            val cy = (box.exactCenterY() / h).coerceIn(0f, 1f)
            val fw = (box.width() / w).coerceIn(0.05f, 1f)
            val fh = (box.height() / h).coerceIn(0.05f, 1f)
            fun landmark(type: Int, fallbackX: Float, fallbackY: Float): Pair<Float, Float> {
                val pos = face.getLandmark(type)?.position ?: return fallbackX to fallbackY
                return (pos.x / w).coerceIn(0f, 1f) to (pos.y / h).coerceIn(0f, 1f)
            }
            val (lx, ly) = landmark(FaceLandmark.LEFT_EYE, cx - fw * 0.18f, cy - fh * 0.12f)
            val (rx, ry) = landmark(FaceLandmark.RIGHT_EYE, cx + fw * 0.18f, cy - fh * 0.12f)
            val (nx, ny) = landmark(FaceLandmark.NOSE_BASE, cx, cy + fh * 0.04f)
            val (mlx, mly) = landmark(FaceLandmark.MOUTH_LEFT, cx - fw * 0.16f, cy + fh * 0.22f)
            val (mrx, mry) = landmark(FaceLandmark.MOUTH_RIGHT, cx + fw * 0.16f, cy + fh * 0.22f)
            val (mbx, mby) = landmark(FaceLandmark.MOUTH_BOTTOM, cx, cy + fh * 0.28f)
            PhotoFaceLandmarks(
                faceCenterX = cx,
                faceCenterY = cy,
                faceWidth = fw,
                faceHeight = fh,
                leftEyeX = lx,
                leftEyeY = ly,
                rightEyeX = rx,
                rightEyeY = ry,
                noseX = nx,
                noseY = ny,
                mouthLeftX = mlx,
                mouthLeftY = mly,
                mouthRightX = mrx,
                mouthRightY = mry,
                mouthCenterX = (mlx + mrx) * 0.5f,
                mouthCenterY = (mly + mry) * 0.5f,
                chinX = mbx,
                chinY = (mby + fh * 0.16f).coerceIn(0f, 1f),
            )
        }
    } finally {
        detector.close()
    }
}

/**
 * 複数の顔設定に対して逆写像＋バイリニア補間による局所メッシュ変形を画素配列へ適用する。
 */
internal fun applyPhotoFaceLiquifyToPixels(
    pixels: IntArray,
    width: Int,
    height: Int,
    faces: List<PhotoFaceLiquifyEntry>,
): IntArray {
    if (width <= 0 || height <= 0 || faces.isEmpty() || faces.all { it.isIdentity }) return pixels
    val active = faces.filterNot { it.isIdentity }
    val out = IntArray(pixels.size)
    val wf = width.toFloat()
    val hf = height.toFloat()

    // 滑らかなC1減衰カーネル: (1 - t^2)^2 (0 <= t <= 1)
    fun falloff(distSq: Float, radiusSq: Float): Float {
        if (radiusSq <= 0f || distSq >= radiusSq) return 0f
        val u = 1f - distSq / radiusSq
        return u * u
    }

    for (y in 0 until height) {
        val yf = y.toFloat()
        for (x in 0 until width) {
            var sx = x.toFloat()
            var sy = yf
            for (face in active) {
                val lm = face.landmarks
                val fwPx = (lm.faceWidth * wf).coerceAtLeast(8f)
                val fhPx = (lm.faceHeight * hf).coerceAtLeast(8f)

                // 1. 目（左右対称または個別の放射状拡大・縮小）
                val leftEyeAmount = if (face.symmetricEyes) face.eyeSize else (face.eyeSize + face.leftEyeSize).coerceIn(-1f, 1f)
                val rightEyeAmount = if (face.symmetricEyes) face.eyeSize else (face.eyeSize + face.rightEyeSize).coerceIn(-1f, 1f)
                if (leftEyeAmount != 0f || rightEyeAmount != 0f) {
                    val eyeR = fwPx * 0.22f
                    val eyeRSq = eyeR * eyeR
                    for (eye in 0..1) {
                        val amount = if (eye == 0) leftEyeAmount else rightEyeAmount
                        if (amount == 0f) continue
                        val strength = amount * 0.38f
                        val ex = (if (eye == 0) lm.leftEyeX else lm.rightEyeX) * wf
                        val ey = (if (eye == 0) lm.leftEyeY else lm.rightEyeY) * hf
                        val dx = sx - ex
                        val dy = sy - ey
                        val w = falloff(dx * dx + dy * dy, eyeRSq)
                        if (w > 0f) {
                            val scale = 1f - strength * w
                            sx = ex + dx * scale
                            sy = ey + dy * scale
                        }
                    }
                }

                // 1b. 目の間隔（顔中心から左右への水平シフト）
                if (face.eyeDistance != 0f) {
                    val eyeR = fwPx * 0.22f
                    val eyeRSq = eyeR * eyeR
                    val shift = fwPx * 0.08f * face.eyeDistance
                    val faceCx = lm.faceCenterX * wf
                    for (eye in 0..1) {
                        val ex = (if (eye == 0) lm.leftEyeX else lm.rightEyeX) * wf
                        val ey = (if (eye == 0) lm.leftEyeY else lm.rightEyeY) * hf
                        val dir = if (ex < faceCx) -1f else 1f
                        val dx = sx - ex
                        val dy = sy - ey
                        val w = falloff(dx * dx + dy * dy, eyeRSq)
                        if (w > 0f) {
                            sx -= dir * shift * w
                        }
                    }
                }

                // 2. 顔幅（顔中心からの水平スケール）
                if (face.faceWidth != 0f) {
                    val cx = lm.faceCenterX * wf
                    val cy = lm.faceCenterY * hf
                    val rx = fwPx * 0.62f
                    val ry = fhPx * 0.56f
                    val dx = sx - cx
                    val dy = sy - cy
                    val normSq = (dx * dx) / (rx * rx) + (dy * dy) / (ry * ry)
                    val w = falloff(normSq, 1f)
                    if (w > 0f) {
                        sx -= dx * face.faceWidth * 0.22f * w
                    }
                }

                // 2b. 額の高さ（眉上・生え際付近の垂直シフト）
                if (face.foreheadHeight != 0f) {
                    val fx = lm.faceCenterX * wf
                    val eyeMidY = (lm.leftEyeY + lm.rightEyeY) * 0.5f * hf
                    val fy = (eyeMidY - fhPx * 0.26f).coerceIn(0f, hf)
                    val rx = fwPx * 0.44f
                    val ry = fhPx * 0.22f
                    val dx = sx - fx
                    val dy = sy - fy
                    val normSq = (dx * dx) / (rx * rx) + (dy * dy) / (ry * ry)
                    val w = falloff(normSq, 1f)
                    if (w > 0f) {
                        sy += fhPx * 0.11f * face.foreheadHeight * w
                    }
                }

                // 3. 顎・輪郭（下半分から顎先にかけて内側/外側へ寄せる）
                if (face.jawline != 0f) {
                    val jx = lm.chinX * wf
                    val jy = lm.chinY * hf
                    val rx = fwPx * 0.55f
                    val ry = fhPx * 0.34f
                    val dx = sx - jx
                    val dy = sy - jy
                    val normSq = (dx * dx) / (rx * rx) + (dy * dy) / (ry * ry)
                    val w = falloff(normSq, 1f)
                    if (w > 0f) {
                        sx -= dx * face.jawline * 0.24f * w
                        sy -= dy * face.jawline * 0.10f * w
                    }
                }

                // 3b. 顎の高さ（顎先の垂直伸縮）
                if (face.chinHeight != 0f) {
                    val jx = lm.chinX * wf
                    val jy = lm.chinY * hf
                    val rx = fwPx * 0.38f
                    val ry = fhPx * 0.22f
                    val dx = sx - jx
                    val dy = sy - jy
                    val normSq = (dx * dx) / (rx * rx) + (dy * dy) / (ry * ry)
                    val w = falloff(normSq, 1f)
                    if (w > 0f) {
                        sy -= fhPx * 0.09f * face.chinHeight * w
                    }
                }

                // 4. 鼻幅（小鼻周辺の水平スケール）
                if (face.noseWidth != 0f) {
                    val nx = lm.noseX * wf
                    val ny = lm.noseY * hf
                    val r = fwPx * 0.18f
                    val dx = sx - nx
                    val dy = sy - ny
                    val w = falloff(dx * dx + dy * dy, r * r)
                    if (w > 0f) {
                        sx -= dx * face.noseWidth * 0.28f * w
                    }
                }

                // 4b. 鼻の高さ（鼻先の垂直シフト）
                if (face.noseHeight != 0f) {
                    val nx = lm.noseX * wf
                    val ny = lm.noseY * hf
                    val rx = fwPx * 0.18f
                    val ry = fhPx * 0.16f
                    val dx = sx - nx
                    val dy = sy - ny
                    val normSq = (dx * dx) / (rx * rx) + (dy * dy) / (ry * ry)
                    val w = falloff(normSq, 1f)
                    if (w > 0f) {
                        sy += fhPx * 0.08f * face.noseHeight * w
                    }
                }

                // 5. 口幅（口中心からの水平スケール）
                if (face.mouthWidth != 0f) {
                    val mx = lm.mouthCenterX * wf
                    val my = lm.mouthCenterY * hf
                    val rx = fwPx * 0.28f
                    val ry = fhPx * 0.15f
                    val dx = sx - mx
                    val dy = sy - my
                    val normSq = (dx * dx) / (rx * rx) + (dy * dy) / (ry * ry)
                    val w = falloff(normSq, 1f)
                    if (w > 0f) {
                        sx -= dx * face.mouthWidth * 0.28f * w
                    }
                }

                // 5b. 口の高さ（口全体の垂直位置シフト）
                if (face.mouthHeight != 0f) {
                    val mx = lm.mouthCenterX * wf
                    val my = lm.mouthCenterY * hf
                    val rx = fwPx * 0.28f
                    val ry = fhPx * 0.16f
                    val dx = sx - mx
                    val dy = sy - my
                    val normSq = (dx * dx) / (rx * rx) + (dy * dy) / (ry * ry)
                    val w = falloff(normSq, 1f)
                    if (w > 0f) {
                        sy += fhPx * 0.07f * face.mouthHeight * w
                    }
                }

                // 5c. 上唇・下唇の厚み調整
                if (face.upperLip != 0f) {
                    val mx = lm.mouthCenterX * wf
                    val uy = lm.mouthCenterY * hf - fhPx * 0.025f
                    val rx = fwPx * 0.22f
                    val ry = fhPx * 0.08f
                    val dx = sx - mx
                    val dy = sy - uy
                    val normSq = (dx * dx) / (rx * rx) + (dy * dy) / (ry * ry)
                    val w = falloff(normSq, 1f)
                    if (w > 0f) {
                        sy -= dy * face.upperLip * 0.35f * w
                    }
                }
                if (face.lowerLip != 0f) {
                    val mx = lm.mouthCenterX * wf
                    val ly = lm.mouthCenterY * hf + fhPx * 0.025f
                    val rx = fwPx * 0.22f
                    val ry = fhPx * 0.08f
                    val dx = sx - mx
                    val dy = sy - ly
                    val normSq = (dx * dx) / (rx * rx) + (dy * dy) / (ry * ry)
                    val w = falloff(normSq, 1f)
                    if (w > 0f) {
                        sy -= dy * face.lowerLip * 0.35f * w
                    }
                }

                // 6. 笑顔（左右の口角を垂直方向に引き上げ・引き下げ）
                if (face.smile != 0f) {
                    val r = fwPx * 0.18f
                    val rSq = r * r
                    val shift = fhPx * 0.09f * face.smile
                    for (corner in 0..1) {
                        val cx = (if (corner == 0) lm.mouthLeftX else lm.mouthRightX) * wf
                        val cy = (if (corner == 0) lm.mouthLeftY else lm.mouthRightY) * hf
                        val dx = sx - cx
                        val dy = sy - cy
                        val w = falloff(dx * dx + dy * dy, rSq)
                        if (w > 0f) {
                            // 逆写像のため、出力を上へ持ち上げるときは参照元を下にずらす
                            sy += shift * w
                        }
                    }
                }
            }
            out[y * width + x] = sampleBilinearArgb(pixels, width, height, sx, sy)
        }
    }
    return out
}

private fun sampleBilinearArgb(pixels: IntArray, width: Int, height: Int, x: Float, y: Float): Int {
    val cx = x.coerceIn(0f, (width - 1).toFloat())
    val cy = y.coerceIn(0f, (height - 1).toFloat())
    val x0 = cx.toInt()
    val y0 = cy.toInt()
    val x1 = (x0 + 1).coerceAtMost(width - 1)
    val y1 = (y0 + 1).coerceAtMost(height - 1)
    val tx = cx - x0
    val ty = cy - y0
    val p00 = pixels[y0 * width + x0]
    val p10 = pixels[y0 * width + x1]
    val p01 = pixels[y1 * width + x0]
    val p11 = pixels[y1 * width + x1]

    fun mixChannel(shift: Int): Int {
        val c00 = (p00 ushr shift) and 0xFF
        val c10 = (p10 ushr shift) and 0xFF
        val c01 = (p01 ushr shift) and 0xFF
        val c11 = (p11 ushr shift) and 0xFF
        val top = c00 + (c10 - c00) * tx
        val bottom = c01 + (c11 - c01) * tx
        return (top + (bottom - top) * ty).roundToInt().coerceIn(0, 255)
    }

    return (mixChannel(24) shl 24) or (mixChannel(16) shl 16) or (mixChannel(8) shl 8) or mixChannel(0)
}

/** Bitmapへ顔Liquify変形を適用する。 */
internal fun applyPhotoFaceLiquify(bitmap: Bitmap, faces: List<PhotoFaceLiquifyEntry>) {
    if (faces.isEmpty() || faces.all { it.isIdentity }) return
    val width = bitmap.width
    val height = bitmap.height
    val pixels = IntArray(width * height)
    bitmap.getPixels(pixels, 0, width, 0, 0, width, height)
    val warped = applyPhotoFaceLiquifyToPixels(pixels, width, height, faces)
    bitmap.setPixels(warped, 0, width, 0, 0, width, height)
}

/**
 * Photoshop Face（Liquify顔カテゴリ）相当の調整シート。
 */
@Composable
internal fun PhotoFaceLiquifySheet(
    source: Bitmap,
    initial: List<PhotoFaceLiquifyEntry>,
    onChange: (List<PhotoFaceLiquifyEntry>) -> Unit,
    onCancel: () -> Unit,
    onApply: () -> Unit,
    detector: suspend (Bitmap) -> List<PhotoFaceLandmarks> = ::detectPhotoFaces,
) {
    val scope = rememberCoroutineScope()
    var entries by remember { mutableStateOf(initial) }
    var selectedId by remember { mutableStateOf(initial.firstOrNull()?.id) }
    var detecting by remember { mutableStateOf(initial.isEmpty()) }
    var message by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(source, initial.isEmpty()) {
        if (entries.isEmpty()) {
            detecting = true
            message = null
            try {
                val detected = detector(source)
                if (detected.isNotEmpty()) {
                    val created = detected.mapIndexed { index, lm ->
                        PhotoFaceLiquifyEntry(label = "顔 ${index + 1}", landmarks = lm)
                    }
                    entries = created
                    selectedId = created.first().id
                    onChange(created)
                } else {
                    message = "顔が見つかりませんでした"
                }
            } catch (_: Exception) {
                message = "顔を検出できませんでした"
            } finally {
                detecting = false
            }
        }
    }

    val selected = entries.firstOrNull { it.id == selectedId } ?: entries.firstOrNull()
    fun updateSelected(transform: (PhotoFaceLiquifyEntry) -> PhotoFaceLiquifyEntry) {
        val current = selected ?: return
        val next = entries.map { if (it.id == current.id) transform(it) else it }
        entries = next
        onChange(next)
    }

    EditorToolSheet(onDismissRequest = onCancel) {
        Column(
            Modifier.fillMaxWidth().heightIn(max = 520.dp).padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            EditorPanelTitle("顔（Liquify）")
            if (detecting) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
                    Text("顔を検出しています", fontSize = 12.sp)
                }
            } else {
                Column(
                    Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    if (entries.isNotEmpty()) {
                        Row(
                            Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            entries.forEach { entry ->
                                FilterChip(
                                    selected = entry.id == selected?.id,
                                    onClick = { selectedId = entry.id },
                                    label = { Text(entry.label) },
                                    modifier = Modifier.testTag("photo-face-chip-${entry.label}"),
                                )
                            }
                        }
                    } else {
                        message?.let { Text(it, fontSize = 12.sp) }
                        TextButton(
                            onClick = {
                                scope.launch {
                                    val manual = PhotoFaceLiquifyEntry(label = "顔 1", landmarks = PhotoFaceLandmarks.centered())
                                    entries = listOf(manual)
                                    selectedId = manual.id
                                    message = null
                                    onChange(entries)
                                }
                            },
                            modifier = Modifier.testTag("photo-face-manual-add"),
                        ) { Text("手動で顔を配置") }
                    }
                    selected?.let { entry ->
                        FaceSectionHeader("目")
                        Row(
                            Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text("左右対称", fontSize = 13.sp)
                            Switch(
                                checked = entry.symmetricEyes,
                                onCheckedChange = { sym ->
                                    updateSelected { e ->
                                        if (sym) {
                                            val avg = ((e.leftEyeSize + e.rightEyeSize) * 0.5f).coerceIn(-1f, 1f)
                                            e.copy(symmetricEyes = true, eyeSize = avg, leftEyeSize = 0f, rightEyeSize = 0f)
                                        } else {
                                            e.copy(symmetricEyes = false, leftEyeSize = e.eyeSize, rightEyeSize = e.eyeSize, eyeSize = 0f)
                                        }
                                    }
                                },
                                modifier = Modifier.testTag("photo-face-eye-symmetric"),
                            )
                        }
                        if (entry.symmetricEyes) {
                            FaceMetricControl("目の大きさ", entry.eyeSize, "photo-face-eye") { v ->
                                updateSelected { e -> e.copy(eyeSize = v) }
                            }
                        } else {
                            FaceMetricControl("左目", entry.leftEyeSize, "photo-face-left-eye") { v ->
                                updateSelected { e -> e.copy(leftEyeSize = v) }
                            }
                            FaceMetricControl("右目", entry.rightEyeSize, "photo-face-right-eye") { v ->
                                updateSelected { e -> e.copy(rightEyeSize = v) }
                            }
                        }
                        FaceMetricControl("目の間隔", entry.eyeDistance, "photo-face-eye-distance") { v ->
                            updateSelected { e -> e.copy(eyeDistance = v) }
                        }

                        FaceSectionHeader("輪郭・額・顎")
                        FaceMetricControl("顔幅", entry.faceWidth, "photo-face-width") { v ->
                            updateSelected { e -> e.copy(faceWidth = v) }
                        }
                        FaceMetricControl("額の高さ", entry.foreheadHeight, "photo-face-forehead") { v ->
                            updateSelected { e -> e.copy(foreheadHeight = v) }
                        }
                        FaceMetricControl("顎の輪郭", entry.jawline, "photo-face-jaw") { v ->
                            updateSelected { e -> e.copy(jawline = v) }
                        }
                        FaceMetricControl("顎の高さ", entry.chinHeight, "photo-face-chin") { v ->
                            updateSelected { e -> e.copy(chinHeight = v) }
                        }

                        FaceSectionHeader("鼻")
                        FaceMetricControl("鼻幅", entry.noseWidth, "photo-face-nose") { v ->
                            updateSelected { e -> e.copy(noseWidth = v) }
                        }
                        FaceMetricControl("鼻の高さ", entry.noseHeight, "photo-face-nose-height") { v ->
                            updateSelected { e -> e.copy(noseHeight = v) }
                        }

                        FaceSectionHeader("口")
                        FaceMetricControl("口幅", entry.mouthWidth, "photo-face-mouth") { v ->
                            updateSelected { e -> e.copy(mouthWidth = v) }
                        }
                        FaceMetricControl("口の高さ", entry.mouthHeight, "photo-face-mouth-height") { v ->
                            updateSelected { e -> e.copy(mouthHeight = v) }
                        }
                        FaceMetricControl("上唇", entry.upperLip, "photo-face-upper-lip") { v ->
                            updateSelected { e -> e.copy(upperLip = v) }
                        }
                        FaceMetricControl("下唇", entry.lowerLip, "photo-face-lower-lip") { v ->
                            updateSelected { e -> e.copy(lowerLip = v) }
                        }
                        FaceMetricControl("笑顔", entry.smile, "photo-face-smile") { v ->
                            updateSelected { e -> e.copy(smile = v) }
                        }

                        TextButton(
                            onClick = {
                                updateSelected {
                                    it.copy(
                                        faceWidth = 0f,
                                        eyeSize = 0f,
                                        noseWidth = 0f,
                                        mouthWidth = 0f,
                                        smile = 0f,
                                        jawline = 0f,
                                        eyeDistance = 0f,
                                        leftEyeSize = 0f,
                                        rightEyeSize = 0f,
                                        foreheadHeight = 0f,
                                        chinHeight = 0f,
                                        upperLip = 0f,
                                        lowerLip = 0f,
                                        mouthHeight = 0f,
                                        noseHeight = 0f,
                                        symmetricEyes = true,
                                    )
                                }
                            },
                            modifier = Modifier.testTag("photo-face-reset"),
                        ) { Text("リセット") }
                    }
                }
            }
            EditorPanelActions(onCancel, onApply, "photo-face-apply", cancelTag = "photo-face-cancel")
        }
    }
}

@Composable
private fun FaceSectionHeader(title: String) {
    Text(
        title,
        fontSize = 12.sp,
        fontWeight = FontWeight.SemiBold,
        color = Color(0xFF9FB4D6),
        modifier = Modifier.padding(top = 6.dp, bottom = 2.dp),
    )
}

@Composable
private fun FaceMetricControl(
    label: String,
    value: Float,
    tag: String,
    onChange: (Float) -> Unit,
) {
    val pct = (value * 100).roundToInt()
    val formatted = if (pct > 0) "+$pct" else "$pct"
    Column {
        Row(
            Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(label, fontSize = 13.sp)
            Box(
                Modifier
                    .clip(RoundedCornerShape(6.dp))
                    .background(if (pct != 0) Color(0xFF284166) else Color(0xFF1F242D))
                    .padding(horizontal = 8.dp, vertical = 2.dp),
            ) {
                Text(
                    formatted,
                    style = TextStyle(fontFeatureSettings = "tnum"),
                    color = if (pct != 0) Color(0xFFD1DFFF) else Color(0xFF8B929E),
                    fontSize = 12.sp,
                )
            }
        }
        Slider(
            value = value,
            onValueChange = onChange,
            valueRange = -1f..1f,
            modifier = Modifier.fillMaxWidth().testTag(tag).semantics { contentDescription = label },
        )
    }
}
