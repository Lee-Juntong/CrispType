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
import com.k2fsa.sherpa.onnx.OfflineFireRedAsrCtcModelConfig
import com.k2fsa.sherpa.onnx.OfflineFireRedAsrModelConfig
import com.k2fsa.sherpa.onnx.OfflineModelConfig
import com.k2fsa.sherpa.onnx.OfflineParaformerModelConfig
import com.k2fsa.sherpa.onnx.OfflinePunctuation
import com.k2fsa.sherpa.onnx.OfflinePunctuationConfig
import com.k2fsa.sherpa.onnx.OfflinePunctuationModelConfig
import com.k2fsa.sherpa.onnx.OfflineQwen3AsrModelConfig
import com.k2fsa.sherpa.onnx.OfflineRecognizer
import com.k2fsa.sherpa.onnx.OfflineRecognizerConfig
import com.k2fsa.sherpa.onnx.OfflineRecognizerResult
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
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/**
 * CrispType (轻言) v1.7.1 — Full-Sentence High-Accuracy + Pre-Warmed Low-Latency Speech Engine:
 *
 * 1. Zero-Cold-Load Pre-Warming (`prewarmAsync` on keyboard open + resident `SileroVad` + 15-min RAM retention)
 *    and 5–6 big-core threads eliminate multi-second startup & disk-reload latency without sacrificing accuracy.
 * 2. Uncompromised Whole-Sentence Finalization (`stopAndTranscribe`):
 *    - NEVER fragments sentences into short 1.4s partial slices and NEVER clips soft beginnings/endings with amplitude gates.
 *    - Decodes the full coherent utterance (`<= 4.5s` unbroken single pass; `> 4.5s` neural Silero-VAD with 240ms pre-roll,
 *      300ms post-roll, and 2.0s pause merging up to 22s full-sentence context) with full `maxTotalLen = 512` capacity.
 * 3. Speech-Activity-Gated Live Streaming Preview:
 *    - Triggers first visual partial immediately on first 220ms of speech (`0ms` initial gate).
 *    - Launches subsequent streaming partials ONLY while fresh active speech frames are arriving (never launching a redundant
 *      partial during end-of-sentence thumb-lift silence, keeping `worker` unblocked for instant whole-sentence finalization).
 * 4. Bottom-Mic Spacebar Touch-Transient Guard:
 *    - Smooth 28ms fade-in + transient-resistant AGC gain estimation prevents mechanical spacebar press clicks near the
 *      bottom microphone from suppressing voice amplification.
 */
class SherpaVoiceEngine(private val context: Context) {

    data class RawSegment(val startSec: Float, val endSec: Float, val samples: FloatArray)

    interface Listener {
        fun onAudioLevel(rmsDb: Float, elapsedSec: Float)
        fun onProcessingStage(stageLabel: String)
        fun onPartialResult(partialCleanText: String, partialRawText: String) {}
        fun onVoiceStats(cleanText: String, audioDurationMs: Long, usedExternalCloud: Boolean) {}
        fun onResult(cleanText: String, rawText: String, latencyMs: Long)
        fun onError(message: String)
    }

    private val worker = Executors.newSingleThreadExecutor()
    private val cloudPartialWorker = Executors.newSingleThreadExecutor()
    private val mainHandler = Handler(Looper.getMainLooper())
    private val isRecording = AtomicBoolean(false)
    private val isDecoding = AtomicBoolean(false)
    private val isPartialRunning = AtomicBoolean(false)
    private val isCloudPartialRunning = AtomicBoolean(false)
    private val isPrewarming = AtomicBoolean(false)

    @Volatile
    private var recognizer: OfflineRecognizer? = null

    @Volatile
    private var loadedTierId: String = ""

    @Volatile
    private var loadedPrimaryLang: String = ""

    @Volatile
    private var fallbackRecognizer: OfflineRecognizer? = null

    @Volatile
    private var loadedFallbackLang: String = ""

    @Volatile
    private var offlinePunctuator: OfflinePunctuation? = null

    @Volatile
    private var cachedVad: Vad? = null

    @Volatile
    private var audioRecord: AudioRecord? = null

    private val recordedSamples = ArrayList<FloatArray>(2048)
    private var totalCapturedSamples: Int = 0

    // Visual-only streaming preview checkpoint (ONLY used for long >8s live preview; NEVER alters stopAndTranscribe!)
    @Volatile
    private var previewCheckpointSample: Int = 0

    @Volatile
    private var previewCheckpointText: String = ""

    @Volatile
    private var lastEmittedPartial: String = ""
    @Volatile var activeSurroundingContextBefore: String = ""

    private val idleUnloadRunnable = Runnable {
        if (!isRecording.get() && !isDecoding.get()) {
            worker.execute {
                if (!isRecording.get() && !isDecoding.get()) {
                    releaseRecognizerInternal()
                }
            }
        }
    }

    fun modelDir(): File = File(context.filesDir, "models").apply { mkdirs() }
    fun vadFile(): File = File(modelDir(), "silero_vad.onnx")

    fun senseVoiceInt8File(): File = File(modelDir(), "model.int8.onnx")
    fun senseVoiceFp32File(): File = File(modelDir(), "sensevoice.fp32.onnx")
    fun senseVoiceTokensFile(): File = File(modelDir(), "tokens.txt")

    fun qwen3ConvFile(): File = File(modelDir(), "qwen3_asr/conv_frontend.onnx")
    fun qwen3EncoderFile(): File = File(modelDir(), "qwen3_asr/encoder.int8.onnx")
    fun qwen3DecoderFile(): File = File(modelDir(), "qwen3_asr/decoder.int8.onnx")
    fun qwen3TokenizerDir(): File = File(modelDir(), "qwen3_asr/tokenizer")

    fun qwen3LargeConvFile(): File = File(modelDir(), "qwen3_asr_1_7b/conv_frontend.onnx")
    fun qwen3LargeEncoderFile(): File = File(modelDir(), "qwen3_asr_1_7b/encoder.int8.onnx")
    fun qwen3LargeDecoderFile(): File = File(modelDir(), "qwen3_asr_1_7b/decoder.int8.onnx")
    fun qwen3LargeTokenizerDir(): File = File(modelDir(), "qwen3_asr_1_7b/tokenizer")

    fun fireRed2AedEncoderFile(): File = File(modelDir(), "firered2_aed/encoder.int8.onnx")
    fun fireRed2AedDecoderFile(): File = File(modelDir(), "firered2_aed/decoder.int8.onnx")
    fun fireRed2AedTokensFile(): File = File(modelDir(), "firered2_aed/tokens.txt")
    fun ctPunctModelFile(): File = File(modelDir(), "punct_ct/model.onnx")
    fun ctPunctTokensFile(): File = File(modelDir(), "punct_ct/tokens.json")

    fun fireRed2ModelFile(): File = File(modelDir(), "firered2_ctc.int8.onnx")
    fun fireRed2TokensFile(): File = File(modelDir(), "firered2_tokens.txt")

    fun paraformerSmallModelFile(): File = File(modelDir(), "paraformer_small.int8.onnx")
    fun paraformerSmallTokensFile(): File = File(modelDir(), "paraformer_small_tokens.txt")

    fun isModelLoadedInRam(): Boolean = recognizer != null

    fun isCtPunctReady(): Boolean =
        ctPunctModelFile().exists() && ctPunctModelFile().length() > 150_000_000L &&
            ctPunctTokensFile().exists() && ctPunctTokensFile().length() > 1_000_000L

    fun areModelsReady(tier: String): Boolean {
        val vadOk = vadFile().exists() && vadFile().length() > 100_000L
        if (!vadOk) return false
        return when (tier) {
            "firered_asr2_aed_1460m" ->
                fireRed2AedEncoderFile().exists() && fireRed2AedEncoderFile().length() > 600_000_000L &&
                    fireRed2AedDecoderFile().exists() && fireRed2AedDecoderFile().length() > 300_000_000L &&
                    fireRed2AedTokensFile().exists() && fireRed2AedTokensFile().length() > 20_000L &&
                    isCtPunctReady()
            "qwen3_asr_1_7b" ->
                qwen3LargeConvFile().exists() && qwen3LargeConvFile().length() > 25_000_000L &&
                    qwen3LargeEncoderFile().exists() && qwen3LargeEncoderFile().length() > 200_000_000L &&
                    qwen3LargeDecoderFile().exists() && qwen3LargeDecoderFile().length() > 1_400_000_000L &&
                    File(qwen3LargeTokenizerDir(), "vocab.json").exists() &&
                    File(qwen3LargeTokenizerDir(), "merges.txt").exists()
            "qwen3_asr_937m" ->
                qwen3ConvFile().exists() && qwen3ConvFile().length() > 20_000_000L &&
                    qwen3EncoderFile().exists() && qwen3EncoderFile().length() > 100_000_000L &&
                    qwen3DecoderFile().exists() && qwen3DecoderFile().length() > 400_000_000L &&
                    File(qwen3TokenizerDir(), "vocab.json").exists() &&
                    File(qwen3TokenizerDir(), "merges.txt").exists()
            "sensevoice_fp32_894m" ->
                senseVoiceFp32File().exists() && senseVoiceFp32File().length() > 500_000_000L &&
                    senseVoiceTokensFile().exists() && senseVoiceTokensFile().length() > 50_000L
            "firered_asr2_740m" ->
                fireRed2ModelFile().exists() && fireRed2ModelFile().length() > 400_000_000L &&
                    fireRed2TokensFile().exists() && fireRed2TokensFile().length() > 20_000L
            "paraformer_79m" ->
                paraformerSmallModelFile().exists() && paraformerSmallModelFile().length() > 40_000_000L &&
                    paraformerSmallTokensFile().exists() && paraformerSmallTokensFile().length() > 20_000L
            else ->
                senseVoiceInt8File().exists() && senseVoiceInt8File().length() > 100_000_000L &&
                    senseVoiceTokensFile().exists() && senseVoiceTokensFile().length() > 50_000L
        }
    }

    fun canStartDictation(prefs: ImePrefs): Boolean {
        if (areModelsReady(prefs.asrModelTier)) return true
        if (findBestAvailableLocalTier(prefs.asrModelTier) != null) return true
        if (prefs.cloudAsrEnabled && prefs.cloudAsrApiKey.isNotBlank() && prefs.cloudAsrEndpoint.isNotBlank()) return true
        return false
    }

    fun prewarmAsync(prefs: ImePrefs) {
        if (isRecording.get() || isDecoding.get()) return
        val requestedTier = prefs.asrModelTier
        val effectiveTier = if (areModelsReady(requestedTier)) {
            requestedTier
        } else {
            findBestAvailableLocalTier(requestedTier) ?: return
        }
        val targetPrimary = if (isSenseVoiceTier(effectiveTier)) resolvePrimarySenseVoiceLang(prefs.asrEnabledLangs) else "multi"
        if (recognizer != null && loadedTierId == effectiveTier && loadedPrimaryLang == targetPrimary) {
            scheduleIdleUnload(prefs.idleUnloadMinutes)
            return
        }
        if (!isPrewarming.compareAndSet(false, true)) return
        mainHandler.removeCallbacks(idleUnloadRunnable)
        worker.execute {
            try {
                if (!isRecording.get()) {
                    ensureInitialized(prefs)
                    scheduleIdleUnload(prefs.idleUnloadMinutes)
                }
            } finally {
                isPrewarming.set(false)
            }
        }
    }

    private fun isSenseVoiceTier(tier: String): Boolean =
        tier == "sensevoice_229m" || tier == "sensevoice_fp32_894m"

    private fun isExternalPunctTier(tier: String): Boolean =
        tier == "firered_asr2_aed_1460m" || tier == "firered_asr2_740m" || tier == "paraformer_79m"

    private fun resolvePrimarySenseVoiceLang(enabledLangs: Set<String>): String =
        if (enabledLangs.size == 1) enabledLangs.first() else "auto"

    private fun resolveFallbackSenseVoiceLang(enabledLangs: Set<String>): String {
        for (candidate in listOf("zh", "yue", "en", "ja", "ko")) {
            if (candidate in enabledLangs) return candidate
        }
        return enabledLangs.firstOrNull() ?: "zh"
    }

    private fun normalizeDetectedLang(rawLang: String): String =
        rawLang.trim().lowercase().removePrefix("<|").removeSuffix("|>").trim()

    private fun buildSenseVoiceRecognizer(modelPath: String, lang: String, threads: Int): OfflineRecognizer {
        val modelCfg = OfflineModelConfig().apply {
            senseVoice = OfflineSenseVoiceModelConfig().apply {
                model = modelPath
                language = lang
                useInverseTextNormalization = true
            }
            tokens = senseVoiceTokensFile().absolutePath
            numThreads = threads
            provider = "cpu"
            debug = false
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
        return OfflineRecognizer(null, recCfg)
    }

    fun findBestAvailableLocalTier(preferredTier: String): String? {
        if (areModelsReady(preferredTier)) return preferredTier
        val priorityOrder = listOf(
            "firered_asr2_aed_1460m",
            "qwen3_asr_1_7b",
            "qwen3_asr_937m",
            "sensevoice_fp32_894m",
            "firered_asr2_740m",
            "sensevoice_229m",
            "paraformer_79m"
        )
        return priorityOrder.firstOrNull { areModelsReady(it) }
    }

    private fun maybeInitPunctuator(threads: Int) {
        if (isCtPunctReady() && offlinePunctuator == null) {
            runCatching {
                val pCfg = OfflinePunctuationConfig(
                    model = OfflinePunctuationModelConfig(
                        ctTransformer = ctPunctModelFile().absolutePath,
                        numThreads = min(4, max(2, threads)),
                        debug = false,
                        provider = "cpu"
                    )
                )
                offlinePunctuator = OfflinePunctuation(null, pCfg)
            }
        }
    }

    private fun createSileroVadInstance(): Vad? {
        val vf = vadFile()
        if (!vf.exists() || vf.length() <= 100_000L) return null
        return runCatching {
            val vadCfg = VadModelConfig(
                sileroVadModelConfig = SileroVadModelConfig(
                    model = vf.absolutePath,
                    threshold = 0.32f,
                    minSilenceDuration = 0.34f,
                    minSpeechDuration = 0.12f,
                    windowSize = 512,
                    maxSpeechDuration = 18.0f
                ),
                sampleRate = 16000,
                numThreads = 2,
                provider = "cpu",
                debug = false
            )
            Vad(null, vadCfg)
        }.getOrNull()
    }

    @Synchronized
    fun ensureInitialized(prefs: ImePrefs): Boolean {
        val requestedTier = prefs.asrModelTier
        val tier = if (areModelsReady(requestedTier)) {
            requestedTier
        } else {
            findBestAvailableLocalTier(requestedTier) ?: return false
        }
        val enabled = prefs.asrEnabledLangs
        val targetPrimaryLang = if (isSenseVoiceTier(tier)) resolvePrimarySenseVoiceLang(enabled) else "multi"

        if (recognizer != null && loadedTierId == tier && loadedPrimaryLang == targetPrimaryLang) {
            if (cachedVad == null) cachedVad = createSileroVadInstance()
            return true
        }

        releaseRecognizerInternal()
        return try {
            val threads = prefs.resolveOptimalThreads()
            val featCfg = FeatureConfig().apply {
                sampleRate = 16000
                featureDim = 80
            }

            recognizer = when (tier) {
                "firered_asr2_aed_1460m" -> {
                    val modelCfg = OfflineModelConfig().apply {
                        fireRedAsr = OfflineFireRedAsrModelConfig().apply {
                            encoder = fireRed2AedEncoderFile().absolutePath
                            decoder = fireRed2AedDecoderFile().absolutePath
                        }
                        tokens = fireRed2AedTokensFile().absolutePath
                        numThreads = threads
                        provider = "cpu"
                        debug = false
                    }
                    val recCfg = OfflineRecognizerConfig().apply {
                        this.featConfig = featCfg
                        this.modelConfig = modelCfg
                        this.decodingMethod = "greedy_search"
                    }
                    maybeInitPunctuator(threads)
                    OfflineRecognizer(null, recCfg)
                }
                "qwen3_asr_1_7b" -> {
                    val modelCfg = OfflineModelConfig().apply {
                        qwen3Asr = OfflineQwen3AsrModelConfig().apply {
                            convFrontend = qwen3LargeConvFile().absolutePath
                            encoder = qwen3LargeEncoderFile().absolutePath
                            decoder = qwen3LargeDecoderFile().absolutePath
                            tokenizer = qwen3LargeTokenizerDir().absolutePath
                            // Full 512 sequence capacity & 144 tokens so whole-sentence decoding NEVER truncates!
                            maxTotalLen = 512
                            maxNewTokens = 144
                            temperature = 1e-6f
                            hotwords = BilingualLexiconEngine.getVoiceHotwordsPromptString(context)
                        }
                        tokens = ""
                        numThreads = threads
                        provider = "cpu"
                        debug = false
                    }
                    val recCfg = OfflineRecognizerConfig().apply {
                        this.featConfig = featCfg
                        this.modelConfig = modelCfg
                        this.decodingMethod = "greedy_search"
                    }
                    OfflineRecognizer(null, recCfg)
                }
                "qwen3_asr_937m" -> {
                    val modelCfg = OfflineModelConfig().apply {
                        qwen3Asr = OfflineQwen3AsrModelConfig().apply {
                            convFrontend = qwen3ConvFile().absolutePath
                            encoder = qwen3EncoderFile().absolutePath
                            decoder = qwen3DecoderFile().absolutePath
                            tokenizer = qwen3TokenizerDir().absolutePath
                            maxTotalLen = 512
                            maxNewTokens = 144
                            temperature = 1e-6f
                            hotwords = BilingualLexiconEngine.getVoiceHotwordsPromptString(context)
                        }
                        tokens = ""
                        numThreads = threads
                        provider = "cpu"
                        debug = false
                    }
                    val recCfg = OfflineRecognizerConfig().apply {
                        this.featConfig = featCfg
                        this.modelConfig = modelCfg
                        this.decodingMethod = "greedy_search"
                    }
                    OfflineRecognizer(null, recCfg)
                }
                "sensevoice_fp32_894m" ->
                    buildSenseVoiceRecognizer(senseVoiceFp32File().absolutePath, targetPrimaryLang, threads)
                "firered_asr2_740m" -> {
                    val modelCfg = OfflineModelConfig().apply {
                        fireRedAsrCtc = OfflineFireRedAsrCtcModelConfig().apply {
                            model = fireRed2ModelFile().absolutePath
                        }
                        tokens = fireRed2TokensFile().absolutePath
                        numThreads = threads
                        provider = "cpu"
                        debug = false
                    }
                    val recCfg = OfflineRecognizerConfig().apply {
                        this.featConfig = featCfg
                        this.modelConfig = modelCfg
                        this.decodingMethod = "greedy_search"
                    }
                    maybeInitPunctuator(threads)
                    OfflineRecognizer(null, recCfg)
                }
                "paraformer_79m" -> {
                    val modelCfg = OfflineModelConfig().apply {
                        paraformer = OfflineParaformerModelConfig().apply {
                            model = paraformerSmallModelFile().absolutePath
                        }
                        tokens = paraformerSmallTokensFile().absolutePath
                        numThreads = threads
                        provider = "cpu"
                        debug = false
                    }
                    val recCfg = OfflineRecognizerConfig().apply {
                        this.featConfig = featCfg
                        this.modelConfig = modelCfg
                        this.decodingMethod = "greedy_search"
                    }
                    maybeInitPunctuator(threads)
                    OfflineRecognizer(null, recCfg)
                }
                else ->
                    buildSenseVoiceRecognizer(senseVoiceInt8File().absolutePath, targetPrimaryLang, threads)
            }
            cachedVad = createSileroVadInstance()
            loadedTierId = tier
            loadedPrimaryLang = targetPrimaryLang
            true
        } catch (_: Throwable) {
            false
        }
    }

    @Synchronized
    private fun getOrCreateFallbackRecognizer(tier: String, fallbackLang: String, threads: Int): OfflineRecognizer? {
        if (!isSenseVoiceTier(tier)) return null
        if (fallbackRecognizer != null && loadedFallbackLang == "$tier:$fallbackLang") {
            return fallbackRecognizer
        }
        runCatching { fallbackRecognizer?.release() }
        fallbackRecognizer = null
        loadedFallbackLang = ""
        return try {
            val path = if (tier == "sensevoice_fp32_894m") senseVoiceFp32File().absolutePath else senseVoiceInt8File().absolutePath
            val rec = buildSenseVoiceRecognizer(path, fallbackLang, threads)
            fallbackRecognizer = rec
            loadedFallbackLang = "$tier:$fallbackLang"
            rec
        } catch (_: Throwable) {
            null
        }
    }

    @Synchronized
    fun releaseRecognizerInternal() {
        mainHandler.removeCallbacks(idleUnloadRunnable)
        runCatching { recognizer?.release() }
        runCatching { fallbackRecognizer?.release() }
        runCatching { offlinePunctuator?.release() }
        runCatching { cachedVad?.release() }
        recognizer = null
        fallbackRecognizer = null
        offlinePunctuator = null
        cachedVad = null
        loadedTierId = ""
        loadedPrimaryLang = ""
        loadedFallbackLang = ""
    }

    fun releaseNowAsync(onDone: (() -> Unit)? = null) {
        mainHandler.removeCallbacks(idleUnloadRunnable)
        worker.execute {
            releaseRecognizerInternal()
            onDone?.let { mainHandler.post(it) }
        }
    }

    fun onTrimMemory(level: Int) {
        if (level >= ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW && !isRecording.get() && !isDecoding.get()) {
            worker.execute {
                if (!isRecording.get() && !isDecoding.get()) {
                    releaseRecognizerInternal()
                }
            }
        }
    }

    private fun scheduleIdleUnload(minutes: Int) {
        mainHandler.removeCallbacks(idleUnloadRunnable)
        if (minutes > 0) {
            mainHandler.postDelayed(idleUnloadRunnable, minutes * 60_000L)
        }
    }

    fun isCurrentlyRecording(): Boolean = isRecording.get()

    /**
     * Transient-Resistant Acoustic Frontend AGC & DC Removal:
     * Uses 20ms frame peaks (ignoring isolated single-frame touch clicks near the bottom microphone)
     * so quiet phone-distance speech is reliably amplified into optimal neural range (`0.72f`, max `7.5x`)
     * without clipping loud syllables.
     */
    private fun normalizeSpeechAudio(raw: FloatArray): FloatArray {
        if (raw.isEmpty()) return raw
        var mean = 0.0
        for (s in raw) mean += s
        mean /= raw.size
        val dc = mean.toFloat()

        val frameSize = 320 // 20ms
        val nFrames = raw.size / frameSize
        var sumSq = 0.0
        var maxPeak = 0f
        var secondFramePeak = 0f
        var highestFramePeak = 0f

        if (nFrames >= 4) {
            for (f in 0 until nFrames) {
                val base = f * frameSize
                var fp = 0f
                for (i in base until (base + frameSize)) {
                    val c = abs(raw[i] - dc)
                    if (c > fp) fp = c
                    sumSq += c * c
                }
                if (fp > maxPeak) maxPeak = fp
                // Skip very first 40ms (2 frames) when estimating sustained speech peak to ignore spacebar tap thud
                if (f >= 2) {
                    if (fp >= highestFramePeak) {
                        secondFramePeak = highestFramePeak
                        highestFramePeak = fp
                    } else if (fp > secondFramePeak) {
                        secondFramePeak = fp
                    }
                }
            }
            for (i in (nFrames * frameSize) until raw.size) {
                val c = abs(raw[i] - dc)
                if (c > maxPeak) maxPeak = c
                sumSq += c * c
            }
        } else {
            for (s in raw) {
                val c = abs(s - dc)
                if (c > maxPeak) maxPeak = c
                sumSq += c * c
            }
        }

        val rms = sqrt(sumSq / raw.size).toFloat()
        val refPeak = if (secondFramePeak >= 0.005f) secondFramePeak else maxPeak
        if (refPeak < 0.0016f || rms < 0.00050f) return raw

        val gain = (0.72f / refPeak).coerceIn(1.0f, 10.5f)
        val out = FloatArray(raw.size)
        for (i in raw.indices) {
            val v = (raw[i] - dc) * gain
            out[i] = when {
                v > 0.94f -> 0.94f + (v - 0.94f) * 0.12f
                v < -0.94f -> -0.94f + (v + 0.94f) * 0.12f
                else -> v
            }.coerceIn(-1.0f, 1.0f)
        }
        return out
    }

    @SuppressLint("MissingPermission")
    fun startRecording(prefs: ImePrefs, listener: Listener) {
        if (isRecording.get()) return
        mainHandler.removeCallbacks(idleUnloadRunnable)

        val cloudReady = prefs.cloudAsrEnabled && prefs.cloudAsrApiKey.isNotBlank() && prefs.cloudAsrEndpoint.isNotBlank()
        val localAvailTier = findBestAvailableLocalTier(prefs.asrModelTier)
        val offlineReady = localAvailTier != null
        if (!offlineReady && !cloudReady) {
            listener.onError("当前所选离线模型尚未下载，请前往轻言设置下载模型")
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
            listener.onError("请授予麦克风权限: ${e.message}")
            return
        }

        if (rec.state != AudioRecord.STATE_INITIALIZED) {
            rec.release()
            listener.onError("麦克风未授权，请在设置中开启录音权限")
            return
        }

        val tier = localAvailTier ?: prefs.asrModelTier
        val usePureCloudStreaming = cloudReady && !offlineReady
        if (offlineReady) {
            val targetPrimary = if (isSenseVoiceTier(tier)) resolvePrimarySenseVoiceLang(prefs.asrEnabledLangs) else "multi"
            if (recognizer == null || loadedTierId != tier || loadedPrimaryLang != targetPrimary) {
                worker.execute { ensureInitialized(prefs) }
            }
        }

        synchronized(recordedSamples) {
            recordedSamples.clear()
            totalCapturedSamples = 0
        }
        previewCheckpointSample = 0
        previewCheckpointText = ""
        lastEmittedPartial = ""
        isPartialRunning.set(false)
        isCloudPartialRunning.set(false)
        audioRecord = rec
        isRecording.set(true)

        val isLegacyEntryCpu = prefs.detectHardwareProfile().cpuComputeClass == ImePrefs.Companion.CpuComputeClass.ENTRY_LEGACY
        val partialIntervalMs = when {
            usePureCloudStreaming -> 860L
            tier == "qwen3_asr_1_7b" -> 540L
            tier == "firered_asr2_aed_1460m" || tier == "qwen3_asr_937m" -> if (isLegacyEntryCpu) 820L else 330L
            isLegacyEntryCpu -> 460L
            else -> 200L
        }

        Thread({
            val shortBuf = ShortArray(512) // 32ms frame @ 16kHz
            val tStart = System.currentTimeMillis()
            var lastPartialTimeMs = 0L
            var lastPartialSampleCount = 0
            var activeSpeechChunksSinceLastPartial = 0
            var trailingQuietChunks = 0
            val fadeInSamples = 448 // 28ms smooth ramp to suppress bottom-mic thumb-tap pop

            try {
                rec.startRecording()
                while (isRecording.get()) {
                    val n = rec.read(shortBuf, 0, shortBuf.size)
                    if (n > 0) {
                        val chunk = FloatArray(n)
                        var sumSq = 0.0
                        var chunkPeak = 0f
                        val baseSampleBefore: Int
                        synchronized(recordedSamples) {
                            baseSampleBefore = totalCapturedSamples
                        }
                        for (i in 0 until n) {
                            var f = shortBuf[i] / 32768.0f
                            val globalIdx = baseSampleBefore + i
                            if (globalIdx < fadeInSamples) {
                                f *= (globalIdx.toFloat() / fadeInSamples.toFloat())
                            }
                            chunk[i] = f
                            val af = abs(f)
                            if (af > chunkPeak) chunkPeak = af
                            sumSq += f * f
                        }
                        val curTotal: Int
                        synchronized(recordedSamples) {
                            if (recordedSamples.size < 4500) {
                                recordedSamples.add(chunk)
                                totalCapturedSamples += n
                            }
                            curTotal = totalCapturedSamples
                        }
                        val rms = sqrt(sumSq / n).toFloat()
                        // VOICE_RECOGNITION bypasses OS AGC (-15dB..-24dB raw PCM): match normalizeSpeechAudio's real speech floor!
                        if (rms >= 0.00070f || chunkPeak >= 0.0024f) {
                            activeSpeechChunksSinceLastPartial++
                            trailingQuietChunks = 0
                        } else {
                            trailingQuietChunks++
                        }

                        val now = System.currentTimeMillis()
                        val elapsed = (now - tStart) / 1000.0f
                        listener.onAudioLevel(rms, elapsed)

                        val canStream = prefs.streamingVoiceEnabled
                        val isFirstTrigger = (lastPartialTimeMs == 0L)
                        val minFirstSamples = if (usePureCloudStreaming) 6400 else 2880
                        val minSampleDelta = if (usePureCloudStreaming) 6400 else if (isFirstTrigger) 2880 else 2400
                        val timeReady = isFirstTrigger || (now - lastPartialTimeMs) >= partialIntervalMs

                        if (canStream &&
                            curTotal >= minFirstSamples &&
                            (curTotal - lastPartialSampleCount) >= minSampleDelta &&
                            activeSpeechChunksSinceLastPartial >= 1 &&
                            trailingQuietChunks <= 34 &&
                            timeReady
                        ) {
                            if (usePureCloudStreaming) {
                                if (isCloudPartialRunning.compareAndSet(false, true)) {
                                    lastPartialTimeMs = now
                                    lastPartialSampleCount = curTotal
                                    activeSpeechChunksSinceLastPartial = 0
                                    scheduleCloudStreamingPartialDecode(prefs, listener)
                                }
                            } else if (isPartialRunning.compareAndSet(false, true)) {
                                lastPartialTimeMs = now
                                lastPartialSampleCount = curTotal
                                activeSpeechChunksSinceLastPartial = 0
                                scheduleStreamingPartialDecode(prefs, listener)
                            }
                        }
                    }
                }
            } catch (_: Throwable) {
            } finally {
                runCatching { rec.stop() }
                rec.release()
            }
        }, "CrispType-AudioCapture").start()
    }

    private fun isAutoregressiveHeavyTier(tier: String): Boolean =
        tier == "qwen3_asr_1_7b" || tier == "qwen3_asr_937m" || tier == "firered_asr2_aed_1460m"

    /**
     * Visual-only live streaming preview while holding spacebar or in hands-free voice panel.
     * NEVER modifies `recordedSamples` and NEVER constrains `stopAndTranscribe`'s full-sentence final decode!
     */
    private fun scheduleStreamingPartialDecode(prefs: ImePrefs, listener: Listener) {
        worker.execute {
            try {
                if (!isRecording.get()) return@execute
                if (!ensureInitialized(prefs)) return@execute
                if (!isRecording.get()) return@execute

                val streamRec = recognizer ?: return@execute
                val effectiveTier = loadedTierId.ifEmpty { prefs.asrModelTier }
                val enabledLangs = prefs.asrEnabledLangs

                var startIdx = previewCheckpointSample
                val windowSamples = snapshotSamplesFrom(startIdx) ?: return@execute
                if (windowSamples.size < 2560 || maxAbsAmplitude(windowSamples) < 0.0016f) return@execute

                var activeTail = windowSamples
                val heavyAr = isAutoregressiveHeavyTier(effectiveTier)
                val rollThresholdSamples = if (heavyAr) 16000 * 4 else (16000 * 68) / 10
                val minPrefixSamples = if (heavyAr) (16000 * 16) / 10 else (16000 * 25) / 10
                if (windowSamples.size > rollThresholdSamples) {
                    val splitOffset = findDeepPauseSplit(windowSamples, heavyAr)
                    if (splitOffset > minPrefixSamples) {
                        if (!isRecording.get()) return@execute
                        val prefixAudio = windowSamples.copyOfRange(0, splitOffset)
                        val prefixRaw = decodePaddedWindow(prefs, effectiveTier, streamRec, prefixAudio)
                        val prefixClean = if (prefs.disfluencyCleanEnabled) {
                            DisfluencyOptimizer.cleanTier2(
                                prefixRaw,
                                autoSpaceCnEn = prefs.autoSpaceCnEn,
                                isStreamingPartial = true,
                                enabledLangs = enabledLangs
                            )
                        } else {
                            DisfluencyOptimizer.stripSenseVoiceTags(prefixRaw, enabledLangs)
                        }
                        if (prefixClean.isNotEmpty()) {
                            previewCheckpointText = joinWithSmartSpace(
                                previewCheckpointText,
                                prefixClean,
                                prefs.autoSpaceCnEn
                            )
                        }
                        startIdx += splitOffset
                        previewCheckpointSample = startIdx
                        activeTail = windowSamples.copyOfRange(splitOffset, windowSamples.size)
                    }
                }

                if (!isRecording.get()) return@execute

                val tailRaw = decodePaddedWindow(prefs, effectiveTier, streamRec, activeTail)
                val tailClean = if (prefs.disfluencyCleanEnabled) {
                    DisfluencyOptimizer.cleanTier2(
                        tailRaw,
                        autoSpaceCnEn = prefs.autoSpaceCnEn,
                        isStreamingPartial = true,
                        enabledLangs = enabledLangs
                    )
                } else {
                    DisfluencyOptimizer.stripSenseVoiceTags(tailRaw, enabledLangs)
                }

                val combined = joinWithSmartSpace(previewCheckpointText, tailClean, prefs.autoSpaceCnEn)
                if (combined.isNotEmpty() && combined != lastEmittedPartial && isRecording.get()) {
                    lastEmittedPartial = combined
                    listener.onPartialResult(combined, tailRaw)
                }
            } catch (_: Throwable) {
            } finally {
                isPartialRunning.set(false)
            }
        }
    }

    /**
     * Non-blocking live cloud streaming preview on a separate thread when Cloud ASR is active without a local model,
     * keeping `worker` 100% free for instant post-release finalization!
     */
    private fun scheduleCloudStreamingPartialDecode(prefs: ImePrefs, listener: Listener) {
        cloudPartialWorker.execute {
            try {
                if (!isRecording.get()) return@execute
                val startIdx = previewCheckpointSample
                val windowSamples = snapshotSamplesFrom(startIdx) ?: return@execute
                if (windowSamples.size < 5600 || maxAbsAmplitude(windowSamples) < 0.0016f) return@execute

                val normAudio = normalizeSpeechAudio(windowSamples)
                val enabledLangs = prefs.asrEnabledLangs
                val cloudRes = CloudAsrClient.transcribeDirect(
                    samples16k = normAudio,
                    endpointUrl = prefs.cloudAsrEndpoint,
                    apiKey = prefs.cloudAsrApiKey,
                    modelName = prefs.cloudAsrModel,
                    enabledLangs = enabledLangs,
                    timeoutMs = 2800
                )
                if (!cloudRes.ok || cloudRes.text.isBlank() || !isRecording.get()) return@execute

                val tailClean = if (prefs.disfluencyCleanEnabled) {
                    DisfluencyOptimizer.cleanTier2(
                        cloudRes.text,
                        autoSpaceCnEn = prefs.autoSpaceCnEn,
                        isStreamingPartial = true,
                        enabledLangs = enabledLangs
                    )
                } else {
                    cloudRes.text.trim()
                }
                val combined = joinWithSmartSpace(previewCheckpointText, tailClean, prefs.autoSpaceCnEn)
                if (combined.isNotEmpty() && combined != lastEmittedPartial && isRecording.get()) {
                    lastEmittedPartial = combined
                    listener.onPartialResult(combined, cloudRes.text)
                }
            } catch (_: Throwable) {
            } finally {
                isCloudPartialRunning.set(false)
            }
        }
    }

    private fun snapshotSamplesFrom(startSample: Int): FloatArray? {
        synchronized(recordedSamples) {
            val total = totalCapturedSamples
            if (total <= startSample) return null
            val needed = total - startSample
            val out = FloatArray(needed)
            var cursor = 0
            var written = 0
            for (arr in recordedSamples) {
                val arrEnd = cursor + arr.size
                if (arrEnd > startSample) {
                    val copyFrom = max(0, startSample - cursor)
                    val copyLen = min(arr.size - copyFrom, needed - written)
                    if (copyLen > 0) {
                        System.arraycopy(arr, copyFrom, out, written, copyLen)
                        written += copyLen
                    }
                }
                cursor = arrEnd
                if (written >= needed) break
            }
            return out
        }
    }

    private fun findDeepPauseSplit(samples: FloatArray, fastRoll: Boolean = false): Int {
        val frame = if (fastRoll) 1920 else 2400 // 120ms / 150ms pause
        val minIdx = if (fastRoll) min(samples.size / 2, (16000 * 16) / 10) else min(samples.size / 2, 16000 * 3)
        val tailReserve = if (fastRoll) (16000 * 11) / 10 else (16000 * 16) / 10
        val maxIdx = samples.size - tailReserve
        if (maxIdx <= minIdx + frame) return -1

        var bestIdx = -1
        var bestRms = Float.MAX_VALUE
        var pos = minIdx
        while (pos + frame < maxIdx) {
            var sum = 0.0
            for (i in pos until (pos + frame)) {
                val v = samples[i]
                sum += v * v
            }
            val rms = sqrt(sum / frame).toFloat()
            if (rms < bestRms) {
                bestRms = rms
                bestIdx = pos + frame / 2
            }
            pos += frame / 2
        }
        val floor = if (fastRoll) 0.016f else 0.012f
        return if (bestRms < floor) bestIdx else -1
    }

    private fun maxAbsAmplitude(samples: FloatArray): Float {
        var m = 0f
        var i = 0
        while (i < samples.size) {
            val a = abs(samples[i])
            if (a > m) m = a
            i += 3
        }
        return m
    }

    private fun runSingleStreamDecode(rec: OfflineRecognizer, paddedAudio: FloatArray): OfflineRecognizerResult {
        val stream = rec.createStream()
        return try {
            stream.acceptWaveform(paddedAudio, 16000)
            rec.decode(stream)
            rec.getResult(stream)
        } finally {
            stream.release()
        }
    }

    /**
     * Decodes a complete utterance/segment with 200ms zero-padding wings and ZERO destructive amplitude clipping.
     */
    private fun decodePaddedWindow(prefs: ImePrefs, tier: String, rec: OfflineRecognizer, audio: FloatArray): String {
        val normalized = normalizeSpeechAudio(audio)
        val padSamples = 3200 // 200ms head & 200ms tail zero padding
        val padded = FloatArray(normalized.size + padSamples * 2)
        System.arraycopy(normalized, 0, padded, padSamples, normalized.size)

        val firstRes = runSingleStreamDecode(rec, padded)
        if (!isSenseVoiceTier(tier)) {
            return firstRes.text
        }

        val enabled = prefs.asrEnabledLangs
        if (enabled.size >= 5 || enabled.size == 1) {
            return firstRes.text
        }

        val detected = normalizeDetectedLang(firstRes.lang)
        val forbiddenKana = ("ja" !in enabled) && DisfluencyOptimizer.containsKana(firstRes.text)
        val forbiddenHangul = ("ko" !in enabled) && DisfluencyOptimizer.containsHangul(firstRes.text)
        val detectedDisallowed = detected.isNotEmpty() && (detected !in enabled)

        if (detectedDisallowed || forbiddenKana || forbiddenHangul) {
            val fbLang = resolveFallbackSenseVoiceLang(enabled)
            val fbRec = getOrCreateFallbackRecognizer(tier, fbLang, prefs.resolveOptimalThreads())
            if (fbRec != null) {
                return runSingleStreamDecode(fbRec, padded).text
            }
        }
        return firstRes.text
    }

    private fun joinWithSmartSpace(prefix: String, suffix: String, autoSpace: Boolean): String {
        if (prefix.isEmpty()) return suffix
        if (suffix.isEmpty()) return prefix
        if (!autoSpace) return prefix + suffix
        val pLast = prefix.last()
        val sFirst = suffix.first()
        val needSpace = (pLast.code in 0x4E00..0x9FFF && sFirst.isLetterOrDigit() && sFirst.code < 128) ||
            (pLast.isLetterOrDigit() && pLast.code < 128 && sFirst.code in 0x4E00..0x9FFF)
        return if (needSpace) "$prefix $suffix" else "$prefix$suffix"
    }

    fun stopAndTranscribe(prefs: ImePrefs, listener: Listener) {
        if (!isRecording.getAndSet(false)) return
        val cloudReady = prefs.cloudAsrEnabled && prefs.cloudAsrApiKey.isNotBlank() && prefs.cloudAsrEndpoint.isNotBlank()
        listener.onProcessingStage(if (cloudReady) "● 正在云端识别…" else "● 正在识别…")

        worker.execute {
            isDecoding.set(true)
            val t0 = System.currentTimeMillis()
            try {
                val allSamples: FloatArray
                synchronized(recordedSamples) {
                    val totalLen = totalCapturedSamples
                    if (totalLen < 2200) {
                        recordedSamples.clear()
                        totalCapturedSamples = 0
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
                    totalCapturedSamples = 0
                }

                if (maxAbsAmplitude(allSamples) < 0.0016f) {
                    listener.onResult("", "", System.currentTimeMillis() - t0)
                    return@execute
                }

                val enabledLangs = prefs.asrEnabledLangs

                // 1. Optional Cloud Speech API (only when explicitly enabled by user)
                if (cloudReady) {
                    val normWavSamples = normalizeSpeechAudio(allSamples)
                    val cloudRes = CloudAsrClient.transcribeDirect(
                        samples16k = normWavSamples,
                        endpointUrl = prefs.cloudAsrEndpoint,
                        apiKey = prefs.cloudAsrApiKey,
                        modelName = prefs.cloudAsrModel,
                        enabledLangs = enabledLangs,
                        timeoutMs = 5200
                    )
                    if (cloudRes.ok && cloudRes.text.isNotEmpty()) {
                        val chineseLangEnabled = ("zh" in enabledLangs) || ("yue" in enabledLangs)
                        val hasCjk = cloudRes.text.any { it.code in 0x4E00..0x9FFF }
                        val shouldStripCloud = prefs.voiceSmartStripTrailingPeriod && chineseLangEnabled && hasCjk && !DisfluencyOptimizer.containsKana(cloudRes.text)
                        var finalCloud = if (prefs.disfluencyCleanEnabled) {
                            DisfluencyOptimizer.cleanTier2(
                                cloudRes.text,
                                autoSpaceCnEn = prefs.autoSpaceCnEn,
                                isStreamingPartial = false,
                                enabledLangs = enabledLangs,
                                stripTrailingPeriod = shouldStripCloud
                            )
                        } else {
                            ContextualLexiconIntelligence.formatVoiceFinalPunctuation(cloudRes.text.trim(), shouldStripCloud)
                        }
                        if (prefs.tier3SlmEnabled && finalCloud.isNotEmpty()) {
                            finalCloud = DisfluencyOptimizer.polishTier3WithGuards(
                                tier2Text = finalCloud,
                                endpointUrl = prefs.tier3EndpointUrl,
                                apiKey = prefs.tier3ApiKey,
                                modelName = prefs.tier3ModelName,
                                smartSkipShort = prefs.tier3SmartSkipShort,
                                surroundingContextBefore = activeSurroundingContextBefore,
                                stripTrailingPeriod = shouldStripCloud
                            )
                        }
                        val cloudAudioMs = (allSamples.size * 1000L / 16000L).coerceAtLeast(600L)
                        listener.onVoiceStats(finalCloud, cloudAudioMs, usedExternalCloud = true)
                        listener.onResult(finalCloud, cloudRes.text, System.currentTimeMillis() - t0)
                        return@execute
                    }
                    listener.onProcessingStage("● 网络不可用，已切换本地识别…")
                }

                // 2. Full-Context Whole-Sentence On-Device Recognition
                if (!ensureInitialized(prefs) || recognizer == null) {
                    val reason = if (cloudReady) "云端请求未响应且本地未下载语音模型" else "本地语音模型未就绪"
                    listener.onError(reason)
                    return@execute
                }
                val rec = recognizer ?: return@execute
                val tier = loadedTierId.ifEmpty { prefs.asrModelTier }

                val mergedAudioList = if (allSamples.size <= (16000 * 45) / 10) {
                    // <= 4.5s: single unbroken full-utterance pass preserves 100% of soft initials & trailing particles!
                    listOf(allSamples)
                } else {
                    // > 4.5s: resident in-RAM Silero-VAD (0ms disk reload) with 240ms pre-roll & 300ms post-roll
                    // and pause merging up to 22s so multi-clause sentences retain full semantic context!
                    val rawSegs = runSileroVadWithPreRoll(allSamples)
                    if (rawSegs.isEmpty()) listOf(allSamples)
                    else mergeThinkingPauses(rawSegs, maxMergeGapSec = prefs.pauseMergeMaxGapSec)
                }

                val needsExternalPunct = isExternalPunctTier(tier)
                val punct = offlinePunctuator
                val sbRaw = StringBuilder()
                for (uttSamples in mergedAudioList) {
                    val txt = decodePaddedWindow(prefs, tier, rec, uttSamples).trim()
                    if (txt.isNotEmpty()) {
                        if (sbRaw.isNotEmpty() && needsExternalPunct && punct == null) {
                            val lastCh = sbRaw.last()
                            if (lastCh !in "，。？！,.?!") sbRaw.append("，")
                        } else if (sbRaw.isNotEmpty() && needsExternalPunct && punct != null) {
                            sbRaw.append(" ")
                        }
                        sbRaw.append(txt)
                    }
                }

                var rawMergedText = sbRaw.toString().trim()
                if (rawMergedText.isEmpty()) {
                    listener.onResult("", "", System.currentTimeMillis() - t0)
                    return@execute
                }

                if (needsExternalPunct) {
                    if (punct != null) {
                        rawMergedText = runCatching { punct.addPunctuation(rawMergedText).trim() }
                            .getOrDefault(rawMergedText)
                    } else if (rawMergedText.length >= 8 && rawMergedText.last() !in "，。？！,.?!") {
                        rawMergedText += "。"
                    }
                }

                val chineseLangEnabled = ("zh" in enabledLangs) || ("yue" in enabledLangs)
                val hasCjk = rawMergedText.any { it.code in 0x4E00..0x9FFF }
                val shouldStripLocal = prefs.voiceSmartStripTrailingPeriod && chineseLangEnabled && hasCjk && !DisfluencyOptimizer.containsKana(rawMergedText)
                var finalOut = if (prefs.disfluencyCleanEnabled) {
                    DisfluencyOptimizer.cleanTier2(
                        rawMergedText,
                        autoSpaceCnEn = prefs.autoSpaceCnEn,
                        isStreamingPartial = false,
                        enabledLangs = enabledLangs,
                        stripTrailingPeriod = shouldStripLocal
                    )
                } else {
                    ContextualLexiconIntelligence.formatVoiceFinalPunctuation(rawMergedText, shouldStripLocal)
                }

                if (prefs.tier3SlmEnabled && finalOut.isNotEmpty()) {
                    listener.onProcessingStage("● 正在润色…")
                    finalOut = DisfluencyOptimizer.polishTier3WithGuards(
                        tier2Text = finalOut,
                        endpointUrl = prefs.tier3EndpointUrl,
                        apiKey = prefs.tier3ApiKey,
                        modelName = prefs.tier3ModelName,
                        smartSkipShort = prefs.tier3SmartSkipShort,
                        surroundingContextBefore = activeSurroundingContextBefore,
                        stripTrailingPeriod = shouldStripLocal
                    )
                }

                val totalMs = System.currentTimeMillis() - t0
                val localAudioMs = (allSamples.size * 1000L / 16000L).coerceAtLeast(600L)
                val remotePolish = prefs.tier3SlmEnabled && !LocalInputStats.isLoopbackUrl(prefs.tier3EndpointUrl)
                listener.onVoiceStats(finalOut, localAudioMs, usedExternalCloud = remotePolish)
                listener.onResult(finalOut, rawMergedText, totalMs)
            } catch (e: Throwable) {
                listener.onError("语音识别异常: ${e.message}")
            } finally {
                isDecoding.set(false)
                scheduleIdleUnload(prefs.idleUnloadMinutes)
            }
        }
    }

    /**
     * Slices speech segments using resident in-RAM `cachedVad` (`0ms` disk reload)
     * with generous 240ms pre-roll and 300ms post-roll so soft consonants and sentence endings are never clipped.
     */
    private fun runSileroVadWithPreRoll(audio16k: FloatArray): List<RawSegment> {
        val padHead = 8000
        val padTail = 9600
        val padded = FloatArray(audio16k.size + padHead + padTail)
        System.arraycopy(audio16k, 0, padded, padHead, audio16k.size)

        val sharedVad = cachedVad
        val vad = sharedVad ?: createSileroVadInstance() ?: return emptyList()
        val ownsTempVad = (sharedVad == null)
        val rawIntervals = ArrayList<IntRange>()
        try {
            runCatching { vad.reset() }
            val preRoll = 3840  // 240ms pre-roll
            val postRoll = 4800 // 300ms post-roll
            val win = 512
            val frame = FloatArray(win)
            var i = 0
            while (i + win <= padded.size) {
                System.arraycopy(padded, i, frame, 0, win)
                vad.acceptWaveform(frame)
                while (!vad.empty()) {
                    val seg = vad.front()
                    val origStart = (seg.start.toInt() - padHead - preRoll).coerceIn(0, audio16k.size)
                    val origEnd = (seg.start.toInt() - padHead + seg.samples.size + postRoll).coerceIn(origStart, audio16k.size)
                    if (origEnd - origStart > 1600) rawIntervals.add(origStart until origEnd)
                    vad.pop()
                }
                i += win
            }
            vad.flush()
            while (!vad.empty()) {
                val seg = vad.front()
                val origStart = (seg.start.toInt() - padHead - preRoll).coerceIn(0, audio16k.size)
                val origEnd = (seg.start.toInt() - padHead + seg.samples.size + postRoll).coerceIn(origStart, audio16k.size)
                if (origEnd - origStart > 1600) rawIntervals.add(origStart until origEnd)
                vad.pop()
            }
        } finally {
            if (ownsTempVad) {
                runCatching { vad.release() }
            } else {
                runCatching { vad.reset() }
            }
        }

        if (rawIntervals.isEmpty()) return emptyList()

        val mergedRanges = ArrayList<IntRange>()
        var cur = rawIntervals[0]
        for (idx in 1 until rawIntervals.size) {
            val nxt = rawIntervals[idx]
            if (nxt.first <= cur.last + 960) {
                cur = cur.first..max(cur.last, nxt.last)
            } else {
                mergedRanges.add(cur)
                cur = nxt
            }
        }
        mergedRanges.add(cur)

        return mergedRanges.map { rng ->
            val s = rng.first
            val e = (rng.last + 1).coerceAtMost(audio16k.size)
            RawSegment(
                startSec = s / 16000.0f,
                endSec = e / 16000.0f,
                samples = audio16k.copyOfRange(s, e)
            )
        }
    }

    private fun mergeThinkingPauses(segs: List<RawSegment>, maxMergeGapSec: Float): List<FloatArray> {
        if (segs.isEmpty()) return emptyList()
        val gapSilence = FloatArray(1920)
        val mergedList = ArrayList<FloatArray>()

        var curChunks = ArrayList<FloatArray>()
        curChunks.add(segs[0].samples)
        var curDurSec = segs[0].samples.size / 16000.0f
        var prevEndSec = segs[0].endSec

        for (idx in 1 until segs.size) {
            val s = segs[idx]
            val gap = s.startSec - prevEndSec
            val segDur = s.samples.size / 16000.0f
            // Preserve up to 20s continuous sentence window for full bidirectional context!
            if (gap <= maxMergeGapSec && (curDurSec + segDur) <= 20.0f) {
                curChunks.add(gapSilence)
                curChunks.add(s.samples)
                curDurSec += segDur + 0.12f
            } else {
                mergedList.add(concatFloatArrays(curChunks))
                curChunks = ArrayList()
                curChunks.add(s.samples)
                curDurSec = segDur
            }
            prevEndSec = s.endSec
        }
        mergedList.add(concatFloatArrays(curChunks))
        return mergedList
    }

    private fun concatFloatArrays(chunks: List<FloatArray>): FloatArray {
        var total = 0
        for (c in chunks) total += c.size
        val out = FloatArray(total)
        var pos = 0
        for (c in chunks) {
            System.arraycopy(c, 0, out, pos, c.size)
            pos += c.size
        }
        return out
    }

    companion object {
        private data class DownloadFileSpec(
            val relPath: String,
            val urls: List<String>,
            val minBytes: Long
        )

        private fun hfPair(repo: String, file: String): List<String> = listOf(
            "https://hf-mirror.com/$repo/resolve/main/$file",
            "https://huggingface.co/$repo/resolve/main/$file"
        )

        private fun specsForTier(tier: String): List<DownloadFileSpec> {
            val vadSpec = DownloadFileSpec(
                "silero_vad.onnx",
                listOf(
                    "https://hf-mirror.com/csukuangfj/silero-vad/resolve/main/silero_vad.onnx",
                    "https://github.com/k2-fsa/sherpa-onnx/releases/download/asr-models/silero_vad.onnx"
                ),
                500_000L
            )
            return when (tier) {
                "firered_asr2_aed_1460m" -> {
                    val repo = "csukuangfj2/sherpa-onnx-fire-red-asr2-zh_en-int8-2026-02-26"
                    val punctRepo = "csukuangfj/sherpa-onnx-punct-ct-transformer-zh-en-vocab272727-2024-04-12"
                    listOf(
                        vadSpec,
                        DownloadFileSpec("firered2_aed/tokens.txt", hfPair(repo, "tokens.txt"), 30_000L),
                        DownloadFileSpec("firered2_aed/decoder.int8.onnx", hfPair(repo, "decoder.int8.onnx"), 300_000_000L),
                        DownloadFileSpec("firered2_aed/encoder.int8.onnx", hfPair(repo, "encoder.int8.onnx"), 600_000_000L),
                        DownloadFileSpec("punct_ct/tokens.json", hfPair(punctRepo, "tokens.json"), 1_000_000L),
                        DownloadFileSpec("punct_ct/model.onnx", hfPair(punctRepo, "model.onnx"), 150_000_000L)
                    )
                }
                "qwen3_asr_1_7b" -> {
                    val repo = "thieunv-asilla/sherpa-onnx-qwen3-asr-1.7B-int8"
                    listOf(
                        vadSpec,
                        DownloadFileSpec("qwen3_asr_1_7b/tokenizer/tokenizer_config.json", hfPair(repo, "tokenizer/tokenizer_config.json"), 2_000L),
                        DownloadFileSpec("qwen3_asr_1_7b/tokenizer/merges.txt", hfPair(repo, "tokenizer/merges.txt"), 500_000L),
                        DownloadFileSpec("qwen3_asr_1_7b/tokenizer/vocab.json", hfPair(repo, "tokenizer/vocab.json"), 1_000_000L),
                        DownloadFileSpec("qwen3_asr_1_7b/conv_frontend.onnx", hfPair(repo, "conv_frontend.onnx"), 25_000_000L),
                        DownloadFileSpec("qwen3_asr_1_7b/encoder.int8.onnx", hfPair(repo, "encoder.int8.onnx"), 200_000_000L),
                        DownloadFileSpec("qwen3_asr_1_7b/decoder.int8.onnx", hfPair(repo, "decoder.int8.onnx"), 1_400_000_000L)
                    )
                }
                "qwen3_asr_937m" -> {
                    val repo = "csukuangfj2/sherpa-onnx-qwen3-asr-0.6B-int8-2026-03-25"
                    listOf(
                        vadSpec,
                        DownloadFileSpec("qwen3_asr/tokenizer/tokenizer_config.json", hfPair(repo, "tokenizer/tokenizer_config.json"), 2_000L),
                        DownloadFileSpec("qwen3_asr/tokenizer/merges.txt", hfPair(repo, "tokenizer/merges.txt"), 500_000L),
                        DownloadFileSpec("qwen3_asr/tokenizer/vocab.json", hfPair(repo, "tokenizer/vocab.json"), 1_000_000L),
                        DownloadFileSpec("qwen3_asr/conv_frontend.onnx", hfPair(repo, "conv_frontend.onnx"), 25_000_000L),
                        DownloadFileSpec("qwen3_asr/encoder.int8.onnx", hfPair(repo, "encoder.int8.onnx"), 120_000_000L),
                        DownloadFileSpec("qwen3_asr/decoder.int8.onnx", hfPair(repo, "decoder.int8.onnx"), 500_000_000L)
                    )
                }
                "sensevoice_fp32_894m" -> {
                    val repo = "csukuangfj/sherpa-onnx-sense-voice-zh-en-ja-ko-yue-2024-07-17"
                    listOf(
                        vadSpec,
                        DownloadFileSpec("tokens.txt", hfPair(repo, "tokens.txt"), 100_000L),
                        DownloadFileSpec("sensevoice.fp32.onnx", hfPair(repo, "model.onnx"), 700_000_000L)
                    )
                }
                "firered_asr2_740m" -> {
                    val repo = "csukuangfj2/sherpa-onnx-fire-red-asr2-ctc-zh_en-int8-2026-02-25"
                    listOf(
                        vadSpec,
                        DownloadFileSpec("firered2_tokens.txt", hfPair(repo, "tokens.txt"), 30_000L),
                        DownloadFileSpec("firered2_ctc.int8.onnx", hfPair(repo, "model.int8.onnx"), 500_000_000L)
                    )
                }
                "paraformer_79m" -> {
                    val repo = "csukuangfj/sherpa-onnx-paraformer-zh-small-2024-03-09"
                    listOf(
                        vadSpec,
                        DownloadFileSpec("paraformer_small_tokens.txt", hfPair(repo, "tokens.txt"), 30_000L),
                        DownloadFileSpec("paraformer_small.int8.onnx", hfPair(repo, "model.int8.onnx"), 50_000_000L)
                    )
                }
                else -> {
                    val repo = "csukuangfj/sherpa-onnx-sense-voice-zh-en-ja-ko-yue-2024-07-17"
                    listOf(
                        vadSpec,
                        DownloadFileSpec("tokens.txt", hfPair(repo, "tokens.txt"), 100_000L),
                        DownloadFileSpec("model.int8.onnx", hfPair(repo, "model.int8.onnx"), 150_000_000L)
                    )
                }
            }
        }

        fun downloadModelsAsync(
            context: Context,
            tier: String,
            onProgress: (String) -> Unit,
            onComplete: (Boolean, String) -> Unit
        ) {
            Thread({
                val baseDir = File(context.filesDir, "models").apply { mkdirs() }
                try {
                    val specs = specsForTier(tier)
                    for ((idx, spec) in specs.withIndex()) {
                        val target = File(baseDir, spec.relPath)
                        target.parentFile?.mkdirs()
                        val displayName = target.name
                        if (target.exists() && target.length() >= spec.minBytes) {
                            onProgress("[${idx + 1}/${specs.size}] 已就绪: $displayName")
                            continue
                        }
                        val tmp = File(target.parentFile, "$displayName.part")
                        var ok = false
                        var lastErr = ""
                        for (urlStr in spec.urls) {
                            try {
                                onProgress("[${idx + 1}/${specs.size}] 正在连接 $displayName…")
                                downloadFileWithProgress(urlStr, tmp) { dlMb, totalMb ->
                                    val pct = if (totalMb > 0) " / ${totalMb} MB" else ""
                                    onProgress("[${idx + 1}/${specs.size}] 下载 $displayName (${dlMb} MB$pct)")
                                }
                                if (tmp.exists() && tmp.length() >= spec.minBytes) {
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
                            onComplete(false, "下载失败 ($lastErr)，也可放入 Download/crisptype_models 本地导入")
                            return@Thread
                        }
                    }
                    val title = ImePrefs.ASR_MODEL_OPTIONS.firstOrNull { it.id == tier }?.shortTitle ?: tier
                    onComplete(true, "$title 已下载并校验就绪")
                } catch (e: Throwable) {
                    onComplete(false, "下载出错: ${e.message}")
                }
            }, "CrispType-ModelDownloader").start()
        }

        fun deleteTierFiles(context: Context, tier: String): Pair<Boolean, String> {
            val baseDir = File(context.filesDir, "models")
            val targets = when (tier) {
                "firered_asr2_aed_1460m" -> listOf(File(baseDir, "firered2_aed"), File(baseDir, "punct_ct"))
                "qwen3_asr_1_7b" -> listOf(File(baseDir, "qwen3_asr_1_7b"))
                "qwen3_asr_937m" -> listOf(File(baseDir, "qwen3_asr"))
                "sensevoice_fp32_894m" -> listOf(File(baseDir, "sensevoice.fp32.onnx"))
                "firered_asr2_740m" -> listOf(File(baseDir, "firered2_ctc.int8.onnx"), File(baseDir, "firered2_tokens.txt"))
                "paraformer_79m" -> listOf(File(baseDir, "paraformer_small.int8.onnx"), File(baseDir, "paraformer_small_tokens.txt"))
                "sensevoice_229m" -> listOf(File(baseDir, "model.int8.onnx"))
                else -> emptyList()
            }
            var freedBytes = 0L
            for (f in targets) {
                if (f.exists()) {
                    freedBytes += f.walkBottomUp().filter { it.isFile }.sumOf { it.length() }
                    f.deleteRecursively()
                }
            }
            val mb = freedBytes / (1024 * 1024)
            return if (freedBytes > 0) {
                true to "已删除模型文件，释放约 ${mb} MB 存储空间"
            } else {
                false to "该档位模型尚未占用本地空间"
            }
        }

        fun importFromDownloads(context: Context): Pair<Boolean, String> {
            return try {
                val dl = File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS), "crisptype_models")
                if (!dl.exists() || !dl.isDirectory) {
                    return false to "请将模型文件放入 Download/crisptype_models 目录"
                }
                val dstRoot = File(context.filesDir, "models").apply { mkdirs() }
                var copied = 0
                dl.walkTopDown().forEach { src ->
                    if (src.isFile) {
                        val rel = src.relativeTo(dl).path
                        val dst = File(dstRoot, rel)
                        dst.parentFile?.mkdirs()
                        src.copyTo(dst, overwrite = true)
                        copied++
                    }
                }
                if (copied > 0) true to "已从本地导入 $copied 个模型文件"
                else false to "Download/crisptype_models 目录为空"
            } catch (e: Throwable) {
                false to "本地导入失败: ${e.message}"
            }
        }

        private fun downloadFileWithProgress(
            urlStr: String,
            dest: File,
            onProgressMb: (Long, Long) -> Unit
        ) {
            var currentUrl = urlStr
            var redirects = 0
            var conn: HttpURLConnection
            while (true) {
                conn = (URL(currentUrl).openConnection() as HttpURLConnection).apply {
                    instanceFollowRedirects = false
                    connectTimeout = 15000
                    readTimeout = 45000
                    setRequestProperty("User-Agent", "CrispType-Android/1.6")
                }
                val code = conn.responseCode
                if (code in 301..308) {
                    val loc = conn.getHeaderField("Location") ?: break
                    val resolved = URL(URL(currentUrl), loc).toString()
                    conn.disconnect()
                    currentUrl = resolved
                    redirects++
                    if (redirects > 7) throw IllegalStateException("重定向过多")
                } else {
                    break
                }
            }

            if (conn.responseCode !in 200..299) {
                val code = conn.responseCode
                conn.disconnect()
                throw IllegalStateException("HTTP $code")
            }

            val totalBytes = conn.contentLengthLong
            val totalMb = if (totalBytes > 0) totalBytes / (1024 * 1024) else -1L
            var downloaded = 0L
            var lastReportedMb = -1L

            BufferedInputStream(conn.inputStream, 131072).use { input ->
                FileOutputStream(dest).use { output ->
                    val buf = ByteArray(131072)
                    while (true) {
                        val r = input.read(buf)
                        if (r <= 0) break
                        output.write(buf, 0, r)
                        downloaded += r
                        val curMb = downloaded / (1024 * 1024)
                        if (curMb != lastReportedMb) {
                            lastReportedMb = curMb
                            onProgressMb(curMb, totalMb)
                        }
                    }
                }
            }
            conn.disconnect()
        }
    }
}
