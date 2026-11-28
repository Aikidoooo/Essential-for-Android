package jp.essential.app.feature.fastedit

import android.graphics.*
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import kotlin.math.abs
import kotlin.math.roundToInt

class PhotoProjectiveMaskIntegrationTest {
    private val width=256
    private val height=192
    private val corners=listOf(PhotoPoint(.15f,.2f),PhotoPoint(.85f,.05f),PhotoPoint(.95f,.8f),PhotoPoint(.05f,.95f))
    private fun native()=Matrix().apply {
        assertTrue(setPolyToPoly(floatArrayOf(0f,0f,1f,0f,1f,1f,0f,1f),0,corners.flatMap { listOf(it.x,it.y) }.toFloatArray(),0,4))
    }
    private val origin=PhotoMaskTransform(0f,0f,1f,0f)
    private fun current()=PhotoMaskTransform(0f,0f,1f,0f,PhotoWarp(corners,1f).unitPlane())

    @Test fun shapesCompoundOperationsDensityAndInversionUseNativeInverseCoordinates()=runBlocking<Unit> {
        val cache=PhotoLayerMaskCache()
        val ellipse=PhotoLayerMask(PhotoRegion(.2f,.15f,.8f,.85f),shape=PhotoMaskShape.Ellipse,feather=.08f)
        val polygon=PhotoLayerMask(polygon=listOf(PhotoPoint(.1f,.2f),PhotoPoint(.8f,.1f),PhotoPoint(.7f,.9f)),feather=.06f)
        val cases=listOf(ellipse,polygon)+PhotoMaskOperation.entries.map { operation ->
            ellipse.copy(components=listOf(PhotoMaskComponent(polygon,operation)),density=.65f,inverted=true)
        }+listOf(ellipse.copy(enabled=false),polygon.copy(outputInverted=true))
        val inverse=Matrix();assertTrue(native().invert(inverse))
        try {
            for((index,mask) in cases.withIndex()) {
                val linked=mask.withLink(true,origin,width.toFloat()/height)
                val pixels=cache.bitmap(linked,width,height,current())
                val unlinked=linked.withLink(false,current(),width.toFloat()/height)
                val relinked=unlinked.withLink(true,current(),width.toFloat()/height)
                assertTrue("解除で形状保持 $index",pixels.sameAs(cache.bitmap(unlinked,width,height)))
                assertTrue("再連動で形状保持 $index",pixels.sameAs(cache.bitmap(relinked,width,height,current())))
                val point=FloatArray(2)
                for(y in 0 until height)for(x in 0 until width) {
                    point[0]=(x+.5f)/width;point[1]=(y+.5f)/height;inverse.mapPoints(point)
                    val expected=(mask.coverage(point[0],point[1],width.toFloat()/height)*255).roundToInt()
                    val actual=Color.alpha(pixels.getPixel(x,y))
                    assertTrue("形状=$index x=$x y=$y 期待=$expected 実際=$actual",abs(expected-actual)<=2)
                }
            }
        } finally { cache.clear() }
    }

    @Test fun softBrushIsBlurredInItsOriginalPlaneBeforePerspectiveSampling()=runBlocking<Unit> {
        val cache=PhotoLayerMaskCache()
        val inverse=Matrix();assertTrue(native().invert(inverse))
        try { for(erase in listOf(false,true))for(line in listOf(false,true)) {
        val stroke=PhotoMaskBrushStroke(if(line)listOf(PhotoPoint(.3f,.4f),PhotoPoint(.7f,.6f))else listOf(PhotoPoint(.5f,.5f)),.16f,opacity=.7f,hardness=.2f,erase=erase)
        val mask=PhotoLayerMask(if(erase)PhotoRegion()else PhotoRegion(.02f,.02f,.03f,.03f),brushes=listOf(stroke))
        val linked=mask.withLink(true,origin,width.toFloat()/height)
        val baseline=cache.bitmap(mask,width*4,height*4)
        val expected=Bitmap.createBitmap(width,height,Bitmap.Config.ALPHA_8)
        val source=floatArrayOf(0f,0f,baseline.width.toFloat(),0f,baseline.width.toFloat(),baseline.height.toFloat(),0f,baseline.height.toFloat())
        val target=corners.flatMap { listOf(it.x*width,it.y*height) }.toFloatArray()
        val matrix=Matrix().apply { assertTrue(setPolyToPoly(source,0,target,0,4)) }
        Canvas(expected).drawBitmap(baseline,matrix,Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG))
        try {
            val actual=cache.bitmap(linked,width,height,current())
            val point=FloatArray(2)
            for(y in 0 until height)for(x in 0 until width) {
                point[0]=(x+.5f)/width;point[1]=(y+.5f)/height;inverse.mapPoints(point)
                if(erase && (point[0] !in .05f.. .95f || point[1] !in .05f.. .95f))continue
                // 高解像度の元平面を四点で投影した参照。輪郭の再標本化差だけを許容する。
                val first=Color.alpha(expected.getPixel(x,y));val second=Color.alpha(actual.getPixel(x,y))
                assertTrue("柔らかい筆 消去=$erase 線=$line x=$x y=$y 期待=$first 実際=$second",abs(first-second)<=5)
            }
        } finally { expected.recycle() }
        } } finally { cache.clear() }
    }

    @Test fun colorLuminanceAndSourceMutationKeepTheirAnchorCoordinatesUnderPerspective()=runBlocking<Unit> {
        val source=Bitmap.createBitmap(32,24,Bitmap.Config.ARGB_8888)
        for(y in 0 until 24)for(x in 0 until 32)source.setPixel(x,y,Color.argb(if(x<4)0 else 180,x*255/31,y*255/23,80))
        val range=PhotoMaskColorRange(listOf(Color.rgb(180,100,80)),.35f,.2f)
        val light=PhotoMaskLuminance(.2f,.75f,.1f)
        val base=PhotoLayerMask(PhotoRegion(.1f,.1f,.9f,.9f),shape=PhotoMaskShape.Ellipse,feather=.08f)
        val sampled=PhotoLayerMask(colorRange=range,luminance=light)
        val mask=base.copy(components=listOf(PhotoMaskComponent(sampled,PhotoMaskOperation.Intersect)),density=.7f,outputInverted=true)
        val linked=mask.withLink(true,origin,width.toFloat()/height)
        val cache=PhotoLayerMaskCache()
        try {
            val colors=PhotoMaskColorPlane.create(source);val luminance=PhotoMaskLuminancePlane.create(source)
            val actual=cache.bitmap(linked,width,height,current(),source)
            val inverse=Matrix();assertTrue(native().invert(inverse));val point=FloatArray(2)
            var selected=0
            for(y in 0 until height)for(x in 0 until width) {
                point[0]=(x+.5f)/width;point[1]=(y+.5f)/height;inverse.mapPoints(point)
                val u=point[0];val v=point[1]
                val shape=(base.coverage(u,v,width.toFloat()/height)*255).roundToInt()
                val sample=(sampled.rawCoverage(u,v,width.toFloat()/height)*255).roundToInt()
                val narrowed=(sample*colors.coverage(u,v,range)*luminance.coverage(u,v,light)).roundToInt()
                val combined=(shape*narrowed/255f).roundToInt()
                val expected=255-(((1f-mask.density)+mask.density*combined/255f)*255).roundToInt()
                val alpha=Color.alpha(actual.getPixel(x,y));if(alpha<170)selected++
                assertTrue("色域／輝度 x=$x y=$y 期待=$expected 実際=$alpha",abs(expected-alpha)<=2)
            }
            assertTrue("射影後も選択された画素を含む",selected>100)
            source.eraseColor(Color.WHITE)
            val changed=cache.bitmap(linked,width,height,current(),source)
            assertNotSame(actual,changed)
            // 濃度70%では空選択にも30%が残り、最終反転の8bit化後はalpha178になる。
            val emptyAfterInversion=255-((1f-mask.density)*255).roundToInt()
            for(y in 0 until height)for(x in 0 until width)assertEquals(emptyAfterInversion,Color.alpha(changed.getPixel(x,y)))
        } finally { cache.clear();source.recycle() }
    }

    @Test fun veryWideSoftStrokeKeepsOpacityWithBoundedRasterization()=runBlocking<Unit> {
        val cache=PhotoLayerMaskCache()
        val mask=PhotoLayerMask(PhotoRegion(.02f,.02f,.03f,.03f),brushes=listOf(
            PhotoMaskBrushStroke(listOf(PhotoPoint(.5f,.5f)),1000f,opacity=.5f,hardness=.2f,erase=false)))
        val inverse=Matrix();assertTrue(native().invert(inverse));val point=FloatArray(2)
        var count=0
        try {
            val bitmap=cache.bitmap(mask.withLink(true,origin,width.toFloat()/height),width,height,current())
            for(y in 0 until height)for(x in 0 until width) {
                point[0]=(x+.5f)/width;point[1]=(y+.5f)/height;inverse.mapPoints(point)
                if(point[0] in .2f.. .8f && point[1] in .2f.. .8f) {
                    assertEquals("大きい筆 x=$x y=$y",128f,Color.alpha(bitmap.getPixel(x,y)).toFloat(),1f);count++
                }
            }
            assertTrue(count>100)
        } finally { cache.clear() }
    }
}
