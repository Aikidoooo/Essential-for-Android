package jp.essential.app.feature.fastedit

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Color
import android.net.Uri
import android.media.MediaMetadataRetriever
import androidx.activity.compose.setContent
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import androidx.test.platform.app.InstrumentationRegistry
import jp.essential.app.MainActivity
import jp.essential.app.core.withMetadataRetriever
import jp.essential.app.feature.files.*
import jp.essential.app.ui.theme.EssentialTheme
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import java.io.File

class FilmVisualKeyframesIntegrationTest {
    @get:Rule val compose=createEmptyComposeRule()
    private val context=ApplicationProvider.getApplicationContext<Context>()
    private fun fixture():Triple<File,File,FilmProject> {
        val video=File(context.cacheDir,"keys-${System.nanoTime()}.mp4")
        FfmpegRunner.execute(context,listOf("-f","lavfi","-i","color=c=blue:s=320x180:r=30","-t","3","-c:v","mpeg4","-y",video.absolutePath))
        val image=File(context.cacheDir,"keys-${System.nanoTime()}.png")
        val bitmap=Bitmap.createBitmap(40,40,Bitmap.Config.ARGB_8888).apply { eraseColor(Color.RED) }
        try { image.outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG,100,it) } } finally { bitmap.recycle() }
        val base=ReferencedFile(Uri.fromFile(video),video.name,"video/mp4",ReferencedMediaType.Video,video.length(),3000,30f,320,180)
        val layerFile=ReferencedFile(Uri.fromFile(image),image.name,"image/png",ReferencedMediaType.Image,image.length(),0,0f,40,40)
        return Triple(video,image,FilmProject(listOf(FilmClip(base)),visuals=listOf(FilmVisualLayer(layerFile,offsetMillis=500,imageDurationMillis=2000,x=.2f,y=.3f,scale=.2f))))
    }
    @Test fun fiveExportedCurvesHaveDistinctPositionsAndHoldJumpsAtRightKey()=runBlocking<Unit> {
        val (video,image,initial)=fixture();var output:File?=null
        try {
            val bytes=image.readBytes()
            val curves=listOf(FilmKeyframeCurve.Linear,FilmKeyframeCurve.Smooth,FilmKeyframeCurve.EaseIn,FilmKeyframeCurve.EaseOut,FilmKeyframeCurve.Hold)
            val layers=curves.mapIndexed { index,curve ->
                val y=(index+.5f)/5
                FilmVisualLayer(initial.visuals.single().file,imageDurationMillis=1500,id="curve-$index",keyframes=listOf(
                    FilmVisualKeyframe(0,FilmVisualPose(.2f,y,.1f,1f),curve),FilmVisualKeyframe(1200,FilmVisualPose(.8f,y,.1f,.6f))))
            }
            output=FilmProjectEngine(context).render(initial.copy(visuals=layers))
            withMetadataRetriever { retriever ->
                retriever.setDataSource(output.absolutePath)
                for(time in listOf(300L,1200L)) {
                    val frame=retriever.getFrameAtTime(time*1000,MediaMetadataRetriever.OPTION_CLOSEST)!!
                    try {
                        layers.forEachIndexed { index,layer ->
                            val pose=layer.poseAt(time);val row=(pose.y*180).toInt()
                            val red=(0 until 320).filter { Color.red(frame.getPixel(it,row))>70 }
                            assertTrue("${curves[index]}の表示",red.isNotEmpty())
                            assertEquals("${curves[index]}の位置、時刻=$time",pose.x*320.0,(red.first()+red.last())/2.0,6.0)
                            assertEquals("${curves[index]}の透明度",pose.opacity*255.0,Color.red(frame.getPixel((pose.x*320).toInt(),row)).toDouble(),25.0)
                        }
                    } finally { frame.recycle() }
                }
            }
            FfmpegRunner.execute(context,listOf("-i",output.absolutePath,"-f","null","-"))
            assertArrayEquals(bytes,image.readBytes())
        } finally { output?.delete();video.delete();image.delete() }
    }
    @Test fun staticAndAnimatedRotationKeepAspectCenterDirectionAndFullDecode()=runBlocking<Unit> {
        val (video,image,initial)=fixture();val outputs=mutableListOf<File>()
        val bitmap=Bitmap.createBitmap(80,40,Bitmap.Config.ARGB_8888)
        android.graphics.Canvas(bitmap).apply {
            drawColor(Color.RED)
            drawRect(40f,0f,80f,40f,android.graphics.Paint().apply { color=Color.YELLOW })
        }
        try { image.outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG,100,it) } } finally { bitmap.recycle() }
        val bytes=image.readBytes()
        val reference=initial.visuals.single().file.copy(widthPixels=80,heightPixels=40)
        val moving=File(context.cacheDir,"rotation-${System.nanoTime()}.mp4")
        try {
            FfmpegRunner.execute(context,listOf("-loop","1","-i",image.absolutePath,"-t","1.8","-r","30","-c:v","mpeg4","-y",moving.absolutePath))
            val movingReference=ReferencedFile(Uri.fromFile(moving),moving.name,"video/mp4",ReferencedMediaType.Video,moving.length(),1800,30f,80,40)
            val fixed=FilmVisualLayer(reference,offsetMillis=300,imageDurationMillis=1800,scale=.3f,rotation=45f)
            val animated=fixed.copy(rotation=0f,keyframes=listOf(FilmVisualKeyframe(0,FilmVisualPose(scale=.3f,rotation=0f),FilmKeyframeCurve.Smooth),FilmVisualKeyframe(1200,FilmVisualPose(scale=.3f,rotation=90f))))
            for(layer in listOf(fixed,animated,fixed.copy(file=movingReference))) {
                val output=FilmProjectEngine(context).render(initial.copy(visuals=listOf(layer))).also { outputs+=it }
                withMetadataRetriever { retriever ->
                    retriever.setDataSource(output.absolutePath)
                    for(time in listOf(0L,300L,600L,1200L)) {
                        val frame=retriever.getFrameAtTime((300+time)*1000,MediaMetadataRetriever.OPTION_CLOSEST)!!
                        try {
                            val angle=Math.toRadians(layer.poseAt(time).rotation.toDouble())
                            val points=mutableListOf<Pair<Int,Int>>()
                            for(y in 0 until 180)for(x in 0 until 320) {
                                val color=frame.getPixel(x,y)
                                if(Color.red(color)>100 && Color.blue(color)<100)points+=x to y
                            }
                            assertTrue(points.isNotEmpty())
                            val minX=points.minOf { it.first };val maxX=points.maxOf { it.first };val minY=points.minOf { it.second };val maxY=points.maxOf { it.second }
                            assertEquals(160.0,(minX+maxX)/2.0,3.0);assertEquals(90.0,(minY+maxY)/2.0,3.0)
                            assertEquals(96*kotlin.math.abs(kotlin.math.cos(angle))+48*kotlin.math.abs(kotlin.math.sin(angle)),(maxX-minX+1).toDouble(),5.0)
                            assertEquals(96*kotlin.math.abs(kotlin.math.sin(angle))+48*kotlin.math.abs(kotlin.math.cos(angle)),(maxY-minY+1).toDouble(),5.0)
                            val left=frame.getPixel((160-24*kotlin.math.cos(angle)).toInt(),(90-24*kotlin.math.sin(angle)).toInt())
                            val right=frame.getPixel((160+24*kotlin.math.cos(angle)).toInt(),(90+24*kotlin.math.sin(angle)).toInt())
                            assertTrue(Color.red(left)>150 && Color.green(left)<80)
                            assertTrue(Color.red(right)>150 && Color.green(right)>150)
                        } finally { frame.recycle() }
                    }
                }
                FfmpegRunner.execute(context,listOf("-i",output.absolutePath,"-f","null","-"))
            }
            assertArrayEquals(bytes,image.readBytes())
        } finally { outputs.forEach { it.delete() };video.delete();image.delete();moving.delete() }
    }
    @Test fun exportedFramesMoveResizeAndBlendAtSharedKeyTimes()=runBlocking<Unit> {
        val (video,image,initial)=fixture();var output:File?=null
        try {
            val keys=listOf(FilmVisualKeyframe(0,FilmVisualPose(.2f,.3f,.2f,1f)),FilmVisualKeyframe(1000,FilmVisualPose(.8f,.7f,.4f,.5f)),FilmVisualKeyframe(2000,FilmVisualPose(.5f,.5f,.2f,1f)))
            val layer=initial.visuals.single().copy(opacity=0f,keyframes=keys)
            val original=image.readBytes()
            output=FilmProjectEngine(context).render(initial.copy(visuals=listOf(layer)))
            withMetadataRetriever { retriever ->
                retriever.setDataSource(output.absolutePath)
                for(time in listOf(600L,1000L,1400L,2000L)) {
                    val frame=retriever.getFrameAtTime(time*1000,MediaMetadataRetriever.OPTION_CLOSEST)!!
                    try {
                        val pose=layer.poseAt(time-500);val x=(pose.x*320).toInt().coerceIn(0,319);val y=(pose.y*180).toInt().coerceIn(0,179)
                        val center=frame.getPixel(x,y)
                        assertEquals("時間=$time 赤",(255*pose.opacity).toDouble(),Color.red(center).toDouble(),35.0)
                        assertEquals("時間=$time 青",(255*(1-pose.opacity)).toDouble(),Color.blue(center).toDouble(),35.0)
                        val red=(0 until 320).filter { Color.red(frame.getPixel(it,y))>70 }
                        assertTrue("時間=$time のレイヤー",red.isNotEmpty())
                        assertEquals("時間=$time の位置",pose.x*320.0,(red.first()+red.last())/2.0,10.0)
                        assertEquals("時間=$time の幅",pose.scale*320.0,(red.last()-red.first()+1).toDouble(),12.0)
                    } finally { frame.recycle() }
                }
                for(time in listOf(200000L,2800000L)) { val frame=retriever.getFrameAtTime(time,MediaMetadataRetriever.OPTION_CLOSEST)!!;try { assertTrue(Color.red(frame.getPixel(160,90))<20) } finally { frame.recycle() } }
            }
            FfmpegRunner.execute(context,listOf("-i",output.absolutePath,"-f","null","-"))
            assertArrayEquals(original,image.readBytes())
        } finally { output?.delete();video.delete();image.delete() }
    }
    @Test fun editorDraftUndoAndNewLegacySaveKeepKeyframeData()=runBlocking<Unit> {
        val (video,image,initial)=fixture();var latest=initial;var saved:EditorProjectEntry?=null
        val scenario=ActivityScenario.launch<MainActivity>(Intent(context,MainActivity::class.java))
        fun progress(tag:String,value:Float) { compose.onNodeWithTag(tag).performScrollTo().performSemanticsAction(SemanticsActions.SetProgress) { it(value) } }
        try {
            scenario.onActivity { activity -> activity.setContent { EssentialTheme(darkTheme=true) { FilmProjectWorkspace(initial.selected.file,{},initial) { latest=it } } } }
            compose.onNodeWithContentDescription("レイヤー").performScrollTo().performClick()
            progress("film-visual-rotation",15f)
            compose.onNodeWithTag("film-keyframe-add").performScrollTo().performClick()
            compose.onNodeWithTag("film-keyframe-curve-Smooth").performScrollTo().performClick()
            progress("film-keyframe-time",1000f);progress("film-visual-x",.8f);progress("film-visual-y",.7f);progress("film-visual-scale",.4f);progress("film-visual-opacity",.5f)
            compose.onNodeWithTag("film-keyframe-curve-EaseOut").performScrollTo().performClick()
            progress("film-visual-x",.8f);progress("film-visual-rotation",45f)
            compose.onNodeWithContentDescription("90°回転").performScrollTo().assertIsDisplayed()
            compose.waitForIdle()
            compose.onNodeWithText("45°").assertExists()
            val rotationShot=InstrumentationRegistry.getInstrumentation().uiAutomation.takeScreenshot()
            try { File(context.getExternalFilesDir(null),"film-rotation-panel.png").outputStream().use { rotationShot.compress(Bitmap.CompressFormat.PNG,100,it) } } finally { rotationShot.recycle() }
            compose.runOnIdle { assertTrue(latest.visuals.single().keyframes.isEmpty()) }
            compose.onNodeWithTag("film-visual-apply").performClick()
            compose.runOnIdle { assertEquals(2,latest.visuals.single().keyframes.size);assertEquals(.8f,latest.visuals.single().poseAt(1000).x,.0001f);assertEquals(FilmKeyframeCurve.Smooth,latest.visuals.single().keyframes.first().curve);assertEquals(FilmKeyframeCurve.EaseOut,latest.visuals.single().keyframes.last().curve) }
            val expected=latest.visuals.single().keyframes
            compose.runOnIdle { assertEquals(45f,latest.visuals.single().poseAt(1000).rotation,0f) }
            compose.onNodeWithTag("film-visual-rotation-${initial.visuals.single().id}").assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription,"45.0"))
            compose.waitUntil(8000) { compose.onAllNodesWithTag("film-visual-content-${initial.visuals.single().id}").fetchSemanticsNodes().any { it.config[SemanticsProperties.StateDescription]=="映像を表示中" } }
            val screenshot=InstrumentationRegistry.getInstrumentation().uiAutomation.takeScreenshot()
            try { File(context.getExternalFilesDir(null),"film-keyframes-20261026.png").outputStream().use { screenshot.compress(Bitmap.CompressFormat.PNG,100,it) } } finally { screenshot.recycle() }
            compose.onNodeWithContentDescription("元に戻す").performClick();compose.runOnIdle { assertEquals(initial.visuals,latest.visuals) }
            compose.onNodeWithContentDescription("やり直す").performClick()
            compose.onNodeWithContentDescription("レイヤー").performScrollTo().performClick();progress("film-visual-duration",800f)
            compose.onNodeWithTag("film-visual-controls").performScrollToNode(hasTestTag("film-keyframe-1000"))
            compose.onNodeWithTag("film-keyframe-1000").performScrollTo()
            compose.waitForIdle()
            val panelShot=InstrumentationRegistry.getInstrumentation().uiAutomation.takeScreenshot()
            try { File(context.getExternalFilesDir(null),"film-keyframe-panel-before.png").outputStream().use { panelShot.compress(Bitmap.CompressFormat.PNG,100,it) } } finally { panelShot.recycle() }
            compose.onNodeWithTag("film-keyframe-1000").performClick()
            compose.onNodeWithTag("film-keyframe-remove").assertIsEnabled()
            compose.onNodeWithTag("film-keyframe-remove").performScrollTo().performClick();compose.onNodeWithTag("editor-cancel").performClick()
            compose.runOnIdle { assertEquals(expected,latest.visuals.single().keyframes) }
            saved=EditorProjectStore(context).saveFilm(latest)
            assertEquals(expected,EditorProjectStore(context).load(saved!!.id).film!!.visuals.single().keyframes)
            assertEquals(15f,EditorProjectStore(context).load(saved!!.id).film!!.visuals.single().rotation,0f)
            val manifest=File(context.filesDir,"fast-edit-projects/${saved!!.id}/manifest.json");val json=JSONObject(manifest.readText())
            val keys=json.getJSONObject("payload").getJSONArray("visuals").getJSONObject(0).getJSONArray("keyframes")
            for(index in 0 until keys.length()) { keys.getJSONObject(index).remove("curve");keys.getJSONObject(index).remove("rotation") }
            json.getJSONObject("payload").getJSONArray("visuals").getJSONObject(0).remove("rotation")
            manifest.writeText(json.toString())
            assertTrue(EditorProjectStore(context).load(saved!!.id).film!!.visuals.single().keyframes.all { it.curve==FilmKeyframeCurve.Linear })
            assertTrue(EditorProjectStore(context).load(saved!!.id).film!!.visuals.single().keyframes.all { it.pose.rotation==0f })
            assertEquals(0f,EditorProjectStore(context).load(saved!!.id).film!!.visuals.single().rotation,0f)
            json.getJSONObject("payload").getJSONArray("visuals").getJSONObject(0).remove("keyframes");manifest.writeText(json.toString())
            assertTrue(EditorProjectStore(context).load(saved!!.id).film!!.visuals.single().keyframes.isEmpty())
        } finally { scenario.close();video.delete();image.delete();saved?.let { File(context.filesDir,"fast-edit-projects/${it.id}").deleteRecursively() } }
    }
}
