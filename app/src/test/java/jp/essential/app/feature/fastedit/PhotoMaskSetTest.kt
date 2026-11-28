package jp.essential.app.feature.fastedit

import org.junit.Assert.*
import org.junit.Test

class PhotoMaskSetTest {
    @Test fun binaryAndSoftAlphasFollowThreeSetOperations() {
        for(a in listOf(0f,1f))for(b in listOf(0f,1f)) {
            assertEquals(maxOf(a,b),combinePhotoMaskCoverage(a,b,PhotoMaskOperation.Add),0f)
            assertEquals(if(b==1f)0f else a,combinePhotoMaskCoverage(a,b,PhotoMaskOperation.Subtract),0f)
            assertEquals(minOf(a,b),combinePhotoMaskCoverage(a,b,PhotoMaskOperation.Intersect),0f)
        }
        assertEquals(.625f,combinePhotoMaskCoverage(.25f,.5f,PhotoMaskOperation.Add),0f)
        assertEquals(.125f,combinePhotoMaskCoverage(.25f,.5f,PhotoMaskOperation.Subtract),0f)
        assertEquals(.125f,combinePhotoMaskCoverage(.25f,.5f,PhotoMaskOperation.Intersect),0f)
    }
    @Test fun orderDisabledAreasAndParentInversionDensityAreAppliedOnce() {
        val right=PhotoMaskComponent(PhotoLayerMask(PhotoRegion(.6f,.1f,.9f,.9f)))
        val cut=PhotoMaskComponent(PhotoLayerMask(PhotoRegion(.65f,.3f,.85f,.7f)),PhotoMaskOperation.Subtract)
        val base=PhotoLayerMask(PhotoRegion(.1f,.1f,.4f,.9f),components=listOf(right,cut))
        assertEquals(1f,base.coverage(.2f,.5f),0f);assertEquals(1f,base.coverage(.62f,.5f),0f)
        assertEquals(0f,base.coverage(.75f,.5f),0f);assertEquals(0f,base.coverage(.5f,.5f),0f)
        assertEquals(1f,base.copy(components=listOf(cut,right)).coverage(.75f,.5f),0f)
        assertEquals(1f,base.copy(components=listOf(right,cut.copy(mask=cut.mask.copy(enabled=false)))).coverage(.75f,.5f),0f)
        val final=base.copy(inverted=true,density=.6f)
        assertEquals(.4f,final.coverage(.2f,.5f),.00001f);assertEquals(1f,final.coverage(.75f,.5f),0f)
        assertEquals(1f,base.copy(enabled=false).coverage(.5f,.5f),0f)
    }
    @Test fun everyAreaSharesParentLinkAndFreezePose() {
        val origin=PhotoMaskTransform(.5f,.5f,1f,0f);val moved=origin.copy(x=.6f)
        val mask=PhotoLayerMask(PhotoRegion(.1f,.2f,.3f,.8f),components=listOf(PhotoMaskComponent(PhotoLayerMask(PhotoRegion(.6f,.2f,.8f,.8f)))))
            .withLink(true,origin,2f)
        val sampler=PhotoMaskSampler(mask,2f,moved)
        assertEquals(1f,sampler.coverage(.3f,.5f),0f);assertEquals(1f,sampler.coverage(.8f,.5f),0f)
        assertEquals(0f,sampler.coverage(.5f,.5f),0f)
        val frozen=mask.withLink(false,moved,2f)
        assertEquals(sampler.coverage(.8f,.5f),PhotoMaskSampler(frozen,2f,origin).coverage(.8f,.5f),0f)
    }
    @Test fun boundedFlatComponentsRejectDuplicateIdsNestedMasksAndOwnAnchors() {
        val area=PhotoMaskComponent(PhotoLayerMask(),id="one")
        assertThrows(IllegalArgumentException::class.java) { PhotoLayerMask(components=listOf(area,area)) }
        assertThrows(IllegalArgumentException::class.java) { PhotoLayerMask(components=List(17) { area.copy(id="$it") }) }
        assertThrows(IllegalArgumentException::class.java) { PhotoMaskComponent(PhotoLayerMask(components=listOf(area))) }
        assertThrows(IllegalArgumentException::class.java) { PhotoMaskComponent(PhotoLayerMask().withLink(true,PhotoMaskTransform(.5f,.5f,1f,0f),1f)) }
    }
}
