package jp.essential.app.feature.fastedit

import android.content.Context
import android.content.Intent
import android.graphics.BitmapFactory
import androidx.activity.compose.setContent
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import jp.essential.app.MainActivity
import jp.essential.app.feature.files.ReferencedMediaType
import jp.essential.app.ui.theme.EssentialTheme
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import java.io.File
import java.util.UUID

class EditorProjectStoreTest {
    @get:Rule val compose=createEmptyComposeRule()
    private val context=ApplicationProvider.getApplicationContext<Context>()
    private fun folder(entry:EditorProjectEntry)=File(context.filesDir,"fast-edit-projects/${entry.id}")
    @Test fun photoProjectRetainsMaskLayersCurvesAndMediaAfterOriginalIsUnavailable()=runBlocking<Unit> {
        val (original,file)=PhotoEditFixture.file(context)
        val mask=PhotoEditFixture.mask(640,420)
        var saved:EditorProjectEntry?=null
        val engine=PhotoEditEngine(context)
        try {
            val redCurve=PhotoCurve.fromControlPoints(listOf(PhotoCurvePoint(0f,0f),PhotoCurvePoint(.18f,.42f),PhotoCurvePoint(.61f,.87f),PhotoCurvePoint(1f,1f)))
            val subjectCurves=PhotoCurves(red=redCurve,parametric=PhotoParametricCurve(shadows=.25f,darks=-.1f,lights=.6f,highlights=-.2f))
            val imageLayer=PhotoImageLayer(file,opacity=.7f,blend=PhotoBlendMode.Screen)
            val document=PhotoDocument(subject=PhotoAdjustments(exposure=.5f,curves=subjectCurves),
                strokes=listOf(PhotoStroke(listOf(PhotoPoint(.2f,.3f)),.02f,android.graphics.Color.WHITE)),texts=listOf(PhotoText("保存確認")),
                imageLayers=listOf(imageLayer),rating=4,reviewFlag=PhotoReviewFlag.Picked,
                metadata=PhotoMetadata("題名 <&>","説明\n確認","© Essential",listOf("風景","夜景")),
                lockedLayers=setOf("image:${imageLayer.id}"))
            val entry=EditorProjectStore(context).savePhoto(file,document,mask); saved=entry
            assertEquals(2,folder(entry).listFiles()!!.count { it.extension=="bin" })
            assertTrue(original.isFile)
            val before=engine.load(file)
            val expected=engine.render(before,document,mask)
            val lockless=engine.render(before,document.copy(lockedLayers=emptySet()),mask)
            val reviewless=engine.render(before,document.copy(rating=0,reviewFlag=PhotoReviewFlag.Unflagged),mask)
            val metadataFree=engine.render(before,document.copy(metadata=null),mask)
            assertTrue("ロック状態やProject metadataは書き出し画素を変えない",expected.sameAs(lockless) && expected.sameAs(reviewless) && expected.sameAs(metadataFree))
            original.delete()
            val restored=EditorProjectStore(context).load(entry.id)
            assertNotNull(restored.mask);assertEquals(document.all,restored.photo!!.all);assertEquals(document.subject,restored.photo.subject)
            assertEquals(redCurve.controlPoints,restored.photo.subject.curves.red.controlPoints)
            assertEquals(subjectCurves.parametric,restored.photo.subject.curves.parametric)
            assertEquals(document.texts,restored.photo.texts);assertEquals(document.strokes,restored.photo.strokes)
            assertEquals(4,restored.photo.rating);assertEquals(PhotoReviewFlag.Picked,restored.photo.reviewFlag)
            assertEquals(document.metadata,restored.photo.metadata)
            assertEquals(document.lockedLayers,restored.photo.lockedLayers)
            val loaded=engine.load(restored.file);val loadedMask=engine.load(restored.mask!!)
            val actual=engine.render(loaded,restored.photo,loadedMask)
            assertTrue(expected.sameAs(actual))
            listOf(before,expected,lockless,reviewless,metadataFree,loaded,loadedMask,actual).forEach { it.recycle() }
            assertTrue(EditorProjectStore(context).entries().any { it.id==entry.id })

            val manifestFile=File(folder(entry),"manifest.json")
            val manifest=org.json.JSONObject(manifestFile.readText())
            val savedDocument=manifest.getJSONObject("payload").getJSONObject("document")
            assertEquals(11,manifest.getInt("version"))
            savedDocument.remove("lockedLayers");manifest.put("version",10);manifestFile.writeText(manifest.toString())
            assertTrue(EditorProjectStore(context).load(entry.id).photo!!.lockedLayers.isEmpty())
            savedDocument.remove("metadata");manifest.put("version",9);manifestFile.writeText(manifest.toString())
            val legacyMetadata=EditorProjectStore(context).load(entry.id).photo!!
            assertEquals(4,legacyMetadata.rating);assertNull(legacyMetadata.metadata)
            savedDocument.remove("rating");savedDocument.remove("reviewFlag");manifest.put("version",8);manifestFile.writeText(manifest.toString())
            val legacyReview=EditorProjectStore(context).load(entry.id).photo!!
            assertEquals(0,legacyReview.rating);assertEquals(PhotoReviewFlag.Unflagged,legacyReview.reviewFlag)
            manifest.put("version",10);manifest.getJSONObject("payload").getJSONObject("document").put("rating",document.rating).put("reviewFlag",document.reviewFlag.name)
                .put("metadata",org.json.JSONObject().put("title",document.metadata!!.title).put("caption",document.metadata.caption)
                    .put("copyright",document.metadata.copyright).put("keywords",org.json.JSONArray(document.metadata.keywords)))
            listOf("all","subject","background").forEach { savedDocument.getJSONObject(it).remove("curveControlPoints") }
            savedDocument.getJSONObject("subject").remove("parametricCurve")
            manifestFile.writeText(manifest.toString())
            val legacy=EditorProjectStore(context).load(entry.id).photo!!
            assertEquals(redCurve.values,legacy.subject.curves.red.values)
            assertEquals(5,legacy.subject.curves.red.controlPoints.size)
            assertEquals(PhotoParametricCurve(),legacy.subject.curves.parametric)
        } finally { mask.recycle();engine.releaseLayerCache();original.delete();saved?.let { folder(it).deleteRecursively() } }
    }
    @Test fun photoNamedVersionsPersistWithoutRecursionAndRestoreRenderedPixels()=runBlocking<Unit> {
        val (original,file)=PhotoEditFixture.file(context)
        val store=EditorProjectStore(context)
        val engine=PhotoEditEngine(context)
        var saved:EditorProjectEntry?=null
        var source:android.graphics.Bitmap?=null
        var expected:android.graphics.Bitmap?=null
        var reopened:android.graphics.Bitmap?=null
        var actual:android.graphics.Bitmap?=null
        try {
            val baseline=PhotoDocument(all=PhotoAdjustments(exposure=.35f),imageLayers=listOf(PhotoImageLayer(file,scale=.2f)),rating=4,metadata=PhotoMetadata(title="暖色版"))
            val first=baseline.createNamedVersion("暖色",createdAt=1000L)
            val current=first.copy(all=PhotoAdjustments(exposure=-.4f)).createNamedVersion("夜景",createdAt=2000L)
            val firstId=current.versions.first().id
            source=engine.load(file);expected=engine.render(source!!,baseline)
            saved=store.savePhoto(file,current)
            assertEquals(1,folder(saved!!).listFiles()!!.count { it.extension=="bin" })
            val manifest=org.json.JSONObject(File(folder(saved!!),"manifest.json").readText())
            assertEquals(13,manifest.getInt("version"))
            val storedVersions=manifest.getJSONObject("payload").getJSONObject("document").getJSONArray("versions")
            assertEquals(2,storedVersions.length())
            assertEquals(0,storedVersions.getJSONObject(0).getJSONObject("snapshot").getJSONArray("versions").length())
            original.delete()

            val loaded=store.load(saved!!.id)
            val restored=loaded.photo!!.restoreVersion(firstId)
            assertEquals(listOf("暖色","夜景"),restored.versions.map { it.name })
            assertEquals(baseline.all,restored.all)
            assertEquals(baseline.rating,restored.rating)
            assertEquals(baseline.metadata,restored.metadata)
            assertEquals(current.versions.map { it.id },restored.versions.map { it.id })
            assertEquals(current.versions.map { it.createdAt },restored.versions.map { it.createdAt })
            assertEquals(current.versions.map { it.snapshot.all.exposure },restored.versions.map { it.snapshot.all.exposure })
            assertEquals(current.versions.map { it.snapshot.imageLayers.single().id },restored.versions.map { it.snapshot.imageLayers.single().id })
            assertTrue(restored.versions.all { it.snapshot.versions.isEmpty() })
            reopened=engine.load(loaded.file);actual=engine.render(reopened!!,restored)
            assertTrue("保存した名前付き版の再読込で出力画素が一致する",expected!!.sameAs(actual))
        } finally {
            listOfNotNull(source,expected,reopened,actual).forEach { if(!it.isRecycled)it.recycle() }
            engine.releaseLayerCache();original.delete();saved?.let { folder(it).deleteRecursively() }
        }
    }
    @Test fun filmSnapshotDeduplicatesAssetsAndReopensFromFastEditLibrary()=runBlocking<Unit> {
        val (original,file)=FilmEditFixture.video(context)
        var saved:EditorProjectEntry?=null
        var scenario:ActivityScenario<MainActivity>?=null
        try {
            val enhancement=FilmAudioEnhancement(enabled=true,clarity=.65f,noiseReduction=.8f)
            val first=FilmClip(file,FastEditSettings(end=.5f,speed=2f,contrast=1.4f,videoStabilization=true,audioEnhancement=enhancement,
                clipEffect=FilmClipEffect.Glitch,clipEffectIntensity=63f,manualCrop=FilmManualCrop(.125f,.25f,.875f,1f)))
            val second=FilmClip(file,FastEditSettings(start=.5f))
            val project=FilmProject(listOf(first,second),listOf(FilmAudioTrack(file.copy(type=ReferencedMediaType.Audio),offsetMillis=250,volume=.3f,speed=.5f,audioEnhancement=enhancement)),selectedId=second.id)
            val entry=EditorProjectStore(context).saveFilm(project); saved=entry
            assertEquals(1,folder(entry).listFiles()!!.count { it.extension=="bin" })
            original.delete()
            val restored=EditorProjectStore(context).load(entry.id).film!!
            assertEquals(project.durationMillis,restored.durationMillis);assertEquals(project.selectedId,restored.selectedId)
            assertEquals(project.clips.map { it.settings },restored.clips.map { it.settings });assertEquals(.5f,restored.audio.single().speed,0f)
            assertEquals(enhancement,restored.audio.single().audioEnhancement)
            val result=FilmProjectEngine(context).render(restored)
            assertTrue(result.length()>0);result.delete()
            val manifest=File(folder(entry),"manifest.json")
            val legacy=org.json.JSONObject(manifest.readText())
            val storedClips=legacy.getJSONObject("payload").getJSONArray("clips")
            for(index in 0 until storedClips.length())storedClips.getJSONObject(index).getJSONObject("settings").remove("contrast")
            for(index in 0 until storedClips.length())storedClips.getJSONObject(index).getJSONObject("settings").remove("videoStabilization")
            for(index in 0 until storedClips.length())storedClips.getJSONObject(index).getJSONObject("settings").remove("audioEnhancement")
            for (index in 0 until storedClips.length()) {
                val clipSettings = storedClips.getJSONObject(index).getJSONObject("settings")
                clipSettings.remove("clipEffect")
                clipSettings.remove("clipEffectIntensity")
                clipSettings.remove("manualCrop")
            }
            legacy.getJSONObject("payload").getJSONArray("audio").getJSONObject(0).remove("audioEnhancement")
            manifest.writeText(legacy.toString())
            val legacyProject=EditorProjectStore(context).load(entry.id).film!!
            assertTrue(legacyProject.clips.all { it.settings.contrast==1f && !it.settings.videoStabilization && it.settings.audioEnhancement==FilmAudioEnhancement() })
            assertTrue(legacyProject.clips.all { it.settings.clipEffect == FilmClipEffect.None && it.settings.clipEffectIntensity == 0f })
            assertTrue(legacyProject.clips.all { it.settings.manualCrop == FilmManualCrop() })
            assertEquals(FilmAudioEnhancement(),legacyProject.audio.single().audioEnhancement)
            scenario=ActivityScenario.launch<MainActivity>(Intent(context,MainActivity::class.java))
            scenario.onActivity { activity -> activity.setContent { EssentialTheme(darkTheme=true) { FastEditScreen({}) } } }
            compose.waitUntil(8000) { compose.onAllNodesWithContentDescription("プロジェクトを開く ${file.name}").fetchSemanticsNodes().isNotEmpty() }
            compose.onNodeWithContentDescription("プロジェクトを開く ${file.name}").performScrollTo().performClick()
            compose.waitUntil(8000) { compose.onAllNodesWithTag("film-edit-workspace").fetchSemanticsNodes().isNotEmpty() }
            compose.onNodeWithTag("film-edit-workspace").assertIsDisplayed()
            compose.onNodeWithTag("film-project-clip-1").assertExists()
        } finally { scenario?.close();original.delete();saved?.let { folder(it).deleteRecursively() } }
    }
    @Test fun projectLibraryRenamesAndDuplicatesWithIndependentMedia()=runBlocking<Unit> {
        val (original, file) = FilmEditFixture.video(context)
        val store = EditorProjectStore(context)
        val projectName="複製試験-${UUID.randomUUID().toString().take(8)}"
        val duplicateName="$projectName (コピー)"
        var saved: EditorProjectEntry? = null
        var duplicate: EditorProjectEntry? = null
        var scenario: ActivityScenario<MainActivity>? = null
        try {
            saved = store.saveFilm(FilmProject(listOf(FilmClip(file, FastEditSettings(brightness=.2f, speed=1.5f)))))
            val initial = saved!!
            scenario = ActivityScenario.launch<MainActivity>(Intent(context, MainActivity::class.java))
            scenario.onActivity { activity -> activity.setContent { EssentialTheme(darkTheme=true) { FastEditScreen({}) } } }
            compose.waitUntil(8000) { compose.onAllNodesWithContentDescription("プロジェクト操作 ${file.name}").fetchSemanticsNodes().isNotEmpty() }
            compose.onNodeWithContentDescription("プロジェクト操作 ${file.name}").performScrollTo().performClick()
            compose.onNodeWithText("名前を変更").performClick()
            compose.onNodeWithContentDescription("プロジェクト名入力").performTextReplacement(projectName)
            compose.onNodeWithText("保存").performClick()
            compose.waitUntil(8000) { compose.onAllNodesWithContentDescription("プロジェクト操作 $projectName").fetchSemanticsNodes().isNotEmpty() }

            val originalManifest = File(folder(initial), "manifest.json").readBytes()
            compose.onNodeWithContentDescription("プロジェクト操作 $projectName").performClick()
            compose.onNodeWithText("複製").performClick()
            compose.waitUntil(8000) { compose.onAllNodesWithContentDescription("プロジェクトを開く $duplicateName").fetchSemanticsNodes().isNotEmpty() }

            duplicate = store.entries().single { it.name == duplicateName }
            assertNotEquals(initial.id, duplicate!!.id)
            assertEquals(projectName, store.entries().single { it.id == initial.id }.name)
            assertArrayEquals(originalManifest, File(folder(initial), "manifest.json").readBytes())
            val sourceAssets = folder(initial).listFiles()!!.filter { it.extension == "bin" }.sortedBy { it.name }
            val duplicateAssets = folder(duplicate!!).listFiles()!!.filter { it.extension == "bin" }.sortedBy { it.name }
            assertEquals(sourceAssets.map { it.name }, duplicateAssets.map { it.name })
            sourceAssets.zip(duplicateAssets).forEach { (sourceAsset, duplicateAsset) ->
                assertNotEquals(sourceAsset.canonicalPath, duplicateAsset.canonicalPath)
                assertArrayEquals(sourceAsset.readBytes(), duplicateAsset.readBytes())
            }
            val restored = store.load(duplicate!!.id).film!!
            assertEquals(.2f, restored.clips.single().settings.brightness, 0f)
            assertEquals(1.5f, restored.clips.single().settings.speed, 0f)
            compose.onNodeWithContentDescription("プロジェクトを開く $duplicateName").performScrollTo().performClick()
            compose.waitUntil(8000) { compose.onAllNodesWithTag("film-edit-workspace").fetchSemanticsNodes().isNotEmpty() }
            compose.onNodeWithTag("film-project-clip-0").assertExists()
        } finally {
            scenario?.close()
            original.delete()
            saved?.let { folder(it).deleteRecursively() }
            duplicate?.let { folder(it).deleteRecursively() }
            store.entries().filter { it.name == duplicateName }.forEach { folder(it).deleteRecursively() }
        }
    }
    @Test fun filmClipVisualAndExtractedAudioSpeedLimitsSurviveProjectReload()=runBlocking<Unit> {
        val (original,file)=FilmEditFixture.video(context)
        var saved:EditorProjectEntry?=null
        try {
            val clip=FilmClip(file,FastEditSettings(speed=.1f))
            val visual=FilmVisualLayer(file,offsetMillis=500,settings=FastEditSettings(speed=10f))
            val audio=FilmAudioTrack(file.copy(type=ReferencedMediaType.Audio),speed=10f)
            val project=FilmProject(listOf(clip),audio=listOf(audio),visuals=listOf(visual))
            saved=EditorProjectStore(context).saveFilm(project)
            val restored=EditorProjectStore(context).load(saved.id).film!!
            assertEquals(.1f,restored.clips.single().settings.speed,0f)
            assertEquals(10f,restored.visuals.single().settings.speed,0f)
            assertEquals(10f,restored.audio.single().speed,0f)
            assertEquals(project.durationMillis,restored.durationMillis)
        } finally { original.delete();saved?.let { folder(it).deleteRecursively() } }
    }
    @Test fun photoAutomaticVersionsPersistOutsideProjectLibraryWithIndependentLayerAssets()=runBlocking<Unit> {
        val (original,file)=PhotoEditFixture.file(context)
        val store=EditorProjectStore(context)
        val projectsBefore=store.entries().map { it.id }.toSet()
        try {
            val layer=PhotoImageLayer(file,opacity=.7f)
            val first=PhotoDocument(all=PhotoAdjustments(exposure=.35f),imageLayers=listOf(layer)).createAutomaticVersion(1000L)
            val second=first.snapshot.copy(all=PhotoAdjustments(exposure=-.4f)).createAutomaticVersion(2000L)
            store.saveAutomaticVersions(file.uri,listOf(first,second))

            val restored=store.loadAutomaticVersions(file.uri)
            assertEquals(listOf(1000L,2000L),restored.map { it.createdAt })
            assertTrue(restored.all { it.kind==PhotoEditVersionKind.Auto })
            assertEquals(.35f,restored[0].snapshot.all.exposure,0f)
            assertEquals(-.4f,restored[1].snapshot.all.exposure,0f)
            val restoredAsset=File(requireNotNull(restored[1].snapshot.imageLayers.single().file.uri.path))
            assertArrayEquals(original.readBytes(),restoredAsset.readBytes())
            assertEquals("Auto履歴はProject一覧へ露出しない",projectsBefore,store.entries().map { it.id }.toSet())

            store.saveAutomaticVersions(file.uri,emptyList())
            assertTrue(store.loadAutomaticVersions(file.uri).isEmpty())
        } finally {
            store.saveAutomaticVersions(file.uri,emptyList())
            original.delete()
        }
    }

    @Test fun filmVisualWithoutLinkedMainClipFieldRemainsUnlinked()=runBlocking<Unit> {
        val (original,file)=FilmEditFixture.video(context)
        var saved:EditorProjectEntry?=null
        try {
            val project=FilmProject(listOf(FilmClip(file)),visuals=listOf(FilmVisualLayer(file,offsetMillis=250)))
            val entry=EditorProjectStore(context).saveFilm(project)
            saved=entry
            val folder=folder(entry)
            val manifest=JSONObject(File(folder,"manifest.json").readText(Charsets.UTF_8))
            assertFalse(manifest.getJSONObject("payload").getJSONArray("visuals").getJSONObject(0).has("linkedMainClipId"))
            val restored=EditorProjectStore(context).load(entry.id).film!!
            assertNull(restored.visuals.single().linkedMainClipId)
        } finally { original.delete();saved?.let { folder(it).deleteRecursively() } }
    }

    @Test fun filmFilterSettingsSurviveProjectSaveAndReloadForClipsAndLayers()=runBlocking<Unit> {
        val (original,file)=FilmEditFixture.video(context)
        var saved:EditorProjectEntry?=null
        try {
            val clip=FilmClip(file,FastEditSettings(filterPreset=FilmFilterPreset.Warm,filterIntensity=63f,videoStabilization=true))
            val visual=FilmVisualLayer(file,offsetMillis=250,settings=FastEditSettings(filterPreset=FilmFilterPreset.Cool,filterIntensity=42f,videoStabilization=true))
            val project=FilmProject(listOf(clip),visuals=listOf(visual))
            saved=EditorProjectStore(context).saveFilm(project)
            val restored=EditorProjectStore(context).load(saved.id).film!!
            assertEquals(FilmFilterPreset.Warm,restored.clips.single().settings.filterPreset)
            assertEquals(63f,restored.clips.single().settings.filterIntensity,0f)
            assertEquals(FilmFilterPreset.Cool,restored.visuals.single().settings.filterPreset)
            assertEquals(42f,restored.visuals.single().settings.filterIntensity,0f)
            assertTrue(restored.clips.single().settings.videoStabilization)
            assertTrue(restored.visuals.single().settings.videoStabilization)
        } finally { original.delete();saved?.let { folder(it).deleteRecursively() } }
    }

    @Test fun photoGrainUsesSchema17AndOlderProjectsDefaultToNoGrain()=runBlocking<Unit> {
        val (original,file)=PhotoEditFixture.file(context)
        var saved:EditorProjectEntry?=null
        val store=EditorProjectStore(context)
        try {
            val document=PhotoDocument(all=PhotoAdjustments(grain=.63f))
            val entry=store.savePhoto(file,document,null);saved=entry
            val manifestFile=File(folder(entry),"manifest.json")
            val manifest=JSONObject(manifestFile.readText())
            assertEquals(17,manifest.getInt("version"))
            assertEquals(document.all,store.load(entry.id).photo!!.all)
            manifest.put("version",16);manifestFile.writeText(manifest.toString())
            try {
                store.load(entry.id)
                fail("粒子値を含む旧schemaは受け入れない")
            } catch (_:IllegalArgumentException) { }
            val savedDocument=manifest.getJSONObject("payload").getJSONObject("document")
            listOf("all","subject","background").forEach { savedDocument.getJSONObject(it).remove("grain") }
            manifestFile.writeText(manifest.toString())
            assertEquals(0f,store.load(entry.id).photo!!.all.grain,0f)
        } finally { original.delete();saved?.let { folder(it).deleteRecursively() } }
    }

    @Test fun photoEffectsUseSchema18AndSchema17KeepsLegacyDefaults()=runBlocking<Unit> {
        val (original,file)=PhotoEditFixture.file(context)
        var saved:EditorProjectEntry?=null
        val store=EditorProjectStore(context)
        try {
            val effects=PhotoEffects(texture=.4f,clarity=-.2f,dehaze=.3f,vignette=-.65f,vignetteMidpoint=.38f,
                vignetteRoundness=.72f,vignetteFeather=.61f,vignetteHighlights=.45f,grainSize=.8f,grainRoughness=.7f,
                glowAmount=.55f,glowStyle=PhotoGlowStyle.Streak,glowRange=.44f,glowSpread=.62f,glowWarmth=.3f,glowDirection=28f,glowSoftness=.75f)
            val document=PhotoDocument(all=PhotoAdjustments(grain=.63f,effects=effects))
            val entry=store.savePhoto(file,document,null);saved=entry
            val manifestFile=File(folder(entry),"manifest.json")
            val manifest=JSONObject(manifestFile.readText())
            assertEquals(18,manifest.getInt("version"))
            assertEquals(document.all,store.load(entry.id).photo!!.all)
            manifest.put("version",17);manifestFile.writeText(manifest.toString())
            try {
                store.load(entry.id)
                fail("schema 17に新しい効果設定を読み込ませない")
            } catch (_:IllegalArgumentException) { }
            val documentJson=manifest.getJSONObject("payload").getJSONObject("document")
            listOf("all","subject","background").forEach { documentJson.getJSONObject(it).remove("effects") }
            manifestFile.writeText(manifest.toString())
            val legacy=store.load(entry.id).photo!!
            assertEquals(PhotoEffects(),legacy.all.effects)
            assertEquals(.63f,legacy.all.grain,0f)
        } finally { original.delete();saved?.let { folder(it).deleteRecursively() } }
    }

    @Test fun photoDetailsUseSchema19AndSchema18KeepsLegacyEffects()=runBlocking<Unit> {
        val (original,file)=PhotoEditFixture.file(context)
        var saved:EditorProjectEntry?=null
        val store=EditorProjectStore(context)
        try {
            val details=PhotoDetailSettings(sharpening=.72f,sharpeningRadius=.64f,sharpeningDetail=.38f,sharpeningMasking=.27f,
                luminanceNoiseReduction=.55f,luminanceDetail=.42f,luminanceContrast=.33f,colorNoiseReduction=.49f,colorDetail=.61f,colorSmoothness=.76f)
            val effects=PhotoEffects(texture=.28f,clarity=.19f,glowAmount=.37f)
            val document=PhotoDocument(all=PhotoAdjustments(grain=.22f,effects=effects,details=details))
            val entry=store.savePhoto(file,document,null);saved=entry
            val manifestFile=File(folder(entry),"manifest.json")
            val manifest=JSONObject(manifestFile.readText())
            assertEquals(19,manifest.getInt("version"))
            assertEquals(document.all,store.load(entry.id).photo!!.all)
            manifest.put("version",18);manifestFile.writeText(manifest.toString())
            try {
                store.load(entry.id)
                fail("schema 18に新しいディテール設定を読み込ませない")
            } catch (_:IllegalArgumentException) { }
            val documentJson=manifest.getJSONObject("payload").getJSONObject("document")
            listOf("all","subject","background").forEach { documentJson.getJSONObject(it).remove("details") }
            manifestFile.writeText(manifest.toString())
            val legacy=store.load(entry.id).photo!!.all
            assertEquals(PhotoDetailSettings(),legacy.details)
            assertEquals(effects,legacy.effects)
            assertEquals(.22f,legacy.grain,0f)
        } finally { original.delete();saved?.let { folder(it).deleteRecursively() } }
    }

    @Test fun photoAdjustmentClipboardSurvivesStoreRecreation()=runBlocking<Unit> {
        val clipboardFile=File(context.noBackupFilesDir,PHOTO_ADJUSTMENT_CLIPBOARD_FILE)
        clipboardFile.delete()
        File(clipboardFile.path+".bak").delete()
        try {
            val expected=PhotoAdjustmentClipboard(
                adjustments=PhotoAdjustments(exposure=.53f,temperature=-.22f,grain=.41f,
                    effects=PhotoEffects(texture=.38f,glowAmount=.27f),
                    details=PhotoDetailSettings(sharpening=.68f)),
                optics=PhotoOptics(distortion=.21f,chromaticAberration=.14f,removeChromaticAberration=true),
                groups=setOf(PhotoAdjustmentCopyGroup.Light,PhotoAdjustmentCopyGroup.Effects,PhotoAdjustmentCopyGroup.Details,PhotoAdjustmentCopyGroup.Optics)
            )
            EditorProjectStore(context).savePhotoAdjustmentClipboard(expected)

            val loaded=EditorProjectStore(context).loadPhotoAdjustmentClipboard()

            assertEquals(expected,loaded)
        } finally {
            clipboardFile.delete()
            File(clipboardFile.path+".bak").delete()
        }
    }
}
