package jp.essential.app.feature.account

import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Color as AndroidColor
import android.net.Uri
import com.google.zxing.BarcodeFormat
import com.google.zxing.EncodeHintType
import com.google.zxing.qrcode.QRCodeWriter
import java.security.SecureRandom
import androidx.compose.foundation.Image
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import jp.essential.app.ui.FeatureHeader
import jp.essential.app.ui.GlassButton
import jp.essential.app.ui.GlassInput
import jp.essential.app.ui.GlassOutlinedButton
import jp.essential.app.ui.readableGlassCard
import jp.essential.app.ui.theme.LocalEssentialDark
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** ログイン済み状態でのサブ画面。 */
private enum class AccountSubPage(val title: String) {
    Hub("Essential Account"),
    Profile("プロフィール"),
    Devices("登録端末管理"),
    Security("セキュリティと鍵"),
}

/**
 * 設定画面（`ProfilePanel.Settings`）へ配置する Essential Account の静かなエントリーカード。
 * 未ログインでも Essential のローカル機能はそのまま使えることを明示する。
 */
@Composable
internal fun AccountSettingsEntryCard(
    onOpen: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val services = remember(context) { AccountServiceLocator.get(context) }
    val authState by services.authRepository.authState.collectAsState()
    val dark = LocalEssentialDark.current
    val accent = MaterialTheme.colorScheme.primary
    val warnColor = if (dark) Color(0xFFF5B965) else Color(0xFFB45309)
    val errColor = if (dark) Color(0xFFF87171) else Color(0xFFB91C1C)
    val okColor = if (dark) Color(0xFF34D399) else Color(0xFF047857)

    val (dotColor, statusText) = when (val state = authState) {
        AccountAuthState.SignedOut -> MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.6f) to "未ログイン"
        is AccountAuthState.AuthorizingInBrowser -> warnColor to "ブラウザで確認中"
        is AccountAuthState.Authenticating -> accent to state.message
        is AccountAuthState.SignedIn -> okColor to "${state.me.displayName}（@${state.me.loginId}）"
        is AccountAuthState.SessionExpired -> warnColor to "セッション期限切れ"
        is AccountAuthState.Suspended -> errColor to "利用制限中"
        is AccountAuthState.Error -> errColor to "認証エラー"
    }

    Row(
        modifier = modifier
            .fillMaxWidth()
            .readableGlassCard(28.dp)
            .clickable(onClick = onOpen)
            .padding(19.dp)
            .testTag("account-settings-entry"),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Box(
            modifier = Modifier
                .size(40.dp)
                .clip(CircleShape)
                .background(accent.copy(alpha = if (dark) 0.20f else 0.12f)),
            contentAlignment = Alignment.Center,
        ) {
            AccountShieldGlyph(tint = accent, modifier = Modifier.size(20.dp))
        }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(
                text = "Essential Account",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
            )
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Box(
                    Modifier
                        .size(7.dp)
                        .clip(CircleShape)
                        .background(dotColor),
                )
                Text(
                    text = statusText,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        AccountChevronGlyph(
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.size(16.dp),
        )
    }
}

/**
 * 契約 1.0.0（`AUTH_FLOW.md` / `ACCOUNT_SPEC.md` / `ANTIGRAVITY_HANDOFF.md`）準拠の
 * Essential Account 画面。
 * - パスワード直接取得 UI・WebView・独自スキームは一切使用せず、外部ブラウザ＋PKCE＋App Links のみ。
 * - ログアウトと Chat 復旧鍵材料の破棄は別の操作として分離案内する。
 */
@Composable
internal fun EssentialAccountScreen(
    onBack: () -> Unit,
    bottomPadding: Dp = 24.dp,
) {
    val context = LocalContext.current
    val services = remember(context) { AccountServiceLocator.get(context) }
    val authState by services.authRepository.authState.collectAsState()
    val chatState by services.authRepository.chatState.collectAsState()
    val scope = rememberCoroutineScope()
    val dark = LocalEssentialDark.current
    val okColor = if (dark) Color(0xFF34D399) else Color(0xFF047857)
    val warnColor = if (dark) Color(0xFFF5B965) else Color(0xFFB45309)
    val errColor = if (dark) Color(0xFFF87171) else Color(0xFFB91C1C)
    val isPlaceholderOrigin = services.config.expectedHost.endsWith(".invalid")

    var subPage by remember { mutableStateOf(AccountSubPage.Hub) }
    var showLogoutDialog by remember { mutableStateOf(false) }
    var showLogoutAllDialog by remember { mutableStateOf(false) }
    var showWipeKeyDialog by remember { mutableStateOf(false) }
    var statusMessage by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(Unit) {
        if (authState is AccountAuthState.SignedOut) {
            services.authRepository.restoreSession()
        }
    }

    LaunchedEffect(authState) {
        val signedIn = authState as? AccountAuthState.SignedIn
        if (signedIn != null) {
            AccountProfileSync.applyRemoteProfileToLocal(context, signedIn.me)
        } else {
            subPage = AccountSubPage.Hub
        }
    }

    val handleBack = {
        if (authState is AccountAuthState.SignedIn && subPage != AccountSubPage.Hub) {
            subPage = AccountSubPage.Hub
        } else {
            onBack()
        }
    }
    BackHandler(onBack = handleBack)

    fun launchBrowserAuth(requestedScope: String) {
        if (isPlaceholderOrigin) {
            statusMessage = "公開先ホスト未確定のため、外部ブラウザ認可はまだ開始できません。"
            return
        }
        val pending = services.authRepository.beginAuthorization(requestedScope)
        runCatching {
            val intent = Intent(Intent.ACTION_VIEW, Uri.parse(pending.authorizeUrl)).apply {
                addCategory(Intent.CATEGORY_BROWSABLE)
            }
            context.startActivity(intent)
        }.onFailure {
            services.authRepository.cancelPendingAuthorization()
            statusMessage = "外部ブラウザを開けませんでした。"
        }
    }

    fun openWebSettings(path: String = "/settings") {
        if (isPlaceholderOrigin) {
            statusMessage = "公開先ホストが未設定です。"
            return
        }
        runCatching {
            val intent = Intent(Intent.ACTION_VIEW, Uri.parse("${services.config.normalizedOrigin}$path")).apply {
                addCategory(Intent.CATEGORY_BROWSABLE)
            }
            context.startActivity(intent)
        }.onFailure {
            statusMessage = "外部ブラウザを開けませんでした。"
        }
    }

    val headerTitle = when (authState) {
        is AccountAuthState.SignedIn -> subPage.title
        is AccountAuthState.AuthorizingInBrowser -> "ブラウザ確認中"
        is AccountAuthState.SessionExpired -> "セッション期限切れ"
        is AccountAuthState.Suspended -> "利用制限中"
        else -> "Essential Account"
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 16.dp)
            .testTag("essential-account-screen"),
    ) {
        Spacer(Modifier.height(10.dp))
        FeatureHeader(title = headerTitle, onBack = handleBack)
        Spacer(Modifier.height(10.dp))

        if (isPlaceholderOrigin) {
            NoticeStrip(
                dotColor = warnColor,
                text = "公開先ホスト未確定（MockWebServer 検証段階）",
                dark = dark,
            )
            Spacer(Modifier.height(10.dp))
        }

        if (statusMessage != null) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .readableGlassCard(18.dp)
                    .padding(horizontal = 16.dp, vertical = 10.dp),
            ) {
                Text(
                    text = statusMessage.orEmpty(),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurface,
                )
            }
            Spacer(Modifier.height(10.dp))
        }

        AnimatedContent(
            targetState = Pair(authState, subPage),
            contentKey = { (state, page) -> Pair(state::class, page) },
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f),
            transitionSpec = {
                (fadeIn(tween(180)) + slideInHorizontally(tween(220)) { it / 14 }) togetherWith
                    (fadeOut(tween(120)) + slideOutHorizontally(tween(160)) { -it / 18 })
            },
            label = "EssentialAccount遷移",
        ) { (state, targetSubPage) ->
            when (state) {
                is AccountAuthState.SignedOut, is AccountAuthState.Error -> AccountSignInContent(
                    errorMessage = (state as? AccountAuthState.Error)?.message,
                    canOpenWeb = !isPlaceholderOrigin,
                    bottomPadding = bottomPadding,
                    onSignInAccountOnly = {
                        statusMessage = null
                        launchBrowserAuth(AccountScopes.ACCOUNT)
                    },
                    onSignInWithChat = {
                        statusMessage = null
                        launchBrowserAuth(AccountScopes.ACCOUNT_CHAT)
                    },
                    onOpenWebSettings = { openWebSettings("/settings") },
                )

                is AccountAuthState.AuthorizingInBrowser -> AccountPendingBrowserContent(
                    requestedScope = state.requestedScope,
                    bottomPadding = bottomPadding,
                    onCancel = {
                        services.authRepository.cancelPendingAuthorization()
                        statusMessage = "認可をキャンセルしました。"
                    },
                )

                is AccountAuthState.Authenticating -> Box(
                    modifier = Modifier.fillMaxSize(),
                    contentAlignment = Alignment.Center,
                ) {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        CircularProgressIndicator(strokeWidth = 2.5.dp)
                        Text(
                            text = state.message,
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }

                is AccountAuthState.SessionExpired -> AccountSessionExpiredContent(
                    warnColor = warnColor,
                    bottomPadding = bottomPadding,
                    onReauthorize = { launchBrowserAuth(AccountScopes.ACCOUNT_CHAT) },
                    onSignOut = {
                        scope.launch {
                            services.authRepository.logoutCurrentDevice()
                            statusMessage = "端末内の認証情報を削除しました。"
                        }
                    },
                )

                is AccountAuthState.Suspended -> AccountSuspendedContent(
                    message = state.message,
                    errColor = errColor,
                    bottomPadding = bottomPadding,
                    onSignOut = {
                        scope.launch {
                            services.authRepository.logoutCurrentDevice()
                            statusMessage = "ログアウトしました。"
                        }
                    },
                )

                is AccountAuthState.SignedIn -> when (targetSubPage) {
                    AccountSubPage.Hub -> AccountHubContent(
                        state = state,
                        chatState = chatState,
                        okColor = okColor,
                        warnColor = warnColor,
                        bottomPadding = bottomPadding,
                        onOpenPage = { subPage = it },
                        onUpgradeChatScope = { launchBrowserAuth(AccountScopes.ACCOUNT_CHAT) },
                        onAckLoginAlert = { source ->
                            scope.launch {
                                when (val res = services.accountRepository.acknowledgeLoginAlert(source)) {
                                    is AccountCallResult.Success -> statusMessage = "ログイン通知を確認済みにしました。"
                                    is AccountCallResult.Failure -> statusMessage = res.error.userMessage
                                }
                            }
                        },
                        onRevokeAlertDevice = { source ->
                            scope.launch {
                                when (val res = services.accountRepository.revokeDevice(source)) {
                                    is AccountCallResult.Success -> statusMessage = "該当端末を解除しました。"
                                    is AccountCallResult.Failure -> statusMessage = res.error.userMessage
                                }
                            }
                        },
                        onRequestLogout = { showLogoutDialog = true },
                    )
                    AccountSubPage.Profile -> AccountProfileEditContent(
                        me = state.me,
                        bottomPadding = bottomPadding,
                        onSave = { displayName ->
                            scope.launch {
                                // `POST /v1/me` とローカル `ProfileStore` の両方を更新する。
                                when (val res = services.accountRepository.updateProfile(displayName, state.me.avatar)) {
                                    is AccountCallResult.Success -> {
                                        AccountProfileSync.saveLocalName(context, res.value.displayName)
                                        statusMessage = "プロフィールを保存しました。"
                                    }
                                    is AccountCallResult.Failure -> statusMessage = res.error.userMessage
                                }
                            }
                        },
                        onSyncFromAndroidProfile = {
                            scope.launch {
                                val localName = AccountProfileSync.loadLocalName(context).ifBlank { state.me.displayName }
                                val localAvatar = AccountProfileSync.exportLocalAvatarDataUrl(context) ?: state.me.avatar
                                when (val res = services.accountRepository.updateProfile(localName, localAvatar)) {
                                    is AccountCallResult.Success -> {
                                        AccountProfileSync.saveLocalName(context, res.value.displayName)
                                        statusMessage = "Essential の名前・アイコンを反映しました。"
                                    }
                                    is AccountCallResult.Failure -> statusMessage = res.error.userMessage
                                }
                            }
                        },
                    )
                    AccountSubPage.Devices -> AccountDevicesContent(
                        me = state.me,
                        bottomPadding = bottomPadding,
                        onRefresh = {
                            scope.launch { services.accountRepository.refreshMe() }
                        },
                        onRevoke = { deviceId ->
                            scope.launch {
                                when (val res = services.accountRepository.revokeDevice(deviceId)) {
                                    is AccountCallResult.Success -> statusMessage = "端末を解除しました。"
                                    is AccountCallResult.Failure -> statusMessage = res.error.userMessage
                                }
                            }
                        },
                        onRequestLogoutAll = { showLogoutAllDialog = true },
                    )
                    AccountSubPage.Security -> AccountSecurityContent(
                        me = state.me,
                        hasChatScope = state.hasChatScope,
                        chatState = chatState,
                        canOpenWeb = !isPlaceholderOrigin,
                        bottomPadding = bottomPadding,
                        onEnableTwoFactor = { seed, otp -> services.accountRepository.enableTwoFactor(seed, otp) },
                        onDisableTwoFactor = { otp -> services.accountRepository.disableTwoFactor(otp) },
                        onSetPassword = { pwHex -> services.accountRepository.setPassword(pwHex) },
                        onStatusMessage = { statusMessage = it },
                        onOpenWebSettings = { openWebSettings("/settings") },
                        onRequestLogoutAll = { showLogoutAllDialog = true },
                        onRequestWipeKey = { showWipeKeyDialog = true },
                    )
                }
            }
        }
    }

    if (showLogoutDialog) {
        AlertDialog(
            onDismissRequest = { showLogoutDialog = false },
            title = { Text("ログアウトしますか") },
            text = {
                Text("この端末の認証トークンを削除します。Essential Chat の復旧済み鍵は削除されません（破棄は「セキュリティと鍵」から別操作で行えます）。")
            },
            confirmButton = {
                TextButton(onClick = {
                    showLogoutDialog = false
                    scope.launch {
                        services.authRepository.logoutCurrentDevice()
                        subPage = AccountSubPage.Hub
                        statusMessage = "ログアウトしました。"
                    }
                }) { Text("ログアウト", color = errColor) }
            },
            dismissButton = {
                TextButton(onClick = { showLogoutDialog = false }) { Text("キャンセル") }
            },
        )
    }

    if (showLogoutAllDialog) {
        AlertDialog(
            onDismissRequest = { showLogoutAllDialog = false },
            title = { Text("全端末を解除しますか") },
            text = { Text("Web ブラウザと Android の全セッションを解除します。") },
            confirmButton = {
                TextButton(onClick = {
                    showLogoutAllDialog = false
                    scope.launch {
                        services.authRepository.logoutAllDevices()
                        subPage = AccountSubPage.Hub
                        statusMessage = "全端末を解除しました。"
                    }
                }) { Text("全解除", color = errColor) }
            },
            dismissButton = {
                TextButton(onClick = { showLogoutAllDialog = false }) { Text("キャンセル") }
            },
        )
    }

    if (showWipeKeyDialog) {
        AlertDialog(
            onDismissRequest = { showWipeKeyDialog = false },
            title = { Text("端末のチャット鍵を破棄しますか") },
            text = {
                Text("この端末内のチャット秘密鍵を削除します。サーバー上のコピー済み鍵は遠隔削除できません。再度 DM を読むには復旧コードが必要です。")
            },
            confirmButton = {
                TextButton(onClick = {
                    showWipeKeyDialog = false
                    services.accountRepository.wipeStoredChatKey()
                    statusMessage = "この端末のチャット鍵を破棄しました。"
                }) { Text("鍵を破棄", color = errColor) }
            },
            dismissButton = {
                TextButton(onClick = { showWipeKeyDialog = false }) { Text("キャンセル") }
            },
        )
    }
}

@Composable
private fun NoticeStrip(dotColor: Color, text: String, dark: Boolean) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(dotColor.copy(alpha = if (dark) 0.14f else 0.10f))
            .padding(horizontal = 12.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Box(Modifier.size(6.dp).clip(CircleShape).background(dotColor))
        Text(
            text = text,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurface,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun AccountSignInContent(
    errorMessage: String?,
    canOpenWeb: Boolean,
    bottomPadding: Dp,
    onSignInAccountOnly: () -> Unit,
    onSignInWithChat: () -> Unit,
    onOpenWebSettings: () -> Unit,
) {
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(bottom = bottomPadding, top = 4.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .readableGlassCard(28.dp)
                    .padding(22.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(
                        text = "Essential Account にサインイン",
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.SemiBold,
                    )
                    Text(
                        text = "ブラウザでログインして「許可して戻る」をタップするだけです。",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                if (!errorMessage.isNullOrBlank()) {
                    Text(
                        text = errorMessage,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error,
                    )
                }
                GlassButton(
                    onClick = onSignInWithChat,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text("サインイン（Chat を含む）", fontWeight = FontWeight.SemiBold)
                }
                GlassOutlinedButton(
                    onClick = onSignInAccountOnly,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text("プロフィールのみでサインイン")
                }
                Text(
                    text = "未ログインでもローカル機能はすべて利用できます。",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        item {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .readableGlassCard(28.dp)
                    .padding(20.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Text("初めて参加する方", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                Text(
                    text = "管理者の招待リンクから参加（鍵作成・パスワード設定）を済ませると、上のボタンでそのままサインインできます。",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                if (canOpenWeb) {
                    GlassOutlinedButton(onClick = onOpenWebSettings, modifier = Modifier.fillMaxWidth()) {
                        Text("Web 版を開く")
                    }
                }
            }
        }
    }
}

@Composable
private fun AccountPendingBrowserContent(
    requestedScope: String,
    bottomPadding: Dp,
    onCancel: () -> Unit,
) {
    val scopeLabel = if (requestedScope == AccountScopes.ACCOUNT_CHAT) {
        "プロフィール・Essential Chat"
    } else {
        "プロフィールのみ"
    }
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(bottom = bottomPadding, top = 4.dp),
    ) {
        item {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .readableGlassCard(28.dp)
                    .padding(22.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                CircularProgressIndicator(strokeWidth = 2.5.dp)
                Text("ブラウザで確認中", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                Text(
                    text = "ブラウザでログインして「許可して戻る」を押すと自動で復帰します（$scopeLabel）。",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                GlassOutlinedButton(onClick = onCancel, modifier = Modifier.fillMaxWidth()) {
                    Text("キャンセル")
                }
            }
        }
    }
}

@Composable
private fun AccountSessionExpiredContent(
    warnColor: Color,
    bottomPadding: Dp,
    onReauthorize: () -> Unit,
    onSignOut: () -> Unit,
) {
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(bottom = bottomPadding, top = 4.dp),
    ) {
        item {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .readableGlassCard(28.dp)
                    .padding(20.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Box(Modifier.size(10.dp).clip(CircleShape).background(warnColor))
                    Text("セッション期限切れ", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                }
                Text(
                    text = "認可の有効期限が切れたか、別の端末から解除されました。ブラウザから再度サインインしてください。",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                GlassButton(onClick = onReauthorize, modifier = Modifier.fillMaxWidth()) {
                    Text("ブラウザから再サインイン", fontWeight = FontWeight.SemiBold)
                }
                GlassOutlinedButton(onClick = onSignOut, modifier = Modifier.fillMaxWidth()) {
                    Text("認証情報を削除して戻る")
                }
            }
        }
    }
}

@Composable
private fun AccountSuspendedContent(
    message: String,
    errColor: Color,
    bottomPadding: Dp,
    onSignOut: () -> Unit,
) {
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(bottom = bottomPadding, top = 4.dp),
    ) {
        item {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .readableGlassCard(28.dp)
                    .padding(20.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Box(Modifier.size(10.dp).clip(CircleShape).background(errColor))
                    Text("アクセスできません", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                }
                Text(message, style = MaterialTheme.typography.bodyMedium)
                GlassOutlinedButton(onClick = onSignOut, modifier = Modifier.fillMaxWidth()) {
                    Text("ログアウト")
                }
            }
        }
    }
}

@Composable
private fun AccountHubContent(
    state: AccountAuthState.SignedIn,
    chatState: ChatAccessState,
    okColor: Color,
    warnColor: Color,
    bottomPadding: Dp,
    onOpenPage: (AccountSubPage) -> Unit,
    onUpgradeChatScope: () -> Unit,
    onAckLoginAlert: (Int) -> Unit,
    onRevokeAlertDevice: (Int) -> Unit,
    onRequestLogout: () -> Unit,
) {
    val formatter = remember { SimpleDateFormat("yyyy/MM/dd HH:mm", Locale.JAPAN) }
    val chatSummary = when (chatState) {
        is ChatAccessState.Ready -> "利用可能"
        is ChatAccessState.KeyNotRestored -> "鍵未復元（復旧コードが必要）"
        ChatAccessState.KeyNotCreated -> "Web でチャット鍵を作成してください"
        ChatAccessState.NoChatRole -> "Chat 権限なし"
        ChatAccessState.NoChatScope -> "プロフィールのみ認可中"
        is ChatAccessState.RateLimited -> "レート制限中"
        is ChatAccessState.Error -> "確認エラー"
        ChatAccessState.SignedOut -> "未接続"
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(bottom = bottomPadding, top = 4.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .readableGlassCard(28.dp)
                    .padding(20.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Box(Modifier.size(8.dp).clip(CircleShape).background(okColor))
                    Text(state.me.displayName, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)
                    if (state.me.isOwner) {
                        Text(
                            text = "所有者・最上位",
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.primary,
                            modifier = Modifier
                                .clip(CircleShape)
                                .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.14f))
                                .padding(horizontal = 8.dp, vertical = 3.dp),
                        )
                    }
                }
                Text(
                    text = "@${state.me.loginId} · Chat: $chatSummary" +
                        if (state.me.twoFactor) " · 2FA有効" else "",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                if (state.me.isOwner) {
                    Text(
                        text = "権限: Account ${state.me.roles.account.wireValue} / Android ${state.me.roles.android.wireValue} / Chat ${state.me.roles.chat.wireValue} / Windows ${state.me.roles.windows.wireValue}",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }

        if (!state.hasChatScope && state.hasChatRole) {
            item {
                GlassButton(onClick = onUpgradeChatScope, modifier = Modifier.fillMaxWidth()) {
                    Text("Essential Chat の利用を許可する", fontWeight = FontWeight.SemiBold)
                }
            }
        }

        if (state.me.loginAlerts.isNotEmpty()) {
            item {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .readableGlassCard(28.dp)
                        .padding(18.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Box(Modifier.size(8.dp).clip(CircleShape).background(warnColor))
                        Text("新しい端末からのログイン", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                    }
                    state.me.loginAlerts.forEachIndexed { idx, alert ->
                        if (idx > 0) AccountRowDivider()
                        val matchedDevice = state.me.devices.firstOrNull { it.id == alert.source }
                        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            // 機種名は自己申告のため信用せずプレーンテキストで表示。
                            Text(
                                text = alert.label.ifBlank { "端末 #${alert.source}" },
                                style = MaterialTheme.typography.bodyMedium,
                                fontWeight = FontWeight.Medium,
                            )
                            Text(
                                text = formatter.format(Date(alert.bornMs)),
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                TextButton(onClick = { onAckLoginAlert(alert.source) }) {
                                    Text("確認済みにする")
                                }
                                if (matchedDevice != null && matchedDevice.id != state.me.deviceId) {
                                    TextButton(onClick = { onRevokeAlertDevice(alert.source) }) {
                                        Text("この端末を解除", color = MaterialTheme.colorScheme.error)
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }

        item {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .readableGlassCard(28.dp)
                    .padding(vertical = 4.dp),
            ) {
                AccountMenuRow("プロフィール", state.me.displayName) { onOpenPage(AccountSubPage.Profile) }
                AccountRowDivider()
                AccountMenuRow("登録端末管理", "${state.me.devices.size} 台登録中") { onOpenPage(AccountSubPage.Devices) }
                AccountRowDivider()
                AccountMenuRow("セキュリティと鍵", "全端末解除・チャット鍵の破棄") { onOpenPage(AccountSubPage.Security) }
            }
        }

        item {
            GlassOutlinedButton(onClick = onRequestLogout, modifier = Modifier.fillMaxWidth()) {
                Text("この端末からログアウト", color = MaterialTheme.colorScheme.error)
            }
        }
    }
}

@Composable
private fun AccountProfileEditContent(
    me: AccountMe,
    bottomPadding: Dp,
    onSave: (String) -> Unit,
    onSyncFromAndroidProfile: () -> Unit,
) {
    var displayName by remember(me.displayName) { mutableStateOf(me.displayName) }
    val trimmed = displayName.trim()
    val valid = trimmed.isNotEmpty() && trimmed.length <= 20

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(bottom = bottomPadding, top = 4.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .readableGlassCard(28.dp)
                    .padding(20.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                Text("@${me.loginId}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                GlassInput(
                    value = displayName,
                    onValueChange = { if (it.length <= 20) displayName = it },
                    label = { Text("表示名") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                if (displayName.length >= 16) {
                    Text(
                        text = "${displayName.length} / 20",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                GlassButton(
                    onClick = { onSave(trimmed) },
                    enabled = valid,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text("保存する", fontWeight = FontWeight.SemiBold)
                }
                GlassOutlinedButton(
                    onClick = onSyncFromAndroidProfile,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text("Essential の名前・アイコンを反映")
                }
            }
        }
    }
}

@Composable
private fun AccountDevicesContent(
    me: AccountMe,
    bottomPadding: Dp,
    onRefresh: () -> Unit,
    onRevoke: (Int) -> Unit,
    onRequestLogoutAll: () -> Unit,
) {
    val formatter = remember { SimpleDateFormat("yyyy/MM/dd HH:mm", Locale.JAPAN) }
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(bottom = bottomPadding, top = 4.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .readableGlassCard(28.dp)
                    .padding(18.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                if (me.devices.isEmpty()) {
                    Text(
                        text = "登録端末はありません。",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                } else {
                    me.devices.forEachIndexed { idx, device ->
                        if (idx > 0) AccountRowDivider()
                        val isCurrent = device.id == me.deviceId
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                Text(device.label, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium)
                                Text(
                                    text = formatter.format(Date(device.lastSeenMs)),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                            if (isCurrent) {
                                Text("この端末", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
                            } else {
                                TextButton(onClick = { onRevoke(device.id) }) {
                                    Text("解除", color = MaterialTheme.colorScheme.error)
                                }
                            }
                        }
                    }
                }
            }
        }
        item {
            GlassOutlinedButton(onClick = onRefresh, modifier = Modifier.fillMaxWidth()) {
                Text("端末一覧を更新")
            }
        }
        item {
            GlassOutlinedButton(onClick = onRequestLogoutAll, modifier = Modifier.fillMaxWidth()) {
                Text("全端末を解除", color = MaterialTheme.colorScheme.error)
            }
        }
    }
}

@Composable
private fun AccountSecurityContent(
    me: AccountMe,
    hasChatScope: Boolean,
    chatState: ChatAccessState,
    canOpenWeb: Boolean,
    bottomPadding: Dp,
    onEnableTwoFactor: suspend (String, String) -> AccountCallResult<AccountMe>,
    onDisableTwoFactor: suspend (String) -> AccountCallResult<AccountMe>,
    onSetPassword: suspend (String?) -> AccountCallResult<AccountMe>,
    onStatusMessage: (String) -> Unit,
    onOpenWebSettings: () -> Unit,
    onRequestLogoutAll: () -> Unit,
    onRequestWipeKey: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    val clipboard = LocalClipboardManager.current
    var showEnable2faDialog by remember { mutableStateOf(false) }
    var showDisable2faDialog by remember { mutableStateOf(false) }
    var showPasswordDialog by remember { mutableStateOf(false) }
    var showDisablePasswordDialog by remember { mutableStateOf(false) }
    var totpSeed by remember { mutableStateOf("") }
    var otpCode by remember { mutableStateOf("") }
    var customPassword by remember { mutableStateOf("") }
    var confirmPassword by remember { mutableStateOf("") }
    var showPasswordPlain by remember { mutableStateOf(false) }
    var dialogError by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }

    val chatKeyStatus = when (chatState) {
        is ChatAccessState.Ready -> "復元済み"
        is ChatAccessState.KeyNotRestored -> "未復元"
        ChatAccessState.KeyNotCreated -> "未作成"
        ChatAccessState.NoChatRole -> "権限なし"
        ChatAccessState.NoChatScope -> "未許可"
        is ChatAccessState.RateLimited -> "制限中"
        is ChatAccessState.Error -> "確認エラー"
        ChatAccessState.SignedOut -> "未確認"
    }
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(bottom = bottomPadding, top = 4.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .readableGlassCard(28.dp)
                    .padding(20.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text("二段階認証（TOTP）", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                    Text(
                        text = if (me.twoFactor) "有効" else "無効",
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.SemiBold,
                        color = if (me.twoFactor) Color(0xFF16A34A) else MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Text(
                    text = "アプリ内で認証アプリの登録・解除を行えます（Web 版でも利用可能）。",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                if (me.twoFactor) {
                    GlassOutlinedButton(
                        onClick = {
                            otpCode = ""
                            dialogError = null
                            showDisable2faDialog = true
                        },
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text("二段階認証を無効にする", color = MaterialTheme.colorScheme.error)
                    }
                } else {
                    GlassButton(
                        onClick = {
                            totpSeed = generateTotpBase32Seed()
                            otpCode = ""
                            dialogError = null
                            showEnable2faDialog = true
                        },
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text("アプリ内で二段階認証を有効化", fontWeight = FontWeight.SemiBold)
                    }
                }
            }
        }
        item {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .readableGlassCard(28.dp)
                    .padding(20.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text("ログインパスワード", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                    Text(
                        text = if (me.hasPassword) "設定済み" else "未設定",
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.SemiBold,
                        color = if (me.hasPassword) Color(0xFF16A34A) else MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Text(
                    text = "Web 版ログイン用のパスワード（8〜128文字）をアプリ内で自由に設定・無効化できます。",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                GlassOutlinedButton(
                    onClick = {
                        customPassword = ""
                        confirmPassword = ""
                        showPasswordPlain = false
                        dialogError = null
                        showPasswordDialog = true
                    },
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(if (me.hasPassword) "パスワードを変更" else "パスワードを設定")
                }
                if (me.hasPassword) {
                    TextButton(
                        onClick = { showDisablePasswordDialog = true },
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text("パスワードを無効にする", color = MaterialTheme.colorScheme.error)
                    }
                }
                if (canOpenWeb) {
                    TextButton(onClick = onOpenWebSettings, modifier = Modifier.fillMaxWidth()) {
                        Text("Web 版の個人設定を開く")
                    }
                }
            }
        }
        item {
            GlassOutlinedButton(onClick = onRequestLogoutAll, modifier = Modifier.fillMaxWidth()) {
                Text("全端末を解除", color = MaterialTheme.colorScheme.error)
            }
        }
        if (hasChatScope) {
            item {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .readableGlassCard(28.dp)
                        .padding(20.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Text("チャット鍵", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                    Text(
                        text = "状態: $chatKeyStatus。ログアウトしても復旧済み鍵は保持されます。",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    GlassOutlinedButton(onClick = onRequestWipeKey, modifier = Modifier.fillMaxWidth()) {
                        Text("この端末のチャット鍵を破棄", color = MaterialTheme.colorScheme.error)
                    }
                }
            }
        }
    }

    if (showEnable2faDialog) {
        val otpAuthUri = remember(totpSeed, me.loginId) {
            "otpauth://totp/Essential%20Account:${Uri.encode(me.loginId)}?secret=$totpSeed&issuer=Essential%20Account"
        }
        val qrBitmap = remember(otpAuthUri) { renderAccountQrBitmap(otpAuthUri, 420) }
        AlertDialog(
            onDismissRequest = { if (!busy) showEnable2faDialog = false },
            shape = RoundedCornerShape(24.dp),
            title = { Text("二段階認証を有効化") },
            text = {
                Column(
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Text(
                        text = "認証アプリでQRを読み取るか、キーをコピーして6桁コードを入力してください。",
                        style = MaterialTheme.typography.bodySmall,
                    )
                    qrBitmap?.let { bmp ->
                        Image(
                            bitmap = bmp.asImageBitmap(),
                            contentDescription = "二段階認証QRコード",
                            modifier = Modifier
                                .size(160.dp)
                                .clip(RoundedCornerShape(12.dp))
                                .background(Color.White)
                                .padding(6.dp),
                        )
                    }
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(10.dp))
                            .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.6f))
                            .padding(horizontal = 10.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = totpSeed,
                            style = MaterialTheme.typography.labelSmall,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f),
                        )
                        TextButton(onClick = {
                            clipboard.setText(AnnotatedString(totpSeed))
                            onStatusMessage("セットアップキーをコピーしました。")
                        }) { Text("コピー") }
                    }
                    GlassInput(
                        value = otpCode,
                        onValueChange = { if (it.length <= 6 && it.all(Char::isDigit)) otpCode = it },
                        label = { Text("6桁の認証コード") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    dialogError?.let {
                        Text(it, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.error)
                    }
                }
            },
            confirmButton = {
                TextButton(
                    enabled = !busy && otpCode.length == 6,
                    onClick = {
                        busy = true
                        dialogError = null
                        scope.launch {
                            when (val res = onEnableTwoFactor(totpSeed, otpCode)) {
                                is AccountCallResult.Success -> {
                                    showEnable2faDialog = false
                                    totpSeed = ""
                                    otpCode = ""
                                    onStatusMessage("二段階認証を有効にしました。")
                                }
                                is AccountCallResult.Failure -> dialogError = res.error.userMessage
                            }
                            busy = false
                        }
                    },
                ) { Text("有効化") }
            },
            dismissButton = {
                TextButton(enabled = !busy, onClick = { showEnable2faDialog = false }) { Text("閉じる") }
            },
        )
    }

    if (showDisable2faDialog) {
        AlertDialog(
            onDismissRequest = { if (!busy) showDisable2faDialog = false },
            shape = RoundedCornerShape(24.dp),
            title = { Text("二段階認証を無効化") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text("認証アプリの現在の6桁コードを入力してください。", style = MaterialTheme.typography.bodySmall)
                    GlassInput(
                        value = otpCode,
                        onValueChange = { if (it.length <= 6 && it.all(Char::isDigit)) otpCode = it },
                        label = { Text("6桁の認証コード") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    dialogError?.let {
                        Text(it, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.error)
                    }
                }
            },
            confirmButton = {
                TextButton(
                    enabled = !busy && otpCode.length == 6,
                    onClick = {
                        busy = true
                        dialogError = null
                        scope.launch {
                            when (val res = onDisableTwoFactor(otpCode)) {
                                is AccountCallResult.Success -> {
                                    showDisable2faDialog = false
                                    otpCode = ""
                                    onStatusMessage("二段階認証を無効にしました。")
                                }
                                is AccountCallResult.Failure -> dialogError = res.error.userMessage
                            }
                            busy = false
                        }
                    },
                ) { Text("無効化", color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = {
                TextButton(enabled = !busy, onClick = { showDisable2faDialog = false }) { Text("閉じる") }
            },
        )
    }

    if (showPasswordDialog) {
        val clearPwFields = {
            customPassword = ""
            confirmPassword = ""
            showPasswordPlain = false
            dialogError = null
        }
        AlertDialog(
            onDismissRequest = { if (!busy) { showPasswordDialog = false; clearPwFields() } },
            shape = RoundedCornerShape(24.dp),
            title = { Text("ログインパスワードを設定") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text("8〜128文字で好きなパスワードを入力してください。設定後は再表示できません。", style = MaterialTheme.typography.bodySmall)
                    OutlinedTextField(
                        value = customPassword,
                        onValueChange = { if (it.length <= 128) customPassword = it; dialogError = null },
                        label = { Text("新しいパスワード") },
                        singleLine = true,
                        visualTransformation = if (showPasswordPlain) {
                            androidx.compose.ui.text.input.VisualTransformation.None
                        } else {
                            androidx.compose.ui.text.input.PasswordVisualTransformation()
                        },
                        modifier = Modifier.fillMaxWidth(),
                    )
                    OutlinedTextField(
                        value = confirmPassword,
                        onValueChange = { if (it.length <= 128) confirmPassword = it; dialogError = null },
                        label = { Text("確認のためもう一度入力") },
                        singleLine = true,
                        visualTransformation = if (showPasswordPlain) {
                            androidx.compose.ui.text.input.VisualTransformation.None
                        } else {
                            androidx.compose.ui.text.input.PasswordVisualTransformation()
                        },
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        TextButton(onClick = { showPasswordPlain = !showPasswordPlain }) {
                            Text(if (showPasswordPlain) "隠す" else "表示")
                        }
                        TextButton(onClick = {
                            val generated = generateSecurePasswordHex()
                            customPassword = generated
                            confirmPassword = generated
                            showPasswordPlain = true
                            dialogError = null
                        }) { Text("ランダム生成") }
                        if (customPassword.isNotEmpty()) {
                            TextButton(onClick = {
                                clipboard.setText(AnnotatedString(customPassword))
                                onStatusMessage("パスワードをコピーしました。")
                            }) { Text("コピー") }
                        }
                    }
                    dialogError?.let {
                        Text(it, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.error)
                    }
                }
            },
            confirmButton = {
                TextButton(
                    enabled = !busy,
                    onClick = {
                        val candidate = customPassword
                        val hasControl = candidate.any { it.code < 0x20 || it.code == 0x7F }
                        when {
                            candidate.length !in 8..128 || candidate.isBlank() || hasControl -> {
                                dialogError = "パスワードは8〜128文字で入力してください。"
                            }
                            candidate != confirmPassword -> {
                                dialogError = "確認用パスワードが一致しません。"
                            }
                            else -> {
                                busy = true
                                dialogError = null
                                scope.launch {
                                    when (val res = onSetPassword(candidate)) {
                                        is AccountCallResult.Success -> {
                                            showPasswordDialog = false
                                            clearPwFields()
                                            onStatusMessage("ログインパスワードを更新しました。")
                                        }
                                        is AccountCallResult.Failure -> dialogError = res.error.userMessage
                                    }
                                    busy = false
                                }
                            }
                        }
                    },
                ) { Text("設定する") }
            },
            dismissButton = {
                TextButton(enabled = !busy, onClick = { showPasswordDialog = false; clearPwFields() }) { Text("閉じる") }
            },
        )
    }

    if (showDisablePasswordDialog) {
        AlertDialog(
            onDismissRequest = { if (!busy) showDisablePasswordDialog = false },
            shape = RoundedCornerShape(24.dp),
            title = { Text("パスワードを無効化しますか") },
            text = { Text("Web 版のパスワードログインを停止します。招待リンクや現在の端末は維持されます。") },
            confirmButton = {
                TextButton(
                    enabled = !busy,
                    onClick = {
                        busy = true
                        scope.launch {
                            when (val res = onSetPassword(null)) {
                                is AccountCallResult.Success -> {
                                    showDisablePasswordDialog = false
                                    onStatusMessage("パスワードを無効にしました。")
                                }
                                is AccountCallResult.Failure -> onStatusMessage(res.error.userMessage)
                            }
                            busy = false
                        }
                    },
                ) { Text("無効化", color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = {
                TextButton(enabled = !busy, onClick = { showDisablePasswordDialog = false }) { Text("閉じる") }
            },
        )
    }
}

private fun generateTotpBase32Seed(): String {
    val alphabet = "ABCDEFGHIJKLMNOPQRSTUVWXYZ234567"
    val bytes = ByteArray(32)
    SecureRandom().nextBytes(bytes)
    return buildString(32) {
        for (b in bytes) append(alphabet[(b.toInt() and 0xFF) % 32])
    }
}

private fun generateSecurePasswordHex(): String {
    val bytes = ByteArray(24)
    SecureRandom().nextBytes(bytes)
    return buildString(48) {
        for (b in bytes) append("%02x".format(b))
    }
}

private fun renderAccountQrBitmap(content: String, sizePx: Int): Bitmap? = runCatching {
    val hints = mapOf(EncodeHintType.MARGIN to 1)
    val matrix = QRCodeWriter().encode(content, BarcodeFormat.QR_CODE, sizePx, sizePx, hints)
    val pixels = IntArray(sizePx * sizePx)
    for (y in 0 until sizePx) {
        val offset = y * sizePx
        for (x in 0 until sizePx) {
            pixels[offset + x] = if (matrix.get(x, y)) AndroidColor.BLACK else AndroidColor.WHITE
        }
    }
    Bitmap.createBitmap(sizePx, sizePx, Bitmap.Config.ARGB_8888).apply {
        setPixels(pixels, 0, sizePx, 0, 0, sizePx, sizePx)
    }
}.getOrNull()

@Composable
private fun AccountMenuRow(title: String, subtitle: String, onClick: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = 20.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(title, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium)
            Text(subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        AccountChevronGlyph(tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(15.dp))
    }
}

@Composable
private fun AccountRowDivider() {
    HorizontalDivider(color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.08f), thickness = 0.7.dp)
}

@Composable
private fun AccountShieldGlyph(tint: Color, modifier: Modifier = Modifier) {
    Canvas(modifier) {
        val w = size.width
        val h = size.height
        val path = Path().apply {
            moveTo(w * 0.5f, h * 0.08f)
            lineTo(w * 0.84f, h * 0.22f)
            cubicTo(w * 0.84f, h * 0.56f, w * 0.70f, h * 0.80f, w * 0.5f, h * 0.92f)
            cubicTo(w * 0.30f, h * 0.80f, w * 0.16f, h * 0.56f, w * 0.16f, h * 0.22f)
            close()
        }
        drawPath(path, color = tint, style = Stroke(width = w * 0.09f, join = StrokeJoin.Round, cap = StrokeCap.Round))
    }
}

@Composable
private fun AccountChevronGlyph(tint: Color, modifier: Modifier = Modifier) {
    Canvas(modifier) {
        val path = Path().apply {
            moveTo(size.width * 0.35f, size.height * 0.2f)
            lineTo(size.width * 0.68f, size.height * 0.5f)
            lineTo(size.width * 0.35f, size.height * 0.8f)
        }
        drawPath(path, color = tint, style = Stroke(width = size.minDimension * 0.12f, cap = StrokeCap.Round, join = StrokeJoin.Round))
    }
}
