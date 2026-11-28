package jp.essential.app.feature.fastedit

import android.content.Context
import android.content.Intent
import android.os.SystemClock
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.runtime.*
import androidx.lifecycle.Lifecycle
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import jp.essential.app.feature.files.ReferencedMediaType
import org.junit.Assert.*
import org.junit.Test
import java.util.concurrent.ConcurrentLinkedQueue

/** 独立音声の停止中編集と画面停止を、実際のMediaPlayer状態で確認する。 */
class FilmAudioLifecycleTest {
    private val context=ApplicationProvider.getApplicationContext<Context>()
    private fun awaitCondition(message:String,condition:()->Boolean) {
        val until=SystemClock.uptimeMillis()+10000
        while(!condition()) { check(SystemClock.uptimeMillis()<until) { message };SystemClock.sleep(16) }
    }
    @Test fun pausedSpeedEditsDoNotApplyAutoStartingPlaybackParams() {
        val (input,file)=FilmEditFixture.video(context);val original=input.readBytes()
        val track=mutableStateOf(FilmAudioTrack(file.copy(type=ReferencedMediaType.Audio),volume=0f,speed=.5f))
        val playing=mutableStateOf(false);val position=mutableLongStateOf(0)
        val events=ConcurrentLinkedQueue<FilmPreviewDiagnostic>()
        val scenario=ActivityScenario.launch<ComponentActivity>(Intent(context,ComponentActivity::class.java))
        try {
            scenario.onActivity { it.setContent { CompositionLocalProvider(LocalFilmPreviewDiagnostics provides { events.add(it);Unit }) {
                FilmAudioPreview(track.value,position.longValue,playing.value)
            } } }
            awaitCondition("停止した音声の準備") { events.any { it.action=="audio-state" && it.detail=="false" } }
            val editAt=SystemClock.elapsedRealtimeNanos()
            scenario.onActivity { track.value=track.value.copy(speed=2f);position.longValue=500 }
            awaitCondition("停止中の速度編集") { events.any { it.nanos>editAt && it.action=="audio-state" } }
            assertFalse(events.any { it.action=="audio-speed-applied" || it.action=="audio-playback-started" })
            scenario.onActivity { playing.value=true }
            awaitCondition("明示再生で速度を適用") { events.any { it.action=="audio-speed-applied" && it.detail=="2.0" } }
            awaitCondition("実音声プレイヤーの再生") { events.any { it.action=="audio-state" && it.detail=="true" } }
            val pauseAt=SystemClock.elapsedRealtimeNanos()
            scenario.onActivity { playing.value=false }
            awaitCondition("実音声プレイヤーの停止") { events.any { it.nanos>pauseAt && it.action=="audio-state" && it.detail=="false" } }
            assertArrayEquals(original,input.readBytes())
        } finally { scenario.close();input.delete() }
    }
    @Test fun retainedRequestStaysStoppedUntilActivityIsStartedAgain() {
        val (input,file)=FilmEditFixture.video(context)
        val track=mutableStateOf(FilmAudioTrack(file.copy(type=ReferencedMediaType.Audio),volume=0f))
        val position=mutableLongStateOf(0)
        val events=ConcurrentLinkedQueue<FilmPreviewDiagnostic>()
        val scenario=ActivityScenario.launch<ComponentActivity>(Intent(context,ComponentActivity::class.java))
        try {
            scenario.onActivity { it.setContent { CompositionLocalProvider(LocalFilmPreviewDiagnostics provides { events.add(it);Unit }) {
                FilmAudioPreview(track.value,position.longValue,true)
            } } }
            awaitCondition("音声の開始") { events.any { it.action=="audio-playback-started" } }
            scenario.moveToState(Lifecycle.State.CREATED)
            awaitCondition("画面停止時の実プレイヤー停止") { events.any { it.action=="audio-stopped" && it.detail=="false" } }
            val stoppedAt=SystemClock.elapsedRealtimeNanos()
            scenario.onActivity { position.longValue=300;track.value=track.value.copy(speed=1.5f) }
            SystemClock.sleep(300)
            assertFalse(events.any { it.nanos>stoppedAt && (it.action=="audio-playback-started" || it.action=="audio-speed-applied") })
            scenario.moveToState(Lifecycle.State.RESUMED)
            awaitCondition("復帰後の保持された要求") { events.any { it.nanos>stoppedAt && it.action=="audio-playback-started" } }
        } finally { scenario.close();input.delete() }
    }
}
