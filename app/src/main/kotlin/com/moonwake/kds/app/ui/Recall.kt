package com.moonwake.kds.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.moonwake.kds.app.data.KdsOrder
import com.moonwake.kds.core.model.LineId
import com.moonwake.kds.core.model.StationId

/** Recall rules, pure Kotlin so they're unit-tested. */
object RecallLogic {
    /** Tickets finished at [station], most recently finished first. */
    fun finished(orders: List<KdsOrder>, station: StationId): List<KdsOrder> =
        orders.filter { !it.view.isOpenAt(station) && it.view.linesAt(station).isNotEmpty() }
            .sortedByDescending { it.view.doneAtMs[station] ?: it.receivedAtMs }

    /** Every word must appear in the name, the number, or an item's name, modifiers or note. */
    fun matches(o: KdsOrder, station: StationId, query: String): Boolean {
        val words = query.trim().lowercase().split(Regex("\\s+")).filter { it.isNotEmpty() }
        if (words.isEmpty()) return true
        val hay = buildString {
            append(o.view.customerName.orEmpty()).append(' ')
            o.displayNumber?.let { append('#').append(it).append(' ').append(it).append(' ') }
            for (l in o.view.linesAt(station)) {
                append(l.line.name).append(' ')
                l.line.modifiers.forEach { append(it).append(' ') }
                append(l.line.note.orEmpty()).append(' ')
            }
        }.lowercase()
        return words.all { it in hay }
    }

    fun ago(nowMs: Long, thenMs: Long?): String {
        if (thenMs == null) return ""
        val s = ((nowMs - thenMs) / 1000).coerceAtLeast(0)
        return when {
            s < 60 -> "just now"
            s < 3600 -> "${s / 60} min ago"
            else -> "${s / 3600} h ${(s % 3600) / 60} min ago"
        }
    }
}

@Composable
private fun T(text: String, size: TextUnit, color: androidx.compose.ui.graphics.Color = Kds.Text, weight: FontWeight = FontWeight.Normal,
              modifier: Modifier = Modifier, decoration: TextDecoration? = null, maxLines: Int = Int.MAX_VALUE) =
    Text(text, modifier, maxLines = maxLines,
        style = TextStyle(fontFamily = Kds.Font, fontFeatureSettings = "tnum", fontSize = size, color = color, fontWeight = weight, textDecoration = decoration))

/**
 * Recall: every finished ticket, newest first, searchable by name or item. Expand a ticket to
 * recall all of it or only some items. [onRecall] gets null for the whole ticket.
 */
@Composable
fun RecallSheet(
    finished: List<KdsOrder>, station: StationId, now: Long,
    onDismiss: () -> Unit, onRecall: (KdsOrder, Set<LineId>?) -> Unit,
) {
    var query by remember { mutableStateOf("") }
    val expanded = remember { mutableStateMapOf<String, Boolean>() }
    val shown = finished.filter { RecallLogic.matches(it, station, query) }
    Box(Modifier.fillMaxSize().background(Kds.Scrim).clickable(onClick = onDismiss), contentAlignment = Alignment.Center) {
        Column(
            Modifier.widthIn(max = 820.dp).fillMaxWidth(0.9f).fillMaxHeight(0.92f).clip(RoundedCornerShape(16.dp))
                .background(Kds.Sheet).clickable(enabled = false) {}.padding(20.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                T("Recall", 28.sp, weight = FontWeight.Bold, modifier = Modifier.weight(1f))
                T("Close", 19.sp, Kds.Text, FontWeight.SemiBold,
                    Modifier.clip(RoundedCornerShape(8.dp)).background(Kds.Chip).clickable(onClick = onDismiss).padding(18.dp, 12.dp))
            }
            Spacer(Modifier.heightIn(min = 12.dp))
            Box(
                Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).background(Kds.Bg)
                    .border(2.dp, Kds.Divider, RoundedCornerShape(10.dp)).padding(16.dp, 14.dp),
            ) {
                if (query.isEmpty()) T("Search by name or item", 20.sp, Kds.Mute)
                BasicTextField(
                    query, { query = it }, Modifier.fillMaxWidth(), singleLine = true,
                    textStyle = TextStyle(fontFamily = Kds.Font, fontSize = 20.sp, color = Kds.Text),
                    cursorBrush = SolidColor(Kds.Text),
                )
            }
            Spacer(Modifier.heightIn(min = 8.dp))
            if (shown.isEmpty()) T(if (finished.isEmpty()) "Nothing finished yet." else "No match.", 18.sp, Kds.Mute, modifier = Modifier.padding(8.dp))
            LazyColumn(Modifier.fillMaxWidth().weight(1f)) {
                items(shown, key = { it.view.key.value }) { o ->
                    val key = o.view.key.value
                    RecallRow(o, station, now, expanded[key] == true, { expanded[key] = expanded[key] != true }, onRecall)
                }
            }
        }
    }
}

@Composable
private fun RecallRow(o: KdsOrder, station: StationId, now: Long, open: Boolean, onToggle: () -> Unit, onRecall: (KdsOrder, Set<LineId>?) -> Unit) {
    val lines = o.view.linesAt(station)
    // Selected items; all selected means the whole ticket.
    val picked = remember(o.view.key) { mutableStateMapOf<LineId, Boolean>().apply { lines.forEach { put(it.line.id, true) } } }
    val chosen = lines.filter { picked[it.line.id] == true }.map { it.line.id }.toSet()
    val whole = chosen.size == lines.size
    val boxColors = CheckboxDefaults.colors(checkedColor = Kds.Ok, uncheckedColor = Kds.Mute, checkmarkColor = Kds.OnOk)
    Column(Modifier.fillMaxWidth().background(Kds.Divider).padding(top = 2.dp).background(Kds.Sheet)) {
        Row(Modifier.fillMaxWidth().clickable(onClick = onToggle).heightIn(min = 64.dp).padding(8.dp, 6.dp), verticalAlignment = Alignment.CenterVertically) {
            T(if (open) "▾" else "▸", 24.sp, Kds.Mute, FontWeight.Bold, Modifier.width(34.dp))
            Column(Modifier.weight(1f)) {
                T((o.displayNumber?.let { "#$it  " } ?: "") + (o.view.customerName ?: "Guest"), 21.sp, weight = FontWeight.SemiBold)
                T("${lines.size} item${if (lines.size == 1) "" else "s"} · finished ${RecallLogic.ago(now, o.view.doneAtMs[station])}", 15.sp, Kds.Mute)
            }
            if (!open) T("Recall", 18.sp, Kds.Text, FontWeight.SemiBold,
                Modifier.clip(RoundedCornerShape(8.dp)).background(Kds.Chip).clickable { onRecall(o, null) }.padding(18.dp, 12.dp))
        }
        if (open) {
            Column(Modifier.fillMaxWidth().padding(start = 34.dp, end = 8.dp, bottom = 10.dp)) {
                Row(Modifier.fillMaxWidth().clickable { lines.forEach { picked[it.line.id] = !whole } }.heightIn(min = 52.dp),
                    verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(whole, { v -> lines.forEach { picked[it.line.id] = v } }, colors = boxColors)
                    T("Whole ticket", 19.sp, weight = FontWeight.SemiBold)
                }
                for (l in lines) {
                    val on = picked[l.line.id] == true
                    Row(Modifier.fillMaxWidth().clickable { picked[l.line.id] = !on }.heightIn(min = 52.dp).padding(start = 24.dp),
                        verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(on, { picked[l.line.id] = it }, colors = boxColors)
                        Column {
                            T("${l.line.qty} × ${l.line.name}", 19.sp)
                            if (l.line.modifiers.isNotEmpty()) T(l.line.modifiers.joinToString(" · "), 15.sp, Kds.Mute)
                        }
                    }
                }
                Spacer(Modifier.size(6.dp))
                val label = when { whole -> "Recall whole ticket"; chosen.isEmpty() -> "Pick items to recall"; else -> "Recall ${chosen.size} item${if (chosen.size == 1) "" else "s"}" }
                T(label, 19.sp, if (chosen.isEmpty()) Kds.Mute else Kds.OnOk, FontWeight.Bold,
                    Modifier.clip(RoundedCornerShape(8.dp)).background(if (chosen.isEmpty()) Kds.Chip else Kds.Ok)
                        .clickable(enabled = chosen.isNotEmpty()) { onRecall(o, if (whole) null else chosen) }.padding(20.dp, 14.dp))
            }
        }
    }
}
