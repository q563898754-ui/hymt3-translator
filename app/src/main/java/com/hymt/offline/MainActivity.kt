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
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.isImeVisible
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.AlertDialog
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import com.hymt.offline.data.AsrModelType
import com.hymt.offline.data.Languages
import com.hymt.offline.ui.FloatingPillNav
import com.hymt.offline.ui.HyMtTheme
import com.hymt.offline.ui.LanguageSheet
import com.hymt.offline.ui.ModelSetupScreen
import com.hymt.offline.ui.SettingsScreen
import com.hymt.offline.ui.TranslateScreen
import com.hymt.offline.ui.VoiceScreen

class MainActivity : ComponentActivity() {

    private val vm: AppViewModel by viewModels()
    private val shareEventTick = mutableIntStateOf(0)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        handleShareIntent(intent)
        setContent {
            HyMtTheme {
                RootScreen(vm, this, shareEventTick.intValue)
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
            intent.getStringExtra(Intent.EXTRA_TEXT)?.let {
                vm.setSharedText(it)
                shareEventTick.intValue += 1
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun RootScreen(vm: AppViewModel, activity: ComponentActivity, shareTick: Int) {
    val state by vm.state.collectAsState()
    val context = LocalContext.current
    // v1.0 默认首页为「对讲」(0)，「文本」在右侧(1)
    var tab by remember { mutableIntStateOf(0) }
    var showSettings by remember { mutableStateOf(false) }
    val imeVisible = WindowInsets.isImeVisible

    // 收到系统分享文本时自动切到「文本」页并关闭设置
    LaunchedEffect(shareTick) {
        if (shareTick > 0) {
            tab = 1
            showSettings = false
        }
    }

    // 设置页按系统返回键返回主界面，不直接退出 App
    BackHandler(enabled = showSettings) {
        showSettings = false
    }

    // 语音对讲或无限连续对话进行期间保持屏幕常亮，防止锁屏打断
    val keepScreenOn = state.continuousActive || state.voicePhase != VoicePhase.IDLE || state.listening || state.speaking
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
    var pendingContinuousStart by remember { mutableStateOf(false) }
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
            if (pendingContinuousStart) {
                pendingContinuousStart = false
                vm.toggleContinuousConversation()
            } else if (side != null) {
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
            pendingContinuousStart = false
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

    val onToggleContinuous: () -> Unit = {
        if (micGranted) {
            vm.toggleContinuousConversation()
        } else {
            pendingContinuousStart = true
            micLauncher.launch(Manifest.permission.RECORD_AUDIO)
        }
    }

    LaunchedEffect(tab) {
        if (tab == 0 && !hasMic(context)) {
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
                        text = "• Whisper Small 高精度（约 358 MB）：支持含乌兹别克语在内的 99 种语言",
                        fontSize = 13.sp
                    )
                    Text(
                        text = "下载 Whisper Small（含乌兹别克语）",
                        color = MaterialTheme.colorScheme.primary,
                        modifier = Modifier
                            .clickable { vm.downloadAsrModel(AsrModelType.WHISPER_SMALL) }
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
                        tab = 1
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
                Box(Modifier.fillMaxSize()) {
                    AnimatedContent(
                        targetState = tab,
                        transitionSpec = {
                            fadeIn(tween(200)) togetherWith fadeOut(tween(150))
                        },
                        label = "root-tab-switch",
                        modifier = Modifier.fillMaxSize()
                    ) { currentTab ->
                        if (currentTab == 0) {
                            VoiceScreen(
                                state = state,
                                mineLangCode = mineLang,
                                partnerLangCode = partnerLang,
                                micGranted = micGranted,
                                consumePeakRms = vm::consumeMicPeakRms,
                                onVoiceTurn = onVoiceTurn,
                                onToggleContinuous = onToggleContinuous,
                                onToggleContinuousMute = vm::toggleContinuousMuteSpeak,
                                onSetContinuousTarget = vm::setContinuousTarget,
                                onRequestMicPermission = {
                                    micLauncher.launch(Manifest.permission.RECORD_AUDIO)
                                },
                                onStopSpeaking = vm::stopSpeaking,
                                onReplayTurn = vm::replayTurn,
                                onRetranslateOpposite = vm::retranslateTurnOpposite,
                                onToggleCyrillic = vm::toggleTurnCyrillic,
                                onClearTurns = vm::clearVoiceTurns,
                                onCancelAsrDownload = vm::cancelAsrDownload,
                                onCancelTtsDownload = vm::cancelTtsDownload,
                                onSwap = vm::swapLanguages,
                                onPickSource = { vm.openPicker(PickerTarget.SOURCE) },
                                onPickTarget = { vm.openPicker(PickerTarget.TARGET) },
                                onOpenSettings = { showSettings = true }
                            )
                        } else {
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
                        }
                    }

                    // 悬浮灵动胶囊导航（输入法弹出时自动隐去，不遮挡编辑区）
                    if (!imeVisible) {
                        FloatingPillNav(
                            selectedTab = tab,
                            onSelectTab = { tab = it },
                            modifier = Modifier
                                .align(Alignment.BottomCenter)
                                .navigationBarsPadding()
                                .padding(bottom = 12.dp)
                        )
                    }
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
