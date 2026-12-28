package com.moonwake.kds.app

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

/** Starts printer emulation after a reboot or an app update, so the tablet is a printer again without anyone touching it. */
class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action == Intent.ACTION_BOOT_COMPLETED || intent.action == Intent.ACTION_MY_PACKAGE_REPLACED) {
            runCatching { PrinterService.start(context) }
        }
    }
}
