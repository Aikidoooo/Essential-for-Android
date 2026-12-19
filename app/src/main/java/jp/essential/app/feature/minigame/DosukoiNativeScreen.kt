package jp.essential.app.feature.minigame

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import jp.essential.app.profile.ProfileStore
import jp.essential.app.ui.GlassBackButton
import jp.essential.app.ui.GlassButton
import jp.essential.app.ui.GlassInput
import jp.essential.app.ui.GlassOutlinedButton
import jp.essential.app.ui.liquidGlass
import jp.essential.app.ui.theme.LocalEssentialDark
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.pow
import kotlin.math.sin

/** どすこい専用アクセントカラー（珊瑚系）。 */
private val DosukoiCoralDark = Color(0xFFFF805E)
private val DosukoiCoralLight = Color(0xFFD94E2B)
private val DosukoiEaseOut = CubicBezierEasing(0.22f, 1f, 0.36f, 1f)

/** 表示用の定型文エントリ。 */
private data class VisiblePhraseItem(
    val seq: Long,
    val senderName: String,
    val text: String,
    val expiresAtMs: Long,
)

/**
 * どすこい新システム（完全ネイティブ Jetpack Compose 実装・WebView 不使用）。
 * Firebase Realtime Database REST + SSE で Web 版 `Dosukoi.html` と 100% 同じルームで対戦可能。
 */
@Composable
internal fun DosukoiNativeScreen(
    onBack: () -> Unit,
    motionFps: Int = 60,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val isDark = LocalEssentialDark.current
    val accent = if (isDark) DosukoiCoralDark else DosukoiCoralLight
    val okColor = if (isDark) Color(0xFF34D399) else Color(0xFF047857)
    val warnColor = if (isDark) Color(0xFFFBBF24) else Color(0xFFB45309)
    val errColor = if (isDark) Color(0xFFF87171) else Color(0xFFB91C1C)

    val profileStore = remember(context) { ProfileStore(context) }
    val avatarPrefs = remember(context) { context.getSharedPreferences("dosukoi_profile_prefs", Context.MODE_PRIVATE) }
    val audio = remember(context) { DosukoiAudio(context.applicationContext) }
    val client = remember { DosukoiFirebaseClient() }

    var stage by remember { mutableStateOf(DosukoiScreenStage.Menu) }
    var connection by remember { mutableStateOf(DosukoiConnectionStatus.Connecting) }
    var playerName by remember { mutableStateOf(profileStore.loadName().trim()) }
    var playerAvatar by remember { mutableStateOf(avatarPrefs.getString("avatar", "😊") ?: "😊") }
    var muted by remember { mutableStateOf(audio.isMuted) }

    var roomCode by remember { mutableStateOf<String?>(null) }
    var roomState by remember { mutableStateOf<DosukoiRoomState?>(null) }
    var joinCodeInput by remember { mutableStateOf("") }
    var dosukoiCharInput by remember { mutableStateOf("") }
    var wordInput by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }

    var alertTitle by remember { mutableStateOf<String?>(null) }
    var alertMessage by remember { mutableStateOf<String?>(null) }
    var showProfileDialog by remember { mutableStateOf(false) }
    var pendingActionAfterProfile by remember { mutableStateOf<(() -> Unit)?>(null) }
    var showPhraseMenu by remember { mutableStateOf(false) }
    var noticeBanner by remember { mutableStateOf<String?>(null) }
    var statusText by remember { mutableStateOf("") }

    var lastPhaseKey by remember { mutableStateOf("") }
    var lastPhraseSeq by remember { mutableStateOf(0L) }
    var previousAnswers by remember { mutableStateOf<Map<String, DosukoiAnswer>>(emptyMap()) }
    var nextRoundCountdownKey by remember { mutableStateOf("") }
    val visiblePhrases = remember { mutableStateListOf<VisiblePhraseItem>() }

    val activeGame = roomState?.gameData
    val isPlayingPhase = stage == DosukoiScreenStage.Playing &&
        activeGame?.phase in listOf(DosukoiPhase.DOSUKOI, DosukoiPhase.NUMBER, DosukoiPhase.WORD)
    GamePlayXp("dosukoi", isPlayingPhase, 90)

    fun showAlert(message: String, title: String = "お知らせ") {
        alertTitle = title
        alertMessage = message
    }

    fun flashNotice(message: String) {
        noticeBanner = message
    }

    LaunchedEffect(noticeBanner) {
        if (noticeBanner != null) {
            delay(2_200L)
            noticeBanner = null
        }
    }

    // 起動時に匿名認証をバックグラウンドで開始する。
    LaunchedEffect(Unit) {
        connection = DosukoiConnectionStatus.Connecting
        client.initialize()
            .onSuccess { connection = DosukoiConnectionStatus.Online }
            .onFailure { connection = DosukoiConnectionStatus.Offline }
    }

    // 画面破棄時に購読解除とルーム退出を行う。
    DisposableEffect(Unit) {
        onDispose {
            client.closeAsync(scope)
        }
    }

    fun handleIncomingRoomState(nextRoom: DosukoiRoomState) {
        val prevRoom = roomState
        val myId = client.peerId
        roomState = nextRoom
        val game = nextRoom.gameData
        val phase = game?.phase ?: DosukoiPhase.WAITING

        // 定型文の受信反映（最新3件・10秒表示）
        val nowMs = client.serverNowMs()
        val sortedPhrases = nextRoom.phrases.values.sortedBy { it.seq }
        for (msg in sortedPhrases) {
            if (msg.seq <= lastPhraseSeq) continue
            lastPhraseSeq = msg.seq
            val sender = nextRoom.players[msg.senderId] ?: continue
            val text = DosukoiRules.PHRASES.getOrNull(msg.choice) ?: continue
            if (msg.atMillis > 0L && nowMs - msg.atMillis < DosukoiRules.PHRASE_TTL_MS) {
                visiblePhrases.add(
                    VisiblePhraseItem(
                        seq = msg.seq,
                        senderName = sender.name,
                        text = text,
                        expiresAtMs = msg.atMillis + DosukoiRules.PHRASE_TTL_MS,
                    ),
                )
            }
        }
        while (visiblePhrases.size > 3) visiblePhrases.removeAt(0)

        if (phase == DosukoiPhase.WAITING) {
            stage = DosukoiScreenStage.Waiting
            lastPhaseKey = "${roomCode.orEmpty()}/waiting"
            previousAnswers = emptyMap()
            visiblePhrases.clear()
            showPhraseMenu = false
            return
        }

        stage = DosukoiScreenStage.Playing
        val phaseKey = "${roomCode.orEmpty()}/${game?.round.orEmpty()}/$phase/${if (phase == DosukoiPhase.DOSUKOI) game?.starter.orEmpty() else ""}"
        val changed = phaseKey != lastPhaseKey
        val promotedToHost = prevRoom != null && prevRoom.hostId != myId && nextRoom.hostId == myId
        lastPhaseKey = phaseKey

        if (changed) {
            when (phase) {
                DosukoiPhase.DOSUKOI -> {
                    dosukoiCharInput = ""
                    wordInput = ""
                    previousAnswers = emptyMap()
                    val starterName = nextRoom.players[game?.starter]?.name.orEmpty()
                    statusText = if (game?.starter == myId) {
                        "あなたの番です。ひらがな・カタカナで1文字を叫ぼう"
                    } else {
                        "$starterName さんが文字を選んでいます..."
                    }
                }
                DosukoiPhase.NUMBER -> {
                    audio.playDosukoiImpact()
                    statusText = "数字を選んでください"
                }
                DosukoiPhase.WORD -> {
                    wordInput = ""
                    audio.playKeywordFixed()
                    statusText = "早い者勝ち！条件に合う言葉を入力しよう"
                }
                DosukoiPhase.RESULT -> {
                    audio.playRoundEnd()
                    statusText = "次のラウンドへ"
                }
            }
        }

        val currentAnswers = game?.answers.orEmpty()
        if (phase == DosukoiPhase.WORD) {
            val myAnswers = currentAnswers.values.filter { it.peerId == myId }
            val hadApproved = previousAnswers.values.any { it.peerId == myId && it.status == "approved" }
            val hasApproved = myAnswers.any { it.status == "approved" }
            val justRejected = myAnswers.any { cur ->
                cur.status == "rejected" && previousAnswers[cur.id]?.status == "pending"
            }
            val pendingNow = myAnswers.any { it.status == "pending" }
            if (justRejected) audio.playRejected()
            if (hasApproved && !hadApproved) audio.playApproved()
            statusText = when {
                hasApproved -> "勝ち抜け！引き続き回答できます"
                pendingNow -> "投票待ち中も回答できます"
                justRejected -> "却下または同票です。別の言葉を入力してください"
                else -> "条件に合う言葉を入力しよう"
            }
        } else if (phase == DosukoiPhase.NUMBER) {
            val me = nextRoom.players[myId]
            statusText = if (me?.selectedNumber != null) "みんなの選択を待っています" else "数字を選んでください"
        }

        previousAnswers = currentAnswers

        // 結果画面で自分がホストなら3秒後に次ラウンドへ自動進行。
        if (phase == DosukoiPhase.RESULT && nextRoom.hostId == myId && (changed || promotedToHost)) {
            nextRoundCountdownKey = game?.round.orEmpty()
        } else if (phase != DosukoiPhase.RESULT) {
            nextRoundCountdownKey = ""
        }
    }

    // 結果フェーズのホスト自動進行タイマー。
    LaunchedEffect(nextRoundCountdownKey, roomState?.hostId) {
        val roundId = nextRoundCountdownKey
        if (roundId.isBlank()) return@LaunchedEffect
        val room = roomState ?: return@LaunchedEffect
        if (room.hostId != client.peerId) return@LaunchedEffect
        delay(3_000L)
        val latest = roomState
        if (latest?.hostId == client.peerId && latest.gameData?.phase == DosukoiPhase.RESULT && latest.gameData.round == roundId) {
            client.startGame(previousRound = roundId)
        }
    }

    // 定型文の期限切れ自動消去ループ。
    LaunchedEffect(visiblePhrases.size) {
        while (visiblePhrases.isNotEmpty()) {
            val nowMs = client.serverNowMs()
            visiblePhrases.removeAll { it.expiresAtMs <= nowMs }
            if (visiblePhrases.isEmpty()) break
            delay(350L)
        }
    }

    fun leaveRoomToMenu(notify: String? = null) {
        scope.launch {
            client.leaveRoom()
            roomCode = null
            roomState = null
            stage = DosukoiScreenStage.Menu
            joinCodeInput = ""
            dosukoiCharInput = ""
            wordInput = ""
            lastPhaseKey = ""
            lastPhraseSeq = 0L
            previousAnswers = emptyMap()
            visiblePhrases.clear()
            showPhraseMenu = false
            nextRoundCountdownKey = ""
            if (notify != null) showAlert(notify)
        }
    }

    fun ensureProfileThen(action: () -> Unit) {
        if (playerName.isNotBlank()) {
            action()
        } else {
            pendingActionAfterProfile = action
            showProfileDialog = true
        }
    }

    fun handleCreateRoom() {
        ensureProfileThen {
            if (busy) return@ensureProfileThen
            audio.playTap()
            busy = true
            scope.launch {
                runCatching {
                    client.createRoom(
                        name = playerName,
                        icon = playerAvatar,
                        scope = scope,
                        onState = ::handleIncomingRoomState,
                        onNetwork = { connection = it },
                        onRemoved = { leaveRoomToMenu("接続が切れました。ルームコードで再参加してください") },
                    )
                }.onSuccess { code ->
                    roomCode = code
                }.onFailure { err ->
                    connection = DosukoiConnectionStatus.Offline
                    showAlert(err.message ?: "ルーム作成に失敗しました", "接続エラー")
                }
                busy = false
            }
        }
    }

    fun handleJoinRoom(targetCode: String) {
        val cleaned = DosukoiRules.normalizeRoomCode(targetCode)
        if (cleaned.length != 6) {
            showAlert("6桁の英数字ルームコードを入力してください", "入力エラー")
            return
        }
        ensureProfileThen {
            if (busy) return@ensureProfileThen
            audio.playTap()
            busy = true
            scope.launch {
                runCatching {
                    client.joinRoom(
                        code = cleaned,
                        name = playerName,
                        icon = playerAvatar,
                        scope = scope,
                        onState = ::handleIncomingRoomState,
                        onNetwork = { connection = it },
                        onRemoved = { leaveRoomToMenu("接続が切れました。ルームコードで再参加してください") },
                    )
                }.onSuccess {
                    roomCode = cleaned
                }.onFailure { err ->
                    showAlert(err.message ?: "ルーム参加に失敗しました", "参加エラー")
                }
                busy = false
            }
        }
    }

    BackHandler {
        if (stage == DosukoiScreenStage.Menu) onBack() else leaveRoomToMenu()
    }

    val backgroundColor = if (isDark) Color(0xFF0A0E16) else Color(0xFFF3F5F9)

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(backgroundColor)
            .statusBarsPadding()
            .navigationBarsPadding()
            .imePadding()
            .testTag("dosukoi-native-screen"),
    ) {
        // 共通トップ HUD（静かな Liquid Glass 計器バー）
        DosukoiTopHud(
            connection = connection,
            hudLabel = when (stage) {
                DosukoiScreenStage.Menu -> "Dosukoi"
                DosukoiScreenStage.Waiting -> roomCode ?: "------"
                DosukoiScreenStage.Playing -> when (activeGame?.phase) {
                    DosukoiPhase.DOSUKOI -> "どすこい"
                    DosukoiPhase.NUMBER -> "数字選択"
                    DosukoiPhase.WORD -> "回答"
                    DosukoiPhase.RESULT -> "決着"
                    else -> roomCode ?: "対戦中"
                }
            },
            playerName = playerName,
            playerAvatar = playerAvatar,
            muted = muted,
            accent = accent,
            onBack = { if (stage == DosukoiScreenStage.Menu) onBack() else leaveRoomToMenu() },
            onToggleMute = {
                muted = audio.toggleMute()
                if (!muted) audio.playTap()
            },
            onOpenProfile = {
                audio.playTap()
                pendingActionAfterProfile = null
                showProfileDialog = true
            },
        )

        // 通知トースト
        AnimatedVisibility(
            visible = noticeBanner != null,
            enter = expandVertically() + fadeIn(tween(180, easing = DosukoiEaseOut)),
            exit = shrinkVertically() + fadeOut(tween(180, easing = DosukoiEaseOut)),
        ) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp, vertical = 4.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = noticeBanner.orEmpty(),
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier
                        .clip(CircleShape)
                        .liquidGlass(CircleShape)
                        .padding(horizontal = 16.dp, vertical = 8.dp),
                )
            }
        }

        // スクリーン切替ステージ
        AnimatedContent(
            targetState = stage,
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f),
            transitionSpec = {
                (fadeIn(tween(260, easing = DosukoiEaseOut)) + slideInVertically(tween(280, easing = DosukoiEaseOut)) { it / 18 }) togetherWith
                    (fadeOut(tween(180, easing = DosukoiEaseOut)) + slideOutVertically(tween(200, easing = DosukoiEaseOut)) { -it / 24 })
            },
            label = "どすこい画面遷移",
        ) { targetStage ->
            when (targetStage) {
                DosukoiScreenStage.Menu -> DosukoiMenuStage(
                    joinCode = joinCodeInput,
                    onJoinCodeChange = { joinCodeInput = DosukoiRules.normalizeRoomCode(it) },
                    busy = busy,
                    accent = accent,
                    onCreateRoom = ::handleCreateRoom,
                    onJoinRoom = { handleJoinRoom(joinCodeInput) },
                    onPasteCode = {
                        val cb = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                        val pasted = cb.primaryClip?.takeIf { it.itemCount > 0 }
                            ?.getItemAt(0)?.coerceToText(context)?.toString().orEmpty()
                        val normalized = DosukoiRules.normalizeRoomCode(pasted)
                        if (normalized.length == 6) {
                            joinCodeInput = normalized
                            audio.playTap()
                            flashNotice("コードを貼り付けました")
                        } else {
                            showAlert("英数字6文字のルームコードをコピーしてください")
                        }
                    },
                )

                DosukoiScreenStage.Waiting -> {
                    val room = roomState
                    val playersList = room?.players?.values?.sortedBy { it.peerId }.orEmpty()
                    val isHost = room?.hostId == client.peerId
                    DosukoiWaitingStage(
                        roomCode = roomCode.orEmpty(),
                        players = playersList,
                        hostId = room?.hostId.orEmpty(),
                        isHost = isHost,
                        accent = accent,
                        busy = busy,
                        onCopyCode = {
                            val code = roomCode ?: return@DosukoiWaitingStage
                            copyText(context, "dosukoi-room-code", code)
                            audio.playTap()
                            flashNotice("ルームコードをコピーしました")
                        },
                        onLeave = {
                            audio.playTap()
                            leaveRoomToMenu()
                        },
                        onStartGame = {
                            audio.playTap()
                            scope.launch {
                                busy = true
                                client.startGame()
                                busy = false
                            }
                        },
                    )
                }

                DosukoiScreenStage.Playing -> {
                    val room = roomState
                    val game = room?.gameData
                    if (room != null && game != null) {
                        DosukoiArenaStage(
                            roomCode = roomCode.orEmpty(),
                            room = room,
                            game = game,
                            myPeerId = client.peerId,
                            statusText = statusText,
                            accent = accent,
                            okColor = okColor,
                            warnColor = warnColor,
                            errColor = errColor,
                            dosukoiCharInput = dosukoiCharInput,
                            onDosukoiCharChange = { raw ->
                                dosukoiCharInput = DosukoiRules.normalizeWordInput(raw, maxLength = 1)
                            },
                            onRandomChar = {
                                dosukoiCharInput = DosukoiRules.ALLOWED_CHARS.random()
                                audio.playTap()
                            },
                            onSubmitDosukoi = {
                                val char = DosukoiRules.normalizeWordInput(dosukoiCharInput).take(1)
                                val err = DosukoiRules.validateDosukoiChar(char)
                                if (err != null) {
                                    showAlert(err)
                                    return@DosukoiArenaStage
                                }
                                audio.playDosukoiImpact()
                                val round = game.round
                                scope.launch {
                                    client.change { r, g, id ->
                                        if (g == null || g.round != round || g.phase != DosukoiPhase.DOSUKOI || g.starter != id) {
                                            return@change null
                                        }
                                        r.copy(gameData = g.copy(char = char, phase = DosukoiPhase.NUMBER))
                                    }
                                }
                            },
                            onSelectNumber = { num ->
                                audio.playNumberSelect()
                                val round = game.round
                                scope.launch {
                                    client.change { r, g, id ->
                                        if (g == null || g.round != round || g.phase != DosukoiPhase.NUMBER) {
                                            return@change null
                                        }
                                        val nextNums = g.numbers.toMutableMap().apply { put(id, num) }
                                        r.copy(gameData = g.copy(numbers = nextNums))
                                    }
                                }
                            },
                            wordInput = wordInput,
                            onWordInputChange = { raw ->
                                val limit = game.total.takeIf { it > 0 }
                                wordInput = DosukoiRules.normalizeWordInput(raw, maxLength = limit)
                            },
                            onSubmitWord = {
                                val word = DosukoiRules.normalizeWordInput(wordInput)
                                val err = DosukoiRules.validateAnswerWord(
                                    word = word,
                                    requiredChar = game.char,
                                    requiredLength = game.total,
                                    answers = game.answers.values,
                                    departedWords = game.departedWords,
                                    rejectedWords = room.rejectedWords,
                                )
                                if (err != null) {
                                    showAlert(err)
                                    return@DosukoiArenaStage
                                }
                                audio.playWordSubmit()
                                val submitted = word
                                wordInput = ""
                                val round = game.round
                                val key = DosukoiRules.newId()
                                scope.launch {
                                    val ok = client.change { r, g, id ->
                                        if (g == null || g.round != round || g.phase != DosukoiPhase.WORD) return@change null
                                        if (submitted.length != g.total || !DosukoiRules.wordKey(submitted).startsWith(DosukoiRules.wordKey(g.char))) {
                                            return@change null
                                        }
                                        if (DosukoiRules.wasRejected(submitted, r.rejectedWords) ||
                                            DosukoiRules.alreadyUsed(submitted, g.answers.values, g.departedWords)
                                        ) {
                                            return@change null
                                        }
                                        val nextSeq = (g.answerSequence ?: g.answers.values.maxOfOrNull { it.timestamp } ?: -1L) + 1L
                                        val nextAns = g.answers.toMutableMap().apply {
                                            put(key, DosukoiAnswer(id = key, peerId = id, word = submitted, status = "pending", timestamp = nextSeq))
                                        }
                                        r.copy(gameData = g.copy(answerSequence = nextSeq, answers = nextAns))
                                    }
                                    if (!ok && wordInput.isEmpty()) {
                                        wordInput = submitted
                                        statusText = "「$submitted」を提出できませんでした"
                                    }
                                }
                            },
                            onWithdrawAnswer = { answerId ->
                                val round = game.round
                                scope.launch {
                                    val ok = client.change { r, g, id ->
                                        if (g == null || g.round != round || g.phase != DosukoiPhase.WORD) return@change null
                                        val ans = g.answers[answerId] ?: return@change null
                                        if (ans.peerId != id || ans.status != "pending") return@change null
                                        val nextDep = g.departedWords.toMutableMap().apply { put(answerId, ans.word) }
                                        val nextAns = g.answers.toMutableMap().apply { remove(answerId) }
                                        r.copy(gameData = g.copy(answers = nextAns, departedWords = nextDep))
                                    }
                                    if (ok) flashNotice("回答を取り消しました")
                                }
                            },
                            onCastVote = { answerId, voteType ->
                                audio.playTap()
                                val round = game.round
                                scope.launch {
                                    client.change { r, g, id ->
                                        if (g == null || g.round != round || g.phase != DosukoiPhase.WORD) return@change null
                                        val ans = g.answers[answerId] ?: return@change null
                                        val queueHead = DosukoiRules.voteQueue(g.answers.values, id).firstOrNull()
                                        if (queueHead?.id != answerId) return@change null
                                        val nextVotes = ans.votes.toMutableMap().apply { put(id, voteType) }
                                        val nextAns = g.answers.toMutableMap().apply { put(answerId, ans.copy(votes = nextVotes)) }
                                        r.copy(gameData = g.copy(answers = nextAns))
                                    }
                                }
                            },
                            onSearchWord = { queryWord ->
                                runCatching {
                                    val uri = Uri.parse("https://www.google.com/search?q=${Uri.encode(queryWord)}")
                                    context.startActivity(Intent(Intent.ACTION_VIEW, uri))
                                }
                            },
                            visiblePhrases = visiblePhrases.toList(),
                            showPhraseMenu = showPhraseMenu,
                            onTogglePhraseMenu = { showPhraseMenu = !showPhraseMenu },
                            onSendPhrase = { choiceIdx ->
                                showPhraseMenu = false
                                audio.playTap()
                                scope.launch {
                                    val ok = client.change { r, g, id ->
                                        if (r.gameStatus != "playing" || g == null) return@change null
                                        val seq = r.phraseSequence + 1L
                                        val nextPhrases = r.phrases.toMutableMap().apply {
                                            put(
                                                "m${seq % 5}",
                                                DosukoiPhraseMessage(
                                                    seq = seq,
                                                    choice = choiceIdx,
                                                    senderId = id,
                                                    atMillis = client.serverNowMs(),
                                                ),
                                            )
                                        }
                                        r.copy(phraseSequence = seq, phrases = nextPhrases)
                                    }
                                    if (!ok) flashNotice("送信できませんでした")
                                }
                            },
                            onCopyCode = {
                                val code = roomCode ?: return@DosukoiArenaStage
                                copyText(context, "dosukoi-room-code", code)
                                audio.playTap()
                                flashNotice("ルームコードをコピーしました")
                            },
                            onExit = {
                                audio.playTap()
                                leaveRoomToMenu()
                            },
                        )
                    }
                }
            }
        }
    }

    // プロフィール設定ダイアログ
    if (showProfileDialog) {
        DosukoiProfileDialog(
            initialName = playerName,
            initialAvatar = playerAvatar,
            accent = accent,
            onDismiss = {
                showProfileDialog = false
                pendingActionAfterProfile = null
            },
            onSave = { newName, newAvatar ->
                val trimmed = newName.trim().take(15)
                if (trimmed.isEmpty()) {
                    showAlert("名前を入力してください", "入力エラー")
                    return@DosukoiProfileDialog
                }
                playerName = trimmed
                playerAvatar = newAvatar
                profileStore.saveName(trimmed)
                avatarPrefs.edit().putString("avatar", newAvatar).apply()
                audio.playApproved()
                showProfileDialog = false
                val followUp = pendingActionAfterProfile
                pendingActionAfterProfile = null
                if (followUp != null) {
                    followUp()
                } else {
                    flashNotice("名前を「$trimmed」に設定しました")
                }
            },
        )
    }

    // お知らせ・エラーダイアログ
    if (alertMessage != null) {
        Dialog(onDismissRequest = { alertMessage = null }) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .liquidGlass(RoundedCornerShape(24.dp))
                    .padding(22.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Text(
                    text = alertTitle ?: "お知らせ",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                )
                Text(
                    text = alertMessage.orEmpty(),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                GlassButton(
                    onClick = { alertMessage = null },
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(16.dp),
                ) {
                    Text("OK", fontWeight = FontWeight.SemiBold)
                }
            }
        }
    }
}

/** トップ共通 HUD（戻る・接続状態・ミュート・プロフィール）。 */
@Composable
private fun DosukoiTopHud(
    connection: DosukoiConnectionStatus,
    hudLabel: String,
    playerName: String,
    playerAvatar: String,
    muted: Boolean,
    accent: Color,
    onBack: () -> Unit,
    onToggleMute: () -> Unit,
    onOpenProfile: () -> Unit,
) {
    val dotColor = when (connection) {
        DosukoiConnectionStatus.Online -> Color(0xFF34D399)
        DosukoiConnectionStatus.Connecting, DosukoiConnectionStatus.Reconnecting -> Color(0xFFFBBF24)
        DosukoiConnectionStatus.Offline -> Color(0xFFF87171)
    }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        GlassBackButton(onClick = onBack, size = 42.dp)

        // 中央ステータスバッジ
        Row(
            modifier = Modifier
                .weight(1f)
                .height(40.dp)
                .clip(CircleShape)
                .liquidGlass(CircleShape)
                .padding(horizontal = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.Center,
        ) {
            Box(
                modifier = Modifier
                    .size(8.dp)
                    .clip(CircleShape)
                    .background(dotColor),
            )
            Spacer(Modifier.width(8.dp))
            Text(
                text = when (connection) {
                    DosukoiConnectionStatus.Reconnecting -> "再接続中"
                    else -> hudLabel
                },
                style = MaterialTheme.typography.labelLarge.copy(fontFeatureSettings = "tnum"),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }

        // サウンド切替
        Box(
            modifier = Modifier
                .size(42.dp)
                .clip(CircleShape)
                .liquidGlass(CircleShape)
                .clickable(onClick = onToggleMute),
            contentAlignment = Alignment.Center,
        ) {
            DosukoiSoundIcon(
                muted = muted,
                color = MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.size(18.dp),
            )
        }

        // プロフィール切替
        val unset = playerName.isBlank()
        Row(
            modifier = Modifier
                .height(42.dp)
                .clip(CircleShape)
                .liquidGlass(CircleShape)
                .then(
                    if (unset) Modifier.border(1.dp, accent.copy(alpha = 0.7f), CircleShape) else Modifier,
                )
                .clickable(onClick = onOpenProfile)
                .padding(horizontal = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Text(text = if (unset) "名" else playerAvatar, fontSize = 14.sp, color = if (unset) accent else Color.Unspecified)
            Text(
                text = if (unset) "設定" else playerName,
                style = MaterialTheme.typography.labelMedium,
                color = if (unset) accent else MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

/** スクリーン1: メニュー（ルーム作成・6桁コード参加）。 */
@Composable
private fun DosukoiMenuStage(
    joinCode: String,
    onJoinCodeChange: (String) -> Unit,
    busy: Boolean,
    accent: Color,
    onCreateRoom: () -> Unit,
    onJoinRoom: () -> Unit,
    onPasteCode: () -> Unit,
) {
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(horizontal = 20.dp, vertical = 20.dp),
        verticalArrangement = Arrangement.spacedBy(20.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        item {
            Spacer(Modifier.height(16.dp))
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Text(
                    text = "DOSUKOI",
                    style = MaterialTheme.typography.displaySmall.copy(
                        fontWeight = FontWeight.SemiBold,
                        letterSpacing = (-1).sp,
                    ),
                    color = MaterialTheme.colorScheme.onSurface,
                )
                Text(
                    text = "言葉と数字のリアルタイム対戦",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Spacer(Modifier.height(8.dp))
        }

        item {
            DosukoiPressCard(
                enabled = !busy,
                onClick = onCreateRoom,
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("dosukoi-create-room"),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(
                            text = "ルームを作る",
                            style = MaterialTheme.typography.titleLarge,
                            fontWeight = FontWeight.SemiBold,
                        )
                        Text(
                            text = "コードを発行して最大10人で対戦",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    Box(
                        modifier = Modifier
                            .size(44.dp)
                            .clip(CircleShape)
                            .background(accent.copy(alpha = 0.16f)),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text("+", fontSize = 24.sp, fontWeight = FontWeight.Medium, color = accent)
                    }
                }
            }
        }

        item {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .liquidGlass(RoundedCornerShape(24.dp))
                    .padding(22.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text(
                        text = "ルームに参加",
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.SemiBold,
                    )
                    GlassOutlinedButton(
                        onClick = onPasteCode,
                        enabled = !busy,
                        shape = RoundedCornerShape(12.dp),
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                    ) {
                        Text("貼り付け", style = MaterialTheme.typography.labelMedium)
                    }
                }

                DosukoiSlotInput(
                    value = joinCode,
                    onValueChange = onJoinCodeChange,
                    slotCount = 6,
                    accent = accent,
                    uppercaseAscii = true,
                    imeAction = ImeAction.Go,
                    onDone = onJoinRoom,
                )

                GlassButton(
                    onClick = onJoinRoom,
                    enabled = !busy && joinCode.length == 6,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(52.dp)
                        .testTag("dosukoi-join-room"),
                    shape = RoundedCornerShape(16.dp),
                ) {
                    if (busy) {
                        CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
                    } else {
                        Text("参加する", fontWeight = FontWeight.SemiBold)
                    }
                }
            }
        }
    }
}

/** スクリーン2: 待機室（WordRelay しりとりバトン演出・ルームコード・メンバー一覧）。 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun DosukoiWaitingStage(
    roomCode: String,
    players: List<DosukoiPlayer>,
    hostId: String,
    isHost: Boolean,
    accent: Color,
    busy: Boolean,
    onCopyCode: () -> Unit,
    onLeave: () -> Unit,
    onStartGame: () -> Unit,
) {
    val isDark = LocalEssentialDark.current
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(horizontal = 20.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        // 主役: WordRelay ネイティブ Canvas しりとり文字バトン
        item {
            WordRelayCanvas(
                memberCount = players.size,
                isDark = isDark,
                accent = accent,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(148.dp)
                    .clip(RoundedCornerShape(24.dp))
                    .liquidGlass(RoundedCornerShape(24.dp)),
            )
        }

        // ルームコード表示 & コピー
        item {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(22.dp))
                    .liquidGlass(RoundedCornerShape(22.dp))
                    .clickable(onClick = onCopyCode)
                    .padding(horizontal = 20.dp, vertical = 18.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(
                        text = "ルームコード",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Text(
                        text = roomCode.ifBlank { "------" },
                        style = MaterialTheme.typography.headlineMedium.copy(
                            fontFeatureSettings = "tnum",
                            letterSpacing = 4.sp,
                            fontWeight = FontWeight.SemiBold,
                        ),
                        color = accent,
                    )
                }
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(12.dp))
                        .background(MaterialTheme.colorScheme.onSurface.copy(alpha = 0.08f))
                        .padding(horizontal = 12.dp, vertical = 8.dp),
                ) {
                    Text("コピー", style = MaterialTheme.typography.labelMedium)
                }
            }
        }

        // 参加メンバー
        item {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .liquidGlass(RoundedCornerShape(22.dp))
                    .padding(18.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text("メンバー", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                    Text(
                        text = "${players.size}/${DosukoiRules.MAX_PLAYERS}",
                        style = MaterialTheme.typography.labelMedium.copy(fontFeatureSettings = "tnum"),
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    players.forEach { p ->
                        Row(
                            modifier = Modifier
                                .clip(CircleShape)
                                .background(MaterialTheme.colorScheme.onSurface.copy(alpha = 0.08f))
                                .padding(horizontal = 12.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            Text(p.icon, fontSize = 15.sp)
                            Text(p.name, style = MaterialTheme.typography.bodyMedium, maxLines = 1)
                            if (p.peerId == hostId) {
                                Text(
                                    text = "HOST",
                                    style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
                                    color = accent,
                                )
                            }
                        }
                    }
                }
            }
        }

        // アクションボタン
        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                GlassOutlinedButton(
                    onClick = onLeave,
                    modifier = Modifier
                        .weight(1f)
                        .height(52.dp),
                    shape = RoundedCornerShape(16.dp),
                ) {
                    Text("退出する")
                }
                if (isHost) {
                    GlassButton(
                        onClick = onStartGame,
                        enabled = !busy && players.size >= 2,
                        modifier = Modifier
                            .weight(1.4f)
                            .height(52.dp),
                        shape = RoundedCornerShape(16.dp),
                    ) {
                        Text(
                            text = if (players.size < 2) "2人以上で開始" else "GAME START",
                            fontWeight = FontWeight.SemiBold,
                        )
                    }
                }
            }
        }
    }
}

/** スクリーン3: 対戦アリーナ（4フェーズ・状態ストリップ・投票キュー・定型文）。 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun DosukoiArenaStage(
    roomCode: String,
    room: DosukoiRoomState,
    game: DosukoiGameData,
    myPeerId: String,
    statusText: String,
    accent: Color,
    okColor: Color,
    warnColor: Color,
    errColor: Color,
    dosukoiCharInput: String,
    onDosukoiCharChange: (String) -> Unit,
    onRandomChar: () -> Unit,
    onSubmitDosukoi: () -> Unit,
    onSelectNumber: (Int) -> Unit,
    wordInput: String,
    onWordInputChange: (String) -> Unit,
    onSubmitWord: () -> Unit,
    onWithdrawAnswer: (String) -> Unit,
    onCastVote: (String, String) -> Unit,
    onSearchWord: (String) -> Unit,
    visiblePhrases: List<VisiblePhraseItem>,
    showPhraseMenu: Boolean,
    onTogglePhraseMenu: () -> Unit,
    onSendPhrase: (Int) -> Unit,
    onCopyCode: () -> Unit,
    onExit: () -> Unit,
) {
    val players = remember(room.players) { room.players.values.sortedBy { it.peerId } }
    val me = room.players[myPeerId]
    val sortedForStrip = remember(players) {
        players.sortedBy { if (it.hasSubmittedWord) 1 else 0 }
    }
    val latestAnswerByPeer = remember(game.answers) {
        val map = HashMap<String, DosukoiAnswer>()
        game.answers.values.forEach { ans ->
            if (ans.status == "rejected") return@forEach
            val prev = map[ans.peerId]
            if (prev == null || ans.timestamp > prev.timestamp) map[ans.peerId] = ans
        }
        map
    }
    val voteQueue = remember(game.answers, myPeerId) {
        DosukoiRules.voteQueue(game.answers.values, myPeerId)
    }
    val nextVoteId = voteQueue.firstOrNull()?.id
    val displayAnswers = remember(game.answers) {
        DosukoiRules.sortAnswersForDisplay(game.answers.values)
    }

    Column(modifier = Modifier.fillMaxSize()) {
        // 上部マッチバー + ステータス
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(
                    text = roomCode,
                    style = MaterialTheme.typography.labelLarge.copy(
                        fontFeatureSettings = "tnum",
                        letterSpacing = 1.5.sp,
                        fontWeight = FontWeight.SemiBold,
                    ),
                    color = accent,
                    modifier = Modifier
                        .clip(CircleShape)
                        .liquidGlass(CircleShape)
                        .clickable(onClick = onCopyCode)
                        .padding(horizontal = 12.dp, vertical = 6.dp),
                )
                Text(
                    text = statusText,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                Text(
                    text = "定型文",
                    style = MaterialTheme.typography.labelMedium,
                    modifier = Modifier
                        .clip(CircleShape)
                        .liquidGlass(CircleShape)
                        .clickable(onClick = onTogglePhraseMenu)
                        .padding(horizontal = 10.dp, vertical = 6.dp),
                )
                Text(
                    text = "退出",
                    style = MaterialTheme.typography.labelMedium,
                    color = errColor,
                    modifier = Modifier
                        .clip(CircleShape)
                        .liquidGlass(CircleShape)
                        .clickable(onClick = onExit)
                        .padding(horizontal = 10.dp, vertical = 6.dp),
                )
            }

            // 定型文メニュー（開閉連動）
            AnimatedVisibility(visible = showPhraseMenu) {
                FlowRow(
                    modifier = Modifier
                        .fillMaxWidth()
                        .liquidGlass(RoundedCornerShape(16.dp))
                        .padding(10.dp),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    DosukoiRules.PHRASES.forEachIndexed { idx, phrase ->
                        Text(
                            text = if (idx == 4) "なんで負け..." else phrase,
                            style = MaterialTheme.typography.labelSmall,
                            modifier = Modifier
                                .clip(RoundedCornerShape(10.dp))
                                .background(MaterialTheme.colorScheme.onSurface.copy(alpha = 0.08f))
                                .clickable { onSendPhrase(idx) }
                                .padding(horizontal = 10.dp, vertical = 7.dp),
                        )
                    }
                }
            }

            // 受信定型文ティッカー
            AnimatedVisibility(visible = visiblePhrases.isNotEmpty()) {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    visiblePhrases.forEach { msg ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(12.dp))
                                .background(MaterialTheme.colorScheme.onSurface.copy(alpha = 0.07f))
                                .padding(horizontal = 10.dp, vertical = 6.dp),
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                text = msg.senderName,
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = FontWeight.SemiBold,
                                color = accent,
                            )
                            Text(
                                text = msg.text,
                                style = MaterialTheme.typography.bodySmall,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }
            }

            // プレイヤー状態ストリップ
            LazyRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                items(sortedForStrip, key = { it.peerId }) { player ->
                    val ans = if (game.phase == DosukoiPhase.WORD || game.phase == DosukoiPhase.RESULT) {
                        latestAnswerByPeer[player.peerId]
                    } else null
                    val dotColor = when {
                        game.phase == DosukoiPhase.DOSUKOI && player.peerId == game.starter -> warnColor
                        game.phase == DosukoiPhase.NUMBER && player.selectedNumber != null -> okColor
                        player.hasSubmittedWord -> okColor
                        else -> MaterialTheme.colorScheme.onSurface.copy(alpha = 0.28f)
                    }
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        Row(
                            modifier = Modifier
                                .clip(CircleShape)
                                .liquidGlass(CircleShape)
                                .padding(horizontal = 10.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(7.dp)
                                    .clip(CircleShape)
                                    .background(dotColor),
                            )
                            Text(
                                text = player.name,
                                style = MaterialTheme.typography.labelMedium,
                                maxLines = 1,
                            )
                        }
                        if (ans != null) {
                            Text(
                                text = ans.word,
                                style = MaterialTheme.typography.labelSmall,
                                color = if (ans.status == "approved") okColor else warnColor,
                                maxLines = 1,
                                modifier = Modifier
                                    .clip(RoundedCornerShape(8.dp))
                                    .background(
                                        (if (ans.status == "approved") okColor else warnColor).copy(alpha = 0.14f),
                                    )
                                    .padding(horizontal = 8.dp, vertical = 2.dp),
                            )
                        }
                    }
                }
            }
        }

        Spacer(Modifier.height(10.dp))

        // フェーズ本体 + 回答ログ
        LazyColumn(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f),
            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 6.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            item(key = "phase-card") {
                AnimatedContent(
                    targetState = game.phase,
                    transitionSpec = {
                        (fadeIn(tween(240, easing = DosukoiEaseOut)) + slideInVertically(tween(260, easing = DosukoiEaseOut)) { it / 16 }) togetherWith
                            (fadeOut(tween(160, easing = DosukoiEaseOut)) + slideOutVertically(tween(180, easing = DosukoiEaseOut)) { -it / 24 })
                    },
                    label = "どすこいフェーズ切替",
                ) { phase ->
                    when (phase) {
                        DosukoiPhase.DOSUKOI -> {
                            val isStarter = game.starter == myPeerId
                            val starterName = room.players[game.starter]?.name ?: "---"
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .liquidGlass(RoundedCornerShape(24.dp))
                                    .padding(22.dp),
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(16.dp),
                            ) {
                                Text(
                                    text = "どすこい",
                                    style = MaterialTheme.typography.headlineMedium,
                                    fontWeight = FontWeight.SemiBold,
                                    color = accent,
                                )
                                if (isStarter) {
                                    DosukoiSlotInput(
                                        value = dosukoiCharInput,
                                        onValueChange = onDosukoiCharChange,
                                        slotCount = 1,
                                        accent = accent,
                                        uppercaseAscii = false,
                                        imeAction = ImeAction.Go,
                                        onDone = onSubmitDosukoi,
                                        slotHeight = 96.dp,
                                    )
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                                    ) {
                                        GlassOutlinedButton(
                                            onClick = onRandomChar,
                                            modifier = Modifier
                                                .weight(1f)
                                                .height(50.dp),
                                            shape = RoundedCornerShape(16.dp),
                                        ) {
                                            Text("ランダム")
                                        }
                                        GlassButton(
                                            onClick = onSubmitDosukoi,
                                            modifier = Modifier
                                                .weight(1.4f)
                                                .height(50.dp),
                                            shape = RoundedCornerShape(16.dp),
                                        ) {
                                            Text("叫ぶ", fontWeight = FontWeight.SemiBold)
                                        }
                                    }
                                } else {
                                    Text(
                                        text = starterName,
                                        style = MaterialTheme.typography.headlineSmall,
                                        fontWeight = FontWeight.SemiBold,
                                    )
                                    CircularProgressIndicator(
                                        modifier = Modifier.size(24.dp),
                                        strokeWidth = 2.5.dp,
                                        color = accent,
                                    )
                                }
                            }
                        }

                        DosukoiPhase.NUMBER -> {
                            val range = DosukoiRules.numberRangeForPlayerCount(players.size)
                            val myNum = me?.selectedNumber
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .liquidGlass(RoundedCornerShape(24.dp))
                                    .padding(22.dp),
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(16.dp),
                            ) {
                                Text(
                                    text = "頭文字「${game.char}」",
                                    style = MaterialTheme.typography.titleLarge,
                                    fontWeight = FontWeight.SemiBold,
                                    color = accent,
                                )
                                FlowRow(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(10.dp, Alignment.CenterHorizontally),
                                    verticalArrangement = Arrangement.spacedBy(10.dp),
                                ) {
                                    for (n in range) {
                                        val selected = myNum == n
                                        DosukoiNumberMedal(
                                            number = n,
                                            selected = selected,
                                            accent = accent,
                                            onClick = { onSelectNumber(n) },
                                        )
                                    }
                                }
                            }
                        }

                        DosukoiPhase.WORD -> {
                            val len = wordInput.length.coerceAtMost(game.total.coerceAtLeast(1))
                            val matched = game.total > 0 && len == game.total
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .liquidGlass(RoundedCornerShape(24.dp))
                                    .padding(20.dp),
                                verticalArrangement = Arrangement.spacedBy(14.dp),
                            ) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                                ) {
                                    ConditionPill("頭文字", game.char, accent, Modifier.weight(1f))
                                    ConditionPill("文字数", "${game.total}", accent, Modifier.weight(1f))
                                }

                                DosukoiSlotInput(
                                    value = wordInput,
                                    onValueChange = onWordInputChange,
                                    slotCount = game.total.coerceIn(1, 16),
                                    accent = accent,
                                    uppercaseAscii = false,
                                    imeAction = ImeAction.Send,
                                    onDone = onSubmitWord,
                                )

                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                                ) {
                                    Text(
                                        text = "$len/${game.total}",
                                        style = MaterialTheme.typography.titleMedium.copy(
                                            fontFeatureSettings = "tnum",
                                            fontWeight = FontWeight.SemiBold,
                                        ),
                                        color = if (matched) okColor else MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                    GlassButton(
                                        onClick = onSubmitWord,
                                        enabled = wordInput.isNotEmpty(),
                                        modifier = Modifier
                                            .weight(1f)
                                            .height(50.dp),
                                        shape = RoundedCornerShape(16.dp),
                                    ) {
                                        Text("提出", fontWeight = FontWeight.SemiBold)
                                    }
                                }
                            }
                        }

                        DosukoiPhase.RESULT -> {
                            val progress = remember(game.round) { Animatable(1f) }
                            LaunchedEffect(game.round) {
                                progress.snapTo(1f)
                                progress.animateTo(0f, tween(3_000, easing = LinearEasing))
                            }
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .liquidGlass(RoundedCornerShape(24.dp))
                                    .padding(24.dp),
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(14.dp),
                            ) {
                                Text(
                                    text = if (game.loserId.isNotBlank()) "${game.loserName} さんの負け" else "全員勝ち抜け",
                                    style = MaterialTheme.typography.headlineSmall,
                                    fontWeight = FontWeight.SemiBold,
                                    color = accent,
                                    textAlign = TextAlign.Center,
                                )
                                Box(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .height(6.dp)
                                        .clip(CircleShape)
                                        .background(MaterialTheme.colorScheme.onSurface.copy(alpha = 0.12f)),
                                ) {
                                    Box(
                                        modifier = Modifier
                                            .fillMaxWidth(progress.value.coerceIn(0f, 1f))
                                            .fillMaxHeight()
                                            .clip(CircleShape)
                                            .background(accent),
                                    )
                                }
                            }
                        }

                        else -> Unit
                    }
                }
            }

            // 回答ログ & 投票キュー（word / result フェーズ）
            if (game.phase == DosukoiPhase.WORD || game.phase == DosukoiPhase.RESULT) {
                if (displayAnswers.isEmpty()) {
                    item(key = "answers-empty") {
                        Text(
                            text = "回答を待っています",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            textAlign = TextAlign.Center,
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = 18.dp),
                        )
                    }
                } else {
                    itemsIndexed(displayAnswers, key = { _, ans -> ans.id }) { _, entry ->
                        val authorName = room.players[entry.peerId]?.name ?: "Player"
                        val isMe = entry.peerId == myPeerId
                        val isApproved = entry.status == "approved"
                        val hasVoted = myPeerId in entry.votes
                        val queueIdx = voteQueue.indexOfFirst { it.id == entry.id }

                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .liquidGlass(RoundedCornerShape(18.dp))
                                .padding(horizontal = 14.dp, vertical = 12.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = entry.word,
                                        style = MaterialTheme.typography.titleMedium,
                                        fontWeight = FontWeight.SemiBold,
                                    )
                                    Text(
                                        text = authorName,
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                                Text(
                                    text = "${entry.approvals.size}/${entry.rejections.size}",
                                    style = MaterialTheme.typography.labelMedium.copy(fontFeatureSettings = "tnum"),
                                    color = if (isApproved) okColor else warnColor,
                                )
                                Text(
                                    text = "検索",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(10.dp))
                                        .background(MaterialTheme.colorScheme.onSurface.copy(alpha = 0.08f))
                                        .clickable { onSearchWord(entry.word) }
                                        .padding(horizontal = 8.dp, vertical = 5.dp),
                                )
                            }

                            if (game.phase == DosukoiPhase.WORD && isMe && entry.status == "pending") {
                                GlassOutlinedButton(
                                    onClick = { onWithdrawAnswer(entry.id) },
                                    modifier = Modifier.fillMaxWidth(),
                                    shape = RoundedCornerShape(12.dp),
                                    contentPadding = PaddingValues(vertical = 6.dp),
                                ) {
                                    Text("取り消す", style = MaterialTheme.typography.labelMedium)
                                }
                            } else if (game.phase == DosukoiPhase.WORD && !isMe && entry.status == "pending") {
                                if (entry.id == nextVoteId) {
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    ) {
                                        Box(
                                            modifier = Modifier
                                                .weight(1f)
                                                .height(40.dp)
                                                .clip(RoundedCornerShape(12.dp))
                                                .background(okColor.copy(alpha = 0.16f))
                                                .clickable { onCastVote(entry.id, "approve") },
                                            contentAlignment = Alignment.Center,
                                        ) {
                                            Text("承認", color = okColor, fontWeight = FontWeight.SemiBold, style = MaterialTheme.typography.labelLarge)
                                        }
                                        Box(
                                            modifier = Modifier
                                                .weight(1f)
                                                .height(40.dp)
                                                .clip(RoundedCornerShape(12.dp))
                                                .background(errColor.copy(alpha = 0.16f))
                                                .clickable { onCastVote(entry.id, "reject") },
                                            contentAlignment = Alignment.Center,
                                        ) {
                                            Text("却下", color = errColor, fontWeight = FontWeight.SemiBold, style = MaterialTheme.typography.labelLarge)
                                        }
                                    }
                                } else {
                                    Text(
                                        text = if (hasVoted) "投票済み" else "投票待ち・${queueIdx + 1}番目",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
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

/** 待機室の主役演出：WordRelay しりとり文字バトン（タップ／左右スワイプ追従ネイティブ Canvas）。 */
@Composable
private fun WordRelayCanvas(
    memberCount: Int,
    isDark: Boolean,
    accent: Color,
    modifier: Modifier = Modifier,
) {
    val words = remember { listOf("いなずま", "まつり", "りゅう", "うずしお", "おおかみ", "みらい") }
    var currentIndex by remember { mutableIntStateOf(0) }
    var direction by remember { mutableIntStateOf(1) }
    var dragProgress by remember { mutableFloatStateOf(0f) }
    var isDragging by remember { mutableStateOf(false) }
    val animProgress = remember { Animatable(0f) }
    val scope = rememberCoroutineScope()

    val cream = if (isDark) android.graphics.Color.rgb(255, 245, 222) else android.graphics.Color.rgb(24, 28, 36)
    val coral = android.graphics.Color.rgb((accent.red * 255).toInt(), (accent.green * 255).toInt(), (accent.blue * 255).toInt())
    val ink = if (isDark) android.graphics.Color.rgb(20, 22, 28) else android.graphics.Color.rgb(225, 230, 240)
    val density = LocalDensity.current
    val textPaint = remember {
        android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
            textAlign = android.graphics.Paint.Align.CENTER
            isFakeBoldText = true
        }
    }

    LaunchedEffect(currentIndex, isDragging) {
        if (isDragging) return@LaunchedEffect
        delay(3_100L)
        if (!isDragging) {
            direction = 1
            animProgress.snapTo(0f)
            animProgress.animateTo(1f, tween(760, easing = DosukoiEaseOut))
            currentIndex = (currentIndex + 1) % words.size
            animProgress.snapTo(0f)
        }
    }

    val p = if (isDragging) dragProgress else animProgress.value
    Canvas(
        modifier = modifier
            .pointerInput(currentIndex) {
                detectHorizontalDragGestures(
                    onDragStart = {
                        isDragging = true
                        dragProgress = animProgress.value
                    },
                    onDragEnd = {
                        val shouldAdvance = dragProgress > 0.32f
                        isDragging = false
                        scope.launch {
                            animProgress.snapTo(dragProgress)
                            if (shouldAdvance) {
                                animProgress.animateTo(1f, tween(340, easing = DosukoiEaseOut))
                                currentIndex = (currentIndex + direction + words.size) % words.size
                                animProgress.snapTo(0f)
                            } else {
                                animProgress.animateTo(0f, spring(dampingRatio = 0.8f, stiffness = 400f))
                            }
                            dragProgress = 0f
                        }
                    },
                    onDragCancel = {
                        isDragging = false
                        dragProgress = 0f
                    },
                    onHorizontalDrag = { _, dragAmount ->
                        val step = dragAmount / (size.width * 0.65f).coerceAtLeast(1f)
                        if (dragProgress == 0f && abs(dragAmount) > 1f) {
                            direction = if (dragAmount < 0f) 1 else -1
                        }
                        dragProgress = (dragProgress - direction * step).coerceIn(0f, 1f)
                    },
                )
            }
            .clickable {
                if (isDragging) return@clickable
                direction = 1
                scope.launch {
                    animProgress.snapTo(0f)
                    animProgress.animateTo(1f, tween(620, easing = DosukoiEaseOut))
                    currentIndex = (currentIndex + 1) % words.size
                    animProgress.snapTo(0f)
                }
            },
    ) {
        val nextIndex = (currentIndex + direction + words.size) % words.size
        val a = words[currentIndex]
        val b = words[nextIndex]
        val scale = minOf(size.width / 540f, size.height / 240f)
        val cx = size.width * 0.5f
        val cy = size.height * 0.52f
        val charStep = 94f * scale
        val easeMix = 1f - (1f - ((p - 0.15f) / 0.54f).coerceIn(0f, 1f)).pow(3)
        val widthNow = (a.length + (b.length - a.length) * easeMix) * charStep

        fun xAt(word: String, i: Int): Float = (i - (word.length - 1) * 0.5f) * charStep

        // 背景筆跡スラッシュ
        val slashY = cy + 54f * scale
        drawLine(
            color = accent.copy(alpha = 0.25f),
            start = Offset(cx - widthNow * 0.5f - 16f * scale, slashY),
            end = Offset(cx + widthNow * 0.5f + 16f * scale, slashY - 12f * scale),
            strokeWidth = with(density) { (7f * scale).coerceAtLeast(3f) },
            cap = StrokeCap.Round,
        )

        val native = drawContext.canvas.nativeCanvas
        native.save()
        native.translate(cx, cy)
        native.rotate(-4f)

        textPaint.textSize = 86f * scale
        val fm = textPaint.fontMetrics
        val baselineOffset = -(fm.ascent + fm.descent) * 0.5f

        fun drawGlyph(ch: Char, x: Float, y: Float, alpha: Float, s: Float, colorInt: Int) {
            if (alpha <= 0.01f) return
            native.save()
            native.translate(x, y)
            native.scale(s, s)
            textPaint.style = android.graphics.Paint.Style.STROKE
            textPaint.strokeWidth = 10f * scale
            textPaint.color = ink
            textPaint.alpha = (alpha * 220f).toInt().coerceIn(0, 255)
            native.drawText(ch.toString(), 0f, baselineOffset, textPaint)
            textPaint.style = android.graphics.Paint.Style.FILL
            textPaint.color = colorInt
            textPaint.alpha = (alpha * 255f).toInt().coerceIn(0, 255)
            native.drawText(ch.toString(), 0f, baselineOffset, textPaint)
            native.restore()
        }

        val fromIdx = if (direction > 0) a.lastIndex else 0
        val toIdx = if (direction > 0) 0 else b.lastIndex

        for (i in a.indices) {
            if (i == fromIdx) continue
            val q = ((p - 0.03f * abs(i - fromIdx)) / 0.27f).coerceIn(0f, 1f)
            drawGlyph(
                ch = a[i],
                x = xAt(a, i) - direction * 120f * scale * q * q,
                y = q * q * 32f * scale,
                alpha = 1f - q * q,
                s = 1f - 0.22f * q,
                colorInt = if (i == a.lastIndex) coral else cream,
            )
        }
        for (i in b.indices) {
            if (i == toIdx) continue
            val q = ((p - 0.36f - 0.06f * abs(i - toIdx)) / 0.26f).coerceIn(0f, 1f)
            if (q <= 0f) continue
            val rest = (1f - q).pow(3)
            val hit = sin(q * PI * 2.0).toFloat() * q * (1f - q)
            drawGlyph(
                ch = b[i],
                x = xAt(b, i) + direction * 120f * scale * rest,
                y = (-38f * rest - 20f * hit) * scale,
                alpha = (q * 3f).coerceIn(0f, 1f),
                s = 1f - 0.16f * rest,
                colorInt = if (i == b.lastIndex) coral else cream,
            )
        }

        val t = ((p - 0.07f) / 0.49f).coerceIn(0f, 1f)
        val u = t * t * (3f - 2f * t)
        val lift = 4f * t * (1f - t)
        val carryX = xAt(a, fromIdx) * (1f - u) + xAt(b, toIdx) * u
        val carryY = -52f * scale * lift
        drawGlyph(
            ch = a[fromIdx],
            x = carryX,
            y = carryY,
            alpha = 1f,
            s = 1f + 0.16f * lift,
            colorInt = if (direction > 0) (if (p < 0.56f) coral else cream) else (if (p < 0.1f) cream else coral),
        )
        native.restore()

        // バトン到着時の粒子スラッシュ
        val burst = ((p - 0.56f) / 0.36f).coerceIn(0f, 1f)
        if (burst > 0f && burst < 1f) {
            val count = 6 + memberCount.coerceAtMost(6)
            for (j in 0 until count) {
                val angle = -0.4 - j * 0.48
                val dist = (24f + 46f * burst) * scale
                val bx = cx + xAt(b, toIdx) + kotlin.math.cos(angle).toFloat() * dist
                val by = cy + kotlin.math.sin(angle).toFloat() * dist
                drawCircle(
                    color = (if (j % 2 == 0) accent else Color.White).copy(alpha = (1f - burst) * 0.65f),
                    radius = (4.5f * (1f - burst) * scale).coerceAtLeast(1.5f),
                    center = Offset(bx, by),
                )
            }
        }
    }
}

/** スロット式入力フィールド（ルームコード・どすこい1文字・回答単語で共用）。 */
@Composable
private fun DosukoiSlotInput(
    value: String,
    onValueChange: (String) -> Unit,
    slotCount: Int,
    accent: Color,
    uppercaseAscii: Boolean,
    imeAction: ImeAction,
    onDone: () -> Unit,
    slotHeight: Dp = 54.dp,
) {
    val isDark = LocalEssentialDark.current
    val safeCount = slotCount.coerceIn(1, 16)
    BasicTextField(
        value = value,
        onValueChange = onValueChange,
        singleLine = true,
        cursorBrush = SolidColor(Color.Transparent),
        textStyle = TextStyle(color = Color.Transparent, fontSize = 1.sp),
        keyboardOptions = KeyboardOptions(
            capitalization = if (uppercaseAscii) KeyboardCapitalization.Characters else KeyboardCapitalization.None,
            imeAction = imeAction,
        ),
        keyboardActions = KeyboardActions(
            onGo = { onDone() },
            onSend = { onDone() },
            onDone = { onDone() },
        ),
        decorationBox = { innerTextField ->
            Box(modifier = Modifier.fillMaxWidth()) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(if (safeCount > 8) 4.dp else 8.dp, Alignment.CenterHorizontally),
                ) {
                    for (idx in 0 until safeCount) {
                        val ch = value.getOrNull(idx)?.toString().orEmpty()
                        val isCursor = idx == value.length.coerceAtMost(safeCount - 1)
                        val shape = RoundedCornerShape(if (safeCount == 1) 24.dp else 14.dp)
                        Box(
                            modifier = Modifier
                                .then(
                                    if (safeCount == 1) Modifier.width(slotHeight)
                                    else Modifier.weight(1f),
                                )
                                .height(slotHeight)
                                .clip(shape)
                                .background(
                                    if (isDark) Color.White.copy(alpha = if (ch.isNotEmpty()) 0.12f else 0.06f)
                                    else Color.White.copy(alpha = if (ch.isNotEmpty()) 0.88f else 0.56f),
                                )
                                .border(
                                    width = if (isCursor) 1.6.dp else 0.9.dp,
                                    color = if (isCursor) accent else MaterialTheme.colorScheme.onSurface.copy(alpha = 0.16f),
                                    shape = shape,
                                ),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(
                                text = ch,
                                style = TextStyle(
                                    fontSize = when {
                                        safeCount == 1 -> 44.sp
                                        safeCount > 10 -> 15.sp
                                        safeCount > 7 -> 18.sp
                                        else -> 22.sp
                                    },
                                    fontWeight = FontWeight.SemiBold,
                                    color = MaterialTheme.colorScheme.onSurface,
                                ),
                                maxLines = 1,
                            )
                        }
                    }
                }
                Box(modifier = Modifier.matchParentSize()) {
                    innerTextField()
                }
            }
        },
    )
}

/** Phase 2 数字選択メダル（スプリング押下追従付き）。 */
@Composable
private fun DosukoiNumberMedal(
    number: Int,
    selected: Boolean,
    accent: Color,
    onClick: () -> Unit,
) {
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val scale by animateFloatAsState(
        targetValue = when {
            pressed -> 0.95f
            selected -> 1.05f
            else -> 1f
        },
        animationSpec = spring(dampingRatio = 0.72f, stiffness = 580f),
        label = "数字メダル押下",
    )
    Box(
        modifier = Modifier
            .size(62.dp)
            .graphicsLayer { scaleX = scale; scaleY = scale }
            .clip(CircleShape)
            .background(if (selected) accent else MaterialTheme.colorScheme.onSurface.copy(alpha = 0.08f))
            .border(
                width = if (selected) 0.dp else 1.dp,
                color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.16f),
                shape = CircleShape,
            )
            .clickable(interactionSource = interaction, indication = null, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = number.toString(),
            style = MaterialTheme.typography.headlineSmall.copy(
                fontFeatureSettings = "tnum",
                fontWeight = FontWeight.SemiBold,
            ),
            color = if (selected) Color.White else MaterialTheme.colorScheme.onSurface,
        )
    }
}

/** 条件表示ピル（頭文字 / 文字数）。 */
@Composable
private fun ConditionPill(
    label: String,
    value: String,
    accent: Color,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier
            .clip(RoundedCornerShape(16.dp))
            .background(MaterialTheme.colorScheme.onSurface.copy(alpha = 0.06f))
            .padding(vertical = 10.dp, horizontal = 12.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        Text(label, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(
            text = value,
            style = MaterialTheme.typography.headlineSmall.copy(fontFeatureSettings = "tnum", fontWeight = FontWeight.SemiBold),
            color = accent,
        )
    }
}

/** 押下追従付き Liquid Glass カード。 */
@Composable
private fun DosukoiPressCard(
    enabled: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit,
) {
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val scale by animateFloatAsState(
        targetValue = if (pressed) 0.975f else 1f,
        animationSpec = spring(dampingRatio = 0.78f, stiffness = 560f),
        label = "カード押下",
    )
    Box(
        modifier = modifier
            .graphicsLayer { scaleX = scale; scaleY = scale }
            .liquidGlass(RoundedCornerShape(24.dp))
            .clickable(enabled = enabled, interactionSource = interaction, indication = null, onClick = onClick)
            .padding(22.dp),
    ) {
        content()
    }
}

/** プロフィール設定ダイアログ。 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun DosukoiProfileDialog(
    initialName: String,
    initialAvatar: String,
    accent: Color,
    onDismiss: () -> Unit,
    onSave: (String, String) -> Unit,
) {
    var name by remember { mutableStateOf(initialName) }
    var avatar by remember { mutableStateOf(initialAvatar) }
    Dialog(onDismissRequest = onDismiss) {
        Surface(color = Color.Transparent) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .liquidGlass(RoundedCornerShape(26.dp))
                    .padding(22.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                Text("プロフィール", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)
                GlassInput(
                    value = name,
                    onValueChange = { name = it.take(15) },
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true,
                    placeholder = { Text("名前（15文字以内）") },
                )
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    DosukoiRules.AVATAR_CHOICES.forEach { emoji ->
                        val selected = avatar == emoji
                        Box(
                            modifier = Modifier
                                .size(42.dp)
                                .clip(CircleShape)
                                .background(
                                    if (selected) accent.copy(alpha = 0.24f)
                                    else MaterialTheme.colorScheme.onSurface.copy(alpha = 0.08f),
                                )
                                .border(
                                    width = if (selected) 1.5.dp else 0.dp,
                                    color = if (selected) accent else Color.Transparent,
                                    shape = CircleShape,
                                )
                                .clickable { avatar = emoji },
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(emoji, fontSize = 20.sp)
                        }
                    }
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    GlassOutlinedButton(
                        onClick = onDismiss,
                        modifier = Modifier.weight(1f),
                        shape = RoundedCornerShape(14.dp),
                    ) {
                        Text("閉じる")
                    }
                    GlassButton(
                        onClick = { onSave(name, avatar) },
                        modifier = Modifier.weight(1f),
                        shape = RoundedCornerShape(14.dp),
                    ) {
                        Text("保存", fontWeight = FontWeight.SemiBold)
                    }
                }
            }
        }
    }
}

/** 線画サウンドアイコン（絵文字不使用）。 */
@Composable
private fun DosukoiSoundIcon(
    muted: Boolean,
    color: Color,
    modifier: Modifier = Modifier,
) {
    Canvas(modifier = modifier) {
        val w = size.width
        val h = size.height
        val stroke = Stroke(width = w * 0.085f, cap = StrokeCap.Round, join = StrokeJoin.Round)
        val speaker = Path().apply {
            moveTo(w * 0.14f, h * 0.38f)
            lineTo(w * 0.32f, h * 0.38f)
            lineTo(w * 0.54f, h * 0.20f)
            lineTo(w * 0.54f, h * 0.80f)
            lineTo(w * 0.32f, h * 0.62f)
            lineTo(w * 0.14f, h * 0.62f)
            close()
        }
        drawPath(speaker, color = color, style = stroke)
        if (muted) {
            drawLine(color, Offset(w * 0.68f, h * 0.36f), Offset(w * 0.90f, h * 0.64f), strokeWidth = stroke.width, cap = StrokeCap.Round)
            drawLine(color, Offset(w * 0.90f, h * 0.36f), Offset(w * 0.68f, h * 0.64f), strokeWidth = stroke.width, cap = StrokeCap.Round)
        } else {
            drawArc(
                color = color,
                startAngle = -45f,
                sweepAngle = 90f,
                useCenter = false,
                topLeft = Offset(w * 0.56f, h * 0.32f),
                size = androidx.compose.ui.geometry.Size(w * 0.22f, h * 0.36f),
                style = stroke,
            )
            drawArc(
                color = color,
                startAngle = -52f,
                sweepAngle = 104f,
                useCenter = false,
                topLeft = Offset(w * 0.62f, h * 0.20f),
                size = androidx.compose.ui.geometry.Size(w * 0.28f, h * 0.60f),
                style = stroke,
            )
        }
    }
}

private fun copyText(context: Context, label: String, text: String) {
    val cb = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
    cb.setPrimaryClip(ClipData.newPlainText(label, text))
}
