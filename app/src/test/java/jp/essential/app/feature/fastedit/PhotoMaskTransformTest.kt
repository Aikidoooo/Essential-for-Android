package jp.essential.app.feature.fastedit

import org.junit.Assert.*
import org.junit.Test

class PhotoMaskTransformTest {
    @Test fun rotationAndScaleRespectNonSquareCanvas() {
        val start=PhotoMaskTransform(.5f,.5f,1f,0f)
        val mask=PhotoLayerMask(PhotoRegion(.2f,.2f,.6f,.8f)).withLink(true,start,2f)
        val moved=PhotoMaskTransform(.7f,.6f,.5f,90f)
        val sample=PhotoMaskSampler(mask,2f,moved)
        val point=sample.point(.7f,.4f)
        assertEquals(.3f,point.x,.00001f);assertEquals(.5f,point.y,.00001f)
        assertEquals(1f,sample.coverage(.7f,.4f),0f)
        assertEquals(0f,sample.coverage(.7f,1f),0f)
    }
    @Test fun unlinkFreezesPoseAndRelinkKeepsCurrentAppearance() {
        val aspect=1.7f
        val start=PhotoMaskTransform(.5f,.5f,1f,0f)
        val current=PhotoMaskTransform(.7f,.6f,.8f,35f)
        val next=PhotoMaskTransform(.2f,.3f,.6f,-90f)
        val linked=PhotoLayerMask(PhotoRegion(.2f,.1f,.7f,.9f),feather=.08f).withLink(true,start,aspect)
        val frozen=linked.withLink(false,current,aspect)
        val reconnected=frozen.withLink(true,next,aspect)
        val a=PhotoMaskSampler(linked,aspect,current)
        val b=PhotoMaskSampler(frozen,aspect,next)
        val c=PhotoMaskSampler(reconnected,aspect,next)
        val following=PhotoMaskSampler(reconnected,aspect,next.copy(x=next.x+.1f))
        for(y in 0..16)for(x in 0..16) {
            val px=x/16f;val py=y/16f
            assertEquals(a.coverage(px,py),b.coverage(px,py),.00001f)
            assertEquals(b.coverage(px,py),c.coverage(px,py),.00001f)
            assertEquals(c.coverage(px,py),following.coverage(px+.1f,py),.00001f)
        }
    }
    @Test fun disableBypassesCoverageWithoutDiscardingLink() {
        val frame=PhotoMaskTransform(.5f,.5f,1f,0f)
        val mask=PhotoLayerMask(PhotoRegion(.1f,.1f,.3f,.3f)).withLink(true,frame,1f)
        val disabled=mask.copy(enabled=false)
        assertEquals(1f,PhotoMaskSampler(disabled,1f,frame).coverage(.9f,.9f),0f)
        assertEquals(mask,disabled.copy(enabled=true))
    }
    @Test fun incompleteAnchorAndInvalidScaleAreRejected() {
        assertThrows(IllegalArgumentException::class.java) { PhotoLayerMask(linked=true) }
        assertThrows(IllegalArgumentException::class.java) { PhotoMaskTransform(.5f,.5f,0f,0f) }
        assertThrows(IllegalArgumentException::class.java) { PhotoLayerMask(origin=PhotoMaskTransform(.5f,.5f,1f,0f)) }
    }
}