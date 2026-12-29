package com.moonwake.kds.core.net

import com.moonwake.kds.core.model.DeviceId
import java.io.ByteArrayInputStream
import java.security.PrivateKey
import java.security.SecureRandom
import java.security.Signature
import java.security.cert.CertificateFactory
import java.security.cert.X509Certificate
import java.util.Base64

/**
 * How a tablet proves who it is to Moon Cloud. The LAN uses mutual TLS, but the cloud sits
 * behind Nginx (and Cloudflare on staging), which end TLS, so client certificates can't reach
 * the server. Instead, over the WebSocket:
 *
 *  1. server → `{"t":"challenge","v":1,"nonce":…}` (32 random bytes)
 *  2. tablet → `{"t":"auth","cert":…,"sig":…}`: its shop certificate (DER) and an ECDSA
 *     signature over [CONTEXT] + nonce with the certificate's key
 *  3. server checks the certificate chains to the shop CA, is in date, and the signature is
 *     good; the device id is the certificate's CN. Then → `{"t":"ok"}` and sync frames follow.
 *
 * Only public material crosses the wire, and a fresh nonce stops replays.
 */
object CloudAuth {
    const val VERSION = 1
    private val CONTEXT = "moon-kds-cloud-auth-v1\n".encodeToByteArray()
    private val b64 = Base64.getEncoder()
    private val unb64 = Base64.getDecoder()
    private val random = SecureRandom()

    fun newNonce(): ByteArray = ByteArray(32).also { random.nextBytes(it) }

    fun challenge(nonce: ByteArray) = """{"t":"challenge","v":$VERSION,"nonce":"${b64.encodeToString(nonce)}"}"""

    /** Parses a challenge; null if it isn't one. */
    fun readChallenge(text: String): ByteArray? =
        field(text, "t")?.takeIf { it == "challenge" }?.let { field(text, "nonce") }?.let { unb64.decode(it) }

    fun answer(nonce: ByteArray, cert: X509Certificate, key: PrivateKey): String {
        val sig = Signature.getInstance("SHA256withECDSA").apply { initSign(key); update(CONTEXT); update(nonce) }.sign()
        return """{"t":"auth","cert":"${b64.encodeToString(cert.encoded)}","sig":"${b64.encodeToString(sig)}"}"""
    }

    const val OK = """{"t":"ok"}"""

    /**
     * Checks a tablet's answer. Returns its device id, or null for anything wrong: not an answer,
     * a certificate not issued by [ca], out of date, or a bad signature.
     */
    fun verify(text: String, nonce: ByteArray, ca: X509Certificate, now: java.util.Date = java.util.Date()): DeviceId? = runCatching {
        if (field(text, "t") != "auth") return null
        val cert = CertificateFactory.getInstance("X.509")
            .generateCertificate(ByteArrayInputStream(unb64.decode(field(text, "cert")!!))) as X509Certificate
        cert.verify(ca.publicKey)
        cert.checkValidity(now)
        val ok = Signature.getInstance("SHA256withECDSA").apply { initVerify(cert.publicKey); update(CONTEXT); update(nonce) }
            .verify(unb64.decode(field(text, "sig")!!))
        if (!ok) return null
        ShopCerts.deviceOf(cert).takeIf { it.value.isNotBlank() && it.value != "cloud" }
    }.getOrNull()

    /** Reads a top-level string field from these tiny fixed messages, without a JSON library. */
    private fun field(text: String, name: String): String? =
        Regex(""""$name"\s*:\s*"([^"]*)"""").find(text)?.groupValues?.get(1)

    fun pem(cert: X509Certificate): String =
        "-----BEGIN CERTIFICATE-----\n" + Base64.getMimeEncoder(64, "\n".toByteArray()).encodeToString(cert.encoded) + "\n-----END CERTIFICATE-----\n"

    fun readPem(pem: String): X509Certificate =
        CertificateFactory.getInstance("X.509").generateCertificate(ByteArrayInputStream(pem.trim().toByteArray())) as X509Certificate
}
