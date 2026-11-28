package jp.essential.app.feature.fastedit

import org.junit.Assert.*
import org.junit.Test

class PhotoGroupsTest {
    private val first=PhotoText("一",id="one")
    private val second=PhotoText("二",id="two")
    private val third=PhotoText("三",id="three")
    private fun initial()=PhotoDocument(texts=listOf(first,second,third))
    @Test fun groupingNonAdjacentSiblingsPreservesInnerOrderAtFrontmostSelectedPosition() {
        val document=initial().groupLayers(setOf("text:one","text:three"))
        val key="group:${document.groups.single().id}"
        assertEquals(listOf("text:two",key),document.childrenOf(null).map { it.key })
        assertEquals(listOf("text:one","text:three"),document.childrenOf(key).map { it.key })
        assertEquals(listOf(key,"text:three","text:one","text:two"),document.layerRows(emptySet()).map { it.key })
        assertEquals(listOf(key,"text:two"),document.layerRows(setOf(key)).map { it.key })
        assertEquals(initial().texts,document.texts)
    }
    @Test fun moveReparentAndNestedGroupsRejectCyclesWithoutLosingIdentity() {
        var document=initial().groupLayers(setOf("text:one","text:two"))
        val key="group:${document.groups.single().id}"
        document=document.moveLayer("text:one",1)
        assertEquals(listOf("text:two","text:one"),document.childrenOf(key).map { it.key })
        document=document.moveLayerToGroup("text:three",key)
        assertEquals(3,document.childrenOf(key).size)
        assertEquals(document,document.moveLayerToGroup(key,key))
        document=document.groupLayers(setOf("text:one","text:three"))
        val nested="group:${document.groups.last().id}"
        assertFalse(document.canMoveLayerToGroup(key,nested))
        assertEquals(2,document.layerDepth("text:one"))
        assertEquals(setOf("text:one","text:two","text:three",nested),document.descendantKeys(key))
    }
    @Test fun reparentingTransformedGroupPreservesItsComposedChildPlaneAndStoredData() {
        val aspect=1.6f
        fun transform(points:List<PhotoPoint>)=PhotoStrokeTransform(PhotoRegion(),PhotoLayerPose(.5f,.5f,1f,0f,PhotoWarp(points,1f)))
        val sourceParent=PhotoLayerGroup(id="source",transform=transform(listOf(PhotoPoint(.05f,.05f),PhotoPoint(.72f,.12f),PhotoPoint(.68f,.78f),PhotoPoint(.08f,.72f))))
        val targetParent=PhotoLayerGroup(id="target",transform=transform(listOf(PhotoPoint(.16f,.08f),PhotoPoint(.86f,.18f),PhotoPoint(.74f,.92f),PhotoPoint(.1f,.84f))))
        val movedGroup=PhotoLayerGroup(id="moved",transform=transform(listOf(PhotoPoint(.12f,.18f),PhotoPoint(.82f,.12f),PhotoPoint(.78f,.82f),PhotoPoint(.14f,.86f))))
        val child=PhotoStroke(listOf(PhotoPoint(.25f,.3f),PhotoPoint(.72f,.64f)),.06f,0xffe040fb.toInt(),id="child")
        val groupMask=PhotoLayerMask(PhotoRegion(.12f,.14f,.88f,.86f),feather=.025f)
        val childMask=PhotoLayerMask(linked=true,origin=PhotoMaskTransform(.5f,.5f,1f,0f),pose=PhotoMaskTransform(.5f,.5f,1f,0f))
        val movedKey="group:moved";val childKey="stroke:child"
        val document=PhotoDocument(strokes=listOf(child),groups=listOf(sourceParent,targetParent,movedGroup),
            parentGroups=mapOf(movedKey to "group:source",childKey to movedKey),layerMasks=mapOf(movedKey to groupMask,childKey to childMask),
            clippedLayers=setOf(childKey),layerOrder=listOf(childKey,movedKey,"group:source","group:target"))
        val before=document.parentPlane(childKey,aspect)
        assertTrue(document.canMoveLayerToGroup(movedKey,"group:target",aspect))
        val moved=document.moveLayerToGroup(movedKey,"group:target",aspect)
        val after=moved.parentPlane(childKey,aspect)
        for(point in listOf(PhotoPoint(0f,0f),PhotoPoint(1f,0f),PhotoPoint(1f,1f),PhotoPoint(0f,1f),PhotoPoint(.37f,.62f))) {
            val expected=before.point(point);val actual=after.point(point)
            assertEquals(expected.x,actual.x,1e-5f);assertEquals(expected.y,actual.y,1e-5f)
        }
        assertEquals("group:target",moved.parentGroups[movedKey])
        assertEquals(movedGroup.id,moved.groups.first { it.id=="moved" }.id)
        assertEquals(child, moved.strokes.single())
        assertEquals(groupMask.region,moved.layerMasks[movedKey]!!.region);assertEquals(childMask,moved.layerMasks[childKey])
        assertTrue(moved.clippedLayers.contains(childKey))
        val oldParentPlane=document.parentPlane(movedKey,aspect)
        val newParentPlane=moved.parentPlane(movedKey,aspect)
        val actualGroupMask=moved.layerMasks.getValue(movedKey)
        for(local in listOf(PhotoPoint(.5f,.5f),PhotoPoint(.15f,.5f),PhotoPoint(.9f,.5f),PhotoPoint(.25f,.23f),PhotoPoint(.7f,.8f))) {
            val world=oldParentPlane.point(local)
            val beforeLocal=oldParentPlane.inverse().point(world)
            val afterLocal=newParentPlane.inverse().point(world)
            val expected=PhotoMaskSampler(groupMask,aspect).coverage(beforeLocal.x,beforeLocal.y)
            val actual=PhotoMaskSampler(actualGroupMask,aspect).coverage(afterLocal.x,afterLocal.y)
            assertEquals(expected,actual,1e-5f)
        }
        val rooted=moved.moveLayerToGroup(movedKey,null,aspect)
        val rootPlane=rooted.parentPlane(childKey,aspect)
        for(point in listOf(PhotoPoint(0f,0f),PhotoPoint(1f,0f),PhotoPoint(1f,1f),PhotoPoint(0f,1f),PhotoPoint(.37f,.62f))) {
            val expected=before.point(point);val actual=rootPlane.point(point)
            assertEquals(expected.x,actual.x,1e-5f);assertEquals(expected.y,actual.y,1e-5f)
        }
        assertNull(rooted.parentGroups["group:moved"])
    }
    @Test fun duplicateDeepTreeRemapsParentMasksAndClippingWithIndependentIds() {
        var document=initial().groupLayers(setOf("text:one","text:two"))
        val key="group:${document.groups.single().id}"
        document=document.copy(layerMasks=mapOf(key to PhotoLayerMask(),"text:one" to PhotoLayerMask(inverted=true))).clipLayer("text:two",true)
        val duplicate=document.duplicateLayer(PhotoLayer.Group(document.groups.single()))
        val copied="group:${duplicate.groups.last().id}"
        assertEquals(2,duplicate.childrenOf(copied).size)
        assertEquals(document.layerMasks[key],duplicate.layerMasks[copied])
        val copiedChildren=duplicate.childrenOf(copied)
        assertTrue(copiedChildren.none { it.key in document.layers().map { value -> value.key } })
        assertEquals(document.layerMasks["text:one"],duplicate.layerMasks[copiedChildren.first().key])
        assertTrue(duplicate.isLayerClipped(copiedChildren.last().key))
        val leafDuplicate=duplicate.duplicateLayer(copiedChildren.first())
        assertEquals(3,leafDuplicate.childrenOf(copied).size)
    }
    @Test fun ungroupPromotesChildrenButDeleteRemovesSubtreeOnly() {
        val document=initial().groupLayers(setOf("text:one","text:two"))
        val group=PhotoLayer.Group(document.groups.single())
        val ungrouped=document.ungroupLayer(group.key)
        assertEquals(initial().texts,ungrouped.texts);assertTrue(ungrouped.groups.isEmpty());assertTrue(ungrouped.parentGroups.isEmpty())
        assertEquals(listOf("text:one","text:two","text:three"),ungrouped.childrenOf(null).map { it.key })
        val deleted=document.removeLayer(group)
        assertEquals(listOf(third),deleted.texts);assertTrue(deleted.groups.isEmpty());assertTrue(deleted.parentGroups.isEmpty())
    }
    @Test fun ungroupRejectsNonNeutralGroupStateEvenWithoutTransform() {
        val initial=initial().groupLayers(setOf("text:one","text:two"))
        val key="group:${initial.groups.single().id}"
        val group=initial.groups.single()
        val cases=listOf(
            initial.copy(groups=listOf(group.copy(visible=false))),
            initial.copy(groups=listOf(group.copy(opacity=.5f))),
            initial.copy(groups=listOf(group.copy(blend=PhotoBlendMode.Screen))),
            initial.copy(groups=listOf(group.copy(passThrough=false))),
            initial.copy(layerMasks=initial.layerMasks+(key to PhotoLayerMask(enabled=false))),
            initial.copy(clippedLayers=setOf(key))
        )
        cases.forEachIndexed { index,document ->
            assertFalse("合成状態 $index を失う解除を許可しない",document.canUngroupLayer(key))
            assertEquals("合成状態 $index の解除操作は無変更",document,document.ungroupLayer(key))
        }
        assertTrue("通常の通過グループは従来どおり解除できる",initial.canUngroupLayer(key))
    }
    @Test fun ungroupingTransformedNeutralGroupPreservesNestedGroupPlanesAndMaskCoverage() {
        val aspect=1.4f
        val outer=PhotoLayerGroup(id="outer",transform=PhotoStrokeTransform(PhotoRegion(),PhotoLayerPose(.49f,.52f,.78f,-9f)))
        val inner=PhotoLayerGroup(id="inner",transform=PhotoStrokeTransform(PhotoRegion(),PhotoLayerPose(.53f,.47f,.9f,6f)))
        val stroke=PhotoStroke(listOf(PhotoPoint(.22f,.3f),PhotoPoint(.71f,.66f)),.06f,0xff44cc88.toInt(),id="content")
        val outerKey="group:outer";val innerKey="group:inner";val strokeKey="stroke:content"
        val mask=PhotoLayerMask(PhotoRegion(.12f,.14f,.88f,.86f),feather=.02f)
        val document=PhotoDocument(strokes=listOf(stroke),groups=listOf(outer,inner),
            parentGroups=mapOf(innerKey to outerKey,strokeKey to innerKey),layerMasks=mapOf(innerKey to mask),
            layerOrder=listOf(strokeKey,innerKey,outerKey))
        val beforePlane=document.parentPlane(strokeKey,aspect)
        val beforeMaskPlane=document.parentPlane(innerKey,aspect)
        assertTrue(document.canUngroupLayer(outerKey,aspect))
        val flattened=document.ungroupLayer(outerKey,aspect)
        val afterPlane=flattened.parentPlane(strokeKey,aspect)
        val afterMaskPlane=flattened.parentPlane(innerKey,aspect)
        for(point in listOf(PhotoPoint(0f,0f),PhotoPoint(1f,0f),PhotoPoint(1f,1f),PhotoPoint(0f,1f),PhotoPoint(.37f,.62f))) {
            val expected=beforePlane.point(point);val actual=afterPlane.point(point)
            assertEquals(expected.x,actual.x,1e-5f);assertEquals(expected.y,actual.y,1e-5f)
        }
        assertTrue(flattened.groups.none { it.id==outer.id })
        assertEquals(inner.id,flattened.groups.single().id)
        assertNull(flattened.parentGroups[innerKey]);assertEquals(innerKey,flattened.parentGroups[strokeKey])
        assertEquals(stroke,flattened.strokes.single())
        val nextMask=flattened.layerMasks.getValue(innerKey)
        assertEquals(mask.region,nextMask.region);assertEquals(mask.feather,nextMask.feather,0f)
        for(local in listOf(PhotoPoint(.5f,.5f),PhotoPoint(.15f,.5f),PhotoPoint(.9f,.5f),PhotoPoint(.25f,.23f),PhotoPoint(.7f,.8f))) {
            val world=beforeMaskPlane.point(local)
            val beforeLocal=beforeMaskPlane.inverse().point(world);val afterLocal=afterMaskPlane.inverse().point(world)
            val expected=PhotoMaskSampler(mask,aspect).coverage(beforeLocal.x,beforeLocal.y)
            val actual=PhotoMaskSampler(nextMask,aspect).coverage(afterLocal.x,afterLocal.y)
            assertEquals(expected,actual,1e-5f)
        }
    }
    @Test fun ungroupingTransformedGroupComposesPlainPaintStrokeTransform() {
        val aspect=1.5f
        val outer=PhotoLayerGroup(id="outer-direct",transform=PhotoStrokeTransform(PhotoRegion(),PhotoLayerPose(.49f,.52f,.78f,-9f)))
        val stroke=PhotoStroke(listOf(PhotoPoint(.19f,.28f),PhotoPoint(.72f,.63f)),.045f,0xff55aaff.toInt(),id="stroke-direct")
        val outerKey="group:${outer.id}";val strokeKey="stroke:${stroke.id}"
        val document=PhotoDocument(strokes=listOf(stroke),groups=listOf(outer),parentGroups=mapOf(strokeKey to outerKey),
            layerOrder=listOf(strokeKey,outerKey))
        val groupPlane=requireNotNull(outer.transform).plane(aspect)
        val strokeBounds=PhotoStrokeGeometry(stroke,aspect).bounds
        val beforeStroke=groupPlane*(stroke.transform?.plane(aspect) ?: PhotoPlane.Identity)
        assertTrue(document.canUngroupLayer(outerKey,aspect))
        val flattened=document.ungroupLayer(outerKey,aspect)
        val nextStroke=flattened.strokes.single()
        assertEquals(stroke.points,nextStroke.points)
        assertEquals(stroke.id,nextStroke.id)
        assertNotNull(nextStroke.transform)
        val afterStroke=requireNotNull(nextStroke.transform).plane(aspect)
        for(point in listOf(PhotoPoint(strokeBounds.left,strokeBounds.top),PhotoPoint(strokeBounds.right,strokeBounds.top),
            PhotoPoint(strokeBounds.right,strokeBounds.bottom),PhotoPoint(strokeBounds.left,strokeBounds.bottom),PhotoPoint(.41f,.57f))) {
            val expected=beforeStroke.point(point);val actual=afterStroke.point(point)
            assertEquals(expected.x,actual.x,1e-5f);assertEquals(expected.y,actual.y,1e-5f)
        }
        assertNull(flattened.parentGroups[strokeKey])
        assertTrue(document.copy(layerMasks=mapOf(strokeKey to PhotoLayerMask())).canUngroupLayer(outerKey,aspect))
        assertFalse(document.updateLayer(PhotoLayer.Stroke(stroke.copy(blend=PhotoBlendMode.Screen))).canUngroupLayer(outerKey,aspect))
        assertFalse(document.copy(clippedLayers=setOf(strokeKey)).canUngroupLayer(outerKey,aspect))
        val textDocument=PhotoDocument(texts=listOf(first.copy(blend=PhotoBlendMode.Screen)),groups=listOf(outer),
            parentGroups=mapOf("text:one" to outerKey))
        assertFalse(textDocument.canUngroupLayer(outerKey,aspect))
    }
    @Test fun ungroupingTransformedImageAndStrokeReparentsLinkedAndIndependentMasks() {
        val aspect=1.5f
        val outer=PhotoLayerGroup(id="outer-masked",transform=PhotoStrokeTransform(PhotoRegion(),PhotoLayerPose(.49f,.52f,.78f,-9f)))
        val stroke=PhotoStroke(listOf(PhotoPoint(.19f,.28f),PhotoPoint(.72f,.63f)),.045f,0xff55aaff.toInt(),id="masked-stroke")
        val strokeKey="stroke:${stroke.id}";val outerKey="group:${outer.id}"
        val groupPlane=requireNotNull(outer.transform).plane(aspect)
        val origin=PhotoMaskTransform(.54f,.51f,1.2f,8f)
        val pose=PhotoMaskTransform(.48f,.49f,.9f,-5f)
        val base=PhotoLayerMask(PhotoRegion(.1f,.1f,.9f,.9f),feather=.03f,origin=origin,pose=pose)
        val masks=listOf(
            base,
            base.copy(shape=PhotoMaskShape.Ellipse),
            base.copy(polygon=listOf(PhotoPoint(.2f,.2f),PhotoPoint(.82f,.27f),PhotoPoint(.73f,.82f),PhotoPoint(.29f,.74f))),
            base.copy(brushes=listOf(PhotoMaskBrushStroke(listOf(PhotoPoint(.2f,.22f),PhotoPoint(.8f,.78f)),.18f,hardness=.65f,erase=false)),density=.82f),
            base.copy(components=listOf(PhotoMaskComponent(PhotoLayerMask(PhotoRegion(.2f,.15f,.85f,.8f),shape=PhotoMaskShape.Ellipse),PhotoMaskOperation.Intersect)))
        )
        val samples=listOf(PhotoPoint(.5f,.5f),PhotoPoint(.15f,.5f),PhotoPoint(.9f,.5f),PhotoPoint(.25f,.23f),
            PhotoPoint(.7f,.8f),PhotoPoint(.2f,.22f),PhotoPoint(.8f,.78f))
        for((index,independentMask) in masks.withIndex()) {
            val document=PhotoDocument(strokes=listOf(stroke),groups=listOf(outer),
                parentGroups=mapOf(strokeKey to outerKey),layerMasks=mapOf(strokeKey to independentMask),
                layerOrder=listOf(strokeKey,outerKey))
            val beforeStrokeMask=PhotoMaskSampler(independentMask,aspect,PhotoLayer.Stroke(stroke).maskTransform(aspect))
            assertTrue("マスク形式 $index を安全に解除できる",document.canUngroupLayer(outerKey,aspect))
            val flattened=document.ungroupLayer(outerKey,aspect)
            val nextStroke=flattened.strokes.single()
            val nextStrokeMask=flattened.layerMasks.getValue(strokeKey)
            assertNotEquals(independentMask,nextStrokeMask)
            assertEquals(independentMask.copy(origin=nextStrokeMask.origin),nextStrokeMask)
            val afterStrokeMask=PhotoMaskSampler(nextStrokeMask,aspect,PhotoLayer.Stroke(nextStroke).maskTransform(aspect))
            val beforeValues=samples.map { beforeStrokeMask.coverage(it.x,it.y) }
            assertTrue("マスク形式 $index の内部が試験点に含まれる",beforeValues.any { it>.05f })
            assertTrue("マスク形式 $index の外部が試験点に含まれる",beforeValues.any { it<.95f })
            for(local in samples) {
                val world=groupPlane.point(local)
                assertEquals("マスク形式 $index の被覆",beforeStrokeMask.coverage(local.x,local.y),afterStrokeMask.coverage(world.x,world.y),1e-5f)
            }
            assertNull(flattened.parentGroups[strokeKey])
            assertEquals(stroke.points,nextStroke.points);assertEquals(stroke.id,nextStroke.id)
            assertFalse(document.copy(clippedLayers=setOf(strokeKey)).canUngroupLayer(outerKey,aspect))
        }
        val linkedStrokeMask=PhotoLayerMask(PhotoRegion(.12f,.14f,.88f,.86f),feather=.02f,linked=true,
            origin=PhotoMaskTransform(0f,0f,1f,0f),pose=PhotoMaskTransform(0f,0f,1f,0f))
        val linkedDocument=PhotoDocument(strokes=listOf(stroke),groups=listOf(outer),parentGroups=mapOf(strokeKey to outerKey),
            layerMasks=mapOf(strokeKey to linkedStrokeMask),layerOrder=listOf(strokeKey,outerKey))
        val linkedFlattened=linkedDocument.ungroupLayer(outerKey,aspect)
        assertEquals(linkedStrokeMask,linkedFlattened.layerMasks[strokeKey])
        val beforeLinked=PhotoMaskSampler(linkedStrokeMask,aspect,PhotoLayer.Stroke(stroke).maskTransform(aspect))
        val afterLinked=PhotoMaskSampler(linkedFlattened.layerMasks.getValue(strokeKey),aspect,PhotoLayer.Stroke(linkedFlattened.strokes.single()).maskTransform(aspect))
        for(local in samples) {
            val world=groupPlane.point(local)
            assertEquals(beforeLinked.coverage(local.x,local.y),afterLinked.coverage(world.x,world.y),1e-5f)
        }
    }
    @Test fun invalidParentsCyclesAndDepthAreRejected() {
        val a=PhotoLayerGroup(id="a");val b=PhotoLayerGroup(id="b")
        assertThrows(IllegalArgumentException::class.java) { PhotoDocument(groups=listOf(a,b),parentGroups=mapOf("group:a" to "group:b","group:b" to "group:a")) }
        assertThrows(IllegalArgumentException::class.java) { PhotoDocument(texts=listOf(first),groups=listOf(a),parentGroups=mapOf("text:one" to "group:missing")) }
        val groups=(0..8).map { PhotoLayerGroup(id="$it") }
        val parents=(1..8).associate { "group:$it" to "group:${it-1}" }+("text:one" to "group:8")
        assertThrows(IllegalArgumentException::class.java) { PhotoDocument(texts=listOf(first),groups=groups,parentGroups=parents) }
    }
    @Test fun passThroughMixUsesPremultipliedAlphaIncludingErasure() {
        assertEquals(0x80ff0000.toInt(),interpolatePhotoGroupPixel(0xffff0000.toInt(),0,.5f))
        assertEquals(0x80ff0000.toInt(),interpolatePhotoGroupPixel(0,0xffff0000.toInt(),.5f))
        assertEquals(0xff800080.toInt(),interpolatePhotoGroupPixel(0xffff0000.toInt(),0xff0000ff.toInt(),.5f))
    }
}
