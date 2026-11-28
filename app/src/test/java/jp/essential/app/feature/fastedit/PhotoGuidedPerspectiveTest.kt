package jp.essential.app.feature.fastedit

import org.junit.Assert.*
import org.junit.Test
import kotlin.math.abs

class PhotoGuidedPerspectiveTest {
    @Test fun supportedGuideCombinationsProduceProjectiveCorrection() {
        val twoHorizontal=listOf(
            PhotoGuidedLine(PhotoPoint(.08f,.28f),PhotoPoint(.92f,.38f),PhotoGuideAxis.Horizontal),
            PhotoGuidedLine(PhotoPoint(.12f,.68f),PhotoPoint(.88f,.76f),PhotoGuideAxis.Horizontal))
        val horizontal=resolvePhotoGuides(twoHorizontal,1.5f)
        assertEquals(PhotoGuidedStatus.Ready,horizontal.status)
        assertStraightened(twoHorizontal,requireNotNull(horizontal.warp),1.5f)

        val oneEach=listOf(
            PhotoGuidedLine(PhotoPoint(.08f,.42f),PhotoPoint(.9f,.5f),PhotoGuideAxis.Horizontal),
            PhotoGuidedLine(PhotoPoint(.72f,.08f),PhotoPoint(.67f,.92f),PhotoGuideAxis.Vertical))
        val mixed=resolvePhotoGuides(oneEach,1f)
        assertEquals(PhotoGuidedStatus.Ready,mixed.status)
        assertStraightened(oneEach,requireNotNull(mixed.warp),1f)
    }

    @Test fun acceptedTwoToFourLinePatternsStayValidAndAlign() {
        val lines=listOf(
            PhotoGuidedLine(PhotoPoint(.08f,.18f),PhotoPoint(.92f,.24f),PhotoGuideAxis.Horizontal),
            PhotoGuidedLine(PhotoPoint(.08f,.78f),PhotoPoint(.92f,.84f),PhotoGuideAxis.Horizontal),
            PhotoGuidedLine(PhotoPoint(.19f,.08f),PhotoPoint(.16f,.92f),PhotoGuideAxis.Vertical),
            PhotoGuidedLine(PhotoPoint(.82f,.08f),PhotoPoint(.79f,.92f),PhotoGuideAxis.Vertical))
        for (selection in listOf(lines.take(2),lines.take(3),listOf(lines[0],lines[2]),lines)) {
            val resolution=resolvePhotoGuides(selection,1.4f)
            assertEquals("${selection.size}本のガイド",PhotoGuidedStatus.Ready,resolution.status)
            assertStraightened(selection,requireNotNull(resolution.warp),1.4f,.025f)
        }
    }

    @Test fun unsupportedCountsAndDegenerateGuidesAreRejected() {
        val horizontal=PhotoGuidedLine(PhotoPoint(.1f,.2f),PhotoPoint(.9f,.3f),PhotoGuideAxis.Horizontal)
        val vertical=PhotoGuidedLine(PhotoPoint(.2f,.1f),PhotoPoint(.3f,.9f),PhotoGuideAxis.Vertical)
        assertEquals(PhotoGuidedStatus.NeedMore,resolvePhotoGuides(listOf(horizontal),1f).status)
        assertEquals(PhotoGuidedStatus.Invalid,resolvePhotoGuides(listOf(horizontal,horizontal.copy(start=PhotoPoint(.1f,.4f),end=PhotoPoint(.9f,.5f)),horizontal.copy(start=PhotoPoint(.1f,.6f),end=PhotoPoint(.9f,.7f)),horizontal.copy(start=PhotoPoint(.1f,.8f),end=PhotoPoint(.9f,.9f))),1f).status)
        assertEquals(PhotoGuidedStatus.Invalid,resolvePhotoGuides(listOf(horizontal,vertical,horizontal.copy(start=PhotoPoint(.1f,.6f),end=PhotoPoint(.9f,.7f)),horizontal.copy(start=PhotoPoint(.1f,.8f),end=PhotoPoint(.9f,.9f))),1f).status)
        assertEquals(PhotoGuidedStatus.Invalid,resolvePhotoGuides(listOf(horizontal,PhotoGuidedLine(PhotoPoint(.5f,.5f),PhotoPoint(.501f,.501f),PhotoGuideAxis.Horizontal)),1f).status)
        assertThrows(IllegalArgumentException::class.java) { resolvePhotoGuides(listOf(horizontal,vertical),Float.NaN) }
    }

    @Test fun forwardAndInverseGeometryAgreeWithGuidedWarp() {
        val lines=listOf(
            PhotoGuidedLine(PhotoPoint(.08f,.3f),PhotoPoint(.92f,.4f),PhotoGuideAxis.Horizontal),
            PhotoGuidedLine(PhotoPoint(.1f,.68f),PhotoPoint(.9f,.76f),PhotoGuideAxis.Horizontal))
        val warp=requireNotNull(resolvePhotoGuides(lines,1.3f).warp)
        for(rotation in 0..3)for(mirror in listOf(false,true))for(flip in listOf(false,true)) {
            val document=PhotoDocument(crop=PhotoRegion(.08f,.1f,.92f,.9f),rotation=rotation,mirror=mirror,flip=flip,straighten=7f,guidedLines=lines,guidedWarp=warp)
            val source=PhotoPoint(.48f,.53f)
            val displayed=photoDisplayPoint(source,document,1.3f)
            val restored=photoSourcePoint(displayed,document,1.3f,clamp=false)
            assertEquals(source.x,restored.x,.0001f)
            assertEquals(source.y,restored.y,.0001f)
        }
    }

    @Test fun constrainCropKeepsTheOutputInsideTheWarpAndPreservesInputMapping() {
        val warp=PhotoWarp(listOf(PhotoPoint(.18f,.12f),PhotoPoint(1.08f,.2f),PhotoPoint(.88f,.91f),PhotoPoint(.08f,.78f)),1.4f)
        val aspect=1.4f
        val constrained=requireNotNull(constrainedPhotoWarp(warp,aspect))
        val inverse=constrained.unitPlane().inverse()
        PhotoWarp.UnitCorners.forEach { output ->
            val source=inverse.point(output)
            assertTrue("x=${source.x}",source.x in -.002f..1.002f)
            assertTrue("y=${source.y}",source.y in -.002f..1.002f)
        }
        assertNotEquals(warp.corners,constrained.corners)

        val lines=listOf(
            PhotoGuidedLine(PhotoPoint(.08f,.3f),PhotoPoint(.92f,.4f),PhotoGuideAxis.Horizontal),
            PhotoGuidedLine(PhotoPoint(.1f,.68f),PhotoPoint(.9f,.76f),PhotoGuideAxis.Horizontal))
        val document=PhotoDocument(crop=PhotoRegion(.08f,.1f,.92f,.9f),rotation=1,mirror=true,straighten=7f,
            guidedLines=lines,guidedWarp=warp,constrainCrop=true)
        for(point in listOf(PhotoPoint(.2f,.2f),PhotoPoint(.48f,.53f),PhotoPoint(.8f,.75f))) {
            val displayed=photoDisplayPoint(point,document,aspect)
            val restored=photoSourcePoint(displayed,document,aspect,clamp=false)
            assertEquals(point.x,restored.x,.0002f)
            assertEquals(point.y,restored.y,.0002f)
        }
    }

    @Test fun constrainCropDoesNotZoomWhenTheWarpAlreadyCoversTheCanvas() {
        val identity=PhotoWarp(PhotoWarp.UnitCorners,1.5f)
        assertEquals(identity,constrainedPhotoWarp(identity,1.5f))
    }

    private fun assertStraightened(lines:List<PhotoGuidedLine>,warp:PhotoWarp,aspect:Float,tolerance:Float=.001f) {
        val plane=warp.unitPlane()
        lines.forEach { line ->
            val start=plane.point(line.start)
            val end=plane.point(line.end)
            val difference=if(line.axis==PhotoGuideAxis.Horizontal)abs(start.y-end.y) else abs(start.x-end.x)
            assertTrue("$line の軸方向誤差 $difference",difference<tolerance)
        }
        assertTrue(aspect>0f)
    }
}
