package com.hymt.offline.ui

import android.content.Context
import android.provider.Settings
import androidx.compose.animation.core.SpringSpec
import androidx.compose.animation.core.spring
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.repeatOnLifecycle
import kotlin.math.PI
import kotlin.math.sin

/**
 * ZRC 动效规范（融合 Motion 速度连续性弹簧 + Anime 加性合成 + Cinetic 静默外框受击声膜）。
 */
object ZrcMotionTokens {

    /** 按感知时长与弹性生成泛型安全弹簧（支持打断时保留速度） */
    fun <T> visualSpring(visualDurationSec: Float, bounce: Float = 0f): SpringSpec<T> {
        val dur = visualDurationSec.coerceAtLeast(0.05f)
        val b = bounce.coerceIn(0f, 0.70f)
        val omega = (2.0 * PI / dur).toFloat()
        val stiffness = omega * omega
        val dampingRatio = (1f - b).coerceAtLeast(0.30f)
        return spring(dampingRatio = dampingRatio, stiffness = stiffness)
    }

    /** 实用工具按钮按压弹簧（稳重无多余回弹） */
    val ButtonPressSpring: SpringSpec<Float> = spring(dampingRatio = 0.80f, stiffness = 520f)

    /** 严格限定于静止外框内部的声波受击膜弹簧（Cinetic v3 0.36 阻尼） */
    val MembraneSpring: SpringSpec<Float> = spring(dampingRatio = 0.36f, stiffness = 320f)

    fun isReduceMotionEnabled(context: Context): Boolean = runCatching {
        Settings.Global.getFloat(
            context.contentResolver,
            Settings.Global.ANIMATOR_DURATION_SCALE,
            1f
        ) == 0f
    }.getOrDefault(false)
}

/**
 * Konva 两层零重组 60fps 实时声波可视化器：
 * - Layer 0：静态柔光底与基线通过 `drawWithCache` 缓存，配合 `CompositingStrategy.ModulateAlpha` 避免隐式全屏 FBO。
 * - Layer 1：单 `withFrameNanos` 循环（`repeatOnLifecycle(STARTED)` 托管），常规限频 60Hz，LLM 推理期间降 30Hz；
 *   仅在 Draw 阶段读取 `frameTick`（0 次 Compose 重组），预分配 `FloatArray` + `Path.rewind()` 零帧分配，
 *   Hann 窗两端平滑归零无断崖尖刺，静音完全衰减后自动休眠（0% CPU/GPU）。
 */
@Composable
fun VoiceWaveformVisualizer(
    active: Boolean,
    accentColor: Color,
    throttle30Hz: Boolean,
    consumePeakRms: () -> Float,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val reduceMotion = remember(context) { ZrcMotionTokens.isReduceMotionEnabled(context) }
    val lifecycleOwner = LocalLifecycleOwner.current

    val sampleCount = 48
    val ringBuffer = remember { FloatArray(sampleCount) }
    val ringHead = remember { androidx.compose.runtime.mutableIntStateOf(0) }
    val wavePath = remember { Path() }
    val frameTick = remember { mutableLongStateOf(0L) }

    LaunchedEffect(active, throttle30Hz, reduceMotion, lifecycleOwner) {
        if (reduceMotion) {
            ringBuffer.fill(0f)
            frameTick.longValue += 1L
            return@LaunchedEffect
        }
        lifecycleOwner.lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            var lastStepNanos = 0L
            var smoothedRms = 0f
            var head = 0
            val minStepNanos = if (throttle30Hz) 33_333_333L else 16_666_667L

            while (true) {
                val now = withFrameNanos { it }
                if (lastStepNanos == 0L) {
                    lastStepNanos = now
                    continue
                }
                val dtNanos = now - lastStepNanos
                if (dtNanos < minStepNanos) continue
                lastStepNanos = now

                val rawPeak = if (active) consumePeakRms() else 0f
                // 快起慢落包络（约 67ms 起亮 / 200ms 衰减）
                val alpha = if (rawPeak > smoothedRms) 0.45f else 0.16f
                smoothedRms += (rawPeak - smoothedRms) * alpha
                if (smoothedRms < 0.002f) smoothedRms = 0f

                ringBuffer[head] = smoothedRms
                head = (head + 1) % sampleCount
                ringHead.intValue = head

                frameTick.longValue += 1L

                if (!active) {
                    var maxResidual = 0f
                    for (i in 0 until sampleCount) {
                        if (ringBuffer[i] > maxResidual) maxResidual = ringBuffer[i]
                    }
                    if (maxResidual < 0.003f) {
                        ringBuffer.fill(0f)
                        frameTick.longValue += 1L
                        break
                    }
                }
            }
        }
    }

    Box(modifier = modifier) {
        // Layer 0：缓存静态柔光底与中心基线，无隐式离屏 FBO
        Box(
            Modifier
                .fillMaxSize()
                .graphicsLayer { compositingStrategy = CompositingStrategy.ModulateAlpha }
                .drawWithCache {
                    val glowBrush = Brush.radialGradient(
                        colors = listOf(accentColor.copy(alpha = 0.14f), Color.Transparent),
                        center = Offset(size.width / 2f, size.height / 2f),
                        radius = (size.width * 0.48f).coerceAtLeast(1f)
                    )
                    val baselineColor = Color.White.copy(alpha = 0.12f)
                    val baselineWidth = 1.dp.toPx()
                    onDrawBehind {
                        drawRect(brush = glowBrush)
                        val midY = size.height / 2f
                        drawLine(
                            color = baselineColor,
                            start = Offset(12.dp.toPx(), midY),
                            end = Offset(size.width - 12.dp.toPx(), midY),
                            strokeWidth = baselineWidth
                        )
                    }
                }
        )

        // Layer 1：Draw 阶段零重组实时对称 Hann 窗波形
        Canvas(Modifier.fillMaxSize()) {
            // 仅在 DrawScope 读取状态，触发重绘而不触发 Compose 重组
            val tick = frameTick.longValue
            if (tick < 0L) return@Canvas

            val padX = 12.dp.toPx()
            val usableW = (size.width - padX * 2f).coerceAtLeast(1f)
            val midY = size.height / 2f
            val maxAmp = (size.height * 0.40f).coerceAtLeast(4f)
            val strokePx = 2.5.dp.toPx()

            wavePath.rewind()
            val startIdx = ringHead.intValue
            for (i in 0 until sampleCount) {
                val t = i.toFloat() / (sampleCount - 1).toFloat()
                // Hann 窗保证首尾平滑归零，杜绝断崖尖刺
                val hann = sin(PI * t).toFloat()
                val window = hann * hann
                val sample = ringBuffer[(startIdx + i) % sampleCount]
                val amp = sample * window * maxAmp
                val x = padX + t * usableW
                // 对称微振荡包络
                val sign = if (i % 2 == 0) 1f else -1f
                val y = midY + sign * amp
                if (i == 0) {
                    wavePath.moveTo(x, y)
                } else {
                    wavePath.lineTo(x, y)
                }
            }

            drawPath(
                path = wavePath,
                color = accentColor.copy(alpha = if (active) 0.92f else 0.45f),
                style = Stroke(
                    width = strokePx,
                    cap = StrokeCap.Round,
                    join = StrokeJoin.Round
                )
            )
        }
    }
}
