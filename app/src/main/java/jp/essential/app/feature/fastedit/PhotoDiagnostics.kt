package jp.essential.app.feature.fastedit

import android.content.Context
import android.content.Intent
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import java.io.File

/** 端末外へ送れる最小の診断レポート。ログ権限を要求せず、保存状態だけを要約する。 */
internal fun photoDiagnosticReport(context: Context, file: jp.essential.app.feature.files.ReferencedFile, document: PhotoDocument): String {
    val version = runCatching {
        val info = context.packageManager.getPackageInfo(context.packageName, 0)
        "${info.versionName} (${androidx.core.content.pm.PackageInfoCompat.getLongVersionCode(info)})"
    }.getOrDefault("unknown")
    val projects = File(context.filesDir, "fast-edit-projects").listFiles()?.size ?: 0
    val presets = File(context.filesDir, "photo-presets.json").takeIf(File::isFile)?.length() ?: 0
    val albums = File(context.filesDir, "photo-albums.json").takeIf(File::isFile)?.length() ?: 0
    return buildString {
        appendLine("Essential diagnostic report")
        appendLine("version=$version")
        appendLine("package=${context.packageName}")
        appendLine("source=${file.name} (${file.type}, ${file.widthPixels}x${file.heightPixels}, ${file.sizeBytes} bytes)")
        appendLine("projects=$projects presetsBytes=$presets albumsBytes=$albums")
        appendLine("layers=${document.adjustmentLayers.size} strokes=${document.strokes.size} texts=${document.texts.size} versions=${document.versions.size}")
        appendLine("crop=${document.crop != PhotoRegion()} masks=${document.selection != null} metadata=${document.metadata != null}")
    }
}

@Composable
internal fun PhotoDiagnosticsDialog(report: String, onClose: () -> Unit) {
    val context = LocalContext.current
    Dialog(onDismissRequest = onClose) {
        Surface(Modifier.fillMaxWidth().testTag("photo-diagnostics")) {
            Column(Modifier.padding(16.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("診断情報", fontSize = 16.sp)
                Text(report, fontSize = 11.sp, modifier = Modifier.testTag("photo-diagnostics-report"))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    TextButton(onClick = {
                        context.startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).apply {
                            type = "text/plain"; putExtra(Intent.EXTRA_TEXT, report)
                        }, "診断情報を共有"))
                    }, modifier = Modifier.testTag("photo-diagnostics-share")) { Text("共有") }
                    TextButton(onClick = onClose, modifier = Modifier.testTag("photo-diagnostics-close")) { Text("閉じる") }
                }
            }
        }
    }
}
