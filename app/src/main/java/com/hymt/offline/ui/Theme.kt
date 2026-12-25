package com.hymt.offline.ui

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp

// ---- 户外校准暗色设计系统（OpenUI 暗色表面层级 + WCAG 户外可读性校准） ----
val Bg = Color(0xFF0A0A0A)
val BgGlow = Color(0xFF101318)
val Panel = Color(0xFF1B1B1F)
val PanelTop = Color(0xFF212228)
val WellSunk = Color(0xFF111114)
val PanelStroke = Color(0x1AFFFFFF)        // White @ 10%
val BorderInteractive = Color(0x3DFFFFFF)  // White @ 24%（户外交互边界清晰可辨）
val Mint = Color(0xFF34D399)               // 己方 / 离线就绪主强调色
val MintDeep = Color(0xFF10B981)
val Sky = Color(0xFF60A5FA)                // 对方说话 / 乌兹别克语侧强调色
val Amber = Color(0xFFFBBF24)
val TextMain = Color(0xFFF5F5F7)           // >17:1 主文字对比度
val TextDim = Color(0xB8FFFFFF)            // White @ 72%（户外次级文字）
val TextFaint = Color(0x7AFFFFFF)          // White @ 48%
val Danger = Color(0xFFF87171)

private val scheme = darkColorScheme(
    primary = Mint,
    onPrimary = Color(0xFF03211A),
    secondary = Sky,
    onSecondary = Color(0xFF061B33),
    background = Bg,
    onBackground = TextMain,
    surface = Panel,
    onSurface = TextMain,
    surfaceVariant = PanelTop,
    onSurfaceVariant = TextDim,
    outline = BorderInteractive,
    error = Danger
)

private val typography = Typography(
    displaySmall = TextStyle(
        fontFamily = FontFamily.Default,
        fontWeight = FontWeight.SemiBold,
        fontSize = 28.sp,
        lineHeight = 36.sp,
        color = TextMain
    ),
    titleLarge = TextStyle(
        fontFamily = FontFamily.Default,
        fontWeight = FontWeight.SemiBold,
        fontSize = 18.sp,
        lineHeight = 24.sp,
        color = TextMain
    ),
    titleMedium = TextStyle(
        fontFamily = FontFamily.Default,
        fontWeight = FontWeight.Medium,
        fontSize = 15.sp,
        lineHeight = 21.sp,
        color = TextMain
    ),
    bodyLarge = TextStyle(
        fontFamily = FontFamily.Default,
        fontWeight = FontWeight.Normal,
        fontSize = 16.sp,
        lineHeight = 24.sp,
        color = TextMain
    ),
    bodyMedium = TextStyle(
        fontFamily = FontFamily.Default,
        fontWeight = FontWeight.Normal,
        fontSize = 14.sp,
        lineHeight = 21.sp,
        color = TextDim
    ),
    labelSmall = TextStyle(
        fontFamily = FontFamily.Default,
        fontWeight = FontWeight.Medium,
        fontSize = 11.sp,
        lineHeight = 15.sp,
        letterSpacing = 0.6.sp,
        color = TextDim
    )
)

@Composable
fun HyMtTheme(content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = scheme, typography = typography, content = content)
}
