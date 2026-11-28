package jp.essential.app.feature.fastedit

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import androidx.activity.compose.setContent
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
import kotlin.math.abs

class FilmTitleAlignmentIntegrationTest {
    @get:Rule val compose=createEmptyComposeRule()
    private val context=ApplicationProvider.getApplicationContext<Context>()

    @Test fun alignmentDraftCancelApplyUndoRedoAndProjectCompatibility()=runBlocking<Unit> {
        val (source,file)=FilmEditFixture.video(context)
        var scenario:ActivityScenario<MainActivity>?=null
        var saved:EditorProjectEntry?=null
        try {
            val title=FilmTitle("MMMMM\nI",100,2900,.5f,.5f,.1f,-1,0,true,"sans-serif","alignment-title")
            val initial=FilmProject(listOf(FilmClip(file)),titles=listOf(title))
            var latest=initial
            val activeScenario=ActivityScenario.launch<MainActivity>(Intent(context,MainActivity::class.java))
            scenario=activeScenario
            activeScenario.onActivity { activity -> activity.setContent {
                EssentialTheme(darkTheme=true) { FilmProjectWorkspace(file,{},initial) { latest=it } }
            } }

            compose.onNodeWithContentDescription("テキスト").performScrollTo().performClick()
            compose.onNodeWithTag("film-title-alignment-center").assertIsSelected()
            compose.onNodeWithTag("film-title-alignment-left").performScrollTo().performClick()
            compose.onNodeWithTag("film-title-cancel").performClick()
            compose.runOnIdle { assertEquals("CancelでProjectは変化しない",initial,latest) }

            compose.onNodeWithContentDescription("テキスト").performScrollTo().performClick()
            compose.onNodeWithTag("film-title-alignment-right").performScrollTo().performClick()
            compose.onNodeWithTag("film-title-apply").performClick()
            val applied=initial.copy(titles=listOf(title.copy(alignment=FilmTitleAlignment.Right)))
            compose.runOnIdle { assertEquals("整列だけをApply",applied,latest) }

            compose.onNodeWithContentDescription("元に戻す").performClick()
            compose.runOnIdle { assertEquals("Undoで中央揃えに戻る",initial,latest) }
            compose.onNodeWithContentDescription("やり直す").performClick()
            compose.runOnIdle { assertEquals("Redoで右揃えを復元",applied,latest) }

            val store=EditorProjectStore(context)
            val savedEntry=store.saveFilm(latest)
            saved=savedEntry
            assertEquals(applied.titles,store.load(savedEntry.id).film!!.titles)

            val manifest=File(context.filesDir,"fast-edit-projects/${savedEntry.id}/manifest.json")
            val json=JSONObject(manifest.readText())
            json.getJSONObject("payload").getJSONArray("titles").getJSONObject(0).remove("alignment")
            manifest.writeText(json.toString())
            assertEquals("旧Projectのalignment欠落値は中央",FilmTitleAlignment.Center,store.load(savedEntry.id).film!!.titles.single().alignment)
        } finally {
            scenario?.close()
            saved?.let { File(context.filesDir,"fast-edit-projects/${it.id}").deleteRecursively() }
            source.delete()
        }
    }

    @Test fun painterAlignsMultilineRowsLeftCenterAndRight() {
        fun lineBounds(alignment:FilmTitleAlignment):List<Pair<Int,Int>> {
            val bitmap=Bitmap.createBitmap(800,400,Bitmap.Config.ARGB_8888)
            try {
                FilmTitlePainter().draw(Canvas(bitmap),bitmap.width,bitmap.height,
                    listOf(FilmTitle("MMMMM\nI",x=.5f,y=.5f,size=.1f,color=Color.WHITE,alignment=alignment)))
                val rowBounds=(0 until bitmap.height).mapNotNull { y ->
                    val occupied=(0 until bitmap.width).filter { x ->
                        val pixel=bitmap.getPixel(x,y)
                        Color.alpha(pixel)>200 && Color.red(pixel)>200 && Color.green(pixel)>200 && Color.blue(pixel)>200
                    }
                    if(occupied.isEmpty())null else y to (occupied.minOrNull()!! to occupied.maxOrNull()!!)
                }
                val groups=mutableListOf<MutableList<Pair<Int,Pair<Int,Int>>>>()
                rowBounds.forEach { (y,bounds) ->
                    val last=groups.lastOrNull()
                    if(last==null || y-last.last().first>2)groups.add(mutableListOf(y to bounds))
                    else last.add(y to bounds)
                }
                return groups.map { rows -> rows.minOf { it.second.first } to rows.maxOf { it.second.second } }
            } finally { bitmap.recycle() }
        }

        val left=lineBounds(FilmTitleAlignment.Left)
        val center=lineBounds(FilmTitleAlignment.Center)
        val right=lineBounds(FilmTitleAlignment.Right)
        listOf(left,center,right).forEach { assertEquals("2行を描画",2,it.size) }
        assertTrue("左揃えでは2行の左端が揃う",abs(left[0].first-left[1].first)<=3)
        assertTrue("中央揃えでは2行の中心が揃う",abs((center[0].first+center[0].second)-(center[1].first+center[1].second))<=4)
        assertTrue("右揃えでは2行の右端が揃う",abs(right[0].second-right[1].second)<=3)
    }
}
