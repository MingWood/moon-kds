package com.moonwake.kds.app.ui

import com.moonwake.kds.core.model.Config
import com.moonwake.kds.core.model.Field
import com.moonwake.kds.core.model.Match
import com.moonwake.kds.core.model.RoutingRule
import com.moonwake.kds.core.model.StationId
import com.moonwake.kds.core.model.TimerThresholds

/** A station the tablet can show, with its display name. */
data class StationDef(val id: StationId, val name: String)

/**
 * PLACEHOLDER until Moonbase sends the shop config (ConfigChanged events, FR-CFG-*).
 *
 * Moonwake's stations and routing as a first guess. Printed tickets carry no category yet (the
 * catalog sync isn't built), so item-name rules follow the category rules; anything unmatched
 * goes to Expo, so nothing is ever dropped (FR-RTE-01).
 */
object DefaultConfig {
    val ESPRESSO = StationId("espresso")
    val BATCH = StationId("batch")
    val FOOD = StationId("food")
    val BARBACK = StationId("barback")

    val stations = listOf(
        StationDef(StationId.EXPO, "Expo"),
        StationDef(ESPRESSO, "Espresso"),
        StationDef(BATCH, "Batch / Drip"),
        StationDef(FOOD, "Food"),
        StationDef(BARBACK, "Barback"),
    )

    fun nameOf(id: StationId): String = stations.firstOrNull { it.id == id }?.name ?: id.value

    private fun cat(vararg c: String, to: StationId) = RoutingRule(Match(Field.CATEGORY, c.toList(), exact = true), to)
    private fun item(vararg i: String, to: StationId) = RoutingRule(Match(Field.ITEM, i.toList()), to)

    val config = Config(
        routing = listOf(
            cat("Espresso", "Espresso Drinks", "Coffee", to = ESPRESSO),
            cat("Batch", "Drip", "Brewed Coffee", "Cold Brew", to = BATCH),
            cat("Food", "Toast", "Pastry", "Pastries", "Bakery", to = FOOD),
            cat("Tea", "Non-Coffee", "Refreshers", to = BARBACK),
            item("drip", "batch", "cold brew", "pour over", to = BATCH),
            item("toast", "sando", "sandwich", "bun", "croissant", "muffin", "scone", "cookie", "bagel", "pastry", to = FOOD),
            item("tea", "lemonade", "chai", "refresher", to = BARBACK),
            item("latte", "cappuccino", "cortado", "mocha", "flat white", "espresso", "americano", "macchiato", "matcha", to = ESPRESSO),
        ),
        defaultStation = StationId.EXPO,
        timers = mapOf("Food" to TimerThresholds(300, 480)),
        defaultTimers = TimerThresholds(180, 300),
    )
}
