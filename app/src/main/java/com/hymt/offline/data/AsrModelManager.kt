package com.hymt.offline.data

import android.content.Context
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL

enum class AsrModelType(
    val id: String,
    val title: String,
    val subtitle: String,
    val approxMb: Int
) {
    SENSE_VOICE(
        id = "sense_voice",
        title = "SenseVoice-Small",
        subtitle = "中/英/日/韩/粤 · 极速识别 · 约 228 MB",
        approxMb = 228
    ),
    WHISPER_SMALL(
        id = "whisper_small",
        title = "Whisper Small（高精度）",
        subtitle = "99 语种含乌兹别克语 · 自动辨语种更稳 · 约 358 MB",
        approxMb = 358
    );

    companion object {
        fun fromId(id: String?): AsrModelType =
            entries.firstOrNull { it.id == id } ?: SENSE_VOICE
    }
}

/**
 * 本地离线语音识别模型管理（SenseVoice-Small / Whisper Base）。
 *
 * 模型按需下载到应用私有目录，国内优先走 ModelScope / hf-mirror，支持断点续传。
 */
class AsrModelManager(private val context: Context) {

    private data class RemoteFile(
        val fileName: String,
        val minBytes: Long,
        val approxBytes: Long,
        val urls: List<String>
    )

    private fun rootDir(): File = File(context.filesDir, "asr_models").apply {
        if (!exists()) mkdirs()
    }

    fun modelDir(type: AsrModelType): File = File(rootDir(), type.id).apply {
        if (!exists()) mkdirs()
    }

    fun fileOf(type: AsrModelType, fileName: String): File = File(modelDir(type), fileName)

    fun isInstalled(type: AsrModelType): Boolean =
        filesFor(type).all { spec ->
            val f = fileOf(type, spec.fileName)
            f.exists() && f.length() >= spec.minBytes
        }

    fun installedSet(): Set<AsrModelType> =
        AsrModelType.entries.filter { isInstalled(it) }.toSet()

    fun delete(type: AsrModelType) {
        modelDir(type).deleteRecursively()
    }

    /** 下载指定语音模型包的所有必需文件，支持断点续传和多源回退。 */
    suspend fun download(
        type: AsrModelType,
        onProgress: (downloaded: Long, total: Long) -> Unit
    ) = withContext(Dispatchers.IO) {
        val specs = filesFor(type)
        val totalExpected = specs.sumOf { it.approxBytes }
        var finishedBytes = 0L

        for (spec in specs) {
            val target = fileOf(type, spec.fileName)
            if (target.exists() && target.length() >= spec.minBytes) {
                finishedBytes += target.length()
                onProgress(finishedBytes, totalExpected)
                continue
            }

            val part = File(modelDir(type), "${spec.fileName}.part")
            var lastError: Exception? = null
            var downloaded = false

            for (url in spec.urls) {
                try {
                    fetch(url, part) { fileDone, _ ->
                        onProgress(finishedBytes + fileDone, totalExpected)
                    }
                    if (part.length() >= spec.minBytes) {
                        promote(part, target)
                        finishedBytes += target.length()
                        onProgress(finishedBytes, totalExpected)
                        downloaded = true
                        break
                    }
                    part.delete()
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    lastError = e
                }
            }

            if (!downloaded) {
                throw IOException(
                    "下载 ${spec.fileName} 失败：${lastError?.message ?: "网络不可用"}",
                    lastError
                )
            }
        }
    }

    private fun promote(part: File, target: File) {
        if (target.exists()) target.delete()
        if (!part.renameTo(target)) {
            part.copyTo(target, overwrite = true)
            part.delete()
        }
    }

    private fun fetch(url: String, part: File, onProgress: (Long, Long) -> Unit) {
        var existing = if (part.exists()) part.length() else 0L
        val conn = (URL(url).openConnection() as HttpURLConnection).apply {
            connectTimeout = 20_000
            readTimeout = 30_000
            instanceFollowRedirects = true
            setRequestProperty("User-Agent", "ZRC-Translate/0.9")
            if (existing > 0) setRequestProperty("Range", "bytes=$existing-")
        }
        try {
            conn.connect()
            val code = conn.responseCode
            if (code == HttpURLConnection.HTTP_OK) {
                existing = 0L
                part.delete()
            } else if (code != HttpURLConnection.HTTP_PARTIAL) {
                throw IOException("HTTP $code")
            }
            val length = conn.contentLengthLong
            val total = if (length > 0) existing + length else -1L
            conn.inputStream.use { input ->
                FileOutputStream(part, existing > 0).use { out ->
                    val buffer = ByteArray(128 * 1024)
                    var done = existing
                    while (true) {
                        if (Thread.currentThread().isInterrupted) throw IOException("下载已取消")
                        val read = input.read(buffer)
                        if (read < 0) break
                        out.write(buffer, 0, read)
                        done += read
                        onProgress(done, total)
                    }
                }
            }
        } finally {
            conn.disconnect()
        }
    }

    private fun filesFor(type: AsrModelType): List<RemoteFile> = when (type) {
        AsrModelType.SENSE_VOICE -> listOf(
            RemoteFile(
                fileName = SENSE_VOICE_MODEL,
                minBytes = 200_000_000L,
                approxBytes = 239_233_841L,
                urls = listOf(
                    "https://modelscope.cn/models/pengzhendong/sherpa-onnx-sense-voice-zh-en-ja-ko-yue/resolve/master/model.int8.onnx",
                    "https://hf-mirror.com/csukuangfj/sherpa-onnx-sense-voice-zh-en-ja-ko-yue-2024-07-17/resolve/main/model.int8.onnx",
                    "https://huggingface.co/csukuangfj/sherpa-onnx-sense-voice-zh-en-ja-ko-yue-2024-07-17/resolve/main/model.int8.onnx"
                )
            ),
            RemoteFile(
                fileName = SENSE_VOICE_TOKENS,
                minBytes = 100_000L,
                approxBytes = 315_894L,
                urls = listOf(
                    "https://modelscope.cn/models/pengzhendong/sherpa-onnx-sense-voice-zh-en-ja-ko-yue/resolve/master/tokens.txt",
                    "https://hf-mirror.com/csukuangfj/sherpa-onnx-sense-voice-zh-en-ja-ko-yue-2024-07-17/resolve/main/tokens.txt",
                    "https://huggingface.co/csukuangfj/sherpa-onnx-sense-voice-zh-en-ja-ko-yue-2024-07-17/resolve/main/tokens.txt"
                )
            )
        )

        AsrModelType.WHISPER_SMALL -> listOf(
            RemoteFile(
                fileName = WHISPER_ENCODER,
                minBytes = 90_000_000L,
                approxBytes = 112_442_483L,
                urls = listOf(
                    "https://hf-mirror.com/csukuangfj/sherpa-onnx-whisper-small/resolve/main/small-encoder.int8.onnx",
                    "https://huggingface.co/csukuangfj/sherpa-onnx-whisper-small/resolve/main/small-encoder.int8.onnx"
                )
            ),
            RemoteFile(
                fileName = WHISPER_DECODER,
                minBytes = 220_000_000L,
                approxBytes = 262_226_114L,
                urls = listOf(
                    "https://hf-mirror.com/csukuangfj/sherpa-onnx-whisper-small/resolve/main/small-decoder.int8.onnx",
                    "https://huggingface.co/csukuangfj/sherpa-onnx-whisper-small/resolve/main/small-decoder.int8.onnx"
                )
            ),
            RemoteFile(
                fileName = WHISPER_TOKENS,
                minBytes = 500_000L,
                approxBytes = 816_730L,
                urls = listOf(
                    "https://hf-mirror.com/csukuangfj/sherpa-onnx-whisper-small/resolve/main/small-tokens.txt",
                    "https://huggingface.co/csukuangfj/sherpa-onnx-whisper-small/resolve/main/small-tokens.txt"
                )
            )
        )
    }

    companion object {
        const val SENSE_VOICE_MODEL = "model.int8.onnx"
        const val SENSE_VOICE_TOKENS = "tokens.txt"

        const val WHISPER_ENCODER = "small-encoder.int8.onnx"
        const val WHISPER_DECODER = "small-decoder.int8.onnx"
        const val WHISPER_TOKENS = "small-tokens.txt"
    }
}
