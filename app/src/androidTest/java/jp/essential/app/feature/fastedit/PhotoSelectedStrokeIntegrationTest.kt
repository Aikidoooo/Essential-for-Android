package jp.essential.app.feature.fastedit

import android.content.Context
import android.content.Intent
import android.graphics.BitmapFactory
import android.graphics.Color
import androidx.activity.compose.setContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import jp.essential.app.MainActivity
import jp.essential.app.ui.theme.EssentialTheme
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import java.io.File

class PhotoSelectedStrokeIntegrationTest {
    @get:Rule val compose=createEmptyComposeRule()
    private val context=ApplicationProvider.getApplicationContext<Context>()

    @Test fun allBrushKindsRespectSelectionAndKeepPixelsAfterClearPngAndReload()=runBlocking<Unit> {
        val (input,reference)=PhotoEditFixture.file(context);val original=input.readBytes()
        val engine=PhotoEditEngine(context);val source=engine.load(reference)
        val path=listOf(PhotoPoint(.1f,.5f),PhotoPoint(.9f,.5f))
        val shapes=listOf(PhotoLayerMask(PhotoRegion(0f,0f,.5f,1f)),
            PhotoLayerMask(PhotoRegion(0f,0f,.5f,1f),feather=.05f,outputInverted=true),PhotoLayerMask(inverted=true))
        val strokes=listOf(PhotoStroke(path,.1f,Color.WHITE),PhotoStroke(path,.1f,Color.WHITE,erase=true),
            PhotoStroke(path,.1f,Color.WHITE,cloneSource=PhotoPoint(.1f,.15f)),
            PhotoStroke(path,.1f,Color.WHITE,cloneSource=PhotoPoint(.1f,.15f),healing=true))
        try {
            for((index,shape) in shapes.withIndex())for(stroke in strokes) {
                val document=PhotoDocument(selectionMask=shape).appendSelectedStroke(stroke)
                val before=engine.render(source,document)
                val cleared=document.applyPhotoSelection(PhotoSelectionCommand.Clear)
                val after=engine.render(source,cleared)
                try {
                    assertTrue("選択解除後の筆跡保持",before.sameAs(after))
                    if(index==2)assertTrue("空選択は全画素不変",source.sameAs(before))
                    else {
                        val outside=if(index==0)500 else 160
                        assertEquals("選択外はペイント・消去・採取・修復で不変",source.getPixel(outside,210),before.getPixel(outside,210))
                        if(index==0 && stroke.erase)assertEquals(0,Color.alpha(before.getPixel(160,210)))
                        if(index==0 && !stroke.erase && stroke.cloneSource==null)assertEquals(Color.WHITE,before.getPixel(160,210))
                    }
                    val store=EditorProjectStore(context);val entry=store.savePhoto(reference,cleared,null)
                    try {
                        val restored=store.load(entry.id).photo!!;assertEquals(cleared,restored)
                        val png=engine.export(reference,restored,null,false)
                        try { val decoded=BitmapFactory.decodeFile(png.absolutePath);try { assertTrue(before.sameAs(decoded)) } finally { decoded.recycle() } }
                        finally { png.delete() }
                    } finally { File(context.filesDir,"fast-edit-projects/${entry.id}").deleteRecursively() }
                } finally { before.recycle();after.recycle() }
            }
            assertArrayEquals(original,input.readBytes())
        } finally { source.recycle();engine.releaseLayerCache();input.delete() }
    }

    @Test fun paintAndEraseUiCaptureOneSelectionMaskAndUndoRedoWhileCancelledDragDoesNothing() {
        val (input,reference)=PhotoEditFixture.file(context)
        val initial=PhotoDocument(selection=PhotoRegion(0f,0f,.5f,1f))
        var latest=initial
        val scenario=ActivityScenario.launch<MainActivity>(Intent(context,MainActivity::class.java))
        try {
            scenario.onActivity { it.setContent { EssentialTheme(darkTheme=true) { PhotoEditWorkspace(reference,{}, {},initialDocument=initial,onDocumentChanged={latest=it}) } } }
            compose.onNodeWithContentDescription("ペイント").performScrollTo().performClick()
            compose.onNodeWithTag("photo-canvas").performTouchInput { click(Offset(width*.1f,height*.5f)) }
            compose.runOnIdle { assertEquals(1,latest.strokes.size);assertEquals(PhotoLayerMask(initial.selection!!),latest.layerMasks["stroke:${latest.strokes.single().id}"]) }
            val tapped=latest
            compose.onNodeWithContentDescription("元に戻す").performClick();compose.runOnIdle { assertEquals(initial,latest) }
            compose.onNodeWithContentDescription("やり直す").performClick();compose.runOnIdle { assertEquals(tapped,latest) }
            compose.onNodeWithContentDescription("元に戻す").performClick();compose.runOnIdle { assertEquals(initial,latest) }
            compose.onNodeWithTag("photo-canvas").performTouchInput { down(Offset(width*.1f,height*.5f));moveTo(Offset(width*.9f,height*.5f));cancel() }
            compose.runOnIdle { assertEquals(initial,latest) }
            fun stroke()=compose.onNodeWithTag("photo-canvas").performTouchInput { swipe(Offset(width*.1f,height*.5f),Offset(width*.9f,height*.5f),250) }
            stroke()
            compose.runOnIdle { assertEquals(1,latest.strokes.size);assertEquals(PhotoLayerMask(initial.selection!!),latest.layerMasks["stroke:${latest.strokes.single().id}"]) }
            val painted=latest
            compose.onNodeWithContentDescription("元に戻す").performClick();compose.runOnIdle { assertEquals(initial,latest) }
            compose.onNodeWithContentDescription("やり直す").performClick();compose.runOnIdle { assertEquals(painted,latest) }
            compose.onNodeWithContentDescription("消しゴム").performScrollTo().performClick();stroke()
            compose.runOnIdle { assertEquals(2,latest.strokes.size);assertTrue(latest.strokes.last().erase);assertEquals(2,latest.layerMasks.size) }
        } finally { scenario.close();input.delete() }
    }
}
