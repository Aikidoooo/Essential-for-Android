package jp.essential.app.feature.fastedit

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PhotoQuickSelectTest {
    @Test fun screenFixedBrushKeepsItsDisplayDiameterAfterZoom() {
        val atOne=photoQuickSelectBrushDiameterInSource(48f,400f,800,1f,true)
        val atTwo=photoQuickSelectBrushDiameterInSource(48f,400f,800,2f,true)
        assertEquals(48f,atOne/800f*400f*1f,0f)
        assertEquals(48f,atTwo/800f*400f*2f,0f)
        val scaled=photoQuickSelectBrushDiameterInSource(48f,400f,800,2f,false)
        assertEquals(96f,scaled/800f*400f*2f,0f)
    }

    @Test fun brushSamplesExpandToTheTouchedFourConnectedColorRegion()=runBlocking<Unit> {
        val width=16;val height=12
        val blue=0xff183c9a.toInt();val red=0xffc33f25.toInt()
        val pixels=IntArray(width*height) { blue }
        for(y in 3..8)for(x in 4..11)pixels[y*width+x]=red
        for(y in 1..2)for(x in 1..2)pixels[y*width+x]=red
        val alpha=photoQuickSelectAlpha(width,height,listOf(PhotoPoint(.34f,.5f),PhotoPoint(.66f,.5f)),4f,1f,.01f) { row,out ->
            pixels.copyInto(out,0,row*width,(row+1)*width)
        }
        assertEquals(255,alpha[5*width+4].toInt() and 255)
        assertEquals(255,alpha[5*width+11].toInt() and 255)
        assertEquals("同色でも筆跡とつながらない領域は含めない",0,alpha[1*width+1].toInt() and 255)
        assertEquals("境界色は選択しない",0,alpha[5*width+3].toInt() and 255)
    }

    @Test fun hardnessSoftensTheConnectedSelectionEdge()=runBlocking<Unit> {
        val width=16;val height=12
        val blue=0xff183c9a.toInt();val red=0xffc33f25.toInt()
        val pixels=IntArray(width*height) { blue }
        for(y in 3..8)for(x in 4..11)pixels[y*width+x]=red
        val readRow:(Int,IntArray)->Unit={ row,out -> pixels.copyInto(out,0,row*width,(row+1)*width) }
        val points=listOf(PhotoPoint(.34f,.5f),PhotoPoint(.66f,.5f))
        val hard=photoQuickSelectAlpha(width,height,points,12f,1f,.01f,readRow)
        val soft=photoQuickSelectAlpha(width,height,points,12f,0f,.01f,readRow)
        assertEquals(255,hard[5*width+4].toInt() and 255)
        assertTrue((soft[5*width+4].toInt() and 255)<(hard[5*width+4].toInt() and 255))
        assertTrue((soft[5*width+7].toInt() and 255)>0)
    }
}
