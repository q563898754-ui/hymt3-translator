package com.hymt.offline.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.hymt.offline.AsrDownloadState
import com.hymt.offline.ModelStatus
import com.hymt.offline.TtsDownloadState
import com.hymt.offline.UiState
import com.hymt.offline.data.AsrModelType
import com.hymt.offline.data.HistoryItem
import com.hymt.offline.data.TtsVoicePack

@Composable
fun SettingsScreen(
    state: UiState,
    onBack: () -> Unit,
    onToggleAutoSpeak: () -> Unit,
    onDownloadTtsPack: (TtsVoicePack) -> Unit,
    onCancelTtsDownload: () -> Unit,
    onDeleteTtsPack: (TtsVoicePack) -> Unit,
    onToggleUseLocalAsr: () -> Unit,
    onSelectAsrModel: (AsrModelType) -> Unit,
    onCancelAsrDownload: () -> Unit,
    onDeleteAsrModel: (AsrModelType) -> Unit,
    onUseHistory: (HistoryItem) -> Unit,
    onClearHistory: () -> Unit,
    onDeleteModel: () -> Unit,
    micGranted: Boolean,
    asrServices: List<String>,
    ttsEngines: List<String>,
    onOpenAppSettings: () -> Unit
) {
    var pendingConfirm by remember { mutableStateOf<Pair<String, () -> Unit>?>(null) }

    pendingConfirm?.let { (desc, action) ->
        AlertDialog(
            onDismissRequest = { pendingConfirm = null },
            title = { Text("确认删除") },
            text = { Text(desc) },
            confirmButton = {
                TextButton(onClick = {
                    pendingConfirm = null
                    action()
                }) {
                    Text("确认删除", color = Danger)
                }
            },
            dismissButton = {
                TextButton(onClick = { pendingConfirm = null }) {
                    Text("取消")
                }
            }
        )
    }

    Box(Modifier.fillMaxSize()) {
        AmbientAuroraBackdrop(
            accentColor = Mint,
            intensity = 0.14f,
            modifier = Modifier.fillMaxSize()
        )
        Column(
            Modifier
                .fillMaxSize()
                .windowInsetsPadding(WindowInsets.safeDrawing)
        ) {
            Row(
                Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 14.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Box(
                    Modifier
                        .size(40.dp)
                        .tactile25DSurface(shape = CircleShape, elevation = 10.dp)
                        .clickable(onClick = onBack),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        Icons.AutoMirrored.Filled.ArrowBack,
                        contentDescription = "返回",
                        tint = TextMain,
                        modifier = Modifier.size(19.dp)
                    )
                }
                Spacer(Modifier.width(12.dp))
                Text("设置", style = MaterialTheme.typography.titleLarge)
                Spacer(Modifier.weight(1f))
                ZrcBrandLogo(size = 28.dp)
            }

        Column(
            Modifier
                .weight(1f)
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp)
                .padding(bottom = 20.dp)
        ) {
            SettingsCard {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(
                            text = "自动朗读译文",
                            color = TextMain,
                            fontSize = 15.sp,
                            fontWeight = FontWeight.Medium
                        )
                        Spacer(Modifier.height(3.dp))
                        Text(
                            text = "译文生成后自动用目标语言读出来",
                            color = TextFaint,
                            fontSize = 11.sp
                        )
                    }
                    Switch(
                        checked = state.autoSpeak,
                        onCheckedChange = { onToggleAutoSpeak() },
                        colors = SwitchDefaults.colors(
                            checkedThumbColor = Color(0xFF032018),
                            checkedTrackColor = Mint,
                            uncheckedThumbColor = TextDim,
                            uncheckedTrackColor = PanelTop
                        )
                    )
                }
                Spacer(Modifier.height(10.dp))
                Text(
                    text = "内置离线朗读语音包（下载后完全离线朗读，不依赖手机系统 TTS）：",
                    color = TextFaint,
                    fontSize = 11.sp,
                    lineHeight = 16.sp
                )
                Spacer(Modifier.height(8.dp))
                TtsVoicePack.entries.forEachIndexed { idx, pack ->
                    if (idx > 0) Spacer(Modifier.height(10.dp))
                    TtsPackRow(
                        pack = pack,
                        installed = pack in state.installedTtsPacks,
                        download = state.ttsDownload?.takeIf { it.pack == pack },
                        anyDownloading = state.ttsDownload != null,
                        onDownload = { onDownloadTtsPack(pack) },
                        onCancel = onCancelTtsDownload,
                        onDelete = {
                            pendingConfirm = "确定删除离线语音包「${pack.title}」吗？删除后需重新下载才能离线朗读。" to {
                                onDeleteTtsPack(pack)
                            }
                        }
                    )
                }
            }

            Spacer(Modifier.height(12.dp))

            SettingsCard {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(
                            text = "内置离线语音识别",
                            color = TextMain,
                            fontSize = 15.sp,
                            fontWeight = FontWeight.Medium
                        )
                        Spacer(Modifier.height(3.dp))
                        Text(
                            text = "直接录音本地识别；两个模型都下载后将按说话语种自动路由，无需手动切换",
                            color = TextFaint,
                            fontSize = 11.sp
                        )
                    }
                    Switch(
                        checked = state.useLocalAsr,
                        onCheckedChange = { onToggleUseLocalAsr() },
                        colors = SwitchDefaults.colors(
                            checkedThumbColor = Color(0xFF032018),
                            checkedTrackColor = Mint,
                            uncheckedThumbColor = TextDim,
                            uncheckedTrackColor = PanelTop
                        )
                    )
                }
                Spacer(Modifier.height(12.dp))
                AsrModelType.entries.forEachIndexed { idx, type ->
                    if (idx > 0) Spacer(Modifier.height(10.dp))
                    AsrModelRow(
                        type = type,
                        installed = type in state.installedAsrModels,
                        active = state.useLocalAsr && state.activeAsrModel == type,
                        download = state.asrDownload?.takeIf { it.type == type },
                        anyDownloading = state.asrDownload != null,
                        onSelect = { onSelectAsrModel(type) },
                        onCancel = onCancelAsrDownload,
                        onDelete = {
                            pendingConfirm = "确定删除本地语音识别模型「${type.title}」吗？" to {
                                onDeleteAsrModel(type)
                            }
                        }
                    )
                }
            }

            Spacer(Modifier.height(12.dp))

            SettingsCard {
                Text(
                    text = "翻译模型",
                    color = TextDim,
                    fontSize = 12.sp,
                    letterSpacing = 1.sp
                )
                Spacer(Modifier.height(8.dp))
                Text(
                    text = "Hy-MT3-1.8B · Q4_K_M（1.35 GB）",
                    color = TextMain,
                    fontSize = 14.sp
                )
                Spacer(Modifier.height(4.dp))
                Text(
                    text = when (state.modelStatus) {
                        is ModelStatus.Ready -> "已加载，可离线翻译"
                        is ModelStatus.Loading -> "正在加载权重…"
                        is ModelStatus.Missing -> "未安装"
                        is ModelStatus.Downloading -> "下载中"
                        is ModelStatus.Copying -> "导入中"
                        is ModelStatus.Failed -> "加载失败"
                    },
                    color = TextFaint,
                    fontSize = 11.sp
                )
                Spacer(Modifier.height(12.dp))
                Text(
                    text = "删除模型（会清空 1.35 GB 缓存）",
                    color = Danger,
                    fontSize = 12.sp,
                    modifier = Modifier
                        .clip(ChipShape)
                        .clickable {
                            pendingConfirm = "确定删除 1.35 GB 的 Hy-MT3 翻译模型吗？删除后需重新下载才能翻译。" to onDeleteModel
                        }
                        .padding(vertical = 6.dp, horizontal = 2.dp)
                )
            }

            Spacer(Modifier.height(12.dp))

            SettingsCard {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = "翻译记录",
                        color = TextDim,
                        fontSize = 12.sp,
                        letterSpacing = 1.sp
                    )
                    Spacer(Modifier.weight(1f))
                    if (state.history.isNotEmpty()) {
                        Text(
                            text = "清空",
                            color = TextFaint,
                            fontSize = 11.sp,
                            modifier = Modifier
                                .clip(ChipShape)
                                .clickable {
                                    pendingConfirm = "确定清空全部翻译记录吗？" to onClearHistory
                                }
                                .padding(horizontal = 8.dp, vertical = 4.dp)
                        )
                    }
                }
                Spacer(Modifier.height(6.dp))
                if (state.history.isEmpty()) {
                    Text("暂无记录", color = TextFaint, fontSize = 12.sp)
                } else {
                    state.history.forEach { item ->
                        HistoryRow(item) { onUseHistory(item) }
                    }
                }
            }

            Spacer(Modifier.height(12.dp))

            SettingsCard {
                Text(
                    text = "诊断信息",
                    color = TextDim,
                    fontSize = 12.sp,
                    letterSpacing = 1.sp
                )
                Spacer(Modifier.height(8.dp))
                DiagRow(
                    label = "当前识别方式",
                    value = if (state.useLocalAsr) {
                        val ready = state.activeAsrModel in state.installedAsrModels
                        "内置离线 · ${state.activeAsrModel.title}" + if (ready) "（就绪）" else "（未下载）"
                    } else {
                        "系统语音服务"
                    },
                    actionLabel = null,
                    action = null
                )
                DiagRow(
                    label = "麦克风权限",
                    value = if (micGranted) "已授权" else "未授权",
                    actionLabel = if (micGranted) null else "去设置",
                    action = onOpenAppSettings
                )
                DiagRow(
                    label = "语音识别服务",
                    value = if (asrServices.isEmpty()) "0 个（系统未提供）" else "${asrServices.size} 个",
                    actionLabel = null,
                    action = null
                )
                if (asrServices.isNotEmpty()) ServiceList(asrServices)
                Spacer(Modifier.height(6.dp))
                DiagRow(
                    label = "语音引擎",
                    value = if (ttsEngines.isEmpty()) "0 个" else "${ttsEngines.size} 个",
                    actionLabel = null,
                    action = null
                )
                if (ttsEngines.isNotEmpty()) ServiceList(ttsEngines)
            }
        }
        }
    }
}

@Composable
private fun TtsPackRow(
    pack: TtsVoicePack,
    installed: Boolean,
    download: TtsDownloadState?,
    anyDownloading: Boolean,
    onDownload: () -> Unit,
    onCancel: () -> Unit,
    onDelete: () -> Unit
) {
    Column(
        Modifier
            .fillMaxWidth()
            .recessed25DWell(ChipShape)
            .padding(11.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(
                    text = pack.title,
                    color = TextMain,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Medium
                )
                Spacer(Modifier.height(2.dp))
                Text(
                    text = pack.subtitle,
                    color = TextFaint,
                    fontSize = 11.sp
                )
            }
            Spacer(Modifier.width(8.dp))
            when {
                download != null -> {
                    Text(
                        text = "取消",
                        color = Danger,
                        fontSize = 12.sp,
                        modifier = Modifier
                            .clip(ChipShape)
                            .clickable(onClick = onCancel)
                            .padding(horizontal = 8.dp, vertical = 4.dp)
                    )
                }

                installed -> {
                    Text(
                        text = "已就绪",
                        color = Mint,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Medium,
                        modifier = Modifier.padding(horizontal = 6.dp)
                    )
                    Text(
                        text = "删除",
                        color = Danger,
                        fontSize = 11.sp,
                        modifier = Modifier
                            .clip(ChipShape)
                            .clickable(onClick = onDelete)
                            .padding(horizontal = 6.dp, vertical = 4.dp)
                    )
                }

                else -> {
                    Text(
                        text = "下载",
                        color = if (anyDownloading) TextFaint else Mint,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Medium,
                        modifier = Modifier
                            .clip(ChipShape)
                            .clickable(enabled = !anyDownloading, onClick = onDownload)
                            .padding(horizontal = 8.dp, vertical = 4.dp)
                    )
                }
            }
        }
        if (download != null) {
            Spacer(Modifier.height(8.dp))
            val fraction = if (download.total > 0) {
                (download.done.toFloat() / download.total.toFloat()).coerceIn(0f, 1f)
            } else {
                0f
            }
            LinearProgressIndicator(
                progress = { fraction },
                modifier = Modifier
                    .fillMaxWidth()
                    .height(4.dp)
                    .clip(ChipShape),
                color = Mint,
                trackColor = Panel
            )
            Spacer(Modifier.height(4.dp))
            val doneMb = download.done / 1_000_000.0
            val totalMb = if (download.total > 0) download.total / 1_000_000.0 else pack.approxMb.toDouble()
            Text(
                text = String.format(
                    java.util.Locale.US,
                    "下载中 %.0f%%（%.1f / %.0f MB）",
                    fraction * 100f,
                    doneMb,
                    totalMb
                ),
                color = TextDim,
                fontSize = 10.sp
            )
        }
    }
}

@Composable
private fun AsrModelRow(
    type: AsrModelType,
    installed: Boolean,
    active: Boolean,
    download: AsrDownloadState?,
    anyDownloading: Boolean,
    onSelect: () -> Unit,
    onCancel: () -> Unit,
    onDelete: () -> Unit
) {
    Column(
        Modifier
            .fillMaxWidth()
            .recessed25DWell(ChipShape)
            .padding(11.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(
                    text = type.title,
                    color = TextMain,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Medium
                )
                Spacer(Modifier.height(2.dp))
                Text(
                    text = type.subtitle,
                    color = TextFaint,
                    fontSize = 11.sp
                )
            }
            Spacer(Modifier.width(8.dp))
            when {
                download != null -> {
                    Text(
                        text = "取消",
                        color = Danger,
                        fontSize = 12.sp,
                        modifier = Modifier
                            .clip(ChipShape)
                            .clickable(onClick = onCancel)
                            .padding(horizontal = 8.dp, vertical = 4.dp)
                    )
                }

                installed && active -> {
                    Text(
                        text = "使用中",
                        color = Mint,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Medium,
                        modifier = Modifier.padding(horizontal = 6.dp)
                    )
                    Text(
                        text = "删除",
                        color = Danger,
                        fontSize = 11.sp,
                        modifier = Modifier
                            .clip(ChipShape)
                            .clickable(onClick = onDelete)
                            .padding(horizontal = 6.dp, vertical = 4.dp)
                    )
                }

                installed -> {
                    Text(
                        text = "切换",
                        color = Mint,
                        fontSize = 12.sp,
                        modifier = Modifier
                            .clip(ChipShape)
                            .clickable(onClick = onSelect)
                            .padding(horizontal = 8.dp, vertical = 4.dp)
                    )
                    Text(
                        text = "删除",
                        color = Danger,
                        fontSize = 11.sp,
                        modifier = Modifier
                            .clip(ChipShape)
                            .clickable(onClick = onDelete)
                            .padding(horizontal = 6.dp, vertical = 4.dp)
                    )
                }

                else -> {
                    Text(
                        text = "下载",
                        color = if (anyDownloading) TextFaint else Mint,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Medium,
                        modifier = Modifier
                            .clip(ChipShape)
                            .clickable(enabled = !anyDownloading, onClick = onSelect)
                            .padding(horizontal = 8.dp, vertical = 4.dp)
                    )
                }
            }
        }
        if (download != null) {
            Spacer(Modifier.height(8.dp))
            val fraction = if (download.total > 0) {
                (download.done.toFloat() / download.total.toFloat()).coerceIn(0f, 1f)
            } else {
                0f
            }
            LinearProgressIndicator(
                progress = { fraction },
                modifier = Modifier
                    .fillMaxWidth()
                    .height(4.dp)
                    .clip(ChipShape),
                color = Mint,
                trackColor = Panel
            )
            Spacer(Modifier.height(4.dp))
            val doneMb = download.done / 1_000_000.0
            val totalMb = if (download.total > 0) download.total / 1_000_000.0 else type.approxMb.toDouble()
            Text(
                text = String.format(
                    java.util.Locale.US,
                    "下载中 %.0f%%（%.1f / %.0f MB）",
                    fraction * 100f,
                    doneMb,
                    totalMb
                ),
                color = TextDim,
                fontSize = 10.sp
            )
        }
    }
}

@Composable
private fun SettingsCard(content: @Composable ColumnScope.() -> Unit) {
    Column(
        Modifier
            .fillMaxWidth()
            .tactile25DSurface(shape = PanelShape, elevation = 12.dp)
            .padding(16.dp),
        content = content
    )
}

@Composable
private fun HistoryRow(item: HistoryItem, onClick: () -> Unit) {
    Column(
        Modifier
            .fillMaxWidth()
            .clip(ChipShape)
            .clickable(onClick = onClick)
            .padding(vertical = 8.dp)
    ) {
        Row {
            Text(
                text = item.source,
                color = TextDim,
                fontSize = 12.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f)
            )
            Spacer(Modifier.width(10.dp))
            Text(
                text = item.target,
                color = TextMain,
                fontSize = 12.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f)
            )
        }
    }
}

@Composable
private fun DiagRow(label: String, value: String, actionLabel: String?, action: (() -> Unit)?) {
    Row(
        Modifier
            .fillMaxWidth()
            .padding(vertical = 3.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(label, color = TextDim, fontSize = 12.sp)
        Spacer(Modifier.weight(1f))
        if (actionLabel != null && action != null) {
            Text(
                text = value + " · " + actionLabel,
                color = Mint,
                fontSize = 12.sp,
                modifier = Modifier
                    .clip(ChipShape)
                    .clickable(onClick = action)
                    .padding(horizontal = 6.dp, vertical = 2.dp)
            )
        } else {
            Text(value, color = TextMain, fontSize = 12.sp)
        }
    }
}

@Composable
private fun ServiceList(items: List<String>) {
    Text(
        text = items.joinToString("\n"),
        color = TextFaint,
        fontSize = 10.sp,
        lineHeight = 14.sp
    )
}
