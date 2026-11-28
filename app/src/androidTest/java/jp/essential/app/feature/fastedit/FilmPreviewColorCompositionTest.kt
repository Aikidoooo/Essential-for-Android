package jp.essential.app.feature.fastedit

import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.media.MediaMetadataRetriever
import android.net.Uri
import androidx.activity.compose.setContent
import androidx.compose.runtime.*
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createEmptyComposeRule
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

class FilmPreviewColorCompositionTest {
    @get:Rule val compose = createEmptyComposeRule()

    @Test fun transformedBaseFrozenFrameAndIndependentVideoColorMatchComposition() = runBlocking<Unit> {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val temporary = mutableListOf<File>()
        fun source(color: String): ReferencedFile {
            val input=File.createTempFile("film-color-composition-", ".mp4",context.cacheDir).also { temporary+=it }
            FfmpegRunner.execute(context,listOf("-f","lavfi","-i","color=c=$color:s=160x90:r=24","-t","2","-c:v","mpeg4","-q:v","1","-y",input.absolutePath))
            return ReferencedFile(Uri.fromFile(input),input.name,"video/mp4",ReferencedMediaType.Video,input.length(),2000,24f,160,90)
        }
        val base=source("0x2090d0");val overlay=source("0xc08040")
        val clip=FilmClip(base, FastEditSettings(brightness=.5f,saturation=1.5f,rotation=1,mirror=true,volume=0f))
        val layer=FilmVisualLayer(overlay,settings=FastEditSettings(brightness=-.3f,saturation=.5f,volume=0f),scale=.6f,opacity=.65f,rotation=25f)
        val project=FilmProject(listOf(clip),visuals=listOf(layer))
        val current=mutableStateOf(project)
        val playback=mutableStateOf(base)
        val emptyAssets=FilmTimelineAssets()
        val scenario=ActivityScenario.launch<MainActivity>(Intent(context,MainActivity::class.java))
        try {
            scenario.onActivity { activity -> activity.setContent { EssentialTheme(darkTheme=true) {
                val value=current.value
                FilmEditWorkspace(playback.value,value.selected.settings,false,null,{}, {}, {}, {}, {},
                    timelineAssets=emptyAssets,requestedPosition=500L,canvasAspect=value.canvasGeometry().aspect,
                    baseFadeGain=value.selected.freeze?.gain ?: 1f,
                    videoSourceFade=value.selected.fades.video,
                    previewOverlay={ modifier -> FilmOverlayPreview(value,500L,false,modifier) })
            } } }
            suspend fun compare(value:FilmProject) {
                val output=FilmProjectEngine(context).render(value).also { temporary+=it }
                val reader=MediaMetadataRetriever()
                val expected=try { reader.setDataSource(output.absolutePath);reader.getFrameAtTime(500000,MediaMetadataRetriever.OPTION_CLOSEST)!! } finally { reader.release() }
                try {
                    File(context.getExternalFilesDir(null),"film-color-composition-expected.png").outputStream().use { expected.compress(android.graphics.Bitmap.CompressFormat.PNG,100,it) }
                    val samples=listOf(.2f to .2f,.5f to .5f,.8f to .8f)
                    var difference=255
                    var lastColors=""
                    try { compose.waitUntil(10000) {
                        val bounds=compose.onNodeWithTag("film-preview-content").fetchSemanticsNode().boundsInWindow
                        val shot=InstrumentationRegistry.getInstrumentation().uiAutomation.takeScreenshot()
                        try {
                            val descriptions=mutableListOf<String>()
                            difference=samples.maxOf { (x,y) ->
                                val target=expected.getPixel((expected.width*x).toInt(),(expected.height*y).toInt())
                                val actual=shot.getPixel((bounds.left+bounds.width*x).toInt(),(bounds.top+bounds.height*y).toInt())
                                descriptions+="$x/$y target=${Integer.toHexString(target)} actual=${Integer.toHexString(actual)}"
                                maxOf(abs(Color.red(target)-Color.red(actual)),abs(Color.green(target)-Color.green(actual)),abs(Color.blue(target)-Color.blue(actual)))
                            }
                            lastColors=descriptions.joinToString("; ")
                        } finally { shot.recycle() }
                        difference<=10
                    } } finally {
                        android.util.Log.i("FilmColorComposition","freeze=${value.selected.freeze!=null} max=$difference $lastColors")
                        val shot=InstrumentationRegistry.getInstrumentation().uiAutomation.takeScreenshot()
                        try { File(context.getExternalFilesDir(null),"film-color-composition-actual.png").outputStream().use { shot.compress(android.graphics.Bitmap.CompressFormat.PNG,100,it) } } finally { shot.recycle() }
                    }
                    android.util.Log.i("FilmColorComposition","freeze=${value.selected.freeze!=null} max=$difference")
                } finally { expected.recycle() }
                FfmpegRunner.execute(context,listOf("-i",output.absolutePath,"-f","null","-"))
            }
            compare(project)
            val frozen=project.copy(clips=listOf(clip.copy(freeze=FilmFreeze(500,1000,.5f))))
            val frozenFile=renderFilmFreeze(context,frozen.selected,preview=true)
            temporary+=File(frozenFile.uri.path!!)
            compose.runOnIdle { playback.value=frozenFile;current.value=frozen }
            compare(frozen)
            val faded=project.copy(clips=listOf(clip.copy(fades=FilmClipFades(video=FilmSourceFade(0,2000,1000),linked=false))))
            compose.runOnIdle { playback.value=base;current.value=faded }
            compare(faded)
        } finally { scenario.close();temporary.forEach { it.delete() } }
    }
}
