package com.moonwake.kds.core.sync

import com.moonwake.kds.core.model.DeviceId
import com.moonwake.kds.core.model.Event
import com.moonwake.kds.core.model.EventId
import com.moonwake.kds.core.model.Hlc
import com.moonwake.kds.core.model.VersionVector

/**
 * A device's copy of the replicated log (§7.2). On a tablet this is SQLite (WAL, fsync before
 * the UI shows anything, NFR-REL-03); [InMemoryEventLog] is the reference implementation for tests.
 *
 * Events are stored whatever order they arrive in. The version vector only advances over a
 * device's events once there is no gap, so "what am I missing?" always has an exact answer.
 */
interface EventLog {
    /** Stores the event if new. Returns false for a duplicate. */
    fun append(event: Event): Boolean
    fun contains(id: EventId): Boolean
    fun versionVector(): VersionVector
    /** Events [peer] doesn't have according to its vector, oldest first per device, at most [limit]. */
    fun missingFrom(peer: VersionVector, limit: Int = Int.MAX_VALUE): List<Event>
    fun all(): List<Event>
    fun size(): Int
    /**
     * Per device, the seq at or below which this log no longer serves events (they were pruned
     * after the cloud stored them, or the cloud keeps them out of what it relays). A peer below
     * our floor can't get those events from us, and is told to skip them ([raiseFloor]).
     */
    fun floor(): VersionVector = VersionVector()

    /**
     * Accepts that events at or below [floor] will never come: each device's head moves up to
     * the floor (never down), then on over any stored events above it. Used by a new or
     * long-offline tablet, whose peers have pruned old days that the cloud already holds.
     */
    fun raiseFloor(floor: VersionVector)

    /** The latest HLC in the log, so a restarted clock can move past it. Big logs override this. */
    fun maxHlc(): Hlc? = all().maxOfOrNull { it.hlc }
}

class InMemoryEventLog : EventLog {
    private val byId = HashMap<EventId, Event>()
    private val byDevice = HashMap<DeviceId, HashMap<Long, Event>>()
    private var vv = VersionVector()

    override fun append(event: Event): Boolean {
        if (byId.containsKey(event.id)) return false
        val perDevice = byDevice.getOrPut(event.device) { HashMap() }
        // Same device and seq but a different id would mean a corrupt or replayed device: refuse.
        perDevice[event.seq]?.let { require(it.id == event.id) { "Conflicting event for ${event.device}#${event.seq}" } }
        byId[event.id] = event
        perDevice[event.seq] = event
        var top = vv[event.device]
        while (perDevice.containsKey(top + 1)) top++
        vv = vv.with(event.device, top)
        return true
    }

    override fun contains(id: EventId) = byId.containsKey(id)
    override fun versionVector() = vv

    override fun missingFrom(peer: VersionVector, limit: Int): List<Event> {
        val out = ArrayList<Event>()
        for ((device, events) in byDevice.entries.sortedBy { it.key }) {
            val from = peer[device]
            for (seq in events.keys.filter { it > from }.sorted()) {
                if (out.size >= limit) return out
                out += events.getValue(seq)
            }
        }
        return out
    }

    override fun raiseFloor(floor: VersionVector) {
        for ((device, f) in floor.entries) {
            var top = maxOf(vv[device], f)
            val perDevice = byDevice[device].orEmpty()
            while (perDevice.containsKey(top + 1)) top++
            if (top > vv[device]) vv = vv.with(device, top)
        }
    }

    override fun all(): List<Event> = byId.values.sortedWith(compareBy({ it.device }, { it.seq }))
    override fun size() = byId.size
}
