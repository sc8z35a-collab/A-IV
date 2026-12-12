package com.ontu.app.capture

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.media.audiofx.AudioEffect
import java.util.concurrent.ConcurrentHashMap

/**
 * Thread-safe registry of external audio sessions announced via Android's standard
 * ACTION_OPEN_AUDIO_EFFECT_CONTROL_SESSION / ACTION_CLOSE_AUDIO_EFFECT_CONTROL_SESSION broadcasts.
 *
 * Works even without Shizuku for compliant players (Spotify, YouTube Music, Apple Music,
 * Poweramp, VLC, ExoPlayer apps, etc.) and complements Shizuku media.audio_policy discovery.
 */
object AudioSessionTracker {
    private val activeSessions = ConcurrentHashMap<Int, String>()

    fun onSessionOpened(sessionId: Int, packageName: String?, selfPackage: String) {
        if (sessionId <= 0) return
        if (!packageName.isNullOrBlank() && packageName == selfPackage) return
        activeSessions[sessionId] = packageName ?: "unknown"
    }

    fun onSessionClosed(sessionId: Int) {
        if (sessionId <= 0) return
        activeSessions.remove(sessionId)
    }

    fun getActiveSessionIds(): Set<Int> = activeSessions.keys.toSet()

    fun getSessionPackage(sessionId: Int): String? = activeSessions[sessionId]

    fun clear() {
        activeSessions.clear()
    }
}

/**
 * Manifest & dynamic BroadcastReceiver capturing external audio effect control session broadcasts.
 */
class AudioSessionBroadcastReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context?, intent: Intent?) {
        if (context == null || intent == null) return
        val sid = intent.getIntExtra(AudioEffect.EXTRA_AUDIO_SESSION, AudioEffect.ERROR)
        val pkg = intent.getStringExtra(AudioEffect.EXTRA_PACKAGE_NAME)
        when (intent.action) {
            AudioEffect.ACTION_OPEN_AUDIO_EFFECT_CONTROL_SESSION -> {
                AudioSessionTracker.onSessionOpened(sid, pkg, context.packageName)
            }
            AudioEffect.ACTION_CLOSE_AUDIO_EFFECT_CONTROL_SESSION -> {
                AudioSessionTracker.onSessionClosed(sid)
            }
        }
    }
}
