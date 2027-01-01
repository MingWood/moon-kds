package com.moonwake.kds.app

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.moonwake.kds.app.labels.LabelTestScreen
import com.moonwake.kds.app.ui.RepositoryProvider
import com.moonwake.kds.app.ui.StationPicker
import com.moonwake.kds.app.ui.StationPrefs
import com.moonwake.kds.app.ui.StationScreen
import com.moonwake.kds.core.model.StationId
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

// Dark KDS palette from docs/mockups/round1.html.
private val Bg = Color(0xFF0E1013)
private val Bar = Color(0xFF181C21)
private val Card = Color(0xFF1A1E23)
private val CardHead = Color(0xFF20262D)
private val TextMain = Color(0xFFE9ECEF)
private val TextDim = Color(0xFFAAB3BD)
private val Green = Color(0xFF46D18A)
private val Amber = Color(0xFFE0A419)
private val Red = Color(0xFFFF5D5D)
private val Mint = Color(0xFF9FD3FF)

/**
 * Root screen: the station screen for the station this tablet is set to (asked on first run),
 * with the printer diagnostics one tap away (the ⋯ button), as before.
 */
@Composable
fun KdsScreen(batteryOptimised: () -> Boolean, onFixBattery: () -> Unit) {
    val context = LocalContext.current
    val repo = remember { RepositoryProvider.repository(context) }
    var station by remember { mutableStateOf(StationPrefs.get(context)?.let { StationId(it) }) }
    var picking by remember { mutableStateOf(station == null) }
    var diagnostics by remember { mutableStateOf(false) }
    var labelTest by remember { mutableStateOf(false) }
    val s = station
    when {
        labelTest -> {
            BackHandler { labelTest = false }
            LabelTestScreen(onBack = { labelTest = false })
        }
        diagnostics -> {
            BackHandler { diagnostics = false }
            DiagnosticsScreen(batteryOptimised, onFixBattery, onBack = { diagnostics = false }, onLabelTest = { labelTest = true })
        }
        s != null -> StationScreen(
            repo, s, onPickStation = { picking = true }, onDiagnostics = { diagnostics = true },
            batteryOptimised = batteryOptimised(), onFixBattery = onFixBattery,
        )
        else -> Box(Modifier.fillMaxSize().background(Bg))
    }
    if (picking) {
        StationPicker(
            current = station,
            onPick = { id -> StationPrefs.set(context, id.value); station = id; picking = false },
            onDismiss = if (station != null) ({ picking = false }) else null,
        )
    }
}

/** The printer test screen from 0.1: every received print job, parsed, with its raw lines. */
@Composable
fun DiagnosticsScreen(batteryOptimised: () -> Boolean, onFixBattery: () -> Unit, onBack: () -> Unit, onLabelTest: () -> Unit) {
    val tickets by TicketStore.tickets.collectAsStateWithLifecycle()
    val status by TicketStore.status.collectAsStateWithLifecycle()
    var open by remember { mutableStateOf<TicketUi?>(null) }
    Column(Modifier.fillMaxSize().background(Bg)) {
        StatusBar(status, tickets.size, batteryOptimised(), onFixBattery, onBack, onLabelTest)
        if (tickets.isEmpty()) {
            Empty(status)
        } else {
            LazyVerticalGrid(
                columns = GridCells.Adaptive(300.dp),
                modifier = Modifier.fillMaxSize().padding(8.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                items(tickets, key = { it.id }) { t -> TicketCard(t) { open = t } }
            }
        }
    }
    open?.let { t -> RawDialog(t) { open = null } }
}

@Composable
private fun StatusBar(s: PrinterStatus, count: Int, batteryOptimised: Boolean, onFixBattery: () -> Unit, onBack: () -> Unit, onLabelTest: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().background(Bar).padding(horizontal = 16.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(18.dp),
    ) {
        Text(
            "‹ Back", color = Mint, fontSize = 20.sp, fontWeight = FontWeight.Bold,
            modifier = Modifier.clip(RoundedCornerShape(8.dp)).clickable { onBack() }.padding(horizontal = 10.dp, vertical = 10.dp),
        )
        Text("Printer diagnostics", color = TextMain, fontSize = 22.sp, fontWeight = FontWeight.Bold)
        Text(
            "Label printer test", color = Mint, fontSize = 18.sp, fontWeight = FontWeight.Bold,
            modifier = Modifier.clip(RoundedCornerShape(8.dp)).background(CardHead).clickable { onLabelTest() }.padding(horizontal = 12.dp, vertical = 8.dp),
        )
        Spacer(Modifier.weight(1f))
        Dot(if (s.listening) Green else Red, if (s.listening) "Fresh KDS emulation on" else "Not listening")
        Text("IP ${s.ip ?: "—"}", color = TextMain, fontSize = 17.sp)
        Text("Searches answered ${s.searchesAnswered}", color = TextDim, fontSize = 17.sp)
        Text("Tickets $count", color = TextDim, fontSize = 17.sp)
        if (batteryOptimised) {
            Text(
                "Battery saver on: tap to fix",
                color = Color(0xFF1B1400), fontSize = 16.sp, fontWeight = FontWeight.Bold,
                modifier = Modifier.clip(RoundedCornerShape(8.dp)).background(Amber).clickable { onFixBattery() }
                    .padding(horizontal = 12.dp, vertical = 6.dp),
            )
        }
    }
    s.lastError?.let {
        Text("⚠ $it", color = Red, fontSize = 16.sp, modifier = Modifier.fillMaxWidth().background(Bar).padding(16.dp, 4.dp))
    }
}

@Composable
private fun Dot(c: Color, label: String) = Row(verticalAlignment = Alignment.CenterVertically) {
    Box(Modifier.size(12.dp).clip(CircleShape).background(c))
    Spacer(Modifier.width(6.dp))
    Text(label, color = TextMain, fontSize = 17.sp)
}

@Composable
private fun Empty(s: PrinterStatus) = Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Text("No tickets yet", color = TextMain, fontSize = 28.sp, fontWeight = FontWeight.Bold)
        Spacer(Modifier.heightIn(min = 12.dp))
        Text(
            "On the Square Terminal, search for printers and add the Fresh KDS unit at ${s.ip ?: "this tablet's address"}.\n" +
                "Then turn on kitchen tickets for it and ring up a test order.",
            color = TextDim, fontSize = 18.sp,
        )
    }
}

private val clock = SimpleDateFormat("h:mm:ss a", Locale.US)

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun TicketCard(t: TicketUi, onTap: () -> Unit) {
    Column(Modifier.clip(RoundedCornerShape(10.dp)).background(Card).clickable { onTap() }) {
        Row(
            Modifier.fillMaxWidth().background(if (t.problem != null) Color(0xFF4A3410) else CardHead).padding(12.dp, 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(t.customer ?: (t.problem ?: "Ticket"), color = TextMain, fontSize = 22.sp, fontWeight = FontWeight.Bold,
                modifier = Modifier.weight(1f))
            Text(t.time ?: clock.format(Date(t.receivedAtMs)), color = TextDim, fontSize = 16.sp)
        }
        Column(Modifier.padding(12.dp, 8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            if (t.sections.isNotEmpty()) Text(t.sections.joinToString(" + "), color = Mint, fontSize = 15.sp, fontWeight = FontWeight.Bold)
            for (it in t.items) {
                Row {
                    Text("${it.qty}×", color = Mint, fontSize = 20.sp, fontWeight = FontWeight.Bold, modifier = Modifier.width(36.dp))
                    Column {
                        Text(it.name, color = TextMain, fontSize = 20.sp, fontWeight = FontWeight.SemiBold)
                        it.section?.let { s -> Text(s, color = TextDim, fontSize = 13.sp) }
                        if (it.modifiers.isNotEmpty()) {
                            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                it.modifiers.forEach { m -> Pill(m) }
                            }
                        }
                        it.notes.forEach { n -> Text("“$n”", color = Amber, fontSize = 16.sp) }
                    }
                }
            }
            if (t.needsCheck) {
                Text("⚠ Check ticket" + (t.problem?.let { " · $it" } ?: ""), color = Amber, fontSize = 15.sp, fontWeight = FontWeight.Bold)
            }
            Text("from ${t.from} · ${t.bytes} bytes · ${clock.format(Date(t.receivedAtMs))}", color = TextDim, fontSize = 12.sp)
        }
    }
}

@Composable
private fun Pill(text: String) = Text(
    text.uppercase(), color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.Bold,
    modifier = Modifier.clip(RoundedCornerShape(5.dp)).background(Color(TicketMapper.pillColor(text))).padding(7.dp, 3.dp),
)

@Composable
private fun RawDialog(t: TicketUi, onClose: () -> Unit) {
    Box(Modifier.fillMaxSize().background(Color(0xCC000000)).clickable { onClose() }, contentAlignment = Alignment.Center) {
        Column(Modifier.fillMaxWidth(0.7f).clip(RoundedCornerShape(14.dp)).background(Bar).padding(20.dp)) {
            Text("Raw ticket · ${t.id}", color = TextMain, fontSize = 20.sp, fontWeight = FontWeight.Bold)
            t.orderKey?.let { Text("Order key $it", color = TextDim, fontSize = 13.sp) }
            Text("**bold**   [highlighted]   · tap anywhere to close", color = TextDim, fontSize = 13.sp)
            Spacer(Modifier.heightIn(min = 10.dp))
            LazyColumn(Modifier.heightIn(max = 560.dp)) {
                items(t.rawLines) { l -> Text(l, color = TextMain, fontFamily = FontFamily.Monospace, fontSize = 15.sp) }
            }
        }
    }
}
