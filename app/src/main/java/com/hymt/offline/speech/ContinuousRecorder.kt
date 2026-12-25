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
 * 无限时长连续录音与自动分段器（用于「免按键连续对话」模式）。
 *
 * - 无总时长上限（可连续运行数十分钟），持续通过 `AudioRecord` 采集 16kHz 单声道 PCM；
 * - 维护 320ms 预录音环形缓冲，避免每句话开头第一个音节被截断；
 * - 双条件自动切段：
 *   1. 说话后静音超过 [SILENCE_CUT_MS]（约 0.95 秒）→ 立刻切出完整句子送后台队列，麦克风无缝继续录下一句；
 *   2. 连续不停顿讲话达到 [MAX_SEGMENT_MS]（22 秒，安全落在 Whisper 30s 窗口内）→ 强制切段送出并无缝续录；
 * - 支持 [mutedForPlayback] 门控：外放朗读期间静音丢弃样本防止回声自录，静音字幕或戴耳机时保持 false 全程零中断。
 */
class ContinuousRecorder {

    private var recordJob: Job? = null
    private val peakRmsBits = AtomicInteger(0)

    @Volatile
    var mutedForPlayback: Boolean = false

    val isRunning: Boolean
        get() = recordJob?.isActive == true

    fun consumePeakRms(): Float = Float.fromBits(peakRmsBits.getAndSet(0))

    @SuppressLint("MissingPermission")
    fun start(
        scope: CoroutineScope,
        onTick: (elapsedSec: Long, speaking: Boolean) -> Unit,
        onSegmentReady: (FloatArray) -> Unit,
        onError: (String) -> Unit
    ) {
        if (isRunning) return
        peakRmsBits.set(0)

        recordJob = scope.launch(Dispatchers.IO) {
            val minBuf = AudioRecord.getMinBufferSize(
                AudioRecorder.SAMPLE_RATE,
                AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_16BIT
            )
            if (minBuf <= 0) {
                onError("当前设备不支持 16kHz 录音")
                return@launch
            }
            val bufferSize = maxOf(minBuf * 2, AudioRecorder.SAMPLE_RATE)
            val recorder = createRecorder(bufferSize)
            if (recorder == null) {
                onError("无法打开麦克风，请检查系统录音权限")
                return@launch
            }

            val readBuf = ShortArray(CHUNK_SAMPLES)
            val preRoll = FloatArray(PRE_ROLL_SAMPLES)
            var preRollPos = 0
            var preRollFilled = false

            val segment = FloatArrayList(AudioRecorder.SAMPLE_RATE * 10)
            var inSpeech = false
            var speechMs = 0L
            var silenceMs = 0L
            var segmentMs = 0L
            var segmentPeakRms = 0f
            var totalMs = 0L
            var lastTickSec = -1L
            var sawNonZero = false

            try {
                recorder.startRecording()
                if (recorder.recordingState != AudioRecord.RECORDSTATE_RECORDING) {
                    onError("麦克风启动失败，可能正被其他应用占用")
                    return@launch
                }

                while (isActive) {
                    val read = recorder.read(readBuf, 0, readBuf.size)
                    if (read < 0) {
                        onError("麦克风读取异常（错误码 $read）")
                        return@launch
                    }
                    if (read == 0) continue

                    val chunkMs = (read * 1000L) / AudioRecorder.SAMPLE_RATE
                    totalMs += chunkMs

                    val sec = totalMs / 1000L
                    if (sec != lastTickSec) {
                        lastTickSec = sec
                        onTick(sec, inSpeech && !mutedForPlayback)
                    }

                    // 外放朗读避让回声：直接丢弃样本并重置当前静音状态与预录音缓冲
                    if (mutedForPlayback) {
                        peakRmsBits.set(0)
                        if (inSpeech && segment.size >= MIN_EMIT_SAMPLES && segmentPeakRms >= MIN_PEAK_RMS) {
                            onSegmentReady(segment.toFloatArray())
                        }
                        segment.clear()
                        inSpeech = false
                        speechMs = 0L
                        silenceMs = 0L
                        segmentMs = 0L
                        segmentPeakRms = 0f
                        preRollPos = 0
                        preRollFilled = false
                        continue
                    }

                    var sumSq = 0.0
                    for (i in 0 until read) {
                        val raw = readBuf[i]
                        if (raw != 0.toShort()) sawNonZero = true
                        val f = raw / 32768.0f
                        sumSq += f * f
                    }

                    if (!sawNonZero && totalMs >= ZERO_STREAM_GUARD_MS) {
                        onError("麦克风返回静音空流，请检查系统隐私「空白通行证/录音拦截」设置")
                        return@launch
                    }

                    val rms = sqrt(sumSq / read).toFloat()
                    publishPeakRms((rms / 0.22f).coerceIn(0f, 1f))
                    val speaking = rms >= SPEECH_RMS_THRESHOLD

                    if (!inSpeech) {
                        if (speaking) {
                            // 将预录音缓冲写入新段头部，保住首个音节
                            inSpeech = true
                            speechMs = chunkMs
                            silenceMs = 0L
                            segmentMs = 0L
                            segmentPeakRms = rms
                            segment.clear()
                            if (preRollFilled) {
                                for (k in preRollPos until PRE_ROLL_SAMPLES) segment.add(preRoll[k])
                            }
                            for (k in 0 until preRollPos) segment.add(preRoll[k])
                            for (i in 0 until read) segment.add(readBuf[i] / 32768.0f)
                            segmentMs += chunkMs
                        } else {
                            // 写入预录音环形缓冲
                            for (i in 0 until read) {
                                preRoll[preRollPos] = readBuf[i] / 32768.0f
                                preRollPos++
                                if (preRollPos >= PRE_ROLL_SAMPLES) {
                                    preRollPos = 0
                                    preRollFilled = true
                                }
                            }
                        }
                    } else {
                        for (i in 0 until read) segment.add(readBuf[i] / 32768.0f)
                        segmentMs += chunkMs
                        if (rms > segmentPeakRms) segmentPeakRms = rms

                        if (speaking) {
                            speechMs += chunkMs
                            silenceMs = 0L
                        } else {
                            silenceMs += chunkMs
                        }

                        val reachedPause = speechMs >= MIN_SPEECH_MS && silenceMs >= SILENCE_CUT_MS
                        val reachedHardWindow = segmentMs >= MAX_SEGMENT_MS
                        if (reachedPause || reachedHardWindow) {
                            if (segment.size >= MIN_EMIT_SAMPLES && segmentPeakRms >= MIN_PEAK_RMS) {
                                onSegmentReady(segment.toFloatArray())
                            }
                            segment.clear()
                            inSpeech = false
                            speechMs = 0L
                            silenceMs = 0L
                            segmentMs = 0L
                            segmentPeakRms = 0f
                            preRollPos = 0
                            preRollFilled = false
                        }
                    }
                }
            } catch (e: Exception) {
                if (isActive) {
                    onError("连续录音异常：${e.message ?: "未知错误"}")
                }
            } finally {
                peakRmsBits.set(0)
                runCatching {
                    if (recorder.recordingState == AudioRecord.RECORDSTATE_RECORDING) {
                        recorder.stop()
                    }
                }
                runCatching { recorder.release() }
            }
        }
    }

    fun stop() {
        recordJob?.cancel()
        recordJob = null
        peakRmsBits.set(0)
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
                    AudioRecorder.SAMPLE_RATE,
                    AudioFormat.CHANNEL_IN_MONO,
                    AudioFormat.ENCODING_PCM_16BIT,
                    bufferSize
                )
            }.getOrNull()
            if (rec != null) {
                if (rec.state == AudioRecord.STATE_INITIALIZED) return rec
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

        fun clear() {
            size = 0
        }

        fun toFloatArray(): FloatArray = data.copyOf(size)
    }

    companion object {
        private const val CHUNK_SAMPLES = 640 // 40ms
        private const val PRE_ROLL_SAMPLES = AudioRecorder.SAMPLE_RATE * 320 / 1000 // 320ms
        private const val MIN_EMIT_SAMPLES = AudioRecorder.SAMPLE_RATE * 450 / 1000 // >=0.45s
        private const val SPEECH_RMS_THRESHOLD = 0.025f
        private const val MIN_PEAK_RMS = 0.042f
        private const val MIN_SPEECH_MS = 320L
        private const val SILENCE_CUT_MS = 950L
        private const val MAX_SEGMENT_MS = 22_000L // 22s 强制切段，实现无限总时长
        private const val ZERO_STREAM_GUARD_MS = 2000L
    }
}
