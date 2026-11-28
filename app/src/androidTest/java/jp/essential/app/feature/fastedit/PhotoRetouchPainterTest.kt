package jp.essential.app.feature.fastedit

import android.graphics.Bitmap
import android.graphics.Color
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PhotoRetouchPainterTest {
    @Test fun lightenAndDarkenChangeTheRenderedPixelsInOppositeDirections()=runBlocking {
        val source=Bitmap.createBitmap(9,5,Bitmap.Config.ARGB_8888).apply { eraseColor(Color.rgb(120,120,120)) }
        val lighten=source.copy(Bitmap.Config.ARGB_8888,true)
        val darken=source.copy(Bitmap.Config.ARGB_8888,true)
        try {
            val points=listOf(PhotoPoint(.25f,.5f),PhotoPoint(.5f,.5f),PhotoPoint(.75f,.5f))
            val base=PhotoStroke(points,.65f,Color.WHITE)
            applyPhotoRetouch(lighten,base.copy(retouch=PhotoRetouchSettings(PhotoRetouchDirection.Lighten,exposure=1f)),1f,null)
            applyPhotoRetouch(darken,base.copy(retouch=PhotoRetouchSettings(PhotoRetouchDirection.Darken,exposure=1f)),1f,null)
            val center=source.getPixel(4,2)
            assertTrue(Color.red(lighten.getPixel(4,2))>Color.red(center))
            assertTrue(Color.red(darken.getPixel(4,2))<Color.red(center))
            assertEquals(center,lighten.getPixel(0,0))
            assertEquals(center,darken.getPixel(8,4))
        } finally { source.recycle();lighten.recycle();darken.recycle() }
    }

    @Test fun tonalRangeProtectsOtherTonesAndPreservesPixelAlpha()=runBlocking {
        val source=Bitmap.createBitmap(5,3,Bitmap.Config.ARGB_8888)
        for(y in 0 until source.height)for(x in 0 until source.width) {
            val gray=when(x) { 0,1->36;2->128;else->232 }
            source.setPixel(x,y,Color.argb(if(x==1)128 else 255,gray,gray,gray))
        }
        val rendered=source.copy(Bitmap.Config.ARGB_8888,true)
        try {
            val stroke=PhotoStroke(listOf(PhotoPoint(.5f,.5f)),1f,Color.WHITE,
                retouch=PhotoRetouchSettings(PhotoRetouchDirection.Lighten,PhotoRetouchRange.Shadows,2f))
            applyPhotoRetouch(rendered,stroke,1f,null)
            assertTrue(Color.red(rendered.getPixel(1,1))>Color.red(source.getPixel(1,1)))
            assertEquals(source.getPixel(2,1),rendered.getPixel(2,1))
            assertEquals(source.getPixel(4,1),rendered.getPixel(4,1))
            assertEquals(128,Color.alpha(rendered.getPixel(1,1)))
        } finally { source.recycle();rendered.recycle() }
    }

    @Test fun selectedLayerMaskAndTonalProtectionLimitTheEffect()=runBlocking {
        val source=Bitmap.createBitmap(5,3,Bitmap.Config.ARGB_8888).apply { eraseColor(Color.rgb(128,128,128)) }
        val rendered=source.copy(Bitmap.Config.ARGB_8888,true)
        val layerMask=Bitmap.createBitmap(5,3,Bitmap.Config.ALPHA_8).apply {
            eraseColor(0)
            for(y in 0 until height)setPixel(2,y,Color.WHITE)
        }
        try {
            val stroke=PhotoStroke(listOf(PhotoPoint(.5f,.5f)),1f,Color.WHITE,
                retouch=PhotoRetouchSettings(PhotoRetouchDirection.Lighten,exposure=2f,protectTones=true))
            applyPhotoRetouch(rendered,stroke,1f,layerMask)
            assertTrue(Color.red(rendered.getPixel(2,1))>Color.red(source.getPixel(2,1)))
            assertEquals(source.getPixel(0,1),rendered.getPixel(0,1))
            assertEquals(source.getPixel(4,1),rendered.getPixel(4,1))
        } finally { source.recycle();rendered.recycle();layerMask.recycle() }
    }

    @Test fun retouchSettingsRejectInvalidValues() {
        org.junit.Assert.assertThrows(IllegalArgumentException::class.java) {
            PhotoRetouchSettings(PhotoRetouchDirection.Lighten,exposure=Float.NaN)
        }
        org.junit.Assert.assertThrows(IllegalArgumentException::class.java) {
            PhotoRetouchSettings(PhotoRetouchDirection.Darken,roundness=0f)
        }
    }
}
