package com.hymt.offline.speech

import com.hymt.offline.data.AsrModelManager
import com.hymt.offline.data.AsrModelType
import com.hymt.offline.data.Languages
import com.k2fsa.sherpa.onnx.FeatureConfig
import com.k2fsa.sherpa.onnx.OfflineModelConfig
import com.k2fsa.sherpa.onnx.OfflineRecognizer
import com.k2fsa.sherpa.onnx.OfflineRecognizerConfig
import com.k2fsa.sherpa.onnx.OfflineSenseVoiceModelConfig
import com.k2fsa.sherpa.onnx.OfflineWhisperModelConfig

data class AsrResult(
    val text: String,
    val detectedLang: String
)

/**
 * 基于 sherpa-onnx 的本地离线语音识别引擎（单槽位加载，保护 8GB 内存设备）。
 *
 * - [AsrModelType.SENSE_VOICE]：始终以 `language = "auto"` 加载，覆盖中/英/日/韩/粤且切语种零重载。
 * - [AsrModelType.WHISPER_BASE]：覆盖 99 语种（含乌兹别克语 `uz`），支持指定语种或空串自动语种检测。
 */
class LocalAsrEngine(private val modelManager: AsrModelManager) {

    private val lock = Any()
    private var recognizer: OfflineRecognizer? = null
    private var loadedType: AsrModelType? = null
    private var loadedLang: String? = null

    fun transcribe(
        samples: FloatArray,
        sampleRate: Int,
        type: AsrModelType,
        sourceLang: String
    ): String = transcribeWithLang(samples, sampleRate, type, sourceLang).text

    /** 返回清洗后的文本以及模型识别出的语种标签（如 "zh" / "en" / "uz"） */
    fun transcribeWithLang(
        samples: FloatArray,
        sampleRate: Int,
        type: AsrModelType,
        sourceLang: String
    ): AsrResult = synchronized(lock) {
        val targetLang = mapLanguage(type, sourceLang)
        val rec = ensureLoaded(type, targetLang)
        val stream = rec.createStream()
        try {
            stream.acceptWaveform(samples, sampleRate)
            rec.decode(stream)
            val res = rec.getResult(stream)
            val cleanedLang = res.lang.replace(SPECIAL_TOKEN_REGEX, "").trim().lowercase()
                .ifEmpty { extractLangTag(res.lang) }
            AsrResult(
                text = cleanText(res.text),
                detectedLang = cleanedLang
            )
        } finally {
            stream.release()
        }
    }

    fun release() = synchronized(lock) {
        runCatching { recognizer?.release() }
        recognizer = null
        loadedType = null
        loadedLang = null
    }

    private fun ensureLoaded(type: AsrModelType, lang: String): OfflineRecognizer {
        val existing = recognizer
        if (existing != null && loadedType == type && loadedLang == lang) {
            return existing
        }
        release()

        if (!modelManager.isInstalled(type)) {
            throw IllegalStateException("本地语音模型「${type.title}」尚未下载")
        }

        val threads = Runtime.getRuntime().availableProcessors().coerceIn(2, 4)
        val modelConfig = when (type) {
            AsrModelType.SENSE_VOICE -> {
                val modelPath = modelManager.fileOf(type, AsrModelManager.SENSE_VOICE_MODEL).absolutePath
                val tokensPath = modelManager.fileOf(type, AsrModelManager.SENSE_VOICE_TOKENS).absolutePath
                OfflineModelConfig(
                    senseVoice = OfflineSenseVoiceModelConfig(
                        model = modelPath,
                        language = lang,
                        useInverseTextNormalization = true
                    ),
                    tokens = tokensPath,
                    numThreads = threads,
                    provider = "cpu",
                    debug = false
                )
            }

            AsrModelType.WHISPER_SMALL -> {
                val encoderPath = modelManager.fileOf(type, AsrModelManager.WHISPER_ENCODER).absolutePath
                val decoderPath = modelManager.fileOf(type, AsrModelManager.WHISPER_DECODER).absolutePath
                val tokensPath = modelManager.fileOf(type, AsrModelManager.WHISPER_TOKENS).absolutePath
                OfflineModelConfig(
                    whisper = OfflineWhisperModelConfig(
                        encoder = encoderPath,
                        decoder = decoderPath,
                        language = lang,
                        task = "transcribe"
                    ),
                    tokens = tokensPath,
                    numThreads = threads,
                    provider = "cpu",
                    debug = false
                )
            }
        }

        val config = OfflineRecognizerConfig(
            featConfig = FeatureConfig(sampleRate = AudioRecorder.SAMPLE_RATE, featureDim = 80),
            modelConfig = modelConfig,
            decodingMethod = "greedy_search"
        )
        val created = OfflineRecognizer(assetManager = null, config = config)
        recognizer = created
        loadedType = type
        loadedLang = lang
        return created
    }

    private fun mapLanguage(type: AsrModelType, sourceLang: String): String = when (type) {
        // SenseVoice 使用 auto 可在 zh/en/ja/ko/yue 间免重载切换，避免多轮对讲重复加载权重
        AsrModelType.SENSE_VOICE -> "auto"

        AsrModelType.WHISPER_SMALL -> when {
            sourceLang == Languages.AUTO -> ""
            sourceLang == "zh-TR" -> "zh"
            sourceLang == "yue" -> "yue"
            sourceLang == "kk-Cyrl" -> "kk"
            sourceLang == "mn-Cyrl" -> "mn"
            sourceLang == "nb" -> "no"
            sourceLang == "ckb" -> "ku"
            sourceLang.contains('-') -> sourceLang.substringBefore('-')
            else -> sourceLang
        }
    }

    private fun cleanText(raw: String): String =
        raw.replace(SPECIAL_TOKEN_REGEX, "").trim()

    private fun extractLangTag(raw: String): String {
        val m = LANG_TAG_REGEX.find(raw) ?: return ""
        return m.groupValues.getOrNull(1)?.lowercase() ?: ""
    }

    companion object {
        private val SPECIAL_TOKEN_REGEX = Regex("<\\|[^|]+\\|>")
        private val LANG_TAG_REGEX = Regex("<\\|([a-zA-Z]{2,3})\\|>")
        private val BRACKET_ONLY_REGEX = Regex("^[\\[\\(（【].*[\\]\\)）】]$")
        private val SENSE_VOICE_LANGS = setOf("zh", "zh-TR", "en", "ja", "ko", "yue")
        private val HALLUCINATIONS = setOf(
            "blank_audio", "inaudible", "music", "applause", "laughter", "silence",
            "听不见", "音乐", "掌声", "笑声", "静音"
        )

        /** 判断某语言是否适合优先走极速 SenseVoice-Small */
        fun prefersSenseVoice(langCode: String): Boolean =
            langCode == Languages.AUTO || langCode in SENSE_VOICE_LANGS

        /** 过滤 Whisper / SenseVoice 在静音或底噪下的常见幻觉文本 */
        fun isNoiseOrHallucination(text: String): Boolean {
            val t = text.trim()
            if (t.isEmpty()) return true
            if (BRACKET_ONLY_REGEX.matches(t)) return true
            val stripped = t.trim('[', ']', '(', ')', '（', '）', '【', '】', '.', '。', '!', '！', '?', '？', ',', '，', ' ')
            if (stripped.isEmpty()) return true
            if (stripped.lowercase() in HALLUCINATIONS) return true
            return false
        }
    }
}
