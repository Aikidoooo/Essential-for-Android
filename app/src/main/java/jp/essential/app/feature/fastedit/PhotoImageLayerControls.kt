package jp.essential.app.feature.fastedit

import android.graphics.Bitmap
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import jp.essential.app.feature.files.ReferencedFile
import jp.essential.app.feature.files.ReferencedMediaType
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.UUID
import kotlin.math.roundToInt

internal class PhotoLayerSelection(initial: String?) {
    var key by mutableStateOf(initial)
    var multiple by mutableStateOf(false)
    var keys by mutableStateOf(emptySet<String>())
    var collapsed by mutableStateOf(emptySet<String>())
}

private enum class PhotoLayerDetailTab { Content, Mask, Effects }

private enum class PhotoLayerAssetCreator { Shape, Gradient }

/** アプリ内でレイヤー（マスク・スタイル・グループ階層を含む）を保持し、別項目へ貼り付けるクリップボード。 */
internal object PhotoLayerClipboard {
    private data class CopiedNode(
        val layer: PhotoLayer,
        val mask: PhotoLayerMask?,
        val effect: PhotoLayerEffectStyle?,
        val children: List<CopiedNode>,
    )

    private var copiedNode: CopiedNode? by mutableStateOf(null)

    val hasContent: Boolean get() = copiedNode != null

    /** 指定レイヤー（グループの場合は配下を含む）をクリップボードへコピーする。 */
    fun copy(document: PhotoDocument, layer: PhotoLayer) {
        copiedNode = capture(document, layer)
    }

    private fun capture(document: PhotoDocument, layer: PhotoLayer): CopiedNode {
        val children = if (layer is PhotoLayer.Group) {
            document.childrenOf(layer.key).map { capture(document, it) }
        } else {
            emptyList()
        }
        return CopiedNode(
            layer = layer,
            mask = document.layerMasks[layer.key],
            effect = document.layerEffects[layer.key],
            children = children,
        )
    }

    /** 保持中のレイヤーを新しいIDで対象ドキュメントへ貼り付け、追加されたドキュメントと先頭キーを返す。 */
    fun pasteInto(document: PhotoDocument): Pair<PhotoDocument, String?> {
        val root = copiedNode ?: return document to null
        var current = document
        val pastedKey = insertNode(current, root, parentKey = null).also { (updated, _) ->
            current = updated
        }.second
        return current to pastedKey
    }

    private fun insertNode(
        document: PhotoDocument,
        node: CopiedNode,
        parentKey: String?,
    ): Pair<PhotoDocument, String?> {
        val newId = UUID.randomUUID().toString()
        var next = document
        val newKey: String? = when (val src = node.layer) {
            is PhotoLayer.Image -> {
                if (next.imageLayers.size >= 8) null
                else {
                    val created = src.value.copy(id = newId)
                    next = next.appendImage(created)
                    "image:$newId"
                }
            }
            is PhotoLayer.Adjustment -> {
                if (next.adjustmentLayers.size >= 16) null
                else {
                    val created = src.value.copy(id = newId)
                    next = next.appendAdjustment(created)
                    "adjustment:$newId"
                }
            }
            is PhotoLayer.Text -> {
                if (next.texts.size >= 1000) null
                else {
                    val created = src.value.copy(id = newId)
                    next = next.appendText(created)
                    "text:$newId"
                }
            }
            is PhotoLayer.Stroke -> {
                if (next.strokes.size >= 10000) null
                else {
                    val created = src.value.copy(id = newId)
                    next = next.appendStroke(created)
                    "stroke:$newId"
                }
            }
            is PhotoLayer.Group -> {
                if (next.groups.size >= 64) null
                else {
                    val created = src.value.copy(id = newId)
                    val groupKey = "group:$newId"
                    val order = next.layers().map { it.key } + groupKey
                    next = next.copy(groups = next.groups + created, layerOrder = order)
                    for (child in node.children) {
                        next = insertNode(next, child, parentKey = groupKey).first
                    }
                    groupKey
                }
            }
        }
        if (newKey == null) return document to null
        if (parentKey != null) {
            next = next.copy(parentGroups = next.parentGroups + (newKey to parentKey))
        }
        node.mask?.let { next = next.copy(layerMasks = next.layerMasks + (newKey to it)) }
        node.effect?.let { next = next.copy(layerEffects = next.layerEffects + (newKey to it)) }
        return next to newKey
    }
}

/** 画像・文字・描画の共通操作を同じパネルと位置にまとめる。 */
@Composable
internal fun PhotoLayerControls(
    document: PhotoDocument,
    selection: PhotoLayerSelection,
    onChange: (PhotoDocument) -> Unit,
    onImport: () -> Unit,
    header: Boolean = false,
    canvasAspect: Float = 1f,
    onBrushEdit: ((PhotoLayer) -> Unit)? = null,
    onColorPick: ((PhotoLayer) -> Unit)? = null,
    onTransform: ((PhotoImageLayer) -> Unit)? = null,
    onPolygonEdit: ((PhotoLayer) -> Unit)? = null,
    onMaskFrameEdit: ((PhotoLayer) -> Unit)? = null,
    onMaskSetEdit: ((PhotoLayer) -> Unit)? = null,
    maskSource: Bitmap? = null,
    onAutoWhiteBalance: ((PhotoAdjustmentLayer) -> Unit)? = null,
    onWhiteBalanceAsShot: (() -> Unit)? = null,
    whiteBalanceEnabled: Boolean = true,
    onWhiteBalanceSample: ((PhotoAdjustmentLayer) -> Unit)? = null,
    whiteBalanceSampleEnabled: Boolean = true,
    onTextTransform: ((PhotoText) -> Unit)? = null,
    onStrokeTransform: ((PhotoStroke) -> Unit)? = null,
    onGroupTransform: ((PhotoLayerGroup) -> Unit)? = null,
    onLoadImageAlpha: ((PhotoLayer.Image, PhotoSelectionMergeMode) -> Unit)? = null,
    imageAlphaEnabled: Boolean = true,
    imageAlphaLoading: Boolean = false,
    onPhotoPickerLaunch: (() -> Unit)? = null,
    onMergeDown: ((PhotoLayer) -> Unit)? = null,
    onMergeVisible: (() -> Unit)? = null,
    onRasterizeLayer: ((PhotoLayer) -> Unit)? = null,
    layerOperationBusy: Boolean = false,
    onPickCustomColor: ((Int, (Int) -> Unit) -> Unit)? = null,
) {
    val context = LocalContext.current.applicationContext
    val scope = rememberCoroutineScope()
    val latestDocument = rememberUpdatedState(document)
    val latestOnChange = rememberUpdatedState(onChange)
    var photoImportBusy by remember { mutableStateOf(false) }
    var photoImportError by remember { mutableStateOf(false) }
    var addImageMenuExpanded by remember { mutableStateOf(false) }
    var assetCreator by remember { mutableStateOf<PhotoLayerAssetCreator?>(null) }
    val fontLibrary = remember(context) { FilmFontLibraryStore(context) }
    var customFonts by remember { mutableStateOf<List<FilmFontEntry>>(emptyList()) }
    var fontQuery by remember { mutableStateOf("") }
    var fontImportError by remember { mutableStateOf(false) }
    LaunchedEffect(fontLibrary) {
        customFonts = runCatching { fontLibrary.entries() }.getOrDefault(emptyList())
    }
    val photoPicker = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri != null && !photoImportBusy) scope.launch {
            photoImportBusy = true
            photoImportError = false
            try {
                retainPickedPhotoReadAccess(context, uri)
                val next = appendPickedPhotoLayer(context, latestDocument.value, uri)
                latestOnChange.value(next)
            } catch (error: CancellationException) {
                throw error
            } catch (_: Exception) {
                photoImportError = true
            } finally {
                photoImportBusy = false
            }
        }
    }
    val launchPhotoPicker = onPhotoPickerLaunch ?: {
        photoPicker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
    }
    val layers = remember(document) { document.layers() }
    val rows = remember(document, selection.collapsed) { document.layerRows(selection.collapsed) }
    val clippedKeys = remember(document) { document.clippingGroups().flatMap { group -> group.drop(1).map { it.key } }.toSet() }
    val selected = layers.firstOrNull { it.key == selection.key } ?: layers.lastOrNull()
    val fontPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) scope.launch {
            fontImportError = false
            try {
                val entry = fontLibrary.import(uri)
                customFonts = fontLibrary.entries()
                val currentText = (selected as? PhotoLayer.Text)?.value
                if (currentText != null) {
                    latestOnChange.value(latestDocument.value.updateLayer(PhotoLayer.Text(currentText.copy(font = entry.fontKey))))
                }
            } catch (error: CancellationException) {
                throw error
            } catch (_: Exception) {
                fontImportError = true
            }
        }
    }
    fun update(layer: PhotoLayer) { onChange(document.updateLayer(layer)) }
    if (header) {
        var previousKeys by remember { mutableStateOf(layers.map { it.key }.toSet()) }
        LaunchedEffect(layers) {
            layers.lastOrNull { it.key !in previousKeys }?.let { selection.key = it.key }
            previousKeys = layers.map { it.key }.toSet()
        }

        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            if (!selection.multiple) {
                Box(Modifier.weight(1f)) {
                    Button(
                        onClick = { addImageMenuExpanded = true },
                        enabled = document.imageLayers.size < 8 && !photoImportBusy && !layerOperationBusy,
                        modifier = Modifier.fillMaxWidth().testTag("photo-add-image-layer"),
                    ) { Text("画像を追加") }
                    DropdownMenu(expanded = addImageMenuExpanded, onDismissRequest = { addImageMenuExpanded = false }) {
                        DropdownMenuItem(
                            text = { Text("写真") },
                            onClick = {
                                addImageMenuExpanded = false
                                launchPhotoPicker()
                            },
                            modifier = Modifier.testTag("photo-add-from-photos"),
                        )
                        DropdownMenuItem(
                            text = { Text("ファイル") },
                            onClick = {
                                addImageMenuExpanded = false
                                onImport()
                            },
                            modifier = Modifier.testTag("photo-add-from-files"),
                        )
                        DropdownMenuItem(
                            text = { Text("シェイプ") },
                            onClick = {
                                addImageMenuExpanded = false
                                assetCreator = PhotoLayerAssetCreator.Shape
                            },
                            modifier = Modifier.testTag("photo-add-shape-layer"),
                        )
                        DropdownMenuItem(
                            text = { Text("グラデーション") },
                            onClick = {
                                addImageMenuExpanded = false
                                assetCreator = PhotoLayerAssetCreator.Gradient
                            },
                            modifier = Modifier.testTag("photo-add-gradient-layer"),
                        )
                    }
                }
                Button(
                    onClick = { onChange(document.appendAdjustment(PhotoAdjustmentLayer())) },
                    enabled = document.adjustmentLayers.size < 16 && !layerOperationBusy,
                    modifier = Modifier.weight(1f).testTag("photo-add-adjustment-layer"),
                ) { Text("補正を追加") }
            }
            if (selection.multiple) {
                val forward = remember(document, selection.keys) { document.moveLayers(selection.keys, 1) }
                val backward = remember(document, selection.keys) { document.moveLayers(selection.keys, -1) }
                TextButton(
                    enabled = document.canGroupLayers(selection.keys) && !layerOperationBusy,
                    onClick = {
                        val next = document.groupLayers(selection.keys)
                        selection.key = next.groups.firstOrNull { group -> document.groups.none { it.id == group.id } }?.let { "group:${it.id}" }
                        selection.keys = emptySet()
                        selection.multiple = false
                        onChange(next)
                    },
                    modifier = Modifier.weight(1f).testTag("photo-layer-group"),
                ) { Text("グループ") }
                TextButton(
                    enabled = forward != document && !layerOperationBusy,
                    onClick = { onChange(forward) },
                    modifier = Modifier.testTag("photo-layer-multi-forward"),
                ) { Text("前面") }
                TextButton(
                    enabled = backward != document && !layerOperationBusy,
                    onClick = { onChange(backward) },
                    modifier = Modifier.testTag("photo-layer-multi-backward"),
                ) { Text("背面") }
            }
            if (PhotoLayerClipboard.hasContent && !selection.multiple) {
                TextButton(
                    enabled = !layerOperationBusy,
                    onClick = {
                        val (next, pastedKey) = PhotoLayerClipboard.pasteInto(document)
                        if (pastedKey != null) selection.key = pastedKey
                        onChange(next)
                    },
                    modifier = Modifier.testTag("photo-layer-paste"),
                ) { Text("貼付") }
            }
            TextButton(
                onClick = { selection.multiple = !selection.multiple; selection.keys = emptySet() },
                modifier = Modifier.testTag("photo-layer-multiple"),
            ) {
                Text(if (selection.multiple) "選択 ${selection.keys.size}" else "選択")
            }
        }
        if (photoImportError) {
            Text(
                "写真を追加できませんでした",
                color = MaterialTheme.colorScheme.error,
                modifier = Modifier.testTag("photo-add-from-photos-error"),
            )
        }
        if (layers.isNotEmpty()) {
            LazyColumn(
                Modifier.fillMaxWidth().height((rows.size * 48).coerceIn(48, 144).dp).testTag("photo-layer-list"),
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                items(rows, key = { it.key }) { layer ->
                    val label = when (layer) {
                        is PhotoLayer.Group -> layer.value.name
                        is PhotoLayer.Adjustment -> layer.value.name
                        is PhotoLayer.Image -> layer.value.file.name
                        is PhotoLayer.Text -> layer.value.text
                        is PhotoLayer.Stroke -> if (layer.value.colorFill) "塗りつぶし"
                        else if (layer.value.retouch?.direction == PhotoRetouchDirection.Lighten) "明るく"
                        else if (layer.value.retouch?.direction == PhotoRetouchDirection.Darken) "暗く"
                        else if (layer.value.spotHealing) "スポット修復"
                        else if (layer.value.healing) "修復"
                        else if (layer.value.cloneSource != null) "スタンプ"
                        else if (layer.value.erase) "消しゴム"
                        else "ペイント"
                    }
                    val tag = when (layer) {
                        is PhotoLayer.Group -> "photo-group-layer-${layer.value.id}"
                        is PhotoLayer.Adjustment -> "photo-adjustment-layer-${document.adjustmentLayers.indexOf(layer.value)}"
                        is PhotoLayer.Image -> "photo-image-layer-${document.imageLayers.indexOf(layer.value)}"
                        is PhotoLayer.Text -> "photo-text-layer-${document.texts.indexOf(layer.value)}"
                        is PhotoLayer.Stroke -> "photo-stroke-layer-${document.strokes.indexOf(layer.value)}"
                    }
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .animateItem(
                                fadeInSpec = null,
                                fadeOutSpec = null,
                                placementSpec = androidx.compose.animation.core.spring(dampingRatio = .9f, stiffness = 500f),
                            )
                            .padding(start = (document.layerDepth(layer.key) * 12 + (if (layer.key in clippedKeys) 16 else 0)).dp),
                    ) {
                        val ownLocked = layer.key in document.lockedLayers
                        val parentLocked = document.isLayerLockedByParent(layer.key)
                        val locked = ownLocked || parentLocked
                        if (layer is PhotoLayer.Group) {
                            TextButton(
                                onClick = {
                                    val closing = layer.key !in selection.collapsed
                                    selection.collapsed = if (closing) selection.collapsed + layer.key else selection.collapsed - layer.key
                                    if (closing && selection.key in document.descendantKeys(layer.key)) selection.key = layer.key
                                },
                                modifier = Modifier
                                    .width(48.dp)
                                    .testTag("photo-group-fold-${layer.value.id}")
                                    .semantics { contentDescription = layer.value.name + if (layer.key in selection.collapsed) "を展開" else "を折り畳む" },
                            ) {
                                Text(if (layer.key in selection.collapsed) "▸" else "▾")
                            }
                        } else if (document.groups.isNotEmpty()) {
                            Spacer(Modifier.width(48.dp))
                        }
                        FilterChip(
                            selected = if (selection.multiple) layer.key in selection.keys else layer.key == selected?.key,
                            onClick = {
                                if (selection.multiple) {
                                    selection.keys = if (layer.key in selection.keys) selection.keys - layer.key else selection.keys + layer.key
                                } else {
                                    selection.key = layer.key
                                }
                            },
                            label = { Text((if (layer.key in clippedKeys) "↳ " else "") + label, maxLines = 1) },
                            modifier = Modifier.weight(1f).testTag(tag),
                        )
                        TextButton(
                            onClick = { onChange(document.setLayerVisibility(layer.key, !layer.visible)) },
                            enabled = !parentLocked,
                            modifier = Modifier.testTag("photo-layer-visible-${layer.key}"),
                        ) { Text(if (layer.visible) "非表示" else "表示") }
                        TextButton(
                            onClick = { onChange(document.setLayerLocked(layer.key, !ownLocked)) },
                            enabled = !parentLocked,
                            contentPadding = PaddingValues(0.dp),
                            modifier = Modifier
                                .width(44.dp)
                                .testTag("photo-layer-lock-row-${layer.key}")
                                .semantics {
                                    contentDescription = if (ownLocked) "レイヤーのロック解除" else "レイヤーをロック"
                                    stateDescription = when {
                                        parentLocked -> "親ロック中"
                                        locked -> "ロック中"
                                        else -> "ロックなし"
                                    }
                                },
                        ) {
                            androidx.compose.foundation.Canvas(Modifier.size(16.dp)) {
                                val stroke = androidx.compose.ui.graphics.drawscope.Stroke(
                                    width = 1.6.dp.toPx(),
                                    cap = androidx.compose.ui.graphics.StrokeCap.Round,
                                    join = androidx.compose.ui.graphics.StrokeJoin.Round,
                                )
                                val tint = if (locked) Color.White else Color.White.copy(alpha = 0.55f)
                                val bodyTop = size.height * 0.44f
                                val bodyHeight = size.height * 0.48f
                                val bodyLeft = size.width * 0.18f
                                val bodyWidth = size.width * 0.64f
                                drawRoundRect(
                                    color = tint,
                                    topLeft = androidx.compose.ui.geometry.Offset(bodyLeft, bodyTop),
                                    size = androidx.compose.ui.geometry.Size(bodyWidth, bodyHeight),
                                    cornerRadius = androidx.compose.ui.geometry.CornerRadius(2.5.dp.toPx()),
                                    style = stroke,
                                )
                                drawArc(
                                    color = tint,
                                    startAngle = 180f,
                                    sweepAngle = if (locked) 180f else 130f,
                                    useCenter = false,
                                    topLeft = androidx.compose.ui.geometry.Offset(size.width * 0.28f, size.height * 0.12f),
                                    size = androidx.compose.ui.geometry.Size(size.width * 0.44f, size.height * 0.64f),
                                    style = stroke,
                                )
                            }
                        }
                    }
                }
            }
        }
        assetCreator?.let { creator ->
            PhotoShapeGradientCreatorSheet(
                creator = creator,
                canvasAspect = canvasAspect,
                onDismiss = { assetCreator = null },
                onPickColor = onPickCustomColor,
                onConfirm = { bitmap, defaultScale, prefix ->
                    assetCreator = null
                    scope.launch {
                        photoImportBusy = true
                        photoImportError = false
                        try {
                            val file = withContext(Dispatchers.IO) {
                                val target = File(context.cacheDir, "$prefix-${UUID.randomUUID()}.png")
                                target.outputStream().use { out ->
                                    check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, out))
                                }
                                ReferencedFile(
                                    uri = Uri.fromFile(target),
                                    name = target.name,
                                    mimeType = "image/png",
                                    type = ReferencedMediaType.Image,
                                    sizeBytes = target.length(),
                                    widthPixels = bitmap.width,
                                    heightPixels = bitmap.height,
                                )
                            }
                            if (!bitmap.isRecycled) bitmap.recycle()
                            val current = latestDocument.value
                            if (current.imageLayers.size < 8) {
                                latestOnChange.value(current.appendImage(PhotoImageLayer(file, scale = defaultScale)))
                            }
                        } catch (error: CancellationException) {
                            throw error
                        } catch (_: Exception) {
                            photoImportError = true
                        } finally {
                            photoImportBusy = false
                        }
                    }
                },
            )
        }
        return
    }
    selected?.let { layer ->
        val siblings = document.childrenOf(document.parentGroups[layer.key])
        val index = siblings.indexOf(layer)
        val layerLocked = document.isLayerLocked(layer.key)
        val parentLocked = document.isLayerLockedByParent(layer.key)
        val belowLayer = siblings.getOrNull(index - 1)
        val mergeDownKeys = belowLayer?.let { setOf(it.key, layer.key) }.orEmpty()
        val canMergeDown = onMergeDown != null && !layerOperationBusy && !layerLocked &&
            !document.hasLockedDescendant(layer.key) &&
            belowLayer != null && !document.isLayerLocked(belowLayer.key) &&
            !document.hasLockedDescendant(belowLayer.key) &&
            (layer !is PhotoLayer.Adjustment || belowLayer !is PhotoLayer.Adjustment) &&
            document.imageCountAfterReplacing(mergeDownKeys) <= 8
        val visibleLeafLayers = layers.filter {
            it !is PhotoLayer.Group && it !is PhotoLayer.Adjustment &&
                document.isEffectiveLayerVisible(it) && !document.isLayerLocked(it.key)
        }
        val canMergeVisible = onMergeVisible != null && !layerOperationBusy &&
            visibleLeafLayers.size >= 2 &&
            document.imageCountAfterReplacing(visibleLeafLayers.map { it.key }.toSet()) <= 8
        val canRasterize = onRasterizeLayer != null && !layerOperationBusy && !layerLocked &&
            !document.hasLockedDescendant(layer.key) &&
            layer !is PhotoLayer.Adjustment && layer !is PhotoLayer.Image &&
            document.imageCountAfterReplacing(setOf(layer.key)) <= 8

        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
            TextButton(
                onClick = { onChange(document.moveLayer(layer.key, 1)) },
                enabled = !layerLocked && index < siblings.lastIndex,
                modifier = Modifier.testTag("photo-layer-forward"),
            ) { Text("前面へ") }
            TextButton(
                onClick = { onChange(document.moveLayer(layer.key, -1)) },
                enabled = !layerLocked && index > 0,
                modifier = Modifier.testTag("photo-layer-backward"),
            ) { Text("背面へ") }
            TextButton(
                onClick = {
                    val next = document.duplicateLayer(layer)
                    selection.key = if (layer is PhotoLayer.Group) {
                        next.groups.firstOrNull { group -> document.groups.none { it.id == group.id } }?.let { "group:${it.id}" }
                    } else {
                        next.layers().firstOrNull { candidate -> layers.none { it.key == candidate.key } }?.key
                    }
                    onChange(next)
                },
                enabled = document.canDuplicate(layer),
                modifier = Modifier.testTag("photo-layer-duplicate"),
            ) { Text("複製") }
            TextButton(
                onClick = { onChange(document.removeLayer(layer)) },
                enabled = !layerLocked,
                modifier = Modifier.testTag("photo-layer-delete"),
            ) { Text("削除") }
        }
        Row(
            Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            TextButton(
                onClick = { PhotoLayerClipboard.copy(document, layer) },
                modifier = Modifier.testTag("photo-layer-copy"),
            ) { Text("コピー") }
            if (onMergeDown != null) {
                TextButton(
                    onClick = { onMergeDown(layer) },
                    enabled = canMergeDown,
                    modifier = Modifier.testTag("photo-layer-merge-down"),
                ) { Text("下と結合") }
            }
            if (onMergeVisible != null) {
                TextButton(
                    onClick = onMergeVisible,
                    enabled = canMergeVisible,
                    modifier = Modifier.testTag("photo-layer-merge-visible"),
                ) { Text("表示結合") }
            }
            if (onRasterizeLayer != null) {
                TextButton(
                    onClick = { onRasterizeLayer(layer) },
                    enabled = canRasterize,
                    modifier = Modifier.testTag("photo-layer-rasterize"),
                ) { Text("ラスタライズ") }
            }
        }
        TextButton(
            onClick = { onChange(document.setLayerLocked(layer.key, !layerLocked)) },
            enabled = !parentLocked,
            modifier = Modifier
                .fillMaxWidth()
                .testTag("photo-layer-lock-toggle")
                .semantics {
                    contentDescription = if (layerLocked && !parentLocked) "レイヤーのロック解除" else "レイヤーをロック"
                    stateDescription = if (parentLocked) "親ロック中" else if (layerLocked) "ロック中" else "ロックなし"
                },
        ) { Text(if (parentLocked) "親ロック中" else if (layerLocked) "ロック解除" else "ロック") }
        if (!layerLocked) {
            PhotoLayerParentControls(document, layer, canvasAspect, onChange)
            if (layer.canClipContent) {
                FilterChip(
                    selected = layer.key in clippedKeys,
                    enabled = document.canClipLayer(layer.key),
                    onClick = { onChange(document.clipLayer(layer.key, layer.key !in clippedKeys)) },
                    label = { Text("クリッピング") },
                    modifier = Modifier.testTag("photo-layer-clipping"),
                )
            }
            if (layer !is PhotoLayer.Stroke || !layer.value.erase) {
                Box {
                    var expanded by remember(layer.key) { mutableStateOf(false) }
                    val interaction = remember { MutableInteractionSource() }
                    OutlinedButton(
                        onClick = { expanded = true },
                        interactionSource = interaction,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("photo-blend-open")
                            .semantics { contentDescription = "合成モード" }
                            .editorPressMotion(interaction, label = "合成モードの押下"),
                    ) { Text((if (layer is PhotoLayer.Group && layer.value.passThrough) "通過" else layer.blend.label) + " ▾") }
                    DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }, modifier = Modifier.heightIn(max = 360.dp)) {
                        if (layer is PhotoLayer.Group) {
                            DropdownMenuItem(
                                text = { Text("通過") },
                                onClick = { expanded = false; update(PhotoLayer.Group(layer.value.copy(passThrough = true))) },
                                modifier = Modifier.testTag("photo-blend-PassThrough"),
                            )
                        }
                        photoBlendModeMenuEntries.forEach { mode ->
                            DropdownMenuItem(
                                text = { Text(mode.label) },
                                onClick = {
                                    expanded = false
                                    if (layer is PhotoLayer.Group) {
                                        update(PhotoLayer.Group(layer.value.copy(blend = mode, passThrough = false)))
                                    } else {
                                        onChange(document.styleLayer(layer, blend = mode))
                                    }
                                },
                                trailingIcon = { if (layer.blend == mode) Text("✓") },
                                modifier = Modifier.testTag("photo-blend-${mode.name}"),
                            )
                        }
                    }
                }
            }
            PhotoAdjustmentControl("不透明度", "${(layer.opacity * 100).roundToInt()}%", layer.opacity, 0f..1f, "photo-layer-opacity") {
                onChange(document.styleLayer(layer, opacity = it))
            }
            val supportsEffects = layer !is PhotoLayer.Adjustment && layer !is PhotoLayer.Group && !(layer is PhotoLayer.Stroke && layer.value.erase)
            var activeTab by remember(layer.key) { mutableStateOf(PhotoLayerDetailTab.Content) }
            if (!supportsEffects && activeTab == PhotoLayerDetailTab.Effects) activeTab = PhotoLayerDetailTab.Content
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilterChip(
                    selected = activeTab == PhotoLayerDetailTab.Content,
                    onClick = { activeTab = PhotoLayerDetailTab.Content },
                    label = { Text("内容") },
                    modifier = Modifier.testTag("photo-layer-content-tab"),
                )
                FilterChip(
                    selected = activeTab == PhotoLayerDetailTab.Mask,
                    onClick = { activeTab = PhotoLayerDetailTab.Mask },
                    label = { Text("マスク") },
                    modifier = Modifier.testTag("photo-layer-mask-tab"),
                )
                if (supportsEffects) {
                    FilterChip(
                        selected = activeTab == PhotoLayerDetailTab.Effects,
                        onClick = { activeTab = PhotoLayerDetailTab.Effects },
                        label = { Text("スタイル") },
                        modifier = Modifier.testTag("photo-layer-effects-tab"),
                    )
                }
            }
            when (activeTab) {
                PhotoLayerDetailTab.Mask -> {
                    val mask = document.layerMasks[layer.key]
                    if (layer is PhotoLayer.Image && onLoadImageAlpha != null) {
                        var alphaMergeMenu by remember(layer.key) { mutableStateOf(false) }
                        val canMerge = document.selection != null || document.selectionMask != null
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                            TextButton(
                                onClick = { onLoadImageAlpha(layer, PhotoSelectionMergeMode.Replace) },
                                enabled = imageAlphaEnabled && !imageAlphaLoading && document.canLoadImageLayerAlphaAsSelection(layer.key),
                                modifier = Modifier
                                    .weight(1f)
                                    .testTag("photo-layer-alpha-load-selection")
                                    .semantics { stateDescription = if (imageAlphaLoading) "読み込み中" else "" },
                            ) {
                                Text(if (imageAlphaLoading) "読み込み中" else "不透明部分から選択")
                            }
                            Box {
                                TextButton(
                                    onClick = { alphaMergeMenu = true },
                                    enabled = imageAlphaEnabled && !imageAlphaLoading && document.canLoadImageLayerAlphaAsSelection(layer.key),
                                    modifier = Modifier
                                        .testTag("photo-layer-alpha-merge-menu")
                                        .semantics { contentDescription = "選択の合成方法" },
                                ) { Text("▾") }
                                DropdownMenu(expanded = alphaMergeMenu, onDismissRequest = { alphaMergeMenu = false }) {
                                    PhotoSelectionMergeMode.entries.filter { it != PhotoSelectionMergeMode.Replace }.forEach { mode ->
                                        DropdownMenuItem(
                                            text = { Text(mode.label) },
                                            enabled = canMerge,
                                            onClick = {
                                                alphaMergeMenu = false
                                                onLoadImageAlpha(layer, mode)
                                            },
                                            modifier = Modifier.testTag("photo-layer-alpha-merge-${mode.name}"),
                                        )
                                    }
                                }
                            }
                        }
                    }
                    if (mask != null) {
                        TextButton(
                            onClick = { document.loadLayerMaskAsSelection(layer.key, canvasAspect)?.let(onChange) },
                            enabled = document.canLoadLayerMaskAsSelection(layer.key, canvasAspect),
                            modifier = Modifier.fillMaxWidth().testTag("photo-layer-mask-load-selection"),
                        ) {
                            Text("選択範囲にマスクを読み込み")
                        }
                    }
                    PhotoLayerMaskControls(
                        mask,
                        document.selection,
                        layer.maskTransform(canvasAspect),
                        canvasAspect,
                        onBrush = onBrushEdit?.let { action -> { action(layer) } },
                        onPolygon = onPolygonEdit?.let { action -> { action(layer) } },
                        onFrame = onMaskFrameEdit?.let { action -> { action(layer) } },
                        globalSelection = document.selectionMask,
                        onSet = onMaskSetEdit?.let { action -> { action(layer) } },
                        sampleSource = maskSource,
                    ) { value ->
                        onChange(document.setLayerMask(layer.key, value))
                    }
                }
                PhotoLayerDetailTab.Effects -> {
                    val currentStyle = document.layerEffects[layer.key] ?: PhotoLayerEffectStyle()
                    PhotoLayerEffectStyleControls(
                        style = currentStyle,
                        onPickColor = onPickCustomColor,
                        onChange = { nextStyle -> onChange(document.setLayerEffects(layer.key, nextStyle)) },
                    )
                }
                PhotoLayerDetailTab.Content -> when (layer) {
                    is PhotoLayer.Group -> {
                        if (onGroupTransform != null) {
                            TextButton(onClick = { onGroupTransform(layer.value) }, modifier = Modifier.fillMaxWidth().testTag("photo-layer-transform")) {
                                Text("変形")
                            }
                        }
                        OutlinedTextField(
                            layer.value.name,
                            { update(PhotoLayer.Group(layer.value.copy(name = it.take(100)))) },
                            label = { Text("名前") },
                            modifier = Modifier.fillMaxWidth().testTag("photo-group-name"),
                        )
                        TextButton(
                            onClick = {
                                selection.key = document.childrenOf(layer.key).lastOrNull()?.key
                                onChange(document.ungroupLayer(layer.key, canvasAspect))
                            },
                            enabled = document.canUngroupLayer(layer.key, canvasAspect),
                            modifier = Modifier.testTag("photo-group-ungroup"),
                        ) { Text("グループを解除") }
                    }
                    is PhotoLayer.Adjustment -> PhotoAdjustmentLayerControls(
                        layer.value,
                        onAutoWhiteBalance = onAutoWhiteBalance?.let { action -> { action(layer.value) } },
                        onWhiteBalanceAsShot = onWhiteBalanceAsShot,
                        whiteBalanceEnabled = whiteBalanceEnabled,
                        onWhiteBalanceSample = onWhiteBalanceSample?.let { action -> { action(layer.value) } },
                        whiteBalanceSampleEnabled = whiteBalanceSampleEnabled,
                    ) { update(PhotoLayer.Adjustment(it)) }
                    is PhotoLayer.Image -> {
                        val value = layer.value
                        if (onTransform != null) {
                            TextButton(onClick = { onTransform(value) }, modifier = Modifier.fillMaxWidth().testTag("photo-layer-transform")) { Text("変形") }
                        }
                        PhotoAdjustmentControl("横位置", "${(value.x * 100).roundToInt()}", value.x, 0f..1f, "photo-layer-x") {
                            update(PhotoLayer.Image(value.copy(x = it)))
                        }
                        PhotoAdjustmentControl("縦位置", "${(value.y * 100).roundToInt()}", value.y, 0f..1f, "photo-layer-y") {
                            update(PhotoLayer.Image(value.copy(y = it)))
                        }
                        PhotoAdjustmentControl("大きさ", "${(value.scale * 100).roundToInt()}%", value.scale, .05f..2f, "photo-layer-scale") {
                            update(PhotoLayer.Image(value.copy(scale = it)))
                        }
                        PhotoAdjustmentControl("回転", "${value.rotation.roundToInt()}°", value.rotation, -180f..180f, "photo-layer-rotation") {
                            update(PhotoLayer.Image(value.copy(rotation = it)))
                        }
                    }
                    is PhotoLayer.Text -> {
                        val value = layer.value
                        var textField by remember(value.id) { mutableStateOf(TextFieldValue(value.text, TextRange(value.text.length))) }
                        LaunchedEffect(value.text) {
                            if (textField.text != value.text) textField = TextFieldValue(value.text, TextRange(value.text.length))
                        }
                        val selectionRange = textField.selection
                        val selectedStart = minOf(selectionRange.start, selectionRange.end).coerceIn(0, value.text.length)
                        val selectedEnd = maxOf(selectionRange.start, selectionRange.end).coerceIn(0, value.text.length)
                        val liveRange = if (textField.text == value.text && selectedStart < selectedEnd) selectedStart until selectedEnd else null
                        // 書式ボタンへ触れるとtext fieldのfocusが外れ、selectionがcollapseする場合がある。
                        // 直前の選択範囲を保持して、選択文字への書式適用を継続する。
                        var lastRange by remember(value.id) { mutableStateOf<IntRange?>(null) }
                        LaunchedEffect(liveRange) { if (liveRange != null) lastRange = liveRange }
                        val range = liveRange ?: lastRange?.takeIf { it.last < value.text.length }
                        val rangeStyle = liveRange?.let { value.styleAt(it.first) }
                        fun styleRange(transform: (PhotoTextSpan) -> PhotoTextSpan): Boolean {
                            if (range == null) return false
                            update(PhotoLayer.Text(value.withSpansIn(range.first, range.last + 1, transform)))
                            return true
                        }
                        if (onTextTransform != null) {
                            TextButton(
                                onClick = { onTextTransform(value) },
                                enabled = value.size > 0f && value.text.isNotBlank(),
                                modifier = Modifier.fillMaxWidth().testTag("photo-layer-transform"),
                            ) { Text("変形") }
                        }
                        OutlinedTextField(
                            textField,
                            { next ->
                                val limited = next.copy(text = next.text.take(500))
                                textField = limited
                                if (limited.text != value.text) update(PhotoLayer.Text(value.withText(limited.text)))
                            },
                            modifier = Modifier.fillMaxWidth().testTag("photo-layer-text"),
                            label = { Text("テキスト") },
                        )
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                            OutlinedTextField(
                                value = fontQuery,
                                onValueChange = { fontQuery = it.take(40) },
                                label = { Text("書体検索") },
                                singleLine = true,
                                modifier = Modifier.weight(1f).testTag("photo-layer-font-search"),
                            )
                            TextButton(
                                onClick = { fontPicker.launch(arrayOf("font/ttf", "font/otf", "application/x-font-ttf", "application/x-font-otf", "*/*")) },
                                modifier = Modifier.testTag("photo-layer-font-import"),
                            ) { Text("書体追加") }
                        }
                        if (fontImportError) {
                            Text("フォントを読み込めませんでした", fontSize = 11.sp, color = MaterialTheme.colorScheme.error)
                        }
                        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            val builtInFonts = listOf("sans-serif" to "標準", "serif" to "セリフ", "monospace" to "等幅")
                            val normalizedQuery = fontQuery.trim().lowercase()
                            builtInFonts.filter { (_, label) -> normalizedQuery.isEmpty() || label.lowercase().contains(normalizedQuery) }
                                .forEach { (font, label) ->
                                    FilterChip(
                                        selected = value.font == font,
                                        onClick = { update(PhotoLayer.Text(value.copy(font = font))) },
                                        label = { Text(label) },
                                    )
                                }
                            customFonts.filter { entry -> normalizedQuery.isEmpty() || entry.name.lowercase().contains(normalizedQuery) }
                                .forEach { entry ->
                                    FilterChip(
                                        selected = value.font == entry.fontKey,
                                        onClick = { update(PhotoLayer.Text(value.copy(font = entry.fontKey))) },
                                        label = { Text(entry.name) },
                                        modifier = Modifier.testTag("photo-layer-custom-font-${entry.id}"),
                                    )
                                }
                        }
                        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState())) {
                            FilterChip(selected = rangeStyle?.bold ?: value.bold, onClick = {
                                val target = !(rangeStyle?.bold ?: value.bold)
                                if (!styleRange { it.copy(bold = target) }) update(PhotoLayer.Text(value.copy(bold = target)))
                            }, label = { Text("太字") })
                            FilterChip(selected = rangeStyle?.italic ?: value.italic, onClick = {
                                val target = !(rangeStyle?.italic ?: value.italic)
                                if (!styleRange { it.copy(italic = target) }) update(PhotoLayer.Text(value.copy(italic = target)))
                            }, label = { Text("斜体") }, modifier = Modifier.testTag("photo-text-italic"))
                            FilterChip(selected = value.allCaps, onClick = {
                                update(PhotoLayer.Text(value.copy(allCaps = !value.allCaps)))
                            }, label = { Text("全大文字") }, modifier = Modifier.testTag("photo-text-all-caps"))
                            FilterChip(selected = rangeStyle?.underline ?: value.underline, onClick = {
                                val target = !(rangeStyle?.underline ?: value.underline)
                                if (!styleRange { it.copy(underline = target) }) update(PhotoLayer.Text(value.copy(underline = target)))
                            }, label = { Text("下線") }, modifier = Modifier.testTag("photo-text-underline"))
                            FilterChip(selected = rangeStyle?.strikethrough ?: value.strikethrough, onClick = {
                                val target = !(rangeStyle?.strikethrough ?: value.strikethrough)
                                if (!styleRange { it.copy(strikethrough = target) }) update(PhotoLayer.Text(value.copy(strikethrough = target)))
                            }, label = { Text("取り消し線") }, modifier = Modifier.testTag("photo-text-strikethrough"))
                        }
                        if (value.spans.isNotEmpty()) {
                            TextButton(
                                onClick = { update(PhotoLayer.Text(value.copy(spans = emptyList()))) },
                                modifier = Modifier.testTag("photo-text-span-clear"),
                            ) { Text("範囲書式を解除") }
                        }
                        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState())) {
                            listOf(
                                PhotoTextVerticalPosition.Normal to "標準",
                                PhotoTextVerticalPosition.Superscript to "上付き",
                                PhotoTextVerticalPosition.Subscript to "下付き",
                            ).forEach { (position, label) ->
                                FilterChip(
                                    selected = value.verticalPosition == position,
                                    onClick = { update(PhotoLayer.Text(value.copy(verticalPosition = position))) },
                                    label = { Text(label) },
                                    modifier = Modifier.testTag("photo-text-position-${position.name}"),
                                )
                            }
                        }
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            listOf(
                                PhotoTextAlignment.Left to "左揃え",
                                PhotoTextAlignment.Center to "中央揃え",
                                PhotoTextAlignment.Right to "右揃え",
                            ).forEach { (alignment, label) ->
                                FilterChip(
                                    selected = value.alignment == alignment,
                                    onClick = { update(PhotoLayer.Text(value.copy(alignment = alignment))) },
                                    label = { Text(label) },
                                    modifier = Modifier.testTag("photo-text-align-${alignment.name}"),
                                )
                            }
                        }
                        PhotoAdjustmentControl("行間", "${(value.lineSpacing * 100).roundToInt()}%", value.lineSpacing, .5f..3f, "photo-text-line-spacing") {
                            update(PhotoLayer.Text(value.copy(lineSpacing = it)))
                        }
                        PhotoAdjustmentControl("文字間隔", "${(value.tracking * 100).roundToInt()}%", value.tracking, -.1f..1f, "photo-text-tracking") {
                            update(PhotoLayer.Text(value.copy(tracking = it)))
                        }
                        PhotoLayerColors(rangeStyle?.color ?: value.color, onColorPick?.let { callback -> { callback(layer) } }) { color ->
                            if (!styleRange { it.copy(color = color) }) update(PhotoLayer.Text(value.copy(color = color)))
                        }
                        PhotoAdjustmentControl("横位置", "${(value.x * 100).roundToInt()}", value.x, 0f..1f, "photo-layer-x") {
                            update(PhotoLayer.Text(value.copy(x = it)))
                        }
                        PhotoAdjustmentControl("縦位置", "${(value.y * 100).roundToInt()}", value.y, 0f..1f, "photo-layer-y") {
                            update(PhotoLayer.Text(value.copy(y = it)))
                        }
                        PhotoAdjustmentControl("大きさ", "${(value.size * 100).roundToInt()}%", value.size, .01f.. .5f, "photo-layer-scale") {
                            update(PhotoLayer.Text(value.copy(size = it)))
                        }
                        PhotoAdjustmentControl("回転", "${value.rotation.roundToInt()}°", value.rotation, -180f..180f, "photo-layer-rotation") {
                            update(PhotoLayer.Text(value.copy(rotation = it)))
                        }
                    }
                    is PhotoLayer.Stroke -> {
                        val value = layer.value
                        if (onStrokeTransform != null) {
                            TextButton(
                                onClick = { onStrokeTransform(value) },
                                enabled = value.width > 0f && value.points.isNotEmpty() && !value.spotHealing,
                                modifier = Modifier.fillMaxWidth().testTag("photo-layer-transform"),
                            ) { Text("変形") }
                        }
                        if (value.cloneSource != null) {
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                FilterChip(selected = !value.healing, onClick = { update(PhotoLayer.Stroke(value.copy(healing = false))) }, label = { Text("スタンプ") }, modifier = Modifier.testTag("photo-stroke-clone"))
                                FilterChip(selected = value.healing, onClick = { update(PhotoLayer.Stroke(value.copy(healing = true))) }, label = { Text("修復") }, modifier = Modifier.testTag("photo-stroke-healing"))
                            }
                        }
                        if (!value.erase && value.cloneSource == null && !value.spotHealing) {
                            PhotoLayerColors(value.color, onColorPick?.let { callback -> { callback(layer) } }) { update(PhotoLayer.Stroke(value.copy(color = it))) }
                        }
                        if (value.cloneSource != null || value.spotHealing) {
                            PhotoAdjustmentControl(
                                "硬さ",
                                "${(value.cloneHardness * 100).roundToInt()}%",
                                value.cloneHardness,
                                0f..1f,
                                if (value.spotHealing) "photo-spot-heal-stroke-hardness" else "photo-clone-hardness",
                            ) { update(PhotoLayer.Stroke(value.copy(cloneHardness = it))) }
                        }
                        if (!value.colorFill) {
                            PhotoAdjustmentControl("太さ", "${(value.width * 100).roundToInt()}%", value.width.coerceIn(.001f, .5f), .001f.. .5f, "photo-layer-width") {
                                update(PhotoLayer.Stroke(value.copy(width = it)))
                            }
                        }
                    }
                }
            }
        }
    }
}

/** 非破壊レイヤースタイル（ドロップシャドウ・外側光彩・境界線・カラーオーバーレイ）編集パネル。 */
@Composable
private fun PhotoLayerEffectStyleControls(
    style: PhotoLayerEffectStyle,
    onPickColor: ((Int, (Int) -> Unit) -> Unit)?,
    onChange: (PhotoLayerEffectStyle) -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
            Text("ドロップシャドウ", fontSize = 13.sp)
            Switch(
                checked = style.dropShadow.enabled,
                onCheckedChange = { onChange(style.copy(dropShadow = style.dropShadow.copy(enabled = it))) },
                modifier = Modifier.testTag("photo-effect-shadow-enabled"),
            )
        }
        if (style.dropShadow.enabled) {
            PhotoAdjustmentControl("角度", "${style.dropShadow.angleDegrees.roundToInt()}°", style.dropShadow.angleDegrees, -180f..180f, "photo-effect-shadow-angle") {
                onChange(style.copy(dropShadow = style.dropShadow.copy(angleDegrees = it)))
            }
            PhotoAdjustmentControl("距離", "${style.dropShadow.distancePx.roundToInt()}px", style.dropShadow.distancePx, 0f..100f, "photo-effect-shadow-distance") {
                onChange(style.copy(dropShadow = style.dropShadow.copy(distancePx = it)))
            }
            PhotoAdjustmentControl("ぼかし", "${style.dropShadow.blurPx.roundToInt()}px", style.dropShadow.blurPx, 0f..80f, "photo-effect-shadow-blur") {
                onChange(style.copy(dropShadow = style.dropShadow.copy(blurPx = it)))
            }
            PhotoAdjustmentControl("不透明度", "${(style.dropShadow.opacity * 100).roundToInt()}%", style.dropShadow.opacity, 0f..1f, "photo-effect-shadow-opacity") {
                onChange(style.copy(dropShadow = style.dropShadow.copy(opacity = it)))
            }
            PhotoEffectColorRow(style.dropShadow.color, onPickColor) { color ->
                onChange(style.copy(dropShadow = style.dropShadow.copy(color = color)))
            }
        }

        HorizontalDivider(color = Color.White.copy(alpha = 0.1f))
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
            Text("外側光彩", fontSize = 13.sp)
            Switch(
                checked = style.outerGlow.enabled,
                onCheckedChange = { onChange(style.copy(outerGlow = style.outerGlow.copy(enabled = it))) },
                modifier = Modifier.testTag("photo-effect-glow-enabled"),
            )
        }
        if (style.outerGlow.enabled) {
            PhotoAdjustmentControl("ぼかし", "${style.outerGlow.blurPx.roundToInt()}px", style.outerGlow.blurPx, 0f..80f, "photo-effect-glow-blur") {
                onChange(style.copy(outerGlow = style.outerGlow.copy(blurPx = it)))
            }
            PhotoAdjustmentControl("スプレッド", "${(style.outerGlow.spread * 100).roundToInt()}%", style.outerGlow.spread, 0f..1f, "photo-effect-glow-spread") {
                onChange(style.copy(outerGlow = style.outerGlow.copy(spread = it)))
            }
            PhotoAdjustmentControl("不透明度", "${(style.outerGlow.opacity * 100).roundToInt()}%", style.outerGlow.opacity, 0f..1f, "photo-effect-glow-opacity") {
                onChange(style.copy(outerGlow = style.outerGlow.copy(opacity = it)))
            }
            PhotoEffectColorRow(style.outerGlow.color, onPickColor) { color ->
                onChange(style.copy(outerGlow = style.outerGlow.copy(color = color)))
            }
        }

        HorizontalDivider(color = Color.White.copy(alpha = 0.1f))
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
            Text("境界線", fontSize = 13.sp)
            Switch(
                checked = style.stroke.enabled,
                onCheckedChange = { onChange(style.copy(stroke = style.stroke.copy(enabled = it))) },
                modifier = Modifier.testTag("photo-effect-stroke-enabled"),
            )
        }
        if (style.stroke.enabled) {
            Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                PhotoStrokePosition.entries.forEach { pos ->
                    FilterChip(
                        selected = style.stroke.position == pos,
                        onClick = { onChange(style.copy(stroke = style.stroke.copy(position = pos))) },
                        label = { Text(pos.label) },
                        modifier = Modifier.testTag("photo-effect-stroke-pos-${pos.name.lowercase()}"),
                    )
                }
            }
            PhotoAdjustmentControl("太さ", "${style.stroke.widthPx.roundToInt()}px", style.stroke.widthPx, 0f..40f, "photo-effect-stroke-width") {
                onChange(style.copy(stroke = style.stroke.copy(widthPx = it)))
            }
            PhotoAdjustmentControl("不透明度", "${(style.stroke.opacity * 100).roundToInt()}%", style.stroke.opacity, 0f..1f, "photo-effect-stroke-opacity") {
                onChange(style.copy(stroke = style.stroke.copy(opacity = it)))
            }
            PhotoEffectColorRow(style.stroke.color, onPickColor) { color ->
                onChange(style.copy(stroke = style.stroke.copy(color = color)))
            }
        }

        HorizontalDivider(color = Color.White.copy(alpha = 0.1f))
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
            Text("カラーオーバーレイ", fontSize = 13.sp)
            Switch(
                checked = style.colorOverlay.enabled,
                onCheckedChange = { onChange(style.copy(colorOverlay = style.colorOverlay.copy(enabled = it))) },
                modifier = Modifier.testTag("photo-effect-overlay-enabled"),
            )
        }
        if (style.colorOverlay.enabled) {
            PhotoAdjustmentControl("不透明度", "${(style.colorOverlay.opacity * 100).roundToInt()}%", style.colorOverlay.opacity, 0f..1f, "photo-effect-overlay-opacity") {
                onChange(style.copy(colorOverlay = style.colorOverlay.copy(opacity = it)))
            }
            Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                listOf(PhotoBlendMode.Normal, PhotoBlendMode.Multiply, PhotoBlendMode.Screen, PhotoBlendMode.Overlay, PhotoBlendMode.Color).forEach { mode ->
                    FilterChip(
                        selected = style.colorOverlay.blendMode == mode,
                        onClick = { onChange(style.copy(colorOverlay = style.colorOverlay.copy(blendMode = mode))) },
                        label = { Text(mode.label) },
                    )
                }
            }
            PhotoEffectColorRow(style.colorOverlay.color, onPickColor) { color ->
                onChange(style.copy(colorOverlay = style.colorOverlay.copy(color = color)))
            }
        }

        if (!style.isIdentity) {
            TextButton(
                onClick = { onChange(PhotoLayerEffectStyle()) },
                modifier = Modifier.testTag("photo-layer-effects-reset"),
            ) { Text("スタイルをリセット") }
        }
    }
}

@Composable
private fun PhotoEffectColorRow(
    selected: Int,
    onPickColor: ((Int, (Int) -> Unit) -> Unit)?,
    onChange: (Int) -> Unit,
) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        if (onPickColor != null) {
            PhotoColorButton(selected, "photo-effect-color-picker") { onPickColor(selected, onChange) }
        }
        Row(Modifier.weight(1f).horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            listOf(
                0xFF000000.toInt(),
                0xFFFFFFFF.toInt(),
                0xFF3B82F6.toInt(),
                0xFFEF4444.toInt(),
                0xFFF59E0B.toInt(),
                0xFF10B981.toInt(),
            ).forEach { color ->
                Box(
                    Modifier
                        .size(26.dp)
                        .clip(RoundedCornerShape(13.dp))
                        .background(Color(color))
                        .border(if (selected == color) 2.dp else 1.dp, Color.White.copy(alpha = 0.8f), RoundedCornerShape(13.dp))
                        .clickable { onChange(color) },
                )
            }
        }
    }
}

/** シェイプまたはグラデーションの透過PNGレイヤーを生成して挿入する専用シート。 */
@Composable
private fun PhotoShapeGradientCreatorSheet(
    creator: PhotoLayerAssetCreator,
    canvasAspect: Float,
    onDismiss: () -> Unit,
    onPickColor: ((Int, (Int) -> Unit) -> Unit)?,
    onConfirm: (bitmap: Bitmap, defaultScale: Float, prefix: String) -> Unit,
) {
    var shapePreset by remember { mutableStateOf(PhotoShapePreset.RoundedRectangle) }
    var shapeColor by remember { mutableIntStateOf(0xFF3B82F6.toInt()) }
    var shapeCornerRadius by remember { mutableFloatStateOf(0.18f) }
    var shapeStrokeWidth by remember { mutableFloatStateOf(0f) }
    var shapeStrokeColor by remember { mutableIntStateOf(0xFFFFFFFF.toInt()) }

    var gradientType by remember { mutableStateOf(PhotoGradientType.Linear) }
    var gradientStartColor by remember { mutableIntStateOf(0xFF0A84FF.toInt()) }
    var gradientEndColor by remember { mutableIntStateOf(0xFF5E5CE6.toInt()) }
    var gradientAngle by remember { mutableFloatStateOf(0f) }

    EditorToolSheet(onDismissRequest = onDismiss) {
        Column(
            Modifier
                .fillMaxWidth()
                .heightIn(max = 520.dp)
                .navigationBarsPadding()
                .padding(horizontal = 24.dp, vertical = 12.dp)
                .testTag("photo-shape-gradient-sheet"),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            EditorPanelTitle(if (creator == PhotoLayerAssetCreator.Shape) "シェイプレイヤー" else "グラデーションレイヤー")
            Column(
                Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                if (creator == PhotoLayerAssetCreator.Shape) {
                    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        PhotoShapePreset.entries.forEach { preset ->
                            FilterChip(
                                selected = shapePreset == preset,
                                onClick = { shapePreset = preset },
                                label = { Text(preset.label) },
                                modifier = Modifier.testTag("photo-shape-preset-${preset.name.lowercase()}"),
                            )
                        }
                    }
                    Text("塗りつぶし色", fontSize = 13.sp)
                    PhotoEffectColorRow(shapeColor, onPickColor) { shapeColor = it }
                    if (shapePreset == PhotoShapePreset.RoundedRectangle) {
                        PhotoAdjustmentControl("角丸", "${(shapeCornerRadius * 100).roundToInt()}%", shapeCornerRadius, 0f..0.5f, "photo-shape-corner") {
                            shapeCornerRadius = it
                        }
                    }
                    PhotoAdjustmentControl("境界線", "${shapeStrokeWidth.roundToInt()}px", shapeStrokeWidth, 0f..32f, "photo-shape-stroke") {
                        shapeStrokeWidth = it
                    }
                    if (shapeStrokeWidth > 0f) {
                        Text("境界線の色", fontSize = 13.sp)
                        PhotoEffectColorRow(shapeStrokeColor, onPickColor) { shapeStrokeColor = it }
                    }
                } else {
                    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        PhotoGradientType.entries.forEach { type ->
                            FilterChip(
                                selected = gradientType == type,
                                onClick = { gradientType = type },
                                label = { Text(type.label) },
                                modifier = Modifier.testTag("photo-gradient-type-${type.name.lowercase()}"),
                            )
                        }
                    }
                    Text("開始色", fontSize = 13.sp)
                    PhotoEffectColorRow(gradientStartColor, onPickColor) { gradientStartColor = it }
                    Text("終了色", fontSize = 13.sp)
                    PhotoEffectColorRow(gradientEndColor, onPickColor) { gradientEndColor = it }
                    PhotoAdjustmentControl("角度", "${gradientAngle.roundToInt()}°", gradientAngle, -180f..180f, "photo-gradient-angle") {
                        gradientAngle = it
                    }
                }
            }
            EditorPanelActions(
                onCancel = onDismiss,
                onApply = {
                    if (creator == PhotoLayerAssetCreator.Shape) {
                        val size = 1024
                        val bmp = renderPhotoShapeBitmap(
                            width = size,
                            height = size,
                            preset = shapePreset,
                            fillColor = shapeColor,
                            cornerRadiusRatio = shapeCornerRadius,
                            strokeColor = if (shapeStrokeWidth > 0f) shapeStrokeColor else null,
                            strokeWidthPx = shapeStrokeWidth,
                        )
                        onConfirm(bmp, 0.5f, "shape")
                    } else {
                        val safeAspect = canvasAspect.coerceIn(0.25f, 4f)
                        val w = if (safeAspect >= 1f) 1024 else (1024 * safeAspect).roundToInt().coerceAtLeast(64)
                        val h = if (safeAspect <= 1f) 1024 else (1024 / safeAspect).roundToInt().coerceAtLeast(64)
                        val spec = PhotoGradientFillSpec(
                            type = gradientType,
                            stops = listOf(PhotoGradientStop(0f, gradientStartColor), PhotoGradientStop(1f, gradientEndColor)),
                            angleDegrees = gradientAngle,
                        )
                        val bmp = renderPhotoGradientBitmap(w, h, spec)
                        onConfirm(bmp, 1f, "gradient")
                    }
                },
                applyTag = "photo-shape-gradient-apply",
            )
        }
    }
}

@Composable
private fun PhotoLayerColors(selected: Int, onPick: (() -> Unit)? = null, onChange: (Int) -> Unit) {
    Row(Modifier.fillMaxWidth()) {
        if (onPick != null) PhotoColorButton(selected, "photo-layer-color-picker", onPick)
        Row(Modifier.weight(1f).horizontalScroll(rememberScrollState())) {
            listOf(-1 to "白", -16777216 to "黒", -65536 to "赤", -256 to "黄", -16711936 to "緑", -16776961 to "青").forEach { (color, label) ->
                FilterChip(selected = selected == color, onClick = { onChange(color) }, label = { Text(label) })
            }
        }
    }
}


