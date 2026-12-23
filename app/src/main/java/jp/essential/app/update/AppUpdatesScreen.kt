package jp.essential.app.update

import jp.essential.app.ui.GlassSwitch
import jp.essential.app.ui.elasticListEdges

import android.content.Intent
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.Alignment
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.viewmodel.compose.viewModel
import jp.essential.app.BuildConfig
import jp.essential.app.feature.downloader.YtDlpUpdateSettingsCard
import jp.essential.app.ui.GlassBackdropScope
import jp.essential.app.ui.GlassBackButton
import jp.essential.app.ui.SettingsGradientBackground

/** アプリ本体と内蔵ソフトの更新を一か所で確認する。 */
@Composable
internal fun AppUpdatesScreen(onBack: () -> Unit, bottomPadding: Dp, model: AppUpdateModel = viewModel()) {
    BackHandler(onBack = onBack)
    val context = LocalContext.current
    DisposableEffect(model) {
        model.detailOpen = true
        model.showDialog = false
        onDispose { model.detailOpen = false }
    }
    LaunchedEffect(model) { if (model.release == null && !model.busy) model.check(showPrompt = false) }
    val release = model.release
    val title = if (BuildConfig.IS_XIAOMI_PACKAGE) "Essential Xiaomi" else "Essential Universal"
    CompositionLocalProvider(LocalContentColor provides MaterialTheme.colorScheme.onBackground) {
    GlassBackdropScope(Modifier.fillMaxSize().testTag("app-updates-screen"), background = { Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) }) {
        LazyColumn(overscrollEffect = null, modifier = Modifier.elasticListEdges().fillMaxSize(), contentPadding = PaddingValues(start = 24.dp, end = 24.dp,
            top = WindowInsets.safeDrawing.asPaddingValues().calculateTopPadding() + 88.dp,
            bottom = bottomPadding + if (release != null) 106.dp else 32.dp),
            verticalArrangement = Arrangement.spacedBy(24.dp)) {
            item {
                Column(Modifier.fillMaxWidth().padding(top = 40.dp, bottom = 50.dp), horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(24.dp)) {
                    Text(title, fontSize = 30.sp, fontWeight = FontWeight.Bold, maxLines = 1)
                    val shownVersion = release?.let {
                        "${UpdatePolicy.displayVersion(it.version)}  |  ${String.format(java.util.Locale.JAPAN, "%.1f MB", it.size / 1_000_000.0)}"
                    } ?: UpdatePolicy.displayVersion(BuildConfig.VERSION_NAME)
                    Text(
                        shownVersion,
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Text(
                        when {
                            release?.isBeta == true -> "新しいベータアップデート"
                            release != null -> "新しいアップデート"
                            UpdatePolicy.isBetaVersion(BuildConfig.VERSION_NAME) -> "現在のバージョン（ベータ）"
                            else -> "現在のバージョン"
                        },
                        color = MaterialTheme.colorScheme.primary,
                    )
                }
            }
            item {
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f))
                Column(Modifier.padding(top = 24.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
                    Text("アップデートの詳細", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                    ReleaseNotes((if (release != null) release.notes else model.installedNotes).takeIf { it.isNotBlank() }
                        ?: if (model.busy) "更新詳細を確認しています…" else "公開された更新詳細はまだ取得できていません。再確認してください。",
                    )
                    if (model.notesMessage.isNotBlank()) Text(model.notesMessage, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            item {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("起動時に更新を確認", Modifier.weight(1f))
                        GlassSwitch(model.startupCheck, model::changeStartupCheck)
                    }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("ベータ版を検知", Modifier.weight(1f))
                        GlassSwitch(
                            checked = model.betaUpdatesEnabled,
                            onCheckedChange = model::changeBetaUpdatesEnabled,
                            modifier = Modifier.testTag("beta-updates-switch"),
                        )
                    }
                    TextButton(onClick = { model.check(showPrompt = false) }, enabled = !model.busy) { Text("アップデートを再確認") }
                    if (model.message.isNotBlank()) Text(model.message, style = MaterialTheme.typography.bodyMedium)
                    if (model.busy && !model.downloading) LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                }
            }
            item {
                Text("使用ソフトのアップデート", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                Spacer(Modifier.height(16.dp))
                YtDlpUpdateSettingsCard()
            }
            item {
                Text("その他の同梱ソフト", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                Spacer(Modifier.height(12.dp))
                Text("FFmpeg・画像処理／認識ライブラリなどは、Essential本体のアップデートに含まれます。個別のインストールは不要です。",
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        Row(Modifier.align(Alignment.TopStart).fillMaxWidth().background(MaterialTheme.colorScheme.background.copy(alpha = .97f)).windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Top))
            .padding(start = 20.dp, end = 20.dp, top = 14.dp, bottom = 14.dp), verticalAlignment = Alignment.CenterVertically) {
            GlassBackButton(onClick = onBack, modifier = Modifier.testTag("updates-back").semantics { contentDescription = "設定に戻る" })
            Spacer(Modifier.width(16.dp))
            Text("アップデート", style = MaterialTheme.typography.titleMedium)
        }
        if (release != null) {
            Box(Modifier.align(Alignment.BottomCenter).fillMaxWidth()
                .background(Brush.verticalGradient(listOf(Color.Transparent, MaterialTheme.colorScheme.background, MaterialTheme.colorScheme.background)))
                .padding(start = 24.dp, end = 24.dp,
                    bottom = bottomPadding + WindowInsets.safeDrawing.asPaddingValues().calculateBottomPadding() + 16.dp, top = 16.dp)) {
            AppUpdateDownloadButton(
                busy = model.busy, downloading = model.downloading, progress = model.progress,
                downloaded = model.downloaded, failed = model.downloadFailed,
                onClick = {
                    if (model.downloaded && model.beginInstallation()) context.startActivity(Intent(context, UpdateInstallActivity::class.java))
                    else model.download()
                },
                modifier = Modifier.fillMaxWidth(),
            )
            }
        }
    }
    }
}

/** Releaseの Markdown を安全・読みやすい余白で表示する。 */
@Composable
private fun ReleaseNotes(notes: String) {
    UpdateMarkdownText(
        markdown = notes,
        modifier = Modifier.fillMaxWidth(),
        prioritizeChanges = true,
    )
}
