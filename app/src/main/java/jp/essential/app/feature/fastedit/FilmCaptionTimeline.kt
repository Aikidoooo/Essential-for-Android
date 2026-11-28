package jp.essential.app.feature.fastedit

import android.graphics.Paint
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.*
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/** 全字幕を一行に描き、共通時間軸をタップして編集へつなぐ。 */
@Composable
internal fun FilmCaptionTimeline(track:FilmCaptions,total:Long,position:Long,half:Dp,width:Dp,enabled:Boolean,onOpen:((Long)->Unit)?) {
    val density=LocalDensity.current
    val leading=with(density) { half.toPx() };val trackWidth=with(density) { width.toPx() }
    val paint=remember(density) { Paint(Paint.ANTI_ALIAS_FLAG).apply { color=android.graphics.Color.WHITE;textSize=with(density) { 10.sp.toPx() } } }
    val currentOpen by rememberUpdatedState(onOpen)
    Canvas(Modifier.fillMaxWidth().height(27.dp).testTag("film-caption-track").semantics {
        contentDescription="字幕トラック";stateDescription="${track.cues.size}件"
        if(enabled && onOpen!=null)onClick { currentOpen?.invoke(position);true }
    }.pointerInput(total,leading,trackWidth,enabled) {
        if(enabled)detectTapGestures { point -> currentOpen?.invoke(((point.x-leading)/trackWidth*total).toLong().coerceIn(0,total)) }
    }) {
        for(cue in track.cues) {
            val from=cue.startMillis.coerceIn(0,total);val end=cue.endMillis.coerceIn(from,total)
            if(end<=from)continue
            val x=leading+trackWidth*from/total;val length=trackWidth*(end-from)/total
            drawRect(if(track.enabled)Color(0xFF546A38) else Color(0xFF484848),Offset(x,1f),Size(length.coerceAtLeast(1f),size.height-2f))
            if(length>30f) {
                val canvas=drawContext.canvas.nativeCanvas;val saved=canvas.save()
                try { canvas.clipRect(x,0f,x+length,size.height);canvas.drawText(cue.text.replace('\n',' '),x+4.dp.toPx(),size.height*.7f,paint) }
                finally { canvas.restoreToCount(saved) }
            }
        }
    }
}
