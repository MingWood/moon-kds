package com.moonwake.kds.app.labels

import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.moonwake.kds.app.ui.Kds
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private data class Entry(val text: String, val ok: Boolean)

/** S8: print test labels over USB-C, and watch the connection and the charging (D-029). */
@Composable
fun LabelTestScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    val printer = remember { StarLabelPrinter(context) }
    val scope = rememberCoroutineScope()
    val log = remember { mutableStateListOf<Entry>() }
    var plugged by remember { mutableStateOf<Boolean?>(null) }
    var power by remember { mutableStateOf("") }
    var printing by remember { mutableStateOf(false) }
    var n by remember { mutableIntStateOf(1) }
    fun now() = SimpleDateFormat("h:mm:ss a", Locale.US).format(Date())
    fun note(text: String, ok: Boolean) = log.add(0, Entry("${now()}  $text", ok))

    LaunchedEffect(Unit) {
        while (true) {
            val p = printer.isPluggedIn()
            if (plugged != null && plugged != p) note(if (p) "Printer connected" else "Printer disconnected", p)
            plugged = p
            power = powerText(context)
            delay(1_000)
        }
    }

    fun print(label: (Int, String) -> DrinkLabel) {
        if (printing) return
        printing = true
        val number = n++
        scope.launch {
            try {
                when (val r = printer.print(label(number, now()))) {
                    is PrintResult.Printed -> note(
                        "TEST $number printed: connect ${r.connectMs} ms, print ${r.printMs} ms" +
                            (r.paperWidthMm?.let { ", paper $it mm" } ?: ""), true,
                    )
                    is PrintResult.Failed -> note("TEST $number failed. ${r.reason}", false)
                }
            } finally {
                printing = false
            }
        }
    }

    Column(Modifier.fillMaxSize().background(Kds.Bg)) {
        Row(
            Modifier.fillMaxWidth().background(Kds.Bar).padding(horizontal = 16.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(18.dp),
        ) {
            Text(
                "‹ Back", color = Kds.Qty, fontSize = 20.sp, fontWeight = FontWeight.Bold,
                modifier = Modifier.clip(RoundedCornerShape(8.dp)).clickable { onBack() }.padding(10.dp),
            )
            Text("Label printer test", color = Kds.Text, fontSize = 22.sp, fontWeight = FontWeight.Bold)
        }
        Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
            val on = plugged == true
            Text(
                if (on) "● Star printer connected by USB" else "● No Star printer on USB",
                color = if (on) Kds.Ready else Kds.Bad, fontSize = 22.sp, fontWeight = FontWeight.Bold,
            )
            Text("Tablet battery: $power", color = Kds.Text, fontSize = 20.sp)
            Row(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                Action(if (printing) "Printing…" else "Print short label", !printing) { print(TestLabels::short) }
                Action(if (printing) "Printing…" else "Print long label", !printing) { print(TestLabels::long) }
            }
            LazyColumn(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                items(log) { e -> Text(e.text, color = if (e.ok) Kds.Text else Kds.Bad, fontSize = 17.sp) }
            }
        }
    }
}

@Composable
private fun Action(text: String, enabled: Boolean, onClick: () -> Unit) = Text(
    text, color = if (enabled) Kds.OnOk else Kds.ChipText, fontSize = 20.sp, fontWeight = FontWeight.Bold,
    modifier = Modifier.clip(RoundedCornerShape(10.dp)).background(if (enabled) Kds.Ok else Kds.Chip)
        .clickable(enabled = enabled) { onClick() }.padding(horizontal = 22.dp, vertical = 16.dp),
)

private fun powerText(context: Context): String {
    val i = context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED)) ?: return "unknown"
    val level = i.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) * 100 / i.getIntExtra(BatteryManager.EXTRA_SCALE, 100)
    val state = when (i.getIntExtra(BatteryManager.EXTRA_STATUS, -1)) {
        BatteryManager.BATTERY_STATUS_CHARGING -> "charging"
        BatteryManager.BATTERY_STATUS_FULL -> "full"
        else -> if (i.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) != 0) "plugged in, not charging" else "not charging"
    }
    return "$level%, $state"
}
