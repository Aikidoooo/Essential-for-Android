package jp.essential.app.feature.fastedit

import org.junit.Assert.*
import org.junit.Test

class FilmAutoReframeTest {
    @Test fun sampleTimesAreEvenAndBoundedByVisualKeyframeLimit() {
        assertEquals(listOf(0L,500L,1000L),filmAutoReframeSampleTimes(1000))
        val long=filmAutoReframeSampleTimes(60_000)
        assertEquals(32,long.size)
        assertEquals(0L,long.first());assertEquals(60_000L,long.last())
        assertTrue(long.zipWithNext().all { (left,right)->left<right })
    }
    @Test fun sampleSourceTimesFollowTrimAndSpeedAndStayInsideClip() {
        assertEquals(listOf(1000L,2000L,2999L),filmAutoReframeSourceTimes(listOf(0,500,2000),4000,.25f,.75f,2f))
    }
    @Test fun sourceBoundsFollowMirrorFlipAndClockwiseRotationOrder() {
        val transformed=filmAutoReframeTransformBounds(FilmSubjectBounds(.1f,.2f,.3f,.4f),1,mirror=true,flip=true)
        assertEquals(.2f,transformed.left,.0001f);assertEquals(.7f,transformed.top,.0001f)
        assertEquals(.4f,transformed.right,.0001f);assertEquals(.9f,transformed.bottom,.0001f)
    }
    @Test fun portraitReframeFollowsAnOffCenterSubjectAndFitsIt() {
        val bounds=FilmSubjectBounds(.08f,.18f,.22f,.82f)
        val pose=filmAutoReframePose(bounds,1920,1080,9f/16f)
        assertTrue(pose.scale>3f)
        assertTrue(pose.x>1f)
        val fittedHeight=9f/16f/(1920f/1080f)
        assertEquals(.5f,pose.y+pose.scale*(bounds.centerY-.5f)*fittedHeight,.0001f)
        assertTrue(pose.x in FILM_VISUAL_POSITION_MIN..FILM_VISUAL_POSITION_MAX)
        assertTrue(pose.scale in FILM_VISUAL_SCALE_MIN..FILM_VISUAL_SCALE_MAX)
    }
    @Test fun landscapeReframeTracksSubjectAndRejectsInvalidInput() {
        val pose=filmAutoReframePose(FilmSubjectBounds(.72f,.6f,.9f,.85f),1080,1920,16f/9f)
        assertTrue(pose.y<0f)
        assertThrows(IllegalArgumentException::class.java) { FilmSubjectBounds(.5f,.5f,.5f,.8f) }
        assertThrows(IllegalArgumentException::class.java) { filmAutoReframePose(FilmSubjectBounds(.1f,.1f,.2f,.2f),0,100,1f) }
    }
    @Test fun verySmallOffCenterSubjectStaysWithinVisualPoseLimits() {
        val pose=filmAutoReframePose(FilmSubjectBounds(.001f,.001f,.01f,.01f),1920,1080,9f/16f)
        assertEquals(FILM_VISUAL_SCALE_MAX,pose.scale,0f)
        assertTrue(pose.x in FILM_VISUAL_POSITION_MIN..FILM_VISUAL_POSITION_MAX)
        assertTrue(pose.y in FILM_VISUAL_POSITION_MIN..FILM_VISUAL_POSITION_MAX)
    }
    @Test fun trackingLossHoldsLastValidFrameAndUsesSmoothSegments() {
        val keys=filmAutoReframeKeyframes(listOf(
            FilmSubjectBounds(.1f,.2f,.2f,.8f),null,FilmSubjectBounds(.7f,.2f,.8f,.8f)
        ),1000,1920,1080,9f/16f)
        assertEquals(3,keys.size)
        assertEquals(0L,keys.first().time)
        assertEquals(1000L,keys.last().time)
        assertEquals(keys[0].pose,keys[1].pose)
        assertEquals(FilmKeyframeCurve.Smooth,keys.first().curve)
        assertNotEquals(keys[0].pose,keys[2].pose)
    }
    @Test fun trackingWithoutSubjectFailsInsteadOfClaimingAReframe() {
        assertThrows(IllegalArgumentException::class.java) {
            filmAutoReframeKeyframes(listOf(null,null),1000,1920,1080,9f/16f)
        }
    }
}
