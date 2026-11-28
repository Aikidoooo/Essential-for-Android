package jp.essential.app.feature.fastedit

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Composable
internal fun PhotoVersionsSheet(
    document:PhotoDocument,
    onDocumentChange:(PhotoDocument,Boolean)->Unit,
    onAutomaticVersionsChange:(List<PhotoEditVersion>)->Unit,
    onShowOriginal:()->Unit,
    onShowCurrent:()->Unit,
    onDismissRequest:()->Unit
) {
    var selectedKind by rememberSaveable { mutableStateOf(PhotoEditVersionKind.Named) }
    var versionName by rememberSaveable(document.versions.size) { mutableStateOf(nextPhotoVersionName(document.versions)) }
    var copyFromId by rememberSaveable { mutableStateOf<String?>(null) }
    var renameId by remember { mutableStateOf<String?>(null) }
    var renameText by remember { mutableStateOf("") }
    var deleteId by remember { mutableStateOf<String?>(null) }
    var deleteAllNamed by remember { mutableStateOf(false) }
    var deleteAllAutomatic by remember { mutableStateOf(false) }
    val automaticVersions=document.versions.filter { it.kind==PhotoEditVersionKind.Auto }.sortedByDescending { it.createdAt }
    val namedVersions=document.versions.filter { it.kind==PhotoEditVersionKind.Named }.sortedByDescending { it.createdAt }
    val canCreate=runCatching {
        val normalized=normalizePhotoVersionName(versionName)
        namedVersions.none { it.name.equals(normalized,ignoreCase=true) }
    }.getOrDefault(false) && namedVersions.size<MAX_PHOTO_NAMED_VERSIONS

    EditorToolSheet(onDismissRequest=onDismissRequest) {
        Text("バージョン",modifier=Modifier.fillMaxWidth().padding(horizontal=20.dp,vertical=12.dp).testTag("photo-versions-title"))
        Row(Modifier.fillMaxWidth().padding(horizontal=12.dp),horizontalArrangement=Arrangement.spacedBy(8.dp)) {
            TextButton(onClick={onShowOriginal();onDismissRequest()},modifier=Modifier.weight(1f).testTag("photo-version-original")) { Text("元画像") }
            TextButton(onClick={onShowCurrent();onDismissRequest()},modifier=Modifier.weight(1f).testTag("photo-version-current")) { Text("現在") }
        }
        Row(Modifier.fillMaxWidth().padding(horizontal=12.dp),horizontalArrangement=Arrangement.spacedBy(8.dp)) {
            TextButton(onClick={ selectedKind=PhotoEditVersionKind.Auto;copyFromId=null },modifier=Modifier.weight(1f).testTag("photo-versions-auto-tab")) { Text("自動 · ${automaticVersions.size}") }
            TextButton(onClick={ selectedKind=PhotoEditVersionKind.Named },modifier=Modifier.weight(1f).testTag("photo-versions-named-tab")) { Text("名前付き · ${namedVersions.size}") }
        }
        if(selectedKind==PhotoEditVersionKind.Named) {
            Row(Modifier.fillMaxWidth().padding(horizontal=16.dp),verticalAlignment=Alignment.CenterVertically,
                horizontalArrangement=Arrangement.spacedBy(10.dp)) {
                OutlinedTextField(versionName,{ versionName=it },modifier=Modifier.weight(1f).testTag("photo-version-name"),
                    label={ Text(if(copyFromId==null) "名前" else "自動版の名前") },singleLine=true,shape=RoundedCornerShape(16.dp))
                Button(onClick={
                    val next=copyFromId?.let { document.createNamedVersionFrom(it,versionName) } ?: document.createNamedVersion(versionName)
                    onDocumentChange(next,true)
                    copyFromId=null
                    versionName=nextPhotoVersionName(next.versions)
                },enabled=canCreate,modifier=Modifier.testTag("photo-version-create")) { Text("保存") }
            }
            if(namedVersions.isEmpty()) {
                Text("名前付きバージョンはありません",modifier=Modifier.padding(horizontal=20.dp,vertical=18.dp))
            } else {
                TextButton(onClick={deleteAllNamed=true},modifier=Modifier.align(Alignment.End).testTag("photo-version-delete-all-named")) { Text("名前付き版をすべて削除") }
                LazyColumn(Modifier.fillMaxWidth().heightIn(max=420.dp).padding(vertical=8.dp)) {
                    items(namedVersions,key={it.id}) { version ->
                        Row(Modifier.fillMaxWidth().padding(horizontal=12.dp,vertical=2.dp),verticalAlignment=Alignment.CenterVertically) {
                            TextButton(onClick={
                                onDocumentChange(document.restoreVersion(version.id),false)
                                onDismissRequest()
                            },modifier=Modifier.weight(1f).testTag("photo-version-item-${version.id}")) {
                                Text(version.name,maxLines=1,overflow=TextOverflow.Ellipsis)
                            }
                            TextButton(onClick={renameId=version.id;renameText=version.name},modifier=Modifier.testTag("photo-version-rename-${version.id}")) { Text("名前") }
                            TextButton(onClick={deleteId=version.id},modifier=Modifier.testTag("photo-version-delete-${version.id}")) { Text("削除") }
                        }
                    }
                }
            }
        } else {
            if(automaticVersions.isNotEmpty()) {
                TextButton(onClick={deleteAllAutomatic=true},modifier=Modifier.align(Alignment.End).testTag("photo-auto-version-delete-all")) { Text("自動版をすべて削除") }
                LazyColumn(Modifier.fillMaxWidth().heightIn(max=420.dp).padding(vertical=8.dp)) {
                    items(automaticVersions,key={it.id}) { version ->
                        Row(Modifier.fillMaxWidth().padding(horizontal=12.dp,vertical=2.dp),verticalAlignment=Alignment.CenterVertically) {
                            TextButton(onClick={
                                onDocumentChange(document.restoreVersion(version.id),false)
                                onDismissRequest()
                            },modifier=Modifier.weight(1f).testTag("photo-auto-version-item-${version.id}")) {
                                Text(photoVersionTime(version.createdAt),maxLines=1,overflow=TextOverflow.Ellipsis)
                            }
                            TextButton(onClick={
                                copyFromId=version.id
                                selectedKind=PhotoEditVersionKind.Named
                                versionName=nextPhotoVersionName(document.versions)
                            },enabled=namedVersions.size<MAX_PHOTO_NAMED_VERSIONS,modifier=Modifier.testTag("photo-auto-version-save-named-${version.id}")) { Text("名前付き保存") }
                            TextButton(onClick={deleteId=version.id},modifier=Modifier.testTag("photo-auto-version-delete-${version.id}")) { Text("削除") }
                        }
                    }
                }
            } else {
                Text("Autoバージョンはありません",modifier=Modifier.padding(horizontal=20.dp,vertical=18.dp))
            }
        }
    }

    renameId?.let { id ->
        val version=namedVersions.firstOrNull { it.id==id }
        if(version!=null) {
            val valid=runCatching {
                val normalized=normalizePhotoVersionName(renameText)
                namedVersions.none { it.id!=id && it.name.equals(normalized,ignoreCase=true) }
            }.getOrDefault(false)
            AlertDialog(onDismissRequest={renameId=null},title={ Text("名前を変更") },
                text={ OutlinedTextField(renameText,{ renameText=it },modifier=Modifier.fillMaxWidth().testTag("photo-version-rename-input"),singleLine=true) },
                confirmButton={ TextButton(enabled=valid,onClick={ onDocumentChange(document.renameVersion(id,renameText),true);renameId=null },modifier=Modifier.testTag("photo-version-rename-save")) { Text("保存") } },
                dismissButton={ TextButton(onClick={renameId=null}) { Text("キャンセル") } })
        }
    }

    deleteId?.let { id ->
        val version=document.versions.firstOrNull { it.id==id }
        if(version!=null) AlertDialog(onDismissRequest={deleteId=null},
            title={ Text("バージョンを削除") },text={ Text("${if(version.kind==PhotoEditVersionKind.Named) "「${version.name}」" else photoVersionTime(version.createdAt)}を削除しますか？") },
            confirmButton={ TextButton(onClick={
                val next=document.deleteVersion(id)
                onDocumentChange(next,true)
                if(version.kind==PhotoEditVersionKind.Auto)onAutomaticVersionsChange(next.versions.filter { it.kind==PhotoEditVersionKind.Auto })
                deleteId=null
            },modifier=Modifier.testTag(if(version.kind==PhotoEditVersionKind.Auto) "photo-auto-version-delete-confirm" else "photo-version-delete-confirm")) { Text("削除") } },
            dismissButton={ TextButton(onClick={deleteId=null}) { Text("キャンセル") } })
    }

    if(deleteAllAutomatic) AlertDialog(onDismissRequest={deleteAllAutomatic=false},title={ Text("Autoバージョンをすべて削除") },
        text={ Text("保存したAutoバージョンをすべて削除しますか？") },
        confirmButton={ TextButton(onClick={
            val next=document.copy(versions=document.versions.filterNot { it.kind==PhotoEditVersionKind.Auto })
            onDocumentChange(next,true)
            onAutomaticVersionsChange(emptyList())
            deleteAllAutomatic=false
        },modifier=Modifier.testTag("photo-auto-version-delete-all-confirm")) { Text("すべて削除") } },
        dismissButton={ TextButton(onClick={deleteAllAutomatic=false}) { Text("キャンセル") } })

    if(deleteAllNamed) AlertDialog(onDismissRequest={deleteAllNamed=false},title={ Text("名前付きバージョンをすべて削除") },
        text={ Text("すべての名前付きバージョンを削除しますか？") },
        confirmButton={ TextButton(onClick={
            onDocumentChange(document.copy(versions=document.versions.filterNot { it.kind==PhotoEditVersionKind.Named }),true)
            deleteAllNamed=false
        },modifier=Modifier.testTag("photo-version-delete-all-named-confirm")) { Text("すべて削除") } },
        dismissButton={ TextButton(onClick={deleteAllNamed=false}) { Text("キャンセル") } })
}

private fun nextPhotoVersionName(versions:List<PhotoEditVersion>):String {
    val names=versions.filter { it.kind==PhotoEditVersionKind.Named }.map { it.name }.toSet()
    var number=names.size+1
    while("バージョン $number" in names)number++
    return "バージョン $number"
}

private fun photoVersionTime(createdAt:Long)=SimpleDateFormat("yyyy/MM/dd HH:mm",Locale.JAPAN).format(Date(createdAt))
