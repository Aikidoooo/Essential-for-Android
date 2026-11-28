package jp.essential.app.feature.fastedit

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.*
import androidx.compose.ui.unit.dp

@Composable
@OptIn(ExperimentalLayoutApi::class)
internal fun FilmKeyframeCurveControls(curve:FilmKeyframeCurve?,prefix:String,preview:Boolean=false,onChange:(FilmKeyframeCurve)->Unit) {
    FlowRow(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(6.dp),verticalArrangement=Arrangement.spacedBy(4.dp)) {
        listOf(FilmKeyframeCurve.Linear to "直線",FilmKeyframeCurve.Smooth to "滑らか",FilmKeyframeCurve.EaseIn to "加速",FilmKeyframeCurve.EaseOut to "減速",FilmKeyframeCurve.Hold to "保持").forEach { (value,label) ->
            FilterChip(selected=curve==value,onClick={onChange(value)},enabled=curve!=null,label={Text(label)},modifier=Modifier.testTag("$prefix-${value.name}"))
        }
    }
    if(preview && curve!=null)Canvas(Modifier.fillMaxWidth().height(52.dp).testTag("$prefix-preview").semantics { contentDescription="補間カーブ";stateDescription=curve.name }) {
        val margin=8.dp.toPx();val w=size.width-2*margin;val h=size.height-2*margin
        drawLine(Color.White.copy(alpha=.2f),Offset(margin,margin+h),Offset(margin+w,margin),1.dp.toPx())
        val path=Path()
        for(step in 0..100) {
            val x=margin+w*step/100;val y=margin+h*(1-curve.weight(step/100.0).toFloat())
            if(step==0)path.moveTo(x,y) else path.lineTo(x,y)
        }
        drawPath(path,Color(0xFF9DC5FF),style=Stroke(2.dp.toPx()))
    }
}
