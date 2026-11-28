package jp.essential.app.feature.fastedit

import org.junit.Assert.*
import org.junit.Test

class FilmTransitionPreviewTest {
    @Test fun dissolveAndSlideKeepBaseOpaqueForBothSelections() {
        for(type in listOf(FilmTransition.Dissolve,FilmTransition.SlideLeft))for(progress in listOf(.1f,.5f,.9f)) {
            val frame=FilmTransitionFrame(0,1,progress,type)
            assertEquals(1f,frame.baseAlpha(false),0f);assertEquals(1f,frame.baseAlpha(true),0f)
        }
        val first=FilmTransitionFrame(0,1,.25f,FilmTransition.FadeBlack)
        assertEquals(.5f,first.baseAlpha(false),0f);assertEquals(0f,first.baseAlpha(true),0f)
        val last=first.copy(progress=.75f)
        assertEquals(0f,last.baseAlpha(false),0f);assertEquals(.5f,last.baseAlpha(true),0f)
    }
    @Test fun trimSpeedAndTimelineOffsetMapToTheSameMaterialClock() {
        val settings=FastEditSettings(start=.25f,end=.75f,speed=2f)
        assertEquals(2000L,filmPreviewSourceMillis(settings,8000,1000,500))
        assertEquals(3000L,filmPreviewSourceMillis(settings,8000,1000,1500))
        assertEquals(6000L,filmPreviewSourceMillis(settings,8000,1000,9000))
        assertEquals(2500L,filmPreviewSourceMillis(settings,8000,1000,1250))
        val fade=FilmSourceFade(2000,6000,2000,2000)
        assertEquals(.5f,fade.gain(filmPreviewSourceMillis(settings,8000,1000,1500).toDouble()),0f)
        assertEquals(.25f,.5f*fade.gain(3000.0),0f)
    }
    @Test fun audioKeysAndSourceFadeMultiplyWithTheTransitionAtMaterialTime() {
        val settings=FastEditSettings(start=.25f,end=.75f,speed=2f,volume=.8f)
        val source=filmPreviewSourceMillis(settings,8000,1000,1500)
        val keys=listOf(FilmAudioKeyframe(2000,.5f),FilmAudioKeyframe(4000,1.5f))
        val fade=FilmSourceFade(2000,6000,2000,2000)
        val frame=FilmTransitionFrame(0,1,.25f,FilmTransition.Dissolve)
        val volume=settings.volume*frame.audioWeight(true)*filmAudioKeyframeGain(keys,source.toDouble())*fade.gain(source.toDouble())
        assertEquals(.1f,volume,.000001f)
        assertEquals(source,filmPreviewSourceMillis(settings.copy(start=.375f,speed=1f),8000,1000,1000))
    }
}
