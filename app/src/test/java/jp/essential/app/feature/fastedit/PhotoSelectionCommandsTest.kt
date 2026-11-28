package jp.essential.app.feature.fastedit

import org.junit.Assert.*
import org.junit.Test

class PhotoSelectionCommandsTest {
    @Test fun topLevelUnlinkedLayerMaskLoadsAsSelectionAndPreservesCommittedRegions() {
        val layer=PhotoAdjustmentLayer(id="adjustment")
        val key="adjustment:${layer.id}"
        val mask=PhotoLayerMask(PhotoRegion(.2f,.1f,.8f,.9f),feather=.04f,density=.8f,
            components=listOf(PhotoMaskComponent(PhotoLayerMask(PhotoRegion(.4f,.3f,.9f,.7f)),PhotoMaskOperation.Subtract)))
        val original=PhotoDocument(adjustmentLayers=listOf(layer),layerOrder=listOf(key),layerMasks=mapOf(key to mask),
            selection=PhotoRegion(0f,0f,.5f,1f),subject=PhotoAdjustments(exposure=.5f),removeBackground=true)

        assertTrue(original.canLoadLayerMaskAsSelection(key))
        val loaded=original.loadLayerMaskAsSelection(key)!!
        assertNull(loaded.selection)
        assertEquals(mask,loaded.selectionMask)
        assertTrue(loaded.cutoutCaptured)
        assertEquals(PhotoLayerMask(PhotoRegion(0f,0f,.5f,1f)),loaded.cutoutMask)
        assertTrue(loaded.regionalCaptured)
        assertEquals(PhotoRegion(0f,0f,.5f,1f),loaded.regionalRectangle)
        for(x in 0..10)for(y in 0..10)
            assertEquals(mask.coverage(x/10f,y/10f),loaded.selectionMask!!.coverage(x/10f,y/10f),0f)
    }

    @Test fun linkedProjectiveGroupMaskFreezesAtCurrentPoseAndPreservesCoverage() {
        val aspect=1.6f
        val group=PhotoLayerGroup(id="group",transform=PhotoStrokeTransform(PhotoRegion(.1f,.1f,.9f,.9f),
            PhotoLayerPose(.64f,.46f,.82f,23f,PhotoWarp(listOf(PhotoPoint(.08f,.02f),PhotoPoint(1.02f,.12f),
                PhotoPoint(.91f,.98f),PhotoPoint(-.04f,.88f)),aspect))))
        val key="group:${group.id}"
        val origin=PhotoMaskTransform(.5f,.5f,1f,0f)
        val mask=PhotoLayerMask(PhotoRegion(.18f,.16f,.83f,.86f),feather=.045f,density=.78f,
            polygon=listOf(PhotoPoint(.2f,.2f),PhotoPoint(.8f,.15f),PhotoPoint(.7f,.82f),PhotoPoint(.25f,.76f)))
            .withLink(true,origin,aspect)
        val original=PhotoDocument(groups=listOf(group),layerOrder=listOf(key),layerMasks=mapOf(key to mask),
            selection=PhotoRegion(0f,0f,.5f,1f),subject=PhotoAdjustments(exposure=.5f),removeBackground=true)
        val current=PhotoLayer.Group(group).maskTransform(aspect)!!

        assertTrue(original.canLoadLayerMaskAsSelection(key,aspect))
        val loaded=original.loadLayerMaskAsSelection(key,aspect)!!
        val frozen=loaded.selectionMask!!
        assertFalse(frozen.linked)
        assertEquals(current,frozen.pose)
        val before=PhotoMaskSampler(mask,aspect,current)
        val after=PhotoMaskSampler(frozen,aspect)
        for(y in 0..20)for(x in 0..20)assertEquals(before.coverage(x/20f,y/20f),after.coverage(x/20f,y/20f),.00001f)
        assertTrue(loaded.cutoutCaptured)
        assertTrue(loaded.regionalCaptured)
    }

    @Test fun masksInsideTransformedAncestorsFreezeAtCanvasPoseButSampledMasksStayDisabled() {
        val aspect=1.35f
        val layer=PhotoAdjustmentLayer(id="adjustment")
        val parent=PhotoLayerGroup(id="parent",transform=PhotoStrokeTransform(PhotoRegion(),PhotoLayerPose(.48f,.54f,.86f,17f)))
        val child=PhotoLayerGroup(id="child",transform=PhotoStrokeTransform(PhotoRegion(),PhotoLayerPose(.58f,.44f,1.12f,-9f)))
        val key="adjustment:${layer.id}"
        val mask=PhotoLayerMask(PhotoRegion(.18f,.14f,.82f,.86f),feather=.035f,density=.76f,
            polygon=listOf(PhotoPoint(.19f,.22f),PhotoPoint(.78f,.16f),PhotoPoint(.86f,.62f),PhotoPoint(.51f,.88f),PhotoPoint(.14f,.67f)))
        val nested=PhotoDocument(adjustmentLayers=listOf(layer),groups=listOf(parent,child),
            layerOrder=listOf("group:${parent.id}","group:${child.id}",key),
            parentGroups=mapOf("group:${child.id}" to "group:${parent.id}",key to "group:${child.id}"),layerMasks=mapOf(key to mask),
            selection=PhotoRegion(.04f,.06f,.51f,.72f),subject=PhotoAdjustments(exposure=.4f),removeBackground=true)
        assertTrue(nested.canLoadLayerMaskAsSelection(key,aspect))
        val loaded=nested.loadLayerMaskAsSelection(key,aspect)!!
        val frozen=loaded.selectionMask!!
        val parentPlane=nested.parentPlane(key,aspect)
        val inverse=parentPlane.inverse()
        val before=PhotoMaskSampler(mask,aspect)
        val after=PhotoMaskSampler(frozen,aspect)
        for(y in 0..20)for(x in 0..20) {
            val u=x/20f;val v=y/20f
            val local=inverse.point(PhotoPoint(u,v))
            assertEquals("親階層の射影を含む選択coverage ($x,$y)",before.coverage(local.x,local.y),after.coverage(u,v),.00002f)
        }
        assertTrue(loaded.cutoutCaptured)
        assertTrue(loaded.regionalCaptured)

        val sampledMask=mask.copy(luminance=PhotoMaskLuminance(.2f,.8f),
            colorRange=PhotoMaskColorRange(listOf(0xff9b7d64.toInt()),.18f,.12f))
        val sampled=nested.copy(layerMasks=mapOf(key to sampledMask))
        assertTrue(sampled.canLoadLayerMaskAsSelection(key,aspect))
        val sampledLoaded=sampled.loadLayerMaskAsSelection(key,aspect)!!
        val sampledBefore=PhotoMaskSampler(sampledMask,aspect)
        val sampledAfter=PhotoMaskSampler(sampledLoaded.selectionMask!!,aspect)
        val sampledInverse=PhotoPlane.Identity*parentPlane.inverse()
        for(y in 0..20)for(x in 0..20) {
            val u=x/20f;val v=y/20f
            val local=sampledInverse.point(PhotoPoint(u,v))
            val beforePoint=sampledBefore.point(local.x,local.y)
            val afterPoint=sampledAfter.point(u,v)
            assertEquals("親階層変形後も輝度・色の採取X座標 ($x,$y)",beforePoint.x,afterPoint.x,.00002f)
            assertEquals("親階層変形後も輝度・色の採取Y座標 ($x,$y)",beforePoint.y,afterPoint.y,.00002f)
            assertEquals("親階層変形後のマスク形状coverage ($x,$y)",
                sampledMask.rawCoverage(local.x,local.y,aspect),sampledAfter.rawCoverage(u,v),.00002f)
        }
        assertFalse(nested.canLoadLayerMaskAsSelection(key,Float.NaN))
    }

    @Test fun linkedMaskOnTransformedChildComposesChildAndAncestorPlanes() {
        val aspect=1.4f
        val parent=PhotoLayerGroup(id="parent",transform=PhotoStrokeTransform(PhotoRegion(),PhotoLayerPose(.52f,.47f,.82f,13f)))
        val child=PhotoLayerGroup(id="child",transform=PhotoStrokeTransform(PhotoRegion(.08f,.1f,.92f,.9f),
            PhotoLayerPose(.62f,.43f,.74f,-21f,PhotoWarp(listOf(PhotoPoint(.06f,.02f),PhotoPoint(.98f,.12f),
                PhotoPoint(.88f,.96f),PhotoPoint(.02f,.84f)),aspect))))
        val key="group:${child.id}"
        val current=PhotoLayer.Group(child).maskTransform(aspect)!!
        val mask=PhotoLayerMask(PhotoRegion(.16f,.12f,.87f,.89f),feather=.025f,density=.83f,
            polygon=listOf(PhotoPoint(.21f,.19f),PhotoPoint(.79f,.13f),PhotoPoint(.84f,.68f),PhotoPoint(.43f,.85f)))
            .withLink(true,current,aspect)
        val original=PhotoDocument(groups=listOf(parent,child),layerOrder=listOf("group:${parent.id}",key),
            parentGroups=mapOf(key to "group:${parent.id}"),layerMasks=mapOf(key to mask))

        assertTrue(original.canLoadLayerMaskAsSelection(key,aspect))
        val loaded=original.loadLayerMaskAsSelection(key,aspect)!!
        val frozen=loaded.selectionMask!!
        val parentInverse=original.parentPlane(key,aspect).inverse()
        val before=PhotoMaskSampler(mask,aspect,current)
        val after=PhotoMaskSampler(frozen,aspect)
        for(y in 0..20)for(x in 0..20) {
            val u=x/20f;val v=y/20f
            val local=parentInverse.point(PhotoPoint(u,v))
            assertEquals("子変形と親変形を合成したcoverage ($x,$y)",before.coverage(local.x,local.y),after.coverage(u,v),.00002f)
        }
    }

    @Test fun visibleUnclippedParentGroupsAreReturnedFromChildOutward() {
        val layer=PhotoAdjustmentLayer(id="adjustment")
        val key="adjustment:"+"${layer.id}"
        val outer=PhotoLayerGroup(id="outer",transform=PhotoStrokeTransform(PhotoRegion(),PhotoLayerPose(.52f,.48f,.9f,12f)))
        val inner=PhotoLayerGroup(id="inner",transform=PhotoStrokeTransform(PhotoRegion(),PhotoLayerPose(.47f,.54f,.82f,-8f)))
        val document=PhotoDocument(adjustmentLayers=listOf(layer),groups=listOf(outer,inner),
            layerOrder=listOf("group:"+"${outer.id}","group:"+"${inner.id}",key),
            parentGroups=mapOf("group:"+"${inner.id}" to "group:"+"${outer.id}",key to "group:"+"${inner.id}"))

        assertEquals(listOf(inner,outer),document.visibleUnclippedParentGroups(key))
        assertNull(document.copy(groups=listOf(outer.copy(visible=false),inner)).visibleUnclippedParentGroups(key))
        assertNull(document.copy(groups=listOf(outer.copy(opacity=0f),inner)).visibleUnclippedParentGroups(key))
        assertNull(document.copy(clippedLayers=setOf("group:"+"${inner.id}")).visibleUnclippedParentGroups(key))
    }

    @Test fun inverseComplementsFinalSoftCoverageAndDoubleInverseRestoresOriginal() {
        val shape=PhotoLayerMask(PhotoRegion(.2f,.1f,.8f,.9f),feather=.1f,density=.4f,
            components=listOf(PhotoMaskComponent(PhotoLayerMask(PhotoRegion(.3f,.2f,.9f,.8f)),PhotoMaskOperation.Subtract)))
        val original=PhotoDocument(selectionMask=shape)
        val inverse=original.applyPhotoSelection(PhotoSelectionCommand.Invert)
        for(x in 0..10)for(y in 0..10)assertEquals(1f,shape.coverage(x/10f,y/10f)+inverse.selectionMask!!.coverage(x/10f,y/10f),.00001f)
        assertEquals(original,inverse.applyPhotoSelection(PhotoSelectionCommand.Invert))
    }
    @Test fun commandsDistinguishNoSelectionFullAndEmptyAndPreserveEditingRegions() {
        val original=PhotoDocument(selection=PhotoRegion(0f,0f,.5f,1f),subject=PhotoAdjustments(exposure=.5f),removeBackground=true)
        val cleared=original.applyPhotoSelection(PhotoSelectionCommand.Clear)
        assertNull(cleared.selection);assertNull(cleared.selectionMask)
        assertTrue(cleared.regionalCaptured);assertTrue(cleared.cutoutCaptured)
        assertSame(cleared,cleared.applyPhotoSelection(PhotoSelectionCommand.Invert))
        val full=cleared.applyPhotoSelection(PhotoSelectionCommand.All)
        assertEquals(1f,full.selectionMask!!.coverage(.5f,.5f),0f)
        assertEquals(0f,full.applyPhotoSelection(PhotoSelectionCommand.Invert).selectionMask!!.coverage(.5f,.5f),0f)
        assertEquals(cleared.cutoutMask,full.cutoutMask);assertEquals(cleared.regionalRectangle,full.regionalRectangle)
    }
}
