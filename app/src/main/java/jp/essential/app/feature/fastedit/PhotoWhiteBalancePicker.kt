package jp.essential.app.feature.fastedit

import android.graphics.Bitmap
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties

/** 表示中の画像から中立色を選び、色温度と色かぶりの補正差分を返す。 */
@Composable
internal fun PhotoWhiteBalancePicker(image:Bitmap,onCancel:()->Unit,onApply:(PhotoWhiteBalance)->Unit) {
    var point by remember(image) { mutableStateOf<PhotoPoint?>(null) }
    var estimate by remember(image) { mutableStateOf<PhotoWhiteBalance?>(null) }
    Dialog(onDismissRequest=onCancel,properties=DialogProperties(usePlatformDefaultWidth=false,decorFitsSystemWindows=false)) {
        EditorSurface {
            Column(Modifier.fillMaxSize().background(EditorBackground).safeDrawingPadding().padding(16.dp),verticalArrangement=Arrangement.spacedBy(10.dp)) {
                EditorPanelTitle("WB選択")
                Text("白飛びしていない白／グレーをタップ",Modifier.fillMaxWidth())
                BoxWithConstraints(Modifier.weight(1f).fillMaxWidth(),contentAlignment=androidx.compose.ui.Alignment.Center) {
                    val aspect=image.width.toFloat()/image.height
                    val width=minOf(maxWidth,maxHeight*aspect)
                    Box(Modifier.width(width).aspectRatio(aspect).clipToBounds().testTag("photo-white-balance-picker-canvas")
                        .semantics {
                            contentDescription="画像からホワイトバランスを選択"
                            stateDescription=estimate?.let { "色温度 ${it.temperature}; 色かぶり ${it.tint}" } ?: "未選択"
                        }
                        .pointerInput(image) {
                            detectTapGestures { offset ->
                                val selected=PhotoPoint((offset.x/size.width).coerceIn(0f,1f),(offset.y/size.height).coerceIn(0f,1f))
                                point=selected
                                estimate=samplePhotoWhiteBalance(image,selected)
                            }
                        }) {
                        Image(image.asImageBitmap(),null,Modifier.fillMaxSize(),contentScale=ContentScale.FillBounds)
                        androidx.compose.foundation.Canvas(Modifier.fillMaxSize()) {
                            point?.let { selected ->
                                val center=Offset(selected.x*size.width,selected.y*size.height)
                                val radius=14.dp.toPx()
                                drawCircle(Color.Black,radius,center,style=Stroke(4.dp.toPx()))
                                drawCircle(Color.White,radius,center,style=Stroke(1.5.dp.toPx()))
                                drawLine(Color.White,Offset(center.x-radius*1.6f,center.y),Offset(center.x+radius*1.6f,center.y),1.dp.toPx())
                                drawLine(Color.White,Offset(center.x,center.y-radius*1.6f),Offset(center.x,center.y+radius*1.6f),1.dp.toPx())
                            }
                        }
                    }
                }
                if(point!=null && estimate==null)Text("この位置からは補正値を求められません",Modifier.testTag("photo-white-balance-picker-error"))
                EditorPanelActions(onCancel,{estimate?.let(onApply)},"photo-white-balance-picker-apply",enabled=estimate!=null,cancelTag="photo-white-balance-picker-cancel")
            }
        }
    }
}
