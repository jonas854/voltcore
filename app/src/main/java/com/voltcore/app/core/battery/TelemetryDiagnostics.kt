package com.voltcore.app.core.battery

import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import android.os.Build
import android.util.Log
import java.io.File

/** One probed data source and what it actually returned on this device. */
data class DiagnosticEntry(
    val name: String,
    val value: String?,
    val available: Boolean,
)

/**
 * Probes every source VoltCore can read and reports what this particular device gives up.
 *
 * This exists because battery data availability varies wildly and silently. Xiaomi's
 * HyperOS, for one, denies even the shell user access to /sys/class/power_supply, which
 * removes charger voltage, PD detection, cycle count and design capacity in one stroke.
 * Rather than leaving the user staring at unexplained dashes, the app can show them
 * exactly which sources their phone permits.
 */
class TelemetryDiagnostics(private val context: Context) {

    private val bm: BatteryManager? =
        context.getSystemService(Context.BATTERY_SERVICE) as? BatteryManager

    fun probe(): List<DiagnosticEntry> {
        val out = mutableListOf<DiagnosticEntry>()
        val intent = runCatching {
            context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        }.getOrNull()

        out += property("Capacidade (%)", BatteryManager.BATTERY_PROPERTY_CAPACITY)
        out += property("Corrente atual", BatteryManager.BATTERY_PROPERTY_CURRENT_NOW)
        out += property("Corrente média", BatteryManager.BATTERY_PROPERTY_CURRENT_AVERAGE)
        out += property("Contador de carga", BatteryManager.BATTERY_PROPERTY_CHARGE_COUNTER)
        out += property("Contador de energia", BatteryManager.BATTERY_PROPERTY_ENERGY_COUNTER)

        out += entry("Nível", intent?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1)?.takeIf { it >= 0 })
        out += entry("Escala", intent?.getIntExtra(BatteryManager.EXTRA_SCALE, -1)?.takeIf { it > 0 })
        out += entry("Voltagem (mV)", intent?.getIntExtra(BatteryManager.EXTRA_VOLTAGE, -1)?.takeIf { it > 0 })
        out += entry(
            "Temperatura (0,1 °C)",
            intent?.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, Int.MIN_VALUE)
                ?.takeIf { it != Int.MIN_VALUE },
        )
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            out += entry(
                "Contagem de ciclos",
                intent?.getIntExtra(BatteryManager.EXTRA_CYCLE_COUNT, -1)?.takeIf { it > 0 },
            )
        }

        val sysfsRoot = File("/sys/class/power_supply")
        val listed = runCatching { sysfsRoot.listFiles()?.size }.getOrNull()
        out += DiagnosticEntry(
            "diretório sysfs",
            if (listed != null && listed > 0) "$listed nodes" else "não listável",
            listed != null && listed > 0,
        )
        val probe = SysfsProbe()
        out += DiagnosticEntry("sysfs legível", if (probe.isAvailable) "yes" else "denied", probe.isAvailable)
        out += entry("Voltagem do carregador (V)", probe.chargerVoltageV())
        out += entry("Corrente do carregador (mA)", probe.chargerCurrentMa())
        out += entry("Capacidade total (mAh)", probe.fullCapacityMah())
        out += entry("Capacidade de projeto (mAh)", probe.designCapacityMah())
        out += entry("Contagem de ciclos (sysfs)", probe.cycleCount())
        out += DiagnosticEntry("Protocolo de carga", probe.chargeProtocol().label, true)

        return out
    }

    private fun property(name: String, id: Int): DiagnosticEntry {
        val raw = runCatching { bm?.getLongProperty(id) }.getOrNull()
        val usable = raw != null &&
            raw != Long.MIN_VALUE &&
            raw != Int.MIN_VALUE.toLong() &&
            raw != 0L
        return DiagnosticEntry(name, raw?.toString(), usable)
    }

    private fun entry(name: String, value: Any?): DiagnosticEntry =
        DiagnosticEntry(name, value?.toString(), value != null)

    /** Dumps the probe to logcat once, to make field diagnosis possible over adb. */
    fun log() {
        Log.i(TAG, "--- VoltCore data sources on ${Build.MANUFACTURER} ${Build.MODEL} (SDK ${Build.VERSION.SDK_INT}) ---")
        probe().forEach { e ->
            Log.i(TAG, String.format("%-24s %-14s %s", e.name, e.value ?: "-", if (e.available) "OK" else "UNAVAILABLE"))
        }
    }

    private companion object {
        const val TAG = "VoltCoreDiag"
    }
}
