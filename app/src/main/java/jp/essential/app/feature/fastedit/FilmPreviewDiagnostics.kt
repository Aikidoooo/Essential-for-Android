package jp.essential.app.feature.fastedit

import android.os.SystemClock
import androidx.compose.runtime.staticCompositionLocalOf

internal data class FilmPreviewDiagnostic(val nanos:Long,val fileName:String,val action:String,val detail:String)

/** 通常利用では記録しない。診断を明示したホストだけが受け取り、保存先も管理する。 */
internal val LocalFilmPreviewDiagnostics=staticCompositionLocalOf<((FilmPreviewDiagnostic)->Unit)?> { null }

internal fun filmPreviewDiagnostic(sink:((FilmPreviewDiagnostic)->Unit)?,fileName:String,action:String,detail:String="") {
    if(sink!=null)sink(FilmPreviewDiagnostic(SystemClock.elapsedRealtimeNanos(),fileName,action,detail))
}
