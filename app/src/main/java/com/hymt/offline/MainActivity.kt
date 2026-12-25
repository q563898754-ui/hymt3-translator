package com.hymt.offline

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import android.view.WindowManager
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.Translate
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import com.hymt.offline.data.AsrModelType
import com.hymt.offline.data.Languages
import com.hymt.offline.ui.HyMtTheme
import com.hymt.offline.ui.LanguageSheet
import com.hymt.offline.ui.Mint
import com.hymt.offline.ui.ModelSetupScreen
import com.hymt.offline.ui.Panel
import com.hymt.offline.ui.PanelStroke
import com.hymt.offline.ui.SettingsScreen
import com.hymt.offline.ui.TextFaint
import com.hymt.offline.ui.TranslateScreen
import com.hymt.offline.ui.VoiceScreen

class MainActivity : ComponentActivity() {

    private val vm: AppViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        handleShareIntent(intent)
        setContent {
            HyMtTheme {
                RootScreen(vm, this)
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handleShareIntent(intent)
    }

    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        vm.onTrimMemory(level)
    }

    private fun handleShareIntent(intent: Intent?) {
        if (intent?.action == Intent.ACTION_SEND && intent.type == "text/plain") {
            intent.getStringExtra(Intent.EXTRA_TEXT)?.let { vm.setSharedText(it) }
        }
    }
}

@Composable
private fun RootScreen(vm: AppViewModel, activity: ComponentActivity) {
    val state by vm.state.collectAsState()
    val context = LocalContext.current
    var tab by remember { mutableIntStateOf(0) }
    var showSettings by remember { mutableStateOf(false) }

    // 设置页按系统返回键返回主界面，不直接退出 App
    BackHandler(enabled = showSettings) {
        showSettings = false
    }

    // 语音对讲进行期间保持屏幕常亮，防止手机锁屏打断对话
    val keepScreenOn = state.voicePhase != VoicePhase.IDLE || state.listening || state.speaking
    DisposableEffect(keepScreenOn) {
        if (keepScreenOn) {
            activity.window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        } else {
            activity.window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        }
        onDispose {
            activity.window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        }
    }

    val importLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri: Uri? ->
        if (uri != null) vm.importModel(uri)
    }

    var pendingTextMicStart by remember { mutableStateOf(false) }
    var pendingVoiceSide by remember { mutableStateOf<SpeakerSide?>(null) }
    var showPermDialog by remember { mutableStateOf(false) }
    var micGranted by remember { mutableStateOf(hasMic(context)) }

    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                micGranted = hasMic(context)
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    val micLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { granted: Boolean ->
        micGranted = granted
        if (granted) {
            val side = pendingVoiceSide
            if (side != null) {
                pendingVoiceSide = null
                vm.toggleVoiceTurn(side)
            } else if (pendingTextMicStart) {
                pendingTextMicStart = false
                val locale = Languages.of(state.sourceLang)?.localeTag ?: "zh-CN"
                vm.toggleListening(locale)
            }
        } else {
            pendingTextMicStart = false
            pendingVoiceSide = null
            showPermDialog = true
        }
    }

    val onTextMic: () -> Unit = {
        val locale = Languages.of(state.sourceLang)?.localeTag ?: "zh-CN"
        if (micGranted) {
            vm.toggleListening(locale)
        } else {
            pendingTextMicStart = true
            micLauncher.launch(Manifest.permission.RECORD_AUDIO)
        }
    }

    val onVoiceTurn: (SpeakerSide) -> Unit = { side ->
        if (micGranted) {
            vm.toggleVoiceTurn(side)
        } else {
            pendingVoiceSide = side
            micLauncher.launch(Manifest.permission.RECORD_AUDIO)
        }
    }

    LaunchedEffect(tab) {
        if (tab == 1 && !hasMic(context)) {
            pendingTextMicStart = false
            pendingVoiceSide = null
            micLauncher.launch(Manifest.permission.RECORD_AUDIO)
        }
    }

    LaunchedEffect(state.message) {
        val message = state.message
        if (message != null) {
            Toast.makeText(context, message, Toast.LENGTH_SHORT).show()
            vm.consumeMessage()
        }
    }

    val missingTtsPack = state.missingTtsPack
    if (missingTtsPack != null) {
        AlertDialog(
            onDismissRequest = vm::dismissMissingTtsPack,
            title = { Text("下载内置离线语音包") },
            text = {
                Text(
                    "内置离线朗读不依赖手机系统语音引擎。下载「${missingTtsPack.title}」（约 ${missingTtsPack.approxMb} MB）后即可离线自动朗读。"
                )
            },
            confirmButton = {
                TextButton(onClick = { vm.downloadTtsPack(missingTtsPack) }) {
                    Text("立即下载")
                }
            },
            dismissButton = {
                TextButton(onClick = vm::dismissMissingTtsPack) {
                    Text("稍后")
                }
            }
        )
    }

    val speechIssue = state.speechIssue
    if (speechIssue != null) {
        AlertDialog(
            onDismissRequest = vm::dismissSpeechIssue,
            title = { Text("语音朗读不可用") },
            text = {
                Column {
                    Text(speechIssue)
                    Text(
                        text = "用英语语音近似朗读",
                        color = MaterialTheme.colorScheme.primary,
                        modifier = Modifier
                            .clickable { vm.speakWithEnglishFallback() }
                            .padding(top = 12.dp)
                    )
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    vm.dismissSpeechIssue()
                    openTtsSettings(context)
                }) {
                    Text("打开语音设置")
                }
            },
            dismissButton = {
                TextButton(onClick = vm::dismissSpeechIssue) {
                    Text("知道了")
                }
            }
        )
    }

    if (state.needAsrSetup) {
        AlertDialog(
            onDismissRequest = vm::dismissAsrSetup,
            title = { Text("下载本地离线语音模型") },
            text = {
                Column {
                    Text(
                        "内置 sherpa-onnx 离线识别直接读取麦克风，不依赖手机系统语音服务。两个模型都安装后将按语种自动调度："
                    )
                    Spacer(Modifier.height(10.dp))
                    Text(
                        text = "• SenseVoice-Small（约 228 MB）：中/英/日/韩/粤极速识别（推荐）",
                        fontSize = 13.sp
                    )
                    Spacer(Modifier.height(4.dp))
                    Text(
                        text = "• Whisper Base（约 153 MB）：支持含乌兹别克语在内的 99 种语言",
                        fontSize = 13.sp
                    )
                    Text(
                        text = "下载 Whisper Base（含乌兹别克语）",
                        color = MaterialTheme.colorScheme.primary,
                        modifier = Modifier
                            .clickable { vm.downloadAsrModel(AsrModelType.WHISPER_BASE) }
                            .padding(top = 12.dp)
                    )
                }
            },
            confirmButton = {
                TextButton(onClick = { vm.downloadAsrModel(AsrModelType.SENSE_VOICE) }) {
                    Text("下载 SenseVoice（推荐）")
                }
            },
            dismissButton = {
                TextButton(onClick = vm::dismissAsrSetup) {
                    Text("稍后")
                }
            }
        )
    }

    if (showPermDialog) {
        AlertDialog(
            onDismissRequest = { showPermDialog = false },
            title = { Text("需要麦克风权限") },
            text = {
                Text("语音输入必须使用麦克风。如果系统设置里已经允许，仍然提示无权限，通常是隐私保护（空白通行证）在拦截，需要在权限设置里改为「允许」。")
            },
            confirmButton = {
                TextButton(onClick = {
                    showPermDialog = false
                    openAppSettings(context)
                }) {
                    Text("去设置")
                }
            },
            dismissButton = {
                TextButton(onClick = { showPermDialog = false }) {
                    Text("取消")
                }
            }
        )
    }

    Box(Modifier.fillMaxSize()) {
        when {
            state.modelStatus !is ModelStatus.Ready -> {
                ModelSetupScreen(
                    status = state.modelStatus,
                    freeSpaceGb = state.freeSpaceGb,
                    onDownload = vm::downloadModel,
                    onCancelDownload = vm::cancelModelPrepare,
                    onImport = { importLauncher.launch(arrayOf("*/*")) },
                    onDelete = vm::deleteModel,
                    onClose = null
                )
            }

            showSettings -> {
                SettingsScreen(
                    state = state,
                    onBack = { showSettings = false },
                    onToggleAutoSpeak = vm::toggleAutoSpeak,
                    onDownloadTtsPack = vm::downloadTtsPack,
                    onCancelTtsDownload = vm::cancelTtsDownload,
                    onDeleteTtsPack = vm::deleteTtsPack,
                    onToggleUseLocalAsr = vm::toggleUseLocalAsr,
                    onSelectAsrModel = vm::selectAsrModel,
                    onCancelAsrDownload = vm::cancelAsrDownload,
                    onDeleteAsrModel = vm::deleteAsrModel,
                    onUseHistory = { item ->
                        vm.useHistory(item)
                        showSettings = false
                    },
                    onClearHistory = vm::clearHistory,
                    onDeleteModel = vm::deleteModel,
                    micGranted = micGranted,
                    asrServices = queryServices(context, "android.speech.RecognitionService"),
                    ttsEngines = queryServices(context, "android.intent.action.TTS_SERVICE"),
                    onOpenAppSettings = { openAppSettings(context) }
                )
            }

            else -> {
                val (mineLang, partnerLang) = vm.voicePairLanguages()
                Column(Modifier.fillMaxSize()) {
                    Box(Modifier.weight(1f)) {
                        if (tab == 0) {
                            TranslateScreen(
                                state = state,
                                onSourceChange = vm::onSourceTextChange,
                                onTranslate = vm::translate,
                                onCancel = vm::cancelTranslate,
                                onSwap = vm::swapLanguages,
                                onPickSource = { vm.openPicker(PickerTarget.SOURCE) },
                                onPickTarget = { vm.openPicker(PickerTarget.TARGET) },
                                onMic = onTextMic,
                                onSpeak = vm::speakOutput,
                                onStopSpeak = vm::stopSpeaking,
                                onToggleAutoSpeak = vm::toggleAutoSpeak,
                                onClear = vm::clearSource,
                                onOpenSettings = { showSettings = true }
                            )
                        } else {
                            VoiceScreen(
                                state = state,
                                mineLangCode = mineLang,
                                partnerLangCode = partnerLang,
                                micGranted = micGranted,
                                consumePeakRms = vm::consumeMicPeakRms,
                                onVoiceTurn = onVoiceTurn,
                                onRequestMicPermission = {
                                    micLauncher.launch(Manifest.permission.RECORD_AUDIO)
                                },
                                onStopSpeaking = vm::stopSpeaking,
                                onReplayTurn = vm::replayTurn,
                                onToggleCyrillic = vm::toggleTurnCyrillic,
                                onClearTurns = vm::clearVoiceTurns,
                                onCancelAsrDownload = vm::cancelAsrDownload,
                                onCancelTtsDownload = vm::cancelTtsDownload,
                                onSwap = vm::swapLanguages,
                                onPickSource = { vm.openPicker(PickerTarget.SOURCE) },
                                onPickTarget = { vm.openPicker(PickerTarget.TARGET) },
                                onOpenSettings = { showSettings = true }
                            )
                        }
                    }
                    BottomBar(tab) { tab = it }
                }
            }
        }

        val picker = state.picker
        if (picker != null) {
            LanguageSheet(
                title = if (picker == PickerTarget.SOURCE) "选择原文语言" else "选择译文语言",
                selected = if (picker == PickerTarget.SOURCE) state.sourceLang else state.targetLang,
                allowAuto = picker == PickerTarget.SOURCE,
                onSelect = vm::selectLanguage,
                onDismiss = vm::closePicker
            )
        }
    }
}

@Composable
private fun BottomBar(selected: Int, onSelect: (Int) -> Unit) {
    Column(
        Modifier
            .fillMaxWidth()
            .background(Panel)
    ) {
        Box(
            Modifier
                .fillMaxWidth()
                .height(1.dp)
                .background(PanelStroke)
        )
        // 先应用 navigationBarsPadding 再设固定高度，避免三键导航手机上标签被压扁
        Row(
            Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .height(60.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            BottomTab("文本", Icons.Filled.Translate, selected == 0) { onSelect(0) }
            BottomTab("对讲", Icons.Filled.Mic, selected == 1) { onSelect(1) }
        }
    }
}

@Composable
private fun RowScope.BottomTab(
    label: String,
    icon: ImageVector,
    selected: Boolean,
    onClick: () -> Unit
) {
    Column(
        Modifier
            .weight(1f)
            .fillMaxHeight()
            .clickable(onClick = onClick),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center
    ) {
        Icon(
            icon,
            contentDescription = label,
            tint = if (selected) Mint else TextFaint,
            modifier = Modifier.size(21.dp)
        )
        Spacer(Modifier.height(3.dp))
        Text(
            text = label,
            color = if (selected) Mint else TextFaint,
            fontSize = 11.sp
        )
    }
}

private fun openTtsSettings(context: Context) {
    val candidates = listOf(
        Intent("com.android.settings.TTS_SETTINGS"),
        Intent("com.android.settings.TEXT_TO_SPEECH_SETTINGS"),
        Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS),
        Intent(Settings.ACTION_SETTINGS)
    )
    for (intent in candidates) {
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        val opened = runCatching { context.startActivity(intent) }.isSuccess
        if (opened) return
    }
    Toast.makeText(
        context,
        "打不开语音设置，请手动在「设置」里搜索“文字转语音”",
        Toast.LENGTH_LONG
    ).show()
}

private fun hasMic(context: Context): Boolean =
    ContextCompat.checkSelfPermission(
        context, Manifest.permission.RECORD_AUDIO
    ) == PackageManager.PERMISSION_GRANTED

private fun queryServices(context: Context, action: String): List<String> =
    runCatching {
        context.packageManager.queryIntentServices(Intent(action), 0)
            .mapNotNull { it.serviceInfo?.packageName }
            .distinct()
    }.getOrDefault(emptyList())

private fun openAppSettings(context: Context) {
    val intent = Intent(
        Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
        Uri.parse("package:" + context.packageName)
    )
    intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    runCatching { context.startActivity(intent) }
        .onFailure { Toast.makeText(context, "打不开应用设置", Toast.LENGTH_SHORT).show() }
}
