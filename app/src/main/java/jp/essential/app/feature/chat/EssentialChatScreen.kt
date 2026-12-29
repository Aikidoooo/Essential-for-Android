package jp.essential.app.feature.chat

import android.Manifest
import android.app.Activity
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color as AndroidColor
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.provider.OpenableColumns
import android.util.Base64
import android.widget.VideoView
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.view.WindowCompat
import com.google.zxing.BarcodeFormat
import com.google.zxing.EncodeHintType
import com.google.zxing.qrcode.QRCodeWriter
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.core.content.FileProvider
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import jp.essential.app.R
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withLink
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import kotlin.math.abs
import kotlin.math.exp
import jp.essential.app.feature.account.AccountAuthState
import jp.essential.app.feature.account.AccountCallResult
import jp.essential.app.feature.account.AccountCrypto
import jp.essential.app.feature.account.AccountRole
import jp.essential.app.feature.account.AccountServiceLocator
import jp.essential.app.feature.account.BlockedPeerInfo
import jp.essential.app.feature.account.ChatAccessState
import jp.essential.app.feature.account.ChatEncryptedMessage
import jp.essential.app.feature.account.ChatPageInfo
import jp.essential.app.feature.account.ChatPeerInfo
import jp.essential.app.feature.account.ChatReplyReference
import jp.essential.app.feature.account.DecryptedChatPayload
import jp.essential.app.feature.account.SessionManager
import jp.essential.app.ui.GlassBackButton
import jp.essential.app.ui.GlassButton
import jp.essential.app.ui.GlassInput
import jp.essential.app.ui.GlassOutlinedButton
import jp.essential.app.ui.readableGlassCard
import jp.essential.app.ui.theme.LocalEssentialDark
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * ホームと Health の間に配置する Essential Chat（契約 1.4.0 準拠）。
 * - 状態区別: 未認証 / scope なし / 権限なし / 鍵未作成 / 鍵未復元 / 利用可能 / レート制限 / エラー
 * - 1.2.0: 履歴ページング（`history=true`, `before`, `from`）・未読ジャンプ・手動一括既読
 * - 1.3.0: ローカル検索（NFKC 部分一致・最大5ページ）・返信・引用ジャンプ・静止画像プレビュー
 * - 1.4.0: ブロック / ブロック解除・`users` から消えた相手の会話/検索/キャッシュ即時クローズ
 */
@Composable
internal fun EssentialChatScreen(
    bottomPadding: Dp,
    dmBottomPadding: Dp = bottomPadding,
    onRoomOpenChanged: (Boolean) -> Unit = {},
    onOpenAccount: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val services = remember(context) { AccountServiceLocator.get(context) }
    val authState by services.authRepository.authState.collectAsState()
    val chatState by services.authRepository.chatState.collectAsState()
    val scope = rememberCoroutineScope()
    val dark = LocalEssentialDark.current
    val localStore = remember(context) { EssentialChatLocalStore(context) }
    val accountOrigin = remember(authState) {
        (authState as? AccountAuthState.SignedIn)?.origin ?: "https://essential-chat.abokadoon.workers.dev"
    }
    val isAdminViewer = remember(authState) {
        val me = (authState as? AccountAuthState.SignedIn)?.me ?: return@remember false
        me.roles.account == AccountRole.Admin || me.roles.chat == AccountRole.Admin
    }
    var activePeer by remember { mutableStateOf<ChatPeerInfo?>(null) }

    // Chat タブ表示フラグを更新し、MainActivity 側の単一適応型ポーリングに集約（二重ループによる電力消費を排除）。
    DisposableEffect(Unit) {
        EssentialChatNotificationHelper.isChatTabVisible = true
        onDispose { EssentialChatNotificationHelper.isChatTabVisible = false }
    }
    LaunchedEffect(authState, chatState is ChatAccessState.RateLimited) {
        if (authState is AccountAuthState.SignedIn && (authState as AccountAuthState.SignedIn).hasChatScope) {
            if (chatState is ChatAccessState.RateLimited) return@LaunchedEffect
            services.accountRepository.syncChatDirectory(force = false)
        }
    }

    // `users` から消えた相手（ブロック・権限解除・削除）は即座に会話を閉じてキャッシュを破棄する。
    LaunchedEffect(chatState) {
        val ready = chatState as? ChatAccessState.Ready
        if (ready == null) {
            activePeer = null
        } else {
            val current = activePeer
            if (current != null && ready.users.none { it.id == current.id }) {
                activePeer = null
            }
        }
    }

    BackHandler(enabled = activePeer != null) { activePeer = null }

    // トーク画面の開閉状態を親へ通知し、下部タブバーの水滴吸収・復元モーションと連動させる。
    val isDmOpen = activePeer != null && chatState is ChatAccessState.Ready
    LaunchedEffect(isDmOpen) {
        onRoomOpenChanged(isDmOpen)
    }
    DisposableEffect(Unit) {
        onDispose { onRoomOpenChanged(false) }
    }

    AnimatedContent(
        targetState = Pair(chatState, activePeer),
        contentKey = { (cState, peer) -> Pair(cState::class, peer?.id) },
        modifier = modifier
            .fillMaxSize()
            .testTag("essential-chat-screen"),
        transitionSpec = {
            val openingDm = targetState.second != null && initialState.second == null
            val closingDm = targetState.second == null && initialState.second != null
            when {
                openingDm -> (fadeIn(tween(260, easing = FastOutSlowInEasing)) +
                    slideInHorizontally(tween(320, easing = FastOutSlowInEasing)) { it / 7 }) togetherWith
                    fadeOut(tween(180, easing = FastOutSlowInEasing))
                closingDm -> fadeIn(tween(220, easing = FastOutSlowInEasing)) togetherWith
                    (fadeOut(tween(220, easing = FastOutSlowInEasing)) +
                        slideOutHorizontally(tween(260, easing = FastOutSlowInEasing)) { it / 7 })
                else -> (fadeIn(tween(180)) + slideInHorizontally(tween(220)) { it / 16 }) togetherWith
                    (fadeOut(tween(120)) + slideOutHorizontally(tween(160)) { -it / 18 })
            }
        },
        label = "EssentialChat画面遷移",
    ) { (cState, peer) ->
        when (cState) {
            ChatAccessState.SignedOut -> if (authState is AccountAuthState.Authenticating) {
                ChatInfoCardScreen(
                    title = "セッションを確認しています",
                    description = "保存済みのアカウント状態を復元しています。",
                    primaryLabel = "Essential Account を開く",
                    dark = dark,
                    bottomPadding = bottomPadding,
                    onPrimaryClick = onOpenAccount,
                )
            } else {
                ChatInfoCardScreen(
                    title = "同じアカウントで会話できます",
                    description = "Essential Account でサインインすると、Web版と共通の Essential Chat をこのタブから開けます。",
                    primaryLabel = "Essential Account を開く",
                    dark = dark,
                    bottomPadding = bottomPadding,
                    onPrimaryClick = onOpenAccount,
                )
            }
            ChatAccessState.NoChatScope -> ChatInfoCardScreen(
                title = "Chat の利用許可が必要です",
                description = "現在はプロフィールのみでサインイン中です。Essential Account から Chat を含めて再サインインしてください。",
                primaryLabel = "Essential Account を開く",
                dark = dark,
                bottomPadding = bottomPadding,
                onPrimaryClick = onOpenAccount,
            )
            ChatAccessState.NoChatRole -> ChatInfoCardScreen(
                title = "Chat 権限が付与されていません",
                description = "管理者から Chat 利用権限を付与された後に、Web で鍵を作成してから利用できます。",
                primaryLabel = "アカウント状態を確認",
                dark = dark,
                bottomPadding = bottomPadding,
                onPrimaryClick = onOpenAccount,
            )
            ChatAccessState.KeyNotCreated -> ChatInfoCardScreen(
                title = "チャットの鍵を作成してください",
                description = "Web 版 Essential Chat で「チャットの鍵を作成」を完了したあとに再確認してください。",
                primaryLabel = "再確認する",
                dark = dark,
                bottomPadding = bottomPadding,
                onPrimaryClick = { scope.launch { services.accountRepository.syncChatDirectory(force = true) } },
            )
            is ChatAccessState.KeyNotRestored -> ChatRestoreKeyScreen(
                pubBase64 = cState.myPubBase64,
                backupBase64 = cState.backupBase64,
                bottomPadding = bottomPadding,
                onRestore = { code ->
                    services.accountRepository.restoreChatKey(cState.myPubBase64, cState.backupBase64, code)
                        .also { result ->
                            if (result.isSuccess) {
                                scope.launch { services.accountRepository.syncChatDirectory(force = true) }
                            }
                        }
                },
            )
            is ChatAccessState.RateLimited -> ChatInfoCardScreen(
                title = "一時的に制限中です",
                description = cState.message,
                primaryLabel = "アカウントを開く",
                dark = dark,
                bottomPadding = bottomPadding,
                onPrimaryClick = onOpenAccount,
            )
            is ChatAccessState.Error -> ChatInfoCardScreen(
                title = "読み込みできませんでした",
                description = cState.message,
                primaryLabel = "再試行",
                dark = dark,
                bottomPadding = bottomPadding,
                onPrimaryClick = { scope.launch { services.accountRepository.syncChatDirectory(force = true) } },
            )
            is ChatAccessState.Ready -> if (peer == null) {
                ChatPeerListContent(
                    peers = cState.users,
                    blocked = cState.blocked,
                    localStore = localStore,
                    accountOrigin = accountOrigin,
                    isAdminViewer = isAdminViewer,
                    bottomPadding = bottomPadding,
                    onSelectPeer = { activePeer = it },
                    onUnblock = { blockedId -> scope.launch { services.accountRepository.unblockPeer(blockedId) } },
                    onCreateFriendLink = { services.accountRepository.createFriendLink() },
                    onAddFriendByCode = { code -> services.accountRepository.addFriendByCode(code) },
                    onLoadPeerLatest = { target ->
                        services.accountRepository.syncAndDecryptPeerPage(target, history = true, beforeId = null, fromId = null)
                    },
                    onRefresh = { scope.launch { services.accountRepository.syncChatDirectory(force = true) } },
                    onOpenAccount = onOpenAccount,
                )
            } else {
                ChatDmRoomContent(
                    myNumericId = cState.myNumericId,
                    myPubBase64 = cState.myPubBase64,
                    peer = peer,
                    isAdminViewer = isAdminViewer,
                    localStore = localStore,
                    bottomPadding = dmBottomPadding,
                    onBack = { activePeer = null },
                    onLoadPage = { beforeId, fromId ->
                        services.accountRepository.syncAndDecryptPeerPage(peer, history = true, beforeId = beforeId, fromId = fromId)
                    },
                    onSearchLocal = { query, beforeId ->
                        services.accountRepository.searchPeerHistoryLocal(peer, query, beforeId)
                    },
                    onSend = { text, reply ->
                        services.accountRepository.sendEncryptedDm(cState.myNumericId, peer, text, reply)
                    },
                    onSendAttachment = { fileName, bytes, reply, onProgress ->
                        services.accountRepository.sendEncryptedAttachment(cState.myNumericId, peer, fileName, bytes, reply, onProgress)
                    },
                    onMarkRead = { lastId -> services.accountRepository.markChatRead(peer.id, lastId) },
                    onRemove = { msgId -> services.accountRepository.removeOwnChatMessage(msgId) },
                    onBlock = {
                        val res = services.accountRepository.blockPeer(peer.id)
                        if (res is AccountCallResult.Success) activePeer = null
                        res
                    },
                    onDownloadAttachment = { fileId, meta ->
                        services.accountRepository.downloadAndDecryptAttachment(fileId, meta)
                    },
                )
            }
        }
    }
}

@Composable
private fun ChatInfoCardScreen(
    title: String,
    description: String,
    primaryLabel: String,
    dark: Boolean,
    bottomPadding: Dp,
    onPrimaryClick: () -> Unit,
) {
    val accent = MaterialTheme.colorScheme.primary
    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Top)),
        contentPadding = PaddingValues(start = 20.dp, end = 20.dp, top = 20.dp, bottom = bottomPadding),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        item {
            Text("Essential Chat", style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold)
        }
        item {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .readableGlassCard(28.dp)
                    .padding(22.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                Box(
                    modifier = Modifier
                        .size(46.dp)
                        .clip(CircleShape)
                        .background(accent.copy(alpha = if (dark) 0.22f else 0.12f)),
                    contentAlignment = Alignment.Center,
                ) {
                    ChatBubbleGlyph(tint = accent, modifier = Modifier.size(22.dp))
                }
                Text(title, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)
                Text(description, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                GlassButton(
                    onClick = onPrimaryClick,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("chat-open-account-button"),
                ) {
                    Text(primaryLabel, fontWeight = FontWeight.SemiBold)
                }
            }
        }
    }
}

@Composable
private fun ChatRestoreKeyScreen(
    pubBase64: String,
    backupBase64: String,
    bottomPadding: Dp,
    onRestore: (String) -> Result<AccountCrypto.RestoredChatKeyPair>,
) {
    var recoveryCode by remember { mutableStateOf("") }
    var errorMessage by remember { mutableStateOf<String?>(null) }

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Top)),
        contentPadding = PaddingValues(start = 20.dp, end = 20.dp, top = 20.dp, bottom = bottomPadding),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        item {
            Text("Essential Chat", style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold)
        }
        item {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .readableGlassCard(28.dp)
                    .padding(22.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                Text("チャット鍵を復元", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)
                Text(
                    text = "復旧コードはこの端末内のみで復号に使用し、サーバーへ送信しません。復元が完了するまで過去の DM は表示されません。",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                if (!errorMessage.isNullOrBlank()) {
                    Text(errorMessage.orEmpty(), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                }
                GlassInput(
                    value = recoveryCode,
                    onValueChange = { recoveryCode = it },
                    label = { Text("復旧コード（Base64）") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                GlassButton(
                    onClick = {
                        val submitted = recoveryCode.trim()
                        recoveryCode = ""
                        onRestore(submitted).onFailure {
                            errorMessage = "復旧コードまたは鍵データが一致しませんでした。"
                        }
                    },
                    enabled = recoveryCode.isNotBlank() && pubBase64.isNotBlank() && backupBase64.isNotBlank(),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text("復元する", fontWeight = FontWeight.SemiBold)
                }
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun ChatPeerListContent(
    peers: List<ChatPeerInfo>,
    blocked: List<BlockedPeerInfo>,
    localStore: EssentialChatLocalStore,
    accountOrigin: String,
    isAdminViewer: Boolean,
    bottomPadding: Dp,
    onSelectPeer: (ChatPeerInfo) -> Unit,
    onUnblock: (Int) -> Unit,
    onCreateFriendLink: suspend () -> AccountCallResult<Pair<String, Long>>,
    onAddFriendByCode: suspend (String) -> AccountCallResult<String>,
    onLoadPeerLatest: suspend (ChatPeerInfo) -> AccountCallResult<SessionManager.DecryptedChatPage>,
    onRefresh: () -> Unit,
    onOpenAccount: () -> Unit,
) {
    val context = LocalContext.current
    val haptics = LocalHapticFeedback.current
    val dark = LocalEssentialDark.current
    val scope = rememberCoroutineScope()
    val refreshRotation = remember { Animatable(0f) }
    val accent = MaterialTheme.colorScheme.primary
    var pinnedPeerIds by remember { mutableStateOf(localStore.getPinnedPeerIds()) }
    var mutedPeerIds by remember { mutableStateOf(localStore.getMutedPeerIds()) }
    var peerAliases by remember { mutableStateOf(localStore.getPeerAliases()) }
    var lastPreviews by remember { mutableStateOf(localStore.getAllLastPreviews()) }
    val timeFormatter = remember { SimpleDateFormat("HH:mm", Locale.JAPAN) }
    val dayFormatter = remember { SimpleDateFormat("M/d", Locale.JAPAN) }
    var searchQuery by remember { mutableStateOf("") }
    var activeFilter by remember { mutableStateOf("all") } // all / unread / pinned
    var showFriendDialog by remember { mutableStateOf(false) }
    var showArchiveDialog by remember { mutableStateOf(false) }
    var actionPeer by remember { mutableStateOf<ChatPeerInfo?>(null) }
    var profilePeer by remember { mutableStateOf<ChatPeerInfo?>(null) }
    var notifGranted by remember { mutableStateOf(EssentialChatNotificationHelper.hasNotificationPermission(context)) }
    val notifLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        notifGranted = granted
        if (granted) {
            EssentialChatNotificationHelper.scheduleBackgroundCheck(context)
        } else {
            EssentialChatNotificationHelper.cancelBackgroundCheck(context)
        }
    }
    val filteredPeers = remember(peers, pinnedPeerIds, mutedPeerIds, peerAliases, lastPreviews, searchQuery, activeFilter) {
        val needle = searchQuery.trim().lowercase(Locale.JAPAN)
        peers.filter { peer ->
            val filterOk = when (activeFilter) {
                "unread" -> peer.unreadCount > 0 && peer.id !in mutedPeerIds
                "pinned" -> peer.id in pinnedPeerIds
                else -> true
            }
            if (!filterOk) return@filter false
            if (needle.isEmpty()) return@filter true
            val display = (peerAliases[peer.id] ?: peer.name).lowercase(Locale.JAPAN)
            val orig = peer.name.lowercase(Locale.JAPAN)
            val preview = lastPreviews[peer.id]?.text?.lowercase(Locale.JAPAN).orEmpty()
            display.contains(needle) || orig.contains(needle) || peer.uid.lowercase(Locale.JAPAN).contains(needle) || preview.contains(needle)
        }.sortedWith(
            compareByDescending<ChatPeerInfo> { it.id in pinnedPeerIds }
                .thenByDescending { lastPreviews[it.id]?.timestampMs ?: 0L }
                .thenBy { it.id },
        )
    }
    val fgMain = if (dark) Color(0xFFF3F4F6) else Color(0xFF14181F)
    val fgSub = if (dark) Color(0xFF9CA3AF) else Color(0xFF5F6673)
    val chipActiveBg = if (dark) Color.White else Color(0xFF16181D)
    val chipActiveFg = if (dark) Color(0xFF14181F) else Color.White
    val chipInactiveBg = if (dark) Color(0x6623262E) else Color(0x99FFFFFF)

    // まだ最新メッセージが端末キャッシュに無い相手／新着が届いた相手だけ 1 回だけ最新プレビューを取得（既読にはしない）。
    LaunchedEffect(peers.map { Triple(it.id, it.unreadCount, it.unreadLastId) }) {
        val currentMap = localStore.getAllLastPreviews().toMutableMap()
        var updated = false
        for (peer in peers) {
            val existing = currentMap[peer.id]
            val targetUnreadId = peer.unreadLastId ?: 0
            val needsFetch = existing == null || (peer.unreadCount > 0 && targetUnreadId > existing.messageId)
            if (!needsFetch) continue
            when (val res = onLoadPeerLatest(peer)) {
                is AccountCallResult.Success -> {
                    val newest = res.value.messages.lastOrNull() ?: continue
                    val text = when (val p = newest.second) {
                        is DecryptedChatPayload.Text -> p.text
                        is DecryptedChatPayload.AttachmentMeta -> "[添付] ${p.sanitizedName}"
                        null -> continue
                    }
                    localStore.saveLastPreview(peer.id, newest.first.id, text, newest.first.timestampMs)
                    currentMap[peer.id] = EssentialChatLocalStore.LastPreview(newest.first.id, text.replace('\n', ' ').trim().take(80), newest.first.timestampMs)
                    updated = true
                }
                is AccountCallResult.Failure -> Unit
            }
        }
        if (updated) lastPreviews = currentMap.toMap()
    }

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Top)),
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 12.dp, bottom = bottomPadding),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        // 参照画像準拠のコンパクトヘッダー（左: トーク、右: 操作アイコン列）
        item {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 2.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = "トーク",
                    style = MaterialTheme.typography.headlineSmall,
                    fontWeight = FontWeight.Bold,
                    color = fgMain,
                )
                Spacer(Modifier.weight(1f))
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    Box(
                        modifier = Modifier
                            .size(38.dp)
                            .clip(CircleShape)
                            .clickable { showArchiveDialog = true },
                        contentAlignment = Alignment.Center,
                    ) {
                        ChatArchiveGlyph(tint = fgMain, modifier = Modifier.size(20.dp))
                    }
                    Box(
                        modifier = Modifier
                            .size(38.dp)
                            .clip(CircleShape)
                            .clickable {
                                scope.launch {
                                    refreshRotation.animateTo(
                                        targetValue = refreshRotation.value + 360f,
                                        animationSpec = spring(dampingRatio = 0.72f, stiffness = 260f),
                                    )
                                }
                                onRefresh()
                            },
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            painter = painterResource(R.drawable.ic_chat_refresh),
                            contentDescription = "更新",
                            tint = fgMain,
                            modifier = Modifier
                                .size(21.dp)
                                .graphicsLayer { rotationZ = refreshRotation.value },
                        )
                    }
                    Box(
                        modifier = Modifier
                            .size(38.dp)
                            .clip(CircleShape)
                            .clickable { showFriendDialog = true },
                        contentAlignment = Alignment.Center,
                    ) {
                        ChatUserPlusGlyph(tint = fgMain, modifier = Modifier.size(20.dp))
                    }
                    Box(
                        modifier = Modifier
                            .size(38.dp)
                            .clip(CircleShape)
                            .clickable(onClick = onOpenAccount),
                        contentAlignment = Alignment.Center,
                    ) {
                        ChatAccountGlyph(tint = fgMain, modifier = Modifier.size(20.dp))
                    }
                }
            }
        }
        // コンパクトピル検索バー
        item {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(22.dp))
                    .background(if (dark) Color(0xCC20232B) else Color(0xD8FFFFFF))
                    .padding(horizontal = 14.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                ChatSearchGlyph(tint = fgSub, modifier = Modifier.size(17.dp))
                Box(modifier = Modifier.weight(1f), contentAlignment = Alignment.CenterStart) {
                    if (searchQuery.isEmpty()) {
                        Text("検索", style = MaterialTheme.typography.bodyMedium, color = fgSub)
                    }
                    BasicTextField(
                        value = searchQuery,
                        onValueChange = { searchQuery = it },
                        singleLine = true,
                        textStyle = MaterialTheme.typography.bodyMedium.copy(color = fgMain),
                        cursorBrush = SolidColor(accent),
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
                if (searchQuery.isNotEmpty()) {
                    Box(
                        modifier = Modifier
                            .size(22.dp)
                            .clip(CircleShape)
                            .clickable { searchQuery = "" },
                        contentAlignment = Alignment.Center,
                    ) {
                        ChatCloseGlyph(tint = fgSub, modifier = Modifier.size(11.dp))
                    }
                }
            }
        }
        // 動作する実フィルタピル（すべて / 未読 / ピン）
        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                listOf("all" to "すべて", "unread" to "未読", "pinned" to "ピン").forEach { (key, label) ->
                    val selected = activeFilter == key
                    val chipInteraction = remember(key) { MutableInteractionSource() }
                    val chipPressed by chipInteraction.collectIsPressedAsState()
                    val chipScale by animateFloatAsState(
                        targetValue = if (chipPressed) 0.94f else 1f,
                        animationSpec = spring(dampingRatio = 0.78f, stiffness = 620f),
                        label = "フィルタ押下スケール",
                    )
                    val chipBg by animateColorAsState(
                        targetValue = if (selected) chipActiveBg else chipInactiveBg,
                        animationSpec = tween(180, easing = FastOutSlowInEasing),
                        label = "フィルタ背景色",
                    )
                    val chipFg by animateColorAsState(
                        targetValue = if (selected) chipActiveFg else fgMain,
                        animationSpec = tween(180, easing = FastOutSlowInEasing),
                        label = "フィルタ文字色",
                    )
                    Box(
                        modifier = Modifier
                            .graphicsLayer {
                                scaleX = chipScale
                                scaleY = chipScale
                            }
                            .clip(CircleShape)
                            .background(chipBg)
                            .clickable(
                                interactionSource = chipInteraction,
                                indication = null,
                            ) { activeFilter = key }
                            .padding(horizontal = 16.dp, vertical = 7.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = label,
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                            color = chipFg,
                        )
                    }
                }
            }
        }
        if (!notifGranted && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            item {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .readableGlassCard(18.dp)
                        .padding(horizontal = 14.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text(
                        text = "新着通知を受け取るには許可が必要です",
                        style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier.weight(1f),
                    )
                    TextButton(onClick = { notifLauncher.launch(Manifest.permission.POST_NOTIFICATIONS) }) {
                        Text("許可する")
                    }
                }
            }
        }
        if (filteredPeers.isEmpty()) {
            item {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .readableGlassCard(22.dp)
                        .padding(20.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = when {
                            searchQuery.isNotBlank() -> "一致する相手がいません"
                            activeFilter == "unread" -> "未読の会話はありません"
                            activeFilter == "pinned" -> "ピン留めした会話はありません"
                            else -> "会話可能な相手はいません"
                        },
                        style = MaterialTheme.typography.bodyMedium,
                        color = fgSub,
                    )
                }
            }
        } else {
            item {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .readableGlassCard(24.dp),
                ) {
                    filteredPeers.forEachIndexed { idx, peer ->
                        val isPinned = peer.id in pinnedPeerIds
                        val isMuted = peer.id in mutedPeerIds
                        val displayName = peerAliases[peer.id] ?: peer.name
                        val preview = lastPreviews[peer.id]
                        val archivedFallback = remember(peer.id, preview) {
                            if (preview != null) null else localStore.loadArchivedThread(peer.id)?.messages?.lastOrNull()
                        }
                        val previewText = when {
                            preview != null -> preview.text
                            archivedFallback != null -> if (archivedFallback.isFile) "[添付] ${archivedFallback.text}" else archivedFallback.text
                            peer.unreadCount > 0 -> "新しいメッセージがあります"
                            else -> "まだメッセージはありません"
                        }
                        val previewTimeMs = preview?.timestampMs ?: archivedFallback?.timestampMs ?: 0L
                        val previewTimeLabel = remember(previewTimeMs) {
                            formatTalkListTimestamp(previewTimeMs, timeFormatter, dayFormatter)
                        }

                        val rowInteraction = remember(peer.id) { MutableInteractionSource() }
                        val rowPressed by rowInteraction.collectIsPressedAsState()
                        val rowScale by animateFloatAsState(
                            targetValue = if (rowPressed) 0.982f else 1f,
                            animationSpec = spring(dampingRatio = 0.80f, stiffness = 620f),
                            label = "トーク行押下スケール",
                        )
                        val rowReveal = remember(peer.id) { Animatable(0f) }
                        LaunchedEffect(peer.id) {
                            delay((idx.coerceAtMost(8) * 18L))
                            rowReveal.animateTo(
                                targetValue = 1f,
                                animationSpec = spring(dampingRatio = 0.86f, stiffness = 360f),
                            )
                        }

                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .graphicsLayer {
                                    alpha = rowReveal.value
                                    translationY = (1f - rowReveal.value) * 14f
                                    scaleX = rowScale
                                    scaleY = rowScale
                                }
                                .combinedClickable(
                                    interactionSource = rowInteraction,
                                    indication = null,
                                    onClick = { onSelectPeer(peer) },
                                    onLongClick = {
                                        haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                                        actionPeer = peer
                                    },
                                )
                                .padding(horizontal = 14.dp, vertical = 12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            // 参照画像準拠: 48dp 丸アバター＋右下に青い丸型ピンバッジ
                            Box(
                                modifier = Modifier
                                    .size(50.dp)
                                    .clickable { profilePeer = peer },
                            ) {
                                ChatPeerAvatar(
                                    displayName = displayName,
                                    avatarDataUrl = peer.avatarDataUrl,
                                    size = 48.dp,
                                    containerColor = accent.copy(alpha = if (dark) 0.24f else 0.14f),
                                    textColor = accent,
                                    modifier = Modifier.align(Alignment.Center),
                                )
                                if (isPinned) {
                                    Box(
                                        modifier = Modifier
                                            .size(18.dp)
                                            .align(Alignment.BottomEnd)
                                            .clip(CircleShape)
                                            .background(Color(0xFF3B82F6)),
                                        contentAlignment = Alignment.Center,
                                    ) {
                                        ChatPinGlyph(tint = Color.White, modifier = Modifier.size(10.dp))
                                    }
                                }
                            }
                            Column(
                                modifier = Modifier.weight(1f),
                                verticalArrangement = Arrangement.spacedBy(3.dp),
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(5.dp),
                                ) {
                                    Text(
                                        text = displayName,
                                        style = MaterialTheme.typography.bodyLarge.copy(fontSize = 15.5.sp),
                                        fontWeight = FontWeight.SemiBold,
                                        color = fgMain,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.weight(1f, fill = false),
                                    )
                                    if (isMuted) {
                                        ChatMuteGlyph(tint = fgSub.copy(alpha = 0.8f), modifier = Modifier.size(14.dp))
                                    }
                                }
                                Text(
                                    text = previewText,
                                    style = MaterialTheme.typography.bodySmall.copy(fontSize = 13.sp),
                                    fontWeight = if (peer.unreadCount > 0 && !isMuted) FontWeight.Medium else FontWeight.Normal,
                                    color = if (peer.unreadCount > 0 && !isMuted) fgMain else fgSub,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                            Column(
                                horizontalAlignment = Alignment.End,
                                verticalArrangement = Arrangement.spacedBy(5.dp),
                            ) {
                                if (previewTimeLabel.isNotEmpty()) {
                                    Text(
                                        text = previewTimeLabel,
                                        style = MaterialTheme.typography.labelSmall.copy(fontSize = 11.sp),
                                        color = fgSub,
                                        maxLines = 1,
                                    )
                                }
                                if (peer.unreadCount > 0 && !isMuted) {
                                    Box(
                                        modifier = Modifier
                                            .clip(CircleShape)
                                            .background(Color(0xFFE11D48))
                                            .padding(horizontal = if (peer.unreadCount > 9) 6.dp else 5.dp, vertical = 1.dp),
                                        contentAlignment = Alignment.Center,
                                    ) {
                                        Text(
                                            text = if (peer.unreadCount > 99) "99+" else peer.unreadCount.toString(),
                                            style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.sp),
                                            fontWeight = FontWeight.Bold,
                                            color = Color.White,
                                        )
                                    }
                                }
                            }
                        }
                        if (idx < filteredPeers.lastIndex) {
                            HorizontalDivider(
                                color = fgMain.copy(alpha = if (dark) 0.08f else 0.07f),
                                thickness = 0.6.dp,
                                modifier = Modifier.padding(start = 74.dp, end = 14.dp),
                            )
                        }
                    }
                }
            }
        }

        if (blocked.isNotEmpty()) {
            item {
                Spacer(Modifier.height(8.dp))
                Text("ブロック中の相手", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
            }
            items(blocked, key = { "blocked-${it.id}" }) { entry ->
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .readableGlassCard(20.dp)
                        .padding(horizontal = 16.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Column(Modifier.weight(1f)) {
                        Text(entry.name, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
                        Text("@${entry.uid}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    TextButton(onClick = { onUnblock(entry.id) }) {
                        Text("解除")
                    }
                }
            }
        }
    }

    if (showFriendDialog) {
        ChatFriendDialog(
            accountOrigin = accountOrigin,
            connectedPeers = peers,
            peerAliases = peerAliases,
            isAdminViewer = isAdminViewer,
            onOpenPeer = { peer ->
                showFriendDialog = false
                onSelectPeer(peer)
            },
            onDismiss = { showFriendDialog = false },
            onCreateLink = onCreateFriendLink,
            onAddByCode = onAddFriendByCode,
        )
    }

    if (showArchiveDialog) {
        ChatArchiveDialog(
            localStore = localStore,
            initialPeerId = null,
            onDismiss = { showArchiveDialog = false },
        )
    }

    actionPeer?.let { target ->
        val targetDisplay = peerAliases[target.id] ?: target.name
        val targetMuted = target.id in mutedPeerIds
        val targetPinned = target.id in pinnedPeerIds
        ChatPeerActionDialog(
            displayName = targetDisplay,
            isMuted = targetMuted,
            isPinned = targetPinned,
            onDismiss = { actionPeer = null },
            onToggleMute = {
                mutedPeerIds = localStore.toggleMutePeer(target.id).first
                EssentialChatNotificationHelper.notifyBadgeChanged()
                actionPeer = null
            },
            onOpenProfile = {
                actionPeer = null
                profilePeer = target
            },
            onTogglePin = {
                pinnedPeerIds = localStore.togglePinPeer(target.id)
                actionPeer = null
            },
        )
    }

    profilePeer?.let { target ->
        ChatPeerProfileDialog(
            peer = target,
            currentAlias = peerAliases[target.id].orEmpty(),
            isAdminViewer = isAdminViewer,
            isMuted = target.id in mutedPeerIds,
            onDismiss = { profilePeer = null },
            onSaveAlias = { newAlias ->
                peerAliases = localStore.setPeerAlias(target.id, newAlias)
                profilePeer = null
            },
            onToggleMute = {
                mutedPeerIds = localStore.toggleMutePeer(target.id).first
                EssentialChatNotificationHelper.notifyBadgeChanged()
            },
        )
    }
}

@Composable
private fun ChatDmRoomContent(
    myNumericId: Int,
    myPubBase64: String,
    peer: ChatPeerInfo,
    isAdminViewer: Boolean,
    localStore: EssentialChatLocalStore,
    bottomPadding: Dp,
    onBack: () -> Unit,
    onLoadPage: suspend (beforeId: Long?, fromId: Long?) -> AccountCallResult<SessionManager.DecryptedChatPage>,
    onSearchLocal: suspend (query: String, beforeId: Long?) -> AccountCallResult<SessionManager.LocalSearchResult>,
    onSend: suspend (text: String, reply: ChatReplyReference?) -> AccountCallResult<Unit>,
    onSendAttachment: suspend (fileName: String, bytes: ByteArray, reply: ChatReplyReference?, onProgress: (Float) -> Unit) -> AccountCallResult<Unit>,
    onMarkRead: suspend (Int) -> AccountCallResult<Unit>,
    onRemove: suspend (Int) -> AccountCallResult<Unit>,
    onBlock: suspend () -> AccountCallResult<Unit>,
    onDownloadAttachment: suspend (String, DecryptedChatPayload.AttachmentMeta) -> AccountCallResult<ByteArray>,
) {
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    val dark = LocalEssentialDark.current
    val clipboard = LocalClipboardManager.current
    val haptics = LocalHapticFeedback.current
    val listState = rememberLazyListState()
    val chatBgRev by EssentialChatLocalStore.chatBgRevision.collectAsState()
    val chatBgPath = remember(chatBgRev) { localStore.getChatBackgroundPath() }
    val chatBgBitmap = remember(chatBgPath) {
        chatBgPath?.let { path ->
            runCatching { BitmapFactory.decodeFile(path) }.getOrNull()
        }
    }
    DisposableEffect(chatBgBitmap) {
        onDispose {
            // chatBgBitmap は GC 対象へ委ねて遷移フレームの Recycled 例外を防ぐ
        }
    }
    var statusNotice by remember(peer.id) { mutableStateOf<String?>(null) }
    var uploadingAttachment by remember(peer.id) { mutableStateOf(false) }
    var replyTarget by remember(peer.id) { mutableStateOf<ChatReplyReference?>(null) }
    var reloadCounter by remember(peer.id) { mutableIntStateOf(0) }

    // ダークモード／カスタム背景画像時は白文字ステータスバー、ライトモードの白背景時は黒文字ステータスバーにする。
    DisposableEffect(context, dark, chatBgPath) {
        val window = (context as? Activity)?.window
        val controller = window?.let { WindowCompat.getInsetsController(it, it.decorView) }
        val prevLight = controller?.isAppearanceLightStatusBars ?: !dark
        controller?.isAppearanceLightStatusBars = !dark && chatBgPath == null
        onDispose {
            controller?.isAppearanceLightStatusBars = prevLight
        }
    }

    fun handlePickedUri(uri: Uri) {
        if (uploadingAttachment) return
        uploadingAttachment = true
        val sentReply = replyTarget
        scope.launch {
            statusNotice = "ファイルを準備中…"
            val loaded = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                readUriBytesWithName(context, uri)
            }
            if (loaded == null) {
                uploadingAttachment = false
                statusNotice = "ファイルを読み込めませんでした（上限 50MB）"
                return@launch
            }
            val (name, bytes) = loaded
            val res = onSendAttachment(name, bytes, sentReply) { p ->
                statusNotice = "暗号化・送信中… ${(p * 100).toInt()}%"
            }
            uploadingAttachment = false
            when (res) {
                is AccountCallResult.Success -> {
                    replyTarget = null
                    statusNotice = "$name を送信しました"
                    reloadCounter++
                }
                is AccountCallResult.Failure -> {
                    statusNotice = res.error.userMessage
                }
            }
        }
    }

    val fileAttachLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) handlePickedUri(uri)
    }
    val mediaAttachLauncher = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri != null) handlePickedUri(uri)
    }

    val bgPickerLauncher = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            val saved = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                localStore.saveChatBackgroundFromUri(uri)
            }
            statusNotice = if (saved != null) "トーク背景を変更しました" else "画像を読み込めませんでした"
        }
    }
    val timeFormatter = remember { SimpleDateFormat("HH:mm", Locale.JAPAN) }
    val dateFormatter = remember { SimpleDateFormat("M月d日(E)", Locale.JAPAN) }
    val fullDateTimeFormatter = remember { SimpleDateFormat("yyyy/MM/dd HH:mm:ss", Locale.JAPAN) }

    var requestGeneration by remember(peer.id) { mutableIntStateOf(0) }
    var messages by remember(peer.id) { mutableStateOf<List<Pair<ChatEncryptedMessage, DecryptedChatPayload?>>>(emptyList()) }
    var pageInfo by remember(peer.id) { mutableStateOf<ChatPageInfo?>(null) }
    var draft by remember(peer.id) { mutableStateOf("") }
    var showSafetyDialog by remember { mutableStateOf(false) }
    var showBlockDialog by remember { mutableStateOf(false) }
    var showMarkAllReadDialog by remember { mutableStateOf(false) }
    var showMoreMenu by remember { mutableStateOf(false) }
    var showSearchBar by remember { mutableStateOf(false) }
    var searchQuery by remember(peer.id) { mutableStateOf("") }
    var searchResults by remember(peer.id) { mutableStateOf<SessionManager.LocalSearchResult?>(null) }
    var viewerItem by remember { mutableStateOf<ViewerMediaItem?>(null) }
    var viewerLoading by remember { mutableStateOf(false) }
    val mediaThumbCache = remember(peer.id) { androidx.compose.runtime.mutableStateMapOf<String, Bitmap>() }
    val mediaDurationCache = remember(peer.id) { androidx.compose.runtime.mutableStateMapOf<String, Long>() }
    val mediaThumbInflight = remember(peer.id) { mutableSetOf<String>() }
    var actionTarget by remember { mutableStateOf<Pair<ChatEncryptedMessage, DecryptedChatPayload?>?>(null) }
    var showDetailInSheet by remember { mutableStateOf(false) }
    var removeConfirmTarget by remember { mutableStateOf<ChatEncryptedMessage?>(null) }
    var pinnedMessage by remember(peer.id) { mutableStateOf(localStore.getPinnedMessage(peer.id)) }
    var showArchiveDialog by remember { mutableStateOf(false) }
    var peerAlias by remember(peer.id) { mutableStateOf(localStore.getPeerAlias(peer.id).orEmpty()) }
    var peerMuted by remember(peer.id) { mutableStateOf(localStore.isPeerMuted(peer.id)) }
    var showPeerProfile by remember { mutableStateOf(false) }
    val displayPeerName = peerAlias.ifBlank { peer.name }

    fun closeViewer() {
        viewerItem?.let { item ->
            item.bitmap?.recycle()
            item.tempVideoFile?.delete()
        }
        viewerItem = null
        viewerLoading = false
    }

    fun openMediaViewer(meta: ChatEncryptedMessage, att: DecryptedChatPayload.AttachmentMeta) {
        val fileId = meta.fileId ?: return
        val isVid = isChatVideoFileName(att.sanitizedName)
        val isImg = isChatImageFileName(att.sanitizedName)
        if (!isVid && !isImg) return
        val isMineMsg = meta.senderId == myNumericId
        val senderLabel = if (isMineMsg) "自分" else displayPeerName
        closeViewer()
        viewerItem = ViewerMediaItem(
            meta = meta,
            att = att,
            senderName = senderLabel,
            isMine = isMineMsg,
            isVideo = isVid,
        )
        viewerLoading = true
        scope.launch {
            when (val r = onDownloadAttachment(fileId, att)) {
                is AccountCallResult.Success -> {
                    val bytes = r.value
                    if (isVid) {
                        val tmpFile = withContext(Dispatchers.IO) {
                            writeTempChatVideoFile(context, fileId, att.sanitizedName, bytes)
                        }
                        if (tmpFile != null) {
                            viewerItem = ViewerMediaItem(
                                meta = meta,
                                att = att,
                                senderName = senderLabel,
                                isMine = isMineMsg,
                                isVideo = true,
                                rawBytes = bytes,
                                tempVideoFile = tmpFile,
                            )
                        } else {
                            statusNotice = "動画を再生できませんでした。"
                            closeViewer()
                        }
                    } else {
                        val decoded = withContext(Dispatchers.IO) { decodePreviewBitmapBounded(bytes) }
                        if (decoded != null) {
                            viewerItem = ViewerMediaItem(
                                meta = meta,
                                att = att,
                                senderName = senderLabel,
                                isMine = isMineMsg,
                                isVideo = false,
                                bitmap = decoded,
                                rawBytes = bytes,
                            )
                        } else {
                            statusNotice = "画像プレビューの寸法または形式が上限外です。"
                            closeViewer()
                        }
                    }
                    viewerLoading = false
                }
                is AccountCallResult.Failure -> {
                    statusNotice = r.error.userMessage
                    closeViewer()
                }
            }
        }
    }

    DisposableEffect(peer.id) {
        EssentialChatNotificationHelper.currentlyOpenPeerId = peer.id
        onDispose {
            if (EssentialChatNotificationHelper.currentlyOpenPeerId == peer.id) {
                EssentialChatNotificationHelper.currentlyOpenPeerId = null
            }
            closeViewer()
            mediaThumbCache.values.forEach { if (!it.isRecycled) it.recycle() }
            mediaThumbCache.clear()
        }
    }

    suspend fun loadPage(beforeId: Long? = null, fromId: Long? = null, allowReadMark: Boolean = true) {
        val gen = ++requestGeneration
        when (val res = onLoadPage(beforeId, fromId)) {
            is AccountCallResult.Success -> {
                if (gen != requestGeneration) return // 遅れて届いた別ページ応答を破棄
                val pageData = res.value
                if (pageData.users.none { it.id == peer.id }) {
                    // ブロックや権限変更で users から消えた相手は即座に閉じて表示停止。
                    messages = emptyList()
                    searchResults = null
                    onBack()
                    return
                }
                messages = pageData.messages
                pageInfo = pageData.page
                // 一覧の「最近の会話」表示用に最新復号メッセージを端末キャッシュへ保存（サーバー送信なし）。
                if (beforeId == null && fromId == null) {
                    pageData.messages.lastOrNull()?.let { (newestMeta, newestPayload) ->
                        val previewText = when (newestPayload) {
                            is DecryptedChatPayload.Text -> newestPayload.text
                            is DecryptedChatPayload.AttachmentMeta -> "[添付] ${newestPayload.sanitizedName}"
                            null -> null
                        }
                        if (previewText != null) {
                            localStore.saveLastPreview(peer.id, newestMeta.id, previewText, newestMeta.timestampMs)
                        }
                    }
                }
                // 契約 1.2.0: ページ内に最古の未読がある場合だけ、最後の受信IDまで既読化する。
                if (allowReadMark) {
                    val firstUnread = pageData.page?.firstUnread
                    val idsInPage = pageData.messages.map { it.first.id.toLong() }
                    val containsFirstUnread = firstUnread != null && firstUnread in idsInPage
                    if (containsFirstUnread) {
                        val lastIncomingId = pageData.messages.lastOrNull { it.first.senderId != myNumericId }?.first?.id
                        if (lastIncomingId != null) {
                            onMarkRead(lastIncomingId)
                        }
                    }
                }
            }
            is AccountCallResult.Failure -> {
                if (gen == requestGeneration) statusNotice = res.error.userMessage
            }
        }
    }

    fun triggerReply(meta: ChatEncryptedMessage, payload: DecryptedChatPayload?) {
        if (payload == null) return
        val excerptSrc = when (payload) {
            is DecryptedChatPayload.Text -> payload.text
            is DecryptedChatPayload.AttachmentMeta -> payload.sanitizedName
        }
        replyTarget = ChatReplyReference(
            id = meta.id.toLong(),
            text = AccountCrypto.formatReplyExcerpt(excerptSrc),
        )
    }

    LaunchedEffect(peer.id, reloadCounter) { loadPage() }
    LaunchedEffect(statusNotice) {
        if (statusNotice != null) {
            delay(3_200L)
            statusNotice = null
        }
    }

    // トーク画面はライトモードで白、ダークモードで黒をデフォルト背景にする（背景画像設定時は画像＋控えめスクリム）
    val useDarkChrome = dark || chatBgPath != null
    val roomBaseBg = if (dark) Color.Black else Color.White
    val headerBarBg = when {
        chatBgPath != null -> Color(0xCC0C0D10)
        dark -> Color(0xF20C0D10)
        else -> Color(0xF2FFFFFF)
    }
    val headerFg = if (useDarkChrome) Color(0xFFF3F4F6) else Color(0xFF14181F)
    val headerDivider = if (useDarkChrome) Color(0xFF1D2028) else Color(0xFFE9ECF1)
    val composerBarBg = when {
        chatBgPath != null -> Color(0xE00C0D10)
        dark -> Color(0xF20C0D10)
        else -> Color(0xF2FFFFFF)
    }
    val composerIconTint = if (useDarkChrome) Color(0xFFD1D5DB) else Color(0xFF374151)
    val composerPillBg = if (useDarkChrome) Color(0xFF262830) else Color(0xFFF1F3F6)
    val composerTextColor = if (useDarkChrome) Color(0xFFF3F4F6) else Color(0xFF111827)
    val composerHintColor = if (useDarkChrome) Color(0xFF9CA3AF) else Color(0xFF6B7280)
    val composerDisabledSendBg = if (useDarkChrome) Color(0xFF262830) else Color(0xFFE5E7EB)
    val composerDisabledSendFg = if (useDarkChrome) Color(0xFF6B7280) else Color(0xFF9CA3AF)

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(roomBaseBg),
    ) {
        chatBgBitmap?.let { bmp ->
            Image(
                bitmap = bmp.asImageBitmap(),
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize(),
            )
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(Color(0x3D000000)),
            )
        }
    Column(modifier = Modifier.fillMaxSize()) {
        // 参照画像準拠のコンパクトヘッダー（戻る・相手名・検索・メニュー）
        Surface(
            color = headerBarBg,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Top)),
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(54.dp)
                        .padding(horizontal = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Box(
                        modifier = Modifier
                            .size(40.dp)
                            .clip(CircleShape)
                            .clickable(onClick = onBack),
                        contentAlignment = Alignment.Center,
                    ) {
                        ChatBackChevronGlyph(tint = headerFg, modifier = Modifier.size(20.dp))
                    }
                    Row(
                        modifier = Modifier
                            .weight(1f)
                            .clip(RoundedCornerShape(12.dp))
                            .clickable { showPeerProfile = true }
                            .padding(vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        ChatPeerAvatar(
                            displayName = displayPeerName,
                            avatarDataUrl = peer.avatarDataUrl,
                            size = 30.dp,
                            containerColor = if (dark) Color(0xFF394150) else Color(0xFFCBD5E1),
                            textColor = if (dark) Color.White else Color(0xFF1E293B),
                            textStyle = MaterialTheme.typography.labelMedium,
                        )
                        Text(
                            text = displayPeerName,
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.SemiBold,
                            color = headerFg,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        if (peerMuted) {
                            ChatMuteGlyph(tint = headerFg.copy(alpha = 0.65f), modifier = Modifier.size(14.dp))
                        }
                    }
                    Box(
                        modifier = Modifier
                            .size(40.dp)
                            .clip(CircleShape)
                            .clickable { showSearchBar = !showSearchBar },
                        contentAlignment = Alignment.Center,
                    ) {
                        ChatSearchGlyph(tint = headerFg, modifier = Modifier.size(20.dp))
                    }
                    Box {
                        Box(
                            modifier = Modifier
                                .size(40.dp)
                                .clip(CircleShape)
                                .clickable { showMoreMenu = true },
                            contentAlignment = Alignment.Center,
                        ) {
                            ChatMenuBarsGlyph(tint = headerFg, modifier = Modifier.size(20.dp))
                        }
                        DropdownMenu(
                            expanded = showMoreMenu,
                            onDismissRequest = { showMoreMenu = false },
                        ) {
                            DropdownMenuItem(
                                text = { Text("トーク背景を変更") },
                                onClick = {
                                    showMoreMenu = false
                                    bgPickerLauncher.launch("image/*")
                                },
                            )
                            if (chatBgPath != null) {
                                DropdownMenuItem(
                                    text = { Text("標準背景に戻す") },
                                    onClick = {
                                        showMoreMenu = false
                                        localStore.clearChatBackground()
                                        statusNotice = "標準背景に戻しました"
                                    },
                                )
                            }
                            DropdownMenuItem(
                                text = { Text("端末に保存") },
                                onClick = {
                                    showMoreMenu = false
                                    val toSave = messages.mapNotNull { (meta, payload) ->
                                        val body = when (payload) {
                                            is DecryptedChatPayload.Text -> payload.text
                                            is DecryptedChatPayload.AttachmentMeta -> payload.sanitizedName
                                            null -> return@mapNotNull null
                                        }
                                        EssentialChatLocalStore.ArchivedMessage(
                                            id = meta.id,
                                            senderName = if (meta.senderId == myNumericId) "自分" else displayPeerName,
                                            text = body,
                                            timestampMs = meta.timestampMs,
                                            isFile = payload is DecryptedChatPayload.AttachmentMeta,
                                        )
                                    }
                                    if (toSave.isEmpty()) {
                                        statusNotice = "保存できるメッセージがありません"
                                    } else {
                                        val total = localStore.saveArchivedMessages(peer.id, displayPeerName, toSave)
                                        statusNotice = "端末に保存しました（合計 ${total} 件）"
                                    }
                                },
                            )
                            DropdownMenuItem(
                                text = { Text("保存履歴") },
                                onClick = {
                                    showMoreMenu = false
                                    showArchiveDialog = true
                                },
                            )
                            DropdownMenuItem(
                                text = { Text("安全番号を照合") },
                                onClick = {
                                    showMoreMenu = false
                                    showSafetyDialog = true
                                },
                            )
                            DropdownMenuItem(
                                text = { Text("ブロック", color = MaterialTheme.colorScheme.error) },
                                onClick = {
                                    showMoreMenu = false
                                    showBlockDialog = true
                                },
                            )
                        }
                    }
                }

                AnimatedVisibility(visible = showSearchBar) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(start = 14.dp, end = 14.dp, bottom = 10.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            GlassInput(
                                value = searchQuery,
                                onValueChange = { searchQuery = it },
                                placeholder = { Text("検索語") },
                                singleLine = true,
                                modifier = Modifier.weight(1f),
                            )
                            GlassOutlinedButton(
                                onClick = {
                                    scope.launch {
                                        when (val r = onSearchLocal(searchQuery, null)) {
                                            is AccountCallResult.Success -> searchResults = r.value
                                            is AccountCallResult.Failure -> statusNotice = r.error.userMessage
                                        }
                                    }
                                },
                                enabled = searchQuery.isNotBlank(),
                            ) { Text("探す") }
                        }
                        searchResults?.let { result ->
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween,
                            ) {
                                Text(
                                    text = if (result.matches.isEmpty()) "一致なし" else "${result.matches.size} 件一致",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = headerFg.copy(alpha = 0.72f),
                                )
                                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                    if (result.hasMore && result.nextBeforeId != null) {
                                        TextButton(onClick = {
                                            scope.launch {
                                                when (val r = onSearchLocal(searchQuery, result.nextBeforeId)) {
                                                    is AccountCallResult.Success -> searchResults = r.value
                                                    is AccountCallResult.Failure -> statusNotice = r.error.userMessage
                                                }
                                            }
                                        }) { Text("さらに探す") }
                                    }
                                    TextButton(onClick = { searchResults = null; searchQuery = "" }) { Text("結果を解除") }
                                }
                            }
                        }
                    }
                }
                HorizontalDivider(color = headerDivider, thickness = 0.7.dp)
            }
        }

        // 履歴ナビゲーション（1.2.0: 必要なときだけ静かに表示）
        pinnedMessage?.let { pinned ->
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(if (dark) Color(0xD821242B) else Color(0xE8EEF2F8))
                    .clickable {
                        searchResults = null
                        scope.launch { loadPage(beforeId = null, fromId = pinned.id, allowReadMark = false) }
                    }
                    .padding(start = 14.dp, end = 6.dp, top = 7.dp, bottom = 7.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                ChatPinGlyph(tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(15.dp))
                Text(
                    text = pinned.text,
                    style = MaterialTheme.typography.labelMedium,
                    color = headerFg,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                Box(
                    modifier = Modifier
                        .size(28.dp)
                        .clip(CircleShape)
                        .clickable {
                            localStore.setPinnedMessage(peer.id, null)
                            pinnedMessage = null
                        },
                    contentAlignment = Alignment.Center,
                ) {
                    ChatCloseGlyph(tint = headerFg.copy(alpha = 0.65f), modifier = Modifier.size(12.dp))
                }
            }
        }

        val pInfo = pageInfo
        if (pInfo != null && (pInfo.older || pInfo.newer || pInfo.firstUnread != null || peer.unreadLastId != null)) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(headerBarBg.copy(alpha = if (dark) 0.52f else 0.60f))
                    .padding(horizontal = 10.dp),
                horizontalArrangement = Arrangement.spacedBy(4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (pInfo.older && messages.isNotEmpty()) {
                    TextButton(
                        onClick = {
                            val oldestId = messages.first().first.id.toLong()
                            scope.launch { loadPage(beforeId = oldestId, fromId = null, allowReadMark = false) }
                        },
                        contentPadding = PaddingValues(horizontal = 8.dp),
                    ) { Text("古い履歴", style = MaterialTheme.typography.labelSmall) }
                }
                if (pInfo.newer) {
                    TextButton(
                        onClick = { scope.launch { loadPage() } },
                        contentPadding = PaddingValues(horizontal = 8.dp),
                    ) { Text("最新へ", style = MaterialTheme.typography.labelSmall) }
                }
                if (pInfo.firstUnread != null) {
                    TextButton(
                        onClick = {
                            scope.launch { loadPage(beforeId = null, fromId = pInfo.firstUnread, allowReadMark = false) }
                        },
                        contentPadding = PaddingValues(horizontal = 8.dp),
                    ) { Text("未読へ", style = MaterialTheme.typography.labelSmall) }
                }
                if (peer.unreadLastId != null) {
                    Spacer(Modifier.weight(1f))
                    TextButton(
                        onClick = { showMarkAllReadDialog = true },
                        contentPadding = PaddingValues(horizontal = 8.dp),
                    ) { Text("すべて既読", style = MaterialTheme.typography.labelSmall) }
                }
            }
        }

        if (statusNotice != null) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 6.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = statusNotice.orEmpty(),
                    style = MaterialTheme.typography.labelSmall,
                    color = Color.White,
                    modifier = Modifier
                        .clip(CircleShape)
                        .background(Color(0xC81C1E24))
                        .padding(horizontal = 14.dp, vertical = 6.dp),
                )
            }
        }

        val shownItems: List<Pair<ChatEncryptedMessage, DecryptedChatPayload?>> =
            searchResults?.matches ?: messages

        LazyColumn(
            state = listState,
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f)
                .padding(horizontal = 10.dp),
            contentPadding = PaddingValues(vertical = 12.dp),
        ) {
            itemsIndexed(shownItems, key = { _, item -> item.first.id }) { index, (meta, payload) ->
                val isMine = meta.senderId == myNumericId
                val prevMeta = shownItems.getOrNull(index - 1)?.first
                val showDatePill = prevMeta == null || !isSameLocalDate(prevMeta.timestampMs, meta.timestampMs)
                val isSameSenderAsPrev = !showDatePill && prevMeta?.senderId == meta.senderId
                val showAvatar = !isMine && !isSameSenderAsPrev
                val topGap = when {
                    index == 0 -> 0.dp
                    showDatePill -> 14.dp
                    isSameSenderAsPrev -> 5.dp
                    else -> 12.dp
                }

                if (showDatePill) {
                    if (index > 0) Spacer(Modifier.height(14.dp))
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 6.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = formatDatePillLabel(meta.timestampMs, dateFormatter),
                            style = MaterialTheme.typography.labelSmall,
                            color = if (useDarkChrome) Color.White.copy(alpha = 0.94f) else Color(0xFF374151),
                            modifier = Modifier
                                .clip(CircleShape)
                                .background(if (useDarkChrome) Color(0x8A101218) else Color(0xFFF1F3F6))
                                .padding(horizontal = 12.dp, vertical = 4.dp),
                        )
                    }
                    Spacer(Modifier.height(8.dp))
                } else if (topGap > 0.dp) {
                    Spacer(Modifier.height(topGap))
                }

                val quotedMsg = payload?.reply?.let { q ->
                    messages.firstOrNull { it.first.id.toLong() == q.id }?.first
                }
                val quoteSenderLabel = when {
                    quotedMsg == null -> displayPeerName
                    quotedMsg.senderId == myNumericId -> "自分"
                    else -> displayPeerName
                }
                val quoteSenderAvatar = when {
                    quotedMsg == null -> peer.avatarDataUrl
                    quotedMsg.senderId == myNumericId -> null
                    else -> peer.avatarDataUrl
                }
                SwipeableReplyMessageRow(
                    meta = meta,
                    payload = payload,
                    isMine = isMine,
                    peerName = displayPeerName,
                    peerAvatarDataUrl = peer.avatarDataUrl,
                    quoteSenderName = quoteSenderLabel,
                    quoteSenderAvatarDataUrl = quoteSenderAvatar,
                    showAvatar = showAvatar,
                    isGroupedTop = isSameSenderAsPrev,
                    timeText = timeFormatter.format(Date(meta.timestampMs)),
                    dark = useDarkChrome,
                    hasCustomBg = chatBgPath != null,
                    onClickAvatar = { showPeerProfile = true },
                    onSwipeReply = {
                        triggerReply(meta, payload)
                    },
                    onLongPress = {
                        haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                        showDetailInSheet = false
                        actionTarget = meta to payload
                    },
                    onJumpToQuote = { quoteId ->
                        searchResults = null
                        scope.launch { loadPage(beforeId = null, fromId = quoteId, allowReadMark = false) }
                    },
                    onPreviewImage = { fileId, attMeta ->
                        openMediaViewer(meta, attMeta)
                    },
                    mediaThumbBitmap = (meta.fileId)?.let { mediaThumbCache[it] },
                    mediaVideoDurationMs = (meta.fileId)?.let { mediaDurationCache[it] },
                    onEnsureMediaThumb = { fileId, attMeta ->
                        if (fileId !in mediaThumbCache && fileId !in mediaThumbInflight &&
                            attMeta.sizeBytes in 1L..24_000_000L &&
                            (isChatImageFileName(attMeta.sanitizedName) || isChatVideoFileName(attMeta.sanitizedName))
                        ) {
                            mediaThumbInflight.add(fileId)
                            scope.launch {
                                try {
                                    when (val r = onDownloadAttachment(fileId, attMeta)) {
                                        is AccountCallResult.Success -> {
                                            if (isChatVideoFileName(attMeta.sanitizedName)) {
                                                val pair = withContext(Dispatchers.IO) {
                                                    extractVideoThumbAndDuration(context, fileId, attMeta.sanitizedName, r.value)
                                                }
                                                pair?.first?.let { mediaThumbCache[fileId] = it }
                                                pair?.second?.let { mediaDurationCache[fileId] = it }
                                            } else {
                                                val bmp = withContext(Dispatchers.IO) { decodeThumbBitmapBounded(r.value, 480) }
                                                if (bmp != null) mediaThumbCache[fileId] = bmp
                                            }
                                        }
                                        is AccountCallResult.Failure -> Unit
                                    }
                                } finally {
                                    mediaThumbInflight.remove(fileId)
                                }
                            }
                        }
                    },
                )
            }
        }

        // 下部入力エリア（左右対称: 40dp×2 左 + 入力ピル + 40dp 送信）
        Surface(
            color = composerBarBg,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Column(modifier = Modifier.fillMaxWidth()) {
            HorizontalDivider(color = headerDivider, thickness = 0.7.dp)
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 12.dp, end = 12.dp, top = 8.dp, bottom = bottomPadding + 8.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                AnimatedVisibility(visible = replyTarget != null) {
                    replyTarget?.let { target ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(14.dp))
                                .background(if (dark) Color(0xFF282B33) else Color(0xFFE7EAEF))
                                .padding(horizontal = 12.dp, vertical = 7.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            ChatReplyArrowGlyph(
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(15.dp),
                            )
                            Text(
                                text = target.text,
                                style = MaterialTheme.typography.labelSmall,
                                color = if (dark) Color(0xFFE5E7EB) else Color(0xFF1F2937),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f),
                            )
                            Box(
                                modifier = Modifier
                                    .size(24.dp)
                                    .clip(CircleShape)
                                    .clickable { replyTarget = null },
                                contentAlignment = Alignment.Center,
                            ) {
                                ChatCloseGlyph(
                                    tint = if (dark) Color(0xFF9CA3AF) else Color(0xFF6B7280),
                                    modifier = Modifier.size(13.dp),
                                )
                            }
                        }
                    }
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    // 左右対称設計: 全アクションボタンを 40dp × 40dp・線幅統一で整列（カメラ・音声入力なし）
                    Box(
                        modifier = Modifier
                            .size(40.dp)
                            .clip(CircleShape)
                            .clickable(enabled = !uploadingAttachment) {
                                fileAttachLauncher.launch(arrayOf("*/*"))
                            },
                        contentAlignment = Alignment.Center,
                    ) {
                        ChatPlusGlyph(
                            tint = composerIconTint,
                            modifier = Modifier.size(21.dp),
                        )
                    }
                    Box(
                        modifier = Modifier
                            .size(40.dp)
                            .clip(CircleShape)
                            .clickable(enabled = !uploadingAttachment) {
                                mediaAttachLauncher.launch(
                                    PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageAndVideo),
                                )
                            },
                        contentAlignment = Alignment.Center,
                    ) {
                        ChatImageGlyph(
                            tint = composerIconTint,
                            modifier = Modifier.size(21.dp),
                        )
                    }
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .heightIn(min = 40.dp)
                            .clip(RoundedCornerShape(20.dp))
                            .background(composerPillBg)
                            .padding(horizontal = 16.dp, vertical = 9.dp),
                        contentAlignment = Alignment.CenterStart,
                    ) {
                        if (draft.isEmpty()) {
                            Text(
                                text = "メッセージ",
                                style = MaterialTheme.typography.bodyMedium,
                                color = composerHintColor,
                            )
                        }
                        BasicTextField(
                            value = draft,
                            onValueChange = { if (it.length <= 2400) draft = it },
                            textStyle = MaterialTheme.typography.bodyMedium.copy(
                                color = composerTextColor,
                            ),
                            cursorBrush = SolidColor(Color(0xFF4FB349)),
                            maxLines = 4,
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                    val canSend = draft.isNotBlank()
                    val sendBg by animateColorAsState(
                        targetValue = if (canSend) Color(0xFF8BD785) else composerDisabledSendBg,
                        animationSpec = tween(180, easing = FastOutSlowInEasing),
                        label = "送信ボタン色",
                    )
                    val sendFg by animateColorAsState(
                        targetValue = if (canSend) Color(0xFF11181C) else composerDisabledSendFg,
                        animationSpec = tween(180, easing = FastOutSlowInEasing),
                        label = "送信アイコン色",
                    )
                    val sendInteraction = remember { MutableInteractionSource() }
                    val sendPressed by sendInteraction.collectIsPressedAsState()
                    val sendScale by animateFloatAsState(
                        targetValue = if (sendPressed && canSend) 0.91f else if (canSend) 1.03f else 1f,
                        animationSpec = spring(dampingRatio = 0.70f, stiffness = 560f),
                        label = "送信ボタンスケール",
                    )
                    Box(
                        modifier = Modifier
                            .size(40.dp)
                            .graphicsLayer {
                                scaleX = sendScale
                                scaleY = sendScale
                            }
                            .clip(CircleShape)
                            .background(sendBg)
                            .clickable(
                                enabled = canSend,
                                interactionSource = sendInteraction,
                                indication = null,
                            ) {
                                val trimmed = draft.trim()
                                if (trimmed.isNotEmpty()) {
                                    val sentReply = replyTarget
                                    draft = ""
                                    replyTarget = null
                                    statusNotice = null
                                    scope.launch {
                                        when (val r = onSend(trimmed, sentReply)) {
                                            is AccountCallResult.Success -> loadPage()
                                            is AccountCallResult.Failure -> {
                                                draft = trimmed
                                                replyTarget = sentReply
                                                statusNotice = r.error.userMessage
                                            }
                                        }
                                    }
                                }
                            },
                        contentAlignment = Alignment.Center,
                    ) {
                        ChatSendGlyph(
                            tint = sendFg,
                            modifier = Modifier.size(19.dp),
                        )
                    }
                }
            }
            }
        }
    }
    }

    // 長押しアクショングリッド＋詳細カード（参照画像 2 枚目準拠・動作機能のみ）
    actionTarget?.let { (meta, payload) ->
        val isMine = meta.senderId == myNumericId
        val copyableText = when (payload) {
            is DecryptedChatPayload.Text -> payload.text
            is DecryptedChatPayload.AttachmentMeta -> payload.sanitizedName
            null -> null
        }
        val isImageAttachment = payload is DecryptedChatPayload.AttachmentMeta &&
            meta.fileId != null &&
            payload.sanitizedName.lowercase().let {
                it.endsWith(".png") || it.endsWith(".jpg") || it.endsWith(".jpeg") || it.endsWith(".gif") || it.endsWith(".webp")
            }

        ChatMessageActionDialog(
            meta = meta,
            payload = payload,
            isMine = isMine,
            senderName = if (isMine) "自分" else peer.name,
            fullTimeText = fullDateTimeFormatter.format(Date(meta.timestampMs)),
            showDetail = showDetailInSheet,
            dark = dark,
            canCopy = copyableText != null,
            canReply = payload != null,
            canPin = copyableText != null,
            isPinned = pinnedMessage?.id == meta.id.toLong(),
            canJumpToQuote = payload?.reply != null,
            canPreviewImage = isImageAttachment,
            onDismiss = {
                actionTarget = null
                showDetailInSheet = false
            },
            onCopy = {
                if (copyableText != null) {
                    clipboard.setText(AnnotatedString(copyableText))
                    statusNotice = "コピーしました"
                }
                actionTarget = null
                showDetailInSheet = false
            },
            onReply = {
                triggerReply(meta, payload)
                actionTarget = null
                showDetailInSheet = false
            },
            onTogglePin = {
                val targetId = meta.id.toLong()
                if (pinnedMessage?.id == targetId) {
                    localStore.setPinnedMessage(peer.id, null)
                    pinnedMessage = null
                    statusNotice = "ピン留めを解除しました"
                } else if (copyableText != null) {
                    val entry = EssentialChatLocalStore.PinnedMessage(targetId, copyableText.take(120))
                    localStore.setPinnedMessage(peer.id, entry)
                    pinnedMessage = entry
                    statusNotice = "メッセージをピン留めしました"
                }
                actionTarget = null
                showDetailInSheet = false
            },
            onToggleDetail = { showDetailInSheet = !showDetailInSheet },
            onJumpToQuote = {
                val quoteId = payload?.reply?.id
                actionTarget = null
                showDetailInSheet = false
                if (quoteId != null) {
                    searchResults = null
                    scope.launch { loadPage(beforeId = null, fromId = quoteId, allowReadMark = false) }
                }
            },
            onPreviewImage = {
                val att = payload as? DecryptedChatPayload.AttachmentMeta
                actionTarget = null
                showDetailInSheet = false
                if (att != null) openMediaViewer(meta, att)
            },
            onRequestRemove = {
                actionTarget = null
                showDetailInSheet = false
                removeConfirmTarget = meta
            },
        )
    }

    removeConfirmTarget?.let { target ->
        AlertDialog(
            onDismissRequest = { removeConfirmTarget = null },
            title = { Text("送信を取り消しますか") },
            text = { Text("このメッセージを会話から削除します。") },
            confirmButton = {
                TextButton(onClick = {
                    val removeId = target.id
                    removeConfirmTarget = null
                    scope.launch {
                        when (val r = onRemove(removeId)) {
                            is AccountCallResult.Success -> loadPage(fromId = messages.firstOrNull()?.first?.id?.toLong())
                            is AccountCallResult.Failure -> statusNotice = r.error.userMessage
                        }
                    }
                }) { Text("取消", color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = { TextButton(onClick = { removeConfirmTarget = null }) { Text("キャンセル") } },
        )
    }

    if (showSafetyDialog) {
        val safety = remember(myPubBase64, peer.pubBase64) {
            AccountCrypto.computeSafetyNumber(myPubBase64, peer.pubBase64)
        }
        AlertDialog(
            onDismissRequest = { showSafetyDialog = false },
            title = { Text("手動照合値") },
            text = { Text("別経路で相手と全桁が一致するか確認してください。\n\n$safety") },
            confirmButton = { TextButton(onClick = { showSafetyDialog = false }) { Text("閉じる") } },
        )
    }

    if (showBlockDialog) {
        AlertDialog(
            onDismissRequest = { showBlockDialog = false },
            title = { Text("${peer.name} をブロックしますか") },
            text = { Text("ブロック中は双方の会話・送信・既読・添付取得が停止されます。既存の保存ファイルや鍵は削除されません。") },
            confirmButton = {
                TextButton(onClick = {
                    showBlockDialog = false
                    scope.launch {
                        val r = onBlock()
                        if (r is AccountCallResult.Failure) statusNotice = r.error.userMessage
                    }
                }) { Text("ブロック", color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = { TextButton(onClick = { showBlockDialog = false }) { Text("キャンセル") } },
        )
    }

    if (showMarkAllReadDialog && peer.unreadLastId != null) {
        AlertDialog(
            onDismissRequest = { showMarkAllReadDialog = false },
            title = { Text("未読をすべて既読にしますか") },
            text = { Text("ID ${peer.unreadLastId} までのメッセージを既読にします。") },
            confirmButton = {
                TextButton(onClick = {
                    showMarkAllReadDialog = false
                    scope.launch {
                        when (val r = onMarkRead(peer.unreadLastId)) {
                            is AccountCallResult.Success -> loadPage()
                            is AccountCallResult.Failure -> statusNotice = r.error.userMessage
                        }
                    }
                }) { Text("既読にする") }
            },
            dismissButton = { TextButton(onClick = { showMarkAllReadDialog = false }) { Text("キャンセル") } },
        )
    }

    viewerItem?.let { item ->
        val galleryEntries = remember(messages) {
            messages.mapNotNull { (m, p) ->
                val att = p as? DecryptedChatPayload.AttachmentMeta ?: return@mapNotNull null
                val fid = m.fileId ?: return@mapNotNull null
                if (!isChatImageFileName(att.sanitizedName) && !isChatVideoFileName(att.sanitizedName)) return@mapNotNull null
                Triple(m, att, fid)
            }.reversed()
        }
        ChatMediaViewerDialog(
            item = item,
            loading = viewerLoading,
            galleryEntries = galleryEntries,
            thumbCache = mediaThumbCache,
            onDismiss = ::closeViewer,
            onSelectGalleryEntry = { m, att -> openMediaViewer(m, att) },
            onDelete = if (item.isMine) {
                {
                    val target = item.meta
                    closeViewer()
                    removeConfirmTarget = target
                }
            } else null,
            onShare = {
                val bytes = item.rawBytes
                if (bytes != null) {
                    scope.launch {
                        val shared = withContext(Dispatchers.IO) { shareChatMedia(context, item.att.sanitizedName, bytes) }
                        if (!shared) statusNotice = "共有できませんでした。"
                    }
                }
            },
            onSave = {
                val bytes = item.rawBytes
                if (bytes != null) {
                    scope.launch {
                        val ok = withContext(Dispatchers.IO) {
                            saveChatMediaToGallery(context, item.att.sanitizedName, bytes, item.isVideo)
                        }
                        statusNotice = if (ok) "端末に保存しました" else "保存に失敗しました"
                    }
                }
            },
        )
    }

    if (showArchiveDialog) {
        ChatArchiveDialog(
            localStore = localStore,
            initialPeerId = peer.id,
            onDismiss = { showArchiveDialog = false },
        )
    }

    if (showPeerProfile) {
        ChatPeerProfileDialog(
            peer = peer,
            currentAlias = peerAlias,
            isAdminViewer = isAdminViewer,
            isMuted = peerMuted,
            onDismiss = { showPeerProfile = false },
            onSaveAlias = { newAlias ->
                localStore.setPeerAlias(peer.id, newAlias)
                peerAlias = newAlias.trim()
                showPeerProfile = false
                statusNotice = if (peerAlias.isBlank()) "元の表示名に戻しました" else "表示名を保存しました"
            },
            onToggleMute = {
                peerMuted = localStore.toggleMutePeer(peer.id).second
                EssentialChatNotificationHelper.notifyBadgeChanged()
            },
        )
    }
}

/** `ANTIGRAVITY_HANDOFF.md` 1.3.0: 寸法上限を検証した上で長辺最大 1,600px に縮小してデコード。 */
private fun decodePreviewBitmapBounded(bytes: ByteArray): Bitmap? {
    if (bytes.isEmpty() || bytes.size.toLong() > AccountCrypto.MAX_PREVIEW_FILE_BYTES) return null
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
    val mime = bounds.outMimeType ?: return null
    if (!AccountCrypto.isPreviewImageAllowed(mime, bounds.outWidth, bounds.outHeight, bytes.size.toLong())) {
        return null
    }
    var sample = 1
    while (maxOf(bounds.outWidth, bounds.outHeight) / sample > AccountCrypto.MAX_PREVIEW_RENDER_EDGE_PX) {
        sample *= 2
    }
    return BitmapFactory.decodeByteArray(bytes, 0, bytes.size, BitmapFactory.Options().apply { inSampleSize = sample })
}

@Composable
private fun ChatBubbleGlyph(tint: Color, modifier: Modifier = Modifier) {
    Canvas(modifier) {
        val w = size.width
        val h = size.height
        val stroke = Stroke(width = size.minDimension * 0.1f, cap = StrokeCap.Round, join = StrokeJoin.Round)
        drawRoundRect(
            color = tint,
            topLeft = Offset(w * 0.12f, h * 0.16f),
            size = Size(w * 0.76f, h * 0.56f),
            cornerRadius = CornerRadius(w * 0.22f, w * 0.22f),
            style = stroke,
        )
        val tail = Path().apply {
            moveTo(w * 0.30f, h * 0.72f)
            lineTo(w * 0.22f, h * 0.88f)
            lineTo(w * 0.46f, h * 0.72f)
        }
        drawPath(tail, color = tint, style = stroke)
    }
}

/** メッセージ本文の URL を下線付きクリック可能リンクへ変換する。 */
private fun buildLinkAnnotatedText(
    raw: String,
    textColor: Color,
    linkColor: Color,
    onOpenUrl: (String) -> Unit,
): AnnotatedString = buildAnnotatedString {
    var cursor = 0
    for (match in EssentialChatLinkPreview.urlRegex.findAll(raw)) {
        val start = match.range.first
        val end = match.range.last + 1
        if (start > cursor) {
            withStyle(SpanStyle(color = textColor)) {
                append(raw.substring(cursor, start))
            }
        }
        val urlText = match.value.trimEnd('.', ',', ')', ']', '。', '、', '！', '？')
        val trailing = match.value.substring(urlText.length)
        val link = LinkAnnotation.Url(
            url = urlText,
            linkInteractionListener = { onOpenUrl(urlText) },
        )
        withLink(link) {
            withStyle(SpanStyle(color = linkColor, textDecoration = TextDecoration.Underline)) {
                append(urlText)
            }
        }
        if (trailing.isNotEmpty()) {
            withStyle(SpanStyle(color = textColor)) { append(trailing) }
        }
        cursor = end
    }
    if (cursor < raw.length) {
        withStyle(SpanStyle(color = textColor)) { append(raw.substring(cursor)) }
    }
}

/** 2つの Unix ミリ秒が端末のローカル日付で同一日か判定する。 */
private fun isSameLocalDate(aMs: Long, bMs: Long): Boolean {
    val calA = Calendar.getInstance().apply { timeInMillis = aMs }
    val calB = Calendar.getInstance().apply { timeInMillis = bMs }
    return calA.get(Calendar.YEAR) == calB.get(Calendar.YEAR) &&
        calA.get(Calendar.DAY_OF_YEAR) == calB.get(Calendar.DAY_OF_YEAR)
}

/** 日付セパレータピル用ラベル（今日 / 昨日 / M月d日(E)）。 */
private fun formatDatePillLabel(tsMs: Long, formatter: SimpleDateFormat): String {
    val now = Calendar.getInstance()
    val target = Calendar.getInstance().apply { timeInMillis = tsMs }
    if (now.get(Calendar.YEAR) == target.get(Calendar.YEAR)) {
        val dayDiff = now.get(Calendar.DAY_OF_YEAR) - target.get(Calendar.DAY_OF_YEAR)
        if (dayDiff == 0) return "今日"
        if (dayDiff == 1) return "昨日"
    }
    return formatter.format(Date(tsMs))
}

/**
 * 参照画像 1 枚目準拠の吹き出し＋右→左スワイプ返信（Spring 物理追従）＋長押し対応行。
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun SwipeableReplyMessageRow(
    meta: ChatEncryptedMessage,
    payload: DecryptedChatPayload?,
    isMine: Boolean,
    peerName: String,
    peerAvatarDataUrl: String? = null,
    quoteSenderName: String,
    quoteSenderAvatarDataUrl: String? = null,
    showAvatar: Boolean,
    isGroupedTop: Boolean,
    timeText: String,
    dark: Boolean,
    hasCustomBg: Boolean = false,
    onClickAvatar: () -> Unit,
    onSwipeReply: () -> Unit,
    onLongPress: () -> Unit,
    onJumpToQuote: (Long) -> Unit,
    onPreviewImage: (String, DecryptedChatPayload.AttachmentMeta) -> Unit,
    mediaThumbBitmap: Bitmap? = null,
    mediaVideoDurationMs: Long? = null,
    onEnsureMediaThumb: (String, DecryptedChatPayload.AttachmentMeta) -> Unit = { _, _ -> },
) {
    val scope = rememberCoroutineScope()
    val haptics = LocalHapticFeedback.current
    val density = LocalDensity.current
    val triggerPx = with(density) { 56.dp.toPx() }
    val maxPullPx = with(density) { 80.dp.toPx() }
    val offsetX = remember(meta.id) { Animatable(0f) }
    var armed by remember(meta.id) { mutableStateOf(false) }
    var rawDrag by remember(meta.id) { mutableStateOf(0f) }

    val myBubbleColor = if (dark) Color(0xFF8BD785) else Color(0xFF9BE293)
    val myBubbleText = Color(0xFF11181C)
    val peerBubbleColor = if (dark) Color(0xFF24262B) else Color(0xFFF1F3F6)
    val peerBubbleText = if (dark) Color(0xFFF3F4F6) else Color(0xFF15171C)
    val metaTextColor = if (dark || hasCustomBg) Color.White.copy(alpha = 0.88f) else Color(0xFF6B7280)
    val metaShadow = if (hasCustomBg) Shadow(color = Color(0xA6000000), offset = Offset(0f, 1f), blurRadius = 4f) else null
    val metaTextStyle = MaterialTheme.typography.labelSmall.copy(
        fontSize = 10.sp,
        lineHeight = 12.sp,
        color = metaTextColor,
        shadow = metaShadow,
    )

    val bubbleShape = if (isMine) {
        RoundedCornerShape(
            topStart = 20.dp,
            topEnd = if (isGroupedTop) 16.dp else 5.dp,
            bottomStart = 20.dp,
            bottomEnd = 20.dp,
        )
    } else {
        RoundedCornerShape(
            topStart = if (isGroupedTop) 16.dp else 5.dp,
            topEnd = 20.dp,
            bottomStart = 20.dp,
            bottomEnd = 20.dp,
        )
    }

    val swipeProgress = (-offsetX.value / triggerPx).coerceIn(0f, 1f)

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .pointerInput(meta.id, payload != null) {
                if (payload == null) return@pointerInput
                detectHorizontalDragGestures(
                    onDragStart = {
                        rawDrag = offsetX.value
                        armed = -offsetX.value >= triggerPx
                    },
                    onHorizontalDrag = { change, dragAmount ->
                        val candidate = rawDrag + dragAmount
                        if (candidate < 0f || offsetX.value < 0f) {
                            change.consume()
                            rawDrag = candidate.coerceAtMost(0f)
                            val pull = abs(rawDrag)
                            // しきい値超過後は指数減衰で自然な弾性抵抗を与える
                            val damped = if (pull <= triggerPx) {
                                pull
                            } else {
                                triggerPx + (maxPullPx - triggerPx) * (1f - exp(-(pull - triggerPx) / (maxPullPx * 0.9f)))
                            }
                            val nowArmed = damped >= triggerPx
                            if (nowArmed && !armed) {
                                haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            }
                            armed = nowArmed
                            scope.launch { offsetX.snapTo(-damped) }
                        }
                    },
                    onDragEnd = {
                        val shouldReply = -offsetX.value >= triggerPx
                        rawDrag = 0f
                        armed = false
                        if (shouldReply) onSwipeReply()
                        scope.launch {
                            offsetX.animateTo(
                                targetValue = 0f,
                                animationSpec = spring(
                                    dampingRatio = 0.78f,
                                    stiffness = Spring.StiffnessMediumLow,
                                ),
                            )
                        }
                    },
                    onDragCancel = {
                        rawDrag = 0f
                        armed = false
                        scope.launch {
                            offsetX.animateTo(
                                targetValue = 0f,
                                animationSpec = spring(
                                    dampingRatio = 0.78f,
                                    stiffness = Spring.StiffnessMediumLow,
                                ),
                            )
                        }
                    },
                )
            },
    ) {
        // スワイプ進行度に連動して右側に出現する丸型リプライインジケータ
        if (swipeProgress > 0.02f) {
            Box(
                modifier = Modifier
                    .align(Alignment.CenterEnd)
                    .padding(end = 6.dp)
                    .size(34.dp)
                    .graphicsLayer {
                        alpha = swipeProgress
                        val scale = 0.6f + 0.4f * swipeProgress + if (armed) 0.08f else 0f
                        scaleX = scale
                        scaleY = scale
                    }
                    .clip(CircleShape)
                    .background(if (armed) Color(0xFF8BD785) else Color(0xAA1C1E24)),
                contentAlignment = Alignment.Center,
            ) {
                ChatReplyArrowGlyph(
                    tint = if (armed) Color(0xFF11181C) else Color.White,
                    modifier = Modifier.size(16.dp),
                )
            }
        }

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .graphicsLayer { translationX = offsetX.value },
            horizontalArrangement = if (isMine) Arrangement.End else Arrangement.Start,
            verticalAlignment = Alignment.Bottom,
        ) {
            if (!isMine) {
                Box(
                    modifier = Modifier
                        .width(34.dp)
                        .align(Alignment.Top),
                    contentAlignment = Alignment.TopCenter,
                ) {
                    if (showAvatar) {
                        ChatPeerAvatar(
                            displayName = peerName,
                            avatarDataUrl = peerAvatarDataUrl,
                            size = 30.dp,
                            containerColor = if (dark) Color(0xFF394150) else Color(0xFFCBD5E1),
                            textColor = if (dark) Color.White else Color(0xFF1E293B),
                            textStyle = MaterialTheme.typography.labelMedium,
                            modifier = Modifier.clickable(onClick = onClickAvatar),
                        )
                    }
                }
                Spacer(Modifier.width(6.dp))
            }

            if (isMine) {
                Column(
                    horizontalAlignment = Alignment.End,
                    verticalArrangement = Arrangement.spacedBy(1.dp),
                    modifier = Modifier.padding(end = 6.dp, bottom = 2.dp),
                ) {
                    if (meta.seen == 1) Text("既読", style = metaTextStyle)
                    Text(timeText, style = metaTextStyle)
                }
            }

            val uriHandler = LocalUriHandler.current
            val extractedUrl = remember(payload) {
                if (payload is DecryptedChatPayload.Text) EssentialChatLinkPreview.extractFirstUrl(payload.text) else null
            }
            var linkPreview by remember(extractedUrl) { mutableStateOf<EssentialChatLinkPreview.PreviewData?>(null) }
            var linkThumb by remember(extractedUrl) { mutableStateOf<Bitmap?>(null) }
            LaunchedEffect(extractedUrl) {
                if (extractedUrl == null) {
                    linkPreview = null
                    linkThumb = null
                } else {
                    val data = EssentialChatLinkPreview.fetchPreview(extractedUrl)
                    linkPreview = data
                    linkThumb = data?.imageUrl?.let { EssentialChatLinkPreview.fetchThumbnail(it) }
                }
            }

            Column(
                modifier = Modifier.widthIn(min = 44.dp, max = 276.dp),
                horizontalAlignment = if (isMine) Alignment.End else Alignment.Start,
                verticalArrangement = Arrangement.spacedBy(5.dp),
            ) {
            val isMediaOnlyBubble = payload is DecryptedChatPayload.AttachmentMeta &&
                meta.fileId != null &&
                payload.reply == null &&
                (isChatImageFileName(payload.sanitizedName) || isChatVideoFileName(payload.sanitizedName))
            Column(
                modifier = Modifier
                    .widthIn(min = 44.dp, max = 276.dp)
                    .clip(if (isMediaOnlyBubble) RoundedCornerShape(16.dp) else bubbleShape)
                    .background(if (isMediaOnlyBubble) Color.Transparent else if (isMine) myBubbleColor else peerBubbleColor)
                    .combinedClickable(
                        onClick = {},
                        onLongClick = onLongPress,
                    ),
            ) {
                // 参照画像 2 枚目準拠のリプライ表示（丸アバター＋太字送信者名＋引用抜粋＋全幅区切り線）
                payload?.reply?.let { quote ->
                    val quoteFg = if (isMine) myBubbleText else peerBubbleText
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { onJumpToQuote(quote.id) }
                            .padding(horizontal = 13.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(9.dp),
                    ) {
                        ChatPeerAvatar(
                            displayName = quoteSenderName,
                            avatarDataUrl = quoteSenderAvatarDataUrl,
                            size = 28.dp,
                            containerColor = if (isMine) Color(0x3311181C) else Color(0xFF4B5563),
                            textColor = if (isMine) Color(0xFF11181C) else Color.White,
                            textStyle = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.Bold,
                        )
                        Column(
                            modifier = Modifier.weight(1f),
                            verticalArrangement = Arrangement.spacedBy(1.dp),
                        ) {
                            Text(
                                text = quoteSenderName,
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.Bold,
                                color = quoteFg,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Text(
                                text = quote.text,
                                style = MaterialTheme.typography.labelSmall,
                                color = quoteFg.copy(alpha = 0.68f),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                    HorizontalDivider(
                        color = quoteFg.copy(alpha = 0.14f),
                        thickness = 0.7.dp,
                    )
                }

                Box(
                    modifier = if (isMediaOnlyBubble) Modifier else Modifier.padding(horizontal = 13.dp, vertical = 10.dp),
                ) {
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                when (payload) {
                    is DecryptedChatPayload.Text -> {
                        val linkColor = if (isMine) Color(0xFF0A5C8A) else if (dark) Color(0xFF60A5FA) else Color(0xFF1D4ED8)
                        val bodyColor = if (isMine) myBubbleText else peerBubbleText
                        val annotated = remember(payload.text, linkColor, bodyColor) {
                            buildLinkAnnotatedText(payload.text, bodyColor, linkColor) { clickedUrl ->
                                runCatching { uriHandler.openUri(clickedUrl) }
                            }
                        }
                        Text(
                            text = annotated,
                            style = MaterialTheme.typography.bodyMedium.copy(lineHeight = 20.sp),
                            color = bodyColor,
                        )
                    }
                    is DecryptedChatPayload.AttachmentMeta -> {
                        val fileId = meta.fileId
                        val isImageName = isChatImageFileName(payload.sanitizedName)
                        val isVideoName = isChatVideoFileName(payload.sanitizedName)
                        if (fileId != null && (isImageName || isVideoName)) {
                            LaunchedEffect(fileId) { onEnsureMediaThumb(fileId, payload) }
                            Box(
                                modifier = Modifier
                                    .widthIn(min = 120.dp, max = 224.dp)
                                    .heightIn(min = 110.dp, max = 270.dp)
                                    .clip(RoundedCornerShape(16.dp))
                                    .background(if (dark) Color(0xFF1A1D24) else Color(0xFFE5E7EB))
                                    .combinedClickable(
                                        onClick = { onPreviewImage(fileId, payload) },
                                        onLongClick = onLongPress,
                                    ),
                                contentAlignment = Alignment.Center,
                            ) {
                                val thumb = mediaThumbBitmap
                                if (thumb != null && !thumb.isRecycled) {
                                    Image(
                                        bitmap = thumb.asImageBitmap(),
                                        contentDescription = payload.sanitizedName,
                                        contentScale = ContentScale.Crop,
                                        modifier = Modifier.fillMaxWidth().heightIn(max = 270.dp),
                                    )
                                } else {
                                    Box(
                                        modifier = Modifier
                                            .width(196.dp)
                                            .height(142.dp),
                                        contentAlignment = Alignment.Center,
                                    ) {
                                        if (!isVideoName) {
                                            ChatImageGlyph(
                                                tint = (if (dark) Color.White else Color(0xFF4B5563)).copy(alpha = 0.72f),
                                                modifier = Modifier.size(34.dp),
                                            )
                                        }
                                    }
                                }
                                if (isVideoName) {
                                    Box(
                                        modifier = Modifier
                                            .size(46.dp)
                                            .clip(CircleShape)
                                            .background(Color(0x88000000)),
                                        contentAlignment = Alignment.Center,
                                    ) {
                                        ChatPlayGlyph(tint = Color.White, modifier = Modifier.size(22.dp))
                                    }
                                    mediaVideoDurationMs?.let { durMs ->
                                        Text(
                                            text = formatMediaClockMs(durMs),
                                            style = MaterialTheme.typography.labelSmall.copy(
                                                fontSize = 11.sp,
                                                fontWeight = FontWeight.SemiBold,
                                            ),
                                            color = Color.White,
                                            modifier = Modifier
                                                .align(Alignment.BottomEnd)
                                                .padding(8.dp)
                                                .clip(CircleShape)
                                                .background(Color(0x99000000))
                                                .padding(horizontal = 7.dp, vertical = 2.dp),
                                        )
                                    }
                                }
                            }
                        } else {
                            Text(
                                text = payload.sanitizedName,
                                style = MaterialTheme.typography.bodyMedium,
                                fontWeight = FontWeight.Medium,
                                color = if (isMine) myBubbleText else peerBubbleText,
                            )
                        }
                    }
                    null -> Text(
                        text = "復号できないメッセージ",
                        style = MaterialTheme.typography.bodyMedium,
                        color = (if (isMine) myBubbleText else peerBubbleText).copy(alpha = 0.65f),
                    )
                }
                    }
                }
            }

            // 参照画像 1 枚目準拠のリンクプレビューカード（サムネイル＋中央再生ボタン＋タイトル＋説明）
            linkPreview?.let { preview ->
                val cardBg = if (isMine) myBubbleColor else peerBubbleColor
                val cardFg = if (isMine) myBubbleText else peerBubbleText
                Column(
                    modifier = Modifier
                        .widthIn(min = 210.dp, max = 276.dp)
                        .clip(RoundedCornerShape(18.dp))
                        .background(cardBg)
                        .clickable { runCatching { uriHandler.openUri(preview.url) } },
                ) {
                    linkThumb?.let { thumb ->
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(152.dp)
                                .background(Color(0xFF101216)),
                            contentAlignment = Alignment.Center,
                        ) {
                            Image(
                                bitmap = thumb.asImageBitmap(),
                                contentDescription = preview.title,
                                contentScale = ContentScale.Crop,
                                modifier = Modifier.fillMaxSize(),
                            )
                            if (preview.isYouTube) {
                                Canvas(modifier = Modifier.size(46.dp)) {
                                    val tri = Path().apply {
                                        moveTo(size.width * 0.24f, size.height * 0.14f)
                                        lineTo(size.width * 0.86f, size.height * 0.50f)
                                        lineTo(size.width * 0.24f, size.height * 0.86f)
                                        close()
                                    }
                                    drawPath(tri, color = Color.White.copy(alpha = 0.94f))
                                }
                            }
                        }
                    }
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 13.dp, vertical = 10.dp),
                        verticalArrangement = Arrangement.spacedBy(3.dp),
                    ) {
                        Text(
                            text = preview.title,
                            style = MaterialTheme.typography.bodyMedium,
                            fontWeight = FontWeight.Bold,
                            color = cardFg,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                        if (preview.description.isNotBlank()) {
                            Text(
                                text = preview.description,
                                style = MaterialTheme.typography.bodySmall,
                                color = cardFg.copy(alpha = 0.65f),
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }
            }
            }

            if (!isMine) {
                Text(
                    text = timeText,
                    style = metaTextStyle,
                    modifier = Modifier.padding(start = 6.dp, bottom = 2.dp),
                )
            }
        }
    }
}

/** 参照画像 2 枚目準拠の長押しアクショングリッド＋詳細情報パネル（動作項目のみ）。 */
@Composable
private fun ChatMessageActionDialog(
    meta: ChatEncryptedMessage,
    payload: DecryptedChatPayload?,
    isMine: Boolean,
    senderName: String,
    fullTimeText: String,
    showDetail: Boolean,
    dark: Boolean,
    canCopy: Boolean,
    canReply: Boolean,
    canPin: Boolean,
    isPinned: Boolean,
    canJumpToQuote: Boolean,
    canPreviewImage: Boolean,
    onDismiss: () -> Unit,
    onCopy: () -> Unit,
    onReply: () -> Unit,
    onTogglePin: () -> Unit,
    onToggleDetail: () -> Unit,
    onJumpToQuote: () -> Unit,
    onPreviewImage: () -> Unit,
    onRequestRemove: () -> Unit,
) {
    val sheetBg = if (dark) Color(0xF51D1F25) else Color(0xFAFFFFFF)
    val fg = if (dark) Color(0xFFF3F4F6) else Color(0xFF16181D)
    val subFg = fg.copy(alpha = 0.65f)
    val dividerColor = fg.copy(alpha = 0.10f)
    val errColor = if (dark) Color(0xFFF87171) else Color(0xFFB91C1C)

    data class SheetAction(
        val label: String,
        val tint: Color,
        val glyph: @Composable (Color) -> Unit,
        val onClick: () -> Unit,
    )

    val actions = buildList {
        if (canCopy) add(SheetAction("コピー", fg, { ChatCopyGlyph(it, Modifier.size(21.dp)) }, onCopy))
        if (canReply) add(SheetAction("リプライ", fg, { ChatReplyArrowGlyph(it, Modifier.size(21.dp)) }, onReply))
        if (canPin) add(SheetAction(if (isPinned) "ピン解除" else "ピン留め", fg, { ChatPinGlyph(it, Modifier.size(21.dp)) }, onTogglePin))
        add(SheetAction(if (showDetail) "メニュー" else "詳細", fg, { ChatInfoGlyph(it, Modifier.size(21.dp)) }, onToggleDetail))
        if (isMine) add(SheetAction("送信取消", errColor, { ChatTrashGlyph(it, Modifier.size(21.dp)) }, onRequestRemove))
        if (canJumpToQuote) add(SheetAction("元へ移動", fg, { ChatJumpGlyph(it, Modifier.size(21.dp)) }, onJumpToQuote))
        if (canPreviewImage) add(SheetAction("プレビュー", fg, { ChatImageGlyph(it, Modifier.size(21.dp)) }, onPreviewImage))
    }

    val excerpt = when (payload) {
        is DecryptedChatPayload.Text -> payload.text
        is DecryptedChatPayload.AttachmentMeta -> payload.sanitizedName
        null -> "復号できないメッセージ"
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp)
                .clip(RoundedCornerShape(22.dp))
                .background(sheetBg),
        ) {
            // 対象メッセージ抜粋
            Text(
                text = excerpt,
                style = MaterialTheme.typography.bodySmall,
                color = subFg,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 18.dp, vertical = 12.dp),
            )
            HorizontalDivider(color = dividerColor, thickness = 0.7.dp)

            if (showDetail) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 18.dp, vertical = 14.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    ChatDetailRow("送信者", senderName, fg, subFg)
                    ChatDetailRow("日時", fullTimeText, fg, subFg)
                    ChatDetailRow("ID", meta.id.toString(), fg, subFg)
                    if (isMine) ChatDetailRow("状態", if (meta.seen == 1) "既読" else "未読", fg, subFg)
                    if (payload is DecryptedChatPayload.AttachmentMeta) {
                        ChatDetailRow("サイズ", "${payload.sizeBytes} B", fg, subFg)
                    }
                    ChatDetailRow("暗号", "AES-256-GCM (ECDH P-256)", fg, subFg)
                    Spacer(Modifier.height(4.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.End,
                    ) {
                        TextButton(onClick = onToggleDetail) { Text("戻る") }
                        TextButton(onClick = onDismiss) { Text("閉じる") }
                    }
                }
            } else {
                // 参照画像 2 枚目風の 4 列グリッド
                val rows = actions.chunked(4)
                Column(modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp)) {
                    rows.forEach { rowItems ->
                        Row(modifier = Modifier.fillMaxWidth()) {
                            rowItems.forEach { act ->
                                Column(
                                    modifier = Modifier
                                        .weight(1f)
                                        .clip(RoundedCornerShape(14.dp))
                                        .clickable(onClick = act.onClick)
                                        .padding(vertical = 14.dp, horizontal = 4.dp),
                                    horizontalAlignment = Alignment.CenterHorizontally,
                                    verticalArrangement = Arrangement.spacedBy(7.dp),
                                ) {
                                    act.glyph(act.tint)
                                    Text(
                                        text = act.label,
                                        style = MaterialTheme.typography.labelSmall,
                                        color = act.tint,
                                        maxLines = 1,
                                        textAlign = TextAlign.Center,
                                    )
                                }
                            }
                            repeat(4 - rowItems.size) {
                                Spacer(Modifier.weight(1f))
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ChatDetailRow(label: String, value: String, fg: Color, subFg: Color) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(label, style = MaterialTheme.typography.labelSmall, color = subFg)
        Text(value, style = MaterialTheme.typography.bodySmall, color = fg, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
private fun ChatBackChevronGlyph(tint: Color, modifier: Modifier = Modifier) {
    Canvas(modifier) {
        val stroke = Stroke(width = size.minDimension * 0.11f, cap = StrokeCap.Round, join = StrokeJoin.Round)
        val p = Path().apply {
            moveTo(size.width * 0.66f, size.height * 0.18f)
            lineTo(size.width * 0.32f, size.height * 0.50f)
            lineTo(size.width * 0.66f, size.height * 0.82f)
        }
        drawPath(p, color = tint, style = stroke)
    }
}

@Composable
private fun ChatSearchGlyph(tint: Color, modifier: Modifier = Modifier) {
    Canvas(modifier) {
        val stroke = Stroke(width = size.minDimension * 0.10f, cap = StrokeCap.Round)
        val r = size.minDimension * 0.28f
        val c = Offset(size.width * 0.44f, size.height * 0.44f)
        drawCircle(color = tint, radius = r, center = c, style = stroke)
        drawLine(
            color = tint,
            start = Offset(c.x + r * 0.72f, c.y + r * 0.72f),
            end = Offset(size.width * 0.84f, size.height * 0.84f),
            strokeWidth = stroke.width,
            cap = StrokeCap.Round,
        )
    }
}

@Composable
private fun ChatMenuBarsGlyph(tint: Color, modifier: Modifier = Modifier) {
    Canvas(modifier) {
        val sw = size.minDimension * 0.10f
        listOf(0.28f, 0.50f, 0.72f).forEach { y ->
            drawLine(
                color = tint,
                start = Offset(size.width * 0.18f, size.height * y),
                end = Offset(size.width * 0.82f, size.height * y),
                strokeWidth = sw,
                cap = StrokeCap.Round,
            )
        }
    }
}

@Composable
private fun ChatReplyArrowGlyph(tint: Color, modifier: Modifier = Modifier) {
    Canvas(modifier) {
        val stroke = Stroke(width = size.minDimension * 0.11f, cap = StrokeCap.Round, join = StrokeJoin.Round)
        val arrow = Path().apply {
            moveTo(size.width * 0.40f, size.height * 0.22f)
            lineTo(size.width * 0.16f, size.height * 0.46f)
            lineTo(size.width * 0.40f, size.height * 0.70f)
        }
        drawPath(arrow, color = tint, style = stroke)
        val curve = Path().apply {
            moveTo(size.width * 0.18f, size.height * 0.46f)
            lineTo(size.width * 0.56f, size.height * 0.46f)
            cubicTo(size.width * 0.76f, size.height * 0.46f, size.width * 0.84f, size.height * 0.58f, size.width * 0.84f, size.height * 0.78f)
        }
        drawPath(curve, color = tint, style = stroke)
    }
}

/** `content://` URI からファイル名とバイト列（上限 50MB）を安全に読み込む。 */
private fun readUriBytesWithName(context: Context, uri: Uri): Pair<String, ByteArray>? = runCatching {
    val maxBytes = 50L * 1024 * 1024
    var name = "attachment.bin"
    context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
        if (c.moveToFirst()) {
            c.getString(0)?.takeIf { it.isNotBlank() }?.let { name = it }
        }
    }
    val bytes = context.contentResolver.openInputStream(uri)?.use { input ->
        val out = java.io.ByteArrayOutputStream()
        val buf = ByteArray(16 * 1024)
        var total = 0L
        while (true) {
            val read = input.read(buf)
            if (read <= 0) break
            total += read
            if (total > maxBytes) return null
            out.write(buf, 0, read)
        }
        out.toByteArray()
    } ?: return null
    if (bytes.isEmpty()) return null
    AccountCrypto.sanitizeFileName(name) to bytes
}.getOrNull()

@Composable
private fun ChatPlusGlyph(tint: Color, modifier: Modifier = Modifier) {
    Canvas(modifier) {
        val sw = size.minDimension * 0.10f
        drawLine(tint, Offset(size.width * 0.50f, size.height * 0.16f), Offset(size.width * 0.50f, size.height * 0.84f), sw, StrokeCap.Round)
        drawLine(tint, Offset(size.width * 0.16f, size.height * 0.50f), Offset(size.width * 0.84f, size.height * 0.50f), sw, StrokeCap.Round)
    }
}

@Composable
private fun ChatCloseGlyph(tint: Color, modifier: Modifier = Modifier) {
    Canvas(modifier) {
        val sw = size.minDimension * 0.14f
        drawLine(tint, Offset(size.width * 0.2f, size.height * 0.2f), Offset(size.width * 0.8f, size.height * 0.8f), sw, StrokeCap.Round)
        drawLine(tint, Offset(size.width * 0.8f, size.height * 0.2f), Offset(size.width * 0.2f, size.height * 0.8f), sw, StrokeCap.Round)
    }
}

@Composable
private fun ChatSendGlyph(tint: Color, modifier: Modifier = Modifier) {
    Canvas(modifier) {
        // 丸ボタン内で光学的に中央へ収まるよう微調整した紙飛行機パス
        val p = Path().apply {
            moveTo(size.width * 0.14f, size.height * 0.44f)
            lineTo(size.width * 0.82f, size.height * 0.18f)
            lineTo(size.width * 0.56f, size.height * 0.86f)
            lineTo(size.width * 0.44f, size.height * 0.56f)
            close()
        }
        drawPath(p, color = tint, style = Stroke(width = size.minDimension * 0.09f, cap = StrokeCap.Round, join = StrokeJoin.Round))
    }
}

@Composable
private fun ChatCopyGlyph(tint: Color, modifier: Modifier = Modifier) {
    Canvas(modifier) {
        val s = Stroke(width = size.minDimension * 0.09f, cap = StrokeCap.Round, join = StrokeJoin.Round)
        drawRoundRect(tint, Offset(size.width * 0.32f, size.height * 0.16f), Size(size.width * 0.52f, size.height * 0.56f), CornerRadius(size.width * 0.1f), style = s)
        drawRoundRect(tint, Offset(size.width * 0.16f, size.height * 0.30f), Size(size.width * 0.52f, size.height * 0.56f), CornerRadius(size.width * 0.1f), style = s)
    }
}

@Composable
private fun ChatInfoGlyph(tint: Color, modifier: Modifier = Modifier) {
    Canvas(modifier) {
        val s = Stroke(width = size.minDimension * 0.09f, cap = StrokeCap.Round)
        drawCircle(tint, radius = size.minDimension * 0.38f, style = s)
        drawCircle(tint, radius = size.minDimension * 0.055f, center = Offset(size.width * 0.5f, size.height * 0.32f))
        drawLine(tint, Offset(size.width * 0.5f, size.height * 0.46f), Offset(size.width * 0.5f, size.height * 0.70f), s.width, StrokeCap.Round)
    }
}

@Composable
private fun ChatTrashGlyph(tint: Color, modifier: Modifier = Modifier) {
    Canvas(modifier) {
        val s = Stroke(width = size.minDimension * 0.09f, cap = StrokeCap.Round, join = StrokeJoin.Round)
        drawLine(tint, Offset(size.width * 0.18f, size.height * 0.28f), Offset(size.width * 0.82f, size.height * 0.28f), s.width, StrokeCap.Round)
        drawLine(tint, Offset(size.width * 0.38f, size.height * 0.16f), Offset(size.width * 0.62f, size.height * 0.16f), s.width, StrokeCap.Round)
        drawRoundRect(tint, Offset(size.width * 0.26f, size.height * 0.28f), Size(size.width * 0.48f, size.height * 0.56f), CornerRadius(size.width * 0.08f), style = s)
    }
}

@Composable
private fun ChatJumpGlyph(tint: Color, modifier: Modifier = Modifier) {
    Canvas(modifier) {
        val s = Stroke(width = size.minDimension * 0.10f, cap = StrokeCap.Round, join = StrokeJoin.Round)
        val arrow = Path().apply {
            moveTo(size.width * 0.26f, size.height * 0.42f)
            lineTo(size.width * 0.50f, size.height * 0.18f)
            lineTo(size.width * 0.74f, size.height * 0.42f)
        }
        drawPath(arrow, tint, style = s)
        drawLine(tint, Offset(size.width * 0.50f, size.height * 0.20f), Offset(size.width * 0.50f, size.height * 0.82f), s.width, StrokeCap.Round)
    }
}

@Composable
private fun ChatImageGlyph(tint: Color, modifier: Modifier = Modifier) {
    Canvas(modifier) {
        val s = Stroke(width = size.minDimension * 0.09f, cap = StrokeCap.Round, join = StrokeJoin.Round)
        drawRoundRect(tint, Offset(size.width * 0.14f, size.height * 0.20f), Size(size.width * 0.72f, size.height * 0.60f), CornerRadius(size.width * 0.1f), style = s)
        val m = Path().apply {
            moveTo(size.width * 0.18f, size.height * 0.72f)
            lineTo(size.width * 0.42f, size.height * 0.48f)
            lineTo(size.width * 0.58f, size.height * 0.64f)
            lineTo(size.width * 0.72f, size.height * 0.50f)
            lineTo(size.width * 0.82f, size.height * 0.72f)
        }
        drawPath(m, tint, style = s)
    }
}

@Composable
private fun ChatPinGlyph(tint: Color, modifier: Modifier = Modifier) {
    Canvas(modifier) {
        val s = Stroke(width = size.minDimension * 0.10f, cap = StrokeCap.Round, join = StrokeJoin.Round)
        val head = Path().apply {
            moveTo(size.width * 0.32f, size.height * 0.18f)
            lineTo(size.width * 0.68f, size.height * 0.18f)
            lineTo(size.width * 0.62f, size.height * 0.44f)
            lineTo(size.width * 0.74f, size.height * 0.56f)
            lineTo(size.width * 0.26f, size.height * 0.56f)
            lineTo(size.width * 0.38f, size.height * 0.44f)
            close()
        }
        drawPath(head, tint, style = s)
        drawLine(tint, Offset(size.width * 0.50f, size.height * 0.56f), Offset(size.width * 0.50f, size.height * 0.86f), s.width, StrokeCap.Round)
    }
}

@Composable
private fun ChatArchiveGlyph(tint: Color, modifier: Modifier = Modifier) {
    Canvas(modifier) {
        val s = Stroke(width = size.minDimension * 0.095f, cap = StrokeCap.Round, join = StrokeJoin.Round)
        drawRoundRect(tint, Offset(size.width * 0.14f, size.height * 0.18f), Size(size.width * 0.72f, size.height * 0.18f), CornerRadius(size.width * 0.06f), style = s)
        drawRoundRect(tint, Offset(size.width * 0.20f, size.height * 0.36f), Size(size.width * 0.60f, size.height * 0.46f), CornerRadius(size.width * 0.06f), style = s)
        drawLine(tint, Offset(size.width * 0.40f, size.height * 0.54f), Offset(size.width * 0.60f, size.height * 0.54f), s.width, StrokeCap.Round)
    }
}

@Composable
private fun ChatUserPlusGlyph(tint: Color, modifier: Modifier = Modifier) {
    Canvas(modifier) {
        val s = Stroke(width = size.minDimension * 0.10f, cap = StrokeCap.Round, join = StrokeJoin.Round)
        drawCircle(tint, radius = size.minDimension * 0.17f, center = Offset(size.width * 0.40f, size.height * 0.32f), style = s)
        val body = Path().apply {
            moveTo(size.width * 0.14f, size.height * 0.80f)
            cubicTo(size.width * 0.14f, size.height * 0.58f, size.width * 0.66f, size.height * 0.58f, size.width * 0.66f, size.height * 0.80f)
        }
        drawPath(body, tint, style = s)
        drawLine(tint, Offset(size.width * 0.78f, size.height * 0.30f), Offset(size.width * 0.78f, size.height * 0.54f), s.width, StrokeCap.Round)
        drawLine(tint, Offset(size.width * 0.66f, size.height * 0.42f), Offset(size.width * 0.90f, size.height * 0.42f), s.width, StrokeCap.Round)
    }
}

private fun generateQrBitmap(content: String, sizePx: Int = 480): Bitmap? = runCatching {
    val hints = mapOf(EncodeHintType.MARGIN to 1)
    val matrix = QRCodeWriter().encode(content, BarcodeFormat.QR_CODE, sizePx, sizePx, hints)
    val pixels = IntArray(sizePx * sizePx) { idx ->
        val x = idx % sizePx
        val y = idx / sizePx
        if (matrix.get(x, y)) AndroidColor.BLACK else AndroidColor.WHITE
    }
    Bitmap.createBitmap(pixels, sizePx, sizePx, Bitmap.Config.ARGB_8888)
}.getOrNull()

/** フレンドリンク / QR コードの発行・コード追加＋つながっているフレンド一覧ダイアログ。 */
@Composable
private fun ChatFriendDialog(
    accountOrigin: String,
    connectedPeers: List<ChatPeerInfo>,
    peerAliases: Map<Int, String>,
    isAdminViewer: Boolean,
    onOpenPeer: (ChatPeerInfo) -> Unit,
    onDismiss: () -> Unit,
    onCreateLink: suspend () -> AccountCallResult<Pair<String, Long>>,
    onAddByCode: suspend (String) -> AccountCallResult<String>,
) {
    val scope = rememberCoroutineScope()
    val clipboard = LocalClipboardManager.current
    val dark = LocalEssentialDark.current
    val accent = MaterialTheme.colorScheme.primary
    var linkUrl by remember { mutableStateOf<String?>(null) }
    var qrBitmap by remember { mutableStateOf<Bitmap?>(null) }
    var inputCode by remember { mutableStateOf("") }
    var loading by remember { mutableStateOf(false) }
    var notice by remember { mutableStateOf<String?>(null) }
    var isError by remember { mutableStateOf(false) }

    suspend fun issueNewLink() {
        loading = true
        isError = false
        when (val res = onCreateLink()) {
            is AccountCallResult.Success -> {
                val url = "${accountOrigin.trimEnd('/')}/#${res.value.first}"
                linkUrl = url
                val generated = generateQrBitmap(url)
                qrBitmap?.recycle()
                qrBitmap = generated
                notice = "24時間有効・1回限りのリンクです"
            }
            is AccountCallResult.Failure -> {
                isError = true
                notice = res.error.userMessage
            }
        }
        loading = false
    }

    LaunchedEffect(Unit) { issueNewLink() }
    DisposableEffect(Unit) {
        onDispose {
            qrBitmap?.recycle()
            qrBitmap = null
        }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        shape = RoundedCornerShape(24.dp),
        title = { Text("フレンド追加") },
        text = {
            LazyColumn(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 460.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                item {
                    AnimatedVisibility(visible = qrBitmap != null) {
                        qrBitmap?.let { bmp ->
                            Box(
                                modifier = Modifier
                                    .size(164.dp)
                                    .clip(RoundedCornerShape(14.dp))
                                    .background(Color.White)
                                    .padding(10.dp),
                                contentAlignment = Alignment.Center,
                            ) {
                                Image(
                                    bitmap = bmp.asImageBitmap(),
                                    contentDescription = "フレンド追加用 QR コード",
                                    modifier = Modifier.fillMaxSize(),
                                )
                            }
                        }
                    }
                }
                linkUrl?.let { url ->
                    item {
                        Column(
                            modifier = Modifier.fillMaxWidth(),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                        ) {
                            Text(
                                text = url,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                GlassOutlinedButton(
                                    onClick = {
                                        clipboard.setText(AnnotatedString(url))
                                        isError = false
                                        notice = "リンクをコピーしました"
                                    },
                                    enabled = !loading,
                                ) { Text("コピー") }
                                GlassOutlinedButton(
                                    onClick = { scope.launch { issueNewLink() } },
                                    enabled = !loading,
                                ) { Text("再発行") }
                            }
                        }
                    }
                }
                item {
                    Column(
                        modifier = Modifier.fillMaxWidth(),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        HorizontalDivider(thickness = 0.7.dp)
                        GlassInput(
                            value = inputCode,
                            onValueChange = { inputCode = it },
                            placeholder = { Text("フレンドリンクまたはコード") },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth(),
                        )
                        GlassButton(
                            onClick = {
                                val match = Regex("friend-[a-f0-9-]{36,}", RegexOption.IGNORE_CASE)
                                    .find(inputCode.trim())
                                    ?.value
                                    ?.lowercase()
                                if (match == null) {
                                    isError = true
                                    notice = "リンク形式が正しくありません"
                                } else {
                                    scope.launch {
                                        loading = true
                                        when (val res = onAddByCode(match)) {
                                            is AccountCallResult.Success -> {
                                                isError = false
                                                notice = "${res.value} を追加しました"
                                                inputCode = ""
                                            }
                                            is AccountCallResult.Failure -> {
                                                isError = true
                                                notice = res.error.userMessage
                                            }
                                        }
                                        loading = false
                                    }
                                }
                            },
                            enabled = inputCode.isNotBlank() && !loading,
                            modifier = Modifier.fillMaxWidth(),
                        ) { Text("リンクで追加") }
                        if (!notice.isNullOrBlank()) {
                            Text(
                                text = notice.orEmpty(),
                                style = MaterialTheme.typography.labelSmall,
                                color = if (isError) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
                item {
                    Column(
                        modifier = Modifier.fillMaxWidth(),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        HorizontalDivider(thickness = 0.7.dp)
                        Spacer(Modifier.height(2.dp))
                        Text(
                            text = "つながっているフレンド（${connectedPeers.size}人）",
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
                if (connectedPeers.isEmpty()) {
                    item {
                        Text(
                            text = "まだつながっているフレンドはいません。",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                } else {
                    items(connectedPeers, key = { "cf-${it.id}" }) { friend ->
                        val shown = peerAliases[friend.id] ?: friend.name
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(12.dp))
                                .clickable { onOpenPeer(friend) }
                                .padding(horizontal = 8.dp, vertical = 7.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            ChatPeerAvatar(
                                displayName = shown,
                                avatarDataUrl = friend.avatarDataUrl,
                                size = 34.dp,
                                containerColor = accent.copy(alpha = if (dark) 0.24f else 0.14f),
                                textColor = accent,
                                textStyle = MaterialTheme.typography.labelMedium,
                            )
                            Column(Modifier.weight(1f)) {
                                Text(
                                    text = shown,
                                    style = MaterialTheme.typography.bodyMedium,
                                    fontWeight = FontWeight.Medium,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                if (isAdminViewer) {
                                    Text(
                                        text = "@${friend.uid}",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        maxLines = 1,
                                    )
                                }
                            }
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("閉じる") } },
    )
}

/** 端末内ローカル保存履歴の閲覧・削除ダイアログ（サーバー14日削除後も閲覧可能）。 */
@Composable
private fun ChatArchiveDialog(
    localStore: EssentialChatLocalStore,
    initialPeerId: Int?,
    onDismiss: () -> Unit,
) {
    var threads by remember { mutableStateOf(localStore.loadAllArchivedThreads()) }
    var selectedPeerId by remember { mutableStateOf(initialPeerId?.takeIf { id -> threads.any { it.peerId == id } }) }
    val selectedThread = remember(threads, selectedPeerId) {
        threads.firstOrNull { it.peerId == selectedPeerId }
    }
    val formatter = remember { SimpleDateFormat("yyyy/MM/dd HH:mm", Locale.JAPAN) }

    AlertDialog(
        onDismissRequest = onDismiss,
        shape = RoundedCornerShape(24.dp),
        title = { Text(selectedThread?.peerName ?: "端末の保存履歴") },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 360.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                if (selectedThread != null) {
                    LazyColumn(
                        modifier = Modifier.weight(1f, fill = false),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        items(selectedThread.messages, key = { it.id }) { m ->
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(10.dp))
                                    .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f))
                                    .padding(horizontal = 10.dp, vertical = 7.dp),
                                verticalArrangement = Arrangement.spacedBy(2.dp),
                            ) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                ) {
                                    Text(m.senderName, style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.SemiBold)
                                    Text(formatter.format(Date(m.timestampMs)), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                                Text(
                                    text = if (m.isFile) "[添付] ${m.text}" else m.text,
                                    style = MaterialTheme.typography.bodySmall,
                                )
                            }
                        }
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        TextButton(onClick = { selectedPeerId = null }) { Text("一覧へ") }
                        TextButton(onClick = {
                            localStore.deleteArchivedThread(selectedThread.peerId)
                            threads = localStore.loadAllArchivedThreads()
                            selectedPeerId = null
                        }) { Text("削除", color = MaterialTheme.colorScheme.error) }
                    }
                } else if (threads.isEmpty()) {
                    Text(
                        text = "端末に保存された履歴はありません。DM 画面の右上メニューから保存できます。",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                } else {
                    Text(
                        text = "14日後のサーバー削除後もこの端末内で閲覧できます。",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    LazyColumn(
                        modifier = Modifier.weight(1f, fill = false),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        items(threads, key = { it.peerId }) { thread ->
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(12.dp))
                                    .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.4f))
                                    .clickable { selectedPeerId = thread.peerId }
                                    .padding(horizontal = 12.dp, vertical = 10.dp),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text(thread.peerName, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
                                Text("${thread.messages.size} 件", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("閉じる") } },
    )
}

/** トーク一覧の右端時刻ラベル（当日 HH:mm / 昨日 / M/d）。 */
private fun formatTalkListTimestamp(
    tsMs: Long,
    timeFormatter: SimpleDateFormat,
    dayFormatter: SimpleDateFormat,
): String {
    if (tsMs <= 0L) return ""
    val now = Calendar.getInstance()
    val target = Calendar.getInstance().apply { timeInMillis = tsMs }
    if (now.get(Calendar.YEAR) == target.get(Calendar.YEAR)) {
        val diff = now.get(Calendar.DAY_OF_YEAR) - target.get(Calendar.DAY_OF_YEAR)
        if (diff == 0) return timeFormatter.format(Date(tsMs))
        if (diff == 1) return "昨日"
    }
    return dayFormatter.format(Date(tsMs))
}

@Composable
private fun ChatAccountGlyph(tint: Color, modifier: Modifier = Modifier) {
    Canvas(modifier) {
        val s = Stroke(width = size.minDimension * 0.095f, cap = StrokeCap.Round, join = StrokeJoin.Round)
        drawCircle(tint, radius = size.minDimension * 0.38f, style = s)
        drawCircle(tint, radius = size.minDimension * 0.13f, center = Offset(size.width * 0.50f, size.height * 0.40f), style = s)
        val shoulders = Path().apply {
            moveTo(size.width * 0.27f, size.height * 0.76f)
            cubicTo(size.width * 0.30f, size.height * 0.60f, size.width * 0.70f, size.height * 0.60f, size.width * 0.73f, size.height * 0.76f)
        }
        drawPath(shoulders, tint, style = s)
    }
}

@Composable
private fun ChatMuteGlyph(tint: Color, modifier: Modifier = Modifier) {
    Canvas(modifier) {
        val s = Stroke(width = size.minDimension * 0.10f, cap = StrokeCap.Round, join = StrokeJoin.Round)
        val bell = Path().apply {
            moveTo(size.width * 0.24f, size.height * 0.68f)
            lineTo(size.width * 0.76f, size.height * 0.68f)
            lineTo(size.width * 0.68f, size.height * 0.36f)
            cubicTo(size.width * 0.68f, size.height * 0.18f, size.width * 0.32f, size.height * 0.18f, size.width * 0.32f, size.height * 0.36f)
            close()
        }
        drawPath(bell, tint, style = s)
        drawLine(tint, Offset(size.width * 0.16f, size.height * 0.16f), Offset(size.width * 0.84f, size.height * 0.84f), s.width, StrokeCap.Round)
    }
}

/** DM 相手欄長押しメニュー（通知オフ／プロフィール／ピン留め）。 */
@Composable
private fun ChatPeerActionDialog(
    displayName: String,
    isMuted: Boolean,
    isPinned: Boolean,
    onDismiss: () -> Unit,
    onToggleMute: () -> Unit,
    onOpenProfile: () -> Unit,
    onTogglePin: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        shape = RoundedCornerShape(24.dp),
        title = { Text(displayName, maxLines = 1, overflow = TextOverflow.Ellipsis) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                TextButton(onClick = onToggleMute, modifier = Modifier.fillMaxWidth()) {
                    Text(
                        text = if (isMuted) "通知をオンにする" else "通知をオフにする",
                        modifier = Modifier.fillMaxWidth(),
                        textAlign = TextAlign.Start,
                    )
                }
                TextButton(onClick = onOpenProfile, modifier = Modifier.fillMaxWidth()) {
                    Text(
                        text = "プロフィール・表示名を変更",
                        modifier = Modifier.fillMaxWidth(),
                        textAlign = TextAlign.Start,
                    )
                }
                TextButton(onClick = onTogglePin, modifier = Modifier.fillMaxWidth()) {
                    Text(
                        text = if (isPinned) "ピン留めを解除" else "ピン留めする",
                        modifier = Modifier.fillMaxWidth(),
                        textAlign = TextAlign.Start,
                    )
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("閉じる") } },
    )
}

/** 相手のプロフィール表示・端末内カスタム表示名編集ダイアログ（管理者のみ ID 表示）。 */
@Composable
private fun ChatPeerProfileDialog(
    peer: ChatPeerInfo,
    currentAlias: String,
    isAdminViewer: Boolean,
    isMuted: Boolean,
    onDismiss: () -> Unit,
    onSaveAlias: (String) -> Unit,
    onToggleMute: () -> Unit,
) {
    val accent = MaterialTheme.colorScheme.primary
    val dark = LocalEssentialDark.current
    var draftAlias by remember(peer.id, currentAlias) { mutableStateOf(currentAlias) }
    val shownName = currentAlias.ifBlank { peer.name }

    AlertDialog(
        onDismissRequest = onDismiss,
        shape = RoundedCornerShape(24.dp),
        title = { Text("相手のプロフィール") },
        text = {
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(14.dp),
                ) {
                    ChatPeerAvatar(
                        displayName = shownName,
                        avatarDataUrl = peer.avatarDataUrl,
                        size = 56.dp,
                        containerColor = accent.copy(alpha = if (dark) 0.22f else 0.12f),
                        textColor = accent,
                        textStyle = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.Bold,
                    )
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(shownName, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                        if (currentAlias.isNotBlank()) {
                            Text("元の名前: ${peer.name}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                }
                if (isAdminViewer) {
                    Text(
                        text = "ID: @${peer.uid}  /  内部ID: #${peer.id}",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(10.dp))
                            .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f))
                            .padding(horizontal = 10.dp, vertical = 8.dp),
                    )
                }
                GlassInput(
                    value = draftAlias,
                    onValueChange = { if (it.length <= 20) draftAlias = it },
                    label = { Text("この端末での表示名") },
                    placeholder = { Text("自由な表示名（自分だけに見えます）") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    GlassButton(onClick = { onSaveAlias(draftAlias) }, modifier = Modifier.weight(1f)) {
                        Text("保存")
                    }
                    GlassOutlinedButton(onClick = { onSaveAlias("") }) {
                        Text("元に戻す")
                    }
                }
                GlassOutlinedButton(onClick = onToggleMute, modifier = Modifier.fillMaxWidth()) {
                    Text(if (isMuted) "この相手の通知をオンにする" else "この相手の通知をオフにする")
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("閉じる") } },
    )
}

/** 相手のアイコン画像（PNG data URL）を完全円形で表示し、未設定時は頭文字へフォールバックする。 */
@Composable
private fun ChatPeerAvatar(
    displayName: String,
    avatarDataUrl: String?,
    size: androidx.compose.ui.unit.Dp,
    containerColor: Color,
    textColor: Color,
    modifier: Modifier = Modifier,
    textStyle: androidx.compose.ui.text.TextStyle = MaterialTheme.typography.titleMedium,
    fontWeight: FontWeight = FontWeight.SemiBold,
) {
    val decodedBitmap = remember(avatarDataUrl) {
        val url = avatarDataUrl ?: return@remember null
        if (!url.startsWith("data:image/png;base64,") || url.length > 32_768) return@remember null
        runCatching {
            val bytes = Base64.decode(url.removePrefix("data:image/png;base64,"), Base64.DEFAULT)
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size)?.asImageBitmap()
        }.getOrNull()
    }
    Box(
        modifier = modifier
            .size(size)
            .clip(CircleShape)
            .background(containerColor),
        contentAlignment = Alignment.Center,
    ) {
        if (decodedBitmap != null) {
            Image(
                bitmap = decodedBitmap,
                contentDescription = displayName,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize(),
            )
        } else {
            Text(
                text = displayName.trim().firstOrNull()?.toString() ?: "?",
                style = textStyle,
                fontWeight = fontWeight,
                color = textColor,
            )
        }
    }
}

private fun isChatImageFileName(name: String): Boolean {
    val lower = name.lowercase()
    return lower.endsWith(".png") || lower.endsWith(".jpg") || lower.endsWith(".jpeg") ||
        lower.endsWith(".gif") || lower.endsWith(".webp")
}

private fun isChatVideoFileName(name: String): Boolean {
    val lower = name.lowercase()
    return lower.endsWith(".mp4") || lower.endsWith(".mov") || lower.endsWith(".webm") ||
        lower.endsWith(".m4v") || lower.endsWith(".mkv")
}

private fun chatMediaMime(name: String, isVideo: Boolean): String {
    val lower = name.lowercase()
    return if (isVideo) {
        when {
            lower.endsWith(".webm") -> "video/webm"
            lower.endsWith(".mov") -> "video/quicktime"
            lower.endsWith(".mkv") -> "video/x-matroska"
            else -> "video/mp4"
        }
    } else {
        when {
            lower.endsWith(".png") -> "image/png"
            lower.endsWith(".gif") -> "image/gif"
            lower.endsWith(".webp") -> "image/webp"
            else -> "image/jpeg"
        }
    }
}

private fun formatMediaClockMs(ms: Long): String {
    val totalSec = (ms / 1000L).coerceAtLeast(0L)
    val h = totalSec / 3600L
    val m = (totalSec % 3600L) / 60L
    val s = totalSec % 60L
    return if (h > 0L) "%d:%02d:%02d".format(h, m, s) else "%02d:%02d".format(m, s)
}

private fun formatViewerDateMs(ms: Long): String =
    SimpleDateFormat("yyyy.MM.dd HH:mm", Locale.JAPAN).format(Date(ms))

private fun decodeThumbBitmapBounded(bytes: ByteArray, maxEdge: Int): Bitmap? {
    if (bytes.isEmpty() || bytes.size.toLong() > 24_000_000L) return null
    return runCatching {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return@runCatching null
        var sample = 1
        while (maxOf(bounds.outWidth, bounds.outHeight) / sample > maxEdge) sample *= 2
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, BitmapFactory.Options().apply { inSampleSize = sample })
    }.getOrNull()
}

private fun writeTempChatVideoFile(context: Context, fileId: String, name: String, bytes: ByteArray): File? = runCatching {
    val dir = File(context.cacheDir, "chat-media-tmp").apply { mkdirs() }
    val ext = name.substringAfterLast('.', "mp4").lowercase().filter { it.isLetterOrDigit() }.ifBlank { "mp4" }
    val target = File(dir, "play_${fileId.filter { it.isLetterOrDigit() || it == '-' }}.$ext")
    target.writeBytes(bytes)
    target
}.getOrNull()

private fun extractVideoThumbAndDuration(
    context: Context,
    fileId: String,
    name: String,
    bytes: ByteArray,
): Pair<Bitmap?, Long?>? {
    val tmp = writeTempChatVideoFile(context, "th_$fileId", name, bytes) ?: return null
    val retriever = MediaMetadataRetriever()
    return try {
        retriever.setDataSource(tmp.absolutePath)
        val duration = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull()
        val frame = retriever.getFrameAtTime(0L, MediaMetadataRetriever.OPTION_CLOSEST_SYNC)
        val scaled = frame?.let { src ->
            val maxSide = maxOf(src.width, src.height)
            if (maxSide > 480) {
                val r = 480f / maxSide
                Bitmap.createScaledBitmap(src, (src.width * r).toInt().coerceAtLeast(1), (src.height * r).toInt().coerceAtLeast(1), true)
                    .also { if (it !== src) src.recycle() }
            } else src
        }
        scaled to duration
    } catch (_: Throwable) {
        null
    } finally {
        runCatching { retriever.release() }
        tmp.delete()
    }
}

private fun shareChatMedia(context: Context, name: String, bytes: ByteArray): Boolean = runCatching {
    val dir = File(context.cacheDir, "chat-media-share").apply {
        mkdirs()
        listFiles()?.forEach { if (System.currentTimeMillis() - it.lastModified() > 3600_000L) it.delete() }
    }
    val safeName = name.replace(Regex("[^A-Za-z0-9._-]"), "_").ifBlank { "media" }
    val target = File(dir, "${System.currentTimeMillis()}_$safeName")
    target.writeBytes(bytes)
    val uri = FileProvider.getUriForFile(context, "${context.packageName}.qr-images", target)
    val isVideo = isChatVideoFileName(name)
    val intent = Intent(Intent.ACTION_SEND).apply {
        type = chatMediaMime(name, isVideo)
        putExtra(Intent.EXTRA_STREAM, uri)
        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    }
    val chooser = Intent.createChooser(intent, "共有").apply { addFlags(Intent.FLAG_ACTIVITY_NEW_TASK) }
    context.startActivity(chooser)
    true
}.getOrDefault(false)

private fun saveChatMediaToGallery(context: Context, name: String, bytes: ByteArray, isVideo: Boolean): Boolean = runCatching {
    val resolver = context.contentResolver
    val safeName = name.replace(Regex("[\\\\/:*?\"<>|]"), "_").ifBlank { if (isVideo) "video.mp4" else "image.png" }
    val mime = chatMediaMime(safeName, isVideo)
    val values = ContentValues().apply {
        put(MediaStore.MediaColumns.DISPLAY_NAME, safeName)
        put(MediaStore.MediaColumns.MIME_TYPE, mime)
        if (Build.VERSION.SDK_INT >= 29) {
            put(
                MediaStore.MediaColumns.RELATIVE_PATH,
                if (isVideo) "${Environment.DIRECTORY_MOVIES}/Essential" else "${Environment.DIRECTORY_PICTURES}/Essential",
            )
            put(MediaStore.MediaColumns.IS_PENDING, 1)
        }
    }
    val collection = if (isVideo) MediaStore.Video.Media.EXTERNAL_CONTENT_URI else MediaStore.Images.Media.EXTERNAL_CONTENT_URI
    val uri = resolver.insert(collection, values) ?: return@runCatching false
    resolver.openOutputStream(uri)?.use { it.write(bytes) } ?: run {
        resolver.delete(uri, null, null)
        return@runCatching false
    }
    if (Build.VERSION.SDK_INT >= 29) {
        values.clear()
        values.put(MediaStore.MediaColumns.IS_PENDING, 0)
        resolver.update(uri, values, null, null)
    }
    true
}.getOrDefault(false)

private data class ViewerMediaItem(
    val meta: ChatEncryptedMessage,
    val att: DecryptedChatPayload.AttachmentMeta,
    val senderName: String,
    val isMine: Boolean,
    val isVideo: Boolean,
    val bitmap: Bitmap? = null,
    val rawBytes: ByteArray? = null,
    val tempVideoFile: File? = null,
)

/** 参照画像準拠の純黒フルスクリーン画像・動画ビューア。 */
@Composable
private fun ChatMediaViewerDialog(
    item: ViewerMediaItem,
    loading: Boolean,
    galleryEntries: List<Triple<ChatEncryptedMessage, DecryptedChatPayload.AttachmentMeta, String>>,
    thumbCache: Map<String, Bitmap>,
    onDismiss: () -> Unit,
    onSelectGalleryEntry: (ChatEncryptedMessage, DecryptedChatPayload.AttachmentMeta) -> Unit,
    onDelete: (() -> Unit)?,
    onShare: () -> Unit,
    onSave: () -> Unit,
) {
    var chromeVisible by remember { mutableStateOf(true) }
    var showGallery by remember { mutableStateOf(false) }
    var scale by remember(item.meta.id) { mutableStateOf(1f) }
    var offset by remember(item.meta.id) { mutableStateOf(Offset.Zero) }
    var isPlaying by remember(item.meta.id) { mutableStateOf(true) }
    var positionMs by remember(item.meta.id) { mutableStateOf(0L) }
    var durationMs by remember(item.meta.id) { mutableStateOf(0L) }
    var videoRef by remember(item.meta.id) { mutableStateOf<VideoView?>(null) }

    LaunchedEffect(item.isVideo, item.tempVideoFile, isPlaying) {
        while (item.isVideo && item.tempVideoFile != null && isPlaying) {
            val v = videoRef
            if (v != null && v.isPlaying) {
                positionMs = v.currentPosition.toLong()
                if (v.duration > 0) durationMs = v.duration.toLong()
            }
            delay(250L)
        }
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false),
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(Color.Black),
        ) {
            // 中央コンテンツ（画像: ピンチズーム＋ダブルタップ、動画: VideoView）
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .pointerInput(item.meta.id, item.isVideo) {
                        detectTapGestures(
                            onTap = { chromeVisible = !chromeVisible },
                            onDoubleTap = {
                                if (!item.isVideo) {
                                    if (scale > 1.2f) {
                                        scale = 1f
                                        offset = Offset.Zero
                                    } else {
                                        scale = 2.5f
                                    }
                                }
                            },
                        )
                    }
                    .pointerInput(item.meta.id, item.isVideo) {
                        if (!item.isVideo) {
                            detectTransformGestures { _, pan, zoom, _ ->
                                val nextScale = (scale * zoom).coerceIn(1f, 4f)
                                scale = nextScale
                                offset = if (nextScale > 1f) offset + pan else Offset.Zero
                            }
                        }
                    },
                contentAlignment = Alignment.Center,
            ) {
                if (loading) {
                    CircularProgressIndicator(color = Color.White, strokeWidth = 2.5.dp)
                } else if (item.isVideo && item.tempVideoFile != null) {
                    AndroidView(
                        factory = { ctx ->
                            VideoView(ctx).apply {
                                videoRef = this
                                setVideoURI(Uri.fromFile(item.tempVideoFile))
                                setOnPreparedListener { mp ->
                                    durationMs = mp.duration.toLong().coerceAtLeast(0L)
                                    start()
                                    isPlaying = true
                                }
                                setOnCompletionListener {
                                    isPlaying = false
                                    positionMs = durationMs
                                }
                            }
                        },
                        update = { view -> videoRef = view },
                        modifier = Modifier.fillMaxSize(),
                    )
                } else if (item.bitmap != null && !item.bitmap.isRecycled) {
                    Image(
                        bitmap = item.bitmap.asImageBitmap(),
                        contentDescription = item.att.sanitizedName,
                        contentScale = ContentScale.Fit,
                        modifier = Modifier
                            .fillMaxSize()
                            .graphicsLayer(
                                scaleX = scale,
                                scaleY = scale,
                                translationX = offset.x,
                                translationY = offset.y,
                            ),
                    )
                }
            }

            // 上部オーバーレイバー（参照画像準拠: ＜ + 送信者名 + 日時 / 右にグリッド一覧）
            AnimatedVisibility(
                visible = chromeVisible,
                enter = fadeIn(tween(160)),
                exit = fadeOut(tween(160)),
                modifier = Modifier.align(Alignment.TopCenter),
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(
                            androidx.compose.ui.graphics.Brush.verticalGradient(
                                listOf(Color(0xB8000000), Color.Transparent),
                            ),
                        )
                        .statusBarsPadding()
                        .padding(horizontal = 8.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Box(
                        modifier = Modifier
                            .size(42.dp)
                            .clip(CircleShape)
                            .clickable(onClick = onDismiss),
                        contentAlignment = Alignment.Center,
                    ) {
                        ChatBackChevronGlyph(tint = Color.White, modifier = Modifier.size(22.dp))
                    }
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = item.senderName,
                            color = Color.White,
                            fontWeight = FontWeight.Bold,
                            style = MaterialTheme.typography.titleMedium,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Text(
                            text = formatViewerDateMs(item.meta.timestampMs),
                            color = Color.White.copy(alpha = 0.80f),
                            style = MaterialTheme.typography.labelSmall,
                        )
                    }
                    Box(
                        modifier = Modifier
                            .size(42.dp)
                            .clip(CircleShape)
                            .clickable { showGallery = true },
                        contentAlignment = Alignment.Center,
                    ) {
                        ChatGridGlyph(tint = Color.White, modifier = Modifier.size(21.dp))
                    }
                }
            }

            // 下部オーバーレイバー（動画コントロール行 + 削除 / 共有 / 保存）
            AnimatedVisibility(
                visible = chromeVisible,
                enter = fadeIn(tween(160)),
                exit = fadeOut(tween(160)),
                modifier = Modifier.align(Alignment.BottomCenter),
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(
                            androidx.compose.ui.graphics.Brush.verticalGradient(
                                listOf(Color.Transparent, Color(0xCC000000), Color.Black),
                            ),
                        )
                        .navigationBarsPadding(),
                ) {
                    if (item.isVideo && !loading && item.tempVideoFile != null) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 12.dp, vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(38.dp)
                                    .clip(CircleShape)
                                    .clickable {
                                        val v = videoRef ?: return@clickable
                                        if (v.isPlaying) {
                                            v.pause()
                                            isPlaying = false
                                        } else {
                                            if (positionMs >= durationMs && durationMs > 0L) v.seekTo(0)
                                            v.start()
                                            isPlaying = true
                                        }
                                    },
                                contentAlignment = Alignment.Center,
                            ) {
                                if (isPlaying) ChatPauseGlyph(Color.White, Modifier.size(18.dp))
                                else ChatPlayGlyph(Color.White, Modifier.size(18.dp))
                            }
                            Text(
                                text = formatMediaClockMs(positionMs),
                                color = Color.White,
                                style = MaterialTheme.typography.labelSmall,
                            )
                            Slider(
                                value = if (durationMs > 0L) (positionMs.toFloat() / durationMs).coerceIn(0f, 1f) else 0f,
                                onValueChange = { frac ->
                                    val target = (frac * durationMs).toLong()
                                    positionMs = target
                                    videoRef?.seekTo(target.toInt())
                                },
                                colors = SliderDefaults.colors(
                                    thumbColor = Color.White,
                                    activeTrackColor = Color.White,
                                    inactiveTrackColor = Color.White.copy(alpha = 0.34f),
                                ),
                                modifier = Modifier.weight(1f),
                            )
                            Text(
                                text = formatMediaClockMs(durationMs),
                                color = Color.White,
                                style = MaterialTheme.typography.labelSmall,
                            )
                        }
                    }
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(Color.Black)
                            .padding(horizontal = 24.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Box(
                            modifier = Modifier
                                .size(44.dp)
                                .clip(CircleShape)
                                .alpha(if (onDelete != null) 1f else 0.32f)
                                .clickable(enabled = onDelete != null) { onDelete?.invoke() },
                            contentAlignment = Alignment.Center,
                        ) {
                            ChatTrashGlyph(tint = Color.White, modifier = Modifier.size(22.dp))
                        }
                        Box(
                            modifier = Modifier
                                .size(44.dp)
                                .clip(CircleShape)
                                .alpha(if (item.rawBytes != null) 1f else 0.32f)
                                .clickable(enabled = item.rawBytes != null, onClick = onShare),
                            contentAlignment = Alignment.Center,
                        ) {
                            ChatShareGlyph(tint = Color.White, modifier = Modifier.size(22.dp))
                        }
                        Box(
                            modifier = Modifier
                                .size(44.dp)
                                .clip(CircleShape)
                                .alpha(if (item.rawBytes != null) 1f else 0.32f)
                                .clickable(enabled = item.rawBytes != null, onClick = onSave),
                            contentAlignment = Alignment.Center,
                        ) {
                            ChatDownloadGlyph(tint = Color.White, modifier = Modifier.size(22.dp))
                        }
                    }
                }
            }
        }
    }

    if (showGallery) {
        AlertDialog(
            onDismissRequest = { showGallery = false },
            containerColor = Color(0xFF14161D),
            titleContentColor = Color.White,
            title = { Text("画像・動画") },
            text = {
                LazyVerticalGrid(
                    columns = GridCells.Fixed(3),
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                    modifier = Modifier.fillMaxWidth().heightIn(max = 360.dp),
                ) {
                    items(galleryEntries, key = { it.third }) { (m, att, fid) ->
                        val bmp = thumbCache[fid]
                        val isVid = isChatVideoFileName(att.sanitizedName)
                        Box(
                            modifier = Modifier
                                .aspectRatio(1f)
                                .clip(RoundedCornerShape(8.dp))
                                .background(Color(0xFF232732))
                                .clickable {
                                    showGallery = false
                                    onSelectGalleryEntry(m, att)
                                },
                            contentAlignment = Alignment.Center,
                        ) {
                            if (bmp != null && !bmp.isRecycled) {
                                Image(
                                    bitmap = bmp.asImageBitmap(),
                                    contentDescription = att.sanitizedName,
                                    contentScale = ContentScale.Crop,
                                    modifier = Modifier.fillMaxSize(),
                                )
                            } else {
                                Text(if (isVid) "動画" else "画像", color = Color.White.copy(alpha = 0.7f), style = MaterialTheme.typography.labelSmall)
                            }
                            if (isVid) {
                                Box(
                                    modifier = Modifier.size(28.dp).clip(CircleShape).background(Color(0x88000000)),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    ChatPlayGlyph(Color.White, Modifier.size(14.dp))
                                }
                            }
                        }
                    }
                }
            },
            confirmButton = { TextButton(onClick = { showGallery = false }) { Text("閉じる", color = Color.White) } },
        )
    }
}

@Composable
private fun ChatPlayGlyph(tint: Color, modifier: Modifier = Modifier) {
    Canvas(modifier) {
        val w = size.width; val h = size.height
        val path = Path().apply {
            moveTo(w * 0.28f, h * 0.16f)
            lineTo(w * 0.84f, h * 0.5f)
            lineTo(w * 0.28f, h * 0.84f)
            close()
        }
        drawPath(path, color = tint)
    }
}

@Composable
private fun ChatPauseGlyph(tint: Color, modifier: Modifier = Modifier) {
    Canvas(modifier) {
        val w = size.width; val h = size.height
        drawRoundRect(tint, Offset(w * 0.22f, h * 0.16f), Size(w * 0.20f, h * 0.68f), CornerRadius(w * 0.04f))
        drawRoundRect(tint, Offset(w * 0.58f, h * 0.16f), Size(w * 0.20f, h * 0.68f), CornerRadius(w * 0.04f))
    }
}

@Composable
private fun ChatGridGlyph(tint: Color, modifier: Modifier = Modifier) {
    Canvas(modifier) {
        val w = size.width; val h = size.height
        val s = Stroke(width = size.minDimension * 0.08f, cap = StrokeCap.Round, join = StrokeJoin.Round)
        val cell = Size(w * 0.28f, h * 0.28f)
        val cr = CornerRadius(w * 0.05f)
        drawRoundRect(tint, Offset(w * 0.14f, h * 0.14f), cell, cr, style = s)
        drawRoundRect(tint, Offset(w * 0.58f, h * 0.14f), cell, cr, style = s)
        drawRoundRect(tint, Offset(w * 0.14f, h * 0.58f), cell, cr, style = s)
        drawRoundRect(tint, Offset(w * 0.58f, h * 0.58f), cell, cr, style = s)
    }
}

@Composable
private fun ChatShareGlyph(tint: Color, modifier: Modifier = Modifier) {
    Canvas(modifier) {
        val w = size.width; val h = size.height
        val s = Stroke(width = size.minDimension * 0.08f, cap = StrokeCap.Round, join = StrokeJoin.Round)
        val r = size.minDimension * 0.11f
        val top = Offset(w * 0.74f, h * 0.24f)
        val mid = Offset(w * 0.26f, h * 0.50f)
        val bot = Offset(w * 0.74f, h * 0.76f)
        drawLine(tint, mid, top, strokeWidth = s.width)
        drawLine(tint, mid, bot, strokeWidth = s.width)
        drawCircle(tint, r, top, style = s)
        drawCircle(tint, r, mid, style = s)
        drawCircle(tint, r, bot, style = s)
    }
}

@Composable
private fun ChatDownloadGlyph(tint: Color, modifier: Modifier = Modifier) {
    Canvas(modifier) {
        val w = size.width; val h = size.height
        val s = Stroke(width = size.minDimension * 0.085f, cap = StrokeCap.Round, join = StrokeJoin.Round)
        drawLine(tint, Offset(w * 0.5f, h * 0.16f), Offset(w * 0.5f, h * 0.66f), strokeWidth = s.width, cap = StrokeCap.Round)
        val arrow = Path().apply {
            moveTo(w * 0.28f, h * 0.46f)
            lineTo(w * 0.5f, h * 0.68f)
            lineTo(w * 0.72f, h * 0.46f)
        }
        drawPath(arrow, tint, style = s)
        drawLine(tint, Offset(w * 0.20f, h * 0.84f), Offset(w * 0.80f, h * 0.84f), strokeWidth = s.width, cap = StrokeCap.Round)
    }
}
