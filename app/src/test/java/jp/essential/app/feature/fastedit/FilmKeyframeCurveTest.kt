package jp.essential.app.feature.fastedit

import org.junit.Assert.*
import org.junit.Test

class FilmKeyframeCurveTest {
    @Test fun fiveCurvesHaveDistinctQuarterPositionsAndMonotoneEndpoints() {
        val expected=mapOf(FilmKeyframeCurve.Linear to .25,FilmKeyframeCurve.Smooth to .15625,FilmKeyframeCurve.EaseIn to .0625,FilmKeyframeCurve.EaseOut to .4375,FilmKeyframeCurve.Hold to 0.0)
        expected.forEach { (curve,value) ->
            assertEquals(value,curve.weight(.25),.000001)
            assertEquals(0.0,curve.weight(-.2),0.0);assertEquals(1.0,curve.weight(1.2),0.0)
            var previous=0.0
            for(index in 0..100) { val next=curve.weight(index/100.0);assertTrue(next in 0.0..1.0 && next>=previous);previous=next }
        }
    }
    @Test fun audioAndVisualUseSameCurvesIncludingHoldAtExactRightKey() {
        for(curve in FilmKeyframeCurve.entries) {
            val visual=listOf(FilmVisualKeyframe(0,FilmVisualPose(x=.2f),curve),FilmVisualKeyframe(1000,FilmVisualPose(x=.8f)))
            val audio=listOf(FilmAudioKeyframe(0,.2f,curve),FilmAudioKeyframe(1000,.8f))
            for(time in 0..1100 step 25)assertEquals(filmAudioKeyframeGain(audio,time.toDouble()),filmVisualPose(visual,time.toLong(),FilmVisualPose()).x,.000001f)
            assertEquals(.8f,filmVisualPose(visual,1000,FilmVisualPose()).x,0f)
        }
    }
}
