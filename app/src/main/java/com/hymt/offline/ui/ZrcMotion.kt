package com.hymt.offline.ui

import android.content.Context
import android.provider.Settings
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.SpringSpec
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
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
 * ZRC v1.0 动效系统（深度融合 Motion 速度连续性弹簧 + Anime 加性合成/谐波 + Konva 分层零分配 + Cinetic 静默外框声膜）。
 */
object ZrcMotionTokens {

    /** Motion visualDuration 泛型弹簧：打断时保留速度连续性 */
    fun <T> visualSpring(visualDurationSec: Float, bounce: Float = 0f): SpringSpec<T> {
        val dur = visualDurationSec.coerceAtLeast(0.05f)
        val b = bounce.coerceIn(0f, 0.70f)
        val omega = (2.0 * PI / dur).toFloat()
        val stiffness = omega * omega
        val dampingRatio = (1f - b).coerceAtLeast(0.30f)
        return spring(dampingRatio = dampingRatio, stiffness = stiffness)
    }

    /** 实用触控按压弹簧（泛型安全，兼容 Float / Dp / IntOffset） */
    fun <T> buttonPressSpring(): SpringSpec<T> = spring(dampingRatio = 0.78f, stiffness = 520f)

    /** 形态变形专用弹簧（泛型安全，兼容 Float / Dp） */
    fun <T> morphSpring(): SpringSpec<T> = visualSpring(0.36f, bounce = 0.22f)

    /** 严格限定于静止外框内部的受击声波膜弹簧（Cinetic v3 0.36 阻尼） */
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
 * Konva Layer 0 启发：随状态呼吸变色的环境极光背景层。
 * 使用 `drawWithCache` + `CompositingStrategy.ModulateAlpha`，无离屏 FBO 开销。
 */
@Composable
fun AmbientAuroraBackdrop(
    accentColor: Color,
    intensity: Float,
    modifier: Modifier = Modifier
) {
    val animatedColor by animateColorAsState(
        targetValue = accentColor,
        animationSpec = tween(durationMillis = 480),
        label = "aurora-color"
    )
    val clampedIntensity = intensity.coerceIn(0.12f, 0.36f)

    Box(
        modifier = modifier
            .graphicsLayer { compositingStrategy = CompositingStrategy.ModulateAlpha }
            .drawWithCache {
                val topRadius = (size.width * 0.90f).coerceAtLeast(1f)
                val midRadius = (size.width * 0.78f).coerceAtLeast(1f)
                val bottomRadius = (size.width * 0.95f).coerceAtLeast(1f)
                val topBrush = Brush.radialGradient(
                    colors = listOf(animatedColor.copy(alpha = clampedIntensity), Color.Transparent),
                    center = Offset(size.width * 0.22f, size.height * 0.08f),
                    radius = topRadius
                )
                val sideBrush = Brush.radialGradient(
                    colors = listOf(Sky.copy(alpha = clampedIntensity * 0.72f), Color.Transparent),
                    center = Offset(size.width * 0.85f, size.height * 0.38f),
                    radius = midRadius
                )
                val bottomBrush = Brush.radialGradient(
                    colors = listOf(animatedColor.copy(alpha = clampedIntensity * 0.82f), Color.Transparent),
                    center = Offset(size.width * 0.50f, size.height * 0.94f),
                    radius = bottomRadius
                )
                onDrawBehind {
                    drawRect(Bg)
                    drawRect(topBrush)
                    drawRect(sideBrush)
                    drawRect(bottomBrush)
                }
            }
    )
}

/**
 * Konva + Anime.js 启发的三层流体谐波声波引擎（零重组、零帧分配）：
 * - 聆听态：三层相位错开的 Hann 窗流体谐波，随真实麦克风 RMS 峰值起伏呼吸；
 * - 处理态（识别/翻译中）：自动形变为平滑流动的相位微光波，保持界面灵动；
 * - 空闲态：能量归零后自动停帧休眠（0% CPU/GPU），LLM 推理期间自动降 30Hz。
 */
@Composable
fun FluidVoiceWaveCanvas(
    listening: Boolean,
    processing: Boolean,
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
    val ringHead = remember { mutableIntStateOf(0) }
    val phaseRef = remember { FloatArray(1) }
    val pathBack = remember { Path() }
    val pathMid = remember { Path() }
    val pathFront = remember { Path() }
    val frameTick = remember { mutableLongStateOf(0L) }

    val running = listening || processing

    LaunchedEffect(listening, processing, throttle30Hz, reduceMotion, lifecycleOwner) {
        if (reduceMotion) {
            ringBuffer.fill(0f)
            frameTick.longValue += 1L
            return@LaunchedEffect
        }
        lifecycleOwner.lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            var lastStepNanos = 0L
            var smoothedRms = 0f
            var head = ringHead.intValue
            val minStepNanos = if (throttle30Hz || processing) 33_333_333L else 16_666_667L

            while (true) {
                val now = withFrameNanos { it }
                if (lastStepNanos == 0L) {
                    lastStepNanos = now
                    continue
                }
                val dtNanos = now - lastStepNanos
                if (dtNanos < minStepNanos) continue
                val dtSec = (dtNanos / 1_000_000_000f).coerceAtMost(0.05f)
                lastStepNanos = now

                phaseRef[0] = (phaseRef[0] + dtSec * if (listening) 5.8f else 3.4f) % (2f * PI.toFloat())

                val targetRms = when {
                    listening -> consumePeakRms().coerceAtLeast(0.10f)
                    processing -> 0.24f
                    else -> 0f
                }
                val alpha = if (targetRms > smoothedRms) 0.42f else 0.14f
                smoothedRms += (targetRms - smoothedRms) * alpha
                if (smoothedRms < 0.002f) smoothedRms = 0f

                ringBuffer[head] = smoothedRms
                head = (head + 1) % sampleCount
                ringHead.intValue = head

                frameTick.longValue += 1L

                if (!running) {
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

    Canvas(modifier = modifier.fillMaxSize()) {
        val tick = frameTick.longValue
        if (tick < 0L) return@Canvas

        val padX = 14.dp.toPx()
        val usableW = (size.width - padX * 2f).coerceAtLeast(1f)
        val midY = size.height / 2f
        val maxAmp = (size.height * 0.36f).coerceAtLeast(4f)
        val phase = phaseRef[0]
        val startIdx = ringHead.intValue

        fun buildWave(target: Path, freq: Float, phaseShift: Float, ampScale: Float) {
            target.rewind()
            for (i in 0 until sampleCount) {
                val t = i.toFloat() / (sampleCount - 1).toFloat()
                val hann = sin(PI * t).toFloat()
                val window = hann * hann
                val sample = ringBuffer[(startIdx + i) % sampleCount]
                val harmonic = sin(t * freq * PI.toFloat() + phase + phaseShift)
                val y = midY + harmonic * sample * window * maxAmp * ampScale
                val x = padX + t * usableW
                if (i == 0) target.moveTo(x, y) else target.lineTo(x, y)
            }
        }

        buildWave(pathBack, freq = 3.0f, phaseShift = 0.0f, ampScale = 0.72f)
        buildWave(pathMid, freq = 4.6f, phaseShift = 1.3f, ampScale = 0.88f)
        buildWave(pathFront, freq = 6.2f, phaseShift = 2.4f, ampScale = 1.0f)

        drawPath(
            path = pathBack,
            color = accentColor.copy(alpha = 0.22f),
            style = Stroke(width = 5.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round)
        )
        drawPath(
            path = pathMid,
            color = accentColor.copy(alpha = 0.50f),
            style = Stroke(width = 3.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round)
        )
        drawPath(
            path = pathFront,
            color = accentColor.copy(alpha = 0.96f),
            style = Stroke(width = 2.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round)
        )
    }
}

/** 极细流光分割线：翻译流式输出时化作扫光进度线；静止时零重组零动画开销 */
@Composable
fun ShimmerDivider(
    active: Boolean,
    accentColor: Color = Mint,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val reduceMotion = remember(context) { ZrcMotionTokens.isReduceMotionEnabled(context) }

    if (!active || reduceMotion) {
        Canvas(
            modifier = modifier
                .fillMaxWidth()
                .height(2.dp)
        ) {
            val midY = size.height / 2f
            drawLine(
                color = Color.White.copy(alpha = 0.10f),
                start = Offset(0f, midY),
                end = Offset(size.width, midY),
                strokeWidth = 1.dp.toPx()
            )
        }
        return
    }

    val transition = rememberInfiniteTransition(label = "shimmer-divider")
    val progress by transition.animateFloat(
        initialValue = -0.3f,
        targetValue = 1.3f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 1200, easing = LinearEasing),
            repeatMode = RepeatMode.Restart
        ),
        label = "shimmer-x"
    )

    Canvas(
        modifier = modifier
            .fillMaxWidth()
            .height(2.dp)
    ) {
        val midY = size.height / 2f
        drawLine(
            color = Color.White.copy(alpha = 0.10f),
            start = Offset(0f, midY),
            end = Offset(size.width, midY),
            strokeWidth = 1.dp.toPx()
        )
        if (size.width > 0f) {
            val beamW = size.width * 0.36f
            val center = progress * size.width
            val startX = (center - beamW / 2f).coerceIn(0f, size.width)
            val endX = (center + beamW / 2f).coerceIn(0f, size.width)
            if (endX > startX) {
                drawLine(
                    brush = Brush.horizontalGradient(
                        colors = listOf(Color.Transparent, accentColor, Color.Transparent),
                        startX = startX,
                        endX = endX
                    ),
                    start = Offset(startX, midY),
                    end = Offset(endX, midY),
                    strokeWidth = 2.dp.toPx(),
                    cap = StrokeCap.Round
                )
            }
        }
    }
}
