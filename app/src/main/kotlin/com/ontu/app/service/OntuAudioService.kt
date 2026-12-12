package com.ontu.app.service

import android.content.Intent
import androidx.annotation.OptIn
import androidx.media3.common.util.UnstableApi
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaSessionService

/**
 * Permanently disabled service — immediately terminates itself on any start attempt.
 */
@OptIn(UnstableApi::class)
class OntuAudioService : MediaSessionService() {

    companion object {
        const val ACTION_START_CAPTURE = "com.ontu.app.action.START_CAPTURE"
        const val ACTION_START_SHIZUKU_LOOPBACK = "com.ontu.app.action.START_SHIZUKU_LOOPBACK"
        const val ACTION_START_PURE_DIRECT = "com.ontu.app.action.START_PURE_DIRECT"
        const val ACTION_STOP_CAPTURE = "com.ontu.app.action.STOP_CAPTURE"
        const val ACTION_CYCLE_PROFILE = "com.ontu.app.action.CYCLE_PROFILE"
        const val ACTION_TOGGLE_BYPASS = "com.ontu.app.action.TOGGLE_BYPASS"
        const val EXTRA_RESULT_CODE = "extra_result_code"
        const val EXTRA_RESULT_DATA = "extra_result_data"
    }

    override fun onCreate() {
        super.onCreate()
        stopSelf()
    }

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo): MediaSession? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        super.onStartCommand(intent, flags, startId)
        stopSelf()
        return START_NOT_STICKY
    }
}
