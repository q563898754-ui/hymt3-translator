package com.hymt.offline

import android.app.Application
import android.content.Context
import android.net.Uri
import android.os.SystemClock
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.hymt.offline.data.AsrModelManager
import com.hymt.offline.data.AsrModelType
import com.hymt.offline.data.HistoryItem
import com.hymt.offline.data.HistoryRepository
import com.hymt.offline.data.Lang
import com.hymt.offline.data.Languages
import com.hymt.offline.data.ModelManager
import com.hymt.offline.data.TtsModelManager
import com.hymt.offline.data.TtsVoicePack
import com.hymt.offline.llm.HyMtEngine
import com.hymt.offline.llm.PromptBuilder
import com.hymt.offline.speech.AudioRecorder
import com.hymt.offline.speech.LocalAsrEngine
import com.hymt.offline.speech.LocalTtsEngine
import com.hymt.offline.speech.Speaker
import com.hymt.offline.speech.VoiceInput
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.withContext
import java.util.Locale

sealed interface ModelStatus {
    data object Missing : ModelStatus
    data object Loading : ModelStatus
    data object Ready : ModelStatus
    data class Downloading(val done: Long, val total: Long) : ModelStatus
    data class Copying(val done: Long, val total: Long) : ModelStatus
    data class Failed(val message: String) : ModelStatus
}

enum class PickerTarget { SOURCE, TARGET }

data class AsrDownloadState(
    val type: AsrModelType,
    val done: Long,
    val total: Long
)

data class TtsDownloadState(
    val pack: TtsVoicePack,
    val done: Long,
    val total: Long
)

data class UiState(
    val sourceLang: String = Languages.AUTO,
    val targetLang: String = "en",
    val sourceText: String = "",
    val output: String = "",
    val translating: Boolean = false,
    val modelStatus: ModelStatus = ModelStatus.Missing,
    val stats: String? = null,
    val listening: Boolean = false,
    val transcribing: Boolean = false,
    val speaking: Boolean = false,
    val partial: String = "",
    val history: List<HistoryItem> = emptyList(),
    val message: String? = null,
    val picker: PickerTarget? = null,
    val freeSpaceGb: Double = 0.0,
    val speechIssue: String? = null,
    val autoSpeak: Boolean = true,
    val useLocalAsr: Boolean = true,
    val activeAsrModel: AsrModelType = AsrModelType.SENSE_VOICE,
    val installedAsrModels: Set<AsrModelType> = emptySet(),
    val asrDownload: AsrDownloadState? = null,
    val needAsrSetup: Boolean = false,
    val installedTtsPacks: Set<TtsVoicePack> = emptySet(),
    val ttsDownload: TtsDownloadState? = null,
    val missingTtsPack: TtsVoicePack? = null
)

class AppViewModel(app: Application) : AndroidViewModel(app) {

    private val engine = HyMtEngine()
    private val models = ModelManager(app)
    private val asrModels = AsrModelManager(app)
    private val localAsr = LocalAsrEngine(asrModels)
    private val ttsModels = TtsModelManager(app)
    private val localTts = LocalTtsEngine(ttsModels)
    private val audioRecorder = AudioRecorder()
    private val historyRepo = HistoryRepository(app)
    private val prefs = app.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    private val _state = MutableStateFlow(
        UiState(
            sourceLang = prefs.getString(KEY_SOURCE, Languages.AUTO) ?: Languages.AUTO,
            targetLang = prefs.getString(KEY_TARGET, "en") ?: "en",
            history = historyRepo.load(),
            freeSpaceGb = models.freeSpaceBytes() / 1_000_000_000.0,
            autoSpeak = prefs.getBoolean(KEY_AUTO_SPEAK, true),
            useLocalAsr = prefs.getBoolean(KEY_USE_LOCAL_ASR, true),
            activeAsrModel = AsrModelType.fromId(prefs.getString(KEY_ASR_MODEL, null)),
            installedAsrModels = asrModels.installedSet(),
            installedTtsPacks = ttsModels.installedSet()
        )
    )
    val state: StateFlow<UiState> = _state.asStateFlow()

    private var translateJob: Job? = null
    private var prepareJob: Job? = null
    private var asrDownloadJob: Job? = null
    private var asrTranscribeJob: Job? = null
    private var ttsDownloadJob: Job? = null
    private var ttsSpeakJob: Job? = null
    private var voice: VoiceInput? = null
    private var speaker: Speaker? = null
    private var manualSpeak = false
    private var lastProgressEmit = 0L
    private var lastAsrProgressEmit = 0L
    private var lastTtsProgressEmit = 0L

    init {
        bootstrap()
    }

    // ---------------------------------------------------------------- 模型

    private fun bootstrap() {
        viewModelScope.launch {
            if (!models.isInstalled()) {
                _state.update { it.copy(modelStatus = ModelStatus.Missing) }
                return@launch
            }
            loadModel()
        }
    }

    private suspend fun loadModel() {
        _state.update { it.copy(modelStatus = ModelStatus.Loading) }
        val file = models.modelFile()
        val result = withContext(Dispatchers.IO) {
            runCatching { engine.load(file) }
        }
        result.onSuccess {
            _state.update { it.copy(modelStatus = ModelStatus.Ready) }
        }.onFailure { e ->
            _state.update {
                it.copy(modelStatus = ModelStatus.Failed(e.message ?: "模型加载失败"))
            }
        }
    }

    fun downloadModel() {
        if (_state.value.modelStatus is ModelStatus.Downloading) return
        if (models.freeSpaceBytes() < REQUIRED_FREE_BYTES) {
            _state.update { it.copy(message = "存储空间不足，至少需要 3 GB 可用空间") }
            return
        }
        prepareJob?.cancel()
        prepareJob = viewModelScope.launch {
            _state.update { it.copy(modelStatus = ModelStatus.Downloading(0L, -1L)) }
            val result = runCatching {
                models.download { done, total -> emitProgress(done, total, false) }
            }
            result.onSuccess { file ->
                loadModelWithProgress(file)
            }.onFailure { e ->
                if (e is kotlinx.coroutines.CancellationException) return@launch
                _state.update {
                    it.copy(modelStatus = ModelStatus.Failed(e.message ?: "下载失败"))
                }
            }
        }
    }

    fun importModel(uri: Uri) {
        prepareJob?.cancel()
        prepareJob = viewModelScope.launch {
            _state.update { it.copy(modelStatus = ModelStatus.Copying(0L, -1L)) }
            val result = runCatching {
                models.importFrom(uri) { done, total -> emitProgress(done, total, true) }
            }
            result.onSuccess { file ->
                loadModelWithProgress(file)
            }.onFailure { e ->
                if (e is kotlinx.coroutines.CancellationException) return@launch
                _state.update {
                    it.copy(modelStatus = ModelStatus.Failed(e.message ?: "导入失败"))
                }
            }
        }
    }

    private suspend fun loadModelWithProgress(file: java.io.File) {
        _state.update { it.copy(modelStatus = ModelStatus.Loading) }
        val result = withContext(Dispatchers.IO) { runCatching { engine.load(file) } }
        result.onSuccess {
            _state.update { it.copy(modelStatus = ModelStatus.Ready) }
        }.onFailure { e ->
            _state.update { it.copy(modelStatus = ModelStatus.Failed(e.message ?: "模型加载失败")) }
        }
    }

    fun deleteModel() {
        translateJob?.cancel()
        engine.cancel()
        withContextMain {
            engine.close()
            models.deleteModel()
            _state.update { it.copy(modelStatus = ModelStatus.Missing, output = "", stats = null) }
        }
    }

    private fun emitProgress(done: Long, total: Long, copying: Boolean) {
        val now = SystemClock.elapsedRealtime()
        if (done > 0 && now - lastProgressEmit < 200 && (total <= 0 || done < total)) return
        lastProgressEmit = now
        _state.update {
            it.copy(
                modelStatus = if (copying) ModelStatus.Copying(done, total)
                else ModelStatus.Downloading(done, total)
            )
        }
    }

    // ---------------------------------------------------------------- 翻译

    fun onSourceTextChange(text: String) {
        _state.update { it.copy(sourceText = text) }
    }

    fun setSharedText(text: String) {
        _state.update { it.copy(sourceText = text.trim()) }
        translate()
    }

    fun openPicker(target: PickerTarget) {
        _state.update { it.copy(picker = target) }
    }

    fun closePicker() {
        _state.update { it.copy(picker = null) }
    }

    fun selectLanguage(code: String) {
        val current = _state.value
        val picker = current.picker ?: return
        val next = if (picker == PickerTarget.SOURCE) {
            prefs.edit().putString(KEY_SOURCE, code).apply()
            current.copy(sourceLang = code, picker = null)
        } else {
            prefs.edit().putString(KEY_TARGET, code).apply()
            current.copy(targetLang = code, picker = null)
        }
        _state.value = next
    }

    fun swapLanguages() {
        val current = _state.value
        if (current.sourceLang == Languages.AUTO) {
            _state.update { it.copy(message = "原文为自动检测时无法对调语言") }
            return
        }
        if (current.sourceLang == current.targetLang) return
        prefs.edit()
            .putString(KEY_SOURCE, current.targetLang)
            .putString(KEY_TARGET, current.sourceLang)
            .apply()
        _state.update {
            it.copy(
                sourceLang = current.targetLang,
                targetLang = current.sourceLang,
                sourceText = it.output.ifBlank { it.sourceText },
                output = ""
            )
        }
    }

    fun translate() {
        val current = _state.value
        if (current.translating) return
        val text = current.sourceText.trim()
        if (text.isEmpty()) return
        if (current.modelStatus != ModelStatus.Ready) {
            _state.update { it.copy(message = "请先准备 Hy-MT3-1.8B 模型") }
            return
        }
        val target: Lang = Languages.of(current.targetLang) ?: return
        val prompt = PromptBuilder.build(target.zh, text)
        val truncated = PromptBuilder.exceedsLimit(text)

        translateJob?.cancel()
        translateJob = viewModelScope.launch {
            _state.update {
                it.copy(translating = true, output = "", stats = null, message = null,
                    partial = "")
            }
            val builder = StringBuilder()
            val startedAt = SystemClock.elapsedRealtime()
            var deltas = 0

            val outcome = withContext(Dispatchers.Default) {
                runCatching {
                    engine.translate(prompt, MAX_NEW_TOKENS) { delta ->
                        deltas += 1
                        builder.append(delta)
                        val snapshot = builder.toString()
                        _state.update { it.copy(output = snapshot) }
                    }
                }
            }

            val elapsedMs = SystemClock.elapsedRealtime() - startedAt
            outcome.onSuccess { tokens ->
                val seconds = (elapsedMs / 1000.0).coerceAtLeast(0.001)
                val text = builder.toString().trim()
                val stats = if (text.isEmpty()) null else String.format(
                    Locale.US, "%.1f tok/s · %.1fs · %d 字符",
                    if (deltas > 0) deltas / seconds else 0.0, seconds, text.length
                )
                _state.update {
                    it.copy(
                        translating = false,
                        output = text,
                        stats = stats,
                        message = when {
                            tokens == -3 -> "原文过长，请分段翻译"
                            truncated -> "原文超过 ${PromptBuilder.MAX_SOURCE_CHARS} 字符，已截断"
                            text.isEmpty() -> "模型没有返回译文，可尝试重试"
                            else -> null
                        }
                    )
                }
                if (text.isNotEmpty()) {
                    val item = HistoryItem(
                        id = System.currentTimeMillis(),
                        time = System.currentTimeMillis(),
                        sourceLang = _state.value.sourceLang,
                        targetLang = _state.value.targetLang,
                        source = current.sourceText.trim(),
                        target = text
                    )
                    val merged = historyRepo.add(_state.value.history, item)
                    _state.update { it.copy(history = merged) }
                    if (_state.value.autoSpeak) {
                        speakAuto()
                    }
                }
            }.onFailure { e ->
                _state.update {
                    it.copy(
                        translating = false,
                        message = "翻译失败：${e.message ?: "未知错误"}"
                    )
                }
            }
        }
    }

    fun cancelTranslate() {
        engine.cancel()
    }

    fun clearSource() {
        _state.update { it.copy(sourceText = "", output = "", stats = null) }
    }

    fun clearHistory() {
        val empty = historyRepo.clear()
        _state.update { it.copy(history = empty) }
    }

    fun useHistory(item: HistoryItem) {
        _state.update {
            it.copy(
                sourceLang = item.sourceLang,
                targetLang = item.targetLang,
                sourceText = item.source,
                output = item.target,
                stats = null
            )
        }
    }

    fun consumeMessage() {
        _state.update { it.copy(message = null) }
    }

    // ---------------------------------------------------------------- 语音

    fun toggleListening(localeTag: String) {
        val current = _state.value
        if (current.useLocalAsr) {
            toggleLocalListening()
            return
        }
        val input = ensureVoice()
        if (current.listening) {
            input.stop()
            _state.update { it.copy(listening = false, partial = "") }
            return
        }
        _state.update { it.copy(listening = true, partial = "", message = null) }
        input.start(localeTag)
    }

    private fun toggleLocalListening() {
        val current = _state.value
        if (current.transcribing) return
        if (current.listening) {
            audioRecorder.stop()
            return
        }

        val installed = asrModels.installedSet()
        _state.update { it.copy(installedAsrModels = installed) }

        val targetModel = when {
            current.activeAsrModel in installed -> current.activeAsrModel
            installed.isNotEmpty() -> {
                val fallback = installed.first()
                prefs.edit().putString(KEY_ASR_MODEL, fallback.id).apply()
                _state.update { it.copy(activeAsrModel = fallback) }
                fallback
            }
            else -> {
                _state.update { it.copy(needAsrSetup = true) }
                return
            }
        }

        _state.update { it.copy(listening = true, partial = "正在聆听…", message = null) }
        audioRecorder.start(
            scope = viewModelScope,
            autoStopOnSilence = true,
            onProgress = { elapsedSec, speaking ->
                val hint = String.format(
                    Locale.US,
                    "%.1fs · %s",
                    elapsedSec,
                    if (speaking) "检测到人声" else "请说话…"
                )
                _state.update { it.copy(partial = hint) }
            },
            onFinished = { samples ->
                transcribeLocalAudio(samples, targetModel)
            },
            onError = { msg ->
                _state.update {
                    it.copy(listening = false, transcribing = false, partial = "", message = msg)
                }
            }
        )
    }

    private fun transcribeLocalAudio(samples: FloatArray, modelType: AsrModelType) {
        asrTranscribeJob?.cancel()
        asrTranscribeJob = viewModelScope.launch {
            _state.update {
                it.copy(listening = false, transcribing = true, partial = "正在离线识别…")
            }
            val sourceLang = _state.value.sourceLang
            val outcome = withContext(Dispatchers.Default) {
                runCatching {
                    localAsr.transcribe(samples, AudioRecorder.SAMPLE_RATE, modelType, sourceLang)
                }
            }
            outcome.onSuccess { recognized ->
                if (recognized.isBlank()) {
                    _state.update {
                        it.copy(
                            transcribing = false,
                            partial = "",
                            message = "没有识别到有效语音，请重试"
                        )
                    }
                } else {
                    val merged = listOf(_state.value.sourceText.trim(), recognized.trim())
                        .filter { it.isNotEmpty() }
                        .joinToString(" ")
                    _state.update {
                        it.copy(
                            sourceText = merged,
                            transcribing = false,
                            partial = ""
                        )
                    }
                    translate()
                }
            }.onFailure { e ->
                _state.update {
                    it.copy(
                        transcribing = false,
                        partial = "",
                        message = "本地识别失败：${e.message ?: "未知错误"}"
                    )
                }
            }
        }
    }

    fun toggleUseLocalAsr() {
        val next = !_state.value.useLocalAsr
        if (next) {
            voice?.stop()
        } else {
            audioRecorder.cancel()
        }
        prefs.edit().putBoolean(KEY_USE_LOCAL_ASR, next).apply()
        _state.update { it.copy(useLocalAsr = next, listening = false, partial = "") }
    }

    fun selectAsrModel(type: AsrModelType) {
        if (!asrModels.isInstalled(type)) {
            downloadAsrModel(type)
            return
        }
        prefs.edit().putString(KEY_ASR_MODEL, type.id).apply()
        _state.update {
            it.copy(
                activeAsrModel = type,
                installedAsrModels = asrModels.installedSet(),
                message = "已切换本地语音模型：${type.title}"
            )
        }
    }

    fun downloadAsrModel(type: AsrModelType) {
        if (_state.value.asrDownload != null) {
            _state.update { it.copy(message = "已有语音模型正在下载中") }
            return
        }
        _state.update { it.copy(needAsrSetup = false) }
        asrDownloadJob?.cancel()
        asrDownloadJob = viewModelScope.launch {
            _state.update { it.copy(asrDownload = AsrDownloadState(type, 0L, -1L)) }
            val result = runCatching {
                asrModels.download(type) { done, total ->
                    val now = SystemClock.elapsedRealtime()
                    if (done > 0 && now - lastAsrProgressEmit < 200 && (total <= 0 || done < total)) {
                        return@download
                    }
                    lastAsrProgressEmit = now
                    _state.update {
                        it.copy(asrDownload = AsrDownloadState(type, done, total))
                    }
                }
            }
            result.onSuccess {
                prefs.edit().putString(KEY_ASR_MODEL, type.id).apply()
                _state.update {
                    it.copy(
                        asrDownload = null,
                        activeAsrModel = type,
                        installedAsrModels = asrModels.installedSet(),
                        message = "${type.title} 下载完成，现在可直接离线说话"
                    )
                }
            }.onFailure { e ->
                if (e is kotlinx.coroutines.CancellationException) {
                    _state.update { it.copy(asrDownload = null) }
                    return@launch
                }
                _state.update {
                    it.copy(
                        asrDownload = null,
                        message = "语音模型下载失败：${e.message ?: "网络不可用"}"
                    )
                }
            }
        }
    }

    fun cancelAsrDownload() {
        asrDownloadJob?.cancel()
        asrDownloadJob = null
        _state.update { it.copy(asrDownload = null, message = "已取消语音模型下载") }
    }

    fun deleteAsrModel(type: AsrModelType) {
        viewModelScope.launch(Dispatchers.IO) {
            localAsr.release()
            asrModels.delete(type)
            val remaining = asrModels.installedSet()
            val nextActive = if (_state.value.activeAsrModel == type && remaining.isNotEmpty()) {
                remaining.first().also { prefs.edit().putString(KEY_ASR_MODEL, it.id).apply() }
            } else {
                _state.value.activeAsrModel
            }
            _state.update {
                it.copy(
                    installedAsrModels = remaining,
                    activeAsrModel = nextActive,
                    message = "已删除 ${type.title}"
                )
            }
        }
    }

    fun dismissAsrSetup() {
        _state.update { it.copy(needAsrSetup = false) }
    }

    fun speakOutput() {
        speakInternal(manual = true)
    }

    /** 自动朗读：优先内置离线 TTS，未下载时只轻提示，不弹模态框挡住界面 */
    private fun speakAuto() {
        speakInternal(manual = false)
    }

    private fun speakInternal(manual: Boolean) {
        val current = _state.value
        val text = current.output.trim()
        if (text.isEmpty()) return

        val langCode = current.targetLang
        val offlinePack = TtsVoicePack.forLanguage(langCode)

        // 1. 优先走内置 sherpa-onnx 离线朗读（完全不依赖手机系统 TTS）
        if (offlinePack != null && localTts.canSpeak(langCode)) {
            ttsSpeakJob?.cancel()
            localTts.stopPlayback()
            ttsSpeakJob = viewModelScope.launch {
                _state.update { it.copy(speaking = true) }
                val outcome = withContext(Dispatchers.Default) {
                    runCatching { localTts.speakBlocking(text, langCode) }
                }
                _state.update { it.copy(speaking = false) }
                outcome.onFailure { e ->
                    if (e !is kotlinx.coroutines.CancellationException) {
                        _state.update {
                            it.copy(message = "离线朗读失败：${e.message ?: "未知错误"}")
                        }
                    }
                }
            }
            return
        }

        // 2. 支持内置语音包（中/英/乌兹别克语）但尚未下载 → 引导一键下载
        if (offlinePack != null) {
            if (manual) {
                _state.update { it.copy(missingTtsPack = offlinePack) }
            } else {
                _state.update {
                    it.copy(message = "请先在设置中下载「${offlinePack.title}」以开启离线自动朗读")
                }
            }
            return
        }

        // 3. 其它语种回退到系统 TTS / RHVoice
        val localeTag = Languages.of(langCode)?.localeTag ?: "en"
        manualSpeak = manual
        ensureSpeaker().speak(text, localeTag)
    }

    fun downloadTtsPack(pack: TtsVoicePack) {
        if (_state.value.ttsDownload != null) {
            _state.update { it.copy(message = "已有语音包正在下载中") }
            return
        }
        _state.update { it.copy(missingTtsPack = null) }
        ttsDownloadJob?.cancel()
        ttsDownloadJob = viewModelScope.launch {
            _state.update { it.copy(ttsDownload = TtsDownloadState(pack, 0L, -1L)) }
            val result = runCatching {
                ttsModels.download(pack) { done, total ->
                    val now = SystemClock.elapsedRealtime()
                    if (done > 0 && now - lastTtsProgressEmit < 200 && (total <= 0 || done < total)) {
                        return@download
                    }
                    lastTtsProgressEmit = now
                    _state.update {
                        it.copy(ttsDownload = TtsDownloadState(pack, done, total))
                    }
                }
            }
            result.onSuccess {
                _state.update {
                    it.copy(
                        ttsDownload = null,
                        installedTtsPacks = ttsModels.installedSet(),
                        message = "${pack.title} 下载完成，现在可直接离线朗读"
                    )
                }
            }.onFailure { e ->
                if (e is kotlinx.coroutines.CancellationException) {
                    _state.update { it.copy(ttsDownload = null) }
                    return@launch
                }
                _state.update {
                    it.copy(
                        ttsDownload = null,
                        message = "语音包下载失败：${e.message ?: "网络不可用"}"
                    )
                }
            }
        }
    }

    fun cancelTtsDownload() {
        ttsDownloadJob?.cancel()
        ttsDownloadJob = null
        _state.update { it.copy(ttsDownload = null, message = "已取消语音包下载") }
    }

    fun deleteTtsPack(pack: TtsVoicePack) {
        viewModelScope.launch(Dispatchers.IO) {
            localTts.release()
            ttsModels.delete(pack)
            _state.update {
                it.copy(
                    installedTtsPacks = ttsModels.installedSet(),
                    message = "已删除 ${pack.title}"
                )
            }
        }
    }

    fun dismissMissingTtsPack() {
        _state.update { it.copy(missingTtsPack = null) }
    }

    /** 对讲机模式的核心开关：译文生成完自动朗读给对方听 */
    fun toggleAutoSpeak() {
        val next = !_state.value.autoSpeak
        prefs.edit().putBoolean(KEY_AUTO_SPEAK, next).apply()
        _state.update { it.copy(autoSpeak = next) }
    }

    private fun ensureVoice(): VoiceInput = voice ?: VoiceInput(getApplication()).also { input ->
        input.onPartial = { text -> _state.update { it.copy(partial = text) } }
        input.onListeningChanged = { listening ->
            _state.update { it.copy(listening = listening) }
        }
        input.onError = { msg ->
            _state.update { it.copy(listening = false, partial = "", message = msg) }
        }
        input.onResult = { text ->
            val merged = listOf(_state.value.sourceText.trim(), text.trim())
                .filter { it.isNotEmpty() }
                .joinToString(" ")
            _state.update { it.copy(sourceText = merged, partial = "", listening = false) }
            translate()
        }
        voice = input
    }

    private fun ensureSpeaker(): Speaker = speaker ?: Speaker(getApplication()).also { tts ->
        tts.onIssue = { issue ->
            val msg = when (issue) {
                is Speaker.Issue.NoEngine -> {
                    val detail = if (issue.detected.isEmpty()) {
                        "未检测到任何语音引擎"
                    } else {
                        "检测到：" + issue.detected.joinToString()
                    }
                    "系统没有可用的语音合成引擎（$detail）。建议安装 RHVoice 这类开源语音引擎，再到系统「文字转语音」里选择它。"
                }
                is Speaker.Issue.NoVoice ->
                    "当前语音引擎缺少「${issue.languageName}」的语音包。可以在系统「文字转语音」里把首选引擎换成支持该语言的引擎（例如 RHVoice 提供乌兹别克语）。"
            }
            if (manualSpeak) {
                _state.update { it.copy(speechIssue = msg) }
            } else {
                _state.update { it.copy(message = "自动朗读失败：当前语音引擎不支持该语言") }
            }
        }
        speaker = tts
    }

    fun dismissSpeechIssue() {
        _state.update { it.copy(speechIssue = null) }
    }

    /**
     * 系统语音包不覆盖目标语言时的兜底：用英语引擎近似朗读。
     * 对乌兹别克语、斯瓦希里语这类拉丁字母语言，至少能听出大意。
     */
    fun speakWithEnglishFallback() {
        val out = _state.value.output
        dismissSpeechIssue()
        if (out.isBlank()) return
        ensureSpeaker().speak(out, "en")
        _state.update { it.copy(message = "该语言无语音包，已用英语语音近似朗读") }
    }

    private fun withContextMain(block: () -> Unit) {
        viewModelScope.launch(Dispatchers.Main) { block() }
    }

    override fun onCleared() {
        super.onCleared()
        audioRecorder.cancel()
        localAsr.release()
        localTts.release()
        voice?.release()
        speaker?.release()
        engine.close()
    }

    companion object {
        private const val PREFS = "hymt_prefs"
        private const val KEY_SOURCE = "lang_source"
        private const val KEY_TARGET = "lang_target"
        private const val KEY_AUTO_SPEAK = "auto_speak"
        private const val KEY_USE_LOCAL_ASR = "use_local_asr"
        private const val KEY_ASR_MODEL = "asr_model"
        private const val MAX_NEW_TOKENS = 1024
        private const val REQUIRED_FREE_BYTES = 3_000_000_000L
    }
}
