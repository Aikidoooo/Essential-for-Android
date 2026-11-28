package jp.essential.app.feature.fastedit

import org.junit.Assert.*
import org.junit.Test

class PhotoProjectiveMaskTest {
    private fun near(a:PhotoPoint,b:PhotoPoint) { assertEquals(a.x,b.x,.00002f);assertEquals(a.y,b.y,.00002f) }
    @Test fun linkedCoordinatesRoundTripAndUnlinkRelinkKeepCurrentCoverage() {
        val aspect=1.7f
        val first=PhotoMaskTransform(.4f,.5f,.6f,13f)
        val warp=PhotoWarp(listOf(PhotoPoint(.1f,0f),PhotoPoint(1f,.2f),PhotoPoint(.9f,1f),PhotoPoint(-.1f,.8f)),1.5f)
        val next=PhotoMaskTransform(.6f,.4f,.8f,-19f,PhotoPlane.affine(.6f,.4f,.8f,-19f,aspect)*warp.localPlane(aspect))
        val mask=PhotoLayerMask(PhotoRegion(.2f,.2f,.7f,.8f),feather=.05f).withLink(true,first,aspect)
        val sampler=PhotoMaskSampler(mask,aspect,next)
        for(x in 1..9)for(y in 1..9) {
            val point=PhotoPoint(x/10f,y/10f);near(point,sampler.point(sampler.canvasPoint(point.x,point.y).x,sampler.canvasPoint(point.x,point.y).y))
        }
        val frozen=mask.withLink(false,next,aspect)
        val moved=next.copy(x=.7f,plane=PhotoPlane.translate(.1,0.0)*next.plane!!)
        val relinked=frozen.withLink(true,moved,aspect)
        val oldSampler=PhotoMaskSampler(frozen,aspect,moved);val newSampler=PhotoMaskSampler(relinked,aspect,moved)
        for(x in 0..10)for(y in 0..10)assertEquals(oldSampler.coverage(x/10f,y/10f),newSampler.coverage(x/10f,y/10f),.00002f)
    }
}
