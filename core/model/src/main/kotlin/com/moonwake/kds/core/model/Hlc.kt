package com.moonwake.kds.core.model

/**
 * Hybrid logical clock timestamp (NFR-REL-06, §7.2).
 *
 * Orders events consistently across tablets even when their wall clocks disagree:
 * wall time first, then a logical counter, then the device id as a final tie-break,
 * so no two events ever compare equal.
 */
data class Hlc(val wallMs: Long, val logical: Int, val device: DeviceId) : Comparable<Hlc> {
    override fun compareTo(other: Hlc): Int {
        if (wallMs != other.wallMs) return wallMs.compareTo(other.wallMs)
        if (logical != other.logical) return logical.compareTo(other.logical)
        return device.compareTo(other.device)
    }

    /** Wire form, e.g. "1730459422137.0003@tab-expo". */
    override fun toString() = "$wallMs.${logical.toString().padStart(4, '0')}@$device"

    companion object {
        fun parse(s: String): Hlc {
            val at = s.indexOf('@')
            val dot = s.indexOf('.')
            require(at > 0 && dot in 1 until at) { "Bad HLC: $s" }
            return Hlc(s.substring(0, dot).toLong(), s.substring(dot + 1, at).toInt(), DeviceId(s.substring(at + 1)))
        }
    }
}

/**
 * The clock each device runs. [now] is the device's wall clock in Unix ms (injected, so tests
 * can simulate skew). Standard HLC rules: local events advance past both the wall clock and
 * anything seen before; receiving a remote timestamp pulls the clock forward past it.
 */
class HlcClock(private val device: DeviceId, private val now: () -> Long) {
    private var lastWall = Long.MIN_VALUE
    private var lastLogical = 0

    /** Timestamp for a new local event. */
    fun tick(): Hlc {
        val wall = now()
        if (wall > lastWall) {
            lastWall = wall
            lastLogical = 0
        } else {
            lastLogical++
        }
        return Hlc(lastWall, lastLogical, device)
    }

    /** Merge a timestamp received from a peer, so later local events sort after it. */
    fun observe(remote: Hlc) {
        val wall = now()
        val maxWall = maxOf(wall, lastWall, remote.wallMs)
        lastLogical = when {
            maxWall == lastWall && maxWall == remote.wallMs -> maxOf(lastLogical, remote.logical) + 1
            maxWall == lastWall -> lastLogical + 1
            maxWall == remote.wallMs -> remote.logical + 1
            else -> 0
        }
        lastWall = maxWall
    }
}
