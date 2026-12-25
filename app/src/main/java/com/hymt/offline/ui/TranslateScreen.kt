package com.hymt.offline.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.isImeVisible
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.ContentPaste
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.filled.VolumeOff
import androidx.compose.material.icons.filled.VolumeUp
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.hymt.offline.UiState
import com.hymt.offline.data.Languages
import com.hymt.offline.llm.PromptBuilder

/**
 * v1.0 无框沉浸式文本翻译画布：
 * - 顶部单行融合语言灵动岛
 * - 上半区大字号通透编辑区 + 右下角形态变形圆形发送/停止按钮
 * - 中央极细流光分割线（翻译时扫光）
 * - 下半区大字号高亮译文区 + 极简胶囊操作栏
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun TranslateScreen(
    state: UiState,
    onSourceChange: (String) -> Unit,
    onTranslate: () -> Unit,
    onCancel: () -> Unit,
    onSwap: () -> Unit,
    onPickSource: () -> Unit,
    onPickTarget: () -> Unit,
    onMic: () -> Unit,
    onSpeak: () -> Unit,
    onStopSpeak: () -> Unit,
    onToggleAutoSpeak: () -> Unit,
    onClear: () -> Unit,
    onOpenSettings: () -> Unit
) {
    val clipboard = LocalClipboardManager.current
    val imeVisible = WindowInsets.isImeVisible

    val stageAccent = when {
        state.listening -> Mint
        state.transcribing -> Amber
        state.translating -> Sky
        else -> Mint
    }

    BoxWithConstraints(Modifier.fillMaxSize()) {
        val wide = maxWidth >= 760.dp

        AmbientAuroraBackdrop(
            accentColor = stageAccent,
            intensity = if (state.translating || state.listening) 0.20f else 0.09f,
            modifier = Modifier.fillMaxSize()
        )

        Column(
            Modifier
                .fillMaxSize()
                .statusBarsPadding()
                .navigationBarsPadding()
                .imePadding()
                .padding(horizontal = if (wide) 28.dp else 16.dp)
                .padding(top = 10.dp, bottom = if (imeVisible) 10.dp else 84.dp)
        ) {
            UnifiedTopIsland(
                state = state,
                onSwap = onSwap,
                onPickSource = onPickSource,
                onPickTarget = onPickTarget,
                onOpenSettings = onOpenSettings
            )

            Spacer(Modifier.height(14.dp))

            // 一体化 2.5D 立体编辑画布
            Column(
                Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .tactile25DSurface(
                        shape = RoundedCornerShape(26.dp),
                        elevation = 16.dp,
                        topColor = Color(0xCC242730),
                        bottomColor = Color(0xCC14161C)
                    )
                    .padding(horizontal = 16.dp, vertical = 16.dp)
            ) {
                // ---- 上半区：原文输入 ----
                Column(
                    Modifier
                        .weight(if (imeVisible) 1.3f else 1f)
                        .fillMaxWidth()
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            text = Languages.displayName(state.sourceLang),
                            color = Mint,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                        Spacer(Modifier.weight(1f))
                        Text(
                            text = "${state.sourceText.length}/${PromptBuilder.MAX_SOURCE_CHARS}",
                            color = TextFaint,
                            fontSize = 11.sp
                        )
                    }

                    Spacer(Modifier.height(10.dp))

                    Box(
                        Modifier
                            .weight(1f)
                            .fillMaxWidth()
                    ) {
                        BasicTextField(
                            value = state.sourceText,
                            onValueChange = onSourceChange,
                            modifier = Modifier.fillMaxSize(),
                            textStyle = TextStyle(
                                color = TextMain,
                                fontSize = 21.sp,
                                lineHeight = 30.sp,
                                fontWeight = FontWeight.Normal
                            ),
                            cursorBrush = SolidColor(Mint),
                            decorationBox = { inner ->
                                Box(Modifier.fillMaxSize()) {
                                    if (state.sourceText.isEmpty()) {
                                        Text(
                                            text = if (state.listening) "正在聆听…" else "输入、粘贴或说话…",
                                            color = TextFaint,
                                            fontSize = 20.sp
                                        )
                                    }
                                    inner()
                                }
                            }
                        )
                        if ((state.listening || state.transcribing) && state.partial.isNotEmpty()) {
                            Text(
                                text = state.partial,
                                color = Amber,
                                fontSize = 13.sp,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.align(Alignment.BottomStart)
                            )
                        }
                    }

                    Spacer(Modifier.height(10.dp))

                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        ActionChip(
                            icon = if (state.listening) Icons.Filled.Stop else Icons.Filled.Mic,
                            text = when {
                                state.transcribing -> "识别中"
                                state.listening -> "停止"
                                else -> "说话"
                            },
                            accent = state.listening || state.transcribing,
                            enabled = !state.transcribing,
                            onClick = onMic
                        )
                        ActionChip(
                            icon = Icons.Filled.ContentPaste,
                            text = "粘贴",
                            onClick = {
                                val pasted = clipboard.getText()?.text
                                if (!pasted.isNullOrBlank()) onSourceChange(pasted)
                            }
                        )
                        if (state.sourceText.isNotEmpty()) {
                            ActionChip(
                                icon = Icons.Filled.DeleteOutline,
                                text = "清空",
                                onClick = onClear
                            )
                        }
                        Spacer(Modifier.weight(1f))

                        // 形态变形圆形发送 / 停止按钮
                        MorphingTranslateFab(
                            visible = state.translating || state.sourceText.isNotBlank(),
                            translating = state.translating,
                            onClick = { if (state.translating) onCancel() else onTranslate() }
                        )
                    }
                }

                // ---- 中央流光分割线 ----
                Spacer(Modifier.height(14.dp))
                ShimmerDivider(active = state.translating, accentColor = Sky)
                Spacer(Modifier.height(14.dp))

                // ---- 下半区：译文流式展示 ----
                Column(
                    Modifier
                        .weight(1f)
                        .fillMaxWidth()
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            text = Languages.displayName(state.targetLang),
                            color = Sky,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                        Spacer(Modifier.weight(1f))
                        if (state.stats != null) {
                            Text(text = state.stats, color = TextFaint, fontSize = 11.sp)
                        }
                    }

                    Spacer(Modifier.height(10.dp))

                    Column(
                        Modifier
                            .weight(1f)
                            .fillMaxWidth()
                            .verticalScroll(rememberScrollState())
                    ) {
                        if (state.output.isEmpty()) {
                            Text(
                                text = if (state.translating) "正在离线生成译文…" else "译文会在这里逐字呈现",
                                color = TextFaint,
                                fontSize = 18.sp
                            )
                        } else {
                            Text(
                                text = state.output + if (state.translating) "▍" else "",
                                color = TextMain,
                                fontSize = 22.sp,
                                lineHeight = 32.sp,
                                fontWeight = FontWeight.Medium
                            )
                        }
                    }

                    Spacer(Modifier.height(10.dp))

                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        ActionChip(
                            icon = Icons.Filled.ContentCopy,
                            text = "复制",
                            enabled = state.output.isNotEmpty(),
                            onClick = {
                                if (state.output.isNotEmpty()) {
                                    clipboard.setText(AnnotatedString(state.output))
                                }
                            }
                        )
                        ActionChip(
                            icon = if (state.speaking) Icons.Filled.Stop else Icons.Filled.VolumeUp,
                            text = if (state.speaking) "停止" else "朗读",
                            accent = state.speaking,
                            accentColor = if (state.speaking) Danger else Sky,
                            enabled = state.speaking || state.output.isNotEmpty(),
                            onClick = if (state.speaking) onStopSpeak else onSpeak
                        )
                        ActionChip(
                            icon = if (state.autoSpeak) Icons.Filled.VolumeUp else Icons.Filled.VolumeOff,
                            text = if (state.autoSpeak) "自动读" else "手动读",
                            accent = state.autoSpeak,
                            onClick = onToggleAutoSpeak
                        )
                        Spacer(Modifier.weight(1f))
                        if (state.translating) BusyDots(color = Sky)
                    }
                }
            }
        }
    }
}

/** 形态变形发送/停止按钮：输入文字时弹簧弹出，翻译中形变为圆角停止块 */
@Composable
private fun MorphingTranslateFab(
    visible: Boolean,
    translating: Boolean,
    onClick: () -> Unit
) {
    val bg by animateColorAsState(
        targetValue = if (translating) Danger else Mint,
        animationSpec = tween(220),
        label = "fab-bg"
    )
    val corner by animateDpAsState(
        targetValue = if (translating) 14.dp else 24.dp,
        animationSpec = ZrcMotionTokens.morphSpring(),
        label = "fab-corner"
    )

    AnimatedVisibility(
        visible = visible,
        enter = scaleIn(initialScale = 0.7f, animationSpec = ZrcMotionTokens.morphSpring()) + fadeIn(tween(150)),
        exit = scaleOut(targetScale = 0.7f, animationSpec = tween(130)) + fadeOut(tween(120))
    ) {
        val shape = RoundedCornerShape(corner)
        Box(
            modifier = Modifier
                .size(44.dp)
                .shadow(
                    elevation = 14.dp,
                    shape = shape,
                    ambientColor = bg.copy(alpha = 0.45f),
                    spotColor = bg.copy(alpha = 0.45f)
                )
                .clip(shape)
                .background(bg)
                .clickable(onClick = onClick),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                imageVector = if (translating) Icons.Filled.Stop else Icons.AutoMirrored.Filled.ArrowForward,
                contentDescription = if (translating) "停止翻译" else "开始翻译",
                tint = Color(0xFF032018),
                modifier = Modifier.size(21.dp)
            )
        }
    }
}
