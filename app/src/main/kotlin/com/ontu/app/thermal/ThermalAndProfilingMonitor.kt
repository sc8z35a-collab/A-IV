package com.ontu.app.thermal

import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import android.os.Build
import android.os.PowerManager
import android.os.ProfilingManager
import android.os.ProfilingTrigger
import com.ontu.dsp.OntuNativeEngine
import com.ontu.dsp.ThermalGuardLevel
import java.io.File
import java.util.concurrent.Executors

data class SocThermalTelemetry(
    val batteryTempC: Float = 0f,
    val thermalStatus: Int = 0,
    val thermalStatusLabel: String = "正常",
    val thermalHeadroom: Float = 0f,
    val primeCoreMhz: Int = 0,
    val perfClusterMhz: Int = 0,
    val activeGuard: ThermalGuardLevel = ThermalGuardLevel.NORMAL,
    val android17ProfilingArmed: Boolean = false
)

/**
 * Monitors POCO F7 Snapdragon 8s Gen 4 clock speeds, IceLoop battery/SoC thermal headroom,
 * and registers Android 17 (API 37) ProfilingManager anomaly/excessive-CPU triggers.
 */
class ThermalAndProfilingMonitor(private val context: Context) {

    private val powerManager = context.getSystemService(PowerManager::class.java)
    private var profilingArmed = false

    fun registerAndroid17ProfilingTriggers() {
        if (profilingArmed || Build.VERSION.SDK_INT < 37) return
        runCatching {
            val pm = context.getSystemService(ProfilingManager::class.java) ?: return
            val triggers = listOf(
                ProfilingTrigger.Builder(ProfilingTrigger.TRIGGER_TYPE_ANOMALY).build(),
                ProfilingTrigger.Builder(ProfilingTrigger.TRIGGER_TYPE_KILL_EXCESSIVE_CPU_USAGE).build()
            )
            val exec = Executors.newSingleThreadExecutor()
            pm.registerForAllProfilingResults(exec) { _ ->
                // On OS anomaly warning, proactively step thermal guard down to prevent HyperOS kill
                OntuNativeEngine.setThermalGuard(ThermalGuardLevel.MODERATE_SCALING)
            }
            pm.addProfilingTriggers(triggers)
            profilingArmed = true
        }
    }

    fun sample(): SocThermalTelemetry {
        val batteryIntent = context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        val tempTenths = batteryIntent?.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, 300) ?: 300
        val tempC = tempTenths / 10.0f

        val status = powerManager?.currentThermalStatus ?: PowerManager.THERMAL_STATUS_NONE
        val headroom = runCatching {
            powerManager?.getThermalHeadroom(10)?.takeIf { !it.isNaN() && it >= 0f } ?: 0f
        }.getOrDefault(0f)

        val statusLabel = when (status) {
            PowerManager.THERMAL_STATUS_NONE -> "低温・最適"
            PowerManager.THERMAL_STATUS_LIGHT -> "軽度発熱"
            PowerManager.THERMAL_STATUS_MODERATE -> "中度発熱 (自動保護)"
            PowerManager.THERMAL_STATUS_SEVERE -> "高温警戒 (安全制限)"
            PowerManager.THERMAL_STATUS_CRITICAL,
            PowerManager.THERMAL_STATUS_EMERGENCY,
            PowerManager.THERMAL_STATUS_SHUTDOWN -> "過熱保護"
            else -> "正常"
        }

        val guard = when {
            status >= PowerManager.THERMAL_STATUS_SEVERE || headroom >= 0.95f || tempC >= 45.0f ->
                ThermalGuardLevel.SEVERE_SCALING
            status >= PowerManager.THERMAL_STATUS_MODERATE || headroom >= 0.82f || tempC >= 42.0f ->
                ThermalGuardLevel.MODERATE_SCALING
            else -> ThermalGuardLevel.NORMAL
        }
        OntuNativeEngine.setThermalGuard(guard)

        // Read Snapdragon 8s Gen 4 Cortex-X4 (cpu7) and Cortex-A720 (cpu4/cpu0) current clocks if readable
        val primeMhz = readCpuFreqMhz(7)
        val perfMhz = readCpuFreqMhz(4).takeIf { it > 0 } ?: readCpuFreqMhz(0)

        return SocThermalTelemetry(
            batteryTempC = tempC,
            thermalStatus = status,
            thermalStatusLabel = statusLabel,
            thermalHeadroom = headroom,
            primeCoreMhz = primeMhz,
            perfClusterMhz = perfMhz,
            activeGuard = guard,
            android17ProfilingArmed = profilingArmed
        )
    }

    private fun readCpuFreqMhz(cpuIdx: Int): Int {
        return runCatching {
            val f = File("/sys/devices/system/cpu/cpu$cpuIdx/cpufreq/scaling_cur_freq")
            if (f.canRead()) {
                (f.readText().trim().toLongOrNull() ?: 0L).div(1000L).toInt()
            } else 0
        }.getOrDefault(0)
    }
}
