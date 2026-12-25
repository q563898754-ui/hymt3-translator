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
import java.util.concurrent.atomic.AtomicInteger
import kotlin.math.sqrt

/**
 * 基于 Android 原生 AudioRecord 的 16kHz 单声道 PCM 录音器。
 *
 * - 直接采集麦克风音频喂给本地 sherpa-onnx 识别引擎，彻底绕开各厂商 ROM
 *   对系统 SpeechRecognizer / RecognitionService 的限制。
 * - 使用 [AtomicInteger] CAS 峰值保持桥接实时 RMS 给 60fps 声波层，零对象分配且不丢爆破音峰值。
 * - 内置全零音频流检测（拦截小米「空白通行证」等隐私保护静默返回全 0 样本的情况）。
 */
class AudioRecorder {

    private var recordJob: Job? = null

    @Volatile
    private var stopRequested = false

    /** 跨线程零装箱 RMS 峰值寄存器（Float.toRawBits），供 UI Draw 阶段每帧消费 */
    private val peakRmsBits = AtomicInteger(0)

    val isRecording: Boolean
        get() = recordJob?.isActive == true

    /** 消费并清零本帧累计的最大归一化 RMS（0f..1f） */
    fun consumePeakRms(): Float = Float.fromBits(peakRmsBits.getAndSet(0))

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
        peakRmsBits.set(0)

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
            val bufferSize = maxOf(minBuf * 2, SAMPLE_RATE / 2 * 2)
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
            var sawNonZeroSample = false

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
                        val raw = readBuf[i]
                        if (raw != 0.toShort()) sawNonZeroSample = true
                        val f = raw / 32768.0f
                        samples.add(f)
                        sumSq += f * f
                    }
                    val rms = sqrt(sumSq / read).toFloat()
                    // 归一化到 0..1 供声波可视化（正常人声 RMS 约 0.02..0.25）
                    val normalized = (rms / 0.22f).coerceIn(0f, 1f)
                    publishPeakRms(normalized)

                    val chunkMs = (read * 1000L) / SAMPLE_RATE
                    totalMs += chunkMs

                    // 全零音频流保护：持续 1.5s 全部是绝对 0，多为系统隐私「空白通行证」拦截
                    if (!sawNonZeroSample && totalMs >= ZERO_STREAM_GUARD_MS) {
                        onError("麦克风返回静音空流，请检查系统权限中是否开启了「空白通行证/录音拦截」")
                        return@launch
                    }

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
                peakRmsBits.set(0)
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

    fun stop() {
        stopRequested = true
    }

    fun cancel() {
        stopRequested = true
        peakRmsBits.set(0)
        recordJob?.cancel()
        recordJob = null
    }

    private fun publishPeakRms(value: Float) {
        while (true) {
            val prevBits = peakRmsBits.get()
            val prev = Float.fromBits(prevBits)
            if (value <= prev) return
            if (peakRmsBits.compareAndSet(prevBits, value.toRawBits())) return
        }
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
        private const val CHUNK_SAMPLES = 640 // 40ms (~25Hz RMS 更新，声波更跟手)
        private const val MAX_SAMPLES = SAMPLE_RATE * 30
        private const val SPEECH_RMS_THRESHOLD = 0.015f
        private const val MIN_SPEECH_MS = 300L
        private const val SILENCE_STOP_MS = 1800L
        private const val ZERO_STREAM_GUARD_MS = 1500L
    }
}
