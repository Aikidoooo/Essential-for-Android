package jp.essential.app.feature.fastedit
import org.junit.Assert.*
import org.junit.Test

class FilmVisualKeyframesTest {
    @Test fun interpolationHoldsEndpointsAndTraversesBothDirections() {
        val first=FilmVisualPose(.2f,.3f,.2f,0f);val last=FilmVisualPose(.8f,.7f,.4f,1f)
        val keys=listOf(FilmVisualKeyframe(100,first),FilmVisualKeyframe(1100,last))
        assertEquals(first,filmVisualPose(keys,-20,FilmVisualPose()))
        assertEquals(last,filmVisualPose(keys,5000,FilmVisualPose()))
        val middle=filmVisualPose(keys,600,FilmVisualPose())
        assertEquals(.5f,middle.x,.00001f);assertEquals(.5f,middle.y,.00001f)
        assertEquals(.3f,middle.scale,.00001f);assertEquals(.5f,middle.opacity,.00001f)
        for(time in 100..1100 step 100)assertEquals(filmVisualPose(keys,time.toLong(),first),filmVisualPose(keys,time.toLong(),last))
        assertTrue(filmVisualExpression(keys,0,.5f,"t").contains("if(lt(t,"))
        assertEquals("0.50000000",filmVisualExpression(emptyList(),0,.5f,"t"))
    }
    @Test fun poseAndTimeRejectInvalidInputs() {
        assertThrows(IllegalArgumentException::class.java) { FilmVisualPose(scale=0f) }
        assertThrows(IllegalArgumentException::class.java) { FilmVisualPose(x=Float.NaN) }
        assertThrows(IllegalArgumentException::class.java) { FilmVisualKeyframe(-1,FilmVisualPose()) }
        assertThrows(IllegalArgumentException::class.java) { FilmVisualPose(rotation=Float.NaN) }
        assertThrows(IllegalArgumentException::class.java) { FilmVisualPose(rotation=361f) }
    }
    @Test fun rotationUsesSignedDegreesAndSharedCurvesWithoutShortestPathWrapping() {
        for(curve in FilmKeyframeCurve.entries) {
            val keys=listOf(FilmVisualKeyframe(0,FilmVisualPose(rotation=-360f),curve),FilmVisualKeyframe(1000,FilmVisualPose(rotation=360f)))
            assertEquals(-360f,filmVisualPose(keys,-1,FilmVisualPose()).rotation,0f)
            assertEquals((-360+720*curve.weight(.25)).toFloat(),filmVisualPose(keys,250,FilmVisualPose()).rotation,.0001f)
            assertEquals(360f,filmVisualPose(keys,1000,FilmVisualPose()).rotation,0f)
            assertEquals(360f,filmVisualPose(keys,1500,FilmVisualPose()).rotation,0f)
            assertEquals(360f,keys.last().pose.value(4),0f)
        }
    }
}
