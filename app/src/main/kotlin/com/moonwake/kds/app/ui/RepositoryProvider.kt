package com.moonwake.kds.app.ui

import android.content.Context
import com.moonwake.kds.app.KdsApp
import com.moonwake.kds.app.data.KdsRepository

/** The screens' single way to reach the data side: the durable, synced repository opened by [KdsApp]. */
object RepositoryProvider {
    @Suppress("UNUSED_PARAMETER")
    fun repository(context: Context): KdsRepository = KdsApp.repository
}

/** Which station this tablet shows, kept across restarts. */
object StationPrefs {
    fun get(context: Context): String? =
        context.getSharedPreferences("moon-kds", Context.MODE_PRIVATE).getString("station", null)

    fun set(context: Context, station: String) =
        context.getSharedPreferences("moon-kds", Context.MODE_PRIVATE).edit().putString("station", station).apply()
}
