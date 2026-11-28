package jp.essential.app.feature.fastedit

import android.graphics.Bitmap

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp

/** 全体補正と調整レイヤーで同じ項目・範囲・配置を使う。 */
@Composable
internal fun PhotoBasicAdjustments(value:PhotoAdjustments,prefix:String="photo",onAutoWhiteBalance:(()->Unit)?=null,onWhiteBalanceAsShot:(()->Unit)?=null,whiteBalanceEnabled:Boolean=true,onWhiteBalanceSample:(()->Unit)?=null,whiteBalanceSampleEnabled:Boolean=true,onChange:(PhotoAdjustments)->Unit) {
    PhotoAdjustmentControl("明るさ","${(value.brightness*100).toInt()}%",value.brightness,-.5f.. .5f,"$prefix-brightness") { onChange(value.copy(brightness=it)) }
    PhotoAdjustmentControl("露光量",java.lang.String.format(java.util.Locale.ROOT,"%+.2f EV",value.exposure),value.exposure,-3f..3f,"$prefix-exposure") { onChange(value.copy(exposure=it)) }
    PhotoAdjustmentControl("ハイライト","${(value.highlights*100).toInt()}",value.highlights,-1f..1f,"$prefix-highlights") { onChange(value.copy(highlights=it)) }
    PhotoAdjustmentControl("シャドウ","${(value.shadows*100).toInt()}",value.shadows,-1f..1f,"$prefix-shadows") { onChange(value.copy(shadows=it)) }
    PhotoAdjustmentControl("白レベル","${(value.whites*100).toInt()}",value.whites,-1f..1f,"$prefix-whites") { onChange(value.copy(whites=it)) }
    PhotoAdjustmentControl("黒レベル","${(value.blacks*100).toInt()}",value.blacks,-1f..1f,"$prefix-blacks") { onChange(value.copy(blacks=it)) }
    PhotoAdjustmentControl("コントラスト","${(value.contrast*100).toInt()}%",value.contrast,.5f..1.8f,"$prefix-contrast") { onChange(value.copy(contrast=it)) }
    if(onAutoWhiteBalance!=null) {
        Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(6.dp)) {
            PhotoWhiteBalanceActionButton("自動WB","$prefix-white-balance-auto",whiteBalanceEnabled,onAutoWhiteBalance,Modifier.weight(1f))
            if(onWhiteBalanceAsShot!=null)PhotoWhiteBalanceActionButton("元画像WB","$prefix-white-balance-as-shot",true,{
                onWhiteBalanceAsShot()
                onChange(resetPhotoWhiteBalance(value))
            },Modifier.weight(1f))
            if(onWhiteBalanceSample!=null)PhotoWhiteBalanceActionButton("スポイトWB","$prefix-white-balance-picker",whiteBalanceEnabled && whiteBalanceSampleEnabled,onWhiteBalanceSample,Modifier.weight(1f))
        }
    }
    PhotoAdjustmentControl("色温度","${(value.temperature*100).toInt()}",value.temperature,-1f..1f,"$prefix-temperature") { onChange(value.copy(temperature=it)) }
    PhotoAdjustmentControl("色かぶり補正","${(value.tint*100).toInt()}",value.tint,-1f..1f,"$prefix-tint") { onChange(value.copy(tint=it)) }
    PhotoAdjustmentControl("自然な彩度","${(value.vibrance*100).toInt()}",value.vibrance,-1f..1f,"$prefix-vibrance") { onChange(value.copy(vibrance=it)) }
    PhotoAdjustmentControl("彩度","${(value.saturation*100).toInt()}%",value.saturation,0f..2f,"$prefix-saturation") { onChange(value.copy(saturation=it)) }
    TextButton(onClick={onChange(PhotoAdjustments())}) { Text("補正をリセット") }
}

@Composable
internal fun PhotoEffectsControls(value:PhotoAdjustments,prefix:String="photo-effects",onUpdate:((PhotoAdjustments)->PhotoAdjustments)->Unit) {
    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),horizontalArrangement=Arrangement.spacedBy(6.dp)) {
        listOf(PhotoFilter.Original to "オリジナル",PhotoFilter.Mono to "モノクロ",PhotoFilter.Warm to "ウォーム",PhotoFilter.Cool to "クール",PhotoFilter.Sepia to "セピア").forEach { (filter,label) ->
            FilterChip(selected=value.filter==filter,onClick={onUpdate { it.copy(filter=filter) }},label={Text(label)},modifier=Modifier.testTag("$prefix-filter-${filter.name}"))
        }
    }
    val effects=value.effects
    PhotoAdjustmentControl("テクスチャ","${(effects.texture*100).toInt()}",effects.texture,-1f..1f,"$prefix-texture") { amount -> onUpdate { it.copy(effects=it.effects.copy(texture=amount)) } }
    PhotoAdjustmentControl("明瞭度","${(effects.clarity*100).toInt()}",effects.clarity,-1f..1f,"$prefix-clarity") { amount -> onUpdate { it.copy(effects=it.effects.copy(clarity=amount)) } }
    PhotoAdjustmentControl("かすみの除去","${(effects.dehaze*100).toInt()}",effects.dehaze,-1f..1f,"$prefix-dehaze") { amount -> onUpdate { it.copy(effects=it.effects.copy(dehaze=amount)) } }
    PhotoAdjustmentControl("周辺光量","${(effects.vignette*100).toInt()}",effects.vignette,-1f..1f,"$prefix-vignette") { amount -> onUpdate { it.copy(effects=it.effects.copy(vignette=amount)) } }
    if(effects.vignette!=0f) {
        PhotoAdjustmentControl("中間点","${(effects.vignetteMidpoint*100).toInt()}",effects.vignetteMidpoint,0f..1f,"$prefix-vignette-midpoint") { amount -> onUpdate { it.copy(effects=it.effects.copy(vignetteMidpoint=amount)) } }
        PhotoAdjustmentControl("丸み","${(effects.vignetteRoundness*100).toInt()}",effects.vignetteRoundness,0f..1f,"$prefix-vignette-roundness") { amount -> onUpdate { it.copy(effects=it.effects.copy(vignetteRoundness=amount)) } }
        PhotoAdjustmentControl("ぼかし","${(effects.vignetteFeather*100).toInt()}",effects.vignetteFeather,0f..1f,"$prefix-vignette-feather") { amount -> onUpdate { it.copy(effects=it.effects.copy(vignetteFeather=amount)) } }
        if(effects.vignette<0f)PhotoAdjustmentControl("ハイライト","${(effects.vignetteHighlights*100).toInt()}",effects.vignetteHighlights,0f..1f,"$prefix-vignette-highlights") { amount -> onUpdate { it.copy(effects=it.effects.copy(vignetteHighlights=amount)) } }
    }
    PhotoAdjustmentControl("粒子","${(value.grain*100).toInt()}%",value.grain,0f..1f,"$prefix-grain") { amount -> onUpdate { it.copy(grain=amount) } }
    if(value.grain>0f) {
        PhotoAdjustmentControl("サイズ","${(effects.grainSize*100).toInt()}",effects.grainSize,0f..1f,"$prefix-grain-size") { amount -> onUpdate { it.copy(effects=it.effects.copy(grainSize=amount)) } }
        PhotoAdjustmentControl("粗さ","${(effects.grainRoughness*100).toInt()}",effects.grainRoughness,0f..1f,"$prefix-grain-roughness") { amount -> onUpdate { it.copy(effects=it.effects.copy(grainRoughness=amount)) } }
    }
    PhotoAdjustmentControl("グロー","${(effects.glowAmount*100).toInt()}%",effects.glowAmount,0f..1f,"$prefix-glow") { amount -> onUpdate { it.copy(effects=it.effects.copy(glowAmount=amount)) } }
    if(effects.glowAmount>0f) {
        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),horizontalArrangement=Arrangement.spacedBy(6.dp)) {
            PhotoGlowStyle.entries.forEach { style ->
                FilterChip(selected=effects.glowStyle==style,onClick={onUpdate { it.copy(effects=it.effects.copy(glowStyle=style)) }},
                    label={Text(style.label)},modifier=Modifier.testTag("$prefix-glow-style-${style.name}"))
            }
        }
        PhotoAdjustmentControl("範囲","${(effects.glowRange*100).toInt()}",effects.glowRange,0f..1f,"$prefix-glow-range") { amount -> onUpdate { it.copy(effects=it.effects.copy(glowRange=amount)) } }
        PhotoAdjustmentControl("広がり","${(effects.glowSpread*100).toInt()}",effects.glowSpread,0f..1f,"$prefix-glow-spread") { amount -> onUpdate { it.copy(effects=it.effects.copy(glowSpread=amount)) } }
        PhotoAdjustmentControl("暖かさ","${(effects.glowWarmth*100).toInt()}",effects.glowWarmth,-1f..1f,"$prefix-glow-warmth") { amount -> onUpdate { it.copy(effects=it.effects.copy(glowWarmth=amount)) } }
        if(effects.glowStyle==PhotoGlowStyle.Motion || effects.glowStyle==PhotoGlowStyle.Streak) {
            PhotoAdjustmentControl("方向","${effects.glowDirection.toInt()}°",effects.glowDirection,-180f..180f,"$prefix-glow-direction") { amount -> onUpdate { it.copy(effects=it.effects.copy(glowDirection=amount)) } }
            PhotoAdjustmentControl("柔らかさ","${(effects.glowSoftness*100).toInt()}",effects.glowSoftness,0f..1f,"$prefix-glow-softness") { amount -> onUpdate { it.copy(effects=it.effects.copy(glowSoftness=amount)) } }
        }
    }
    TextButton(onClick={onUpdate { it.copy(filter=PhotoFilter.Original,grain=0f,effects=PhotoEffects()) }},modifier=Modifier.testTag("$prefix-reset")) { Text("効果をリセット") }
}

@Composable
internal fun PhotoBackgroundBlurControls(value:PhotoBackgroundBlur,prefix:String="photo-background-blur",onChange:(PhotoBackgroundBlur)->Unit) {
    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),horizontalArrangement=Arrangement.spacedBy(6.dp)) {
        PhotoBackgroundBlurPreset.entries.forEach { preset ->
            FilterChip(selected=value.preset==preset,onClick={onChange(value.copy(preset=preset,amount=preset.amount))},
                label={Text(preset.label)},modifier=Modifier.testTag("$prefix-preset-${preset.name}"))
        }
    }
    PhotoAdjustmentControl("ぼかし量","${(value.amount*100).toInt()}%",value.amount,0f..1f,"$prefix-amount") { onChange(value.copy(amount=it)) }
    if(value.amount>0f) {
        PhotoAdjustmentControl("露光量",java.lang.String.format(java.util.Locale.ROOT,"%+.2f EV",value.exposure),value.exposure,-2f..2f,"$prefix-exposure") { onChange(value.copy(exposure=it)) }
        PhotoAdjustmentControl("彩度","${(value.saturation*100).toInt()}%",value.saturation,0f..2f,"$prefix-saturation") { onChange(value.copy(saturation=it)) }
    }
}

@Composable
internal fun PhotoLensBlurControls(value:PhotoLensBlur,placingFocus:Boolean,depthOverlay:Boolean,
    onPlaceFocus:()->Unit,onDepthOverlayChange:(Boolean)->Unit,onChange:(PhotoLensBlur)->Unit) {
    Button(onClick=onPlaceFocus,modifier=Modifier.fillMaxWidth().testTag("photo-lens-blur-place-focus")) {
        Text(if(placingFocus)"写真上で焦点を移動" else "写真上で焦点を指定")
    }
    PhotoAdjustmentControl("ぼかし量","${(value.amount*100).toInt()}%",value.amount,0f..1f,"photo-lens-blur-amount") {
        onChange(value.copy(amount=it))
    }
    PhotoAdjustmentControl("フォーカス範囲","${(value.focusRange*100).toInt()}%",value.focusRange,.04f..1f,"photo-lens-blur-range") {
        onChange(value.copy(focusRange=it))
    }
    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),horizontalArrangement=Arrangement.spacedBy(6.dp)) {
        PhotoLensBlurBokeh.entries.forEach { style ->
            FilterChip(selected=value.bokeh==style,onClick={onChange(value.copy(bokeh=style))},
                label={Text(style.label)},modifier=Modifier.testTag("photo-lens-blur-bokeh-${style.name}"))
        }
    }
    Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.SpaceBetween) {
        Text("深度を表示")
        Switch(checked=depthOverlay,onCheckedChange=onDepthOverlayChange,modifier=Modifier.testTag("photo-lens-blur-depth-overlay"))
    }
}

@Composable
internal fun PhotoDetailControls(value:PhotoAdjustments,prefix:String="photo-details",onUpdate:((PhotoAdjustments)->PhotoAdjustments)->Unit) {
    val details=value.details
    PhotoAdjustmentControl("シャープ","${(details.sharpening*100).toInt()}%",details.sharpening,0f..1f,"$prefix-sharpening") { amount -> onUpdate { it.copy(details=it.details.copy(sharpening=amount)) } }
    if(details.sharpening>0f) {
        PhotoAdjustmentControl("半径","${(details.sharpeningRadius*100).toInt()}",details.sharpeningRadius,0f..1f,"$prefix-sharpening-radius") { amount -> onUpdate { it.copy(details=it.details.copy(sharpeningRadius=amount)) } }
        PhotoAdjustmentControl("ディテール","${(details.sharpeningDetail*100).toInt()}",details.sharpeningDetail,0f..1f,"$prefix-sharpening-detail") { amount -> onUpdate { it.copy(details=it.details.copy(sharpeningDetail=amount)) } }
        PhotoAdjustmentControl("マスキング","${(details.sharpeningMasking*100).toInt()}",details.sharpeningMasking,0f..1f,"$prefix-sharpening-masking") { amount -> onUpdate { it.copy(details=it.details.copy(sharpeningMasking=amount)) } }
    }
    PhotoAdjustmentControl("輝度ノイズ軽減","${(details.luminanceNoiseReduction*100).toInt()}%",details.luminanceNoiseReduction,0f..1f,"$prefix-luminance-noise") { amount -> onUpdate { it.copy(details=it.details.copy(luminanceNoiseReduction=amount)) } }
    if(details.luminanceNoiseReduction>0f) {
        PhotoAdjustmentControl("ディテール","${(details.luminanceDetail*100).toInt()}",details.luminanceDetail,0f..1f,"$prefix-luminance-detail") { amount -> onUpdate { it.copy(details=it.details.copy(luminanceDetail=amount)) } }
        PhotoAdjustmentControl("コントラスト","${(details.luminanceContrast*100).toInt()}",details.luminanceContrast,0f..1f,"$prefix-luminance-contrast") { amount -> onUpdate { it.copy(details=it.details.copy(luminanceContrast=amount)) } }
    }
    PhotoAdjustmentControl("カラー ノイズ軽減","${(details.colorNoiseReduction*100).toInt()}%",details.colorNoiseReduction,0f..1f,"$prefix-color-noise") { amount -> onUpdate { it.copy(details=it.details.copy(colorNoiseReduction=amount)) } }
    if(details.colorNoiseReduction>0f) {
        PhotoAdjustmentControl("ディテール","${(details.colorDetail*100).toInt()}",details.colorDetail,0f..1f,"$prefix-color-detail") { amount -> onUpdate { it.copy(details=it.details.copy(colorDetail=amount)) } }
        PhotoAdjustmentControl("滑らかさ","${(details.colorSmoothness*100).toInt()}",details.colorSmoothness,0f..1f,"$prefix-color-smoothness") { amount -> onUpdate { it.copy(details=it.details.copy(colorSmoothness=amount)) } }
    }
    TextButton(onClick={onUpdate { it.copy(details=PhotoDetailSettings()) }},modifier=Modifier.testTag("$prefix-reset")) { Text("ディテールをリセット") }
}

@Composable
internal fun PhotoAdjustmentLayerControls(layer:PhotoAdjustmentLayer,onAutoWhiteBalance:(()->Unit)?=null,onWhiteBalanceAsShot:(()->Unit)?=null,whiteBalanceEnabled:Boolean=true,onWhiteBalanceSample:(()->Unit)?=null,whiteBalanceSampleEnabled:Boolean=true,onChange:(PhotoAdjustmentLayer)->Unit) {
    var section by remember(layer.id) { mutableIntStateOf(0) }
    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),horizontalArrangement=Arrangement.spacedBy(6.dp)) {
        listOf("基本","カーブ","ミキサー","グレーディング","効果","ディテール").forEachIndexed { index,label ->
            FilterChip(selected=section==index,onClick={section=index},label={Text(label)},modifier=Modifier.testTag("photo-adjustment-section-$index"))
        }
    }
    when(section) {
        1 -> PhotoCurveControls(layer.adjustments.curves) { onChange(layer.copy(adjustments=layer.adjustments.copy(curves=it))) }
        2 -> PhotoMixerControls(layer.adjustments.mixer) { onChange(layer.copy(adjustments=layer.adjustments.copy(mixer=it))) }
        3 -> PhotoGradingControls(layer.adjustments.grading) { onChange(layer.copy(adjustments=layer.adjustments.copy(grading=it))) }
        4 -> PhotoEffectsControls(layer.adjustments,"photo-adjustment-layer-effects") { update -> onChange(layer.copy(adjustments=update(layer.adjustments))) }
        5 -> PhotoDetailControls(layer.adjustments,"photo-adjustment-layer-details") { update -> onChange(layer.copy(adjustments=update(layer.adjustments))) }
        else -> PhotoBasicAdjustments(layer.adjustments,"photo-adjustment-layer",onAutoWhiteBalance,onWhiteBalanceAsShot,whiteBalanceEnabled,onWhiteBalanceSample,whiteBalanceSampleEnabled) { onChange(layer.copy(adjustments=it)) }
    }
}

@Composable
private fun PhotoWhiteBalanceActionButton(label:String,tag:String,enabled:Boolean,onClick:()->Unit,modifier:Modifier=Modifier) {
    val interaction=remember { MutableInteractionSource() }
    TextButton(onClick=onClick,enabled=enabled,interactionSource=interaction,
        modifier=modifier.testTag(tag).editorPressMotion(interaction,enabled,label="WB操作の押下")) { Text(label) }
}

@Composable
internal fun PhotoLayerMaskControls(mask:PhotoLayerMask?,selection:PhotoRegion?,transform:PhotoMaskTransform?,aspect:Float,onBrush:(()->Unit)?=null,onPolygon:(()->Unit)?=null,onFrame:(()->Unit)?=null,
    allowDelete:Boolean=true,globalSelection:PhotoLayerMask?=null,allowSelectionCopy:Boolean=true,onSet:(()->Unit)?=null,sampleSource:Bitmap?=null,onChange:(PhotoLayerMask?)->Unit) {
    if(mask==null) {
        Button(onClick={onChange(globalSelection?.copy(linked=false,origin=null,pose=null) ?: PhotoLayerMask(selection ?: PhotoRegion()))},modifier=Modifier.fillMaxWidth().testTag("photo-mask-add")) { Text("マスクを追加") }
        return
    }
    Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.SpaceEvenly) {
        FilterChip(selected=mask.enabled,onClick={onChange(mask.copy(enabled=!mask.enabled))},label={Text("有効")},modifier=Modifier.testTag("photo-mask-enabled"))
        if(transform!=null) FilterChip(selected=mask.linked,onClick={onChange(mask.withLink(!mask.linked,transform,aspect))},label={Text("連動")},modifier=Modifier.testTag("photo-mask-linked"))
        FilterChip(selected=mask.inverted,onClick={onChange(mask.copy(inverted=!mask.inverted))},label={Text("反転")},modifier=Modifier.testTag("photo-mask-invert"))
    }
    Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.SpaceEvenly) {
        onBrush?.let { action -> TextButton(onClick=action,modifier=Modifier.testTag("photo-mask-brush-open")) { Text("ブラシ") } }
        if(allowSelectionCopy)TextButton(onClick={
            if(globalSelection!=null)onChange(globalSelection.copy(linked=false,origin=null,pose=null))
            else selection?.let { onChange(mask.copy(region=it,linked=false,origin=null,pose=null,brushes=emptyList(),polygon=emptyList(),shape=PhotoMaskShape.Rectangle,components=emptyList())) }
        },enabled=selection!=null || globalSelection!=null,modifier=Modifier.testTag("photo-mask-selection")) { Text("選択範囲を使用") }
        if(allowDelete)TextButton(onClick={onChange(null)},modifier=Modifier.testTag("photo-mask-delete")) { Text("削除") }
    }
    onSet?.let { action -> TextButton(onClick=action,modifier=Modifier.fillMaxWidth().testTag("photo-mask-set-open")) { Text("領域を結合") } }
    Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(6.dp)) {
        FilterChip(selected=mask.polygon.isEmpty() && mask.shape==PhotoMaskShape.Rectangle,onClick={onChange(mask.copy(polygon=emptyList(),shape=PhotoMaskShape.Rectangle))},label={Text("矩形")},modifier=Modifier.testTag("photo-mask-rectangle"))
        FilterChip(selected=mask.polygon.isEmpty() && mask.shape==PhotoMaskShape.Ellipse,onClick={onChange(mask.copy(polygon=emptyList(),shape=PhotoMaskShape.Ellipse))},label={Text("楕円")},modifier=Modifier.testTag("photo-mask-ellipse"))
        onPolygon?.let { action -> FilterChip(selected=mask.polygon.isNotEmpty(),onClick=action,label={Text("多角形")},modifier=Modifier.testTag("photo-mask-polygon-open")) }
    }
    if(mask.polygon.isEmpty()) {
    onFrame?.let { action -> TextButton(onClick=action,modifier=Modifier.fillMaxWidth().testTag("photo-mask-frame-open")) { Text("範囲を編集") } }
    val region=mask.region
    val horizontalGap=minOf(.001f,(region.right-region.left)/2)
    val verticalGap=minOf(.001f,(region.bottom-region.top)/2)
    PhotoAdjustmentControl("左","${(region.left*100).toInt()}%",region.left,0f..(region.right-horizontalGap),"photo-mask-left") { onChange(mask.copy(region=region.copy(left=it))) }
    PhotoAdjustmentControl("右","${(region.right*100).toInt()}%",region.right,(region.left+horizontalGap)..1f,"photo-mask-right") { onChange(mask.copy(region=region.copy(right=it))) }
    PhotoAdjustmentControl("上","${(region.top*100).toInt()}%",region.top,0f..(region.bottom-verticalGap),"photo-mask-top") { onChange(mask.copy(region=region.copy(top=it))) }
    PhotoAdjustmentControl("下","${(region.bottom*100).toInt()}%",region.bottom,(region.top+verticalGap)..1f,"photo-mask-bottom") { onChange(mask.copy(region=region.copy(bottom=it))) }
    }
    PhotoAdjustmentControl("ぼかし","${(mask.feather*100).toInt()}%",mask.feather,0f.. .25f,"photo-mask-feather") { onChange(mask.copy(feather=it)) }
    PhotoAdjustmentControl("濃度","${(mask.density*100).toInt()}%",mask.density,0f..1f,"photo-mask-density") { onChange(mask.copy(density=it)) }
    FilterChip(selected=mask.luminance!=null,onClick={onChange(mask.copy(luminance=if(mask.luminance==null)PhotoMaskLuminance() else null))},label={Text("輝度範囲")},modifier=Modifier.testTag("photo-mask-luminance-enabled"))
    mask.luminance?.let { range ->
        PhotoAdjustmentControl("下限","${(range.lower*100).toInt()}%",range.lower,0f..range.upper,"photo-mask-luminance-lower") { onChange(mask.copy(luminance=range.copy(lower=it))) }
        PhotoAdjustmentControl("上限","${(range.upper*100).toInt()}%",range.upper,range.lower..1f,"photo-mask-luminance-upper") { onChange(mask.copy(luminance=range.copy(upper=it))) }
        PhotoAdjustmentControl("なめらかさ","${(range.smoothness*100).toInt()}%",range.smoothness,0f.. .5f,"photo-mask-luminance-smoothness") { onChange(mask.copy(luminance=range.copy(smoothness=it))) }
    }
    PhotoMaskColorControls(mask,sampleSource) { onChange(it) }
}
