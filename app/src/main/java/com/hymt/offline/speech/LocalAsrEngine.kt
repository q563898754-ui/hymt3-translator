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

/**
 * 基于 sherpa-onnx 的本地离线语音识别引擎。
 *
 * 支持两种模型按需切换：
 * - [AsrModelType.SENSE_VOICE]：中/英/日/韩/粤极速识别，自带标点与语种自动检测
 * - [AsrModelType.WHISPER_BASE]：99 语种（含乌兹别克语 uz）离线识别
 *
 * 线程安全：所有加载、推理与释放均在同步锁内串行执行。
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
    ): String = synchronized(lock) {
        val targetLang = mapLanguage(type, sourceLang)
        val rec = ensureLoaded(type, targetLang)
        val stream = rec.createStream()
        try {
            stream.acceptWaveform(samples, sampleRate)
            rec.decode(stream)
            val raw = rec.getResult(stream).text
            cleanText(raw)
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

            AsrModelType.WHISPER_BASE -> {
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
        AsrModelType.SENSE_VOICE -> when (sourceLang) {
            "zh", "zh-TR" -> "zh"
            "en" -> "en"
            "ja" -> "ja"
            "ko" -> "ko"
            "yue" -> "yue"
            else -> "auto"
        }

        AsrModelType.WHISPER_BASE -> when {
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

    /** 清理可能残留的特殊标记（如 <|zh|>、<|NEUTRAL|> 等） */
    private fun cleanText(raw: String): String =
        raw.replace(SPECIAL_TOKEN_REGEX, "").trim()

    companion object {
        private val SPECIAL_TOKEN_REGEX = Regex("<\\|[^|]+\\|>")
    }
}
