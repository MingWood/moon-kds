package com.moonwake.kds.core.model

/**
 * For each device, the highest seq such that every event 1..seq from that device is held (§7.2).
 * Comparing two vectors tells a peer exactly which events to send.
 */
data class VersionVector(val entries: Map<DeviceId, Long> = emptyMap()) {
    operator fun get(device: DeviceId): Long = entries[device] ?: 0L

    fun with(device: DeviceId, seq: Long): VersionVector =
        if (seq <= get(device)) this else VersionVector(entries + (device to seq))

    /** True if this vector has seen everything [other] has. */
    fun dominates(other: VersionVector): Boolean = other.entries.all { (d, s) -> get(d) >= s }

    fun merge(other: VersionVector): VersionVector =
        VersionVector((entries.keys + other.entries.keys).associateWith { maxOf(get(it), other[it]) })

    override fun toString() = entries.entries.sortedBy { it.key }.joinToString(" ", "vv[", "]") { "${it.key}:${it.value}" }
}
