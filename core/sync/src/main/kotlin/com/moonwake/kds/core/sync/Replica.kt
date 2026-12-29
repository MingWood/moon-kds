package com.moonwake.kds.core.sync

import com.moonwake.kds.core.model.DeviceId
import com.moonwake.kds.core.model.Event
import com.moonwake.kds.core.model.EventId
import com.moonwake.kds.core.model.HlcClock
import com.moonwake.kds.core.model.Payload
import com.moonwake.kds.core.model.VersionVector
import kotlin.random.Random

/** Sync protocol frames (§7.2). The same frames go over the LAN WebSocket and the cloud relay. */
sealed interface Frame {
    val from: DeviceId

    /** "Here is everything I have." Sent on connect and every 2 s as anti-entropy. */
    data class Hello(override val from: DeviceId, val vv: VersionVector) : Frame

    /**
     * A batch of events, oldest first per device (max [Replica.BATCH] per frame). [floor] lists
     * devices whose older events the sender no longer serves: the receiver skips up to there.
     */
    data class Events(override val from: DeviceId, val events: List<Event>, val floor: VersionVector = VersionVector()) : Frame

    /** "This is what I have now." Lets the sender continue with the next batch. */
    data class Ack(override val from: DeviceId, val vv: VersionVector) : Frame
}

/**
 * One device's sync engine. Transport-agnostic: the caller delivers frames from peers to
 * [handle] and sends back whatever it returns. Local actions go through [emit], and the
 * returned event is pushed to every peer straight away.
 *
 * Nothing here needs a coordinator: any two devices that can talk converge, and the version
 * vectors make catch-up exact after any outage, reboot or partition.
 */
class Replica(
    val device: DeviceId,
    val log: EventLog,
    private val now: () -> Long,
    private val random: Random,
    private val onApplied: (Event) -> Unit = {},
) {
    val clock = HlcClock(device, now)

    init {
        // On restart, the clock must move past everything already in the log.
        log.maxHlc()?.let { clock.observe(it) }
    }

    /** Records a local action. It is durable in the log before anything is shown or sent (NFR-REL-03). */
    fun emit(payload: Payload): Event {
        val e = Event(
            id = EventId.v7(now(), random),
            device = device,
            seq = log.versionVector()[device] + 1,
            hlc = clock.tick(),
            payload = payload,
        )
        check(log.append(e))
        onApplied(e)
        return e
    }

    fun hello(): Frame.Hello = Frame.Hello(device, log.versionVector())

    fun push(event: Event): Frame.Events = Frame.Events(device, listOf(event))

    fun handle(frame: Frame): List<Frame> = when (frame) {
        is Frame.Hello -> buildList {
            serve(frame.vv, contiguousOnly = false)?.let { add(it) }
            // If the peer has events we lack, ask for them.
            if (!log.versionVector().dominates(frame.vv)) add(hello())
        }
        is Frame.Events -> {
            if (frame.floor.entries.isNotEmpty()) log.raiseFloor(frame.floor)
            for (e in frame.events) {
                clock.observe(e.hlc)
                if (log.append(e)) onApplied(e)
            }
            listOf(Frame.Ack(device, log.versionVector()))
        }
        // Only continue a run the peer can use straight away. Events after a gap we can't fill
        // wait for the next Hello, so a gap on our side costs one batch per Hello, not a loop.
        is Frame.Ack -> listOfNotNull(serve(frame.vv, contiguousOnly = true))
    }

    private fun serve(peer: VersionVector, contiguousOnly: Boolean): Frame.Events? {
        val ours = log.floor()
        val floor = VersionVector(ours.entries.filter { (d, f) -> f > peer[d] })
        val start = peer.merge(floor)
        var missing = log.missingFrom(start, BATCH)
        if (contiguousOnly) {
            val next = HashMap<DeviceId, Long>()
            missing = missing.filter { e ->
                val want = next[e.device] ?: (start[e.device] + 1)
                (e.seq == want).also { if (it) next[e.device] = want + 1 }
            }
        }
        return if (missing.isEmpty() && floor.entries.isEmpty()) null else Frame.Events(device, missing, floor)
    }

    companion object {
        const val BATCH = 500
    }
}
