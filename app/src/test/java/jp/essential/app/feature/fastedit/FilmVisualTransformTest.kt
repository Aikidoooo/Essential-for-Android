package jp.essential.app.feature.fastedit

import org.junit.Assert.*
import org.junit.Test

class FilmVisualTransformTest {
    @Test fun translationPinchAndRotationUseProjectAspectAndActualClampedValues() {
        val pose=FilmVisualPose(x=.4f,y=.5f,scale=.5f,rotation=0f)
        val moved=transformFilmVisual(pose,PhotoPoint(.5f,.5f),PhotoPoint(.6f,.6f),1f,0f,2f)
        assertEquals(.5f,moved.x,.00001f);assertEquals(.6f,moved.y,.00001f)
        val turned=transformFilmVisual(pose,PhotoPoint(.5f,.5f),PhotoPoint(.5f,.5f),1f,90f,2f)
        assertEquals(.5f,turned.x,.00001f);assertEquals(.3f,turned.y,.00001f)
        val minimum=transformFilmVisual(pose,PhotoPoint(.5f,.5f),PhotoPoint(.5f,.5f),.01f,0f,2f)
        assertEquals(.1f,minimum.scale,0f);assertEquals(.48f,minimum.x,.00001f)
        val limited=transformFilmVisual(pose.copy(rotation=355f),PhotoPoint(.5f,.5f),PhotoPoint(.5f,.5f),1f,30f,2f)
        assertEquals(360f,limited.rotation,0f)
    }
    @Test fun cornerKeepsOppositePositionAndReversesWithoutDrift() {
        val pose=FilmVisualPose(scale=.5f,rotation=25f)
        val corners=filmVisualCorners(pose,16f/9,2f);val anchor=corners[0];val corner=corners[2]
        val target=PhotoPoint(anchor.x+(corner.x-anchor.x)*1.2f,anchor.y+(corner.y-anchor.y)*1.2f)
        val enlarged=filmVisualCornerPose(pose,anchor,corner,target,16f/9)
        val restoredAnchor=filmVisualCorners(enlarged,16f/9,2f)[0]
        assertEquals(anchor.x,restoredAnchor.x,.00001f);assertEquals(anchor.y,restoredAnchor.y,.00001f)
        assertEquals(.6f,enlarged.scale,.00001f)
        val original=filmVisualCornerPose(pose,anchor,corner,corner,16f/9)
        assertEquals(pose.x,original.x,.00001f);assertEquals(pose.y,original.y,.00001f);assertEquals(pose.scale,original.scale,.00001f)
    }
    @Test fun cornerAtCanvasLimitsKeepsAnchorAndValidCenter() {
        val pose=FilmVisualPose(x=.1f,y=.1f,scale=.5f)
        val corners=filmVisualCorners(pose,2f,1f)
        val changed=filmVisualCornerPose(pose,corners[0],corners[2],PhotoPoint(-100f,-100f),2f)
        assertTrue(changed.x in 0f..1f && changed.y in 0f..1f && changed.scale in .1f..2f)
        val anchor=filmVisualCorners(changed,2f,1f)[0]
        assertEquals(corners[0].x,anchor.x,.00001f);assertEquals(corners[0].y,anchor.y,.00001f)
    }
}
