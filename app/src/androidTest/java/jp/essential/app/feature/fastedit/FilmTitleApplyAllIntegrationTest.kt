package jp.essential.app.feature.fastedit

import android.content.Context
import android.content.Intent
import androidx.activity.compose.setContent
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import jp.essential.app.MainActivity
import jp.essential.app.ui.theme.EssentialTheme
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import java.io.File

class FilmTitleApplyAllIntegrationTest {
    @get:Rule val compose=createEmptyComposeRule()
    private val context=ApplicationProvider.getApplicationContext<Context>()

    @Test fun selectedAppearanceAppliesToEveryTitleWithCancelHistoryAndProjectRoundTrip()=runBlocking {
        val (source,file)=FilmEditFixture.video(context)
        var scenario:ActivityScenario<MainActivity>?=null
        var saved:EditorProjectEntry?=null
        try {
            val initialTitles=listOf(
                FilmTitle("一行目",100,700,.15f,.25f,.05f,0xFF111111.toInt(),0,false,"serif","first"),
                FilmTitle("二行目",1100,2000,.8f,.7f,.1f,-1,0x880000FF.toInt(),true,"sans-serif","second"),
                FilmTitle("書式元",2200,2900,.4f,.45f,.08f,0xFFFF6E82.toInt(),0,false,"sans-serif","source")
            )
            val initial=FilmProject(listOf(FilmClip(file)),titles=initialTitles)
            var latest=initial
            val activeScenario=ActivityScenario.launch<MainActivity>(Intent(context,MainActivity::class.java))
            scenario=activeScenario
            activeScenario.onActivity { activity -> activity.setContent {
                EssentialTheme(darkTheme=true) { FilmProjectWorkspace(file,{},initial) { latest=it } }
            } }

            fun editSelectedStyleAndApplyToAll() {
                compose.onNodeWithContentDescription("テキスト").performScrollTo().performClick()
                compose.onNodeWithTag("film-title-font-monospace").performScrollTo().performClick()
                compose.onNodeWithTag("film-title-bold").performScrollTo().performClick()
                compose.onNodeWithTag("film-title-background").performScrollTo().performClick()
                compose.onNodeWithContentDescription("文字色 ffffd76c").performScrollTo().performClick()
                compose.onNodeWithTag("film-title-size").performScrollTo()
                    .performSemanticsAction(SemanticsActions.SetProgress) { it(.16f) }
                compose.onNodeWithTag("film-title-apply-all").performScrollTo().performClick()
            }

            editSelectedStyleAndApplyToAll()
            compose.onNodeWithTag("film-title-cancel").performClick()
            compose.runOnIdle { assertEquals("取消ではProjectを変更しない",initial,latest) }

            editSelectedStyleAndApplyToAll()
            compose.onNodeWithTag("film-title-apply").performClick()
            val applied=initial.copy(titles=initialTitles.map { title ->
                title.copy(size=.16f,color=0xFFFFD76C.toInt(),background=0x99000000.toInt(),bold=true,font="monospace")
            })
            compose.runOnIdle { assertEquals("各タイトルの外観だけをまとめて更新",applied,latest) }

            compose.onNodeWithContentDescription("元に戻す").performClick()
            compose.runOnIdle { assertEquals("Undoで全タイトルをまとめて戻す",initial,latest) }
            compose.onNodeWithContentDescription("やり直す").performClick()
            compose.runOnIdle { assertEquals("Redoで全タイトルの外観を復元",applied,latest) }

            val store=EditorProjectStore(context)
            saved=store.saveFilm(latest)
            val restored=store.load(saved!!.id).film!!
            assertEquals("保存後も本文・範囲・位置・外観を保持",applied.titles,restored.titles)
        } finally {
            scenario?.close()
            saved?.let { File(context.filesDir,"fast-edit-projects/${it.id}").deleteRecursively() }
            source.delete()
        }
    }
}
