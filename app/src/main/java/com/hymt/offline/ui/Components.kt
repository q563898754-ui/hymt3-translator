package com.hymt.offline.ui

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.SwapHoriz
import androidx.compose.material.icons.filled.Translate
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.hymt.offline.UiState
import com.hymt.offline.VoicePhase
import com.hymt.offline.data.Languages

val PanelShape = RoundedCornerShape(22.dp)
val WellShape = RoundedCornerShape(16.dp)
val ChipShape = RoundedCornerShape(14.dp)

/**
 * 苹果 Liquid Glass 2.5D 液态玻璃材质修饰器：
 * - 半透明烟熏玻璃体（透出背后环境极光色彩）
 * - 顶部液态弯曲高光反光层（`drawWithContent` 纯 GPU 着色，零离屏 FBO，全安卓版本可用）
 * - 对角菲涅尔折射双端高光描边（左上主高光 + 右下二次焦散反光）
 * - 底部接触投影，营造 2.5D 悬浮立体质感
 */
fun Modifier.tactile25DSurface(
    shape: androidx.compose.ui.graphics.Shape,
    accentGlow: Color? = null,
    elevation: androidx.compose.ui.unit.Dp = 14.dp,
    topColor: Color = Color(0xB8262A36),
    bottomColor: Color = Color(0xC411141B)
): Modifier = this
    .shadow(
        elevation = elevation,
        shape = shape,
        ambientColor = (accentGlow ?: Color.Black).copy(alpha = if (accentGlow != null) 0.38f else 0.72f),
        spotColor = (accentGlow ?: Color.Black).copy(alpha = if (accentGlow != null) 0.42f else 0.78f)
    )
    .clip(shape)
    .background(
        Brush.verticalGradient(
            colors = if (accentGlow != null) {
                listOf(
                    topColor,
                    bottomColor,
                    accentGlow.copy(alpha = 0.20f)
                )
            } else {
                listOf(topColor, bottomColor)
            }
        )
    )
    .drawWithContent {
        drawContent()
        // 顶部 38% 液态玻璃曲面高光反光层
        val sheenHeight = (size.height * 0.42f).coerceAtLeast(1f)
        drawRect(
            brush = Brush.verticalGradient(
                colors = listOf(
                    Color.White.copy(alpha = 0.16f),
                    Color.White.copy(alpha = 0.03f),
                    Color.Transparent
                ),
                startY = 0f,
                endY = sheenHeight
            )
        )
    }
    .border(
        width = 1.25.dp,
        brush = Brush.linearGradient(
            colors = listOf(
                (accentGlow ?: Color.White).copy(alpha = if (accentGlow != null) 0.72f else 0.48f),
                Color.White.copy(alpha = 0.08f),
                Color.White.copy(alpha = 0.22f)
            ),
            start = Offset.Zero,
            end = Offset(Float.POSITIVE_INFINITY, Float.POSITIVE_INFINITY)
        ),
        shape = shape
    )

/** 2.5D 凹陷槽材质（顶部内阴影 + 底部微弱反光沿） */
fun Modifier.recessed25DWell(
    shape: androidx.compose.ui.graphics.Shape
): Modifier = this
    .clip(shape)
    .background(
        Brush.verticalGradient(
            listOf(Color(0xFF0D0E12), Color(0xFF15171E))
        )
    )
    .border(
        width = 1.dp,
        brush = Brush.verticalGradient(
            listOf(
                Color.Black.copy(alpha = 0.65f),
                Color.White.copy(alpha = 0.05f),
                Color.White.copy(alpha = 0.16f)
            )
        ),
        shape = shape
    )

@Composable
fun Panel(
    modifier: Modifier = Modifier,
    content: @Composable ColumnScope.() -> Unit
) {
    Column(
        modifier = modifier
            .tactile25DSurface(shape = PanelShape, elevation = 10.dp)
            .padding(16.dp),
        content = content
    )
}

@Composable
fun SectionLabel(text: String, trailing: String? = null) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.labelSmall,
            color = TextDim
        )
        Spacer(Modifier.weight(1f))
        if (trailing != null) {
            Text(
                text = trailing,
                style = MaterialTheme.typography.labelSmall,
                color = TextFaint
            )
        }
    }
}

/** OpenUI 语义状态胶囊（14% 语义底 + 亮色字 + 状态微光点） */
@Composable
fun StatusPill(
    text: String,
    color: Color,
    modifier: Modifier = Modifier,
    showDot: Boolean = true
) {
    Row(
        modifier = modifier
            .clip(CircleShape)
            .background(color.copy(alpha = 0.14f))
            .border(1.dp, color.copy(alpha = 0.30f), CircleShape)
            .padding(horizontal = 10.dp, vertical = 5.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        if (showDot) {
            Box(
                Modifier
                    .size(6.dp)
                    .clip(CircleShape)
                    .background(color)
            )
            Spacer(Modifier.width(6.dp))
        }
        Text(
            text = text,
            color = color,
            fontSize = 11.sp,
            fontWeight = FontWeight.Medium
        )
    }
}

@Composable
fun StatusDot(active: Boolean, modifier: Modifier = Modifier) {
    Box(
        modifier
            .size(7.dp)
            .clip(CircleShape)
            .background(if (active) Mint else TextFaint)
    )
}

/**
 * ZRC 翻译 2.5D 液态玻璃定制 Logo：
 * 暗色圆角宝石底 + 顶部曲面反光 + 翡翠绿/极光蓝双声波交汇弧（象征双语即时互通）。
 */
@Composable
fun ZrcBrandLogo(size: Dp = 32.dp) {
    val shape = RoundedCornerShape(size * 0.30f)
    Box(
        modifier = Modifier
            .size(size)
            .tactile25DSurface(
                shape = shape,
                accentGlow = Mint,
                elevation = 8.dp,
                topColor = Color(0xE6222836),
                bottomColor = Color(0xF00F131B)
            ),
        contentAlignment = Alignment.Center
    ) {
        Canvas(Modifier.fillMaxSize().padding(size * 0.16f)) {
            val w = this.size.width
            val h = this.size.height
            val strokePx = (w * 0.14f).coerceAtLeast(1.8.dp.toPx())

            // 上方翡翠绿流动声波弧（己方语言）
            val topArc = Path().apply {
                moveTo(w * 0.10f, h * 0.38f)
                cubicTo(w * 0.32f, h * 0.08f, w * 0.68f, h * 0.62f, w * 0.90f, h * 0.32f)
            }
            drawPath(
                path = topArc,
                brush = Brush.horizontalGradient(listOf(Mint, Color(0xFF6EE7B7))),
                style = Stroke(width = strokePx, cap = StrokeCap.Round, join = StrokeJoin.Round)
            )

            // 下方极光蓝交汇声波弧（对方语言）
            val bottomArc = Path().apply {
                moveTo(w * 0.10f, h * 0.68f)
                cubicTo(w * 0.32f, h * 0.38f, w * 0.68f, h * 0.92f, w * 0.90f, h * 0.62f)
            }
            drawPath(
                path = bottomArc,
                brush = Brush.horizontalGradient(listOf(Sky, Color(0xFF93C5FD))),
                style = Stroke(width = strokePx, cap = StrokeCap.Round, join = StrokeJoin.Round)
            )

            // 中心微光节点
            drawCircle(
                color = Color.White.copy(alpha = 0.90f),
                radius = w * 0.07f,
                center = Offset(w * 0.50f, h * 0.50f)
            )
        }
    }
}

/**
 * 顶部品牌栏 + 2.5D 液态玻璃「融合语言灵动岛」：
 * - 第一行：定制 2.5D ZRC Logo +「ZRC 翻译」+ 实时离线状态胶囊 + 圆形液态玻璃设置键
 * - 第二行：全宽 2.5D 液态玻璃语言切换岛（180° 弹簧旋转对调 + Cinetic 错位滑入）
 */
@Composable
fun UnifiedTopIsland(
    state: UiState,
    onSwap: () -> Unit,
    onPickSource: () -> Unit,
    onPickTarget: () -> Unit,
    onOpenSettings: () -> Unit
) {
    var swapCount by remember { mutableIntStateOf(0) }
    val swapRotation by animateFloatAsState(
        targetValue = swapCount * 180f,
        animationSpec = ZrcMotionTokens.morphSpring(),
        label = "swap-rot"
    )

    val (statusLabel, rawStatusColor) = when {
        state.voicePhase == VoicePhase.LISTENING || state.listening -> "聆听中" to Mint
        state.voicePhase == VoicePhase.TRANSCRIBING || state.transcribing -> "识别中" to Amber
        state.voicePhase == VoicePhase.TRANSLATING || state.translating -> "翻译中" to Sky
        state.voicePhase == VoicePhase.SPEAKING || state.speaking -> "朗读中" to Mint
        else -> "离线就绪" to Mint
    }
    val statusColor by animateColorAsState(
        targetValue = rawStatusColor,
        animationSpec = tween(300),
        label = "island-dot"
    )

    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        // 第一行：精致品牌顶栏
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically
        ) {
            ZrcBrandLogo(size = 34.dp)
            Spacer(Modifier.width(10.dp))
            Column {
                Text(
                    text = "ZRC 翻译",
                    color = TextMain,
                    fontSize = 16.sp,
                    fontWeight = FontWeight.SemiBold,
                    letterSpacing = 0.6.sp
                )
                Text(
                    text = "Hy-MT3 · 全离线双语引擎",
                    color = TextFaint,
                    fontSize = 10.sp
                )
            }
            Spacer(Modifier.weight(1f))
            StatusPill(text = statusLabel, color = statusColor)
            Spacer(Modifier.width(8.dp))
            Box(
                modifier = Modifier
                    .size(38.dp)
                    .tactile25DSurface(shape = CircleShape, elevation = 10.dp)
                    .clickable(onClick = onOpenSettings),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    Icons.Filled.Settings,
                    contentDescription = "设置",
                    tint = TextDim,
                    modifier = Modifier.size(18.dp)
                )
            }
        }

        // 第二行：2.5D 液态玻璃语言切换灵动岛
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(46.dp)
                .tactile25DSurface(shape = CircleShape, elevation = 14.dp)
                .padding(horizontal = 6.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            // 原文语言槽
            Row(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxHeight()
                    .clip(CircleShape)
                    .clickable(onClick = onPickSource)
                    .padding(horizontal = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.Center
            ) {
                Box(
                    Modifier
                        .size(6.dp)
                        .clip(CircleShape)
                        .background(Mint)
                )
                Spacer(Modifier.width(7.dp))
                AnimatedContent(
                    targetState = Languages.displayName(state.sourceLang),
                    modifier = Modifier.weight(1f, fill = false),
                    transitionSpec = {
                        (slideInHorizontally { it / 3 } + fadeIn(tween(180))) togetherWith
                            (slideOutHorizontally { -it / 3 } + fadeOut(tween(140)))
                    },
                    label = "src-lang-swap"
                ) { name ->
                    Text(
                        text = name,
                        color = TextMain,
                        fontSize = 14.sp,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                Spacer(Modifier.width(2.dp))
                Icon(
                    Icons.Filled.KeyboardArrowDown,
                    contentDescription = null,
                    tint = TextFaint,
                    modifier = Modifier.size(15.dp)
                )
            }

            // 中央 2.5D 凹槽旋转对调按钮
            Box(
                modifier = Modifier
                    .size(34.dp)
                    .recessed25DWell(CircleShape)
                    .clickable {
                        swapCount += 1
                        onSwap()
                    },
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    Icons.Filled.SwapHoriz,
                    contentDescription = "对调语言",
                    tint = Mint,
                    modifier = Modifier
                        .size(18.dp)
                        .graphicsLayer { rotationZ = swapRotation }
                )
            }

            // 译文语言槽
            Row(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxHeight()
                    .clip(CircleShape)
                    .clickable(onClick = onPickTarget)
                    .padding(horizontal = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.Center
            ) {
                Box(
                    Modifier
                        .size(6.dp)
                        .clip(CircleShape)
                        .background(Sky)
                )
                Spacer(Modifier.width(7.dp))
                AnimatedContent(
                    targetState = Languages.displayName(state.targetLang),
                    modifier = Modifier.weight(1f, fill = false),
                    transitionSpec = {
                        (slideInHorizontally { -it / 3 } + fadeIn(tween(180))) togetherWith
                            (slideOutHorizontally { it / 3 } + fadeOut(tween(140)))
                    },
                    label = "tgt-lang-swap"
                ) { name ->
                    Text(
                        text = name,
                        color = TextMain,
                        fontSize = 14.sp,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                Spacer(Modifier.width(2.dp))
                Icon(
                    Icons.Filled.KeyboardArrowDown,
                    contentDescription = null,
                    tint = TextFaint,
                    modifier = Modifier.size(15.dp)
                )
            }
        }
    }
}

/**
 * 悬浮灵动胶囊导航栏（替代传统死板矩形 BottomBar）：
 * 内部发光指示胶囊以 Motion 弹簧物理在「对讲 / 文本」之间液态滑动。
 */
@Composable
fun FloatingPillNav(
    selectedTab: Int,
    onSelectTab: (Int) -> Unit,
    modifier: Modifier = Modifier
) {
    Box(
        modifier = modifier
            .width(216.dp)
            .height(54.dp)
            .tactile25DSurface(
                shape = CircleShape,
                elevation = 22.dp,
                topColor = Color(0xF5262932),
                bottomColor = Color(0xF514161D)
            )
            .padding(4.dp)
    ) {
        BoxWithConstraints(Modifier.fillMaxSize()) {
            val slotW = maxWidth / 2
            val indicatorX by animateDpAsState(
                targetValue = if (selectedTab == 0) 0.dp else slotW,
                animationSpec = ZrcMotionTokens.visualSpring(0.30f, bounce = 0.22f),
                label = "nav-pill-slide"
            )

            // 弹簧滑移指示胶囊
            Box(
                Modifier
                    .offset(x = indicatorX)
                    .width(slotW)
                    .fillMaxHeight()
                    .clip(CircleShape)
                    .background(
                        Brush.horizontalGradient(
                            listOf(Mint.copy(alpha = 0.22f), Sky.copy(alpha = 0.16f))
                        )
                    )
                    .border(1.dp, Mint.copy(alpha = 0.42f), CircleShape)
            )

            Row(Modifier.fillMaxSize()) {
                PillNavItem(
                    label = "对讲",
                    icon = Icons.Filled.Mic,
                    selected = selectedTab == 0,
                    modifier = Modifier.weight(1f),
                    onClick = { onSelectTab(0) }
                )
                PillNavItem(
                    label = "文本",
                    icon = Icons.Filled.Translate,
                    selected = selectedTab == 1,
                    modifier = Modifier.weight(1f),
                    onClick = { onSelectTab(1) }
                )
            }
        }
    }
}

@Composable
private fun PillNavItem(
    label: String,
    icon: ImageVector,
    selected: Boolean,
    modifier: Modifier,
    onClick: () -> Unit
) {
    val tint by animateColorAsState(
        targetValue = if (selected) Mint else TextDim,
        animationSpec = tween(200),
        label = "nav-tint"
    )
    Row(
        modifier = modifier
            .fillMaxHeight()
            .clip(CircleShape)
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = onClick
            ),
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(icon, contentDescription = label, tint = tint, modifier = Modifier.size(18.dp))
        Spacer(Modifier.width(6.dp))
        Text(
            text = label,
            color = tint,
            fontSize = 13.sp,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium
        )
    }
}

/** 轻量胶囊按钮：图标 + 文案 */
@Composable
fun ActionChip(
    icon: ImageVector,
    text: String,
    enabled: Boolean = true,
    accent: Boolean = false,
    accentColor: Color = Mint,
    onClick: () -> Unit
) {
    val tint = when {
        !enabled -> TextFaint
        accent -> accentColor
        else -> TextDim
    }
    Row(
        modifier = Modifier
            .clip(CircleShape)
            .background(
                if (accent) {
                    Brush.verticalGradient(listOf(accentColor.copy(alpha = 0.22f), accentColor.copy(alpha = 0.10f)))
                } else {
                    Brush.verticalGradient(listOf(Color(0xFF22242C), Color(0xFF15171D)))
                }
            )
            .border(
                1.dp,
                Brush.verticalGradient(
                    listOf(
                        if (accent && enabled) accentColor.copy(alpha = 0.55f) else Color.White.copy(alpha = 0.22f),
                        Color.Black.copy(alpha = 0.45f)
                    )
                ),
                CircleShape
            )
            .clickable(enabled = enabled, onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 7.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(icon, contentDescription = text, tint = tint, modifier = Modifier.size(15.dp))
        Spacer(Modifier.width(5.dp))
        Text(text = text, color = tint, fontSize = 12.sp, fontWeight = FontWeight.Medium)
    }
}

/** 主操作按钮 */
@Composable
fun PrimaryAction(
    text: String,
    enabled: Boolean,
    busy: Boolean,
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    val shape = CircleShape
    val brush = if (enabled) {
        Brush.horizontalGradient(listOf(Mint, MintDeep))
    } else {
        Brush.horizontalGradient(listOf(PanelTop, Panel))
    }
    Box(
        modifier = modifier
            .shadow(
                elevation = if (enabled) 16.dp else 0.dp,
                shape = shape,
                ambientColor = Mint.copy(alpha = 0.35f),
                spotColor = Mint.copy(alpha = 0.35f)
            )
            .clip(shape)
            .background(brush)
            .clickable(enabled = enabled, onClick = onClick)
            .padding(horizontal = 24.dp, vertical = 15.dp),
        contentAlignment = Alignment.Center
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = text,
                color = if (enabled) Color(0xFF032018) else TextFaint,
                fontSize = 16.sp,
                fontWeight = FontWeight.SemiBold,
                letterSpacing = 0.6.sp
            )
            if (busy) {
                Spacer(Modifier.width(10.dp))
                BusyDots(color = Color(0xFF032018))
            }
        }
    }
}

/** 三个呼吸的点 */
@Composable
fun BusyDots(color: Color = Mint) {
    val transition = rememberInfiniteTransition(label = "busy")
    Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        repeat(3) { index ->
            val alpha by transition.animateFloat(
                initialValue = 0.25f,
                targetValue = 1f,
                animationSpec = infiniteRepeatable(
                    animation = tween(durationMillis = 650, delayMillis = index * 130),
                    repeatMode = RepeatMode.Reverse
                ),
                label = "dot$index"
            )
            Box(
                Modifier
                    .size(5.dp)
                    .clip(CircleShape)
                    .background(color.copy(alpha = alpha))
            )
        }
    }
}

/** 细长的进度条，用于模型下载 / 导入 */
@Composable
fun ThinProgress(fraction: Float, modifier: Modifier = Modifier) {
    Box(
        modifier
            .fillMaxWidth()
            .height(6.dp)
            .clip(CircleShape)
            .background(WellSunk)
    ) {
        Box(
            Modifier
                .fillMaxWidth(fraction.coerceIn(0f, 1f))
                .height(6.dp)
                .clip(CircleShape)
                .background(Brush.horizontalGradient(listOf(Mint, Sky)))
        )
    }
}
