package jp.essential.app.feature.fastedit

import androidx.compose.runtime.*
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner

/** 再生要求ごとに終了を一度だけ受け取り、停止・シーク・破棄後の遅延通知を無効にする。 */
internal class FilmPlaybackRun {
    private var requested=false
    fun request() { requested=true }
    fun cancel() { requested=false }
    fun finish():Boolean {
        if(!requested)return false
        requested=false
        return true
    }
}

/** 非同期コールバックからも、再コンポーズを待たず現在の画面状態を読めるようにする。 */
@Composable
internal fun rememberFilmPreviewActive():State<Boolean> {
    val lifecycle=LocalLifecycleOwner.current.lifecycle
    val active=remember(lifecycle) { mutableStateOf(lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)) }
    DisposableEffect(lifecycle) {
        val observer=LifecycleEventObserver { _,_ -> active.value=lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED) }
        lifecycle.addObserver(observer)
        onDispose { lifecycle.removeObserver(observer);active.value=false }
    }
    return active
}
