package jp.essential.app.feature.fastedit

import android.net.Uri
import jp.essential.app.feature.files.*
import org.junit.Assert.*
import org.junit.Test

class FilmDetachAudioTest {
    private fun source(duration:Long=4000)=ReferencedFile(Uri.EMPTY,"clip.mp4","video/mp4",ReferencedMediaType.Video,0,duration,30f,320,180)
    @Test fun middleDetachKeepsTrimSpeedVolumeOffsetAndActualOverlapFades() {
        val file=source()
        val a=FilmClip(file,transition=FilmTransition.Dissolve,transitionMillis=500)
        val b=FilmClip(file,FastEditSettings(start=.25f,end=.75f,speed=2f,volume=.6f),transition=FilmTransition.SlideLeft,transitionMillis=800)
        val c=FilmClip(file)
        val project=FilmProject(listOf(a,b,c),selectedId=b.id)
        val detached=project.extractSelectedAudio();val track=detached.audio.single()
        assertEquals(3500L,track.offsetMillis);assertEquals(1000L,track.startMillis);assertEquals(3000L,track.endMillis)
        assertEquals(2f,track.speed,0f);assertEquals(.6f,track.volume,0f)
        assertEquals(500L,track.fadeInMillis);assertEquals(500L,track.fadeOutMillis)
        assertEquals(0f,detached.selected.settings.volume,0f)
        assertEquals(project.durationMillis,detached.durationMillis);assertEquals(project.clips.map { it.id },detached.clips.map { it.id })
        assertEquals(project.clips.filterNot { it.id==b.id },detached.clips.filterNot { it.id==b.id })
        assertEquals(detached,detached.extractSelectedAudio())
    }
    @Test fun cutEndsAndTrackLimitKeepExistingNoOpRules() {
        val file=source();val clip=FilmClip(file);val project=FilmProject(listOf(clip))
        val track=project.extractSelectedAudio().audio.single()
        assertEquals(0L,track.fadeInMillis);assertEquals(0L,track.fadeOutMillis)
        val full=project.copy(audio=List(8) { FilmAudioTrack(file) });assertEquals(full,full.extractSelectedAudio())
        val frozen=project.copy(clips=listOf(clip.copy(freeze=FilmFreeze(100))))
        assertEquals(frozen,frozen.extractSelectedAudio())
        assertEquals(project,project.extractSelectedAudio().copy(audio=emptyList(),clips=listOf(clip)))
    }
}
