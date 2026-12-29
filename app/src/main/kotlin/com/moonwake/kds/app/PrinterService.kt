package com.moonwake.kds.app

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.net.wifi.WifiManager
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import android.util.Log
import com.moonwake.kds.core.printer.PrinterServer
import java.net.Inet4Address
import java.net.NetworkInterface

/**
 * Always-on foreground service that makes this tablet a Fresh KDS unit for the Square Terminal
 * (D-026): printer search on UDP 22222, print jobs on TCP 9100, status on TCP 9101.
 */
class PrinterService : Service() {
    private var server: PrinterServer? = null
    private var wakeLock: PowerManager.WakeLock? = null
    private var wifiLock: WifiManager.WifiLock? = null
    private var multicastLock: WifiManager.MulticastLock? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        TicketStore.init(filesDir)
        startInForeground()
        acquireLocks()
        startServer()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (server == null) startServer()
        TicketStore.updateStatus { it.copy(ip = localIp()) }
        return START_STICKY
    }

    override fun onDestroy() {
        server?.close(); server = null
        TicketStore.updateStatus { it.copy(listening = false) }
        multicastLock?.takeIf { it.isHeld }?.release()
        wifiLock?.takeIf { it.isHeld }?.release()
        wakeLock?.takeIf { it.isHeld }?.release()
        super.onDestroy()
    }

    private fun startServer() {
        val s = PrinterServer(
            onTicket = { data, from ->
                TicketStore.received(data, from) // raw bytes on disk first (FR-ORD-12)
                try {
                    KdsApp.ingest(data)           // then the order event, durable and synced
                } catch (e: Exception) {
                    Log.e(TAG, "Ticket saved but not ingested", e)
                }
            },
            log = { msg ->
                Log.i(TAG, msg)
                if (msg.startsWith("Answered printer search")) {
                    val from = msg.substringAfter("from ").substringBefore(' ')
                    TicketStore.updateStatus { it.copy(searchesAnswered = it.searchesAnswered + 1, lastSearchFrom = from) }
                }
            },
        )
        try {
            s.start()
            server = s
            TicketStore.updateStatus { it.copy(listening = true, ip = localIp(), lastError = null) }
        } catch (e: Exception) {
            Log.e(TAG, "Printer emulation failed to start", e)
            TicketStore.updateStatus { it.copy(listening = false, lastError = e.message ?: e.toString()) }
        }
    }

    @Suppress("DEPRECATION")
    private fun acquireLocks() {
        val pm = getSystemService(Context.POWER_SERVICE) as PowerManager
        wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "MoonKds:printer").apply {
            setReferenceCounted(false); acquire()
        }
        val wm = applicationContext.getSystemService(Context.WIFI_SERVICE) as WifiManager
        val mode = if (Build.VERSION.SDK_INT >= 29) WifiManager.WIFI_MODE_FULL_LOW_LATENCY else WifiManager.WIFI_MODE_FULL_HIGH_PERF
        wifiLock = wm.createWifiLock(mode, "MoonKds:wifi").apply { setReferenceCounted(false); acquire() }
        multicastLock = wm.createMulticastLock("MoonKds:discovery").apply { setReferenceCounted(false); acquire() }
    }

    private fun startInForeground() {
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel(CHANNEL, "Printer emulation", NotificationManager.IMPORTANCE_LOW))
        val open = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        val n: Notification = Notification.Builder(this, CHANNEL)
            .setSmallIcon(com.moonwake.kds.R.drawable.ic_stat_printer)
            .setContentTitle("Moon KDS is receiving tickets")
            .setContentText("Fresh KDS unit for the Square Terminal · tablet ${KdsApp.deviceName ?: "?"}")
            .setContentIntent(open)
            .setOngoing(true)
            .build()
        if (Build.VERSION.SDK_INT >= 29) {
            startForeground(NOTIF_ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE)
        } else {
            startForeground(NOTIF_ID, n)
        }
    }

    companion object {
        private const val TAG = "MoonKdsPrinter"
        private const val CHANNEL = "printer"
        private const val NOTIF_ID = 1

        fun start(context: Context) {
            val i = Intent(context, PrinterService::class.java)
            context.startForegroundService(i)
        }

        /** This tablet's Wi-Fi address, for the status bar and for adding it on the Terminal. */
        fun localIp(): String? = runCatching {
            NetworkInterface.getNetworkInterfaces().toList()
                .filter { it.isUp && !it.isLoopback }
                .sortedBy { if (it.name.startsWith("wlan")) 0 else 1 }
                .flatMap { it.inetAddresses.toList() }
                .firstOrNull { it is Inet4Address && !it.isLoopbackAddress }?.hostAddress
        }.getOrNull()
    }
}
