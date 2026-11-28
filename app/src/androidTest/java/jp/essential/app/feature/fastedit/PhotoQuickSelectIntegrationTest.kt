package jp.essential.app.feature.fastedit

import android.content.Context
import android.content.Intent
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
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import java.io.File
import java.util.UUID

class PhotoQuickSelectIntegrationTest {
    @get:Rule val compose=createEmptyComposeRule()
    private val context=ApplicationProvider.getApplicationContext<Context>()

    @Test fun brushSelectionCanUndoRedoApplyAndSurviveProjectReopen()=runBlocking<Unit> {
        val (original,reference)=PhotoEditFixture.file(context)
        val inputBytes=original.readBytes()
        val source=PhotoEditFixture.bitmap()
        var result:PhotoDocument?=null
        var scenario:ActivityScenario<MainActivity>?=null
        var saved:EditorProjectEntry?=null
        try {
            scenario=ActivityScenario.launch(Intent(context,MainActivity::class.java))
            scenario.onActivity { activity -> activity.setContent { EssentialTheme(darkTheme=true) {
                PhotoSelectionSheet(source,PhotoDocument(),null,{}, {},{ mask -> result=PhotoDocument(selectionMask=mask) })
            } } }
            compose.onNodeWithTag("photo-selection-quick-select-open").performClick()
            compose.onNodeWithTag("photo-selection-quick-select-canvas").performTouchInput {
                down(0,Offset(width*.4f,height*.5f))
                down(1,Offset(width*.6f,height*.5f))
                moveTo(0,Offset(width*.3f,height*.5f))
                moveTo(1,Offset(width*.7f,height*.5f))
                up(0);up(1)
            }
            compose.onNodeWithTag("photo-selection-quick-select-zoom").assertTextEquals("200%")
            compose.onNodeWithTag("photo-selection-quick-select-canvas").performTouchInput {
                val start=Offset(width*.48f,height*.48f)
                val end=Offset(width*.58f,height*.48f)
                swipe(start,end,350)
            }
            compose.waitUntil(30000) {
                compose.onAllNodesWithTag("photo-selection-quick-select-progress").fetchSemanticsNodes().isEmpty() &&
                    compose.onAllNodesWithTag("photo-selection-quick-select-preview").fetchSemanticsNodes().isNotEmpty()
            }
            compose.onNodeWithTag("photo-selection-quick-select-error").assertDoesNotExist()
            compose.onNodeWithTag("photo-selection-quick-select-undo").assertIsEnabled().performClick()
            compose.waitForIdle()
            compose.waitUntil(20000) {
                compose.onAllNodesWithTag("photo-selection-quick-select-progress").fetchSemanticsNodes().isEmpty() &&
                    compose.onAllNodesWithTag("photo-selection-quick-select-redo").fetchSemanticsNodes().isNotEmpty()
            }
            compose.onNodeWithTag("photo-selection-quick-select-redo").assertIsEnabled().performClick()
            compose.waitUntil(20000) {
                compose.onAllNodesWithTag("photo-selection-quick-select-progress").fetchSemanticsNodes().isEmpty() &&
                    compose.onAllNodesWithTag("photo-selection-quick-select-preview").fetchSemanticsNodes().isNotEmpty()
            }
            compose.onNodeWithTag("photo-selection-quick-select-apply").assertIsEnabled().performClick()
            compose.onNodeWithTag("photo-selection-apply").assertIsEnabled().performClick()

            val applied=requireNotNull(result)
            val alpha=requireNotNull(applied.selectionMask?.rasterAlpha).decode()
            val expected=ByteArray(alpha.width*alpha.height)
            try {
                val row=IntArray(alpha.width)
                for(y in 0 until alpha.height) {
                    alpha.getPixels(row,0,alpha.width,0,y,alpha.width,1)
                    for(x in row.indices)expected[y*alpha.width+x]=Color.alpha(row[x]).toByte()
                }
                assertTrue("筆跡が触れた連続被写体を選択",Color.alpha(alpha.getPixel(340,200))>0)
                assertEquals("離れた背景を除外",0,Color.alpha(alpha.getPixel(120,100)))
            } finally { alpha.recycle() }
            saved=EditorProjectStore(context).savePhoto(reference,applied)
            val reopened=EditorProjectStore(context).load(saved!!.id).photo!!
            val reopenedAlpha=requireNotNull(reopened.selectionMask?.rasterAlpha).decode()
            try {
                val actual=ByteArray(reopenedAlpha.width*reopenedAlpha.height)
                val row=IntArray(reopenedAlpha.width)
                for(y in 0 until reopenedAlpha.height) {
                    reopenedAlpha.getPixels(row,0,reopenedAlpha.width,0,y,reopenedAlpha.width,1)
                    for(x in row.indices)actual[y*reopenedAlpha.width+x]=Color.alpha(row[x]).toByte()
                }
                assertArrayEquals("Project再読込後も選択alphaを保持",expected,actual)
            } finally { reopenedAlpha.recycle() }
            assertArrayEquals("元画像bytesを変更しない",inputBytes,original.readBytes())
        } finally {
            scenario?.close()
            source.recycle()
            original.delete()
            saved?.let { File(context.filesDir,"fast-edit-projects/${it.id}").deleteRecursively() }
        }
    }

    @Test fun twoFingerPanKeepsFollowingVelocityAfterRelease() {
        val source=PhotoEditFixture.bitmap()
        var scenario:ActivityScenario<MainActivity>?=null
        try {
            scenario=ActivityScenario.launch(Intent(context,MainActivity::class.java))
            scenario.onActivity { activity -> activity.setContent { EssentialTheme(darkTheme=true) {
                PhotoQuickSelectEditor(source,null,{}, {})
            } } }
            val canvas=compose.onNodeWithTag("photo-selection-quick-select-canvas")
            canvas.performTouchInput {
                down(0,Offset(width*.4f,height*.5f))
                down(1,Offset(width*.6f,height*.5f))
                moveTo(0,Offset(width*.3f,height*.5f))
                moveTo(1,Offset(width*.7f,height*.5f))
                up(0);up(1)
            }
            compose.onNodeWithTag("photo-selection-quick-select-zoom").assertTextEquals("200%")
            val transformed=compose.onNodeWithTag("photo-selection-quick-select-transformed")
            val canvasWidth=canvas.fetchSemanticsNode().size.width.toFloat()
            val panBefore=transformed.fetchSemanticsNode().config[PhotoQuickSelectPanXKey]
            val direction=if(panBefore>=0f)-1f else 1f
            val firstX=if(direction<0f).70f else .18f
            val secondX=firstX+.12f
            canvas.performTouchInput {
                down(0,Offset(width*firstX,height*.45f))
                down(1,Offset(width*secondX,height*.55f))
                moveTo(0,Offset(width*(firstX+direction*.05f),height*.45f))
                moveTo(1,Offset(width*(secondX+direction*.05f),height*.55f))
                moveTo(0,Offset(width*(firstX+direction*.10f),height*.45f))
                moveTo(1,Offset(width*(secondX+direction*.10f),height*.55f))
                moveTo(0,Offset(width*(firstX+direction*.14f),height*.45f))
                moveTo(1,Offset(width*(secondX+direction*.14f),height*.55f))
                up(0);up(1)
            }
            compose.waitForIdle()
            val panAfter=transformed.fetchSemanticsNode().config[PhotoQuickSelectPanXKey]
            val continued=if(direction<0f)panAfter<panBefore-canvasWidth*.12f else panAfter>panBefore+canvasWidth*.12f
            assertTrue("指を離した後も速度に応じてパンが続く: before=$panBefore after=$panAfter width=$canvasWidth",continued)
        } finally {
            scenario?.close()
            source.recycle()
        }
    }
}
