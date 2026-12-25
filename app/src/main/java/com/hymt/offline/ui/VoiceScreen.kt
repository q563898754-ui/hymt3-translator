package com.hymt.offline.ui

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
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
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Fullscreen
import androidx.compose.material.icons.filled.GraphicEq
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.filled.SwapHoriz
import androidx.compose.material.icons.filled.VolumeOff
import androidx.compose.material.icons.filled.VolumeUp
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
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
import com.hymt.offline.ContinuousListenTarget
import com.hymt.offline.ConversationTurn
import com.hymt.offline.SpeakerSide
import com.hymt.offline.UiState
import com.hymt.offline.VoicePhase
import com.hymt.offline.data.Languages
import com.hymt.offline.speech.UzbekTransliterator

/**
 * v1.0 沉浸式面对面双人对讲舞台：
 * - 顶部单行融合语言灵动岛（释放大面积屏幕）
 * - 动态环境极光背景（随说话方与状态呼吸变色）
 * - 无边框通透对话气泡流（己方翡翠右对齐 / 对方极光蓝左对齐）
 * - 底部「形态变形交互底座」：空闲为双有机胶囊，说话/识别时液态展开为全宽三层流体声波胶囊！
 */
@Composable
fun VoiceScreen(
    state: UiState,
    mineLangCode: String,
    partnerLangCode: String,
    micGranted: Boolean,
    consumePeakRms: () -> Float,
    onVoiceTurn: (SpeakerSide) -> Unit,
    onToggleContinuous: () -> Unit,
    onToggleContinuousMute: () -> Unit,
    onSetContinuousTarget: (ContinuousListenTarget) -> Unit,
    onRequestMicPermission: () -> Unit,
    onStopSpeaking: () -> Unit,
    onReplayTurn: (ConversationTurn) -> Unit,
    onRetranslateOpposite: (ConversationTurn) -> Unit,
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

    val stageAccent = when {
        state.voicePhase == VoicePhase.TRANSCRIBING -> Amber
        state.activeSpeakerSide == SpeakerSide.PARTNER -> Sky
        else -> Mint
    }
    val auroraIntensity = when (state.voicePhase) {
        VoicePhase.LISTENING -> 0.24f
        VoicePhase.TRANSCRIBING, VoicePhase.TRANSLATING -> 0.20f
        VoicePhase.SPEAKING -> 0.16f
        VoicePhase.IDLE -> 0.10f
    }

    Box(Modifier.fillMaxSize()) {
        // Konva Layer 0 启发：随状态呼吸变色的环境极光层
        AmbientAuroraBackdrop(
            accentColor = stageAccent,
            intensity = auroraIntensity,
            modifier = Modifier.fillMaxSize()
        )

        Column(
            Modifier
                .fillMaxSize()
                .statusBarsPadding()
                .navigationBarsPadding()
                .padding(horizontal = 16.dp)
                .padding(top = 10.dp, bottom = 84.dp) // 为底部 2.5D 悬浮灵动胶囊导航留足投影呼吸空间
        ) {
            UnifiedTopIsland(
                state = state,
                onSwap = onSwap,
                onPickSource = onPickSource,
                onPickTarget = onPickTarget,
                onOpenSettings = onOpenSettings
            )

            InlineDownloadBanner(
                state = state,
                onCancelAsr = onCancelAsrDownload,
                onCancelTts = onCancelTtsDownload
            )

            if (!micGranted) {
                Spacer(Modifier.height(10.dp))
                NoticeBanner(
                    text = "麦克风未授权 · 点此开启离线对讲",
                    color = Amber,
                    onClick = onRequestMicPermission
                )
            } else if (state.useLocalAsr && state.installedAsrModels.isEmpty() && state.asrDownload == null) {
                Spacer(Modifier.height(10.dp))
                NoticeBanner(
                    text = "尚未下载本地离线语音模型 · 点此一键下载",
                    color = Amber,
                    onClick = onOpenSettings
                )
            }

            // 中部：通透无边框对话舞台
            Box(
                Modifier
                    .weight(1f)
                    .fillMaxWidth()
            ) {
                if (state.voiceTurns.isEmpty() && state.voiceLiveOutput.isBlank() && state.partial.isBlank()) {
                    EmptyVoiceStage(
                        mineLabel = mineLabel,
                        partnerLabel = partnerLabel,
                        dualModelReady = state.installedAsrModels.size >= 2,
                        activeModelName = state.installedAsrModels.firstOrNull()?.title
                    )
                } else {
                    val listState = rememberLazyListState()
                    val hasLiveBubble = state.voicePhase != VoicePhase.IDLE &&
                        (state.partial.isNotBlank() || state.voiceLiveOutput.isNotBlank())
                    val totalItems = state.voiceTurns.size + if (hasLiveBubble) 1 else 0

                    // 新对话或流式输出出现时自动平滑滚到最底部（最新一条在最下方）
                    LaunchedEffect(state.voiceTurns.size, hasLiveBubble, state.voiceLiveOutput.length) {
                        if (totalItems > 0) {
                            listState.animateScrollToItem(totalItems - 1)
                        }
                    }

                    Column(Modifier.fillMaxSize()) {
                        Row(
                            Modifier
                                .fillMaxWidth()
                                .padding(top = 8.dp, bottom = 4.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = "点击任意气泡可全屏放大给对方看",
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
                            if (state.voiceTurns.isNotEmpty()) {
                                Text(
                                    text = "清空",
                                    color = TextFaint,
                                    fontSize = 11.sp,
                                    modifier = Modifier
                                        .clip(CircleShape)
                                        .clickable(onClick = onClearTurns)
                                        .padding(horizontal = 8.dp, vertical = 4.dp)
                                )
                            }
                        }

                        LazyColumn(
                            state = listState,
                            modifier = Modifier
                                .weight(1f)
                                .fillMaxWidth(),
                            contentPadding = PaddingValues(top = 6.dp, bottom = 10.dp),
                            verticalArrangement = Arrangement.spacedBy(12.dp, Alignment.Bottom)
                        ) {
                            items(state.voiceTurns, key = { it.id }) { turn ->
                                ConversationBubble(
                                    turn = turn,
                                    onReplay = { onReplayTurn(turn) },
                                    onCopy = {
                                        clipboard.setText(AnnotatedString(displayTurnTarget(turn)))
                                    },
                                    onRetranslateOpposite = { onRetranslateOpposite(turn) },
                                    onToggleCyrillic = { onToggleCyrillic(turn.id) },
                                    onFullscreen = { fullscreenTurn = turn }
                                )
                            }

                            if (hasLiveBubble) {
                                item(key = "live-turn") {
                                    LiveStreamingBubble(
                                        phase = state.voicePhase,
                                        accentColor = stageAccent,
                                        partial = state.partial,
                                        liveOutput = state.voiceLiveOutput
                                    )
                                }
                            }
                        }
                    }
                }
            }

            Spacer(Modifier.height(8.dp))

            // 连续对话运行时，顶部提供一键切换「自动双语 / 听中文 / 听乌语」（零中断切换）
            AnimatedVisibility(visible = state.continuousActive) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(bottom = 8.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    ContinuousTargetChip(
                        label = "自动双语",
                        selected = state.continuousTarget == ContinuousListenTarget.AUTO,
                        accent = Amber,
                        modifier = Modifier.weight(1f),
                        onClick = { onSetContinuousTarget(ContinuousListenTarget.AUTO) }
                    )
                    ContinuousTargetChip(
                        label = "听$mineLabel",
                        selected = state.continuousTarget == ContinuousListenTarget.MINE,
                        accent = Mint,
                        modifier = Modifier.weight(1f),
                        onClick = { onSetContinuousTarget(ContinuousListenTarget.MINE) }
                    )
                    ContinuousTargetChip(
                        label = "听$partnerLabel",
                        selected = state.continuousTarget == ContinuousListenTarget.PARTNER,
                        accent = Sky,
                        modifier = Modifier.weight(1f),
                        onClick = { onSetContinuousTarget(ContinuousListenTarget.PARTNER) }
                    )
                }
            }

            // 空闲时提供一键开启「无限时长连续对话」2.5D 液态玻璃入口胶囊
            AnimatedVisibility(visible = !state.continuousActive && state.voicePhase == VoicePhase.IDLE) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(bottom = 8.dp)
                        .tactile25DSurface(
                            shape = CircleShape,
                            accentGlow = Mint,
                            elevation = 8.dp,
                            topColor = Color(0xC0202630),
                            bottomColor = Color(0xCC12151C)
                        )
                        .clickable(onClick = onToggleContinuous)
                        .padding(horizontal = 16.dp, vertical = 10.dp),
                    horizontalArrangement = Arrangement.Center,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(
                        Icons.Filled.GraphicEq,
                        contentDescription = null,
                        tint = Mint,
                        modifier = Modifier.size(17.dp)
                    )
                    Spacer(Modifier.width(8.dp))
                    Text(
                        text = "开启无限连续对话 · 自动辨语种（不限时）",
                        color = TextMain,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Medium
                    )
                }
            }

            // 底部核心亮点：形态变形双按钮 ↔ 全宽三层流体声波胶囊（含无限连续对话模式）
            MorphingVoiceDock(
                phase = state.voicePhase,
                continuousActive = state.continuousActive,
                continuousElapsedSec = state.continuousElapsedSec,
                continuousPendingCount = state.continuousPendingCount,
                continuousMuteSpeak = state.continuousMuteSpeak,
                activeSide = state.activeSpeakerSide,
                activeAsrName = state.activeAsrUsed?.title,
                partial = state.partial,
                translating = state.translating,
                mineLabel = mineLabel,
                partnerLabel = partnerLabel,
                consumePeakRms = consumePeakRms,
                onSelectSide = onVoiceTurn,
                onStopContinuous = onToggleContinuous,
                onToggleContinuousMute = onToggleContinuousMute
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

/**
 * 形态变形交互底座（Motion MorphSpring + Konva/Anime 三层流体声波）：
 * - 空闲/朗读态：左右两颗高辨识度有机渐变胶囊（己方翡翠 / 对方极光蓝）；
 * - 聆听/识别/翻译态：液态形变为单颗全宽发光流体声波胶囊，内部实时驱动三层谐波声波！
 */
@Composable
private fun MorphingVoiceDock(
    phase: VoicePhase,
    continuousActive: Boolean,
    continuousElapsedSec: Long,
    continuousPendingCount: Int,
    continuousMuteSpeak: Boolean,
    activeSide: SpeakerSide?,
    activeAsrName: String?,
    partial: String,
    translating: Boolean,
    mineLabel: String,
    partnerLabel: String,
    consumePeakRms: () -> Float,
    onSelectSide: (SpeakerSide) -> Unit,
    onStopContinuous: () -> Unit,
    onToggleContinuousMute: () -> Unit
) {
    val isMorphed = continuousActive ||
        phase == VoicePhase.LISTENING ||
        phase == VoicePhase.TRANSCRIBING ||
        phase == VoicePhase.TRANSLATING

    val activeAccent by animateColorAsState(
        targetValue = when {
            phase == VoicePhase.TRANSCRIBING -> Amber
            activeSide == SpeakerSide.PARTNER -> Sky
            else -> Mint
        },
        animationSpec = tween(260),
        label = "dock-accent"
    )

    val dockHeight by animateDpAsState(
        targetValue = if (isMorphed) 84.dp else 72.dp,
        animationSpec = ZrcMotionTokens.morphSpring(),
        label = "dock-height"
    )

    AnimatedContent(
        targetState = isMorphed,
        transitionSpec = {
            (fadeIn(tween(180)) + scaleIn(initialScale = 0.94f, animationSpec = ZrcMotionTokens.morphSpring()))
                .togetherWith(
                    fadeOut(tween(140)) + scaleOut(targetScale = 0.96f, animationSpec = tween(140))
                )
                .using(SizeTransform(clip = false))
        },
        label = "voice-dock-morph",
        modifier = Modifier
            .fillMaxWidth()
            .height(dockHeight)
    ) { morphed ->
        if (morphed) {
            val pillShape = RoundedCornerShape(42.dp)
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .tactile25DSurface(
                        shape = pillShape,
                        accentGlow = activeAccent,
                        elevation = 22.dp
                    )
                    .clickable(enabled = !continuousActive && phase == VoicePhase.LISTENING) {
                        onSelectSide(activeSide ?: SpeakerSide.MINE)
                    }
            ) {
                // 全宽三层流体谐波声波
                FluidVoiceWaveCanvas(
                    listening = continuousActive || phase == VoicePhase.LISTENING,
                    processing = phase == VoicePhase.TRANSCRIBING || phase == VoicePhase.TRANSLATING,
                    accentColor = activeAccent,
                    throttle30Hz = translating,
                    consumePeakRms = consumePeakRms,
                    modifier = Modifier.fillMaxSize()
                )

                // 左侧可读性暗色渐变遮罩：确保高音量声波不遮挡状态文案
                Box(
                    Modifier
                        .fillMaxSize()
                        .background(
                            Brush.horizontalGradient(
                                0.0f to Color(0xD615171E),
                                0.55f to Color(0x7315171E),
                                1.0f to Color.Transparent
                            )
                        )
                )

                Row(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(horizontal = 16.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(Modifier.weight(1f)) {
                        val headline = if (continuousActive) {
                            val mins = continuousElapsedSec / 60L
                            val secs = continuousElapsedSec % 60L
                            val timeStr = String.format(java.util.Locale.US, "%02d:%02d", mins, secs)
                            val modeTag = if (continuousMuteSpeak) "纯字幕" else "朗读开"
                            "连续对话 · $timeStr · $modeTag"
                        } else {
                            when (phase) {
                                VoicePhase.LISTENING -> "正在聆听 · 说完停顿自动识别"
                                VoicePhase.TRANSCRIBING -> "离线识别中 · ${activeAsrName ?: "本地"}"
                                VoicePhase.TRANSLATING -> "Hy-MT3 本地流式翻译中…"
                                else -> ""
                            }
                        }

                        Text(
                            text = headline,
                            color = TextMain,
                            fontSize = 13.sp,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        val subLine = if (continuousActive) {
                            val q = if (continuousPendingCount > 0) " · 队列 $continuousPendingCount" else ""
                            (partial.ifBlank { "自动分语种持续监听中…" }) + q
                        } else {
                            partial
                        }
                        if (subLine.isNotBlank()) {
                            Spacer(Modifier.height(2.dp))
                            Text(
                                text = subLine,
                                color = activeAccent,
                                fontSize = 11.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }

                    if (continuousActive) {
                        Spacer(Modifier.width(8.dp))
                        // 连续模式下快速切换「纯字幕零中断 / 外放朗读」
                        Box(
                            modifier = Modifier
                                .size(40.dp)
                                .tactile25DSurface(
                                    shape = CircleShape,
                                    accentGlow = if (continuousMuteSpeak) null else Mint,
                                    elevation = 8.dp
                                )
                                .clickable(onClick = onToggleContinuousMute),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                imageVector = if (continuousMuteSpeak) Icons.Filled.VolumeOff else Icons.Filled.VolumeUp,
                                contentDescription = if (continuousMuteSpeak) "开启朗读" else "切为纯字幕",
                                tint = if (continuousMuteSpeak) TextDim else Mint,
                                modifier = Modifier.size(18.dp)
                            )
                        }
                    }

                    Spacer(Modifier.width(10.dp))

                    // 右侧圆形结束/状态徽章
                    Box(
                        modifier = Modifier
                            .size(48.dp)
                            .clip(CircleShape)
                            .background(if (continuousActive) Danger else activeAccent)
                            .clickable(enabled = continuousActive || phase == VoicePhase.LISTENING) {
                                if (continuousActive) onStopContinuous()
                                else onSelectSide(activeSide ?: SpeakerSide.MINE)
                            }
                            .semantics {
                                role = Role.Button
                                contentDescription = if (continuousActive) "结束连续对话" else "停止录音"
                            },
                        contentAlignment = Alignment.Center
                    ) {
                        if (continuousActive || phase == VoicePhase.LISTENING) {
                            Icon(
                                Icons.Filled.Stop,
                                contentDescription = null,
                                tint = Color(0xFF041C15),
                                modifier = Modifier.size(24.dp)
                            )
                        } else {
                            BusyDots(color = Color(0xFF041C15))
                        }
                    }
                }
            }
        } else {
            Row(
                Modifier.fillMaxSize(),
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                OrganicSpeakerPill(
                    title = "说$mineLabel",
                    subtitle = "→ $partnerLabel",
                    accentColor = Mint,
                    modifier = Modifier.weight(1f),
                    onClick = { onSelectSide(SpeakerSide.MINE) }
                )
                OrganicSpeakerPill(
                    title = "说$partnerLabel",
                    subtitle = "→ $mineLabel",
                    accentColor = Sky,
                    modifier = Modifier.weight(1f),
                    onClick = { onSelectSide(SpeakerSide.PARTNER) }
                )
            }
        }
    }
}

@Composable
private fun OrganicSpeakerPill(
    title: String,
    subtitle: String,
    accentColor: Color,
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    val haptic = LocalHapticFeedback.current
    val latestOnClick by rememberUpdatedState(onClick)
    var pressed by remember { mutableStateOf(false) }

    val scale by animateFloatAsState(
        targetValue = if (pressed) 0.95f else 1f,
        animationSpec = ZrcMotionTokens.buttonPressSpring(),
        label = "pill-press-scale"
    )
    val pressOffsetY by animateDpAsState(
        targetValue = if (pressed) 2.5.dp else 0.dp,
        animationSpec = ZrcMotionTokens.buttonPressSpring(),
        label = "pill-press-depth"
    )
    val pressElevation by animateDpAsState(
        targetValue = if (pressed) 4.dp else 16.dp,
        animationSpec = ZrcMotionTokens.buttonPressSpring(),
        label = "pill-press-elev"
    )
    val cornerRadius by animateDpAsState(
        targetValue = if (pressed) 24.dp else 36.dp,
        animationSpec = ZrcMotionTokens.buttonPressSpring(),
        label = "pill-press-corner"
    )

    val shape = RoundedCornerShape(cornerRadius)
    Box(
        modifier = modifier
            .fillMaxSize()
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
                translationY = pressOffsetY.toPx()
            }
            .tactile25DSurface(
                shape = shape,
                accentGlow = accentColor,
                elevation = pressElevation
            )
            .semantics {
                role = Role.Button
                contentDescription = title
            }
            .pointerInput(Unit) {
                detectTapGestures(
                    onPress = {
                        pressed = true
                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        try {
                            val released = tryAwaitRelease()
                            if (released) latestOnClick()
                        } finally {
                            pressed = false
                        }
                    }
                )
            }
            .padding(horizontal = 10.dp),
        contentAlignment = Alignment.Center
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(
                Modifier
                    .size(34.dp)
                    .shadow(6.dp, CircleShape, ambientColor = accentColor, spotColor = accentColor)
                    .clip(CircleShape)
                    .background(
                        Brush.verticalGradient(
                            listOf(accentColor, accentColor.copy(alpha = 0.78f))
                        )
                    ),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    Icons.Filled.Mic,
                    contentDescription = null,
                    tint = Color(0xFF041C15),
                    modifier = Modifier.size(19.dp)
                )
            }
            Spacer(Modifier.width(8.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    text = title,
                    color = TextMain,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = subtitle,
                    color = accentColor,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Medium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
    }
}

@Composable
private fun EmptyVoiceStage(
    mineLabel: String,
    partnerLabel: String,
    dualModelReady: Boolean,
    activeModelName: String?
) {
    Column(
        Modifier
            .fillMaxSize()
            .padding(horizontal = 24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center
    ) {
        StatusPill(
            text = when {
                dualModelReady -> "双引擎自动调度 · 100% 离线"
                activeModelName != null -> "本地离线 · $activeModelName"
                else -> "全离线双人对讲"
            },
            color = Mint
        )
        Spacer(Modifier.height(18.dp))
        Text(
            text = "$mineLabel  ↔  $partnerLabel",
            color = TextMain,
            fontSize = 26.sp,
            fontWeight = FontWeight.SemiBold,
            textAlign = TextAlign.Center
        )
        Spacer(Modifier.height(10.dp))
        Text(
            text = "按下下方对应按钮直接说话，\n无需切换模型或对调方向，说完自动翻译并朗读。",
            color = TextDim,
            fontSize = 13.sp,
            lineHeight = 21.sp,
            textAlign = TextAlign.Center
        )
    }
}

@Composable
private fun ContinuousTargetChip(
    label: String,
    selected: Boolean,
    accent: Color,
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    Box(
        modifier = modifier
            .tactile25DSurface(
                shape = CircleShape,
                accentGlow = if (selected) accent else null,
                elevation = if (selected) 10.dp else 4.dp,
                topColor = if (selected) accent.copy(alpha = 0.24f) else Color(0xB8222631),
                bottomColor = if (selected) accent.copy(alpha = 0.12f) else Color(0xC413161D)
            )
            .clickable(onClick = onClick)
            .padding(horizontal = 8.dp, vertical = 8.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = label,
            color = if (selected) accent else TextDim,
            fontSize = 12.sp,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

@Composable
private fun NoticeBanner(text: String, color: Color, onClick: () -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .clip(CircleShape)
            .background(color.copy(alpha = 0.14f))
            .border(1.dp, color.copy(alpha = 0.35f), CircleShape)
            .clickable(onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.Center
    ) {
        Text(text = text, color = color, fontSize = 12.sp, fontWeight = FontWeight.Medium)
    }
}

@Composable
private fun LiveStreamingBubble(
    phase: VoicePhase,
    accentColor: Color,
    partial: String,
    liveOutput: String
) {
    Column(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(22.dp))
            .background(Panel.copy(alpha = 0.90f))
            .border(1.dp, accentColor.copy(alpha = 0.45f), RoundedCornerShape(22.dp))
            .padding(14.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            StatusPill(
                text = when (phase) {
                    VoicePhase.LISTENING -> "聆听中"
                    VoicePhase.TRANSCRIBING -> "离线识别中"
                    VoicePhase.TRANSLATING -> "正在流式翻译"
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
                fontSize = 18.sp,
                lineHeight = 26.sp,
                fontWeight = FontWeight.Medium
            )
        }
    }
}

@Composable
private fun ConversationBubble(
    turn: ConversationTurn,
    onReplay: () -> Unit,
    onCopy: () -> Unit,
    onRetranslateOpposite: () -> Unit,
    onToggleCyrillic: () -> Unit,
    onFullscreen: () -> Unit
) {
    val isMine = turn.side == SpeakerSide.MINE
    val accent = if (isMine) Mint else Sky
    val hasUzbek = turn.sourceLang == "uz" || turn.targetLang == "uz"
    val shownSource = if (turn.sourceLang == "uz" && turn.showCyrillic) {
        UzbekTransliterator.toCyrillic(turn.sourceText)
    } else {
        turn.sourceText
    }
    val shownTarget = displayTurnTarget(turn)

    val bubbleShape = RoundedCornerShape(
        topStart = 22.dp,
        topEnd = 22.dp,
        bottomStart = if (isMine) 22.dp else 6.dp,
        bottomEnd = if (isMine) 6.dp else 22.dp
    )

    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = if (isMine) Arrangement.End else Arrangement.Start
    ) {
        Column(
            Modifier
                .widthIn(max = 330.dp)
                .fillMaxWidth(0.92f)
                .tactile25DSurface(
                    shape = bubbleShape,
                    accentGlow = accent,
                    elevation = 12.dp
                )
                .clickable(onClick = onFullscreen)
                .padding(14.dp)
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
            Spacer(Modifier.height(8.dp))
            Text(
                text = shownTarget,
                color = TextMain,
                fontSize = 18.sp,
                lineHeight = 26.sp,
                fontWeight = FontWeight.SemiBold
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
                Icon(
                    Icons.Filled.SwapHoriz,
                    contentDescription = "反向重译",
                    tint = TextDim,
                    modifier = Modifier
                        .size(28.dp)
                        .clip(CircleShape)
                        .clickable(onClick = onRetranslateOpposite)
                        .padding(4.dp)
                )
                if (hasUzbek) {
                    Text(
                        text = if (turn.showCyrillic) "拉丁" else "西里尔",
                        color = accent,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Medium,
                        modifier = Modifier
                            .clip(CircleShape)
                            .background(accent.copy(alpha = 0.14f))
                            .clickable(onClick = onToggleCyrillic)
                            .padding(horizontal = 10.dp, vertical = 6.dp)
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
                .padding(top = 10.dp)
                .clip(RoundedCornerShape(16.dp))
                .background(Panel.copy(alpha = 0.94f))
                .border(1.dp, Mint.copy(alpha = 0.35f), RoundedCornerShape(16.dp))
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
                        .clip(CircleShape)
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
        Box(Modifier.fillMaxSize()) {
            AmbientAuroraBackdrop(
                accentColor = accent,
                intensity = 0.18f,
                modifier = Modifier.fillMaxSize()
            )
            Column(
                Modifier
                    .fillMaxSize()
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
                            .size(42.dp)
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
                        fontSize = 34.sp,
                        lineHeight = 46.sp,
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
}

private fun displayTurnTarget(turn: ConversationTurn): String =
    if (turn.targetLang == "uz" && turn.showCyrillic) {
        UzbekTransliterator.toCyrillic(turn.targetText)
    } else {
        turn.targetText
    }
