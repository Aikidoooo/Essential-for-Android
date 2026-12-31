package jp.essential.app.update

import android.content.Intent
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Test
import java.io.File

/**
 * 一新した UpdateInstallActivity（アップデート完了後画面・中央「閉じる」ボタン）の実画面を撮影する検証テスト。
 */
class UpdateInstallScreenCaptureTest {
    @Test
    fun captureCompletedScreen() {
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()
        val intent = Intent(context, UpdateInstallActivity::class.java).apply {
            putExtra(UpdateInstallActivity.EXTRA_PREVIEW_COMPLETED, true)
        }
        ActivityScenario.launch<UpdateInstallActivity>(intent).use {
            Thread.sleep(900L)
            val outDir = File(context.getExternalFilesDir(null), "update_capture").apply {
                deleteRecursively()
                mkdirs()
            }
            val outFile = File(outDir, "update_install_completed.png")
            val bitmap = InstrumentationRegistry.getInstrumentation().uiAutomation.takeScreenshot()
            if (bitmap != null) {
                outFile.outputStream().use { out ->
                    bitmap.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, out)
                }
                bitmap.recycle()
            }
        }
    }
}
