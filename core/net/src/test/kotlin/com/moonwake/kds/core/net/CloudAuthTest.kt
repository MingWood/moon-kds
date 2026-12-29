package com.moonwake.kds.core.net

import com.moonwake.kds.core.model.DeviceId
import java.util.Date
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class CloudAuthTest {
    private val ca = ShopCerts.newCa()
    private val tab = ShopCerts.issue(ca, DeviceId("tab-expo"))

    @Test
    fun `a shop tablet answers the challenge and is known by its certificate`() {
        val nonce = CloudAuth.newNonce()
        val got = CloudAuth.readChallenge(CloudAuth.challenge(nonce))!!
        assertEquals(nonce.toList(), got.toList())
        assertEquals(DeviceId("tab-expo"), CloudAuth.verify(CloudAuth.answer(got, tab.cert, tab.key), nonce, ca.cert))
    }

    @Test
    fun `wrong CA, replayed answer, wrong key, expired certificate and junk are all refused`() {
        val nonce = CloudAuth.newNonce()
        val other = ShopCerts.issue(ShopCerts.newCa("another shop"), DeviceId("tab-expo"))
        assertNull(CloudAuth.verify(CloudAuth.answer(nonce, other.cert, other.key), nonce, ca.cert), "not our CA")
        val old = CloudAuth.answer(CloudAuth.newNonce(), tab.cert, tab.key)
        assertNull(CloudAuth.verify(old, nonce, ca.cert), "answer to a different challenge")
        assertNull(CloudAuth.verify(CloudAuth.answer(nonce, tab.cert, other.key), nonce, ca.cert), "key doesn't match the certificate")
        assertNull(CloudAuth.verify(CloudAuth.answer(nonce, tab.cert, tab.key), nonce, ca.cert, Date(tab.cert.notAfter.time + 1)), "expired")
        assertNull(CloudAuth.verify("""{"t":"auth","cert":"bm9wZQ==","sig":"bm9wZQ=="}""", nonce, ca.cert))
        assertNull(CloudAuth.verify("hello", nonce, ca.cert))
        val cloud = ShopCerts.issue(ca, DeviceId("cloud"))
        assertNull(CloudAuth.verify(CloudAuth.answer(nonce, cloud.cert, cloud.key), nonce, ca.cert), "no tablet may pose as the cloud")
    }

    @Test
    fun `the CA certificate round-trips through PEM, as the server reads it from its settings`() {
        assertEquals(ca.cert, CloudAuth.readPem(CloudAuth.pem(ca.cert)))
    }
}
