package jp.essential.app.feature.fastedit

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import androidx.activity.compose.setContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import androidx.test.platform.app.InstrumentationRegistry
import jp.essential.app.MainActivity
import jp.essential.app.ui.theme.EssentialTheme
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import java.io.File
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.sin

class PhotoGroupTransformUiIntegrationTest {
    @get:Rule val compose=createEmptyComposeRule()
    private val context=ApplicationProvider.getApplicationContext<Context>()
    private fun ready()=compose.waitUntil(15000) {
        compose.onAllNodesWithTag("photo-transform-canvas").fetchSemanticsNodes().any {
            it.config[SemanticsProperties.StateDescription]=="表示中"
        }
    }
    private fun workspaceReady()=compose.waitUntil(15000) {
        compose.onAllNodesWithTag("photo-canvas").fetchSemanticsNodes().any {
            it.config[SemanticsProperties.StateDescription]=="表示中"
        }
    }

    @Test fun groupTransformCancelsAppliesUndoesAndSurvivesSaveAndPng()=runBlocking<Unit> {
        val (base,reference)=PhotoEditFixture.file(context)
        val sourceBytes=base.readBytes()
        val source=BitmapFactory.decodeFile(base.absolutePath)
        val group=PhotoLayerGroup(name="変形対象")
        val stroke=PhotoStroke(listOf(PhotoPoint(.25f,.46f),PhotoPoint(.62f,.54f)),.07f,Color.RED)
        val key="group:${group.id}"
        val initial=PhotoDocument(strokes=listOf(stroke),groups=listOf(group),
            parentGroups=mapOf("stroke:${stroke.id}" to key),layerOrder=listOf("stroke:${stroke.id}",key))
        var latest=initial
        val scenario=ActivityScenario.launch<MainActivity>(Intent(context,MainActivity::class.java))
        var saved:EditorProjectEntry?=null
        try {
            scenario.onActivity { activity -> activity.setContent {
                EssentialTheme(darkTheme=true) {
                    PhotoEditWorkspace(reference,{}, {},initialDocument=initial,onDocumentChanged={latest=it})
                }
            } }
            compose.waitUntil(15000) {
                compose.onAllNodesWithTag("photo-canvas").fetchSemanticsNodes().any {
                    it.config[SemanticsProperties.StateDescription]=="表示中"
                }
            }
            fun openGroup() {
                compose.onNodeWithContentDescription("レイヤー").performScrollTo().performClick()
                compose.onNodeWithTag("photo-layer-list").performScrollToNode(hasTestTag("photo-group-layer-${group.id}"))
                compose.onNodeWithTag("photo-group-layer-${group.id}").performClick()
                compose.onNodeWithTag("photo-layer-transform").performScrollTo().performClick()
                ready()
            }
            fun drag() {
                compose.onNodeWithTag("photo-transform-canvas").performTouchInput {
                    down(center)
                    moveBy(Offset(width*.08f,height*.04f),150)
                    up()
                }
                ready()
            }

            openGroup()
            compose.onNodeWithTag("photo-transform-apply").performClick()
            compose.onNodeWithTag("photo-group-ungroup").performScrollTo().assertIsEnabled()
            compose.onNodeWithTag("photo-apply").performClick()
            compose.runOnIdle { assertEquals(initial,latest) }

            openGroup();drag()
            compose.onNodeWithTag("photo-transform-cancel").performClick()
            compose.onNodeWithTag("photo-apply").performClick()
            compose.runOnIdle { assertEquals(initial,latest) }

            openGroup();drag()
            compose.onNodeWithTag("photo-transform-apply").performClick()
            compose.onNodeWithTag("photo-apply").performClick()
            workspaceReady()
            compose.runOnIdle {
                val transformed=latest.groups.single().transform!!
                assertEquals(.08f,transformed.pose.x-(PhotoGroupGeometry.bounds(initial,key,source.width.toFloat()/source.height).let { (it.left+it.right)*.5f }),.004f)
                assertEquals(.04f,transformed.pose.y-(PhotoGroupGeometry.bounds(initial,key,source.width.toFloat()/source.height).let { (it.top+it.bottom)*.5f }),.004f)
                assertEquals(initial.strokes,latest.strokes)
                assertEquals(initial.parentGroups,latest.parentGroups)
            }
            val applied=latest
            compose.onNodeWithContentDescription("元に戻す").performClick()
            workspaceReady()
            compose.runOnIdle { assertEquals(initial,latest) }
            compose.onNodeWithContentDescription("やり直す").performClick()
            workspaceReady()
            compose.runOnIdle { assertEquals(applied,latest) }

            val engine=PhotoEditEngine(context)
            val store=EditorProjectStore(context)
            val before=engine.render(source,initial)
            val output=engine.render(source,latest)
            try {
                assertFalse(before.sameAs(output))
                saved=store.savePhoto(reference,latest,null)
                val restored=store.load(saved!!.id).photo!!
                assertEquals(latest,restored)
                val exported=engine.export(reference,restored,null)
                try {
                    val decoded=BitmapFactory.decodeFile(exported.absolutePath)
                    try { assertTrue(output.sameAs(decoded)) } finally { decoded.recycle() }
                } finally { exported.delete() }
            } finally {
                before.recycle();output.recycle();engine.releaseLayerCache()
            }
            assertArrayEquals(sourceBytes,base.readBytes())
        } finally {
            scenario.close();if(!source.isRecycled)source.recycle();base.delete()
            saved?.let { File(context.filesDir,"fast-edit-projects/${it.id}").deleteRecursively() }
        }
    }

    @Test fun nestedGroupDragUsesTheInverseOfItsParentTransform()=runBlocking<Unit> {
        val (base,reference)=PhotoEditFixture.file(context)
        val sourceBytes=base.readBytes()
        val source=BitmapFactory.decodeFile(base.absolutePath)
        val outer=PhotoLayerGroup(name="親",transform=PhotoGroupTransform(PhotoRegion(),PhotoLayerPose(.5f,.5f,.5f,0f)))
        val inner=PhotoLayerGroup(name="子")
        val stroke=PhotoStroke(listOf(PhotoPoint(.25f,.46f),PhotoPoint(.62f,.54f)),.07f,Color.RED)
        val outerKey="group:${outer.id}"
        val innerKey="group:${inner.id}"
        val strokeKey="stroke:${stroke.id}"
        val initial=PhotoDocument(strokes=listOf(stroke),groups=listOf(inner,outer),
            parentGroups=mapOf(strokeKey to innerKey,innerKey to outerKey),layerOrder=listOf(strokeKey,innerKey,outerKey))
        val aspect=source.width.toFloat()/source.height
        val bounds=PhotoGroupGeometry.bounds(initial,innerKey,aspect)
        val initialPose=PhotoGroupTransform(PhotoRegion(),PhotoLayerPose(0f,0f,1f,0f)).initial(bounds).pose
        var latest=initial
        val scenario=ActivityScenario.launch<MainActivity>(Intent(context,MainActivity::class.java))
        try {
            scenario.onActivity { activity -> activity.setContent {
                EssentialTheme(darkTheme=true) {
                    PhotoEditWorkspace(reference,{}, {},initialDocument=initial,onDocumentChanged={latest=it})
                }
            } }
            workspaceReady()
            compose.onNodeWithContentDescription("レイヤー").performScrollTo().performClick()
            compose.onNodeWithTag("photo-layer-list").performScrollToNode(hasTestTag("photo-group-layer-${inner.id}"))
            compose.onNodeWithTag("photo-group-layer-${inner.id}").performClick()
            compose.onNodeWithTag("photo-layer-transform").performScrollTo().performClick()
            ready()
            compose.onNodeWithTag("photo-transform-canvas").performTouchInput {
                down(center)
                moveBy(Offset(width*.08f,height*.04f),150)
                up()
            }
            ready()
            compose.onNodeWithTag("photo-transform-apply").performClick()
            compose.onNodeWithTag("photo-apply").performClick()
            workspaceReady()
            val transformed=latest.groups.single { it.id==inner.id }.transform!!
            assertEquals(.16f,transformed.pose.x-initialPose.x,.006f)
            assertEquals(.08f,transformed.pose.y-initialPose.y,.006f)
            assertEquals(initial.parentGroups,latest.parentGroups)
            assertEquals(initial.strokes,latest.strokes)

            val engine=PhotoEditEngine(context)
            val before=engine.render(source,initial)
            val after=engine.render(source,latest)
            try {
                assertFalse(before.sameAs(after))
                val store=EditorProjectStore(context)
                val saved=store.savePhoto(reference,latest,null)
                try {
                    val restored=store.load(saved.id).photo!!
                    assertEquals(latest,restored)
                    val exported=engine.export(reference,restored,null)
                    try {
                        val decoded=BitmapFactory.decodeFile(exported.absolutePath)
                        try { assertTrue(after.sameAs(decoded)) } finally { decoded.recycle() }
                    } finally { exported.delete() }
                } finally { File(context.filesDir,"fast-edit-projects/${saved.id}").deleteRecursively() }
            } finally {
                before.recycle();after.recycle();engine.releaseLayerCache()
            }
            assertArrayEquals(sourceBytes,base.readBytes())
        } finally {
            scenario.close();if(!source.isRecycled)source.recycle();base.delete()
        }
    }

    @Test fun movingTransformedGroupBetweenTransformedParentsKeepsTheRenderedImage()=runBlocking<Unit> {
        val (base,reference)=PhotoEditFixture.file(context)
        val sourceBytes=base.readBytes()
        val source=BitmapFactory.decodeFile(base.absolutePath)
        val sourceParent=PhotoLayerGroup(id="source-parent",name="移動元",transform=PhotoGroupTransform(PhotoRegion(),PhotoLayerPose(.5f,.5f,.72f,-11f)))
        val targetParent=PhotoLayerGroup(id="target-parent",name="移動先",transform=PhotoGroupTransform(PhotoRegion(),PhotoLayerPose(.53f,.47f,.81f,13f)))
        val movedGroup=PhotoLayerGroup(id="moving-group",name="変形グループ",transform=PhotoGroupTransform(PhotoRegion(),PhotoLayerPose(.48f,.51f,.76f,7f)))
        val stroke=PhotoStroke(listOf(PhotoPoint(.22f,.34f),PhotoPoint(.73f,.61f)),.065f,Color.MAGENTA,id="moving-stroke")
        val sourceKey="group:${sourceParent.id}"
        val targetKey="group:${targetParent.id}"
        val movingKey="group:${movedGroup.id}"
        val strokeKey="stroke:${stroke.id}"
        val initial=PhotoDocument(strokes=listOf(stroke),groups=listOf(sourceParent,targetParent,movedGroup),
            parentGroups=mapOf(movingKey to sourceKey,strokeKey to movingKey),
            layerMasks=mapOf(movingKey to PhotoLayerMask(PhotoRegion(.12f,.14f,.88f,.86f),feather=.025f),
                strokeKey to PhotoLayerMask(PhotoRegion(.1f,.2f,.94f,.78f),feather=.015f)),
            clippedLayers=setOf(strokeKey),layerOrder=listOf(strokeKey,movingKey,sourceKey,targetKey))
        var latest=initial
        val scenario=ActivityScenario.launch<MainActivity>(Intent(context,MainActivity::class.java))
        var saved:EditorProjectEntry?=null
        val engine=PhotoEditEngine(context)
        try {
            scenario.onActivity { activity -> activity.setContent {
                EssentialTheme(darkTheme=true) {
                    PhotoEditWorkspace(reference,{}, {},initialDocument=initial,onDocumentChanged={latest=it})
                }
            } }
            workspaceReady()
            compose.onNodeWithContentDescription("レイヤー").performScrollTo().performClick()
            compose.onNodeWithTag("photo-layer-list").performScrollToNode(hasTestTag("photo-group-layer-${movedGroup.id}"))
            compose.onNodeWithTag("photo-group-layer-${movedGroup.id}").performClick()
            compose.onNodeWithTag("photo-layer-parent").performScrollTo().performClick()
            compose.onNodeWithTag("photo-parent-${targetParent.id}").performClick()
            compose.onNodeWithTag("photo-apply").performClick()
            workspaceReady()
            val moved=latest
            assertEquals(targetKey,moved.parentGroups[movingKey])
            assertEquals(movedGroup.id,moved.groups.first { it.id==movedGroup.id }.id)
            assertEquals(stroke, moved.strokes.single())
            assertEquals(movingKey,moved.parentGroups[strokeKey])
            val before=engine.render(source,initial)
            val after=engine.render(source,moved)
            try {
                val left=IntArray(before.width*before.height);val right=IntArray(left.size)
                before.getPixels(left,0,before.width,0,0,before.width,before.height)
                after.getPixels(right,0,after.width,0,0,after.width,after.height)
                var difference=0L
                for(index in left.indices)for(shift in intArrayOf(0,8,16,24))
                    difference+=kotlin.math.abs((left[index] ushr shift and 255)-(right[index] ushr shift and 255))
                val mean=difference.toFloat()/(left.size*4f)
                assertTrue("親変更後の描画平均差が大きい: $mean",mean<=2f)
                saved=EditorProjectStore(context).savePhoto(reference,moved,null)
                val restored=EditorProjectStore(context).load(saved!!.id).photo!!
                assertEquals(moved,restored)
                val exported=engine.export(reference,restored,null)
                try {
                    val decoded=BitmapFactory.decodeFile(exported.absolutePath)
                    try { assertTrue(after.sameAs(decoded)) } finally { decoded.recycle() }
                } finally { exported.delete() }
            } finally { before.recycle();after.recycle() }
            compose.onNodeWithContentDescription("元に戻す").performClick()
            workspaceReady()
            compose.runOnIdle { assertEquals(initial,latest) }
            compose.onNodeWithContentDescription("やり直す").performClick()
            workspaceReady()
            compose.runOnIdle { assertEquals(moved,latest) }
            assertArrayEquals(sourceBytes,base.readBytes())
        } finally {
            scenario.close();engine.releaseLayerCache();if(!source.isRecycled)source.recycle();base.delete()
            saved?.let { File(context.filesDir,"fast-edit-projects/${it.id}").deleteRecursively() }
        }
    }

    @Test fun ungroupingTransformedNeutralGroupKeepsTheRenderedImageAndUndo()=runBlocking<Unit> {
        val (base,reference)=PhotoEditFixture.file(context)
        val sourceBytes=base.readBytes()
        val source=BitmapFactory.decodeFile(base.absolutePath)
        val outer=PhotoLayerGroup(id="outer-transform",name="外側",transform=PhotoGroupTransform(PhotoRegion(),PhotoLayerPose(.49f,.52f,.78f,-9f)))
        val inner=PhotoLayerGroup(id="inner-transform",name="内側",transform=PhotoGroupTransform(PhotoRegion(),PhotoLayerPose(.53f,.47f,.9f,6f)))
        val stroke=PhotoStroke(listOf(PhotoPoint(.22f,.3f),PhotoPoint(.71f,.66f)),.06f,Color.GREEN,id="ungroup-content")
        val outerKey="group:${outer.id}"
        val innerKey="group:${inner.id}"
        val strokeKey="stroke:${stroke.id}"
        val mask=PhotoLayerMask(PhotoRegion(.12f,.14f,.88f,.86f),feather=.02f)
        val initial=PhotoDocument(strokes=listOf(stroke),groups=listOf(outer,inner),
            parentGroups=mapOf(innerKey to outerKey,strokeKey to innerKey),layerMasks=mapOf(innerKey to mask),
            layerOrder=listOf(strokeKey,innerKey,outerKey))
        var latest=initial
        val scenario=ActivityScenario.launch<MainActivity>(Intent(context,MainActivity::class.java))
        var saved:EditorProjectEntry?=null
        val engine=PhotoEditEngine(context)
        try {
            scenario.onActivity { activity -> activity.setContent {
                EssentialTheme(darkTheme=true) {
                    PhotoEditWorkspace(reference,{}, {},initialDocument=initial,onDocumentChanged={latest=it})
                }
            } }
            workspaceReady()
            compose.onNodeWithContentDescription("レイヤー").performScrollTo().performClick()
            compose.onNodeWithTag("photo-layer-list").performScrollToNode(hasTestTag("photo-group-layer-${outer.id}"))
            compose.onNodeWithTag("photo-group-layer-${outer.id}").performClick()
            compose.onNodeWithTag("photo-group-ungroup").performScrollTo().assertIsEnabled().performClick()
            compose.onNodeWithTag("photo-apply").performClick()
            workspaceReady()
            val flattened=latest
            assertTrue(flattened.groups.none { it.id==outer.id })
            assertEquals(inner.id,flattened.groups.single().id)
            assertNull(flattened.parentGroups[innerKey])
            assertEquals(innerKey,flattened.parentGroups[strokeKey])
            assertEquals(stroke,flattened.strokes.single())
            assertEquals(mask.region,flattened.layerMasks.getValue(innerKey).region)

            val before=engine.render(source,initial)
            val after=engine.render(source,flattened)
            try {
                val left=IntArray(before.width*before.height);val right=IntArray(left.size)
                before.getPixels(left,0,before.width,0,0,before.width,before.height)
                after.getPixels(right,0,after.width,0,0,after.width,after.height)
                var difference=0L
                for(index in left.indices)for(shift in intArrayOf(0,8,16,24))
                    difference+=kotlin.math.abs((left[index] ushr shift and 255)-(right[index] ushr shift and 255))
                val mean=difference.toFloat()/(left.size*4f)
                assertTrue("解除後の描画平均差が大きい: $mean",mean<=2f)
                saved=EditorProjectStore(context).savePhoto(reference,flattened,null)
                val restored=EditorProjectStore(context).load(saved!!.id).photo!!
                assertEquals(flattened,restored)
                val exported=engine.export(reference,restored,null)
                try {
                    val decoded=BitmapFactory.decodeFile(exported.absolutePath)
                    try { assertTrue(after.sameAs(decoded)) } finally { decoded.recycle() }
                } finally { exported.delete() }
            } finally { before.recycle();after.recycle() }
            compose.onNodeWithContentDescription("元に戻す").performClick()
            workspaceReady()
            compose.runOnIdle { assertEquals(initial,latest) }
            compose.onNodeWithContentDescription("やり直す").performClick()
            workspaceReady()
            compose.runOnIdle { assertEquals(flattened,latest) }
            assertArrayEquals(sourceBytes,base.readBytes())
        } finally {
            scenario.close();engine.releaseLayerCache();if(!source.isRecycled)source.recycle();base.delete()
            saved?.let { File(context.filesDir,"fast-edit-projects/${it.id}").deleteRecursively() }
        }
    }

    @Test fun ungroupingTransformedGroupWithPlainImageAndStrokeKeepsTheRenderedImageAndUndo()=runBlocking<Unit> {
        val (base,reference)=PhotoEditFixture.file(context)
        val sourceBytes=base.readBytes()
        val source=BitmapFactory.decodeFile(base.absolutePath)
        val outer=PhotoLayerGroup(id="outer-image-stroke",name="画像と描画",transform=PhotoGroupTransform(PhotoRegion(),PhotoLayerPose(.49f,.52f,.78f,-9f)))
        val image=PhotoImageLayer(reference,id="ungroup-image",x=.37f,y=.43f,scale=.34f,rotation=13f)
        val independentImage=PhotoImageLayer(reference,id="ungroup-image-independent",x=.68f,y=.58f,scale=.23f,rotation=-11f)
        val stroke=PhotoStroke(listOf(PhotoPoint(.19f,.28f),PhotoPoint(.72f,.63f)),.045f,Color.CYAN,id="ungroup-stroke")
        val linkedStroke=PhotoStroke(listOf(PhotoPoint(.24f,.72f),PhotoPoint(.69f,.75f)),.035f,Color.MAGENTA,id="ungroup-stroke-linked")
        val outerKey="group:${outer.id}"
        val imageKey="image:${image.id}"
        val independentImageKey="image:${independentImage.id}"
        val strokeKey="stroke:${stroke.id}"
        val linkedStrokeKey="stroke:${linkedStroke.id}"
        val imagePose=PhotoMaskTransform(image.x,image.y,image.scale,image.rotation)
        val imageMask=PhotoLayerMask(PhotoRegion(.12f,.14f,.88f,.86f),feather=.02f,linked=true,origin=imagePose,pose=imagePose)
        val independentImageMask=PhotoLayerMask(PhotoRegion(.1f,.12f,.9f,.88f),feather=.04f,
            origin=PhotoMaskTransform(.57f,.52f,1.12f,7f),pose=PhotoMaskTransform(.5f,.5f,1f,0f))
        val strokeMask=PhotoLayerMask(PhotoRegion(.16f,.2f,.82f,.77f),feather=.03f,
            origin=PhotoMaskTransform(.54f,.51f,1.2f,8f),pose=PhotoMaskTransform(.48f,.49f,.9f,-5f))
        val linkedStrokeMask=PhotoLayerMask(PhotoRegion(.12f,.14f,.88f,.86f),feather=.02f,linked=true,
            origin=PhotoMaskTransform(0f,0f,1f,0f),pose=PhotoMaskTransform(0f,0f,1f,0f))
        val initial=PhotoDocument(imageLayers=listOf(image,independentImage),strokes=listOf(stroke,linkedStroke),groups=listOf(outer),
            parentGroups=mapOf(imageKey to outerKey,independentImageKey to outerKey,strokeKey to outerKey,linkedStrokeKey to outerKey),
            layerMasks=mapOf(imageKey to imageMask,independentImageKey to independentImageMask,strokeKey to strokeMask,linkedStrokeKey to linkedStrokeMask),
            layerOrder=listOf(imageKey,independentImageKey,strokeKey,linkedStrokeKey,outerKey))
        var latest=initial
        val scenario=ActivityScenario.launch<MainActivity>(Intent(context,MainActivity::class.java))
        var saved:EditorProjectEntry?=null
        val engine=PhotoEditEngine(context)
        try {
            scenario.onActivity { activity -> activity.setContent {
                EssentialTheme(darkTheme=true) {
                    PhotoEditWorkspace(reference,{}, {},initialDocument=initial,onDocumentChanged={latest=it})
                }
            } }
            workspaceReady()
            compose.onNodeWithContentDescription("レイヤー").performScrollTo().performClick()
            compose.onNodeWithTag("photo-layer-list").performScrollToNode(hasTestTag("photo-group-layer-${outer.id}"))
            compose.onNodeWithTag("photo-group-layer-${outer.id}").performClick()
            compose.onNodeWithTag("photo-group-ungroup").performScrollTo().assertIsEnabled().performClick()
            compose.onNodeWithTag("photo-apply").performClick()
            workspaceReady()
            val flattened=latest
            assertTrue(flattened.groups.none { it.id==outer.id })
            assertNull(flattened.parentGroups[imageKey]);assertNull(flattened.parentGroups[independentImageKey])
            assertNull(flattened.parentGroups[strokeKey]);assertNull(flattened.parentGroups[linkedStrokeKey])
            assertEquals(listOf(image.id,independentImage.id),flattened.imageLayers.map { it.id })
            for((beforeImage,afterImage) in listOf(image,independentImage).zip(flattened.imageLayers)) {
                assertEquals(beforeImage.file,afterImage.file)
                assertEquals(beforeImage.opacity,afterImage.opacity,0f)
                assertEquals(beforeImage.visible,afterImage.visible)
                assertEquals(beforeImage.blend,afterImage.blend)
                val imageAspect=beforeImage.file.widthPixels.toFloat()/beforeImage.file.heightPixels
                val expectedCorners=beforeImage.transformPose().corners(source.width.toFloat()/source.height,imageAspect).map {
                    requireNotNull(outer.transform).plane(source.width.toFloat()/source.height).point(it)
                }
                val actualCorners=afterImage.transformPose().corners(source.width.toFloat()/source.height,imageAspect)
                for((expected,actual) in expectedCorners.zip(actualCorners)) {
                    assertEquals(expected.x,actual.x,1e-5f)
                    assertEquals(expected.y,actual.y,1e-5f)
                }
            }
            assertEquals(listOf(stroke.id,linkedStroke.id),flattened.strokes.map { it.id })
            for((beforeStroke,afterStroke) in listOf(stroke,linkedStroke).zip(flattened.strokes)) {
                assertEquals(beforeStroke.points,afterStroke.points)
                assertNotNull(afterStroke.transform)
            }
            assertEquals(imageMask,flattened.layerMasks[imageKey])
            assertNotEquals(independentImageMask,flattened.layerMasks[independentImageKey])
            assertNotEquals(strokeMask,flattened.layerMasks[strokeKey])
            assertEquals(linkedStrokeMask,flattened.layerMasks[linkedStrokeKey])

            val before=engine.render(source,initial)
            val after=engine.render(source,flattened)
            try {
                val left=IntArray(before.width*before.height);val right=IntArray(left.size)
                before.getPixels(left,0,before.width,0,0,before.width,before.height)
                after.getPixels(right,0,after.width,0,0,after.width,after.height)
                var difference=0L
                for(index in left.indices)for(shift in intArrayOf(0,8,16,24))
                    difference+=kotlin.math.abs((left[index] ushr shift and 255)-(right[index] ushr shift and 255))
                val mean=difference.toFloat()/(left.size*4f)
                assertTrue("画像／描画レイヤー解除後の描画平均差が大きい: $mean",mean<=2f)
                saved=EditorProjectStore(context).savePhoto(reference,flattened,null)
                val restored=EditorProjectStore(context).load(saved!!.id).photo!!
                assertEquals(flattened.copy(imageLayers=restored.imageLayers),restored)
                val exported=engine.export(reference,restored,null)
                try {
                    val decoded=BitmapFactory.decodeFile(exported.absolutePath)
                    try { assertTrue(after.sameAs(decoded)) } finally { decoded.recycle() }
                } finally { exported.delete() }
            } finally { before.recycle();after.recycle() }
            compose.onNodeWithContentDescription("元に戻す").performClick()
            workspaceReady()
            compose.runOnIdle { assertEquals(initial,latest) }
            compose.onNodeWithContentDescription("やり直す").performClick()
            workspaceReady()
            compose.runOnIdle { assertEquals(flattened,latest) }
            assertArrayEquals(sourceBytes,base.readBytes())
        } finally {
            scenario.close();engine.releaseLayerCache();if(!source.isRecycled)source.recycle();base.delete()
            saved?.let { File(context.filesDir,"fast-edit-projects/${it.id}").deleteRecursively() }
        }
    }

    @Test fun transformedGroupUngroupsEditableTextAndMaskThroughUiAndPng()=runBlocking<Unit> {
        val (base,reference)=PhotoEditFixture.file(context)
        val sourceBytes=base.readBytes()
        val source=BitmapFactory.decodeFile(base.absolutePath) ?: error("試験画像を読み込めません")
        val aspect=source.width.toFloat()/source.height
        val group=PhotoLayerGroup(id="text-transform-group",name="文字グループ",
            transform=PhotoGroupTransform(PhotoRegion(),PhotoLayerPose(.5f,.5f,1f,0f,
                PhotoWarp(listOf(PhotoPoint(.08f,.04f),PhotoPoint(.93f,.1f),PhotoPoint(.82f,.91f),PhotoPoint(.13f,.84f)),aspect))))
        val ancestor=PhotoLayerGroup(id="text-transform-ancestor",name="親グループ",
            transform=PhotoGroupTransform(PhotoRegion(),PhotoLayerPose(.52f,.49f,.9f,-6f)))
        val baseText=PhotoText("Essential Photo",x=.43f,y=.45f,size=.11f,color=Color.CYAN,id="grouped-editable-text",
            rotation=8f,font="serif",alignment=PhotoTextAlignment.Center,lineSpacing=1.15f)
        val textAspect=PhotoTextGeometry(baseText).aspect
        val text=baseText.copy(warp=PhotoWarp(listOf(PhotoPoint(.04f,.02f),PhotoPoint(.97f,.07f),PhotoPoint(.89f,.94f),PhotoPoint(.12f,.86f)),textAspect))
        val textKey="text:${text.id}";val groupKey="group:${group.id}";val ancestorKey="group:${ancestor.id}"
        val mask=PhotoLayerMask(PhotoRegion(.12f,.14f,.88f,.86f),feather=.035f,
            origin=PhotoMaskTransform(.54f,.51f,1.12f,8f),pose=PhotoMaskTransform(.48f,.49f,.9f,-5f))
        val initial=PhotoDocument(texts=listOf(text),groups=listOf(ancestor,group),parentGroups=mapOf(textKey to groupKey,groupKey to ancestorKey),
            layerMasks=mapOf(textKey to mask),layerOrder=listOf(textKey,groupKey,ancestorKey))
        var latest=initial
        val scenario=ActivityScenario.launch<MainActivity>(Intent(context,MainActivity::class.java))
        val engine=PhotoEditEngine(context)
        var saved:EditorProjectEntry?=null
        try {
            scenario.onActivity { activity -> activity.setContent {
                EssentialTheme(darkTheme=true) {
                    PhotoEditWorkspace(reference,{}, {},initialDocument=initial,onDocumentChanged={latest=it})
                }
            } }
            workspaceReady()
            compose.onNodeWithContentDescription("レイヤー").performScrollTo().performClick()
            compose.onNodeWithTag("photo-layer-list").performScrollToNode(hasTestTag("photo-group-layer-${group.id}"))
            compose.onNodeWithTag("photo-group-layer-${group.id}").performClick()
            compose.onNodeWithTag("photo-group-ungroup").performScrollTo().assertIsEnabled().performClick()
            compose.onNodeWithTag("photo-apply").performClick();workspaceReady()
            val flattened=latest
            assertTrue(flattened.groups.none { it.id==group.id })
            assertEquals(ancestorKey,flattened.parentGroups[textKey])
            val next=flattened.texts.single()
            assertEquals(text.id,next.id);assertEquals(text.text,next.text);assertEquals(text.font,next.font)
            assertEquals(text.color,next.color);assertEquals(text.alignment,next.alignment);assertEquals(text.lineSpacing,next.lineSpacing)
            assertNotNull(next.warp)
            val ancestorPlane=requireNotNull(ancestor.transform).plane(aspect)
            val expectedPlane=ancestorPlane*requireNotNull(group.transform).plane(aspect)*PhotoTextGeometry(text).drawPlane(text,aspect)
            val actualPlane=ancestorPlane*PhotoTextGeometry(next).drawPlane(next,aspect)
            for(point in PhotoWarp.UnitCorners+listOf(PhotoPoint(.23f,.34f),PhotoPoint(.5f,.5f),PhotoPoint(.71f,.66f))) {
                val expected=expectedPlane.point(point);val actual=actualPlane.point(point)
                assertEquals("文字面x",expected.x,actual.x,1e-5f);assertEquals("文字面y",expected.y,actual.y,1e-5f)
            }
            val before=engine.render(source,initial);val after=engine.render(source,flattened)
            try {
                val left=IntArray(before.width*before.height);val right=IntArray(left.size)
                before.getPixels(left,0,before.width,0,0,before.width,before.height)
                after.getPixels(right,0,after.width,0,0,after.width,after.height)
                var difference=0L
                for(index in left.indices)for(shift in intArrayOf(0,8,16,24))
                    difference+=kotlin.math.abs((left[index] ushr shift and 255)-(right[index] ushr shift and 255))
                val mean=difference.toFloat()/(left.size*4f)
                assertTrue("文字解除前後の全画素平均差が大きい: $mean",mean<=2f)
                saved=EditorProjectStore(context).savePhoto(reference,flattened,null)
                val restored=EditorProjectStore(context).load(saved!!.id).photo!!
                assertEquals(flattened,restored)
                val exported=engine.export(reference,restored,null)
                try {
                    val decoded=BitmapFactory.decodeFile(exported.absolutePath) ?: error("解除後のPNGを読めません")
                    try { assertTrue("解除後PNGの全画素",after.sameAs(decoded)) } finally { decoded.recycle() }
                } finally { exported.delete() }
            } finally { before.recycle();after.recycle() }
            compose.onNodeWithContentDescription("レイヤー").performScrollTo().performClick()
            compose.onNodeWithTag("photo-layer-list").performScrollToNode(hasTestTag("photo-text-layer-0"))
            compose.onNodeWithTag("photo-text-layer-0").performClick()
            val editor=compose.onNodeWithTag("photo-layer-text").performScrollTo()
            assertEquals(text.text,editor.fetchSemanticsNode().config[SemanticsProperties.EditableText].text)
            editor.performTextReplacement("Editable text check")
            editor.performTextReplacement(text.text)
            assertEquals(text.text,editor.fetchSemanticsNode().config[SemanticsProperties.EditableText].text)
            compose.onNodeWithTag("photo-apply").performClick();workspaceReady()
            compose.onNodeWithContentDescription("元に戻す").performClick();workspaceReady()
            compose.runOnIdle { assertEquals(initial,latest) }
            compose.onNodeWithContentDescription("やり直す").performClick();workspaceReady()
            compose.runOnIdle { assertEquals(flattened,latest) }
            assertArrayEquals("元画像bytes",sourceBytes,base.readBytes())
        } finally {
            scenario.close();engine.releaseLayerCache();source.recycle();base.delete()
            saved?.let { File(context.filesDir,"fast-edit-projects/${it.id}").deleteRecursively() }
        }
    }

    @Test fun groupTransformSupportsTwoFingerScaleAndRotation() {
        val (base,_)=PhotoEditFixture.file(context)
        val source=BitmapFactory.decodeFile(base.absolutePath)
        val group=PhotoLayerGroup(name="回転")
        val stroke=PhotoStroke(listOf(PhotoPoint(.25f,.46f),PhotoPoint(.62f,.54f)),.07f,Color.RED)
        val key="group:${group.id}"
        val document=PhotoDocument(strokes=listOf(stroke),groups=listOf(group),
            parentGroups=mapOf("stroke:${stroke.id}" to key),layerOrder=listOf("stroke:${stroke.id}",key))
        val aspect=source.width.toFloat()/source.height
        val bounds=PhotoGroupGeometry.bounds(document,key,aspect)
        val initial=PhotoGroupTransform(PhotoRegion(),PhotoLayerPose(0f,0f,1f,0f)).initial(bounds)
        var result:PhotoGroupTransform?=null
        val scenario=ActivityScenario.launch<MainActivity>(Intent(context,MainActivity::class.java))
        try {
            scenario.onActivity { activity -> activity.setContent {
                EssentialTheme(darkTheme=true) {
                    PhotoGroupTransformEditor(source,document,group,null,{}, { result=it })
                }
            } }
            ready()
            compose.onNodeWithTag("photo-transform-canvas").performTouchInput {
                val radius=min(width,height)*.12f
                down(0,center+Offset(-radius,0f));down(1,center+Offset(radius,0f))
                for(index in 1..10) {
                    val angle=Math.toRadians(index*3.0)
                    val distance=radius*(1+index*.05f)
                    val offset=Offset(cos(angle).toFloat()*distance,sin(angle).toFloat()*distance)
                    updatePointerTo(0,center-offset);updatePointerTo(1,center+offset);move(16)
                }
                up(0);up(1)
            }
            ready()
            compose.onNodeWithTag("photo-transform-apply").performClick()
            val applied=result!!
            assertEquals(initial.pose.scale*1.5f,applied.pose.scale,.01f)
            assertEquals(30f,applied.pose.rotation,.8f)
            val updated=document.withGroupTransform(key,applied,aspect)
            assertEquals(document.strokes,updated.strokes)
            assertEquals(document.parentGroups,updated.parentGroups)
        } finally {
            scenario.close();if(!source.isRecycled)source.recycle();base.delete()
        }
    }

    @Test fun groupTransformSupportsDistortPerspectiveAndSkewThroughSaveAndPng()=runBlocking<Unit> {
        val (base,reference)=PhotoEditFixture.file(context)
        val sourceBytes=base.readBytes()
        val source=BitmapFactory.decodeFile(base.absolutePath)
        val engine=PhotoEditEngine(context)
        val store=EditorProjectStore(context)
        try {
            for(mode in listOf(PhotoTransformMode.Distort,PhotoTransformMode.Perspective,PhotoTransformMode.Skew)) {
                val group=PhotoLayerGroup(name="四隅変形")
                val stroke=PhotoStroke(listOf(PhotoPoint(.25f,.42f),PhotoPoint(.68f,.58f)),.06f,Color.RED)
                val key="group:${group.id}"
                val document=PhotoDocument(strokes=listOf(stroke),groups=listOf(group),
                    parentGroups=mapOf("stroke:${stroke.id}" to key),layerOrder=listOf("stroke:${stroke.id}",key))
                val aspect=source.width.toFloat()/source.height
                val bounds=PhotoGroupGeometry.bounds(document,key,aspect)
                val frameAspect=(bounds.right-bounds.left)/(bounds.bottom-bounds.top)
                val initial=PhotoGroupTransform(PhotoRegion(),PhotoLayerPose(0f,0f,1f,0f)).initial(bounds)
                val start=initial.pose.corners(aspect,frameAspect).first()
                val delta=when(mode) {
                    PhotoTransformMode.Distort->PhotoPoint(.04f,.06f)
                    PhotoTransformMode.Perspective->PhotoPoint(.06f,.015f)
                    else->PhotoPoint(.005f,.08f)
                }
                val geometry=PhotoDisplayGeometry(document,aspect,document.parentPlane(key,aspect))
                val screenStart=geometry.display(start)
                val screenEnd=geometry.display(PhotoPoint(start.x+delta.x,start.y+delta.y))
                assertTrue("$mode の開始ハンドルが画面内にある",screenStart.x in 0f..1f && screenStart.y in 0f..1f)
                var result:PhotoGroupTransform?=null
                val scenario=ActivityScenario.launch<MainActivity>(Intent(context,MainActivity::class.java))
                try {
                    scenario.onActivity { activity -> activity.setContent {
                        EssentialTheme(darkTheme=true) {
                            PhotoGroupTransformEditor(source,document,group,null,{}, { result=it })
                        }
                    } }
                    ready()
                    compose.onNodeWithTag("photo-transform-mode-${mode.name}").performScrollTo().performClick().assertIsSelected()
                    compose.onNodeWithTag("photo-transform-canvas").performTouchInput {
                        swipe(Offset(width*screenStart.x,height*screenStart.y),Offset(width*screenEnd.x,height*screenEnd.y),250)
                    }
                    ready()
                    compose.onNodeWithTag("photo-transform-apply").performClick()
                    val applied=requireNotNull(result) { "$mode のグループ変形が適用されない" }
                    val warp=requireNotNull(applied.pose.warp) { "$mode の四隅情報が生成されない" }
                    when(mode) {
                        PhotoTransformMode.Distort -> assertEquals(PhotoWarp.UnitCorners.drop(1),warp.corners.drop(1))
                        PhotoTransformMode.Perspective -> {
                            assertNotEquals(PhotoWarp.UnitCorners[0].x,warp.corners[0].x,1e-4f)
                            assertNotEquals(PhotoWarp.UnitCorners[1].x,warp.corners[1].x,1e-4f)
                            assertEquals(0f,warp.corners[0].y,1e-4f)
                        }
                        PhotoTransformMode.Skew -> {
                            assertNotEquals(PhotoWarp.UnitCorners[0].y,warp.corners[0].y,1e-4f)
                            assertNotEquals(PhotoWarp.UnitCorners[3].y,warp.corners[3].y,1e-4f)
                            assertEquals(PhotoWarp.UnitCorners[0].x,warp.corners[0].x,1e-4f)
                        }
                        PhotoTransformMode.ScaleRotate -> fail("四隅モード以外が選択された")
                    }

                    val updated=document.withGroupTransform(key,applied,aspect)
                    assertEquals(document.parentGroups,updated.parentGroups)
                    val before=engine.render(source,document)
                    val expected=engine.render(source,updated)
                    try {
                        assertFalse("$mode の適用後に合成結果が変わる",before.sameAs(expected))
                        val saved=store.savePhoto(reference,updated,null)
                        try {
                            val restored=store.load(saved.id).photo!!
                            assertEquals(updated,restored)
                            val exported=engine.export(reference,restored,null)
                            try {
                                val decoded=BitmapFactory.decodeFile(exported.absolutePath)
                                try { assertTrue("$mode のPNGが保存後の描画と一致する",expected.sameAs(decoded)) }
                                finally { decoded.recycle() }
                            } finally { exported.delete() }
                        } finally { File(context.filesDir,"fast-edit-projects/${saved.id}").deleteRecursively() }
                    } finally { before.recycle();expected.recycle() }
                } finally { scenario.close() }
            }
            assertArrayEquals(sourceBytes,base.readBytes())
        } finally {
            engine.releaseLayerCache();source.recycle();base.delete()
        }
    }

    @Test fun nonNeutralUntransformedGroupCannotBeUngroupedFromLayerControls() {
        val (base,reference)=PhotoEditFixture.file(context)
        val group=PhotoLayerGroup(id="opacity-guard-group",name="半透明グループ",opacity=.5f)
        val stroke=PhotoStroke(listOf(PhotoPoint(.2f,.3f),PhotoPoint(.7f,.6f)),.05f,Color.RED,id="opacity-guard-stroke")
        val groupKey="group:${group.id}"
        val strokeKey="stroke:${stroke.id}"
        val initial=PhotoDocument(strokes=listOf(stroke),groups=listOf(group),
            parentGroups=mapOf(strokeKey to groupKey),layerOrder=listOf(strokeKey,groupKey))
        var latest=initial
        val scenario=ActivityScenario.launch<MainActivity>(Intent(context,MainActivity::class.java))
        try {
            scenario.onActivity { activity -> activity.setContent {
                EssentialTheme(darkTheme=true) {
                    PhotoEditWorkspace(reference,{}, {},initialDocument=initial,onDocumentChanged={latest=it})
                }
            } }
            workspaceReady()
            compose.onNodeWithContentDescription("レイヤー").performScrollTo().performClick()
            compose.onNodeWithTag("photo-layer-list").performScrollToNode(hasTestTag("photo-group-layer-${group.id}"))
            compose.onNodeWithTag("photo-group-layer-${group.id}").performClick()
            compose.onNodeWithTag("photo-group-ungroup").performScrollTo().assertIsNotEnabled()
            compose.runOnIdle { assertEquals(initial,latest) }
        } finally {
            scenario.close();base.delete()
        }
    }
}
