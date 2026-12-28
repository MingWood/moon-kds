package com.moonwake.kds.core.sync

import com.moonwake.kds.core.model.DeviceId
import com.moonwake.kds.core.model.Event
import com.moonwake.kds.core.model.EventId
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

    override fun all(): List<Event> = byId.values.sortedWith(compareBy({ it.device }, { it.seq }))
    override fun size() = byId.size
}
