package com.ontu.app.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.text.SpannableStringBuilder
import androidx.annotation.OptIn
import androidx.core.app.ServiceCompat
import androidx.media3.common.util.UnstableApi
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaSessionService
import com.ontu.app.MainActivity
import com.ontu.app.OntuController
import com.ontu.app.R
import com.ontu.app.capture.SystemAudioCaptureEngine
import com.ontu.dsp.ThermalGuardLevel
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/**
 * Android 17 (API 37) Background Audio Hardening (While-In-Use) Compliant Foreground Service.
 *
 * Inherits Jetpack Media3 MediaSessionService so both:
 *  - ONTU Pure Direct local Hi-Res audio / local video playback
 *  - Rootless System-Wide Audio Capture + 96kHz Oboe LDAC enhancement
 * maintain active WIU privileges while screen-off or backgrounded on HyperOS 4 / Android 17.
 *
 * Also renders Android 17 Live Updates (Promoted Ongoing + Semantic Color API) showing real-time
 * WH-H800 LDAC status, active DSP profile, and POCO F7 IceLoop thermal state.
 */
@OptIn(UnstableApi::class)
class OntuAudioService : MediaSessionService() {

    companion object {
        const val CHANNEL_ID = "ontu_realtime_dsp_channel"
        const val NOTIFICATION_ID = 0x0470

        const val ACTION_START_CAPTURE = "com.ontu.app.action.START_CAPTURE"
        const val ACTION_START_SHIZUKU_LOOPBACK = "com.ontu.app.action.START_SHIZUKU_LOOPBACK"
        const val ACTION_START_PURE_DIRECT = "com.ontu.app.action.START_PURE_DIRECT"
        const val ACTION_STOP_CAPTURE = "com.ontu.app.action.STOP_CAPTURE"
        const val ACTION_CYCLE_PROFILE = "com.ontu.app.action.CYCLE_PROFILE"
        const val ACTION_TOGGLE_BYPASS = "com.ontu.app.action.TOGGLE_BYPASS"

        const val EXTRA_RESULT_CODE = "extra_result_code"
        const val EXTRA_RESULT_DATA = "extra_result_data"
    }

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var mediaSession: MediaSession? = null
    private var captureEngine: SystemAudioCaptureEngine? = null
    private var liveUpdateJob: Job? = null

    override fun onCreate() {
        super.onCreate()
        OntuController.ensureInitialized(this)
        createNotificationChannel()

        val player = OntuController.pureDirectPlayer?.exoPlayer
        if (player != null) {
            mediaSession = MediaSession.Builder(this, player).build()
        }

        captureEngine = SystemAudioCaptureEngine(
            context = this,
            scope = serviceScope,
            onVideoForegroundDetected = { isVideo, _ ->
                OntuController.handleVideoContextChanged(isVideo)
            }
        ).also { engine ->
            serviceScope.launch {
                engine.state.collect { OntuController.updateCaptureState(it) }
            }
        }
    }

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo): MediaSession? = mediaSession

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        super.onStartCommand(intent, flags, startId)
        when (intent?.action) {
            ACTION_START_SHIZUKU_LOOPBACK -> {
                // Pure Shizuku ROUTE_FLAG_LOOP_BACK needs ONLY mediaPlayback FGS — no MediaProjection prompt!
                ServiceCompat.startForeground(
                    this,
                    NOTIFICATION_ID,
                    buildLiveUpdateNotification(),
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK
                )
                serviceScope.launch {
                    val cfg = OntuController.dspConfig.value
                    val lowLat = cfg.profile == com.ontu.dsp.PerformanceProfile.VIDEO_SYNC
                    val (ok, _) = captureEngine?.startShizukuExclusiveLoopback(cfg.outputSampleRate, lowLat)
                        ?: (false to "CaptureEngine unavailable")
                    if (ok) {
                        startLiveUpdateTicker()
                        notifyLiveUpdate()
                    } else if (!OntuController.pureDirectState.value.isPlaying) {
                        stopLiveUpdateTicker()
                        stopForeground(STOP_FOREGROUND_REMOVE)
                        stopSelf()
                    }
                }
            }

            ACTION_START_CAPTURE -> {
                val resultCode = intent.getIntExtra(EXTRA_RESULT_CODE, Int.MIN_VALUE)
                val resultData: Intent? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    intent.getParcelableExtra(EXTRA_RESULT_DATA, Intent::class.java)
                } else {
                    @Suppress("DEPRECATION")
                    intent.getParcelableExtra(EXTRA_RESULT_DATA)
                }

                // Must enter Foreground Service with MEDIA_PROJECTION | MEDIA_PLAYBACK BEFORE getMediaProjection()
                val fgsTypes = ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK or
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION
                ServiceCompat.startForeground(this, NOTIFICATION_ID, buildLiveUpdateNotification(), fgsTypes)

                if (resultCode != Int.MIN_VALUE && resultData != null) {
                    val mpm = getSystemService(MediaProjectionManager::class.java)
                    val projection = mpm?.getMediaProjection(resultCode, resultData)
                    if (projection != null) {
                        val cfg = OntuController.dspConfig.value
                        val lowLat = cfg.profile == com.ontu.dsp.PerformanceProfile.VIDEO_SYNC
                        captureEngine?.startMediaProjectionCapture(projection, cfg.outputSampleRate, lowLat)
                        startLiveUpdateTicker()
                    }
                }
            }

            ACTION_START_PURE_DIRECT -> {
                // Stop system capture when Pure Direct starts so both pipelines never overlap
                if (OntuController.captureState.value.active) {
                    captureEngine?.stop()
                }
                ServiceCompat.startForeground(
                    this,
                    NOTIFICATION_ID,
                    buildLiveUpdateNotification(),
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK
                )
                startLiveUpdateTicker()
            }

            ACTION_CYCLE_PROFILE -> {
                OntuController.cycleProfile()
                notifyLiveUpdate()
            }

            ACTION_TOGGLE_BYPASS -> {
                OntuController.toggleBypass()
                notifyLiveUpdate()
            }

            ACTION_STOP_CAPTURE -> {
                captureEngine?.stop()
                if (!OntuController.pureDirectState.value.isPlaying) {
                    stopLiveUpdateTicker()
                    stopForeground(STOP_FOREGROUND_REMOVE)
                    stopSelf()
                } else {
                    notifyLiveUpdate()
                }
            }
        }
        return START_NOT_STICKY
    }

    private fun startLiveUpdateTicker() {
        if (liveUpdateJob?.isActive == true) return
        liveUpdateJob = serviceScope.launch {
            while (isActive) {
                OntuController.refreshSystemStatus(autoLockWhH800 = true)
                notifyLiveUpdate()
                delay(2000)
            }
        }
    }

    private fun stopLiveUpdateTicker() {
        liveUpdateJob?.cancel()
        liveUpdateJob = null
    }

    private fun notifyLiveUpdate() {
        val nm = getSystemService(NotificationManager::class.java) ?: return
        nm.notify(NOTIFICATION_ID, buildLiveUpdateNotification())
    }

    private fun buildLiveUpdateNotification(): Notification {
        val cfg = OntuController.dspConfig.value
        val bt = OntuController.bluetoothStatus.value
        val therm = OntuController.thermalTelemetry.value
        val cap = OntuController.captureState.value

        val openIntent = PendingIntent.getActivity(
            this, 0,
            Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val cycleIntent = PendingIntent.getService(
            this, 1,
            Intent(this, OntuAudioService::class.java).setAction(ACTION_CYCLE_PROFILE),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val bypassIntent = PendingIntent.getService(
            this, 2,
            Intent(this, OntuAudioService::class.java).setAction(ACTION_TOGGLE_BYPASS),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val stopIntent = PendingIntent.getService(
            this, 3,
            Intent(this, OntuAudioService::class.java).setAction(ACTION_STOP_CAPTURE),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val modeTitle = if (cfg.bypass) "ONTU · BYPASS (原音比較中)" else "ONTU · ${cfg.profile.label}"
        val rateK = cfg.outputSampleRate / 1000.0
        val btTag = if (bt.connected) "${bt.codecName} ${"%.1f".format(rateK)}kHz" else "${"%.1f".format(rateK)}kHz FP64"
        val sourceTag = when {
            cap.active && cap.routeMode == com.ontu.app.capture.CaptureRouteMode.SHIZUKU_EXCLUSIVE_LOOPBACK ->
                "Shizuku排他稼働"
            cap.active && cap.antiEchoGuardEngaged ->
                "二重音防止待機中"
            cap.active ->
                "無音化DSP稼働中"
            else ->
                "Pure Direct"
        }
        val tempTag = "${"%.1f".format(therm.batteryTempC)}°C"

        // Android 17 (API 37) Live Update Semantic Color API formatting
        val contentText: CharSequence = buildSemanticLiveText(
            "$btTag · $sourceTag · ",
            tempTag,
            therm.activeGuard
        )

        val builder = Notification.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_ontu_tile)
            .setContentTitle(modeTitle)
            .setContentText(contentText)
            .setContentIntent(openIntent)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .addAction(Notification.Action.Builder(null, "モード切替", cycleIntent).build())
            .addAction(
                Notification.Action.Builder(
                    null,
                    if (cfg.bypass) "DSP ON" else "A/B Bypass",
                    bypassIntent
                ).build()
            )
            .addAction(Notification.Action.Builder(null, "停止", stopIntent).build())

        // Android 16/17 Promoted Ongoing Live Update opt-in (HyperOS 4 Hyper Island / status chip)
        if (Build.VERSION.SDK_INT >= 36) {
            runCatching {
                builder.javaClass
                    .getMethod("setRequestPromotedOngoing", Boolean::class.javaPrimitiveType)
                    .invoke(builder, true)
            }
        }

        return builder.build()
    }

    private fun buildSemanticLiveText(
        prefix: String,
        statusToken: String,
        guard: ThermalGuardLevel
    ): CharSequence {
        if (Build.VERSION.SDK_INT >= 37) {
            runCatching {
                val styleField = when (guard) {
                    ThermalGuardLevel.NORMAL -> "SEMANTIC_STYLE_SAFE"
                    ThermalGuardLevel.MODERATE_SCALING -> "SEMANTIC_STYLE_CAUTION"
                    ThermalGuardLevel.SEVERE_SCALING -> "SEMANTIC_STYLE_DANGER"
                }
                val styleConst = Notification::class.java.getField(styleField).getInt(null)
                val annotation = Notification::class.java
                    .getMethod("createSemanticStyleAnnotation", Int::class.javaPrimitiveType)
                    .invoke(null, styleConst)
                if (annotation != null) {
                    return SpannableStringBuilder()
                        .append(prefix)
                        .append(statusToken, annotation, 0)
                }
            }
        }
        return "$prefix$statusToken"
    }

    private fun createNotificationChannel() {
        val nm = getSystemService(NotificationManager::class.java) ?: return
        val channel = NotificationChannel(
            CHANNEL_ID,
            "ONTU リアルタイム高音質化エンジン",
            NotificationManager.IMPORTANCE_LOW
        ).apply {
            description = "POCO F7 C++20 FP64 DSP 稼働状況と WH-H800 LDAC ステータスを表示"
            setShowBadge(false)
        }
        nm.createNotificationChannel(channel)
    }

    override fun onDestroy() {
        stopLiveUpdateTicker()
        captureEngine?.stop()
        mediaSession?.release()
        mediaSession = null
        serviceScope.cancel()
        super.onDestroy()
    }
}
