package jp.essential.app.feature.fastedit

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class FilmTransitionMotionTest {
    @Test fun everyNonCutTransitionMapsToItsXfadeName() {
        assertEquals("fade",filmXfadeTransition(FilmTransition.Dissolve))
        assertTrue(filmXfadeTransition(FilmTransition.FadeBlack).startsWith("custom:expr="))
        assertEquals("slideleft",filmXfadeTransition(FilmTransition.SlideLeft))
        assertEquals("slideright",filmXfadeTransition(FilmTransition.SlideRight))
        assertEquals("slideup",filmXfadeTransition(FilmTransition.SlideUp))
        assertEquals("slidedown",filmXfadeTransition(FilmTransition.SlideDown))
        assertThrows(IllegalStateException::class.java) { filmXfadeTransition(FilmTransition.Cut) }
        FilmTransition.entries.filter { it != FilmTransition.Cut }.forEach { transition ->
            assertTrue(transition.name, filmXfadeTransition(transition).isNotBlank())
        }
    }

    /** 面は画面外から入り、反対側の画面外へ抜ける。 */
    @Test fun incomingEntersFromTheOppositeEdgeAndOutgoingLeavesTowardIt() {
        assertEquals(1f to 0f,filmTransitionShift(FilmTransition.SlideLeft,true,0f))
        assertEquals(0f to 0f,filmTransitionShift(FilmTransition.SlideLeft,true,1f))
        assertEquals(0f to 0f,filmTransitionShift(FilmTransition.SlideLeft,false,0f))
        assertEquals(-1f to 0f,filmTransitionShift(FilmTransition.SlideLeft,false,1f))

        assertEquals(-1f to 0f,filmTransitionShift(FilmTransition.SlideRight,true,0f))
        assertEquals(0f to 0f,filmTransitionShift(FilmTransition.SlideRight,true,1f))
        assertEquals(1f to 0f,filmTransitionShift(FilmTransition.SlideRight,false,1f))

        assertEquals(0f to 1f,filmTransitionShift(FilmTransition.SlideUp,true,0f))
        assertEquals(0f to -1f,filmTransitionShift(FilmTransition.SlideUp,false,1f))
        assertEquals(0f to -1f,filmTransitionShift(FilmTransition.SlideDown,true,0f))
        assertEquals(0f to 1f,filmTransitionShift(FilmTransition.SlideDown,false,1f))
    }

    @Test fun progressIsClampedAndNonSlidesDoNotMove() {
        assertEquals(-1f to 0f,filmTransitionShift(FilmTransition.SlideLeft,false,4f))
        assertEquals(1f to 0f,filmTransitionShift(FilmTransition.SlideLeft,true,-3f))
        assertEquals(0f to 0f,filmTransitionShift(FilmTransition.Dissolve,true,.5f))
        assertEquals(0f to 0f,filmTransitionShift(FilmTransition.FadeBlack,false,.5f))
        assertEquals(0f to 0f,filmTransitionShift(FilmTransition.Cut,true,.5f))
    }

    @Test fun onlySlidesAreClassifiedAsSlides() {
        assertTrue(filmTransitionSlides(FilmTransition.SlideLeft))
        assertTrue(filmTransitionSlides(FilmTransition.SlideRight))
        assertTrue(filmTransitionSlides(FilmTransition.SlideUp))
        assertTrue(filmTransitionSlides(FilmTransition.SlideDown))
        assertFalse(filmTransitionSlides(FilmTransition.Dissolve))
        assertFalse(filmTransitionSlides(FilmTransition.FadeBlack))
        assertFalse(filmTransitionSlides(FilmTransition.Cut))
    }

    /** 旧Projectの4値は同じ列挙名・順序で読み書きできる。 */
    @Test fun legacyTransitionNamesAndOrderStayStable() {
        assertEquals(listOf("Cut","Dissolve","FadeBlack","SlideLeft"),FilmTransition.entries.take(4).map { it.name })
        assertEquals(
            listOf("Cut","Dissolve","FadeBlack","SlideLeft","SlideRight","SlideUp","SlideDown"),
            FilmTransition.entries.take(7).map { it.name },
        )
        assertEquals(21, FilmTransition.entries.size)
        assertEquals(FilmTransition.SlideDown,FilmTransition.valueOf("SlideDown"))
        assertEquals(FilmTransition.SlideRight,FilmTransition.valueOf("SlideRight"))
        assertEquals(FilmTransition.SlideUp,FilmTransition.valueOf("SlideUp"))
    }

    @Test fun allTwentyOneTransitionsProduceValidTransformsAndLabels() {
        FilmTransition.entries.forEach { transition ->
            assertTrue(filmTransitionLabel(transition).isNotBlank())
            filmTransitionCategory(transition)
            for (incoming in listOf(true, false)) {
                for (p in listOf(-0.2f, 0f, 0.25f, 0.5f, 0.75f, 1f, 1.5f)) {
                    val tf = filmTransitionTransform(transition, incoming, p)
                    assertTrue(tf.alpha in 0f..1f)
                    assertTrue(tf.scale.isFinite() && tf.scale > 0f)
                    assertTrue(tf.rotationDeg.isFinite())
                    assertTrue(tf.flashWhite in 0f..1f)
                    assertTrue(tf.blurAmount in 0f..1f)
                    assertTrue(tf.glitchAmount in 0f..1f)
                    assertTrue(tf.lightLeakAmount in 0f..1f)
                }
            }
        }
        assertEquals(0f, filmTransitionTransform(FilmTransition.WipeLeft, true, 1f).clipLeft, 0.001f)
        assertEquals(1f, filmTransitionTransform(FilmTransition.WipeLeft, true, 0f).clipLeft, 0.001f)
        assertEquals(0f, filmTransitionTransform(FilmTransition.Spin, true, 1f).rotationDeg, 0.001f)
        assertTrue(filmTransitionTransform(FilmTransition.FlashWhite, true, 0.5f).flashWhite > 0.9f)
        assertEquals(8, filmTransitionTransform(FilmTransition.Blinds, true, 0.5f).blindsCount)
    }

    @Test fun blankDimensionsFollowCanvasRatio() {
        assertEquals(1920 to 1080, filmBlankDimensions(FilmCanvasRatio.Landscape))
        assertEquals(1080 to 1080, filmBlankDimensions(FilmCanvasRatio.Square))
        assertEquals(1080 to 1920, filmBlankDimensions(FilmCanvasRatio.Portrait))
        assertEquals(1080 to 1350, filmBlankDimensions(FilmCanvasRatio.Photo))
    }
}
