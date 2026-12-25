package com.hymt.offline.speech

import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import com.hymt.offline.data.TtsModelManager
import com.hymt.offline.data.TtsVoicePack
import com.k2fsa.sherpa.onnx.OfflineTts
import com.k2fsa.sherpa.onnx.OfflineTtsConfig
import com.k2fsa.sherpa.onnx.OfflineTtsModelConfig
import com.k2fsa.sherpa.onnx.OfflineTtsVitsModelConfig
import kotlin.math.roundToInt

/**
 * 基于 sherpa-onnx + Android AudioTrack 的纯离线语音朗读引擎。
 *
 * 完全不依赖手机系统 TTS 引擎与第三方语音 App，直接合成 PCM 并播放。
 * 支持：
 * - [TtsVoicePack.ZH_EN]：中文 + 英语（MeloTTS INT8）
 * - [TtsVoicePack.UZ]：乌兹别克语（Meta MMS VITS + 拉丁转西里尔预处理）
 */
class LocalTtsEngine(private val modelManager: TtsModelManager) {

    private val lock = Any()
    private var tts: OfflineTts? = null
    private var loadedPack: TtsVoicePack? = null

    @Volatile
    private var activeTrack: AudioTrack? = null

    fun canSpeak(langCode: String): Boolean {
        val pack = TtsVoicePack.forLanguage(langCode) ?: return false
        return modelManager.isInstalled(pack)
    }

    /**
     * 在后台线程同步合成并播放音频。
     * @throws IllegalStateException 未安装对应语音包或合成失败时抛出
     */
    fun speakBlocking(text: String, langCode: String) {
        val clean = text.trim()
        if (clean.isEmpty()) return

        val pack = TtsVoicePack.forLanguage(langCode)
            ?: throw IllegalStateException("离线朗读暂不支持该语言")

        stopPlayback()

        val preparedText = if (pack == TtsVoicePack.UZ) {
            UzbekTransliterator.toCyrillic(clean).lowercase()
        } else {
            clean
        }

        val audio = synchronized(lock) {
            val engine = ensureLoaded(pack)
            engine.generate(text = preparedText, sid = 0, speed = 1.0f)
        }

        if (audio.samples.isEmpty() || audio.sampleRate <= 0) {
            throw IllegalStateException("离线语音合成未生成有效音频")
        }

        playPcm(audio.samples, audio.sampleRate)
    }

    fun stopPlayback() {
        val track = activeTrack
        activeTrack = null
        if (track != null) {
            runCatching { track.pause() }
            runCatching { track.flush() }
            runCatching { track.stop() }
            runCatching { track.release() }
        }
    }

    fun release() {
        stopPlayback()
        synchronized(lock) {
            runCatching { tts?.release() }
            tts = null
            loadedPack = null
        }
    }

    private fun ensureLoaded(pack: TtsVoicePack): OfflineTts {
        val existing = tts
        if (existing != null && loadedPack == pack) {
            return existing
        }
        runCatching { tts?.release() }
        tts = null
        loadedPack = null

        if (!modelManager.isInstalled(pack)) {
            throw IllegalStateException("离线语音包「${pack.title}」尚未下载")
        }

        val threads = Runtime.getRuntime().availableProcessors().coerceIn(2, 4)
        val config = when (pack) {
            TtsVoicePack.ZH_EN -> {
                val modelPath = modelManager.fileOf(pack, TtsModelManager.MELO_MODEL).absolutePath
                val lexiconPath = modelManager.fileOf(pack, TtsModelManager.MELO_LEXICON).absolutePath
                val tokensPath = modelManager.fileOf(pack, TtsModelManager.MELO_TOKENS).absolutePath
                val phoneFst = modelManager.fileOf(pack, TtsModelManager.MELO_PHONE_FST).absolutePath
                val dateFst = modelManager.fileOf(pack, TtsModelManager.MELO_DATE_FST).absolutePath
                val numberFst = modelManager.fileOf(pack, TtsModelManager.MELO_NUMBER_FST).absolutePath
                OfflineTtsConfig(
                    model = OfflineTtsModelConfig(
                        vits = OfflineTtsVitsModelConfig(
                            model = modelPath,
                            lexicon = lexiconPath,
                            tokens = tokensPath
                        ),
                        numThreads = threads,
                        debug = false,
                        provider = "cpu"
                    ),
                    ruleFsts = "$phoneFst,$dateFst,$numberFst",
                    maxNumSentences = 1
                )
            }

            TtsVoicePack.UZ -> {
                val modelPath = modelManager.fileOf(pack, TtsModelManager.UZ_MODEL).absolutePath
                val tokensPath = modelManager.fileOf(pack, TtsModelManager.UZ_TOKENS).absolutePath
                OfflineTtsConfig(
                    model = OfflineTtsModelConfig(
                        vits = OfflineTtsVitsModelConfig(
                            model = modelPath,
                            tokens = tokensPath
                        ),
                        numThreads = threads,
                        debug = false,
                        provider = "cpu"
                    ),
                    maxNumSentences = 1
                )
            }
        }

        val created = OfflineTts(assetManager = null, config = config)
        tts = created
        loadedPack = pack
        return created
    }

    private fun playPcm(samples: FloatArray, sampleRate: Int) {
        val pcm16 = ShortArray(samples.size) { idx ->
            (samples[idx].coerceIn(-1.0f, 1.0f) * 32767.0f).roundToInt().toShort()
        }
        val minBuf = AudioTrack.getMinBufferSize(
            sampleRate,
            AudioFormat.CHANNEL_OUT_MONO,
            AudioFormat.ENCODING_PCM_16BIT
        )
        val bufferBytes = maxOf(minBuf * 2, 8192)
        val track = AudioTrack.Builder()
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                    .build()
            )
            .setAudioFormat(
                AudioFormat.Builder()
                    .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                    .setSampleRate(sampleRate)
                    .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                    .build()
            )
            .setBufferSizeInBytes(bufferBytes)
            .setTransferMode(AudioTrack.MODE_STREAM)
            .build()

        activeTrack = track
        try {
            track.play()
            var offset = 0
            val chunk = 4096
            while (offset < pcm16.size && activeTrack === track) {
                val count = minOf(chunk, pcm16.size - offset)
                val written = track.write(pcm16, offset, count)
                if (written <= 0) break
                offset += written
            }
        } finally {
            if (activeTrack === track) {
                activeTrack = null
            }
            runCatching { track.stop() }
            runCatching { track.release() }
        }
    }
}
