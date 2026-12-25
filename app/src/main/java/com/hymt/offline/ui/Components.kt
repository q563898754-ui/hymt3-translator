package com.hymt.offline.ui

import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.SwapHoriz
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.hymt.offline.UiState
import com.hymt.offline.VoicePhase
import com.hymt.offline.data.Languages

val PanelShape = RoundedCornerShape(20.dp)
val WellShape = RoundedCornerShape(14.dp)
val ChipShape = RoundedCornerShape(12.dp)

@Composable
fun Panel(
    modifier: Modifier = Modifier,
    content: @Composable ColumnScope.() -> Unit
) {
    Column(
        modifier = modifier
            .clip(PanelShape)
            .background(Panel)
            .border(1.dp, PanelStroke, PanelShape)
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

/** OpenUI 语义状态胶囊（12% 语义底 + 亮色文字 + 状态圆点） */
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

/** 轻量胶囊按钮：图标 + 文案（户外可见 24% 描边） */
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
            .clip(ChipShape)
            .background(if (accent) accentColor.copy(alpha = 0.14f) else WellSunk)
            .border(
                1.dp,
                if (accent && enabled) accentColor.copy(alpha = 0.42f) else BorderInteractive,
                ChipShape
            )
            .clickable(enabled = enabled, onClick = onClick)
            .padding(horizontal = 11.dp, vertical = 7.dp),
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
    val shape = RoundedCornerShape(16.dp)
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
            .padding(horizontal = 22.dp, vertical = 15.dp),
        contentAlignment = Alignment.Center
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = text,
                color = if (enabled) Color(0xFF032018) else TextFaint,
                fontSize = 16.sp,
                fontWeight = FontWeight.SemiBold,
                letterSpacing = 0.8.sp
            )
            if (busy) {
                Spacer(Modifier.width(10.dp))
                BusyDots(color = Color(0xFF032018))
            }
        }
    }
}

/** 三个呼吸的点：默认用亮薄荷绿，确保在暗色 Panel 上清晰可见 */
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

/** 顶部品牌栏，右侧语义状态胶囊可进入设置 */
@Composable
fun AppHeader(state: UiState, onOpenSettings: () -> Unit) {
    val (statusLabel, statusColor) = when {
        state.voicePhase == VoicePhase.LISTENING || state.listening -> "聆听中" to Mint
        state.voicePhase == VoicePhase.TRANSCRIBING || state.transcribing -> "识别中" to Amber
        state.voicePhase == VoicePhase.TRANSLATING || state.translating -> "翻译中" to Sky
        state.voicePhase == VoicePhase.SPEAKING || state.speaking -> "朗读中" to Mint
        else -> "离线就绪" to Mint
    }

    Row(verticalAlignment = Alignment.CenterVertically) {
        GridMark(24)
        Spacer(Modifier.width(10.dp))
        Column {
            Text(
                text = "ZRC",
                color = TextMain,
                fontSize = 15.sp,
                fontWeight = FontWeight.SemiBold,
                letterSpacing = 2.sp
            )
            Text(
                text = "全离线翻译 · Hy-MT3",
                color = TextFaint,
                fontSize = 10.sp
            )
        }
        Spacer(Modifier.weight(1f))
        Row(
            Modifier
                .clip(CircleShape)
                .background(statusColor.copy(alpha = 0.12f))
                .border(1.dp, statusColor.copy(alpha = 0.30f), CircleShape)
                .clickable(onClick = onOpenSettings)
                .padding(horizontal = 10.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                Modifier
                    .size(6.dp)
                    .clip(CircleShape)
                    .background(statusColor)
            )
            Spacer(Modifier.width(6.dp))
            Text(
                text = statusLabel,
                color = statusColor,
                fontSize = 11.sp,
                fontWeight = FontWeight.Medium
            )
            Spacer(Modifier.width(6.dp))
            Icon(
                Icons.Filled.Settings,
                contentDescription = "设置",
                tint = TextDim,
                modifier = Modifier.size(14.dp)
            )
        }
    }
}

/** 原文 / 译文语言选择条（W3C Open UI <selectedcontent> 槽位规范） */
@Composable
fun LanguageSelectorRow(
    state: UiState,
    onSwap: () -> Unit,
    onPickSource: () -> Unit,
    onPickTarget: () -> Unit
) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        LangButton(
            label = "原文",
            value = Languages.displayName(state.sourceLang),
            accentColor = Mint,
            modifier = Modifier.weight(1f),
            onClick = onPickSource
        )
        Spacer(Modifier.width(8.dp))
        Box(
            Modifier
                .size(44.dp)
                .clip(CircleShape)
                .background(Panel)
                .border(1.dp, BorderInteractive, CircleShape)
                .clickable(onClick = onSwap),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                Icons.Filled.SwapHoriz,
                contentDescription = "对调语言",
                tint = Mint,
                modifier = Modifier.size(20.dp)
            )
        }
        Spacer(Modifier.width(8.dp))
        LangButton(
            label = "译文",
            value = Languages.displayName(state.targetLang),
            accentColor = Sky,
            modifier = Modifier.weight(1f),
            onClick = onPickTarget
        )
    }
}

@Composable
fun LangButton(
    label: String,
    value: String,
    accentColor: Color = Mint,
    modifier: Modifier,
    onClick: () -> Unit
) {
    val shape = RoundedCornerShape(16.dp)
    Column(
        modifier
            .clip(shape)
            .background(Panel)
            .border(1.dp, BorderInteractive, shape)
            .clickable(onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 10.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(
                Modifier
                    .size(5.dp)
                    .clip(CircleShape)
                    .background(accentColor)
            )
            Spacer(Modifier.width(5.dp))
            Text(text = label, color = TextDim, fontSize = 10.sp)
        }
        Spacer(Modifier.height(3.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = value,
                color = TextMain,
                fontSize = 16.sp,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f, fill = false)
            )
            Spacer(Modifier.width(6.dp))
            Icon(
                Icons.Filled.KeyboardArrowDown,
                contentDescription = null,
                tint = TextDim,
                modifier = Modifier.size(16.dp)
            )
        }
    }
}
