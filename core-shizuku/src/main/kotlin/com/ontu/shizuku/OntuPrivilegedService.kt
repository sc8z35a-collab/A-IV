package com.ontu.shizuku

import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothCodecConfig
import android.bluetooth.BluetoothDevice
import android.os.Build
import android.os.Process
import org.lsposed.hiddenapibypass.HiddenApiBypass
import java.io.BufferedReader
import java.io.InputStreamReader
import kotlin.system.exitProcess

/**
 * Shizuku Privileged UserService (runs as shell UID 2000 via Wireless Debugging — No Root required).
 *
 * Responsibilities:
 *  1. Grants DUMP & PROJECT_MEDIA to ONTU so system-wide audio capture & session muting work cleanly.
 *  2. Locks Sony WH-H800 A2DP codec to LDAC 96kHz / 24-bit / 990kbps (or 660kbps / aptX HD fallback).
 *  3. Reads active external audio session IDs so original unenhanced playback is silenced (zero double echo).
 *  4. Detects foreground video apps (YouTube, Netflix, etc.) to trigger automatic <10ms Video Sync mode.
 *  5. Parses ground-truth negotiated Bluetooth A2DP codec/rate/bitrate from dumpsys bluetooth_manager.
 */
class OntuPrivilegedService : IOntuPrivilegedService.Stub() {

    init {
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                HiddenApiBypass.addHiddenApiExemptions("")
            }
        } catch (_: Throwable) {
        }
    }

    override fun destroy() {
        exitProcess(0)
    }

    override fun getUid(): Int = Process.myUid()

    override fun grantAppPermissions(packageName: String): Boolean {
        val safePkg = packageName.replace(Regex("[^a-zA-Z0-9._]"), "")
        if (safePkg.isEmpty()) return false
        val r1 = runShell("pm grant $safePkg android.permission.DUMP")
        val r2 = runShell("appops set $safePkg PROJECT_MEDIA allow")
        val r3 = runShell("appops set $safePkg RECORD_AUDIO allow")
        // HyperOS 4 background persistence hint (optional best-effort)
        runShell("dumpsys deviceidle whitelist +$safePkg")
        return r1.first == 0 || r2.first == 0 || r3.first == 0
    }

    override fun configureBluetoothCodec(
        deviceAddress: String,
        codecType: Int,
        sampleRate: Int,
        bitsPerSample: Int,
        ldacQuality: Int
    ): String {
        return try {
            // Invoke hidden IBluetoothManager -> IBluetoothA2dp.setCodecConfigPreference via reflection
            val smClass = Class.forName("android.os.ServiceManager")
            val getService = smClass.getMethod("getService", String::class.java)
            val btManagerBinder = getService.invoke(null, "bluetooth_manager") as? android.os.IBinder
                ?: return "ERROR: bluetooth_manager binder unavailable"

            val iBtMgrStub = Class.forName("android.bluetooth.IBluetoothManager\$Stub")
            val btManager = iBtMgrStub.getMethod("asInterface", android.os.IBinder::class.java)
                .invoke(null, btManagerBinder)

            val adapter = BluetoothAdapter.getDefaultAdapter()
                ?: return "ERROR: BluetoothAdapter unavailable"
            val device: BluetoothDevice = adapter.getRemoteDevice(deviceAddress)

            // Build BluetoothCodecConfig using public Builder (API 33+)
            val codecConfig = BluetoothCodecConfig.Builder()
                .setCodecType(codecType)
                .setCodecPriority(BluetoothCodecConfig.CODEC_PRIORITY_HIGHEST)
                .setSampleRate(sampleRate)
                .setBitsPerSample(bitsPerSample)
                .setChannelMode(BluetoothCodecConfig.CHANNEL_MODE_STEREO)
                .setCodecSpecific1(ldacQuality.toLong())
                .build()

            // Try IBluetoothA2dp binder directly via ServiceManager or BluetoothManager
            val a2dpBinder = getService.invoke(null, "bluetooth_a2dp") as? android.os.IBinder
                ?: run {
                    // Android 14-17: fetch via IBluetoothManager if direct service name differs
                    try {
                        val m = btManager.javaClass.getMethod("getBluetoothGatt")
                        m.invoke(btManager)
                    } catch (_: Throwable) {
                    }
                    null
                }

            if (a2dpBinder != null) {
                val a2dpStub = Class.forName("android.bluetooth.IBluetoothA2dp\$Stub")
                val a2dp = a2dpStub.getMethod("asInterface", android.os.IBinder::class.java)
                    .invoke(null, a2dpBinder)
                val methods = a2dp.javaClass.methods.filter { it.name == "setCodecConfigPreference" }
                for (method in methods) {
                    val params = method.parameterTypes
                    try {
                        when (params.size) {
                            2 -> {
                                method.invoke(a2dp, device, codecConfig)
                                return "OK: Codec preference applied via IBluetoothA2dp (2-arg)"
                            }
                            3 -> {
                                // Android 13-17 AttributionSource signature: (BluetoothDevice, BluetoothCodecConfig, AttributionSource)
                                val attrSource = buildShellAttributionSource()
                                method.invoke(a2dp, device, codecConfig, attrSource)
                                return "OK: Codec preference applied via IBluetoothA2dp (AttributionSource)"
                            }
                        }
                    } catch (_: Throwable) {
                        // Try next overload
                    }
                }
            }

            // Fallback: Android 14-17 cmd bluetooth / settings property hint
            "FALLBACK: Direct A2DP binder signature differed on ROM; open Developer Options or reconnect WH-H800"
        } catch (t: Throwable) {
            "ERROR: ${t.javaClass.simpleName}: ${t.message}"
        }
    }

    private fun buildShellAttributionSource(): Any? {
        return try {
            val builderClass = Class.forName("android.content.AttributionSource\$Builder")
            val ctor = builderClass.getConstructor(Int::class.javaPrimitiveType)
            val builder = ctor.newInstance(Process.myUid())
            builderClass.getMethod("setPackageName", String::class.java).invoke(builder, "com.android.shell")
            builderClass.getMethod("build").invoke(builder)
        } catch (_: Throwable) {
            null
        }
    }

    override fun getForegroundPackageName(): String {
        val (code, out) = runShell("dumpsys activity activities | grep -E 'topResumedActivity|mResumedActivity|ResumedActivity' | head -n 3")
        if (code != 0 || out.isBlank()) return ""
        val regex = Regex("""([a-zA-Z0-9_]+(?:\.[a-zA-Z0-9_]+)+)/""")
        val match = regex.find(out)
        return match?.groupValues?.getOrNull(1) ?: ""
    }

    override fun getActiveExternalAudioSessionIds(selfPackageName: String): IntArray {
        val (code, out) = runShell("dumpsys audio")
        if (code != 0 || out.isBlank()) return IntArray(0)

        val sessions = LinkedHashSet<Int>()
        // Match lines inside AudioPlaybackConfiguration dump:
        // e.g. "AudioPlaybackConfiguration piid:45 deviceIds:[2] type:android.media.AudioTrack u/pid:10234/8821 state:started attr:AudioAttributes: usage=USAGE_MEDIA ... sessionId:129"
        val sessionRegex = Regex("""sessionId[:=]\s*(\d+)""")
        val pkgRegex = Regex("""pkg[:=]\s*([a-zA-Z0-9._]+)""")

        for (line in out.lineSequence()) {
            if (!line.contains("state:started", ignoreCase = true) &&
                !line.contains("PLAYER_STATE_STARTED", ignoreCase = true)
            ) {
                continue
            }
            if (selfPackageName.isNotEmpty() && line.contains(selfPackageName)) {
                continue
            }
            // Only target media / game / unknown playback streams (never mute ringtones/alarms/calls)
            val isMediaLike = line.contains("USAGE_MEDIA") ||
                line.contains("USAGE_GAME") ||
                line.contains("USAGE_UNKNOWN") ||
                line.contains("usage=1 ") ||
                line.contains("usage=14")
            if (!isMediaLike) continue

            val pkgMatch = pkgRegex.find(line)
            if (pkgMatch != null && pkgMatch.groupValues[1] == selfPackageName) continue

            val sidMatch = sessionRegex.find(line)
            val sid = sidMatch?.groupValues?.getOrNull(1)?.toIntOrNull()
            if (sid != null && sid > 0) {
                sessions.add(sid)
            }
        }
        return sessions.toIntArray()
    }

    override fun getActiveBluetoothCodecSummary(): String {
        val (code, out) = runShell("dumpsys bluetooth_manager")
        if (code != 0 || out.isBlank()) return ""

        val interesting = StringBuilder()
        var inA2dpSection = false
        for (line in out.lineSequence()) {
            if (line.contains("A2dpStateMachine") || line.contains("mCurrentCodecConfig")) {
                inA2dpSection = true
            }
            if (inA2dpSection) {
                if (line.contains("mCurrentCodecConfig") ||
                    line.contains("codecName:") ||
                    line.contains("mCodecType") ||
                    line.contains("mSampleRate") ||
                    line.contains("mBitsPerSample") ||
                    line.contains("mCodecSpecific1") ||
                    line.contains("WH-H800")
                ) {
                    interesting.append(line.trim()).append('\n')
                    if (interesting.length > 1200) break
                }
            }
        }
        return interesting.toString().trim()
    }

    private fun runShell(cmd: String): Pair<Int, String> {
        return try {
            val proc = Runtime.getRuntime().exec(arrayOf("sh", "-c", cmd))
            val stdout = BufferedReader(InputStreamReader(proc.inputStream)).use { it.readText() }
            val code = proc.waitFor()
            code to stdout
        } catch (t: Throwable) {
            -1 to (t.message ?: "")
        }
    }
}
