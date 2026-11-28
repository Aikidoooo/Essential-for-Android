package jp.essential.app.feature.fastedit

import androidx.compose.foundation.*
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.*
import androidx.compose.ui.unit.dp
import kotlin.math.*

/** 暗部・中間・明部・全体を同じホイールと操作位置で編集する。 */
@Composable
internal fun PhotoGradingControls(value:PhotoColorGrading,selectedBand:Int?=null,onChange:(PhotoColorGrading)->Unit) {
    var localIndex by remember { mutableIntStateOf(0) }
    val index=selectedBand ?: localIndex
    val grade=value.band(index)
    if(selectedBand==null)PhotoGradingBandTabs(index) { localIndex=it }
    key(index) { PhotoGradingWheel(grade) { onChange(value.withBand(index,it)) } }
    PhotoAdjustmentControl("色相","${grade.hue.roundToInt()}°",grade.hue,0f..360f,"photo-grading-hue") { onChange(value.withBand(index,grade.copy(hue=it))) }
    PhotoAdjustmentControl("彩度","${(grade.saturation*100).roundToInt()}%",grade.saturation,0f..1f,"photo-grading-saturation") { onChange(value.withBand(index,grade.copy(saturation=it))) }
    PhotoAdjustmentControl("輝度","${(grade.luminance*100).roundToInt()}",grade.luminance,-1f..1f,"photo-grading-luminance") { onChange(value.withBand(index,grade.copy(luminance=it))) }
    PhotoAdjustmentControl("ブレンド","${(value.blending*100).roundToInt()}%",value.blending,0f..1f,"photo-grading-blending") { onChange(value.copy(blending=it)) }
    PhotoAdjustmentControl("バランス","${(value.balance*100).roundToInt()}",value.balance,-1f..1f,"photo-grading-balance") { onChange(value.copy(balance=it)) }
    TextButton(onClick={onChange(value.withBand(index,PhotoGrade()))},modifier=Modifier.testTag("photo-grading-reset")) { Text("リセット") }
}

@Composable
internal fun PhotoGradingBandTabs(index:Int,onSelect:(Int)->Unit) {
    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),horizontalArrangement=Arrangement.spacedBy(6.dp)) {
        listOf("暗部","中間調","明部","全体").forEachIndexed { band,label ->
            FilterChip(selected=index==band,onClick={onSelect(band)},label={Text(label)},modifier=Modifier.testTag("photo-grading-band-$band"))
        }
    }
}

@Composable
private fun PhotoGradingWheel(value:PhotoGrade,onChange:(PhotoGrade)->Unit) {
    val current by rememberUpdatedState(value);val update by rememberUpdatedState(onChange)
    val rainbow=remember { Brush.sweepGradient(listOf(Color.Red,Color.Yellow,Color.Green,Color.Cyan,Color.Blue,Color.Magenta,Color.Red)) }
    val white=remember { Brush.radialGradient(listOf(Color.White,Color.Transparent)) }
    Box(Modifier.fillMaxWidth(),contentAlignment=Alignment.Center) {
        Canvas(Modifier.size(160.dp).testTag("photo-grading-wheel").semantics { contentDescription="色相と彩度";stateDescription="${value.hue.roundToInt()}度、${(value.saturation*100).roundToInt()}%" }
            .pointerInput(Unit) {
                awaitEachGesture {
                    val down=awaitFirstDown();val radius=minOf(size.width,size.height)/2f
                    val center=Offset(size.width/2f,size.height/2f)
                    if((down.position-center).getDistance()>radius)return@awaitEachGesture
                    down.consume();val before=current;var completed=false
                    fun select(position:Offset) {
                        val delta=position-center
                        val saturation=(delta.getDistance()/radius).coerceIn(0f,1f)
                        val hue=if(saturation<.001f)current.hue else ((Math.toDegrees(atan2(delta.y,delta.x).toDouble())+360)%360).toFloat()
                        update(current.copy(hue=hue,saturation=saturation))
                    }
                    select(down.position)
                    try {
                        while(true) {
                            val pointer=awaitPointerEvent().changes.firstOrNull { it.id==down.id } ?: break
                            if(pointer.isConsumed)break
                            select(pointer.position);pointer.consume()
                            if(!pointer.pressed) { completed=true;break }
                        }
                    } finally { if(!completed)update(before) }
                }
            }) {
            val radius=size.minDimension/2
            drawCircle(rainbow,radius)
            drawCircle(white,radius)
            val angle=Math.toRadians(value.hue.toDouble())
            val marker=center+Offset(cos(angle).toFloat(),sin(angle).toFloat())*radius*value.saturation
            drawCircle(Color.Black,7.dp.toPx(),marker)
            drawCircle(Color.hsv(value.hue.mod(360f),value.saturation,1f),5.dp.toPx(),marker)
            drawCircle(Color.White,7.dp.toPx(),marker,style=Stroke(1.5.dp.toPx()))
        }
    }
}
