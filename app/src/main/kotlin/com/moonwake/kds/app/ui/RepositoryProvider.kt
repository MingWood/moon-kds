package com.moonwake.kds.app.ui

import android.content.Context
import com.moonwake.kds.app.TicketStore
import com.moonwake.kds.app.data.InMemoryKdsRepository
import com.moonwake.kds.app.data.KdsRepository
import com.moonwake.kds.core.model.DeviceId
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import java.util.UUID

/**
 * TEMPORARY until storage and sync are merged: the screens get their repository here.
 * At merge, make [repository] return `KdsApp.repository` and delete the rest of this file.
 *
 * Meanwhile: an in-memory repository fed from TicketStore (printer tickets on this tablet only,
 * not durable, not synced), with the printer status copied into health.
 */
object RepositoryProvider {
    @Volatile private var repo: InMemoryKdsRepository? = null

    fun repository(context: Context): KdsRepository = repo ?: synchronized(this) {
        repo ?: create(context.applicationContext).also { repo = it }
    }

    private fun create(context: Context): InMemoryKdsRepository {
        val prefs = context.getSharedPreferences("moon-kds", Context.MODE_PRIVATE)
        val id = prefs.getString("device_id", null) ?: ("tab-" + UUID.randomUUID().toString().take(8)).also {
            prefs.edit().putString("device_id", it).apply()
        }
        var feedTime = 0L
        val r = InMemoryKdsRepository(DeviceId(id), DefaultConfig.config, now = { if (feedTime > 0) feedTime else System.currentTimeMillis() })
        val seen = HashSet<String>()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        scope.launch {
            TicketStore.tickets.collect { list ->
                synchronized(r) {
                    for (t in list.sortedBy { it.receivedAtMs }) {
                        val p = t.payload ?: continue
                        if (!seen.add(p.order.value)) continue
                        feedTime = t.receivedAtMs
                        try { r.submit(p) } finally { feedTime = 0L }
                    }
                }
            }
        }
        scope.launch {
            TicketStore.status.collect { s ->
                r.healthState.value = r.healthState.value.copy(
                    ip = s.ip, printerListening = s.listening, printerSearchesAnswered = s.searchesAnswered, printerError = s.lastError,
                )
            }
        }
        return r
    }
}

/** Which station this tablet shows, kept across restarts. */
object StationPrefs {
    fun get(context: Context): String? =
        context.getSharedPreferences("moon-kds", Context.MODE_PRIVATE).getString("station", null)

    fun set(context: Context, station: String) =
        context.getSharedPreferences("moon-kds", Context.MODE_PRIVATE).edit().putString("station", station).apply()
}
