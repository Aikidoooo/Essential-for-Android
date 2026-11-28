package jp.essential.app.feature.fastedit

import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.media.MediaMetadataRetriever
import android.net.Uri
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import androidx.test.platform.app.InstrumentationRegistry
import jp.essential.app.MainActivity
import jp.essential.app.feature.files.*
import jp.essential.app.ui.theme.EssentialTheme
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import java.io.File
import kotlin.math.abs

class FilmTransitionPreviewIntegrationTest {
    @get:Rule val compose=createEmptyComposeRule()
    private val context=ApplicationProvider.getApplicationContext<Context>()
    private fun source(color:String,temporary:MutableList<File>):ReferencedFile {
        val file=File.createTempFile("film-transition-preview-",".mp4",context.cacheDir).also { temporary+=it }
        FfmpegRunner.execute(context,listOf("-f","lavfi","-i","color=c=$color:s=160x90:r=30","-t","2","-c:v","mpeg4","-q:v","1","-y",file.absolutePath))
        return reference(file)
    }
    private fun reference(file:File)=ReferencedFile(Uri.fromFile(file),file.name,"video/mp4",ReferencedMediaType.Video,file.length(),2000,30f,160,90)
    private fun difference(first:Int,second:Int)=maxOf(abs(Color.red(first)-Color.red(second)),abs(Color.green(first)-Color.green(second)),abs(Color.blue(first)-Color.blue(second)))
    @Test fun allTransitionsBothSelectionsFreezeSourceFadesAndTransformEditorMatchExport()=runBlocking<Unit> {
        val temporary=mutableListOf<File>();val a=source("0xc08040",temporary);val b=source("0x2070d0",temporary)
        val originals=listOf(a,b).map { File(it.uri.path!!).readBytes() }
        val first=FilmClip(a,FastEditSettings(start=.25f,end=.75f,brightness=.5f,saturation=1.5f,volume=0f,contrast=1.4f),transitionMillis=400)
        val second=FilmClip(b,FastEditSettings(start=.125f,end=.875f,speed=1.25f,brightness=-.1f,saturation=.5f,volume=0f,contrast=.6f),
            fades=FilmClipFades(video=FilmSourceFade(250,1750,1000),linked=false))
        val current=mutableStateOf(FilmProject(listOf(first,second)))
        val cursor=mutableLongStateOf(700L)
        val editing=mutableStateOf(false)
        val playback=mutableStateOf(a)
        val assets=FilmTimelineAssets()
        val scenario=ActivityScenario.launch<MainActivity>(Intent(context,MainActivity::class.java))
        val rows=mutableListOf("transition,frozen,selected,time,transform,max_error,allowed,reference,preview,base_gain")
        try {
            scenario.onActivity { activity -> activity.setContent { EssentialTheme(darkTheme=true) {
                val project=current.value;val clip=project.selected
                val frame=filmTransitionFrame(project,cursor.longValue)
                val incoming=frame?.incoming==project.clips.indexOf(clip)
                val sourceTime=filmPreviewSourceMillis(clip.settings,clip.sourceDurationMillis,project.offsetOf(clip.id),cursor.longValue)
                val dummy=FilmVisualLayer(b,x=.8f,y=.8f,scale=.1f,opacity=0f)
                if(editing.value)FilmVisualTransformEditor(playback.value,clip.settings,sourceTime,project,dummy,0,cursor.longValue,null,{}, {})
                else FilmEditWorkspace(playback.value,clip.settings,false,null,{}, {}, {}, {}, {},timelineAssets=assets,
                    requestedPosition=sourceTime,seekSignal=cursor.longValue.toInt(),canvasAspect=project.canvasGeometry().aspect,
                    previewAlpha=frame?.baseAlpha(incoming) ?: 1f,
                    previewShift=frame?.let { filmTransitionShift(it.type,incoming,it.progress).first } ?: 0f,
                    previewShiftY=frame?.let { filmTransitionShift(it.type,incoming,it.progress).second } ?: 0f,
                    videoSourceFade=clip.fades.video,baseFadeGain=clip.freeze?.gain ?: 1f,
                    previewOverlay={ modifier -> FilmOverlayPreview(project,cursor.longValue,false,modifier) })
            } } }
            for(type in FilmTransition.entries.filter { it!=FilmTransition.Cut })for(frozen in listOf(false,true)) {
                val left=first.copy(transition=type,fades=if(frozen)FilmClipFades(video=FilmSourceFade(500,1500,0,800),linked=false) else FilmClipFades())
                val right=if(frozen)second.copy(settings=second.settings.copy(start=0f,end=1f,speed=1f),freeze=FilmFreeze(600,1200,.4f),
                    fades=FilmClipFades(video=FilmSourceFade(0,1200,800),linked=false)) else second
                val project=FilmProject(listOf(left,right))
                val frozenFile=if(frozen)renderFilmFreeze(context,right,preview=true).also { temporary+=File(it.uri.path!!) } else null
                val output=FilmProjectEngine(context).render(project).also { temporary+=it }
                val reader=MediaMetadataRetriever()
                try {
                    reader.setDataSource(output.absolutePath)
                    for(time in listOf(700L,900L))for(selected in listOf(left,right)) {
                        compose.runOnIdle { editing.value=false;current.value=project.copy(selectedId=selected.id);playback.value=if(selected.id==right.id)frozenFile ?: b else a;cursor.longValue=time }
                        val expected=reader.getFrameAtTime(time*1000,MediaMetadataRetriever.OPTION_CLOSEST)!!
                        try {
                            suspend fun check(transform:Boolean) {
                                val transition=filmTransitionFrame(project,time)!!
                                val isIncoming=selected.id==right.id
                                val other=if(isIncoming)left else right
                                fun gain(clip:FilmClip):Float {
                                    val source=filmPreviewSourceMillis(clip.settings,clip.sourceDurationMillis,project.offsetOf(clip.id),time)
                                    return (clip.freeze?.gain ?: 1f)*(clip.fades.video?.gain(source.toDouble()) ?: 1f)
                                }
                                // 黒に近い期待値を、準備前の空フレームで満たしたと誤認しない。
                                compose.waitUntil(10000) {
                                    fun displayed(tag:String)=compose.onAllNodesWithTag(tag).fetchSemanticsNodes().singleOrNull()?.config?.getOrNull(SemanticsProperties.StateDescription)=="映像を表示中"
                                    (transition.weight(isIncoming)*gain(selected)<=0f || displayed("film-preview-content")) &&
                                        (transition.weight(!isIncoming)*gain(other)<=0f || displayed("film-visual-content-${other.id}"))
                                }
                                var maximum=255
                                val references=listOf(.1f,.5f,.9f).map { x -> expected.getPixel((expected.width*x).toInt(),(expected.height*.3f).toInt()) }
                                // プレビューはGL、書き出しはFFmpegのYUV処理で、彩度・輝度の丸めが最大6/255程度ずれる。
                                // 接続の位置ずれは色の全面切替として現れるため、この範囲の許容は幾何判定を弱めない。
                                val allowed=minOf(12,maxOf(6,references.maxOf { maxOf(Color.red(it),Color.green(it),Color.blue(it)) }/6))
                                var actualColors=emptyList<Int>()
                                try { compose.waitUntil(1500) {
                                    val bounds=compose.onNodeWithTag("film-preview-content").fetchSemanticsNode().boundsInWindow
                                    val shot=InstrumentationRegistry.getInstrumentation().uiAutomation.takeScreenshot()
                                    try {
                                        actualColors=listOf(.1f,.5f,.9f).map { x -> shot.getPixel((bounds.left+bounds.width*x).toInt(),(bounds.top+bounds.height*.3f).toInt()) }
                                        maximum=references.indices.maxOf { difference(references[it],actualColors[it]) }
                                    } finally { shot.recycle() }
                                    maximum<=allowed
                                } } finally {
                                    val gain=compose.onAllNodesWithTag("film-clip-fade-preview").fetchSemanticsNodes().singleOrNull()?.config?.getOrNull(SemanticsProperties.StateDescription) ?: "none"
                                    rows+="${type.name},$frozen,${if(selected.id==left.id)"out" else "in"},$time,$transform,$maximum,$allowed,${references.joinToString("|") { Integer.toHexString(it) }},${actualColors.joinToString("|") { Integer.toHexString(it) }},$gain"
                                }
                            }
                            check(false)
                            if(!frozen && time==900L) { compose.runOnIdle { editing.value=true };check(true);compose.runOnIdle { editing.value=false } }
                        } finally { expected.recycle() }
                    }
                } finally { reader.release() }
                FfmpegRunner.execute(context,listOf("-i",output.absolutePath,"-f","null","-"))
            }
            listOf(a,b).forEachIndexed { index,file -> assertArrayEquals(originals[index],File(file.uri.path!!).readBytes()) }
        } finally {
            File(context.getExternalFilesDir(null),"film-transition-preview.csv").writeText(rows.joinToString("\n"))
            scenario.close();temporary.forEach { it.delete() }
        }
    }
    @Test fun pausedFineSeekAndDirectionReversalKeepTheLatestOverlayFrame() {
        val temporary=mutableListOf<File>();val file=File.createTempFile("film-overlay-clock-",".mp4",context.cacheDir).also { temporary+=it }
        FfmpegRunner.execute(context,listOf("-f","lavfi","-i","nullsrc=s=160x90:r=30","-vf","format=gbrp,geq=r='10+90*T':g=30:b=50","-t","2","-c:v","mpeg4","-q:v","1","-y",file.absolutePath))
        val video=reference(file)
        val initialLayer=FilmVisualLayer(video,settings=FastEditSettings(start=.1f,speed=1.25f,volume=0f),scale=1f)
        val layer=mutableStateOf(initialLayer)
        val project=FilmProject(listOf(FilmClip(video)))
        val position=mutableLongStateOf(0L)
        val reader=MediaMetadataRetriever();reader.setDataSource(file.absolutePath)
        val scenario=ActivityScenario.launch<MainActivity>(Intent(context,MainActivity::class.java))
        try {
            scenario.onActivity { activity -> activity.setContent {
                Box(Modifier.fillMaxSize().safeDrawingPadding(),contentAlignment=Alignment.Center) {
                    FilmOverlayPreview(project.copy(visuals=listOf(layer.value)),position.longValue,false,Modifier.size(320.dp,180.dp).testTag("fine-seek-preview"))
                }
            } }
            fun check(time:Long) {
                val current=layer.value
                val source=filmPreviewSourceMillis(current.settings,2000,current.offsetMillis,time)
                val frame=reader.getFrameAtTime(source*1000,MediaMetadataRetriever.OPTION_CLOSEST)!!
                val target=try { frame.getPixel(80,45) } finally { frame.recycle() }
                compose.waitUntil(10000) {
                    val bounds=compose.onNodeWithTag("fine-seek-preview").fetchSemanticsNode().boundsInWindow
                    val shot=InstrumentationRegistry.getInstrumentation().uiAutomation.takeScreenshot()
                    try { difference(target,shot.getPixel(bounds.center.x.toInt(),bounds.center.y.toInt()))<=4 } finally { shot.recycle() }
                }
            }
            check(0)
            for(time in listOf(400L,450L,500L)) { compose.runOnIdle { position.longValue=time };compose.waitForIdle() }
            check(500)
            compose.runOnIdle { position.longValue=450 };check(450)
            for(time in listOf(1100L,300L,600L)) { compose.runOnIdle { position.longValue=time };compose.waitForIdle() }
            check(600)
            // 再生位置と素材URIを固定したまま設定だけ変え、同じプレーヤーの時計更新を確かめる。
            compose.runOnIdle { layer.value=initialLayer.copy(settings=initialLayer.settings.copy(start=.3f,speed=.5f)) }
            check(600)
            compose.runOnIdle { layer.value=initialLayer.copy(settings=initialLayer.settings.copy(start=.2f,speed=1.75f)) }
            compose.runOnIdle { layer.value=initialLayer.copy(offsetMillis=100,settings=initialLayer.settings.copy(start=.15f,speed=.8f)) }
            check(600)
            compose.runOnIdle { layer.value=initialLayer }
            check(600)
        } finally { scenario.close();reader.release();temporary.forEach { it.delete() } }
    }
}
