package jp.essential.app.feature.downloader

import java.net.InetAddress
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class PublicUrlPolicyTest {
    @Test
    fun acceptsPublicHttpsUrls() {
        val valid = PublicUrlPolicy.validatePublicUrl("https://example.com/watch?v=1")
        assertEquals("https://example.com/watch?v=1", valid)
    }

    @Test
    fun rejectsPrivateLoopbackAndCredentialUrls() {
        listOf(
            "http://127.0.0.1/admin",
            "https://localhost/secret",
            "https://10.0.0.1/internal",
            "https://192.168.1.10/",
            "https://169.254.169.254/latest/meta-data/",
            "https://[::1]/",
            "https://user:pass@example.com/path",
            "file:///etc/passwd",
        ).forEach { bad ->
            assertThrows(IllegalStateException::class.java) {
                PublicUrlPolicy.validatePublicUrl(bad)
            }
        }
    }

    @Test
    fun detectsDisallowedResolvedAddresses() {
        assertTrue(PublicUrlPolicy.isDisallowedAddress(InetAddress.getByAddress(byteArrayOf(127, 0, 0, 1))))
        assertTrue(PublicUrlPolicy.isDisallowedAddress(InetAddress.getByAddress(byteArrayOf(10, 0, 0, 5))))
        assertTrue(PublicUrlPolicy.isDisallowedAddress(InetAddress.getByAddress(byteArrayOf(169.toByte(), 254.toByte(), 169.toByte(), 254.toByte()))))
        assertFalse(PublicUrlPolicy.isDisallowedAddress(InetAddress.getByAddress(byteArrayOf(93.toByte(), 184.toByte(), 216.toByte(), 34))))
    }
}
