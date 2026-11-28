package jp.essential.app.feature.fastedit

import android.content.Context
import android.util.Log
import androidx.test.core.app.ApplicationProvider
import com.google.android.gms.common.moduleinstall.ModuleInstall
import com.google.android.gms.tasks.Tasks
import com.google.mlkit.vision.segmentation.subject.SubjectSegmentation
import com.google.mlkit.vision.segmentation.subject.SubjectSegmenterOptions
import jp.essential.app.feature.files.MediaFileEngine
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeNoException
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.util.concurrent.TimeUnit

class PhotoTapSelectModelAvailabilityIntegrationTest {
    private val context=ApplicationProvider.getApplicationContext<Context>()

    @Test fun installedMultiSubjectModelReturnsIndividualAlphaMasks()=runBlocking<Unit> {
        val options=SubjectSegmenterOptions.Builder().enableMultipleSubjects(
            SubjectSegmenterOptions.SubjectResultOptions.Builder().enableConfidenceMask().build()).build()
        val segmenter=SubjectSegmentation.getClient(options)
        val available=try {
            Tasks.await(ModuleInstall.getClient(context).areModulesAvailable(segmenter),30,TimeUnit.SECONDS).areModulesAvailable()
        } catch(error:Exception) {
            assumeNoException("複数被写体モデルのローカル状態を確認できませんでした",error)
            false
        } finally { segmenter.close() }
        Log.i("PhotoTapSelectModelProbe","module_available=$available")
        assumeTrue("モデルが端末にないため、取得要求を出さず試験を省略しました",available)

        val source=PhotoEditFixture.bitmap()
        try {
            val masks=MediaFileEngine(context).subjectAlphaMasks(source)
            Log.i("PhotoTapSelectModelProbe","subject_count=${masks.size}")
            assertTrue("複数被写体segmenterが個別maskを返す",masks.isNotEmpty())
            masks.forEach { mask ->
                assertTrue(mask.left>=0 && mask.top>=0 && mask.width>0 && mask.height>0)
                assertTrue(mask.left.toLong()+mask.width<=source.width && mask.top.toLong()+mask.height<=source.height)
                assertEquals(mask.width*mask.height,mask.alpha.size)
                assertTrue("confidence alphaを持つ",mask.alpha.any { (it.toInt() and 255)>31 })
            }
            val selection=photoSubjectSelectionMask(source.width,source.height,masks.first())
            val alpha=requireNotNull(selection.rasterAlpha).decode()
            try {
                var covered=0L
                val row=IntArray(alpha.width)
                for(y in 0 until alpha.height) {
                    alpha.getPixels(row,0,alpha.width,0,y,alpha.width,1)
                    covered+=row.count { android.graphics.Color.alpha(it)>0 }
                }
                assertTrue("個別confidence maskからselection alphaを作る",covered>0)
            } finally { alpha.recycle() }
        } finally { source.recycle() }
    }
}
