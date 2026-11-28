package jp.essential.app.feature.fastedit

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import androidx.activity.compose.setContent
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import androidx.test.platform.app.InstrumentationRegistry
import jp.essential.app.MainActivity
import jp.essential.app.ui.theme.EssentialTheme
import kotlinx.coroutines.*
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import java.io.File

class PhotoSwatchTest {
    @get:Rule val compose=createEmptyComposeRule()
    private val context=ApplicationProvider.getApplicationContext<Context>()
    @Test fun atomicStoreKeepsArgbConcurrentUpdatesLimitAndCorruptFile()=runBlocking<Unit> {
        val file=File(context.cacheDir,"swatches-${System.nanoTime()}.json")
        val store=PhotoSwatchStore(file)
        try {
            assertEquals(emptyList<Int>(),store.load())
            coroutineScope { (0 until 16).map { index -> async(Dispatchers.Default) { PhotoSwatchStore(file).save(0x80000000.toInt()+index) } }.awaitAll() }
            val colors=store.load();assertEquals(16,colors.size);assertEquals(16,colors.distinct().size)
            val selected=colors.last()
            assertEquals(selected,store.save(selected).first())
            assertEquals(16,store.load().size)
            (0 until 16).forEach { store.save(0xFF110000.toInt()+it) }
            assertEquals(32,PhotoSwatchStore(file).load().size)
            val before=file.readBytes()
            var limited=false
            try { store.save(0xFFABCDEF.toInt()) } catch(_:PhotoSwatchLimitException) { limited=true }
            assertTrue(limited);assertArrayEquals(before,file.readBytes())
            assertEquals(31,store.remove(selected).size)
            assertFalse(selected in PhotoSwatchStore(file).load())
            val pending=launch(start=CoroutineStart.UNDISPATCHED) { store.save(0xFFABCDEF.toInt()) }
            pending.cancelAndJoin()
            assertTrue(0xFFABCDEF.toInt() in PhotoSwatchStore(file).load())
            file.writeText("{壊れた保存色}")
            val corrupt=file.readBytes()
            var rejected=false
            try { store.save(123) } catch(_:Exception) { rejected=true }
            assertTrue(rejected);assertArrayEquals(corrupt,file.readBytes())
        } finally { file.delete();File(file.path+".bak").delete();File(file.path+".new").delete() }
    }
    @Test fun explicitPaletteActionsPersistAcrossPickerCancellationAndReopen() {
        val file=File(context.cacheDir,"swatch-ui-${System.nanoTime()}.json")
        val store=PhotoSwatchStore(file)
        val bitmap=Bitmap.createBitmap(30,20,Bitmap.Config.ARGB_8888).apply { eraseColor(-1) }
        var applied:Int?=null
        val scenario=ActivityScenario.launch<MainActivity>(Intent(context,MainActivity::class.java))
        fun hex(value:String) {
            compose.onNodeWithTag("photo-color-hex").performScrollTo().performTextClearance()
            compose.onNodeWithTag("photo-color-hex").performTextInput(value)
        }
        fun waitSwatch(color:String,present:Boolean=true) {
            compose.waitUntil(8000) { compose.onAllNodesWithTag("photo-swatch-$color").fetchSemanticsNodes().isNotEmpty()==present }
        }
        try {
            scenario.onActivity { activity -> activity.setContent { EssentialTheme(darkTheme=true) {
                var open by remember { mutableStateOf(true) }
                if(open)PhotoColorPicker(bitmap,-1,{open=false},{applied=it;open=false},store)
                else TextButton(onClick={open=true},modifier=Modifier.testTag("reopen-palette")) { Text("色") }
            } } }
            hex("#8044CCAA")
            compose.waitUntil(8000) { compose.onNodeWithTag("photo-swatch-save").fetchSemanticsNode().config.contains(androidx.compose.ui.semantics.SemanticsProperties.Disabled).not() }
            compose.onNodeWithTag("photo-swatch-save").performScrollTo().performClick();waitSwatch("#8044CCAA")
            hex("#FF112233")
            val cancel=compose.onNodeWithTag("editor-cancel").fetchSemanticsNode().config[SemanticsActions.OnClick].action!!
            compose.onNodeWithTag("photo-swatch-save").performScrollTo().performSemanticsAction(SemanticsActions.OnClick) { action -> action();cancel() }
            compose.runOnIdle { assertNull(applied) }
            compose.onNodeWithTag("reopen-palette").performClick();waitSwatch("#8044CCAA");waitSwatch("#FF112233")
            compose.onNodeWithTag("photo-swatch-#8044CCAA").performScrollTo().performClick()
            compose.onNodeWithTag("photo-color-hex").assertTextContains("#8044CCAA")
            val screenshot=InstrumentationRegistry.getInstrumentation().uiAutomation.takeScreenshot()
            try { File(context.getExternalFilesDir(null),"photo-swatches-20261026.png").outputStream().use { screenshot.compress(Bitmap.CompressFormat.PNG,100,it) } }
            finally { screenshot.recycle() }
            compose.onNodeWithTag("photo-swatch-remove").performClick();waitSwatch("#8044CCAA",false)
            compose.onNodeWithTag("editor-cancel").performClick();compose.onNodeWithTag("reopen-palette").performClick()
            waitSwatch("#FF112233");waitSwatch("#8044CCAA",false)
            compose.onNodeWithTag("photo-swatch-#FF112233").performScrollTo().performClick()
            compose.onNodeWithTag("photo-color-apply").performClick()
            compose.runOnIdle { assertEquals(0xFF112233.toInt(),applied) }
            runBlocking { assertEquals(listOf(0xFF112233.toInt()),PhotoSwatchStore(file).load()) }
        } finally { scenario.close();bitmap.recycle();file.delete();File(file.path+".bak").delete();File(file.path+".new").delete() }
    }
}
