package jp.essential.app.feature.fastedit

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import android.media.MediaMetadataRetriever
import android.net.Uri
import androidx.test.core.app.ApplicationProvider
import jp.essential.app.core.withMetadataRetriever
import jp.essential.app.feature.files.*
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import java.io.File

class FilmCompositionEngineTest {
    private val context=ApplicationProvider.getApplicationContext<Context>()
    @Test fun transformedVideoUsesRenderedCropAspectWithoutSourceDimensions() = runBlocking<Unit> {
        val files = mutableListOf<File>()
        try {
            val base = video("blue", 1500, files)
            val overlay = File(context.cacheDir, "composition-square-${System.nanoTime()}.mp4").also(files::add)
            FfmpegRunner.execute(context, listOf(
                "-f", "lavfi", "-i", "color=c=red:s=160x160:r=30", "-t", "1",
                "-c:v", "mpeg4", "-y", overlay.absolutePath,
            ))
            val source = ReferencedFile(Uri.fromFile(overlay), overlay.name, "video/mp4",
                ReferencedMediaType.Video, overlay.length(), 1000, 30f)
            val layer = FilmVisualLayer(
                source, offsetMillis = 0, scale = .5f, rotation = 1f,
                settings = FastEditSettings(manualCrop = FilmManualCrop(bottom = .5f)),
            )
            val project = FilmProject(listOf(FilmClip(base)), visuals = listOf(layer))
            val output = FilmProjectEngine(context).render(project).also(files::add)
            withMetadataRetriever { retriever ->
                retriever.setDataSource(output.absolutePath)
                val frame = requireNotNull(retriever.getFrameAtTime(500_000, MediaMetadataRetriever.OPTION_CLOSEST))
                try {
                    assertTrue(Color.red(frame.getPixel(80, 60)) > 200)
                    assertTrue(Color.blue(frame.getPixel(80, 70)) > 200)
                } finally {
                    frame.recycle()
                }
            }
        } finally {
            files.forEach { it.delete() }
        }
    }

    private fun video(color:String,millis:Long,files:MutableList<File>):ReferencedFile {
        val file=File(context.cacheDir,"composition-${System.nanoTime()}.mp4").also { files+=it }
        FfmpegRunner.execute(context,listOf("-f","lavfi","-i","color=c=$color:s=160x90:r=30","-t",String.format(java.util.Locale.ROOT,"%.3f",millis/1000.0),"-c:v","mpeg4","-q:v","2","-y",file.absolutePath))
        return ReferencedFile(Uri.fromFile(file),file.name,"video/mp4",ReferencedMediaType.Video,file.length(),millis,30f,160,90)
    }
    @Test fun overlapLimitsSplitsAndTouchTimeMappingStayConsistent() {
        val (source,file)=FilmEditFixture.video(context)
        try {
            val first=FilmClip(file,transition=FilmTransition.Dissolve,transitionMillis=600)
            val next=FilmClip(file)
            val original=FilmProject(listOf(first,next))
            val split=original.split(1500)
            assertEquals(original.durationMillis,split.durationMillis)
            assertEquals(FilmTransition.Cut,split.clips.first().transition)
            assertEquals(FilmTransition.Dissolve,split.clips[1].transition)
            val short=FilmClip(file.copy(durationMillis=120),transition=FilmTransition.Dissolve,transitionMillis=999)
            val bounded=FilmProject(listOf(short,next))
            assertEquals(60L,bounded.overlapAfter(0));assertEquals(60L,bounded.offsetOf(next.id))
            val tooShort=bounded.copy(clips=listOf(short.copy(settings=FastEditSettings(speed=4f)),next))
            assertEquals(0L,tooShort.overlapAfter(0))
            val frame=filmTransitionFrame(original,2700)!!
            assertEquals(.5f,frame.progress,.001f);assertEquals(.5f,frame.audioWeight(true),.001f)
            val black=frame.copy(type=FilmTransition.FadeBlack)
            assertEquals(0f,black.weight(false),0f);assertEquals(0f,black.weight(true),0f)
            assertEquals(.5f,black.audioWeight(true),0f)
        } finally { source.delete() }
    }
    @Test fun transitionsOverlapTimeAndRenderDifferentBoundaryFrames()=runBlocking<Unit> {
        val files=mutableListOf<File>()
        try {
            val blue=video("blue",1500,files);val red=video("red",1500,files)
            for(transition in listOf(FilmTransition.Dissolve,FilmTransition.FadeBlack,FilmTransition.SlideLeft)) {
                val first=FilmClip(blue,transition=transition,transitionMillis=600)
                val second=FilmClip(red)
                val project=FilmProject(listOf(first,second))
                assertEquals(2400L,project.durationMillis);assertEquals(900L,project.offsetOf(second.id))
                val output=FilmProjectEngine(context).render(project).also { files+=it }
                withMetadataRetriever { retriever ->
                    retriever.setDataSource(output.absolutePath)
                    assertTrue(retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)!!.toLong() in 2350..2470)
                    val boundary=retriever.getFrameAtTime(1200000,MediaMetadataRetriever.OPTION_CLOSEST)!!
                    val pixel=boundary.getPixel(80,45)
                    when(transition) {
                        FilmTransition.Dissolve -> { assertTrue(Color.red(pixel)>65);assertTrue(Color.blue(pixel)>65) }
                        FilmTransition.FadeBlack -> {
                            output.copyTo(File(context.getExternalFilesDir(null),"film-fadeblack-diagnostic.mp4"),overwrite=true)
                            assertTrue("暗転の中央色=${Integer.toHexString(pixel)}",Color.red(pixel)+Color.green(pixel)+Color.blue(pixel)<65)
                        }
                        FilmTransition.SlideLeft -> { assertTrue(Color.blue(boundary.getPixel(10,45))>180);assertTrue(Color.red(boundary.getPixel(145,45))>180) }
                        else -> error("想定外の接続")
                    }
                    boundary.recycle()
                }
                FfmpegRunner.execute(context,listOf("-i",output.absolutePath,"-f","null","-"))
            }
        } finally { files.forEach { it.delete() } }
    }
    @Test fun timedTextImageAndVideoLayersReachExportAndSavedProject()=runBlocking<Unit> {
        val files=mutableListOf<File>();var saved:EditorProjectEntry?=null
        try {
            val base=video("blue",1500,files);val red=video("red",600,files)
            val png=File(context.cacheDir,"composition-${System.nanoTime()}.png").also { files+=it }
            val green=Bitmap.createBitmap(32,32,Bitmap.Config.ARGB_8888).apply { eraseColor(Color.GREEN) }
            png.outputStream().use { green.compress(Bitmap.CompressFormat.PNG,100,it) };green.recycle()
            val image=ReferencedFile(Uri.fromFile(png),png.name,"image/png",ReferencedMediaType.Image,png.length(),widthPixels=32,heightPixels=32)
            val title=FilmTitle("TEST",1100,1400,size=.15f,y=.8f)
            val project=FilmProject(listOf(FilmClip(base)),titles=listOf(title),visuals=listOf(
                FilmVisualLayer(red,offsetMillis=400,scale=.5f),FilmVisualLayer(image,imageDurationMillis=1500,x=.1f,y=.1f,scale=.2f,opacity=.5f)))
            val output=FilmProjectEngine(context).render(project).also { files+=it }
            withMetadataRetriever { retriever ->
                retriever.setDataSource(output.absolutePath)
                val early=retriever.getFrameAtTime(100000,MediaMetadataRetriever.OPTION_CLOSEST)!!
                val middle=retriever.getFrameAtTime(700000,MediaMetadataRetriever.OPTION_CLOSEST)!!
                val late=retriever.getFrameAtTime(1200000,MediaMetadataRetriever.OPTION_CLOSEST)!!
                assertTrue(Color.blue(early.getPixel(80,45))>200)
                assertTrue(Color.red(middle.getPixel(80,45))>200)
                assertTrue(Color.blue(late.getPixel(80,45))>200)
                val corner=late.getPixel(16,3);assertTrue(Color.green(corner)>80 && Color.blue(corner)>80)
                fun whitePixels(bitmap:Bitmap):Int { var count=0;for(y in 50 until bitmap.height)for(x in 0 until bitmap.width) { val p=bitmap.getPixel(x,y);if(Color.red(p)>190 && Color.green(p)>190 && Color.blue(p)>190)count++ };return count }
                assertEquals(0,whitePixels(early));assertTrue(whitePixels(late)>15)
                listOf(early,middle,late).forEach { it.recycle() }
            }
            FfmpegRunner.execute(context,listOf("-i",output.absolutePath,"-f","null","-"))
            saved=EditorProjectStore(context).saveFilm(project)
            val restored=EditorProjectStore(context).load(saved.id).film!!
            assertEquals(project.titles,restored.titles);assertEquals(project.visuals.map { it.offsetMillis },restored.visuals.map { it.offsetMillis })
            assertEquals(project.visuals.map { it.opacity },restored.visuals.map { it.opacity })
            assertTrue(restored.visuals.all { it.file.uri!=red.uri && it.file.uri!=image.uri })
            val manifest=File(context.filesDir,"fast-edit-projects/${saved.id}/manifest.json")
            val legacy=org.json.JSONObject(manifest.readText())
            val payload=legacy.getJSONObject("payload")
            payload.remove("titles");payload.remove("visuals")
            payload.getJSONArray("clips").getJSONObject(0).apply { remove("transition");remove("transitionMillis") }
            manifest.writeText(legacy.toString())
            val oldProject=EditorProjectStore(context).load(saved.id).film!!
            assertTrue(oldProject.titles.isEmpty());assertTrue(oldProject.visuals.isEmpty())
            assertEquals(FilmTransition.Cut,oldProject.clips.first().transition)
        } finally { files.forEach { it.delete() };saved?.let { File(context.filesDir,"fast-edit-projects/${it.id}").deleteRecursively() } }
    }
}
