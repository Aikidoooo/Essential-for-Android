package jp.essential.app.feature.fastedit

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Color
import android.util.Log
import androidx.activity.compose.setContent
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.test.core.app.ApplicationProvider
import androidx.test.core.app.ActivityScenario
import jp.essential.app.MainActivity
import jp.essential.app.ui.theme.EssentialTheme
import com.google.android.gms.common.moduleinstall.ModuleInstall
import com.google.android.gms.tasks.Tasks
import com.google.mlkit.vision.segmentation.subject.SubjectSegmentation
import com.google.mlkit.vision.segmentation.subject.SubjectSegmenterOptions
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Assume.assumeNoException
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import java.io.File
import java.util.concurrent.TimeUnit

class PhotoSubjectModelAvailabilityIntegrationTest {
    @get:Rule val compose=createEmptyComposeRule()
    private val context=ApplicationProvider.getApplicationContext<Context>()

    @Test fun installedModuleRunsThroughWorkspaceAndPersistsSelection()=runBlocking {
        val segmenter=SubjectSegmentation.getClient(SubjectSegmenterOptions.Builder().enableForegroundBitmap().build())
        val availability=try {
            Tasks.await(ModuleInstall.getClient(context).areModulesAvailable(segmenter),30,TimeUnit.SECONDS)
        } catch(error:Exception) {
            Log.i("PhotoSubjectModelProbe","availability_check_failed=${error.javaClass.simpleName}")
            assumeNoException("可用状態を照会できず、インストール要求は行っていません",error)
            null
        } finally { segmenter.close() } ?: return@runBlocking

        val available=availability.areModulesAvailable()
        Log.i("PhotoSubjectModelProbe","module_available=$available")
        assumeTrue("モデルが未導入のため、インストール要求を行わず推論を省略しました",available)

        val (original,reference)=PhotoEditFixture.file(context)
        val originalBytes=original.readBytes()
        var latest:PhotoDocument?=null
        var preview:PhotoDocument?=null
        var scenario:ActivityScenario<MainActivity>?=null
        var saved:EditorProjectEntry?=null
        try {
            scenario=ActivityScenario.launch(Intent(context,MainActivity::class.java))
            scenario.onActivity { activity -> activity.setContent { EssentialTheme(darkTheme=true) {
                PhotoEditWorkspace(reference,{}, {},initialDocument=PhotoDocument(),onDocumentChanged={latest=it},
                    onPreviewDocumentChanged={preview=it})
            } } }
            compose.onNodeWithContentDescription("領域を選択").performScrollTo().performClick()
            compose.onNodeWithTag("photo-selection-shape").performClick()
            compose.onNodeWithTag("photo-selection-subject-open").assertIsEnabled().performClick()
            compose.waitUntil(200000) {
                preview?.selectionMask?.rasterAlpha!=null ||
                    compose.onAllNodesWithTag("photo-selection-subject-error").fetchSemanticsNodes().isNotEmpty()
            }
            compose.onNodeWithTag("photo-selection-subject-error").assertDoesNotExist()
            compose.onNodeWithTag("photo-selection-apply").assertIsEnabled().performClick()
            compose.waitUntil(10000) { latest?.selectionMask?.rasterAlpha!=null }

            val result=requireNotNull(latest)
            val selection=requireNotNull(result.selectionMask?.rasterAlpha)
            assertEquals(640,selection.width);assertEquals(420,selection.height)
            val alpha=selection.decode()
            try {
                val row=IntArray(alpha.width)
                var covered=0L
                for(y in 0 until alpha.height) {
                    alpha.getPixels(row,0,alpha.width,0,y,alpha.width,1)
                    covered+=row.count { Color.alpha(it)>0 }
                }
                Log.i("PhotoSubjectModelProbe","selected=${alpha.width}x${alpha.height} alpha_covered=$covered")
                assertTrue("推論した前景を選択alphaへ変換",covered>0L)
            } finally { alpha.recycle() }

            saved=EditorProjectStore(context).savePhoto(reference,result)
            val reopened=EditorProjectStore(context).load(saved!!.id).photo!!
            assertEquals(selection,reopened.selectionMask?.rasterAlpha)
            assertArrayEquals("元画像bytesは不変",originalBytes,original.readBytes())
        } finally {
            scenario?.close()
            original.delete()
            saved?.let { File(context.filesDir,"fast-edit-projects/${it.id}").deleteRecursively() }
        }
    }
}
