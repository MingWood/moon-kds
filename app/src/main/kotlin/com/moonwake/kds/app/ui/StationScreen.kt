package com.moonwake.kds.app.ui

import com.moonwake.kds.core.model.DefaultConfig
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.TileMode
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.layout.SubcomposeLayout
import androidx.compose.ui.layout.Layout
import androidx.compose.runtime.key
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.moonwake.kds.app.TicketMapper
import com.moonwake.kds.app.data.DeviceHealth
import com.moonwake.kds.app.data.KdsOrder
import com.moonwake.kds.app.data.KdsRepository
import com.moonwake.kds.core.model.Fulfillment
import com.moonwake.kds.core.model.StationId
import com.moonwake.kds.core.state.LineState
import com.moonwake.kds.core.state.TimerColor
import kotlinx.coroutines.delay

private fun fulfillmentLabel(f: Fulfillment?): String? = when (f) {
    Fulfillment.HERE -> "FOR HERE"
    Fulfillment.TO_GO -> "TO GO"
    Fulfillment.MIXED -> "MIXED"
    else -> null
}

@Composable
private fun T(
    text: String, size: TextUnit, color: Color = Kds.Text, weight: FontWeight = FontWeight.SemiBold,
    modifier: Modifier = Modifier, decoration: TextDecoration? = null, maxLines: Int = Int.MAX_VALUE,
    align: TextAlign? = null,
) = Text(
    text, modifier = modifier, maxLines = maxLines, overflow = TextOverflow.Ellipsis, textAlign = align,
    style = TextStyle(fontFamily = Kds.Font, fontFeatureSettings = "tnum", fontSize = size, color = color, fontWeight = weight, textDecoration = decoration),
)

/**
 * The station screen (FR-UI-*): open tickets oldest first, tap an item to bump it, bump or clear
 * the ticket, recall from the strip at the bottom. Expo sees every line, with its station.
 */
@Composable
fun StationScreen(
    repo: KdsRepository,
    station: StationId,
    onPickStation: () -> Unit,
    onDiagnostics: () -> Unit,
    batteryOptimised: Boolean,
    onFixBattery: () -> Unit,
) {
    val orders by repo.orders.collectAsStateWithLifecycle()
    val config by repo.config.collectAsStateWithLifecycle()
    val health by repo.health.collectAsStateWithLifecycle()
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(Unit) { while (true) { now = System.currentTimeMillis(); delay(1000) } }
    val actions = remember(repo, station) { StationActions(repo, station) }
    val open = StationLogic.open(orders, station, config, now)
    val recall = StationLogic.recall(orders, station)
    var recallOpen by remember { mutableStateOf(false) }

    Column(Modifier.fillMaxSize().background(Kds.Bg)) {
        StatusBar(station, open.size, health, batteryOptimised, onFixBattery, onPickStation, onDiagnostics)
        Box(Modifier.weight(1f).fillMaxWidth()) {
            if (open.isEmpty()) {
                Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.Center, horizontalAlignment = Alignment.CenterHorizontally) {
                    T("All clear", 34.sp, weight = FontWeight.Bold)
                    T("New orders appear here as they come in.", 20.sp, Kds.Dim, FontWeight.Medium)
                }
            } else {
                TicketBoard(Modifier.fillMaxSize().horizontalScroll(rememberScrollState()).padding(12.dp)) {
                    for (t in open) {
                        key(t.order.view.key.value) {
                            TicketCard(t, station, onLine = { l -> actions.tapLine(t.order.view, l) }, onBump = { actions.bumpTicket(t.order.view) })
                        }
                    }
                }
            }
        }
        RecallStrip(recall, station, now, onRecall = { actions.recall(it.view) }, onOpen = { recallOpen = true })
    }
    if (recallOpen) {
        RecallSheet(RecallLogic.finished(orders, station), station, now, onDismiss = { recallOpen = false }) { order, lines ->
            actions.recall(order.view, lines)
            recallOpen = false
        }
    }
}

@Composable
private fun StatusBar(
    station: StationId, count: Int, h: DeviceHealth, batteryOptimised: Boolean, onFixBattery: () -> Unit,
    onPickStation: () -> Unit, onDiagnostics: () -> Unit,
) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = 56.dp).background(Kds.Bar).padding(horizontal = 16.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(20.dp),
    ) {
        Row(
            Modifier.clip(RoundedCornerShape(8.dp)).clickable { onPickStation() }.heightIn(min = 48.dp).padding(horizontal = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            T(DefaultConfig.nameOf(station), 26.sp, weight = FontWeight.Bold)
            T("  ▾", 18.sp, Kds.Mute)
        }
        T("$count open", 20.sp, Kds.Mute, FontWeight.Medium)
        Spacer(Modifier.weight(1f))
        if (batteryOptimised) {
            T("Battery saver on: tap to fix", 16.sp, Kds.OnAmber, FontWeight.Bold,
                Modifier.clip(RoundedCornerShape(8.dp)).background(Kds.HeadAmber).clickable { onFixBattery() }.padding(12.dp, 8.dp))
        }
        PeersIndicator(h)
        Dot(if (h.printerListening) Kds.Ok else Kds.Bad, if (h.printerListening) "Printer on" else "Printer off")
        T("IP ${h.ip ?: "—"}", 17.sp, Kds.ChipText, FontWeight.Medium)
        T("Searches ${h.printerSearchesAnswered}", 17.sp, Kds.Mute, FontWeight.Medium)
        Box(
            Modifier.size(48.dp).clip(RoundedCornerShape(8.dp)).clickable { onDiagnostics() },
            contentAlignment = Alignment.Center,
        ) { T("⋯", 28.sp, Kds.Dim, FontWeight.Bold) }
    }
    h.printerError?.let {
        T("⚠ Printer: $it", 16.sp, Kds.Bad, FontWeight.Medium, Modifier.fillMaxWidth().background(Kds.Bar).padding(16.dp, 4.dp))
    }
}

/** Connected peers; red when a known peer is missing (FR-UI-19). */
@Composable
private fun PeersIndicator(h: DeviceHealth) {
    if (h.peers.isEmpty()) {
        Dot(Kds.Done, "No peers")
        return
    }
    val up = h.peers.count { it.connected }
    Dot(if (up == h.peers.size) Kds.Ok else Kds.Bad, "Peers $up/${h.peers.size}")
}

@Composable
private fun Dot(c: Color, label: String) = Row(verticalAlignment = Alignment.CenterVertically) {
    Box(Modifier.size(11.dp).clip(CircleShape).background(c))
    Spacer(Modifier.width(6.dp))
    T(label, 17.sp, Kds.ChipText, FontWeight.Medium)
}

/** Width of one ticket column. A long ticket grows sideways by whole columns, never needs scrolling. */
private val COLUMN = 260.dp
private val GAP = 12.dp

/**
 * Lays tickets out oldest first, top to bottom then left to right. A ticket that fits under the
 * one above stacks there; otherwise it starts a new column. Multi-column tickets get their own.
 */
@Composable
private fun TicketBoard(modifier: Modifier, content: @Composable () -> Unit) {
    Layout(content, modifier) { measurables, constraints ->
        val gap = GAP.roundToPx()
        val col = COLUMN.roundToPx()
        val height = if (constraints.hasBoundedHeight) constraints.maxHeight else Int.MAX_VALUE
        val placeables = measurables.map { it.measure(Constraints(maxHeight = height)) }
        val packed = BoardPacking.board(placeables.map { it.width to it.height }, col, gap, height)
        val w = packed.width.coerceAtLeast(constraints.minWidth)
        layout(w, if (constraints.hasBoundedHeight) constraints.maxHeight else placeables.maxOfOrNull { it.height } ?: 0) {
            placeables.forEachIndexed { k, p -> p.place(packed.x[k], packed.y[k]) }
        }
    }
}

private fun singleFulfillment(v: com.moonwake.kds.core.state.OrderView): String? = when (v.fulfillment) {
    Fulfillment.HERE -> "FOR HERE"
    Fulfillment.TO_GO -> "TO GO"
    else -> null
}

@Composable
private fun TicketCard(t: StationTicket, station: StationId, onLine: (LineState) -> Unit, onBump: () -> Unit) {
    val expo = station == StationId.EXPO
    val complete = expo && t.allReady
    val (head, headText) = when {
        complete -> Kds.Complete to Color.White
        t.color == TimerColor.RED -> Kds.HeadRed to Color.White
        t.color == TimerColor.YELLOW -> Kds.HeadAmber to Kds.OnAmber
        else -> Kds.HeadGreen to Kds.Text
    }
    val v = t.order.view
    val mixed = v.fulfillment == Fulfillment.MIXED
    val header: @Composable () -> Unit = {
        Column(Modifier.fillMaxWidth()) {
            // Tapping the header does the same as the button: bump here, clear on Expo.
            Row(Modifier.fillMaxWidth().background(head).clickable { onBump() }.heightIn(min = 56.dp).padding(12.dp, 8.dp), verticalAlignment = Alignment.CenterVertically) {
                T(t.order.displayNumber?.let { "#$it" } ?: "#–", 28.sp, headText, FontWeight.Bold)
                Spacer(Modifier.width(8.dp))
                // Long names wrap onto more lines rather than being cut off.
                T(v.customerName ?: "Guest", 20.sp, headText, FontWeight.SemiBold, Modifier.weight(1f))
                T(StationLogic.timerText(t.elapsedS), 22.sp, headText, FontWeight.Bold)
            }
            // The whole order is one kind: say it once, under the header (mixed orders mark each item).
            singleFulfillment(v)?.let {
                T(it, 17.sp, Kds.ChipText, FontWeight.Bold, Modifier.fillMaxWidth().background(Kds.Chip).padding(12.dp, 5.dp))
            }
        }
    }
    val footer: @Composable () -> Unit = {
        val label = when {
            expo -> "Clear"
            else -> "Bump"
        }
        T(
            label, 20.sp, if (complete || !expo) Kds.OnOk else Kds.Text, FontWeight.Bold,
            Modifier.fillMaxWidth().heightIn(min = 56.dp).background(if (complete || !expo) Kds.Ok else Kds.Chip)
                .clickable { onBump() }.padding(vertical = 16.dp),
            align = TextAlign.Center,
        )
    }
    Box(
        Modifier.clip(RoundedCornerShape(10.dp)).background(Kds.Card)
            .border(2.dp, if (complete) Kds.Ok else Color.Transparent, RoundedCornerShape(10.dp)),
    ) {
        SubcomposeLayout { constraints ->
            val col = COLUMN.roundToPx()
            val divider = 1.dp.roundToPx()
            val fixed = { w: Int -> Constraints.fixedWidth(w) }
            val headH = subcompose("h0", header).first().measure(fixed(col)).height
            val footH = subcompose("f0", footer).first().measure(fixed(col)).height
            val lines = subcompose("lines") { for (l in t.lines) LineRow(l, expo, mixed) { onLine(l) } }.map { it.measure(fixed(col)) }
            val budget = if (constraints.hasBoundedHeight) (constraints.maxHeight - headH - footH).coerceAtLeast(1) else Int.MAX_VALUE
            // Fill a column top to bottom; start the next when the next item wouldn't fit.
            val cols = BoardPacking.columns(lines.map { it.height }, budget)
            val w = cols.size * col + (cols.size - 1) * divider
            val bodyH = cols.maxOf { c -> c.sumOf { lines[it].height } }
            val head = subcompose("h", header).first().measure(fixed(w))
            val foot = subcompose("f", footer).first().measure(fixed(w))
            layout(w, head.height + bodyH + foot.height) {
                head.place(0, 0)
                cols.forEachIndexed { ci, c ->
                    var yy = head.height
                    for (k in c) { lines[k].place(ci * (col + divider), yy); yy += lines[k].height }
                }
                foot.place(0, head.height + bodyH)
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun LineRow(l: LineState, expo: Boolean, mixed: Boolean, onTap: () -> Unit) {
    val done = if (expo) l.checked else l.bumped
    val color = if (done) Kds.Done else Kds.Text
    val deco = if (done) TextDecoration.LineThrough else null
    Column(Modifier.fillMaxWidth().background(Kds.Divider).padding(top = 2.dp).background(Kds.Card)) {
        Row(
            Modifier.fillMaxWidth().heightIn(min = 64.dp).clickable { onTap() }.padding(12.dp, 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            T("${l.line.qty}", 22.sp, if (done) Kds.Done else Kds.Qty, FontWeight.Bold, Modifier.widthIn(min = 26.dp), decoration = deco)
            Column(Modifier.weight(1f)) {
                T(l.line.name, 22.sp, color, FontWeight.SemiBold, decoration = deco)
                if (l.line.modifiers.isNotEmpty()) Spacer(Modifier.heightIn(min = 4.dp))
                if (l.line.modifiers.isNotEmpty()) {
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                        l.line.modifiers.forEach { m -> Pill(m, done) }
                    }
                }
                l.line.note?.let { T("“$it”", 17.sp, if (done) Kds.Done else Kds.Note, FontWeight.Normal, Modifier.padding(top = 4.dp), decoration = deco) }
            }
            // Mixed orders: each item says whether it's for here or to go.
            if (mixed) fulfillmentLabel(l.line.fulfillment)?.let {
                T(if (it == "FOR HERE") "HERE" else it, 15.sp, if (done) Kds.Done else Kds.ChipText, FontWeight.Bold,
                    Modifier.clip(RoundedCornerShape(5.dp)).background(Kds.Chip).padding(7.dp, 4.dp), decoration = deco, maxLines = 1)
            }
        }
    }
}

/** Modifier: regular weight on a light tint of its colour, so the item name stands out above it. */
@Composable
private fun Pill(text: String, done: Boolean) {
    val c = Color(TicketMapper.pillColor(text))
    T(
        text, 16.sp, if (done) Kds.Done else Kds.pillText(c), FontWeight.Normal,
        Modifier.clip(RoundedCornerShape(6.dp)).background(if (done) Color.Transparent else Kds.pillBg(c))
            .border(1.dp, if (done) Kds.Done.copy(alpha = 0.4f) else Kds.pillBorder(c), RoundedCornerShape(6.dp))
            .padding(8.dp, 3.dp),
        decoration = if (done) TextDecoration.LineThrough else null,
    )
}

@Composable
private fun RecallStrip(recall: List<KdsOrder>, station: StationId, now: Long, onRecall: (KdsOrder) -> Unit, onOpen: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().background(Kds.Bar).heightIn(min = 72.dp).padding(horizontal = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        T(
            "Recall ▴", 19.sp, Kds.Text, FontWeight.Bold,
            Modifier.clip(RoundedCornerShape(8.dp)).background(Kds.Chip).clickable { onOpen() }.heightIn(min = 56.dp).padding(18.dp, 15.dp),
        )
        Spacer(Modifier.width(12.dp))
        if (recall.isEmpty()) T("Finished tickets show here", 16.sp, Kds.Done, FontWeight.Normal)
        LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            items(recall, key = { it.view.key.value }) { o ->
                Column(
                    Modifier.clip(RoundedCornerShape(8.dp)).background(Kds.Chip).clickable { onRecall(o) }
                        .heightIn(min = 56.dp).padding(14.dp, 6.dp),
                ) {
                    T((o.displayNumber?.let { "#$it " } ?: "") + (o.view.customerName ?: "Guest"), 18.sp, Kds.Text, FontWeight.SemiBold, maxLines = 1)
                    T(RecallLogic.ago(now, o.view.doneAtMs[station]), 14.sp, Kds.Mute, FontWeight.Normal, maxLines = 1)
                }
            }
        }
    }
}

/** Full-screen picker: which station this tablet shows. Saved by the caller. */
@OptIn(ExperimentalFoundationApi::class, ExperimentalLayoutApi::class)
@Composable
fun StationPicker(current: StationId?, onPick: (StationId) -> Unit, onDismiss: (() -> Unit)?) {
    Box(
        Modifier.fillMaxSize().background(Kds.Scrim).combinedClickable(onClick = { onDismiss?.invoke() }),
        contentAlignment = Alignment.Center,
    ) {
        Column(Modifier.widthIn(max = 900.dp).clip(RoundedCornerShape(16.dp)).background(Kds.Sheet).padding(28.dp)) {
            T("Which station is this tablet?", 28.sp, weight = FontWeight.Bold)
            T("Expo sees every item. Other stations see only what's routed to them.", 18.sp, Kds.Dim, FontWeight.Normal)
            Spacer(Modifier.heightIn(min = 24.dp))
            FlowRow(horizontalArrangement = Arrangement.spacedBy(16.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
                for (st in DefaultConfig.stations) {
                    val sel = st.id == current
                    val shape = RoundedCornerShape(12.dp)
                    Box(
                        Modifier.then(if (sel) Modifier.metalFrame(shape) else Modifier.padding(5.dp))
                            .clip(shape).background(if (sel) Kds.Ok else Kds.Chip)
                            .clickable { onPick(st.id) }.heightIn(min = 80.dp).widthIn(min = 190.dp).padding(24.dp, 20.dp),
                        contentAlignment = Alignment.Center,
                    ) { T(st.name, 25.sp, if (sel) Kds.OnOk else Kds.Text, FontWeight.Bold) }
                }
            }
        }
    }
}

/**
 * A polished-metal frame, like the cursor on a fighting-game character select: a chrome
 * gradient with a highlight that sweeps around the border, and a soft glow.
 */
@Composable
private fun Modifier.metalFrame(shape: RoundedCornerShape): Modifier {
    val sweep by rememberInfiniteTransition(label = "metal").animateFloat(
        0f, 1f, infiniteRepeatable(tween(2200, easing = LinearEasing), RepeatMode.Restart), label = "sweep",
    )
    return this
        .drawBehind {
            // Glow: a few widening translucent strokes outside the frame.
            for (k in 1..3) {
                drawRoundRect(
                    Color(0xFFFFF4C2).copy(alpha = 0.10f / k), topLeft = Offset(-k * 3f, -k * 3f),
                    size = Size(size.width + k * 6f, size.height + k * 6f), cornerRadius = CornerRadius(16.dp.toPx() + k * 3f),
                    style = Stroke(width = 3.dp.toPx()),
                )
            }
            val w = size.width; val h = size.height
            val x = -w + sweep * 3 * w // highlight travels across, then loops
            val chrome = Brush.linearGradient(
                0f to Color(0xFF6E737B), 0.18f to Color(0xFFDADDE2), 0.30f to Color(0xFF8C9097),
                0.42f to Color(0xFFFFFFFF), 0.50f to Color(0xFFFFE9A3), 0.58f to Color(0xFFFFFFFF),
                0.70f to Color(0xFF8C9097), 0.84f to Color(0xFFCFD3D8), 1f to Color(0xFF5F646B),
                start = Offset(x, 0f), end = Offset(x + w, h), tileMode = TileMode.Mirror,
            )
            drawRoundRect(chrome, cornerRadius = CornerRadius(14.dp.toPx()), style = Stroke(width = 5.dp.toPx()))
        }
        .padding(5.dp)
}
