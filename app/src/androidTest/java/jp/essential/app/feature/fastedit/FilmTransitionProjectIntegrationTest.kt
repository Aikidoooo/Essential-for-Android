package jp.essential.app.feature.fastedit

import android.content.Context
import android.content.Intent
import androidx.activity.compose.setContent
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.semantics.SemanticsActions
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import jp.essential.app.MainActivity
import jp.essential.app.ui.theme.EssentialTheme
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import java.io.File
import java.util.concurrent.atomic.AtomicReference

class FilmTransitionProjectIntegrationTest {
    @get:Rule val compose=createEmptyComposeRule()
    private val context=ApplicationProvider.getApplicationContext<Context>()

    @Test fun transitionEligibilityMatchesReplacementOverlapAndMinimumLength() {
        val (source,video)=FilmEditFixture.video(context)
        try {
            val next=FilmClip(video.copy(durationMillis=1000L))
            val tooShort=FilmProject(listOf(FilmClip(video.copy(durationMillis=67L)),next))
            assertEquals("33ms境界では有効な接続なし",33L,tooShort.transitionMaximumAfter(0))
            assertFalse("33ms境界では接続を開けない",tooShort.canEditTransitionAfter(0))

            val exactMinimum=FilmProject(listOf(FilmClip(video.copy(durationMillis=68L)),next))
            assertEquals("34ms境界を適用可能",34L,exactMinimum.transitionMaximumAfter(0))
            assertTrue("34ms境界では接続を開ける",exactMinimum.canEditTransitionAfter(0))
            val linkedBoundary=exactMinimum.copy(clips=listOf(exactMinimum.clips[0].copy(mainVisualLayerId="visual"),next))
            assertEquals("linked visual境界の最大重なりなし",0L,linkedBoundary.transitionMaximumAfter(0))
            assertFalse("linked main visualの境界制限は維持",linkedBoundary.canEditTransitionAfter(0))
            val legacyLinkedBoundary=linkedBoundary.copy(clips=listOf(
                linkedBoundary.clips[0].copy(transition=FilmTransition.Dissolve,transitionMillis=300L),
                linkedBoundary.clips[1]
            ))
            assertEquals("旧Projectの非対応遷移も実効overlapなし",0L,legacyLinkedBoundary.overlapAfter(0))
            assertTrue("旧Projectの遷移はCutへ戻せる",legacyLinkedBoundary.canEditTransitionAfter(0))

            val shortActive=tooShort.copy(clips=tooShort.clips.mapIndexed { index,clip ->
                if(index==0)clip.copy(transition=FilmTransition.Dissolve,transitionMillis=300L) else clip
            })
            assertEquals("短くなった既存接続を長さ0として描画",0L,shortActive.overlapAfter(0))
            assertTrue("既存接続はCutへ戻すため編集可能",shortActive.canEditTransitionAfter(0))

            val replacementBoundary=FilmProject(listOf(
                FilmClip(video.copy(durationMillis=2900L)),
                FilmClip(video.copy(durationMillis=100L),transition=FilmTransition.Dissolve,transitionMillis=500L,replacementRemainder=true),
                FilmClip(video.copy(durationMillis=1000L))
            ))
            assertEquals("残り尺だけでなく置換元の境界長も使う",500L,replacementBoundary.transitionMaximumAfter(1))
            assertEquals("表示上限と実際の接続長を一致",replacementBoundary.transitionMaximumAfter(1),replacementBoundary.overlapAfter(1))
            assertTrue("置換残り尺でも接続を編集可能",replacementBoundary.canEditTransitionAfter(1))
        } finally { source.delete() }
    }

    @Test fun replacementRemainderUsesOnlyItsBodyAndTailForOutgoingTransition() {
        val (source,video)=FilmEditFixture.video(context)
        try {
            val earlier=FilmClip(video.copy(durationMillis=10000L))
            val body=FilmClip(video.copy(durationMillis=2900L))
            val tail=FilmClip(video.copy(durationMillis=100L),transition=FilmTransition.Dissolve,
                transitionMillis=500L,replacementRemainder=true)
            val next=FilmClip(video.copy(durationMillis=10000L))
            val project=FilmProject(listOf(earlier,body,tail,next))

            assertEquals("先行clip長に依存しない片側上限",1500L,project.transitionMaximumAfter(2))
            assertEquals("設定した500ms遷移を保持",500L,project.overlapAfter(2))
            val capped=project.copy(clips=project.clips.mapIndexed { index,clip ->
                if(index==2)clip.copy(transitionMillis=5000L) else clip
            })
            assertEquals("設定尺が上限を超えたとき置換body+tailの半分で制限",1500L,capped.overlapAfter(2))
            assertTrue("後続clipは置換body開始時刻より前へ戻らない",capped.offsetOf(next.id)>=capped.offsetOf(body.id))

            val bodyTransition=project.copy(clips=project.clips.mapIndexed { index,clip ->
                if(index==1)clip.copy(transition=FilmTransition.FadeBlack,transitionMillis=200L) else clip
            })
            assertEquals("body-tail間の実効overlapを差し引く",50L,bodyTransition.overlapAfter(1))
            assertEquals("実効合算尺2950msの半分を上限にする",1475L,bodyTransition.transitionMaximumAfter(2))
            val bodyAndTailCapped=bodyTransition.copy(clips=bodyTransition.clips.mapIndexed { index,clip ->
                if(index==2)clip.copy(transitionMillis=5000L) else clip
            })
            assertTrue("body-tail overlap後も後続位置をbody開始より前へ戻さない",
                bodyAndTailCapped.offsetOf(next.id)>=bodyAndTailCapped.offsetOf(body.id))
        } finally { source.delete() }
    }

    @Test fun movingLinkedMainVisualNormalizesOnlyItsNewAdjacentTransitions()=runBlocking<Unit> {
        val (source,video)=FilmEditFixture.video(context)
        val store=EditorProjectStore(context)
        var saved:EditorProjectEntry?=null
        try {
            val first=FilmClip(video.copy(durationMillis=1000L))
            val transitioned=FilmClip(video.copy(name="接続付き",durationMillis=1000L),transition=FilmTransition.Dissolve,transitionMillis=400L)
            val between=FilmClip(video.copy(name="中間",durationMillis=1000L))
            val linked=FilmClip(video.copy(name="linked",durationMillis=1000L),transition=FilmTransition.SlideLeft,
                transitionMillis=250L,mainVisualLayerId="linked-main")
            val preserved=FilmClip(video.copy(name="保持する接続",durationMillis=1000L),transition=FilmTransition.FadeBlack,transitionMillis=350L)
            val last=FilmClip(video.copy(name="末尾",durationMillis=1000L))
            val visual=FilmVisualLayer(video,id="linked-main",linkedMainClipId=linked.id,mainTrackContent=true,scale=1f)
            val original=FilmProject(listOf(first,transitioned,between,linked,preserved,last),visuals=listOf(visual))

            val moved=original.move(linked.id,2)
            val transitionedIndex=moved.clips.indexOfFirst { it.id==transitioned.id }
            val preservedIndex=moved.clips.indexOfFirst { it.id==preserved.id }
            assertTrue("有効なlinked main visualを保持",moved.isMainTrackVisual("linked-main"))
            assertEquals("linked visualへ接する新境界をCutへ正規化",FilmTransition.Cut,moved.clips[transitionedIndex].transition)
            assertEquals("linked visual境界の重なりを0へ",0L,moved.overlapAfter(transitionedIndex))
            assertFalse("linked visual境界は編集対象にしない",moved.canEditTransitionAfter(transitionedIndex))
            val linkedIndex=moved.clips.indexOfFirst { it.id==linked.id }
            assertEquals("linked clip自身の移動後境界もCutへ正規化",FilmTransition.Cut,moved.clips[linkedIndex].transition)
            assertEquals("linked clip自身の境界も重なりなし",0L,moved.overlapAfter(linkedIndex))
            assertEquals("離れた有効接続は保持",FilmTransition.FadeBlack,moved.clips[preservedIndex].transition)
            assertEquals("離れた有効接続の重なりも保持",350L,moved.overlapAfter(preservedIndex))

            val legacyOrder=original.copy(clips=listOf(first,transitioned,linked,between,preserved,last))
            assertEquals("旧Projectのlinked境界は読み込み後も実効overlapなし",0L,legacyOrder.overlapAfter(1))
            assertTrue("旧Projectのlinked境界はSheetでCutへ戻せる",legacyOrder.canEditTransitionAfter(1))

            val entry=store.saveFilm(legacyOrder)
            saved=entry
            val restored=store.load(entry.id).film!!
            assertEquals("Project再読込では旧接続値を保ちつつ",FilmTransition.Dissolve,restored.clips[1].transition)
            assertEquals("再読込後もlinked境界の重なりなし",0L,restored.overlapAfter(1))
            assertTrue("再読込した旧接続もCutへ戻せる",restored.canEditTransitionAfter(1))
        } finally {
            source.delete()
            saved?.let { File(context.filesDir,"fast-edit-projects/${it.id}").deleteRecursively() }
        }
    }

    @Test fun shortExistingTransitionCanBeClearedFromTheSheet() {
        val (source,video)=FilmEditFixture.video(context)
        var scenario:ActivityScenario<MainActivity>?=null
        val active=FilmProject(listOf(
            FilmClip(video.copy(durationMillis=67L),transition=FilmTransition.Dissolve,transitionMillis=300L),
            FilmClip(video.copy(name="クリップ2",durationMillis=3000L))
        ))
        val latest=AtomicReference(active)
        try {
            scenario=ActivityScenario.launch(Intent(context,MainActivity::class.java))
            scenario!!.onActivity { activity -> activity.setContent {
                EssentialTheme(darkTheme=true) {
                    FilmProjectWorkspace(video,{},active) { latest.set(it) }
                }
            } }
            compose.waitUntil(15000) { compose.onAllNodesWithTag("film-project-time").fetchSemanticsNodes().isNotEmpty() }

            compose.onNodeWithContentDescription("接続").performScrollTo().performClick()
            compose.onNodeWithTag("film-transition-apply").assertIsNotEnabled()
            compose.onNodeWithTag("film-transition-Cut").performScrollTo().performClick()
            compose.onNodeWithTag("film-transition-apply").assertIsEnabled().performClick()
            compose.waitUntil(8000) { latest.get().clips.first().transition==FilmTransition.Cut }
            assertEquals("短尺の既存遷移をCutへ戻す",FilmTransition.Cut,latest.get().clips.first().transition)
            assertEquals("Cut後は境界重なりなし",0L,latest.get().overlapAfter(0))
        } finally {
            scenario?.close()
            source.delete()
        }
    }

    @Test fun legacyLinkedTransitionCanBeClearedFromTheSheet() {
        val (source,video)=FilmEditFixture.video(context)
        var scenario:ActivityScenario<MainActivity>?=null
        val outgoing=FilmClip(video,transition=FilmTransition.Dissolve,transitionMillis=500L)
        val linked=FilmClip(video.copy(name="linked"),mainVisualLayerId="legacy-main")
        val visual=FilmVisualLayer(video,id="legacy-main",linkedMainClipId=linked.id,mainTrackContent=true,scale=1f)
        val active=FilmProject(listOf(outgoing,linked),visuals=listOf(visual))
        val latest=AtomicReference(active)
        try {
            scenario=ActivityScenario.launch(Intent(context,MainActivity::class.java))
            scenario!!.onActivity { activity -> activity.setContent {
                EssentialTheme(darkTheme=true) {
                    FilmProjectWorkspace(video,{},active) { latest.set(it) }
                }
            } }
            compose.waitUntil(15000) { compose.onAllNodesWithTag("film-project-time").fetchSemanticsNodes().isNotEmpty() }

            compose.onNodeWithContentDescription("接続").performScrollTo().performClick()
            compose.onNodeWithTag("film-transition-apply").assertIsNotEnabled()
            compose.onNodeWithTag("film-transition-Cut").performScrollTo().performClick()
            compose.onNodeWithTag("film-transition-apply").assertIsEnabled().performClick()
            compose.waitUntil(8000) { latest.get().clips.first().transition==FilmTransition.Cut }
            assertEquals("旧Projectのlinked境界をSheetからCutへ戻す",FilmTransition.Cut,latest.get().clips.first().transition)
            assertEquals("Cut後もlinked境界の重なりなし",0L,latest.get().overlapAfter(0))
        } finally {
            scenario?.close()
            source.delete()
        }
    }

    @Test fun transitionSheetCancelUndoRedoAndProjectRoundTripStayConnected()=runBlocking<Unit> {
        val (source,video)=FilmEditFixture.video(context)
        val first=FilmClip(video)
        val second=FilmClip(video.copy(name="クリップ2"))
        val initial=FilmProject(listOf(first,second),selectedId=first.id)
        val latest=AtomicReference(initial)
        var scenario:ActivityScenario<MainActivity>?=null
        val saved=mutableListOf<EditorProjectEntry>()
        val store=EditorProjectStore(context)
        try {
            scenario=ActivityScenario.launch(Intent(context,MainActivity::class.java))
            scenario!!.onActivity { activity -> activity.setContent {
                EssentialTheme(darkTheme=true) {
                    FilmProjectWorkspace(video,{},initial) { latest.set(it) }
                }
            } }
            compose.waitUntil(15000) { compose.onAllNodesWithTag("film-project-time").fetchSemanticsNodes().isNotEmpty() }

            compose.onNodeWithContentDescription("接続").performScrollTo().performClick()
            compose.onNodeWithTag("film-transition-Dissolve").performScrollTo().performClick()
            compose.onNodeWithTag("film-transition-duration")
                .performSemanticsAction(SemanticsActions.SetProgress) { it(1100f) }
            compose.onNodeWithTag("editor-cancel").performClick()
            compose.waitUntil(8000) { compose.onAllNodesWithTag("film-transition-apply").fetchSemanticsNodes().isEmpty() }
            assertEquals("キャンセルでは遷移の種類・長さ・タイムラインを変えない",initial,latest.get())

            val cases=listOf(
                FilmTransition.Dissolve to 600L,
                FilmTransition.FadeBlack to 700L,
                FilmTransition.SlideLeft to 800L
            )
            for((type,length) in cases) {
                val before=latest.get()
                compose.onNodeWithContentDescription("接続").performScrollTo().performClick()
                if(before.clips.first { it.id==first.id }.transition==FilmTransition.Cut)
                    compose.onNodeWithTag("film-transition-Cut").assertIsSelected()
                compose.onNodeWithTag("film-transition-${type.name}").performScrollTo().performClick()
                compose.onNodeWithTag("film-transition-duration")
                    .performSemanticsAction(SemanticsActions.SetProgress) { it(length.toFloat()) }
                compose.onNodeWithTag("film-transition-apply").assertIsDisplayed().assertIsEnabled().performClick()

                compose.waitUntil(8000) {
                    latest.get().clips.first { it.id==first.id }.transition==type &&
                        latest.get().clips.first { it.id==first.id }.transitionMillis==length
                }
                val applied=latest.get()
                assertEquals("適用した遷移種類",type,applied.clips.first { it.id==first.id }.transition)
                assertEquals("適用した遷移長",length,applied.clips.first { it.id==first.id }.transitionMillis)
                assertEquals("適用後のシーケンス長",6000L-length,applied.durationMillis)
                assertEquals("適用後の次クリップ位置",3000L-length,applied.offsetOf(second.id))

                compose.onNodeWithContentDescription("元に戻す").assertIsEnabled().performClick()
                compose.waitUntil(8000) { latest.get()==before }
                assertEquals("Undoで直前の遷移・長さ・位置を復元",before,latest.get())
                compose.onNodeWithContentDescription("やり直す").assertIsEnabled().performClick()
                compose.waitUntil(8000) { latest.get()==applied }
                assertEquals("Redoで遷移・長さ・位置を復元",applied,latest.get())

                val entry=store.saveFilm(applied)
                saved+=entry
                val restored=store.load(entry.id).film!!
                assertEquals("Project再読込後の遷移種類",type,restored.clips.first { it.id==first.id }.transition)
                assertEquals("Project再読込後の遷移長",length,restored.clips.first { it.id==first.id }.transitionMillis)
                assertEquals("Project再読込後のシーケンス長",applied.durationMillis,restored.durationMillis)
                assertEquals("Project再読込後の次クリップ位置",applied.offsetOf(second.id),restored.offsetOf(second.id))
                assertEquals("次クリップ自体の接続はCut",FilmTransition.Cut,restored.clips.first { it.id==second.id }.transition)
            }
        } finally {
            scenario?.close()
            saved.forEach { File(context.filesDir,"fast-edit-projects/${it.id}").deleteRecursively() }
            source.delete()
        }
    }
}
