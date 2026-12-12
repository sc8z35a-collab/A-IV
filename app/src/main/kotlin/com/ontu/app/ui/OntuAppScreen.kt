package com.ontu.app.ui

import android.content.Intent
import android.net.Uri
import android.provider.Settings
import android.view.ViewGroup
import android.widget.FrameLayout
import androidx.annotation.OptIn
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.BluetoothAudio
import androidx.compose.material.icons.filled.Build
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Equalizer
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.GraphicEq
import androidx.compose.material.icons.filled.Headphones
import androidx.compose.material.icons.filled.Memory
import androidx.compose.material.icons.filled.Movie
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.PowerSettingsNew
import androidx.compose.material.icons.filled.Speed
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.media3.common.util.UnstableApi
import androidx.media3.ui.PlayerView
import com.ontu.app.OntuController
import com.ontu.app.ui.components.HiResSpectrumView
import com.ontu.app.ui.components.TruePeakMeterStrip
import com.ontu.app.ui.theme.OntuColors
import com.ontu.dsp.FilterPhaseMode
import com.ontu.dsp.PerformanceProfile
import com.ontu.dsp.TestToneMode
import com.ontu.shizuku.ShizukuBridge
import com.ontu.shizuku.ShizukuStatus
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

@Composable
fun OntuRootScreen(
    onRequestStartSystemCapture: () -> Unit,
    onRequestStartMediaProjectionFallback: () -> Unit,
    onRequestStopSystemCapture: () -> Unit,
    onRequestOpenLocalFile: () -> Unit,
    onRequestImportFirWav: () -> Unit,
    onStartPureDirectService: () -> Unit
) {
    val context = LocalContext.current
    var selectedTab by remember { mutableIntStateOf(0) }

    // 30fps live telemetry & FFT refresh while ONTU UI is foregrounded
    LaunchedEffect(Unit) {
        OntuController.ensureInitialized(context)
        OntuController.refreshSystemStatus(autoLockWhH800 = false)
        var tick = 0
        while (true) {
            OntuController.pollTelemetry()
            if (tick % 45 == 0) {
                OntuController.refreshSystemStatus(autoLockWhH800 = false)
            }
            tick++
            delay(33L)
        }
    }

    Scaffold(
        containerColor = OntuColors.OledBlack,
        bottomBar = {
            NavigationBar(
                containerColor = OntuColors.SurfaceDark,
                tonalElevation = 0.dp
            ) {
                val tabs = listOf(
                    Triple("ENGINE", Icons.Default.GraphicEq, 0),
                    Triple("DIRECT", Icons.Default.PlayArrow, 1),
                    Triple("REF DSP", Icons.Default.Tune, 2),
                    Triple("SETUP", Icons.Default.Build, 3)
                )
                tabs.forEach { (label, icon, idx) ->
                    NavigationBarItem(
                        selected = selectedTab == idx,
                        onClick = { selectedTab = idx },
                        icon = { Icon(icon, contentDescription = label) },
                        label = { Text(label, fontSize = 10.sp, fontFamily = FontFamily.Monospace) },
                        colors = NavigationBarItemDefaults.colors(
                            selectedIconColor = OntuColors.ReferenceCyan,
                            selectedTextColor = OntuColors.ReferenceCyan,
                            unselectedIconColor = OntuColors.TextMuted,
                            unselectedTextColor = OntuColors.TextMuted,
                            indicatorColor = OntuColors.SurfaceElevated
                        )
                    )
                }
            }
        }
    ) { padding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .background(OntuColors.OledBlack)
        ) {
            when (selectedTab) {
                0 -> EngineDashboardTab(
                    onStartCapture = onRequestStartSystemCapture,
                    onStartMediaProjectionFallback = onRequestStartMediaProjectionFallback,
                    onStopCapture = onRequestStopSystemCapture,
                    onOpenSetupTab = { selectedTab = 3 }
                )
                1 -> PureDirectPlayerTab(
                    onOpenFile = onRequestOpenLocalFile,
                    onStartPureDirectService = onStartPureDirectService
                )
                2 -> ReferenceDspTab(
                    onImportFirWav = onRequestImportFirWav
                )
                3 -> SetupWizardTab()
            }
        }
    }
}

@OptIn(UnstableApi::class)
@Composable
private fun EngineDashboardTab(
    onStartCapture: () -> Unit,
    onStartMediaProjectionFallback: () -> Unit,
    onStopCapture: () -> Unit,
    onOpenSetupTab: () -> Unit
) {
    val scope = rememberCoroutineScope()
    val cfg by OntuController.dspConfig.collectAsState()
    val tel by OntuController.telemetry.collectAsState()
    val bt by OntuController.bluetoothStatus.collectAsState()
    val therm by OntuController.thermalTelemetry.collectAsState()
    val cap by OntuController.captureState.collectAsState()
    val shizuku by OntuController.shizukuState.collectAsState()
    val whConfirmed by OntuController.whH800DspOffConfirmed.collectAsState()

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 14.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        // Top Masthead
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column {
                Text(
                    text = "ONTU",
                    color = OntuColors.TextPrimary,
                    fontSize = 24.sp,
                    fontWeight = FontWeight.Black,
                    letterSpacing = 3.sp
                )
                Text(
                    text = "POCO F7 · Snapdragon 8s Gen 4 · Android 17 · HyperOS 4",
                    color = OntuColors.TextSecondary,
                    fontSize = 10.sp,
                    fontFamily = FontFamily.Monospace
                )
            }
            Box(
                modifier = Modifier
                    .clip(RoundedCornerShape(8.dp))
                    .background(
                        if (cfg.profile == PerformanceProfile.UNLEASHED_100) {
                            OntuColors.UnleashedGold.copy(alpha = 0.18f)
                        } else {
                            OntuColors.ReferenceCyan.copy(alpha = 0.15f)
                        }
                    )
                    .padding(horizontal = 10.dp, vertical = 5.dp)
            ) {
                Text(
                    text = "FP64 · ${cfg.outputSampleRate / 1000}kHz",
                    color = if (cfg.profile == PerformanceProfile.UNLEASHED_100) {
                        OntuColors.UnleashedGold
                    } else {
                        OntuColors.ReferenceCyan
                    },
                    fontSize = 11.sp,
                    fontFamily = FontFamily.Monospace,
                    fontWeight = FontWeight.Bold
                )
            }
        }

        // Master System-Wide Capture + A/B Loudness-Matched Bypass Row
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            val isShizukuExclusive = cap.active &&
                cap.routeMode == com.ontu.app.capture.CaptureRouteMode.SHIZUKU_EXCLUSIVE_LOOPBACK
            val btnSubtitle = when {
                isShizukuExclusive -> "Shizuku排他稼働 (二重音ゼロ)"
                cap.active && cap.antiEchoGuardEngaged -> "二重音防止待機中 (タップで停止)"
                cap.active -> "無音化済 ${cap.mutedSessionCount}セッション (停止)"
                shizuku.status == ShizukuStatus.CONNECTED -> "Shizuku排他モード (二重音ゼロ)"
                else -> "Spotify / YouTube / 動画対応"
            }

            Button(
                onClick = { if (cap.active) onStopCapture() else onStartCapture() },
                modifier = Modifier
                    .weight(1.35f)
                    .height(54.dp),
                shape = RoundedCornerShape(14.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = when {
                        cap.active && cap.antiEchoGuardEngaged -> OntuColors.UnleashedGold
                        cap.active -> OntuColors.HiResEmerald
                        else -> OntuColors.ReferenceCyan
                    },
                    contentColor = Color.Black
                )
            ) {
                Icon(Icons.Default.PowerSettingsNew, contentDescription = null, modifier = Modifier.size(20.dp))
                Spacer(Modifier.width(6.dp))
                Column {
                    Text(
                        text = if (cap.active) "全アプリDSP 稼働中" else "全アプリ高音質化 開始",
                        fontWeight = FontWeight.ExtraBold,
                        fontSize = 13.sp
                    )
                    Text(
                        text = btnSubtitle,
                        fontSize = 9.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }

            OutlinedButton(
                onClick = { OntuController.toggleBypass() },
                modifier = Modifier
                    .weight(0.9f)
                    .height(54.dp),
                shape = RoundedCornerShape(14.dp),
                border = BorderStroke(
                    width = 1.5.dp,
                    color = if (cfg.bypass) OntuColors.UnleashedGold else OntuColors.BorderHairline
                ),
                colors = ButtonDefaults.outlinedButtonColors(
                    containerColor = if (cfg.bypass) OntuColors.UnleashedGold.copy(alpha = 0.16f) else OntuColors.SurfaceDark,
                    contentColor = if (cfg.bypass) OntuColors.UnleashedGold else OntuColors.TextPrimary
                )
            ) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(
                        text = if (cfg.bypass) "BYPASS ON" else "A/B 比較",
                        fontWeight = FontWeight.Bold,
                        fontSize = 12.sp,
                        fontFamily = FontFamily.Monospace
                    )
                    Text(
                        text = if (cfg.bypass) "原音聴取中" else "DSP ON",
                        fontSize = 9.sp,
                        color = OntuColors.TextSecondary
                    )
                }
            }
        }

        // Zero-Echo Capture Route Status / Anti-Double-Audio Safety Guard Banner
        if (cap.active || cap.lastDiagnosticError.isNotBlank()) {
            val isGuard = cap.active && cap.antiEchoGuardEngaged
            val isExclusive = cap.active &&
                cap.routeMode == com.ontu.app.capture.CaptureRouteMode.SHIZUKU_EXCLUSIVE_LOOPBACK
            val accent = when {
                isExclusive -> OntuColors.HiResEmerald
                isGuard || !cap.active -> OntuColors.UnleashedGold
                else -> OntuColors.ReferenceCyan
            }
            Card(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(12.dp),
                colors = CardDefaults.cardColors(containerColor = accent.copy(alpha = 0.10f)),
                border = BorderStroke(1.dp, accent.copy(alpha = 0.55f))
            ) {
                Column(modifier = Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(
                        text = when {
                            isExclusive -> "✓ Shizuku 完全排他ループバック稼働中（二重音 0% · 全アプリ対応）"
                            isGuard -> "⚠ 二重再生防止ガード作動中（ONTU出力を一時無音化中）"
                            cap.active -> "✓ 無音化キャプチャ稼働中（${cap.mutedSessionCount}セッションを -200dB 無音化済）"
                            else -> "⚠ 排他ループバック開始エラー"
                        },
                        color = accent,
                        fontSize = 11.5.sp,
                        fontWeight = FontWeight.Bold
                    )
                    Text(
                        text = when {
                            isExclusive -> "他アプリの音声出力をOSレベルで完全にONTUへ分離転送しています。原音と二重になることはありません。"
                            isGuard -> "元アプリの無音化を確認できるまで二重エコーを防ぐためONTU出力を自動待機しています（検知:${cap.detectedSessionCount} / 無音化:${cap.mutedSessionCount}）。SETUPタブからShizukuを接続すると全アプリで完全排他（二重音ゼロ）になります。"
                            cap.active -> cap.statusMessage
                            else -> "詳細: ${cap.lastDiagnosticError}"
                        },
                        color = OntuColors.TextSecondary,
                        fontSize = 10.5.sp,
                        lineHeight = 14.sp
                    )
                    if (isGuard && cap.lastDiagnosticError.isNotBlank()) {
                        Text(
                            text = "診断: ${cap.lastDiagnosticError}",
                            color = OntuColors.TextMuted,
                            fontSize = 9.5.sp,
                            fontFamily = FontFamily.Monospace
                        )
                    }
                    if (isGuard || !cap.active) {
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            if (shizuku.status != ShizukuStatus.CONNECTED) {
                                OutlinedButton(
                                    onClick = onOpenSetupTab,
                                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 2.dp),
                                    border = BorderStroke(1.dp, OntuColors.ReferenceCyan)
                                ) {
                                    Text("SETUP で Shizuku 接続", fontSize = 10.sp, color = OntuColors.ReferenceCyan)
                                }
                            }
                            if (!cap.active) {
                                OutlinedButton(
                                    onClick = onStartMediaProjectionFallback,
                                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 2.dp)
                                ) {
                                    Text("互換モード(MediaProjection)で開始", fontSize = 10.sp)
                                }
                            }
                        }
                    }
                }
            }
        }

        // Sony WH-H800 Bluetooth 6.0 LDAC Telemetry & Codec Lock Card
        OntuCard {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(
                        imageVector = if (bt.isWhH800) Icons.Default.Headphones else Icons.Default.BluetoothAudio,
                        contentDescription = null,
                        tint = if (bt.connected) OntuColors.HiResEmerald else OntuColors.TextMuted,
                        modifier = Modifier.size(22.dp)
                    )
                    Spacer(Modifier.width(8.dp))
                    Column {
                        Text(
                            text = if (bt.isWhH800) "${bt.deviceName} [原音忠実専用プロファイル]" else bt.deviceName,
                            color = OntuColors.TextPrimary,
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Text(
                            text = "${bt.codecName} · ${bt.sampleRateHz / 1000.0}kHz / ${bt.bitsPerSample}-bit · ${bt.bitrateLabel}",
                            color = if (bt.ldac990Active) OntuColors.HiResEmerald else OntuColors.ReferenceCyan,
                            fontSize = 11.sp,
                            fontFamily = FontFamily.Monospace
                        )
                    }
                }
            }

            if (bt.isWhH800 && !whConfirmed) {
                Spacer(Modifier.height(8.dp))
                Text(
                    text = "⚠ WH-H800 原音忠実ガイド: Sonyアプリ側で「DSEE HX＝OFF」「EQ＝OFF」「サラウンド＝OFF」にすると、ONTU 64-bit 96kHz波形が直結されます。",
                    color = OntuColors.UnleashedGold,
                    fontSize = 11.sp,
                    lineHeight = 15.sp
                )
            }

            Spacer(Modifier.height(8.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                SmallActionChip(
                    text = "LDAC 990k / 96kHz",
                    highlighted = bt.ldac990Active,
                    enabled = shizuku.status == ShizukuStatus.CONNECTED,
                    modifier = Modifier.weight(1f)
                ) { scope.launch { OntuController.lockWhH800Ldac990() } }

                SmallActionChip(
                    text = "LDAC 660k 安定",
                    highlighted = false,
                    enabled = shizuku.status == ShizukuStatus.CONNECTED,
                    modifier = Modifier.weight(1f)
                ) { scope.launch { OntuController.lockLdac660() } }

                SmallActionChip(
                    text = "aptX HD 48k",
                    highlighted = bt.codecName == "aptX HD",
                    enabled = shizuku.status == ShizukuStatus.CONNECTED,
                    modifier = Modifier.weight(0.9f)
                ) { scope.launch { OntuController.lockAptxHd() } }
            }
            if (bt.autoLockStatus.isNotBlank()) {
                Spacer(Modifier.height(4.dp))
                Text(
                    text = bt.autoLockStatus,
                    color = OntuColors.TextSecondary,
                    fontSize = 10.sp,
                    fontFamily = FontFamily.Monospace
                )
            }
        }

        // 4-Profile Seamless Performance Switcher
        OntuCard {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "SNAPDRAGON 8s GEN 4 性能解放モード",
                    color = OntuColors.TextSecondary,
                    fontSize = 10.sp,
                    fontFamily = FontFamily.Monospace,
                    fontWeight = FontWeight.Bold
                )
                if (cap.autoVideoSyncActive) {
                    Text(
                        text = "動画検知: Video Sync自動",
                        color = OntuColors.VideoViolet,
                        fontSize = 10.sp,
                        fontFamily = FontFamily.Monospace,
                        fontWeight = FontWeight.Bold
                    )
                }
            }
            Spacer(Modifier.height(8.dp))

            val profiles = PerformanceProfile.entries
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                profiles.chunked(2).forEach { pair ->
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        pair.forEach { p ->
                            val selected = cfg.profile == p
                            val accent = when (p) {
                                PerformanceProfile.UNLEASHED_100 -> OntuColors.UnleashedGold
                                PerformanceProfile.VIDEO_SYNC -> OntuColors.VideoViolet
                                PerformanceProfile.ECO_HIFI -> OntuColors.HiResEmerald
                                PerformanceProfile.STUDIO_REFERENCE -> OntuColors.ReferenceCyan
                            }
                            Card(
                                modifier = Modifier
                                    .weight(1f)
                                    .clickable { OntuController.setProfile(p, userExplicit = true) },
                                shape = RoundedCornerShape(12.dp),
                                colors = CardDefaults.cardColors(
                                    containerColor = if (selected) accent.copy(alpha = 0.16f) else OntuColors.SurfaceElevated
                                ),
                                border = BorderStroke(
                                    width = if (selected) 1.5.dp else 1.dp,
                                    color = if (selected) accent else OntuColors.BorderHairline
                                )
                            ) {
                                Column(modifier = Modifier.padding(10.dp)) {
                                    Text(
                                        text = p.label,
                                        color = if (selected) accent else OntuColors.TextPrimary,
                                        fontSize = 12.sp,
                                        fontWeight = FontWeight.ExtraBold
                                    )
                                    Spacer(Modifier.height(2.dp))
                                    Text(
                                        text = p.subtitle,
                                        color = OntuColors.TextSecondary,
                                        fontSize = 9.5.sp,
                                        lineHeight = 12.sp
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }

        // Live 40kHz FFT Spectrum & 8x True-Peak ISP Meters
        OntuCard {
            HiResSpectrumView(
                spectrumDb = tel.spectrumDb,
                outputSampleRate = tel.outputSampleRate,
                isBypassed = cfg.bypass
            )
            Spacer(Modifier.height(12.dp))
            HorizontalDivider(color = OntuColors.BorderHairline)
            Spacer(Modifier.height(10.dp))
            TruePeakMeterStrip(
                truePeakDbL = tel.truePeakDbL,
                truePeakDbR = tel.truePeakDbR,
                rmsDbL = tel.rmsDbL,
                rmsDbR = tel.rmsDbR,
                gainReductionDb = tel.gainReductionDb,
                ceilingDb = cfg.truePeakCeilingDb
            )
        }

        // Snapdragon 8s Gen 4 ADPF + IceLoop Thermal Telemetry Card
        OntuCard {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Default.Memory, contentDescription = null, tint = OntuColors.ReferenceCyan, modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(6.dp))
                Text(
                    text = "SIGNAL PATH & SOC TELEMETRY (ADPF + ICELOOP)",
                    color = OntuColors.TextSecondary,
                    fontSize = 10.sp,
                    fontFamily = FontFamily.Monospace,
                    fontWeight = FontWeight.Bold
                )
            }
            Spacer(Modifier.height(8.dp))
            Text(
                text = "${tel.inputSampleRate / 1000.0}kHz → FP64 ${tel.oversamplingFactor}x (${tel.activeSincTaps}-tap) → ${tel.outputSampleRate / 1000.0}kHz / 24-bit NS",
                color = OntuColors.ReferenceCyan,
                fontSize = 11.sp,
                fontFamily = FontFamily.Monospace,
                fontWeight = FontWeight.Bold
            )
            Spacer(Modifier.height(8.dp))
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                TelemetryMetric("DSP LOAD", "${"%.1f".format(tel.cpuLoadPercent)}%", OntuColors.TextPrimary)
                TelemetryMetric("LATENCY", "${"%.1f".format(tel.latencyMs)} ms", OntuColors.TextPrimary)
                TelemetryMetric("XRUN", "${tel.xrunCount}", if (tel.xrunCount == 0) OntuColors.HiResEmerald else OntuColors.ClipGuardRed)
                TelemetryMetric("TEMP", "${"%.1f".format(therm.batteryTempC)}°C", if (therm.batteryTempC < 42f) OntuColors.HiResEmerald else OntuColors.UnleashedGold)
            }
            Spacer(Modifier.height(6.dp))
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                TelemetryMetric("THREADS", "${tel.activeWorkerThreads} BigCore", OntuColors.TextSecondary)
                TelemetryMetric(
                    "X4 / A720",
                    if (therm.primeCoreMhz > 0) "${therm.primeCoreMhz}/${therm.perfClusterMhz}MHz" else "ADPF管理",
                    OntuColors.TextSecondary
                )
                TelemetryMetric("ADPF", if (tel.adpfActive) "LOCKED" else "STANDBY", if (tel.adpfActive) OntuColors.HiResEmerald else OntuColors.TextMuted)
                TelemetryMetric("FIR TAPS", if (tel.activeFirTaps > 0) "${tel.activeFirTaps}" else "OFF", OntuColors.TextSecondary)
            }
        }
    }
}

@OptIn(UnstableApi::class)
@Composable
private fun PureDirectPlayerTab(
    onOpenFile: () -> Unit,
    onStartPureDirectService: () -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val playback by OntuController.pureDirectState.collectAsState()
    val audioItems by OntuController.localAudioItems.collectAsState()
    val videoItems by OntuController.localVideoItems.collectAsState()
    var showVideoList by remember { mutableStateOf(false) }

    LaunchedEffect(Unit) {
        OntuController.scanLocalLibraries(context)
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 14.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column {
                Text(
                    text = "PURE DIRECT ENGINE",
                    color = OntuColors.TextPrimary,
                    fontSize = 18.sp,
                    fontWeight = FontWeight.Black,
                    letterSpacing = 1.5.sp
                )
                Text(
                    text = "OSミキサー完全バイパス · FLAC / WAV / 動画直結 FP64→96kHz",
                    color = OntuColors.TextSecondary,
                    fontSize = 10.sp
                )
            }
            OutlinedButton(
                onClick = onOpenFile,
                shape = RoundedCornerShape(10.dp),
                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp)
            ) {
                Icon(Icons.Default.FolderOpen, contentDescription = null, modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(4.dp))
                Text("開く", fontSize = 12.sp)
            }
        }

        // Embedded Media3 Video Surface when a local video is playing (frame-accurate A/V lip sync!)
        if (playback.isVideo) {
            val player = OntuController.pureDirectPlayer?.exoPlayer
            if (player != null) {
                AndroidView(
                    factory = { ctx ->
                        PlayerView(ctx).apply {
                            this.player = player
                            useController = true
                            layoutParams = FrameLayout.LayoutParams(
                                ViewGroup.LayoutParams.MATCH_PARENT,
                                ViewGroup.LayoutParams.MATCH_PARENT
                            )
                        }
                    },
                    modifier = Modifier
                        .fillMaxWidth()
                        .aspectRatio(16f / 9f)
                        .clip(RoundedCornerShape(12.dp))
                        .background(Color.Black)
                )
            }
        }

        // Now Playing Transport Card
        OntuCard {
            Text(
                text = playback.title,
                color = OntuColors.TextPrimary,
                fontSize = 14.sp,
                fontWeight = FontWeight.Bold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                text = buildString {
                    append(playback.subtitle)
                    if (playback.sourceSampleRate > 0) {
                        append(" · ${playback.sourceSampleRate / 1000.0}kHz ${playback.sourceBitDepthLabel}")
                    }
                },
                color = OntuColors.ReferenceCyan,
                fontSize = 11.sp,
                fontFamily = FontFamily.Monospace
            )
            Spacer(Modifier.height(6.dp))
            val dur = playback.durationMs.coerceAtLeast(1L)
            Slider(
                value = (playback.positionMs.toFloat() / dur.toFloat()).coerceIn(0f, 1f),
                onValueChange = { frac -> OntuController.pureDirectPlayer?.seekTo((frac * dur).toLong()) },
                colors = SliderDefaults.colors(
                    thumbColor = OntuColors.ReferenceCyan,
                    activeTrackColor = OntuColors.ReferenceCyan
                )
            )
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "${formatMs(playback.positionMs)} / ${formatMs(playback.durationMs)}",
                    color = OntuColors.TextSecondary,
                    fontSize = 11.sp,
                    fontFamily = FontFamily.Monospace
                )
                Button(
                    onClick = {
                        onStartPureDirectService()
                        OntuController.pureDirectPlayer?.togglePlayPause()
                    },
                    shape = CircleShape,
                    colors = ButtonDefaults.buttonColors(
                        containerColor = OntuColors.ReferenceCyan,
                        contentColor = Color.Black
                    )
                ) {
                    Icon(
                        imageVector = if (playback.isPlaying) Icons.Default.Pause else Icons.Default.PlayArrow,
                        contentDescription = null
                    )
                    Spacer(Modifier.width(4.dp))
                    Text(if (playback.isPlaying) "一時停止" else "再生", fontWeight = FontWeight.Bold)
                }
            }
        }

        // Switch between Local Music and Local Video libraries
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FilterChip(
                selected = !showVideoList,
                onClick = { showVideoList = false },
                label = { Text("端末内音楽 (${audioItems.size})") },
                leadingIcon = { Icon(Icons.Default.MusicNote, null, modifier = Modifier.size(16.dp)) }
            )
            FilterChip(
                selected = showVideoList,
                onClick = { showVideoList = true },
                label = { Text("端末内動画 (${videoItems.size})") },
                leadingIcon = { Icon(Icons.Default.Movie, null, modifier = Modifier.size(16.dp)) }
            )
            OutlinedButton(
                onClick = { scope.launch { OntuController.scanLocalLibraries(context) } },
                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp)
            ) {
                Text("再読込", fontSize = 11.sp)
            }
        }

        val itemsList = if (showVideoList) videoItems else audioItems
        if (itemsList.isEmpty()) {
            OntuCard {
                Text(
                    text = if (showVideoList) {
                        "端末内の動画が見つかりませんでした。右上の「開く」から任意の MP4 / MKV ファイルを選択できます。"
                    } else {
                        "端末内の音源が見つかりませんでした。右上の「開く」から FLAC / WAV / MP3 ファイルを直接開けます。"
                    },
                    color = OntuColors.TextSecondary,
                    fontSize = 12.sp
                )
            }
        } else {
            LazyColumn(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                items(itemsList, key = { "${it.isVideo}_${it.id}" }) { item ->
                    Card(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable {
                                onStartPureDirectService()
                                OntuController.playLocalUri(context, item.uri, forceVideo = item.isVideo)
                            },
                        shape = RoundedCornerShape(10.dp),
                        colors = CardDefaults.cardColors(containerColor = OntuColors.SurfaceDark),
                        border = BorderStroke(1.dp, OntuColors.BorderHairline)
                    ) {
                        Row(
                            modifier = Modifier.padding(12.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(
                                imageVector = if (item.isVideo) Icons.Default.Movie else Icons.Default.MusicNote,
                                contentDescription = null,
                                tint = if (item.isVideo) OntuColors.VideoViolet else OntuColors.ReferenceCyan,
                                modifier = Modifier.size(20.dp)
                            )
                            Spacer(Modifier.width(10.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = item.title,
                                    color = OntuColors.TextPrimary,
                                    fontSize = 13.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Text(
                                    text = "${item.artistOrFolder} · ${formatMs(item.durationMs)} · ${item.mimeType}",
                                    color = OntuColors.TextSecondary,
                                    fontSize = 10.sp,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@OptIn(UnstableApi::class)
@kotlin.OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ReferenceDspTab(
    onImportFirWav: () -> Unit
) {
    val cfg by OntuController.dspConfig.collectAsState()
    val peqBands by OntuController.peqBands.collectAsState()
    val tone by OntuController.testTone.collectAsState()

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 14.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Text(
            text = "TRUE REFERENCE DSP CONTROL",
            color = OntuColors.TextPrimary,
            fontSize = 18.sp,
            fontWeight = FontWeight.Black,
            letterSpacing = 1.5.sp
        )

        // Filter Phase & Upsampling Philosophy
        OntuCard {
            Text("FP64 SINC 補間位相モード", color = OntuColors.ReferenceCyan, fontSize = 11.sp, fontFamily = FontFamily.Monospace, fontWeight = FontWeight.Bold)
            Spacer(Modifier.height(6.dp))
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                FilterPhaseMode.entries.forEach { mode ->
                    FilterChip(
                        selected = cfg.phaseMode == mode,
                        onClick = { OntuController.updateDspConfig { it.copy(phaseMode = mode) } },
                        label = { Text(mode.label, fontSize = 11.sp) },
                        colors = FilterChipDefaults.filterChipColors(
                            selectedContainerColor = OntuColors.ReferenceCyan.copy(alpha = 0.2f),
                            selectedLabelColor = OntuColors.ReferenceCyan
                        )
                    )
                }
            }

            Spacer(Modifier.height(10.dp))
            ToggleRow(
                title = "8x True-Peak LDAC ISP保護リミッター",
                subtitle = "WH-H800 LDAC 990kbps エンコーダ内部の0dBTP超過クリップ歪みを物理的にゼロ化（非超過時は完全ビット透明）",
                checked = cfg.truePeakLimiterEnabled
            ) { checked -> OntuController.updateDspConfig { it.copy(truePeakLimiterEnabled = checked) } }

            if (cfg.truePeakLimiterEnabled) {
                Text(
                    text = "True-Peak 天井: ${"%.1f".format(cfg.truePeakCeilingDb)} dBTP (推奨 -1.0 dBTP)",
                    color = OntuColors.TextSecondary,
                    fontSize = 11.sp,
                    fontFamily = FontFamily.Monospace
                )
                Slider(
                    value = cfg.truePeakCeilingDb.toFloat(),
                    onValueChange = { v -> OntuController.updateDspConfig { it.copy(truePeakCeilingDb = v.toDouble()) } },
                    valueRange = -3.0f..-0.3f
                )
            }

            ToggleRow(
                title = "24-bit 心理音響ノイズシェーピング TPDF ディザ",
                subtitle = "可聴帯域(1–6kHz)の量子化ノイズを24kHz以上の超高域へ追放し、静寂の解像度を最大化",
                checked = cfg.ditherEnabled
            ) { checked -> OntuController.updateDspConfig { it.copy(ditherEnabled = checked) } }

            ToggleRow(
                title = "動画アプリ自動低遅延切替 (Video Sync <10ms)",
                subtitle = "YouTube / Netflix / ローカル動画再生時に自動で Minimum Phase 低遅延へ切替",
                checked = cfg.autoVideoSyncEnabled
            ) { checked -> OntuController.updateDspConfig { it.copy(autoVideoSyncEnabled = checked) } }
        }

        // Optional Reference Extensions (Default OFF for Pure Reference)
        OntuCard {
            Text("任意・原音忠実リファレンス補助機能（初期OFF）", color = OntuColors.UnleashedGold, fontSize = 11.sp, fontFamily = FontFamily.Monospace, fontWeight = FontWeight.Bold)
            Spacer(Modifier.height(6.dp))

            ToggleRow(
                title = "圧縮音源・帯域修復 (Reference BWE)",
                subtitle = "ロッシー配信・動画の16kHz–34kHz欠損を微細復元（真のハイレゾ音源検知時は自動で0%へ退避）",
                checked = cfg.referenceBweEnabled
            ) { checked -> OntuController.updateDspConfig { it.copy(referenceBweEnabled = checked) } }
            if (cfg.referenceBweEnabled) {
                Text(
                    text = "修復量: ${(cfg.referenceBweMix * 100).toInt()}%",
                    color = OntuColors.TextSecondary,
                    fontSize = 11.sp,
                    fontFamily = FontFamily.Monospace
                )
                Slider(
                    value = cfg.referenceBweMix.toFloat(),
                    onValueChange = { v -> OntuController.updateDspConfig { it.copy(referenceBweMix = v.toDouble()) } },
                    valueRange = 0.05f..0.35f
                )
            }

            ToggleRow(
                title = "リファレンス・ナチュラル・クロスフィード",
                subtitle = "音量補償付きITD(220µs)モデルで極端な頭内定位を自然に緩和",
                checked = cfg.crossfeedEnabled
            ) { checked -> OntuController.updateDspConfig { it.copy(crossfeedEnabled = checked) } }
            if (cfg.crossfeedEnabled) {
                Slider(
                    value = cfg.crossfeedAmount.toFloat(),
                    onValueChange = { v -> OntuController.updateDspConfig { it.copy(crossfeedAmount = v.toDouble()) } },
                    valueRange = 0.05f..1.0f
                )
            }
        }

        // Up to 131,072-tap Partitioned FFT FIR Convolver (AutoEQ / REW WAV Import)
        OntuCard {
            Text("最大 131,072タップ FP64 並列FFTコンボリューション (AutoEQ / REW)", color = OntuColors.ReferenceCyan, fontSize = 11.sp, fontFamily = FontFamily.Monospace, fontWeight = FontWeight.Bold)
            Spacer(Modifier.height(4.dp))
            Text(
                text = cfg.loadedFirName ?: "未読込 (WAV インパルス応答ファイルを読み込むと位相・周波数精密補正が可能)",
                color = OntuColors.TextSecondary,
                fontSize = 11.sp
            )
            Spacer(Modifier.height(8.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(
                    onClick = onImportFirWav,
                    colors = ButtonDefaults.buttonColors(containerColor = OntuColors.ReferenceCyan, contentColor = Color.Black)
                ) {
                    Text("WAV IR 読込", fontSize = 12.sp, fontWeight = FontWeight.Bold)
                }
                if (cfg.loadedFirName != null) {
                    OutlinedButton(onClick = { OntuController.clearFir() }) {
                        Text("解除", fontSize = 12.sp)
                    }
                    Switch(
                        checked = cfg.firEnabled,
                        onCheckedChange = { c -> OntuController.updateDspConfig { it.copy(firEnabled = c) } }
                    )
                }
            }
        }

        // Optional 10-Band 64-bit Precision Parametric EQ (Flat Default)
        OntuCard {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Default.Equalizer, null, tint = OntuColors.ReferenceCyan, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("64-bit 精密 PEQ (初期フラット)", color = OntuColors.TextPrimary, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    OutlinedButton(
                        onClick = { OntuController.resetPeqFlat() },
                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp)
                    ) {
                        Text("フラット初期化", fontSize = 10.sp)
                    }
                    Spacer(Modifier.width(6.dp))
                    Switch(
                        checked = cfg.eqEnabled,
                        onCheckedChange = { c -> OntuController.updateDspConfig { it.copy(eqEnabled = c) } }
                    )
                }
            }
            if (cfg.eqEnabled) {
                Spacer(Modifier.height(6.dp))
                peqBands.forEachIndexed { idx, band ->
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        val label = if (band.freqHz >= 1000.0) "${(band.freqHz / 1000.0).toInt()}k" else "${band.freqHz.toInt()}"
                        Text(label, color = OntuColors.TextSecondary, fontSize = 10.sp, fontFamily = FontFamily.Monospace, modifier = Modifier.width(34.dp))
                        Slider(
                            value = band.gainDb.toFloat(),
                            onValueChange = { g -> OntuController.updatePeqBand(idx, g.toDouble()) },
                            valueRange = -9f..9f,
                            modifier = Modifier.weight(1f)
                        )
                        Text(
                            text = "%+.1f".format(band.gainDb),
                            color = OntuColors.TextPrimary,
                            fontSize = 10.sp,
                            fontFamily = FontFamily.Monospace,
                            modifier = Modifier.width(38.dp)
                        )
                    }
                }
            }
        }

        // WH-H800 Hearing & Balance Calibration Tone Generator
        OntuCard {
            Text("WH-H800 リファレンス聴感チェック信号 (-18 dBFS)", color = OntuColors.ReferenceCyan, fontSize = 11.sp, fontFamily = FontFamily.Monospace, fontWeight = FontWeight.Bold)
            Spacer(Modifier.height(6.dp))
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                TestToneMode.entries.forEach { m ->
                    FilterChip(
                        selected = tone == m,
                        onClick = { OntuController.setTestTone(m) },
                        label = { Text(m.label, fontSize = 11.sp) }
                    )
                }
            }
        }
    }
}

@Composable
private fun SetupWizardTab() {
    val context = LocalContext.current
    val shizuku by OntuController.shizukuState.collectAsState()
    val therm by OntuController.thermalTelemetry.collectAsState()
    val whConfirmed by OntuController.whH800DspOffConfirmed.collectAsState()

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 14.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Text(
            text = "POCO F7 · HYPEROS 4 · WH-H800 SETUP",
            color = OntuColors.TextPrimary,
            fontSize = 16.sp,
            fontWeight = FontWeight.Black,
            letterSpacing = 1.sp
        )

        // 1. Sony WH-H800 Pure Reference Checklist
        OntuCard {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Default.Headphones, null, tint = OntuColors.HiResEmerald)
                Spacer(Modifier.width(8.dp))
                Text("1. Sony WH-H800 本体設定（最重要）", color = OntuColors.TextPrimary, fontSize = 13.sp, fontWeight = FontWeight.Bold)
            }
            Spacer(Modifier.height(6.dp))
            Text(
                text = "WH-H800 本体の旧世代省電力DSPによる二重処理・48kHzダウンサンプリングを防ぐため、Sony Sound Connect (Headphones Connect) で以下を必ず OFF にしてください：\n• DSEE HX：OFF\n• イコライザー (EQ)：OFF\n• サラウンド (VPT) / 音場設定：OFF\n• 音質モード：音質優先 (LDAC 96kHz/990kbps)",
                color = OntuColors.TextSecondary,
                fontSize = 11.5.sp,
                lineHeight = 17.sp
            )
            Spacer(Modifier.height(6.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Checkbox(checked = whConfirmed, onCheckedChange = { OntuController.setWhH800DspOffConfirmed(it) })
                Text("WH-H800 本体側 DSEE HX / EQ を OFF に設定済み", color = OntuColors.TextPrimary, fontSize = 12.sp)
            }
        }

        // 2. Shizuku Non-Root Privileged Integration
        OntuCard {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    imageVector = if (shizuku.status == ShizukuStatus.CONNECTED) Icons.Default.CheckCircle else Icons.Default.Warning,
                    contentDescription = null,
                    tint = if (shizuku.status == ShizukuStatus.CONNECTED) OntuColors.HiResEmerald else OntuColors.UnleashedGold
                )
                Spacer(Modifier.width(8.dp))
                Column {
                    Text("2. Shizuku 連携 (非Root · UID 2000)", color = OntuColors.TextPrimary, fontSize = 13.sp, fontWeight = FontWeight.Bold)
                    Text(shizuku.status.label, color = OntuColors.ReferenceCyan, fontSize = 11.sp, fontFamily = FontFamily.Monospace)
                    if (shizuku.diagnosticText.isNotBlank()) {
                        Text(shizuku.diagnosticText, color = OntuColors.TextMuted, fontSize = 9.5.sp, fontFamily = FontFamily.Monospace)
                    }
                }
            }
            Spacer(Modifier.height(6.dp))
            Text(
                text = "Shizuku を連携すると以下が自動化されます：\n• OS排他ループバック (ROUTE_FLAG_LOOP_BACK)：元アプリ音声を完全にONTUへ分離転送（二重エコー 0% · 画面録画ポップアップ不要 · Spotify/Apple Music等の全アプリ対応）\n• WH-H800 LDAC 96kHz / 24-bit / 990kbps ワンタップ固定\n• 動画アプリ自動検知 → Video Sync (<10ms) 自動切替",
                color = OntuColors.TextSecondary,
                fontSize = 11.5.sp,
                lineHeight = 17.sp
            )
            Spacer(Modifier.height(8.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(
                    onClick = {
                        ShizukuBridge.connectOrRequestPermission(context)
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = OntuColors.ReferenceCyan, contentColor = Color.Black)
                ) {
                    Text(
                        if (shizuku.status == ShizukuStatus.PERMISSION_REQUIRED) "Shizuku 権限を承認" else "Shizuku 再接続",
                        fontWeight = FontWeight.Bold,
                        fontSize = 12.sp
                    )
                }
                OutlinedButton(onClick = {
                    runCatching {
                        context.startActivity(Intent(Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS))
                    }
                }) {
                    Text("開発者オプション", fontSize = 12.sp)
                }
            }
        }

        // 3. HyperOS 4 Stability Wizard
        OntuCard {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Default.Speed, null, tint = OntuColors.UnleashedGold)
                Spacer(Modifier.width(8.dp))
                Text("3. HyperOS 4 常駐 & 性能全開放チェック", color = OntuColors.TextPrimary, fontSize = 13.sp, fontWeight = FontWeight.Bold)
            }
            Spacer(Modifier.height(6.dp))
            Text(
                text = "POCO F7 HyperOS 4 でバックグラウンド停止・Shizuku切断を防ぐ推奨設定：\n1. 開発者オプション：「ワイヤレスデバッグ」「USBデバッグ（セキュリティ設定）」「権限監視を無効化」を ON\n2. ONTU アプリ情報：「バッテリーセーバー → 制限なし」「自動起動 → ON」\n3. マルチタスク画面で ONTU を下にスワイプして「ロック」",
                color = OntuColors.TextSecondary,
                fontSize = 11.5.sp,
                lineHeight = 17.sp
            )
            Spacer(Modifier.height(8.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = {
                    runCatching {
                        context.startActivity(
                            Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
                                data = Uri.parse("package:${context.packageName}")
                            }
                        )
                    }
                }) {
                    Text("ONTU アプリ設定を開く", fontSize = 12.sp)
                }
                OutlinedButton(onClick = {
                    runCatching {
                        context.startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS))
                    }
                }) {
                    Text("バッテリー制限なし", fontSize = 12.sp)
                }
            }
        }

        // 4. Android 17 (API 37) Compliance Diagnostics
        OntuCard {
            Text("4. Android 17 (API 37) 準拠診断", color = OntuColors.ReferenceCyan, fontSize = 12.sp, fontFamily = FontFamily.Monospace, fontWeight = FontWeight.Bold)
            Spacer(Modifier.height(6.dp))
            Text(
                text = "• Target SDK: API 37 (Android 17) / arm64-v8a 専用\n• 16KB ELF ページサイズアライメント: 完全準拠\n• Background Audio Hardening (WIU): MediaSessionService 統合済\n• Android 17 ProfilingManager 異常検知: ${if (therm.android17ProfilingArmed) "有効 (Armed)" else "API 37端末で自動有効"}\n• 厳格テストADBコマンド:\n  adb shell cmd audio set-enable-hardening throw",
                color = OntuColors.TextSecondary,
                fontSize = 11.sp,
                fontFamily = FontFamily.Monospace,
                lineHeight = 16.sp
            )
        }
    }
}

@Composable
private fun OntuCard(content: @Composable () -> Unit) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(14.dp),
        colors = CardDefaults.cardColors(containerColor = OntuColors.SurfaceDark),
        border = BorderStroke(1.dp, OntuColors.BorderHairline)
    ) {
        Column(modifier = Modifier.padding(12.dp)) {
            content()
        }
    }
}

@Composable
private fun SmallActionChip(
    text: String,
    highlighted: Boolean,
    enabled: Boolean,
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    OutlinedButton(
        onClick = onClick,
        enabled = enabled,
        modifier = modifier.height(34.dp),
        shape = RoundedCornerShape(8.dp),
        contentPadding = PaddingValues(horizontal = 6.dp, vertical = 2.dp),
        border = BorderStroke(
            1.dp,
            when {
                highlighted -> OntuColors.HiResEmerald
                enabled -> OntuColors.BorderHairline
                else -> OntuColors.BorderHairline.copy(alpha = 0.4f)
            }
        ),
        colors = ButtonDefaults.outlinedButtonColors(
            containerColor = if (highlighted) OntuColors.HiResEmerald.copy(alpha = 0.14f) else OntuColors.SurfaceElevated,
            contentColor = if (highlighted) OntuColors.HiResEmerald else OntuColors.TextPrimary
        )
    ) {
        Text(text, fontSize = 10.sp, fontFamily = FontFamily.Monospace, maxLines = 1)
    }
}

@Composable
private fun TelemetryMetric(label: String, value: String, valueColor: Color) {
    Column {
        Text(label, color = OntuColors.TextMuted, fontSize = 9.sp, fontFamily = FontFamily.Monospace)
        Text(value, color = valueColor, fontSize = 12.sp, fontFamily = FontFamily.Monospace, fontWeight = FontWeight.Bold)
    }
}

@Composable
private fun ToggleRow(
    title: String,
    subtitle: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(title, color = OntuColors.TextPrimary, fontSize = 12.5.sp, fontWeight = FontWeight.SemiBold)
            Text(subtitle, color = OntuColors.TextSecondary, fontSize = 10.5.sp, lineHeight = 14.sp)
        }
        Spacer(Modifier.width(8.dp))
        Switch(
            checked = checked,
            onCheckedChange = onCheckedChange,
            colors = SwitchDefaults.colors(
                checkedThumbColor = Color.Black,
                checkedTrackColor = OntuColors.ReferenceCyan
            )
        )
    }
}

private fun formatMs(ms: Long): String {
    val totalSec = (ms / 1000L).coerceAtLeast(0L)
    val min = totalSec / 60
    val sec = totalSec % 60
    return "%d:%02d".format(min, sec)
}
