// SPDX-License-Identifier: LicenseRef-MITNC-1.1
// Rights-Reserved: TDM reserved under EU 2019/790 Art. 4(3) and global equivalents; see LICENSE.

package io.github.leejuntong.crisptype

import android.util.Base64
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedReader
import java.io.ByteArrayOutputStream
import java.io.InputStreamReader
import java.net.HttpURLConnection
import java.net.URL
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * Zero-Server Direct Cloud Speech Recognition Client for CrispType (轻言) v1.6.0.
 *
 * Connects directly from the phone over HTTPS to existing commercial/open-cloud speech APIs
 * with ZERO self-hosted server required:
 * 1. Alibaba Cloud Bailian (`dashscope.aliyuncs.com/compatible-mode/v1/chat/completions`, `qwen3-asr-flash`):
 *    Base64 `data:audio/wav;base64,...` inside `input_audio` JSON message with `enable_itn: true`.
 * 2. Standard OpenAI Audio Transcriptions (`/v1/audio/transcriptions` — SiliconFlow, Groq, OpenAI, custom vLLM):
 *    Fully buffered `multipart/form-data` 16kHz mono PCM16 WAV with explicit `Content-Length`
 *    (`setFixedLengthStreamingMode`) to avoid chunked-transfer hangs on SiliconFlow/Cloudflare gateways.
 */
object CloudAsrClient {

    data class CloudResult(
        val ok: Boolean,
        val text: String,
        val errorMessage: String = "",
        val elapsedMs: Long = 0L
    )

    /**
     * Encodes normalized [-1.0, 1.0] 16kHz mono FloatArray into a standard 44-byte header RIFF PCM16 WAV in memory.
     */
    fun encodePcm16MonoWav(samples16k: FloatArray, sampleRate: Int = 16000): ByteArray {
        val pcmBytesLen = samples16k.size * 2
        val buf = ByteBuffer.allocate(44 + pcmBytesLen).order(ByteOrder.LITTLE_ENDIAN)
        // RIFF header
        buf.put("RIFF".toByteArray(Charsets.US_ASCII))
        buf.putInt(36 + pcmBytesLen)
        buf.put("WAVE".toByteArray(Charsets.US_ASCII))
        // fmt subchunk
        buf.put("fmt ".toByteArray(Charsets.US_ASCII))
        buf.putInt(16) // PCM chunk size
        buf.putShort(1.toShort()) // AudioFormat = 1 (PCM)
        buf.putShort(1.toShort()) // NumChannels = 1 (Mono)
        buf.putInt(sampleRate)
        buf.putInt(sampleRate * 2) // ByteRate
        buf.putShort(2.toShort()) // BlockAlign
        buf.putShort(16.toShort()) // BitsPerSample = 16
        // data subchunk
        buf.put("data".toByteArray(Charsets.US_ASCII))
        buf.putInt(pcmBytesLen)
        for (s in samples16k) {
            val clamped = (s.coerceIn(-1.0f, 1.0f) * 32767.0f).toInt().toShort()
            buf.putShort(clamped)
        }
        return buf.array()
    }

    private fun isDashScopeChatEndpoint(endpoint: String, model: String): Boolean {
        val low = endpoint.lowercase()
        return low.contains("/chat/completions") ||
            low.contains("dashscope") ||
            model.lowercase().startsWith("qwen3-asr") ||
            model.lowercase().contains("omni")
    }

    fun transcribeDirect(
        samples16k: FloatArray,
        endpointUrl: String,
        apiKey: String,
        modelName: String,
        enabledLangs: Set<String>,
        timeoutMs: Int = 5200,
        hotwordsHint: String = ""
    ): CloudResult {
        val cleanUrl = endpointUrl.trim()
        val cleanKey = apiKey.trim()
        val cleanModel = modelName.trim()
        if (cleanUrl.isEmpty() || cleanKey.isEmpty() || cleanModel.isEmpty()) {
            return CloudResult(false, "", "未填写完整的云端接口地址、模型名或 API Key")
        }

        val t0 = System.currentTimeMillis()
        return try {
            val wavBytes = encodePcm16MonoWav(samples16k, 16000)
            if (isDashScopeChatEndpoint(cleanUrl, cleanModel)) {
                callDashScopeChatAudio(cleanUrl, cleanKey, cleanModel, wavBytes, enabledLangs, timeoutMs, t0)
            } else {
                callOpenAiMultipartTranscription(cleanUrl, cleanKey, cleanModel, wavBytes, enabledLangs, timeoutMs, t0)
            }
        } catch (e: Throwable) {
            CloudResult(false, "", e.message ?: "网络请求异常", System.currentTimeMillis() - t0)
        }
    }

    private fun callDashScopeChatAudio(
        endpointUrl: String,
        apiKey: String,
        modelName: String,
        wavBytes: ByteArray,
        enabledLangs: Set<String>,
        timeoutMs: Int,
        t0: Long
    ): CloudResult {
        val b64 = Base64.encodeToString(wavBytes, Base64.NO_WRAP)
        val dataUri = "data:audio/wav;base64,$b64"

        val payload = JSONObject().apply {
            put("model", modelName)
            put("stream", false)
            put("messages", JSONArray().apply {
                put(JSONObject().apply {
                    put("role", "user")
                    put("content", JSONArray().apply {
                        put(JSONObject().apply {
                            put("type", "input_audio")
                            put("input_audio", JSONObject().put("data", dataUri))
                        })
                    })
                })
            })
            val asrOpts = JSONObject().put("enable_itn", true)
            if (enabledLangs.size == 1) {
                asrOpts.put("language", enabledLangs.first())
            }
            put("asr_options", asrOpts)
        }

        val bodyBytes = payload.toString().toByteArray(Charsets.UTF_8)
        val conn = (URL(endpointUrl).openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            connectTimeout = timeoutMs
            readTimeout = timeoutMs
            doOutput = true
            setFixedLengthStreamingMode(bodyBytes.size)
            setRequestProperty("Content-Type", "application/json; charset=utf-8")
            setRequestProperty("Authorization", "Bearer $apiKey")
        }
        conn.outputStream.use { it.write(bodyBytes) }

        val code = conn.responseCode
        val stream = if (code in 200..299) conn.inputStream else conn.errorStream
        val respText = stream?.let {
            BufferedReader(InputStreamReader(it, Charsets.UTF_8)).use { r -> r.readText() }
        }.orEmpty()

        if (code !in 200..299) {
            return CloudResult(false, "", "HTTP $code: ${respText.take(120)}", System.currentTimeMillis() - t0)
        }

        val root = JSONObject(respText)
        val text = root.optJSONArray("choices")
            ?.optJSONObject(0)
            ?.optJSONObject("message")
            ?.optString("content", "")
            ?.trim()
            .orEmpty()
        return CloudResult(true, text, elapsedMs = System.currentTimeMillis() - t0)
    }

    private fun callOpenAiMultipartTranscription(
        endpointUrl: String,
        apiKey: String,
        modelName: String,
        wavBytes: ByteArray,
        enabledLangs: Set<String>,
        timeoutMs: Int,
        t0: Long
    ): CloudResult {
        val boundary = "----CrispTypeWavBoundary" + System.currentTimeMillis()
        val crlf = "\r\n"
        val bos = ByteArrayOutputStream(wavBytes.size + 1024)

        fun writePartField(name: String, value: String) {
            bos.write("--$boundary$crlf".toByteArray(Charsets.US_8_OR_UTF8()))
            bos.write("Content-Disposition: form-data; name=\"$name\"$crlf$crlf".toByteArray(Charsets.UTF_8))
            bos.write("$value$crlf".toByteArray(Charsets.UTF_8))
        }

        writePartField("model", modelName)
        writePartField("response_format", "json")
        if (enabledLangs.size == 1) {
            val only = enabledLangs.first()
            if (only in setOf("zh", "en", "ja", "ko", "yue")) {
                writePartField("language", if (only == "yue") "zh" else only)
            }
        }

        // File part
        bos.write("--$boundary$crlf".toByteArray(Charsets.UTF_8))
        bos.write("Content-Disposition: form-data; name=\"file\"; filename=\"speech.wav\"$crlf".toByteArray(Charsets.UTF_8))
        bos.write("Content-Type: audio/wav$crlf$crlf".toByteArray(Charsets.UTF_8))
        bos.write(wavBytes)
        bos.write(crlf.toByteArray(Charsets.UTF_8))
        bos.write("--$boundary--$crlf".toByteArray(Charsets.UTF_8))

        val bodyBytes = bos.toByteArray()
        val conn = (URL(endpointUrl).openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            connectTimeout = timeoutMs
            readTimeout = timeoutMs
            doOutput = true
            setFixedLengthStreamingMode(bodyBytes.size)
            setRequestProperty("Content-Type", "multipart/form-data; boundary=$boundary")
            setRequestProperty("Accept", "application/json")
            setRequestProperty("Authorization", "Bearer $apiKey")
        }
        conn.outputStream.use { it.write(bodyBytes) }

        val code = conn.responseCode
        val stream = if (code in 200..299) conn.inputStream else conn.errorStream
        val respText = stream?.let {
            BufferedReader(InputStreamReader(it, Charsets.UTF_8)).use { r -> r.readText() }
        }.orEmpty()

        if (code !in 200..299) {
            return CloudResult(false, "", "HTTP $code: ${respText.take(120)}", System.currentTimeMillis() - t0)
        }

        val text = runCatching {
            JSONObject(respText).optString("text", "").trim()
        }.getOrDefault(respText.trim())

        return CloudResult(true, text, elapsedMs = System.currentTimeMillis() - t0)
    }

    private fun kotlin.text.Charsets.US_8_OR_UTF8() = Charsets.UTF_8

    /**
     * One-tap connectivity & API Key self-test in Settings using a 0.35-second silent 16kHz WAV.
     */
    fun testConnectivityAsync(
        prefs: ImePrefs,
        onResult: (Boolean, String) -> Unit
    ) {
        Thread({
            val silent = FloatArray(5600) // 0.35s @ 16kHz
            val res = transcribeDirect(
                samples16k = silent,
                endpointUrl = prefs.cloudAsrEndpoint,
                apiKey = prefs.cloudAsrApiKey,
                modelName = prefs.cloudAsrModel,
                enabledLangs = prefs.asrEnabledLangs,
                timeoutMs = 7000
            )
            if (res.ok) {
                onResult(true, "连通成功 (${res.elapsedMs} ms) · 云端大模型接口与 Key 校验通过")
            } else {
                onResult(false, "连接失败：${res.errorMessage}")
            }
        }, "CrispType-CloudAsrPing").start()
    }
}
