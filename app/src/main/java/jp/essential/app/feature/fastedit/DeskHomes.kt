package jp.essential.app.feature.fastedit

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Environment
import kotlin.math.roundToLong
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.spring
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import jp.essential.app.ui.FeatureHeader
import jp.essential.app.ui.GlassBackdropScope
import jp.essential.app.ui.LocalSystemMotionScale
import jp.essential.app.ui.elasticListEdges
import jp.essential.app.ui.fixedHeader
import jp.essential.app.ui.fixedHeaderMask
import jp.essential.app.ui.liquidGlass
import jp.essential.app.ui.readableGlassCard
import jp.essential.app.ui.scaledMotionDurationMillis
import jp.essential.app.ui.scaledSpringStiffness
import jp.essential.app.ui.theme.EssentialTheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.roundToInt

/** 3デスク専用および汎用モードのホーム画面統合ビュー。 */
@Composable
internal fun DeskHomeScreen(
    launchMode: FastEditLaunchMode,
    editorTitle: String,
    busy: Boolean,
    hasFile: Boolean,
    projectEntries: List<EditorProjectEntry>,
    adjustmentClipboard: PhotoAdjustmentClipboard?,
    batchPasteMode: Boolean,
    selectedBatchProjects: Set<String>,
    batchPasteGroups: Set<PhotoAdjustmentCopyGroup>,
    message: String?,
    onBack: () -> Unit,
    onImportFile: () -> Unit,
    onCreatePhotoFromPhotos: () -> Unit,
    onOpenCamera: () -> Unit,
    onCreateBlankFilm: () -> Unit,
    onCreateNewCanvas: (width: Int, height: Int, background: PhotoCanvasBackground) -> Unit,
    onOpenScannedPhoto: (File, PhotoPreferences) -> Unit,
    onOpenProject: (EditorProjectEntry) -> Unit,
    onRenameProject: (EditorProjectEntry) -> Unit,
    onDuplicateProject: (EditorProjectEntry) -> Unit,
    onDeleteProject: (EditorProjectEntry) -> Unit,
    onStartBatchPaste: () -> Unit,
    onCancelBatchPaste: () -> Unit,
    onToggleBatchProject: (String, Boolean) -> Unit,
    onBatchGroupsChange: (Set<PhotoAdjustmentCopyGroup>) -> Unit,
    onConfirmBatchPaste: () -> Unit,
    extraContent: LazyListScope.() -> Unit = {},
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val projectStore = remember(context) { EditorProjectStore(context.applicationContext) }
    val preferencesStore = remember(context) { PhotoPreferencesStore(context.applicationContext) }

    var projectMetaMap by remember { mutableStateOf<Map<String, DeskProjectMeta>>(emptyMap()) }
    var preferences by remember { mutableStateOf(PhotoPreferences()) }

    var showNewCanvasSheet by remember { mutableStateOf(false) }
    var showPreferencesSheet by remember { mutableStateOf(false) }
    var showScanSheet by remember { mutableStateOf(false) }
    var scanningPhotos by remember { mutableStateOf(false) }
    var scannedFiles by remember { mutableStateOf<List<File>>(emptyList()) }
    var deleteTarget by remember { mutableStateOf<EditorProjectEntry?>(null) }

    LaunchedEffect(Unit) {
        preferences = preferencesStore.load()
    }
    LaunchedEffect(launchMode, preferences.autoAddPhotos) {
        val shouldScanPhotos =
            (launchMode == FastEditLaunchMode.Lightroom && preferences.autoAddPhotos) ||
                launchMode == FastEditLaunchMode.Photoshop
        if (shouldScanPhotos && !scanningPhotos) {
            scanningPhotos = true
            try {
                scannedFiles = scanDeviceImportablePhotos(context.applicationContext)
            } finally {
                scanningPhotos = false
            }
        }
    }
    LaunchedEffect(projectEntries, launchMode) {
        projectMetaMap = loadDeskProjectMetaMap(context.applicationContext, projectEntries)
    }

    fun triggerFolderScan() {
        showScanSheet = true
        if (scanningPhotos) return
        scope.launch {
            scanningPhotos = true
            try {
                scannedFiles = scanDeviceImportablePhotos(context.applicationContext)
            } finally {
                scanningPhotos = false
            }
        }
    }

    val modeFilteredEntries = remember(projectEntries, launchMode, batchPasteMode) {
        projectEntries.filter { entry ->
            val modeMatch = when (launchMode) {
                FastEditLaunchMode.Premiere -> entry.kind == "film"
                FastEditLaunchMode.Photoshop, FastEditLaunchMode.Lightroom -> false
                FastEditLaunchMode.All -> true
            }
            modeMatch && (!batchPasteMode || entry.kind == "photo")
        }
    }

    DeskHomeScaffold(
        editorTitle = editorTitle,
        launchMode = launchMode,
        onBack = onBack,
        headerActions = {
            when (launchMode) {
                FastEditLaunchMode.Premiere -> {
                    Box(
                        modifier = Modifier
                            .size(width = 34.dp, height = 28.dp)
                            .clip(RoundedCornerShape(8.dp))
                            .background(Color(0xFF1D1036))
                            .border(1.dp, Color(0xFFA78BFA), RoundedCornerShape(8.dp)),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = "Vd",
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Bold,
                            color = Color(0xFFC4B5FD),
                        )
                    }
                    DeskHeaderIconButton(
                        description = "ファイルを参照",
                        enabled = !busy,
                        onClick = onImportFile,
                    ) {
                        FilmIconImage(FilmIcon.File, modifier = Modifier.size(20.dp))
                    }
                    DeskHeaderIconButton(
                        description = "空クリップで新規",
                        enabled = !busy,
                        onClick = onCreateBlankFilm,
                    ) {
                        DeskVectorIcon(DeskIconKind.BlankClip, modifier = Modifier.size(20.dp))
                    }
                }
                FastEditLaunchMode.Photoshop -> {
                    Box(
                        modifier = Modifier
                            .size(width = 34.dp, height = 28.dp)
                            .clip(RoundedCornerShape(8.dp))
                            .background(Color(0xFF001E36))
                            .border(1.dp, Color(0xFF31A8FF), RoundedCornerShape(8.dp)),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = "Pd",
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Bold,
                            color = Color(0xFF31A8FF),
                        )
                    }
                    DeskHeaderIconButton(
                        description = "制作設定",
                        enabled = !busy,
                        testTagName = "photodesk-preferences-header",
                        onClick = { showPreferencesSheet = true },
                    ) {
                        DeskVectorIcon(DeskIconKind.Preferences, modifier = Modifier.size(20.dp))
                    }
                }
                FastEditLaunchMode.Lightroom -> {
                    Box(
                        modifier = Modifier
                            .size(width = 34.dp, height = 28.dp)
                            .clip(RoundedCornerShape(8.dp))
                            .background(Color(0xFF001E36))
                            .border(1.dp, Color(0xFF2979FF), RoundedCornerShape(8.dp)),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = "Ld",
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Bold,
                            color = Color(0xFF2979FF),
                        )
                    }
                    DeskHeaderIconButton(
                        description = "環境設定",
                        enabled = !busy,
                        testTagName = "lightdesk-preferences-header",
                        onClick = { showPreferencesSheet = true },
                    ) {
                        DeskVectorIcon(DeskIconKind.Preferences, modifier = Modifier.size(20.dp))
                    }
                }
                FastEditLaunchMode.All -> {
                    DeskHeaderIconButton(
                        description = "制作設定",
                        enabled = !busy,
                        onClick = { showPreferencesSheet = true },
                    ) {
                        DeskVectorIcon(DeskIconKind.Preferences, modifier = Modifier.size(20.dp))
                    }
                }
            }
        },
    ) {
        // 1. メイン取り込みガラスカード
        if (!batchPasteMode) {
        item(key = "desk-import-card") {
            DeskStaggeredItem(0) {
                val importTitle = when {
                    hasFile -> "別のファイルを参照"
                    launchMode == FastEditLaunchMode.Photoshop || launchMode == FastEditLaunchMode.Lightroom -> "画像を開く"
                    else -> "ファイルを参照"
                }
                val tokens = when (launchMode) {
                    FastEditLaunchMode.Premiere -> listOf("MP4", "MOV", "IMG")
                    FastEditLaunchMode.Photoshop -> listOf("PNG", "JPEG", "WEBP")
                    FastEditLaunchMode.Lightroom -> listOf("DNG", "JPEG", "WEBP")
                    FastEditLaunchMode.All -> listOf("VIDEO", "IMAGE", "AUDIO")
                }
                DeskImportGlassCard(
                    title = importTitle,
                    formatTokens = tokens,
                    enabled = !busy,
                    onClick = onImportFile,
                )
            }
        }

        // 2. デスク別クイックアクションタイル行
        if (!hasFile && (launchMode == FastEditLaunchMode.Photoshop || launchMode == FastEditLaunchMode.Lightroom) && scannedFiles.isNotEmpty()) {
            item(key = "desk-recent-photos-strip") {
                DeskStaggeredItem(1) {
                    DeskQuickPhotoStrip(
                        title = if (launchMode == FastEditLaunchMode.Photoshop) "写真を選択して開始" else "端末の写真から開く",
                        allPhotosTag = if (launchMode == FastEditLaunchMode.Photoshop) "photodesk-all-photos" else "lightdesk-all-photos",
                        files = scannedFiles.take(12),
                        enabled = !busy,
                        onOpenAllPhotos = onCreatePhotoFromPhotos,
                        onOpenScannedPhoto = { scanned -> onOpenScannedPhoto(scanned, preferences) },
                    )
                }
            }
        }
        item(key = "desk-quick-actions") {
            DeskStaggeredItem(if ((launchMode == FastEditLaunchMode.Photoshop || launchMode == FastEditLaunchMode.Lightroom) && scannedFiles.isNotEmpty()) 2 else 1) {
                when (launchMode) {
                    FastEditLaunchMode.Premiere -> {
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            DeskActionTile(
                                label = "空クリップで新規",
                                badge = "16:9 · 00:03",
                                enabled = !busy,
                                testTagName = "videodesk-new-blank-clip",
                                icon = { DeskVectorIcon(DeskIconKind.BlankClip) },
                                onClick = onCreateBlankFilm,
                            )
                            DeskActionTile(
                                label = "写真から作成",
                                enabled = !busy,
                                testTagName = "fastedit-create-photo",
                                icon = { DeskVectorIcon(DeskIconKind.PhotoLibrary) },
                                onClick = onCreatePhotoFromPhotos,
                            )
                            DeskActionTile(
                                label = "カメラで撮影",
                                enabled = !busy,
                                testTagName = "photo-camera-entry",
                                semanticsLabel = "カメラで撮影",
                                icon = { DeskVectorIcon(DeskIconKind.Camera) },
                                onClick = onOpenCamera,
                            )
                        }
                    }
                    FastEditLaunchMode.Photoshop -> {
                        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            Text(
                                text = "クイックアクションから開始",
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.SemiBold,
                                color = Color.White.copy(alpha = 0.88f),
                                modifier = Modifier.padding(horizontal = 4.dp),
                            )
                            Row(
                                Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                            ) {
                                DeskActionTile(
                                    label = "新規キャンバス",
                                    badge = "PNG",
                                    enabled = !busy,
                                    testTagName = "photodesk-new-canvas",
                                    icon = { DeskVectorIcon(DeskIconKind.NewCanvas) },
                                    onClick = { showNewCanvasSheet = true },
                                )
                                DeskActionTile(
                                    label = "写真から作成",
                                    enabled = !busy,
                                    testTagName = "fastedit-create-photo",
                                    icon = { DeskVectorIcon(DeskIconKind.PhotoLibrary) },
                                    onClick = onCreatePhotoFromPhotos,
                                )
                                DeskActionTile(
                                    label = "制作設定",
                                    enabled = !busy,
                                    testTagName = "photodesk-preferences",
                                    icon = { DeskVectorIcon(DeskIconKind.Preferences) },
                                    onClick = { showPreferencesSheet = true },
                                )
                            }
                        }
                    }
                    FastEditLaunchMode.Lightroom -> {
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            DeskActionTile(
                                label = "カメラ撮影",
                                badge = "HDR / PRO",
                                enabled = !busy,
                                testTagName = "photo-camera-entry",
                                semanticsLabel = "カメラで撮影",
                                icon = { DeskVectorIcon(DeskIconKind.Camera) },
                                onClick = onOpenCamera,
                            )
                            DeskActionTile(
                                label = "フォルダスキャン",
                                badge = if (scannedFiles.isNotEmpty()) "${scannedFiles.size} 件" else "RAW / IMG",
                                enabled = !busy,
                                testTagName = "lightdesk-scan-folder",
                                icon = { DeskVectorIcon(DeskIconKind.ScanFolder) },
                                onClick = ::triggerFolderScan,
                            )
                            DeskActionTile(
                                label = "環境設定",
                                enabled = !busy,
                                testTagName = "lightdesk-preferences",
                                icon = { DeskVectorIcon(DeskIconKind.Preferences) },
                                onClick = { showPreferencesSheet = true },
                            )
                        }
                    }
                    FastEditLaunchMode.All -> {
                        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                DeskActionTile(
                                    label = "写真から作成",
                                    enabled = !busy,
                                    testTagName = "fastedit-create-photo",
                                    icon = { DeskVectorIcon(DeskIconKind.PhotoLibrary) },
                                    onClick = onCreatePhotoFromPhotos,
                                )
                                DeskActionTile(
                                    label = "カメラで撮影",
                                    enabled = !busy,
                                    testTagName = "photo-camera-entry",
                                    semanticsLabel = "カメラで撮影",
                                    icon = { DeskVectorIcon(DeskIconKind.Camera) },
                                    onClick = onOpenCamera,
                                )
                            }
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                DeskActionTile(
                                    label = "新規キャンバス",
                                    badge = "PNG",
                                    enabled = !busy,
                                    testTagName = "photodesk-new-canvas",
                                    icon = { DeskVectorIcon(DeskIconKind.NewCanvas) },
                                    onClick = { showNewCanvasSheet = true },
                                )
                                DeskActionTile(
                                    label = "空クリップで新規",
                                    badge = "16:9 · 00:03",
                                    enabled = !busy,
                                    testTagName = "videodesk-new-blank-clip",
                                    icon = { DeskVectorIcon(DeskIconKind.BlankClip) },
                                    onClick = onCreateBlankFilm,
                                )
                            }
                        }
                    }
                }
            }
        }
        }

        // 3. 一括調整貼り付け・プロジェクト一覧（Videodesk / 汎用モードのみ表示。Photodesk / Lightdesk では最近のファイルを非表示）
        val showSavedProjectsSection = launchMode == FastEditLaunchMode.Premiere || launchMode == FastEditLaunchMode.All
        if (!hasFile && showSavedProjectsSection && batchPasteMode) {
            item(key = "photo-adjustment-batch-controls") {
                Column(
                    Modifier
                        .fillMaxWidth()
                        .readableGlassCard(22.dp)
                        .editorSpecularRim(RoundedCornerShape(22.dp), EditorAccent)
                        .padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            "貼り付け先 ${selectedBatchProjects.size}件",
                            Modifier.weight(1f),
                            style = MaterialTheme.typography.titleMedium,
                            color = Color.White,
                        )
                        TextButton(onClick = onCancelBatchPaste, enabled = !busy) { Text("キャンセル") }
                    }
                    adjustmentClipboard?.let { clipboard ->
                        PhotoAdjustmentCopyControls(
                            source = clipboard.sourceDocument,
                            available = clipboard.groups,
                            selected = batchPasteGroups,
                            onSelectedChange = onBatchGroupsChange,
                            prefix = "photo-batch-paste",
                        )
                    }
                    Button(
                        onClick = onConfirmBatchPaste,
                        enabled = !busy && selectedBatchProjects.isNotEmpty() && batchPasteGroups.isNotEmpty(),
                        modifier = Modifier.fillMaxWidth().testTag("photo-batch-paste-open-confirm"),
                    ) { Text("貼り付け") }
                }
            }
        } else if (!hasFile && showSavedProjectsSection && adjustmentClipboard != null &&
            launchMode != FastEditLaunchMode.Premiere &&
            projectEntries.any { it.kind == "photo" }
        ) {
            item(key = "photo-adjustment-batch-entry") {
                Box(
                    Modifier
                        .fillMaxWidth()
                        .readableGlassCard(18.dp)
                        .padding(horizontal = 8.dp, vertical = 2.dp),
                ) {
                    TextButton(
                        onClick = onStartBatchPaste,
                        enabled = !busy,
                        modifier = Modifier.fillMaxWidth().testTag("photo-batch-paste-start"),
                    ) { Text("複数の写真へ貼り付け") }
                }
            }
        }

        // 4. プロジェクト一覧セクション（Videodesk / 汎用モードのみ）
        if (!hasFile && showSavedProjectsSection) {
            val displayedEntries = modeFilteredEntries
            if (displayedEntries.isNotEmpty()) {
                item(key = "desk-projects-header") {
                    val tnumStyle = remember { TextStyle(fontFeatureSettings = "tnum") }
                    Row(
                        Modifier.fillMaxWidth().padding(horizontal = 4.dp, vertical = 2.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Text(
                            text = "プロジェクト",
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.SemiBold,
                            color = Color.White.copy(alpha = 0.88f),
                        )
                        Text(
                            text = "${displayedEntries.size}",
                            style = tnumStyle,
                            fontSize = 12.sp,
                            color = EditorTextSecondary,
                        )
                    }
                }
                itemsIndexed(displayedEntries, key = { _, entry -> "project-${entry.id}" }) { index, entry ->
                    DeskStaggeredItem((index + 2).coerceAtMost(8)) {
                        DeskProjectCard(
                            entry = entry,
                            meta = projectMetaMap[entry.id],
                            enabled = !busy,
                            batchPasteMode = batchPasteMode,
                            selectedForBatch = entry.id in selectedBatchProjects,
                            onToggleBatch = { checked -> onToggleBatchProject(entry.id, checked) },
                            onOpen = { onOpenProject(entry) },
                            onRename = { onRenameProject(entry) },
                            onDuplicate = { onDuplicateProject(entry) },
                            onDelete = { deleteTarget = entry },
                        )
                    }
                }
            } else {
                item(key = "desk-empty-projects") {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .readableGlassCard(22.dp)
                            .padding(horizontal = 18.dp, vertical = 20.dp)
                            .testTag("desk-empty-projects"),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Text(
                            text = "プロジェクトがありません",
                            style = MaterialTheme.typography.titleSmall,
                            color = Color.White.copy(alpha = 0.88f),
                        )
                    }
                }
            }
        }

        // 6. 音声編集中などの追加コンテンツ・処理中・メッセージ
        extraContent()

        if (busy) {
            item(key = "desk-busy-indicator") {
                Column(
                    Modifier
                        .fillMaxWidth()
                        .readableGlassCard(18.dp)
                        .padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    LinearProgressIndicator(Modifier.fillMaxWidth())
                    Text("処理中…", color = Color.White, fontSize = 13.sp)
                }
            }
        }

        message?.let { statusMessage ->
            item(key = "desk-status-message") {
                Box(
                    Modifier
                        .fillMaxWidth()
                        .readableGlassCard(16.dp)
                        .padding(horizontal = 16.dp, vertical = 12.dp),
                ) {
                    Text(statusMessage, color = Color.White, fontSize = 13.sp)
                }
            }
        }
    }

    if (showNewCanvasSheet) {
        PhotoNewCanvasSheet(
            onDismiss = { showNewCanvasSheet = false },
            onCreate = { width, height, background ->
                showNewCanvasSheet = false
                onCreateNewCanvas(width, height, background)
            },
        )
    }

    if (showPreferencesSheet) {
        PhotoPreferencesSheet(
            preferences = preferences,
            onPreferencesChange = { updated ->
                preferences = updated
                scope.launch { preferencesStore.save(updated) }
            },
            onDismiss = { showPreferencesSheet = false },
        )
    }

    if (showScanSheet) {
        LightdeskScanResultsSheet(
            scannedFiles = scannedFiles,
            scanning = scanningPhotos,
            onRescan = ::triggerFolderScan,
            onPickFile = { scanned ->
                showScanSheet = false
                onOpenScannedPhoto(scanned, preferences)
            },
            onBrowseStorage = onImportFile,
            onDismiss = { showScanSheet = false },
        )
    }

    deleteTarget?.let { target ->
        AlertDialog(
            onDismissRequest = { if (!busy) deleteTarget = null },
            title = { Text("プロジェクトを削除") },
            text = { Text("「${target.name}」を削除します。元ファイルは保持されます。") },
            confirmButton = {
                TextButton(
                    onClick = {
                        val toDelete = target
                        deleteTarget = null
                        onDeleteProject(toDelete)
                    },
                    enabled = !busy,
                ) { Text("削除", color = Color(0xFFFF7B7B)) }
            },
            dismissButton = {
                TextButton(onClick = { deleteTarget = null }, enabled = !busy) { Text("キャンセル") }
            },
        )
    }
}


/** ホームカード内のプロジェクト表示用サマリー情報。 */
internal data class DeskProjectMeta(
    val formatLabel: String,
    val detailLabel: String,
    val durationMillis: Long = 0L,
    val assetUri: String? = null,
    val sourceUri: String? = null,
)

/** デスクホーム画面の共通描画枠。Liquid Glass 用共有背景と段階的モーションを提供する。 */
@Composable
internal fun DeskHomeScaffold(
    editorTitle: String,
    launchMode: FastEditLaunchMode,
    onBack: () -> Unit,
    headerActions: @Composable RowScope.() -> Unit = {},
    content: LazyListScope.() -> Unit,
) {
    EssentialTheme(darkTheme = true) {
        val accentTint = when (launchMode) {
            FastEditLaunchMode.Premiere -> Color(0xFF4A90E2)
            FastEditLaunchMode.Photoshop -> Color(0xFF638DFF)
            FastEditLaunchMode.Lightroom -> Color(0xFF56A3D9)
            FastEditLaunchMode.All -> EditorAccent
        }
        GlassBackdropScope(
            modifier = Modifier.fillMaxSize(),
            background = {
                Box(
                    Modifier
                        .fillMaxSize()
                        .background(EditorBackground)
                        .background(
                            Brush.radialGradient(
                                colors = listOf(
                                    accentTint.copy(alpha = 0.22f),
                                    accentTint.copy(alpha = 0.06f),
                                    Color.Transparent,
                                ),
                                center = Offset(240f, 180f),
                                radius = 920f,
                            ),
                        )
                        .background(
                            Brush.radialGradient(
                                colors = listOf(
                                    Color(0xFF2B4670).copy(alpha = 0.16f),
                                    Color.Transparent,
                                ),
                                center = Offset(860f, 1280f),
                                radius = 820f,
                            ),
                        ),
                )
            },
        ) {
            CompositionLocalProvider(LocalContentColor provides Color.White) {
                LazyColumn(
                    modifier = Modifier
                        .fixedHeaderMask()
                        .fillMaxSize()
                        .editorEdgeToEdgeInsets(includeTop = false, includeBottom = false)
                        .elasticListEdges(),
                    contentPadding = PaddingValues(
                        start = 20.dp,
                        top = 14.dp,
                        end = 20.dp,
                        bottom = 14.dp + WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding(),
                    ),
                    verticalArrangement = Arrangement.spacedBy(14.dp),
                ) {
                    fixedHeader {
                        FeatureHeader(
                            title = editorTitle,
                            onBack = onBack,
                            actions = headerActions,
                        )
                    }
                    content()
                }
            }
        }
    }
}

/** 段階的な時間差でカードを滑らかに出現させるモーションコンテナ。 */
@Composable
internal fun DeskStaggeredItem(
    index: Int,
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit,
) {
    val motionScale = LocalSystemMotionScale.current
    val progress = remember { Animatable(if (motionScale <= 0f) 1f else 0f) }
    LaunchedEffect(motionScale) {
        if (motionScale <= 0f) {
            progress.snapTo(1f)
        } else if (progress.value < 1f) {
            val staggerMs = scaledMotionDurationMillis((index.coerceIn(0, 10) * 22), motionScale).toLong()
            if (staggerMs > 0L) delay(staggerMs)
            progress.animateTo(
                targetValue = 1f,
                animationSpec = spring(
                    dampingRatio = 0.88f,
                    stiffness = scaledSpringStiffness(420f, motionScale),
                ),
            )
        }
    }
    Box(
        modifier = modifier.graphicsLayer {
            val v = progress.value.coerceIn(0f, 1f)
            alpha = v
            translationY = (1f - v) * 18f
            val scale = 0.985f + 0.015f * v
            scaleX = scale
            scaleY = scale
        },
    ) {
        content()
    }
}

/** 3デスク別のメイン取り込みガラスカード。テスト必須要素（testTag, ↑, ラベル）を維持する。 */
@Composable
internal fun DeskImportGlassCard(
    title: String,
    formatTokens: List<String>,
    enabled: Boolean,
    onClick: () -> Unit,
) {
    val interaction = remember { MutableInteractionSource() }
    val shape = RoundedCornerShape(24.dp)
    Box(
        Modifier
            .fillMaxWidth()
            .heightIn(min = 144.dp)
            .testTag("fastedit-import-file")
            .editorPressMotion(interaction, enabled, pressedScale = 0.975f, label = "参照カードの押下")
            .readableGlassCard(shape)
            .drawWithCache {
                val stroke = Stroke(
                    width = 1.2.dp.toPx(),
                    pathEffect = PathEffect.dashPathEffect(floatArrayOf(7.dp.toPx(), 5.dp.toPx())),
                )
                onDrawWithContent {
                    drawContent()
                    drawRoundRect(
                        color = Color.White.copy(alpha = 0.28f),
                        cornerRadius = CornerRadius(24.dp.toPx()),
                        style = stroke,
                    )
                }
            }
            .clickable(
                enabled = enabled,
                interactionSource = interaction,
                indication = LocalIndication.current,
                role = Role.Button,
                onClick = onClick,
            )
            .padding(horizontal = 20.dp, vertical = 18.dp),
        contentAlignment = Alignment.Center,
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Box(
                Modifier
                    .size(50.dp)
                    .liquidGlass(CircleShape, sampleBackdrop = false)
                    .editorSpecularRim(CircleShape, EditorAccent),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    "↑",
                    style = MaterialTheme.typography.headlineMedium,
                    color = Color.White,
                )
            }
            Text(
                text = title,
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
                color = Color.White,
            )
            if (formatTokens.isNotEmpty()) {
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    formatTokens.forEach { token ->
                        DeskTokenPill(token)
                    }
                }
            }
        }
    }
}

/** ガラスタイルの横並びクイックアクションボタン。 */
@Composable
internal fun RowScope.DeskActionTile(
    label: String,
    badge: String? = null,
    enabled: Boolean = true,
    testTagName: String? = null,
    semanticsLabel: String? = null,
    icon: @Composable () -> Unit,
    onClick: () -> Unit,
) {
    val interaction = remember { MutableInteractionSource() }
    val shape = RoundedCornerShape(18.dp)
    val tnumStyle = remember { TextStyle(fontFeatureSettings = "tnum") }
    Column(
        modifier = Modifier
            .weight(1f)
            .heightIn(min = 96.dp)
            .then(if (testTagName != null) Modifier.testTag(testTagName) else Modifier)
            .then(if (semanticsLabel != null) Modifier.semantics { contentDescription = semanticsLabel } else Modifier)
            .editorPressMotion(interaction, enabled, pressedScale = 0.97f, label = label)
            .readableGlassCard(shape)
            .editorSpecularRim(shape)
            .clickable(
                enabled = enabled,
                interactionSource = interaction,
                indication = LocalIndication.current,
                role = Role.Button,
                onClick = onClick,
            )
            .padding(horizontal = 10.dp, vertical = 12.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterVertically),
    ) {
        icon()
        Text(
            text = label,
            fontSize = 12.sp,
            fontWeight = FontWeight.Medium,
            color = if (enabled) Color.White else EditorTextSecondary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        if (badge != null) {
            Text(
                text = badge,
                style = tnumStyle,
                fontSize = 10.sp,
                color = EditorAccent.copy(alpha = 0.92f),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
internal fun DeskTokenPill(label: String, modifier: Modifier = Modifier) {
    val tnumStyle = remember { TextStyle(fontFeatureSettings = "tnum") }
    Box(
        modifier = modifier
            .clip(RoundedCornerShape(999.dp))
            .background(Color.White.copy(alpha = 0.1f))
            .border(0.8.dp, Color.White.copy(alpha = 0.22f), RoundedCornerShape(999.dp))
            .padding(horizontal = 8.dp, vertical = 2.dp),
    ) {
        Text(
            text = label,
            style = tnumStyle,
            fontSize = 10.sp,
            fontWeight = FontWeight.Medium,
            color = Color.White.copy(alpha = 0.88f),
        )
    }
}

/** ヘッダ右上に置くコンパクトなガラスアイコンボタン。 */
@Composable
internal fun DeskHeaderIconButton(
    description: String,
    enabled: Boolean = true,
    testTagName: String? = null,
    onClick: () -> Unit,
    icon: @Composable () -> Unit,
) {
    val interaction = remember { MutableInteractionSource() }
    Box(
        modifier = Modifier
            .size(44.dp)
            .then(if (testTagName != null) Modifier.testTag(testTagName) else Modifier)
            .editorPressMotion(interaction, enabled, pressedScale = 0.95f, label = description)
            .liquidGlass(CircleShape)
            .clickable(
                enabled = enabled,
                interactionSource = interaction,
                indication = LocalIndication.current,
                role = Role.Button,
                onClick = onClick,
            )
            .semantics { contentDescription = description },
        contentAlignment = Alignment.Center,
    ) {
        icon()
    }
}

/** プロジェクト一覧のガラスカード。時間・形式・解像度・更新日時を tnum で整列表示する。 */
@Composable
internal fun DeskProjectCard(
    entry: EditorProjectEntry,
    meta: DeskProjectMeta?,
    enabled: Boolean,
    batchPasteMode: Boolean,
    selectedForBatch: Boolean,
    onToggleBatch: (Boolean) -> Unit,
    onOpen: () -> Unit,
    onRename: () -> Unit,
    onDuplicate: () -> Unit,
    onDelete: () -> Unit,
) {
    val tnumStyle = remember { TextStyle(fontFeatureSettings = "tnum") }
    val shape = RoundedCornerShape(20.dp)
    if (batchPasteMode) {
        val interaction = remember { MutableInteractionSource() }
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .editorPressMotion(interaction, enabled, pressedScale = 0.98f, label = entry.name)
                .readableGlassCard(shape)
                .then(
                    if (selectedForBatch) Modifier.border(1.4.dp, EditorAccent, shape)
                    else Modifier.editorSpecularRim(shape),
                )
                .clickable(
                    enabled = enabled,
                    interactionSource = interaction,
                    indication = LocalIndication.current,
                    onClick = { onToggleBatch(!selectedForBatch) },
                )
                .padding(horizontal = 14.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Checkbox(
                checked = selectedForBatch,
                onCheckedChange = onToggleBatch,
                enabled = enabled,
                modifier = Modifier.testTag("photo-batch-target-${entry.id}"),
            )
            Column(Modifier.weight(1f)) {
                Text(
                    text = entry.name,
                    style = MaterialTheme.typography.titleSmall,
                    color = Color.White,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.semantics { contentDescription = "貼り付け先 ${entry.name}" },
                )
                Text(
                    text = buildDeskProjectSubtitle(entry, meta),
                    style = tnumStyle,
                    fontSize = 11.sp,
                    color = EditorTextSecondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        return
    }

    var menuExpanded by remember(entry.id) { mutableStateOf(false) }
    val interaction = remember { MutableInteractionSource() }
    val thumb = rememberDeskThumbnail(meta?.assetUri, 128)
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .editorPressMotion(interaction, enabled, pressedScale = 0.98f, label = entry.name)
            .readableGlassCard(shape)
            .editorSpecularRim(shape)
            .clickable(
                enabled = enabled,
                interactionSource = interaction,
                indication = LocalIndication.current,
                role = Role.Button,
                onClick = onOpen,
            )
            .semantics { contentDescription = "プロジェクトを開く ${entry.name}" }
            .padding(start = 14.dp, end = 6.dp, top = 12.dp, bottom = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Box(
            Modifier
                .size(48.dp)
                .clip(RoundedCornerShape(12.dp))
                .background(Color.White.copy(alpha = 0.08f))
                .border(0.8.dp, Color.White.copy(alpha = 0.16f), RoundedCornerShape(12.dp)),
            contentAlignment = Alignment.Center,
        ) {
            if (thumb != null) {
                Image(
                    bitmap = thumb.asImageBitmap(),
                    contentDescription = null,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize(),
                )
            } else if (entry.kind == "film") {
                DeskVectorIcon(DeskIconKind.FilmStrip, modifier = Modifier.size(22.dp))
            } else {
                DeskVectorIcon(DeskIconKind.PhotoFrame, modifier = Modifier.size(22.dp))
            }
        }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Text(
                text = entry.name,
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.Medium,
                color = Color.White,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                meta?.formatLabel?.let { format ->
                    DeskTokenPill(format)
                }
                Text(
                    text = buildDeskProjectSubtitle(entry, meta),
                    style = tnumStyle,
                    fontSize = 11.sp,
                    color = Color.White.copy(alpha = 0.68f),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        Box {
            IconButton(
                onClick = { menuExpanded = true },
                enabled = enabled,
                modifier = Modifier.semantics { contentDescription = "プロジェクト操作 ${entry.name}" },
            ) {
                Text("⋮", style = MaterialTheme.typography.titleLarge, color = Color.White.copy(alpha = 0.85f))
            }
            DropdownMenu(expanded = menuExpanded, onDismissRequest = { menuExpanded = false }) {
                DropdownMenuItem(
                    text = { Text("開く") },
                    onClick = {
                        menuExpanded = false
                        onOpen()
                    },
                )
                DropdownMenuItem(
                    text = { Text("名前を変更") },
                    onClick = {
                        menuExpanded = false
                        onRename()
                    },
                )
                DropdownMenuItem(
                    text = { Text("複製") },
                    onClick = {
                        menuExpanded = false
                        onDuplicate()
                    },
                )
                DropdownMenuItem(
                    text = { Text("削除", color = Color(0xFFFF7B7B)) },
                    onClick = {
                        menuExpanded = false
                        onDelete()
                    },
                )
            }
        }
    }
}

/** プロジェクトカードのサブタイトル文字列（時間・解像度・更新日時）を生成する。 */
private fun buildDeskProjectSubtitle(entry: EditorProjectEntry, meta: DeskProjectMeta?): String {
    val parts = mutableListOf<String>()
    if (meta != null) {
        if (entry.kind == "film" && meta.durationMillis > 0L) {
            parts += formatDeskDuration(meta.durationMillis)
        }
        if (meta.detailLabel.isNotBlank()) {
            parts += meta.detailLabel
        }
    }
    parts += formatDeskModifiedTime(entry.modified)
    return parts.joinToString("  ·  ")
}

internal fun formatDeskDuration(durationMillis: Long): String {
    val totalTenths = (durationMillis.coerceAtLeast(0L) / 100L)
    val tenths = (totalTenths % 10L).toInt()
    val totalSeconds = (totalTenths / 10L).toInt()
    val minutes = totalSeconds / 60
    val seconds = totalSeconds % 60
    return String.format(Locale.JAPAN, "%02d:%02d.%d", minutes, seconds, tenths)
}

internal fun formatDeskModifiedTime(epochMillis: Long): String {
    if (epochMillis <= 0L) return "--"
    val formatter = SimpleDateFormat("MM/dd HH:mm", Locale.JAPAN)
    return formatter.format(Date(epochMillis))
}

/** プロジェクト一覧の manifest.json から形式・長さ・解像度を軽量読み込みする。 */
internal suspend fun loadDeskProjectMetaMap(
    context: Context,
    entries: List<EditorProjectEntry>,
): Map<String, DeskProjectMeta> = withContext(Dispatchers.IO) {
    val root = File(context.filesDir, "fast-edit-projects")
    val result = LinkedHashMap<String, DeskProjectMeta>(entries.size)
    for (entry in entries) {
        val manifestFile = File(File(root, entry.id), "manifest.json")
        if (!manifestFile.isFile) continue
        val parsed = runCatching {
            val json = JSONObject(manifestFile.readText(Charsets.UTF_8))
            val payload = json.optJSONObject("payload") ?: return@runCatching null
            if (entry.kind == "film") {
                val clips = payload.optJSONArray("clips")
                var firstMime = ""
                var firstName = ""
                var width = 0
                var height = 0
                var firstAssetUri: String? = null
                var firstSourceUri: String? = null
                val clipDurations = ArrayList<Long>(clips?.length() ?: 0)
                val clipTransitions = ArrayList<Pair<String, Long>>(clips?.length() ?: 0)
                if (clips != null) {
                    for (i in 0 until clips.length()) {
                        val clip = clips.optJSONObject(i) ?: continue
                        val fileJson = clip.optJSONObject("file") ?: continue
                        val settingsJson = clip.optJSONObject("settings")
                        val freezeJson = clip.optJSONObject("freeze")
                        val rawDuration = freezeJson?.optLong("duration", fileJson.optLong("duration", 0L))
                            ?: fileJson.optLong("duration", 0L)
                        val start = settingsJson?.optDouble("start", 0.0)?.toFloat() ?: 0f
                        val end = settingsJson?.optDouble("end", 1.0)?.toFloat() ?: 1f
                        val speed = (settingsJson?.optDouble("speed", 1.0)?.toFloat() ?: 1f)
                            .coerceIn(FILM_SPEED_MINIMUM, FILM_SPEED_MAXIMUM)
                        val speedKeyframesArray = settingsJson?.optJSONArray("speedKeyframes")
                        val speedKeyframes = if (speedKeyframesArray != null && speedKeyframesArray.length() > 0) {
                            List(speedKeyframesArray.length()) { k ->
                                val item = speedKeyframesArray.getJSONObject(k)
                                FilmSpeedKeyframe(
                                    sourceMillis = item.getLong("time"),
                                    speed = item.optDouble("speed", 1.0).toFloat(),
                                )
                            }
                        } else emptyList()
                        val startMs = (start * rawDuration).toLong()
                        val endMs = (end * rawDuration).toLong()
                        val clipDuration = if (speedKeyframes.isNotEmpty() && endMs > startMs) {
                            runCatching { filmSpeedOutputDuration(startMs, endMs, speedKeyframes, speed) }
                                .getOrElse { (((endMs - startMs) / speed.toDouble()).roundToLong()).coerceAtLeast(1L) }
                        } else {
                            (((endMs - startMs) / speed.toDouble()).roundToLong()).coerceAtLeast(1L)
                        }
                        clipDurations += clipDuration
                        clipTransitions += (clip.optString("transition", FilmTransition.Cut.name) to clip.optLong("transitionMillis", 300L))
                        if (i == 0) {
                            firstMime = fileJson.optString("mime")
                            firstName = fileJson.optString("name")
                            width = fileJson.optInt("width", 0)
                            height = fileJson.optInt("height", 0)
                        }
                        if (firstAssetUri == null) {
                            val assetCandidate = clip.optJSONObject("sourcePhoto")?.optString("asset").orEmpty()
                                .ifBlank { fileJson.optString("asset") }
                            if (assetCandidate.isNotBlank()) {
                                firstAssetUri = Uri.fromFile(File(File(root, entry.id), assetCandidate)).toString()
                            }
                        }
                        if (firstSourceUri == null) {
                            val srcCandidate = fileJson.optString("sourceUri").takeIf { it.isNotBlank() }
                            if (srcCandidate != null) firstSourceUri = srcCandidate
                        }
                    }
                }
                var totalDuration = 0L
                for (i in clipDurations.indices) {
                    val overlap = if (i < clipDurations.lastIndex) {
                        val (trName, trMillis) = clipTransitions[i]
                        if (trName == FilmTransition.Cut.name) 0L
                        else {
                            val maxOverlap = minOf(clipDurations[i], clipDurations[i + 1]) / 2L
                            if (maxOverlap < FILM_TRANSITION_MINIMUM_MILLIS) 0L
                            else trMillis.coerceIn(FILM_TRANSITION_MINIMUM_MILLIS, maxOverlap)
                        }
                    } else 0L
                    totalDuration += (clipDurations[i] - overlap)
                }
                val format = resolveMediaFormatToken(firstMime, firstName, isFilm = true)
                val resolution = if (width > 0 && height > 0) "${width}×${height}" else ""
                val clipCount = clips?.length() ?: 0
                val detail = listOfNotNull(
                    resolution.takeIf { it.isNotEmpty() },
                    if (clipCount > 1) "${clipCount}クリップ" else null,
                ).joinToString(" · ")
                DeskProjectMeta(format, detail, totalDuration, firstAssetUri, firstSourceUri)
            } else {
                val fileJson = payload.optJSONObject("file")
                val mime = fileJson?.optString("mime").orEmpty()
                val name = fileJson?.optString("name").orEmpty()
                val width = fileJson?.optInt("width", 0) ?: 0
                val height = fileJson?.optInt("height", 0) ?: 0
                val assetName = fileJson?.optString("asset").orEmpty()
                val assetUri = assetName.takeIf { it.isNotBlank() }?.let {
                    Uri.fromFile(File(File(root, entry.id), it)).toString()
                }
                val sourceUri = fileJson?.optString("sourceUri")?.takeIf { it.isNotBlank() }
                val docJson = payload.optJSONObject("document")
                val layerCount = (docJson?.optJSONArray("layers")?.length() ?: 0) +
                    (docJson?.optJSONArray("texts")?.length() ?: 0)
                val format = resolveMediaFormatToken(mime, name, isFilm = false)
                val resolution = if (width > 0 && height > 0) "${width}×${height}" else ""
                val detail = listOfNotNull(
                    resolution.takeIf { it.isNotEmpty() },
                    if (layerCount > 0) "${layerCount}レイヤー" else null,
                ).joinToString(" · ")
                DeskProjectMeta(format, detail, 0L, assetUri, sourceUri)
            }
        }.getOrNull()
        if (parsed != null) {
            result[entry.id] = parsed
        }
    }
    result
}

private fun resolveMediaFormatToken(mime: String, name: String, isFilm: Boolean): String {
    if (mime == FILM_BLANK_CLIP_MIME_TYPE) return "BLANK"
    val ext = name.substringAfterLast('.', "").uppercase(Locale.ROOT)
    if (ext.isNotBlank() && ext.length <= 5) return ext
    return when {
        mime.contains("png") -> "PNG"
        mime.contains("jpeg") || mime.contains("jpg") -> "JPEG"
        mime.contains("dng") -> "DNG"
        mime.contains("webp") -> "WEBP"
        mime.contains("heic") || mime.contains("heif") -> "HEIF"
        mime.contains("mp4") -> "MP4"
        mime.contains("quicktime") -> "MOV"
        mime.contains("webm") -> "WEBM"
        isFilm -> "VIDEO"
        else -> "IMAGE"
    }
}

/** プロジェクトフォルダを ID 検証のうえ安全に削除する。 */
internal suspend fun deleteEditorProjectEntry(context: Context, id: String) = withContext(Dispatchers.IO) {
    require(id.matches(Regex("[a-f0-9-]{36}"))) { "不正なプロジェクトIDです" }
    val target = File(File(context.filesDir, "fast-edit-projects"), id)
    if (target.exists()) {
        check(target.deleteRecursively()) { "プロジェクトを削除できませんでした" }
    }
}

/** 端末の標準写真フォルダおよびアプリ内画像領域から取り込み可能な写真・RAWを収集する。 */
internal suspend fun scanDeviceImportablePhotos(context: Context): List<File> = withContext(Dispatchers.IO) {
    val dirs = linkedSetOf<File>().apply {
        add(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DCIM))
        add(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_PICTURES))
        add(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS))
        context.getExternalFilesDir(Environment.DIRECTORY_PICTURES)?.let(::add)
        add(File(context.filesDir, "photo-canvases"))
        add(File(context.cacheDir, "photo-canvases"))
    }
    dirs.asSequence()
        .filter { runCatching { it.exists() && it.isDirectory }.getOrDefault(false) }
        .flatMap { runCatching { scanImportablePhotos(it, maxCount = 60) }.getOrDefault(emptyList()).asSequence() }
        .distinctBy { it.absolutePath }
        .sortedByDescending { it.lastModified() }
        .take(80)
        .toList()
}

/** 3デスク専用およびPhotodesk共通の制作・環境設定シート（PhotoPreferencesStoreへ永続保存）。 */
@Composable
internal fun PhotoPreferencesSheet(
    preferences: PhotoPreferences,
    onPreferencesChange: (PhotoPreferences) -> Unit,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    val presetStore = remember(context) { PhotoPresetStore(context.applicationContext) }
    var presets by remember { mutableStateOf<List<PhotoPreset>>(emptyList()) }
    LaunchedEffect(Unit) {
        presets = presetStore.load()
    }
    EditorToolSheet(onDismissRequest = onDismiss) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(max = 560.dp)
                .padding(horizontal = 20.dp, vertical = 10.dp)
                .testTag("photo-preferences-sheet"),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            EditorPanelTitle("環境設定")
            Column(
                modifier = Modifier
                    .weight(1f, fill = false)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
            PreferenceToggleRow(
                label = "ガイドへスナップ",
                checked = preferences.snapToGuides,
                testTag = "photo-pref-snap-guides",
                onCheckedChange = { onPreferencesChange(preferences.copy(snapToGuides = it)) },
            )
            PreferenceToggleRow(
                label = "スタイラスのみで描画",
                checked = preferences.stylusOnlyPainting,
                testTag = "photo-pref-stylus-only",
                onCheckedChange = { onPreferencesChange(preferences.copy(stylusOnlyPainting = it)) },
            )
            PreferenceToggleRow(
                label = "グリッドオーバーレイ",
                checked = preferences.showGridOverlay,
                testTag = "photo-pref-grid-overlay",
                onCheckedChange = { onPreferencesChange(preferences.copy(showGridOverlay = it)) },
            )
            PreferenceToggleRow(
                label = "ヒストグラム表示",
                checked = preferences.showHistogram,
                testTag = "photo-pref-histogram",
                onCheckedChange = { onPreferencesChange(preferences.copy(showHistogram = it)) },
            )
            PreferenceToggleRow(
                label = "クリッピング警告",
                checked = preferences.showClippingWarnings,
                testTag = "photo-pref-clipping",
                onCheckedChange = { onPreferencesChange(preferences.copy(showClippingWarnings = it)) },
            )
            PreferenceToggleRow(
                label = "編集を自動保存",
                checked = preferences.autoSaveEdits,
                testTag = "photo-pref-autosave",
                onCheckedChange = { onPreferencesChange(preferences.copy(autoSaveEdits = it)) },
            )
            PreferenceToggleRow(
                label = "端末写真を自動追加",
                checked = preferences.autoAddPhotos,
                testTag = "photo-pref-autoadd",
                onCheckedChange = { onPreferencesChange(preferences.copy(autoAddPhotos = it)) },
            )
            PreferenceToggleRow(
                label = "部分互換プリセットを隠す",
                checked = preferences.hidePartiallyCompatiblePresets,
                testTag = "photo-pref-hide-partial-presets",
                onCheckedChange = { onPreferencesChange(preferences.copy(hidePartiallyCompatiblePresets = it)) },
            )
            Text("RAW既定値", fontSize = 13.sp, color = Color.White.copy(alpha = 0.85f))
            Row(
                Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                PhotoRawDefaultMode.entries.forEach { modeItem ->
                    val label = when (modeItem) {
                        PhotoRawDefaultMode.AdobeDefault -> "標準"
                        PhotoRawDefaultMode.CameraSettings -> "カメラ設定"
                        PhotoRawDefaultMode.Preset -> "プリセット"
                    }
                    FilterChip(
                        selected = preferences.rawDefaultMode == modeItem,
                        onClick = { onPreferencesChange(preferences.copy(rawDefaultMode = modeItem)) },
                        label = { Text(label) },
                        modifier = Modifier.testTag("photo-pref-raw-${modeItem.name}"),
                    )
                }
            }
            if (preferences.rawDefaultMode == PhotoRawDefaultMode.Preset && presets.isNotEmpty()) {
                Row(
                    Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    presets.forEach { preset ->
                        FilterChip(
                            selected = preferences.rawDefaultPresetId == preset.id,
                            onClick = { onPreferencesChange(preferences.copy(rawDefaultPresetId = preset.id)) },
                            label = { Text(preset.name) },
                            modifier = Modifier.testTag("photo-pref-raw-preset-${preset.id}"),
                        )
                    }
                }
            }
            Spacer(Modifier.height(4.dp))
            }
        }
    }
}

@Composable
private fun PreferenceToggleRow(
    label: String,
    checked: Boolean,
    testTag: String,
    onCheckedChange: (Boolean) -> Unit,
) {
    Row(
        Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Text(label, fontSize = 14.sp, color = Color.White)
        Switch(
            checked = checked,
            onCheckedChange = onCheckedChange,
            modifier = Modifier.testTag(testTag),
        )
    }
}

/** Lightdesk のフォルダスキャン結果選択シート。 */
@Composable
internal fun LightdeskScanResultsSheet(
    scannedFiles: List<File>,
    scanning: Boolean,
    onRescan: () -> Unit,
    onPickFile: (File) -> Unit,
    onBrowseStorage: () -> Unit,
    onDismiss: () -> Unit,
) {
    val tnumStyle = remember { TextStyle(fontFeatureSettings = "tnum") }
    EditorToolSheet(onDismissRequest = onDismiss) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(max = 520.dp)
                .padding(horizontal = 20.dp, vertical = 10.dp)
                .testTag("lightdesk-scan-sheet"),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            EditorPanelTitle("スキャン取り込み")
            Row(
                Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(
                    text = if (scanning) "スキャン中…" else "${scannedFiles.size}件検出",
                    style = tnumStyle,
                    fontSize = 12.sp,
                    color = EditorTextSecondary,
                )
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    TextButton(onClick = onRescan, enabled = !scanning) { Text("再スキャン") }
                    TextButton(onClick = {
                        onDismiss()
                        onBrowseStorage()
                    }) { Text("ファイルを参照") }
                }
            }
            if (scanning) {
                LinearProgressIndicator(Modifier.fillMaxWidth())
            } else if (scannedFiles.isEmpty()) {
                Box(
                    Modifier
                        .fillMaxWidth()
                        .readableGlassCard(16.dp)
                        .padding(16.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text("取り込める写真・RAWが見つかりませんでした", fontSize = 13.sp, color = EditorTextSecondary)
                }
            } else {
                LazyColumn(
                    modifier = Modifier.fillMaxWidth().weight(1f, fill = false),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    itemsIndexed(scannedFiles, key = { _, f -> f.absolutePath }) { _, scanned ->
                        val isRaw = isRawPhotoFile(scanned.name)
                        val sizeMb = scanned.length() / (1024f * 1024f)
                        val interaction = remember { MutableInteractionSource() }
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .editorPressMotion(interaction, label = scanned.name)
                                .readableGlassCard(16.dp)
                                .clickable(
                                    interactionSource = interaction,
                                    indication = LocalIndication.current,
                                    onClick = { onPickFile(scanned) },
                                )
                                .padding(horizontal = 14.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            DeskTokenPill(
                                if (isRaw) "RAW · ${scanned.extension.uppercase(Locale.ROOT)}"
                                else scanned.extension.uppercase(Locale.ROOT).ifBlank { "IMG" },
                            )
                            Column(Modifier.weight(1f)) {
                                Text(scanned.name, color = Color.White, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                Text(
                                    text = "${String.format(Locale.JAPAN, "%.1f MB", sizeMb)} · ${formatDeskModifiedTime(scanned.lastModified())}",
                                    style = tnumStyle,
                                    fontSize = 11.sp,
                                    color = EditorTextSecondary,
                                )
                            }
                            Text("開く", fontSize = 12.sp, color = EditorAccent, fontWeight = FontWeight.Medium)
                        }
                    }
                }
            }
        }
    }
}

/** 3デスク共通のベクターアイコン種別（絵文字を使用せず精密描画する）。 */
internal enum class DeskIconKind {
    BlankClip,
    NewCanvas,
    Camera,
    ScanFolder,
    Preferences,
    Search,
    FilmStrip,
    PhotoFrame,
    PhotoLibrary,
}

/** 各デスク用の線画ベクターアイコン。 */
@Composable
internal fun DeskVectorIcon(
    kind: DeskIconKind,
    modifier: Modifier = Modifier.size(22.dp),
    tint: Color = Color.White,
) {
    Canvas(modifier) {
        val u = size.minDimension / 24f
        val stroke = Stroke(width = 1.75f * u, cap = StrokeCap.Round, join = StrokeJoin.Round)
        fun line(x1: Float, y1: Float, x2: Float, y2: Float) =
            drawLine(tint, Offset(x1 * u, y1 * u), Offset(x2 * u, y2 * u), 1.75f * u, StrokeCap.Round)
        fun roundRect(x: Float, y: Float, w: Float, h: Float, r: Float = 2.5f) =
            drawRoundRect(tint, Offset(x * u, y * u), Size(w * u, h * u), CornerRadius(r * u), style = stroke)

        fun poly(vararg values: Float, close: Boolean = false) {
            // Stroke付きPathの欠落を避けるため、連続線分として描く。
            for (i in 0 until values.size - 2 step 2) {
                line(values[i], values[i + 1], values[i + 2], values[i + 3])
            }
            if (close && values.size >= 4) {
                line(values[values.size - 2], values[values.size - 1], values[0], values[1])
            }
        }

        when (kind) {
            DeskIconKind.BlankClip -> {
                roundRect(2.5f, 5.5f, 19f, 13f, 2.5f)
                line(12f, 9f, 12f, 15f)
                line(9f, 12f, 15f, 12f)
            }
            DeskIconKind.NewCanvas -> {
                roundRect(3f, 3f, 18f, 18f, 3f)
                line(3f, 10f, 21f, 10f)
                line(10f, 3f, 10f, 21f)
            }
            DeskIconKind.Camera -> {
                roundRect(2.5f, 6.5f, 19f, 13f, 3f)
                poly(8f, 6.5f, 9.5f, 4f, 14.5f, 4f, 16f, 6.5f)
                drawCircle(tint, 3.6f * u, Offset(12f * u, 13f * u), style = stroke)
            }
            DeskIconKind.ScanFolder -> {
                poly(3f, 6f, 9.5f, 6f, 11.5f, 8.5f, 21f, 8.5f, 21f, 19f, 3f, 19f, close = true)
                line(7f, 14f, 17f, 14f)
            }
            DeskIconKind.Preferences -> {
                drawCircle(tint, 3.2f * u, Offset(12f * u, 12f * u), style = stroke)
                for (i in 0 until 6) {
                    val angle = i * Math.PI / 3.0
                    val x1 = (12.0 + 5.6 * kotlin.math.cos(angle)).toFloat()
                    val y1 = (12.0 + 5.6 * kotlin.math.sin(angle)).toFloat()
                    val x2 = (12.0 + 8.6 * kotlin.math.cos(angle)).toFloat()
                    val y2 = (12.0 + 8.6 * kotlin.math.sin(angle)).toFloat()
                    line(x1, y1, x2, y2)
                }
            }
            DeskIconKind.Search -> {
                drawCircle(tint, 6.2f * u, Offset(10.5f * u, 10.5f * u), style = stroke)
                line(15.2f, 15.2f, 20.2f, 20.2f)
            }
            DeskIconKind.FilmStrip -> {
                roundRect(3f, 4f, 18f, 16f, 2.5f)
                line(7.5f, 4f, 7.5f, 20f)
                line(16.5f, 4f, 16.5f, 20f)
                line(3f, 9f, 7.5f, 9f)
                line(3f, 15f, 7.5f, 15f)
                line(16.5f, 9f, 21f, 9f)
                line(16.5f, 15f, 21f, 15f)
            }
            DeskIconKind.PhotoFrame -> {
                roundRect(3f, 4f, 18f, 16f, 2.5f)
                poly(4f, 17f, 9.5f, 11.5f, 13.5f, 15f, 16.5f, 12f, 20f, 17f)
                drawCircle(tint, 1.5f * u, Offset(15.5f * u, 8.5f * u))
            }
            DeskIconKind.PhotoLibrary -> {
                roundRect(5f, 3f, 16f, 15f, 2.5f)
                poly(3f, 7f, 3f, 20f, 16f, 20f)
            }
        }
    }
}

/** Photodesk / Lightdesk ホーム用の横スクロールローカル写真ストリップ（AI/クラウド非依存）。 */
@Composable
private fun DeskQuickPhotoStrip(
    title: String,
    allPhotosTag: String,
    files: List<File>,
    enabled: Boolean,
    onOpenAllPhotos: () -> Unit,
    onOpenScannedPhoto: (File) -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text(
            text = title,
            style = MaterialTheme.typography.titleSmall,
            fontWeight = FontWeight.SemiBold,
            color = Color.White.copy(alpha = 0.88f),
            modifier = Modifier.padding(horizontal = 4.dp),
        )
        LazyRow(
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            item(key = allPhotosTag) {
                val interaction = remember { MutableInteractionSource() }
                val shape = RoundedCornerShape(14.dp)
                Column(
                    modifier = Modifier
                        .size(86.dp)
                        .testTag(allPhotosTag)
                        .editorPressMotion(interaction, enabled, pressedScale = 0.96f, label = "すべての写真")
                        .readableGlassCard(shape)
                        .editorSpecularRim(shape)
                        .clickable(
                            enabled = enabled,
                            interactionSource = interaction,
                            indication = LocalIndication.current,
                            role = Role.Button,
                            onClick = onOpenAllPhotos,
                        )
                        .padding(8.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterVertically),
                ) {
                    DeskVectorIcon(DeskIconKind.PhotoLibrary, modifier = Modifier.size(22.dp))
                    Text(
                        text = "すべての写真",
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Medium,
                        color = Color.White,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            items(files, key = { it.absolutePath }) { photoFile ->
                val thumb = rememberDeskThumbnail(photoFile.absolutePath, 192)
                val interaction = remember { MutableInteractionSource() }
                val shape = RoundedCornerShape(14.dp)
                Box(
                    modifier = Modifier
                        .size(86.dp)
                        .clip(shape)
                        .editorPressMotion(interaction, enabled, pressedScale = 0.96f, label = photoFile.name)
                        .background(Color(0xFF1A1B20))
                        .border(0.8.dp, Color.White.copy(alpha = 0.14f), shape)
                        .clickable(
                            enabled = enabled,
                            interactionSource = interaction,
                            indication = LocalIndication.current,
                            role = Role.Button,
                            onClick = { onOpenScannedPhoto(photoFile) },
                        ),
                    contentAlignment = Alignment.Center,
                ) {
                    if (thumb != null) {
                        Image(
                            bitmap = thumb.asImageBitmap(),
                            contentDescription = photoFile.name,
                            contentScale = ContentScale.Crop,
                            modifier = Modifier.fillMaxSize(),
                        )
                    } else {
                        DeskVectorIcon(DeskIconKind.PhotoFrame, modifier = Modifier.size(22.dp))
                    }
                }
            }
        }
    }
}

/** プロジェクト・スキャン写真の軽量サムネイルをバックグラウンドでデコードする。 */
@Composable
internal fun rememberDeskThumbnail(source: String?, targetPx: Int = 180): Bitmap? {
    val context = LocalContext.current.applicationContext
    val bitmap by produceState<Bitmap?>(initialValue = null, key1 = source, key2 = targetPx) {
        value = if (source.isNullOrBlank()) {
            null
        } else {
            withContext(Dispatchers.IO) {
                runCatching {
                    val uri = Uri.parse(source)
                    val openStream: () -> java.io.InputStream? = {
                        when (uri.scheme) {
                            "content", "file" -> context.contentResolver.openInputStream(uri)
                            else -> File(source).takeIf { it.isFile }?.inputStream()
                        }
                    }
                    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                    openStream()?.use { BitmapFactory.decodeStream(it, null, bounds) }
                    val w = bounds.outWidth
                    val h = bounds.outHeight
                    if (w > 0 && h > 0) {
                        var sample = 1
                        while (maxOf(w, h) / (sample * 2) >= targetPx) {
                            sample *= 2
                        }
                        val opts = BitmapFactory.Options().apply {
                            inSampleSize = sample
                            inPreferredConfig = Bitmap.Config.RGB_565
                        }
                        openStream()?.use { BitmapFactory.decodeStream(it, null, opts) }
                    } else if (uri.scheme == "content" || uri.scheme == "file" || File(source).isFile) {
                        jp.essential.app.core.withMetadataRetriever { retriever ->
                            if (uri.scheme == "content") {
                                retriever.setDataSource(context, uri)
                            } else {
                                val path = uri.path ?: source
                                retriever.setDataSource(path)
                            }
                            if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.O_MR1) {
                                retriever.getScaledFrameAtTime(
                                    0L,
                                    MediaMetadataRetriever.OPTION_CLOSEST_SYNC,
                                    targetPx,
                                    targetPx,
                                )
                            } else {
                                retriever.getFrameAtTime(0L, MediaMetadataRetriever.OPTION_CLOSEST_SYNC)
                            }
                        }
                    } else null
                }.getOrNull()
            }
        }
    }
    return bitmap
}
