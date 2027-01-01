package com.moonwake.kds.app.labels

import android.content.Context
import android.hardware.usb.UsbManager
import android.os.SystemClock
import android.util.Log
import com.starmicronics.stario10.InterfaceType
import com.starmicronics.stario10.StarConnectionSettings
import com.starmicronics.stario10.StarIO10NotFoundException
import com.starmicronics.stario10.StarPrinter
import com.starmicronics.stario10.StarPrinterStatus
import com.starmicronics.stario10.starxpandcommand.DocumentBuilder
import com.starmicronics.stario10.starxpandcommand.MagnificationParameter
import com.starmicronics.stario10.starxpandcommand.PrinterBuilder
import com.starmicronics.stario10.starxpandcommand.StarXpandCommandBuilder
import com.starmicronics.stario10.starxpandcommand.printer.CutType
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

sealed interface PrintResult {
    /** [paperWidthMm] as the printer reports it, if it does. */
    data class Printed(val connectMs: Long, val printMs: Long, val paperWidthMm: Int?) : PrintResult
    data class Failed(val reason: String) : PrintResult
}

/**
 * The Star label printer on this tablet's USB-C port (D-029), through Star's StarXpand SDK.
 * Connects for each label and lets go after, so a replugged or restarted printer needs no reset here.
 */
class StarLabelPrinter(context: Context) {
    private val app = context.applicationContext
    private val usb = app.getSystemService(UsbManager::class.java)

    /** Whether Android sees a Star printer on USB, as a device or as an accessory. */
    fun isPluggedIn(): Boolean =
        usb.deviceList.values.any { it.vendorId == STAR_VENDOR_ID } ||
            usb.accessoryList.orEmpty().any { it.manufacturer.startsWith("Star", ignoreCase = true) }

    suspend fun print(label: DrinkLabel): PrintResult = withContext(Dispatchers.IO) {
        oneAtATime.withLock {
            val printer = StarPrinter(StarConnectionSettings(InterfaceType.Usb, StarConnectionSettings.FIRST_FOUND_DEVICE), app)
            try {
                val t0 = SystemClock.elapsedRealtime()
                printer.openAsync().await()
                val t1 = SystemClock.elapsedRealtime()
                val status = printer.getStatusAsync().await()
                problem(status)?.let { return@withLock PrintResult.Failed(it) }
                printer.printAsync(commands(label)).await()
                val t2 = SystemClock.elapsedRealtime()
                PrintResult.Printed(t1 - t0, t2 - t1, runCatching { status.detail.detectedPaperWidth }.getOrNull())
            } catch (e: CancellationException) {
                throw e
            } catch (e: StarIO10NotFoundException) {
                Log.w(TAG, "No printer", e)
                PrintResult.Failed("Printer not found. Check the cable and that the printer is on")
            } catch (e: Exception) {
                Log.w(TAG, "Label not printed", e)
                PrintResult.Failed("${e.javaClass.simpleName.removePrefix("StarIO10").removeSuffix("Exception")}: ${e.message}")
            } finally {
                withContext(NonCancellable) { runCatching { printer.closeAsync().await() } }
            }
        }.also { Log.i(TAG, "${label.ticket}: $it") }
    }

    private fun problem(s: StarPrinterStatus): String? = when {
        s.coverOpen -> "The printer cover is open"
        s.paperEmpty -> "The printer is out of labels"
        else -> null // anything else is reported by printAsync
    }

    private fun commands(label: DrinkLabel): String {
        val p = PrinterBuilder()
        for (l in label.lines()) {
            p.add(
                PrinterBuilder().styleBold(l.bold)
                    .styleMagnification(MagnificationParameter(l.scale, l.scale))
                    .actionPrintText(l.text + "\n"),
            )
        }
        p.actionCut(CutType.Partial)
        return StarXpandCommandBuilder().addDocument(DocumentBuilder().addPrinter(p)).getCommands()
    }

    private companion object {
        const val TAG = "MoonKdsLabel"
        const val STAR_VENDOR_ID = 1305
        val oneAtATime = Mutex() // FR-LBL-05
    }
}
