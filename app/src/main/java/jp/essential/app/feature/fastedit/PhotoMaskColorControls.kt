package jp.essential.app.feature.fastedit

import android.graphics.Bitmap
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.*
import androidx.compose.ui.unit.dp

/** 採色は既存ピッカーを共用し、色域の下書きへだけ反映する。 */
@Composable
internal fun PhotoMaskColorControls(mask:PhotoLayerMask,source:Bitmap?,onChange:(PhotoLayerMask)->Unit) {
    var selected by remember { mutableIntStateOf(0) }
    var editing by remember { mutableStateOf<Int?>(null) }
    fun seed()=(source?.takeUnless { it.isRecycled }?.let { it.getPixel(it.width/2,it.height/2) } ?: 0xff000000.toInt()) or -0x1000000
    FilterChip(selected=mask.colorRange!=null,onClick={onChange(mask.copy(colorRange=if(mask.colorRange==null)PhotoMaskColorRange(listOf(seed())) else null))},label={Text("色域")},modifier=Modifier.testTag("photo-mask-color-enabled"))
    mask.colorRange?.let { range ->
        val current=selected.coerceIn(range.samples.indices)
        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState())) {
            range.samples.forEachIndexed { index,color ->
                Box(Modifier.border(if(current==index)2.dp else 0.dp,if(current==index)Color(0xFF9DC5FF) else Color.Transparent,RoundedCornerShape(16.dp))) {
                    PhotoColorButton(color,"photo-mask-color-sample-$index") { selected=index;editing=index }
                }
            }
            TextButton(onClick={editing=range.samples.size},enabled=range.samples.size<8,modifier=Modifier.testTag("photo-mask-color-add").semantics { contentDescription="採取色を追加" }) { Text("＋") }
            TextButton(onClick={onChange(mask.copy(colorRange=range.copy(samples=range.samples.filterIndexed { index,_ -> index!=current })));selected=(current-1).coerceAtLeast(0)},enabled=range.samples.size>1,modifier=Modifier.testTag("photo-mask-color-remove")) { Text("削除") }
        }
        PhotoAdjustmentControl("許容量","${(range.tolerance*100).toInt()}%",range.tolerance,0f..1f,"photo-mask-color-tolerance") { onChange(mask.copy(colorRange=range.copy(tolerance=it))) }
        PhotoAdjustmentControl("なめらかさ","${(range.smoothness*100).toInt()}%",range.smoothness,0f.. .5f,"photo-mask-color-smoothness") { onChange(mask.copy(colorRange=range.copy(smoothness=it))) }
        editing?.takeIf { it in range.samples.indices || it==range.samples.size && range.samples.size<8 }?.let { index ->
            PhotoColorPicker(source,range.samples.getOrNull(index) ?: seed(),onCancel={editing=null},onApply={value ->
                val opaque=value or -0x1000000
                val samples=if(index==range.samples.size)range.samples+opaque else range.samples.mapIndexed { at,color -> if(at==index)opaque else color }
                onChange(mask.copy(colorRange=range.copy(samples=samples)));selected=index;editing=null
            })
        }
    }
}
