package jp.essential.app.feature.fastedit

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Color
import android.net.Uri
import androidx.activity.compose.setContent
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import jp.essential.app.MainActivity
import jp.essential.app.feature.files.ReferencedFile
import jp.essential.app.feature.files.ReferencedMediaType
import jp.essential.app.ui.theme.EssentialTheme
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import java.io.File

class PhotoSelectionRefinementIntegrationTest {
    @get:Rule val compose=createEmptyComposeRule()
    private val context=ApplicationProvider.getApplicationContext<Context>()

    @Test fun refinementEncodesAnAlphaSelectionForProjectStorage()=runBlocking<Unit> {
        val source=Bitmap.createBitmap(17,17,Bitmap.Config.ARGB_8888).apply { eraseColor(Color.WHITE) }
        try {
            val refined=refinePhotoSelection(source,PhotoLayerMask(PhotoRegion(.3f,.3f,.7f,.7f)),PhotoSelectionRefinementOperation.Expand,1)
            val alpha=requireNotNull(refined.rasterAlpha).decode()
            try {
                assertEquals(255,Color.alpha(alpha.getPixel(4,8)))
                assertEquals(0,Color.alpha(alpha.getPixel(3,8)))
            } finally { alpha.recycle() }
        } finally { source.recycle() }
    }

    @Test fun selectionBoundaryExpansionIsAppliedSavedAndKeepsConfirmedRanges()=runBlocking<Unit> {
        val (input,reference)=PhotoEditFixture.file(context)
        val originalBytes=input.readBytes()
        val engine=PhotoEditEngine(context);val source=engine.load(reference)
        val initial=PhotoDocument(selection=PhotoRegion(.3f,.3f,.7f,.7f),
            subject=PhotoAdjustments(exposure=.3f),background=PhotoAdjustments(brightness=-.2f),removeBackground=true)
        val before=engine.render(source,initial)
        var drafted:PhotoLayerMask?=null
        var draftUpdates=0
        var latest:PhotoDocument?=null
        val scenario=ActivityScenario.launch<MainActivity>(Intent(context,MainActivity::class.java))
        try {
            scenario.onActivity { activity -> activity.setContent { EssentialTheme(darkTheme=true) {
                PhotoSelectionSheet(source,initial,null,onDraft={drafted=it;draftUpdates++},onCancel={},onApply={ value ->
                    latest=initial.copy(selection=null,selectionMask=value).preservePhotoEditRegionsFrom(initial)
                })
            } } }
            val operationTag="photo-selection-refine-expand"
            compose.onNodeWithTag(operationTag).assertIsEnabled().performClick()
            compose.waitUntil(20000) {
                compose.runOnIdle { draftUpdates>1 } || compose.onAllNodesWithTag("photo-selection-refine-progress").fetchSemanticsNodes().isNotEmpty() ||
                    compose.onAllNodesWithTag("photo-selection-refine-error").fetchSemanticsNodes().isNotEmpty()
            }
            compose.waitUntil(20000) {
                compose.runOnIdle { drafted?.rasterAlpha!=null } || compose.onAllNodesWithTag("photo-selection-refine-error").fetchSemanticsNodes().isNotEmpty()
            }
            compose.onNodeWithTag("photo-selection-refine-error").assertDoesNotExist()
            compose.onNodeWithTag("photo-selection-apply").assertIsEnabled()
            compose.onNodeWithTag("photo-selection-apply").performClick()
            compose.runOnIdle {
                val result=requireNotNull(latest)
                assertNull(result.selection)
                assertNotNull(result.selectionMask?.rasterAlpha)
                assertTrue(result.cutoutCaptured && result.regionalCaptured)
                assertEquals(PhotoLayerMask(PhotoRegion(.3f,.3f,.7f,.7f)),result.cutoutMask)
                assertEquals(PhotoRegion(.3f,.3f,.7f,.7f),result.regionalRectangle)
            }
            val result=requireNotNull(latest)
            val alpha=requireNotNull(result.selectionMask?.rasterAlpha).decode()
            try {
                fun bounds():IntArray {
                    var left=alpha.width;var top=alpha.height;var right=-1;var bottom=-1
                    for(y in 0 until alpha.height)for(x in 0 until alpha.width)if(Color.alpha(alpha.getPixel(x,y))>0) {
                        left=minOf(left,x);top=minOf(top,y);right=maxOf(right,x);bottom=maxOf(bottom,y)
                    }
                    return intArrayOf(left,top,right,bottom)
                }
                assertArrayEquals("半径4pxの拡張境界",intArrayOf(188,122,451,297),bounds())
            } finally { alpha.recycle() }

            val after=engine.render(source,result)
            try { assertTrue("確定済みの被写体・背景補正と背景除去",before.sameAs(after)) } finally { after.recycle() }
            val store=EditorProjectStore(context);val entry=store.savePhoto(reference,result,null)
            try {
                val restored=store.load(entry.id).photo!!
                assertEquals("alpha選択の保存／再読込",result,restored)
                val restoredRender=engine.render(source,restored)
                try { assertTrue("再読込後の編集画素",before.sameAs(restoredRender)) } finally { restoredRender.recycle() }
                val png=engine.export(reference,restored,null,false)
                try {
                    val decoded=android.graphics.BitmapFactory.decodeFile(png.absolutePath)
                    try { assertTrue("再読込後のPNG画素",before.sameAs(decoded)) } finally { decoded.recycle() }
                } finally { png.delete() }
            } finally { File(context.filesDir,"fast-edit-projects/${entry.id}").deleteRecursively() }
            assertArrayEquals("元画像bytes",originalBytes,input.readBytes())
        } finally { before.recycle();source.recycle();engine.releaseLayerCache();scenario.close();input.delete() }
    }

    @Test fun selectionBoundaryRefinementIsOneWorkspaceUndoRedoStep()=runBlocking<Unit> {
        val (input,reference)=PhotoEditFixture.file(context)
        val initial=PhotoDocument(selection=PhotoRegion(.3f,.3f,.7f,.7f))
        val engine=PhotoEditEngine(context);val source=engine.load(reference);val before=engine.render(source,initial)
        var latest=initial
        var selectionPreview:PhotoDocument?=null
        val scenario=ActivityScenario.launch<MainActivity>(Intent(context,MainActivity::class.java))
        try {
            scenario.onActivity { it.setContent { EssentialTheme(darkTheme=true) {
                PhotoEditWorkspace(reference,{}, {},initialDocument=initial,onDocumentChanged={latest=it},onPreviewDocumentChanged={selectionPreview=it})
            } } }
            compose.waitUntil(15000) {
                compose.onAllNodesWithTag("photo-canvas").fetchSemanticsNodes().singleOrNull()?.config?.getOrNull(androidx.compose.ui.semantics.SemanticsProperties.StateDescription)=="表示中"
            }
            compose.onNodeWithContentDescription("領域を選択").performScrollTo().performClick()
            compose.onNodeWithTag("photo-selection-shape").performClick()
            compose.onNodeWithTag("photo-selection-refine-expand").performClick()
            compose.waitUntil(20000) {
                compose.runOnIdle { selectionPreview?.selectionMask?.rasterAlpha!=null } ||
                    compose.onAllNodesWithTag("photo-selection-refine-error").fetchSemanticsNodes().isNotEmpty()
            }
            compose.onNodeWithTag("photo-selection-refine-error").assertDoesNotExist()
            compose.onNodeWithTag("photo-selection-apply").assertIsEnabled().performClick()
            compose.waitUntil(15000) { compose.runOnIdle { latest.selectionMask?.rasterAlpha!=null } }
            val applied=latest
            assertNull("確定した選択は矩形ではなくalpha境界",applied.selection)
            assertNotNull("確定した選択alpha",applied.selectionMask?.rasterAlpha)

            compose.onNodeWithContentDescription("元に戻す").assertIsEnabled().performClick()
            compose.runOnIdle { assertEquals("1回のUndoで加工前へ戻る",initial,latest) }
            compose.onNodeWithContentDescription("やり直す").assertIsEnabled().performClick()
            compose.runOnIdle { assertEquals("1回のRedoで加工済み選択へ戻る",applied,latest) }

            val after=engine.render(source,latest)
            try { assertTrue("選択境界だけでは確定済み出力を変えない",before.sameAs(after)) } finally { after.recycle() }
            val store=EditorProjectStore(context);val entry=store.savePhoto(reference,latest,null)
            try {
                val restored=store.load(entry.id).photo!!
                assertEquals("Undo／Redo後のalpha選択保存",latest,restored)
                val restoredRender=engine.render(source,restored)
                try { assertTrue("保存再読込後の出力画素",before.sameAs(restoredRender)) } finally { restoredRender.recycle() }
                val png=engine.export(reference,restored,null,false)
                try {
                    val decoded=android.graphics.BitmapFactory.decodeFile(png.absolutePath)
                    try { assertTrue("PNG画素",before.sameAs(decoded)) } finally { decoded.recycle() }
                } finally { png.delete() }
            } finally { File(context.filesDir,"fast-edit-projects/${entry.id}").deleteRecursively() }
        } finally { before.recycle();source.recycle();engine.releaseLayerCache();scenario.close();input.delete() }
    }
}
