package com.hymt.offline.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.Fullscreen
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.filled.VolumeUp
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.hymt.offline.ConversationTurn
import com.hymt.offline.SpeakerSide
import com.hymt.offline.UiState
import com.hymt.offline.VoicePhase
import com.hymt.offline.data.Languages
import com.hymt.offline.speech.UzbekTransliterator

/**
 * 面对面双人对讲页：
 * - 底部双大按钮（己方 / 对方），按语种自动路由 SenseVoice / Whisper，无需手动切换模型或对调语言；
 * - 中部对话气泡时间线，支持重播、复制、乌兹别克语拉丁/西里尔一键切换、点击弹出全屏大字卡片；
 * - Konva 启发的两层零重组 60fps 实时声波，LLM 推理期间自动降 30Hz，静音后自动休眠。
 */
@Composable
fun VoiceScreen(
    state: UiState,
    mineLangCode: String,
    partnerLangCode: String,
    micGranted: Boolean,
    consumePeakRms: () -> Float,
    onVoiceTurn: (SpeakerSide) -> Unit,
    onRequestMicPermission: () -> Unit,
    onStopSpeaking: () -> Unit,
    onReplayTurn: (ConversationTurn) -> Unit,
    onToggleCyrillic: (Long) -> Unit,
    onClearTurns: () -> Unit,
    onCancelAsrDownload: () -> Unit,
    onCancelTtsDownload: () -> Unit,
    onSwap: () -> Unit,
    onPickSource: () -> Unit,
    onPickTarget: () -> Unit,
    onOpenSettings: () -> Unit
) {
    val clipboard = LocalClipboardManager.current
    var fullscreenTurn by remember { mutableStateOf<ConversationTurn?>(null) }

    val mineLabel = Languages.displayName(mineLangCode)
    val partnerLabel = Languages.displayName(partnerLangCode)
    val activeAccent = if (state.activeSpeakerSide == SpeakerSide.PARTNER) Sky else Mint

    Column(
        Modifier
            .fillMaxSize()
            .background(Brush.verticalGradient(listOf(Bg, BgGlow, Bg)))
            .statusBarsPadding()
            .padding(horizontal = 14.dp, vertical = 10.dp)
    ) {
        AppHeader(state, onOpenSettings)
        Spacer(Modifier.height(10.dp))
        LanguageSelectorRow(state, onSwap, onPickSource, onPickTarget)

        // 内联模型下载进度条（不强行把用户跳到设置页）
        InlineDownloadBanner(
            state = state,
            onCancelAsr = onCancelAsrDownload,
            onCancelTts = onCancelTtsDownload
        )

        if (!micGranted) {
            Spacer(Modifier.height(8.dp))
            Row(
                Modifier
                    .fillMaxWidth()
                    .clip(ChipShape)
                    .background(Amber.copy(alpha = 0.12f))
                    .border(1.dp, Amber.copy(alpha = 0.35f), ChipShape)
                    .clickable(onClick = onRequestMicPermission)
                    .padding(horizontal = 12.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "麦克风尚未授权 · 点此授权即可离线对讲",
                    color = Amber,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Medium
                )
            }
        } else if (state.useLocalAsr && state.installedAsrModels.isEmpty() && state.asrDownload == null) {
            Spacer(Modifier.height(8.dp))
            Row(
                Modifier
                    .fillMaxWidth()
                    .clip(ChipShape)
                    .background(Amber.copy(alpha = 0.12f))
                    .border(1.dp, Amber.copy(alpha = 0.35f), ChipShape)
                    .clickable(onClick = onOpenSettings)
                    .padding(horizontal = 12.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "尚未下载本地离线语音模型 · 点此前往下载",
                    color = Amber,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Medium
                )
            }
        }

        Spacer(Modifier.height(10.dp))

        // 中部：对话气泡时间线 + 实时流式翻译预览
        Box(
            Modifier
                .weight(1f)
                .fillMaxWidth()
                .clip(PanelShape)
                .background(WellSunk)
                .border(1.dp, PanelStroke, PanelShape)
        ) {
            if (state.voiceTurns.isEmpty() && state.voiceLiveOutput.isBlank() && state.partial.isBlank()) {
                Column(
                    Modifier
                        .fillMaxSize()
                        .padding(24.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center
                ) {
                    Text(
                        text = "面对面双人离线对讲",
                        color = TextMain,
                        fontSize = 16.sp,
                        fontWeight = FontWeight.Medium
                    )
                    Spacer(Modifier.height(8.dp))
                    Text(
                        text = "点下方「说$mineLabel」或「说$partnerLabel」，\nApp 自动匹配最优本地识别模型与离线朗读，无需手动切换。",
                        color = TextDim,
                        fontSize = 13.sp,
                        lineHeight = 20.sp,
                        textAlign = TextAlign.Center
                    )
                }
            } else {
                LazyColumn(
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(12.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    if (state.voiceTurns.isNotEmpty()) {
                        item(key = "toolbar") {
                            Row(
                                Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = "对话记录（点击气泡放大展示）",
                                    color = TextFaint,
                                    fontSize = 11.sp
                                )
                                Spacer(Modifier.weight(1f))
                                if (state.speaking) {
                                    ActionChip(
                                        icon = Icons.Filled.Stop,
                                        text = "停止朗读",
                                        accent = true,
                                        accentColor = Danger,
                                        onClick = onStopSpeaking
                                    )
                                    Spacer(Modifier.width(6.dp))
                                }
                                Text(
                                    text = "清空",
                                    color = TextFaint,
                                    fontSize = 11.sp,
                                    modifier = Modifier
                                        .clip(ChipShape)
                                        .clickable(onClick = onClearTurns)
                                        .padding(horizontal = 8.dp, vertical = 4.dp)
                                )
                            }
                        }
                    }

                    // 实时处理中的临时气泡
                    if (state.voicePhase != VoicePhase.IDLE && (state.partial.isNotBlank() || state.voiceLiveOutput.isNotBlank())) {
                        item(key = "live-turn") {
                            LiveTurnCard(
                                phase = state.voicePhase,
                                accentColor = activeAccent,
                                partial = state.partial,
                                liveOutput = state.voiceLiveOutput
                            )
                        }
                    }

                    items(state.voiceTurns, key = { it.id }) { turn ->
                        ConversationTurnCard(
                            turn = turn,
                            onReplay = { onReplayTurn(turn) },
                            onCopy = {
                                val textToCopy = displayTurnTarget(turn)
                                clipboard.setText(AnnotatedString(textToCopy))
                            },
                            onToggleCyrillic = { onToggleCyrillic(turn.id) },
                            onFullscreen = { fullscreenTurn = turn }
                        )
                    }
                }
            }
        }

        Spacer(Modifier.height(10.dp))

        // 实时 60fps 两层声波条（静音时自动休眠 0% 耗电）
        Box(
            Modifier
                .fillMaxWidth()
                .height(44.dp)
                .clip(WellShape)
                .background(Panel)
                .border(1.dp, PanelStroke, WellShape),
            contentAlignment = Alignment.Center
        ) {
            VoiceWaveformVisualizer(
                active = state.voicePhase == VoicePhase.LISTENING,
                accentColor = activeAccent,
                throttle30Hz = state.translating,
                consumePeakRms = consumePeakRms,
                modifier = Modifier.fillMaxSize()
            )
            val statusCaption = when (state.voicePhase) {
                VoicePhase.LISTENING -> state.partial.ifBlank { "正在聆听，说完停顿自动识别…" }
                VoicePhase.TRANSCRIBING -> "离线识别中（${state.activeAsrUsed?.title ?: "本地"}）…"
                VoicePhase.TRANSLATING -> "Hy-MT3 本地翻译中…"
                VoicePhase.SPEAKING -> "正在离线朗读…"
                VoicePhase.IDLE -> {
                    val autoHint = if (state.installedAsrModels.size >= 2) {
                        "智能双模就绪 · 自动按语种切换"
                    } else {
                        state.installedAsrModels.firstOrNull()?.title?.let { "本地离线 · $it" }
                            ?: "点下方按钮开始离线对讲"
                    }
                    autoHint
                }
            }
            Text(
                text = statusCaption,
                color = if (state.voicePhase == VoicePhase.IDLE) TextDim else TextMain,
                fontSize = 11.sp,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(horizontal = 12.dp)
            )
        }

        Spacer(Modifier.height(10.dp))

        // 底部面对面双大按钮底座
        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            DualMicButton(
                title = "说$mineLabel",
                subtitle = "译为 $partnerLabel",
                accentColor = Mint,
                isListeningThis = state.voicePhase == VoicePhase.LISTENING && state.activeSpeakerSide == SpeakerSide.MINE,
                busy = state.voicePhase == VoicePhase.TRANSCRIBING || state.voicePhase == VoicePhase.TRANSLATING,
                modifier = Modifier.weight(1f),
                onClick = { onVoiceTurn(SpeakerSide.MINE) }
            )
            DualMicButton(
                title = "说$partnerLabel",
                subtitle = "译为 $mineLabel",
                accentColor = Sky,
                isListeningThis = state.voicePhase == VoicePhase.LISTENING && state.activeSpeakerSide == SpeakerSide.PARTNER,
                busy = state.voicePhase == VoicePhase.TRANSCRIBING || state.voicePhase == VoicePhase.TRANSLATING,
                modifier = Modifier.weight(1f),
                onClick = { onVoiceTurn(SpeakerSide.PARTNER) }
            )
        }
    }

    val fs = fullscreenTurn
    if (fs != null) {
        FullscreenTurnDialog(
            turn = fs,
            onReplay = { onReplayTurn(fs) },
            onToggleCyrillic = {
                onToggleCyrillic(fs.id)
                fullscreenTurn = fs.copy(showCyrillic = !fs.showCyrillic)
            },
            onDismiss = { fullscreenTurn = null }
        )
    }
}

@Composable
private fun DualMicButton(
    title: String,
    subtitle: String,
    accentColor: Color,
    isListeningThis: Boolean,
    busy: Boolean,
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    val haptic = LocalHapticFeedback.current
    val latestOnClick by rememberUpdatedState(onClick)
    var pressed by remember { mutableStateOf(false) }

    val scale by animateFloatAsState(
        targetValue = when {
            pressed -> 0.96f
            isListeningThis -> 1.02f
            else -> 1f
        },
        animationSpec = ZrcMotionTokens.ButtonPressSpring,
        label = "dual-mic-scale"
    )

    val shape = RoundedCornerShape(20.dp)
    val bgColor = when {
        isListeningThis -> accentColor
        else -> Panel
    }
    val borderColor = when {
        isListeningThis -> accentColor
        else -> accentColor.copy(alpha = 0.45f)
    }
    val contentTint = if (isListeningThis) Color(0xFF041C15) else TextMain
    val subTint = if (isListeningThis) Color(0xCC041C15) else TextDim

    Box(
        modifier = modifier
            .height(74.dp)
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
            }
            .clip(shape)
            .background(bgColor)
            .border(1.5.dp, borderColor, shape)
            .semantics {
                role = Role.Button
                contentDescription = if (isListeningThis) "停止$title" else title
            }
            .pointerInput(busy) {
                if (busy) return@pointerInput
                detectTapGestures(
                    onPress = {
                        pressed = true
                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        try {
                            val released = tryAwaitRelease()
                            // 仅在正常抬起时触发，系统 Cancel 不误提交
                            if (released) {
                                latestOnClick()
                            }
                        } finally {
                            pressed = false
                        }
                    }
                )
            }
            .padding(horizontal = 14.dp),
        contentAlignment = Alignment.Center
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(
                Modifier
                    .size(38.dp)
                    .clip(CircleShape)
                    .background(
                        if (isListeningThis) Color(0x26000000) else accentColor.copy(alpha = 0.16f)
                    ),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = if (isListeningThis) Icons.Filled.Stop else Icons.Filled.Mic,
                    contentDescription = null,
                    tint = if (isListeningThis) Color(0xFF041C15) else accentColor,
                    modifier = Modifier.size(22.dp)
                )
            }
            Spacer(Modifier.width(10.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    text = if (isListeningThis) "点击结束" else title,
                    color = contentTint,
                    fontSize = 15.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Spacer(Modifier.height(2.dp))
                Text(
                    text = if (isListeningThis) "停顿自动识别" else subtitle,
                    color = subTint,
                    fontSize = 11.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
    }
}

@Composable
private fun LiveTurnCard(
    phase: VoicePhase,
    accentColor: Color,
    partial: String,
    liveOutput: String
) {
    Column(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .background(Panel)
            .border(1.dp, accentColor.copy(alpha = 0.40f), RoundedCornerShape(16.dp))
            .padding(12.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            StatusPill(
                text = when (phase) {
                    VoicePhase.LISTENING -> "聆听中"
                    VoicePhase.TRANSCRIBING -> "离线识别中"
                    VoicePhase.TRANSLATING -> "正在翻译"
                    VoicePhase.SPEAKING -> "正在朗读"
                    VoicePhase.IDLE -> ""
                },
                color = accentColor
            )
            Spacer(Modifier.weight(1f))
            if (phase == VoicePhase.TRANSCRIBING || phase == VoicePhase.TRANSLATING) {
                BusyDots(color = accentColor)
            }
        }
        if (partial.isNotBlank()) {
            Spacer(Modifier.height(8.dp))
            Text(text = partial, color = TextDim, fontSize = 13.sp, lineHeight = 19.sp)
        }
        if (liveOutput.isNotBlank()) {
            Spacer(Modifier.height(6.dp))
            Text(
                text = "$liveOutput▍",
                color = TextMain,
                fontSize = 16.sp,
                lineHeight = 24.sp,
                fontWeight = FontWeight.Medium
            )
        }
    }
}

@Composable
private fun ConversationTurnCard(
    turn: ConversationTurn,
    onReplay: () -> Unit,
    onCopy: () -> Unit,
    onToggleCyrillic: () -> Unit,
    onFullscreen: () -> Unit
) {
    val accent = if (turn.side == SpeakerSide.MINE) Mint else Sky
    val hasUzbek = turn.sourceLang == "uz" || turn.targetLang == "uz"
    val shownSource = if (turn.sourceLang == "uz" && turn.showCyrillic) {
        UzbekTransliterator.toCyrillic(turn.sourceText)
    } else {
        turn.sourceText
    }
    val shownTarget = displayTurnTarget(turn)

    Column(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .background(Panel)
            .border(1.dp, accent.copy(alpha = 0.25f), RoundedCornerShape(16.dp))
            .clickable(onClick = onFullscreen)
            .padding(12.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(
                Modifier
                    .size(6.dp)
                    .clip(CircleShape)
                    .background(accent)
            )
            Spacer(Modifier.width(6.dp))
            Text(
                text = "${Languages.displayName(turn.sourceLang)} → ${Languages.displayName(turn.targetLang)}",
                color = accent,
                fontSize = 11.sp,
                fontWeight = FontWeight.Medium
            )
            Spacer(Modifier.weight(1f))
            if (turn.stats != null) {
                Text(text = turn.stats, color = TextFaint, fontSize = 10.sp)
            }
        }
        Spacer(Modifier.height(6.dp))
        Text(text = shownSource, color = TextDim, fontSize = 13.sp, lineHeight = 19.sp)
        Spacer(Modifier.height(6.dp))
        Text(
            text = shownTarget,
            color = TextMain,
            fontSize = 17.sp,
            lineHeight = 25.sp,
            fontWeight = FontWeight.Medium
        )
        Spacer(Modifier.height(10.dp))
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            ActionChip(
                icon = Icons.Filled.VolumeUp,
                text = "朗读",
                accent = true,
                accentColor = accent,
                onClick = onReplay
            )
            ActionChip(icon = Icons.Filled.ContentCopy, text = "复制", onClick = onCopy)
            if (hasUzbek) {
                Text(
                    text = if (turn.showCyrillic) "切拉丁" else "切西里尔",
                    color = accent,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Medium,
                    modifier = Modifier
                        .clip(ChipShape)
                        .background(accent.copy(alpha = 0.12f))
                        .clickable(onClick = onToggleCyrillic)
                        .padding(horizontal = 9.dp, vertical = 6.dp)
                )
            }
            Spacer(Modifier.weight(1f))
            Icon(
                Icons.Filled.Fullscreen,
                contentDescription = "全屏展示",
                tint = TextFaint,
                modifier = Modifier.size(18.dp)
            )
        }
    }
}

@Composable
private fun InlineDownloadBanner(
    state: UiState,
    onCancelAsr: () -> Unit,
    onCancelTts: () -> Unit
) {
    val asr = state.asrDownload
    val tts = state.ttsDownload
    val visible = asr != null || tts != null
    AnimatedVisibility(visible = visible) {
        Column(
            Modifier
                .fillMaxWidth()
                .padding(top = 8.dp)
                .clip(ChipShape)
                .background(Panel)
                .border(1.dp, Mint.copy(alpha = 0.35f), ChipShape)
                .padding(horizontal = 12.dp, vertical = 8.dp)
        ) {
            val title = asr?.let { "正在下载语音识别：${it.type.title}" }
                ?: tts?.let { "正在下载离线朗读：${it.pack.title}" }
                ?: ""
            val done = asr?.done ?: tts?.done ?: 0L
            val total = asr?.total ?: tts?.total ?: -1L
            val fraction = if (total > 0) (done.toFloat() / total.toFloat()).coerceIn(0f, 1f) else 0f
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = "$title · ${(fraction * 100).toInt()}%",
                    color = TextMain,
                    fontSize = 11.sp,
                    modifier = Modifier.weight(1f)
                )
                Text(
                    text = "取消",
                    color = Danger,
                    fontSize = 11.sp,
                    modifier = Modifier
                        .clip(ChipShape)
                        .clickable { if (asr != null) onCancelAsr() else onCancelTts() }
                        .padding(horizontal = 6.dp, vertical = 2.dp)
                )
            }
            Spacer(Modifier.height(6.dp))
            LinearProgressIndicator(
                progress = { fraction },
                modifier = Modifier
                    .fillMaxWidth()
                    .height(4.dp)
                    .clip(CircleShape),
                color = Mint,
                trackColor = WellSunk
            )
        }
    }
}

@Composable
private fun FullscreenTurnDialog(
    turn: ConversationTurn,
    onReplay: () -> Unit,
    onToggleCyrillic: () -> Unit,
    onDismiss: () -> Unit
) {
    val accent = if (turn.side == SpeakerSide.MINE) Mint else Sky
    val hasUzbek = turn.targetLang == "uz" || turn.sourceLang == "uz"
    val shownSource = if (turn.sourceLang == "uz" && turn.showCyrillic) {
        UzbekTransliterator.toCyrillic(turn.sourceText)
    } else {
        turn.sourceText
    }
    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Column(
            Modifier
                .fillMaxSize()
                .background(Bg)
                .statusBarsPadding()
                .navigationBarsPadding()
                .padding(24.dp),
            verticalArrangement = Arrangement.SpaceBetween
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                StatusPill(
                    text = Languages.displayName(turn.targetLang),
                    color = accent
                )
                Spacer(Modifier.weight(1f))
                Box(
                    Modifier
                        .size(40.dp)
                        .clip(CircleShape)
                        .background(Panel)
                        .border(1.dp, BorderInteractive, CircleShape)
                        .clickable(onClick = onDismiss),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(Icons.Filled.Close, contentDescription = "关闭", tint = TextMain)
                }
            }

            Column(
                Modifier
                    .weight(1f)
                    .fillMaxWidth(),
                verticalArrangement = Arrangement.Center
            ) {
                Text(
                    text = displayTurnTarget(turn),
                    color = TextMain,
                    fontSize = 32.sp,
                    lineHeight = 44.sp,
                    fontWeight = FontWeight.SemiBold
                )
                Spacer(Modifier.height(20.dp))
                Text(
                    text = shownSource,
                    color = TextDim,
                    fontSize = 16.sp,
                    lineHeight = 24.sp
                )
            }

            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                ActionChip(
                    icon = Icons.Filled.VolumeUp,
                    text = "大声朗读",
                    accent = true,
                    accentColor = accent,
                    onClick = onReplay
                )
                if (hasUzbek) {
                    ActionChip(
                        icon = Icons.Filled.Fullscreen,
                        text = if (turn.showCyrillic) "切换拉丁字母" else "切换西里尔字母",
                        onClick = onToggleCyrillic
                    )
                }
            }
        }
    }
}

private fun displayTurnTarget(turn: ConversationTurn): String =
    if (turn.targetLang == "uz" && turn.showCyrillic) {
        UzbekTransliterator.toCyrillic(turn.targetText)
    } else {
        turn.targetText
    }
