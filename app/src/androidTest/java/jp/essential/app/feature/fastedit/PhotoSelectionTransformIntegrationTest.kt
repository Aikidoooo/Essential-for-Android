package jp.essential.app.feature.fastedit

import android.content.Context
import android.content.Intent
import androidx.activity.compose.setContent
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.*
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.geometry.Offset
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

class PhotoSelectionTransformIntegrationTest {
    @get:Rule val compose = createEmptyComposeRule()
    private val context = ApplicationProvider.getApplicationContext<Context>()

    @Test fun selectionTransformAppliesToBoundaryAndSurvivesUndoRedoAndProjectRoundTrip() = runBlocking<Unit> {
        val (input, reference) = PhotoEditFixture.file(context)
        val originalBytes = input.readBytes()
        val initial = PhotoDocument(selection = PhotoRegion(.2f, .25f, .55f, .75f))
        val engine = PhotoEditEngine(context)
        val source = engine.load(reference)
        val before = engine.render(source, initial)
        var latest = initial
        val scenario = ActivityScenario.launch<MainActivity>(Intent(context, MainActivity::class.java))
        try {
            scenario.onActivity { activity -> activity.setContent {
                EssentialTheme(darkTheme = true) {
                    PhotoEditWorkspace(reference, {}, {}, initialDocument = initial, onDocumentChanged = { latest = it })
                }
            } }
            compose.waitUntil(15000) {
                compose.onAllNodesWithTag("photo-canvas").fetchSemanticsNodes().singleOrNull()
                    ?.config?.getOrNull(androidx.compose.ui.semantics.SemanticsProperties.StateDescription) == "表示中"
            }
            compose.onNodeWithContentDescription("領域を選択").performScrollTo().performClick()
            compose.onNodeWithTag("photo-selection-shape").performClick()
            compose.onNodeWithTag("photo-selection-transform-open").performScrollTo().assertIsEnabled().performClick()
            compose.waitUntil(15000) {
                compose.onAllNodesWithTag("photo-selection-transform-preview").fetchSemanticsNodes().isNotEmpty() &&
                    compose.onAllNodesWithTag("photo-selection-transform-loading").fetchSemanticsNodes().isEmpty()
            }

            val preview = compose.onNodeWithTag("photo-selection-transform-preview")
            preview.performTouchInput {
                down(Offset(width * .5f, height * .5f))
                moveBy(Offset(width * .07f, height * .05f), 160)
                up()
            }
            fun sliderValue(tag: String) = compose.onNodeWithTag(tag).fetchSemanticsNode().config[
                SemanticsProperties.ProgressBarRangeInfo
            ].current
            assertTrue("一指ドラッグが位置へ追従", sliderValue("photo-selection-transform-x") > 0f)
            assertTrue("一指ドラッグが縦位置へ追従", sliderValue("photo-selection-transform-y") > 0f)

            preview.performTouchInput {
                down(0, Offset(width * .4f, height * .5f))
                down(1, Offset(width * .6f, height * .5f))
                moveTo(0, Offset(width * .32f, height * .44f), 160)
                moveTo(1, Offset(width * .68f, height * .56f), 160)
                up(0)
                up(1)
            }
            assertTrue("二指ピンチが横倍率へ追従", sliderValue("photo-selection-transform-scale-x") > 1f)
            assertTrue("二指ピンチが縦倍率へ追従", sliderValue("photo-selection-transform-scale-y") > 1f)
            assertNotEquals("二指回転が値へ追従", 0f, sliderValue("photo-selection-transform-rotation"), .1f)
            val transform = PhotoSelectionTransform(
                sliderValue("photo-selection-transform-x"),
                sliderValue("photo-selection-transform-y"),
                sliderValue("photo-selection-transform-scale-x"),
                sliderValue("photo-selection-transform-scale-y"),
                sliderValue("photo-selection-transform-rotation")
            )
            compose.onNodeWithTag("photo-selection-transform-apply").performScrollTo().performClick()
            compose.onNodeWithTag("photo-selection-apply").performClick()
            compose.waitUntil(15000) { compose.runOnIdle { latest.selectionMask?.pose?.plane != null } }

            val applied = latest
            assertNull("変形結果は選択境界へ保存", applied.selection)
            val resultMask = requireNotNull(applied.selectionMask)
            val aspect = source.width.toFloat() / source.height
            val originalMask = PhotoLayerMask(initial.selection!!)
            val point = PhotoPoint(.34f, .48f)
            val moved = transform.plane(aspect).point(point)
            assertEquals("変形後のcoverage", PhotoMaskSampler(originalMask, aspect).coverage(point.x, point.y),
                PhotoMaskSampler(resultMask, aspect).coverage(moved.x, moved.y), .0001f)
            val after = engine.render(source, applied)
            try { assertTrue("選択だけの変形は元画像の確定画素を変えない", before.sameAs(after)) } finally { after.recycle() }

            compose.onNodeWithContentDescription("元に戻す").assertIsEnabled().performClick()
            compose.runOnIdle { assertEquals("Undoは1回で変形前へ戻る", initial, latest) }
            compose.onNodeWithContentDescription("やり直す").assertIsEnabled().performClick()
            compose.runOnIdle { assertEquals("Redoは変形後の選択へ戻る", applied, latest) }

            val store = EditorProjectStore(context)
            val entry = store.savePhoto(reference, latest, null)
            try {
                val restored = store.load(entry.id).photo ?: error("保存した選択を復元できません")
                assertEquals("変形の保存／再読込", latest, restored)
                val restoredRender = engine.render(source, restored)
                try { assertTrue("再読込後の画像画素", before.sameAs(restoredRender)) } finally { restoredRender.recycle() }
                val png = engine.export(reference, restored, null, false)
                try {
                    val decoded = android.graphics.BitmapFactory.decodeFile(png.absolutePath)
                    try { assertTrue("PNG画素", before.sameAs(decoded)) } finally { decoded.recycle() }
                } finally { png.delete() }
            } finally { File(context.filesDir, "fast-edit-projects/${entry.id}").deleteRecursively() }
            assertArrayEquals("元画像bytes", originalBytes, input.readBytes())
        } finally {
            before.recycle(); source.recycle(); engine.releaseLayerCache(); scenario.close(); input.delete()
        }
    }

    @Test fun selectionCornersReshapeProjectivelyAndSurviveUndoRedoProjectAndPng() = runBlocking<Unit> {
        val (input, reference) = PhotoEditFixture.file(context)
        val originalBytes = input.readBytes()
        val initial = PhotoDocument(selection = PhotoRegion(.2f, .25f, .55f, .75f))
        val engine = PhotoEditEngine(context)
        val source = engine.load(reference)
        val before = engine.render(source, initial)
        var latest = initial
        val scenario = ActivityScenario.launch<MainActivity>(Intent(context, MainActivity::class.java))
        try {
            scenario.onActivity { activity -> activity.setContent {
                EssentialTheme(darkTheme = true) {
                    PhotoEditWorkspace(reference, {}, {}, initialDocument = initial, onDocumentChanged = { latest = it })
                }
            } }
            compose.waitUntil(15000) {
                compose.onAllNodesWithTag("photo-canvas").fetchSemanticsNodes().singleOrNull()
                    ?.config?.getOrNull(SemanticsProperties.StateDescription) == "表示中"
            }
            compose.onNodeWithContentDescription("領域を選択").performScrollTo().performClick()
            compose.onNodeWithTag("photo-selection-shape").performClick()
            compose.onNodeWithTag("photo-selection-reshape-open").performScrollTo().assertIsEnabled().performClick()
            compose.waitUntil(15000) {
                compose.onAllNodesWithTag("photo-selection-reshape-preview").fetchSemanticsNodes().isNotEmpty() &&
                    compose.onAllNodesWithTag("photo-selection-reshape-loading").fetchSemanticsNodes().isEmpty()
            }

            compose.onNodeWithTag("photo-selection-reshape-preview").performTouchInput {
                down(Offset(width * .55f, height * .25f))
                moveBy(Offset(width * .09f, -height * .07f), 180)
                up()
            }
            compose.onNodeWithTag("photo-selection-reshape-apply").performClick()
            compose.onNodeWithTag("photo-selection-apply").performClick()
            compose.waitUntil(15000) { compose.runOnIdle { latest.selectionMask?.pose?.plane != null } }

            val applied = latest
            val resultMask = requireNotNull(applied.selectionMask)
            val aspect = source.width.toFloat() / source.height
            val originalMask = PhotoLayerMask(initial.selection!!)
            val transform = resultMask.pose!!.matrix(aspect) * resultMask.origin!!.matrix(aspect).inverse()
            assertTrue("一隅のドラッグで射影成分が生じる", kotlin.math.abs(transform.values[6]) + kotlin.math.abs(transform.values[7]) > 1e-4)
            val point = PhotoPoint(.4f, .5f)
            val moved = transform.point(point)
            assertEquals("変形後のcoverage", PhotoMaskSampler(originalMask, aspect).coverage(point.x, point.y),
                PhotoMaskSampler(resultMask, aspect).coverage(moved.x, moved.y), .003f)
            val after = engine.render(source, applied)
            try { assertTrue("選択の四隅変形は画像画素を変更しない", before.sameAs(after)) } finally { after.recycle() }

            compose.onNodeWithContentDescription("元に戻す").assertIsEnabled().performClick()
            compose.runOnIdle { assertEquals("Undoは変形前へ戻る", initial, latest) }
            compose.onNodeWithContentDescription("やり直す").assertIsEnabled().performClick()
            compose.runOnIdle { assertEquals("Redoは射影変形を復元", applied, latest) }

            val store = EditorProjectStore(context)
            val entry = store.savePhoto(reference, latest, null)
            try {
                val restored = store.load(entry.id).photo ?: error("保存した選択を復元できません")
                assertEquals("射影選択の保存／再読込", latest, restored)
                val png = engine.export(reference, restored, null, false)
                try {
                    val decoded = android.graphics.BitmapFactory.decodeFile(png.absolutePath)
                    try { assertTrue("再読込後のPNG全画素", before.sameAs(decoded)) } finally { decoded.recycle() }
                } finally { png.delete() }
            } finally { File(context.filesDir, "fast-edit-projects/${entry.id}").deleteRecursively() }
            assertArrayEquals("元素材bytes", originalBytes, input.readBytes())
        } finally {
            before.recycle(); source.recycle(); engine.releaseLayerCache(); scenario.close(); input.delete()
        }
    }
}
