package com.ontu.shizuku

import android.bluetooth.BluetoothCodecConfig
import android.content.ComponentName
import android.content.Context
import android.content.ServiceConnection
import android.content.pm.PackageManager
import android.os.IBinder
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import rikka.shizuku.Shizuku

enum class ShizukuStatus(val label: String) {
    NOT_INSTALLED("Shizuku 未インストール"),
    NOT_RUNNING("Shizuku 未起動 (ワイヤレスデバッグで起動)"),
    PERMISSION_REQUIRED("Shizuku 権限承認待ち"),
    CONNECTING("Shizuku UserService 接続中..."),
    CONNECTED("Shizuku 接続済 (UID 2000 拡張モード)")
}

data class ShizukuState(
    val status: ShizukuStatus = ShizukuStatus.NOT_RUNNING,
    val uid: Int = -1,
    val lastCodecMessage: String = "",
    val diagnosticText: String = ""
)

/**
 * Manages Shizuku lifecycle and binds OntuPrivilegedService cleanly with non-root fallback.
 */
object ShizukuBridge {
    private const val SHIZUKU_PERMISSION_REQUEST_CODE = 0x4F4E // "ON"

    // Curated video apps that trigger automatic <10ms Video Sync mode
    private val defaultVideoPackages = setOf(
        "com.google.android.youtube",
        "com.netflix.mediaclient",
        "com.amazon.avod.thirdpartyclient",
        "com.disney.disneyplus",
        "tv.twitch.android.app",
        "tv.abema",
        "jp.nicovideo.nicobox",
        "jp.nicovideo.android",
        "org.videolan.vlc",
        "com.mxtech.videoplayer.ad",
        "com.mxtech.videoplayer.pro",
        "com.miui.videoplayer",
        "com.miui.video",
        "com.bilibili.app.in",
        "tv.danmaku.bili",
        "com.zhiliaoapp.musically",
        "com.ss.android.ugc.trill",
        "com.hulu.plus",
        "jp.happyon.android",
        "jp.unext.mediaplayer"
    )

    private val _state = MutableStateFlow(ShizukuState())
    val state: StateFlow<ShizukuState> = _state.asStateFlow()

    @Volatile
    private var privilegedService: IOntuPrivilegedService? = null

    @Volatile
    private var initialized = false

    private var appPackageName: String = "com.ontu.app"

    private val serviceConnection = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName?, binder: IBinder?) {
            val svc = if (binder != null && binder.pingBinder()) {
                IOntuPrivilegedService.Stub.asInterface(binder)
            } else null
            privilegedService = svc
            if (svc != null) {
                val uid = runCatching { svc.uid }.getOrDefault(-1)
                _state.value = _state.value.copy(
                    status = ShizukuStatus.CONNECTED,
                    uid = uid,
                    diagnosticText = "Binder=OK · UserService=接続済 (UID=$uid)"
                )
                // Auto-grant DUMP & PROJECT_MEDIA for seamless zero-echo capture
                runCatching { svc.grantAppPermissions(appPackageName) }
            }
        }

        override fun onServiceDisconnected(name: ComponentName?) {
            privilegedService = null
            _state.value = _state.value.copy(
                status = ShizukuStatus.NOT_RUNNING,
                uid = -1,
                diagnosticText = "UserService 切断 (再接続してください)"
            )
        }
    }

    private val binderReceivedListener = Shizuku.OnBinderReceivedListener {
        refreshAndBind()
    }

    private val binderDeadListener = Shizuku.OnBinderDeadListener {
        privilegedService = null
        _state.value = _state.value.copy(
            status = ShizukuStatus.NOT_RUNNING,
            uid = -1,
            diagnosticText = "Shizuku Binder 切断"
        )
    }

    private val permissionResultListener =
        Shizuku.OnRequestPermissionResultListener { requestCode, grantResult ->
            if (requestCode == SHIZUKU_PERMISSION_REQUEST_CODE &&
                grantResult == PackageManager.PERMISSION_GRANTED
            ) {
                bindPrivilegedService()
            } else {
                _state.value = _state.value.copy(
                    status = ShizukuStatus.PERMISSION_REQUIRED,
                    diagnosticText = "Binder=OK · Shizuku権限が未承認です"
                )
            }
        }

    fun init(context: Context) {
        appPackageName = context.packageName
        if (initialized) {
            refreshAndBind(context)
            return
        }
        initialized = true
        Shizuku.addBinderReceivedListenerSticky(binderReceivedListener)
        Shizuku.addBinderDeadListener(binderDeadListener)
        Shizuku.addRequestPermissionResultListener(permissionResultListener)
        refreshAndBind(context)
    }

    fun isShizukuAppInstalled(context: Context): Boolean {
        val pkgs = listOf("moe.shizuku.privileged.api", "eu.darken.porter")
        return pkgs.any { pkg ->
            try {
                context.packageManager.getPackageInfo(pkg, 0)
                true
            } catch (_: Throwable) {
                false
            }
        }
    }

    /**
     * One-tap user action from SETUP tab: checks binder, triggers permission dialog immediately
     * if needed, or binds OntuPrivilegedService right away.
     */
    fun connectOrRequestPermission(context: Context) {
        refreshAndBind(context)
        if (_state.value.status == ShizukuStatus.PERMISSION_REQUIRED) {
            requestPermission()
        }
    }

    fun refreshAndBind(context: Context? = null) {
        val binderAlive = runCatching { Shizuku.pingBinder() }.getOrDefault(false)
        if (!binderAlive) {
            privilegedService = null
            val installed = context == null || isShizukuAppInstalled(context)
            val status = if (!installed) ShizukuStatus.NOT_INSTALLED else ShizukuStatus.NOT_RUNNING
            val diag = if (!installed) {
                "Binder=未受信 · Shizuku/Porter 未検出"
            } else {
                "Binder=未受信 · Shizuku起動後にONTUへ戻ると自動受信します"
            }
            _state.value = _state.value.copy(status = status, uid = -1, diagnosticText = diag)
            return
        }
        if (Shizuku.isPreV11()) {
            _state.value = _state.value.copy(
                status = ShizukuStatus.NOT_RUNNING,
                diagnosticText = "Shizuku バージョンが古すぎます (v11+ が必要)"
            )
            return
        }
        val shizukuVer = runCatching { Shizuku.getVersion() }.getOrDefault(-1)
        val granted = runCatching { Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED }
            .getOrDefault(false)
        if (granted) {
            bindPrivilegedService(shizukuVer)
        } else {
            _state.value = _state.value.copy(
                status = ShizukuStatus.PERMISSION_REQUIRED,
                diagnosticText = "Binder=OK (API v$shizukuVer) · ボタンを押して権限を許可してください"
            )
        }
    }

    fun requestPermission() {
        if (runCatching { Shizuku.pingBinder() }.getOrDefault(false) && !Shizuku.isPreV11()) {
            runCatching { Shizuku.requestPermission(SHIZUKU_PERMISSION_REQUEST_CODE) }
                .onFailure { t ->
                    _state.value = _state.value.copy(
                        diagnosticText = "権限ダイアログ呼び出し失敗: ${t.message}"
                    )
                }
        }
    }

    private fun bindPrivilegedService(shizukuVer: Int = -1) {
        val existing = privilegedService
        if (existing != null && runCatching { existing.asBinder().pingBinder() }.getOrDefault(false)) {
            _state.value = _state.value.copy(status = ShizukuStatus.CONNECTED)
            return
        }
        privilegedService = null
        _state.value = _state.value.copy(
            status = ShizukuStatus.CONNECTING,
            diagnosticText = "Binder=OK${if (shizukuVer > 0) " (API v$shizukuVer)" else ""} · UserService 起動中..."
        )
        try {
            val args = Shizuku.UserServiceArgs(
                ComponentName(appPackageName, OntuPrivilegedService::class.java.name)
            )
                .daemon(false)
                .processNameSuffix("ontu_priv")
                .debuggable(false)
                .version(3)
            Shizuku.bindUserService(args, serviceConnection)
        } catch (t: Throwable) {
            _state.value = _state.value.copy(
                status = ShizukuStatus.NOT_RUNNING,
                lastCodecMessage = "Bind failed: ${t.message}",
                diagnosticText = "UserService バインド失敗: ${t.javaClass.simpleName}: ${t.message}"
            )
        }
    }

    fun isConnected(): Boolean {
        val svc = privilegedService ?: return false
        return runCatching { svc.asBinder().pingBinder() }.getOrDefault(false)
    }

    /**
     * Starts pure ROUTE_FLAG_LOOP_BACK exclusive system audio capture inside Shizuku UID 2000.
     * Returns the read-end ParcelFileDescriptor streaming 48kHz stereo PCM16 (zero double audio!).
     */
    suspend fun startExclusiveLoopback(
        clientToken: IBinder,
        sampleRate: Int = 48000
    ): Pair<android.os.ParcelFileDescriptor?, String> = withContext(Dispatchers.IO) {
        val svc = privilegedService ?: return@withContext (null to "Shizuku 未接続")
        val pfd = runCatching { svc.startExclusiveLoopback(clientToken, sampleRate) }.getOrNull()
        val err = if (pfd == null) {
            runCatching { svc.lastLoopbackError }.getOrDefault("AudioPolicy 開始失敗")
        } else {
            ""
        }
        pfd to err
    }

    fun stopExclusiveLoopback() {
        val svc = privilegedService ?: return
        runCatching { svc.stopExclusiveLoopback() }
    }

    /**
     * Locks Sony WH-H800 to LDAC 96kHz / 24-bit / 990kbps Sound Quality Priority (codecSpecific1 = 1000).
     */
    suspend fun lockWhH800Ldac990(deviceAddress: String): String = withContext(Dispatchers.IO) {
        val svc = privilegedService ?: return@withContext "Shizuku 未接続"
        val res = runCatching {
            svc.configureBluetoothCodec(
                deviceAddress,
                BluetoothCodecConfig.SOURCE_CODEC_TYPE_LDAC,
                BluetoothCodecConfig.SAMPLE_RATE_96000,
                BluetoothCodecConfig.BITS_PER_SAMPLE_24,
                1000 // LDAC Playback Quality: 990 kbps (Quality Priority)
            )
        }.getOrElse { "ERROR: ${it.message}" }
        _state.value = _state.value.copy(lastCodecMessage = res)
        res
    }

    /**
     * Locks LDAC 96kHz / 24-bit / 660kbps Balanced Quality for crowded RF environments.
     */
    suspend fun lockLdac660(deviceAddress: String): String = withContext(Dispatchers.IO) {
        val svc = privilegedService ?: return@withContext "Shizuku 未接続"
        val res = runCatching {
            svc.configureBluetoothCodec(
                deviceAddress,
                BluetoothCodecConfig.SOURCE_CODEC_TYPE_LDAC,
                BluetoothCodecConfig.SAMPLE_RATE_96000,
                BluetoothCodecConfig.BITS_PER_SAMPLE_24,
                1001 // LDAC 660 kbps
            )
        }.getOrElse { "ERROR: ${it.message}" }
        _state.value = _state.value.copy(lastCodecMessage = res)
        res
    }

    /**
     * Switches WH-H800 to aptX HD (48kHz / 24-bit / 576kbps) for stable RF fallback.
     */
    suspend fun lockAptxHd(deviceAddress: String): String = withContext(Dispatchers.IO) {
        val svc = privilegedService ?: return@withContext "Shizuku 未接続"
        val res = runCatching {
            svc.configureBluetoothCodec(
                deviceAddress,
                BluetoothCodecConfig.SOURCE_CODEC_TYPE_APTX_HD,
                BluetoothCodecConfig.SAMPLE_RATE_48000,
                BluetoothCodecConfig.BITS_PER_SAMPLE_24,
                0
            )
        }.getOrElse { "ERROR: ${it.message}" }
        _state.value = _state.value.copy(lastCodecMessage = res)
        res
    }

    suspend fun getActiveExternalAudioSessions(selfPackage: String, selfUid: Int = android.os.Process.myUid()): IntArray =
        withContext(Dispatchers.IO) {
            val svc = privilegedService ?: return@withContext IntArray(0)
            runCatching { svc.getActiveExternalAudioSessionIdsV2(selfPackage, selfUid) }
                .getOrElse {
                    runCatching { svc.getActiveExternalAudioSessionIds(selfPackage) }.getOrDefault(IntArray(0))
                }
        }

    suspend fun getForegroundPackageName(): String = withContext(Dispatchers.IO) {
        val svc = privilegedService ?: return@withContext ""
        runCatching { svc.foregroundPackageName ?: "" }.getOrDefault("")
    }

    suspend fun getBluetoothCodecDump(): String = withContext(Dispatchers.IO) {
        val svc = privilegedService ?: return@withContext ""
        runCatching { svc.activeBluetoothCodecSummary ?: "" }.getOrDefault("")
    }

    fun isVideoPackage(pkg: String): Boolean {
        if (pkg.isBlank()) return false
        return defaultVideoPackages.contains(pkg) ||
            pkg.contains("video", ignoreCase = true) ||
            pkg.contains("youtube", ignoreCase = true) ||
            pkg.contains("player", ignoreCase = true)
    }
}
