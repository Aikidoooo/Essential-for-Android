package jp.essential.app.feature.weather

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.layout.offset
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
import androidx.compose.foundation.layout.fillMaxHeight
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
import androidx.compose.ui.draw.drawWithContent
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
    var savedCities by remember { mutableStateOf(repository.loadSavedCities()) }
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

    LaunchedEffect(Unit) {
        // 基本的に現在地基準のときは、OS キャッシュ済み位置（GPS 不使用・低電力）から最新市区町村を自動同期する。
        if (!selectedCity.isCurrentLocation) return@LaunchedEffect
        val hasPerm = androidx.core.content.ContextCompat.checkSelfPermission(
            context,
            android.Manifest.permission.ACCESS_COARSE_LOCATION,
        ) == android.content.pm.PackageManager.PERMISSION_GRANTED
        if (!hasPerm) return@LaunchedEffect
        val manager = context.getSystemService(android.location.LocationManager::class.java)
        val cachedLocation = runCatching {
            listOf(
                android.location.LocationManager.PASSIVE_PROVIDER,
                android.location.LocationManager.NETWORK_PROVIDER,
            ).mapNotNull { provider ->
                @Suppress("MissingPermission")
                runCatching { manager?.getLastKnownLocation(provider) }.getOrNull()
            }.maxByOrNull { it.time }
        }.getOrNull() ?: return@LaunchedEffect
        val movedEnough = kotlin.math.hypot(
            cachedLocation.latitude - selectedCity.latitude,
            cachedLocation.longitude - selectedCity.longitude,
        ) > 0.02 || selectedCity.name == "現在地"
        if (movedEnough) {
            val resolved = repository.resolveCityFromCoordinates(cachedLocation.latitude, cachedLocation.longitude)
            selectedCity = resolved
            repository.saveSelectedCity(resolved)
        }
    }

    LaunchedEffect(selectedCity) {
        // 旧版で「現在地」という仮名で保存されていた場合は、座標から実際の地名へ自動復元する。
        if (selectedCity.isCurrentLocation && selectedCity.name == "現在地") {
            val resolved = repository.resolveCityFromCoordinates(selectedCity.latitude, selectedCity.longitude)
            if (resolved.name.isNotBlank() && resolved.name != "現在地") {
                selectedCity = resolved
                repository.saveSelectedCity(resolved)
                return@LaunchedEffect
            }
        }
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

    // 現在時刻（エポック）を常に最新に保ち、昼に取得したキャッシュを夕方に開いた直後でも
    // 1 フレーム目から現在の時間帯（夕方・夜など）と 1 時間予報の天候で描画する。
    var nowEpochMillis by remember { mutableStateOf(System.currentTimeMillis()) }
    val lifecycleOwner = androidx.lifecycle.compose.LocalLifecycleOwner.current
    androidx.compose.runtime.DisposableEffect(lifecycleOwner) {
        val observer = androidx.lifecycle.LifecycleEventObserver { _, event ->
            if (event == androidx.lifecycle.Lifecycle.Event.ON_RESUME) {
                nowEpochMillis = System.currentTimeMillis()
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }
    LaunchedEffect(Unit) {
        while (true) {
            delay(60_000L)
            nowEpochMillis = System.currentTimeMillis()
        }
    }

    // キャッシュ取得時の時刻ではなく「現在の現地時刻」と日の出・日の入りから背景の時間帯を判定する。
    val currentMinutes = remember(snapshot?.utcOffsetSeconds, nowEpochMillis) {
        resolveCurrentLocalMinutes(snapshot?.utcOffsetSeconds, nowEpochMillis)
    }
    val sunriseMinutes = remember(snapshot?.sunriseIso) { parseMinutesOfDay(snapshot?.sunriseIso.orEmpty()) }
    val sunsetMinutes = remember(snapshot?.sunsetIso) { parseMinutesOfDay(snapshot?.sunsetIso.orEmpty()) }
    val timeOfDay = remember(snapshot, currentMinutes, sunriseMinutes, sunsetMinutes, nowEpochMillis) {
        snapshot?.resolveSkyTimeOfDayNow(nowEpochMillis)
            ?: resolveSkyTimeOfDay(currentMinutes, sunriseMinutes, sunsetMinutes, currentMinutes in 360..1079)
    }
    val condition = remember(snapshot, nowEpochMillis) {
        snapshot?.resolvedCondition(nowEpochMillis) ?: WeatherCondition.Clear
    }
    val palette = remember(condition, timeOfDay) { resolveWeatherSkyPalette(condition, timeOfDay) }
    var forecastMode by remember { mutableStateOf(ForecastDisplayMode.Weather) }
    val listState = rememberLazyListState()
    val headerBackdropAlpha by remember {
        derivedStateOf {
            if (listState.firstVisibleItemIndex > 0) 1f
            else (listState.firstVisibleItemScrollOffset / 180f).coerceIn(0f, 1f)
        }
    }
    // ルート固定フルスクリーン背景へ現在の天候・時間帯・パレット・太陽／月軌道・月齢を一括同期する。
    LaunchedEffect(snapshot, selectedCity, nowEpochMillis) {
        WeatherBackdropState.syncFromSnapshot(
            snapshot = snapshot,
            city = selectedCity,
            nowEpochMillis = nowEpochMillis,
        )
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
                    // ヘッダー領域へ入るコンテンツを DstIn マスクで滑らかに透過させるためオフスクリーン合成する。
                    compositingStrategy = androidx.compose.ui.graphics.CompositingStrategy.Offscreen
                }
                .drawWithContent {
                    drawContent()
                    val fadeStart = (headerHeight - 6.dp).toPx().coerceAtLeast(0f)
                    val fadeEnd = (headerHeight + 18.dp).toPx().coerceAtLeast(fadeStart + 1f)
                    if (size.height > 0f) {
                        val s = (fadeStart / size.height).coerceIn(0f, 1f)
                        val e = (fadeEnd / size.height).coerceIn(s + 0.001f, 1f)
                        drawRect(
                            brush = Brush.verticalGradient(
                                0f to Color.Transparent,
                                s to Color.Transparent,
                                e to Color.Black,
                                1f to Color.Black,
                            ),
                            blendMode = androidx.compose.ui.graphics.BlendMode.DstIn,
                        )
                    }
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

                // 地域の警報・注意報カード（優先度順・複数発表時は横スワイプ＋下部ピルインジケーター）
                if (activeSnapshot.alerts.isNotEmpty()) {
                    item(key = "weather-alerts-card") {
                        ProgressiveWidget(1) {
                            WeatherAlertsCard(
                                alerts = activeSnapshot.alerts,
                                nowEpochMillis = nowEpochMillis,
                                palette = palette,
                            )
                        }
                    }
                }

                // 24時間予報カード（天気 / 降水 / 風 の 3 モード切替付き・7日間予報の上へ配置）
                if (activeSnapshot.hourly.isNotEmpty()) {
                    item(key = "weather-hourly-card") {
                        ProgressiveWidget(1) {
                            HourlyCurveForecastCard(
                                items = activeSnapshot.hourly,
                                mode = forecastMode,
                                onModeChange = { forecastMode = it },
                                palette = palette,
                            )
                        }
                    }
                }

                // 7日間予報カード（24時間予報の切替モードと完全同期）
                if (activeSnapshot.daily.isNotEmpty()) {
                    item(key = "weather-daily-card") {
                        ProgressiveWidget(2) {
                            SevenDayForecastCard(
                                items = activeSnapshot.daily,
                                mode = forecastMode,
                                currentTempC = activeSnapshot.currentTempC,
                                currentMinutesOfDay = currentMinutes,
                                palette = palette,
                                onOpenAll = { showDailySheet = true },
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

                // 月の満ち欠け（1×2 フルワイドカード・現在地の緯度経度と現地タイムゾーンに対応）
                item(key = "weather-metrics-row5") {
                    val moonPhase = remember(
                        selectedCity.latitude,
                        selectedCity.longitude,
                        activeSnapshot.utcOffsetSeconds,
                        activeSnapshot.fetchedAtMillis / 3_600_000L,
                        currentMinutes,
                    ) {
                        computeMoonPhaseInfo(
                            epochMillis = System.currentTimeMillis(),
                            nowMinutesOfDay = currentMinutes,
                            latitude = selectedCity.latitude,
                            longitude = selectedCity.longitude,
                            utcOffsetSeconds = activeSnapshot.utcOffsetSeconds,
                        )
                    }
                    MoonPhaseCard(
                        info = moonPhase,
                        palette = palette,
                        timeOfDay = timeOfDay,
                        modifier = Modifier.fillMaxWidth(),
                    )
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

        // 固定トップヘッダー（下にスクロールすると地名周りが空に溶け込む半透明ガラスへ滑らかに変化）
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
                savedCities = savedCities,
                accent = palette.accent,
                onSelect = { city ->
                    selectedCity = city
                    repository.saveSelectedCity(city)
                    if (!city.isCurrentLocation) {
                        savedCities = repository.addSavedCity(city)
                    }
                    showCitySheet = false
                },
                onRemoveSaved = { city ->
                    savedCities = repository.removeSavedCity(city)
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
                DailyForecastDetailSheet(
                    items = activeSnapshot.daily,
                    mode = forecastMode,
                    currentTempC = activeSnapshot.currentTempC,
                    currentMinutesOfDay = currentMinutes,
                )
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

/** 天気画面共通の薄い水色半透明ガラスカード（天候・時間帯でカード色を変えず晴れ時のデザインへ統一）。 */
@Composable
private fun WeatherGlassCard(
    palette: WeatherSkyPalette,
    modifier: Modifier = Modifier,
    radius: Dp = 26.dp,
    content: @Composable () -> Unit,
) {
    @Suppress("UNUSED_EXPRESSION") palette
    val shape = RoundedCornerShape(radius)
    val condition = LocalWeatherCondition.current
    // 晴れの薄い水色半透明ガラスデザインで全天候・全時間帯を統一する。
    val surfaceColor = remember { Color(0xFF2B4290).copy(alpha = 0.36f) }
    val rimBrush = remember {
        Brush.verticalGradient(
            0f to Color.White.copy(alpha = 0.24f),
            0.35f to Color.White.copy(alpha = 0.14f),
            1f to Color.White.copy(alpha = 0.06f),
        )
    }
    // 上端から薄く透ける白いガラス光沢（空の色が透けて見えるカード質感）。
    val sheenBrush = remember {
        Brush.verticalGradient(
            0f to Color.White.copy(alpha = 0.12f),
            0.55f to Color.White.copy(alpha = 0.03f),
            1f to Color.Transparent,
        )
    }
    Box(modifier = modifier.fillMaxWidth()) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .clip(shape)
                .background(surfaceColor, shape)
                .background(sheenBrush, shape)
                .border(0.85.dp, rimBrush, shape),
        ) {
            content()
            CardRainDropletsOverlay(
                condition = condition,
                modifier = Modifier.matchParentSize(),
            )
            CardSnowFrostOverlay(
                condition = condition,
                modifier = Modifier.matchParentSize(),
            )
        }
        CardRainSplashEdge(
            condition = condition,
            modifier = Modifier
                .fillMaxWidth()
                .height(4.dp)
                .align(Alignment.TopCenter),
        )
        CardSnowFrostEdge(
            condition = condition,
            modifier = Modifier
                .fillMaxWidth()
                .height(7.dp)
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
    val smoothAlpha by animateFloatAsState(
        targetValue = backdropAlpha.coerceIn(0f, 1f),
        animationSpec = tween(durationMillis = 160, easing = FastOutSlowInEasing),
        label = "weatherHeaderFrostedAlpha",
    )
    // スクロール時はステータスバー〜地名周りに空色ベースの柔らかな半透明ガラス帯を重ね、下端を滑らかに溶かす。
    Box(modifier = Modifier.fillMaxWidth()) {
        if (smoothAlpha > 0.01f) {
            val baseTone = remember(palette.top, palette.middle) {
                Color(
                    red = (palette.top.red * 0.55f + palette.middle.red * 0.45f).coerceIn(0f, 1f),
                    green = (palette.top.green * 0.55f + palette.middle.green * 0.45f).coerceIn(0f, 1f),
                    blue = (palette.top.blue * 0.55f + palette.middle.blue * 0.45f).coerceIn(0f, 1f),
                )
            }
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(topInset + 84.dp)
                    .background(
                        Brush.verticalGradient(
                            0.0f to baseTone.copy(alpha = 0.78f * smoothAlpha),
                            0.62f to baseTone.copy(alpha = 0.62f * smoothAlpha),
                            0.84f to baseTone.copy(alpha = 0.28f * smoothAlpha),
                            1.0f to Color.Transparent,
                        ),
                    )
                    .background(
                        Brush.verticalGradient(
                            0.0f to Color.White.copy(alpha = 0.10f * smoothAlpha),
                            0.58f to Color.White.copy(alpha = 0.05f * smoothAlpha),
                            1.0f to Color.Transparent,
                        ),
                    ),
            )
        }
        Box(
            modifier = Modifier
                .fillMaxWidth()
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
                    if (city.isCurrentLocation) {
                        CurrentLocationArrowGlyph(
                            color = Color.White.copy(alpha = 0.94f),
                            modifier = Modifier
                                .size(16.dp)
                                .semantics { contentDescription = "現在地" }
                                .testTag("weather-current-location-arrow"),
                        )
                    }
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
}

/**
 * 地域の警報・注意報カード。
 * 優先度が高いもの（特別警報 ＞ 警報 ＞ 身近な注意報）を先頭に表示し、
 * 複数件ある場合は横スワイプで閲覧可能＆下部にページインジケーターを表示する。
 */
@Composable
private fun WeatherAlertsCard(
    alerts: List<WeatherAlertItem>,
    nowEpochMillis: Long,
    palette: WeatherSkyPalette,
) {
    if (alerts.isEmpty()) return
    val pagerState = rememberPagerState(pageCount = { alerts.size })
    WeatherGlassCard(
        palette = palette,
        modifier = Modifier.testTag("weather-alerts-card"),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = 18.dp, bottom = if (alerts.size > 1) 12.dp else 18.dp),
        ) {
            HorizontalPager(
                state = pagerState,
                modifier = Modifier.fillMaxWidth(),
                pageSpacing = 12.dp,
            ) { page ->
                val alert = alerts[page]
                val updatedLabel = remember(alert.reportDatetimeIso, nowEpochMillis) {
                    formatAlertUpdatedLabel(alert.reportDatetimeIso, nowEpochMillis)
                }
                val iconTint = when (alert.severity) {
                    WeatherAlertSeverity.Emergency -> Color(0xFFFF9AA2)
                    WeatherAlertSeverity.Warning -> Color(0xFFFFD180)
                    WeatherAlertSeverity.Advisory -> Color.White.copy(alpha = 0.86f)
                }
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 20.dp),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.Top,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Column(
                            modifier = Modifier.weight(1f),
                            verticalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            Text(
                                text = alert.title,
                                style = MaterialTheme.typography.titleMedium.copy(
                                    fontSize = 18.sp,
                                    fontWeight = FontWeight.SemiBold,
                                ),
                                color = Color.White,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Text(
                                text = updatedLabel,
                                style = MaterialTheme.typography.bodySmall.copy(fontSize = 12.5.sp),
                                color = Color.White.copy(alpha = 0.62f),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        Spacer(Modifier.width(12.dp))
                        AlertTriangleGlyph(
                            color = iconTint,
                            modifier = Modifier
                                .padding(top = 4.dp)
                                .size(30.dp),
                        )
                    }
                    Spacer(Modifier.height(14.dp))
                    Text(
                        text = alert.description,
                        style = MaterialTheme.typography.bodyMedium.copy(
                            fontSize = 14.sp,
                            lineHeight = 20.sp,
                        ),
                        color = Color.White.copy(alpha = 0.84f),
                        maxLines = 3,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Spacer(Modifier.height(4.dp))
                    Text(
                        text = "発表者: ${alert.publisher}",
                        style = MaterialTheme.typography.bodySmall.copy(fontSize = 13.sp),
                        color = Color.White.copy(alpha = 0.72f),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }

            if (alerts.size > 1) {
                Spacer(Modifier.height(12.dp))
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("weather-alerts-indicator"),
                    horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterHorizontally),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    repeat(alerts.size) { index ->
                        val selected = pagerState.currentPage == index
                        val barWidth by animateDpAsState(
                            targetValue = if (selected) 16.dp else 10.dp,
                            animationSpec = spring(dampingRatio = 0.82f, stiffness = 420f),
                            label = "alertIndicatorWidth",
                        )
                        Box(
                            modifier = Modifier
                                .width(barWidth)
                                .height(3.dp)
                                .clip(RoundedCornerShape(50))
                                .background(
                                    Color.White.copy(alpha = if (selected) 0.90f else 0.30f),
                                ),
                        )
                    }
                }
            }
        }
    }
}

/** 発表時刻 ISO 文字列から「2時間前アップデート済み」等の相対表記を生成する。 */
private fun formatAlertUpdatedLabel(reportDatetimeIso: String, nowEpochMillis: Long): String {
    val reportMs = runCatching {
        java.time.OffsetDateTime.parse(reportDatetimeIso).toInstant().toEpochMilli()
    }.getOrNull() ?: return "最新アップデート済み"
    val diffMin = ((nowEpochMillis - reportMs) / 60_000L).coerceAtLeast(0L)
    return when {
        diffMin < 5L -> "先ほどアップデート済み"
        diffMin < 60L -> "${diffMin}分前アップデート済み"
        diffMin < 24L * 60L -> "${diffMin / 60L}時間前アップデート済み"
        else -> "${diffMin / (24L * 60L)}日前アップデート済み"
    }
}

/** 注意報カード右上の丸角三角形＋感嘆符アイコン。 */
@Composable
private fun AlertTriangleGlyph(
    color: Color,
    modifier: Modifier = Modifier,
) {
    Canvas(modifier = modifier) {
        val w = size.width
        val h = size.height
        val path = Path().apply {
            moveTo(w * 0.50f, h * 0.08f)
            lineTo(w * 0.94f, h * 0.86f)
            quadraticTo(w * 0.96f, h * 0.92f, w * 0.88f, h * 0.92f)
            lineTo(w * 0.12f, h * 0.92f)
            quadraticTo(w * 0.04f, h * 0.92f, w * 0.06f, h * 0.86f)
            close()
        }
        drawPath(path = path, color = color)
        // 中央の感嘆符（背景カード色が透けて見える切り抜き風ダークトーン）
        val cutColor = Color(0xFF283758)
        drawLine(
            color = cutColor,
            start = Offset(w * 0.50f, h * 0.36f),
            end = Offset(w * 0.50f, h * 0.62f),
            strokeWidth = (w * 0.105f).coerceAtLeast(2.2f),
            cap = StrokeCap.Round,
        )
        drawCircle(
            color = cutColor,
            radius = (w * 0.058f).coerceAtLeast(1.6f),
            center = Offset(w * 0.50f, h * 0.77f),
        )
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

/** 24時間予報と7日間予報で同期切替する表示モード。 */
private enum class ForecastDisplayMode(
    val title: String,
    val hourlySubtitle: String,
    val weeklyHeader: String,
    val weeklyButtonLabel: String,
) {
    Weather("天気", "24時間予報", "7日間予報", "7日間天気予報"),
    Precipitation("降水", "強さ・降水確率", "7日間の降水", "7日間の降水予報"),
    Wind("風", "風速 (m/s)・推移", "7日間の風", "7日間の風予報"),
}

@Composable
private fun ForecastModeSegmentedControl(
    selected: ForecastDisplayMode,
    onSelect: (ForecastDisplayMode) -> Unit,
    modifier: Modifier = Modifier,
) {
    val pillShape = CircleShape
    val itemWidth = 42.dp
    val itemGap = 2.dp
    val selectedIndex by animateFloatAsState(
        targetValue = selected.ordinal.toFloat(),
        animationSpec = spring(dampingRatio = 0.78f, stiffness = 460f),
        label = "予報モードスライディングピル",
    )
    Box(
        modifier = modifier
            .height(36.dp)
            .clip(pillShape)
            .background(Color.Black.copy(alpha = 0.16f))
            .border(0.7.dp, Color.White.copy(alpha = 0.16f), pillShape)
            .padding(3.dp),
    ) {
        // 物理スプリングで 3 タブ間を滑らかに追従する選択ピル（連打や途中反転でも自然に逆方向へ移行）
        Box(
            modifier = Modifier
                .offset(x = (itemWidth + itemGap) * selectedIndex)
                .width(itemWidth)
                .fillMaxHeight()
                .clip(pillShape)
                .background(Color.White.copy(alpha = 0.26f))
                .border(0.6.dp, Color.White.copy(alpha = 0.22f), pillShape),
        )
        Row(
            modifier = Modifier.fillMaxHeight(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(itemGap),
        ) {
            ForecastDisplayMode.entries.forEach { mode ->
                val isSelected = mode == selected
                val interaction = remember { MutableInteractionSource() }
                val isPressed by interaction.collectIsPressedAsState()
                val iconScale by animateFloatAsState(
                    targetValue = when {
                        isPressed -> 0.88f
                        isSelected -> 1.06f
                        else -> 0.94f
                    },
                    animationSpec = spring(dampingRatio = 0.75f, stiffness = 540f),
                    label = "予報モードアイコンスケール",
                )
                val iconAlpha by animateFloatAsState(
                    targetValue = if (isSelected) 0.98f else 0.66f,
                    animationSpec = spring(dampingRatio = 0.85f, stiffness = 480f),
                    label = "予報モードアイコン透明度",
                )
                val tag = when (mode) {
                    ForecastDisplayMode.Weather -> "weather-mode-weather"
                    ForecastDisplayMode.Precipitation -> "weather-mode-precip"
                    ForecastDisplayMode.Wind -> "weather-mode-wind"
                }
                Box(
                    modifier = Modifier
                        .width(itemWidth)
                        .fillMaxHeight()
                        .clip(pillShape)
                        .clickable(
                            interactionSource = interaction,
                            indication = null,
                        ) { onSelect(mode) }
                        .testTag(tag),
                    contentAlignment = Alignment.Center,
                ) {
                    val tint = Color.White.copy(alpha = iconAlpha)
                    val glyphMod = Modifier.graphicsLayer {
                        scaleX = iconScale
                        scaleY = iconScale
                    }
                    when (mode) {
                        ForecastDisplayMode.Weather -> ForecastCloudTabGlyph(tint, glyphMod.size(18.dp))
                        ForecastDisplayMode.Precipitation -> ForecastDropTabGlyph(tint, glyphMod.size(16.dp))
                        ForecastDisplayMode.Wind -> ForecastWindTabGlyph(tint, glyphMod.size(18.dp))
                    }
                }
            }
        }
    }
}

@Composable
private fun ForecastCloudTabGlyph(color: Color, modifier: Modifier = Modifier) {
    Canvas(modifier) {
        val w = size.width
        val h = size.height
        // 雲シルエット＋右上の小さな太陽（参考画像準拠）
        drawCircle(color.copy(alpha = 0.85f), radius = w * 0.16f, center = Offset(w * 0.72f, h * 0.34f))
        drawRoundRect(
            color = color,
            topLeft = Offset(w * 0.14f, h * 0.48f),
            size = Size(w * 0.68f, h * 0.32f),
            cornerRadius = CornerRadius(h * 0.16f),
        )
        drawCircle(color, radius = w * 0.21f, center = Offset(w * 0.42f, h * 0.46f))
        drawCircle(color, radius = w * 0.16f, center = Offset(w * 0.62f, h * 0.50f))
    }
}

@Composable
private fun ForecastDropTabGlyph(color: Color, modifier: Modifier = Modifier) {
    Canvas(modifier) {
        val w = size.width
        val h = size.height
        val path = Path().apply {
            moveTo(w * 0.50f, h * 0.10f)
            cubicTo(w * 0.78f, h * 0.44f, w * 0.84f, h * 0.64f, w * 0.82f, h * 0.72f)
            cubicTo(w * 0.78f, h * 0.88f, w * 0.64f, h * 0.94f, w * 0.50f, h * 0.94f)
            cubicTo(w * 0.36f, h * 0.94f, w * 0.22f, h * 0.88f, w * 0.18f, h * 0.72f)
            cubicTo(w * 0.16f, h * 0.64f, w * 0.22f, h * 0.44f, w * 0.50f, h * 0.10f)
            close()
        }
        drawPath(path, color = color)
    }
}

@Composable
private fun ForecastWindTabGlyph(color: Color, modifier: Modifier = Modifier) {
    Canvas(modifier) {
        val w = size.width
        val h = size.height
        val stroke = (size.minDimension * 0.11f).coerceAtLeast(2.0f)
        // 上の風線＋カール
        drawLine(color, Offset(w * 0.12f, h * 0.34f), Offset(w * 0.66f, h * 0.34f), stroke, StrokeCap.Round)
        drawArc(
            color = color,
            startAngle = -90f,
            sweepAngle = 210f,
            useCenter = false,
            topLeft = Offset(w * 0.56f, h * 0.14f),
            size = Size(w * 0.22f, h * 0.20f),
            style = Stroke(stroke, cap = StrokeCap.Round),
        )
        // 中央の風線
        drawLine(color, Offset(w * 0.08f, h * 0.54f), Offset(w * 0.84f, h * 0.54f), stroke, StrokeCap.Round)
        // 下の風線＋カール
        drawLine(color, Offset(w * 0.18f, h * 0.72f), Offset(w * 0.62f, h * 0.72f), stroke, StrokeCap.Round)
        drawArc(
            color = color,
            startAngle = -30f,
            sweepAngle = 190f,
            useCenter = false,
            topLeft = Offset(w * 0.52f, h * 0.72f),
            size = Size(w * 0.20f, h * 0.18f),
            style = Stroke(stroke, cap = StrokeCap.Round),
        )
    }
}

@Composable
private fun SevenDayForecastCard(
    items: List<DailyForecastItem>,
    mode: ForecastDisplayMode,
    currentTempC: Double,
    currentMinutesOfDay: Int,
    palette: WeatherSkyPalette,
    onOpenAll: () -> Unit,
) {
    val weekItems = remember(items) { items.take(7) }
    val preview = weekItems.take(3)
    val rangeMin = remember(weekItems) { weekItems.minOfOrNull { it.minTempC } ?: 0.0 }
    val rangeMax = remember(weekItems) { weekItems.maxOfOrNull { it.maxTempC } ?: 1.0 }
    val span = (rangeMax - rangeMin).coerceAtLeast(1.0)
    val weekWindMax = remember(weekItems) { (weekItems.maxOfOrNull { it.windSpeedMaxKmh } ?: 10.0).coerceAtLeast(12.0) }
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
                .animateContentSize(animationSpec = spring(dampingRatio = 0.84f, stiffness = 420f))
                .padding(horizontal = 18.dp, vertical = 16.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth().padding(bottom = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                SmallCalendarGlyph(color = Color.White.copy(alpha = 0.78f), modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(8.dp))
                AnimatedContent(
                    targetState = mode,
                    transitionSpec = {
                        val dir = if (targetState.ordinal >= initialState.ordinal) 1 else -1
                        (fadeIn(tween(220, easing = FastOutSlowInEasing)) +
                            slideInHorizontally(tween(240, easing = FastOutSlowInEasing)) { dir * it / 5 })
                            .togetherWith(
                                fadeOut(tween(170, easing = FastOutSlowInEasing)) +
                                    slideOutHorizontally(tween(220, easing = FastOutSlowInEasing)) { -dir * it / 5 },
                            )
                    },
                    modifier = Modifier.weight(1f),
                    label = "7日間予報見出し切替",
                ) { activeMode ->
                    Text(
                        text = activeMode.weeklyHeader,
                        style = MaterialTheme.typography.labelLarge.copy(fontSize = 14.sp),
                        color = Color.White.copy(alpha = 0.74f),
                    )
                }
            }

            AnimatedContent(
                targetState = mode,
                transitionSpec = {
                    val dir = if (targetState.ordinal >= initialState.ordinal) 1 else -1
                    (fadeIn(tween(260, easing = FastOutSlowInEasing)) +
                        slideInHorizontally(tween(280, easing = FastOutSlowInEasing)) { dir * (it * 0.22f).roundToInt() })
                        .togetherWith(
                            fadeOut(tween(180, easing = FastOutSlowInEasing)) +
                                slideOutHorizontally(tween(240, easing = FastOutSlowInEasing)) { -dir * (it * 0.22f).roundToInt() },
                        )
                },
                label = "7日間予報モード切替",
            ) { activeMode ->
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    preview.forEachIndexed { index, item ->
                        ForecastDayRow(
                            item = item,
                            mode = activeMode,
                            isToday = index == 0,
                            isDayIcon = index != 0,
                            startFraction = ((item.minTempC - rangeMin) / span).toFloat().coerceIn(0f, 1f),
                            endFraction = ((item.maxTempC - rangeMin) / span).toFloat().coerceIn(0f, 1f),
                            currentTempFraction = ((currentTempC - rangeMin) / span).toFloat().coerceIn(0f, 1f),
                            weekWindMaxKmh = weekWindMax,
                            currentMinutesOfDay = currentMinutesOfDay,
                        )
                        if (index < preview.lastIndex) {
                            HorizontalDivider(color = Color.White.copy(alpha = 0.08f), thickness = 0.7.dp)
                        }
                    }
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
                AnimatedContent(
                    targetState = mode,
                    transitionSpec = {
                        fadeIn(tween(220, easing = FastOutSlowInEasing)) togetherWith
                            fadeOut(tween(160, easing = FastOutSlowInEasing))
                    },
                    label = "7日間ボタン文言切替",
                ) { activeMode ->
                    Text(
                        text = activeMode.weeklyButtonLabel,
                        style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                        color = Color.White,
                    )
                }
            }
        }
    }
}

@Composable
private fun ForecastDayRow(
    item: DailyForecastItem,
    mode: ForecastDisplayMode,
    isToday: Boolean = false,
    isDayIcon: Boolean = true,
    startFraction: Float,
    endFraction: Float,
    currentTempFraction: Float = 0.5f,
    weekWindMaxKmh: Double = 20.0,
    currentMinutesOfDay: Int = 720,
    showDateAndRain: Boolean = false,
) {
    val shortDate = remember(item.dateIso) { formatShortDate(item.dateIso) }
    val cond = remember(item.weatherCode) { weatherConditionFromCode(item.weatherCode) }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(if (showDateAndRain) 56.dp else 50.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (showDateAndRain) {
            Column(
                modifier = Modifier.width(56.dp),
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
                modifier = Modifier.width(52.dp),
                maxLines = 1,
            )
        }

        when (mode) {
            ForecastDisplayMode.Weather -> {
                Box(modifier = Modifier.weight(1f), contentAlignment = Alignment.Center) {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(1.dp),
                    ) {
                        WeatherConditionIcon(
                            condition = cond,
                            isDay = isDayIcon,
                            dark = true,
                            size = 24.dp,
                        )
                        if (item.precipitationProbabilityMax >= 30) {
                            Text(
                                text = "${item.precipitationProbabilityMax}%",
                                style = MaterialTheme.typography.labelSmall.copy(
                                    fontSize = 10.5.sp,
                                    fontFeatureSettings = "tnum",
                                    fontWeight = FontWeight.SemiBold,
                                ),
                                color = Color(0xFF8BE2FF),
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
                Canvas(modifier = Modifier.width(if (showDateAndRain) 72.dp else 82.dp).height(6.dp)) {
                    val radius = CornerRadius(size.height / 2f)
                    drawRoundRect(color = Color.White.copy(alpha = 0.14f), size = size, cornerRadius = radius)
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
                    if (isToday) {
                        val dotX = (size.width * currentTempFraction).coerceIn(size.height * 0.5f, size.width - size.height * 0.5f)
                        drawCircle(Color.White, radius = size.height * 0.58f, center = Offset(dotX, size.height * 0.5f))
                    }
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

            ForecastDisplayMode.Precipitation -> {
                // 12 本のミニ縦スロットバー（2時間ごとの降水強度イメージ・今日は現在時間帯スロットを白枠ハイライト）
                val currentSlot = ((currentMinutesOfDay / 120).coerceIn(0, 11))
                val isSnowDay = cond == WeatherCondition.Snow
                val precipRatio = (item.precipitationSumMm / 12.0).toFloat().coerceIn(0f, 1f)
                val probRatio = (item.precipitationProbabilityMax / 100f).coerceIn(0f, 1f)
                val seedHash = item.dateIso.hashCode()
                Canvas(modifier = Modifier.weight(1f).height(24.dp).padding(horizontal = 8.dp)) {
                    val slots = 12
                    val gap = 3.5.dp.toPx()
                    val slotW = ((size.width - gap * (slots - 1)) / slots).coerceAtLeast(3f)
                    val corner = CornerRadius(slotW * 0.45f)
                    for (s in 0 until slots) {
                        val x = s * (slotW + gap)
                        val isDaySlot = s in 4..8
                        val trackAlpha = if (isDaySlot) 0.19f else 0.12f
                        drawRoundRect(
                            color = Color.White.copy(alpha = trackAlpha),
                            topLeft = Offset(x, 0f),
                            size = Size(slotW, size.height),
                            cornerRadius = corner,
                        )
                        // 降水がある日はスロットごとの強弱に応じて下から水色/白バーを点灯
                        if (item.precipitationProbabilityMax >= 25 || item.precipitationSumMm >= 0.3) {
                            val wave = (0.5f + 0.5f * sin((s * 0.9f) + (seedHash and 7) * 0.7f)).toFloat()
                            val activeScore = (probRatio * 0.65f + precipRatio * 0.55f) * (0.45f + 0.55f * wave)
                            if (activeScore > 0.34f) {
                                val fillH = (size.height * activeScore.coerceIn(0.18f, 0.95f))
                                drawRoundRect(
                                    color = if (isSnowDay) Color.White.copy(alpha = 0.92f) else Color(0xFF7DD8FF),
                                    topLeft = Offset(x, size.height - fillH),
                                    size = Size(slotW, fillH),
                                    cornerRadius = corner,
                                )
                            }
                        }
                        if (isToday && s == currentSlot) {
                            drawRoundRect(
                                color = Color.White.copy(alpha = 0.90f),
                                topLeft = Offset(x, 0f),
                                size = Size(slotW, size.height),
                                cornerRadius = corner,
                                style = Stroke(width = 1.2.dp.toPx()),
                            )
                        }
                    }
                }
                Text(
                    text = "${formatPrecipitationMm(item.precipitationSumMm)} mm",
                    style = MaterialTheme.typography.bodyMedium.copy(
                        fontFeatureSettings = "tnum",
                        fontWeight = FontWeight.Medium,
                    ),
                    color = Color.White.copy(alpha = 0.90f),
                    textAlign = TextAlign.End,
                    modifier = Modifier.width(54.dp),
                    maxLines = 1,
                )
                Spacer(Modifier.width(10.dp))
                Row(
                    modifier = Modifier.width(58.dp),
                    horizontalArrangement = Arrangement.End,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    if (item.precipitationProbabilityMax >= 20) {
                        ForecastDropTabGlyph(
                            color = if (isSnowDay) Color.White else Color(0xFF7DD8FF),
                            modifier = Modifier.size(12.dp),
                        )
                        Spacer(Modifier.width(3.dp))
                    }
                    Text(
                        text = "${item.precipitationProbabilityMax}%",
                        style = MaterialTheme.typography.bodyMedium.copy(
                            fontFeatureSettings = "tnum",
                            fontWeight = FontWeight.Medium,
                        ),
                        color = if (item.precipitationProbabilityMax >= 20) Color.White else Color.White.copy(alpha = 0.65f),
                        maxLines = 1,
                    )
                }
            }

            ForecastDisplayMode.Wind -> {
                val windMs = (item.windSpeedMaxKmh / 3.6).coerceAtLeast(0.0)
                val windFrac = (item.windSpeedMaxKmh / weekWindMaxKmh).toFloat().coerceIn(0.10f, 1f)
                val windLevel = when {
                    windMs < 3.5 -> "穏やか"
                    windMs < 7.5 -> "やや強い"
                    else -> "強風"
                }
                Canvas(modifier = Modifier.weight(1f).height(7.dp).padding(horizontal = 10.dp)) {
                    val radius = CornerRadius(size.height / 2f)
                    drawRoundRect(color = Color.White.copy(alpha = 0.14f), size = size, cornerRadius = radius)
                    val barW = (size.width * windFrac).coerceAtLeast(size.height * 1.6f)
                    drawRoundRect(
                        brush = Brush.horizontalGradient(
                            colors = listOf(Color(0xFF56D8E8), Color(0xFF8BE2FF)),
                            startX = 0f,
                            endX = barW,
                        ),
                        topLeft = Offset.Zero,
                        size = Size(barW, size.height),
                        cornerRadius = radius,
                    )
                }
                Text(
                    text = "${windMs.roundToInt()} m/s",
                    style = MaterialTheme.typography.bodyMedium.copy(
                        fontFeatureSettings = "tnum",
                        fontWeight = FontWeight.SemiBold,
                    ),
                    color = Color.White,
                    textAlign = TextAlign.End,
                    modifier = Modifier.width(50.dp),
                    maxLines = 1,
                )
                Spacer(Modifier.width(8.dp))
                Text(
                    text = windLevel,
                    style = MaterialTheme.typography.labelMedium,
                    color = Color.White.copy(alpha = 0.74f),
                    textAlign = TextAlign.End,
                    modifier = Modifier.width(54.dp),
                    maxLines = 1,
                )
            }
        }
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
    mode: ForecastDisplayMode,
    onModeChange: (ForecastDisplayMode) -> Unit,
    palette: WeatherSkyPalette,
) {
    val itemWidth = 68.dp
    val totalWidth = itemWidth * items.size
    val minTemp = remember(items) { items.minOfOrNull { it.temperatureC } ?: 0.0 }
    val maxTemp = remember(items) { items.maxOfOrNull { it.temperatureC } ?: 1.0 }
    val tempSpan = (maxTemp - minTemp).coerceAtLeast(2.0)
    val maxWindMs = remember(items) {
        (items.maxOfOrNull { it.windSpeedKmh / 3.6 } ?: 4.0).coerceAtLeast(4.0)
    }

    WeatherGlassCard(palette = palette) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .animateContentSize(animationSpec = spring(dampingRatio = 0.84f, stiffness = 420f))
                .padding(vertical = 16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            // ヘッダー: 左にモード名＆サブ見出し、右に 3 モード切替ピル（天気 / 降水 / 風）
            Row(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 18.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                AnimatedContent(
                    targetState = mode,
                    transitionSpec = {
                        val dir = if (targetState.ordinal >= initialState.ordinal) 1 else -1
                        (fadeIn(tween(220, easing = FastOutSlowInEasing)) +
                            slideInHorizontally(tween(240, easing = FastOutSlowInEasing)) { dir * it / 4 })
                            .togetherWith(
                                fadeOut(tween(170, easing = FastOutSlowInEasing)) +
                                    slideOutHorizontally(tween(220, easing = FastOutSlowInEasing)) { -dir * it / 4 },
                            )
                    },
                    label = "24時間予報ヘッダー切替",
                ) { activeMode ->
                    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(
                            text = activeMode.title,
                            style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold),
                            color = Color.White,
                        )
                        Text(
                            text = activeMode.hourlySubtitle,
                            style = MaterialTheme.typography.labelMedium,
                            color = Color.White.copy(alpha = 0.70f),
                        )
                    }
                }
                ForecastModeSegmentedControl(
                    selected = mode,
                    onSelect = onModeChange,
                )
            }

            AnimatedContent(
                targetState = mode,
                transitionSpec = {
                    val dir = if (targetState.ordinal >= initialState.ordinal) 1 else -1
                    (fadeIn(tween(260, easing = FastOutSlowInEasing)) +
                        slideInHorizontally(tween(280, easing = FastOutSlowInEasing)) { dir * (it * 0.24f).roundToInt() })
                        .togetherWith(
                            fadeOut(tween(180, easing = FastOutSlowInEasing)) +
                                slideOutHorizontally(tween(240, easing = FastOutSlowInEasing)) { -dir * (it * 0.24f).roundToInt() },
                        )
                },
                label = "24時間予報グラフ切替",
            ) { activeMode ->
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                ) {
                    when (activeMode) {
                    ForecastDisplayMode.Weather -> {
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
                                        color = if (idx == 0) Color.White else Color.White.copy(alpha = 0.68f),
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

                    ForecastDisplayMode.Precipitation -> {
                        Column(modifier = Modifier.width(totalWidth)) {
                            // 上段: 時刻
                            Row {
                                items.forEachIndexed { idx, item ->
                                    Text(
                                        text = formatHourShortLabel(item.timeLabel),
                                        style = MaterialTheme.typography.titleSmall.copy(
                                            fontWeight = if (idx == 0) FontWeight.Bold else FontWeight.SemiBold,
                                            fontFeatureSettings = "tnum",
                                        ),
                                        color = if (idx == 0) Color.White else Color.White.copy(alpha = 0.90f),
                                        textAlign = TextAlign.Center,
                                        maxLines = 1,
                                        modifier = Modifier.width(itemWidth),
                                    )
                                }
                            }

                            Spacer(Modifier.height(10.dp))

                            // 中段: 角丸縦カプセルバー（内側に 2 本の水平点線＋降水強度に応じた水色塗り）＋下部点線区切り
                            Canvas(modifier = Modifier.width(totalWidth).height(86.dp)) {
                                val step = size.width / items.size
                                val barW = 32.dp.toPx()
                                val barH = 70.dp.toPx()
                                val radius = CornerRadius(10.dp.toPx())
                                val dashEffect = androidx.compose.ui.graphics.PathEffect.dashPathEffect(floatArrayOf(4.dp.toPx(), 4.dp.toPx()))
                                items.forEachIndexed { idx, item ->
                                    val cx = step * (idx + 0.5f)
                                    val left = cx - barW / 2f
                                    val top = 2.dp.toPx()
                                    val trackAlpha = if (item.isDay) 0.17f else 0.11f
                                    drawRoundRect(
                                        color = Color.White.copy(alpha = trackAlpha),
                                        topLeft = Offset(left, top),
                                        size = Size(barW, barH),
                                        cornerRadius = radius,
                                    )
                                    // 強さに応じた水色塗り
                                    val intensity = maxOf(
                                        (item.precipitationMm / 6.0).toFloat().coerceIn(0f, 1f),
                                        if (item.precipitationProbability >= 30) (item.precipitationProbability / 100f) * 0.65f else 0f,
                                    )
                                    if (intensity > 0.04f) {
                                        val fillH = (barH * intensity).coerceAtLeast(8.dp.toPx())
                                        drawRoundRect(
                                            brush = Brush.verticalGradient(
                                                colors = listOf(Color(0xFF7DD8FF), Color(0xFF38BDF8)),
                                                startY = top + barH - fillH,
                                                endY = top + barH,
                                            ),
                                            topLeft = Offset(left, top + barH - fillH),
                                            size = Size(barW, fillH),
                                            cornerRadius = radius,
                                        )
                                    }
                                    // カプセル内側の 2 本の水平点線ガイド
                                    for (lineIdx in 1..2) {
                                        val ly = top + barH * (lineIdx / 3f)
                                        drawLine(
                                            color = Color.White.copy(alpha = 0.28f),
                                            start = Offset(left + 2.dp.toPx(), ly),
                                            end = Offset(left + barW - 2.dp.toPx(), ly),
                                            strokeWidth = 1.2.dp.toPx(),
                                            pathEffect = dashEffect,
                                        )
                                    }
                                }
                                // 下部の横点線区切り
                                drawLine(
                                    color = Color.White.copy(alpha = 0.34f),
                                    start = Offset(0f, size.height - 2.dp.toPx()),
                                    end = Offset(size.width, size.height - 2.dp.toPx()),
                                    strokeWidth = 1.2.dp.toPx(),
                                    pathEffect = dashEffect,
                                )
                            }

                            Spacer(Modifier.height(6.dp))

                            // 下段: 降水確率
                            Row {
                                items.forEach { item ->
                                    Text(
                                        text = "${item.precipitationProbability}%",
                                        style = MaterialTheme.typography.bodyMedium.copy(
                                            fontFeatureSettings = "tnum",
                                            fontWeight = FontWeight.Medium,
                                        ),
                                        color = if (item.precipitationProbability >= 30) Color(0xFF8BE2FF) else Color.White.copy(alpha = 0.78f),
                                        textAlign = TextAlign.Center,
                                        maxLines = 1,
                                        modifier = Modifier.width(itemWidth),
                                    )
                                }
                            }
                        }
                    }

                    ForecastDisplayMode.Wind -> {
                        Column(modifier = Modifier.width(totalWidth)) {
                            // 上段: 時刻
                            Row {
                                items.forEachIndexed { idx, item ->
                                    Text(
                                        text = formatHourShortLabel(item.timeLabel),
                                        style = MaterialTheme.typography.titleSmall.copy(
                                            fontWeight = if (idx == 0) FontWeight.Bold else FontWeight.SemiBold,
                                            fontFeatureSettings = "tnum",
                                        ),
                                        color = if (idx == 0) Color.White else Color.White.copy(alpha = 0.90f),
                                        textAlign = TextAlign.Center,
                                        maxLines = 1,
                                        modifier = Modifier.width(itemWidth),
                                    )
                                }
                            }

                            Spacer(Modifier.height(10.dp))

                            // 中段: 風速数値 (m/s) + 縦の点線区切り
                            Box(modifier = Modifier.width(totalWidth)) {
                                Canvas(modifier = Modifier.matchParentSize()) {
                                    val step = size.width / items.size
                                    val dashEffect = androidx.compose.ui.graphics.PathEffect.dashPathEffect(floatArrayOf(4.dp.toPx(), 4.dp.toPx()))
                                    for (i in 1 until items.size) {
                                        drawLine(
                                            color = Color.White.copy(alpha = 0.22f),
                                            start = Offset(step * i, 0f),
                                            end = Offset(step * i, size.height),
                                            strokeWidth = 1.dp.toPx(),
                                            pathEffect = dashEffect,
                                        )
                                    }
                                }
                                Row {
                                    items.forEach { item ->
                                        val ms = (item.windSpeedKmh / 3.6).roundToInt()
                                        Column(
                                            modifier = Modifier.width(itemWidth).padding(vertical = 8.dp),
                                            horizontalAlignment = Alignment.CenterHorizontally,
                                            verticalArrangement = Arrangement.spacedBy(2.dp),
                                        ) {
                                            Text(
                                                text = "$ms",
                                                style = MaterialTheme.typography.titleLarge.copy(
                                                    fontWeight = FontWeight.SemiBold,
                                                    fontFeatureSettings = "tnum",
                                                ),
                                                color = Color.White,
                                            )
                                            Text(
                                                text = "m/s",
                                                style = MaterialTheme.typography.labelMedium,
                                                color = Color.White.copy(alpha = 0.80f),
                                            )
                                        }
                                    }
                                }
                            }

                            // 下段: シアン〜アクアの連続風速エリア曲線＋現在ドット
                            Canvas(modifier = Modifier.width(totalWidth).height(46.dp)) {
                                val step = size.width / items.size
                                val topY = 8.dp.toPx()
                                val bottomY = size.height - 6.dp.toPx()
                                val usableH = (bottomY - topY).coerceAtLeast(8f)
                                val points = items.mapIndexed { idx, item ->
                                    val frac = ((item.windSpeedKmh / 3.6) / maxWindMs).toFloat().coerceIn(0.08f, 1f)
                                    Offset(step * (idx + 0.5f), bottomY - usableH * frac)
                                }
                                if (points.size >= 2) {
                                    val linePath = Path().apply {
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
                                    val fillPath = Path().apply {
                                        addPath(linePath)
                                        lineTo(size.width, size.height)
                                        lineTo(0f, size.height)
                                        close()
                                    }
                                    drawPath(
                                        path = fillPath,
                                        brush = Brush.verticalGradient(
                                            colors = listOf(Color(0xFF4FD8E0).copy(alpha = 0.34f), Color(0xFF4FD8E0).copy(alpha = 0.08f)),
                                            startY = topY,
                                            endY = size.height,
                                        ),
                                    )
                                    drawPath(
                                        path = linePath,
                                        color = Color(0xFF5CE1E6),
                                        style = Stroke(width = 3.2.dp.toPx(), cap = StrokeCap.Round),
                                    )
                                    // 現在ドット（黒枠・白芯）
                                    val p0 = points.first()
                                    drawCircle(Color(0xFF0F172A), radius = 5.5.dp.toPx(), center = p0)
                                    drawCircle(Color.White, radius = 3.0.dp.toPx(), center = p0)
                                }
                            }
                        }
                    }
                }
            }
        }
        }
    }
}

/** `14:00` を `14時` へ整形する（`現在` などはそのまま）。 */
private fun formatHourShortLabel(label: String): String {
    if (label == "現在") return label
    val hourPart = label.substringBefore(':').toIntOrNull() ?: return label
    return "${hourPart}時"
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

/** 実写満月アルベド＋物理ベース陰影の球面月面と伝統月相名を表示する 1×2 横長月相カード。 */
@Composable
private fun MoonPhaseCard(
    info: MoonPhaseInfo,
    palette: WeatherSkyPalette,
    timeOfDay: SkyTimeOfDay,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val isDaytime = timeOfDay != SkyTimeOfDay.Night
    // 0.25 日単位＋昼夜別に実写満月ベースの 420px 球面月面テクスチャをキャッシュし、不要な再生成を防ぐ。
    val ageBucket = (info.ageDays * 4.0).roundToInt() / 4.0
    val moonBitmap = remember(ageBucket, isDaytime, info.isSouthernHemisphere, context) {
        buildMoonPhaseBitmap(
            ageDays = ageBucket,
            size = 420,
            showEarthshine = !isDaytime,
            context = context,
            isDaytime = isDaytime,
            isSouthernHemisphere = info.isSouthernHemisphere,
        )
    }
    val illuminationPercent = (info.illumination * 100f).roundToInt().coerceIn(0, 100)
    WeatherGlassCard(palette = palette, modifier = modifier.height(206.dp)) {
        Column(
            modifier = Modifier.fillMaxSize().padding(horizontal = 18.dp, vertical = 16.dp),
            verticalArrangement = Arrangement.SpaceBetween,
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(7.dp),
            ) {
                MoonMiniGlyph(
                    ageDays = info.ageDays,
                    color = Color.White.copy(alpha = 0.94f),
                    isSouthernHemisphere = info.isSouthernHemisphere,
                    modifier = Modifier.size(16.dp),
                )
                Text(
                    text = info.phaseLabel,
                    style = MaterialTheme.typography.titleSmall.copy(
                        fontSize = 15.sp,
                        fontWeight = FontWeight.SemiBold,
                    ),
                    color = Color.White,
                    maxLines = 1,
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth().weight(1f).padding(top = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                // 左側: 輝面率・月の出/入・次の満月の3行指標テーブル
                Column(
                    modifier = Modifier.weight(1.18f),
                    verticalArrangement = Arrangement.Center,
                ) {
                    MoonMetricRow(label = "輝面率", value = "$illuminationPercent%")
                    HorizontalDivider(
                        color = Color.White.copy(alpha = 0.14f),
                        thickness = 0.7.dp,
                        modifier = Modifier.padding(vertical = 9.dp),
                    )
                    MoonMetricRow(label = info.nextEventTitle, value = info.nextEventTime)
                    HorizontalDivider(
                        color = Color.White.copy(alpha = 0.14f),
                        thickness = 0.7.dp,
                        modifier = Modifier.padding(vertical = 9.dp),
                    )
                    MoonMetricRow(label = "次の満月", value = info.nextFullMoonLabel)
                }

                // 右側: 光学的 SCREEN 合成＋昼夜大気ハローによる高精細球面月面
                Box(
                    modifier = Modifier.size(138.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Canvas(modifier = Modifier.fillMaxSize()) {
                        val center = Offset(size.width / 2f, size.height / 2f)
                        val haloRadius = size.minDimension * 0.56f
                        val haloAlpha = if (isDaytime) 0.11f else 0.20f
                        drawCircle(
                            brush = Brush.radialGradient(
                                0.0f to Color(0xFFDCEBFF).copy(alpha = haloAlpha),
                                0.55f to Color(0xFF9EBBE8).copy(alpha = haloAlpha * 0.42f),
                                1.0f to Color.Transparent,
                                center = center,
                                radius = haloRadius,
                            ),
                            radius = haloRadius,
                            center = center,
                        )
                        val moonPx = (size.minDimension * 0.92f).roundToInt()
                        val offsetPx = ((size.minDimension - moonPx) / 2f).roundToInt()
                        drawImage(
                            image = moonBitmap.asImageBitmap(),
                            dstOffset = androidx.compose.ui.unit.IntOffset(offsetPx, offsetPx),
                            dstSize = androidx.compose.ui.unit.IntSize(moonPx, moonPx),
                            alpha = if (isDaytime) 0.88f else 0.95f,
                            blendMode = androidx.compose.ui.graphics.BlendMode.Screen,
                        )
                    }
                }
            }
        }
    }
}

/** 1×2 月相カード内の指標 1 行（左ラベル・右数値）。 */
@Composable
private fun MoonMetricRow(
    label: String,
    value: String,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.bodyMedium.copy(
                fontSize = 14.5.sp,
                fontWeight = FontWeight.Medium,
            ),
            color = Color.White.copy(alpha = 0.88f),
            maxLines = 1,
        )
        Text(
            text = value,
            style = MaterialTheme.typography.bodyMedium.copy(
                fontSize = 14.5.sp,
                fontWeight = FontWeight.SemiBold,
                fontFeatureSettings = "tnum",
            ),
            color = Color.White,
            maxLines = 1,
        )
    }
}

/** 現在地設定時に地名の横へ表示する斜めナビゲーション矢印アイコン。 */
@Composable
private fun CurrentLocationArrowGlyph(
    color: Color,
    modifier: Modifier = Modifier,
) {
    Canvas(modifier = modifier) {
        val w = size.width
        val h = size.height
        val arrowPath = Path().apply {
            moveTo(w * 0.88f, h * 0.12f)
            lineTo(w * 0.10f, h * 0.48f)
            lineTo(w * 0.46f, h * 0.54f)
            lineTo(w * 0.52f, h * 0.90f)
            close()
        }
        // 地名テキストのドロップシャドウと馴染む薄い影を下に敷く。
        drawPath(
            path = arrowPath,
            color = Color.Black.copy(alpha = 0.22f),
        )
        drawPath(
            path = arrowPath,
            color = color,
        )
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
private fun MoonMiniGlyph(
    ageDays: Double,
    color: Color,
    modifier: Modifier = Modifier,
    isSouthernHemisphere: Boolean = false,
) {
    Canvas(modifier) {
        val c = Offset(size.width / 2f, size.height / 2f)
        val r = size.minDimension * 0.44f
        drawCircle(color.copy(alpha = 0.28f), radius = r, center = c)
        drawCircle(color, radius = r, center = c, style = Stroke(1.3.dp.toPx()))
        val litFraction = ((1.0 - cos((ageDays / 29.530588853) * 2.0 * PI)) * 0.5).toFloat().coerceIn(0f, 1f)
        if (litFraction >= 0.96f) {
            drawCircle(color, radius = r, center = c)
        } else if (litFraction > 0.04f) {
            val waxing = ageDays <= 14.765
            val lightOnRight = if (isSouthernHemisphere) !waxing else waxing
            val start = if (lightOnRight) -90f else 90f
            drawArc(
                color = color,
                startAngle = start,
                sweepAngle = 180f * (litFraction * 2f).coerceIn(0.15f, 1f),
                useCenter = true,
                topLeft = Offset(c.x - r, c.y - r),
                size = Size(r * 2f, r * 2f),
            )
        }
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
private fun DailyForecastDetailSheet(
    items: List<DailyForecastItem>,
    mode: ForecastDisplayMode,
    currentTempC: Double,
    currentMinutesOfDay: Int,
) {
    val weekItems = remember(items) { items.take(7) }
    val weekMin = remember(weekItems) { weekItems.minOfOrNull { it.minTempC } ?: 0.0 }
    val weekMax = remember(weekItems) { weekItems.maxOfOrNull { it.maxTempC } ?: 1.0 }
    val span = (weekMax - weekMin).coerceAtLeast(1.0)
    val weekWindMax = remember(weekItems) { (weekItems.maxOfOrNull { it.windSpeedMaxKmh } ?: 10.0).coerceAtLeast(12.0) }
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
            text = mode.weeklyButtonLabel,
            style = MaterialTheme.typography.titleLarge,
            fontWeight = FontWeight.SemiBold,
            color = Color.White,
            modifier = Modifier.padding(bottom = 10.dp),
        )
        weekItems.forEachIndexed { index, item ->
            ForecastDayRow(
                item = item,
                mode = mode,
                isToday = index == 0,
                isDayIcon = true,
                startFraction = ((item.minTempC - weekMin) / span).toFloat().coerceIn(0f, 1f),
                endFraction = ((item.maxTempC - weekMin) / span).toFloat().coerceIn(0f, 1f),
                currentTempFraction = ((currentTempC - weekMin) / span).toFloat().coerceIn(0f, 1f),
                weekWindMaxKmh = weekWindMax,
                currentMinutesOfDay = currentMinutesOfDay,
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
    savedCities: List<WeatherCity>,
    accent: Color,
    onSelect: (WeatherCity) -> Unit,
    onRemoveSaved: (WeatherCity) -> Unit,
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
        // 最大限の低電力化のため GPS 衛星測位は使用せず、OS キャッシュ済み位置（PASSIVE → NETWORK）を最優先する。
        val cachedLocation = runCatching {
            val providers = listOf(
                android.location.LocationManager.PASSIVE_PROVIDER,
                android.location.LocationManager.NETWORK_PROVIDER,
            )
            providers.mapNotNull { provider ->
                @Suppress("MissingPermission")
                runCatching { manager?.getLastKnownLocation(provider) }.getOrNull()
            }.maxByOrNull { it.time }
        }.getOrNull()

        fun finishWithLocation(loc: android.location.Location?) {
            if (loc == null) {
                locating = false
                searchError = "現在地を取得できませんでした"
                return
            }
            scope.launch {
                val city = repository.resolveCityFromCoordinates(loc.latitude, loc.longitude)
                locating = false
                onSelect(city)
            }
        }

        // 6 時間以内のキャッシュ位置があればセンサーを起動せず即座に使用する（消費電力ほぼゼロ）。
        val sixHoursMs = 6L * 60L * 60L * 1000L
        if (cachedLocation != null && (System.currentTimeMillis() - cachedLocation.time) <= sixHoursMs) {
            finishWithLocation(cachedLocation)
            return
        }

        // キャッシュが無い／古い場合のみ、API 30+ の単発ネットワーク測位を 1 回だけ短時間で実行する（GPS 不使用）。
        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.R &&
            manager != null &&
            runCatching { manager.isProviderEnabled(android.location.LocationManager.NETWORK_PROVIDER) }.getOrDefault(false)
        ) {
            val cancelSignal = android.os.CancellationSignal()
            val timeoutJob = scope.launch {
                delay(4000L)
                cancelSignal.cancel()
            }
            try {
                @Suppress("MissingPermission")
                manager.getCurrentLocation(
                    android.location.LocationManager.NETWORK_PROVIDER,
                    cancelSignal,
                    context.mainExecutor,
                ) { fresh ->
                    timeoutJob.cancel()
                    finishWithLocation(fresh ?: cachedLocation)
                }
                return
            } catch (_: Throwable) {
                timeoutJob.cancel()
            }
        }
        finishWithLocation(cachedLocation)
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
        Text("地域を追加・切替", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold, color = Color.White)
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(14.dp))
                .background(
                    if (selectedCity.isCurrentLocation) Color.White.copy(alpha = 0.18f)
                    else Color.White.copy(alpha = 0.10f),
                )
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
                CurrentLocationArrowGlyph(color = Color.White.copy(alpha = 0.94f), modifier = Modifier.size(16.dp))
            }
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = if (locating) "現在地を確認中…" else "現在地を基準にする",
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = Color.White,
                )
                if (selectedCity.isCurrentLocation && !locating) {
                    Text(
                        text = "${selectedCity.name}（使用中）",
                        style = MaterialTheme.typography.labelSmall,
                        color = Color.White.copy(alpha = 0.72f),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            if (selectedCity.isCurrentLocation) {
                Box(Modifier.size(8.dp).clip(CircleShape).background(accent))
            }
        }
        GlassInput(
            value = query,
            onValueChange = { query = it },
            placeholder = { Text("市区町村・都市名を検索（例: 渋谷区）", color = Color.White.copy(alpha = 0.55f)) },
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
            Text("該当する地域がありません", style = MaterialTheme.typography.bodyMedium, color = Color.White.copy(alpha = 0.7f), modifier = Modifier.padding(vertical = 12.dp))
        } else {
            LazyColumn(modifier = Modifier.fillMaxWidth().height(340.dp)) {
                if (query.isBlank() && savedCities.isNotEmpty()) {
                    item(key = "header-saved-history") {
                        Text(
                            text = "追加した地域（履歴）",
                            style = MaterialTheme.typography.labelMedium,
                            color = Color.White.copy(alpha = 0.62f),
                            modifier = Modifier.padding(start = 6.dp, top = 4.dp, bottom = 6.dp),
                        )
                    }
                    items(savedCities, key = { "saved_${it.name}_${it.latitude}_${it.longitude}" }) { city ->
                        val isSelected = !selectedCity.isCurrentLocation &&
                            city.name == selectedCity.name &&
                            kotlin.math.abs(city.latitude - selectedCity.latitude) < 0.03 &&
                            kotlin.math.abs(city.longitude - selectedCity.longitude) < 0.03
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(12.dp))
                                .background(if (isSelected) Color.White.copy(alpha = 0.14f) else Color.Transparent)
                                .clickable { onSelect(city) }
                                .padding(start = 12.dp, end = 6.dp, top = 12.dp, bottom = 12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column(Modifier.weight(1f)) {
                                Text(
                                    text = city.name,
                                    style = MaterialTheme.typography.bodyLarge.copy(
                                        fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Medium,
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
                                Box(Modifier.size(8.dp).clip(CircleShape).background(accent))
                                Spacer(Modifier.width(6.dp))
                            }
                            Box(
                                modifier = Modifier
                                    .size(32.dp)
                                    .clip(CircleShape)
                                    .clickable { onRemoveSaved(city) },
                                contentAlignment = Alignment.Center,
                            ) {
                                Text(
                                    text = "×",
                                    style = MaterialTheme.typography.titleMedium,
                                    color = Color.White.copy(alpha = 0.58f),
                                )
                            }
                        }
                        HorizontalDivider(color = Color.White.copy(alpha = 0.08f), thickness = 0.6.dp)
                    }
                    item(key = "header-preset-cities") {
                        Text(
                            text = "主な地域",
                            style = MaterialTheme.typography.labelMedium,
                            color = Color.White.copy(alpha = 0.62f),
                            modifier = Modifier.padding(start = 6.dp, top = 14.dp, bottom = 6.dp),
                        )
                    }
                }
                items(results, key = { "res_${it.name}_${it.latitude}_${it.longitude}" }) { city ->
                    val isSelected = !selectedCity.isCurrentLocation &&
                        city.name == selectedCity.name &&
                        kotlin.math.abs(city.latitude - selectedCity.latitude) < 0.03 &&
                        kotlin.math.abs(city.longitude - selectedCity.longitude) < 0.03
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
