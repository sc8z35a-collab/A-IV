package com.ontu.app

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.ContextCompat
import com.ontu.app.service.OntuAudioService
import com.ontu.app.ui.OntuRootScreen
import com.ontu.app.ui.theme.OntuTheme

class MainActivity : ComponentActivity() {

    private var pendingCaptureLaunch = false

    private val permissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { results ->
        if (pendingCaptureLaunch) {
            pendingCaptureLaunch = false
            if (results[Manifest.permission.RECORD_AUDIO] == true ||
                ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) ==
                PackageManager.PERMISSION_GRANTED
            ) {
                launchMediaProjectionPrompt()
            } else {
                Toast.makeText(this, "システム音声キャプチャには音声録音権限が必要です", Toast.LENGTH_LONG).show()
            }
        }
    }

    private val projectionLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        if (result.resultCode == Activity.RESULT_OK && result.data != null) {
            val svcIntent = Intent(this, OntuAudioService::class.java).apply {
                action = OntuAudioService.ACTION_START_CAPTURE
                putExtra(OntuAudioService.EXTRA_RESULT_CODE, result.resultCode)
                putExtra(OntuAudioService.EXTRA_RESULT_DATA, result.data)
            }
            ContextCompat.startForegroundService(this, svcIntent)
        }
    }

    private val openLocalMediaLauncher = registerForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            runCatching {
                contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            startPureDirectForegroundService()
            OntuController.playLocalUri(this, uri)
        }
    }

    private val importFirWavLauncher = registerForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            val (ok, taps) = OntuController.loadFirWavFromUri(this, uri)
            val msg = if (ok) {
                "FIR インパルス応答を読み込みました ($taps taps)"
            } else {
                "WAV FIR の読み込みに失敗しました (16/24/32bit PCM または Float WAV に対応)"
            }
            Toast.makeText(this, msg, Toast.LENGTH_LONG).show()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        OntuController.ensureInitialized(this)
        requestInitialPermissions()
        handleIncomingMediaIntent(intent)

        setContent {
            OntuTheme {
                OntuRootScreen(
                    onRequestStartSystemCapture = { startSystemCaptureFlow(forceMediaProjection = false) },
                    onRequestStartMediaProjectionFallback = { startSystemCaptureFlow(forceMediaProjection = true) },
                    onRequestStopSystemCapture = {
                        startService(
                            Intent(this, OntuAudioService::class.java).apply {
                                action = OntuAudioService.ACTION_STOP_CAPTURE
                            }
                        )
                    },
                    onRequestOpenLocalFile = {
                        openLocalMediaLauncher.launch(arrayOf("audio/*", "video/*"))
                    },
                    onRequestImportFirWav = {
                        importFirWavLauncher.launch(arrayOf("audio/wav", "audio/x-wav", "application/octet-stream", "*/*"))
                    },
                    onStartPureDirectService = { startPureDirectForegroundService() }
                )
            }
        }
    }

    override fun onResume() {
        super.onResume()
        com.ontu.shizuku.ShizukuBridge.refreshAndBind(this)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handleIncomingMediaIntent(intent)
    }

    private fun handleIncomingMediaIntent(intent: Intent?) {
        if (intent?.action == Intent.ACTION_VIEW) {
            val uri = intent.data ?: return
            startPureDirectForegroundService()
            OntuController.playLocalUri(this, uri)
        }
    }

    private fun requestInitialPermissions() {
        val needed = mutableListOf<String>()
        val candidates = listOf(
            Manifest.permission.POST_NOTIFICATIONS,
            Manifest.permission.BLUETOOTH_CONNECT,
            Manifest.permission.RECORD_AUDIO,
            Manifest.permission.READ_MEDIA_AUDIO,
            Manifest.permission.READ_MEDIA_VIDEO
        )
        for (perm in candidates) {
            if (ContextCompat.checkSelfPermission(this, perm) != PackageManager.PERMISSION_GRANTED) {
                needed.add(perm)
            }
        }
        if (needed.isNotEmpty()) {
            permissionLauncher.launch(needed.toTypedArray())
        }
    }

    private fun startSystemCaptureFlow(forceMediaProjection: Boolean = false) {
        // Primary Zero-Echo Path: when Shizuku is connected, launch pure ROUTE_FLAG_LOOP_BACK directly
        // with NO MediaProjection prompt, 0% double audio, and full Spotify/DRM compatibility!
        if (!forceMediaProjection && com.ontu.shizuku.ShizukuBridge.isConnected()) {
            val svcIntent = Intent(this, OntuAudioService::class.java).apply {
                action = OntuAudioService.ACTION_START_SHIZUKU_LOOPBACK
            }
            ContextCompat.startForegroundService(this, svcIntent)
            return
        }

        // Fallback Path: MediaProjection AudioPlaybackCapture + Multi-Source Session Muter + Anti-Echo Gate
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) !=
            PackageManager.PERMISSION_GRANTED
        ) {
            pendingCaptureLaunch = true
            permissionLauncher.launch(
                arrayOf(
                    Manifest.permission.RECORD_AUDIO,
                    Manifest.permission.POST_NOTIFICATIONS,
                    Manifest.permission.BLUETOOTH_CONNECT
                )
            )
            return
        }
        launchMediaProjectionPrompt()
    }

    private fun launchMediaProjectionPrompt() {
        val mpm = getSystemService(MediaProjectionManager::class.java) ?: return
        projectionLauncher.launch(mpm.createScreenCaptureIntent())
    }

    private fun startPureDirectForegroundService() {
        val svcIntent = Intent(this, OntuAudioService::class.java).apply {
            action = OntuAudioService.ACTION_START_PURE_DIRECT
        }
        ContextCompat.startForegroundService(this, svcIntent)
    }
}
