package jp.essential.app.feature.fastedit

import org.junit.Assert.*
import org.junit.Test

class PhotoDocumentTest{
    @Test fun photoReviewMetadataIsIndependentAndBounded(){
        val original=PhotoDocument()
        val reviewed=original.copy(rating=5,reviewFlag=PhotoReviewFlag.Rejected)
        assertEquals(0,original.rating);assertEquals(PhotoReviewFlag.Unflagged,original.reviewFlag)
        assertEquals(5,reviewed.rating);assertEquals(PhotoReviewFlag.Rejected,reviewed.reviewFlag)
        assertThrows(IllegalArgumentException::class.java){PhotoDocument(rating=6)}
    }
    @Test fun editableMetadataHasBoundedTextAndKeywords(){
        val metadata=PhotoMetadata("題名","説明","© 2026",listOf("風景","夜景"))
        assertEquals(listOf("風景","夜景"),metadata.keywords)
        assertFalse(metadata.isEmpty())
        assertTrue(PhotoMetadata().isEmpty())
        assertThrows(IllegalArgumentException::class.java){PhotoMetadata(title="題".repeat(257))}
        assertThrows(IllegalArgumentException::class.java){PhotoMetadata(keywords=listOf(" "))}
        assertThrows(IllegalArgumentException::class.java){PhotoMetadata(keywords=listOf("語".repeat(129)))}
    }
    @Test fun targetEditsLeaveOtherTargetsUntouched(){
        val original=PhotoDocument();val changed=original.withAdjustments(PhotoTarget.Subject,PhotoAdjustments(brightness=.2f))
        assertEquals(original.all,changed.all);assertEquals(original.background,changed.background)
        assertEquals(.2f,changed.subject.brightness,0f);assertEquals(0f,original.subject.brightness,0f)
    }
    @Test fun gestureCoordinatesInvertRotationMirrorAndCrop(){
        val point=photoSourcePoint(PhotoPoint(.2f,.3f),PhotoDocument(rotation=1,mirror=true,crop=PhotoRegion(.1f,.2f,.9f,.8f)))
        assertEquals(.66f,point.x,.0001f);assertEquals(.68f,point.y,.0001f)
    }
    @Test fun allQuarterTurnsKeepImageCenterStable(){
        for(rotation in 0..3){val point=photoSourcePoint(PhotoPoint(.5f,.5f),PhotoDocument(rotation=rotation,mirror=true,flip=true));assertEquals(.5f,point.x,0f);assertEquals(.5f,point.y,0f)}
    }
}
