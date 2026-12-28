package com.moonwake.kds.core.model

import kotlin.random.Random

/** A paired tablet or the cloud. Stable for the device's lifetime (issued at pairing). */
@JvmInline
value class DeviceId(val value: String) : Comparable<DeviceId> {
    override fun compareTo(other: DeviceId) = value.compareTo(other.value)
    override fun toString() = value
}

/** A station, e.g. "espresso", "slow-bar", "expo" (A-06). */
@JvmInline
value class StationId(val value: String) {
    override fun toString() = value

    companion object {
        val EXPO = StationId("expo")
    }
}

/**
 * Identifies one customer order across every ingest path (FR-ORD-03, FR-ORD-10).
 * Ingest derives it from the Square ticket number and business day, so the two printed
 * copies (Expo and Barback) and the API copy all map to the same key.
 */
@JvmInline
value class OrderKey(val value: String) : Comparable<OrderKey> {
    override fun compareTo(other: OrderKey) = value.compareTo(other.value)
    override fun toString() = value
}

/** A line item within an order. Ingest numbers lines by position, so every copy agrees. */
@JvmInline
value class LineId(val value: String) : Comparable<LineId> {
    override fun compareTo(other: LineId) = value.compareTo(other.value)
    override fun toString() = value
}

/** UUIDv7: time-ordered, globally unique event id (§7.2). */
@JvmInline
value class EventId(val value: String) {
    override fun toString() = value

    companion object {
        /** Builds a UUIDv7 from a Unix time in ms and a random source. Pure Kotlin, no platform APIs. */
        fun v7(unixMs: Long, random: Random): EventId {
            val hex = "0123456789abcdef"
            val bytes = ByteArray(16)
            for (i in 0 until 6) bytes[i] = (unixMs ushr (8 * (5 - i))).toByte()
            random.nextBytes(bytes, 6, 16)
            bytes[6] = ((bytes[6].toInt() and 0x0F) or 0x70).toByte() // version 7
            bytes[8] = ((bytes[8].toInt() and 0x3F) or 0x80).toByte() // RFC 4122 variant
            val sb = StringBuilder(36)
            for (i in 0 until 16) {
                if (i == 4 || i == 6 || i == 8 || i == 10) sb.append('-')
                val b = bytes[i].toInt() and 0xFF
                sb.append(hex[b ushr 4]).append(hex[b and 0x0F])
            }
            return EventId(sb.toString())
        }
    }
}
