package jp.essential.app.feature.fastedit

import android.content.Context
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.exifinterface.media.ExifInterface
import jp.essential.app.feature.files.ReferencedFile
import jp.essential.app.feature.files.ReferencedMediaType
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt

internal data class PhotoInfo(
    val fileName: String,
    val mimeType: String,
    val sizeBytes: Long,
    val widthPixels: Int,
    val heightPixels: Int,
    val captureDate: String?,
    val camera: String?,
    val lens: String?,
    val focalLength: String?,
    val exposureTime: String?,
    val aperture: String?,
    val iso: String?,
    val location: String?,
    val metadata: PhotoMetadata?,
)

internal object PhotoInfoReader {
    suspend fun read(context: Context, file: ReferencedFile, widthPixels: Int, heightPixels: Int): PhotoInfo = withContext(Dispatchers.IO) {
        require(file.type == ReferencedMediaType.Image)
        val exif = runCatching {
            context.contentResolver.openInputStream(file.uri)?.use { input -> ExifInterface(input) }
        }.getOrNull()
        val pngPacket = if (file.mimeType.equals("image/png", ignoreCase = true)) runCatching {
            context.contentResolver.openInputStream(file.uri)?.use(PhotoMetadataXmp::readPngPacket)
        }.getOrNull()
        else null
        val packet = pngPacket ?: exif?.getAttribute(ExifInterface.TAG_XMP) ?: runCatching {
            context.contentResolver.openInputStream(file.uri)?.use(PhotoMetadataXmp::readPngPacket)
        }.getOrNull()
        fun attribute(vararg tags: String): String? = tags.asSequence()
            .mapNotNull { tag -> exif?.getAttribute(tag)?.trim()?.takeIf(String::isNotEmpty) }
            .firstOrNull()
        val make = attribute(ExifInterface.TAG_MAKE)
        val model = attribute(ExifInterface.TAG_MODEL)
        val camera = listOfNotNull(make, model?.takeUnless { it.equals(make, ignoreCase = true) })
            .joinToString(" ").takeIf(String::isNotEmpty)
        val exifCoordinates = FloatArray(2).takeIf { values -> exif?.getLatLong(values) == true }
        val coordinates = exifCoordinates?.let { values ->
            formatPhotoCoordinates(values[0].toDouble(), values[1].toDouble())
        }
        PhotoInfo(
            fileName = file.name,
            mimeType = file.mimeType,
            sizeBytes = file.sizeBytes,
            widthPixels = widthPixels,
            heightPixels = heightPixels,
            captureDate = attribute(ExifInterface.TAG_DATETIME_ORIGINAL, ExifInterface.TAG_DATETIME_DIGITIZED, ExifInterface.TAG_DATETIME)
                ?.replaceFirst(Regex("^(\\d{4}):(\\d{2}):(\\d{2})"), "$1-$2-$3"),
            camera = camera,
            lens = attribute(ExifInterface.TAG_LENS_MODEL),
            focalLength = attribute(ExifInterface.TAG_FOCAL_LENGTH)?.let(::formatFocalLength),
            exposureTime = attribute(ExifInterface.TAG_EXPOSURE_TIME)?.let(::formatExposureTime),
            aperture = attribute(ExifInterface.TAG_F_NUMBER)?.let(::formatAperture),
            iso = attribute(ExifInterface.TAG_PHOTOGRAPHIC_SENSITIVITY, ExifInterface.TAG_ISO_SPEED_RATINGS)
                ?.substringBefore(',')?.trim()?.let { "ISO $it" },
            location = coordinates,
            metadata = PhotoMetadataXmp.fromXmpOrFallback(packet, PhotoMetadata(
                caption = attribute(ExifInterface.TAG_IMAGE_DESCRIPTION, ExifInterface.TAG_USER_COMMENT).orEmpty().take(2048),
                copyright = attribute(ExifInterface.TAG_COPYRIGHT).orEmpty().take(256),
                keywords = photoInfoKeywords(attribute("XPKeywords")),
                latitude = exifCoordinates?.get(0)?.toDouble()?.takeIf { it.isFinite() && it in -90.0..90.0 },
                longitude = exifCoordinates?.get(1)?.toDouble()?.takeIf { it.isFinite() && it in -180.0..180.0 },
            )),
        )
    }

    private fun parseExifNumber(value: String): Double? {
        val parts = value.trim().split('/')
        val numerator = parts.firstOrNull()?.toDoubleOrNull() ?: return null
        val denominator = parts.getOrNull(1)?.toDoubleOrNull() ?: 1.0
        return (numerator / denominator).takeIf { it.isFinite() && it > 0.0 }
    }

    private fun formatFocalLength(value: String): String? = parseExifNumber(value)?.let { number ->
        "${String.format(Locale.ROOT, if (abs(number - number.roundToInt()) < .05) "%.0f" else "%.1f", number)} mm"
    }

    private fun formatExposureTime(value: String): String? = parseExifNumber(value)?.let { seconds ->
        val reciprocal = 1.0 / seconds
        when {
            seconds < 1.0 && abs(reciprocal - reciprocal.roundToInt()) < .05 -> "1/${reciprocal.roundToInt()} 秒"
            seconds < 1.0 -> String.format(Locale.ROOT, "%.3f 秒", seconds)
            abs(seconds - seconds.roundToInt()) < .05 -> "${seconds.roundToInt()} 秒"
            else -> String.format(Locale.ROOT, "%.1f 秒", seconds)
        }
    }

    private fun formatAperture(value: String): String? = parseExifNumber(value)?.let { number ->
        "f/${String.format(Locale.ROOT, if (abs(number - number.roundToInt()) < .05) "%.0f" else "%.1f", number)}"
    }
}

private fun photoInfoKeywords(value: String?): List<String> {
    if (value.isNullOrBlank()) return emptyList()
    val result = mutableListOf<String>()
    var remaining = 4096
    value.split(';', '\u0000').asSequence().map(String::trim).filter(String::isNotEmpty).distinct().take(64).forEach { word ->
        if (remaining > 0) {
            val keyword = word.take(minOf(128, remaining))
            if (keyword.isNotEmpty()) {
                result += keyword
                remaining -= keyword.length
            }
        }
    }
    return result
}

/** 撮影地・緯度・経度入力の検証結果。 */
internal data class PhotoLocationValidation(
    val locationName: String,
    val latitude: Double?,
    val longitude: Double?,
    val isLatitudeValid: Boolean,
    val isLongitudeValid: Boolean,
) {
    val isValid: Boolean get() = isLatitudeValid && isLongitudeValid
}

/** 緯度文字列（-90..90）をパースする。範囲外・不正値・空文字は null を返す。 */
internal fun parsePhotoLatitude(input: String): Double? {
    val cleaned = input.trim().removeSuffix("°").trim()
    if (cleaned.isEmpty()) return null
    val value = cleaned.toDoubleOrNull() ?: return null
    return value.takeIf { it.isFinite() && it in -90.0..90.0 }
}

/** 経度文字列（-180..180）をパースする。範囲外・不正値・空文字は null を返す。 */
internal fun parsePhotoLongitude(input: String): Double? {
    val cleaned = input.trim().removeSuffix("°").trim()
    if (cleaned.isEmpty()) return null
    val value = cleaned.toDoubleOrNull() ?: return null
    return value.takeIf { it.isFinite() && it in -180.0..180.0 }
}

/** 単一の座標値を小数表示用にフォーマットする。 */
internal fun formatPhotoCoordinate(value: Double, decimals: Int = 5): String {
    if (!value.isFinite()) return ""
    val clamped = decimals.coerceIn(1, 8)
    return String.format(Locale.ROOT, "%.${clamped}f", value)
}

/** 緯度・経度のペアを表示用文字列にフォーマットする。いずれかが null または範囲外の場合は null。 */
internal fun formatPhotoCoordinates(latitude: Double?, longitude: Double?, decimals: Int = 5): String? {
    val lat = latitude?.takeIf { it.isFinite() && it in -90.0..90.0 } ?: return null
    val lon = longitude?.takeIf { it.isFinite() && it in -180.0..180.0 } ?: return null
    return "${formatPhotoCoordinate(lat, decimals)}°, ${formatPhotoCoordinate(lon, decimals)}°"
}

/** 撮影地名・緯度・経度の入力文字列をまとめて検証・正規化する。 */
internal fun validatePhotoLocationInputs(
    locationName: String,
    latitudeInput: String,
    longitudeInput: String,
): PhotoLocationValidation {
    val normalizedName = locationName.trim().take(256)
    val latBlank = latitudeInput.isBlank()
    val lonBlank = longitudeInput.isBlank()
    val parsedLat = if (latBlank) null else parsePhotoLatitude(latitudeInput)
    val parsedLon = if (lonBlank) null else parsePhotoLongitude(longitudeInput)
    return PhotoLocationValidation(
        locationName = normalizedName,
        latitude = parsedLat,
        longitude = parsedLon,
        isLatitudeValid = latBlank || parsedLat != null,
        isLongitudeValid = lonBlank || parsedLon != null,
    )
}

@Composable
internal fun PhotoInfoSheet(
    file: ReferencedFile,
    widthPixels: Int,
    heightPixels: Int,
    document: PhotoDocument,
    onDocumentChange: (PhotoDocument) -> Unit,
    onDismissRequest: () -> Unit,
    onLocationChange: (locationName: String, latitude: Double?, longitude: Double?) -> Unit = { _, _, _ -> },
) {
    val context = LocalContext.current
    var info by remember(file.uri, widthPixels, heightPixels) { mutableStateOf<PhotoInfo?>(null) }
    var draftDocument by remember(file.uri, document) { mutableStateOf(document) }
    var draftMetadata by remember(file.uri, document.metadata) { mutableStateOf(document.metadata) }
    var metadataChanged by remember(file.uri, document) { mutableStateOf(false) }
    var locationInitialized by remember(file.uri, document.metadata) {
        mutableStateOf(
            document.metadata?.let {
                it.locationName.isNotBlank() || it.latitude != null || it.longitude != null
            } ?: false,
        )
    }
    var locationNameText by remember(file.uri, document.metadata) {
        mutableStateOf(document.metadata?.locationName.orEmpty())
    }
    var latitudeText by remember(file.uri, document.metadata) {
        mutableStateOf(document.metadata?.latitude?.let { formatPhotoCoordinate(it) }.orEmpty())
    }
    var longitudeText by remember(file.uri, document.metadata) {
        mutableStateOf(document.metadata?.longitude?.let { formatPhotoCoordinate(it) }.orEmpty())
    }
    var locationChanged by remember(file.uri, document.metadata) { mutableStateOf(false) }

    LaunchedEffect(file.uri, widthPixels, heightPixels) {
        val readInfo = PhotoInfoReader.read(context.applicationContext, file, widthPixels, heightPixels)
        info = readInfo
        if (!locationInitialized && !locationChanged) {
            val loadedMeta = readInfo.metadata
            if (loadedMeta != null) {
                locationNameText = loadedMeta.locationName
                latitudeText = loadedMeta.latitude?.let { formatPhotoCoordinate(it) }.orEmpty()
                longitudeText = loadedMeta.longitude?.let { formatPhotoCoordinate(it) }.orEmpty()
            }
            locationInitialized = true
        }
    }
    val locationValidation = validatePhotoLocationInputs(locationNameText, latitudeText, longitudeText)
    EditorToolSheet(onDismissRequest) {
        Column(
            Modifier.fillMaxWidth().heightIn(max = 560.dp).padding(horizontal = 24.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            EditorPanelTitle("写真情報")
            val loaded = info
            if (loaded == null) {
                CircularProgressIndicator(Modifier.align(Alignment.CenterHorizontally).testTag("photo-info-loading"))
            } else {
                Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    PhotoReviewControls(draftDocument) { draftDocument = it }
                    val metadata = draftMetadata ?: loaded.metadata ?: PhotoMetadata()
                    OutlinedTextField(metadata.title, { value ->
                        draftMetadata = metadata.copy(title = value.take(256)); metadataChanged = true
                    }, label = { Text("タイトル") }, singleLine = true, modifier = Modifier.fillMaxWidth().testTag("photo-metadata-title"))
                    OutlinedTextField(metadata.caption, { value ->
                        draftMetadata = metadata.copy(caption = value.take(2048)); metadataChanged = true
                    }, label = { Text("キャプション") }, minLines = 2, maxLines = 4, modifier = Modifier.fillMaxWidth().testTag("photo-metadata-caption"))
                    OutlinedTextField(metadata.copyright, { value ->
                        draftMetadata = metadata.copy(copyright = value.take(256)); metadataChanged = true
                    }, label = { Text("著作権") }, singleLine = true, modifier = Modifier.fillMaxWidth().testTag("photo-metadata-copyright"))
                    OutlinedTextField(metadata.keywords.joinToString("\n"), { value ->
                        draftMetadata = metadata.copy(keywords = parsePhotoKeywords(value)); metadataChanged = true
                    }, label = { Text("キーワード") }, minLines = 2, maxLines = 4, modifier = Modifier.fillMaxWidth().testTag("photo-metadata-keywords"))
                    OutlinedTextField(
                        value = locationNameText,
                        onValueChange = { value ->
                            locationNameText = value.take(256)
                            locationChanged = true
                            metadataChanged = true
                        },
                        label = { Text("撮影地") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth().testTag("photo-metadata-location-name"),
                    )
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedTextField(
                            value = latitudeText,
                            onValueChange = { value ->
                                latitudeText = value.take(32)
                                locationChanged = true
                                metadataChanged = true
                            },
                            label = { Text("緯度 (-90..90)") },
                            isError = !locationValidation.isLatitudeValid,
                            singleLine = true,
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                            modifier = Modifier.weight(1f).testTag("photo-metadata-latitude"),
                        )
                        OutlinedTextField(
                            value = longitudeText,
                            onValueChange = { value ->
                                longitudeText = value.take(32)
                                locationChanged = true
                                metadataChanged = true
                            },
                            label = { Text("経度 (-180..180)") },
                            isError = !locationValidation.isLongitudeValid,
                            singleLine = true,
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                            modifier = Modifier.weight(1f).testTag("photo-metadata-longitude"),
                        )
                    }
                    if (locationNameText.isNotEmpty() || latitudeText.isNotEmpty() || longitudeText.isNotEmpty()) {
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                            TextButton(
                                onClick = {
                                    locationNameText = ""
                                    latitudeText = ""
                                    longitudeText = ""
                                    locationChanged = true
                                    metadataChanged = true
                                },
                                modifier = Modifier.testTag("photo-metadata-location-clear"),
                            ) {
                                Text("位置をクリア")
                            }
                        }
                    }
                    PhotoInfoRow("ファイル", loaded.fileName, "photo-info-file")
                    if (loaded.mimeType.isNotBlank()) PhotoInfoRow("形式", loaded.mimeType, "photo-info-format")
                    if (loaded.widthPixels > 0 && loaded.heightPixels > 0) {
                        PhotoInfoRow("寸法", "${loaded.widthPixels} × ${loaded.heightPixels} px", "photo-info-dimensions")
                    }
                    if (loaded.sizeBytes > 0L) PhotoInfoRow("サイズ", formatPhotoInfoSize(loaded.sizeBytes), "photo-info-size")
                    loaded.captureDate?.let { PhotoInfoRow("撮影日時", it, "photo-info-date") }
                    loaded.camera?.let { PhotoInfoRow("カメラ", it, "photo-info-camera") }
                    loaded.lens?.let { PhotoInfoRow("レンズ", it, "photo-info-lens") }
                    loaded.focalLength?.let { PhotoInfoRow("焦点距離", it, "photo-info-focal-length") }
                    loaded.exposureTime?.let { PhotoInfoRow("露出", it, "photo-info-exposure") }
                    loaded.aperture?.let { PhotoInfoRow("絞り", it, "photo-info-aperture") }
                    loaded.iso?.let { PhotoInfoRow("感度", it, "photo-info-iso") }
                    val displayLocation = formatPhotoCoordinates(locationValidation.latitude, locationValidation.longitude)
                        ?: loaded.location
                    displayLocation?.let { PhotoInfoRow("位置", it, "photo-info-location") }
                }
            }
            HorizontalDivider(color = Color.White.copy(alpha = .14f))
            Row(Modifier.align(Alignment.End), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                TextButton(onClick = onDismissRequest, modifier = Modifier.testTag("photo-info-cancel")) {
                    Text("キャンセル")
                }
                TextButton(
                    onClick = {
                        val baseMetadata = if (metadataChanged) (draftMetadata ?: loaded?.metadata ?: PhotoMetadata()) else document.metadata
                        val finalMetadata = if (locationChanged || metadataChanged) {
                            (baseMetadata ?: PhotoMetadata()).copy(
                                locationName = locationValidation.locationName,
                                latitude = locationValidation.latitude,
                                longitude = locationValidation.longitude,
                            )
                        } else {
                            document.metadata
                        }
                        if (locationChanged) {
                            onLocationChange(
                                locationValidation.locationName,
                                locationValidation.latitude,
                                locationValidation.longitude,
                            )
                        }
                        onDocumentChange(draftDocument.copy(metadata = finalMetadata))
                        onDismissRequest()
                    },
                    enabled = locationValidation.isValid,
                    modifier = Modifier.testTag("photo-info-apply"),
                ) {
                    Text("適用")
                }
            }
        }
    }
}

@Composable
private fun PhotoReviewControls(document:PhotoDocument,onDocumentChange:(PhotoDocument)->Unit) {
    Column(verticalArrangement=Arrangement.spacedBy(6.dp)) {
        Text("評価",color=Color.LightGray,fontSize=13.sp)
        Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.SpaceBetween,verticalAlignment=Alignment.CenterVertically) {
            (0..5).forEach { rating ->
                FilterChip(selected=document.rating==rating,onClick={onDocumentChange(document.copy(rating=rating))},
                    label={Text(if(rating==0)"0" else "★".repeat(rating))},modifier=Modifier.semantics {
                        contentDescription=if(rating==0)"評価なし" else "評価を${rating}に設定"
                        stateDescription=if(document.rating==rating)"選択中" else "未選択"
                    }.testTag("photo-rating-$rating"))
            }
        }
        Text("フラグ",color=Color.LightGray,fontSize=13.sp)
        Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(8.dp),verticalAlignment=Alignment.CenterVertically) {
            listOf(PhotoReviewFlag.Picked to "採用",PhotoReviewFlag.Unflagged to "未設定",PhotoReviewFlag.Rejected to "不採用").forEach { (flag,label) ->
                FilterChip(selected=document.reviewFlag==flag,onClick={onDocumentChange(document.copy(reviewFlag=flag))},
                    label={Text(label)},modifier=Modifier.testTag("photo-flag-${flag.name.lowercase(Locale.ROOT)}"))
            }
        }
    }
}

@Composable
private fun PhotoInfoRow(label: String, value: String, tag: String) {
    Row(Modifier.fillMaxWidth().padding(vertical = 3.dp), verticalAlignment = Alignment.Top) {
        Text(label, Modifier.weight(.34f), color = Color.LightGray, fontSize = 13.sp)
        Text(value, Modifier.weight(.66f).testTag(tag), color = Color.White, fontSize = 14.sp, textAlign = TextAlign.Start)
    }
}

private fun formatPhotoInfoSize(sizeBytes: Long): String = when {
    sizeBytes >= 1_000_000L -> String.format(Locale.ROOT, "%.2f MB", sizeBytes / 1_000_000.0)
    sizeBytes >= 1_000L -> String.format(Locale.ROOT, "%.1f KB", sizeBytes / 1_000.0)
    else -> "$sizeBytes B"
}

private fun parsePhotoKeywords(value: String): List<String> {
    val keywords = mutableListOf<String>()
    var remaining = 4096
    value.lineSequence().map(String::trim).filter(String::isNotEmpty).forEach { line ->
        if (keywords.size >= 64 || remaining <= 0) return@forEach
        val keyword = line.take(minOf(128, remaining))
        if (keyword !in keywords) {
            keywords += keyword
            remaining -= keyword.length
        }
    }
    return keywords
}
