package com.hymt.offline

import android.app.Application
import android.content.ComponentCallbacks2
import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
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
import com.hymt.offline.speech.ContinuousRecorder
import com.hymt.offline.speech.LocalAsrEngine
import com.hymt.offline.speech.LocalTtsEngine
import com.hymt.offline.speech.Speaker
import com.hymt.offline.speech.VoiceInput
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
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

enum class SpeakerSide { MINE, PARTNER }

enum class ContinuousListenTarget { AUTO, MINE, PARTNER }

enum class VoicePhase { IDLE, LISTENING, TRANSCRIBING, TRANSLATING, SPEAKING }

data class ConversationTurn(
    val id: Long,
    val side: SpeakerSide,
    val sourceLang: String,
    val targetLang: String,
    val sourceText: String,
    val targetText: String,
    val stats: String? = null,
    val showCyrillic: Boolean = false
)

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
    val sourceLang: String = "zh",
    val targetLang: String = "uz",
    val sourceText: String = "",
    val output: String = "",
    val translating: Boolean = false,
    val modelStatus: ModelStatus = ModelStatus.Missing,
    val stats: String? = null,
    val listening: Boolean = false,
    val transcribing: Boolean = false,
    val speaking: Boolean = false,
    val partial: String = "",
    val voicePhase: VoicePhase = VoicePhase.IDLE,
    val activeSpeakerSide: SpeakerSide? = null,
    val activeAsrUsed: AsrModelType? = null,
    val voiceTurns: List<ConversationTurn> = emptyList(),
    val voiceLiveOutput: String = "",
    val continuousActive: Boolean = false,
    val continuousElapsedSec: Long = 0L,
    val continuousPendingCount: Int = 0,
    val continuousMuteSpeak: Boolean = true,
    val continuousTarget: ContinuousListenTarget = ContinuousListenTarget.AUTO,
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
    private val continuousRecorder = ContinuousRecorder()
    private val audioManager = app.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
    private val historyRepo = HistoryRepository(app)
    private val prefs = app.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    private val _state = MutableStateFlow(
        UiState(
            sourceLang = prefs.getString(KEY_SOURCE, "zh") ?: "zh",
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
    private var retranslateJob: Job? = null
    private var continuousConsumerJob: Job? = null
    private var continuousChannel: Channel<FloatArray>? = null
    private var continuousFocusToken: AudioFocusRequest? = null
    private var ttsDownloadJob: Job? = null
    private var ttsSpeakJob: Job? = null
    private var voice: VoiceInput? = null
    private var speaker: Speaker? = null
    private var manualSpeak = false
    private var lastProgressEmit = 0L
    private var lastAsrProgressEmit = 0L
    private var lastTtsProgressEmit = 0L
    private var pendingSharedText: String? = null
    private var focusRequest: AudioFocusRequest? = null

    init {
        bootstrap()
    }

    /** 供 UI 层 60fps 声波直接消费的峰值 RMS（0f..1f，零重组） */
    fun consumeMicPeakRms(): Float =
        if (_state.value.continuousActive) continuousRecorder.consumePeakRms()
        else audioRecorder.consumePeakRms()

    /** 响应系统低内存回调，主动释放闲置的 ASR / TTS ONNX 会话保护 8GB 机型 */
    fun onTrimMemory(level: Int) {
        if (level >= ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW) {
            val s = _state.value
            if (!s.transcribing && s.voicePhase != VoicePhase.TRANSCRIBING) {
                viewModelScope.launch(Dispatchers.IO) { localAsr.release() }
            }
            if (!s.speaking && s.voicePhase != VoicePhase.SPEAKING) {
                viewModelScope.launch(Dispatchers.IO) { localTts.release() }
            }
        }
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
            val queued = pendingSharedText
            if (!queued.isNullOrBlank()) {
                pendingSharedText = null
                _state.update { it.copy(sourceText = queued) }
                translate()
            }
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
                if (e is CancellationException) {
                    _state.update { it.copy(modelStatus = ModelStatus.Missing) }
                    return@launch
                }
                _state.update {
                    it.copy(modelStatus = ModelStatus.Failed(e.message ?: "下载失败"))
                }
            }
        }
    }

    fun cancelModelPrepare() {
        prepareJob?.cancel()
        prepareJob = null
        _state.update { it.copy(modelStatus = ModelStatus.Missing, message = "已取消模型下载") }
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
                if (e is CancellationException) {
                    _state.update { it.copy(modelStatus = ModelStatus.Missing) }
                    return@launch
                }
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

    /** 安全删除模型：先取消并等待正在进行的全部 JNI 推理结束，再关闭原生句柄，防止 SIGSEGV */
    fun deleteModel() {
        viewModelScope.launch {
            val consumerJob = continuousConsumerJob
            stopContinuousConversation()
            engine.cancel()
            localTts.stopPlayback()
            translateJob?.cancelAndJoin()
            translateJob = null
            asrTranscribeJob?.cancelAndJoin()
            asrTranscribeJob = null
            retranslateJob?.cancelAndJoin()
            retranslateJob = null
            consumerJob?.cancelAndJoin()
            withContext(Dispatchers.IO) {
                engine.close()
                models.deleteModel()
            }
            _state.update {
                it.copy(
                    modelStatus = ModelStatus.Missing,
                    translating = false,
                    output = "",
                    stats = null,
                    freeSpaceGb = models.freeSpaceBytes() / 1_000_000_000.0
                )
            }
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

    // ---------------------------------------------------------------- 文本翻译

    fun onSourceTextChange(text: String) {
        _state.update { it.copy(sourceText = text) }
    }

    fun setSharedText(text: String) {
        val cleaned = text.trim()
        if (cleaned.isEmpty()) return
        if (_state.value.modelStatus != ModelStatus.Ready) {
            pendingSharedText = cleaned
            _state.update { it.copy(sourceText = cleaned) }
            return
        }
        _state.update { it.copy(sourceText = cleaned) }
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
                it.copy(translating = true, output = "", stats = null, message = null, partial = "")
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
                val outText = builder.toString().trim()
                val stats = if (outText.isEmpty()) null else String.format(
                    Locale.US, "%.1f tok/s · %.1fs · %d 字符",
                    if (deltas > 0) deltas / seconds else 0.0, seconds, outText.length
                )
                _state.update {
                    it.copy(
                        translating = false,
                        output = outText,
                        stats = stats,
                        message = when {
                            tokens == -3 -> "原文过长，请分段翻译"
                            truncated -> "原文超过 ${PromptBuilder.MAX_SOURCE_CHARS} 字符，已截断"
                            outText.isEmpty() -> "模型没有返回译文，可尝试重试"
                            else -> null
                        }
                    )
                }
                if (outText.isNotEmpty()) {
                    recordHistory(_state.value.sourceLang, _state.value.targetLang, text, outText)
                    if (_state.value.autoSpeak) {
                        speakInternal(text = outText, langCode = _state.value.targetLang, manual = false, fromVoice = false)
                    }
                }
            }.onFailure { e ->
                if (e is CancellationException) {
                    _state.update { it.copy(translating = false) }
                } else {
                    _state.update {
                        it.copy(
                            translating = false,
                            message = "翻译失败：${e.message ?: "未知错误"}"
                        )
                    }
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

    // ---------------------------------------------------------------- 双人面对面对讲（独立状态机）

    /** 己方与对方说话的实际语种对（当 sourceLang 为 AUTO 时，己方默认取中文或英语） */
    fun voicePairLanguages(): Pair<String, String> {
        val s = _state.value
        val mine = if (s.sourceLang == Languages.AUTO) {
            if (s.targetLang == "zh") "en" else "zh"
        } else {
            s.sourceLang
        }
        val partner = s.targetLang
        return mine to partner
    }

    /**
     * 双按钮面对面对讲入口：
     * - 点击正在录音的一侧 → 立即结束录音并识别
     * - 点击空闲状态下的己方/对方按钮 → 自动打断朗读 → 按语种自动路由 SenseVoice/Whisper → 翻译 → 自动朗读
     */
    fun toggleVoiceTurn(side: SpeakerSide) {
        if (_state.value.continuousActive) {
            stopContinuousConversation()
        }
        val current = _state.value
        if (current.voicePhase == VoicePhase.TRANSCRIBING || current.voicePhase == VoicePhase.TRANSLATING) {
            return
        }
        if (current.voicePhase == VoicePhase.LISTENING) {
            if (current.useLocalAsr) {
                audioRecorder.stop()
            } else {
                voice?.stop()
                _state.update {
                    it.copy(
                        listening = false,
                        voicePhase = VoicePhase.IDLE,
                        activeSpeakerSide = null,
                        partial = ""
                    )
                }
            }
            return
        }

        // 开始录音前立即停止正在播放的朗读，杜绝自录回声
        stopSpeaking()

        val (mineLang, partnerLang) = voicePairLanguages()
        val srcLang = if (side == SpeakerSide.MINE) mineLang else partnerLang
        val tgtLang = if (side == SpeakerSide.MINE) partnerLang else mineLang

        if (!current.useLocalAsr) {
            val localeTag = Languages.of(srcLang)?.localeTag ?: "zh-CN"
            startSystemVoiceForTurn(side, srcLang, tgtLang, localeTag)
            return
        }

        val routedModel = resolveAsrModelFor(srcLang)
        if (routedModel == null) {
            _state.update { it.copy(needAsrSetup = true) }
            return
        }

        val focusToken = requestAudioFocus()
        _state.update {
            it.copy(
                listening = true,
                voicePhase = VoicePhase.LISTENING,
                activeSpeakerSide = side,
                activeAsrUsed = routedModel,
                partial = "正在聆听…",
                voiceLiveOutput = "",
                message = null
            )
        }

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
                abandonAudioFocus(focusToken)
                runVoicePipeline(samples, routedModel, side, srcLang, tgtLang)
            },
            onError = { msg ->
                abandonAudioFocus(focusToken)
                _state.update {
                    it.copy(
                        listening = false,
                        transcribing = false,
                        voicePhase = VoicePhase.IDLE,
                        activeSpeakerSide = null,
                        partial = "",
                        message = msg
                    )
                }
            }
        )
    }

    /** 手势被系统 Cancel 或用户主动放弃时取消录音（不提交音频） */
    fun cancelVoiceListening() {
        if (_state.value.voicePhase == VoicePhase.LISTENING || _state.value.listening) {
            audioRecorder.cancel()
            voice?.stop()
            abandonAudioFocus()
            _state.update {
                it.copy(
                    listening = false,
                    voicePhase = VoicePhase.IDLE,
                    activeSpeakerSide = null,
                    partial = ""
                )
            }
        }
    }

    private fun runVoicePipeline(
        samples: FloatArray,
        modelType: AsrModelType,
        side: SpeakerSide,
        srcLang: String,
        tgtLang: String
    ) {
        asrTranscribeJob?.cancel()
        asrTranscribeJob = viewModelScope.launch {
            _state.update {
                it.copy(
                    listening = false,
                    transcribing = true,
                    voicePhase = VoicePhase.TRANSCRIBING,
                    partial = "正在离线识别（${modelType.title}）…"
                )
            }

            val asrOutcome = withContext(Dispatchers.Default) {
                runCatching {
                    localAsr.transcribe(samples, AudioRecorder.SAMPLE_RATE, modelType, srcLang)
                }
            }

            val recognized = asrOutcome.getOrElse { e ->
                _state.update {
                    it.copy(
                        transcribing = false,
                        voicePhase = VoicePhase.IDLE,
                        activeSpeakerSide = null,
                        partial = "",
                        message = "本地识别失败：${e.message ?: "未知错误"}"
                    )
                }
                return@launch
            }

            if (recognized.isBlank()) {
                _state.update {
                    it.copy(
                        transcribing = false,
                        voicePhase = VoicePhase.IDLE,
                        activeSpeakerSide = null,
                        partial = "",
                        message = "没有识别到有效语音，请重试"
                    )
                }
                return@launch
            }

            translateVoiceTurn(side, srcLang, tgtLang, recognized)
        }
    }

    private suspend fun translateVoiceTurn(
        side: SpeakerSide,
        srcLang: String,
        tgtLang: String,
        recognizedText: String
    ) {
        if (_state.value.modelStatus != ModelStatus.Ready) {
            _state.update {
                it.copy(
                    transcribing = false,
                    voicePhase = VoicePhase.IDLE,
                    activeSpeakerSide = null,
                    partial = "",
                    message = "请先准备 Hy-MT3-1.8B 模型"
                )
            }
            return
        }
        val target = Languages.of(tgtLang) ?: return
        val prompt = PromptBuilder.build(target.zh, recognizedText)

        _state.update {
            it.copy(
                transcribing = false,
                translating = true,
                voicePhase = VoicePhase.TRANSLATING,
                partial = recognizedText,
                voiceLiveOutput = ""
            )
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
                    _state.update { it.copy(voiceLiveOutput = snapshot) }
                }
            }
        }

        val elapsedMs = SystemClock.elapsedRealtime() - startedAt
        outcome.onSuccess {
            val seconds = (elapsedMs / 1000.0).coerceAtLeast(0.001)
            val outText = builder.toString().trim()
            val stats = if (outText.isEmpty()) null else String.format(
                Locale.US, "%.1f tok/s · %.1fs",
                if (deltas > 0) deltas / seconds else 0.0, seconds
            )
            if (outText.isNotEmpty()) {
                val turn = ConversationTurn(
                    id = System.currentTimeMillis(),
                    side = side,
                    sourceLang = srcLang,
                    targetLang = tgtLang,
                    sourceText = recognizedText,
                    targetText = outText,
                    stats = stats
                )
                _state.update {
                    it.copy(
                        translating = false,
                        voicePhase = VoicePhase.IDLE,
                        activeSpeakerSide = null,
                        partial = "",
                        voiceLiveOutput = "",
                        // 按时间正序追加，最新一条永远在最下方（符合聊天界面习惯）
                        voiceTurns = (it.voiceTurns + turn).takeLast(40)
                    )
                }
                recordHistory(srcLang, tgtLang, recognizedText, outText)
                if (_state.value.autoSpeak) {
                    speakInternal(text = outText, langCode = tgtLang, manual = false, fromVoice = true)
                }
            } else {
                _state.update {
                    it.copy(
                        translating = false,
                        voicePhase = VoicePhase.IDLE,
                        activeSpeakerSide = null,
                        partial = "",
                        voiceLiveOutput = "",
                        message = "模型没有返回译文，可重试"
                    )
                }
            }
        }.onFailure { e ->
            _state.update {
                it.copy(
                    translating = false,
                    voicePhase = VoicePhase.IDLE,
                    activeSpeakerSide = null,
                    partial = "",
                    voiceLiveOutput = "",
                    message = if (e is CancellationException) null else "翻译失败：${e.message ?: "未知错误"}"
                )
            }
        }
    }

    fun toggleTurnCyrillic(turnId: Long) {
        _state.update { s ->
            s.copy(
                voiceTurns = s.voiceTurns.map { turn ->
                    if (turn.id == turnId) turn.copy(showCyrillic = !turn.showCyrillic) else turn
                }
            )
        }
    }

    fun replayTurn(turn: ConversationTurn) {
        speakInternal(text = turn.targetText, langCode = turn.targetLang, manual = true, fromVoice = true)
    }

    fun clearVoiceTurns() {
        _state.update { it.copy(voiceTurns = emptyList(), voiceLiveOutput = "") }
    }

    // ---------------------------------------------------------------- 无限时长免按键连续对话

    fun toggleContinuousMuteSpeak() {
        _state.update { it.copy(continuousMuteSpeak = !it.continuousMuteSpeak) }
    }

    fun setContinuousTarget(target: ContinuousListenTarget) {
        _state.update { it.copy(continuousTarget = target) }
    }

    fun toggleContinuousConversation() {
        if (_state.value.continuousActive) {
            stopContinuousConversation()
            return
        }
        startContinuousConversation()
    }

    private fun startContinuousConversation() {
        if (_state.value.modelStatus != ModelStatus.Ready) {
            _state.update { it.copy(message = "请先准备 Hy-MT3-1.8B 模型") }
            return
        }
        cancelVoiceListening()
        stopSpeaking()
        engine.cancel()
        translateJob?.cancel()
        asrTranscribeJob?.cancel()
        retranslateJob?.cancel()

        val (mineLang, partnerLang) = voicePairLanguages()
        val installed = asrModels.installedSet()
        _state.update { it.copy(installedAsrModels = installed) }
        if (installed.isEmpty()) {
            _state.update { it.copy(needAsrSetup = true) }
            return
        }

        val bothSenseVoice = LocalAsrEngine.prefersSenseVoice(mineLang) &&
            LocalAsrEngine.prefersSenseVoice(partnerLang)

        val defaultModel = when {
            bothSenseVoice && AsrModelType.SENSE_VOICE in installed -> AsrModelType.SENSE_VOICE
            AsrModelType.WHISPER_SMALL in installed -> AsrModelType.WHISPER_SMALL
            AsrModelType.SENSE_VOICE in installed -> AsrModelType.SENSE_VOICE
            else -> null
        }
        if (defaultModel == null) {
            _state.update { it.copy(needAsrSetup = true) }
            return
        }

        // 若包含乌兹别克语但未装 Whisper Small，默认锁定己方语言（如中文走 SenseVoice）并提醒
        val initialTarget = if (!bothSenseVoice && AsrModelType.WHISPER_SMALL !in installed) {
            _state.update {
                it.copy(message = "未安装 Whisper Small，已默认锁定中文端（SenseVoice）；下载 Whisper Small 后支持双语自动辨识")
            }
            ContinuousListenTarget.MINE
        } else {
            _state.value.continuousTarget
        }

        val ch = Channel<FloatArray>(capacity = 8)
        continuousChannel = ch
        continuousFocusToken = requestAudioFocus()
        continuousRecorder.mutedForPlayback = false

        _state.update {
            it.copy(
                continuousActive = true,
                continuousElapsedSec = 0L,
                continuousPendingCount = 0,
                continuousTarget = initialTarget,
                activeAsrUsed = defaultModel,
                voicePhase = VoicePhase.LISTENING,
                partial = "连续监听中（不限时）…",
                voiceLiveOutput = "",
                message = null
            )
        }

        continuousRecorder.start(
            scope = viewModelScope,
            onTick = { elapsedSec, speaking ->
                _state.update {
                    if (!it.continuousActive) it else it.copy(
                        continuousElapsedSec = elapsedSec,
                        partial = if (speaking) "检测到说话…" else "持续监听中…"
                    )
                }
            },
            onSegmentReady = { segment ->
                if (ch.trySend(segment).isSuccess) {
                    _state.update { it.copy(continuousPendingCount = it.continuousPendingCount + 1) }
                }
            },
            onError = { msg ->
                stopContinuousConversation()
                _state.update { it.copy(message = msg) }
            }
        )

        continuousConsumerJob?.cancel()
        continuousConsumerJob = viewModelScope.launch {
            try {
                for (segment in ch) {
                    processContinuousSegment(segment)
                    _state.update {
                        it.copy(continuousPendingCount = (it.continuousPendingCount - 1).coerceAtLeast(0))
                    }
                }
            } finally {
                _state.update {
                    it.copy(
                        continuousPendingCount = 0,
                        translating = false,
                        transcribing = false,
                        voiceLiveOutput = ""
                    )
                }
            }
        }
    }

    fun stopContinuousConversation() {
        continuousRecorder.stop()
        continuousRecorder.mutedForPlayback = false
        continuousChannel?.close()
        continuousChannel = null
        engine.cancel()
        localTts.stopPlayback()
        continuousConsumerJob?.cancel()
        continuousConsumerJob = null
        abandonAudioFocus(continuousFocusToken)
        continuousFocusToken = null
        _state.update {
            it.copy(
                continuousActive = false,
                continuousElapsedSec = 0L,
                continuousPendingCount = 0,
                listening = false,
                transcribing = false,
                translating = false,
                voicePhase = VoicePhase.IDLE,
                activeSpeakerSide = null,
                partial = "",
                voiceLiveOutput = ""
            )
        }
    }

    private suspend fun processContinuousSegment(samples: FloatArray) {
        val (mineLang, partnerLang) = voicePairLanguages()
        val listenTarget = _state.value.continuousTarget
        val installed = asrModels.installedSet()
        if (installed.isEmpty()) return

        // 按连续模式所选监听方向动态选择最稳模型与显式语种
        val (modelType, explicitLang) = when (listenTarget) {
            ContinuousListenTarget.MINE -> {
                val m = resolveAsrModelFor(mineLang) ?: return
                m to mineLang
            }
            ContinuousListenTarget.PARTNER -> {
                val m = resolveAsrModelFor(partnerLang) ?: return
                m to partnerLang
            }
            ContinuousListenTarget.AUTO -> {
                val bothSv = LocalAsrEngine.prefersSenseVoice(mineLang) &&
                    LocalAsrEngine.prefersSenseVoice(partnerLang)
                val m = when {
                    bothSv && AsrModelType.SENSE_VOICE in installed -> AsrModelType.SENSE_VOICE
                    AsrModelType.WHISPER_SMALL in installed -> AsrModelType.WHISPER_SMALL
                    else -> installed.first()
                }
                m to Languages.AUTO
            }
        }

        _state.update {
            it.copy(
                transcribing = true,
                activeAsrUsed = modelType,
                voicePhase = VoicePhase.TRANSCRIBING
            )
        }

        val asrRes = withContext(Dispatchers.Default) {
            runCatching {
                localAsr.transcribeWithLang(samples, AudioRecorder.SAMPLE_RATE, modelType, explicitLang)
            }
        }.getOrNull()

        val text = asrRes?.text?.trim().orEmpty()
        if (LocalAsrEngine.isNoiseOrHallucination(text)) {
            _state.update {
                it.copy(
                    transcribing = false,
                    voicePhase = if (it.continuousActive) VoicePhase.LISTENING else VoicePhase.IDLE
                )
            }
            return
        }

        val side = when (listenTarget) {
            ContinuousListenTarget.MINE -> SpeakerSide.MINE
            ContinuousListenTarget.PARTNER -> SpeakerSide.PARTNER
            ContinuousListenTarget.AUTO ->
                classifyPairSpeaker(asrRes?.detectedLang.orEmpty(), text, mineLang, partnerLang)
        }
        val srcLang = if (side == SpeakerSide.MINE) mineLang else partnerLang
        val tgtLang = if (side == SpeakerSide.MINE) partnerLang else mineLang
        val target = Languages.of(tgtLang) ?: return

        _state.update {
            it.copy(
                transcribing = false,
                translating = true,
                activeSpeakerSide = side,
                voicePhase = VoicePhase.TRANSLATING,
                partial = text,
                voiceLiveOutput = ""
            )
        }

        val prompt = PromptBuilder.build(target.zh, text)
        val builder = StringBuilder()
        val startedAt = SystemClock.elapsedRealtime()
        var deltas = 0

        val outcome = withContext(Dispatchers.Default) {
            runCatching {
                engine.translate(prompt, MAX_NEW_TOKENS) { delta ->
                    deltas += 1
                    builder.append(delta)
                    val snap = builder.toString()
                    _state.update { it.copy(voiceLiveOutput = snap) }
                }
            }
        }

        val outText = builder.toString().trim()
        val elapsedMs = SystemClock.elapsedRealtime() - startedAt
        if (outcome.isSuccess && outText.isNotEmpty()) {
            val seconds = (elapsedMs / 1000.0).coerceAtLeast(0.001)
            val stats = String.format(
                Locale.US, "%.1f tok/s · %.1fs",
                if (deltas > 0) deltas / seconds else 0.0, seconds
            )
            val turn = ConversationTurn(
                id = System.currentTimeMillis(),
                side = side,
                sourceLang = srcLang,
                targetLang = tgtLang,
                sourceText = text,
                targetText = outText,
                stats = stats
            )
            _state.update {
                it.copy(
                    translating = false,
                    voiceLiveOutput = "",
                    voiceTurns = (it.voiceTurns + turn).takeLast(60),
                    voicePhase = if (it.continuousActive) VoicePhase.LISTENING else VoicePhase.IDLE
                )
            }
            recordHistory(srcLang, tgtLang, text, outText)

            // 连续模式下仅在未开启静音字幕时朗读，且播报期间自动静音麦克风防回声
            if (!_state.value.continuousMuteSpeak && _state.value.autoSpeak) {
                val pack = TtsVoicePack.forLanguage(tgtLang)
                if (pack != null && localTts.canSpeak(tgtLang)) {
                    continuousRecorder.mutedForPlayback = true
                    _state.update { it.copy(speaking = true, voicePhase = VoicePhase.SPEAKING) }
                    try {
                        withContext(Dispatchers.Default) {
                            runCatching { localTts.speakBlocking(outText, tgtLang) }
                        }
                    } finally {
                        continuousRecorder.mutedForPlayback = false
                        _state.update {
                            it.copy(
                                speaking = false,
                                voicePhase = if (it.continuousActive) VoicePhase.LISTENING else VoicePhase.IDLE
                            )
                        }
                    }
                }
            }
        } else {
            _state.update {
                it.copy(
                    translating = false,
                    voiceLiveOutput = "",
                    voicePhase = if (it.continuousActive) VoicePhase.LISTENING else VoicePhase.IDLE
                )
            }
        }
    }

    /** 短词语种误判兜底：一键反向重译当前气泡并切换左右归属 */
    fun retranslateTurnOpposite(turn: ConversationTurn) {
        val s = _state.value
        if (s.modelStatus != ModelStatus.Ready) return
        if (s.translating || s.continuousActive) {
            _state.update { it.copy(message = "请先停止当前翻译或连续对话再反向重译") }
            return
        }
        val newSide = if (turn.side == SpeakerSide.MINE) SpeakerSide.PARTNER else SpeakerSide.MINE
        val newSrc = turn.targetLang
        val newTgt = turn.sourceLang
        val target = Languages.of(newTgt) ?: return

        retranslateJob?.cancel()
        retranslateJob = viewModelScope.launch {
            _state.update { it.copy(translating = true) }
            try {
                val prompt = PromptBuilder.build(target.zh, turn.sourceText)
                val builder = StringBuilder()
                val outcome = withContext(Dispatchers.Default) {
                    runCatching {
                        engine.translate(prompt, MAX_NEW_TOKENS) { delta -> builder.append(delta) }
                    }
                }
                val newOut = builder.toString().trim()
                if (outcome.isSuccess && newOut.isNotEmpty()) {
                    _state.update { cur ->
                        cur.copy(
                            voiceTurns = cur.voiceTurns.map { item ->
                                if (item.id == turn.id) {
                                    item.copy(
                                        side = newSide,
                                        sourceLang = newSrc,
                                        targetLang = newTgt,
                                        targetText = newOut
                                    )
                                } else item
                            }
                        )
                    }
                }
            } finally {
                _state.update { it.copy(translating = false) }
            }
        }
    }

    /** 约束到当前语言对 (mineLang ↔ partnerLang) 的二分类语种判断（结合模型 LID + 文字脚本启发） */
    private fun classifyPairSpeaker(
        detectedLang: String,
        text: String,
        mineLang: String,
        partnerLang: String
    ): SpeakerSide {
        val d = detectedLang.lowercase().substringBefore('-')
        val mineBase = mineLang.lowercase().substringBefore('-')
        val partnerBase = partnerLang.lowercase().substringBefore('-')

        // 1. 强脚本特征：汉字（CJK）直接归属中文侧
        val cjkCount = text.count { it in '\u4E00'..'\u9FFF' }
        val cyrCount = text.count { it in '\u0400'..'\u04FF' }
        val latinCount = text.count { it in 'a'..'z' || it in 'A'..'Z' }

        if (cjkCount >= 1 && cjkCount * 2 >= latinCount) {
            if (mineBase == "zh" || mineBase == "yue") return SpeakerSide.MINE
            if (partnerBase == "zh" || partnerBase == "yue") return SpeakerSide.PARTNER
        }
        if (cyrCount >= 2) {
            if (mineBase in setOf("ru", "uz", "uk", "kk", "ky", "bg", "sr", "mn")) return SpeakerSide.MINE
            if (partnerBase in setOf("ru", "uz", "uk", "kk", "ky", "bg", "sr", "mn")) return SpeakerSide.PARTNER
        }

        // 2. 模型显式返回的语种标签命中
        if (d.isNotEmpty()) {
            if (d == mineBase) return SpeakerSide.MINE
            if (d == partnerBase) return SpeakerSide.PARTNER
        }

        // 3. 拉丁字母（英/乌/法/德/西等）与非拉丁语言配对时直接归属拉丁侧
        if (latinCount >= 2 && cjkCount == 0) {
            val mineNonLatin = mineBase in setOf("zh", "yue", "ja", "ko", "ar", "ru", "th", "hi")
            val partnerNonLatin = partnerBase in setOf("zh", "yue", "ja", "ko", "ar", "ru", "th", "hi")
            if (mineNonLatin && !partnerNonLatin) return SpeakerSide.PARTNER
            if (partnerNonLatin && !mineNonLatin) return SpeakerSide.MINE
        }

        return SpeakerSide.MINE
    }

    // ---------------------------------------------------------------- 文本页语音输入

    fun toggleListening(localeTag: String) {
        val current = _state.value
        if (current.useLocalAsr) {
            toggleLocalTextListening()
            return
        }
        stopSpeaking()
        val input = ensureVoice()
        if (current.listening) {
            input.stop()
            _state.update { it.copy(listening = false, partial = "") }
            return
        }
        _state.update { it.copy(listening = true, partial = "", message = null) }
        input.start(localeTag)
    }

    private fun toggleLocalTextListening() {
        val current = _state.value
        if (current.transcribing) return
        if (current.listening) {
            audioRecorder.stop()
            return
        }

        stopSpeaking()
        val routedModel = resolveAsrModelFor(current.sourceLang)
        if (routedModel == null) {
            _state.update { it.copy(needAsrSetup = true) }
            return
        }

        val focusToken = requestAudioFocus()
        _state.update {
            it.copy(
                listening = true,
                activeAsrUsed = routedModel,
                partial = "正在聆听…",
                message = null
            )
        }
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
                abandonAudioFocus(focusToken)
                transcribeLocalTextAudio(samples, routedModel)
            },
            onError = { msg ->
                abandonAudioFocus(focusToken)
                _state.update {
                    it.copy(listening = false, transcribing = false, partial = "", message = msg)
                }
            }
        )
    }

    private fun transcribeLocalTextAudio(samples: FloatArray, modelType: AsrModelType) {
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

    /**
     * 语言感知自动 ASR 路由（单槽位安全，零手动切模型）：
     * - 中/英/日/韩/粤：优先 SenseVoice-Small，未装则回退 Whisper Base
     * - 乌兹别克语等 99 语种：优先 Whisper Base，未装则回退 SenseVoice-Small（并轻提示）
     */
    private fun resolveAsrModelFor(langCode: String): AsrModelType? {
        val installed = asrModels.installedSet()
        _state.update { it.copy(installedAsrModels = installed) }
        if (installed.isEmpty()) return null

        val preferred = if (LocalAsrEngine.prefersSenseVoice(langCode)) {
            AsrModelType.SENSE_VOICE
        } else {
            AsrModelType.WHISPER_SMALL
        }
        return when {
            preferred in installed -> preferred
            else -> installed.first()
        }
    }

    private fun startSystemVoiceForTurn(
        side: SpeakerSide,
        srcLang: String,
        tgtLang: String,
        localeTag: String
    ) {
        val input = VoiceInput(getApplication()).apply {
            onPartial = { text -> _state.update { it.copy(partial = text) } }
            onListeningChanged = { listening ->
                _state.update {
                    it.copy(
                        listening = listening,
                        voicePhase = when {
                            listening -> VoicePhase.LISTENING
                            it.voicePhase == VoicePhase.LISTENING -> VoicePhase.IDLE
                            else -> it.voicePhase
                        },
                        activeSpeakerSide = if (!listening && it.voicePhase == VoicePhase.LISTENING) null else it.activeSpeakerSide
                    )
                }
            }
            onError = { msg ->
                _state.update {
                    it.copy(
                        listening = false,
                        voicePhase = VoicePhase.IDLE,
                        activeSpeakerSide = null,
                        partial = "",
                        message = msg
                    )
                }
            }
            onResult = { text ->
                asrTranscribeJob?.cancel()
                asrTranscribeJob = viewModelScope.launch {
                    translateVoiceTurn(side, srcLang, tgtLang, text.trim())
                }
            }
        }
        voice?.release()
        voice = input
        _state.update {
            it.copy(
                listening = true,
                voicePhase = VoicePhase.LISTENING,
                activeSpeakerSide = side,
                partial = "",
                message = null
            )
        }
        input.start(localeTag)
    }

    // ---------------------------------------------------------------- ASR 模型管理

    fun toggleUseLocalAsr() {
        val next = !_state.value.useLocalAsr
        if (next) {
            voice?.stop()
        } else {
            audioRecorder.cancel()
        }
        prefs.edit().putBoolean(KEY_USE_LOCAL_ASR, next).apply()
        _state.update {
            it.copy(useLocalAsr = next, listening = false, voicePhase = VoicePhase.IDLE, partial = "")
        }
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
                message = "首选语音模型已设为 ${type.title}（双模型均安装时将按语种自动调度）"
            )
        }
    }

    fun downloadAsrModel(type: AsrModelType) {
        if (_state.value.asrDownload != null) {
            _state.update { it.copy(message = "已有语音模型正在下载中") }
            return
        }
        val required = (type.approxMb + 150) * 1_000_000L
        if (models.freeSpaceBytes() < required) {
            _state.update { it.copy(message = "剩余存储空间不足，无法下载 ${type.title}") }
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
                if (e is CancellationException) {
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

    // ---------------------------------------------------------------- 离线朗读（TTS）

    fun speakOutput() {
        val current = _state.value
        speakInternal(text = current.output, langCode = current.targetLang, manual = true, fromVoice = false)
    }

    fun stopSpeaking() {
        ttsSpeakJob?.cancel()
        ttsSpeakJob = null
        localTts.stopPlayback()
        speaker?.stop()
        abandonAudioFocus()
        _state.update {
            it.copy(
                speaking = false,
                voicePhase = if (it.voicePhase == VoicePhase.SPEAKING) VoicePhase.IDLE else it.voicePhase
            )
        }
    }

    private fun speakInternal(
        text: String,
        langCode: String,
        manual: Boolean,
        fromVoice: Boolean
    ) {
        val clean = text.trim()
        if (clean.isEmpty()) return

        val offlinePack = TtsVoicePack.forLanguage(langCode)

        if (offlinePack != null && localTts.canSpeak(langCode)) {
            if (isMediaVolumeMuted()) {
                _state.update { it.copy(message = "媒体音量为 0，请调大手机音量") }
            }
            ttsSpeakJob?.cancel()
            localTts.stopPlayback()
            ttsSpeakJob = viewModelScope.launch {
                val duringContinuous = _state.value.continuousActive
                val focusToken = if (duringContinuous) null else requestAudioFocus()
                if (duringContinuous) continuousRecorder.mutedForPlayback = true
                _state.update {
                    it.copy(
                        speaking = true,
                        voicePhase = if (fromVoice || duringContinuous) VoicePhase.SPEAKING else it.voicePhase
                    )
                }
                try {
                    val outcome = withContext(Dispatchers.Default) {
                        runCatching { localTts.speakBlocking(clean, langCode) }
                    }
                    outcome.onFailure { e ->
                        if (e !is CancellationException) {
                            _state.update {
                                it.copy(message = "离线朗读失败：${e.message ?: "未知错误"}")
                            }
                        }
                    }
                } finally {
                    if (duringContinuous) continuousRecorder.mutedForPlayback = false
                    if (focusToken != null) abandonAudioFocus(focusToken)
                    _state.update {
                        it.copy(
                            speaking = false,
                            voicePhase = when {
                                it.voicePhase != VoicePhase.SPEAKING -> it.voicePhase
                                it.continuousActive -> VoicePhase.LISTENING
                                else -> VoicePhase.IDLE
                            }
                        )
                    }
                }
            }
            return
        }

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

        val localeTag = Languages.of(langCode)?.localeTag ?: "en"
        manualSpeak = manual
        ensureSpeaker().speak(clean, localeTag)
    }

    fun downloadTtsPack(pack: TtsVoicePack) {
        if (_state.value.ttsDownload != null) {
            _state.update { it.copy(message = "已有语音包正在下载中") }
            return
        }
        val required = (pack.approxMb + 100) * 1_000_000L
        if (models.freeSpaceBytes() < required) {
            _state.update { it.copy(message = "剩余存储空间不足，无法下载 ${pack.title}") }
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
                if (e is CancellationException) {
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

    fun toggleAutoSpeak() {
        val next = !_state.value.autoSpeak
        prefs.edit().putBoolean(KEY_AUTO_SPEAK, next).apply()
        _state.update { it.copy(autoSpeak = next) }
    }

    private fun recordHistory(srcLang: String, tgtLang: String, src: String, tgt: String) {
        val item = HistoryItem(
            id = System.currentTimeMillis(),
            time = System.currentTimeMillis(),
            sourceLang = srcLang,
            targetLang = tgtLang,
            source = src,
            target = tgt
        )
        val merged = historyRepo.add(_state.value.history, item)
        _state.update { it.copy(history = merged) }
    }

    private fun isMediaVolumeMuted(): Boolean {
        val am = audioManager ?: return false
        return runCatching { am.getStreamVolume(AudioManager.STREAM_MUSIC) == 0 }.getOrDefault(false)
    }

    private fun requestAudioFocus(): AudioFocusRequest? {
        val am = audioManager ?: return null
        return runCatching {
            val req = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT)
                .setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_MEDIA)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                        .build()
                )
                .build()
            focusRequest = req
            am.requestAudioFocus(req)
            req
        }.getOrNull()
    }

    private fun abandonAudioFocus(token: AudioFocusRequest? = null) {
        val am = audioManager ?: return
        val current = focusRequest ?: return
        if (token != null && current !== token) return
        focusRequest = null
        runCatching { am.abandonAudioFocusRequest(current) }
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
                    "系统没有可用的语音合成引擎（$detail）。建议在设置中下载内置离线语音包。"
                }
                is Speaker.Issue.NoVoice ->
                    "当前语音引擎缺少「${issue.languageName}」的语音包。"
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

    fun speakWithEnglishFallback() {
        val out = _state.value.output
        dismissSpeechIssue()
        if (out.isBlank()) return
        ensureSpeaker().speak(out, "en")
        _state.update { it.copy(message = "该语言无语音包，已用英语语音近似朗读") }
    }

    override fun onCleared() {
        super.onCleared()
        continuousRecorder.stop()
        continuousChannel?.close()
        audioRecorder.cancel()
        engine.cancel()
        localAsr.release()
        localTts.release()
        abandonAudioFocus()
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
