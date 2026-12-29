package com.moonwake.kds.core.model

import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class HlcTest {
    private val a = DeviceId("a")
    private val b = DeviceId("b")

    @Test
    fun `local ticks always increase, even if the wall clock stands still or goes back`() {
        var wall = 1_000L
        val c = HlcClock(a) { wall }
        val t1 = c.tick(); val t2 = c.tick()
        wall = 500 // clock jumped backwards
        val t3 = c.tick()
        assertTrue(t1 < t2 && t2 < t3)
    }

    @Test
    fun `an event created after seeing a remote one sorts after it, despite clock skew`() {
        val fast = HlcClock(a) { 10_000L } // 10 s ahead
        val slow = HlcClock(b) { 1_000L }
        val remote = fast.tick()
        slow.observe(remote)
        val local = slow.tick()
        assertTrue(local > remote, "$local should sort after $remote")
    }

    @Test
    fun `ties break on device id, so no two timestamps compare equal`() {
        assertTrue(Hlc(1, 0, a) < Hlc(1, 0, b))
    }

    @Test
    fun `wire form round-trips`() {
        val h = Hlc(1730459422137, 3, DeviceId("tab-expo"))
        assertEquals("1730459422137.0003@tab-expo", h.toString())
        assertEquals(h, Hlc.parse(h.toString()))
    }
}

class EventIdTest {
    @Test
    fun `v7 ids have the right shape and sort by time`() {
        val r = Random(1)
        val early = EventId.v7(1_700_000_000_000, r).value
        val late = EventId.v7(1_700_000_000_001, r).value
        assertTrue(Regex("^[0-9a-f]{8}-[0-9a-f]{4}-7[0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}$").matches(early), early)
        assertTrue(early < late)
    }
}

class VersionVectorTest {
    private val a = DeviceId("a")
    private val b = DeviceId("b")

    @Test
    fun `dominates and merge`() {
        val x = VersionVector().with(a, 3).with(b, 1)
        val y = VersionVector().with(a, 2)
        assertTrue(x.dominates(y))
        assertFalse(y.dominates(x))
        assertEquals(VersionVector().with(a, 3).with(b, 1), y.merge(x))
        assertEquals(x, x.with(a, 2)) // never goes backwards
    }
}
