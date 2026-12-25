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

enum class TtsVoicePack(
    val id: String,
    val title: String,
    val subtitle: String,
    val approxMb: Int
) {
    ZH_EN(
        id = "melo_zh_en",
        title = "中文 + 英语语音包",
        subtitle = "MeloTTS 离线女声 · 约 60 MB",
        approxMb = 60
    ),
    UZ(
        id = "mms_uzb",
        title = "乌兹别克语语音包",
        subtitle = "Meta MMS 离线语音 · 约 145 MB",
        approxMb = 145
    );

    companion object {
        fun forLanguage(langCode: String): TtsVoicePack? = when {
            langCode == "uz" || langCode.startsWith("uz-") -> UZ
            langCode == "zh" || langCode == "zh-TR" || langCode == "yue" || langCode.startsWith("zh-") -> ZH_EN
            langCode == "en" || langCode.startsWith("en-") -> ZH_EN
            else -> null
        }
    }
}

/**
 * 本地离线语音合成（TTS）语音包管理。
 *
 * 语音包按需下载到应用私有目录，支持断点续传与国内镜像回退，
 * 彻底摆脱手机系统 TTS 引擎缺失或小语种不可用的问题。
 */
class TtsModelManager(private val context: Context) {

    private data class RemoteFile(
        val fileName: String,
        val minBytes: Long,
        val approxBytes: Long,
        val urls: List<String>
    )

    private fun rootDir(): File = File(context.filesDir, "tts_models").apply {
        if (!exists()) mkdirs()
    }

    fun packDir(pack: TtsVoicePack): File = File(rootDir(), pack.id).apply {
        if (!exists()) mkdirs()
    }

    fun fileOf(pack: TtsVoicePack, fileName: String): File = File(packDir(pack), fileName)

    fun isInstalled(pack: TtsVoicePack): Boolean =
        filesFor(pack).all { spec ->
            val f = fileOf(pack, spec.fileName)
            f.exists() && f.length() >= spec.minBytes
        }

    fun installedSet(): Set<TtsVoicePack> =
        TtsVoicePack.entries.filter { isInstalled(it) }.toSet()

    fun delete(pack: TtsVoicePack) {
        packDir(pack).deleteRecursively()
    }

    suspend fun download(
        pack: TtsVoicePack,
        onProgress: (downloaded: Long, total: Long) -> Unit
    ) = withContext(Dispatchers.IO) {
        val specs = filesFor(pack)
        val totalExpected = specs.sumOf { it.approxBytes }
        var finishedBytes = 0L

        for (spec in specs) {
            val target = fileOf(pack, spec.fileName)
            if (target.exists() && target.length() >= spec.minBytes) {
                finishedBytes += target.length()
                onProgress(finishedBytes, totalExpected)
                continue
            }

            val part = File(packDir(pack), "${spec.fileName}.part")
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
            setRequestProperty("User-Agent", "ZRC-Translate/0.9.1")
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

    private fun filesFor(pack: TtsVoicePack): List<RemoteFile> = when (pack) {
        TtsVoicePack.ZH_EN -> listOf(
            RemoteFile(
                fileName = MELO_MODEL,
                minBytes = 40_000_000L,
                approxBytes = 53_517_430L,
                urls = listOf(
                    "https://hf-mirror.com/csukuangfj/vits-melo-tts-zh_en/resolve/main/model.int8.onnx",
                    "https://huggingface.co/csukuangfj/vits-melo-tts-zh_en/resolve/main/model.int8.onnx"
                )
            ),
            RemoteFile(
                fileName = MELO_LEXICON,
                minBytes = 4_000_000L,
                approxBytes = 6_837_671L,
                urls = listOf(
                    "https://hf-mirror.com/csukuangfj/vits-melo-tts-zh_en/resolve/main/lexicon.txt",
                    "https://huggingface.co/csukuangfj/vits-melo-tts-zh_en/resolve/main/lexicon.txt"
                )
            ),
            RemoteFile(
                fileName = MELO_TOKENS,
                minBytes = 200L,
                approxBytes = 655L,
                urls = listOf(
                    "https://hf-mirror.com/csukuangfj/vits-melo-tts-zh_en/resolve/main/tokens.txt",
                    "https://huggingface.co/csukuangfj/vits-melo-tts-zh_en/resolve/main/tokens.txt"
                )
            ),
            RemoteFile(
                fileName = MELO_DATE_FST,
                minBytes = 10_000L,
                approxBytes = 59_154L,
                urls = listOf(
                    "https://hf-mirror.com/csukuangfj/vits-melo-tts-zh_en/resolve/main/date.fst",
                    "https://huggingface.co/csukuangfj/vits-melo-tts-zh_en/resolve/main/date.fst"
                )
            ),
            RemoteFile(
                fileName = MELO_NUMBER_FST,
                minBytes = 10_000L,
                approxBytes = 64_482L,
                urls = listOf(
                    "https://hf-mirror.com/csukuangfj/vits-melo-tts-zh_en/resolve/main/number.fst",
                    "https://huggingface.co/csukuangfj/vits-melo-tts-zh_en/resolve/main/number.fst"
                )
            ),
            RemoteFile(
                fileName = MELO_PHONE_FST,
                minBytes = 10_000L,
                approxBytes = 88_630L,
                urls = listOf(
                    "https://hf-mirror.com/csukuangfj/vits-melo-tts-zh_en/resolve/main/phone.fst",
                    "https://huggingface.co/csukuangfj/vits-melo-tts-zh_en/resolve/main/phone.fst"
                )
            )
        )

        TtsVoicePack.UZ -> listOf(
            RemoteFile(
                fileName = UZ_MODEL,
                minBytes = 80_000_000L,
                approxBytes = 145_000_000L,
                urls = listOf(
                    "https://gh-proxy.com/https://github.com/q563898754-ui/hymt3-translator/releases/download/tts-models/vits-mms-uzb-model.onnx",
                    "https://github.com/q563898754-ui/hymt3-translator/releases/download/tts-models/vits-mms-uzb-model.onnx"
                )
            ),
            RemoteFile(
                fileName = UZ_TOKENS,
                minBytes = 50L,
                approxBytes = 500L,
                urls = listOf(
                    "https://gh-proxy.com/https://github.com/q563898754-ui/hymt3-translator/releases/download/tts-models/vits-mms-uzb-tokens.txt",
                    "https://github.com/q563898754-ui/hymt3-translator/releases/download/tts-models/vits-mms-uzb-tokens.txt"
                )
            )
        )
    }

    companion object {
        const val MELO_MODEL = "model.int8.onnx"
        const val MELO_LEXICON = "lexicon.txt"
        const val MELO_TOKENS = "tokens.txt"
        const val MELO_DATE_FST = "date.fst"
        const val MELO_NUMBER_FST = "number.fst"
        const val MELO_PHONE_FST = "phone.fst"

        const val UZ_MODEL = "model.onnx"
        const val UZ_TOKENS = "tokens.txt"
    }
}
