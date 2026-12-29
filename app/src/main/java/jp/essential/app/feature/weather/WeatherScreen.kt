package jp.essential.app.feature.weather

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.material3.pulltorefresh.PullToRefreshDefaults
import androidx.compose.material3.pulltorefresh.rememberPullToRefreshState
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import jp.essential.app.ui.GlassInput
import jp.essential.app.ui.ProgressiveWidget
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.time.LocalTime
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * 下部ナビゲーションの「天気」タブ画面。
 * 天候×時間帯に連動した動的背景の上に、大きな気温・7日間予報・24時間曲線・各種ゲージを配置する。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun WeatherScreen(
    contentBottomPadding: Dp,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val repository = remember(context) { WeatherRepository(context) }

    var selectedCity by remember { mutableStateOf(repository.loadSelectedCity()) }
    var snapshot by remember { mutableStateOf<WeatherSnapshot?>(repository.loadCachedSnapshot(selectedCity)) }
    var loading by remember { mutableStateOf(snapshot == null) }
    var refreshing by remember { mutableStateOf(false) }
    var errorMessage by remember { mutableStateOf<String?>(null) }
    var showCitySheet by remember { mutableStateOf(false) }
    var showDailySheet by remember { mutableStateOf(false) }
    var showAqiSheet by remember { mutableStateOf(false) }

    fun refresh(city: WeatherCity, fromPull: Boolean = false) {
        if (refreshing && fromPull) return
        scope.launch {
            val startedAt = android.os.SystemClock.elapsedRealtime()
            if (snapshot == null) loading = true else refreshing = true
            errorMessage = null
            repository.fetchWeather(city).fold(
                onSuccess = { data ->
                    if (city == selectedCity) snapshot = data
                    WeatherWidgetUpdater.updateAllFromCache(context)
                },
                onFailure = {
                    if (city == selectedCity) errorMessage = "天気を取得できませんでした"
                },
            )
            // 通信が高速でもプル更新インジケーターが一瞬で消えず、更新完了が分かりやすいよう最小表示時間を設ける。
            if (fromPull) {
                val remain = 420L - (android.os.SystemClock.elapsedRealtime() - startedAt)
                if (remain > 0L) delay(remain)
            }
            loading = false
            refreshing = false
        }
    }

    LaunchedEffect(selectedCity) {
        val cached = repository.loadCachedSnapshot(selectedCity)
        snapshot = cached
        // 15分以内かつ最新項目（AQI・日の出・視程・気象庁対応）を含むキャッシュなら即表示する。
        val expectsJma = isInJapan(selectedCity)
        val isFresh = cached != null &&
            cached.airQuality != null &&
            cached.sunriseIso.isNotEmpty() &&
            cached.visibilityKm != null &&
            cached.uvIndexNow != null &&
            (!expectsJma || cached.dataSource == "気象庁") &&
            (System.currentTimeMillis() - cached.fetchedAtMillis) < 15L * 60L * 1000L
        if (!isFresh) refresh(selectedCity)
        else {
            loading = false
            errorMessage = null
        }
    }

    // 実時刻と日の出・日の入り時刻から背景の時間帯を判定する。
    val currentMinutes = remember(snapshot?.currentTimeIso) {
        parseMinutesOfDay(snapshot?.currentTimeIso.orEmpty())
            ?: LocalTime.now().let { it.hour * 60 + it.minute }
    }
    val sunriseMinutes = remember(snapshot?.sunriseIso) { parseMinutesOfDay(snapshot?.sunriseIso.orEmpty()) }
    val sunsetMinutes = remember(snapshot?.sunsetIso) { parseMinutesOfDay(snapshot?.sunsetIso.orEmpty()) }
    val timeOfDay = remember(currentMinutes, sunriseMinutes, sunsetMinutes, snapshot?.isDay) {
        val fallbackDay = snapshot?.isDay ?: (currentMinutes in 360..1079)
        resolveSkyTimeOfDay(currentMinutes, sunriseMinutes, sunsetMinutes, fallbackDay)
    }
    val condition = snapshot?.condition ?: WeatherCondition.Clear
    val palette = remember(condition, timeOfDay) { resolveWeatherSkyPalette(condition, timeOfDay) }
    val listState = rememberLazyListState()
    val headerBackdropAlpha by remember {
        derivedStateOf {
            if (listState.firstVisibleItemIndex > 0) 1f
            else (listState.firstVisibleItemScrollOffset / 180f).coerceIn(0f, 1f)
        }
    }
    // ルート固定フルスクリーン背景へ現在の天候・時間帯・パレット・太陽／月軌道・スクロール連動の天体透明度・月齢を同期する。
    LaunchedEffect(condition, timeOfDay, palette) {
        WeatherBackdropState.update(condition, timeOfDay, palette)
    }
    LaunchedEffect(currentMinutes, sunriseMinutes, sunsetMinutes, timeOfDay) {
        val sRise = sunriseMinutes ?: 390
        val sSet = sunsetMinutes ?: 1020
        val daySpan = (sSet - sRise).coerceAtLeast(1)
        val dayProg = ((currentMinutes - sRise).toFloat() / daySpan).coerceIn(0f, 1f)
        val nightLen = ((1440 - sSet) + sRise).coerceAtLeast(1)
        val nightElapsed = if (currentMinutes >= sSet) currentMinutes - sSet else (1440 - sSet) + currentMinutes
        val nightProg = (nightElapsed.toFloat() / nightLen).coerceIn(0f, 1f)
        WeatherBackdropState.dayProgress = when (timeOfDay) {
            SkyTimeOfDay.Dawn -> if (currentMinutes < sRise) 0.02f else dayProg
            SkyTimeOfDay.Dusk -> if (currentMinutes > sSet) 0.98f else dayProg
            else -> dayProg
        }
        WeatherBackdropState.nightProgress = nightProg
    }
    LaunchedEffect(snapshot?.fetchedAtMillis, currentMinutes) {
        WeatherBackdropState.moonAgeDays = computeMoonPhaseInfo(System.currentTimeMillis(), currentMinutes).ageDays
    }
    LaunchedEffect(headerBackdropAlpha) {
        WeatherBackdropState.celestialAlpha = 1f - headerBackdropAlpha
    }
    androidx.compose.runtime.DisposableEffect(Unit) {
        onDispose { WeatherBackdropState.celestialAlpha = 1f }
    }
    val safeTop = WindowInsets.safeDrawing.asPaddingValues().calculateTopPadding()
    val headerHeight = safeTop + 56.dp

    // 下から一番上へスクロールした直後の 1 回目の引き下げはリログしないよう制御するガード。
    val topPullGuard = remember(listState) {
        TopPullRefreshGuard(
            isAtTop = { listState.firstVisibleItemIndex == 0 && listState.firstVisibleItemScrollOffset == 0 },
        )
    }
    LaunchedEffect(listState.firstVisibleItemIndex, listState.firstVisibleItemScrollOffset) {
        topPullGuard.onScrollPositionChanged()
    }

    // 3D 天気背景は EssentialApp の固定ルート層で描画するため、本画面は透明にして UI のみ滑らかに遷移させる。
    val pullState = rememberPullToRefreshState()
    androidx.compose.runtime.CompositionLocalProvider(LocalWeatherCondition provides condition) {
    Box(modifier = Modifier.fillMaxSize().testTag("weather-screen")) {
        val activeSnapshot = snapshot
        PullToRefreshBox(
            isRefreshing = refreshing,
            onRefresh = {
                if (!topPullGuard.isRefreshBlocked()) {
                    refresh(selectedCity, fromPull = true)
                }
            },
            state = pullState,
            modifier = Modifier.fillMaxSize(),
            indicator = {
                PullToRefreshDefaults.Indicator(
                    state = pullState,
                    isRefreshing = refreshing,
                    modifier = Modifier
                        .align(Alignment.TopCenter)
                        .padding(top = headerHeight + 2.dp),
                    containerColor = palette.middle.copy(alpha = 0.92f),
                    color = Color.White,
                )
            },
        ) {
        LazyColumn(
            state = listState,
            overscrollEffect = null,
            modifier = Modifier
                .fillMaxSize()
                .pointerInput(topPullGuard) {
                    awaitPointerEventScope {
                        var wasPressed = false
                        while (true) {
                            val event = awaitPointerEvent(PointerEventPass.Initial)
                            val isPressed = event.changes.any { it.pressed }
                            if (isPressed && !wasPressed) {
                                topPullGuard.onTouchStart()
                            } else if (!isPressed && wasPressed) {
                                topPullGuard.onTouchEnd()
                            }
                            wasPressed = isPressed
                        }
                    }
                }
                .nestedScroll(topPullGuard.nestedScrollConnection)
                .graphicsLayer {
                    // 先頭からさらに引っ張った量に応じてコンテンツ全体を控えめに弾性追従させる。
                    translationY = (pullState.distanceFraction.coerceIn(0f, 1.35f) * 32.dp.toPx())
                },
            contentPadding = PaddingValues(
                start = 16.dp,
                top = headerHeight + 8.dp,
                end = 16.dp,
                bottom = 24.dp + contentBottomPadding,
            ),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            if (activeSnapshot == null && loading) {
                item(key = "weather-loading") {
                    WeatherLoadingPlaceholder(palette = palette)
                }
            } else if (activeSnapshot == null) {
                item(key = "weather-error") {
                    WeatherGlassCard(palette = palette) {
                        Column(
                            modifier = Modifier.fillMaxWidth().padding(24.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            Text(
                                text = errorMessage ?: "天気を取得できませんでした",
                                style = MaterialTheme.typography.titleMedium,
                                color = Color.White,
                            )
                            TextButton(onClick = { refresh(selectedCity) }) {
                                Text("再試行", color = palette.accent, style = MaterialTheme.typography.labelLarge)
                            }
                        }
                    }
                }
            } else {
                if (errorMessage != null) {
                    item(key = "weather-inline-error") {
                        WeatherGlassCard(palette = palette, radius = 16.dp) {
                            Row(
                                modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text(
                                    text = errorMessage.orEmpty(),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = Color.White.copy(alpha = 0.80f),
                                    modifier = Modifier.weight(1f),
                                )
                                Text(
                                    text = "再試行",
                                    style = MaterialTheme.typography.labelMedium,
                                    color = palette.accent,
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(8.dp))
                                        .clickable { refresh(selectedCity) }
                                        .padding(horizontal = 8.dp, vertical = 4.dp),
                                )
                            }
                        }
                    }
                }

                // ヒーロー（左寄せ・透明で背景の空・星・雲・雨・雪をたっぷりと見せる）
                item(key = "weather-hero") {
                    ProgressiveWidget(0) {
                        WeatherHeroSection(
                            snapshot = activeSnapshot,
                            palette = palette,
                            onOpenAqi = { showAqiSheet = true },
                        )
                    }
                }

                // 7日間予報カード（先頭3行＋全幅ボタン）
                if (activeSnapshot.daily.isNotEmpty()) {
                    item(key = "weather-daily-card") {
                        ProgressiveWidget(1) {
                            SevenDayForecastCard(
                                items = activeSnapshot.daily,
                                palette = palette,
                                onOpenAll = { showDailySheet = true },
                            )
                        }
                    }
                }

                // 24時間予報カード（連続気温ベジェ曲線＋風速）
                if (activeSnapshot.hourly.isNotEmpty()) {
                    item(key = "weather-hourly-card") {
                        ProgressiveWidget(2) {
                            HourlyCurveForecastCard(
                                items = activeSnapshot.hourly,
                                palette = palette,
                            )
                        }
                    }
                }

                // 空気質（全幅リッチカード）
                activeSnapshot.airQuality?.let { aqi ->
                    item(key = "weather-aqi-card") {
                        AirQualityFeatureCard(
                            aqi = aqi,
                            palette = palette,
                            onClick = { showAqiSheet = true },
                        )
                    }
                }

                // UV 指数 / 湿度（露点付き）
                item(key = "weather-metrics-row1") {
                    ProgressiveWidget(3) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            UvMetricCard(
                                uvIndex = if (!activeSnapshot.isDay || timeOfDay == SkyTimeOfDay.Night) {
                                    0.0
                                } else {
                                    activeSnapshot.uvIndexNow ?: activeSnapshot.uvIndexMax
                                },
                                palette = palette,
                                modifier = Modifier.weight(1f),
                            )
                            HumidityMetricCard(
                                humidity = activeSnapshot.humidityPercent,
                                dewPointC = activeSnapshot.dewPointC,
                                palette = palette,
                                modifier = Modifier.weight(1f),
                            )
                        }
                    }
                }

                // 体感温度 / 風向・風速コンパス
                item(key = "weather-metrics-row2") {
                    ProgressiveWidget(4) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            FeelsLikeMetricCard(
                                apparentTempC = activeSnapshot.apparentTempC,
                                palette = palette,
                                modifier = Modifier.weight(1f),
                            )
                            WindCompassCard(
                                windSpeedKmh = activeSnapshot.windSpeedKmh,
                                windDirectionDegrees = activeSnapshot.windDirectionDegrees,
                                directionLabel = activeSnapshot.windDirectionLabel,
                                palette = palette,
                                modifier = Modifier.weight(1f),
                            )
                        }
                    }
                }

                // 日の出・日の入り / 気圧ゲージ
                item(key = "weather-metrics-row3") {
                    ProgressiveWidget(5) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            SunriseSunsetCard(
                                sunriseIso = activeSnapshot.sunriseIso,
                                sunsetIso = activeSnapshot.sunsetIso,
                                currentMinutes = currentMinutes,
                                palette = palette,
                                modifier = Modifier.weight(1f),
                            )
                            PressureGaugeCard(
                                pressureHpa = activeSnapshot.pressureHpa,
                                palette = palette,
                                modifier = Modifier.weight(1f),
                            )
                        }
                    }
                }

                // 降水 / 視程
                item(key = "weather-metrics-row4") {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        PrecipitationMetricCard(
                            todayMm = activeSnapshot.todayPrecipitationMm,
                            tomorrowMm = activeSnapshot.tomorrowPrecipitationMm,
                            palette = palette,
                            modifier = Modifier.weight(1f),
                        )
                        VisibilityMetricCard(
                            visibilityKm = activeSnapshot.visibilityKm,
                            palette = palette,
                            modifier = Modifier.weight(1f),
                        )
                    }
                }

                // 平均気温差 / 月相
                item(key = "weather-metrics-row5") {
                    val moonPhase = remember(activeSnapshot.fetchedAtMillis / 3_600_000L, currentMinutes) {
                        computeMoonPhaseInfo(System.currentTimeMillis(), currentMinutes)
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        AverageTempCard(
                            daily = activeSnapshot.daily,
                            palette = palette,
                            modifier = Modifier.weight(1f),
                        )
                        MoonPhaseCard(
                            info = moonPhase,
                            palette = palette,
                            modifier = Modifier.weight(1f),
                        )
                    }
                }

                // 使用中のデータ提供元（日本: 気象庁 / 海外: Open-Meteo）を控えめに表示
                item(key = "weather-data-source") {
                    Text(
                        text = if (activeSnapshot.dataSource == "気象庁") {
                            "データ提供: 気象庁（補助: Open-Meteo）"
                        } else {
                            "データ提供: Open-Meteo"
                        },
                        style = MaterialTheme.typography.labelSmall,
                        color = Color.White.copy(alpha = 0.56f),
                        textAlign = TextAlign.Center,
                        modifier = Modifier.fillMaxWidth().padding(top = 4.dp, bottom = 6.dp),
                    )
                }
            }
        }
        }

        // 固定トップヘッダー（スクロールすると背景が滑らかに立ち上がり、時刻との重なりを防ぐ）
        WeatherStickyHeader(
            city = selectedCity,
            topInset = safeTop,
            backdropAlpha = headerBackdropAlpha,
            palette = palette,
            onOpenCityPicker = { showCitySheet = true },
        )
    }

    val sheetShape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp)
    if (showCitySheet) {
        val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
        ModalBottomSheet(
            onDismissRequest = { showCitySheet = false },
            sheetState = sheetState,
            shape = sheetShape,
            containerColor = palette.middle,
            contentColor = Color.White,
        ) {
            WeatherCityPickerSheet(
                repository = repository,
                selectedCity = selectedCity,
                accent = palette.accent,
                onSelect = { city ->
                    selectedCity = city
                    repository.saveSelectedCity(city)
                    showCitySheet = false
                },
            )
        }
    }

    if (showDailySheet) {
        val activeSnapshot = snapshot
        if (activeSnapshot != null) {
            val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
            ModalBottomSheet(
                onDismissRequest = { showDailySheet = false },
                sheetState = sheetState,
                shape = sheetShape,
                containerColor = palette.middle,
                contentColor = Color.White,
            ) {
                DailyForecastDetailSheet(items = activeSnapshot.daily)
            }
        }
    }

    if (showAqiSheet) {
        val aqi = snapshot?.airQuality
        if (aqi != null) {
            val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
            ModalBottomSheet(
                onDismissRequest = { showAqiSheet = false },
                sheetState = sheetState,
                shape = sheetShape,
                containerColor = palette.middle,
                contentColor = Color.White,
            ) {
                AirQualityDetailSheet(aqi = aqi, accent = palette.accent)
            }
        }
    }
    }
}

/** 現在の天候種別を子カード（雨水スプラッシュ演出など）へ共有する。 */
private val LocalWeatherCondition = androidx.compose.runtime.staticCompositionLocalOf { WeatherCondition.Clear }

/** 天気画面共通の半透明ダークガラスカード（マットなガラス面＋上辺ハイライトリム＋雨天時スプラッシュ）。 */
@Composable
private fun WeatherGlassCard(
    palette: WeatherSkyPalette,
    modifier: Modifier = Modifier,
    radius: Dp = 26.dp,
    content: @Composable () -> Unit,
) {
    val shape = RoundedCornerShape(radius)
    val condition = LocalWeatherCondition.current
    val surfaceColor = remember(palette.cardSurface) {
        palette.cardSurface.copy(alpha = (palette.cardSurface.alpha + 0.08f).coerceAtMost(0.88f))
    }
    val rimBrush = remember(palette.cardBorder) {
        Brush.verticalGradient(
            0f to Color.White.copy(alpha = 0.22f),
            0.35f to palette.cardBorder.copy(alpha = 0.14f),
            1f to Color.White.copy(alpha = 0.06f),
        )
    }
    Box(modifier = modifier.fillMaxWidth()) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .clip(shape)
                .background(surfaceColor, shape)
                .border(0.85.dp, rimBrush, shape),
        ) {
            content()
        }
        CardRainSplashEdge(
            condition = condition,
            modifier = Modifier
                .fillMaxWidth()
                .height(4.dp)
                .align(Alignment.TopCenter),
        )
    }
}

@Composable
private fun WeatherStickyHeader(
    city: WeatherCity,
    topInset: Dp,
    backdropAlpha: Float,
    palette: WeatherSkyPalette,
    onOpenCityPicker: () -> Unit,
) {
    // スクロール時はステータスバーとヘッダー文字の下端までしっかり遮蔽し、裏のカード・風速文字との重なりを防ぐ。
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .background(
                Brush.verticalGradient(
                    0f to palette.top.copy(alpha = (1.0f * backdropAlpha).coerceIn(0f, 1f)),
                    0.82f to palette.middle.copy(alpha = (0.98f * backdropAlpha).coerceIn(0f, 1f)),
                    1f to Color.Transparent,
                ),
            )
            .padding(top = topInset)
            .height(64.dp)
            .padding(horizontal = 20.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxSize(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Row(
                modifier = Modifier
                    .clip(RoundedCornerShape(14.dp))
                    .clickable(onClick = onOpenCityPicker)
                    .padding(vertical = 6.dp, horizontal = 4.dp)
                    .testTag("weather-city-selector"),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Text(
                    text = city.name,
                    style = MaterialTheme.typography.titleLarge.copy(
                        fontWeight = FontWeight.SemiBold,
                        shadow = Shadow(color = Color.Black.copy(alpha = 0.25f), offset = Offset(0f, 1.5f), blurRadius = 6f),
                    ),
                    color = Color.White,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }

            Box(
                modifier = Modifier
                    .size(38.dp)
                    .clip(CircleShape)
                    .background(Color.White.copy(alpha = 0.12f))
                    .border(0.8.dp, Color.White.copy(alpha = 0.18f), CircleShape)
                    .clickable(onClick = onOpenCityPicker)
                    .semantics { contentDescription = "都市を追加・選択" }
                    .testTag("weather-add-city-button"),
                contentAlignment = Alignment.Center,
            ) {
                PlusGlyph(color = Color.White.copy(alpha = 0.92f), modifier = Modifier.size(17.dp))
            }
        }
    }
}

@Composable
private fun WeatherHeroSection(
    snapshot: WeatherSnapshot,
    palette: WeatherSkyPalette,
    onOpenAqi: () -> Unit,
) {
    val textShadow = remember { Shadow(color = Color.Black.copy(alpha = 0.28f), offset = Offset(0f, 2f), blurRadius = 10f) }
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = 6.dp, end = 6.dp, top = 12.dp, bottom = 54.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(
            verticalAlignment = Alignment.Top,
        ) {
            Text(
                text = "${snapshot.currentTempC.roundToInt()}",
                style = MaterialTheme.typography.displayLarge.copy(
                    fontSize = 106.sp,
                    lineHeight = 104.sp,
                    fontWeight = FontWeight.Light,
                    letterSpacing = (-4).sp,
                    fontFeatureSettings = "tnum",
                    shadow = textShadow,
                ),
                color = Color.White,
            )
            Text(
                text = "°",
                style = MaterialTheme.typography.displayMedium.copy(
                    fontSize = 46.sp,
                    fontWeight = FontWeight.Light,
                    shadow = textShadow,
                ),
                color = Color.White.copy(alpha = 0.88f),
                modifier = Modifier.padding(top = 8.dp),
            )
        }
        Text(
            text = "${snapshot.condition.label}  ${snapshot.todayMaxTempC.roundToInt()}°/${snapshot.todayMinTempC.roundToInt()}°",
            style = MaterialTheme.typography.titleMedium.copy(
                fontWeight = FontWeight.Medium,
                fontFeatureSettings = "tnum",
                shadow = textShadow,
            ),
            color = Color.White.copy(alpha = 0.92f),
        )
        snapshot.airQuality?.let { aqi ->
            Spacer(Modifier.height(4.dp))
            Row(
                modifier = Modifier
                    .clip(CircleShape)
                    .background(Color.White.copy(alpha = 0.14f))
                    .border(0.8.dp, Color.White.copy(alpha = 0.14f), CircleShape)
                    .clickable(onClick = onOpenAqi)
                    .padding(horizontal = 13.dp, vertical = 7.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                LeafGlyph(color = Color.White.copy(alpha = 0.86f), modifier = Modifier.size(13.dp))
                Text(
                    text = "大気汚染指数 (AQI) ${aqi.usAqi}",
                    style = MaterialTheme.typography.labelLarge.copy(
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Medium,
                        fontFeatureSettings = "tnum",
                    ),
                    color = Color.White.copy(alpha = 0.92f),
                )
            }
        } ?: Spacer(Modifier.height(2.dp))
        // 空と星空・雲・雨・雪を十分に楽しめる余白を確保
        Spacer(Modifier.height(26.dp))
        @Suppress("UNUSED_EXPRESSION") palette
    }
}

@Composable
private fun SevenDayForecastCard(
    items: List<DailyForecastItem>,
    palette: WeatherSkyPalette,
    onOpenAll: () -> Unit,
) {
    val weekItems = remember(items) { items.take(7) }
    val preview = weekItems.take(3)
    val rangeMin = remember(weekItems) { weekItems.minOfOrNull { it.minTempC } ?: 0.0 }
    val rangeMax = remember(weekItems) { weekItems.maxOfOrNull { it.maxTempC } ?: 1.0 }
    val span = (rangeMax - rangeMin).coerceAtLeast(1.0)
    val btnInteraction = remember { MutableInteractionSource() }
    val btnPressed by btnInteraction.collectIsPressedAsState()
    val btnScale by animateFloatAsState(
        targetValue = if (btnPressed) 0.98f else 1f,
        animationSpec = spring(dampingRatio = 0.8f, stiffness = 560f),
        label = "7日間ボタン押下",
    )

    WeatherGlassCard(palette = palette) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 18.dp, vertical = 16.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth().padding(bottom = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                SmallCalendarGlyph(color = Color.White.copy(alpha = 0.78f), modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(8.dp))
                Text(
                    text = "7日間予報",
                    style = MaterialTheme.typography.labelLarge.copy(fontSize = 14.sp),
                    color = Color.White.copy(alpha = 0.70f),
                    modifier = Modifier.weight(1f),
                )
            }

            preview.forEachIndexed { index, item ->
                ForecastDayRow(
                    item = item,
                    isDayIcon = index != 0,
                    startFraction = ((item.minTempC - rangeMin) / span).toFloat().coerceIn(0f, 1f),
                    endFraction = ((item.maxTempC - rangeMin) / span).toFloat().coerceIn(0f, 1f),
                )
                if (index < preview.lastIndex) {
                    HorizontalDivider(color = Color.White.copy(alpha = 0.08f), thickness = 0.7.dp)
                }
            }

            Spacer(Modifier.height(10.dp))
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(48.dp)
                    .graphicsLayer { scaleX = btnScale; scaleY = btnScale }
                    .clip(CircleShape)
                    .background(Color.White.copy(alpha = 0.16f))
                    .clickable(
                        interactionSource = btnInteraction,
                        indication = null,
                        onClick = onOpenAll,
                    ),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = "7日間天気予報",
                    style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                    color = Color.White,
                )
            }
        }
    }
}

@Composable
private fun ForecastDayRow(
    item: DailyForecastItem,
    isDayIcon: Boolean,
    startFraction: Float,
    endFraction: Float,
    showDateAndRain: Boolean = false,
) {
    val shortDate = remember(item.dateIso) { formatShortDate(item.dateIso) }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(if (showDateAndRain) 54.dp else 48.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (showDateAndRain) {
            Column(
                modifier = Modifier.width(62.dp),
                verticalArrangement = Arrangement.spacedBy(1.dp),
            ) {
                Text(
                    text = item.dayLabel,
                    style = MaterialTheme.typography.bodyLarge.copy(fontWeight = FontWeight.SemiBold),
                    color = Color.White,
                    maxLines = 1,
                )
                if (shortDate.isNotEmpty()) {
                    Text(
                        text = shortDate,
                        style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum"),
                        color = Color.White.copy(alpha = 0.56f),
                        maxLines = 1,
                    )
                }
            }
        } else {
            Text(
                text = item.dayLabel,
                style = MaterialTheme.typography.bodyLarge.copy(fontWeight = FontWeight.Medium),
                color = Color.White,
                modifier = Modifier.width(60.dp),
                maxLines = 1,
            )
        }
        Box(modifier = Modifier.weight(1f), contentAlignment = Alignment.Center) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                WeatherConditionIcon(
                    condition = weatherConditionFromCode(item.weatherCode),
                    isDay = isDayIcon,
                    dark = true,
                    size = 26.dp,
                )
                if (showDateAndRain) {
                    Text(
                        text = if (item.precipitationProbabilityMax >= 10) "${item.precipitationProbabilityMax}%" else "",
                        style = MaterialTheme.typography.labelSmall.copy(
                            fontFeatureSettings = "tnum",
                            fontWeight = FontWeight.Medium,
                        ),
                        color = Color(0xFF8BE2FF),
                        modifier = Modifier.width(34.dp),
                        maxLines = 1,
                    )
                }
            }
        }
        Text(
            text = formatDegree(item.minTempC),
            style = MaterialTheme.typography.bodyLarge.copy(fontFeatureSettings = "tnum"),
            color = Color.White.copy(alpha = 0.78f),
            textAlign = TextAlign.End,
            modifier = Modifier.width(36.dp),
            maxLines = 1,
        )
        Spacer(Modifier.width(10.dp))
        Canvas(modifier = Modifier.width(if (showDateAndRain) 68.dp else 78.dp).height(6.dp)) {
            val radius = CornerRadius(size.height / 2f)
            drawRoundRect(color = Color.White.copy(alpha = 0.12f), size = size, cornerRadius = radius)
            val left = size.width * startFraction
            val barW = (size.width * (endFraction - startFraction)).coerceAtLeast(size.height * 1.6f)
            val clampedLeft = left.coerceAtMost((size.width - barW).coerceAtLeast(0f))
            drawRoundRect(
                brush = Brush.horizontalGradient(
                    colors = listOf(Color(0xFF8BE2FF), Color(0xFFBDF2C8)),
                    startX = clampedLeft,
                    endX = clampedLeft + barW,
                ),
                topLeft = Offset(clampedLeft, 0f),
                size = Size(barW, size.height),
                cornerRadius = radius,
            )
        }
        Spacer(Modifier.width(10.dp))
        Text(
            text = formatDegree(item.maxTempC),
            style = MaterialTheme.typography.bodyLarge.copy(
                fontWeight = FontWeight.Medium,
                fontFeatureSettings = "tnum",
            ),
            color = Color.White,
            textAlign = TextAlign.End,
            modifier = Modifier.width(38.dp),
            maxLines = 1,
        )
    }
}

/** `yyyy-MM-dd` 文字列から `M/d` 表記へ整える。 */
private fun formatShortDate(dateIso: String): String {
    val parts = dateIso.split('-')
    if (parts.size < 3) return ""
    val month = parts[1].toIntOrNull() ?: return ""
    val day = parts[2].take(2).toIntOrNull() ?: return ""
    return "$month/$day"
}

@Composable
private fun HourlyCurveForecastCard(
    items: List<HourlyForecastItem>,
    palette: WeatherSkyPalette,
) {
    val itemWidth = 68.dp
    val totalWidth = itemWidth * items.size
    val minTemp = remember(items) { items.minOfOrNull { it.temperatureC } ?: 0.0 }
    val maxTemp = remember(items) { items.maxOfOrNull { it.temperatureC } ?: 1.0 }
    val tempSpan = (maxTemp - minTemp).coerceAtLeast(2.0)

    WeatherGlassCard(palette = palette) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(vertical = 16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(
                text = "24時間予報",
                style = MaterialTheme.typography.labelLarge.copy(fontSize = 14.sp),
                color = Color.White.copy(alpha = 0.72f),
                modifier = Modifier.padding(horizontal = 18.dp),
            )
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
            ) {
                Column(modifier = Modifier.width(totalWidth)) {
                    // 上段: 時刻
                    Row {
                        items.forEachIndexed { idx, item ->
                            Text(
                                text = item.timeLabel,
                                style = MaterialTheme.typography.labelMedium.copy(
                                    fontWeight = if (idx == 0) FontWeight.SemiBold else FontWeight.Normal,
                                    fontFeatureSettings = "tnum",
                                ),
                                color = if (idx == 0) Color.White else Color.White.copy(alpha = 0.65f),
                                textAlign = TextAlign.Center,
                                maxLines = 1,
                                modifier = Modifier.width(itemWidth),
                            )
                        }
                    }

                    Spacer(Modifier.height(10.dp))

                    // 中段: 連続気温ベジェ曲線
                    Canvas(modifier = Modifier.width(totalWidth).height(44.dp)) {
                        val step = size.width / items.size
                        val topY = 10.dp.toPx()
                        val usableH = (size.height - 20.dp.toPx()).coerceAtLeast(10f)
                        val points = items.mapIndexed { idx, item ->
                            val frac = ((item.temperatureC - minTemp) / tempSpan).toFloat().coerceIn(0f, 1f)
                            Offset(step * (idx + 0.5f), topY + usableH * (1f - frac))
                        }
                        if (points.size >= 2) {
                            val curve = Path().apply {
                                moveTo(0f, points.first().y)
                                lineTo(points.first().x, points.first().y)
                                for (i in 0 until points.lastIndex) {
                                    val p0 = points[i]
                                    val p1 = points[i + 1]
                                    val midX = (p0.x + p1.x) / 2f
                                    cubicTo(midX, p0.y, midX, p1.y, p1.x, p1.y)
                                }
                                lineTo(size.width, points.last().y)
                            }
                            drawPath(
                                path = curve,
                                color = Color(0xFF9EE8F0).copy(alpha = 0.25f),
                                style = Stroke(width = 6.dp.toPx(), cap = StrokeCap.Round),
                            )
                            drawPath(
                                path = curve,
                                brush = Brush.horizontalGradient(
                                    colors = listOf(Color(0xFFB5F0F5), Color(0xFF8BE2FF), Color(0xFFB5F0C8)),
                                ),
                                style = Stroke(width = 2.4.dp.toPx(), cap = StrokeCap.Round),
                            )
                        }
                        // 各時間枠のうっすら縦グリッドと現在位置ハイライトドット
                        for (i in 1 until items.size) {
                            drawLine(
                                color = Color.White.copy(alpha = 0.06f),
                                start = Offset(step * i, 0f),
                                end = Offset(step * i, size.height),
                                strokeWidth = 1.6f,
                            )
                        }
                        points.firstOrNull()?.let { p ->
                            drawCircle(Color.White.copy(alpha = 0.28f), radius = 7.dp.toPx(), center = p)
                            drawCircle(Color.White, radius = 3.5.dp.toPx(), center = p)
                        }
                    }

                    // 下段: 気温・天気アイコン・風速
                    Row {
                        items.forEach { item ->
                            Column(
                                modifier = Modifier.width(itemWidth).padding(top = 4.dp),
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                Text(
                                    text = formatDegree(item.temperatureC),
                                    style = MaterialTheme.typography.titleMedium.copy(
                                        fontWeight = FontWeight.Medium,
                                        fontFeatureSettings = "tnum",
                                    ),
                                    color = Color.White,
                                )
                                WeatherConditionIcon(
                                    condition = weatherConditionFromCode(item.weatherCode),
                                    isDay = item.isDay,
                                    dark = true,
                                    size = 24.dp,
                                )
                                Text(
                                    text = "%.1fkm/h".format(item.windSpeedKmh),
                                    style = MaterialTheme.typography.labelSmall.copy(
                                        fontSize = 11.sp,
                                        fontFeatureSettings = "tnum",
                                    ),
                                    color = Color.White.copy(alpha = 0.68f),
                                    maxLines = 1,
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
private fun UvMetricCard(
    uvIndex: Double,
    palette: WeatherSkyPalette,
    modifier: Modifier = Modifier,
) {
    val fraction = (uvIndex / 11.0).toFloat().coerceIn(0f, 1f)
    WeatherGlassCard(palette = palette, modifier = modifier.height(178.dp)) {
        Column(
            modifier = Modifier.fillMaxSize().padding(horizontal = 18.dp, vertical = 16.dp),
            verticalArrangement = Arrangement.SpaceBetween,
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                MetricHeaderLabel(
                    icon = { SunSmallGlyph(color = Color.White.copy(alpha = 0.68f), modifier = Modifier.size(14.dp)) },
                    text = "UV 指数",
                )
                Text(
                    text = "${uvIndex.roundToInt()}",
                    style = MaterialTheme.typography.headlineLarge.copy(
                        fontSize = 36.sp,
                        fontWeight = FontWeight.Medium,
                        fontFeatureSettings = "tnum",
                    ),
                    color = Color.White,
                )
                Text(
                    text = uvIndexLabel(uvIndex),
                    style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                    color = Color.White.copy(alpha = 0.90f),
                )
            }
            SpectrumProgressBar(
                fraction = fraction,
                colors = listOf(
                    Color(0xFF4ADE80),
                    Color(0xFFFACC15),
                    Color(0xFFFB923C),
                    Color(0xFFEF4444),
                    Color(0xFFA855F7),
                ),
            )
        }
    }
}

@Composable
private fun HumidityMetricCard(
    humidity: Int,
    dewPointC: Double,
    palette: WeatherSkyPalette,
    modifier: Modifier = Modifier,
) {
    val fraction = (humidity / 100f).coerceIn(0f, 1f)
    WeatherGlassCard(palette = palette, modifier = modifier.height(178.dp)) {
        Column(
            modifier = Modifier.fillMaxSize().padding(horizontal = 18.dp, vertical = 16.dp),
            verticalArrangement = Arrangement.SpaceBetween,
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                MetricHeaderLabel(
                    icon = { HumidityWaveGlyph(color = Color.White.copy(alpha = 0.68f), modifier = Modifier.size(14.dp)) },
                    text = "湿度",
                )
                Text(
                    text = "$humidity%",
                    style = MaterialTheme.typography.headlineLarge.copy(
                        fontSize = 36.sp,
                        fontWeight = FontWeight.Medium,
                        fontFeatureSettings = "tnum",
                    ),
                    color = Color.White,
                )
            }
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                // カプセル外枠（薄い白縁）の内側に水色フィルを納め、参考画像の精密ゲージを再現する。
                Canvas(modifier = Modifier.fillMaxWidth().height(15.dp)) {
                    val outerR = CornerRadius(size.height / 2f)
                    drawRoundRect(
                        color = Color.Black.copy(alpha = 0.28f),
                        size = size,
                        cornerRadius = outerR,
                    )
                    drawRoundRect(
                        color = Color.White.copy(alpha = 0.26f),
                        size = size,
                        cornerRadius = outerR,
                        style = Stroke(width = 1.dp.toPx()),
                    )
                    val pad = 2.6.dp.toPx()
                    val innerH = (size.height - pad * 2f).coerceAtLeast(2f)
                    val innerW = (size.width - pad * 2f).coerceAtLeast(innerH)
                    val fillW = (innerW * fraction).coerceAtLeast(innerH)
                    drawRoundRect(
                        brush = Brush.horizontalGradient(
                            colors = listOf(Color(0xFF7FD1FF), Color(0xFF45AEFF)),
                            startX = pad,
                            endX = pad + fillW,
                        ),
                        topLeft = Offset(pad, pad),
                        size = Size(fillW, innerH),
                        cornerRadius = CornerRadius(innerH / 2f),
                    )
                }
                Text(
                    text = "露点は ${dewPointC.roundToInt()}°C",
                    style = MaterialTheme.typography.bodySmall.copy(fontFeatureSettings = "tnum"),
                    color = Color.White.copy(alpha = 0.72f),
                    maxLines = 1,
                )
            }
        }
    }
}

@Composable
private fun FeelsLikeMetricCard(
    apparentTempC: Double,
    palette: WeatherSkyPalette,
    modifier: Modifier = Modifier,
) {
    val fraction = ((apparentTempC + 10.0) / 50.0).toFloat().coerceIn(0f, 1f)
    WeatherGlassCard(palette = palette, modifier = modifier.height(178.dp)) {
        Column(
            modifier = Modifier.fillMaxSize().padding(horizontal = 18.dp, vertical = 18.dp),
            verticalArrangement = Arrangement.SpaceBetween,
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(
                    "体感温度",
                    style = MaterialTheme.typography.labelLarge.copy(fontSize = 14.sp),
                    color = Color.White.copy(alpha = 0.62f),
                )
                Text(
                    text = formatDegree(apparentTempC),
                    style = MaterialTheme.typography.headlineLarge.copy(
                        fontSize = 38.sp,
                        fontWeight = FontWeight.Medium,
                        fontFeatureSettings = "tnum",
                    ),
                    color = Color.White,
                )
            }
            // 参考画像と同様に寒色／適温／暖色の 3 セグメントへ分割し、カプセル外枠＋ドーナツマーカーで描画する。
            Canvas(modifier = Modifier.fillMaxWidth().height(15.dp)) {
                val outerR = CornerRadius(size.height / 2f)
                drawRoundRect(color = Color.Black.copy(alpha = 0.28f), size = size, cornerRadius = outerR)
                drawRoundRect(
                    color = Color.White.copy(alpha = 0.26f),
                    size = size,
                    cornerRadius = outerR,
                    style = Stroke(width = 1.dp.toPx()),
                )

                val pad = 2.6.dp.toPx()
                val gap = 3.2.dp.toPx()
                val innerH = (size.height - pad * 2f).coerceAtLeast(2f)
                val innerTotalW = (size.width - pad * 2f - gap * 2f).coerceAtLeast(10f)
                val segW1 = innerTotalW * 0.45f
                val segW2 = innerTotalW * 0.16f
                val segW3 = innerTotalW * 0.39f
                val smallR = CornerRadius(innerH * 0.35f)
                val capR = CornerRadius(innerH / 2f)

                val x1 = pad
                drawRoundRect(
                    brush = Brush.horizontalGradient(
                        listOf(Color(0xFF63D6F2), Color(0xFF7BE8BC)),
                        startX = x1,
                        endX = x1 + segW1,
                    ),
                    topLeft = Offset(x1, pad),
                    size = Size(segW1, innerH),
                    cornerRadius = capR,
                )
                val x2 = x1 + segW1 + gap
                drawRoundRect(
                    brush = Brush.horizontalGradient(
                        listOf(Color(0xFF84EC86), Color(0xFFAAE873)),
                        startX = x2,
                        endX = x2 + segW2,
                    ),
                    topLeft = Offset(x2, pad),
                    size = Size(segW2, innerH),
                    cornerRadius = smallR,
                )
                val x3 = x2 + segW2 + gap
                drawRoundRect(
                    brush = Brush.horizontalGradient(
                        listOf(Color(0xFFDFD560), Color(0xFFF38953)),
                        startX = x3,
                        endX = x3 + segW3,
                    ),
                    topLeft = Offset(x3, pad),
                    size = Size(segW3, innerH),
                    cornerRadius = capR,
                )

                // ドーナツ型現在位置マーカー
                val markerX = (size.width * fraction).coerceIn(size.height / 2f, size.width - size.height / 2f)
                val markerCenter = Offset(markerX, size.height / 2f)
                drawCircle(Color.Black.copy(alpha = 0.45f), radius = 6.2.dp.toPx(), center = markerCenter)
                drawCircle(Color.White, radius = 4.9.dp.toPx(), center = markerCenter)
                drawCircle(Color(0xFF141A2C), radius = 2.0.dp.toPx(), center = markerCenter)
            }
        }
    }
}

@Composable
private fun SpectrumProgressBar(
    fraction: Float,
    colors: List<Color>,
) {
    Canvas(modifier = Modifier.fillMaxWidth().height(15.dp)) {
        val outerR = CornerRadius(size.height / 2f)
        drawRoundRect(color = Color.Black.copy(alpha = 0.28f), size = size, cornerRadius = outerR)
        drawRoundRect(
            color = Color.White.copy(alpha = 0.26f),
            size = size,
            cornerRadius = outerR,
            style = Stroke(width = 1.dp.toPx()),
        )
        val pad = 2.6.dp.toPx()
        val innerH = (size.height - pad * 2f).coerceAtLeast(2f)
        val innerW = (size.width - pad * 2f).coerceAtLeast(innerH)
        drawRoundRect(
            brush = Brush.horizontalGradient(colors, startX = pad, endX = pad + innerW),
            topLeft = Offset(pad, pad),
            size = Size(innerW, innerH),
            cornerRadius = CornerRadius(innerH / 2f),
        )
        // ドーナツ型現在位置マーカー（白縁リング＋暗色小ドット）
        val markerX = (pad + innerH / 2f + (innerW - innerH) * fraction)
            .coerceIn(size.height / 2f, size.width - size.height / 2f)
        val markerCenter = Offset(markerX, size.height / 2f)
        drawCircle(Color.Black.copy(alpha = 0.45f), radius = 6.2.dp.toPx(), center = markerCenter)
        drawCircle(Color.White, radius = 4.9.dp.toPx(), center = markerCenter)
        drawCircle(Color(0xFF141A2C), radius = 2.0.dp.toPx(), center = markerCenter)
    }
}

@Composable
private fun WindCompassCard(
    windSpeedKmh: Double,
    windDirectionDegrees: Int,
    directionLabel: String,
    palette: WeatherSkyPalette,
    modifier: Modifier = Modifier,
) {
    WeatherGlassCard(palette = palette, modifier = modifier.height(178.dp)) {
        Column(
            modifier = Modifier.fillMaxSize().padding(horizontal = 16.dp, vertical = 14.dp),
            verticalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(
                text = directionLabel,
                style = MaterialTheme.typography.labelLarge.copy(fontSize = 14.sp),
                color = Color.White.copy(alpha = 0.68f),
            )
            Box(
                modifier = Modifier.fillMaxWidth().weight(1f),
                contentAlignment = Alignment.Center,
            ) {
                Canvas(modifier = Modifier.size(130.dp)) {
                    val center = Offset(size.width / 2f, size.height / 2f)
                    val outerR = size.minDimension * 0.47f
                    val innerTickR = outerR * 0.86f

                    // 96本の極細コンパス目盛り（参考画像の精密ベゼルを再現）
                    val tickCount = 96
                    for (i in 0 until tickCount) {
                        val deg = i * (360.0 / tickCount)
                        val rad = Math.toRadians(deg - 90.0)
                        val isCardinal = i % (tickCount / 4) == 0
                        val startR = if (isCardinal) innerTickR * 0.90f else innerTickR
                        drawLine(
                            color = Color.White.copy(alpha = if (isCardinal) 0.56f else 0.24f),
                            start = Offset(center.x + cos(rad).toFloat() * startR, center.y + sin(rad).toFloat() * startR),
                            end = Offset(center.x + cos(rad).toFloat() * outerR, center.y + sin(rad).toFloat() * outerR),
                            strokeWidth = if (isCardinal) 3.0f else 1.9f,
                            cap = StrokeCap.Round,
                        )
                    }

                    // 中央ダイヤル（薄いガラス円）
                    drawCircle(Color.White.copy(alpha = 0.08f), radius = outerR * 0.52f, center = center)
                    drawCircle(Color.White.copy(alpha = 0.14f), radius = outerR * 0.52f, center = center, style = Stroke(1.0f))

                    // 風向は「風が吹いてくる方角（FROM）」なので、尾部リングを windDirectionDegrees 側、
                    // 先端三角矢印を風が向かっていく先（+180°）に描く。
                    val tailRad = Math.toRadians(windDirectionDegrees.toDouble() - 90.0)
                    val rad = tailRad + PI
                    val headTip = Offset(center.x + cos(rad).toFloat() * (outerR * 0.98f), center.y + sin(rad).toFloat() * (outerR * 0.98f))
                    val tailCenter = Offset(center.x + cos(tailRad).toFloat() * (outerR * 0.89f), center.y + sin(tailRad).toFloat() * (outerR * 0.89f))
                    val shaftStart = Offset(center.x + cos(rad).toFloat() * (outerR * 0.52f), center.y + sin(rad).toFloat() * (outerR * 0.52f))
                    val shaftTailEnd = Offset(center.x + cos(tailRad).toFloat() * (outerR * 0.78f), center.y + sin(tailRad).toFloat() * (outerR * 0.78f))
                    val shaftTailStart = Offset(center.x + cos(tailRad).toFloat() * (outerR * 0.52f), center.y + sin(tailRad).toFloat() * (outerR * 0.52f))

                    // 尾部リング（柔らかな白グロー付き）
                    drawLine(Color.White.copy(alpha = 0.90f), shaftTailStart, shaftTailEnd, 3.0f, StrokeCap.Round)
                    drawCircle(Color.White.copy(alpha = 0.22f), radius = 8.5.dp.toPx(), center = tailCenter)
                    drawCircle(Color.White, radius = 5.0.dp.toPx(), center = tailCenter, style = Stroke(2.4.dp.toPx()))

                    // 先端三角矢印（柔らかな白グロー付き）
                    val arrowLen = 10.5.dp.toPx()
                    val headBase = Offset(headTip.x - cos(rad).toFloat() * arrowLen, headTip.y - sin(rad).toFloat() * arrowLen)
                    drawLine(Color.White.copy(alpha = 0.92f), shaftStart, headBase, 3.0f, StrokeCap.Round)
                    val leftWing = Offset(
                        headTip.x - cos(rad - 0.50).toFloat() * arrowLen,
                        headTip.y - sin(rad - 0.50).toFloat() * arrowLen,
                    )
                    val rightWing = Offset(
                        headTip.x - cos(rad + 0.50).toFloat() * arrowLen,
                        headTip.y - sin(rad + 0.50).toFloat() * arrowLen,
                    )
                    val arrowPath = Path().apply {
                        moveTo(headTip.x, headTip.y)
                        lineTo(leftWing.x, leftWing.y)
                        lineTo(rightWing.x, rightWing.y)
                        close()
                    }
                    drawCircle(Color.White.copy(alpha = 0.22f), radius = 9.dp.toPx(), center = headBase)
                    drawPath(arrowPath, Color.White)
                }

                // 方位文字を目盛りリングと中央円の間に均等な余白で配置
                Text("北", fontSize = 10.sp, fontWeight = FontWeight.Medium, color = Color.White.copy(alpha = 0.66f), modifier = Modifier.align(Alignment.TopCenter).padding(top = 15.dp))
                Text("南", fontSize = 10.sp, fontWeight = FontWeight.Medium, color = Color.White.copy(alpha = 0.66f), modifier = Modifier.align(Alignment.BottomCenter).padding(bottom = 15.dp))
                Text("西", fontSize = 10.sp, fontWeight = FontWeight.Medium, color = Color.White.copy(alpha = 0.66f), modifier = Modifier.align(Alignment.CenterStart).padding(start = 24.dp))
                Text("東", fontSize = 10.sp, fontWeight = FontWeight.Medium, color = Color.White.copy(alpha = 0.66f), modifier = Modifier.align(Alignment.CenterEnd).padding(end = 24.dp))

                // 中央の風速表示を参考画像通り 1 行横並びにする
                Row(
                    verticalAlignment = Alignment.Bottom,
                    horizontalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    Text(
                        text = "%.1f".format(windSpeedKmh),
                        style = MaterialTheme.typography.titleMedium.copy(
                            fontSize = 17.sp,
                            fontWeight = FontWeight.SemiBold,
                            fontFeatureSettings = "tnum",
                        ),
                        color = Color.White,
                        maxLines = 1,
                    )
                    Text(
                        text = "km/h",
                        fontSize = 9.5.sp,
                        color = Color.White.copy(alpha = 0.72f),
                        modifier = Modifier.padding(bottom = 2.dp),
                        maxLines = 1,
                    )
                }
            }
        }
    }
}

@Composable
private fun SunriseSunsetCard(
    sunriseIso: String,
    sunsetIso: String,
    currentMinutes: Int,
    palette: WeatherSkyPalette,
    modifier: Modifier = Modifier,
) {
    val sunriseMin = parseMinutesOfDay(sunriseIso) ?: 410
    val sunsetMin = parseMinutesOfDay(sunsetIso) ?: 995
    val isBeforeSunrise = currentMinutes < sunriseMin
    val isAfterSunset = currentMinutes > sunsetMin
    val nextTitle = if (!isBeforeSunrise && !isAfterSunset) "日の入り" else "日の出"
    val nextTime = if (!isBeforeSunrise && !isAfterSunset) formatClockTime(sunsetIso, "17:00") else formatClockTime(sunriseIso, "06:30")
    val dayProgress = if (sunsetMin > sunriseMin) {
        ((currentMinutes - sunriseMin).toFloat() / (sunsetMin - sunriseMin).toFloat()).coerceIn(0f, 1f)
    } else 0.5f

    WeatherGlassCard(palette = palette, modifier = modifier.height(178.dp)) {
        Column(
            modifier = Modifier.fillMaxSize().padding(horizontal = 18.dp, vertical = 18.dp),
            verticalArrangement = Arrangement.SpaceBetween,
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(
                    nextTitle,
                    style = MaterialTheme.typography.labelLarge.copy(fontSize = 14.sp),
                    color = Color.White.copy(alpha = 0.62f),
                )
                Text(
                    text = nextTime,
                    style = MaterialTheme.typography.headlineMedium.copy(
                        fontSize = 28.sp,
                        fontWeight = FontWeight.Medium,
                        fontFeatureSettings = "tnum",
                    ),
                    color = Color.White,
                )
            }
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                val curvePath = remember { Path() }
                val passedPath = remember { Path() }
                Canvas(modifier = Modifier.fillMaxWidth().height(48.dp)) {
                    val horizonY = size.height * 0.80f
                    drawLine(
                        color = Color.White.copy(alpha = 0.28f),
                        start = Offset(0f, horizonY),
                        end = Offset(size.width, horizonY),
                        strokeWidth = 1.1.dp.toPx().coerceAtLeast(2.0f),
                        cap = StrokeCap.Round,
                    )
                    curvePath.reset()
                    val steps = 44
                    for (i in 0..steps) {
                        val u = i.toFloat() / steps
                        val x = size.width * u
                        val y = horizonY - sin(u * PI).toFloat() * (size.height * 0.64f)
                        if (i == 0) curvePath.moveTo(x, y) else curvePath.lineTo(x, y)
                    }
                    // 太陽軌道のソフトグラデーション（skiagl で欠けないよう StrokeJoin.Round＋十分な線幅）
                    drawPath(
                        path = curvePath,
                        brush = Brush.horizontalGradient(
                            0f to Color.White.copy(alpha = 0.16f),
                            0.5f to Color.White.copy(alpha = 0.38f),
                            1f to Color.White.copy(alpha = 0.16f),
                        ),
                        style = Stroke(width = 2.6.dp.toPx().coerceAtLeast(3.0f), cap = StrokeCap.Round, join = StrokeJoin.Round),
                    )

                    if (!isBeforeSunrise && !isAfterSunset) {
                        passedPath.reset()
                        val endStep = (steps * dayProgress).toInt().coerceAtLeast(1)
                        for (i in 0..endStep) {
                            val u = i.toFloat() / steps
                            val x = size.width * u
                            val y = horizonY - sin(u * PI).toFloat() * (size.height * 0.64f)
                            if (i == 0) passedPath.moveTo(x, y) else passedPath.lineTo(x, y)
                        }
                        drawPath(
                            passedPath,
                            Color(0xFFFFD670),
                            style = Stroke(2.8.dp.toPx().coerceAtLeast(3.2f), cap = StrokeCap.Round, join = StrokeJoin.Round),
                        )
                        val dotX = size.width * dayProgress
                        val dotY = horizonY - sin(dayProgress * PI).toFloat() * (size.height * 0.64f)
                        drawCircle(Color(0xFFFFD670).copy(alpha = 0.38f), radius = 8.dp.toPx(), center = Offset(dotX, dotY))
                        drawCircle(Color(0xFFFFF6C2), radius = 4.2.dp.toPx(), center = Offset(dotX, dotY))
                    } else {
                        val markerX = if (isBeforeSunrise) size.width * 0.05f else size.width * 0.95f
                        drawCircle(Color.White.copy(alpha = 0.18f), radius = 6.dp.toPx(), center = Offset(markerX, horizonY))
                        drawCircle(Color.White.copy(alpha = 0.68f), radius = 4.dp.toPx(), center = Offset(markerX, horizonY), style = Stroke(1.8.dp.toPx()))
                    }
                }
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        HorizonSunGlyph(rising = true, color = Color.White.copy(alpha = 0.72f), modifier = Modifier.size(14.dp))
                        Text(
                            text = formatClockTime(sunriseIso, "--:--"),
                            style = MaterialTheme.typography.labelSmall.copy(fontSize = 11.5.sp, fontFeatureSettings = "tnum"),
                            color = Color.White.copy(alpha = 0.72f),
                        )
                    }
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        HorizonSunGlyph(rising = false, color = Color.White.copy(alpha = 0.72f), modifier = Modifier.size(14.dp))
                        Text(
                            text = formatClockTime(sunsetIso, "--:--"),
                            style = MaterialTheme.typography.labelSmall.copy(fontSize = 11.5.sp, fontFeatureSettings = "tnum"),
                            color = Color.White.copy(alpha = 0.72f),
                        )
                    }
                }
            }
        }
    }
}

/** 地平線上の太陽＋上下矢印ミニアイコン（日の出／日の入り用、skiagl 安定幅）。 */
@Composable
private fun HorizonSunGlyph(rising: Boolean, color: Color, modifier: Modifier = Modifier) {
    Canvas(modifier) {
        val w = size.width
        val h = size.height
        val hy = h * 0.74f
        val s = (size.minDimension * 0.11f).coerceAtLeast(2.2f)
        drawLine(color, Offset(w * 0.08f, hy), Offset(w * 0.92f, hy), s, StrokeCap.Round)
        drawArc(
            color = color,
            startAngle = 180f,
            sweepAngle = 180f,
            useCenter = true,
            topLeft = Offset(w * 0.28f, hy - h * 0.22f),
            size = Size(w * 0.44f, h * 0.44f),
        )
        // 上向き／下向き矢印
        val ax = w * 0.50f
        if (rising) {
            drawLine(color, Offset(ax, h * 0.16f), Offset(ax, h * 0.44f), s, StrokeCap.Round)
            drawLine(color, Offset(ax - w * 0.13f, h * 0.28f), Offset(ax, h * 0.14f), s, StrokeCap.Round)
            drawLine(color, Offset(ax + w * 0.13f, h * 0.28f), Offset(ax, h * 0.14f), s, StrokeCap.Round)
        } else {
            drawLine(color, Offset(ax, h * 0.14f), Offset(ax, h * 0.42f), s, StrokeCap.Round)
            drawLine(color, Offset(ax - w * 0.13f, h * 0.30f), Offset(ax, h * 0.44f), s, StrokeCap.Round)
            drawLine(color, Offset(ax + w * 0.13f, h * 0.30f), Offset(ax, h * 0.44f), s, StrokeCap.Round)
        }
    }
}

@Composable
private fun PressureGaugeCard(
    pressureHpa: Double,
    palette: WeatherSkyPalette,
    modifier: Modifier = Modifier,
) {
    // 標準レンジ 980..1040 hPa へ正規化
    val fraction = ((pressureHpa - 980.0) / 60.0).toFloat().coerceIn(0f, 1f)
    WeatherGlassCard(palette = palette, modifier = modifier.height(178.dp)) {
        Column(
            modifier = Modifier.fillMaxSize().padding(horizontal = 16.dp, vertical = 14.dp),
            verticalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(
                text = "気圧",
                style = MaterialTheme.typography.labelLarge.copy(fontSize = 14.sp),
                color = Color.White.copy(alpha = 0.62f),
            )
            Box(modifier = Modifier.fillMaxWidth().weight(1f), contentAlignment = Alignment.Center) {
                Canvas(modifier = Modifier.size(128.dp)) {
                    val center = Offset(size.width / 2f, size.height * 0.56f)
                    val outerR = size.minDimension * 0.46f
                    val innerR = outerR * 0.80f
                    val tickCount = 64
                    val startDeg = 138f
                    val sweepDeg = 264f
                    val pointerDeg = startDeg + sweepDeg * fraction
                    val pointerRad = Math.toRadians(pointerDeg.toDouble())
                    val midR = (innerR + outerR) * 0.5f
                    val arcTopLeft = Offset(center.x - outerR, center.y - outerR)
                    val arcSize = Size(outerR * 2f, outerR * 2f)

                    // 針位置を中心に目盛りの背後を照らす柔らかな放射状ブルーム
                    val glowCenter = Offset(
                        center.x + cos(pointerRad).toFloat() * outerR,
                        center.y + sin(pointerRad).toFloat() * outerR,
                    )
                    drawCircle(
                        brush = Brush.radialGradient(
                            0.0f to Color.White.copy(alpha = 0.42f),
                            0.38f to Color(0xFFDCEBFF).copy(alpha = 0.16f),
                            1.0f to Color.Transparent,
                            center = glowCenter,
                            radius = outerR * 0.58f,
                        ),
                        radius = outerR * 0.58f,
                        center = glowCenter,
                    )

                    // 外縁をなぞる控えめなベース弧と、針周辺に集中する白発光弧
                    drawArc(
                        color = Color.White.copy(alpha = 0.08f),
                        startAngle = startDeg,
                        sweepAngle = sweepDeg,
                        useCenter = false,
                        topLeft = arcTopLeft,
                        size = arcSize,
                        style = Stroke(width = 1.6.dp.toPx(), cap = StrokeCap.Round),
                    )
                    val glowSpan = 44f
                    val gStart = (pointerDeg - glowSpan * 0.5f).coerceAtLeast(startDeg)
                    val gEnd = (pointerDeg + glowSpan * 0.5f).coerceAtMost(startDeg + sweepDeg)
                    drawArc(
                        color = Color.White.copy(alpha = 0.24f),
                        startAngle = gStart,
                        sweepAngle = (gEnd - gStart).coerceAtLeast(0f),
                        useCenter = false,
                        topLeft = arcTopLeft,
                        size = arcSize,
                        style = Stroke(width = 6.dp.toPx(), cap = StrokeCap.Round),
                    )
                    val coreSpan = 22f
                    val cStart = (pointerDeg - coreSpan * 0.5f).coerceAtLeast(startDeg)
                    val cEnd = (pointerDeg + coreSpan * 0.5f).coerceAtMost(startDeg + sweepDeg)
                    drawArc(
                        color = Color.White.copy(alpha = 0.72f),
                        startAngle = cStart,
                        sweepAngle = (cEnd - cStart).coerceAtLeast(0f),
                        useCenter = false,
                        topLeft = arcTopLeft,
                        size = arcSize,
                        style = Stroke(width = 2.2.dp.toPx(), cap = StrokeCap.Round),
                    )

                    // 64 本の極細目盛り（針の周囲ほど明るくグラデーション発光）
                    for (i in 0..tickCount) {
                        val u = i.toFloat() / tickCount
                        val rad = Math.toRadians((startDeg + sweepDeg * u).toDouble())
                        val dist = kotlin.math.abs(u - fraction)
                        val isPointer = dist < (0.55f / tickCount)
                        val proximity = (1f - dist / 0.14f).coerceIn(0f, 1f)
                        val r0 = if (isPointer) innerR - 3.dp.toPx() else innerR
                        val r1 = if (isPointer) outerR + 3.dp.toPx() else outerR
                        val p0 = Offset(center.x + cos(rad).toFloat() * r0, center.y + sin(rad).toFloat() * r0)
                        val p1 = Offset(center.x + cos(rad).toFloat() * r1, center.y + sin(rad).toFloat() * r1)
                        if (isPointer) {
                            drawLine(Color.White.copy(alpha = 0.26f), p0, p1, 16f, StrokeCap.Round)
                            drawLine(Color.White.copy(alpha = 0.54f), p0, p1, 8.5f, StrokeCap.Round)
                            drawLine(Color.White, p0, p1, 4.4f, StrokeCap.Round)
                            val tipCenter = Offset(
                                center.x + cos(rad).toFloat() * midR,
                                center.y + sin(rad).toFloat() * midR,
                            )
                            drawCircle(
                                brush = Brush.radialGradient(
                                    0f to Color.White.copy(alpha = 0.52f),
                                    1f to Color.Transparent,
                                    center = tipCenter,
                                    radius = 12.dp.toPx(),
                                ),
                                radius = 12.dp.toPx(),
                                center = tipCenter,
                            )
                        } else {
                            val baseAlpha = if (u <= fraction) 0.34f else 0.18f
                            val litAlpha = (baseAlpha + proximity * proximity * 0.44f).coerceAtMost(0.84f)
                            drawLine(
                                color = Color.White.copy(alpha = litAlpha),
                                start = p0,
                                end = p1,
                                strokeWidth = 2.2f + proximity * 0.9f,
                                cap = StrokeCap.Round,
                            )
                        }
                    }
                }
                Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.padding(top = 6.dp)) {
                    Text(
                        text = if (pressureHpa >= 1013.0) "↑" else "↓",
                        fontSize = 15.sp,
                        fontWeight = FontWeight.Medium,
                        color = Color.White.copy(alpha = 0.78f),
                    )
                    Text(
                        text = "${pressureHpa.roundToInt()}",
                        style = MaterialTheme.typography.titleLarge.copy(
                            fontSize = 23.sp,
                            fontWeight = FontWeight.Medium,
                            fontFeatureSettings = "tnum",
                        ),
                        color = Color.White,
                    )
                    Text("hPa", fontSize = 10.5.sp, color = Color.White.copy(alpha = 0.64f))
                }
                Row(
                    modifier = Modifier.fillMaxWidth().align(Alignment.BottomCenter).padding(horizontal = 24.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text("低", fontSize = 11.5.sp, color = Color.White.copy(alpha = 0.60f))
                    Text("高", fontSize = 11.5.sp, color = Color.White.copy(alpha = 0.60f))
                }
            }
        }
    }
}

/** 全幅のリッチ空気質カード（タップで詳細シートを表示）。 */
@Composable
private fun AirQualityFeatureCard(
    aqi: AirQualitySnapshot,
    palette: WeatherSkyPalette,
    onClick: () -> Unit,
) {
    val fraction = (aqi.usAqi / 300f).coerceIn(0f, 1f)
    WeatherGlassCard(palette = palette, radius = 26.dp) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clickable(onClick = onClick)
                .padding(horizontal = 18.dp, vertical = 16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            MetricHeaderLabel(
                icon = { DotGridGlyph(color = Color.White.copy(alpha = 0.72f), modifier = Modifier.size(14.dp)) },
                text = "空気質",
            )
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    text = "${aqi.usAqi}",
                    style = MaterialTheme.typography.displaySmall.copy(
                        fontSize = 38.sp,
                        fontWeight = FontWeight.Normal,
                        fontFeatureSettings = "tnum",
                    ),
                    color = Color.White,
                )
                Text(
                    text = aqi.label,
                    style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold),
                    color = Color.White.copy(alpha = 0.92f),
                )
            }
            SpectrumProgressBar(
                fraction = fraction,
                colors = listOf(
                    Color(0xFF4ADE80),
                    Color(0xFFFACC15),
                    Color(0xFFFB923C),
                    Color(0xFFEF4444),
                    Color(0xFFA855F7),
                    Color(0xFF7F1D1D),
                ),
            )
            Text(
                text = "PM2.5 ${"%.1f".format(aqi.pm25)} µg/m³ · PM10 ${"%.0f".format(aqi.pm10)} µg/m³",
                style = MaterialTheme.typography.bodySmall.copy(fontFeatureSettings = "tnum"),
                color = Color.White.copy(alpha = 0.78f),
                maxLines = 1,
            )
        }
    }
}

/** 降水カード（今日／明日の予想降水量 mm）。 */
@Composable
private fun PrecipitationMetricCard(
    todayMm: Double,
    tomorrowMm: Double,
    palette: WeatherSkyPalette,
    modifier: Modifier = Modifier,
) {
    WeatherGlassCard(palette = palette, modifier = modifier.height(176.dp)) {
        Column(
            modifier = Modifier.fillMaxSize().padding(horizontal = 18.dp, vertical = 16.dp),
            verticalArrangement = Arrangement.SpaceBetween,
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                MetricHeaderLabel(
                    icon = { DropletGlyph(color = Color.White.copy(alpha = 0.68f), modifier = Modifier.size(14.dp)) },
                    text = "降水",
                )
                Text(
                    text = "${formatPrecipitationMm(todayMm)} mm",
                    style = MaterialTheme.typography.headlineLarge.copy(
                        fontSize = 32.sp,
                        fontWeight = FontWeight.Normal,
                        fontFeatureSettings = "tnum",
                    ),
                    color = Color.White,
                    maxLines = 1,
                )
                Text(
                    text = "今日",
                    style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                    color = Color.White.copy(alpha = 0.90f),
                )
            }
            Text(
                text = "明日、${formatPrecipitationMm(tomorrowMm)} mm の予想。",
                style = MaterialTheme.typography.bodySmall.copy(fontFeatureSettings = "tnum"),
                color = Color.White.copy(alpha = 0.78f),
                maxLines = 2,
            )
        }
    }
}

/** 視程カード（km＋視界状態）。 */
@Composable
private fun VisibilityMetricCard(
    visibilityKm: Double?,
    palette: WeatherSkyPalette,
    modifier: Modifier = Modifier,
) {
    WeatherGlassCard(palette = palette, modifier = modifier.height(176.dp)) {
        Column(
            modifier = Modifier.fillMaxSize().padding(horizontal = 18.dp, vertical = 16.dp),
            verticalArrangement = Arrangement.SpaceBetween,
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                MetricHeaderLabel(
                    icon = { EyeGlyph(color = Color.White.copy(alpha = 0.68f), modifier = Modifier.size(15.dp)) },
                    text = "視程",
                )
                Text(
                    text = if (visibilityKm != null) "${visibilityKm.roundToInt()} km" else "-- km",
                    style = MaterialTheme.typography.headlineLarge.copy(
                        fontSize = 32.sp,
                        fontWeight = FontWeight.Normal,
                        fontFeatureSettings = "tnum",
                    ),
                    color = Color.White,
                    maxLines = 1,
                )
            }
            Text(
                text = if (visibilityKm != null) visibilityStatusLabel(visibilityKm) else "取得待ち",
                style = MaterialTheme.typography.bodySmall,
                color = Color.White.copy(alpha = 0.78f),
                maxLines = 2,
            )
        }
    }
}

/** 平均気温差カード（今日最高気温 − 7日間平均最高気温）。 */
@Composable
private fun AverageTempCard(
    daily: List<DailyForecastItem>,
    palette: WeatherSkyPalette,
    modifier: Modifier = Modifier,
) {
    val todayMax = daily.firstOrNull()?.maxTempC ?: 0.0
    val avgMax = if (daily.isNotEmpty()) daily.map { it.maxTempC }.average() else todayMax
    val diff = (todayMax - avgMax).roundToInt()
    val diffLabel = if (diff > 0) "+$diff°C" else "$diff°C"
    val relation = when {
        diff > 0 -> "平均最高気温より高い"
        diff < 0 -> "平均最高気温より低い"
        else -> "平均最高気温と同等"
    }
    WeatherGlassCard(palette = palette, modifier = modifier.height(198.dp)) {
        Column(
            modifier = Modifier.fillMaxSize().padding(horizontal = 18.dp, vertical = 16.dp),
            verticalArrangement = Arrangement.SpaceBetween,
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                MetricHeaderLabel(
                    icon = { TrendGlyph(color = Color.White.copy(alpha = 0.68f), modifier = Modifier.size(14.dp)) },
                    text = "平均",
                )
                Text(
                    text = diffLabel,
                    style = MaterialTheme.typography.headlineLarge.copy(
                        fontSize = 34.sp,
                        fontWeight = FontWeight.Normal,
                        fontFeatureSettings = "tnum",
                    ),
                    color = Color.White,
                    maxLines = 1,
                )
                Text(
                    text = relation,
                    style = MaterialTheme.typography.bodySmall.copy(fontWeight = FontWeight.Medium),
                    color = Color.White.copy(alpha = 0.88f),
                    maxLines = 2,
                )
            }
            Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Text("今日", style = MaterialTheme.typography.bodySmall, color = Color.White.copy(alpha = 0.68f))
                    Text(
                        "最高: ${todayMax.roundToInt()}°",
                        style = MaterialTheme.typography.bodySmall.copy(fontWeight = FontWeight.Medium, fontFeatureSettings = "tnum"),
                        color = Color.White.copy(alpha = 0.90f),
                    )
                }
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Text("平均", style = MaterialTheme.typography.bodySmall, color = Color.White.copy(alpha = 0.68f))
                    Text(
                        "最高: ${avgMax.roundToInt()}°",
                        style = MaterialTheme.typography.bodySmall.copy(fontWeight = FontWeight.Medium, fontFeatureSettings = "tnum"),
                        color = Color.White.copy(alpha = 0.90f),
                    )
                }
            }
        }
    }
}

/**
 * 一番下〜途中から先頭へスクロールして戻ってきた直後の「1回目の引き下げ」では
 * プル更新（リログ）が発火しないようにするためのネストスクロール・ガード。
 * 1) スクロールで先頭に戻ったジェスチャー（慣性含む）の余剰移動を完全に吸収
 * 2) 先頭へ戻った後の 1 回目の引き下げ操作も吸収（スピナーを出さない）
 * 3) 指を離した後の 2 回目の引き下げからプル更新を有効化
 */
private class TopPullRefreshGuard(
    private val isAtTop: () -> Boolean,
) {
    private var suppressFirstPullAtTop = false
    private var startedAtTop = true
    private var scrolledInCurrentGesture = false
    private var blockedPullInCurrentGesture = false

    fun onScrollPositionChanged() {
        if (!isAtTop()) {
            // 先頭から少しでも離れたら、次に戻ったときの 1 回目引き下げを抑止対象にする。
            suppressFirstPullAtTop = true
        }
    }

    fun onTouchStart() {
        startedAtTop = isAtTop()
        scrolledInCurrentGesture = false
        blockedPullInCurrentGesture = false
        if (!startedAtTop) {
            suppressFirstPullAtTop = true
        }
    }

    fun onTouchEnd() {
        if (scrolledInCurrentGesture || !startedAtTop) {
            // スクロールで先頭へ戻った直後は、次の引き下げ（1回目）を抑止する。
            if (isAtTop()) {
                suppressFirstPullAtTop = true
            }
        } else if (blockedPullInCurrentGesture && isAtTop()) {
            // 先頭到達後の 1 回目の引き下げが終わったので、2 回目からリログを許可する。
            suppressFirstPullAtTop = false
        }
        scrolledInCurrentGesture = false
        blockedPullInCurrentGesture = false
    }

    fun isRefreshBlocked(): Boolean =
        suppressFirstPullAtTop || scrolledInCurrentGesture || !startedAtTop || !isAtTop()

    val nestedScrollConnection = object : NestedScrollConnection {
        override fun onPostScroll(
            consumed: Offset,
            available: Offset,
            source: NestedScrollSource,
        ): Offset {
            if (consumed.y > 0.5f && source == NestedScrollSource.UserInput) {
                scrolledInCurrentGesture = true
                suppressFirstPullAtTop = true
            }
            if (available.y <= 0f) return Offset.Zero

            // 慣性スクロールの余剰分は常に吸収し、意図しない誤リログを防ぐ。
            if (source == NestedScrollSource.SideEffect) {
                return Offset(0f, available.y)
            }
            if (!startedAtTop || scrolledInCurrentGesture || suppressFirstPullAtTop) {
                if (!scrolledInCurrentGesture && startedAtTop) {
                    blockedPullInCurrentGesture = true
                }
                return Offset(0f, available.y)
            }
            return Offset.Zero
        }
    }
}

/** 実写満月アルベド＋物理ベース陰影の球面月面と伝統月相名を表示する月相カード。 */
@Composable
private fun MoonPhaseCard(
    info: MoonPhaseInfo,
    palette: WeatherSkyPalette,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    // 0.25 日単位で実写満月ベースの 420px 球面月面テクスチャをキャッシュし、不要な再生成を防ぐ。
    val ageBucket = (info.ageDays * 4.0).roundToInt() / 4.0
    val moonBitmap = remember(ageBucket, context) {
        buildMoonPhaseBitmap(ageDays = ageBucket, size = 420, showEarthshine = true, context = context)
    }
    WeatherGlassCard(palette = palette, modifier = modifier.height(198.dp)) {
        Column(
            modifier = Modifier.fillMaxSize().padding(horizontal = 16.dp, vertical = 14.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.SpaceBetween,
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                MoonMiniGlyph(ageDays = info.ageDays, color = Color.White.copy(alpha = 0.92f), modifier = Modifier.size(15.dp))
                Text(
                    text = info.phaseLabel,
                    style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                    color = Color.White,
                    maxLines = 1,
                )
            }
            Image(
                bitmap = moonBitmap.asImageBitmap(),
                contentDescription = info.phaseLabel,
                modifier = Modifier.size(126.dp),
            )
            Text(
                text = info.nextEventLabel,
                style = MaterialTheme.typography.bodySmall.copy(fontFeatureSettings = "tnum"),
                color = Color.White.copy(alpha = 0.86f),
                maxLines = 1,
            )
        }
    }
}

/** カード左上の統一アイコン＋ラベル見出し。 */
@Composable
private fun MetricHeaderLabel(
    icon: @Composable () -> Unit,
    text: String,
) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        icon()
        Text(
            text = text,
            style = MaterialTheme.typography.labelLarge.copy(fontSize = 13.5.sp),
            color = Color.White.copy(alpha = 0.66f),
            maxLines = 1,
        )
    }
}

private fun formatPrecipitationMm(value: Double): String =
    if (value < 0.05) "0"
    else if (kotlin.math.abs(value - value.roundToInt()) < 0.05) "${value.roundToInt()}"
    else "%.1f".format(value)

@Composable
private fun SunSmallGlyph(color: Color, modifier: Modifier = Modifier) {
    Canvas(modifier) {
        val c = Offset(size.width / 2f, size.height / 2f)
        val r = size.minDimension * 0.24f
        drawCircle(color, radius = r, center = c)
        val s = (size.minDimension * 0.09f).coerceAtLeast(1.1f)
        for (i in 0 until 8) {
            val rad = i * (PI / 4.0)
            drawLine(
                color,
                Offset(c.x + cos(rad).toFloat() * r * 1.45f, c.y + sin(rad).toFloat() * r * 1.45f),
                Offset(c.x + cos(rad).toFloat() * r * 1.95f, c.y + sin(rad).toFloat() * r * 1.95f),
                s,
                StrokeCap.Round,
            )
        }
    }
}

@Composable
private fun HumidityWaveGlyph(color: Color, modifier: Modifier = Modifier) {
    Canvas(modifier) {
        val w = size.width
        val h = size.height
        val s = (size.minDimension * 0.10f).coerceAtLeast(1.1f)
        for (row in listOf(0.32f, 0.56f, 0.80f)) {
            val p = Path().apply {
                moveTo(w * 0.08f, h * row)
                cubicTo(w * 0.30f, h * (row - 0.14f), w * 0.55f, h * (row + 0.14f), w * 0.88f, h * (row - 0.06f))
            }
            drawPath(p, color, style = Stroke(s, cap = StrokeCap.Round))
        }
    }
}

@Composable
private fun DotGridGlyph(color: Color, modifier: Modifier = Modifier) {
    Canvas(modifier) {
        val c = Offset(size.width / 2f, size.height / 2f)
        val r = size.minDimension * 0.075f
        drawCircle(color, radius = r, center = c)
        for (i in 0 until 6) {
            val a = i * (PI / 3.0)
            drawCircle(color, radius = r * 0.85f, center = Offset(c.x + cos(a).toFloat() * size.minDimension * 0.24f, c.y + sin(a).toFloat() * size.minDimension * 0.24f))
        }
        for (i in 0 until 10) {
            val a = i * (2.0 * PI / 10.0)
            drawCircle(color.copy(alpha = 0.72f), radius = r * 0.65f, center = Offset(c.x + cos(a).toFloat() * size.minDimension * 0.42f, c.y + sin(a).toFloat() * size.minDimension * 0.42f))
        }
    }
}

@Composable
private fun DropletGlyph(color: Color, modifier: Modifier = Modifier) {
    Canvas(modifier) {
        val w = size.width
        val h = size.height
        val path = Path().apply {
            moveTo(w * 0.5f, h * 0.08f)
            cubicTo(w * 0.84f, h * 0.48f, w * 0.90f, h * 0.92f, w * 0.5f, h * 0.92f)
            cubicTo(w * 0.10f, h * 0.92f, w * 0.16f, h * 0.48f, w * 0.5f, h * 0.08f)
            close()
        }
        drawPath(path, color)
    }
}

@Composable
private fun EyeGlyph(color: Color, modifier: Modifier = Modifier) {
    Canvas(modifier) {
        val w = size.width
        val h = size.height
        val path = Path().apply {
            moveTo(w * 0.06f, h * 0.5f)
            cubicTo(w * 0.28f, h * 0.16f, w * 0.72f, h * 0.16f, w * 0.94f, h * 0.5f)
            cubicTo(w * 0.72f, h * 0.84f, w * 0.28f, h * 0.84f, w * 0.06f, h * 0.5f)
            close()
        }
        drawPath(path, color)
        drawCircle(Color(0xFF141B2E), radius = size.minDimension * 0.16f, center = Offset(w / 2f, h / 2f))
    }
}

@Composable
private fun TrendGlyph(color: Color, modifier: Modifier = Modifier) {
    Canvas(modifier) {
        val w = size.width
        val h = size.height
        val s = (size.minDimension * 0.12f).coerceAtLeast(2.2f)
        drawLine(color.copy(alpha = 0.72f), Offset(w * 0.10f, h * 0.16f), Offset(w * 0.10f, h * 0.86f), s, StrokeCap.Round)
        drawLine(color.copy(alpha = 0.72f), Offset(w * 0.10f, h * 0.86f), Offset(w * 0.92f, h * 0.86f), s, StrokeCap.Round)
        // 個別の線分で描き、極小 Canvas 上での Stroke Path 欠落を防止する。
        val p0 = Offset(w * 0.22f, h * 0.70f)
        val p1 = Offset(w * 0.44f, h * 0.46f)
        val p2 = Offset(w * 0.62f, h * 0.58f)
        val p3 = Offset(w * 0.88f, h * 0.26f)
        val lineW = s * 1.12f
        drawLine(color, p0, p1, lineW, StrokeCap.Round)
        drawLine(color, p1, p2, lineW, StrokeCap.Round)
        drawLine(color, p2, p3, lineW, StrokeCap.Round)
    }
}

@Composable
private fun MoonMiniGlyph(ageDays: Double, color: Color, modifier: Modifier = Modifier) {
    Canvas(modifier) {
        val c = Offset(size.width / 2f, size.height / 2f)
        val r = size.minDimension * 0.44f
        drawCircle(color.copy(alpha = 0.28f), radius = r, center = c)
        drawCircle(color, radius = r, center = c, style = Stroke(1.3.dp.toPx()))
        val litFraction = ((1.0 - cos((ageDays / 29.530588853) * 2.0 * PI)) * 0.5).toFloat().coerceIn(0f, 1f)
        val start = if (ageDays <= 14.765) -90f else 90f
        drawArc(
            color = color,
            startAngle = start,
            sweepAngle = 180f * (litFraction * 2f).coerceIn(0.1f, 1f),
            useCenter = true,
            topLeft = Offset(c.x - r, c.y - r),
            size = Size(r * 2f, r * 2f),
        )
    }
}

@Composable
private fun WeatherLoadingPlaceholder(palette: WeatherSkyPalette) {
    Column(
        modifier = Modifier.fillMaxWidth().padding(top = 24.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Box(
            Modifier.size(width = 160.dp, height = 104.dp).clip(RoundedCornerShape(24.dp))
                .background(palette.cardSurface),
        )
        Box(
            Modifier.fillMaxWidth().height(210.dp).clip(RoundedCornerShape(24.dp))
                .background(palette.cardSurface),
        )
        Box(
            Modifier.fillMaxWidth().height(160.dp).clip(RoundedCornerShape(24.dp))
                .background(palette.cardSurface),
        )
    }
}

@Composable
private fun DailyForecastDetailSheet(items: List<DailyForecastItem>) {
    val weekItems = remember(items) { items.take(7) }
    val weekMin = remember(weekItems) { weekItems.minOfOrNull { it.minTempC } ?: 0.0 }
    val weekMax = remember(weekItems) { weekItems.maxOfOrNull { it.maxTempC } ?: 1.0 }
    val span = (weekMax - weekMin).coerceAtLeast(1.0)
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState())
            .navigationBarsPadding()
            .padding(horizontal = 20.dp)
            .padding(bottom = 24.dp),
        verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        Text(
            text = "7日間天気予報",
            style = MaterialTheme.typography.titleLarge,
            fontWeight = FontWeight.SemiBold,
            color = Color.White,
            modifier = Modifier.padding(bottom = 10.dp),
        )
        weekItems.forEachIndexed { index, item ->
            ForecastDayRow(
                item = item,
                isDayIcon = true,
                startFraction = ((item.minTempC - weekMin) / span).toFloat().coerceIn(0f, 1f),
                endFraction = ((item.maxTempC - weekMin) / span).toFloat().coerceIn(0f, 1f),
                showDateAndRain = true,
            )
            if (index < weekItems.lastIndex) {
                HorizontalDivider(color = Color.White.copy(alpha = 0.08f), thickness = 0.6.dp)
            }
        }
    }
}

@Composable
private fun AirQualityDetailSheet(aqi: AirQualitySnapshot, accent: Color) {
    Column(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp).padding(bottom = 32.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Row(verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(
                text = "AQI ${aqi.usAqi}",
                style = MaterialTheme.typography.headlineLarge.copy(
                    fontWeight = FontWeight.SemiBold,
                    fontFeatureSettings = "tnum",
                ),
                color = Color.White,
            )
            Text(
                text = aqi.label,
                style = MaterialTheme.typography.titleMedium,
                color = accent,
                modifier = Modifier.padding(bottom = 6.dp),
            )
        }
        SpectrumProgressBar(
            fraction = (aqi.usAqi / 200f).coerceIn(0f, 1f),
            colors = listOf(Color(0xFF4ADE80), Color(0xFFFACC15), Color(0xFFFB923C), Color(0xFFEF4444)),
        )
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            AqiValueTile("PM2.5", "%.1f".format(aqi.pm25), "µg/m³", Modifier.weight(1f))
            AqiValueTile("PM10", "%.1f".format(aqi.pm10), "µg/m³", Modifier.weight(1f))
        }
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            AqiValueTile("O₃", "%.0f".format(aqi.ozone), "µg/m³", Modifier.weight(1f))
            AqiValueTile("NO₂", "%.0f".format(aqi.nitrogenDioxide), "µg/m³", Modifier.weight(1f))
        }
    }
}

@Composable
private fun AqiValueTile(label: String, value: String, unit: String, modifier: Modifier = Modifier) {
    Column(
        modifier = modifier
            .clip(RoundedCornerShape(16.dp))
            .background(Color.White.copy(alpha = 0.08f))
            .padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Text(label, style = MaterialTheme.typography.labelMedium, color = Color.White.copy(alpha = 0.65f))
        Row(verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(value, style = MaterialTheme.typography.titleLarge.copy(fontFeatureSettings = "tnum"), color = Color.White)
            Text(unit, fontSize = 11.sp, color = Color.White.copy(alpha = 0.58f), modifier = Modifier.padding(bottom = 2.dp))
        }
    }
}

@Composable
private fun WeatherCityPickerSheet(
    repository: WeatherRepository,
    selectedCity: WeatherCity,
    accent: Color,
    onSelect: (WeatherCity) -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var query by remember { mutableStateOf("") }
    var results by remember { mutableStateOf(WeatherPresetCities) }
    var searching by remember { mutableStateOf(false) }
    var searchError by remember { mutableStateOf<String?>(null) }
    var locating by remember { mutableStateOf(false) }

    fun applyCurrentLocation() {
        val hasPerm = androidx.core.content.ContextCompat.checkSelfPermission(
            context,
            android.Manifest.permission.ACCESS_COARSE_LOCATION,
        ) == android.content.pm.PackageManager.PERMISSION_GRANTED
        if (!hasPerm) return
        locating = true
        searchError = null
        val manager = context.getSystemService(android.location.LocationManager::class.java)
        val location = runCatching {
            val providers = listOf(
                android.location.LocationManager.NETWORK_PROVIDER,
                android.location.LocationManager.GPS_PROVIDER,
                android.location.LocationManager.PASSIVE_PROVIDER,
            )
            providers.firstNotNullOfOrNull { provider ->
                @Suppress("MissingPermission")
                manager?.getLastKnownLocation(provider)
            }
        }.getOrNull()
        if (location == null) {
            locating = false
            searchError = "現在地を取得できませんでした"
            return
        }
        scope.launch {
            val city = repository.resolveCityFromCoordinates(location.latitude, location.longitude)
            locating = false
            onSelect(city)
        }
    }

    val locationPermissionLauncher = androidx.activity.compose.rememberLauncherForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.RequestPermission(),
    ) { granted ->
        if (granted) applyCurrentLocation()
        else searchError = "位置情報の許可が必要です"
    }

    LaunchedEffect(query) {
        if (query.isBlank()) {
            results = WeatherPresetCities
            searchError = null
            searching = false
            return@LaunchedEffect
        }
        delay(280L)
        searching = true
        searchError = null
        repository.searchCities(query).fold(
            onSuccess = { results = it },
            onFailure = { searchError = "都市を検索できませんでした" },
        )
        searching = false
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 20.dp)
            .padding(bottom = 28.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text("都市", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold, color = Color.White)
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(14.dp))
                .background(Color.White.copy(alpha = 0.10f))
                .clickable(enabled = !locating) {
                    val granted = androidx.core.content.ContextCompat.checkSelfPermission(
                        context,
                        android.Manifest.permission.ACCESS_COARSE_LOCATION,
                    ) == android.content.pm.PackageManager.PERMISSION_GRANTED
                    if (granted) applyCurrentLocation()
                    else locationPermissionLauncher.launch(android.Manifest.permission.ACCESS_COARSE_LOCATION)
                }
                .padding(horizontal = 14.dp, vertical = 12.dp)
                .testTag("weather-use-current-location"),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            if (locating) {
                CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp, color = Color.White)
            } else {
                Box(Modifier.size(8.dp).clip(CircleShape).background(accent))
            }
            Text(
                text = if (locating) "現在地を確認中…" else "現在地を使う（日本は気象庁）",
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.Medium,
                color = Color.White,
            )
        }
        GlassInput(
            value = query,
            onValueChange = { query = it },
            placeholder = { Text("都市名を検索", color = Color.White.copy(alpha = 0.55f)) },
            singleLine = true,
            shape = RoundedCornerShape(16.dp),
            modifier = Modifier.fillMaxWidth().testTag("weather-city-search-input"),
        )
        if (searching) {
            Box(Modifier.fillMaxWidth().padding(vertical = 24.dp), contentAlignment = Alignment.Center) {
                CircularProgressIndicator(modifier = Modifier.size(22.dp), strokeWidth = 2.dp, color = Color.White)
            }
        } else if (searchError != null) {
            Text(searchError.orEmpty(), style = MaterialTheme.typography.bodyMedium, color = Color.White.copy(alpha = 0.7f), modifier = Modifier.padding(vertical = 12.dp))
        } else if (results.isEmpty()) {
            Text("該当する都市がありません", style = MaterialTheme.typography.bodyMedium, color = Color.White.copy(alpha = 0.7f), modifier = Modifier.padding(vertical = 12.dp))
        } else {
            LazyColumn(modifier = Modifier.fillMaxWidth().height(340.dp)) {
                items(results, key = { "${it.name}_${it.latitude}_${it.longitude}" }) { city ->
                    val isSelected = city.name == selectedCity.name &&
                        kotlin.math.abs(city.latitude - selectedCity.latitude) < 0.05 &&
                        kotlin.math.abs(city.longitude - selectedCity.longitude) < 0.05
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(12.dp))
                            .background(if (isSelected) Color.White.copy(alpha = 0.12f) else Color.Transparent)
                            .clickable { onSelect(city) }
                            .padding(horizontal = 12.dp, vertical = 14.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text(
                                text = city.name,
                                style = MaterialTheme.typography.bodyLarge.copy(
                                    fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Normal,
                                ),
                                color = Color.White,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            if (city.region.isNotEmpty()) {
                                Text(
                                    text = city.region,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = Color.White.copy(alpha = 0.62f),
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                        if (isSelected) {
                            Spacer(Modifier.width(8.dp))
                            Box(Modifier.size(8.dp).clip(CircleShape).background(accent))
                        }
                    }
                    HorizontalDivider(color = Color.White.copy(alpha = 0.08f), thickness = 0.6.dp)
                }
            }
        }
    }
}

@Composable
private fun PlusGlyph(color: Color, modifier: Modifier = Modifier) {
    Canvas(modifier) {
        val s = (size.minDimension * 0.11f).coerceAtLeast(1.5f)
        drawLine(color, Offset(size.width * 0.5f, size.height * 0.18f), Offset(size.width * 0.5f, size.height * 0.82f), s, StrokeCap.Round)
        drawLine(color, Offset(size.width * 0.18f, size.height * 0.5f), Offset(size.width * 0.82f, size.height * 0.5f), s, StrokeCap.Round)
    }
}

@Composable
private fun LeafGlyph(color: Color, modifier: Modifier = Modifier) {
    Canvas(modifier) {
        val w = size.width
        val h = size.height
        val path = Path().apply {
            moveTo(w * 0.18f, h * 0.84f)
            cubicTo(w * 0.12f, h * 0.30f, w * 0.45f, h * 0.12f, w * 0.88f, h * 0.16f)
            cubicTo(w * 0.84f, h * 0.62f, w * 0.58f, h * 0.86f, w * 0.18f, h * 0.84f)
            close()
        }
        drawPath(path, color)
        drawLine(Color.Black.copy(alpha = 0.25f), Offset(w * 0.20f, h * 0.82f), Offset(w * 0.66f, h * 0.36f), 1.3f, StrokeCap.Round)
    }
}

@Composable
private fun SmallCalendarGlyph(color: Color, modifier: Modifier = Modifier) {
    Canvas(modifier) {
        val s = (size.minDimension * 0.11f).coerceAtLeast(1.3f)
        drawCircle(color.copy(alpha = 0.22f), radius = size.minDimension * 0.48f, center = Offset(size.width / 2f, size.height / 2f))
        drawRoundRect(
            color = color,
            topLeft = Offset(size.width * 0.26f, size.height * 0.30f),
            size = Size(size.width * 0.48f, size.height * 0.44f),
            cornerRadius = CornerRadius(2.dp.toPx()),
            style = Stroke(s),
        )
        drawLine(color, Offset(size.width * 0.26f, size.height * 0.45f), Offset(size.width * 0.74f, size.height * 0.45f), s)
    }
}

@Composable
private fun TinyTriangleRight(color: Color, modifier: Modifier = Modifier) {
    Canvas(modifier) {
        val p = Path().apply {
            moveTo(size.width * 0.22f, size.height * 0.10f)
            lineTo(size.width * 0.84f, size.height * 0.50f)
            lineTo(size.width * 0.22f, size.height * 0.90f)
            close()
        }
        drawPath(p, color)
    }
}
