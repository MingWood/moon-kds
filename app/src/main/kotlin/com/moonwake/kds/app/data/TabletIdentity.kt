package com.moonwake.kds.app.data

import com.moonwake.kds.core.model.DeviceId
import com.moonwake.kds.core.net.DeviceIdentity
import com.moonwake.kds.core.net.ShopCerts
import java.io.File
import java.io.FileOutputStream
import java.security.SecureRandom

/**
 * This tablet's id and its certificate for LAN sync.
 *
 * TEST ONLY (debug builds): the certificate is signed by a shop CA derived from [DEV_SHOP_SEED],
 * which is built into the app, so any two debug tablets trust each other with no pairing step.
 * Anyone with the app could issue themselves a certificate, so a shop build must replace this
 * with real pairing (a CA that lives on the Expo master, D-020); [load] refuses to run otherwise.
 */
object TabletIdentity {
    /** TEST ONLY. Changing it makes a new "shop": tablets with different seeds won't sync. */
    const val DEV_SHOP_SEED = "moonwake-dev-shop-1"
    private val PASSWORD = "moon-kds-dev".toCharArray()

    fun load(filesDir: File, debugBuild: Boolean): DeviceIdentity {
        check(debugBuild) { "dev pairing is for debug builds only; release builds need real pairing" }
        val device = deviceId(filesDir)
        val ca = ShopCerts.devCa(DEV_SHOP_SEED)
        val f = File(filesDir, "identity.p12")
        val stored = runCatching { DeviceIdentity.fromPkcs12(f.readBytes(), PASSWORD) }.getOrNull()
        if (stored != null && stored.device == device && stored.ca.publicKey == ca.cert.publicKey) return stored
        val fresh = ShopCerts.issue(ca, device)
        writeDurably(f, fresh.toPkcs12(PASSWORD))
        return fresh
    }

    /** Generated once ("tab-" and 6 hex digits) and kept for the life of the install. */
    fun deviceId(filesDir: File): DeviceId {
        val f = File(filesDir, "device_id")
        f.takeIf { it.exists() }?.readText()?.trim()?.takeIf { isValid(it) }?.let { return DeviceId(it) }
        val b = ByteArray(3).also { SecureRandom().nextBytes(it) }
        val id = "tab-" + b.joinToString("") { "%02x".format(it) }
        writeDurably(f, id.encodeToByteArray())
        return DeviceId(id)
    }

    fun isValid(id: String) = Regex("^[a-z0-9][a-z0-9-]{2,40}$").matches(id)

    private fun writeDurably(f: File, bytes: ByteArray) {
        val tmp = File(f.parentFile, f.name + ".tmp")
        FileOutputStream(tmp).use { it.write(bytes); it.fd.sync() }
        check(tmp.renameTo(f)) { "could not write ${f.name}" }
    }
}
