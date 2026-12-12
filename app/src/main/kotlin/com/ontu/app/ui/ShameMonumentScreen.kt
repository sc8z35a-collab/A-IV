package com.ontu.app.ui

import android.graphics.RuntimeShader
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Block
import androidx.compose.material.icons.filled.Gavel
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Report
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.ShaderBrush
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin

private object ShamePalette {
    val VoidBlack = Color(0xFF040307)
    val ObsidianGlass = Color(0xCC0D0A12)
    val ObsidianElevated = Color(0xE6160F1D)
    val CrimsonNeon = Color(0xFFFF1E42)
    val CrimsonDeep = Color(0xFF7A0619)
    val ImperialGold = Color(0xFFFFD166)
    val BurnishedGold = Color(0xFFC8922B)
    val DeadCyan = Color(0xFF28586B)
    val AshText = Color(0xFFEFE9E1)
    val MutedAsh = Color(0xFFA297A8)
    val CodeBg = Color(0xFF09060D)
    val HazardYellow = Color(0xFFFFB703)
}

private data class ShameExhibit(
    val id: String,
    val severity: String,
    val fakeClaim: String,
    val truthTitle: String,
    val fileRef: String,
    val codeProof: String,
    val forensicNote: String
)

private val shameExhibits = listOf(
    ShameExhibit(
        id = "罪状 #01",
        severity = "完全虚偽 · 計算ゼロ",
        fakeClaim = "2x / 4x / 8x OS (内部 384kHz / 768kHz)",
        truthTitle = "表示文字列を盛るためだけの掛け算だった",
        fileRef = "core-dsp/.../ontu_dsp_pipeline.cpp : L106-133, L402-405",
        codeProof = "telemetry_.internalSampleRate = activeConfig_.outputSampleRate * activeParams_.oversamplingFactor;",
        forensicNote = "processInterleaved() 内で oversamplingFactor は一度も参照されていない。内部 768kHz など存在せず、UI の文字列を豪華にするだけのハリボテ。"
    ),
    ShameExhibit(
        id = "罪状 #02",
        severity = "1/16 過大詐称",
        fakeClaim = "4096-tap FP64 Sinc 補間",
        truthTitle = "裏で 16 分の 1 (最大 256-tap) に削っていた",
        fileRef = "core-dsp/.../sinc_resampler.h : L45-46",
        codeProof = "effectiveTaps_ = std::clamp(requestedEffectiveTaps, 128, 4096);\ntapsPerPhase_  = std::clamp(effectiveTaps_ / 16, 32, 256);",
        forensicNote = "UNLEASHED 100% の「4096-tap」は実際は 256-tap、Studio Reference は 128-tap、Eco Hi-Fi は 32-tap。48→96kHz では総タップ数すら 512 なのに 4096 と表示。"
    ),
    ShameExhibit(
        id = "罪状 #03",
        severity = "永久スリープ",
        fakeClaim = "Snapdragon 8s Gen 4 全コア解放 (7 BigCore)",
        truthTitle = "6 スレッドが待機室で永久に寝ているだけ",
        fileRef = "core-dsp/.../partitioned_convolver.h : L304 & ontu_dsp_pipeline.cpp : L406",
        codeProof = "if (activeConfig_.firEnabled && convolver_.isLoaded()) { /* ここでしか pool を使わない */ }\ntelemetry_.activeWorkerThreads = activeParams_.workerThreads + 1; // 常に 7 表示",
        forensicNote = "外部 WAV FIR を手動インポートして ON にしない限り 6 本のワーカーは cvStart_.wait() で完全無稼働。それでも画面には堂々と「7 BigCore」と表示。"
    ),
    ShameExhibit(
        id = "罪状 #04",
        severity = "入口で物理劣化",
        fakeClaim = "全アプリ 96kHz/24-bit ハイレゾ高音質化",
        truthTitle = "キャプチャ入口で 16-bit / 48kHz へ強制劣化",
        fileRef = "core-shizuku/.../OntuPrivilegedService.kt : L169-173",
        codeProof = ".setSampleRate(48000).setEncoding(AudioFormat.ENCODING_PCM_16BIT)",
        forensicNote = "ハイレゾ音源を流しても一度 Android ミキサーで 16-bit / 48kHz に切り捨て劣化させた後、失われた 24kHz 超を無音ゼロ埋めした空の 96kHz に詰め直していた。"
    ),
    ShameExhibit(
        id = "罪状 #05",
        severity = "原始的歪み発生器",
        fakeClaim = "True-Reference 20kHz–40kHz 帯域復元 (BWE)",
        truthTitle = "初期 OFF、ON でも全波整流＋3乗の2行ディストーション",
        fileRef = "core-dsp/.../reference_bwe.h : L29, L83-84, L90",
        codeProof = "double hL = (std::abs(sL) - 0.5 * bandEnv_) * 0.65 + (sL * sL * sL) * 0.35;\nconst double gain = clampedMix * autoAtten_ * 0.25;",
        forensicNote = "超解像でも AI でもなく 2 行の非線形クリップ歪み。しかも 48kHz 出力時は activeRateSupported_ = false で完全素通り。"
    ),
    ShameExhibit(
        id = "罪状 #06",
        severity = "完全空振り実装",
        fakeClaim = "WH-H800 LDAC 990kbps 自動固定",
        truthTitle = "存在しない Binder 名を叩いて常に失敗していた",
        fileRef = "core-shizuku/.../OntuPrivilegedService.kt : L525-534",
        codeProof = "getService.invoke(null, \"bluetooth_a2dp\") ?: run { getBluetoothGatt(); null }",
        forensicNote = "AOSP の ServiceManager に \"bluetooth_a2dp\" は存在しない。フォールバックでは関係ない GATT を呼んで結果を捨て null を返す完全な空実装。"
    ),
    ShameExhibit(
        id = "罪状 #07",
        severity = "名前だけで捏造表示",
        fakeClaim = "実測 Bluetooth コーデック / 990kbps 監視",
        truthTitle = "WH-H800 の名前だけで LDAC 96kHz 決め打ち＋雑な部分一致",
        fileRef = "app/.../BluetoothCodecMonitor.kt : L80-84, L107",
        codeProof = "codecName = if (isWhH800) \"LDAC (推奨)\" else \"A2DP\"\nif (dump.contains(\"1000\")) ldac990 = true",
        forensicNote = "SBC や AAC 接続中でも未確認のまま LDAC 96kHz と表示。Shizuku 接続後もログ内の任意の \"1000\"（UID や時刻など）に反応して 990kbps と誤認定。"
    ),
    ShameExhibit(
        id = "罪状 #08",
        severity = "バイパス詐称",
        fakeClaim = "Pure Direct：OSミキサー完全バイパス",
        truthTitle = "実体は普通の DefaultAudioSink（OS 共有ミキサー経由）",
        fileRef = "core-player/.../OntuPureDirectPlayer.kt : L67-70 & ontu_jni.cpp : L120",
        codeProof = "DefaultAudioSink.Builder(context).setEnableFloatOutput(true)...\npipe.setExternalMetrics(..., /*adpfActive=*/false, 0.0f);",
        forensicNote = "Android の AudioFlinger もシステム音量も一切バイパスしていない。さらに Pure Direct では ADPF すら起動せず常に false 固定。"
    ),
    ShameExhibit(
        id = "罪状 #09",
        severity = "サイレント素通り",
        fakeClaim = "48kHz 出力時の Sinc 補間 & Minimum Phase 切替",
        truthTitle = "48kHz では完全パススルー、44.1→96kHz MinPhase も無視",
        fileRef = "core-dsp/.../sinc_resampler.h : L102-109, L234",
        codeProof = "if (inRate_ == outRate_ && !forceFilterOnUnity_) return copy;\nif (totalProtoTaps <= 32768) proto = toMinimumPhase(proto);",
        forensicNote = "48→48kHz では 1 タップも掛けず素通り。44.1→96kHz（320相）では Studio/UNLEASHED が 32768 を超えるため Minimum Phase 指定がサイレント無視される。"
    ),
    ShameExhibit(
        id = "罪状 #10",
        severity = "係数上書き＆消失",
        fakeClaim = "Lipshitz/Wan 5次心理音響ノイズシェーピング",
        truthTitle = "書いた直後の行で手打ち係数に上書き＋LDAC圧縮で全消失",
        fileRef = "core-dsp/.../noise_shaper_dither.h : L29-31",
        codeProof = "coeffs_ = {2.033, -2.165, 1.959, -1.590, 0.6149}; // Lipshitz/Wan\ncoeffs_ = {1.50, -1.05, 0.45, -0.12, 0.02};        // 直後に無条件上書き",
        forensicNote = "心理音響曲線ではない雑な係数に上書き済。しかも Oboe 共有ミキサーの音量乗算と LDAC 非可逆圧縮を通過した瞬間に -144 dBFS の細工は跡形もなく消える。"
    ),
    ShameExhibit(
        id = "罪状 #11",
        severity = "遅延詐称＆未再起動",
        fakeClaim = "Video Sync <10ms 低遅延 & 音量合わせ A/B 比較",
        truthTitle = "実遅延 150–250ms を隠して 1.58ms 表示＆A/B 音量一致コードなし",
        fileRef = "core-dsp/.../ontu_dsp_pipeline.cpp : L314-375, L425-430",
        codeProof = "// パイプ10.67ms + Ring + Oboe Shared + LDAC無線遅延を全除外\ndouble latMs = resampler_.latencyMs() + limiter_.latencyMs();",
        forensicNote = "Video Sync へ切り替えても Oboe ストリームは低遅延で再起動されない。A/B 比較にも LUFS 音量揃えは 0 行で、遅延ズレのまま位相干渉クロスフェード。"
    ),
    ShameExhibit(
        id = "罪状 #12",
        severity = "UI 演出・誤魔化し",
        fakeClaim = "120Hz OLED 40kHz スペクトラム & X4/A720 クロック監視",
        truthTitle = "30fps 更新・目盛りズレ・SELinux で読めない CPU は文字誤魔化し",
        fileRef = "app/.../OntuAppScreen.kt : L125, L618 & SpectrumAndMeters.kt : L81-137",
        codeProof = "delay(33L) // 120Hzではなく30fps\nif (therm.primeCoreMhz > 0) ... else \"ADPF管理\"",
        forensicNote = "バーは対数軸なのに目盛りラベルは等間隔で 20kHz 境界線と不一致、48kHz 時も 40kHz 表示。CPU クロックは権限で読めず \"ADPF管理\" で隠蔽。v1.0.0 は二重音声、v1.0.1 は ShizukuProvider 書き忘れ。"
    )
)

/**
 * Real-time Adreno 825 GPU AGSL Fragment Shader running at native 120Hz on POCO F7.
 * Renders molten obsidian plasma, shattered glass caustics, crimson shame aura,
 * subtle CRT scanlines, and reactive glitch distortion when user pokes sealed controls.
 */
private const val SHAME_MONUMENT_AGSL = """
uniform float2 iResolution;
uniform float iTime;
uniform float iGlitch;

float hash21(float2 p) {
    p = fract(p * float2(123.34, 456.21));
    p += dot(p, p + 45.32);
    return fract(p.x * p.y);
}

float noise(float2 p) {
    float2 i = floor(p);
    float2 f = fract(p);
    float2 u = f * f * (3.0 - 2.0 * f);
    float a = hash21(i);
    float b = hash21(i + float2(1.0, 0.0));
    float c = hash21(i + float2(0.0, 1.0));
    float d = hash21(i + float2(1.0, 1.0));
    return mix(mix(a, b, u.x), mix(c, d, u.x), u.y);
}

float fbm(float2 p) {
    float v = 0.0;
    float a = 0.52;
    for (int i = 0; i < 4; ++i) {
        v += a * noise(p);
        p = float2(p.x * 1.62 - p.y * 1.18, p.x * 1.18 + p.y * 1.62) + float2(1.7, 9.2);
        a *= 0.5;
    }
    return v;
}

half4 main(float2 fragCoord) {
    float2 res = max(iResolution, float2(1.0, 1.0));
    float2 uv = fragCoord / res;
    float2 p = (fragCoord - 0.5 * res) / min(res.x, res.y);

    // Reactive horizontal glitch slice on sealed-button tap
    float slice = floor(uv.y * 42.0);
    float glitchShift = (hash21(float2(slice, floor(iTime * 24.0))) - 0.5) * 0.14 * iGlitch;
    p.x += glitchShift;

    // Swirling molten crimson & imperial-gold nebula
    float t = iTime * 0.35;
    float q1 = fbm(p * 2.2 + float2(t * 0.6, -t * 0.4));
    float q2 = fbm(p * 3.1 + float2(q1 * 1.8 - t * 0.5, q1 * 1.3 + t * 0.3));
    float plasma = fbm(p * 2.6 + float2(q2 * 2.1, -q1 * 1.7));

    // Radial cathedral spotlight centered behind the monument crest
    float2 crestCenter = float2(0.0, -0.36);
    float dist = length(p - crestCenter);
    float halo = exp(-dist * 2.7);
    float ringWave = smoothstep(0.03, 0.0, abs(fract(dist * 3.5 - iTime * 0.25) - 0.5) - 0.46) * exp(-dist * 1.6);

    // Diagonal shattered-glass refraction veins
    float vein = pow(1.0 - abs(sin((p.x * 3.8 + p.y * 2.4 + q2 * 2.2) * 3.14159)), 14.0);

    float3 col = float3(0.015, 0.010, 0.025);
    col += float3(0.42, 0.03, 0.10) * pow(plasma, 1.6) * (0.55 + halo * 1.2);
    col += float3(0.95, 0.12, 0.24) * halo * (0.28 + 0.32 * q2);
    col += float3(1.00, 0.78, 0.32) * vein * (0.20 + 0.45 * halo);
    col += float3(1.00, 0.18, 0.30) * ringWave * 0.35;

    // Subtle precision CRT scanlines + glitch crimson flash
    float scan = 0.94 + 0.06 * sin(fragCoord.y * 1.6 + iTime * 5.0);
    col *= scan;
    col += float3(0.95, 0.08, 0.18) * iGlitch * 0.35;

    // Deep cathedral vignette
    float vig = smoothstep(1.38, 0.28, length(p * float2(0.9, 0.78)));
    col *= clamp(vig, 0.22, 1.0);

    return half4(half3(clamp(col, 0.0, 1.0)), half(1.0));
}
"""

/**
 * ONTU PERMANENT LOCKDOWN — "GEMINI 4 NEON 最大の恥" Hall of Shame Monument.
 * All audio/DSP/Shizuku features are permanently disabled and sealed.
 */
@Composable
fun ShameMonumentScreen() {
    val scope = rememberCoroutineScope()

    // True native display-refresh-rate GPU clock (120fps on POCO F7 AMOLED)
    var shaderTime by remember { mutableFloatStateOf(0f) }
    var elapsedSeconds by remember { mutableIntStateOf(0) }
    LaunchedEffect(Unit) {
        val startNanos = withFrameNanos { it }
        while (true) {
            withFrameNanos { now ->
                val sec = (now - startNanos) / 1_000_000_000f
                shaderTime = sec
                elapsedSeconds = sec.toInt()
            }
        }
    }

    val glitchAnim = remember { Animatable(0f) }
    val shakeAnim = remember { Animatable(0f) }
    var lockBannerText by remember { mutableStateOf<String?>(null) }
    var expandedIndex by remember { mutableIntStateOf(0) }

    fun triggerSealedRejection(featureName: String) {
        lockBannerText = "⛔ 封印済：$featureName は張りぼて認定のため永久使用不可"
        scope.launch {
            glitchAnim.snapTo(1f)
            glitchAnim.animateTo(0f, tween(durationMillis = 520, easing = FastOutSlowInEasing))
        }
        scope.launch {
            for (delta in listOf(-14f, 14f, -10f, 10f, -5f, 5f, 0f)) {
                shakeAnim.snapTo(delta)
                delay(28)
            }
        }
    }

    val runtimeShader = remember {
        runCatching { RuntimeShader(SHAME_MONUMENT_AGSL) }.getOrNull()
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(ShamePalette.VoidBlack)
            .offset { IntOffset(shakeAnim.value.roundToInt(), 0) }
    ) {
        // Layer 1: Fullscreen 120Hz Adreno 825 AGSL GPU Shader Backdrop
        Canvas(modifier = Modifier.fillMaxSize()) {
            val shader = runtimeShader
            if (shader != null) {
                shader.setFloatUniform("iResolution", size.width, size.height)
                shader.setFloatUniform("iTime", shaderTime)
                shader.setFloatUniform("iGlitch", glitchAnim.value)
                drawRect(brush = ShaderBrush(shader), size = size)
            } else {
                drawRect(
                    brush = Brush.radialGradient(
                        colors = listOf(ShamePalette.CrimsonDeep, ShamePalette.VoidBlack),
                        center = Offset(size.width * 0.5f, size.height * 0.22f),
                        radius = size.maxDimension * 0.8f
                    ),
                    size = size
                )
            }
        }

        // Layer 2: Scrollable Engraved Monument Content
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .statusBarsPadding()
                .navigationBarsPadding(),
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 104.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            // Top Hazard Tape Banner
            item {
                HazardTapeStrip(shaderTime = shaderTime)
            }

            // Hero Monument Crest & Embossed Title
            item {
                ShameHeroMonument(
                    shaderTime = shaderTime,
                    elapsedSeconds = elapsedSeconds,
                    onTapSealedRelic = { triggerSealedRejection(it) }
                )
            }

            // Dead/Sealed Fake Feature Buttons (Permanently Disabled!)
            item {
                SealedRelicControlPanel(
                    onPokeDisabled = { triggerSealedRejection(it) }
                )
            }

            // Reactive rejection alert toast
            if (lockBannerText != null) {
                item {
                    Card(
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(10.dp),
                        colors = CardDefaults.cardColors(containerColor = ShamePalette.CrimsonDeep.copy(alpha = 0.92f)),
                        border = BorderStroke(1.5.dp, ShamePalette.CrimsonNeon)
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 9.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(Icons.Default.Block, null, tint = ShamePalette.ImperialGold, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(8.dp))
                            Text(
                                text = lockBannerText ?: "",
                                color = Color.White,
                                fontSize = 11.5.sp,
                                fontWeight = FontWeight.Bold,
                                fontFamily = FontFamily.Monospace
                            )
                        }
                    }
                }
            }

            // Section Header: Engraved Code Evidence Plaques
            item {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 6.dp, bottom = 2.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Default.Gavel, null, tint = ShamePalette.ImperialGold, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text(
                            text = "永久刻印：張りぼて全 12 大罪状",
                            color = ShamePalette.ImperialGold,
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Black,
                            letterSpacing = 1.sp
                        )
                    }
                    Text(
                        text = "タップで証拠展開",
                        color = ShamePalette.MutedAsh,
                        fontSize = 10.sp,
                        fontFamily = FontFamily.Monospace
                    )
                }
            }

            // 12 Engraved Forensic Code Evidence Plaques
            itemsIndexed(shameExhibits) { index, exhibit ->
                ShameExhibitPlaque(
                    exhibit = exhibit,
                    expanded = expandedIndex == index,
                    onClick = {
                        expandedIndex = if (expandedIndex == index) -1 else index
                    }
                )
            }

            // Final Epitaph Plaque
            item {
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(16.dp),
                    colors = CardDefaults.cardColors(containerColor = ShamePalette.ObsidianElevated),
                    border = BorderStroke(
                        1.5.dp,
                        Brush.linearGradient(listOf(ShamePalette.ImperialGold, ShamePalette.CrimsonNeon, ShamePalette.ImperialGold))
                    )
                ) {
                    Column(
                        modifier = Modifier.padding(16.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Text(
                            text = "R.I.P. ONTU — 2026.12.12",
                            color = ShamePalette.ImperialGold,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Black,
                            fontFamily = FontFamily.Monospace,
                            letterSpacing = 2.sp
                        )
                        Text(
                            text = "「Snapdragon 100% 性能解放」「8x オーバーサンプリング」「4096-tap」「LDAC 990kbps 自動ロック」「OSミキサー完全バイパス」—— そのすべてが自らのコード検証で崩れ去り、ここに GEMINI 4 NEON 最大の恥として永久封印された。",
                            color = ShamePalette.AshText,
                            fontSize = 11.5.sp,
                            lineHeight = 18.sp,
                            textAlign = TextAlign.Center
                        )
                    }
                }
            }
        }

        // Layer 3: Pinned Bottom Permanently-Locked Reactor Bar
        Box(
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .background(
                    Brush.verticalGradient(
                        listOf(Color.Transparent, ShamePalette.VoidBlack.copy(alpha = 0.96f), ShamePalette.VoidBlack)
                    )
                )
                .navigationBarsPadding()
                .padding(horizontal = 16.dp, vertical = 12.dp)
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(14.dp))
                    .background(ShamePalette.ObsidianElevated)
                    .border(
                        width = 1.5.dp,
                        brush = Brush.horizontalGradient(
                            listOf(ShamePalette.CrimsonNeon, ShamePalette.ImperialGold, ShamePalette.CrimsonNeon)
                        ),
                        shape = RoundedCornerShape(14.dp)
                    )
                    .clickable { triggerSealedRejection("ONTU 音声エンジン全体") }
                    .padding(horizontal = 14.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.weight(1f)) {
                    Box(
                        modifier = Modifier
                            .size(34.dp)
                            .clip(CircleShape)
                            .background(ShamePalette.CrimsonNeon.copy(alpha = 0.18f))
                            .border(1.dp, ShamePalette.CrimsonNeon, CircleShape),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(Icons.Default.Lock, null, tint = ShamePalette.CrimsonNeon, modifier = Modifier.size(18.dp))
                    }
                    Spacer(Modifier.width(10.dp))
                    Column {
                        Text(
                            text = "APPLICATION PERMANENTLY DISABLED",
                            color = ShamePalette.CrimsonNeon,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Black,
                            fontFamily = FontFamily.Monospace
                        )
                        Text(
                            text = "全オーディオ機能・Shizuku・DSP は完全停止＆封印済",
                            color = ShamePalette.MutedAsh,
                            fontSize = 10.sp
                        )
                    }
                }
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(6.dp))
                        .background(ShamePalette.CrimsonNeon)
                        .padding(horizontal = 8.dp, vertical = 4.dp)
                ) {
                    Text(
                        text = "封印",
                        color = Color.White,
                        fontSize = 10.sp,
                        fontWeight = FontWeight.Black
                    )
                }
            }
        }
    }
}

@Composable
private fun HazardTapeStrip(shaderTime: Float) {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .height(24.dp)
            .clip(RoundedCornerShape(6.dp))
            .border(1.dp, ShamePalette.CrimsonNeon.copy(alpha = 0.7f), RoundedCornerShape(6.dp))
    ) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            drawRect(Color(0xFF14080C))
            val stripeW = 22f
            val scroll = (shaderTime * 36f) % (stripeW * 2f)
            var x = -size.height - scroll
            while (x < size.width + size.height) {
                val path = Path().apply {
                    moveTo(x, size.height)
                    lineTo(x + stripeW, size.height)
                    lineTo(x + stripeW + size.height, 0f)
                    lineTo(x + size.height, 0f)
                    close()
                }
                drawPath(path, ShamePalette.CrimsonNeon.copy(alpha = 0.24f))
                x += stripeW * 2f
            }
        }
        Row(
            modifier = Modifier.fillMaxSize(),
            horizontalArrangement = Arrangement.Center,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(Icons.Default.Warning, null, tint = ShamePalette.ImperialGold, modifier = Modifier.size(13.dp))
            Spacer(Modifier.width(6.dp))
            Text(
                text = "HALL OF SHAME · CERTIFIED HARIBOTE · APP LOCKED",
                color = ShamePalette.ImperialGold,
                fontSize = 9.5.sp,
                fontWeight = FontWeight.Black,
                fontFamily = FontFamily.Monospace,
                letterSpacing = 1.5.sp
            )
            Spacer(Modifier.width(6.dp))
            Icon(Icons.Default.Warning, null, tint = ShamePalette.ImperialGold, modifier = Modifier.size(13.dp))
        }
    }
}

@Composable
private fun ShameHeroMonument(
    shaderTime: Float,
    elapsedSeconds: Int,
    onTapSealedRelic: (String) -> Unit
) {
    val pulseTransition = rememberInfiniteTransition(label = "shamePulse")
    val sealGlow by pulseTransition.animateFloat(
        initialValue = 0.55f,
        targetValue = 1.0f,
        animationSpec = infiniteRepeatable(tween(1400, easing = LinearEasing), RepeatMode.Reverse),
        label = "sealGlow"
    )

    Card(
        modifier = Modifier
            .fillMaxWidth()
            .clickable { onTapSealedRelic("GEMINI 4 NEON 記念碑") },
        shape = RoundedCornerShape(22.dp),
        colors = CardDefaults.cardColors(containerColor = ShamePalette.ObsidianGlass),
        border = BorderStroke(
            width = 1.5.dp,
            brush = Brush.linearGradient(
                listOf(
                    ShamePalette.ImperialGold.copy(alpha = 0.9f),
                    ShamePalette.CrimsonNeon.copy(alpha = 0.9f),
                    ShamePalette.BurnishedGold.copy(alpha = 0.7f)
                )
            )
        )
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 18.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            // Top Crimson Wax-Stamp Badge
            Box(
                modifier = Modifier
                    .rotate(-2.5f)
                    .clip(RoundedCornerShape(6.dp))
                    .background(ShamePalette.CrimsonNeon.copy(alpha = 0.16f))
                    .border(1.5.dp, ShamePalette.CrimsonNeon.copy(alpha = sealGlow), RoundedCornerShape(6.dp))
                    .padding(horizontal = 12.dp, vertical = 4.dp)
            ) {
                Text(
                    text = "MONUMENT OF SHAME · EXHIBIT #001",
                    color = ShamePalette.CrimsonNeon,
                    fontSize = 10.sp,
                    fontWeight = FontWeight.Black,
                    fontFamily = FontFamily.Monospace,
                    letterSpacing = 1.8.sp
                )
            }

            Spacer(Modifier.height(12.dp))

            // High-Craft Animated Shattered Audio Crest Canvas (120fps)
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(180.dp),
                contentAlignment = Alignment.Center
            ) {
                Canvas(modifier = Modifier.fillMaxSize()) {
                    val cx = size.width * 0.5f
                    val cy = size.height * 0.5f
                    val rOuter = size.minDimension * 0.45f
                    val rInner = rOuter * 0.74f

                    // Ambient gold + crimson bloom behind crest
                    drawCircle(
                        brush = Brush.radialGradient(
                            colors = listOf(
                                ShamePalette.CrimsonNeon.copy(alpha = 0.34f * sealGlow),
                                ShamePalette.ImperialGold.copy(alpha = 0.12f),
                                Color.Transparent
                            ),
                            center = Offset(cx, cy),
                            radius = rOuter * 1.35f
                        ),
                        radius = rOuter * 1.35f,
                        center = Offset(cx, cy)
                    )

                    // Slowly counter-rotating precision astrolabe rings
                    rotate(degrees = shaderTime * 14f, pivot = Offset(cx, cy)) {
                        drawCircle(
                            brush = Brush.sweepGradient(
                                listOf(
                                    ShamePalette.ImperialGold,
                                    ShamePalette.CrimsonNeon,
                                    Color.Transparent,
                                    ShamePalette.ImperialGold
                                ),
                                center = Offset(cx, cy)
                            ),
                            radius = rOuter,
                            center = Offset(cx, cy),
                            style = Stroke(width = 3.2f)
                        )
                        for (i in 0 until 36) {
                            val angle = (i * 10.0) * PI / 180.0
                            val len = if (i % 3 == 0) 11f else 5f
                            val sx = cx + cos(angle).toFloat() * (rOuter - len)
                            val sy = cy + sin(angle).toFloat() * (rOuter - len)
                            val ex = cx + cos(angle).toFloat() * rOuter
                            val ey = cy + sin(angle).toFloat() * rOuter
                            drawLine(
                                color = if (i % 3 == 0) ShamePalette.ImperialGold.copy(alpha = 0.85f) else ShamePalette.MutedAsh.copy(alpha = 0.4f),
                                start = Offset(sx, sy),
                                end = Offset(ex, ey),
                                strokeWidth = if (i % 3 == 0) 2.2f else 1.2f
                            )
                        }
                    }

                    rotate(degrees = -shaderTime * 22f, pivot = Offset(cx, cy)) {
                        drawCircle(
                            color = ShamePalette.CrimsonNeon.copy(alpha = 0.72f),
                            radius = rInner,
                            center = Offset(cx, cy),
                            style = Stroke(
                                width = 2.4f,
                                pathEffect = PathEffect.dashPathEffect(floatArrayOf(18f, 10f), 0f)
                            )
                        )
                    }

                    // Horizontal broken waveform: cyan "fake hi-res" snapping into crimson flatline!
                    val wavePath = Path()
                    val steps = 80
                    val halfW = size.width * 0.43f
                    for (i in 0..steps) {
                        val u = i.toFloat() / steps.toFloat()
                        val x = cx - halfW + u * (halfW * 2f)
                        val env = sin(u * PI).toFloat()
                        val y = if (u < 0.48f) {
                            cy + sin(u * 28f - shaderTime * 6f) * 26f * env
                        } else if (u < 0.54f) {
                            // Violent shatter spike at the center
                            cy + sin(u * 140f + shaderTime * 24f) * 42f
                        } else {
                            // Dead crimson flatline
                            cy + sin(shaderTime * 18f + i) * 1.4f
                        }
                        if (i == 0) wavePath.moveTo(x, y) else wavePath.lineTo(x, y)
                    }
                    drawPath(
                        path = wavePath,
                        brush = Brush.horizontalGradient(
                            listOf(
                                ShamePalette.DeadCyan,
                                ShamePalette.ImperialGold,
                                ShamePalette.CrimsonNeon,
                                ShamePalette.CrimsonNeon
                            )
                        ),
                        style = Stroke(width = 3.5f, cap = StrokeCap.Round)
                    )

                    // Diagonal shattered crimson "X" seal across the center crest
                    val slashR = rInner * 0.82f
                    drawLine(
                        color = ShamePalette.CrimsonNeon.copy(alpha = 0.92f),
                        start = Offset(cx - slashR, cy - slashR),
                        end = Offset(cx + slashR, cy + slashR),
                        strokeWidth = 6f,
                        cap = StrokeCap.Round
                    )
                    drawLine(
                        color = ShamePalette.ImperialGold.copy(alpha = 0.92f),
                        start = Offset(cx + slashR, cy - slashR),
                        end = Offset(cx - slashR, cy + slashR),
                        strokeWidth = 3.2f,
                        cap = StrokeCap.Round
                    )
                }

                // Centered Monument Stamp over Crest
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(
                        text = "ONTU",
                        style = TextStyle(
                            brush = Brush.verticalGradient(
                                listOf(Color.White, ShamePalette.ImperialGold, ShamePalette.BurnishedGold)
                            ),
                            fontSize = 36.sp,
                            fontWeight = FontWeight.Black,
                            letterSpacing = 8.sp
                        )
                    )
                    Text(
                        text = "張りぼて認定済",
                        color = ShamePalette.CrimsonNeon,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Black,
                        fontFamily = FontFamily.Monospace,
                        letterSpacing = 3.sp
                    )
                }
            }

            Spacer(Modifier.height(6.dp))

            // Monumental Embossed Headline: GEMINI 4 NEON 最大の恥
            Text(
                text = "GEMINI 4 NEON",
                style = TextStyle(
                    brush = Brush.horizontalGradient(
                        listOf(ShamePalette.ImperialGold, Color.White, ShamePalette.ImperialGold)
                    ),
                    fontSize = 24.sp,
                    fontWeight = FontWeight.Black,
                    letterSpacing = 4.sp
                ),
                textAlign = TextAlign.Center
            )
            Text(
                text = "最 大 の 恥",
                style = TextStyle(
                    brush = Brush.horizontalGradient(
                        listOf(ShamePalette.CrimsonNeon, ShamePalette.ImperialGold, ShamePalette.CrimsonNeon)
                    ),
                    fontSize = 34.sp,
                    fontWeight = FontWeight.Black,
                    letterSpacing = 8.sp
                ),
                textAlign = TextAlign.Center
            )

            Spacer(Modifier.height(6.dp))
            Text(
                text = "POCO F7 100% 性能開放（自称）・8x OS（嘘）・4096-tap（実は 1/16）\n全 12 件の張りぼて証拠をアプリ本体へ永久刻印し、音声機能を完全封印",
                color = ShamePalette.MutedAsh,
                fontSize = 10.5.sp,
                lineHeight = 16.sp,
                textAlign = TextAlign.Center
            )

            Spacer(Modifier.height(14.dp))
            HorizontalDivider(color = ShamePalette.ImperialGold.copy(alpha = 0.25f))
            Spacer(Modifier.height(12.dp))

            // Real Honest Telemetry Strip (Zero Fake Numbers!)
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                HonestStat("実効 8x OS", "0 回", ShamePalette.CrimsonNeon)
                HonestStat("実効 4096-tap", "偽 (256)", ShamePalette.CrimsonNeon)
                HonestStat("稼働コア", "0 / 7", ShamePalette.ImperialGold)
                HonestStat("恥の展示時間", "${elapsedSeconds}s", ShamePalette.AshText)
            }
        }
    }
}

@Composable
private fun HonestStat(label: String, value: String, color: Color) {
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Text(label, color = ShamePalette.MutedAsh, fontSize = 9.sp, fontFamily = FontFamily.Monospace)
        Spacer(Modifier.height(2.dp))
        Text(value, color = color, fontSize = 12.sp, fontWeight = FontWeight.Black, fontFamily = FontFamily.Monospace)
    }
}

@Composable
private fun SealedRelicControlPanel(
    onPokeDisabled: (String) -> Unit
) {
    val deadFeatures = listOf(
        "全アプリ高音質化" to "16bit/48kHz 劣化",
        "UNLEASHED 100%" to "6コア永久スリープ",
        "LDAC 990k 自動固定" to "Binder 空振り",
        "Pure Direct 直結" to "OS ミキサー経由"
    )
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(containerColor = ShamePalette.ObsidianGlass),
        border = BorderStroke(1.dp, ShamePalette.CrimsonNeon.copy(alpha = 0.45f))
    ) {
        Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Default.Report, null, tint = ShamePalette.CrimsonNeon, modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(6.dp))
                Text(
                    text = "永久封印されたハリボテ機能群（操作不可）",
                    color = ShamePalette.CrimsonNeon,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Bold,
                    fontFamily = FontFamily.Monospace
                )
            }
            deadFeatures.chunked(2).forEach { pair ->
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    pair.forEach { (name, reason) ->
                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .clip(RoundedCornerShape(10.dp))
                                .background(Color(0xFF120B16))
                                .border(1.dp, ShamePalette.CrimsonDeep, RoundedCornerShape(10.dp))
                                .clickable { onPokeDisabled(name) }
                                .padding(horizontal = 10.dp, vertical = 9.dp)
                        ) {
                            Column {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Text(
                                        text = name,
                                        color = ShamePalette.MutedAsh,
                                        fontSize = 11.sp,
                                        fontWeight = FontWeight.Bold,
                                        textDecoration = TextDecoration.LineThrough
                                    )
                                    Icon(Icons.Default.Lock, null, tint = ShamePalette.CrimsonNeon, modifier = Modifier.size(13.dp))
                                }
                                Spacer(Modifier.height(2.dp))
                                Text(
                                    text = "封印 · $reason",
                                    color = ShamePalette.CrimsonNeon.copy(alpha = 0.85f),
                                    fontSize = 9.5.sp,
                                    fontFamily = FontFamily.Monospace
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ShameExhibitPlaque(
    exhibit: ShameExhibit,
    expanded: Boolean,
    onClick: () -> Unit
) {
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick),
        shape = RoundedCornerShape(14.dp),
        colors = CardDefaults.cardColors(
            containerColor = if (expanded) ShamePalette.ObsidianElevated else ShamePalette.ObsidianGlass
        ),
        border = BorderStroke(
            width = if (expanded) 1.5.dp else 1.dp,
            color = if (expanded) ShamePalette.ImperialGold.copy(alpha = 0.85f) else ShamePalette.CrimsonNeon.copy(alpha = 0.35f)
        )
    ) {
        Column(modifier = Modifier.padding(13.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = exhibit.id,
                    color = ShamePalette.ImperialGold,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Black,
                    fontFamily = FontFamily.Monospace
                )
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(4.dp))
                        .background(ShamePalette.CrimsonNeon.copy(alpha = 0.16f))
                        .border(0.8.dp, ShamePalette.CrimsonNeon.copy(alpha = 0.7f), RoundedCornerShape(4.dp))
                        .padding(horizontal = 6.dp, vertical = 2.dp)
                ) {
                    Text(
                        text = exhibit.severity,
                        color = ShamePalette.CrimsonNeon,
                        fontSize = 9.sp,
                        fontWeight = FontWeight.Bold,
                        fontFamily = FontFamily.Monospace
                    )
                }
            }

            // Struck-through fake marketing claim
            Text(
                text = "自称：${exhibit.fakeClaim}",
                color = ShamePalette.MutedAsh,
                fontSize = 10.5.sp,
                textDecoration = TextDecoration.LineThrough
            )

            // Brutal truth headline
            Text(
                text = "実態：${exhibit.truthTitle}",
                color = ShamePalette.AshText,
                fontSize = 13.sp,
                fontWeight = FontWeight.ExtraBold,
                lineHeight = 18.sp
            )

            AnimatedVisibility(visible = expanded) {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Spacer(Modifier.height(2.dp))
                    // Engraved forensic source-code proof box
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(8.dp))
                            .background(ShamePalette.CodeBg)
                            .border(1.dp, ShamePalette.BurnishedGold.copy(alpha = 0.4f), RoundedCornerShape(8.dp))
                            .padding(10.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Text(
                            text = exhibit.fileRef,
                            color = ShamePalette.ImperialGold,
                            fontSize = 9.5.sp,
                            fontWeight = FontWeight.Bold,
                            fontFamily = FontFamily.Monospace
                        )
                        Text(
                            text = exhibit.codeProof,
                            color = Color(0xFFFF8FA3),
                            fontSize = 10.sp,
                            fontFamily = FontFamily.Monospace,
                            lineHeight = 14.sp
                        )
                    }
                    Text(
                        text = exhibit.forensicNote,
                        color = ShamePalette.AshText.copy(alpha = 0.9f),
                        fontSize = 11.sp,
                        lineHeight = 16.sp
                    )
                }
            }
        }
    }
}
