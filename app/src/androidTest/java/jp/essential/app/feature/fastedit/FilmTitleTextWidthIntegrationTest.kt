package jp.essential.app.feature.fastedit

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import androidx.activity.compose.setContent
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import jp.essential.app.MainActivity
import jp.essential.app.ui.theme.EssentialTheme
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import java.io.File

class FilmTitleTextWidthIntegrationTest {
    @get:Rule val compose=createEmptyComposeRule()
    private val context=ApplicationProvider.getApplicationContext<Context>()

    @Test fun widthDraftApplyUndoRedoAndLegacyProjectDefault()=runBlocking<Unit> {
        val (source,file)=FilmEditFixture.video(context)
        var scenario:ActivityScenario<MainActivity>?=null
        var saved:EditorProjectEntry?=null
        try {
            val title=FilmTitle("MMMM MM",100,2900,.5f,.5f,.1f,-1,0,true,"sans-serif","width-title")
            val initial=FilmProject(listOf(FilmClip(file)),titles=listOf(title))
            var latest=initial
            val activeScenario=ActivityScenario.launch<MainActivity>(Intent(context,MainActivity::class.java))
            scenario=activeScenario
            activeScenario.onActivity { activity -> activity.setContent {
                EssentialTheme(darkTheme=true) { FilmProjectWorkspace(file,{},initial) { latest=it } }
            } }

            compose.onNodeWithContentDescription("テキスト").performScrollTo().performClick()
            compose.onNodeWithTag("film-title-text-width").performScrollTo().assertIsDisplayed()
                .performSemanticsAction(SemanticsActions.SetProgress) { it(.4f) }
            compose.onNodeWithTag("film-title-cancel").performClick()
            compose.runOnIdle { assertEquals("CancelでProjectは変化しない",initial,latest) }

            compose.onNodeWithContentDescription("テキスト").performScrollTo().performClick()
            compose.onNodeWithTag("film-title-text-width").performScrollTo()
                .performSemanticsAction(SemanticsActions.SetProgress) { it(.4f) }
            compose.onNodeWithTag("film-title-apply").performClick()
            val applied=initial.copy(titles=listOf(title.copy(textWidth=.4f)))
            compose.runOnIdle { assertEquals("Applyは幅だけを更新",applied,latest) }

            compose.onNodeWithContentDescription("元に戻す").performClick()
            compose.runOnIdle { assertEquals("Undoで従来幅へ戻る",initial,latest) }
            compose.onNodeWithContentDescription("やり直す").performClick()
            compose.runOnIdle { assertEquals("Redoで幅を復元",applied,latest) }

            val store=EditorProjectStore(context)
            saved=store.saveFilm(latest)
            assertEquals("Project往復で幅を保持",applied.titles,store.load(saved!!.id).film!!.titles)

            val manifest=File(context.filesDir,"fast-edit-projects/${saved!!.id}/manifest.json")
            val json=JSONObject(manifest.readText())
            json.getJSONObject("payload").getJSONArray("titles").getJSONObject(0).remove("textWidth")
            manifest.writeText(json.toString())
            assertEquals("旧Projectの幅欠落値は従来幅",1f,store.load(saved!!.id).film!!.titles.single().textWidth,0f)
        } finally {
            scenario?.close()
            saved?.let { File(context.filesDir,"fast-edit-projects/${it.id}").deleteRecursively() }
            source.delete()
        }
    }

    @Test fun narrowerTextWidthWrapsEarlierWithoutChangingGlyphSize() {
        fun lineBounds(textWidth:Float):List<IntRange> {
            val width=800
            val bitmap=Bitmap.createBitmap(width,900,Bitmap.Config.ARGB_8888)
            try {
                FilmTitlePainter().draw(Canvas(bitmap),width,bitmap.height,
                    listOf(FilmTitle("MM MM MM MM MM MM MM MM",x=.5f,y=.5f,size=.1f,color=Color.WHITE,textWidth=textWidth)),0)
                val occupiedRows=(0 until bitmap.height).filter { y ->
                    (0 until width).any { x ->
                        val pixel=bitmap.getPixel(x,y)
                        Color.alpha(pixel)>200 && Color.red(pixel)>200 && Color.green(pixel)>200 && Color.blue(pixel)>200
                    }
                }
                val groups=mutableListOf<MutableList<Int>>()
                occupiedRows.forEach { y ->
                    val current=groups.lastOrNull()
                    if(current==null || y-current.last()>2)groups.add(mutableListOf(y)) else current.add(y)
                }
                return groups.map { rows -> rows.first()..rows.last() }
            } finally { bitmap.recycle() }
        }

        val defaultLines=lineBounds(1f)
        val narrowLines=lineBounds(.25f)
        assertTrue("狭い幅では折り返し行が増える: $defaultLines / $narrowLines",narrowLines.size>defaultLines.size)
        assertEquals("文字の大きさは変えない",defaultLines.maxOf { it.last-it.first+1 },narrowLines.maxOf { it.last-it.first+1 })
    }
}
