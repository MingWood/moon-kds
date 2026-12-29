package com.moonwake.kds.app

import com.moonwake.kds.app.data.DurableKdsRepository
import com.moonwake.kds.app.data.PeerList
import com.moonwake.kds.app.data.TabletIdentity
import com.moonwake.kds.core.model.DeviceId
import com.moonwake.kds.core.model.VersionVector
import com.moonwake.kds.core.net.PeerAddress
import com.moonwake.kds.core.sync.PeerStatus
import com.moonwake.kds.core.sync.SyncStatus
import java.io.File
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

class DurableDataTest {
    @Test
    fun `peers file - id and address per line, comments and junk ignored`() {
        val p = PeerList.parse(
            """
            # Expo and Barback
            tab-1a2b3c 192.168.4.226
            tab-9f8e7d 192.168.4.227:7444   # odd port
            not a line
            BAD_ID 1.2.3.4
            """.trimIndent(),
        )
        assertEquals(listOf(PeerAddress(DeviceId("tab-1a2b3c"), "192.168.4.226"), PeerAddress(DeviceId("tab-9f8e7d"), "192.168.4.227", 7444)), p)
    }

    @Test
    fun `device id is made once and kept`() {
        val dir = Files.createTempDirectory("id").toFile()
        try {
            val a = TabletIdentity.deviceId(dir)
            assertTrue(Regex("^tab-[0-9a-f]{6}$").matches(a.value))
            assertEquals(a, TabletIdentity.deviceId(dir))
            File(dir, "device_id").delete()
            assertNotEquals(a, TabletIdentity.deviceId(dir), "a wiped tablet is a new tablet")
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun `dev identity is refused outside debug builds and reloads from disk`() {
        val dir = Files.createTempDirectory("id").toFile()
        try {
            kotlin.test.assertFailsWith<IllegalStateException> { TabletIdentity.load(dir, debugBuild = false) }
            val a = TabletIdentity.load(dir, debugBuild = true)
            val b = TabletIdentity.load(dir, debugBuild = true)
            assertEquals(a.cert, b.cert)
            assertEquals(TabletIdentity.deviceId(dir), a.device)
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun `health shows printer and peers, without the cloud row`() {
        val b = DeviceId("tab-b")
        val s = SyncStatus(
            DeviceId("tab-a"), VersionVector(),
            mapOf(
                b to PeerStatus(b, true, 5L, VersionVector(), weAreBehindBy = 2, peerIsBehindBy = 3),
                DeviceId("cloud") to PeerStatus(DeviceId("cloud"), false, null, VersionVector(), 0, 0),
            ),
            VersionVector(),
        )
        val h = DurableKdsRepository.toHealth(PrinterStatus(listening = true, ip = "192.168.4.226", searchesAnswered = 4), s)
        assertEquals("192.168.4.226", h.ip)
        assertEquals(4, h.printerSearchesAnswered)
        assertEquals(listOf(b), h.peers.map { it.device })
        assertEquals(3, h.peers.single().theyLackEvents)
        assertEquals(2, h.peers.single().weLackEvents)
        assertEquals(false, h.cloudConnected)
    }
}
