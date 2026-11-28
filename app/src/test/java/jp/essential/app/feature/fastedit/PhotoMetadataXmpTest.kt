package jp.essential.app.feature.fastedit

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class PhotoMetadataXmpTest {
    @Test fun metadataRoundTripsThroughEscapedXmp() {
        val metadata = PhotoMetadata("東京 <夜>&", "夕暮れ\n保存確認", "© Essential", listOf("東京", "夜景"))
        assertEquals(metadata, PhotoMetadataXmp.parse(PhotoMetadataXmp.packet(metadata)))
    }

    @Test fun externalEntityDocumentsAreRejected() {
        val packet = """<!DOCTYPE root [<!ENTITY external SYSTEM "file:///unavailable/private.txt">]><root>&external;</root>"""
        assertNull(PhotoMetadataXmp.parse(packet))
    }
}
