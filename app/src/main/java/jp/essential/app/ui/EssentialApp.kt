package jp.essential.app.ui

import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.imePadding
import android.content.Context
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.progressBarRangeInfo

import android.annotation.SuppressLint
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.graphics.ImageDecoder
import android.graphics.RenderEffect
import android.graphics.RuntimeShader
import android.graphics.drawable.AnimatedImageDrawable
import android.os.Build
import android.widget.ImageView
import androidx.compose.animation.Crossfade
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.expandVertically
import androidx.compose.animation.scaleIn
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.slideOutVertically
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.zIndex
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.asComposeRenderEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.rememberGraphicsLayer
import androidx.compose.ui.graphics.layer.GraphicsLayer
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.exifinterface.media.ExifInterface
import jp.essential.app.AppIconManager
import jp.essential.app.AppIconOption
import jp.essential.app.AppLauncherIcon
import jp.essential.app.BuildConfig
import jp.essential.app.R
import jp.essential.app.core.EssentialCore
import jp.essential.app.feature.downloader.DownloaderScreen
import jp.essential.app.feature.downloader.YtDlpUpdateSettingsCard
import jp.essential.app.storage.StorageMaintenance
import jp.essential.app.feature.files.FileReferenceScreen
import jp.essential.app.feature.minigame.MiniGameScreen
import jp.essential.app.feature.scanner.ScannerScreen
import jp.essential.app.feature.notificationlog.NotificationLogScreen
import jp.essential.app.feature.notificationlog.drawNotificationLogLogo
import jp.essential.app.feature.mannaka.MannakaScreen
import jp.essential.app.feature.mannaka.meetingBackgroundColor
import jp.essential.app.feature.routine.RoutineScreen
import jp.essential.app.feature.schedule.ScheduleGeneratorScreen
import jp.essential.app.profile.AppProgressStore
import jp.essential.app.profile.AppNotice
import jp.essential.app.profile.AppLevel
import jp.essential.app.profile.ProfileStore
import jp.essential.app.profile.calculateAppLevel
import jp.essential.app.ui.theme.EssentialLime
import jp.essential.app.ui.theme.EssentialOrange
import jp.essential.app.ui.theme.EssentialRed
import jp.essential.app.ui.theme.EssentialTheme
import jp.essential.app.ui.theme.LocalEssentialDark
import jp.essential.app.ui.theme.EssentialYellow
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private val LocalEssentialLauncherIcon = androidx.compose.runtime.staticCompositionLocalOf { AppLauncherIcon.Light }

private enum class Destination(val label: String, val symbol: EssentialSymbol) {
    Home("ホーム", EssentialSymbol.Home),
    Chat("Chat", EssentialSymbol.Chat),
    Weather("天気", EssentialSymbol.Weather),
    Health("Health", EssentialSymbol.Run),
    Profile("プロフィール", EssentialSymbol.Profile),
}

private enum class ProfilePanel {
    Main,
    Arrange,
    Settings,
    Updates,
    Account,
    Notices,
}

// 最終項目全体が下部タブの影に隠れないための追加スクロール余白。
private val NAVIGATION_CONTENT_CLEARANCE = 12.8.dp

private enum class EssentialSymbol {
    Home,
    Chat,
    Weather,
    Grid,
    Settings,
    Edit,
    Profile,
    Spark,
    Media,
    Device,
    Ai,
    Arrow,
    Check,
    Download,
    Qr,
    Calendar,
    Notification,
    Game,
    Routine,
    Run,
    VideoEdit,
    PhotoEdit,
    Filter,
    TextScan,
    Bars,
    Pdf,
}

private enum class FeatureRoute(val requestId: String) {
    Downloader("downloader"),
    Scanner("scanner"),
    Schedule("schedule"),
    Files("files"),
    MiniGame("mini_game"),
    Routine("routine"),
    Mannaka("mannaka"),
    NotificationLog("notification_log"),
    Subscriptions("subscriptions"),
    Tuning("tuning"),
    QrCreate("qr_create"),
    FastEdit("fast_edit"),
    PhotoEdit("photo_edit"),
    LightEdit("light_edit"),
    Run("run"),
    LovePdf("love_pdf"),
}

// 旧ショートカットとクイック設定からも、最後に使った統合モードを開く。
private fun featureRouteFromId(id: String?): FeatureRoute? =
    if (id == "qr_scanner" || id == "text_scan") FeatureRoute.Scanner
    else FeatureRoute.entries.firstOrNull { it.requestId == id }

private data class FeatureItem(
    val title: String,
    val description: String,
    val symbol: EssentialSymbol,
    val accent: Color,
    val route: FeatureRoute?,
)

@Composable
fun EssentialRoot(
    sharedUrl: String? = null,
    requestedFeature: String? = null,
    initialDarkTheme: Boolean? = null,
    onDarkThemeApplied: (Boolean) -> Unit = {},
    initialAppIconId: String = AppIconManager.defaultBackground.id,
    onAppIconChange: (String) -> Unit = {},
    initialLauncherIconId: String? = null,
    onLauncherIconChange: (String) -> Unit = {},
    motionFps: Int = 120,
    initialHomeShortcut: String = FeatureRoute.Downloader.requestId,
    initialSetupRequired: Boolean = false,
    onHomeShortcutChange: (String) -> Unit = {},
    sharedPhotoUri: String? = null,
    sharedPhotoRevision: Int = 0,
    onSharedPhotoConsumed: () -> Unit = {},
) {
    val systemDarkTheme = isSystemInDarkTheme()
    var darkTheme by rememberSaveable { mutableStateOf(initialDarkTheme ?: systemDarkTheme) }
    var launcherIconId by rememberSaveable {
        mutableStateOf(
            AppLauncherIcon.fromId(initialLauncherIconId)?.id
                ?: if (initialDarkTheme ?: systemDarkTheme) AppLauncherIcon.Dark.id else AppLauncherIcon.Light.id,
        )
    }
    val selectedLauncherIcon = AppLauncherIcon.fromId(launcherIconId) ?: AppLauncherIcon.Light
    val view = LocalView.current
    LaunchedEffect(motionFps, view) {
        // Android 15以降はComposeを描画するViewへも希望fpsを伝える。
        if (android.os.Build.VERSION.SDK_INT >= 35) view.requestedFrameRate = motionFps.toFloat()
    }

    EssentialTheme(darkTheme = darkTheme) {
        CompositionLocalProvider(LocalEssentialLauncherIcon provides selectedLauncherIcon) {
        jp.essential.app.update.AppUpdateHost()
        StartupGate {
            RadialMenuHost {
            EssentialApp(
                darkTheme = darkTheme,
                onDarkThemeChange = { next ->
                    darkTheme = next
                    onDarkThemeApplied(next)
                },
                initialAppIconId = initialAppIconId,
                onAppIconChange = { option ->
                    onAppIconChange(option.id)
                },
                selectedLauncherIcon = selectedLauncherIcon,
                onLauncherIconChange = { icon ->
                    launcherIconId = icon.id
                    onLauncherIconChange(icon.id)
                },
                sharedUrl = sharedUrl,
                requestedFeature = requestedFeature,
                sharedPhotoUri = sharedPhotoUri,
                sharedPhotoRevision = sharedPhotoRevision,
                onSharedPhotoConsumed = onSharedPhotoConsumed,
                motionFps = motionFps,
                initialHomeShortcut = initialHomeShortcut,
                initialSetupRequired = initialSetupRequired,
                onHomeShortcutChange = onHomeShortcutChange,
            )
            }
        }
        }
    }
}

@Composable
private fun EssentialApp(
    darkTheme: Boolean,
    onDarkThemeChange: (Boolean) -> Unit,
    initialAppIconId: String,
    onAppIconChange: (AppIconOption) -> Unit,
    selectedLauncherIcon: AppLauncherIcon,
    onLauncherIconChange: (AppLauncherIcon) -> Unit,
    sharedUrl: String?,
    requestedFeature: String?,
    motionFps: Int,
    initialHomeShortcut: String,
    initialSetupRequired: Boolean,
    onHomeShortcutChange: (String) -> Unit,
    sharedPhotoUri: String?,
    sharedPhotoRevision: Int,
    onSharedPhotoConsumed: () -> Unit,
) {
    val context = LocalContext.current
    val profileStore = remember(context) { ProfileStore(context.applicationContext) }
    val progressStore = remember(context) { AppProgressStore(context.applicationContext) }
    var totalXp by remember(progressStore) { mutableStateOf(progressStore.loadXp()) }
    var rewardNotices by remember(progressStore) { mutableStateOf(progressStore.loadNotices()) }
    DisposableEffect(progressStore) {
        val unsubscribe = progressStore.observeChanges {
            totalXp = progressStore.loadXp()
            rewardNotices = progressStore.loadNotices()
        }
        onDispose { unsubscribe() }
    }

    var navigationProfileIcon by remember { mutableStateOf(profileStore.loadIcon()) }
    var navigationProfileImagePath by remember { mutableStateOf(profileStore.loadImagePath()) }
    // リモートプロフィール同期で画像ファイルが置き換わった際、下部タブバーの参照パスを即時更新する。
    val syncedProfileRevision by jp.essential.app.feature.account.AccountProfileSync.profileRevision.collectAsState()
    LaunchedEffect(syncedProfileRevision) {
        navigationProfileIcon = profileStore.loadIcon()
        navigationProfileImagePath = profileStore.loadImagePath()
    }
    // 下部タブはActivityの保存状態から復元せず、タスクを開き直したときはホームから始める。
    var destination by remember {
        mutableStateOf(if (initialSetupRequired) Destination.Profile else Destination.Home)
    }
    // 天気タブへ初回移動した瞬間から現在天候の 3D 背景がその場で溶け込むよう、キャッシュを事前反映する。
    LaunchedEffect(context) {
        val cachedState = withContext(Dispatchers.IO) {
            runCatching {
                val repo = jp.essential.app.feature.weather.WeatherRepository(context)
                val city = repo.loadSelectedCity()
                val snap = repo.loadCachedSnapshot(city) ?: return@runCatching null
                val currentMin = jp.essential.app.feature.weather.parseMinutesOfDay(snap.currentTimeIso)
                    ?: java.time.LocalTime.now().let { it.hour * 60 + it.minute }
                val sunriseMin = jp.essential.app.feature.weather.parseMinutesOfDay(snap.sunriseIso)
                val sunsetMin = jp.essential.app.feature.weather.parseMinutesOfDay(snap.sunsetIso)
                val tod = jp.essential.app.feature.weather.resolveSkyTimeOfDay(
                    currentMin, sunriseMin, sunsetMin, snap.isDay,
                )
                Triple(snap.condition, tod, jp.essential.app.feature.weather.resolveWeatherSkyPalette(snap.condition, tod))
            }.getOrNull()
        }
        if (cachedState != null) {
            jp.essential.app.feature.weather.WeatherBackdropState.update(
                cachedState.first,
                cachedState.second,
                cachedState.third,
            )
        }
    }
    val scope = rememberCoroutineScope()
    val tabMotion = remember { TabMotionState(destination.ordinal, maxPage = Destination.entries.lastIndex) }
    val tabMotionCycles = remember { mutableStateMapOf(destination to 1L) }
    val tabEntryDirections = remember { mutableStateMapOf(destination to 0) }
    val lifecycleOwner = LocalLifecycleOwner.current
    val currentDestination by rememberUpdatedState(destination)
    DisposableEffect(lifecycleOwner) {
        var stopped = false
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_STOP -> stopped = true
                Lifecycle.Event.ON_START -> if (stopped) {
                    val activeDestination = currentDestination
                    tabEntryDirections[activeDestination] = 0
                    tabMotionCycles[activeDestination] = (tabMotionCycles[activeDestination] ?: 0L) + 1L
                    stopped = false
                }
                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }
    val profilePanelState = rememberSaveable {
        mutableStateOf(if (initialSetupRequired) ProfilePanel.Arrange else ProfilePanel.Main)
    }
    fun commitDestination(next: Destination, progressive: Boolean) {
        if (next == Destination.Profile) profilePanelState.value = ProfilePanel.Main
        if (next != destination) {
            tabMotionCycles[next] = (tabMotionCycles[next] ?: 0L) + 1L
            tabEntryDirections[next] = if (progressive) {
                if (next.ordinal > destination.ordinal) 1 else -1
            } else 0
            destination = next
        }
    }
    fun selectDestination(next: Destination) {
        tabMotion.select(scope, next.ordinal) { page, progressive ->
            commitDestination(Destination.entries[page], progressive)
        }
    }
    var activeFeature by rememberSaveable { mutableStateOf<FeatureRoute?>(null) }
    var isChatDmOpen by remember { mutableStateOf(false) }
    LaunchedEffect(destination) {
        if (destination != Destination.Chat) isChatDmOpen = false
    }
    var dosukoiActive by rememberSaveable { mutableStateOf(false) }
    // 全天候・全時間帯で白文字UIとなる天気タブでは、遷移開始と同時にステータスバーアイコンも白へ一元管理する。
    val rootView = LocalView.current
    DisposableEffect(rootView, destination, darkTheme, activeFeature) {
        val window = (rootView.context as? android.app.Activity)?.window
        val controller = window?.let { androidx.core.view.WindowInsetsControllerCompat(it, rootView) }
        if (controller != null && activeFeature == null) {
            val useLightIcons = destination == Destination.Weather || darkTheme
            controller.isAppearanceLightStatusBars = !useLightIcons
            controller.isAppearanceLightNavigationBars = !useLightIcons
        }
        onDispose {}
    }
    var homeShortcut by rememberSaveable {
        mutableStateOf(featureRouteFromId(initialHomeShortcut) ?: FeatureRoute.Downloader)
    }
    var appIconId by rememberSaveable { mutableStateOf(initialAppIconId) }
    jp.essential.app.design.AppDesignExpiryEffect { option ->
        if (appIconId != option.id) { appIconId = option.id; onAppIconChange(option) }
    }
    val destinationState = rememberSaveableStateHolder()
    val snackbarHostState = remember { SnackbarHostState() }
    val previewActive by remember { androidx.compose.runtime.derivedStateOf { tabMotion.previewProgress > 0f } }
    val previewFullyHidden by remember { androidx.compose.runtime.derivedStateOf { tabMotion.previewProgress >= .999f } }
    val homeBackgroundVisible by remember { androidx.compose.runtime.derivedStateOf { tabMotion.homeWeight > 0f } }
    BackgroundPreviewSystemBars(tabMotion.targetPage == -1 && previewFullyHidden && activeFeature == null)
    LaunchedEffect(activeFeature) {
        if (activeFeature != null) tabMotion.resetTo(destination.ordinal)
    }
    BackHandler(enabled = activeFeature == null && previewActive) {
        tabMotion.select(scope, 0, false) { page, progressive -> commitDestination(Destination.entries[page], progressive) }
    }
    val onComingSoon = remember(snackbarHostState, scope) {
        {
            scope.launch {
                snackbarHostState.currentSnackbarData?.dismiss()
                snackbarHostState.showSnackbar("この機能は、これからEssentialに追加されます")
            }
            Unit
        }
    }

    LaunchedEffect(requestedFeature, sharedUrl, sharedPhotoUri, sharedPhotoRevision) {
        if (requestedFeature == jp.essential.app.MainActivity.FEATURE_CHAT) {
            activeFeature = null
            selectDestination(Destination.Chat)
        } else if (requestedFeature == jp.essential.app.MainActivity.FEATURE_WEATHER) {
            activeFeature = null
            selectDestination(Destination.Weather)
        } else featureRouteFromId(requestedFeature)?.let { route ->
            if (route == FeatureRoute.Run) {
                activeFeature = null
                selectDestination(Destination.Health)
            } else {
                activeFeature = route
            }
        }
        if (!sharedUrl.isNullOrBlank()) {
            activeFeature = FeatureRoute.Downloader
        }
        if (!sharedPhotoUri.isNullOrBlank() && sharedPhotoRevision > 0) {
            activeFeature = FeatureRoute.PhotoEdit
        }
    }

    BackHandler(enabled = activeFeature != null || destination != Destination.Home) {
        if (activeFeature != null) {
            activeFeature = null
        } else {
            selectDestination(Destination.Home)
        }
    }

    // ホームを切り替えても画像のデコード結果を画面ルートで保持する。
    val defaultHomeArtworkPainter = painterResource(R.drawable.home_hero_art)
    val homeBackgroundStore = remember { ProfileStore(context.applicationContext) }
    var homeBackgroundPath by remember { mutableStateOf(homeBackgroundStore.loadHomeBackgroundPath()) }
    var homeBackgroundEnabled by remember { mutableStateOf(homeBackgroundStore.loadHomeBackgroundEnabled()) }
    val customBgStore = remember { jp.essential.app.design.CustomAppBackgroundStore(context.applicationContext) }
    var customBgMedia by remember { mutableStateOf(customBgStore.load()) }
    DisposableEffect(customBgStore) {
        val prefs = context.applicationContext.getSharedPreferences("appearance", Context.MODE_PRIVATE)
        val listener = android.content.SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
            if (key == "custom_bg_path" || key == "custom_bg_kind") {
                customBgMedia = customBgStore.load()
            }
        }
        prefs.registerOnSharedPreferenceChangeListener(listener)
        onDispose { prefs.unregisterOnSharedPreferenceChangeListener(listener) }
    }
    val homeBitmap by produceState<Bitmap?>(null, homeBackgroundPath) {
        value = withContext(Dispatchers.IO) {
            homeBackgroundPath?.let { path -> decodeSampledFileBitmap(path, 1920) }
        }
    }
    val homeArtworkPainter = remember(homeBitmap, defaultHomeArtworkPainter) {
        homeBitmap?.let { androidx.compose.ui.graphics.painter.BitmapPainter(it.asImageBitmap()) }
            ?: defaultHomeArtworkPainter
    }
    val homeScrollState = rememberLazyListState()
    val homeArtworkHeight = 378.dp + WindowInsets.safeDrawing.asPaddingValues().calculateTopPadding() + 18.dp
    // ウィンドウ開閉の進行度と同期し、広がりモーション省略時も背景写真の残像を残さない。
    val windowProgress = remember { Animatable(if (activeFeature != null) 1f else 0f) }
    val navigationBackground = rememberGraphicsLayer()
    val blurredNavigationBackground = rememberGraphicsLayer()
    val lightweightBackdrop = lightweightGlass
    val navigationBlurDensity = androidx.compose.ui.platform.LocalDensity.current
    val navigationBlurEffect = remember(navigationBlurDensity, lightweightBackdrop, darkTheme) {
        if (!lightweightBackdrop) {
            val radius = with(navigationBlurDensity) { LiquidGlassStyle.frostRadius.toPx() }
            createSoftGlassBlurEffect(radius, darkTheme)
        } else null
    }
    remember(blurredNavigationBackground, navigationBlurEffect) { blurredNavigationBackground.renderEffect = navigationBlurEffect; true }
    val navigationContent = rememberGraphicsLayer()
    var navigationContentOrigin by remember { mutableStateOf(Offset.Zero) }
    Box(modifier = Modifier.fillMaxSize().testTag("home-background-preview-root")
        .tabMotionGesture(tabMotion, activeFeature == null) { page, progressive ->
            commitDestination(Destination.entries[page], progressive)
        }) {
        val opaqueFeatureActive = activeFeature in setOf(
            FeatureRoute.Scanner,
            FeatureRoute.FastEdit,
            FeatureRoute.PhotoEdit,
            FeatureRoute.LightEdit,
            FeatureRoute.Run,
        )
        // Health タブ静止中は全面が不透明背景のため、背面の装飾アニメーションと全画面 GPU ブラーを完全停止する。
        val healthTabOpaque = activeFeature == null &&
            destination == Destination.Health &&
            !tabMotion.dragging &&
            !tabMotion.animating
        // 天気タブ静止中も専用の天候×時間帯フルスクリーン背景で覆われるため、背面の Ruler/テーマ描画を停止する。
        val weatherTabOpaque = activeFeature == null &&
            destination == Destination.Weather &&
            !tabMotion.dragging &&
            !tabMotion.animating
        // 標準純黒ダークテーマかつホーム画像非表示時も全画面ブラー合成を省略し GPU 消費を抑える。
        val skipFullScreenBlur = lightweightBackdrop ||
            opaqueFeatureActive ||
            healthTabOpaque ||
            weatherTabOpaque ||
            (darkTheme && appIconId == "default" && (!homeBackgroundEnabled || destination != Destination.Home))
        // 固定フルスクリーン 3D 天気背景の可視判定（遷移中のみ背面の他テーマと重ね、離脱完了で完全停止）。
        val weatherBackdropWeight = {
            val weatherOrdinal = Destination.Weather.ordinal
            when {
                activeFeature != null -> 0f
                weatherTabOpaque -> 1f
                tabMotion.animating && !tabMotion.dragging &&
                    tabMotion.transitionSourcePage != weatherOrdinal &&
                    tabMotion.targetPage != weatherOrdinal -> 0f
                tabMotion.animating && !tabMotion.dragging &&
                    (tabMotion.transitionSourcePage == weatherOrdinal || tabMotion.targetPage == weatherOrdinal) -> {
                    val span = kotlin.math.abs(tabMotion.targetPage - tabMotion.transitionSourcePage).coerceAtLeast(1)
                    (1f - kotlin.math.abs(tabMotion.position.coerceAtLeast(0f) - weatherOrdinal) / span).coerceIn(0f, 1f)
                }
                else -> (1f - kotlin.math.abs(tabMotion.position.coerceAtLeast(0f) - weatherOrdinal)).coerceIn(0f, 1f)
            }
        }
        val showWeatherBackdrop by remember(activeFeature, weatherTabOpaque) {
            androidx.compose.runtime.derivedStateOf { weatherBackdropWeight() > 0.002f }
        }
        Box(Modifier.fillMaxSize().drawWithContent {
            if (skipFullScreenBlur) {
                drawContent()
            } else {
                navigationBackground.record { this@drawWithContent.drawContent() }
                blurredNavigationBackground.record { drawLayer(navigationBackground) }
                drawLayer(navigationBackground)
            }
        }) {
            if (opaqueFeatureActive) {
                // 不透明な専用背景画面を表示中は、背面のAnimatedBackdrop・全画面ブラー・テーマアニメーションを止める。
                Box(Modifier.fillMaxSize().background(if (darkTheme) Color.Black else Color(0xFFF3F6FB)))
            } else if (healthTabOpaque) {
                // Health タブ表示中は単色の軽量背景のみ描画し、消費電力を最小化する。
                Box(Modifier.fillMaxSize().background(jp.essential.app.feature.run.HealthPalette.screenBackground(darkTheme)))
            } else if (!weatherTabOpaque) {
                val settingsPaused = destination == Destination.Profile &&
                    profilePanelState.value in listOf(ProfilePanel.Settings, ProfilePanel.Updates, ProfilePanel.Account)
                // 56秒の微小グラデーション揺らぎは静止描画にして常時再描画による電力消費を排除する。
                val backgroundMotion = false
                // テーマ固有の装飾モーションはタブ遷移中・設定画面・エミュレーターの他タブ裏では停止し、操作の滑らかさを最優先する。
                val tabMoving by remember { androidx.compose.runtime.derivedStateOf { tabMotion.dragging || tabMotion.animating } }
                val motifMotion = (
                    (appIconId in setOf("reference", "rose", "ruby") && (!lightweightBackdrop || destination == Destination.Home)) ||
                        !lightweightBackdrop
                    ) && !settingsPaused && !tabMoving
                val maskHomeArtwork = {
                    homeBackgroundEnabled && tabMotion.homeWeight > 0f && activeFeature == null &&
                        homeScrollState.firstVisibleItemIndex == 0
                }
                val activeCustomMedia = if (appIconId == "custom_media") customBgMedia else null
                if (activeCustomMedia != null) {
                    val mediaPlaying = !settingsPaused && !opaqueFeatureActive
                    jp.essential.app.design.CustomMediaBackdrop(
                        media = activeCustomMedia,
                        motionEnabled = mediaPlaying,
                        dark = darkTheme,
                    )
                } else {
                    AnimatedBackdrop(AppIconManager.optionForId(appIconId), motionEnabled = backgroundMotion)
                    ThemeMotifBackground(appIconId, darkTheme, motionEnabled = motifMotion, modifier = Modifier
                        .graphicsLayer {
                            compositingStrategy = if (maskHomeArtwork()) CompositingStrategy.Offscreen else CompositingStrategy.Auto
                        }
                        .drawWithContent {
                            drawContent()
                            if (maskHomeArtwork()) {
                                // 写真が終わった位置から線画を表示し、写真内への重なりを防ぐ。
                                val imageBottom = homeArtworkHeight.toPx() - homeScrollState.firstVisibleItemScrollOffset
                                drawRect(Brush.verticalGradient(
                                    0f to Color.Black.copy(alpha = 1f - tabMotion.homeWeight),
                                    1f to Color.Black,
                                    startY = imageBottom,
                                    endY = imageBottom + 48.dp.toPx(),
                                ), blendMode = BlendMode.DstIn)
                            }
                        })
                }
                if (homeBackgroundVisible && homeBackgroundEnabled) {
                    // ホーム画像は開閉中だけ薄くつなぎ、機能画面では表示しない。
                    Box(Modifier.fillMaxSize().graphicsLayer { alpha = (1f - windowProgress.value).coerceIn(0f, 1f) * tabMotion.homeWeight }) {
            HomeArtworkBackground(homeArtworkPainter) { homeScrollState.firstVisibleItemScrollOffset.toFloat() }
                    }
                }
                // ホーム・Health・プロフィール間のスワイプ／タブ遷移で背景色を連続的に補間する。
                // tabMotion.position を Composition 本体で直読みすると毎フレーム全画面が再コンポーズされるため、
                // 必ず graphicsLayer（描画フェーズ）内だけで参照する。
                val profileTint = if (darkTheme) Color(0x140E1320) else Color(0x1A6B89C4)
                val healthBackdropColor = jp.essential.app.feature.run.HealthPalette.screenBackground(darkTheme)
                Box(
                    Modifier
                        .fillMaxSize()
                        .graphicsLayer {
                            val healthW = when {
                                activeFeature != null -> 0f
                                tabMotion.animating && !tabMotion.dragging &&
                                    tabMotion.transitionSourcePage != Destination.Health.ordinal &&
                                    tabMotion.targetPage != Destination.Health.ordinal -> 0f
                                else -> (1f - kotlin.math.abs(tabMotion.position.coerceAtLeast(0f) - Destination.Health.ordinal)).coerceIn(0f, 1f)
                            }
                            val profileW = when {
                                activeFeature != null -> 0f
                                else -> (1f - kotlin.math.abs(tabMotion.position.coerceAtLeast(0f) - Destination.Profile.ordinal)).coerceIn(0f, 1f)
                            }
                            alpha = profileW * (1f - healthW)
                        }
                        .background(profileTint),
                )
                Box(
                    Modifier
                        .fillMaxSize()
                        .graphicsLayer {
                            val healthW = when {
                                activeFeature != null -> 0f
                                tabMotion.animating && !tabMotion.dragging &&
                                    tabMotion.transitionSourcePage != Destination.Health.ordinal &&
                                    tabMotion.targetPage != Destination.Health.ordinal -> 0f
                                else -> (1f - kotlin.math.abs(tabMotion.position.coerceAtLeast(0f) - Destination.Health.ordinal)).coerceIn(0f, 1f)
                            }
                            alpha = healthW
                        }
                        .background(healthBackdropColor),
                )
            }
            // 本物の 3D 天気背景をルート層へ固定配置（横スライドさせず、その場で滑らかにクロスフェード）。
            // weatherTabOpaque 移行時も同じノード・GPUキャッシュを保持するため、チラつき・再生成ゼロ。
            if (showWeatherBackdrop && !opaqueFeatureActive && !healthTabOpaque) {
                jp.essential.app.feature.weather.WeatherAtmosphereBackground(
                    condition = jp.essential.app.feature.weather.WeatherBackdropState.condition,
                    timeOfDay = jp.essential.app.feature.weather.WeatherBackdropState.timeOfDay,
                    palette = jp.essential.app.feature.weather.WeatherBackdropState.palette,
                    motionEnabled = weatherTabOpaque,
                    celestialAlpha = jp.essential.app.feature.weather.WeatherBackdropState.celestialAlpha,
                    modifier = Modifier
                        .fillMaxSize()
                        .graphicsLayer { alpha = weatherBackdropWeight() },
                )
            }
        }
        val glassBackdrop = remember(navigationBackground, blurredNavigationBackground) {
            GlassBackdrop(navigationBackground, { Offset.Zero }, blurredNavigationBackground)
        }
        CompositionLocalProvider(LocalGlassBackdrop provides if (skipFullScreenBlur) null else glassBackdrop) {
        Scaffold(
            modifier = Modifier.fillMaxSize().then(if (previewFullyHidden)
                Modifier.clearAndSetSemantics {} else Modifier).graphicsLayer {
                alpha = 1f - tabMotion.previewProgress
                translationX = size.width * TabMotionParameters.translationFraction * tabMotion.previewProgress
            },
            containerColor = Color.Transparent,
            contentColor = MaterialTheme.colorScheme.onSurface,
            // どすこいは暗色の背景をステータス／ナビゲーションバーまで連続させる。
            contentWindowInsets = if (dosukoiActive) WindowInsets(0, 0, 0, 0) else WindowInsets.safeDrawing,
            snackbarHost = { SnackbarHost(snackbarHostState) },
            bottomBar = {
                if (activeFeature == null) {
                    val accountServices = remember(context) { jp.essential.app.feature.account.AccountServiceLocator.get(context) }
                    val chatStateForBadge by accountServices.authRepository.chatState.collectAsState()
                    val badgeRev by jp.essential.app.feature.chat.EssentialChatNotificationHelper.badgeRevision.collectAsState()
                    val chatLocalStore = remember(context) { jp.essential.app.feature.chat.EssentialChatLocalStore(context) }
                    val unreadChatCount = remember(chatStateForBadge, badgeRev) {
                        val muted = chatLocalStore.getMutedPeerIds()
                        (chatStateForBadge as? jp.essential.app.feature.account.ChatAccessState.Ready)
                            ?.users
                            ?.filterNot { it.id in muted }
                            ?.sumOf { it.unreadCount } ?: 0
                    }
                    // 天気タブは常に深みのある天候背景を持つため、下部タブバーもダークフロストで調和させる。
                    val navBarDark = LocalEssentialDark.current || destination == Destination.Weather
                    LiquidDropletNavBarContainer(
                        hidden = destination == Destination.Chat && isChatDmOpen,
                        dark = navBarDark,
                    ) {
                        EssentialNavigationBar(
                            selected = destination,
                            profileIcon = navigationProfileIcon,
                            profileImagePath = navigationProfileImagePath,
                            hasUnreadNotices = rewardNotices.any { !it.read },
                            unreadChatCount = unreadChatCount,
                            onSelected = ::selectDestination,
                            motionState = tabMotion,
                            onDragCommitted = { page, progressive -> commitDestination(Destination.entries[page], progressive) },
                            backdrop = navigationContent,
                            backdropOrigin = navigationContentOrigin,
                            sampleBackdrop = !skipFullScreenBlur,
                            forceDark = destination == Destination.Weather,
                        )
                    }
                }
            },
        ) { innerPadding ->
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    // 下部バーの背面まで画面コンテンツを描画し、空いた緑色の帯を作らない。

                    .onGloballyPositioned { navigationContentOrigin = it.positionInRoot() }
                    .drawWithContent {
                        if (!skipFullScreenBlur && activeFeature == null) {
                            // 背景と画面内容だけを記録し、タブバー自身が背面へ混ざらないようにする。
                            navigationContent.record {
                                translate(-navigationContentOrigin.x, -navigationContentOrigin.y) {
                                    drawLayer(navigationBackground)
                                }
                                this@drawWithContent.drawContent()
                            }
                            drawLayer(navigationContent)
                        } else drawContent()
                    },
            ) {
                IconWindowContent(
                    targetState = activeFeature,
                    progress = windowProgress,
                    icon = { route -> EssentialSymbol(route.symbol(), route.windowIconTint(), Modifier.fillMaxSize(), null) },
                    modifier = Modifier.fillMaxSize(),
                ) { feature ->
                ProgressiveMotionEntry {
                when (feature) {
                    FeatureRoute.Downloader -> DownloaderScreen(
                        initialUrl = sharedUrl,
                        onBack = { activeFeature = null },
                        onOpenSettings = {
                            activeFeature = null
                            selectDestination(Destination.Profile)
                        },
                    )
                    FeatureRoute.Mannaka -> MannakaScreen { activeFeature = null }
                    FeatureRoute.NotificationLog -> NotificationLogScreen { activeFeature = null }
                    FeatureRoute.Scanner -> CompositionLocalProvider(LocalGlassBackdrop provides null) {
                        // カメラは別Surfaceで描画されるため、アプリ背景で映像を覆わず透明なガラスを重ねる。
                        ScannerScreen { activeFeature = null }
                    }
                    FeatureRoute.Schedule -> ScheduleGeneratorScreen { activeFeature = null }
                    FeatureRoute.Files -> FileReferenceScreen { activeFeature = null }
                    FeatureRoute.MiniGame -> MiniGameScreen(
                        onBack = { activeFeature = null },
                        onDosukoiVisibilityChange = { dosukoiActive = it },
                        motionFps = motionFps,
                    )
                    FeatureRoute.Routine -> RoutineScreen { activeFeature = null }
                    FeatureRoute.Subscriptions -> jp.essential.app.feature.subscriptions.SubscriptionScreen { activeFeature = null }
                    FeatureRoute.Tuning -> jp.essential.app.feature.tuning.TuningScreen { activeFeature = null }
                    FeatureRoute.QrCreate -> jp.essential.app.feature.qr.QrCreateScreen { activeFeature = null }
                    FeatureRoute.FastEdit -> jp.essential.app.feature.fastedit.FastEditScreen(
                        onBack = { activeFeature = null },
                        sharedPhotoUri = sharedPhotoUri,
                        sharedPhotoRevision = sharedPhotoRevision,
                        onSharedPhotoConsumed = onSharedPhotoConsumed,
                        openPhotoLibraryOnLaunch = sharedPhotoUri.isNullOrBlank(),
                        launchMode = jp.essential.app.feature.fastedit.FastEditLaunchMode.Premiere,
                    )
                    FeatureRoute.PhotoEdit -> jp.essential.app.feature.fastedit.FastEditScreen(
                        onBack = { activeFeature = null },
                        sharedPhotoUri = sharedPhotoUri,
                        sharedPhotoRevision = sharedPhotoRevision,
                        onSharedPhotoConsumed = onSharedPhotoConsumed,
                        openPhotoLibraryOnLaunch = sharedPhotoUri.isNullOrBlank(),
                        launchMode = jp.essential.app.feature.fastedit.FastEditLaunchMode.Photoshop,
                    )
                    FeatureRoute.LightEdit -> jp.essential.app.feature.fastedit.FastEditScreen(
                        onBack = { activeFeature = null },
                        sharedPhotoUri = sharedPhotoUri,
                        sharedPhotoRevision = sharedPhotoRevision,
                        onSharedPhotoConsumed = onSharedPhotoConsumed,
                        openPhotoLibraryOnLaunch = sharedPhotoUri.isNullOrBlank(),
                        launchMode = jp.essential.app.feature.fastedit.FastEditLaunchMode.Lightroom,
                    )
                    FeatureRoute.Run -> jp.essential.app.feature.run.HealthScreen(
                        onBack = { activeFeature = null },
                        embeddedInMainTab = true,
                    )
                    FeatureRoute.LovePdf -> jp.essential.app.feature.lovepdf.LovePdfScreen { activeFeature = null }
                    null -> TabMotionPages(tabMotion, destination.ordinal) { page ->
                        val current = Destination.entries[page]
                        val motionCycle = tabMotionCycles[current] ?: 0L
                        val motionPending = tabMotion.progressivePage == page && tabMotion.animating
                        val motionStartedAt = remember(current, motionCycle, motionPending) { android.os.SystemClock.elapsedRealtime() }
                        var motionCompleted by remember(current, motionCycle, motionPending) { mutableStateOf(false) }
                        LaunchedEffect(current, motionCycle, motionPending) {
                            if (motionPending) return@LaunchedEffect
                            kotlinx.coroutines.delay(1_000L)
                            motionCompleted = true
                        }
                        CompositionLocalProvider(
                            LocalProgressiveMotionCycle provides motionCycle,
                            LocalProgressiveMotionPending provides motionPending,
                            LocalProgressiveMotionStartedAt provides motionStartedAt,
                            LocalProgressiveMotionDirection provides (tabEntryDirections[current] ?: 0),
                            LocalProgressiveMotionCompleted provides (motionCompleted || tabMotion.progressivePage != page),
                            // 画面を開いた時点から進め、スクロールで入場演出を開始しない。
                            LocalProgressiveMotionEager provides true,
                        ) {
                        destinationState.SaveableStateProvider(current.name) {
                        when (current) {
                            Destination.Home -> HomeScreen(
                                onOpenFeature = { route ->
                                    if (route == FeatureRoute.Run) selectDestination(Destination.Health)
                                    else activeFeature = route
                                },
                                onComingSoon = onComingSoon,
                                shortcut = homeShortcut,
                                hasHomeArtwork = homeBackgroundEnabled,
                                listState = homeScrollState,
                                contentBottomPadding = innerPadding.calculateBottomPadding(),
                            )
                            Destination.Chat -> jp.essential.app.feature.chat.EssentialChatScreen(
                                bottomPadding = innerPadding.calculateBottomPadding() + NAVIGATION_CONTENT_CLEARANCE,
                                dmBottomPadding = WindowInsets.safeDrawing.asPaddingValues().calculateBottomPadding(),
                                onRoomOpenChanged = { isChatDmOpen = it },
                                onOpenAccount = {
                                    selectDestination(Destination.Profile)
                                    profilePanelState.value = ProfilePanel.Account
                                },
                            )
                            Destination.Weather -> jp.essential.app.feature.weather.WeatherScreen(
                                contentBottomPadding = innerPadding.calculateBottomPadding() + NAVIGATION_CONTENT_CLEARANCE,
                            )
                            Destination.Health -> jp.essential.app.feature.run.HealthScreen(
                                onBack = { selectDestination(Destination.Home) },
                                embeddedInMainTab = true,
                                bottomClearance = innerPadding.calculateBottomPadding() + NAVIGATION_CONTENT_CLEARANCE,
                            )
                            Destination.Profile -> ProfileScreen(
                                panelState = profilePanelState,
                                darkTheme = darkTheme,
                                onDarkThemeChange = onDarkThemeChange,
                                appIcon = AppIconManager.optionForId(appIconId),
                                selectedLauncherIcon = selectedLauncherIcon,
                                onLauncherIconChange = onLauncherIconChange,
                                totalXp = totalXp,
                                rewardNotices = rewardNotices,
                                onNoticesRead = progressStore::markNoticesRead,
                                initialSetupRequired = initialSetupRequired,
                                onProfileIconChange = { navigationProfileIcon = it },
                                onProfileImagePathChange = { navigationProfileImagePath = it },
                                onAppIconChange = { option ->
                                    val allowed = if (AppIconManager.available(context, option)) option else AppIconManager.load(context)
                                    appIconId = allowed.id
                                    onAppIconChange(allowed)
                                },
                                motionFps = motionFps,
                                                homeBackgroundPath = homeBackgroundPath,
                                onHomeBackgroundChange = { homeBackgroundPath = it },
                                homeBackgroundEnabled = homeBackgroundEnabled,
                                onHomeBackgroundEnabledChange = {
                                    homeBackgroundStore.saveHomeBackgroundEnabled(it)
                                    homeBackgroundEnabled = it
                                },
                                homeShortcut = homeShortcut,
                                onHomeShortcutChange = {
                                    homeShortcut = it
                                    onHomeShortcutChange(it.requestId)
                                },
                                contentBottomPadding = innerPadding.calculateBottomPadding(),
                            )
                        }
                        }
                        }
                    }
                }
                }
                }
            }
        }
        SiriEdgeGlow(active = activeFeature == null && destination == Destination.Profile && profilePanelState.value in listOf(ProfilePanel.Settings, ProfilePanel.Updates))
        if (previewActive) {
            // 透明な面で鑑賞中のタップを受け止め、隠れたカードを誤操作しない。
            Box(Modifier.fillMaxSize().testTag("home-background-preview")
                .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) {})
        }
    }
}
}

@Composable
internal fun AnimatedBackdrop(appIcon: AppIconOption = AppIconManager.defaultBackground, motionEnabled: Boolean = true) {
    val dark = LocalEssentialDark.current
    if (!dark && appIcon == AppIconManager.defaultBackground) {
        Box(
            Modifier.fillMaxSize().background(
                Brush.linearGradient(
                    colors = listOf(Color(0xFFF6F8FC), Color(0xFFEDF2F9), Color(0xFFE5ECF6)),
                ),
            ),
        )
        return
    }
    if (dark && appIcon == AppIconManager.defaultBackground) {
        // 標準ダークテーマは純粋な真っ黒（#000000）にする。
        Box(Modifier.fillMaxSize().background(Color.Black))
        return
    }
    val fullGradient = appIcon.id in setOf("mint", "sunset", "violet", "forest", "ocean", "ruby", "sky", "rose")
    // 背景の色相を保ち、本文のコントラストに合わせて背景の濃さだけを調整する。
    val backgroundColors = remember(appIcon, dark) { appIcon.backgroundColors(dark) }
    val backdropSpec = spring<Color>(dampingRatio = 1f, stiffness = 380f)
    val iconStart by animateColorAsState(Color(backgroundColors[0]), backdropSpec, label = "背景開始色")
    val iconEnd by animateColorAsState(Color(backgroundColors[1]), backdropSpec, label = "背景終了色")
    // 下端色を二重に補間すると追従が遅れるため、同じ補間値を直接使用する。
    val bottom = iconEnd
    val firstGlow by animateColorAsState(Color(appIcon.backgroundEnd).copy(alpha = if (fullGradient) { if (dark) .15f else .12f } else if (dark) .075f else .055f),
        backdropSpec, label = "淡い背景光の終了色")
    val secondGlow by animateColorAsState(Color(appIcon.backgroundStart).copy(alpha = if (fullGradient) { if (dark) .10f else .08f } else if (dark) .045f else .035f),
        backdropSpec, label = "淡い背景光の開始色")
    // 56秒の周期で広い光をわずかに動かす。線画とホーム写真の位置は変えない。
    val phase = rememberDecorativePhase(56_000, enabled = motionEnabled)
    val effectPaths = remember { List(3) { androidx.compose.ui.graphics.Path() } }

    val firstGlowBrush = remember { arrayOfNulls<Brush>(1) }
    val secondGlowBrush = remember { arrayOfNulls<Brush>(1) }
    val cachedGlowKey = remember { arrayOfNulls<Any>(3) }

    Canvas(modifier = Modifier.fillMaxSize()) {
        val angle = phase.value * 2f * kotlin.math.PI.toFloat()
        val horizontal = .32f + .12f * kotlin.math.sin(angle)
        val vertical = .26f + .08f * kotlin.math.cos(angle)
        // 全画面の三段グラデーション自体を緩やかに動かし、部分的な光だけに見せない。
        if (fullGradient) drawRect(Brush.linearGradient(
            0f to iconStart,
            .48f to androidx.compose.ui.graphics.lerp(iconStart, bottom, .45f),
            1f to bottom,
            start = Offset(size.width * (-.12f + .10f * kotlin.math.sin(angle)), 0f),
            end = Offset(size.width * (1.12f + .10f * kotlin.math.cos(angle)), size.height),
        )) else drawRect(Brush.linearGradient(listOf(iconStart, bottom), Offset.Zero, Offset(size.width, size.height)))
        val dim = size.maxDimension
        val r1 = dim * 0.80f
        val r2 = dim * 0.72f
        if (cachedGlowKey[0] != dim || cachedGlowKey[1] != firstGlow || cachedGlowKey[2] != secondGlow) {
            cachedGlowKey[0] = dim
            cachedGlowKey[1] = firstGlow
            cachedGlowKey[2] = secondGlow
            firstGlowBrush[0] = Brush.radialGradient(colors = listOf(firstGlow, Color.Transparent), center = Offset.Zero, radius = r1)
            secondGlowBrush[0] = Brush.radialGradient(colors = listOf(secondGlow, Color.Transparent), center = Offset.Zero, radius = r2)
        }
        drawContext.canvas.save()
        drawContext.canvas.translate(size.width * horizontal, size.height * vertical)
        drawCircle(brush = firstGlowBrush[0]!!, radius = r1, center = Offset.Zero)
        drawContext.canvas.restore()
        drawContext.canvas.save()
        drawContext.canvas.translate(size.width * (1f - horizontal), size.height * (1f - vertical))
        drawCircle(brush = secondGlowBrush[0]!!, radius = r2, center = Offset.Zero)
        drawContext.canvas.restore()
        if (appIcon.id == "violet") {
            // 紫の粒子は画面内の異なる位置でゆっくり上下左右へ漂う。
            for (index in 0 until 36) {
                val speed = 1f + (index % 4) * .25f
                val drift = angle * speed + index * 2.399f
                val center = Offset(
                    size.width * (.06f + ((index * 43 + 17) % 101) / 101f * .88f + .022f * kotlin.math.sin(drift)),
                    size.height * (.06f + ((index * 67 + 29) % 103) / 103f * .88f + .025f * kotlin.math.cos(drift)),
                )
                val radius = size.width * (.0018f + (index % 4) * .0007f)
                val opacity = .45f + .25f * kotlin.math.sin(drift)
                val particleColor = if (dark) Color(0xFFD8ADFF) else Color(0xFF8850C8)
                drawCircle(particleColor.copy(alpha = opacity * .06f), radius * 4f, center)
                drawCircle(particleColor.copy(alpha = opacity * .16f), radius * 2f, center)
                drawCircle(particleColor.copy(alpha = opacity * if (dark) .85f else .65f), radius, center)
            }
            // 位置をずらした落雷が上から伸び、短い発光を残して消える。
            for (index in 0 until 3) {
                val progress = (phase.value * 14f + index * .337f) % 1f
                val strike = (progress / .12f).coerceIn(0f, 1f)
                val opacity = if (progress < .12f) strike else ((.30f - progress) / .18f).coerceIn(0f, 1f)
                if (opacity > 0f) {
                    val baseX = .16f + index * .34f
                    val bolt = effectPaths[index].apply {
                        reset()
                        moveTo(size.width * baseX, -size.height * .02f)
                        for (step in 1..8) {
                            val y = step / 8f * .84f * strike
                            val zigzag = (if (step % 2 == 0) -.045f else .045f) + .018f * kotlin.math.sin(index + step.toFloat())
                            lineTo(size.width * (baseX + zigzag), size.height * y)
                        }
                    }
                    val lightning = if (dark) Color(0xFFCCA7FF) else Color(0xFF9664D9)
                    drawPath(bolt, lightning.copy(alpha = opacity * .11f), style = androidx.compose.ui.graphics.drawscope.Stroke(size.width * .016f))
                    drawPath(bolt, lightning.copy(alpha = opacity * .42f), style = androidx.compose.ui.graphics.drawscope.Stroke(size.width * .003f))
                }
            }
        }
        if (appIcon.id == "ocean") {
            // 泡は下端で生まれて上へ昇り、速さ・半径・横揺れに個体差を付ける。
            for (index in 0 until 48) {
                val speed = 2f + index % 3
                val progress = (phase.value * speed + ((index * 67 + 13) % 113) / 113f) % 1f
                val fade = kotlin.math.sin(progress * kotlin.math.PI.toFloat()).coerceAtLeast(0f)
                val x = ((index * 41 + 23) % 109) / 109f
                val center = Offset(size.width * (x + .035f * kotlin.math.sin(angle * speed + index)), size.height * (1.05f - progress * 1.10f))
                val radius = size.width * (.009f + (index % 5) * .004f) * (.6f + progress * .4f)
                val bubbleColor = if (dark) Color(0xFFABE9FF) else Color(0xFF357FAB)
                drawCircle(bubbleColor.copy(alpha = fade * .045f), radius, center)
                drawCircle(bubbleColor.copy(alpha = fade * .40f), radius, center,
                    style = androidx.compose.ui.graphics.drawscope.Stroke(size.width * .0015f))
                drawCircle((if (dark) Color.White else Color(0xFF77CBE3)).copy(alpha = fade * .65f),
                    radius * .14f, center + Offset(-radius * .36f, -radius * .36f))
            }
        }
        if (appIcon.id == "rose") {
            // 雪は大小の粒と繊細な結晶を組み合わせて上から下へ降らせる。
            val snowColor = if (dark) Color(0xFFE6F8FF) else Color(0xFF4B91B6)
            for (index in 0 until 56) {
                val speed = 2.5f + (index % 4) * .85f
                val progress = (phase.value * speed + ((index * 61 + 7) % 109) / 109f) % 1f
                val fade = kotlin.math.sin(progress * kotlin.math.PI.toFloat()).coerceAtLeast(0f)
                val x = ((index * 43 + 17) % 107) / 107f
                val center = Offset(
                    size.width * (x + .032f * kotlin.math.sin(angle * speed + index)),
                    size.height * (-.04f + progress * 1.08f),
                )
                val radius = size.width * (.0042f + (index % 5) * .0018f)
                drawCircle(snowColor.copy(alpha = fade * if (dark) .11f else .08f), radius * 2.6f, center)
                drawCircle(snowColor.copy(alpha = fade * if (dark) .78f else .56f), radius, center)
                if (index % 3 == 0) {
                    // 前景の大きな雪片は回転する6本軸の結晶で質感を出す。
                    val crystalAngle = angle * 1.8f + index * 1.1f
                    val arm = radius * 1.55f
                    for (axis in 0 until 3) {
                        val theta = crystalAngle + axis * (kotlin.math.PI.toFloat() / 3f)
                        val dx = kotlin.math.cos(theta) * arm
                        val dy = kotlin.math.sin(theta) * arm
                        drawLine(
                            snowColor.copy(alpha = fade * if (dark) .72f else .50f),
                            center - Offset(dx, dy),
                            center + Offset(dx, dy),
                            strokeWidth = (radius * .28f).coerceAtLeast(1.2f),
                            cap = androidx.compose.ui.graphics.StrokeCap.Round,
                        )
                    }
                }
            }
        }
        if (appIcon.id == "sky") {
            val inkColor = if (dark) Color(0xFF8FE6F5) else Color(0xFF268BA9)
            // 水墨の線は太さと透明度を変化させ、波の形だけを上へ流す。
            for (lane in 0..2) {
                for (segment in 0 until 64) {
                    fun inkPoint(step: Int): Offset {
                        val y = step / 64f
                        val wave = kotlin.math.sin(y * 11f + angle * 4f + lane * 1.7f)
                        return Offset(size.width * (.12f + lane * .37f + wave * .055f), size.height * y)
                    }
                    val y = segment / 64f
                    val fade = kotlin.math.sin(y * kotlin.math.PI.toFloat()).coerceAtLeast(0f)
                    val width = size.width * (.002f + .004f * (.5f + .5f * kotlin.math.sin(y * 16f + lane)))
                    drawLine(inkColor.copy(alpha = fade * if (dark) .15f else .10f), inkPoint(segment), inkPoint(segment + 1),
                        strokeWidth = width, cap = androidx.compose.ui.graphics.StrokeCap.Round)
                }
            }
            // 粒子は周期をずらして上昇し、上下端で消えるため折り返しが見えない。
            for (index in 0 until 48) {
                val progress = (phase.value * 4f + ((index * 73 + 19) % 101) / 101f) % 1f
                val envelope = kotlin.math.sin(progress * kotlin.math.PI.toFloat()).coerceAtLeast(0f)
                val fade = envelope * (.25f + .75f * (.5f + .5f * kotlin.math.sin(angle * 3f + index * 2.37f)))
                val x = ((index * 47 + 11) % 103) / 103f * .90f + .05f
                val center = Offset(size.width * (x + .025f * kotlin.math.sin(angle + index)), size.height * (1f - progress))
                val radius = size.width * (.0017f + (index % 3) * .0006f)
                drawCircle(inkColor.copy(alpha = fade * .055f), radius * 6f, center)
                drawCircle(inkColor.copy(alpha = fade * .16f), radius * 3f, center)
                drawCircle((if (dark) Color(0xFFE8FCFF) else Color(0xFF62C7DD)).copy(alpha = fade * .78f), radius, center)
            }
        }
    }
}

@Composable
private fun HomeScreen(
    onOpenFeature: (FeatureRoute) -> Unit,
    onComingSoon: () -> Unit,
    shortcut: FeatureRoute,
    contentBottomPadding: Dp,
    hasHomeArtwork: Boolean = true,
    listState: androidx.compose.foundation.lazy.LazyListState = rememberLazyListState(),
) {
    val preferences = LocalContext.current.getSharedPreferences("appearance", Context.MODE_PRIVATE)
    var widgetOrder by remember {
        mutableStateOf(preferences.getString("home_widget_order", "").orEmpty().split(",").filter { it.isNotBlank() }
            .map { if (it in setOf("qr_scanner", "text_scan")) "scanner" else it }.distinct())
    }
    val homeListState = listState
    val homeContext = LocalContext.current
    val subscriptions by produceState<List<jp.essential.app.feature.subscriptions.Subscription>>(emptyList(), homeContext) {
        value = withContext(Dispatchers.IO) {
            jp.essential.app.feature.subscriptions.SubscriptionStore(homeContext).load()
        }
    }
    val subscriptionSummary = remember(subscriptions) {
        if (subscriptions.isEmpty()) "月額と決済日をカレンダーで確認" else
            "${jp.essential.app.feature.subscriptions.yenText(subscriptions.filter { it.paymentIn(java.time.YearMonth.now()) != null }.sumOf { it.yen })}／月 · ${subscriptions.size}件"
    }
    val orderedFeatures = remember(widgetOrder, subscriptionSummary) {
        listOf(
            FeatureItem("ダウンローダー", "動画・音声・画像を端末へ", EssentialSymbol.Download, EssentialOrange, FeatureRoute.Downloader),
            FeatureItem("スキャナー", "QRコード・写真の文字を読み取る", EssentialSymbol.Qr, EssentialLime, FeatureRoute.Scanner),
            FeatureItem("ファイル参照", "圧縮・変換・背景透過", EssentialSymbol.Media, EssentialRed, FeatureRoute.Files),
            FeatureItem("ミニゲーム", "言葉遊び・マインスイーパー", EssentialSymbol.Game, Color(0xFF9C6BFF), FeatureRoute.MiniGame),
            FeatureItem("L❤VE PDF", "PDF結合・変換・スキャン", EssentialSymbol.Pdf, FeatureRoute.LovePdf.accentColor(), FeatureRoute.LovePdf),
            FeatureItem("QR Create", "URLからQRを作成・保存・共有", EssentialSymbol.Qr, EssentialLime, FeatureRoute.QrCreate),
            FeatureItem("チューニング", "ギター・ウクレレの音程を調整", EssentialSymbol.Media, Color(0xFFB09AF5), FeatureRoute.Tuning),
            FeatureItem("まんなか！", "みんなの駅から集合・遊びを提案", EssentialSymbol.Spark, Color(0xFFFF90B5), FeatureRoute.Mannaka),
            FeatureItem("日課", "カレンダーでタスクとXPを管理", EssentialSymbol.Routine, Color(0xFF27B99A), FeatureRoute.Routine),
            FeatureItem("サブスク管理", subscriptionSummary, EssentialSymbol.Calendar, Color(0xFF69C9B0), FeatureRoute.Subscriptions),
            // その他
            FeatureItem("行程表", "経由地を含めて3形式へ", EssentialSymbol.Calendar, EssentialYellow, FeatureRoute.Schedule),
            FeatureItem("Videodesk", "動画編集", EssentialSymbol.VideoEdit, FeatureRoute.FastEdit.accentColor(), FeatureRoute.FastEdit),
            FeatureItem("Photodesk", "画像編集", EssentialSymbol.PhotoEdit, FeatureRoute.PhotoEdit.accentColor(), FeatureRoute.PhotoEdit),
            FeatureItem("Lightdesk", "フィルターなど", EssentialSymbol.Filter, FeatureRoute.LightEdit.accentColor(), FeatureRoute.LightEdit),
            FeatureItem("Health", "歩数・距離・エネルギー・ハイライト", EssentialSymbol.Run, FeatureRoute.Run.accentColor(), FeatureRoute.Run),
            FeatureItem("通知ログ", "通知を秒単位で記録・keep", EssentialSymbol.Notification, Color(0xFF78D9EF), FeatureRoute.NotificationLog),
        ).sortedBy { widgetOrder.indexOf(it.route?.requestId).takeIf { index -> index >= 0 } ?: Int.MAX_VALUE }
    }
    LazyColumn(
        state = homeListState,
        overscrollEffect = null,
        modifier = Modifier.fillMaxSize().elasticListEdges(),
        contentPadding = PaddingValues(
            start = 20.dp,
            top = 0.dp,
            end = 20.dp,
            bottom = 26.dp + contentBottomPadding + NAVIGATION_CONTENT_CLEARANCE,
        ),
        verticalArrangement = Arrangement.spacedBy(18.dp),
    ) {
        // 全項目を一緒に構成し、画面外のカードもホーム入場時から演出を進める。
        item(key = "home-content") {
            Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(18.dp)) {
                HomeArtwork(shortcut, WindowInsets.safeDrawing.asPaddingValues().calculateTopPadding() + 18.dp, hasHomeArtwork) { onOpenFeature(shortcut) }
                ProgressiveWidget(2) { SectionHeader(title = "使える機能") }

                FeatureGrid(
                    features = orderedFeatures,
                    onReorder = { reordered ->
                        widgetOrder = reordered.mapNotNull { it.route?.requestId }
                        preferences.edit().putString("home_widget_order", widgetOrder.joinToString(",")).apply()
                    },
                    scrollState = homeListState,
                    onClick = { feature ->
                        feature.route?.let(onOpenFeature) ?: onComingSoon()
                    },
                )
            }
        }
    }
}

@Composable
private fun EssentialLogo(
    contentDescription: String?,
    modifier: Modifier = Modifier,
    contentScale: ContentScale = ContentScale.Fit,
) {
    // テーマ切替ではなく、設定で選ばれたアプリアイコンに連動させる。
    Crossfade(LocalEssentialLauncherIcon.current, modifier = modifier, animationSpec = tween(320), label = "Essentialロゴの切り替え") { icon ->
        Image(painterResource(icon.previewDrawableRes),
            contentDescription = contentDescription, modifier = Modifier.fillMaxSize(), contentScale = contentScale)
    }
}

@Composable
private fun AppHeader(hasHomeArtwork: Boolean) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Image(
            painterResource(R.drawable.essential_home_mark),
            contentDescription = "Essentialのアイコン",
            modifier = Modifier.size(50.dp),
        )
        Spacer(Modifier.width(12.dp))
        Text("Essential", color = if (hasHomeArtwork) Color.White else MaterialTheme.colorScheme.onBackground,
            style = MaterialTheme.typography.titleLarge)
    }
}

/** 背景画像を入場演出から分離し、一覧と同じスクロール量を描画へ直接反映する。 */
@Composable
private fun HomeArtworkBackground(painter: androidx.compose.ui.graphics.painter.Painter,
    scrollOffset: () -> Float = { 0f }) {
    val topPadding = WindowInsets.safeDrawing.asPaddingValues().calculateTopPadding() + 18.dp
    Box(Modifier.fillMaxWidth().height(306.dp + topPadding + 72.dp)
        .graphicsLayer { translationY = -scrollOffset() }
        .testTag("home-background-artwork")) {
        Image(
            painter = painter,
            contentDescription = null,
            contentScale = ContentScale.Crop,
            alignment = Alignment.BottomCenter,
            modifier = Modifier.fillMaxSize()
                .graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }
                .drawWithContent {
                    drawContent()
                    drawRect(
                        Brush.verticalGradient(
                            0f to Color.Black,
                            .55f to Color.Black,
                            .72f to Color.Black.copy(alpha = .85f),
                            .88f to Color.Black.copy(alpha = .35f),
                            1f to Color.Transparent,
                        ),
                        blendMode = BlendMode.DstIn,
                    )
                },
        )
        // 時計と名前を画像の明るさに関わらず読みやすくする。
        Box(Modifier.fillMaxWidth().height(92.dp + topPadding).background(
            Brush.verticalGradient(listOf(Color.Black.copy(alpha = .56f), Color.Transparent)),
        ))
    }
}

/** 背景と別に配置した透明な操作領域で、開くモーションなし・戻り先はウィジェットにする。 */
@Composable
private fun HomeArtwork(shortcut: FeatureRoute, topPadding: Dp, hasHomeArtwork: Boolean, onClick: () -> Unit) {
    val (originModifier, openWindow) = rememberWindowExpansionClick(
        onClick = onClick,
        sourceIcon = null,
        expandOnOpen = false,
        closeTargetKey = shortcut,
    )
    Box(Modifier.fillMaxWidth().height(306.dp + topPadding)
        .then(originModifier).clickable(onClickLabel = "${shortcut.displayName()}を開く", onClick = openWindow)
        .testTag("home-artwork-shortcut")) {
        Box(Modifier.padding(top = topPadding)) { ProgressiveWidget(0) { AppHeader(hasHomeArtwork) } }
    }
}

@Composable
private fun SectionHeader(title: String) {
    Text(
        text = title,
        style = MaterialTheme.typography.titleLarge,
        modifier = Modifier.fillMaxWidth(),
    )
}

@Composable
private fun FeatureGrid(
    features: List<FeatureItem>,
    onClick: (FeatureItem) -> Unit,
    onReorder: (List<FeatureItem>) -> Unit,
    scrollState: androidx.compose.foundation.lazy.LazyListState,
) {
    val currentFeatures by rememberUpdatedState(features)
    val currentReorder by rememberUpdatedState(onReorder)
    val bounds = remember { mutableStateMapOf<FeatureRoute, androidx.compose.ui.geometry.Rect>() }
    var dragged by remember { mutableStateOf<FeatureRoute?>(null) }
    val radialGestureGate = LocalRadialGestureGate.current
    var pointer by remember { mutableStateOf(Offset.Zero) }
    var grabOffset by remember { mutableStateOf(Offset.Zero) }
    var gridOrigin by remember { mutableStateOf(Offset.Zero) }
    val haptics = LocalHapticFeedback.current
    val viewHeight = androidx.compose.ui.platform.LocalView.current.height.toFloat()
    val density = androidx.compose.ui.platform.LocalDensity.current
    val edge = with(density) { 100.dp.toPx() }
    fun moveToTarget() {
        val selected = dragged ?: return
        val target = bounds.entries.firstOrNull { it.key != selected && it.value.contains(pointer) }?.key ?: return
        val items = currentFeatures.toMutableList()
        val from = items.indexOfFirst { it.route == selected }
        val to = items.indexOfFirst { it.route == target }
        if (from >= 0 && to >= 0) {
            items.add(to, items.removeAt(from))
            currentReorder(items)
            haptics.performHapticFeedback(androidx.compose.ui.hapticfeedback.HapticFeedbackType.TextHandleMove)
        }
    }
    LaunchedEffect(dragged) {
        if (dragged == null) return@LaunchedEffect
        var previousFrame = androidx.compose.runtime.withFrameNanos { it }
        while (dragged != null) {
            val frame = androidx.compose.runtime.withFrameNanos { it }
            val elapsed = ((frame - previousFrame) / 1_000_000_000f).coerceIn(0f, .032f)
            previousFrame = frame
            val direction = when {
                pointer.y < edge -> -1f
                pointer.y > viewHeight - edge * 2 -> 1f
                else -> 0f
            }
            if (direction != 0f) {
                scrollState.scrollBy(direction * 1125f * elapsed)
                moveToTarget()
            }
        }
    }
    Column(
        modifier = Modifier.onGloballyPositioned { gridOrigin = it.positionInRoot() }
            .pointerInput(Unit) {
                detectDragGesturesAfterLongPress(
                    onDragStart = start@ { position ->
                        if (radialGestureGate?.movedBeforeHold == true) return@start
                        pointer = gridOrigin + position
                        val hit = bounds.entries.firstOrNull { it.value.contains(pointer) }
                        dragged = hit?.key
                        if (hit != null) radialGestureGate?.blockWidgetGesture()
                        grabOffset = hit?.let { pointer - it.value.center } ?: Offset.Zero
                        if (hit != null) haptics.performHapticFeedback(androidx.compose.ui.hapticfeedback.HapticFeedbackType.LongPress)
                    },
                    onDragEnd = { dragged = null },
                    onDragCancel = { dragged = null },
                    onDrag = { change, amount ->
                        if (dragged != null) {
                            change.consume()
                            pointer += amount
                            moveToTarget()
                        }
                    },
                )
            },
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        features.chunked(2).forEachIndexed { rowIndex, rowFeatures ->
            Row(Modifier.fillMaxWidth().zIndex(if (rowFeatures.any { it.route == dragged }) 1f else 0f),
                horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                rowFeatures.forEach { feature ->
                    val selected = feature.route == dragged
                    Box(Modifier.weight(1f).zIndex(if (selected) 1f else 0f).onGloballyPositioned {
                        feature.route?.let { route -> bounds[route] = it.boundsInRoot() }
                    }) {
                        ProgressiveWidget(rowIndex + 3, Modifier.fillMaxWidth().graphicsLayer {
                            if (selected) {
                                val center = bounds[feature.route]?.center ?: pointer
                                translationX = pointer.x - grabOffset.x - center.x
                                translationY = pointer.y - grabOffset.y - center.y
                                scaleX = 1.04f
                                scaleY = 1.04f
                                shadowElevation = 16.dp.toPx()
                            }
                        }) {
                            FeatureCard(feature = feature, onClick = { if (dragged == null) onClick(feature) }, modifier = Modifier.fillMaxWidth())
                        }
                    }
                }
                if (rowFeatures.size == 1) Spacer(Modifier.weight(1f))
            }
        }
    }
}

@Composable
private fun FeatureCard(
    feature: FeatureItem,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    PressableGlassCard(
        onClick = onClick,
        radius = 28.dp,
        originKey = feature.route,
        modifier = modifier.height(164.dp),
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(17.dp),
            verticalArrangement = Arrangement.SpaceBetween,
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.Top,
            ) {
                val iconTint = cardSymbolTint(feature.accent)
                Box(
                    modifier = Modifier
                        .size(44.dp)
                        .background(
                            iconTint.copy(alpha = if (LocalEssentialDark.current) 0.20f else 0.12f),
                            RoundedCornerShape(15.dp),
                        ),
                    contentAlignment = Alignment.Center,
                ) {
                    EssentialSymbol(
                        symbol = feature.symbol,
                        tint = iconTint,
                        modifier = Modifier.size(23.dp).windowExpansionIcon(),
                        description = null,
                    )
                }
                Spacer(Modifier.weight(1f))
                if (feature.route == null) Text(
                    text = "準備中",
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    style = MaterialTheme.typography.labelLarge.copy(fontSize = 11.sp),
                    modifier = Modifier
                        .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.62f), CircleShape)
                        .padding(horizontal = 8.dp, vertical = 5.dp),
                )
            }
            Column {
                Text(
                    text = feature.title,
                    style = MaterialTheme.typography.titleMedium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Spacer(Modifier.height(4.dp))
                Text(
                    text = feature.description,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    style = MaterialTheme.typography.bodyMedium.copy(fontSize = 12.sp, lineHeight = 17.sp),
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

@Composable
private fun FeaturesScreen(
    onOpenFeature: (FeatureRoute) -> Unit,
    onComingSoon: () -> Unit,
    contentBottomPadding: Dp,
) {
    LazyColumn(
        overscrollEffect = null,
        modifier = Modifier.fillMaxSize().elasticListEdges(),
        contentPadding = PaddingValues(
            start = 20.dp,
            top = 22.dp,
            end = 20.dp,
            bottom = 28.dp + contentBottomPadding + NAVIGATION_CONTENT_CLEARANCE,
        ),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        // 画面外の機能も同時に構成し、一覧への入場時から順番に演出する。
        item(key = "features-content") {
            Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(16.dp)) {
                ProgressiveWidget(0) {
                    Column(
                        Modifier
                            .fillMaxWidth()
                            .readableGlassCard(26.dp)
                            .padding(horizontal = 18.dp, vertical = 14.dp),
                    ) {
                        Text("機能一覧", style = MaterialTheme.typography.headlineLarge)
                        Spacer(Modifier.height(5.dp))
                        Text(
                            "利用可能な機能と、これから追加する機能です。",
                            style = MaterialTheme.typography.bodyLarge,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
                ProgressiveWidget(1) {
                    CategoryPanel(
                        title = "ダウンローダー",
                        description = "yt-dlpとFFmpegで動画・音声・画像を保存",
                        symbol = EssentialSymbol.Download,
                        accent = EssentialOrange,
                        onClick = { onOpenFeature(FeatureRoute.Downloader) },
                    )
                }
                ProgressiveWidget(2) {
                    CategoryPanel(
                        title = "スキャナー",
                        description = "QRコード・カメラや写真の文字を読み取る",
                        symbol = EssentialSymbol.Qr,
                        accent = EssentialLime,
                        onClick = { onOpenFeature(FeatureRoute.Scanner) },
                    )
                }
                ProgressiveWidget(3) {
                    CategoryPanel(
                        title = "行程表ジェネレーター",
                        description = "経由地を含む行程をPDF・文章・画像へ出力",
                        symbol = EssentialSymbol.Calendar,
                        accent = EssentialYellow,
                        onClick = { onOpenFeature(FeatureRoute.Schedule) },
                    )
                }
                ProgressiveWidget(4) {
                    CategoryPanel(
                        title = "ファイル参照",
                        description = "画像・動画・音声の圧縮、変換、切り取り",
                        symbol = EssentialSymbol.Media,
                        accent = EssentialRed,
                        onClick = { onOpenFeature(FeatureRoute.Files) },
                    )
                }
                ProgressiveWidget(5) {
                    CategoryPanel(
                        title = "ミニゲーム",
                        description = "言葉遊び・マインスイーパー",
                        symbol = EssentialSymbol.Game,
                        accent = Color(0xFF9C6BFF),
                        onClick = { onOpenFeature(FeatureRoute.MiniGame) },
                    )
                }
                ProgressiveWidget(6) {
                    CategoryPanel(
                        title = "日課",
                        description = "日時を決めてタスクとXPを管理",
                        symbol = EssentialSymbol.Routine,
                        accent = Color(0xFF27B99A),
                        onClick = { onOpenFeature(FeatureRoute.Routine) },
                    )
                }
                ProgressiveWidget(8) {
                    CategoryPanel(
                        title = "まんなか！",
                        description = "何人でも、最寄り駅から集合場所と遊びを探す",
                        symbol = EssentialSymbol.Spark,
                        accent = Color(0xFFFF90B5),
                        onClick = { onOpenFeature(FeatureRoute.Mannaka) },
                    )
                }
                ProgressiveWidget(9) {
                    CategoryPanel(
                        title = "通知ログ",
                        description = "届いた通知を秒単位で記録。keepして保存",
                        symbol = EssentialSymbol.Notification,
                        accent = Color(0xFF78D9EF),
                        onClick = { onOpenFeature(FeatureRoute.NotificationLog) },
                    )
                }
                ProgressiveWidget(10) {
                    CategoryPanel(title = "サブスク管理", description = "月額と決済日をカレンダーで確認",
                        symbol = EssentialSymbol.Calendar, accent = Color(0xFF69C9B0),
                        onClick = { onOpenFeature(FeatureRoute.Subscriptions) })
                }
                ProgressiveWidget(11) {
                    CategoryPanel(title = "チューニング", description = "ギター・ウクレレなどの音程を調整",
                        symbol = EssentialSymbol.Media, accent = Color(0xFFB09AF5),
                        onClick = { onOpenFeature(FeatureRoute.Tuning) })
                }
                ProgressiveWidget(13) {
                    CategoryPanel(title = "Health", description = "歩数・距離・エネルギー",
                        symbol = EssentialSymbol.Run, accent = FeatureRoute.Run.accentColor(),
                        onClick = { onOpenFeature(FeatureRoute.Run) })
                }
                ProgressiveWidget(14) {
                    CategoryPanel(title = "Videodesk", description = "動画編集",
                        symbol = EssentialSymbol.VideoEdit, accent = FeatureRoute.FastEdit.accentColor(),
                        onClick = { onOpenFeature(FeatureRoute.FastEdit) })
                }
                ProgressiveWidget(15) {
                    CategoryPanel(title = "Photodesk", description = "画像編集",
                        symbol = EssentialSymbol.PhotoEdit, accent = FeatureRoute.PhotoEdit.accentColor(),
                        onClick = { onOpenFeature(FeatureRoute.PhotoEdit) })
                }
                ProgressiveWidget(16) {
                    CategoryPanel(title = "Lightdesk", description = "フィルターなど",
                        symbol = EssentialSymbol.Filter, accent = FeatureRoute.LightEdit.accentColor(),
                        onClick = { onOpenFeature(FeatureRoute.LightEdit) })
                }
                ProgressiveWidget(12) {
                    CategoryPanel(title = "QR Create", description = "URLをQRコードへ変換して画像保存・共有",
                        symbol = EssentialSymbol.Qr, accent = EssentialLime,
                        onClick = { onOpenFeature(FeatureRoute.QrCreate) })
                }
                ProgressiveWidget(17) {
                    CategoryPanel(title = "L❤VE PDF", description = "結合・画像PDF・圧縮・回転・HTML・Scan Pro・相互変換",
                        symbol = EssentialSymbol.Pdf, accent = FeatureRoute.LovePdf.accentColor(),
                        onClick = { onOpenFeature(FeatureRoute.LovePdf) })
                }
            }
        }
    }
}

@Composable
private fun CategoryPanel(
    title: String,
    description: String,
    symbol: EssentialSymbol,
    accent: Color,
    available: Boolean = true,
    onClick: () -> Unit,
) {
    PressableGlassCard(
        onClick = onClick,
        radius = 30.dp,
        modifier = Modifier
            .fillMaxWidth()
            .height(132.dp),
    ) {
        Row(
            modifier = Modifier
                .fillMaxSize()
                .padding(18.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                modifier = Modifier
                    .size(62.dp)
                    .background(accent.copy(alpha = 0.20f), RoundedCornerShape(22.dp)),
                contentAlignment = Alignment.Center,
            ) {
                EssentialSymbol(symbol, accent, Modifier.size(28.dp).windowExpansionIcon(), null)
            }
            Spacer(Modifier.width(16.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(title, style = MaterialTheme.typography.titleLarge)
                Spacer(Modifier.height(5.dp))
                Text(
                    description,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            if (available) {
                EssentialSymbol(EssentialSymbol.Arrow, MaterialTheme.colorScheme.onSurfaceVariant, Modifier.size(20.dp), null)
            } else {
                Text("準備中", color = MaterialTheme.colorScheme.onSurfaceVariant,
                    style = MaterialTheme.typography.labelLarge.copy(fontSize = 11.sp),
                    modifier = Modifier.background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.62f), CircleShape)
                        .padding(horizontal = 9.dp, vertical = 6.dp))
            }
        }
    }
}

@Composable
private fun ProfileScreen(
    panelState: androidx.compose.runtime.MutableState<ProfilePanel>,
    darkTheme: Boolean,
    onDarkThemeChange: (Boolean) -> Unit,
    appIcon: AppIconOption,
    selectedLauncherIcon: AppLauncherIcon,
    onLauncherIconChange: (AppLauncherIcon) -> Unit,
    totalXp: Int,
    rewardNotices: List<AppNotice>,
    onNoticesRead: (Set<String>) -> Unit,
    initialSetupRequired: Boolean,
    onProfileIconChange: (String) -> Unit,
    onProfileImagePathChange: (String?) -> Unit,
    onAppIconChange: (AppIconOption) -> Unit,
    motionFps: Int,
    homeShortcut: FeatureRoute,
    onHomeShortcutChange: (FeatureRoute) -> Unit,
    contentBottomPadding: Dp,
    homeBackgroundPath: String? = null,
    onHomeBackgroundChange: (String?) -> Unit = {},
    homeBackgroundEnabled: Boolean = true,
    onHomeBackgroundEnabledChange: (Boolean) -> Unit = {},
) {
    val context = LocalContext.current
    val profileWindowOrigin = remember { WindowExpansionOrigin() }
    val profileStore = remember { ProfileStore(context.applicationContext) }
    val appLevel = calculateAppLevel(totalXp)
    var profileName by remember { mutableStateOf(profileStore.loadName()) }
    var profileIcon by remember { mutableStateOf(profileStore.loadIcon()) }
    var profileImagePath by remember { mutableStateOf(profileStore.loadImagePath()) }
    val syncedProfileRevision by jp.essential.app.feature.account.AccountProfileSync.profileRevision.collectAsState()
    LaunchedEffect(syncedProfileRevision) {
        profileName = profileStore.loadName()
        profileIcon = profileStore.loadIcon()
        profileImagePath = profileStore.loadImagePath()
    }
    var profileBannerPath by remember { mutableStateOf(profileStore.loadBannerPath()) }
    var settingsCategory by rememberSaveable { mutableStateOf("すべて") }
    LaunchedEffect(settingsCategory) { if (settingsCategory == "更新") settingsCategory = "すべて" }
    val backgroundResetRotation = remember { androidx.compose.animation.core.Animatable(0f) }
    var shortcutsExpanded by rememberSaveable { mutableStateOf(false) }
    var cacheClearInProgress by remember { mutableStateOf(false) }
    var cacheClearMessage by remember { mutableStateOf<String?>(null) }
    val settingsScope = rememberCoroutineScope()
    // タブ側でメインへ確定してから表示するため、以前の設定パネルを復元しない。
    var panel by panelState
    LaunchedEffect(panel, rewardNotices) {
        if (panel == ProfilePanel.Notices) {
            onNoticesRead(rewardNotices.filter { !it.read }.map { it.id }.toSet())
        }
    }
    BackHandler(enabled = panel != ProfilePanel.Main) {
        panel = when (panel) {
            ProfilePanel.Updates, ProfilePanel.Account -> ProfilePanel.Settings
            else -> ProfilePanel.Main
        }
    }
    var cropUri by remember { mutableStateOf<android.net.Uri?>(null) }
    var cropBanner by remember { mutableStateOf(false) }
    var cropHome by remember { mutableStateOf(false) }
    val profileImagePicker = rememberLauncherForActivityResult(EssentialMediaPickerContract()) { uri ->
        if (uri != null) { cropHome = false; cropBanner = false; cropUri = uri }
    }
    val profileBannerPicker = rememberLauncherForActivityResult(EssentialMediaPickerContract()) { uri ->
        if (uri != null) { cropHome = false; cropBanner = true; cropUri = uri }
    }
    val homeBackgroundPicker = rememberLauncherForActivityResult(EssentialMediaPickerContract()) { uri ->
        if (uri != null) { cropHome = true; cropBanner = true; cropUri = uri }
    }
    val homeCropAspect = androidx.compose.ui.platform.LocalConfiguration.current.screenWidthDp /
        (306f + WindowInsets.safeDrawing.asPaddingValues().calculateTopPadding().value + 90f)
    val bannerCropAspect = (androidx.compose.ui.platform.LocalConfiguration.current.screenWidthDp - 40f) / 166f
    cropUri?.let { uri ->
        jp.essential.app.profile.ProfileImageEditor(uri, cropBanner, context, onCancel = { cropUri = null }, onSave = { bitmap ->
            val banner = cropBanner
            val home = cropHome
            settingsScope.launch {
                val path = withContext(Dispatchers.IO) { profileStore.saveCroppedImage(bitmap, banner, home) }
                if (path != null) {
                    if (home) onHomeBackgroundChange(path)
                    else if (banner) profileBannerPath = path
                    else {
                        profileImagePath = path
                        onProfileImagePathChange(path)
                        // Essential 内で変更したアイコン画像を Essential Account / Web 版へ自動反映する。
                        withContext(Dispatchers.IO) {
                            jp.essential.app.feature.account.AccountProfileSync.pushLocalProfileToServer(
                                context = context,
                                force = true,
                                clearAvatarWhenMissing = false,
                            )
                        }
                    }
                } else {
                    android.widget.Toast.makeText(context, "画像を保存できませんでした。もう一度お試しください。", android.widget.Toast.LENGTH_LONG).show()
                }
                cropUri = null
            }
        }, bannerAspect = if (cropHome) homeCropAspect else bannerCropAspect)
    }
    val profileDensity = androidx.compose.ui.platform.LocalDensity.current
    val darkProfileTheme = LocalEssentialDark.current
    val editorBackdropProgress by animateFloatAsState(
        targetValue = if (panel == ProfilePanel.Arrange) 1f else 0f,
        animationSpec = spring(dampingRatio = 0.88f, stiffness = 420f),
        label = "プロフィール編集の背面ブラー",
    )
    Box(Modifier.fillMaxSize()) {
    Box(
        Modifier
            .fillMaxSize()
            .graphicsLayer {
                val p = editorBackdropProgress
                if (p > 0.01f) {
                    scaleX = 1f - 0.03f * p
                    scaleY = 1f - 0.03f * p
                    if (Build.VERSION.SDK_INT >= 31) {
                        renderEffect = createSoftGlassBlurEffect(
                            with(profileDensity) { (36.dp * p).toPx() },
                            darkProfileTheme,
                        )
                    }
                }
            },
    ) {
    IconWindowContent(
        targetState = if (panel == ProfilePanel.Settings || panel == ProfilePanel.Updates || panel == ProfilePanel.Account) true else null,
        icon = { EssentialSymbol(EssentialSymbol.Settings, MaterialTheme.colorScheme.onBackground, Modifier.fillMaxSize(), null) },
        sharedOrigin = profileWindowOrigin,
        modifier = Modifier.fillMaxSize(),
    ) { settingsState ->
    val settingsVisible = settingsState == true
    GlassBackdropScope(Modifier.fillMaxSize(), enabled = settingsVisible,
        background = { if (settingsVisible) SettingsGradientBackground() }) {
    LazyColumn(
        overscrollEffect = null, modifier = Modifier.fixedHeaderMask().elasticListEdges().fillMaxSize(),
        contentPadding = PaddingValues(
            start = 20.dp,
            top = 22.dp + if (settingsVisible) 0.dp else WindowInsets.safeDrawing.asPaddingValues().calculateTopPadding(),
            end = 20.dp,
            bottom = 28.dp + contentBottomPadding + NAVIGATION_CONTENT_CLEARANCE,
        ),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        if (settingsVisible) {
            fixedHeader {
                ProfilePanelHeader(title = "設定", onBack = { panel = ProfilePanel.Main })
            }
        } else {
            val panelKey = "profile-main"
            progressiveItem(0, keyPrefix = panelKey) {
                Column(
                    Modifier.fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Box(Modifier.fillMaxWidth().height(212.dp)) {
                        ProfileBanner(
                            imagePath = profileBannerPath,
                            modifier = Modifier.fillMaxWidth().height(166.dp)
                                .clip(RoundedCornerShape(24.dp))
                                .clickable { profileBannerPicker.launch(arrayOf("image/*")) },
                        )
                        ProfileAvatar(
                            profileIcon = profileIcon,
                            imagePath = profileImagePath,
                            modifier = Modifier.align(Alignment.BottomStart).padding(start = 18.dp).size(100.dp)
                                .clip(CircleShape)
                                .clickable { profileImagePicker.launch(arrayOf("image/*")) },
                        )
                        BadgedBox(modifier = Modifier.align(Alignment.BottomEnd).offset(y = 8.dp).size(48.dp), badge = {
                            if (rewardNotices.any { !it.read }) UnreadNoticeDot("profile-bell-unread")
                        }) {
                        ProfileActionButton(
                            icon = EssentialSymbol.Notification,
                            label = "おしらせ",
                            showLabel = false,
                            modifier = Modifier.size(48.dp),
                            onClick = { panel = ProfilePanel.Notices },
                        )
                        }
                    }
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            profileName.ifBlank { "ゲスト" },
                            modifier = Modifier.weight(1f).padding(start = 14.dp),
                            style = MaterialTheme.typography.headlineMedium,
                            fontWeight = FontWeight.Black,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        ProfileActionButton(
                            icon = EssentialSymbol.Edit,
                            label = "プロフィール編集",
                            modifier = Modifier.weight(1f),
                            onClick = { panel = ProfilePanel.Arrange },
                        )
                        ProfileActionButton(
                            icon = EssentialSymbol.Settings,
                            label = "設定",
                            modifier = Modifier.weight(1f),
                            onClick = { panel = ProfilePanel.Settings },
                        )
                    }
                }
            }
            if (!settingsVisible) {
                progressiveItem(1, keyPrefix = panelKey) {
                    ProfileLevelCard(totalXp = totalXp, level = appLevel)
                }
            }
        }
        if (settingsVisible) {
        item(key = "settings-categories") {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                SettingsIdentityHeader(onClick = { panel = ProfilePanel.Updates })
                SettingsSegmentedControl(settingsCategory, onSelected = { settingsCategory = it })
            }
        }
        if (settingsCategory == "すべて" || settingsCategory == "外観") {
        progressiveItem(1, keyPrefix = "profile-settings") {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .glassSurface(28.dp)
                    .padding(19.dp),
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(
                        modifier = Modifier
                            .size(48.dp)
                            .background(MaterialTheme.colorScheme.primaryContainer, RoundedCornerShape(16.dp)),
                        contentAlignment = Alignment.Center,
                    ) {
                        EssentialSymbol(
                            EssentialSymbol.Spark,
                            MaterialTheme.colorScheme.onPrimaryContainer,
                            Modifier.size(23.dp),
                            null,
                        )
                    }
                    Spacer(Modifier.width(14.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Text("ダークテーマ", style = MaterialTheme.typography.titleMedium)
                        Text(
                            if (darkTheme) "落ち着いた暗い配色" else "明るく軽やかな配色",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    ThemeToggle(dark = darkTheme, onToggle = { onDarkThemeChange(!darkTheme) })
                }
            }
        }
        progressiveItem(2, keyPrefix = "profile-settings") {
            AppLauncherIconSettingsCard(
                selected = selectedLauncherIcon,
                onSelect = onLauncherIconChange,
            )
        }
        progressiveItem(3, keyPrefix = "profile-settings") {
            AppDesignSettingsCard(
                selected = appIcon,
                currentLevel = appLevel.level,
                onSelect = onAppIconChange,
            )
        }
        }
        if (settingsCategory in listOf("すべて", "外観", "操作")) {
        item(key = "profile-settings-home-background") {
            Column(Modifier.fillMaxWidth().glassSurface(28.dp).padding(19.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text("ホームの背景", Modifier.weight(1f), style = MaterialTheme.typography.titleLarge)
                    GlassIconButton(onClick = {
                        settingsScope.launch {
                            backgroundResetRotation.animateTo(backgroundResetRotation.targetValue + 360f,
                                spring(dampingRatio = 1f, stiffness = 240f))
                        }
                        settingsScope.launch {
                            withContext(Dispatchers.IO) { profileStore.clearHomeBackground() }
                            onHomeBackgroundChange(profileStore.loadHomeBackgroundPath())
                        }
                    }, modifier = Modifier.testTag("home-background-reset")) {
                        HomeBackgroundResetIcon(Modifier.graphicsLayer { rotationZ = backgroundResetRotation.value })
                    }
                }
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text("ホーム画像を表示", Modifier.weight(1f))
                    GlassSwitch(
                        checked = homeBackgroundEnabled,
                        onCheckedChange = onHomeBackgroundEnabledChange,
                        modifier = Modifier.testTag("home-background-enabled").semantics {
                            contentDescription = "ホーム画像を表示"
                        },
                    )
                }
                Box(Modifier.fillMaxWidth().height(150.dp).clip(RoundedCornerShape(20.dp))
                    .clickable { homeBackgroundPicker.launch(arrayOf("image/*")) }.testTag("home-background-picker")) {
                    if (homeBackgroundPath != null) ProfileBanner(homeBackgroundPath, Modifier.fillMaxSize())
                    else Image(painterResource(R.drawable.home_hero_art), null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop, alignment = Alignment.BottomCenter)
                    Text("タップで変更", Modifier.align(Alignment.BottomCenter).padding(10.dp)
                        .clip(RoundedCornerShape(50)).background(Color.Black.copy(alpha = 0.20f)).padding(horizontal = 14.dp, vertical = 6.dp),
                        color = Color.White.copy(alpha = 0.78f), style = MaterialTheme.typography.labelMedium)
                }
                ProfileActionButton(EssentialSymbol.Home, "ホームのショートカットを設定", Modifier.fillMaxWidth()) { shortcutsExpanded = !shortcutsExpanded }
                AnimatedVisibility(visible = shortcutsExpanded) {
                Column(Modifier.selectableGroup(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    TextButton(onClick = { shortcutsExpanded = false }) { Text("機能一覧を閉じる") }
                    FeatureRoute.entries.forEach { route ->
                        val selected = route == homeShortcut
                        Row(
                            Modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp))
                                .background(if (selected) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surface.copy(alpha = 0.62f))
                                .selectable(selected = selected, role = Role.RadioButton, onClick = { onHomeShortcutChange(route) })
                                .padding(horizontal = 14.dp, vertical = 11.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            EssentialSymbol(route.symbol(), if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                                Modifier.size(24.dp), null)
                            Spacer(Modifier.width(12.dp))
                            Text(route.displayName(), Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge)
                            androidx.compose.material3.RadioButton(selected = selected, onClick = null)
                        }
                    }
                }
            }
        }
        }
        item(key = "profile-settings-chat-background") {
            val chatCtx = LocalContext.current
            val chatLocalStore = remember(chatCtx) { jp.essential.app.feature.chat.EssentialChatLocalStore(chatCtx) }
            val chatBgRev by jp.essential.app.feature.chat.EssentialChatLocalStore.chatBgRevision.collectAsState()
            var chatBgPath by remember(chatBgRev) { mutableStateOf(chatLocalStore.getChatBackgroundPath()) }
            val chatBgPicker = rememberLauncherForActivityResult(androidx.activity.result.contract.ActivityResultContracts.GetContent()) { uri ->
                if (uri == null) return@rememberLauncherForActivityResult
                settingsScope.launch {
                    val saved = withContext(Dispatchers.IO) { chatLocalStore.saveChatBackgroundFromUri(uri) }
                    if (saved != null) chatBgPath = saved
                }
            }
            Column(
                modifier = Modifier.fillMaxWidth().glassSurface(28.dp).padding(19.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text("トーク背景", Modifier.weight(1f), style = MaterialTheme.typography.titleLarge)
                    if (chatBgPath != null) {
                        TextButton(onClick = {
                            settingsScope.launch {
                                withContext(Dispatchers.IO) { chatLocalStore.clearChatBackground() }
                                chatBgPath = null
                            }
                        }) { Text("標準背景に戻す") }
                    }
                }
                val defaultChatBg = if (LocalEssentialDark.current) Color.Black else Color.White
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(132.dp)
                        .clip(RoundedCornerShape(20.dp))
                        .background(defaultChatBg)
                        .clickable { chatBgPicker.launch("image/*") }
                        .testTag("chat-background-picker"),
                    contentAlignment = Alignment.Center,
                ) {
                    val currentPath = chatBgPath
                    if (currentPath != null) {
                        ProfileBanner(currentPath, Modifier.fillMaxSize())
                    }
                    Text(
                        text = if (currentPath != null) "タップで画像を変更" else "デフォルト（黒） · タップで画像を選択",
                        modifier = Modifier
                            .align(Alignment.BottomCenter)
                            .padding(10.dp)
                            .clip(RoundedCornerShape(50))
                            .background(Color.Black.copy(alpha = 0.50f))
                            .padding(horizontal = 14.dp, vertical = 6.dp),
                        color = Color.White.copy(alpha = 0.90f),
                        style = MaterialTheme.typography.labelMedium,
                    )
                }
            }
        }
        }
        if (settingsCategory == "すべて" || settingsCategory == "管理") {
        progressiveItem(7, keyPrefix = "profile-settings-account") {
            jp.essential.app.feature.account.AccountSettingsEntryCard(
                onOpen = { panel = ProfilePanel.Account },
            )
        }
        progressiveItem(8, keyPrefix = "profile-settings-health") {
            HealthSettingsCard()
        }
        progressiveItem(9, keyPrefix = "profile-settings") {
            Column(
                modifier = Modifier.fillMaxWidth().glassSurface(28.dp).padding(19.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Text("キャッシュ", style = MaterialTheme.typography.titleMedium)
                Text(
                    "一時ファイルを削除します。プロフィールや設定は残ります。",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                // 外側カード自体が単一の Liquid Glass を持つため、内側ボタンにはガラスを重ねない
                val clearInteraction = remember { MutableInteractionSource() }
                val clearPressed by clearInteraction.collectIsPressedAsState()
                val clearScale by animateFloatAsState(
                    targetValue = if (clearPressed) 0.98f else 1f,
                    animationSpec = spring(stiffness = 560f),
                    label = "キャッシュクリア押下",
                )
                androidx.compose.material3.Button(
                    onClick = {
                        cacheClearInProgress = true
                        cacheClearMessage = null
                        settingsScope.launch {
                            val result = runCatching {
                                withContext(Dispatchers.IO) { StorageMaintenance.clearUserCache(context) }
                            }
                            cacheClearMessage = result.fold(
                                onSuccess = { cleared ->
                                    if (cleared.removedEntries == 0) "削除するキャッシュはありません"
                                    else "キャッシュを削除しました（${cleared.reclaimedBytes / 1024} KiB）"
                                },
                                onFailure = { "キャッシュを削除できませんでした" },
                            )
                            cacheClearInProgress = false
                        }
                    },
                    enabled = !cacheClearInProgress,
                    shape = RoundedCornerShape(24.dp),
                    colors = androidx.compose.material3.ButtonDefaults.buttonColors(
                        containerColor = MaterialTheme.colorScheme.primaryContainer,
                        contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
                    ),
                    elevation = androidx.compose.material3.ButtonDefaults.buttonElevation(0.dp, 0.dp, 0.dp, 0.dp, 0.dp),
                    interactionSource = clearInteraction,
                    modifier = Modifier
                        .fillMaxWidth()
                        .graphicsLayer { scaleX = clearScale; scaleY = clearScale },
                ) {
                    Text(if (cacheClearInProgress) "削除中..." else "キャッシュをクリア")
                }
                cacheClearMessage?.let { message ->
                    Text(message, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
        progressiveItem(7, keyPrefix = "profile-settings") {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .glassSurface(28.dp)
                    .padding(19.dp),
                verticalArrangement = Arrangement.spacedBy(15.dp),
            ) {
                SettingValue("アプリ", "Essential ${jp.essential.app.update.UpdatePolicy.displayVersion(BuildConfig.VERSION_NAME)}")
                SettingValue("配布版", if (BuildConfig.IS_XIAOMI_PACKAGE) "Xiaomi" else "Universal")
                SettingValue("機能", "${FeatureRoute.entries.size}機能を搭載")
            }
        }
        progressiveItem(8, keyPrefix = "profile-settings") {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.Center,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                EssentialLogo(
                    contentDescription = null,
                    modifier = Modifier
                        .size(42.dp)
                        .clip(RoundedCornerShape(13.dp)),
                    contentScale = ContentScale.Crop,
                )
                Spacer(Modifier.width(10.dp))
                Text(
                    "Essential · 毎日に、ひとつの入り口",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }

        }
        }
    }
    }
    }
    IconWindowContent(
        targetState = if (panel == ProfilePanel.Updates) true else null,
        sharedOrigin = profileWindowOrigin,
        icon = { EssentialSymbol(EssentialSymbol.Settings, MaterialTheme.colorScheme.primary, Modifier.fillMaxSize(), null) },
        modifier = Modifier.fillMaxSize(),
    ) { updatesVisible ->
        if (updatesVisible == true) jp.essential.app.update.AppUpdatesScreen(
            onBack = { panel = ProfilePanel.Settings }, bottomPadding = contentBottomPadding + NAVIGATION_CONTENT_CLEARANCE)
    }
    IconWindowContent(
        targetState = if (panel == ProfilePanel.Account) true else null,
        sharedOrigin = profileWindowOrigin,
        icon = { EssentialSymbol(EssentialSymbol.Profile, MaterialTheme.colorScheme.primary, Modifier.fillMaxSize(), null) },
        modifier = Modifier.fillMaxSize(),
    ) { accountVisible ->
        if (accountVisible == true) {
            GlassBackdropScope(Modifier.fillMaxSize(), background = {
                AnimatedBackdrop(appIcon, motionEnabled = appIcon.id == "rose" || !lightweightGlass)
                ThemeMotifBackground(appIcon.id, darkTheme, motionEnabled = appIcon.id in setOf("reference", "rose", "ruby") || !lightweightGlass)
            }) {
                jp.essential.app.feature.account.EssentialAccountScreen(
                    onBack = { panel = ProfilePanel.Settings },
                    bottomPadding = contentBottomPadding + NAVIGATION_CONTENT_CLEARANCE,
                )
            }
        }
    }
    IconWindowContent(
        targetState = if (panel == ProfilePanel.Notices) true else null,
        sharedOrigin = profileWindowOrigin,
        icon = { EssentialSymbol(EssentialSymbol.Notification, MaterialTheme.colorScheme.primary, Modifier.fillMaxSize(), null) },
        modifier = Modifier.fillMaxSize(),
    ) { noticesVisible ->
        if (noticesVisible == true) {
            GlassBackdropScope(Modifier.fillMaxSize(), background = {
                AnimatedBackdrop(appIcon, motionEnabled = appIcon.id == "rose" || !lightweightGlass)
                ThemeMotifBackground(appIcon.id, darkTheme, motionEnabled = appIcon.id in setOf("reference", "rose", "ruby") || !lightweightGlass)
            }) {
                RewardNoticesContent(rewardNotices,
                    bottomPadding = contentBottomPadding + NAVIGATION_CONTENT_CLEARANCE,
                    onBack = { panel = ProfilePanel.Main })
            }
        }
    }
    }
    if (editorBackdropProgress > 0.005f) {
        val scrimColor = if (darkProfileTheme) {
            Color(0xFF0A0D14).copy(alpha = 0.62f * editorBackdropProgress)
        } else {
            Color(0xFFEFF3FA).copy(alpha = 0.64f * editorBackdropProgress)
        }
        Box(
            Modifier
                .fillMaxSize()
                .background(scrimColor)
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    onClick = { panel = ProfilePanel.Main },
                ),
        )
    }
    IconWindowContent(
        targetState = if (panel == ProfilePanel.Arrange) true else null,
        icon = { EssentialSymbol(EssentialSymbol.Edit, MaterialTheme.colorScheme.primary, Modifier.fillMaxSize(), null) },
        modifier = Modifier.fillMaxSize().padding(bottom = contentBottomPadding),
        sharedOrigin = profileWindowOrigin,
    ) { editorVisible ->
        if (editorVisible == true) {
        ProfileEditorPanel(
            profileName = profileName,
            onProfileNameChange = { value ->
                profileName = value.take(15)
                profileStore.saveName(profileName)
            },
            profileIcon = profileIcon,
            profileImagePath = profileImagePath,
            profileBannerPath = profileBannerPath,
            onChooseImage = { profileImagePicker.launch(arrayOf("image/*")) },
            onChooseBanner = { profileBannerPicker.launch(arrayOf("image/*")) },
            onClearBanner = {
                profileStore.clearBanner()
                profileBannerPath = null
            },
            onDone = {
                panel = ProfilePanel.Main
                settingsScope.launch(Dispatchers.IO) {
                    jp.essential.app.feature.account.AccountProfileSync.pushLocalProfileToServer(
                        context = context,
                        force = false,
                        clearAvatarWhenMissing = false,
                    )
                }
            },
            onClearImage = {
                profileStore.clearImage()
                profileImagePath = null
                onProfileImagePathChange(null)
                settingsScope.launch(Dispatchers.IO) {
                    jp.essential.app.feature.account.AccountProfileSync.pushLocalProfileToServer(
                        context = context,
                        force = true,
                        clearAvatarWhenMissing = true,
                    )
                }
            },
            onIconSelected = { icon ->
                profileIcon = icon
                profileStore.saveIcon(icon)
                profileStore.clearImage()
                profileImagePath = null
                onProfileIconChange(icon)
                onProfileImagePathChange(null)
                settingsScope.launch(Dispatchers.IO) {
                    jp.essential.app.feature.account.AccountProfileSync.pushLocalProfileToServer(
                        context = context,
                        force = true,
                        clearAvatarWhenMissing = true,
                    )
                }
            },
        )
        }
    }
    }
}

/** 配布パッケージの種類と実際のアプリバージョンを設定の先頭へ表示する。 */
@Composable
internal fun SettingsIdentityHeader(onClick: () -> Unit, updateModel: jp.essential.app.update.AppUpdateModel = androidx.lifecycle.viewmodel.compose.viewModel()) {
    val (origin, open) = rememberWindowExpansionClick(onClick)
    val colors = MaterialTheme.colorScheme
    val name = if (BuildConfig.IS_XIAOMI_PACKAGE) "Essential Xiaomi" else "Essential Universal"
    BoxWithConstraints(Modifier.fillMaxWidth().then(origin).clip(RoundedCornerShape(28.dp)).clickable(onClick = open).testTag("settings-update-entry").heightIn(min = 248.dp)) {
        val titleSize = if (maxWidth < 340.dp) 29.sp else 34.sp
        Column(Modifier.fillMaxWidth().padding(vertical = 66.dp), horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(16.dp)) {
            Text(name, style = MaterialTheme.typography.headlineLarge.copy(
                brush = Brush.horizontalGradient(listOf(colors.primary, colors.tertiary)),
                fontSize = titleSize, fontWeight = FontWeight.Bold, letterSpacing = (-1).sp),
                maxLines = 1)
            Text(jp.essential.app.update.UpdatePolicy.displayVersion(BuildConfig.VERSION_NAME), style = MaterialTheme.typography.titleMedium,
                color = colors.onSurfaceVariant)
            if (updateModel.release != null) {
                Spacer(Modifier.height(24.dp))
                jp.essential.app.update.PendingUpdateButton(onClick = open)
            }
        }
    }
}

/** 二つの矢印で初期背景への復帰を示す。 */
@Composable
private fun HomeBackgroundResetIcon(modifier: Modifier = Modifier) {
    val tint = MaterialTheme.colorScheme.onSurface
    Canvas(modifier.size(24.dp).semantics { contentDescription = "初期画像に戻す" }) {
        val stroke = 1.8.dp.toPx()
        val bounds = androidx.compose.ui.geometry.Size(size.width * 0.7f, size.height * 0.7f)
        val origin = Offset(size.width * 0.15f, size.height * 0.15f)
        drawArc(tint, 205f, 130f, false, origin, bounds, style = Stroke(stroke, cap = StrokeCap.Round))
        drawArc(tint, 25f, 130f, false, origin, bounds, style = Stroke(stroke, cap = StrokeCap.Round))
        val arrows = Path().apply {
            moveTo(size.width * 0.71f, size.height * 0.15f); lineTo(size.width * 0.83f, size.height * 0.36f); lineTo(size.width * 0.61f, size.height * 0.36f)
            moveTo(size.width * 0.29f, size.height * 0.85f); lineTo(size.width * 0.17f, size.height * 0.64f); lineTo(size.width * 0.39f, size.height * 0.64f)
        }
        drawPath(arrows, tint, style = Stroke(stroke, cap = StrokeCap.Round, join = androidx.compose.ui.graphics.StrokeJoin.Round))
    }
}

@Composable
private fun ProfileActionButton(
    icon: EssentialSymbol,
    label: String,
    modifier: Modifier = Modifier,
    showLabel: Boolean = true,
    onClick: () -> Unit,
) {
    val (originModifier, openWindow) = rememberWindowExpansionClick(onClick)
    val interactionSource = remember { MutableInteractionSource() }
    val pressed by interactionSource.collectIsPressedAsState()
    val scale by animateFloatAsState(
        targetValue = if (pressed) 0.98f else 1f,
        animationSpec = spring(dampingRatio = 0.72f, stiffness = 520f),
        label = "プロフィール操作ボタンの押下",
    )
    Row(
        modifier = modifier.then(originModifier)
            .graphicsLayer(scaleX = scale, scaleY = scale)
            .clip(RoundedCornerShape(18.dp))
            .glassSurface(18.dp)
            .clickable(
                interactionSource = interactionSource,
                indication = null,
                onClick = openWindow,
            )
            .padding(horizontal = 13.dp, vertical = 12.dp),
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        EssentialSymbol(icon, MaterialTheme.colorScheme.onSurface, Modifier.size(20.dp), label)
        if (showLabel) {
            Spacer(Modifier.width(7.dp))
            Text(label, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurface)
        }
    }
}

@Composable
private fun ProfilePanelHeader(title: String, onBack: () -> Unit) {
    FeatureHeader(title, onBack)
}

@Composable
private fun ProfileEditorPanel(
    profileName: String,
    onProfileNameChange: (String) -> Unit,
    profileIcon: String,
    profileImagePath: String?,
    profileBannerPath: String?,
    onChooseImage: () -> Unit,
    onChooseBanner: () -> Unit,
    onClearBanner: () -> Unit,
    onDone: () -> Unit,
    onClearImage: () -> Unit,
    onIconSelected: (String) -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val dark = LocalEssentialDark.current
    val sheetShape = RoundedCornerShape(topStart = 32.dp, topEnd = 32.dp)
    val sheetBackdropFill = if (dark) Color(0xFF1A1E28).copy(alpha = 0.88f) else Color(0xFFF6F9FF).copy(alpha = 0.90f)
    Column(
        Modifier.fillMaxWidth().fillMaxHeight().padding(top = WindowInsets.safeDrawing.asPaddingValues().calculateTopPadding()).imePadding()
            .clip(sheetShape)
            .background(sheetBackdropFill, sheetShape)
            .liquidGlass(sheetShape, sampleBackdrop = false)
            .padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Box(Modifier.align(Alignment.CenterHorizontally).width(40.dp).height(4.dp)
            .clip(CircleShape).background(colors.onSurface.copy(alpha = 0.2f)))
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("PROFILE", style = MaterialTheme.typography.labelSmall, color = colors.primary)
                Text("プロフィール編集", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
            }
            TextButton(onClick = onDone) { Text("閉じる") }
        }
        Column(Modifier.weight(1f).elasticListEdges().verticalScroll(rememberScrollState(), overscrollEffect = null), verticalArrangement = Arrangement.spacedBy(16.dp)) {
            Box(Modifier.fillMaxWidth().height(170.dp)) {
                ProfileBanner(profileBannerPath, Modifier.fillMaxWidth().height(125.dp)
                    .clip(RoundedCornerShape(24.dp)).clickable(onClick = onChooseBanner))
                ProfileAvatar(profileIcon, profileImagePath, Modifier.align(Alignment.BottomStart)
                    .padding(start = 14.dp).size(84.dp).clip(CircleShape)
                    .border(4.dp, colors.surface, CircleShape).clickable(onClick = onChooseImage))
                Text("背景をタップして変更", Modifier.align(Alignment.TopEnd).padding(12.dp)
                    .background(Color.Black.copy(alpha = 0.45f), CircleShape).padding(horizontal = 10.dp, vertical = 6.dp),
                    color = Color.White, style = MaterialTheme.typography.labelSmall)
            }
            GlassInput(
                value = profileName, onValueChange = onProfileNameChange,
                modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(20.dp),
                label = { Text("表示名") }, supportingText = { Text("${profileName.length} / 15") }, singleLine = true,
            )
            Text("アイコン", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                GlassOutlinedButton(onClick = onChooseImage) { Text("写真から選ぶ") }
                if (profileImagePath != null) TextButton(onClick = onClearImage) { Text("絵文字に戻す") }
            }
            LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf("🌱", "🌸", "🔥", "🌙", "⚡", "🧊", "🌹").forEach { icon ->
                    item(key = icon) {
                        val selected = icon == profileIcon && profileImagePath == null
                        Box(Modifier.size(52.dp).clip(RoundedCornerShape(16.dp))
                            .background(if (selected) colors.primaryContainer else colors.onSurface.copy(alpha = 0.06f))
                            .border(1.dp, if (selected) colors.primary else colors.outline.copy(alpha = 0.2f), RoundedCornerShape(16.dp))
                            .clickable { onIconSelected(icon) }, contentAlignment = Alignment.Center) {
                            Text(icon, style = MaterialTheme.typography.headlineSmall)
                        }
                    }
                }
            }
            if (profileBannerPath != null) TextButton(onClick = onClearBanner) { Text("背景を標準に戻す") }
        }
        GlassButton(onClick = onDone, modifier = Modifier.fillMaxWidth().height(50.dp), shape = RoundedCornerShape(18.dp)) {
            Text("完了", fontWeight = FontWeight.Bold)
        }
    }
}

@Composable
private fun ProfileBanner(imagePath: String?, modifier: Modifier = Modifier) {
    val drawable by produceState<android.graphics.drawable.Drawable?>(null, imagePath) {
        value = imagePath?.let { path ->
            withContext(Dispatchers.IO) {
                runCatching {
                    if (Build.VERSION.SDK_INT >= 28) {
                        ImageDecoder.decodeDrawable(ImageDecoder.createSource(java.io.File(path))) { decoder, info, _ ->
                            // 高解像度の静止画・GIFを背景表示に必要な寸法へ抑え、復帰時のメモリ負荷を減らす。
                            val longest = maxOf(info.size.width, info.size.height)
                            if (longest > 1920) {
                                val scale = 1920f / longest
                                decoder.setTargetSize(
                                    (info.size.width * scale).toInt().coerceAtLeast(1),
                                    (info.size.height * scale).toInt().coerceAtLeast(1),
                                )
                            }
                        }
                    } else {
                        decodeSampledFileBitmap(path, 1920)?.let {
                            android.graphics.drawable.BitmapDrawable(android.content.res.Resources.getSystem(), it)
                        }
                    }
                }.getOrNull()
            }
        }
    }
    DisposableEffect(drawable) {
        onDispose { if (Build.VERSION.SDK_INT >= 28) (drawable as? AnimatedImageDrawable)?.stop() }
    }
    Box(
        modifier = modifier.background(
            Brush.linearGradient(
                listOf(Color(0xFF1D8F91), Color(0xFF4779C1), Color(0xFF7559B4)),
            ),
        ),
    ) {
        if (drawable != null) {
            AndroidView(
                factory = { context -> ImageView(context).apply { scaleType = ImageView.ScaleType.CENTER_CROP } },
                update = { imageView ->
                    if (imageView.drawable !== drawable) imageView.setImageDrawable(drawable)
                    if (Build.VERSION.SDK_INT >= 28) (drawable as? AnimatedImageDrawable)?.start()
                },
                modifier = Modifier.fillMaxSize(),
            )
        }
    }
}

@Composable
private fun ProfileAvatar(
    profileIcon: String,
    imagePath: String?,
    modifier: Modifier = Modifier,
) {
    val bitmap by produceState<Bitmap?>(initialValue = null, key1 = imagePath) {
        value = imagePath?.let { path ->
            withContext(Dispatchers.IO) { decodeProfileAvatar(path) }
        }
    }
    val colors = MaterialTheme.colorScheme
    BoxWithConstraints(
        modifier = modifier
            .graphicsLayer {
                shadowElevation = 9.dp.toPx()
                shape = CircleShape
                clip = false
            }
            .background(
                Brush.sweepGradient(
                    listOf(colors.primary, colors.tertiary, colors.secondary, colors.primary),
                ),
                CircleShape,
            )
            .padding(1.dp)
            .clip(CircleShape)
            .background(colors.surfaceVariant),
        contentAlignment = Alignment.Center,
    ) {
        val iconFontSize = (minOf(maxWidth, maxHeight).value * 0.60f).coerceIn(16f, 54f).sp
        val avatarBitmap = bitmap
        if (avatarBitmap != null) {
            val avatarImage = remember(avatarBitmap) { avatarBitmap.asImageBitmap() }
            Image(
                bitmap = avatarImage,
                contentDescription = "プロフィール画像",
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize().clip(CircleShape),
            )
        } else {
            Text(profileIcon, fontSize = iconFontSize, maxLines = 1)
        }
    }
}

private fun decodeSampledFileBitmap(path: String, maxEdge: Int): Bitmap? {
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeFile(path, bounds)
    if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
    var sampleSize = 1
    while (maxOf(bounds.outWidth, bounds.outHeight) / sampleSize > maxEdge) sampleSize *= 2
    return runCatching {
        BitmapFactory.decodeFile(path, BitmapFactory.Options().apply { inSampleSize = sampleSize })
    }.getOrNull()
}

private fun decodeProfileAvatar(path: String): Bitmap? {
    val bitmap = decodeSampledFileBitmap(path, 512) ?: return null
    val rotation = runCatching { ExifInterface(path).rotationDegrees }.getOrDefault(0)
    if (rotation == 0) return bitmap
    val rotated = Bitmap.createBitmap(
        bitmap,
        0,
        0,
        bitmap.width,
        bitmap.height,
        Matrix().apply { postRotate(rotation.toFloat()) },
        true,
    )
    if (rotated !== bitmap) bitmap.recycle()
    return rotated
}

@Composable
private fun ProfileLevelCard(totalXp: Int, level: AppLevel) {
    val progress by animateFloatAsState(level.progress.coerceIn(0f, 1f),
        animationSpec = spring(dampingRatio = .9f, stiffness = 650f), label = "プロフィールXPゲージ")
    Column(
        modifier = Modifier.fillMaxWidth().liquidGlass(24.dp).padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text("LV ${level.level}", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Black)
        Text(
            if (level.level >= jp.essential.app.profile.MAX_APP_LEVEL || level.pointsForNextLevel <= 0) "次のLVまで 0 XP（最大レベル）"
            else "次のLVまで ${level.pointsForNextLevel - level.pointsInLevel} XP",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Box(Modifier.fillMaxWidth().height(8.dp).clip(CircleShape)
            .background(MaterialTheme.colorScheme.onSurface.copy(alpha = .16f))
            .testTag("profile-xp-progress")
            .semantics { progressBarRangeInfo = ProgressBarRangeInfo(level.progress.coerceIn(0f, 1f), 0f..1f) }) {
            if (progress > 0f) {
                Box(Modifier.fillMaxWidth(progress).fillMaxHeight()
                    .background(MaterialTheme.colorScheme.primary, CircleShape))
            }
        }
        Text("総XP $totalXp", style = MaterialTheme.typography.labelLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

/**
 * アプリ設定内の「Health」管理カード。
 * Health Connect の連携・再同期、1日の歩数目標／歩幅／体重、身体活動権限をここへ集約する。
 */
@Composable
private fun HealthSettingsCard() {
    val context = LocalContext.current
    val appContext = context.applicationContext
    val dark = LocalEssentialDark.current
    val store = remember(appContext) { jp.essential.app.feature.run.RunStore(appContext) }
    val hcState by jp.essential.app.feature.run.HealthConnectSyncManager.state.collectAsState()

    var dailyGoal by remember { mutableStateOf(store.dailyStepGoal) }
    var strideCm by remember { mutableStateOf(store.strideCm) }
    var weightKg by remember { mutableStateOf(store.weightKg) }
    var widgetThemeMode by remember {
        mutableStateOf(jp.essential.app.feature.run.HealthStepWidgetUpdater.readThemeMode(appContext))
    }
    var showGoalsDialog by remember { mutableStateOf(false) }
    var hasActivityPermission by remember {
        mutableStateOf(jp.essential.app.feature.run.RunStepSyncCoordinator.hasActivityPermission(context))
    }
    val sensorAvailable = remember {
        (context.getSystemService(android.content.Context.SENSOR_SERVICE) as? android.hardware.SensorManager)
            ?.getDefaultSensor(android.hardware.Sensor.TYPE_STEP_COUNTER) != null
    }

    LaunchedEffect(Unit) {
        jp.essential.app.feature.run.HealthConnectSyncManager.refreshStatus(appContext)
    }

    val hcPermissionLauncher = rememberLauncherForActivityResult(
        androidx.health.connect.client.PermissionController.createRequestPermissionResultContract(),
    ) { granted ->
        if (granted.containsAll(jp.essential.app.feature.run.HealthConnectSyncManager.requiredPermissions)) {
            jp.essential.app.feature.run.RunStepSyncCoordinator.syncHealthConnect(appContext, forceFullHistory = true)
        }
    }

    val activityPermissionLauncher = rememberLauncherForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.RequestPermission(),
    ) { granted ->
        hasActivityPermission = granted
        if (granted) jp.essential.app.feature.run.RunStepSyncCoordinator.syncOnAppOpen(appContext)
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .glassSurface(28.dp)
            .padding(19.dp)
            .testTag("health-settings-card"),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            jp.essential.app.feature.run.HealthFlameIcon(modifier = Modifier.size(18.dp))
            Text("Health", style = MaterialTheme.typography.titleLarge)
        }

        // Health Connect 連携・再同期
        val statusText = when {
            hcState.syncing -> "Health Connect 同期中..."
            hcState.hasPermissions -> "接続済み（${jp.essential.app.feature.run.HealthConnectSyncManager.formatLastSync(hcState.lastSyncedAtMillis)}・${hcState.importedDays}日分）"
            hcState.availability == jp.essential.app.feature.run.HealthConnectAvailability.Available -> "未接続（過去の歩数・距離・kcalを取得）"
            hcState.availability == jp.essential.app.feature.run.HealthConnectAvailability.UpdateRequired -> "Health Connectの更新が必要です"
            else -> "この端末はHealth Connect非対応です"
        }
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Column(Modifier.weight(1f)) {
                Text("Health Connect", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                Text(
                    statusText,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            if (hcState.availability == jp.essential.app.feature.run.HealthConnectAvailability.Available) {
                GlisseButton(
                    onClick = {
                        if (hcState.hasPermissions) {
                            jp.essential.app.feature.run.RunStepSyncCoordinator.syncHealthConnect(appContext, forceFullHistory = false)
                        } else {
                            hcPermissionLauncher.launch(jp.essential.app.feature.run.HealthConnectSyncManager.allPermissions)
                        }
                    },
                    dark = dark,
                    variant = GlisseButtonVariant.Glass,
                    controlSize = GlisseControlSize.Sm,
                    enabled = !hcState.syncing,
                    tint = if (dark) Color(0xFF64B5FF) else Color(0xFF0A66D6),
                ) {
                    Text(if (hcState.hasPermissions) "再同期" else "接続", fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                }
            }
        }

        if (hcState.availability == jp.essential.app.feature.run.HealthConnectAvailability.Available &&
            hcState.hasPermissions && !hcState.hasExercisePermission
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Text(
                    "歩行時間（運動）の権限",
                    style = MaterialTheme.typography.bodyMedium,
                    modifier = Modifier.weight(1f),
                )
                GlisseButton(
                    onClick = { hcPermissionLauncher.launch(jp.essential.app.feature.run.HealthConnectSyncManager.allPermissions) },
                    dark = dark,
                    variant = GlisseButtonVariant.Glass,
                    controlSize = GlisseControlSize.Sm,
                    enabled = !hcState.syncing,
                    tint = if (dark) Color(0xFF64B5FF) else Color(0xFF0A66D6),
                ) {
                    Text("許可する", fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                }
            }
        }

        if (sensorAvailable && !hasActivityPermission) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Text(
                    "身体活動の権限",
                    style = MaterialTheme.typography.bodyMedium,
                    modifier = Modifier.weight(1f),
                )
                GlisseButton(
                    onClick = { activityPermissionLauncher.launch(android.Manifest.permission.ACTIVITY_RECOGNITION) },
                    dark = dark,
                    variant = GlisseButtonVariant.Glass,
                    controlSize = GlisseControlSize.Sm,
                    tint = if (dark) Color(0xFF64B5FF) else Color(0xFF0A66D6),
                ) {
                    Text("許可する", fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                }
            }
        }

        androidx.compose.material3.HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f))

        // 目標・歩幅・体重
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(14.dp))
                .clickable { showGoalsDialog = true }
                .padding(vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Column(Modifier.weight(1f)) {
                Text("目標・歩幅・体重", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                Text(
                    "目標 ${jp.essential.app.feature.run.HealthMetric.Steps.formatValue(dailyGoal.toDouble())} 歩 / ${strideCm.toInt()} cm / ${weightKg.toInt()} kg",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Text("編集", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
        }

        androidx.compose.material3.HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f))

        // ウィジェット外観（自動 / ライト / ダーク）
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text("ウィジェット外観", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
            GlisseSegmentedControl(
                items = jp.essential.app.feature.run.HealthWidgetThemeMode.entries,
                selected = widgetThemeMode,
                labelOf = { it.label },
                onSelect = { mode ->
                    widgetThemeMode = mode
                    jp.essential.app.feature.run.HealthStepWidgetUpdater.saveThemeMode(appContext, mode)
                },
                dark = dark,
                controlSize = GlisseControlSize.Md,
                thumbInset = 2.dp,
                fontSize = 13.sp,
                containerTestTag = "health-widget-theme-segments",
                itemTestTag = { "health-widget-theme-${it.id}" },
            )
        }
    }

    if (showGoalsDialog) {
        jp.essential.app.feature.run.HealthGoalsDialog(
            initialGoal = dailyGoal,
            initialStride = strideCm,
            initialWeight = weightKg,
            onDismiss = { showGoalsDialog = false },
            onSave = { goal, stride, weight ->
                store.dailyStepGoal = goal
                store.strideCm = stride
                store.weightKg = weight
                dailyGoal = store.dailyStepGoal
                strideCm = store.strideCm
                weightKg = store.weightKg
                jp.essential.app.feature.run.HealthStepWidgetUpdater.updateAllIfPresent(appContext)
                showGoalsDialog = false
            },
        )
    }
}

/**
 * 設定画面でアプリアイコン（ライト版／ダーク版）を自由に切り替えるカード。
 * 表示テーマ（ダーク／ライト）とは独立して動作する。
 */
@Composable
private fun AppLauncherIconSettingsCard(
    selected: AppLauncherIcon,
    onSelect: (AppLauncherIcon) -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .glassSurface(28.dp)
            .padding(19.dp)
            .testTag("launcher-icon-settings-card"),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Text("アプリアイコン", style = MaterialTheme.typography.titleLarge)
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .selectableGroup(),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            AppLauncherIcon.entries.forEach { icon ->
                val isSelected = icon == selected
                val cardShape = RoundedCornerShape(22.dp)
                val accent = MaterialTheme.colorScheme.primary
                val bgColor = if (isSelected) {
                    MaterialTheme.colorScheme.primaryContainer.copy(alpha = if (LocalEssentialDark.current) 0.55f else 0.85f)
                } else {
                    MaterialTheme.colorScheme.surface.copy(alpha = if (LocalEssentialDark.current) 0.35f else 0.60f)
                }
                val borderColor = if (isSelected) accent else MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.55f)
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .clip(cardShape)
                        .background(bgColor, cardShape)
                        .border(if (isSelected) 2.dp else 1.dp, borderColor, cardShape)
                        .selectable(
                            selected = isSelected,
                            role = Role.RadioButton,
                            onClick = { onSelect(icon) },
                        )
                        .padding(vertical = 14.dp, horizontal = 10.dp)
                        .testTag("launcher-icon-option-${icon.id}"),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Image(
                        painter = painterResource(icon.previewDrawableRes),
                        contentDescription = "Essential ${icon.label}アイコン",
                        contentScale = ContentScale.Crop,
                        modifier = Modifier
                            .size(58.dp)
                            .clip(RoundedCornerShape(16.dp)),
                    )
                    Text(
                        text = icon.label,
                        style = MaterialTheme.typography.titleMedium,
                        color = if (isSelected) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurface,
                        maxLines = 1,
                    )
                }
            }
        }
    }
}

@Composable
internal fun AppDesignSettingsCard(
    selected: AppIconOption,
    currentLevel: Int,
    onSelect: (AppIconOption) -> Unit,
) {
    val context = LocalContext.current
    val dark = LocalEssentialDark.current
    val scope = rememberCoroutineScope()
    val customBgStore = remember(context) { jp.essential.app.design.CustomAppBackgroundStore(context.applicationContext) }
    var customMedia by remember { mutableStateOf(customBgStore.load()) }
    var importingCustom by remember { mutableStateOf(false) }
    var customError by remember { mutableStateOf<String?>(null) }
    val customMediaPicker = rememberLauncherForActivityResult(EssentialMediaPickerContract()) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        importingCustom = true
        customError = null
        scope.launch {
            val saved = customBgStore.importFromUri(uri)
            importingCustom = false
            if (saved != null) {
                customMedia = saved
                onSelect(AppIconManager.optionForId("custom_media"))
            } else {
                customError = "読み込めませんでした（画像 / GIF / 動画・200MB以下）"
            }
        }
    }
    val access = remember(context) { jp.essential.app.design.AppDesignAccessStore(context) }
    var accessRevision by remember { mutableStateOf(0) }
    DisposableEffect(access) {
        val listener = android.content.SharedPreferences.OnSharedPreferenceChangeListener { _, _ -> accessRevision++ }
        access.preferences.registerOnSharedPreferenceChangeListener(listener)
        onDispose { access.preferences.unregisterOnSharedPreferenceChangeListener(listener) }
    }
    // 有効期間を越えた際の再描画を、利用権の更新通知から受け取る。
    val periods = remember(accessRevision) { AppIconManager.options.associate { it.id to access.activeUntil(it.id) } }
    val upcoming = remember(accessRevision) { AppIconManager.options.associate { it.id to access.upcomingStart(it.id) } }
    val periodFormatter = remember { java.time.format.DateTimeFormatter.ofPattern("yyyy/MM/dd HH:mm") }
    fun periodText(time: Long) = periodFormatter.format(java.time.Instant.ofEpochSecond(time).atZone(java.time.ZoneId.systemDefault()))
    var expanded by rememberSaveable { mutableStateOf(false) }
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .glassSurface(28.dp)
            .padding(19.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(20.dp)).clickable { expanded = !expanded }
                .padding(vertical = 3.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            AppBackgroundPreview(selected, Modifier.size(48.dp).clip(RoundedCornerShape(15.dp)))
            Spacer(Modifier.width(13.dp))
            Column(Modifier.weight(1f)) {
                Text("アプリ背景", style = MaterialTheme.typography.titleLarge)
                Text(selected.label, color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
            }
            ChevronIndicator(expanded = expanded)
        }
        AnimatedVisibility(
            visible = expanded,
            enter = expandVertically(
                animationSpec = tween(260, easing = FastOutSlowInEasing),
                expandFrom = Alignment.Top,
            ) + fadeIn(animationSpec = tween(150)),
            exit = shrinkVertically(
                animationSpec = tween(220, easing = FastOutSlowInEasing),
                shrinkTowards = Alignment.Top,
            ) + fadeOut(animationSpec = tween(110)),
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    "レベル報酬や期間限定QRで背景を解放できます。",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                AppIconManager.options.forEach { option ->
                    val permanent = option.unlockLevel == 0 || currentLevel >= option.unlockLevel
                    val available = permanent || periods[option.id] != null
                    val isSelected = option.id == selected.id
                    Row(
                        modifier = Modifier.fillMaxWidth()
                            .testTag("app-background-${option.id}")
                            .clip(RoundedCornerShape(18.dp))
                            .background(
                                if (isSelected) MaterialTheme.colorScheme.primaryContainer
                                else MaterialTheme.colorScheme.surface.copy(alpha = if (available) 0.62f else 0.30f),
                            )
                            .clickable(enabled = available) { onSelect(option) }
                            .padding(horizontal = 12.dp, vertical = 10.dp)
                            .graphicsLayer(alpha = if (available) 1f else 0.48f),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        AppBackgroundPreview(option, Modifier.size(42.dp).clip(RoundedCornerShape(13.dp)))
                        Spacer(Modifier.width(11.dp))
                        Column(Modifier.weight(1f)) {
                            Text(option.label, fontWeight = FontWeight.Bold)
                            Text(
                                when {
                                    permanent -> option.description
                                    periods[option.id] != null -> "期間限定：${periodText(periods[option.id]!!)}まで"
                                    upcoming[option.id] != null -> "${periodText(upcoming[option.id]!!)}から利用可能"
                                    else -> "LV${option.unlockLevel}、または期間限定QRで解放"
                                },
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        androidx.compose.material3.RadioButton(selected = isSelected, onClick = null)
                    }
                    if (option.id == "custom_media" && available) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 4.dp, vertical = 4.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(128.dp)
                                    .clip(RoundedCornerShape(18.dp))
                                    .background(MaterialTheme.colorScheme.surface.copy(alpha = 0.45f))
                                    .clickable(enabled = !importingCustom) {
                                        customMediaPicker.launch(arrayOf("image/*", "video/*"))
                                    }
                                    .testTag("custom-bg-picker"),
                                contentAlignment = Alignment.Center,
                            ) {
                                val currentMedia = customMedia
                                if (currentMedia != null) {
                                    jp.essential.app.design.CustomMediaPreview(
                                        media = currentMedia,
                                        modifier = Modifier.fillMaxSize(),
                                    )
                                }
                                Text(
                                    text = when {
                                        importingCustom -> "読み込み中…"
                                        currentMedia != null -> "${currentMedia.kind.label}・タップで変更"
                                        else -> "画像 / GIF / 動画を選択"
                                    },
                                    color = Color.White.copy(alpha = 0.90f),
                                    style = MaterialTheme.typography.labelMedium,
                                    modifier = Modifier
                                        .align(Alignment.BottomCenter)
                                        .padding(10.dp)
                                        .clip(RoundedCornerShape(50))
                                        .background(Color.Black.copy(alpha = 0.42f))
                                        .padding(horizontal = 14.dp, vertical = 6.dp),
                                )
                            }
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                GlisseButton(
                                    onClick = { customMediaPicker.launch(arrayOf("image/*", "video/*")) },
                                    dark = dark,
                                    variant = GlisseButtonVariant.Glass,
                                    controlSize = GlisseControlSize.Sm,
                                    enabled = !importingCustom,
                                    modifier = Modifier.weight(1f),
                                ) {
                                    Text(if (customMedia == null) "ファイルを選択" else "変更", fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                                }
                                if (customMedia != null) {
                                    GlisseButton(
                                        onClick = {
                                            customBgStore.clear()
                                            customMedia = null
                                            if (selected.id == "custom_media") {
                                                onSelect(AppIconManager.defaultBackground)
                                            }
                                        },
                                        dark = dark,
                                        variant = GlisseButtonVariant.Glass,
                                        controlSize = GlisseControlSize.Sm,
                                        enabled = !importingCustom,
                                    ) {
                                        Text("リセット", fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                                    }
                                }
                            }
                            customError?.let { err ->
                                Text(err, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun AppBackgroundPreview(option: AppIconOption, modifier: Modifier) {
    val colors = option.backgroundColors(LocalEssentialDark.current)
    Box(
        modifier.background(Brush.linearGradient(listOf(Color(colors[0]), Color(colors[1])))),
    )
}

/** 月と太陽のサムを持ち、チェック状態も読み上げられるテーマスイッチ。 */
@Composable
private fun ThemeToggle(dark: Boolean, onToggle: () -> Unit) {
    GlassSwitch(
        checked = dark,
        onCheckedChange = { onToggle() },
        modifier = Modifier.testTag("settings-theme-toggle").semantics { contentDescription = "ダークテーマ切替" },
        thumbContent = { Text(if (dark) "☾" else "☀", fontSize = 17.sp, fontWeight = FontWeight.Bold) },
    )
}

/** Glisse 設計の Segmented Control で設定の四分類を切り替える。 */
@Composable
private fun SettingsSegmentedControl(selected: String, onSelected: (String) -> Unit) {
    val labels = listOf("すべて", "外観", "操作", "管理")
    GlisseSegmentedControl(
        items = labels,
        selected = selected,
        labelOf = { it },
        onSelect = onSelected,
        dark = LocalEssentialDark.current,
        controlSize = GlisseControlSize.Lg,
        thumbInset = 3.dp,
        fontSize = 13.sp,
        containerTestTag = "settings-segments",
        itemTestTag = { "settings-segment-$it" },
    )
}

@Composable
private fun ChevronIndicator(expanded: Boolean) {
    val rotation by animateFloatAsState(
        targetValue = if (expanded) 180f else 0f,
        animationSpec = tween(220, easing = FastOutSlowInEasing),
        label = "折りたたみ矢印",
    )
    val color = MaterialTheme.colorScheme.primary
    Canvas(
        modifier = Modifier
            .size(28.dp)
            .graphicsLayer { rotationZ = rotation },
    ) {
        val stroke = 3.6.dp.toPx()
        drawLine(color, Offset(size.width * 0.12f, size.height * 0.35f), Offset(size.width * 0.5f, size.height * 0.65f), stroke, StrokeCap.Round)
        drawLine(color, Offset(size.width * 0.5f, size.height * 0.65f), Offset(size.width * 0.88f, size.height * 0.35f), stroke, StrokeCap.Round)
    }
}

@Composable
private fun SettingValue(label: String, value: String) {
    Row(modifier = Modifier.fillMaxWidth()) {
        Text(
            label,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.width(72.dp),
        )
        Text(value, style = MaterialTheme.typography.bodyLarge)
    }
}

/**
 * トーク画面の開閉に連動して、下部タブバーを水滴・表面張力のように底面へ吸い込み／吸い上げるコンテナ。
 * - 開く（`hidden = true`）: 落下しながら縦に伸び、底面接地で表面張力により横へ広がり薄く吸い込まれて消失。
 * - 戻る（`hidden = false`）: 底面の液膜から中央へ凝集し、縦にわずかに伸びて浮上後ぷるんと収束。
 * - `Animatable`＋`Spring` で速度・現在位置を引き継ぐため、連打や途中反転でも絶対に飛ばない。
 */
@Composable
private fun LiquidDropletNavBarContainer(
    hidden: Boolean,
    dark: Boolean,
    content: @Composable () -> Unit,
) {
    val absorb = remember { androidx.compose.animation.core.Animatable(if (hidden) 1f else 0f) }
    val density = androidx.compose.ui.platform.LocalDensity.current
    val dropPx = with(density) { 86.dp.toPx() }
    val animatorsEnabled = remember { android.animation.ValueAnimator.areAnimatorsEnabled() }

    LaunchedEffect(hidden) {
        val target = if (hidden) 1f else 0f
        if (!animatorsEnabled) {
            absorb.snapTo(target)
        } else {
            val spec = if (hidden) {
                spring<Float>(dampingRatio = 0.88f, stiffness = 195f)
            } else {
                spring<Float>(dampingRatio = 0.70f, stiffness = 225f)
            }
            absorb.animateTo(targetValue = target, animationSpec = spec)
        }
    }

    val rawP = absorb.value
    val fullyGone = hidden && rawP >= 0.992f
    // 非表示時はヒット領域を解放し、背面のトーク入力バーを即座に操作できるようにする。
    val passThrough = hidden && rawP > 0.08f

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .then(if (passThrough) Modifier.clearAndSetSemantics {} else Modifier),
        contentAlignment = Alignment.BottomCenter,
    ) {
        if (!fullyGone) {
            // 接地前後で表面張力により横へ広がる底面メニスカス（液膜）を描画
            val p = rawP.coerceIn(0f, 1f)
            val meniscusVisibility = when {
                p < 0.28f -> 0f
                p < 0.52f -> (p - 0.28f) / 0.24f
                p < 0.96f -> (1f - (p - 0.52f) / 0.44f).coerceIn(0f, 1f)
                else -> 0f
            }
            if (meniscusVisibility > 0.01f) {
                Canvas(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(48.dp)
                        .align(Alignment.BottomCenter),
                ) {
                    val spread = if (p < 0.46f) {
                        0.42f + 0.34f * (p / 0.46f)
                    } else {
                        val u = ((p - 0.46f) / 0.54f).coerceIn(0f, 1f)
                        0.76f + 0.30f * (1f - (1f - u) * (1f - u))
                    }
                    val halfW = size.width * 0.5f * spread
                    val cx = size.width * 0.5f
                    val baseY = size.height
                    val peakH = with(density) { (18.dp * (1f - ((p - 0.46f).coerceAtLeast(0f) / 0.54f) * 0.72f)).toPx() }
                    val path = Path().apply {
                        moveTo(cx - halfW, baseY)
                        cubicTo(
                            cx - halfW * 0.55f, baseY,
                            cx - halfW * 0.28f, baseY - peakH,
                            cx, baseY - peakH,
                        )
                        cubicTo(
                            cx + halfW * 0.28f, baseY - peakH,
                            cx + halfW * 0.55f, baseY,
                            cx + halfW, baseY,
                        )
                        close()
                    }
                    val fillColor = if (dark) {
                        Color(0xFFFFFFFF).copy(alpha = 0.14f * meniscusVisibility)
                    } else {
                        Color(0xFFFFFFFF).copy(alpha = 0.58f * meniscusVisibility)
                    }
                    val rimColor = if (dark) {
                        Color(0xFFFFFFFF).copy(alpha = 0.24f * meniscusVisibility)
                    } else {
                        Color(0xFFFFFFFF).copy(alpha = 0.78f * meniscusVisibility)
                    }
                    drawPath(path = path, color = fillColor)
                    drawPath(
                        path = path,
                        color = rimColor,
                        style = Stroke(width = with(density) { 1.dp.toPx() }),
                    )
                }
            }

            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .graphicsLayer {
                        val contact = 0.46f
                        transformOrigin = androidx.compose.ui.graphics.TransformOrigin(0.5f, 1.0f)
                        when {
                            rawP < 0f -> {
                                // 浮上直後のぷるんとした弾性オーバーシュート
                                val over = (-rawP).coerceAtMost(0.18f)
                                translationY = -dropPx * 0.28f * over
                                scaleY = 1f + over * 0.30f
                                scaleX = 1f - over * 0.18f
                                alpha = 1f
                            }
                            rawP < contact -> {
                                // Phase A: 重力風の加速落下＋体積保存の縦伸び（液滴ネック）
                                val t = rawP / contact
                                val stretch = kotlin.math.sin(t * kotlin.math.PI.toFloat() * 0.5f)
                                translationY = dropPx * 0.68f * (t * t)
                                scaleY = 1f + 0.18f * stretch
                                scaleX = 1f - 0.10f * stretch
                                alpha = 1f
                            }
                            else -> {
                                // Phase B: 底面に接地→表面張力で横へ広がりながら薄く潰れて吸収
                                val u = ((rawP - contact) / (1f - contact)).coerceIn(0f, 1f)
                                val spread = 1f - (1f - u) * (1f - u)
                                val squash = Math.pow((1.0 - u), 1.55).toFloat()
                                translationY = dropPx * (0.68f + 0.42f * u * u)
                                scaleX = 0.90f + 0.56f * spread
                                scaleY = 0.06f + 1.12f * squash
                                alpha = if (rawP <= 0.56f) 1f else (1f - (rawP - 0.56f) / 0.42f).coerceIn(0f, 1f)
                            }
                        }
                    },
            ) {
                content()
            }
        }
    }
}

@Composable
private fun EssentialNavigationBar(
    selected: Destination,
    profileIcon: String,
    profileImagePath: String?,
    hasUnreadNotices: Boolean,
    unreadChatCount: Int = 0,
    onSelected: (Destination) -> Unit,
    motionState: TabMotionState,
    onDragCommitted: (Int, Boolean) -> Unit,
    backdrop: GraphicsLayer,
    backdropOrigin: Offset,
    sampleBackdrop: Boolean = !lightweightGlass,
    forceDark: Boolean = false,
) {
    val haptics = LocalHapticFeedback.current
    val baseDark = LocalEssentialDark.current
    val dark = baseDark || forceDark
    // 指で天気タブへ近づけた進行度にもリアルタイム追従させ、背景とナビバーが完全に同時変化する。
    val weatherDragProgress by remember(motionState) {
        androidx.compose.runtime.derivedStateOf {
            val weatherOrdinal = Destination.Weather.ordinal
            when {
                motionState.animating && !motionState.dragging &&
                    motionState.transitionSourcePage != weatherOrdinal &&
                    motionState.targetPage != weatherOrdinal -> 0f
                motionState.animating && !motionState.dragging &&
                    (motionState.transitionSourcePage == weatherOrdinal || motionState.targetPage == weatherOrdinal) -> {
                    val span = kotlin.math.abs(motionState.targetPage - motionState.transitionSourcePage).coerceAtLeast(1)
                    (1f - kotlin.math.abs(motionState.position.coerceAtLeast(0f) - weatherOrdinal) / span).coerceIn(0f, 1f)
                }
                else -> (1f - kotlin.math.abs(motionState.position.coerceAtLeast(0f) - weatherOrdinal)).coerceIn(0f, 1f)
            }
        }
    }
    val animatedDarkProgress by animateFloatAsState(
        targetValue = if (dark) 1f else 0f,
        animationSpec = tween(durationMillis = 260, easing = FastOutSlowInEasing),
        label = "ナビゲーション明暗補間",
    )
    val darkProgress = when {
        baseDark -> 1f
        motionState.dragging || motionState.animating -> weatherDragProgress
        else -> animatedDarkProgress
    }
    var barOrigin by remember { mutableStateOf(Offset.Zero) }
    val density = androidx.compose.ui.platform.LocalDensity.current
    val lightweightBackdrop = lightweightGlass
    val blur = remember(density, lightweightBackdrop, dark) {
        if (!lightweightBackdrop) {
            val radius = with(density) { LiquidGlassStyle.blurRadius.toPx() }
            createSoftGlassBlurEffect(radius, dark)
        } else null
    }
    val glassShape = CircleShape
    var touchingNavigation by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val dragCommitted by rememberUpdatedState(onDragCommitted)
    val previewIndex by remember { androidx.compose.runtime.derivedStateOf {
        kotlin.math.round(motionState.position.coerceAtLeast(0f)).toInt()
    } }
    val dragging = motionState.dragging
    val expansionState = animateFloatAsState(
        if (touchingNavigation || dragging) 1f else 0f,
        spring(dampingRatio = .76f, stiffness = 420f),
        label = "ガラスの膨らみ",
    )
    // State<Float> のまま保持し、Canvas の描画フェーズ内だけで読んでバー全体の毎フレーム再コンポーズを防ぐ。
    val expansion = remember(expansionState) { { expansionState.value.coerceIn(0f, 1f) } }
    val displayedPosition = remember(motionState) { { motionState.position.coerceAtLeast(0f) } }
    val waterMotionState = animateFloatAsState(
        if (touchingNavigation || dragging || motionState.animating) 1f else 0f,
        tween(180),
        label = "選択枠の水滴屈折",
    )
    val waterMotionProvider = remember(waterMotionState) { { waterMotionState.value.coerceIn(0f, 1f) } }

    val lightTintList = remember { LiquidGlassStyle.frostTint(false) }
    val darkTintList = remember { LiquidGlassStyle.frostTint(true) }
    val lightSheenList = remember { LiquidGlassStyle.specularSheen(false) }
    val darkSheenList = remember { LiquidGlassStyle.specularSheen(true) }

    val barScrimColor = androidx.compose.ui.graphics.lerp(
        LiquidGlassStyle.frostScrim(false),
        LiquidGlassStyle.frostScrim(true),
        darkProgress,
    )
    val barTintBrush = Brush.verticalGradient(
        lightTintList.zip(darkTintList) { l, d -> androidx.compose.ui.graphics.lerp(l, d, darkProgress) },
    )
    val barSheenBrush = Brush.verticalGradient(
        lightSheenList.zip(darkSheenList) { l, d -> androidx.compose.ui.graphics.lerp(l, d, darkProgress) },
    )
    val barEdgeBrush = Brush.linearGradient(
        0f to Color.White.copy(alpha = 0.95f + (0.52f - 0.95f) * darkProgress),
        .28f to Color.White.copy(alpha = 0.44f + (0.14f - 0.44f) * darkProgress),
        .56f to androidx.compose.ui.graphics.lerp(Color(0xFF0F172A).copy(alpha = .11f), Color.White.copy(alpha = .04f), darkProgress),
        .82f to androidx.compose.ui.graphics.lerp(Color(0xFF0F172A).copy(alpha = .09f), Color.White.copy(alpha = .11f), darkProgress),
        1f to androidx.compose.ui.graphics.lerp(Color(0xFF0F172A).copy(alpha = .14f), Color.White.copy(alpha = .30f), darkProgress),
        start = Offset.Zero,
        end = Offset(900f, 900f),
    )
    val lensInnerFillBrush = Brush.verticalGradient(
        listOf(
            androidx.compose.ui.graphics.lerp(
                Color(0xFFFFFFFF).copy(alpha = 0.96f),
                Color(0xFFFFFFFF).copy(alpha = 0.28f),
                darkProgress,
            ),
            androidx.compose.ui.graphics.lerp(
                Color(0xFFF1F5FB).copy(alpha = 0.78f),
                Color(0xFFD8DEE8).copy(alpha = 0.14f),
                darkProgress,
            ),
        ),
    )
    val barShadowColor = androidx.compose.ui.graphics.lerp(
        Color(0xFF0F172A).copy(alpha = 0.24f),
        Color.Black.copy(alpha = 0.62f),
        darkProgress,
    )

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .navigationBarsPadding()
            .padding(horizontal = 24.dp, vertical = 8.dp)
            .height(64.dp)
            .onGloballyPositioned { barOrigin = it.positionInRoot() }
            .testTag("liquid-glass-navigation")
            .semantics { this[TabMotionPosition] = motionState.position; this[TabMotionProgressive] = motionState.progressivePage != null }
            .pointerInput(Unit) {
                // タップを奪わず、触れた瞬間から水滴を反応させる。
                awaitEachGesture {
                    awaitFirstDown(requireUnconsumed = false,
                        pass = androidx.compose.ui.input.pointer.PointerEventPass.Initial)
                    touchingNavigation = true
                    try {
                        var pointersPressed: Boolean
                        do {
                            pointersPressed = awaitPointerEvent(androidx.compose.ui.input.pointer.PointerEventPass.Final)
                                .changes.any { it.pressed }
                        } while (pointersPressed)
                    } finally { touchingNavigation = false }
                }
            }
            .pointerInput(Unit) {
                val tracker = androidx.compose.ui.input.pointer.util.VelocityTracker()
                var lastIndex = selected.ordinal
                val cellWidth = size.width / Destination.entries.size.toFloat()
                fun updatePosition(amount: Float) {
                    motionState.dragBy(amount / cellWidth, allowPreview = false)
                    val index = kotlin.math.round(motionState.position).toInt()
                    if (index != lastIndex) {
                        haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        lastIndex = index
                    }
                }
                detectHorizontalDragGestures(
                    onDragStart = {
                        motionState.beginDrag(multiplePages = true)
                        tracker.resetTracking()
                        lastIndex = kotlin.math.round(motionState.position).toInt()
                        haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                    },
                    onHorizontalDrag = { change, amount ->
                        change.consume()
                        tracker.addPosition(change.uptimeMillis, change.position)
                        updatePosition(amount)
                    },
                    onDragEnd = {
                        val speed = tracker.calculateVelocity().x
                        motionState.release(scope, speed / cellWidth,
                            kotlin.math.abs(speed) > TabMotionParameters.fastSwipeDpPerSecond.dp.toPx(), false, dragCommitted)
                    },
                    onDragCancel = { motionState.cancelDrag(scope) },
                )
            }
            .graphicsLayer {
                shadowElevation = if (dark) 12.dp.toPx() else 10.dp.toPx()
                ambientShadowColor = barShadowColor
                spotShadowColor = barShadowColor
                shape = glassShape
                clip = false
            }
            .background(color = barScrimColor, shape = glassShape)
            .background(brush = barTintBrush, shape = glassShape)
            .background(brush = barSheenBrush, shape = glassShape)
            .border(width = 0.95.dp, brush = barEdgeBrush, shape = glassShape),
    ) {
        if (sampleBackdrop) {
            Canvas(Modifier.matchParentSize().clip(glassShape).graphicsLayer { renderEffect = blur }) {
                // 同じ座標の背面を再描画し、この小さな表示層だけへぼかしを適用する。
                translate(backdropOrigin.x - barOrigin.x, backdropOrigin.y - barOrigin.y) { drawLayer(backdrop) }
            }
            NavigationWaterLens(
                backdrop = backdrop,
                origin = backdropOrigin - barOrigin,
                cellCount = Destination.entries.size,
                position = displayedPosition,
                expansion = expansion,
                motion = waterMotionProvider,
                modifier = Modifier.matchParentSize(),
            )
        }
        Canvas(Modifier.matchParentSize()) {
            val expansionValue = expansion()
            val waterMotionValue = waterMotionProvider()
            val displayedPos = displayedPosition()
            val cellWidth = size.width / Destination.entries.size
            val horizontalInset = 10.dp.toPx()
            val verticalInset = 12.dp.toPx()
            val width = (cellWidth - horizontalInset) * (1f + .2f * expansionValue)
            val height = (size.height - verticalInset) * (1f + .2f * expansionValue)
            val left = cellWidth * (displayedPos + .5f) - width / 2f
            val top = (size.height - height) / 2f
            val radius = androidx.compose.ui.geometry.CornerRadius(height / 2f)

            // 選択中ピルがガラスバー表面から立体的に浮くよう、3層の方向性ソフトシャドウを描画する。
            // Blur や setShadowLayer に依存しないため、全API・120Hz・ネスト描画層で安定して描画される。
            val lift = expansionValue
            val shadowBaseColor = androidx.compose.ui.graphics.lerp(Color(0xFF0F172A), Color.Black, darkProgress)
            // 1) 広域アンビエント影
            val ambientSpreadX = (3.5f + 2.5f * lift).dp.toPx()
            val ambientSpreadY = (2.5f + 2.0f * lift).dp.toPx()
            val ambientOffsetY = (4.0f + 2.0f * lift).dp.toPx()
            val ambientAlpha = 0.065f + (0.30f - 0.065f) * darkProgress
            drawRoundRect(
                color = shadowBaseColor.copy(alpha = ambientAlpha * (1f + 0.25f * lift)),
                topLeft = Offset(left - ambientSpreadX, top - ambientSpreadY * 0.4f + ambientOffsetY),
                size = Size(width + ambientSpreadX * 2f, height + ambientSpreadY * 1.4f),
                cornerRadius = androidx.compose.ui.geometry.CornerRadius((height + ambientSpreadY * 1.4f) / 2f),
            )
            // 2) 方向性ドロップシャドウ
            val midSpreadX = (1.6f + 1.4f * lift).dp.toPx()
            val midSpreadY = (1.2f + 1.0f * lift).dp.toPx()
            val midOffsetY = (2.4f + 1.4f * lift).dp.toPx()
            val midAlpha = 0.125f + (0.42f - 0.125f) * darkProgress
            drawRoundRect(
                color = shadowBaseColor.copy(alpha = midAlpha * (1f + 0.20f * lift)),
                topLeft = Offset(left - midSpreadX, top - midSpreadY * 0.25f + midOffsetY),
                size = Size(width + midSpreadX * 2f, height + midSpreadY * 1.25f),
                cornerRadius = androidx.compose.ui.geometry.CornerRadius((height + midSpreadY * 1.25f) / 2f),
            )
            // 3) 接地コンタクトシャドウ
            val contactOffsetY = (1.0f + 0.6f * lift).dp.toPx()
            val contactSpread = (0.4f + 0.4f * lift).dp.toPx()
            val contactAlpha = 0.095f + (0.36f - 0.095f) * darkProgress
            drawRoundRect(
                color = shadowBaseColor.copy(alpha = contactAlpha),
                topLeft = Offset(left - contactSpread, top + contactOffsetY),
                size = Size(width + contactSpread * 2f, height),
                cornerRadius = radius,
            )

            // 選択クッション内部のパール光沢面。
            drawRoundRect(
                brush = lensInnerFillBrush,
                topLeft = Offset(left, top),
                size = Size(width, height),
                cornerRadius = radius,
            )
            // 上端キャッチライト・下端の厚み影を表現する異方性リム。
            drawRoundRect(
                Brush.verticalGradient(
                    0f to Color.White.copy(
                        alpha = (0.95f - 0.15f * expansionValue) +
                            ((0.56f - 0.12f * expansionValue) - (0.95f - 0.15f * expansionValue)) * darkProgress,
                    ),
                    0.42f to Color.White.copy(alpha = 0.30f + (0.10f - 0.30f) * darkProgress),
                    0.78f to shadowBaseColor.copy(alpha = 0.07f + (0.22f - 0.07f) * darkProgress),
                    1f to shadowBaseColor.copy(alpha = 0.11f + (0.32f - 0.11f) * darkProgress),
                    startY = top,
                    endY = top + height,
                ),
                Offset(left, top),
                Size(width, height),
                radius,
                style = Stroke(1.0.dp.toPx()),
            )
            // 操作・アニメーション中の水滴リムのみ動的シマーを描く。
            if (waterMotionValue > .001f) {
                val maxIndex = Destination.entries.lastIndex.coerceAtLeast(1).toFloat()
                val lightX = left + width * (.25f + .5f * displayedPos / maxIndex)
                drawRoundRect(
                    Brush.radialGradient(
                        listOf(
                            Color.White.copy(alpha = .85f * waterMotionValue),
                            Color(0xFFBFEAFF).copy(alpha = .40f * waterMotionValue),
                            Color.Transparent,
                        ),
                        Offset(lightX, top),
                        width * .68f,
                    ),
                    Offset(left, top),
                    Size(width, height),
                    radius,
                    style = Stroke((1f + waterMotionValue).dp.toPx()),
                )
            }
        }
        Row(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 2.dp)
                .selectableGroup(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Destination.entries.forEach { destination ->
                val isSelected = destination.ordinal == previewIndex
                val interaction = remember { MutableInteractionSource() }
                val pressed by interaction.collectIsPressedAsState()
                val scale by animateFloatAsState(
                    targetValue = if (pressed) 0.90f else if (isSelected) 1.07f else 1f,
                    animationSpec = spring(dampingRatio = 0.80f, stiffness = 620f),
                    label = "ナビゲーションアイコン",
                )
                val iconAlpha by animateFloatAsState(
                    targetValue = if (isSelected) 1f else 0.62f,
                    animationSpec = tween(160),
                    label = "ナビゲーションアイコン透明度",
                )
                Box(
                    modifier = Modifier.weight(1f).fillMaxSize().clip(CircleShape)
                        .glassPressHighlight(interaction)
                        .semantics { contentDescription = destination.label }
                        .selectable(
                            selected = destination == selected,
                            role = Role.Tab,
                            interactionSource = interaction,
                            indication = null,
                        ) {
                            if (destination != selected || motionState.dragging || motionState.animating || destination == Destination.Profile) {
                                haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                onSelected(destination)
                            }
                        },
                    contentAlignment = Alignment.Center,
                ) {
                    BadgedBox(
                        badge = {
                            if (destination == Destination.Profile && hasUnreadNotices) {
                                UnreadNoticeDot("profile-tab-unread")
                            } else if (destination == Destination.Chat && unreadChatCount > 0) {
                                Box(
                                    modifier = Modifier
                                        .testTag("chat-tab-unread")
                                        .clip(CircleShape)
                                        .background(Color(0xFFE11D48))
                                        .padding(horizontal = if (unreadChatCount > 9) 5.dp else 4.dp, vertical = 1.dp),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    Text(
                                        text = if (unreadChatCount > 99) "99+" else unreadChatCount.toString(),
                                        color = Color.White,
                                        fontSize = 10.sp,
                                        fontWeight = FontWeight.Bold,
                                        lineHeight = 12.sp,
                                        maxLines = 1,
                                    )
                                }
                            }
                        },
                    ) {
                        if (destination == Destination.Profile) {
                            Box(
                                modifier = Modifier
                                    .size(28.dp)
                                    .graphicsLayer {
                                        scaleX = scale
                                        scaleY = scale
                                        alpha = if (isSelected) 1f else 0.86f
                                        shadowElevation = if (isSelected) (if (dark) 6.dp else 4.dp).toPx() else 0f
                                        shape = CircleShape
                                        ambientShadowColor = if (dark) Color.Black.copy(alpha = 0.72f) else Color(0xFF0F172A).copy(alpha = 0.28f)
                                        spotShadowColor = if (dark) Color.Black.copy(alpha = 0.72f) else Color(0xFF0F172A).copy(alpha = 0.28f)
                                        clip = false
                                    },
                                contentAlignment = Alignment.Center,
                            ) {
                                ProfileAvatar(
                                    profileIcon = profileIcon,
                                    imagePath = profileImagePath,
                                    modifier = Modifier.fillMaxSize(),
                                )
                            }
                        } else {
                            val iconTint = androidx.compose.ui.graphics.lerp(
                                Color(0xFF11161F),
                                Color.White,
                                darkProgress,
                            ).copy(alpha = iconAlpha)
                            val iconShadowTint = androidx.compose.ui.graphics.lerp(
                                Color(0xFF0F172A).copy(alpha = 0.16f),
                                Color.Black.copy(alpha = 0.55f),
                                darkProgress,
                            )
                            Box(
                                modifier = Modifier
                                    .size(28.dp)
                                    .graphicsLayer(scaleX = scale, scaleY = scale),
                                contentAlignment = Alignment.Center,
                            ) {
                                // 選択中のみアイコン直下に控えめな接地影を落とし、ピルからの浮遊感を強調する。
                                if (isSelected) {
                                    EssentialSymbol(
                                        symbol = destination.symbol,
                                        tint = iconShadowTint,
                                        modifier = Modifier
                                            .fillMaxSize()
                                            .offset(y = 1.5.dp),
                                        description = null,
                                    )
                                }
                                EssentialSymbol(
                                    symbol = destination.symbol,
                                    tint = iconTint,
                                    modifier = Modifier.fillMaxSize(),
                                    description = null,
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun PressableGlassCard(
    onClick: () -> Unit,
    radius: Dp,
    originKey: Any? = null,
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit,
) {
    val sourceIcon = remember { WindowExpansionIconSource() }
    val (originModifier, openWindow) = rememberWindowExpansionClick(
        onClick = onClick,
        sourceIcon = sourceIcon,
        registerTargetKey = originKey,
    )
    val interactionSource = remember { MutableInteractionSource() }
    val isPressed by interactionSource.collectIsPressedAsState()
    val scale by animateFloatAsState(
        targetValue = if (isPressed) 0.975f else 1f,
        animationSpec = spring(dampingRatio = 0.68f, stiffness = 620f),
        label = "カードの押下",
    )
    val haptics = LocalHapticFeedback.current

    val dark = LocalEssentialDark.current
    val cardShape = remember(radius) { RoundedCornerShape(radius) }
    val shadowTint = Color(0xFF0E1726).copy(alpha = if (dark) 0.24f else 0.18f)

    Box(
        modifier = modifier.then(originModifier)
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
                shadowElevation = if (dark) 3.dp.toPx() else 8.dp.toPx()
                shape = cardShape
                ambientShadowColor = shadowTint
                spotShadowColor = shadowTint
                clip = false
            }
            .glassSurface(radius)
            .glassPressHighlight(interactionSource)
            .clickable(
                interactionSource = interactionSource,
                indication = null,
                onClick = {
                    haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                    openWindow()
                },
            ),
    ) {
        CompositionLocalProvider(LocalWindowExpansionIconSource provides sourceIcon) { content() }
    }
}

private fun Modifier.glassSurface(radius: Dp): Modifier = readableGlassCard(radius)

@Composable
private fun EssentialSymbol(
    symbol: EssentialSymbol,
    tint: Color,
    modifier: Modifier,
    description: String?,
) {
    val semanticsModifier = if (description != null) {
        modifier.semantics { contentDescription = description }
    } else {
        modifier
    }
    val vectorResourceId = when (symbol) {
        EssentialSymbol.Home -> R.drawable.ic_home_outline
        EssentialSymbol.Chat -> R.drawable.ic_chat_outline
        EssentialSymbol.Weather -> R.drawable.ic_weather_outline
        EssentialSymbol.Run -> R.drawable.ic_health_outline
        EssentialSymbol.Download -> R.drawable.ic_download_outline
        else -> null
    }
    if (vectorResourceId != null) {
        Image(
            painter = painterResource(vectorResourceId),
            contentDescription = null,
            modifier = semanticsModifier,
            colorFilter = ColorFilter.tint(tint),
        )
        return
    }

    Canvas(modifier = semanticsModifier) {
        val stroke = Stroke(width = size.minDimension * 0.095f, cap = StrokeCap.Round)
        val center = Offset(size.width / 2f, size.height / 2f)
        when (symbol) {
            EssentialSymbol.Home,
            EssentialSymbol.Chat,
            EssentialSymbol.Weather,
            EssentialSymbol.Run,
            EssentialSymbol.Download -> Unit
            EssentialSymbol.Grid -> {
                val itemSize = size.minDimension * 0.25f
                listOf(0.18f to 0.18f, 0.57f to 0.18f, 0.18f to 0.57f, 0.57f to 0.57f).forEach { (x, y) ->
                    drawRoundRect(
                        color = tint,
                        topLeft = Offset(size.width * x, size.height * y),
                        size = Size(itemSize, itemSize),
                        cornerRadius = androidx.compose.ui.geometry.CornerRadius(itemSize * 0.28f),
                        style = stroke,
                    )
                }
            }
            EssentialSymbol.Settings -> {
                val gearStrokeWidth = size.minDimension * 0.065f
                val points = List(48) { index ->
                    val angle = Math.toRadians(index * 7.5 - 90.0)
                    val radius = when (index % 8) { 0, 1, 6, 7 -> 0.34f; else -> 0.44f } * size.minDimension
                    Offset(
                        center.x + kotlin.math.cos(angle).toFloat() * radius,
                        center.y + kotlin.math.sin(angle).toFloat() * radius,
                    )
                }
                for (i in points.indices) {
                    drawLine(tint, points[i], points[(i + 1) % points.size], strokeWidth = gearStrokeWidth, cap = StrokeCap.Round)
                }
                drawCircle(tint, size.minDimension * 0.16f, center, style = stroke)
            }
            EssentialSymbol.Edit -> {
                val points = listOf(
                    Offset(size.width * 0.22f, size.height * 0.76f),
                    Offset(size.width * 0.28f, size.height * 0.56f),
                    Offset(size.width * 0.68f, size.height * 0.16f),
                    Offset(size.width * 0.84f, size.height * 0.32f),
                    Offset(size.width * 0.44f, size.height * 0.72f),
                )
                for (i in points.indices) {
                    drawLine(tint, points[i], points[(i + 1) % points.size], strokeWidth = stroke.width, cap = StrokeCap.Round)
                }
                drawLine(
                    tint,
                    Offset(size.width * 0.22f, size.height * 0.76f),
                    Offset(size.width * 0.42f, size.height * 0.70f),
                    strokeWidth = stroke.width,
                    cap = StrokeCap.Round,
                )
            }
            EssentialSymbol.Profile -> {
                drawCircle(tint, size.minDimension * 0.19f, Offset(center.x, size.height * 0.34f), style = stroke)
                drawArc(
                    color = tint,
                    startAngle = 200f,
                    sweepAngle = 140f,
                    useCenter = false,
                    topLeft = Offset(size.width * 0.20f, size.height * 0.40f),
                    size = Size(size.width * 0.60f, size.height * 0.50f),
                    style = stroke,
                )
            }
            EssentialSymbol.Spark -> {
                val points = listOf(
                    Offset(center.x, size.height * 0.08f),
                    Offset(size.width * 0.59f, size.height * 0.40f),
                    Offset(size.width * 0.92f, center.y),
                    Offset(size.width * 0.59f, size.height * 0.60f),
                    Offset(center.x, size.height * 0.92f),
                    Offset(size.width * 0.41f, size.height * 0.60f),
                    Offset(size.width * 0.08f, center.y),
                    Offset(size.width * 0.41f, size.height * 0.40f),
                )
                for (i in points.indices) {
                    drawLine(tint, points[i], points[(i + 1) % points.size], strokeWidth = stroke.width, cap = StrokeCap.Round)
                }
            }
            EssentialSymbol.Media -> {
                drawRoundRect(
                    color = tint,
                    topLeft = Offset(size.width * 0.12f, size.height * 0.18f),
                    size = Size(size.width * 0.76f, size.height * 0.64f),
                    cornerRadius = androidx.compose.ui.geometry.CornerRadius(size.minDimension * 0.14f),
                    style = stroke,
                )
                // Stroke付きPathがネスト描画層で欠落する端末に備え、連続線分で山を描く。
                val mountainPoints = listOf(
                    Offset(size.width * 0.22f, size.height * 0.70f),
                    Offset(size.width * 0.42f, size.height * 0.48f),
                    Offset(size.width * 0.56f, size.height * 0.62f),
                    Offset(size.width * 0.68f, size.height * 0.50f),
                    Offset(size.width * 0.80f, size.height * 0.70f),
                )
                for (i in 0 until mountainPoints.lastIndex) {
                    drawLine(tint, mountainPoints[i], mountainPoints[i + 1], strokeWidth = stroke.width, cap = StrokeCap.Round)
                }
            }
            EssentialSymbol.Device -> {
                drawRoundRect(
                    color = tint,
                    topLeft = Offset(size.width * 0.25f, size.height * 0.08f),
                    size = Size(size.width * 0.50f, size.height * 0.84f),
                    cornerRadius = androidx.compose.ui.geometry.CornerRadius(size.minDimension * 0.16f),
                    style = stroke,
                )
                drawCircle(tint, size.minDimension * 0.025f, Offset(center.x, size.height * 0.82f))
            }
            EssentialSymbol.Ai -> {
                drawCircle(tint, size.minDimension * 0.34f, center, style = stroke)
                drawCircle(tint, size.minDimension * 0.035f, Offset(size.width * 0.40f, size.height * 0.45f))
                drawCircle(tint, size.minDimension * 0.035f, Offset(size.width * 0.60f, size.height * 0.45f))
                drawArc(
                    color = tint,
                    startAngle = 20f,
                    sweepAngle = 140f,
                    useCenter = false,
                    topLeft = Offset(size.width * 0.37f, size.height * 0.48f),
                    size = Size(size.width * 0.26f, size.height * 0.20f),
                    style = stroke,
                )
            }
            EssentialSymbol.Qr -> {
                val block = size.minDimension * 0.26f
                listOf(0.12f to 0.12f, 0.62f to 0.12f, 0.12f to 0.62f).forEach { (x, y) ->
                    drawRect(
                        color = tint,
                        topLeft = Offset(size.width * x, size.height * y),
                        size = Size(block, block),
                        style = stroke,
                    )
                }
                drawRect(
                    color = tint,
                    topLeft = Offset(size.width * 0.60f, size.height * 0.60f),
                    size = Size(block * 0.42f, block * 0.42f),
                )
                drawRect(
                    color = tint,
                    topLeft = Offset(size.width * 0.78f, size.height * 0.74f),
                    size = Size(block * 0.42f, block * 0.42f),
                )
            }
            EssentialSymbol.Notification -> drawNotificationLogLogo(tint, stroke)
            EssentialSymbol.Calendar -> {
                drawRoundRect(
                    color = tint,
                    topLeft = Offset(size.width * 0.13f, size.height * 0.20f),
                    size = Size(size.width * 0.74f, size.height * 0.66f),
                    cornerRadius = androidx.compose.ui.geometry.CornerRadius(size.minDimension * 0.12f),
                    style = stroke,
                )
                drawLine(
                    tint,
                    Offset(size.width * 0.13f, size.height * 0.40f),
                    Offset(size.width * 0.87f, size.height * 0.40f),
                    strokeWidth = stroke.width,
                )
                drawLine(
                    tint,
                    Offset(size.width * 0.33f, size.height * 0.10f),
                    Offset(size.width * 0.33f, size.height * 0.28f),
                    strokeWidth = stroke.width,
                    cap = StrokeCap.Round,
                )
                drawLine(
                    tint,
                    Offset(size.width * 0.67f, size.height * 0.10f),
                    Offset(size.width * 0.67f, size.height * 0.28f),
                    strokeWidth = stroke.width,
                    cap = StrokeCap.Round,
                )
            }
            EssentialSymbol.Game -> {
                drawRoundRect(tint, Offset(size.width * 0.10f, size.height * 0.30f),
                    Size(size.width * 0.80f, size.height * 0.48f),
                    androidx.compose.ui.geometry.CornerRadius(size.minDimension * 0.22f), style = stroke)
                drawLine(tint, Offset(size.width * 0.25f, center.y), Offset(size.width * 0.43f, center.y), strokeWidth = stroke.width, cap = StrokeCap.Round)
                drawLine(tint, Offset(size.width * 0.34f, size.height * 0.41f), Offset(size.width * 0.34f, size.height * 0.59f), strokeWidth = stroke.width, cap = StrokeCap.Round)
                drawCircle(tint, size.minDimension * 0.045f, Offset(size.width * 0.66f, size.height * 0.47f))
                drawCircle(tint, size.minDimension * 0.045f, Offset(size.width * 0.77f, size.height * 0.59f))
            }
            EssentialSymbol.TextScan -> {
                val edge = size.width * 0.13f
                drawRoundRect(tint, Offset(edge, edge), Size(size.width - edge * 2, size.height - edge * 2),
                    cornerRadius = androidx.compose.ui.geometry.CornerRadius(size.width * 0.12f), style = stroke)
                drawLine(tint, Offset(size.width * 0.3f, size.height * 0.32f), Offset(size.width * 0.7f, size.height * 0.32f), stroke.width, StrokeCap.Round)
                drawLine(tint, Offset(size.width * 0.5f, size.height * 0.32f), Offset(size.width * 0.5f, size.height * 0.7f), stroke.width, StrokeCap.Round)
            }
            EssentialSymbol.Routine -> {
                drawCircle(tint, size.minDimension * 0.38f, center, style = stroke)
                drawLine(tint, center, Offset(center.x, size.height * 0.27f), strokeWidth = stroke.width, cap = StrokeCap.Round)
                drawLine(tint, center, Offset(size.width * 0.68f, size.height * 0.60f), strokeWidth = stroke.width, cap = StrokeCap.Round)
                drawLine(tint, Offset(size.width * 0.35f, size.height * 0.08f), Offset(size.width * 0.65f, size.height * 0.08f), strokeWidth = stroke.width, cap = StrokeCap.Round)
            }
            EssentialSymbol.VideoEdit -> {
                // フィルムコマの枠と再生三角で動画編集を示す。
                drawRoundRect(
                    color = tint,
                    topLeft = Offset(size.width * 0.10f, size.height * 0.18f),
                    size = Size(size.width * 0.80f, size.height * 0.64f),
                    cornerRadius = androidx.compose.ui.geometry.CornerRadius(size.minDimension * 0.14f),
                    style = stroke,
                )
                val railStroke = size.minDimension * 0.08f
                drawLine(tint, Offset(size.width * 0.26f, size.height * 0.18f), Offset(size.width * 0.26f, size.height * 0.82f), strokeWidth = railStroke)
                drawLine(tint, Offset(size.width * 0.74f, size.height * 0.18f), Offset(size.width * 0.74f, size.height * 0.82f), strokeWidth = railStroke)
                listOf(0.40f, 0.60f).forEach { y ->
                    drawLine(tint, Offset(size.width * 0.10f, size.height * y), Offset(size.width * 0.26f, size.height * y), strokeWidth = railStroke)
                    drawLine(tint, Offset(size.width * 0.74f, size.height * y), Offset(size.width * 0.90f, size.height * y), strokeWidth = railStroke)
                }
                val play = Path().apply {
                    moveTo(size.width * 0.44f, size.height * 0.38f)
                    lineTo(size.width * 0.62f, center.y)
                    lineTo(size.width * 0.44f, size.height * 0.62f)
                    close()
                }
                drawPath(play, tint)
            }
            EssentialSymbol.PhotoEdit -> {
                val editStroke = Stroke(width = stroke.width, cap = StrokeCap.Round)
                // 右上を開けた写真フレームを直線と円弧で描き、山とペンを線分で描画する。
                drawLine(tint, Offset(size.width * 0.50f, size.height * 0.22f), Offset(size.width * 0.24f, size.height * 0.22f), stroke.width, StrokeCap.Round)
                drawArc(tint, 180f, 90f, false, Offset(size.width * 0.12f, size.height * 0.22f), Size(size.width * 0.24f, size.height * 0.24f), style = editStroke)
                drawLine(tint, Offset(size.width * 0.12f, size.height * 0.34f), Offset(size.width * 0.12f, size.height * 0.76f), stroke.width, StrokeCap.Round)
                drawArc(tint, 90f, 90f, false, Offset(size.width * 0.12f, size.height * 0.64f), Size(size.width * 0.24f, size.height * 0.24f), style = editStroke)
                drawLine(tint, Offset(size.width * 0.24f, size.height * 0.88f), Offset(size.width * 0.66f, size.height * 0.88f), stroke.width, StrokeCap.Round)
                drawArc(tint, 0f, 90f, false, Offset(size.width * 0.54f, size.height * 0.64f), Size(size.width * 0.24f, size.height * 0.24f), style = editStroke)
                drawLine(tint, Offset(size.width * 0.78f, size.height * 0.76f), Offset(size.width * 0.78f, size.height * 0.50f), stroke.width, StrokeCap.Round)
                val mountainPoints = listOf(
                    Offset(size.width * 0.22f, size.height * 0.75f),
                    Offset(size.width * 0.37f, size.height * 0.55f),
                    Offset(size.width * 0.49f, size.height * 0.68f),
                    Offset(size.width * 0.58f, size.height * 0.59f),
                    Offset(size.width * 0.68f, size.height * 0.75f),
                )
                for (i in 0 until mountainPoints.lastIndex) {
                    drawLine(tint, mountainPoints[i], mountainPoints[i + 1], stroke.width, StrokeCap.Round)
                }
                val penWidth = size.minDimension * 0.085f
                val penPoints = listOf(
                    Offset(size.width * 0.47f, size.height * 0.53f),
                    Offset(size.width * 0.52f, size.height * 0.39f),
                    Offset(size.width * 0.79f, size.height * 0.12f),
                    Offset(size.width * 0.88f, size.height * 0.21f),
                    Offset(size.width * 0.61f, size.height * 0.48f),
                )
                for (i in penPoints.indices) {
                    drawLine(tint, penPoints[i], penPoints[(i + 1) % penPoints.size], penWidth, StrokeCap.Round)
                }
            }
            EssentialSymbol.Filter -> {
                // 重なる3つの円でカラーフィルター／光学調整を示す。
                val filterStroke = Stroke(width = size.minDimension * 0.085f)
                val radius = size.minDimension * 0.21f
                drawCircle(tint, radius, Offset(center.x, size.height * 0.34f), style = filterStroke)
                drawCircle(tint, radius, Offset(size.width * 0.34f, size.height * 0.62f), style = filterStroke)
                drawCircle(tint, radius, Offset(size.width * 0.66f, size.height * 0.62f), style = filterStroke)
            }
            EssentialSymbol.Arrow -> {
                drawLine(tint, Offset(size.width * 0.16f, center.y), Offset(size.width * 0.82f, center.y), strokeWidth = stroke.width, cap = StrokeCap.Round)
                drawLine(tint, Offset(size.width * 0.60f, size.height * 0.28f), Offset(size.width * 0.82f, center.y), strokeWidth = stroke.width, cap = StrokeCap.Round)
                drawLine(tint, Offset(size.width * 0.60f, size.height * 0.72f), Offset(size.width * 0.82f, center.y), strokeWidth = stroke.width, cap = StrokeCap.Round)
            }
            EssentialSymbol.Check -> {
                drawLine(tint, Offset(size.width * 0.14f, size.height * 0.52f), Offset(size.width * 0.40f, size.height * 0.76f), strokeWidth = stroke.width, cap = StrokeCap.Round)
                drawLine(tint, Offset(size.width * 0.40f, size.height * 0.76f), Offset(size.width * 0.86f, size.height * 0.22f), strokeWidth = stroke.width, cap = StrokeCap.Round)
            }
            EssentialSymbol.Bars -> {
                val points = listOf(Offset(size.width * 0.14f, size.height * 0.74f), Offset(size.width * 0.38f, size.height * 0.46f),
                    Offset(size.width * 0.58f, size.height * 0.60f), Offset(size.width * 0.86f, size.height * 0.22f))
                points.zipWithNext().forEach { (start, end) -> drawLine(tint, start, end, stroke.width, StrokeCap.Round) }
            }
            EssentialSymbol.Pdf -> {
                drawRoundRect(
                    color = tint,
                    topLeft = Offset(size.width * 0.18f, size.height * 0.12f),
                    size = Size(size.width * 0.64f, size.height * 0.76f),
                    cornerRadius = androidx.compose.ui.geometry.CornerRadius(size.minDimension * 0.14f),
                    style = stroke,
                )
                val heart = Path().apply {
                    moveTo(center.x, size.height * 0.64f)
                    cubicTo(
                        size.width * 0.31f, size.height * 0.51f,
                        size.width * 0.32f, size.height * 0.34f,
                        center.x, size.height * 0.43f,
                    )
                    cubicTo(
                        size.width * 0.68f, size.height * 0.34f,
                        size.width * 0.69f, size.height * 0.51f,
                        center.x, size.height * 0.64f,
                    )
                    close()
                }
                drawPath(heart, tint)
            }
        }
    }
}

private fun FeatureRoute.displayName(): String = when (this) {
    FeatureRoute.FastEdit -> "Videodesk"
    FeatureRoute.PhotoEdit -> "Photodesk"
    FeatureRoute.LightEdit -> "Lightdesk"
    FeatureRoute.Run -> "Health"
    FeatureRoute.QrCreate -> "QR Create"
    FeatureRoute.Subscriptions -> "サブスク管理"
    FeatureRoute.Tuning -> "チューニング"
    FeatureRoute.NotificationLog -> "通知ログ"
    FeatureRoute.Mannaka -> "まんなか！"
    FeatureRoute.Downloader -> "ダウンローダー"
    FeatureRoute.Scanner -> "スキャナー"
    FeatureRoute.Schedule -> "行程表ジェネレーター"
    FeatureRoute.Files -> "ファイル参照"
    FeatureRoute.MiniGame -> "ミニゲーム"
    FeatureRoute.Routine -> "日課"
    FeatureRoute.LovePdf -> "L❤VE PDF"
}

@Composable
private fun cardSymbolTint(accent: Color): Color {
    if (LocalEssentialDark.current) return accent
    // ライトモードの明るいガラス面上で低コントラストになる淡いアクセント色を引き締める。
    return when (accent) {
        EssentialYellow -> Color(0xFF946800)
        EssentialLime -> Color(0xFF157A4F)
        EssentialOrange -> Color(0xFFC85100)
        EssentialRed -> Color(0xFFC62E18)
        Color(0xFF69C9B0), Color(0xFF27B99A) -> Color(0xFF0E7B64)
        Color(0xFF38D4FF), Color(0xFF78D9EF) -> Color(0xFF00709A)
        Color(0xFFFF90B5) -> Color(0xFFB83265)
        Color(0xFFB09AF5), Color(0xFF9C6BFF) -> Color(0xFF5D39C9)
        Color(0xFF4C9BFF) -> Color(0xFF155DC2)
        else -> accent
    }
}

private fun FeatureRoute.accentColor(): Color = when (this) {
    FeatureRoute.Downloader -> EssentialOrange
    FeatureRoute.Scanner -> EssentialLime
    FeatureRoute.Schedule -> EssentialYellow
    FeatureRoute.FastEdit -> Color(0xFFB09AF5)
    FeatureRoute.PhotoEdit -> Color(0xFF4C9BFF)
    FeatureRoute.LightEdit -> Color(0xFF38D4FF)
    FeatureRoute.Run -> Color(0xFFFF7342)
    FeatureRoute.Files -> EssentialRed
    FeatureRoute.MiniGame -> Color(0xFF9C6BFF)
    FeatureRoute.Routine -> Color(0xFF27B99A)
    FeatureRoute.Mannaka -> Color(0xFFFF90B5)
    FeatureRoute.NotificationLog -> Color(0xFF78D9EF)
    FeatureRoute.Subscriptions -> Color(0xFF69C9B0)
    FeatureRoute.Tuning -> Color(0xFFB09AF5)
    FeatureRoute.QrCreate -> EssentialLime
    FeatureRoute.LovePdf -> jp.essential.app.feature.lovepdf.LovePdfAccent
}

@Composable
private fun FeatureRoute.windowIconTint(): Color = cardSymbolTint(accentColor())

private fun FeatureRoute.symbol(): EssentialSymbol = when (this) {
    FeatureRoute.FastEdit -> EssentialSymbol.VideoEdit
    FeatureRoute.PhotoEdit -> EssentialSymbol.PhotoEdit
    FeatureRoute.LightEdit -> EssentialSymbol.Filter
    FeatureRoute.Run -> EssentialSymbol.Run
    FeatureRoute.QrCreate -> EssentialSymbol.Qr
    FeatureRoute.Subscriptions -> EssentialSymbol.Calendar
    FeatureRoute.Tuning -> EssentialSymbol.Media
    FeatureRoute.NotificationLog -> EssentialSymbol.Notification
    FeatureRoute.Mannaka -> EssentialSymbol.Spark
    FeatureRoute.Downloader -> EssentialSymbol.Download
    FeatureRoute.Scanner -> EssentialSymbol.Qr
    FeatureRoute.Schedule -> EssentialSymbol.Calendar
    FeatureRoute.Files -> EssentialSymbol.Media
    FeatureRoute.MiniGame -> EssentialSymbol.Game
    FeatureRoute.Routine -> EssentialSymbol.Routine
    FeatureRoute.LovePdf -> EssentialSymbol.Pdf
}

@Preview(showBackground = true, widthDp = 390, heightDp = 844)
@Composable
private fun EssentialHomePreview() {
    EssentialTheme(darkTheme = false) {
        Box(modifier = Modifier.fillMaxSize()) {
            AnimatedBackdrop()
            val previewScrollState = rememberLazyListState()
            HomeArtworkBackground(painterResource(R.drawable.home_hero_art)) { previewScrollState.firstVisibleItemScrollOffset.toFloat() }
            HomeScreen(
                onOpenFeature = {},
                onComingSoon = {},
                shortcut = FeatureRoute.Downloader,
                listState = previewScrollState,
                contentBottomPadding = 0.dp,
            )
        }
    }
}
