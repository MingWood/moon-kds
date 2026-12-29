package com.moonwake.kds.core.sync

import com.moonwake.kds.core.model.Config
import com.moonwake.kds.core.model.DeviceId
import com.moonwake.kds.core.model.Event
import com.moonwake.kds.core.model.EventId
import com.moonwake.kds.core.model.Field
import com.moonwake.kds.core.model.FormatRule
import com.moonwake.kds.core.model.Fulfillment
import com.moonwake.kds.core.model.Hlc
import com.moonwake.kds.core.model.Line
import com.moonwake.kds.core.model.LineId
import com.moonwake.kds.core.model.Match
import com.moonwake.kds.core.model.OrderKey
import com.moonwake.kds.core.model.Payload
import com.moonwake.kds.core.model.RoutingRule
import com.moonwake.kds.core.model.Source
import com.moonwake.kds.core.model.StationId
import com.moonwake.kds.core.model.TimerThresholds
import com.moonwake.kds.core.model.VersionVector
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.int
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long
import kotlinx.serialization.json.put

/** A frame or event that couldn't be read. The sender is misbehaving; the frame is dropped. */
class WireException(msg: String, cause: Throwable? = null) : Exception(msg, cause)

/**
 * The wire format (version 1) for events and sync frames: plain JSON with explicit,
 * snake_case names that never follow Kotlin renames. Used on the LAN, through the cloud relay,
 * and as the payload column of the on-tablet SQLite log, so it must stay readable forever:
 * names are locked by golden tests (WireTest), and new fields must be optional.
 *
 * Unknown payload types decode to [Payload.Unknown] and re-encode byte-identical, so an older
 * tablet stores and forwards a newer tablet's events instead of stalling sync.
 */
object Wire {
    const val VERSION = 1
    private val json = Json { prettyPrint = false }

    // ------------------------------------------------------------------ frames

    fun encodeFrame(f: Frame): String = json.encodeToString(JsonElement.serializer(), frameJson(f))

    fun decodeFrame(text: String): Frame = read("frame") {
        val o = json.parseToJsonElement(text).jsonObject
        val from = DeviceId(o.str("from"))
        when (val t = o.str("t")) {
            "hello" -> Frame.Hello(from, vv(o.getValue("vv")))
            "events" -> Frame.Events(
                from,
                o.getValue("events").jsonArray.map { event(it.jsonObject) },
                o["floor"]?.let { vv(it) } ?: VersionVector(),
            )
            "ack" -> Frame.Ack(from, vv(o.getValue("vv")))
            else -> throw WireException("unknown frame type '$t'")
        }
    }

    private fun frameJson(f: Frame): JsonObject = when (f) {
        is Frame.Hello -> buildJsonObject { put("t", "hello"); put("v", VERSION); put("from", f.from.value); put("vv", vvJson(f.vv)) }
        is Frame.Events -> buildJsonObject {
            put("t", "events"); put("v", VERSION); put("from", f.from.value)
            put("events", JsonArray(f.events.map { eventJson(it) }))
            if (f.floor.entries.isNotEmpty()) put("floor", vvJson(f.floor))
        }
        is Frame.Ack -> buildJsonObject { put("t", "ack"); put("v", VERSION); put("from", f.from.value); put("vv", vvJson(f.vv)) }
    }

    fun vvJson(v: VersionVector): JsonObject =
        JsonObject(v.entries.entries.sortedBy { it.key }.associate { it.key.value to JsonPrimitive(it.value) })

    fun vv(e: JsonElement): VersionVector =
        VersionVector(e.jsonObject.entries.associate { DeviceId(it.key) to it.value.jsonPrimitive.long })

    // ------------------------------------------------------------------ events

    fun encodeEvent(e: Event): String = json.encodeToString(JsonElement.serializer(), eventJson(e))

    fun decodeEvent(text: String): Event = read("event") { event(json.parseToJsonElement(text).jsonObject) }

    fun encodePayload(p: Payload): String = when (p) {
        is Payload.Unknown -> p.json // byte-identical pass-through
        else -> json.encodeToString(JsonElement.serializer(), payloadJson(p))
    }

    fun decodePayload(text: String): Payload = read("payload") { payload(json.parseToJsonElement(text).jsonObject, text) }

    private fun eventJson(e: Event) = buildJsonObject {
        put("id", e.id.value)
        put("dev", e.device.value)
        put("seq", e.seq)
        put("hlc", e.hlc.toString())
        put("p", if (e.payload is Payload.Unknown) json.parseToJsonElement((e.payload as Payload.Unknown).json) else payloadJson(e.payload))
    }

    private fun event(o: JsonObject): Event {
        val p = o.getValue("p").jsonObject
        return Event(
            id = EventId(o.str("id")),
            device = DeviceId(o.str("dev")),
            seq = o.getValue("seq").jsonPrimitive.long,
            hlc = Hlc.parse(o.str("hlc")),
            payload = payload(p, null),
        )
    }

    // ------------------------------------------------------------------ payloads

    private fun payloadJson(p: Payload): JsonObject = when (p) {
        is Payload.OrderReceived -> buildJsonObject {
            put("t", "order_received"); put("order", p.order.value); put("source", p.source.wire())
            put("ticket", p.ticketNumber); putOpt("customer", p.customerName)
            put("fulfillment", p.fulfillment.wire())
            put("lines", JsonArray(p.lines.map { lineJson(it) }))
            putOpt("square_order_id", p.squareOrderId)
        }
        is Payload.ItemBumped -> lineStation("item_bumped", p.order, p.line, p.station)
        is Payload.ItemUnbumped -> lineStation("item_unbumped", p.order, p.line, p.station)
        is Payload.TicketBumped -> buildJsonObject { put("t", "ticket_bumped"); put("order", p.order.value); put("station", p.station.value) }
        is Payload.TicketRecalled -> buildJsonObject { put("t", "ticket_recalled"); put("order", p.order.value); put("station", p.station.value) }
        is Payload.ItemChecked -> buildJsonObject { put("t", "item_checked"); put("order", p.order.value); put("line", p.line.value) }
        is Payload.ItemUnchecked -> buildJsonObject { put("t", "item_unchecked"); put("order", p.order.value); put("line", p.line.value) }
        is Payload.TicketCleared -> buildJsonObject { put("t", "ticket_cleared"); put("order", p.order.value) }
        is Payload.ItemMoved -> buildJsonObject {
            put("t", "item_moved"); put("order", p.order.value); put("line", p.line.value); put("to", p.to.value)
        }
        is Payload.NumberAssigned -> buildJsonObject {
            put("t", "number_assigned"); put("order", p.order.value); put("day", p.day); put("number", p.number)
        }
        is Payload.ConfigChanged -> buildJsonObject { put("t", "config_changed"); put("version", p.version); put("config", configJson(p.config)) }
        is Payload.Unknown -> json.parseToJsonElement(p.json).jsonObject
    }

    private fun payload(o: JsonObject, raw: String?): Payload {
        fun order() = OrderKey(o.str("order"))
        fun line() = LineId(o.str("line"))
        fun station() = StationId(o.str("station"))
        return when (val t = o.str("t")) {
            "order_received" -> Payload.OrderReceived(
                order = order(),
                source = source(o.str("source")),
                ticketNumber = o.optStr("ticket") ?: "",
                customerName = o.optStr("customer"),
                fulfillment = fulfillment(o.optStr("fulfillment")) ?: Fulfillment.UNKNOWN,
                lines = o.getValue("lines").jsonArray.map { line(it.jsonObject) },
                squareOrderId = o.optStr("square_order_id"),
            )
            "item_bumped" -> Payload.ItemBumped(order(), line(), station())
            "item_unbumped" -> Payload.ItemUnbumped(order(), line(), station())
            "ticket_bumped" -> Payload.TicketBumped(order(), station())
            "ticket_recalled" -> Payload.TicketRecalled(order(), station())
            "item_checked" -> Payload.ItemChecked(order(), line())
            "item_unchecked" -> Payload.ItemUnchecked(order(), line())
            "ticket_cleared" -> Payload.TicketCleared(order())
            "item_moved" -> Payload.ItemMoved(order(), line(), StationId(o.str("to")))
            "number_assigned" -> Payload.NumberAssigned(order(), o.str("day"), o.getValue("number").jsonPrimitive.int)
            "config_changed" -> Payload.ConfigChanged(o.getValue("version").jsonPrimitive.long, config(o.getValue("config").jsonObject))
            else -> Payload.Unknown(t, raw ?: json.encodeToString(JsonElement.serializer(), o))
        }
    }

    private fun lineStation(t: String, order: OrderKey, line: LineId, station: StationId) = buildJsonObject {
        put("t", t); put("order", order.value); put("line", line.value); put("station", station.value)
    }

    private fun lineJson(l: Line) = buildJsonObject {
        put("id", l.id.value); put("name", l.name); put("qty", l.qty)
        putOpt("category", l.category)
        if (l.modifiers.isNotEmpty()) put("modifiers", JsonArray(l.modifiers.map { JsonPrimitive(it) }))
        putOpt("note", l.note)
        putOpt("fulfillment", l.fulfillment?.wire())
    }

    private fun line(o: JsonObject) = Line(
        id = LineId(o.str("id")),
        name = o.str("name"),
        qty = o["qty"]?.jsonPrimitive?.intOrNull ?: 1,
        category = o.optStr("category"),
        modifiers = o["modifiers"]?.jsonArray?.map { it.jsonPrimitive.content } ?: emptyList(),
        note = o.optStr("note"),
        fulfillment = fulfillment(o.optStr("fulfillment")),
    )

    // ------------------------------------------------------------------ config

    private fun matchJson(m: Match) = buildJsonObject {
        put("field", m.field.name.lowercase())
        put("any_of", JsonArray(m.anyOf.map { JsonPrimitive(it) }))
        if (m.exact) put("exact", true)
    }

    private fun match(o: JsonObject) = Match(
        field = Field.valueOf(o.str("field").uppercase()),
        anyOf = o.getValue("any_of").jsonArray.map { it.jsonPrimitive.content },
        exact = o["exact"]?.jsonPrimitive?.booleanOrNull ?: false,
    )

    private fun timersJson(t: TimerThresholds) = buildJsonObject { put("yellow_s", t.yellowAfterS); put("red_s", t.redAfterS) }
    private fun timers(o: JsonObject) = TimerThresholds(o.getValue("yellow_s").jsonPrimitive.int, o.getValue("red_s").jsonPrimitive.int)

    private fun configJson(c: Config) = buildJsonObject {
        put("routing", JsonArray(c.routing.map { r -> buildJsonObject { put("match", matchJson(r.match)); put("station", r.station.value) } }))
        put("default_station", c.defaultStation.value)
        put("formatting", JsonArray(c.formatting.map { f ->
            buildJsonObject {
                put("id", f.id); put("match", matchJson(f.match)); put("label", f.label); put("color", f.color)
                put("priority", f.priority)
                put("stations", f.stations?.let { s -> JsonArray(s.map { JsonPrimitive(it.value) }.sortedBy { it.content }) } ?: JsonNull)
                put("enabled", f.enabled)
            }
        }))
        put("timers", JsonObject(c.timers.entries.sortedBy { it.key }.associate { it.key to timersJson(it.value) }))
        put("default_timers", timersJson(c.defaultTimers))
    }

    private fun config(o: JsonObject) = Config(
        routing = o["routing"]?.jsonArray?.map { r ->
            val ro = r.jsonObject
            RoutingRule(match(ro.getValue("match").jsonObject), StationId(ro.str("station")))
        } ?: emptyList(),
        defaultStation = o.optStr("default_station")?.let { StationId(it) } ?: StationId.EXPO,
        formatting = o["formatting"]?.jsonArray?.map { f ->
            val fo = f.jsonObject
            FormatRule(
                id = fo.str("id"), match = match(fo.getValue("match").jsonObject), label = fo.str("label"),
                color = fo.str("color"), priority = fo["priority"]?.jsonPrimitive?.intOrNull ?: 0,
                stations = fo["stations"]?.takeIf { it !is JsonNull }?.jsonArray?.map { StationId(it.jsonPrimitive.content) }?.toSet(),
                enabled = fo["enabled"]?.jsonPrimitive?.boolean ?: true,
            )
        } ?: emptyList(),
        timers = o["timers"]?.jsonObject?.entries?.associate { it.key to timers(it.value.jsonObject) } ?: emptyMap(),
        defaultTimers = o["default_timers"]?.jsonObject?.let { timers(it) } ?: TimerThresholds(180, 300),
    )

    // ------------------------------------------------------------------ enums and helpers

    private fun Source.wire() = when (this) { Source.PRINTER -> "printer"; Source.SQUARE_API -> "square_api" }
    private fun source(s: String) = when (s) {
        "printer" -> Source.PRINTER
        "square_api" -> Source.SQUARE_API
        else -> throw WireException("unknown source '$s'")
    }

    private fun Fulfillment.wire() = when (this) {
        Fulfillment.HERE -> "here"; Fulfillment.TO_GO -> "to_go"; Fulfillment.MIXED -> "mixed"; Fulfillment.UNKNOWN -> "unknown"
    }
    private fun fulfillment(s: String?) = when (s) {
        null -> null
        "here" -> Fulfillment.HERE; "to_go" -> Fulfillment.TO_GO; "mixed" -> Fulfillment.MIXED
        else -> Fulfillment.UNKNOWN // newer values degrade gracefully
    }

    private fun JsonObject.str(k: String): String =
        (this[k] ?: throw WireException("missing '$k'")).jsonPrimitive.content
    private fun JsonObject.optStr(k: String): String? = this[k]?.takeIf { it !is JsonNull }?.jsonPrimitive?.content
    private fun kotlinx.serialization.json.JsonObjectBuilder.putOpt(k: String, v: String?) { if (v != null) put(k, v) }

    private inline fun <T> read(what: String, block: () -> T): T = try {
        block()
    } catch (e: WireException) {
        throw e
    } catch (e: Exception) {
        throw WireException("bad $what: ${e.message}", e)
    }
}
