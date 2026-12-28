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

    /** A batch of events, oldest first per device (max [Replica.BATCH] per frame). */
    data class Events(override val from: DeviceId, val events: List<Event>) : Frame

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
        log.all().forEach { clock.observe(it.hlc) }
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
            val missing = log.missingFrom(frame.vv, BATCH)
            if (missing.isNotEmpty()) add(Frame.Events(device, missing))
            // If the peer has events we lack, ask for them.
            if (!log.versionVector().dominates(frame.vv)) add(hello())
        }
        is Frame.Events -> {
            for (e in frame.events) {
                clock.observe(e.hlc)
                if (log.append(e)) onApplied(e)
            }
            listOf(Frame.Ack(device, log.versionVector()))
        }
        is Frame.Ack -> {
            val missing = log.missingFrom(frame.vv, BATCH)
            if (missing.isNotEmpty()) listOf(Frame.Events(device, missing)) else emptyList()
        }
    }

    companion object {
        const val BATCH = 500
    }
}
