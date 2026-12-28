// SPDX-License-Identifier: LicenseRef-MITNC-1.1
// Rights-Reserved: TDM reserved under EU 2019/790 Art. 4(3) and global equivalents; see LICENSE.

package io.github.leejuntong.crisptype

import android.annotation.SuppressLint
import android.content.ComponentCallbacks2
import android.content.Context
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.os.Environment
import android.os.Handler
import android.os.Looper
import com.k2fsa.sherpa.onnx.FeatureConfig
import com.k2fsa.sherpa.onnx.OfflineModelConfig
import com.k2fsa.sherpa.onnx.OfflineParaformerModelConfig
import com.k2fsa.sherpa.onnx.OfflineRecognizer
import com.k2fsa.sherpa.onnx.OfflineRecognizerConfig
import com.k2fsa.sherpa.onnx.OfflineSenseVoiceModelConfig
import com.k2fsa.sherpa.onnx.SileroVadModelConfig
import com.k2fsa.sherpa.onnx.Vad
import com.k2fsa.sherpa.onnx.VadModelConfig
import java.io.BufferedInputStream
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.max
import kotlin.math.sqrt

/**
 * Universal Android On-Device Bilingual Speech-to-Text Engine (v1.2.0).
 */
class SherpaVoiceEngine(private val context: Context) {

    data class RawSegment(val startSec: Float, val endSec: Float, val samples: FloatArray)

    interface Listener {
        fun onAudioLevel(rmsDb: Float, elapsedSec: Float)
        fun onProcessingStage(stageLabel: String)
        fun onResult(cleanText: String, rawText: String, latencyMs: Long)
        fun onError(message: String)
    }

    private val worker = Executors.newSingleThreadExecutor()
    private val mainHandler = Handler(Looper.getMainLooper())
    private val isRecording = AtomicBoolean(false)
    private val isDecoding = AtomicBoolean(false)

    @Volatile
    private var recognizer: OfflineRecognizer? = null

    @Volatile
    private var loadedTierId: String = ""

    @Volatile
    private var audioRecord: AudioRecord? = null

    private val recordedSamples = ArrayList<FloatArray>(512)

    private val idleUnloadRunnable = Runnable {
        if (!isRecording.get() && !isDecoding.get()) {
            worker.execute { releaseRecognizerInternal() }
        }
    }

    fun modelDir(): File = File(context.filesDir, "models").apply { mkdirs() }
    fun vadFile(): File = File(modelDir(), "silero_vad.onnx")

    fun senseVoiceModelFile(): File = File(modelDir(), "model.int8.onnx")
    fun senseVoiceTokensFile(): File = File(modelDir(), "tokens.txt")

    fun paraformerSmallModelFile(): File = File(modelDir(), "paraformer_small.int8.onnx")
    fun paraformerSmallTokensFile(): File = File(modelDir(), "paraformer_small_tokens.txt")

    fun isModelLoadedInRam(): Boolean = recognizer != null

    fun areModelsReady(tier: String): Boolean {
        val vadOk = vadFile().exists() && vadFile().length() > 100_000L
        if (!vadOk) return false
        return if (tier == "paraformer_79m") {
            paraformerSmallModelFile().exists() && paraformerSmallModelFile().length() > 40_000_000L &&
                paraformerSmallTokensFile().exists() && paraformerSmallTokensFile().length() > 20_000L
        } else {
            senseVoiceModelFile().exists() && senseVoiceModelFile().length() > 100_000_000L &&
                senseVoiceTokensFile().exists() && senseVoiceTokensFile().length() > 50_000L
        }
    }

    @Synchronized
    fun ensureInitialized(prefs: ImePrefs): Boolean {
        val tier = prefs.asrModelTier
        if (!areModelsReady(tier)) return false
        if (recognizer != null && loadedTierId == tier) return true

        releaseRecognizerInternal()
        return try {
            val threads = prefs.resolveOptimalThreads()
            val modelCfg = if (tier == "paraformer_79m") {
                OfflineModelConfig().apply {
                    paraformer = OfflineParaformerModelConfig().apply {
                        model = paraformerSmallModelFile().absolutePath
                    }
                    tokens = paraformerSmallTokensFile().absolutePath
                    numThreads = threads
                    provider = "cpu"
                    debug = false
                }
            } else {
                OfflineModelConfig().apply {
                    senseVoice = OfflineSenseVoiceModelConfig().apply {
                        model = senseVoiceModelFile().absolutePath
                        language = "auto"
                        useInverseTextNormalization = true
                    }
                    tokens = senseVoiceTokensFile().absolutePath
                    numThreads = threads
                    provider = "cpu"
                    debug = false
                }
            }
            val featCfg = FeatureConfig().apply {
                sampleRate = 16000
                featureDim = 80
            }
            val recCfg = OfflineRecognizerConfig().apply {
                this.featConfig = featCfg
                this.modelConfig = modelCfg
                this.decodingMethod = "greedy_search"
            }
            recognizer = OfflineRecognizer(null, recCfg)
            loadedTierId = tier
            true
        } catch (_: Throwable) {
            false
        }
    }

    @Synchronized
    fun releaseRecognizerInternal() {
        mainHandler.removeCallbacks(idleUnloadRunnable)
        try {
            recognizer?.release()
        } catch (_: Throwable) {
        }
        recognizer = null
        loadedTierId = ""
    }

    fun releaseNowAsync(onDone: (() -> Unit)? = null) {
        mainHandler.removeCallbacks(idleUnloadRunnable)
        worker.execute {
            releaseRecognizerInternal()
            onDone?.let { mainHandler.post(it) }
        }
    }

    fun onTrimMemory(level: Int) {
        val shouldRelease = level >= ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW ||
            level >= ComponentCallbacks2.TRIM_MEMORY_BACKGROUND
        if (shouldRelease && !isRecording.get() && !isDecoding.get() && recognizer != null) {
            releaseNowAsync()
        }
    }

    private fun scheduleIdleUnload(minutes: Int) {
        mainHandler.removeCallbacks(idleUnloadRunnable)
        if (minutes > 0) {
            mainHandler.postDelayed(idleUnloadRunnable, minutes * 60_000L)
        }
    }

    fun isCurrentlyRecording(): Boolean = isRecording.get()

    @SuppressLint("MissingPermission")
    fun startRecording(prefs: ImePrefs, listener: Listener) {
        if (isRecording.get()) return
        mainHandler.removeCallbacks(idleUnloadRunnable)

        if (!areModelsReady(prefs.asrModelTier)) {
            listener.onError("尚未下载当前所选离线语音模型，请点右上角⚙️进入设置一键下载")
            return
        }

        val sampleRate = 16000
        val minBuf = AudioRecord.getMinBufferSize(
            sampleRate,
            AudioFormat.CHANNEL_IN_MONO,
            AudioFormat.ENCODING_PCM_16BIT
        )
        if (minBuf <= 0) {
            listener.onError("无法初始化麦克风缓冲区")
            return
        }

        val rec = try {
            AudioRecord(
                MediaRecorder.AudioSource.VOICE_RECOGNITION,
                sampleRate,
                AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_16BIT,
                max(minBuf * 2, 16000 * 2)
            )
        } catch (e: Throwable) {
            listener.onError("请授予麦克风录音权限: ${e.message}")
            return
        }

        if (rec.state != AudioRecord.STATE_INITIALIZED) {
            rec.release()
            listener.onError("麦克风权限未开启，请在系统设置中授权录音权限")
            return
        }

        if (recognizer == null || loadedTierId != prefs.asrModelTier) {
            worker.execute { ensureInitialized(prefs) }
        }

        synchronized(recordedSamples) { recordedSamples.clear() }
        audioRecord = rec
        isRecording.set(true)

        Thread({
            val shortBuf = ShortArray(1024)
            val tStart = System.currentTimeMillis()
            try {
                rec.startRecording()
                while (isRecording.get()) {
                    val n = rec.read(shortBuf, 0, shortBuf.size)
                    if (n > 0) {
                        val chunk = FloatArray(n)
                        var sumSq = 0.0
                        for (i in 0 until n) {
                            val f = shortBuf[i] / 32768.0f
                            chunk[i] = f
                            sumSq += f * f
                        }
                        synchronized(recordedSamples) {
                            if (recordedSamples.size < 960) {
                                recordedSamples.add(chunk)
                            }
                        }
                        val rms = sqrt(sumSq / n).toFloat()
                        val elapsed = (System.currentTimeMillis() - tStart) / 1000.0f
                        listener.onAudioLevel(rms, elapsed)
                    }
                }
            } catch (_: Throwable) {
            } finally {
                try {
                    rec.stop()
                } catch (_: Throwable) {
                }
                rec.release()
            }
        }, "CrispType-AudioCapture").start()
    }

    fun stopAndTranscribe(prefs: ImePrefs, listener: Listener) {
        if (!isRecording.getAndSet(false)) return
        listener.onProcessingStage("正在合并停顿并识别双语语音…")

        worker.execute {
            isDecoding.set(true)
            val t0 = System.currentTimeMillis()
            try {
                if (!ensureInitialized(prefs)) {
                    listener.onError("语音引擎初始化失败，请检查设置页模型完整性")
                    return@execute
                }

                val allSamples: FloatArray
                synchronized(recordedSamples) {
                    val totalLen = recordedSamples.sumOf { it.size }
                    if (totalLen < 2400) {
                        listener.onResult("", "", 0L)
                        return@execute
                    }
                    allSamples = FloatArray(totalLen)
                    var offset = 0
                    for (arr in recordedSamples) {
                        System.arraycopy(arr, 0, allSamples, offset, arr.size)
                        offset += arr.size
                    }
                    recordedSamples.clear()
                }

                val rawSegs = runSileroVad(allSamples)
                val mergedAudioList = if (rawSegs.isEmpty()) {
                    listOf(allSamples)
                } else {
                    mergeThinkingPauses(rawSegs, maxMergeGapSec = prefs.pauseMergeMaxGapSec)
                }

                val rec = recognizer ?: return@execute
                val sbRaw = StringBuilder()
                for (uttSamples in mergedAudioList) {
                    val stream = rec.createStream()
                    try {
                        stream.acceptWaveform(uttSamples, 16000)
                        rec.decode(stream)
                        val txt = DisfluencyOptimizer.stripSenseVoiceTags(rec.getResult(stream).text)
                        if (txt.isNotEmpty()) sbRaw.append(txt)
                    } finally {
                        stream.release()
                    }
                }

                val rawMergedText = sbRaw.toString().trim()
                if (rawMergedText.isEmpty()) {
                    listener.onResult("", "", System.currentTimeMillis() - t0)
                    return@execute
                }

                var finalOut = if (prefs.disfluencyCleanEnabled) {
                    DisfluencyOptimizer.cleanTier2(rawMergedText, autoSpaceCnEn = prefs.autoSpaceCnEn)
                } else {
                    rawMergedText
                }

                if (prefs.tier3SlmEnabled && finalOut.isNotEmpty()) {
                    listener.onProcessingStage("正在按需唤醒 Qwen3.5 防幻觉润色…")
                    finalOut = DisfluencyOptimizer.polishTier3WithGuards(
                        tier2Text = finalOut,
                        endpointUrl = prefs.tier3EndpointUrl,
                        apiKey = prefs.tier3ApiKey,
                        modelName = prefs.tier3ModelName,
                        smartSkipShort = prefs.tier3SmartSkipShort
                    )
                }

                val totalMs = System.currentTimeMillis() - t0
                listener.onResult(finalOut, rawMergedText, totalMs)
            } catch (e: Throwable) {
                listener.onError("语音识别异常: ${e.message}")
            } finally {
                isDecoding.set(false)
                scheduleIdleUnload(prefs.idleUnloadMinutes)
            }
        }
    }

    private fun runSileroVad(audio16k: FloatArray): List<RawSegment> {
        val sileroCfg = SileroVadModelConfig().apply {
            model = vadFile().absolutePath
            threshold = 0.45f
            minSilenceDuration = 0.35f
            minSpeechDuration = 0.20f
            windowSize = 512
            maxSpeechDuration = 25.0f
        }
        val vadCfg = VadModelConfig().apply {
            sileroVadModelConfig = sileroCfg
            sampleRate = 16000
            numThreads = 1
            provider = "cpu"
            debug = false
        }
        val vad = Vad(null, vadCfg)
        val out = ArrayList<RawSegment>()
        try {
            val padHead = 2560
            val padTail = 9600
            val padded = FloatArray(padHead + audio16k.size + padTail)
            System.arraycopy(audio16k, 0, padded, padHead, audio16k.size)

            val win = 512
            val frame = FloatArray(win)
            var i = 0
            while (i + win <= padded.size) {
                System.arraycopy(padded, i, frame, 0, win)
                vad.acceptWaveform(frame)
                while (!vad.empty()) {
                    val seg = vad.front()
                    val sSec = max(0f, seg.start / 16000.0f - 0.16f)
                    val dSec = seg.samples.size / 16000.0f
                    out.add(RawSegment(sSec, sSec + dSec, seg.samples))
                    vad.pop()
                }
                i += win
            }
            vad.flush()
            while (!vad.empty()) {
                val seg = vad.front()
                val sSec = max(0f, seg.start / 16000.0f - 0.16f)
                val dSec = seg.samples.size / 16000.0f
                out.add(RawSegment(sSec, sSec + dSec, seg.samples))
                vad.pop()
            }
        } finally {
            vad.release()
        }
        return out
    }

    private fun mergeThinkingPauses(segs: List<RawSegment>, maxMergeGapSec: Float): List<FloatArray> {
        if (segs.isEmpty()) return emptyList()
        val bridgeSamples = 2560
        val result = ArrayList<FloatArray>()

        val currentChunks = ArrayList<FloatArray>()
        currentChunks.add(segs[0].samples)
        var curEnd = segs[0].endSec

        for (idx in 1 until segs.size) {
            val nxt = segs[idx]
            val gap = max(0f, nxt.startSec - curEnd)
            if (gap <= maxMergeGapSec) {
                currentChunks.add(FloatArray(bridgeSamples))
                currentChunks.add(nxt.samples)
                curEnd = nxt.endSec
            } else {
                result.add(concatFloatArrays(currentChunks))
                currentChunks.clear()
                currentChunks.add(nxt.samples)
                curEnd = nxt.endSec
            }
        }
        result.add(concatFloatArrays(currentChunks))
        return result
    }

    private fun concatFloatArrays(chunks: List<FloatArray>): FloatArray {
        val total = chunks.sumOf { it.size }
        val dst = FloatArray(total)
        var pos = 0
        for (c in chunks) {
            System.arraycopy(c, 0, dst, pos, c.size)
            pos += c.size
        }
        return dst
    }

    companion object {
        private fun specsForTier(tier: String): List<Triple<String, List<String>, Long>> {
            val vadSpec = Triple(
                "silero_vad.onnx",
                listOf(
                    "https://github.com/k2-fsa/sherpa-onnx/releases/download/asr-models/silero_vad.onnx",
                    "https://hf-mirror.com/csukuangfj/silero-vad/resolve/main/silero_vad.onnx"
                ),
                500_000L
            )
            return if (tier == "paraformer_79m") {
                listOf(
                    vadSpec,
                    Triple(
                        "paraformer_small_tokens.txt",
                        listOf(
                            "https://huggingface.co/csukuangfj/sherpa-onnx-paraformer-zh-small-2024-03-09/resolve/main/tokens.txt",
                            "https://hf-mirror.com/csukuangfj/sherpa-onnx-paraformer-zh-small-2024-03-09/resolve/main/tokens.txt"
                        ),
                        30_000L
                    ),
                    Triple(
                        "paraformer_small.int8.onnx",
                        listOf(
                            "https://huggingface.co/csukuangfj/sherpa-onnx-paraformer-zh-small-2024-03-09/resolve/main/model.int8.onnx",
                            "https://hf-mirror.com/csukuangfj/sherpa-onnx-paraformer-zh-small-2024-03-09/resolve/main/model.int8.onnx"
                        ),
                        50_000_000L
                    )
                )
            } else {
                listOf(
                    vadSpec,
                    Triple(
                        "tokens.txt",
                        listOf(
                            "https://huggingface.co/csukuangfj/sherpa-onnx-sense-voice-zh-en-ja-ko-yue-2024-07-17/resolve/main/tokens.txt",
                            "https://hf-mirror.com/csukuangfj/sherpa-onnx-sense-voice-zh-en-ja-ko-yue-2024-07-17/resolve/main/tokens.txt"
                        ),
                        100_000L
                    ),
                    Triple(
                        "model.int8.onnx",
                        listOf(
                            "https://huggingface.co/csukuangfj/sherpa-onnx-sense-voice-zh-en-ja-ko-yue-2024-07-17/resolve/main/model.int8.onnx",
                            "https://hf-mirror.com/csukuangfj/sherpa-onnx-sense-voice-zh-en-ja-ko-yue-2024-07-17/resolve/main/model.int8.onnx"
                        ),
                        150_000_000L
                    )
                )
            }
        }

        fun downloadModelsAsync(
            context: Context,
            tier: String,
            onProgress: (String) -> Unit,
            onComplete: (Boolean, String) -> Unit
        ) {
            Thread({
                val dir = File(context.filesDir, "models").apply { mkdirs() }
                try {
                    for ((fileName, urls, minBytes) in specsForTier(tier)) {
                        val target = File(dir, fileName)
                        if (target.exists() && target.length() >= minBytes) {
                            onProgress("已就绪: $fileName")
                            continue
                        }
                        val tmp = File(dir, "$fileName.part")
                        var ok = false
                        var lastErr = ""
                        for (urlStr in urls) {
                            try {
                                onProgress("正在下载 $fileName …")
                                downloadFileWithProgress(urlStr, tmp) { dlMb, totalMb ->
                                    val pct = if (totalMb > 0) " / ${totalMb}MB" else ""
                                    onProgress("下载 $fileName: ${dlMb}MB$pct")
                                }
                                if (tmp.exists() && tmp.length() >= minBytes) {
                                    if (target.exists()) target.delete()
                                    tmp.renameTo(target)
                                    ok = true
                                    break
                                }
                            } catch (e: Throwable) {
                                lastErr = e.message ?: "连接失败"
                            }
                        }
                        if (!ok) {
                            onComplete(false, "下载 $fileName 失败 ($lastErr)，也可放入 Download/crisptype_models 导入")
                            return@Thread
                        }
                    }
                    val label = if (tier == "paraformer_79m") "Paraformer-Small (79MB 轻量版)" else "SenseVoiceSmall INT8 (229MB 旗舰双语版)"
                    onComplete(true, "离线模型 [$label] 已就绪（支持录音中后台预热 & 闲置 3 分钟自动释放内存）！")
                } catch (e: Throwable) {
                    onComplete(false, "模型下载出错: ${e.message}")
                }
            }, "CrispType-ModelDownloader").start()
        }

        fun importFromDownloads(context: Context): Pair<Boolean, String> {
            val dlDir = File(
                Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS),
                "crisptype_models"
            )
            if (!dlDir.exists()) {
                return false to "未找到目录: ${dlDir.absolutePath}"
            }
            val dstDir = File(context.filesDir, "models").apply { mkdirs() }
            var copied = 0
            for (name in listOf(
                "silero_vad.onnx", "model.int8.onnx", "tokens.txt",
                "paraformer_small.int8.onnx", "paraformer_small_tokens.txt"
            )) {
                val src = File(dlDir, name)
                if (src.exists()) {
                    src.copyTo(File(dstDir, name), overwrite = true)
                    copied++
                }
            }
            return if (copied >= 3) {
                true to "已从 Download/crisptype_models 导入 $copied 个离线语音模型文件！"
            } else {
                false to "仅找到 $copied 个文件，请检查 Download/crisptype_models"
            }
        }

        private fun downloadFileWithProgress(
            urlStr: String,
            dest: File,
            onMb: (Long, Long) -> Unit
        ) {
            var currentUrl = urlStr
            var redirects = 0
            while (redirects < 6) {
                val conn = (URL(currentUrl).openConnection() as HttpURLConnection).apply {
                    instanceFollowRedirects = false
                    connectTimeout = 15000
                    readTimeout = 30000
                    setRequestProperty("User-Agent", "CrispType-Android/1.2.0")
                }
                val code = conn.responseCode
                if (code in 301..308) {
                    val loc = conn.getHeaderField("Location") ?: break
                    currentUrl = URL(URL(currentUrl), loc).toString()
                    conn.disconnect()
                    redirects++
                    continue
                }
                if (code != 200) {
                    conn.disconnect()
                    throw RuntimeException("HTTP $code")
                }
                val totalMb = if (conn.contentLengthLong > 0) conn.contentLengthLong / (1024 * 1024) else -1L
                var downloaded = 0L
                var lastReportMb = -1L
                BufferedInputStream(conn.inputStream, 65536).use { ins ->
                    FileOutputStream(dest).use { outs ->
                        val buf = ByteArray(32768)
                        while (true) {
                            val n = ins.read(buf)
                            if (n < 0) break
                            outs.write(buf, 0, n)
                            downloaded += n
                            val curMb = downloaded / (1024 * 1024)
                            if (curMb != lastReportMb) {
                                lastReportMb = curMb
                                onMb(curMb, totalMb)
                            }
                        }
                    }
                }
                conn.disconnect()
                return
            }
            throw RuntimeException("重定向次数过多")
        }
    }
}
