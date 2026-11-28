package jp.essential.app.feature.fastedit

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class PhotoThirdPartyShareTest {
    @Test fun acceptsOnlySingleImageSendWithAUri() {
        val uri = "content://photos/item/1"
        assertEquals(uri, sharedPhotoUriFromIntent("android.intent.action.SEND", "image/jpeg", uri))
        assertEquals(uri, sharedPhotoUriFromIntent("android.intent.action.SEND", "image/png", uri))
    }

    @Test fun rejectsOtherActionsMimeTypesAndMissingUri() {
        val uri = "content://photos/item/1"
        assertNull(sharedPhotoUriFromIntent("android.intent.action.SEND", "text/plain", uri))
        assertNull(sharedPhotoUriFromIntent("android.intent.action.SEND_MULTIPLE", "image/jpeg", uri))
        assertNull(sharedPhotoUriFromIntent("android.intent.action.SEND", "image/jpeg", null))
        assertNull(sharedPhotoUriFromIntent("android.intent.action.SEND", "image/jpeg", " "))
        assertNull(sharedPhotoUriFromIntent("android.intent.action.SEND", "image/png", "file:///data/data/jp.essential.app/files/secret.png"))
        assertNull(sharedPhotoUriFromIntent("android.intent.action.SEND", "image/png", "https://example.com/a.png"))
    }
}
