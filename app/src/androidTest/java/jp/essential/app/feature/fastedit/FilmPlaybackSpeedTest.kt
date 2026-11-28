package jp.essential.app.feature.fastedit

import android.content.Context
import android.media.MediaPlayer
import android.media.PlaybackParams
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.*
import org.junit.Test

/** 実Nativeの停止状態・速度・ピッチを使い、同値設定の省略を検証する。 */
class FilmPlaybackSpeedTest {
    @Test fun sameParametersKeepPausedAndPlayingStateWhilePitchAndSpeedChangesApply() {
        val context=ApplicationProvider.getApplicationContext<Context>()
        val (input,file)=FilmEditFixture.video(context);val original=input.readBytes()
        val player=MediaPlayer()
        try {
            player.setDataSource(context,file.uri);player.prepare();player.setVolume(0f,0f)
            player.playbackParams=PlaybackParams().setSpeed(1.5f).setPitch(1.25f)
            if(player.isPlaying)player.pause()
            assertTrue(filmApplyPlaybackSpeed(player,1.5f))
            assertEquals(1f,player.playbackParams.pitch,0f)
            if(player.isPlaying)player.pause()
            java.io.File(context.getExternalFilesDir(null),"film-playback-speed-native.txt").writeText("paused speed=${player.playbackParams.speed} pitch=${player.playbackParams.pitch}")
            assertFalse(filmApplyPlaybackSpeed(player,1.5f))
            assertFalse("同値の速度確認で再生が始まりました",player.isPlaying)
            player.start()
            assertEquals("startで保持速度が復元されませんでした",1.5f,player.playbackParams.speed,0f)
            assertFalse(filmApplyPlaybackSpeed(player,1.5f))
            assertTrue(player.isPlaying)
            assertTrue(filmApplyPlaybackSpeed(player,.75f))
            assertEquals(.75f,player.playbackParams.speed,0f)
            assertEquals(1f,player.playbackParams.pitch,0f)
            assertArrayEquals(original,input.readBytes())
        } finally { filmForgetPlaybackSpeed(player);player.release();input.delete() }
    }

    @Test fun nativePlayerAcceptsMinimumAndMaximumSpeedWhilePaused() {
        val context=ApplicationProvider.getApplicationContext<Context>()
        val (input,file)=FilmEditFixture.video(context)
        val player=MediaPlayer()
        try {
            player.setDataSource(context,file.uri);player.prepare();player.setVolume(0f,0f)
            player.start();player.pause()
            assertFalse(player.isPlaying)
            for(speed in listOf(.1f,10f)) {
                assertTrue("$speed 倍速をNativeへ適用できませんでした",filmApplyPlaybackSpeed(player,speed))
                assertFalse("$speed 倍速の変更で一時停止が解除されました",player.isPlaying)
                assertFalse("$speed 倍速の同値確認で再生が始まりました",filmApplyPlaybackSpeed(player,speed))
                assertFalse(player.isPlaying)
                player.start()
                assertEquals(speed,player.playbackParams.speed,0f)
                assertEquals(1f,player.playbackParams.pitch,0f)
                player.pause()
            }
        } finally { filmForgetPlaybackSpeed(player);player.release();input.delete() }
    }
}
