package jp.essential.app.feature.fastedit

import android.graphics.Bitmap
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.*
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

private enum class PhotoMaskSetEdit { Frame,Polygon,Brush }
internal val PhotoMaskOperation.label get()=when(this) { PhotoMaskOperation.Add->"追加";PhotoMaskOperation.Subtract->"差し引く";PhotoMaskOperation.Intersect->"交差" }
private val PhotoMaskOperation.symbol get()=when(this) { PhotoMaskOperation.Add->"＋";PhotoMaskOperation.Subtract->"−";PhotoMaskOperation.Intersect->"∩" }

/** 結合順と各領域の編集を一つの下書きに保ち、親で一度だけ確定する。 */
@Composable
internal fun PhotoMaskSetEditor(source:Bitmap,document:PhotoDocument,layer:PhotoLayer,subjectMask:Bitmap?,onCancel:()->Unit,onApply:(PhotoLayerMask)->Unit,selectionEditing:Boolean=false) {
    val context=LocalContext.current;val engine=remember { PhotoEditEngine(context.applicationContext) }
    var draft by remember { mutableStateOf((if(selectionEditing)document.selectionMask else document.layerMasks[layer.key]) ?: PhotoLayerMask()) }
    var selected by remember { mutableStateOf(draft.components.lastOrNull()?.id) }
    var edit by remember { mutableStateOf<PhotoMaskSetEdit?>(null) }
    var preview by remember { mutableStateOf<Bitmap?>(null) }
    var rendering by remember { mutableStateOf(true) }
    var previewRequest by remember { mutableIntStateOf(0) }
    var message by remember { mutableStateOf<String?>(null) }
    var overlayMode by remember { mutableStateOf(PhotoMaskOverlayMode.WhiteOnBlack) }
    var overlayColor by remember { mutableIntStateOf(PhotoMaskOverlayColor.Red.color) }
    var overlayOpacity by remember { mutableFloatStateOf(.45f) }
    var showOverlayAlways by remember { mutableStateOf(true) }
    val aspect=source.width.toFloat()/source.height
    fun replace(value:PhotoMaskComponent) { draft=draft.copy(components=draft.components.map { if(it.id==value.id)value else it }) }
    fun combined(value:PhotoLayerMask):PhotoLayerMask=draft.copy(components=draft.components.map {
        if(it.id==selected)it.copy(mask=value.copy(linked=false,origin=null,pose=null)) else it
    })
    fun finish(value:PhotoLayerMask) { draft=combined(value);edit=null }
    LaunchedEffect(draft,overlayMode,overlayColor,overlayOpacity,showOverlayAlways) {
        val request=++previewRequest
        rendering=true
        var generated:Bitmap?=null
        try {
            generated=renderPhotoMaskEditorPreview(engine,source,document,layer,draft,subjectMask,selectionEditing,photoMaskOverlayPreviewMode(overlayMode,showOverlayAlways),overlayColor,overlayOpacity)
            currentCoroutineContext().ensureActive()
            preview=generated
            generated=null
            message=null
        }
        catch(error:CancellationException) { throw error }
        catch(_:Exception) { if(previewRequest==request)message="マスクを表示できませんでした" }
        finally {
            generated?.takeUnless { it.isRecycled }?.recycle()
            if(previewRequest==request)rendering=false
        }
    }
    DisposableEffect(engine) { onDispose { engine.releaseLayerCache() } }
    DisposableEffect(preview) {
        val bitmap=preview
        onDispose { bitmap?.takeUnless { it.isRecycled }?.recycle() }
    }
    val component=draft.components.firstOrNull { it.id==selected }
    if(edit!=null && component!=null) {
        val leaf=component.mask.copy(linked=draft.linked,origin=draft.origin,pose=draft.pose)
        val display=if(selectionEditing) {
            document.copy(selection=null,selectionMask=leaf).preservePhotoEditRegionsFrom(document)
        } else document.copy(layerMasks=document.layerMasks+(layer.key to leaf))
        when(edit) {
            PhotoMaskSetEdit.Frame -> PhotoMaskFrameEditor(source,display,layer,subjectMask,{edit=null},::finish,selectionEditing,::combined)
            PhotoMaskSetEdit.Polygon -> PhotoPolygonMaskEditor(source,display,layer,subjectMask,{edit=null},::finish,selectionEditing,::combined)
            PhotoMaskSetEdit.Brush -> PhotoMaskBrushEditor(source,display,layer,subjectMask,{edit=null},::finish,selectionEditing,::combined)
            null -> Unit
        }
    } else EditorToolSheet(onDismissRequest=onCancel) {
        Column(Modifier.fillMaxWidth().heightIn(max=680.dp).padding(20.dp).testTag("photo-mask-set-editor"),verticalArrangement=Arrangement.spacedBy(8.dp)) {
            EditorPanelTitle("領域の結合")
            Box(Modifier.fillMaxWidth().height(110.dp).testTag("photo-mask-set-preview").semantics { stateDescription=if(preview==null)"準備中" else if(rendering)"更新中" else "表示中" },contentAlignment=Alignment.Center) {
                preview?.let { Image(it.asImageBitmap(),null,Modifier.fillMaxSize().testTag("photo-mask-set-preview-image"),contentScale=ContentScale.Fit) }
                if(preview==null && message==null)CircularProgressIndicator()
                Box(Modifier.align(Alignment.TopEnd).padding(4.dp)) {
                    PhotoMaskOverlayPicker(overlayMode,{overlayMode=it},overlayColor,{overlayColor=it},overlayOpacity,{overlayOpacity=it},showOverlayAlways,{showOverlayAlways=it},true,"photo-mask-set-view",source)
                }
            }
            message?.let { Text(it) }
            Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),horizontalArrangement=Arrangement.spacedBy(6.dp)) {
                draft.components.forEachIndexed { index,area -> key(area.id) {
                    FilterChip(selected=selected==area.id,onClick={selected=area.id},label={Text("${area.operation.symbol}${index+1}")},modifier=Modifier.testTag("photo-mask-set-area-$index").semantics { contentDescription="領域 ${index+1}、${area.operation.label}" })
                } }
                TextButton(onClick={
                    val next=PhotoMaskComponent(PhotoLayerMask(PhotoRegion(.25f,.25f,.75f,.75f)))
                    draft=draft.copy(components=draft.components+next);selected=next.id
                },enabled=draft.components.size<16,modifier=Modifier.testTag("photo-mask-set-add")) { Text("＋ 領域") }
            }
            Column(Modifier.weight(1f,fill=false).verticalScroll(rememberScrollState()).testTag("photo-mask-set-controls"),verticalArrangement=Arrangement.spacedBy(8.dp)) {
                component?.let { area ->
                    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),horizontalArrangement=Arrangement.spacedBy(6.dp)) {
                        PhotoMaskOperation.entries.forEach { operation -> FilterChip(selected=area.operation==operation,onClick={replace(area.copy(operation=operation))},label={Text(operation.label)},modifier=Modifier.testTag("photo-mask-set-operation-${operation.name}")) }
                    }
                    Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.SpaceEvenly) {
                        val index=draft.components.indexOf(area)
                        fun move(destination:Int) { draft=draft.copy(components=draft.components.toMutableList().apply { add(destination,removeAt(index)) }) }
                        TextButton(onClick={move(index-1)},enabled=index>0,modifier=Modifier.testTag("photo-mask-set-previous")) { Text("前へ") }
                        TextButton(onClick={move(index+1)},enabled=index<draft.components.lastIndex,modifier=Modifier.testTag("photo-mask-set-next")) { Text("後へ") }
                        TextButton(onClick={draft=draft.copy(components=draft.components.filterNot { it.id==area.id });selected=draft.components.getOrNull((index-1).coerceAtLeast(0))?.id},modifier=Modifier.testTag("photo-mask-set-delete")) { Text("領域を削除") }
                    }
                    PhotoLayerMaskControls(area.mask,null,null,aspect,onBrush={edit=PhotoMaskSetEdit.Brush},onPolygon={edit=PhotoMaskSetEdit.Polygon},onFrame={edit=PhotoMaskSetEdit.Frame},allowDelete=false,allowSelectionCopy=false,sampleSource=source) { value ->
                        if(value!=null)replace(area.copy(mask=value))
                    }
                }
            }
            EditorPanelActions(onCancel,{onApply(draft)},"photo-mask-set-apply",cancelTag="photo-mask-set-cancel")
        }
    }
}
