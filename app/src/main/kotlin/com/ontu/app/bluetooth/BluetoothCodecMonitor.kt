package com.ontu.app.bluetooth

import android.Manifest
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import android.content.Context
import android.content.pm.PackageManager
import android.media.AudioDeviceInfo
import android.media.AudioManager
import androidx.core.content.ContextCompat
import com.ontu.shizuku.ShizukuBridge
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

data class BluetoothAudioStatus(
    val connected: Boolean = false,
    val deviceName: String = "未接続",
    val deviceAddress: String = "",
    val isWhH800: Boolean = false,
    val codecName: String = "N/A",
    val sampleRateHz: Int = 96000,
    val bitsPerSample: Int = 24,
    val bitrateLabel: String = "--",
    val ldac990Active: Boolean = false,
    val autoLockStatus: String = ""
)

/**
 * Real-time Bluetooth A2DP monitor tailored for POCO F7 Bluetooth 6.0 + Sony WH-H800.
 * Combines Android AudioManager/BluetoothAdapter APIs with Shizuku ground-truth dumpsys parsing
 * to display active codec, sample rate, bit depth, and LDAC 990kbps bitrate.
 */
class BluetoothCodecMonitor(private val context: Context) {

    private val _status = MutableStateFlow(BluetoothAudioStatus())
    val status: StateFlow<BluetoothAudioStatus> = _status.asStateFlow()

    private val audioManager = context.getSystemService(AudioManager::class.java)
    private val btManager = context.getSystemService(BluetoothManager::class.java)

    suspend fun refresh(): BluetoothAudioStatus {
        val devices = audioManager?.getDevices(AudioManager.GET_DEVICES_OUTPUTS).orEmpty()
        val a2dpDevice = devices.firstOrNull {
            it.type == AudioDeviceInfo.TYPE_BLUETOOTH_A2DP ||
                it.type == AudioDeviceInfo.TYPE_BLE_HEADSET
        }

        if (a2dpDevice == null) {
            val disconnected = BluetoothAudioStatus(connected = false, deviceName = "Bluetooth ヘッドホン未接続")
            _status.value = disconnected
            return disconnected
        }

        var name = a2dpDevice.productName?.toString()?.takeIf { it.isNotBlank() } ?: "Bluetooth Audio"
        var address = a2dpDevice.address ?: ""

        // Refine device name & MAC via BluetoothAdapter if BLUETOOTH_CONNECT granted
        if (ContextCompat.checkSelfPermission(context, Manifest.permission.BLUETOOTH_CONNECT) ==
            PackageManager.PERMISSION_GRANTED
        ) {
            val adapter: BluetoothAdapter? = btManager?.adapter
            val connectedDevices: List<BluetoothDevice> = runCatching {
                btManager?.getConnectedDevices(BluetoothProfile.A2DP).orEmpty()
            }.getOrDefault(emptyList())
            val bonded = connectedDevices.firstOrNull()
                ?: adapter?.bondedDevices?.firstOrNull { it.name.equals(name, ignoreCase = true) }
            if (bonded != null) {
                name = bonded.name ?: name
                address = bonded.address ?: address
            }
        }

        val isWhH800 = name.contains("WH-H800", ignoreCase = true) ||
            name.contains("h.ear on 2 Mini", ignoreCase = true)

        // Default negotiated rate from AudioDeviceInfo if available
        var sampleRate = a2dpDevice.sampleRates.maxOrNull() ?: if (isWhH800) 96000 else 48000
        var codecName = if (isWhH800) "LDAC (推奨)" else "A2DP"
        var bits = 24
        var bitrateLabel = if (isWhH800) "最大 990 kbps" else "自動"
        var ldac990 = false

        // Parse ground-truth negotiated A2DP codec via Shizuku when connected
        if (ShizukuBridge.isConnected()) {
            val dump = ShizukuBridge.getBluetoothCodecDump()
            if (dump.isNotBlank()) {
                when {
                    dump.contains("LDAC", ignoreCase = true) -> {
                        codecName = "LDAC"
                        sampleRate = when {
                            dump.contains("96000") -> 96000
                            dump.contains("88200") -> 88200
                            dump.contains("48000") -> 48000
                            dump.contains("44100") -> 44100
                            else -> 96000
                        }
                        bits = when {
                            dump.contains("BITS_PER_SAMPLE_32") || dump.contains("32 bit") -> 32
                            dump.contains("BITS_PER_SAMPLE_24") || dump.contains("24 bit") -> 24
                            dump.contains("BITS_PER_SAMPLE_16") || dump.contains("16 bit") -> 16
                            else -> 24
                        }
                        when {
                            dump.contains("1000") -> {
                                bitrateLabel = "990 kbps (音質優先ロック)"
                                ldac990 = true
                            }
                            dump.contains("1001") -> bitrateLabel = "660 kbps (標準安定)"
                            dump.contains("1002") -> bitrateLabel = "330 kbps (接続優先)"
                            dump.contains("1003") -> bitrateLabel = "Best Effort (可変)"
                            else -> bitrateLabel = "990 kbps 帯域"
                        }
                    }
                    dump.contains("APTX_HD", ignoreCase = true) -> {
                        codecName = "aptX HD"
                        sampleRate = 48000
                        bits = 24
                        bitrateLabel = "576 kbps"
                    }
                    dump.contains("LHDC", ignoreCase = true) -> {
                        codecName = "LHDC 5.0"
                        sampleRate = if (dump.contains("192000")) 192000 else 96000
                        bits = 24
                        bitrateLabel = "Hi-Res"
                    }
                    dump.contains("APTX_ADAPTIVE", ignoreCase = true) -> {
                        codecName = "aptX Adaptive"
                        sampleRate = if (dump.contains("96000")) 96000 else 48000
                        bits = 24
                        bitrateLabel = "Adaptive"
                    }
                    dump.contains("APTX", ignoreCase = true) -> {
                        codecName = "aptX"
                        sampleRate = 48000
                        bits = 16
                        bitrateLabel = "352 kbps"
                    }
                    dump.contains("AAC", ignoreCase = true) -> {
                        codecName = "AAC"
                        sampleRate = 48000
                        bits = 16
                        bitrateLabel = "~256 kbps"
                    }
                    dump.contains("SBC", ignoreCase = true) -> {
                        codecName = "SBC"
                        sampleRate = 48000
                        bits = 16
                        bitrateLabel = "~328 kbps"
                    }
                }
            }
        }

        val next = BluetoothAudioStatus(
            connected = true,
            deviceName = name,
            deviceAddress = address,
            isWhH800 = isWhH800,
            codecName = codecName,
            sampleRateHz = sampleRate,
            bitsPerSample = bits,
            bitrateLabel = bitrateLabel,
            ldac990Active = ldac990,
            autoLockStatus = _status.value.autoLockStatus
        )
        _status.value = next
        return next
    }

    suspend fun lockWhH800Ldac990(): String {
        val cur = refresh()
        if (!cur.connected || cur.deviceAddress.isBlank()) {
            return "WH-H800 が未接続です"
        }
        val res = ShizukuBridge.lockWhH800Ldac990(cur.deviceAddress)
        _status.value = _status.value.copy(autoLockStatus = res)
        refresh()
        return res
    }

    suspend fun lockLdac660(): String {
        val cur = refresh()
        if (!cur.connected || cur.deviceAddress.isBlank()) return "ヘッドホン未接続"
        val res = ShizukuBridge.lockLdac660(cur.deviceAddress)
        _status.value = _status.value.copy(autoLockStatus = res)
        refresh()
        return res
    }

    suspend fun lockAptxHd(): String {
        val cur = refresh()
        if (!cur.connected || cur.deviceAddress.isBlank()) return "ヘッドホン未接続"
        val res = ShizukuBridge.lockAptxHd(cur.deviceAddress)
        _status.value = _status.value.copy(autoLockStatus = res)
        refresh()
        return res
    }
}
