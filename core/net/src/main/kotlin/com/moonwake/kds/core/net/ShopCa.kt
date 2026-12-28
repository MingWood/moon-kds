package com.moonwake.kds.core.net

import com.moonwake.kds.core.model.DeviceId
import org.bouncycastle.asn1.x500.X500Name
import org.bouncycastle.asn1.x500.style.BCStyle
import org.bouncycastle.asn1.x500.style.IETFUtils
import org.bouncycastle.asn1.x509.BasicConstraints
import org.bouncycastle.asn1.x509.ExtendedKeyUsage
import org.bouncycastle.asn1.x509.Extension
import org.bouncycastle.asn1.x509.KeyPurposeId
import org.bouncycastle.asn1.x509.KeyUsage
import org.bouncycastle.cert.X509v3CertificateBuilder
import org.bouncycastle.cert.jcajce.JcaX509CertificateConverter
import org.bouncycastle.cert.jcajce.JcaX509ExtensionUtils
import org.bouncycastle.cert.jcajce.JcaX509v3CertificateBuilder
import org.bouncycastle.operator.jcajce.JcaContentSignerBuilder
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.math.BigInteger
import java.security.KeyPair
import java.security.KeyPairGenerator
import java.security.KeyStore
import java.security.PrivateKey
import java.security.SecureRandom
import java.security.cert.X509Certificate
import java.security.spec.ECGenParameterSpec
import java.util.Date

/** The shop's certificate authority. Its key stays on the pairing device (Expo master). */
class ShopCa(val cert: X509Certificate, val key: PrivateKey)

/**
 * A tablet's LAN identity: its key, its certificate (CN = device id) signed by the shop CA,
 * and the CA certificate it trusts. Peers are accepted only if their certificate chains to
 * that CA, and their device id is read from the certificate, never from what they claim.
 */
class DeviceIdentity(val device: DeviceId, val key: PrivateKey, val cert: X509Certificate, val ca: X509Certificate) {
    /** For storage on the tablet (app-private file, password from the Android Keystore). */
    fun toPkcs12(password: CharArray): ByteArray {
        val ks = KeyStore.getInstance("PKCS12").apply { load(null, null) }
        ks.setKeyEntry(ALIAS, key, password, arrayOf(cert, ca))
        ks.setCertificateEntry(CA_ALIAS, ca)
        return ByteArrayOutputStream().also { ks.store(it, password) }.toByteArray()
    }

    companion object {
        private const val ALIAS = "device"
        private const val CA_ALIAS = "shop-ca"

        fun fromPkcs12(bytes: ByteArray, password: CharArray): DeviceIdentity {
            val ks = KeyStore.getInstance("PKCS12").apply { load(ByteArrayInputStream(bytes), password) }
            val chain = ks.getCertificateChain(ALIAS).map { it as X509Certificate }
            val cert = chain.first()
            val ca = (ks.getCertificate(CA_ALIAS) ?: chain.last()) as X509Certificate
            return DeviceIdentity(ShopCerts.deviceOf(cert), ks.getKey(ALIAS, password) as PrivateKey, cert, ca)
        }
    }
}

/** Creates the shop CA and device certificates (EC P-256, ECDSA-SHA256). Used at pairing. */
object ShopCerts {
    private const val DAY = 86_400_000L
    private val random = SecureRandom()

    fun newCa(name: String = "Moon KDS shop CA", validDays: Int = 20 * 365, now: Long = System.currentTimeMillis()): ShopCa {
        val kp = ecKeyPair()
        val subject = X500Name("CN=$name")
        val ext = JcaX509ExtensionUtils()
        val b = JcaX509v3CertificateBuilder(subject, serial(), Date(now - DAY), Date(now + validDays * DAY), subject, kp.public)
            .addExtension(Extension.basicConstraints, true, BasicConstraints(0))
            .addExtension(Extension.keyUsage, true, KeyUsage(KeyUsage.keyCertSign or KeyUsage.cRLSign))
            .addExtension(Extension.subjectKeyIdentifier, false, ext.createSubjectKeyIdentifier(kp.public))
        return ShopCa(sign(b, kp.private), kp.private)
    }

    fun issue(ca: ShopCa, device: DeviceId, validDays: Int = 10 * 365, now: Long = System.currentTimeMillis()): DeviceIdentity {
        require(device.value.isNotBlank() && device.value.none { it in ",=+<>#;\"\\" }) { "bad device id '${device.value}'" }
        val kp = ecKeyPair()
        val ext = JcaX509ExtensionUtils()
        val b = JcaX509v3CertificateBuilder(ca.cert, serial(), Date(now - DAY), Date(now + validDays * DAY), X500Name("CN=${device.value}"), kp.public)
            .addExtension(Extension.basicConstraints, true, BasicConstraints(false))
            .addExtension(Extension.keyUsage, true, KeyUsage(KeyUsage.digitalSignature))
            .addExtension(Extension.extendedKeyUsage, false, ExtendedKeyUsage(arrayOf(KeyPurposeId.id_kp_serverAuth, KeyPurposeId.id_kp_clientAuth)))
            .addExtension(Extension.authorityKeyIdentifier, false, ext.createAuthorityKeyIdentifier(ca.cert))
            .addExtension(Extension.subjectKeyIdentifier, false, ext.createSubjectKeyIdentifier(kp.public))
        return DeviceIdentity(device, kp.private, sign(b, ca.key), ca.cert)
    }

    /**
     * TEST ONLY. A shop CA whose key is derived from [seed], so every tablet running a debug
     * build makes the same CA and they can sync without a pairing step. Anyone with the seed can
     * issue certificates, so this must never be used in a shop build: real pairing replaces it.
     */
    fun devCa(seed: String, name: String = "Moon KDS DEV CA (test only)"): ShopCa {
        val curve = org.bouncycastle.asn1.sec.SECNamedCurves.getByName("secp256r1")
        val digest = java.security.MessageDigest.getInstance("SHA-256").digest("moon-kds-dev-ca|$seed".encodeToByteArray())
        val d = BigInteger(1, digest).mod(curve.n.subtract(BigInteger.ONE)).add(BigInteger.ONE)
        val q = curve.g.multiply(d).normalize()
        val spec = java.security.AlgorithmParameters.getInstance("EC").run {
            init(ECGenParameterSpec("secp256r1")); getParameterSpec(java.security.spec.ECParameterSpec::class.java)
        }
        val kf = java.security.KeyFactory.getInstance("EC")
        val priv = kf.generatePrivate(java.security.spec.ECPrivateKeySpec(d, spec))
        val pub = kf.generatePublic(java.security.spec.ECPublicKeySpec(
            java.security.spec.ECPoint(q.affineXCoord.toBigInteger(), q.affineYCoord.toBigInteger()), spec))
        val subject = X500Name("CN=$name")
        val notBefore = 1767225600000L // 2026-01-01: fixed, so every tablet builds the same CA
        val b = JcaX509v3CertificateBuilder(subject, BigInteger.ONE, Date(notBefore), Date(notBefore + 30L * 365 * DAY), subject, pub)
            .addExtension(Extension.basicConstraints, true, BasicConstraints(0))
            .addExtension(Extension.keyUsage, true, KeyUsage(KeyUsage.keyCertSign or KeyUsage.cRLSign))
            .addExtension(Extension.subjectKeyIdentifier, false, JcaX509ExtensionUtils().createSubjectKeyIdentifier(pub))
        return ShopCa(sign(b, priv), priv)
    }

    /** The device id a certificate speaks for: its subject CN. */
    fun deviceOf(cert: X509Certificate): DeviceId {
        val rdn = X500Name.getInstance(cert.subjectX500Principal.encoded).getRDNs(BCStyle.CN).singleOrNull()
            ?: throw IllegalArgumentException("certificate has no single CN")
        return DeviceId(IETFUtils.valueToString(rdn.first.value))
    }

    private fun ecKeyPair(): KeyPair =
        KeyPairGenerator.getInstance("EC").apply { initialize(ECGenParameterSpec("secp256r1"), random) }.generateKeyPair()

    private fun serial() = BigInteger(128, random).abs().add(BigInteger.ONE)

    private fun sign(b: X509v3CertificateBuilder, key: PrivateKey): X509Certificate =
        JcaX509CertificateConverter().getCertificate(b.build(JcaContentSignerBuilder("SHA256withECDSA").build(key)))
}
