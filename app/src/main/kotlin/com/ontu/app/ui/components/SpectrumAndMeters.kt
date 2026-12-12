package com.ontu.app.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.ontu.app.ui.theme.OntuColors

/**
 * Real-time 64-band logarithmic FFT spectrum analyzer (20 Hz -> 20 kHz -> 40 kHz Hi-Res zone).
 * Highlights the 20kHz-40kHz ultrasonic band utilized by Sony WH-H800 over LDAC 96kHz/990kbps.
 */
@Composable
fun HiResSpectrumView(
    spectrumDb: FloatArray,
    outputSampleRate: Int,
    isBypassed: Boolean,
    modifier: Modifier = Modifier
) {
    Column(modifier = modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text(
                text = "REAL-TIME FP64 FFT SPECTRUM (20Hz – ${if (outputSampleRate >= 88200) "40kHz Hi-Res" else "20kHz"})",
                color = OntuColors.TextSecondary,
                fontSize = 10.sp,
                fontFamily = FontFamily.Monospace,
                fontWeight = FontWeight.SemiBold
            )
            Text(
                text = if (isBypassed) "BYPASS" else "ACTIVE",
                color = if (isBypassed) OntuColors.UnleashedGold else OntuColors.HiResEmerald,
                fontSize = 10.sp,
                fontFamily = FontFamily.Monospace,
                fontWeight = FontWeight.Bold
            )
        }
        Spacer(Modifier.height(6.dp))
        Canvas(
            modifier = Modifier
                .fillMaxWidth()
                .height(110.dp)
        ) {
            val w = size.width
            val h = size.height
            val bands = spectrumDb.size.coerceAtLeast(1)

            // Subtle horizontal dB grid lines (-20, -40, -60, -80 dBFS)
            val gridDash = PathEffect.dashPathEffect(floatArrayOf(4f, 6f), 0f)
            for (g in 1..4) {
                val y = h * (g / 5f)
                drawLine(
                    color = OntuColors.BorderHairline,
                    start = Offset(0f, y),
                    end = Offset(w, y),
                    strokeWidth = 1f,
                    pathEffect = gridDash
                )
            }

            // 20kHz ultrasonic boundary line when output is 96kHz Hi-Res (approx 91% across log 20Hz-40kHz scale)
            val hiResSplitRatio = if (outputSampleRate >= 88200) 0.909f else 1.0f
            if (hiResSplitRatio < 0.99f) {
                val splitX = w * hiResSplitRatio
                drawRect(
                    color = OntuColors.UnleashedGold.copy(alpha = 0.06f),
                    topLeft = Offset(splitX, 0f),
                    size = Size(w - splitX, h)
                )
                drawLine(
                    color = OntuColors.UnleashedGold.copy(alpha = 0.45f),
                    start = Offset(splitX, 0f),
                    end = Offset(splitX, h),
                    strokeWidth = 1.5f
                )
            }

            val barSpacing = w / bands
            val barWidth = (barSpacing * 0.72f).coerceAtLeast(1.5f)
            val audibleBrush = Brush.verticalGradient(
                colors = if (isBypassed) {
                    listOf(OntuColors.TextSecondary, OntuColors.TextMuted)
                } else {
                    listOf(OntuColors.ReferenceCyan, OntuColors.HiResEmerald.copy(alpha = 0.7f))
                }
            )
            val hiResBrush = Brush.verticalGradient(
                colors = listOf(OntuColors.UnleashedGold, OntuColors.ReferenceCyan.copy(alpha = 0.75f))
            )

            for (i in 0 until bands) {
                val db = spectrumDb[i].coerceIn(-100f, 0f)
                val norm = ((db + 100f) / 100f).coerceIn(0f, 1f)
                val barH = norm * h
                val x = i * barSpacing + (barSpacing - barWidth) * 0.5f
                val isUltrasonic = (i.toFloat() / bands) >= hiResSplitRatio

                drawRoundRect(
                    brush = if (isUltrasonic && !isBypassed) hiResBrush else audibleBrush,
                    topLeft = Offset(x, h - barH),
                    size = Size(barWidth, barH),
                    cornerRadius = CornerRadius(2f, 2f)
                )
            }
        }
        Spacer(Modifier.height(3.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            listOf("20Hz", "100Hz", "500Hz", "2kHz", "10kHz", "20kHz", "40kHz").forEach { label ->
                Text(
                    text = label,
                    color = if (label == "40kHz") OntuColors.UnleashedGold else OntuColors.TextMuted,
                    fontSize = 9.sp,
                    fontFamily = FontFamily.Monospace
                )
            }
        }
    }
}

/**
 * Dual Stereo 8x True-Peak & RMS Meters with -1.0 dBTP LDAC ISP ceiling indicator.
 */
@Composable
fun TruePeakMeterStrip(
    truePeakDbL: Float,
    truePeakDbR: Float,
    rmsDbL: Float,
    rmsDbR: Float,
    gainReductionDb: Float,
    ceilingDb: Double,
    modifier: Modifier = Modifier
) {
    Column(modifier = modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text(
                text = "8x TRUE-PEAK (LDAC ISP GUARD ${"%.1f".format(ceilingDb)} dBTP)",
                color = OntuColors.TextSecondary,
                fontSize = 10.sp,
                fontFamily = FontFamily.Monospace,
                fontWeight = FontWeight.SemiBold
            )
            val grText = if (gainReductionDb < -0.05f) {
                "ISP GR ${"%.2f".format(gainReductionDb)} dB"
            } else {
                "BIT-TRANSPARENT (0.0 dB)"
            }
            Text(
                text = grText,
                color = if (gainReductionDb < -0.05f) OntuColors.UnleashedGold else OntuColors.HiResEmerald,
                fontSize = 10.sp,
                fontFamily = FontFamily.Monospace,
                fontWeight = FontWeight.Bold
            )
        }
        Spacer(Modifier.height(6.dp))
        ChannelMeterBar("L", truePeakDbL, rmsDbL, ceilingDb.toFloat())
        Spacer(Modifier.height(4.dp))
        ChannelMeterBar("R", truePeakDbR, rmsDbR, ceilingDb.toFloat())
    }
}

@Composable
private fun ChannelMeterBar(channel: String, peakDb: Float, rmsDb: Float, ceilingDb: Float) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Text(
            text = channel,
            color = OntuColors.TextSecondary,
            fontSize = 10.sp,
            fontFamily = FontFamily.Monospace,
            fontWeight = FontWeight.Bold
        )
        Canvas(
            modifier = Modifier
                .weight(1f)
                .height(10.dp)
                .padding(top = 2.dp)
        ) {
            val w = size.width
            val h = size.height
            drawRoundRect(
                color = OntuColors.SurfaceElevated,
                size = Size(w, h),
                cornerRadius = CornerRadius(4f, 4f)
            )
            fun dbToFrac(db: Float): Float = ((db + 60f) / 60f).coerceIn(0f, 1f)

            val rmsW = w * dbToFrac(rmsDb)
            val peakW = w * dbToFrac(peakDb)
            val ceilX = w * dbToFrac(ceilingDb)

            drawRoundRect(
                color = OntuColors.ReferenceCyan.copy(alpha = 0.85f),
                size = Size(rmsW, h),
                cornerRadius = CornerRadius(4f, 4f)
            )
            if (peakW > rmsW) {
                val peakColor = if (peakDb >= ceilingDb - 0.1f) OntuColors.UnleashedGold else OntuColors.HiResEmerald
                drawRect(
                    color = peakColor,
                    topLeft = Offset((peakW - 3f).coerceAtLeast(0f), 0f),
                    size = Size(3f, h)
                )
            }
            // LDAC -1.0 dBTP Ceiling marker
            drawLine(
                color = OntuColors.ClipGuardRed,
                start = Offset(ceilX, 0f),
                end = Offset(ceilX, h),
                strokeWidth = 2f
            )
        }
        Text(
            text = if (peakDb <= -90f) " -∞ dB" else "%5.1f".format(peakDb),
            color = if (peakDb >= ceilingDb - 0.1f) OntuColors.UnleashedGold else OntuColors.TextPrimary,
            fontSize = 10.sp,
            fontFamily = FontFamily.Monospace
        )
    }
}
