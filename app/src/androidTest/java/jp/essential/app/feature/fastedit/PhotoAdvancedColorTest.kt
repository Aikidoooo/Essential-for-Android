package jp.essential.app.feature.fastedit

import android.content.Context
import android.graphics.*
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class PhotoAdvancedColorTest {
    private val context = ApplicationProvider.getApplicationContext<Context>()
    @Test fun globalAndRegionalToneControlsKeepAlphaAndOriginalPixels() = runBlocking {
        val source = Bitmap.createBitmap(8, 4, Bitmap.Config.ARGB_8888).apply { eraseColor(Color.rgb(100, 100, 100)) }
        val mask = Bitmap.createBitmap(4, 2, Bitmap.Config.ARGB_8888).apply {
            eraseColor(Color.argb(128, 255, 255, 255))
            setPixel(0, 0, Color.TRANSPARENT); setPixel(3, 0, Color.WHITE)
        }
        val engine = PhotoEditEngine(context)
        val outputs = mutableListOf<Bitmap>()
        try {
            val base = engine.render(source, PhotoDocument(all = PhotoAdjustments(exposure = .5f))).also { outputs += it }
            val subject = engine.render(source, PhotoDocument(all = PhotoAdjustments(exposure = .5f),
                subject = PhotoAdjustments(temperature = .8f), selection = PhotoRegion(.5f, 0f, 1f, 1f))).also { outputs += it }
            assertEquals(base.getPixel(0, 0), subject.getPixel(0, 0))
            val warm = subject.getPixel(6, 0)
            assertTrue(Color.red(warm) > Color.blue(warm))
            val background = engine.render(source, PhotoDocument(background = PhotoAdjustments(exposure = -1f),
                selection = PhotoRegion(.5f, 0f, 1f, 1f))).also { outputs += it }
            assertEquals(source.getPixel(6, 0), background.getPixel(6, 0))
            assertTrue(Color.red(background.getPixel(0, 0)) < 100)
            val blend = engine.render(source, PhotoDocument(subject = PhotoAdjustments(exposure = 1f),
                background = PhotoAdjustments(exposure = -1f)), mask).also { outputs += it }
            val light = Color.red(PhotoToneMapping(PhotoAdjustments(exposure = 1f)).apply(source.getPixel(0, 0)))
            val dark = Color.red(PhotoToneMapping(PhotoAdjustments(exposure = -1f)).apply(source.getPixel(0, 0)))
            assertEquals(dark.toDouble(), Color.red(blend.getPixel(0, 0)).toDouble(), 1.0)
            assertEquals(light.toDouble(), Color.red(blend.getPixel(7, 0)).toDouble(), 1.0)
            assertEquals((dark + light) / 2.0, Color.red(blend.getPixel(4, 3)).toDouble(), 1.5)
            assertEquals(255, Color.alpha(blend.getPixel(4, 3)))
            assertEquals(Color.rgb(100, 100, 100), source.getPixel(0, 0))
        } finally { outputs.forEach { it.recycle() }; source.recycle(); mask.recycle() }
    }
    @Test fun exportedPngMatchesTheSamePreviewColorPipeline() = runBlocking {
        val (sourceFile, file) = PhotoEditFixture.file(context)
        val engine = PhotoEditEngine(context)
        val curve=PhotoCurve.fromControlPoints(listOf(PhotoCurvePoint(0f,0f),PhotoCurvePoint(.16f,.62f),PhotoCurvePoint(.72f,.35f),PhotoCurvePoint(1f,1f)))
        val document = PhotoDocument(all = PhotoAdjustments(exposure = .6f, temperature = .3f, highlights = -.4f, shadows = .5f,
            curves=PhotoCurves(rgb=curve,parametric=PhotoParametricCurve(shadows=.35f,darks=-.2f,lights=.6f,highlights=-.1f))),
            subject = PhotoAdjustments(exposure = -.2f), selection = PhotoRegion(.25f, .25f, .75f, .75f))
        val source = engine.load(file)
        val preview = engine.render(source, document)
        val png = engine.export(file, document, null)
        val decoded = BitmapFactory.decodeFile(png.absolutePath)
        try { assertTrue(preview.sameAs(decoded)); assertTrue(sourceFile.length() > 0) }
        finally { source.recycle(); preview.recycle(); decoded.recycle(); png.delete(); sourceFile.delete() }
    }

    @Test fun grainIsStableAlphaSafeAndMatchesPngExport() = runBlocking {
        val (sourceFile,file)=PhotoEditFixture.file(context)
        val engine=PhotoEditEngine(context)
        val source=engine.load(file)
        val document=PhotoDocument(all=PhotoAdjustments(grain=.72f))
        val first=engine.render(source,document)
        val second=engine.render(source,document)
        val png=engine.export(file,document,null)
        val decoded=BitmapFactory.decodeFile(png.absolutePath)
        val transparent=Bitmap.createBitmap(2,1,Bitmap.Config.ARGB_8888).apply {
            setPixel(0,0,Color.TRANSPARENT);setPixel(1,0,Color.argb(128,128,128,128))
        }
        val transparentOutput=engine.render(transparent,document)
        try {
            assertTrue(first.sameAs(second))
            assertTrue(first.sameAs(decoded))
            assertEquals(0,Color.alpha(transparentOutput.getPixel(0,0)))
            assertEquals(128,Color.alpha(transparentOutput.getPixel(1,0)))
            assertTrue((0 until first.height).any { y -> (0 until first.width).any { x -> first.getPixel(x,y)!=source.getPixel(x,y) } })
            val local=engine.render(source,PhotoDocument(subject=PhotoAdjustments(grain=.8f),selection=PhotoRegion(.5f,0f,1f,1f)))
            try {
                assertEquals(source.getPixel(1,1),local.getPixel(1,1))
                assertTrue((0 until local.height).any { y -> (local.width/2 until local.width).any { x -> local.getPixel(x,y)!=source.getPixel(x,y) } })
            } finally { local.recycle() }
        } finally {
            first.recycle();second.recycle();decoded.recycle();transparent.recycle();transparentOutput.recycle();source.recycle();png.delete();sourceFile.delete()
        }
    }

    @Test fun effectsRenderStablyRespectRegionalSelectionAndMatchPngExport()=runBlocking {
        val source=Bitmap.createBitmap(32,20,Bitmap.Config.ARGB_8888)
        for(y in 0 until source.height)for(x in 0 until source.width) {
            val base=if(x<16)72 else 190
            source.setPixel(x,y,Color.rgb((base+x%4*8).coerceAtMost(255),(base+y%5*5).coerceAtMost(255),base))
        }
        val engine=PhotoEditEngine(context)
        val settings=PhotoAdjustments(grain=.58f,effects=PhotoEffects(texture=.65f,clarity=.4f,dehaze=.3f,vignette=-.55f,
            vignetteMidpoint=.42f,vignetteRoundness=.7f,vignetteFeather=.62f,vignetteHighlights=.5f,grainSize=.8f,grainRoughness=.7f,
            glowAmount=.48f,glowStyle=PhotoGlowStyle.Halation,glowRange=.35f,glowSpread=.4f,glowWarmth=.6f))
        val document=PhotoDocument(all=settings)
        val first=engine.render(source,document);val second=engine.render(source,document)
        val (fixture,file)=PhotoEditFixture.file(context)
        val exportSource=engine.load(file)
        val exportPreview=engine.render(exportSource,document)
        val png=engine.export(file,document,null)
        val decoded=BitmapFactory.decodeFile(png.absolutePath)
        val regional=engine.render(source,PhotoDocument(subject=PhotoAdjustments(effects=PhotoEffects(vignette=-.8f)),selection=PhotoRegion(.5f,0f,1f,1f)))
        val layered=engine.render(source,PhotoDocument(adjustmentLayers=listOf(PhotoAdjustmentLayer(adjustments=PhotoAdjustments(
            effects=PhotoEffects(texture=.55f,glowAmount=.4f),grain=.5f)))))
        try {
            assertTrue(first.sameAs(second));assertTrue(exportPreview.sameAs(decoded))
            assertNotEquals(source.getPixel(31,19),first.getPixel(31,19))
            assertTrue("選択範囲外の左半分は元画像を保持する", (0 until source.height).all { y ->
                (0 until source.width / 2).all { x -> source.getPixel(x,y)==regional.getPixel(x,y) }
            })
            assertTrue("選択範囲内の右半分には補正結果がある", (0 until source.height).any { y ->
                (source.width / 2 until source.width).any { x -> source.getPixel(x,y)!=regional.getPixel(x,y) }
            })
            assertTrue((0 until source.height).any { y -> (0 until source.width).any { x -> source.getPixel(x,y)!=layered.getPixel(x,y) } })
        } finally { source.recycle();first.recycle();second.recycle();decoded.recycle();regional.recycle();layered.recycle();exportPreview.recycle();exportSource.recycle();png.delete();fixture.delete() }
    }

    @Test fun everyGlowStyleProducesStableVisiblePixels()=runBlocking {
        val source=PhotoEditFixture.bitmap()
        val engine=PhotoEditEngine(context)
        try {
            PhotoGlowStyle.entries.forEach { style ->
                val effects=PhotoEffects(glowAmount=.9f,glowStyle=style,glowRange=.2f,glowSpread=.5f,glowDirection=35f,glowSoftness=.6f)
                val document=PhotoDocument(all=PhotoAdjustments(effects=effects))
                val first=engine.render(source,document)
                val second=engine.render(source,document)
                try {
                    assertTrue("$style のGlowは決定的に描画される",first.sameAs(second))
                    assertTrue("$style のGlowが画素へ作用する",(0 until source.height).any { y ->
                        (0 until source.width).any { x -> source.getPixel(x,y)!=first.getPixel(x,y) }
                    })
                } finally { first.recycle();second.recycle() }
            }
        } finally { source.recycle() }
    }

    @Test fun detailsRenderDeterministicallyRespectRegionsLayersAlphaAndPngExport()=runBlocking {
        val source=Bitmap.createBitmap(32,20,Bitmap.Config.ARGB_8888)
        for(y in 0 until source.height)for(x in 0 until source.width) {
            val luma=if((x/3+y/2)%2==0)92 else 164
            source.setPixel(x,y,Color.argb(if(x==0)128 else 255,(luma+x*3).coerceAtMost(255),(luma-y*2).coerceAtLeast(0),luma))
        }
        val engine=PhotoEditEngine(context)
        val settings=PhotoDetailSettings(sharpening=.8f,sharpeningRadius=.7f,sharpeningDetail=.65f,sharpeningMasking=.1f,
            luminanceNoiseReduction=.7f,luminanceDetail=.35f,luminanceContrast=.4f,colorNoiseReduction=.75f,colorDetail=.3f,colorSmoothness=.8f)
        val document=PhotoDocument(all=PhotoAdjustments(details=settings))
        val first=engine.render(source,document);val second=engine.render(source,document)
        val regional=engine.render(source,PhotoDocument(subject=PhotoAdjustments(details=PhotoDetailSettings(sharpening=.9f)),selection=PhotoRegion(.5f,0f,1f,1f)))
        val layered=engine.render(source,PhotoDocument(adjustmentLayers=listOf(PhotoAdjustmentLayer(adjustments=PhotoAdjustments(details=PhotoDetailSettings(luminanceNoiseReduction=.85f))))))
        val (fixture,file)=PhotoEditFixture.file(context)
        val exportSource=engine.load(file);val preview=engine.render(exportSource,document)
        val png=engine.export(file,document,null);val decoded=BitmapFactory.decodeFile(png.absolutePath)
        try {
            assertTrue("詳細処理は同じ入力で同じ結果になる",first.sameAs(second))
            assertTrue("プレビューとPNG出力は一致する",preview.sameAs(decoded))
            assertTrue("シャープ・ノイズ処理が画素へ作用する",(0 until source.height).any { y -> (0 until source.width).any { x -> source.getPixel(x,y)!=first.getPixel(x,y) } })
            assertEquals("透明度を保つ",128,Color.alpha(first.getPixel(0,4)))
            assertTrue("局所補正は選択範囲外を維持する",(0 until source.height).all { y -> (0 until source.width/2).all { x -> source.getPixel(x,y)==regional.getPixel(x,y) } })
            assertTrue("局所補正は選択範囲へ作用する",(0 until source.height).any { y -> (source.width/2 until source.width).any { x -> source.getPixel(x,y)!=regional.getPixel(x,y) } })
            assertTrue("調整レイヤーへもディテールを適用する",(0 until source.height).any { y -> (0 until source.width).any { x -> source.getPixel(x,y)!=layered.getPixel(x,y) } })
            assertEquals("元素材は変更しない",Color.argb(128,92,92,92),source.getPixel(0,0))
        } finally { source.recycle();first.recycle();second.recycle();regional.recycle();layered.recycle();exportSource.recycle();preview.recycle();decoded.recycle();png.delete();fixture.delete() }
    }
}
