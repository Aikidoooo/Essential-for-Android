package jp.essential.app.feature.fastedit

import android.media.MediaPlayer
import android.media.PlaybackParams
import java.util.WeakHashMap

private val filmResumeSpeeds=WeakHashMap<MediaPlayer,Float>()

internal fun filmForgetPlaybackSpeed(player:MediaPlayer) { synchronized(filmResumeSpeeds) { filmResumeSpeeds.remove(player) } }

/** 実プレイヤーの速度とピッチが一致するときは、再生状態を変え得る再設定を省く。 */
internal fun filmApplyPlaybackSpeed(player:MediaPlayer,speed:Float):Boolean {
    require(speed.isFinite() && speed in FILM_SPEED_MINIMUM..FILM_SPEED_MAXIMUM)
    val wasPlaying=runCatching { player.isPlaying }.getOrDefault(false)
    val current=runCatching {
        val current=player.playbackParams
        current.speed to current.pitch
    }.getOrNull()
    // 停止中にNativeが速度0を返す場合は、この再生機へ最後に適用した再開速度を使う。
    val resumeSpeed=if(current?.first==0f && !player.isPlaying)synchronized(filmResumeSpeeds) { filmResumeSpeeds[player] } else current?.first
    if(resumeSpeed==speed && current?.second==1f) {
        synchronized(filmResumeSpeeds) { filmResumeSpeeds[player]=speed }
        return false
    }
    player.playbackParams=PlaybackParams().setSpeed(speed).setPitch(1f)
    // 低速設定でNativeが停止中のプレイヤーを再開する端末があるため、操作前の状態を保つ。
    if(!wasPlaying && runCatching { player.isPlaying }.getOrDefault(false))player.pause()
    synchronized(filmResumeSpeeds) { filmResumeSpeeds[player]=speed }
    return true
}
