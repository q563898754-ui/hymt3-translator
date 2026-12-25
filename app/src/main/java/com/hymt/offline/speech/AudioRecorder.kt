package com.hymt.offline.speech

import android.annotation.SuppressLint
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlin.math.sqrt

/**
 * 基于 Android 原生 AudioRecord 的 16kHz 单声道 PCM 录音器。
 *
 * 直接采集麦克风音频喂给本地 sherpa-onnx 识别引擎，彻底绕开各厂商 ROM
 * 对系统 SpeechRecognizer / RecognitionService 的限制。
 *
 * 支持能量门限自动判停：检测到人声后若连续静音超过 [SILENCE_STOP_MS]，
 * 自动结束录音并把采样交给上层识别；用户也可以随时手动点击停止。
 */
class AudioRecorder {

    private var recordJob: Job? = null

    @Volatile
    private var stopRequested = false

    val isRecording: Boolean
        get() = recordJob?.isActive == true

    /**
     * 开始录音。
     * @param scope 用于承载后台录音协程的 Scope
     * @param autoStopOnSilence 是否在说完停顿后自动结束录音
     * @param onProgress 录音进度回调（已录秒数，当前是否检测到人声）
     * @param onFinished 录音完成回调，返回 16kHz 归一化 FloatArray（-1f..1f）
     * @param onError 启动或录音失败回调
     */
    @SuppressLint("MissingPermission")
    fun start(
        scope: CoroutineScope,
        autoStopOnSilence: Boolean = true,
        onProgress: (elapsedSec: Float, speaking: Boolean) -> Unit,
        onFinished: (FloatArray) -> Unit,
        onError: (String) -> Unit
    ) {
        if (isRecording) return
        stopRequested = false

        recordJob = scope.launch(Dispatchers.IO) {
            val minBuf = AudioRecord.getMinBufferSize(
                SAMPLE_RATE,
                AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_16BIT
            )
            if (minBuf <= 0) {
                onError("当前设备不支持 16kHz 录音")
                return@launch
            }
            val bufferSize = maxOf(minBuf * 2, SAMPLE_RATE / 2 * 2) // 至少 0.5 秒缓冲
            val recorder = createRecorder(bufferSize)
            if (recorder == null) {
                onError("无法打开麦克风，请检查系统录音权限是否被隐私保护拦截")
                return@launch
            }

            val samples = FloatArrayList(SAMPLE_RATE * 10)
            val readBuf = ShortArray(CHUNK_SAMPLES)
            var speechDetected = false
            var speechMs = 0L
            var silenceMs = 0L
            var totalMs = 0L
            var lastEmitMs = 0L

            try {
                recorder.startRecording()
                if (recorder.recordingState != AudioRecord.RECORDSTATE_RECORDING) {
                    onError("麦克风启动失败，可能正被其他应用占用")
                    return@launch
                }

                while (isActive && !stopRequested && samples.size < MAX_SAMPLES) {
                    val read = recorder.read(readBuf, 0, readBuf.size)
                    if (read < 0) {
                        onError("麦克风读取异常（错误码 $read）")
                        return@launch
                    }
                    if (read == 0) continue

                    var sumSq = 0.0
                    for (i in 0 until read) {
                        val f = readBuf[i] / 32768.0f
                        samples.add(f)
                        sumSq += f * f
                    }
                    val rms = sqrt(sumSq / read)
                    val chunkMs = (read * 1000L) / SAMPLE_RATE
                    totalMs += chunkMs

                    val speaking = rms >= SPEECH_RMS_THRESHOLD
                    if (speaking) {
                        speechMs += chunkMs
                        silenceMs = 0L
                        if (speechMs >= MIN_SPEECH_MS) {
                            speechDetected = true
                        }
                    } else if (speechDetected) {
                        silenceMs += chunkMs
                    }

                    if (totalMs - lastEmitMs >= 150L) {
                        lastEmitMs = totalMs
                        onProgress(totalMs / 1000f, speaking)
                    }

                    if (autoStopOnSilence && speechDetected && silenceMs >= SILENCE_STOP_MS) {
                        break
                    }
                }
            } catch (e: Exception) {
                onError("录音异常：${e.message ?: "未知错误"}")
                return@launch
            } finally {
                runCatching {
                    if (recorder.recordingState == AudioRecord.RECORDSTATE_RECORDING) {
                        recorder.stop()
                    }
                }
                runCatching { recorder.release() }
            }

            if (!isActive) return@launch
            val audio = samples.toFloatArray()
            if (audio.size < SAMPLE_RATE / 4) {
                onError("录音时间太短，请再说一次")
            } else {
                onFinished(audio)
            }
        }
    }

    /** 请求正常停止录音并触发识别 */
    fun stop() {
        stopRequested = true
    }

    /** 立即取消录音且不触发识别 */
    fun cancel() {
        stopRequested = true
        recordJob?.cancel()
        recordJob = null
    }

    @SuppressLint("MissingPermission")
    private fun createRecorder(bufferSize: Int): AudioRecord? {
        val sources = intArrayOf(
            MediaRecorder.AudioSource.VOICE_RECOGNITION,
            MediaRecorder.AudioSource.MIC
        )
        for (source in sources) {
            val rec = runCatching {
                AudioRecord(
                    source,
                    SAMPLE_RATE,
                    AudioFormat.CHANNEL_IN_MONO,
                    AudioFormat.ENCODING_PCM_16BIT,
                    bufferSize
                )
            }.getOrNull()
            if (rec != null) {
                if (rec.state == AudioRecord.STATE_INITIALIZED) {
                    return rec
                }
                runCatching { rec.release() }
            }
        }
        return null
    }

    /** 轻量动态浮点数组，避免 List<Float> 装箱带来的 GC 压力 */
    private class FloatArrayList(initialCapacity: Int) {
        private var data = FloatArray(initialCapacity)
        var size = 0
            private set

        fun add(value: Float) {
            if (size == data.size) {
                data = data.copyOf(data.size * 2)
            }
            data[size++] = value
        }

        fun toFloatArray(): FloatArray = data.copyOf(size)
    }

    companion object {
        const val SAMPLE_RATE = 16000
        private const val CHUNK_SAMPLES = 1600 // 100ms
        private const val MAX_SAMPLES = SAMPLE_RATE * 30 // 单次最多 30 秒
        private const val SPEECH_RMS_THRESHOLD = 0.015
        private const val MIN_SPEECH_MS = 300L
        private const val SILENCE_STOP_MS = 1800L
    }
}
