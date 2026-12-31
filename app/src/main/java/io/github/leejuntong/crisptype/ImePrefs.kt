// SPDX-License-Identifier: LicenseRef-MITNC-1.1
// Rights-Reserved: TDM reserved under EU 2019/790 Art. 4(3) and global equivalents; see LICENSE.

package io.github.leejuntong.crisptype

import android.app.ActivityManager
import android.content.Context
import android.content.SharedPreferences
import android.os.Build
import android.os.StatFs
import java.io.File

/**
 * Cross-device adaptive configuration & live hardware profiler for CrispType (轻言) v2.5.0.
 */
class ImePrefs(private val context: Context) {
    private val prefs: SharedPreferences =
        context.getSharedPreferences("crisptype_prefs", Context.MODE_PRIVATE)

    companion object {
        val ALL_ASR_LANG_OPTIONS: List<Pair<String, String>> = listOf(
            "zh" to "中文",
            "en" to "英语",
            "yue" to "粤语",
            "ja" to "日语",
            "ko" to "韩语"
        )
        val VALID_ASR_LANG_CODES: Set<String> = ALL_ASR_LANG_OPTIONS.map { it.first }.toSet()
        val DEFAULT_ASR_LANGS: Set<String> = setOf("zh", "en")

        data class AsrModelOption(
            val id: String,
            val shortTitle: String,
            val badge: String,
            val sizeLabel: String,
            val description: String,
            val supports5Langs: Boolean,
            val minRecommendedRamGb: Float
        )

        val ASR_MODEL_OPTIONS: List<AsrModelOption> = listOf(
            AsrModelOption(
                id = "sensevoice_fp32_894m",
                shortTitle = "SenseVoice 全精度多语模型",
                badge = "FP32 · 高速多语",
                sizeLabel = "894 MB",
                description = "支持中、英、粤、日、韩识别与自动标点，响应迅速，适合日常高频语音输入",
                supports5Langs = true,
                minRecommendedRamGb = 7.5f
            ),
            AsrModelOption(
                id = "firered_asr2_740m",
                shortTitle = "FireRedASR2-CTC 双语模型",
                badge = "高速中英",
                sizeLabel = "740 MB",
                description = "针对中文口音与中英混合输入优化，离线推理响应快",
                supports5Langs = false,
                minRecommendedRamGb = 6.5f
            ),
            AsrModelOption(
                id = "firered_asr2_aed_1460m",
                shortTitle = "FireRedASR2-AED 1.1B 模型",
                badge = "高精度中文 · 含标点",
                sizeLabel = "1.46 GB",
                description = "高精度中文与方言离线识别模型，内置离线标点恢复",
                supports5Langs = false,
                minRecommendedRamGb = 10.5f
            ),
            AsrModelOption(
                id = "qwen3_asr_937m",
                shortTitle = "Qwen3-ASR 0.6B 多语模型",
                badge = "均衡大模型",
                sizeLabel = "937 MB",
                description = "支持多语种识别、上下文语义理解与自动标点",
                supports5Langs = true,
                minRecommendedRamGb = 7.5f
            ),
            AsrModelOption(
                id = "qwen3_asr_1_7b",
                shortTitle = "Qwen3-ASR 1.7B 多语模型",
                badge = "大参数旗舰",
                sizeLabel = "2.24 GB",
                description = "支持多语种与方言识别，长句上下文语义纠错能力强，推理耗时相对更高",
                supports5Langs = true,
                minRecommendedRamGb = 11.2f
            ),
            AsrModelOption(
                id = "sensevoice_229m",
                shortTitle = "SenseVoice 轻量多语模型",
                badge = "均衡省存",
                sizeLabel = "229 MB",
                description = "体积小巧、响应迅速，支持 5 种语言与自动标点，适合主流中端机型",
                supports5Langs = true,
                minRecommendedRamGb = 5.0f
            ),
            AsrModelOption(
                id = "paraformer_79m",
                shortTitle = "Paraformer 超轻量模型",
                badge = "低占省电",
                sizeLabel = "79 MB",
                description = "超小体积中英离线模型，内存占用低、运行轻快",
                supports5Langs = false,
                minRecommendedRamGb = 3.0f
            )
        )

        data class CloudAsrPreset(
            val id: String,
            val title: String,
            val endpoint: String,
            val defaultModel: String,
            val protocol: String,
            val guideHint: String
        )

        val CLOUD_ASR_PRESETS: List<CloudAsrPreset> = listOf(
            CloudAsrPreset(
                id = "aliyun_bailian",
                title = "阿里云百炼",
                endpoint = "https://dashscope.aliyuncs.com/compatible-mode/v1/chat/completions",
                defaultModel = "qwen3-asr-flash",
                protocol = "dashscope_chat_audio",
                guideHint = "填写阿里云百炼 API Key (sk-...)，调用 qwen3-asr-flash 模型"
            ),
            CloudAsrPreset(
                id = "siliconflow",
                title = "硅基流动",
                endpoint = "https://api.siliconflow.cn/v1/audio/transcriptions",
                defaultModel = "FunAudioLLM/SenseVoiceSmall",
                protocol = "openai_multipart",
                guideHint = "填写硅基流动 API Key (sk-...)，支持 SenseVoiceSmall 等模型"
            ),
            CloudAsrPreset(
                id = "groq",
                title = "Groq",
                endpoint = "https://api.groq.com/openai/v1/audio/transcriptions",
                defaultModel = "whisper-large-v3-turbo",
                protocol = "openai_multipart",
                guideHint = "填写 Groq API Key (gsk_...)，调用 Whisper Large v3 Turbo"
            ),
            CloudAsrPreset(
                id = "openai_custom",
                title = "OpenAI / 自定义",
                endpoint = "https://api.openai.com/v1/audio/transcriptions",
                defaultModel = "gpt-4o-mini-transcribe",
                protocol = "openai_multipart",
                guideHint = "支持 OpenAI 官方接口或兼容 /v1/audio/transcriptions 的自定义服务"
            )
        )

        enum class CpuComputeClass {
            TOP_FLAGSHIP,   // Snapdragon 8 Gen 3 / 8 Elite / Dimensity 9300 / 9400 (ARMv9 + i8mm + asimddp)
            SUB_FLAGSHIP,   // Snapdragon 870 / 8+ Gen 1 / 8 Gen 2 / 7+ Gen 2/3 / 8s Gen 3 / Dimensity 8200–9200
            MID_DOTPROD,    // Snapdragon 695 / 6 Gen 1 / 778G / 7s Gen 2 / Dimensity 7050 / 8100 (has asimddp)
            ENTRY_LEGACY    // Snapdragon 680 (SM6225) / 662 / 665 / Kirin 710 / Helio G85 (Cortex-A73/A53, NO dotprod!)
        }

        data class DeviceHardwareProfile(
            val deviceDisplayName: String,
            val socDisplayName: String,
            val totalRamGb: Float,
            val freeStorageGb: Float,
            val cpuCores: Int,
            val cpuComputeClass: CpuComputeClass,
            val tierBadge: String,
            val primaryRecommendId: String,
            val secondaryRecommendId: String,
            val adviceSummary: String
        )

        private fun readSystemProperty(key: String): String =
            try {
                val cls = Class.forName("android.os.SystemProperties")
                val m = cls.getMethod("get", String::class.java, String::class.java)
                (m.invoke(null, key, "") as? String)?.trim().orEmpty()
            } catch (_: Throwable) {
                ""
            }

        private fun inspectCpuInfoFlags(): Pair<Boolean, Boolean> {
            return try {
                val txt = File("/proc/cpuinfo").takeIf { it.exists() }?.readText()?.lowercase().orEmpty()
                val hasDotProd = txt.contains("asimddp") || txt.contains("dotprod")
                val hasI8mm = txt.contains("i8mm")
                if (!txt.contains("features") && !txt.contains("cpu part")) true to false
                else hasDotProd to hasI8mm
            } catch (_: Throwable) {
                true to false
            }
        }

        fun classifySocCompute(rawSoc: String, hasDotProd: Boolean, hasI8mm: Boolean, cores: Int): CpuComputeClass {
            val u = rawSoc.uppercase().trim()
            if (!hasDotProd ||
                u.contains("SM6225") || u.contains("SDM680") || u.contains("BENGAL") ||
                u.contains("SM6115") || u.contains("SM6125") || u.contains("SDM66") || u.contains("SDM450") ||
                u.contains("KIRIN710") || u.contains("KIRIN 710") || u.contains("HI6260") || u.contains("HI6250") ||
                u.contains("MT676") || u.contains("MT673") ||
                u.contains("EXYNOS850") || u.contains("S5E3830") ||
                u.contains("UMS9230") || u.contains("T606") || u.contains("T610") || u.contains("T612") || u.contains("T616") || u.contains("SC9863")
            ) {
                return CpuComputeClass.ENTRY_LEGACY
            }
            if (u.contains("SM8750") || u.contains("SM8650") ||
                u.contains("MT6991") || u.contains("MT6989") ||
                u.contains("S5E9945") || u.contains("EXYNOS2400") || u.contains("S5E9955") ||
                u.contains("TENSOR G4") || u.contains("ZUMA PRO")
            ) {
                return CpuComputeClass.TOP_FLAGSHIP
            }
            if (u.contains("SM8635") || u.contains("SM8550") || u.contains("SM8475") || u.contains("SM8450") ||
                u.contains("SM8350") || u.contains("SM8250") || u.contains("SM7675") || u.contains("SM7475") ||
                u.contains("MT6985") || u.contains("MT6983") || u.contains("MT6897") || u.contains("MT6896") || u.contains("MT6895") ||
                u.contains("TENSOR") || u.contains("GS101") || u.contains("GS201") || u.contains("ZUMA") ||
                u.contains("S5E9925") || u.contains("EXYNOS2200") || u.contains("EXYNOS2100") ||
                u.contains("KIRIN90") || u.contains("KIRIN 90") || u.contains("KIRIN990") || u.contains("HI36A0") || u.contains("HI3690") ||
                hasI8mm
            ) {
                return CpuComputeClass.SUB_FLAGSHIP
            }
            if (u.contains("SM6375") || u.contains("SM6450") || u.contains("SM4") ||
                u.contains("SM7325") || u.contains("SM7435") || u.contains("SM7550") ||
                u.contains("MT683") || u.contains("MT685") || u.contains("MT687") || u.contains("MT688") || u.contains("MT6789") ||
                u.contains("S5E88") || u.contains("EXYNOS1") ||
                u.contains("KIRIN8") || u.contains("KIRIN 8") ||
                u.contains("T76") || u.contains("T77") || u.contains("T820") || u.contains("UMS9620") ||
                cores < 8
            ) {
                return CpuComputeClass.MID_DOTPROD
            }
            return CpuComputeClass.SUB_FLAGSHIP
        }

        fun formatSocFriendlyName(rawSoc: String, hasDotProd: Boolean): String {
            val u = rawSoc.uppercase().trim()
            if (u.isEmpty() || u == "UNKNOWN") {
                val archNote = if (hasDotProd) "ARMv8.2+" else "ARMv8.0 基础架构"
                return "${Runtime.getRuntime().availableProcessors()} 核处理器 ($archNote)"
            }
            return when {
                u.contains("SM8750") -> "骁龙 8 Elite ($u)"
                u.contains("SM8650") -> "骁龙 8 Gen 3 ($u)"
                u.contains("SM8635") -> "骁龙 8s Gen 3 ($u)"
                u.contains("SM8550") -> "骁龙 8 Gen 2 ($u)"
                u.contains("SM8475") -> "骁龙 8+ Gen 1 ($u)"
                u.contains("SM8450") -> "骁龙 8 Gen 1 ($u)"
                u.contains("SM8350") -> "骁龙 888 ($u)"
                u.contains("SM8250") -> "骁龙 870/865 ($u)"
                u.contains("SM7675") -> "骁龙 7+ Gen 3 ($u)"
                u.contains("SM7550") -> "骁龙 7 Gen 3 ($u)"
                u.contains("SM7475") -> "骁龙 7+ Gen 2 ($u)"
                u.contains("SM7325") -> "骁龙 778G ($u)"
                u.contains("SM6450") -> "骁龙 6 Gen 1 ($u)"
                u.contains("SM6375") -> "骁龙 695 ($u)"
                u.contains("SM6225") || u.contains("SDM680") || u.contains("BENGAL") -> "骁龙 680 ($u)"
                u.contains("SM6115") -> "骁龙 662 ($u)"
                u.contains("MT6991") -> "天玑 9400 ($u)"
                u.contains("MT6989") -> "天玑 9300 ($u)"
                u.contains("MT6985") -> "天玑 9200 ($u)"
                u.contains("MT6983") -> "天玑 9000 ($u)"
                u.contains("MT6897") -> "天玑 8300 ($u)"
                u.contains("MT6896") -> "天玑 8200 ($u)"
                u.contains("MT6895") -> "天玑 8100 ($u)"
                u.contains("MT6789") -> "Helio G99 ($u)"
                u.contains("S5E9945") || u.contains("EXYNOS2400") -> "三星 Exynos 2400 ($u)"
                u.contains("S5E9925") || u.contains("EXYNOS2200") -> "三星 Exynos 2200 ($u)"
                u.contains("S5E8845") -> "三星 Exynos 1480 ($u)"
                u.contains("S5E8835") -> "三星 Exynos 1380 ($u)"
                u.contains("TENSOR") || u.contains("ZUMA") || u.contains("GS201") || u.contains("GS101") -> "Google Tensor ($rawSoc)"
                u.contains("KIRIN") || u.contains("HI36") || u.contains("HI62") -> "海思麒麟 ($rawSoc)"
                u.contains("T820") || u.contains("T76") || u.contains("T61") || u.contains("T60") || u.contains("UMS") -> "紫光展锐 ($rawSoc)"
                else -> rawSoc
            }
        }

        fun buildProfileForSpecs(
            devName: String,
            socName: String,
            ram: Float,
            freeGb: Float,
            cores: Int,
            cpuClass: CpuComputeClass
        ): DeviceHardwareProfile = when {
            cpuClass == CpuComputeClass.ENTRY_LEGACY -> {
                if (ram >= 5.3f && freeGb >= 1.0f) {
                    DeviceHardwareProfile(
                        deviceDisplayName = devName,
                        socDisplayName = socName,
                        totalRamGb = ram,
                        freeStorageGb = freeGb,
                        cpuCores = cores,
                        cpuComputeClass = cpuClass,
                        tierBadge = "轻量流畅档",
                        primaryRecommendId = "sensevoice_229m",
                        secondaryRecommendId = "paraformer_79m",
                        adviceSummary = "推荐使用 SenseVoice 轻量多语模型 (229MB) 或 Paraformer 超轻量模型 (79MB)，兼顾识别速度与低内存占用。"
                    )
                } else {
                    DeviceHardwareProfile(
                        deviceDisplayName = devName,
                        socDisplayName = socName,
                        totalRamGb = ram,
                        freeStorageGb = freeGb,
                        cpuCores = cores,
                        cpuComputeClass = cpuClass,
                        tierBadge = "省存流畅档",
                        primaryRecommendId = "paraformer_79m",
                        secondaryRecommendId = "sensevoice_229m",
                        adviceSummary = "推荐使用 Paraformer 超轻量模型 (79MB)，低内存占用、运行轻快。"
                    )
                }
            }
            cpuClass == CpuComputeClass.TOP_FLAGSHIP && ram >= 10.8f && freeGb >= 5.0f -> DeviceHardwareProfile(
                deviceDisplayName = devName,
                socDisplayName = socName,
                totalRamGb = ram,
                freeStorageGb = freeGb,
                cpuCores = cores,
                cpuComputeClass = cpuClass,
                tierBadge = "旗舰性能档",
                primaryRecommendId = "firered_asr2_aed_1460m",
                secondaryRecommendId = "sensevoice_fp32_894m",
                adviceSummary = "日常快速输入推荐 SenseVoice 全精度模型 (894MB)；长句高精度识别可选用 FireRedASR2-AED (1.46GB) 或 Qwen3-ASR。"
            )
            (cpuClass == CpuComputeClass.TOP_FLAGSHIP || cpuClass == CpuComputeClass.SUB_FLAGSHIP) && ram >= 7.3f && freeGb >= 2.8f -> DeviceHardwareProfile(
                deviceDisplayName = devName,
                socDisplayName = socName,
                totalRamGb = ram,
                freeStorageGb = freeGb,
                cpuCores = cores,
                cpuComputeClass = cpuClass,
                tierBadge = "高性能档",
                primaryRecommendId = "sensevoice_fp32_894m",
                secondaryRecommendId = "qwen3_asr_937m",
                adviceSummary = "推荐使用 SenseVoice 全精度模型 (894MB)、FireRedASR2-CTC (740MB) 或 Qwen3-ASR 0.6B (937MB)。"
            )
            cpuClass == CpuComputeClass.MID_DOTPROD && ram >= 5.3f && freeGb >= 1.2f -> DeviceHardwareProfile(
                deviceDisplayName = devName,
                socDisplayName = socName,
                totalRamGb = ram,
                freeStorageGb = freeGb,
                cpuCores = cores,
                cpuComputeClass = cpuClass,
                tierBadge = "主流均衡档",
                primaryRecommendId = "sensevoice_229m",
                secondaryRecommendId = "firered_asr2_740m",
                adviceSummary = "推荐使用 SenseVoice 轻量多语模型 (229MB)，大运存机型也可选用 FireRedASR2-CTC (740MB)。"
            )
            else -> DeviceHardwareProfile(
                deviceDisplayName = devName,
                socDisplayName = socName,
                totalRamGb = ram,
                freeStorageGb = freeGb,
                cpuCores = cores,
                cpuComputeClass = cpuClass,
                tierBadge = if (freeGb < 1.5f) "存储空间较少" else "轻量省存档",
                primaryRecommendId = "paraformer_79m",
                secondaryRecommendId = "sensevoice_229m",
                adviceSummary = "推荐使用 Paraformer 超轻量模型 (79MB)，节省存储与内存空间。"
            )
        }
    }

    val totalDeviceRamGb: Float by lazy {
        try {
            val am = context.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager
            val info = ActivityManager.MemoryInfo()
            am?.getMemoryInfo(info)
            if (info.totalMem > 0) info.totalMem / (1024f * 1024f * 1024f) else 8.0f
        } catch (_: Throwable) {
            8.0f
        }
    }

    fun queryFreeStorageGb(): Float =
        try {
            val stat = StatFs(context.filesDir.absolutePath)
            stat.availableBytes / (1024f * 1024f * 1024f)
        } catch (_: Throwable) {
            16.0f
        }

    fun detectHardwareProfile(): DeviceHardwareProfile {
        val marketName = readSystemProperty("ro.product.marketname")
            .ifEmpty { readSystemProperty("ro.vendor.oplus.market.name") }
            .ifEmpty { readSystemProperty("ro.oppo.market.name") }
            .ifEmpty { readSystemProperty("ro.vivo.market.name") }
            .ifEmpty { readSystemProperty("ro.config.marketing_name") }
            .ifEmpty { readSystemProperty("ro.product.vendor.marketname") }
        val rawModel = "${Build.MANUFACTURER} ${Build.MODEL}".trim()
        val devName = if (marketName.isNotEmpty() && !marketName.equals(Build.MODEL, ignoreCase = true)) {
            "$marketName (${Build.MODEL})"
        } else {
            rawModel
        }

        val rawSoc = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            runCatching { Build.SOC_MODEL }.getOrDefault("")
        } else {
            readSystemProperty("ro.board.platform")
        }
        val (hasDotProd, hasI8mm) = inspectCpuInfoFlags()
        val cores = Runtime.getRuntime().availableProcessors()
        val cpuClass = classifySocCompute(rawSoc, hasDotProd, hasI8mm, cores)
        val socName = formatSocFriendlyName(rawSoc, hasDotProd)
        val ram = totalDeviceRamGb
        val freeGb = queryFreeStorageGb()

        return buildProfileForSpecs(devName, socName, ram, freeGb, cores, cpuClass)
    }

    var englishWordMode: Boolean
        get() = prefs.getBoolean("english_word_mode", false)
        set(v) = prefs.edit().putBoolean("english_word_mode", v).apply()

    /** 0 = 紧凑 (0.92x), 1 = 舒适大字 (默认, 1.00x), 2 = 特大字号 (1.13x) */
    var fontSizeTier: Int
        get() = prefs.getInt("font_size_tier", 1).coerceIn(0, 2)
        set(v) = prefs.edit().putInt("font_size_tier", v.coerceIn(0, 2)).apply()

    fun resolveFontScale(): Float = when (fontSizeTier) {
        0 -> 0.92f
        2 -> 1.13f
        else -> 1.00f
    }

    /** 0 = 紧凑 90%, 1 = 偏低 95%, 2 = 标准 100% (默认), 3 = 舒展 107%, 4 = 加高 115% */
    var keyboardHeightTier: Int
        get() = prefs.getInt("keyboard_height_tier_v2", 2).coerceIn(0, 4)
        set(v) = prefs.edit().putInt("keyboard_height_tier_v2", v.coerceIn(0, 4)).apply()

    var showNumberRow: Boolean
        get() = prefs.getBoolean("show_number_row_v2", false)
        set(v) = prefs.edit().putBoolean("show_number_row_v2", v).apply()

    fun resolveKeyboardHeightDp(): Float {
        val base = when (fontSizeTier) {
            0 -> 228f
            2 -> 258f
            else -> 244f
        }
        val numRowExtra = if (showNumberRow) 32f else 0f
        return (base + numRowExtra) * KeyboardMetricsController.resolveHeightScale(keyboardHeightTier)
    }

    fun resolveTopBarHeightDp(): Float = when (fontSizeTier) {
        0 -> 44f
        2 -> 52f
        else -> 48f
    }

    var bottomChinTier: Int
        get() = prefs.getInt("bottom_chin_tier_v2", 0).coerceIn(0, 2)
        set(v) = prefs.edit().putInt("bottom_chin_tier_v2", v.coerceIn(0, 2)).apply()

    fun resolveBottomChinDp(): Float = when {
        !hyperOsBottomInsetFix -> 0f
        bottomChinTier == 1 -> 14f
        bottomChinTier == 2 -> 26f
        else -> 0f
    }

    var autoSpaceCnEn: Boolean
        get() = prefs.getBoolean("auto_space_cn_en_v2", false)
        set(v) = prefs.edit().putBoolean("auto_space_cn_en_v2", v).apply()

    var doubleSpacePeriod: Boolean
        get() = prefs.getBoolean("double_space_period", true)
        set(v) = prefs.edit().putBoolean("double_space_period", v).apply()

    var smartHalfWidthPeriod: Boolean
        get() = prefs.getBoolean("smart_half_width_period", true)
        set(v) = prefs.edit().putBoolean("smart_half_width_period", v).apply()

    var fuzzyPinyin: Boolean
        get() = prefs.getBoolean("fuzzy_pinyin", true)
        set(v) = prefs.edit().putBoolean("fuzzy_pinyin", v).apply()

    var typoCorrection: Boolean
        get() = prefs.getBoolean("typo_correction", true)
        set(v) = prefs.edit().putBoolean("typo_correction", v).apply()

    var userLearning: Boolean
        get() = prefs.getBoolean("user_learning", true)
        set(v) = prefs.edit().putBoolean("user_learning", v).apply()

    var autoSyncHotwords: Boolean
        get() = prefs.getBoolean("auto_sync_hotwords", true)
        set(v) = prefs.edit().putBoolean("auto_sync_hotwords", v).apply()

    var nextWordPrediction: Boolean
        get() = prefs.getBoolean("next_word_prediction", true)
        set(v) = prefs.edit().putBoolean("next_word_prediction", v).apply()

    /**
     * v2.5.0 On-Device Surrounding Editor Context Prediction (`beforeCursor` + `afterCursor`):
     * Reads up to 120 chars before and 36 chars after cursor purely on-device (skipped in password/incognito)
     * to power bidirectional collocation glue, in-context recurrence cache, and 6-domain homophone disambiguation.
     */
    var contextualEditorPrediction: Boolean
        get() = prefs.getBoolean("contextual_editor_prediction_v25", true)
        set(v) = prefs.edit().putBoolean("contextual_editor_prediction_v25", v).apply()

    /**
     * v2.5.0 Smart Chinese Voice Trailing-Period Removal:
     * Strips unnatural trailing declarative period ('。' / single '.' after CJK) on finalized voice input,
     * while preserving internal clause punctuation and trailing '?' / '!'.
     */
    var voiceSmartStripTrailingPeriod: Boolean
        get() = prefs.getBoolean("voice_smart_strip_trailing_period_v25", true)
        set(v) = prefs.edit().putBoolean("voice_smart_strip_trailing_period_v25", v).apply()

    /**
     * Optional non-blocking async local SLM candidate reranking when a local OpenAI-compatible SLM server is active.
     */
    var slmContextRerankEnabled: Boolean
        get() = prefs.getBoolean("slm_context_rerank_v25", false)
        set(v) = prefs.edit().putBoolean("slm_context_rerank_v25", v).apply()

    var traditionalChinese: Boolean
        get() = prefs.getBoolean("traditional_chinese", false)
        set(v) = prefs.edit().putBoolean("traditional_chinese", v).apply()

    var hapticFeedback: Boolean
        get() = prefs.getBoolean("haptic_feedback", true)
        set(v) {
            val ed = prefs.edit().putBoolean("haptic_feedback", v)
            if (!v) ed.putInt("haptic_tier_v2", 0)
            else if (prefs.getInt("haptic_tier_v2", 2) == 0) ed.putInt("haptic_tier_v2", 2)
            ed.apply()
        }

    /** 0 = 关闭, 1 = 轻柔, 2 = 清脆标准 (默认), 3 = 强劲 */
    var hapticTier: Int
        get() {
            if (!prefs.contains("haptic_tier_v2")) {
                return if (prefs.getBoolean("haptic_feedback", true)) 2 else 0
            }
            return prefs.getInt("haptic_tier_v2", 2).coerceIn(0, 3)
        }
        set(v) {
            val clamped = v.coerceIn(0, 3)
            prefs.edit()
                .putInt("haptic_tier_v2", clamped)
                .putBoolean("haptic_feedback", clamped > 0)
                .apply()
        }

    var hapticStrengthMs: Int
        get() = prefs.getInt("haptic_ms", 8)
        set(v) = prefs.edit().putInt("haptic_ms", v.coerceIn(3, 30)).apply()

    var shuangpinSchemaId: String
        get() = prefs.getString("shuangpin_schema_v2", "quanpin") ?: "quanpin"
        set(v) = prefs.edit().putString("shuangpin_schema_v2", v.trim()).apply()

    var showShuangpinExpandedPreedit: Boolean
        get() = prefs.getBoolean("shuangpin_expand_preedit_v2", true)
        set(v) = prefs.edit().putBoolean("shuangpin_expand_preedit_v2", v).apply()

    var mixedCnEnSingleBuffer: Boolean
        get() = prefs.getBoolean("mixed_cn_en_single_buffer_v2", true)
        set(v) = prefs.edit().putBoolean("mixed_cn_en_single_buffer_v2", v).apply()

    var dynamicMacrosEnabled: Boolean
        get() = prefs.getBoolean("dynamic_macros_v2", true)
        set(v) = prefs.edit().putBoolean("dynamic_macros_v2", v).apply()

    var smartAlternatingQuotes: Boolean
        get() = prefs.getBoolean("smart_alternating_quotes_v2", true)
        set(v) = prefs.edit().putBoolean("smart_alternating_quotes_v2", v).apply()

    var autoIncognitoAndAppLang: Boolean
        get() = prefs.getBoolean("auto_incognito_app_lang_v2", true)
        set(v) = prefs.edit().putBoolean("auto_incognito_app_lang_v2", v).apply()

    var inlineAutofillEnabled: Boolean
        get() = prefs.getBoolean("inline_autofill_v2", true)
        set(v) = prefs.edit().putBoolean("inline_autofill_v2", v).apply()

    var hyperOsBottomInsetFix: Boolean
        get() = prefs.getBoolean("hyperos_bottom_inset_fix", true)
        set(v) = prefs.edit().putBoolean("hyperos_bottom_inset_fix", v).apply()

    var foldableCenteredMode: Boolean
        get() = prefs.getBoolean("foldable_centered_mode", true)
        set(v) = prefs.edit().putBoolean("foldable_centered_mode", v).apply()

    /** 0 = Full width, 1 = Left one-handed, 2 = Right one-handed */
    var oneHandedMode: Int
        get() = prefs.getInt("one_handed_mode", 0)
        set(v) = prefs.edit().putInt("one_handed_mode", v.coerceIn(0, 2)).apply()

    var asrModelTier: String
        get() {
            val hw = detectHardwareProfile()
            if (!prefs.getBoolean("migrated_v162_soc_aware", false)) {
                val curSaved = prefs.getString("asr_model_tier", null)
                val isHighSoc = hw.cpuComputeClass == CpuComputeClass.TOP_FLAGSHIP ||
                    hw.cpuComputeClass == CpuComputeClass.SUB_FLAGSHIP
                if (isHighSoc && totalDeviceRamGb >= 7.5f && (curSaved == null || curSaved == "sensevoice_229m")) {
                    prefs.edit()
                        .putString("asr_model_tier", hw.primaryRecommendId)
                        .putBoolean("migrated_v162_soc_aware", true)
                        .apply()
                    return hw.primaryRecommendId
                } else {
                    prefs.edit().putBoolean("migrated_v162_soc_aware", true).apply()
                }
            }
            val saved = prefs.getString("asr_model_tier", null)
            if (saved != null && ASR_MODEL_OPTIONS.any { it.id == saved }) return saved
            return hw.primaryRecommendId
        }
        set(v) = prefs.edit()
            .putString("asr_model_tier", v)
            .putBoolean("migrated_v162_soc_aware", true)
            .apply()

    var cloudAsrEnabled: Boolean
        get() = prefs.getBoolean("cloud_asr_enabled", false)
        set(v) = prefs.edit().putBoolean("cloud_asr_enabled", v).apply()

    var cloudAsrProvider: String
        get() = prefs.getString("cloud_asr_provider", "aliyun_bailian") ?: "aliyun_bailian"
        set(v) = prefs.edit().putString("cloud_asr_provider", v).apply()

    var cloudAsrEndpoint: String
        get() = prefs.getString(
            "cloud_asr_endpoint",
            CLOUD_ASR_PRESETS.first().endpoint
        ) ?: CLOUD_ASR_PRESETS.first().endpoint
        set(v) = prefs.edit().putString("cloud_asr_endpoint", v.trim()).apply()

    var cloudAsrModel: String
        get() = prefs.getString(
            "cloud_asr_model",
            CLOUD_ASR_PRESETS.first().defaultModel
        ) ?: CLOUD_ASR_PRESETS.first().defaultModel
        set(v) = prefs.edit().putString("cloud_asr_model", v.trim()).apply()

    var cloudAsrApiKey: String
        get() = prefs.getString("cloud_asr_api_key", "") ?: ""
        set(v) = prefs.edit().putString("cloud_asr_api_key", v.trim()).apply()

    var asrEnabledLangs: Set<String>
        get() {
            val raw = prefs.getString("asr_enabled_langs_csv", "zh,en") ?: "zh,en"
            val parsed = raw.split(',')
                .map { it.trim().lowercase() }
                .filter { it in VALID_ASR_LANG_CODES }
                .toSet()
            return if (parsed.isNotEmpty()) parsed else DEFAULT_ASR_LANGS
        }
        set(v) {
            val clean = ALL_ASR_LANG_OPTIONS.map { it.first }.filter { it in v }
            if (clean.isNotEmpty()) {
                prefs.edit().putString("asr_enabled_langs_csv", clean.joinToString(",")).apply()
            }
        }

    fun toggleAsrLang(langCode: String): Boolean {
        if (langCode !in VALID_ASR_LANG_CODES) return false
        val cur = asrEnabledLangs.toMutableSet()
        return if (langCode in cur) {
            if (cur.size <= 1) {
                false
            } else {
                cur.remove(langCode)
                asrEnabledLangs = cur
                true
            }
        } else {
            cur.add(langCode)
            asrEnabledLangs = cur
            true
        }
    }

    fun formatEnabledAsrLangsLabel(): String {
        val cur = asrEnabledLangs
        return ALL_ASR_LANG_OPTIONS
            .filter { it.first in cur }
            .joinToString(" · ") { it.second }
    }

    var idleUnloadMinutes: Int
        get() = prefs.getInt("idle_unload_minutes_v2", 15)
        set(v) = prefs.edit().putInt("idle_unload_minutes_v2", v.coerceIn(0, 60)).apply()

    var cpuThreadMode: Int
        get() = prefs.getInt("cpu_thread_mode", 0)
        set(v) = prefs.edit().putInt("cpu_thread_mode", v).apply()

    fun resolveOptimalThreads(): Int {
        if (cpuThreadMode in 1..8) return cpuThreadMode
        val cores = Runtime.getRuntime().availableProcessors()
        val cpuClass = runCatching { detectHardwareProfile().cpuComputeClass }.getOrDefault(CpuComputeClass.SUB_FLAGSHIP)
        return when {
            cpuClass == CpuComputeClass.TOP_FLAGSHIP && cores >= 8 && totalDeviceRamGb >= 7.5f -> 6
            cpuClass == CpuComputeClass.SUB_FLAGSHIP && cores >= 8 && totalDeviceRamGb >= 7.2f -> 5
            cpuClass == CpuComputeClass.MID_DOTPROD && cores >= 6 && totalDeviceRamGb >= 5.2f -> 4
            cores >= 8 -> 3
            cores >= 6 -> 3
            else -> 2
        }
    }

    var streamingVoiceEnabled: Boolean
        get() = prefs.getBoolean("streaming_voice_enabled", true)
        set(v) = prefs.edit().putBoolean("streaming_voice_enabled", v).apply()

    var pauseMergeMaxGapSec: Float
        get() = prefs.getFloat("pause_merge_gap_sec", 1.90f)
        set(v) = prefs.edit().putFloat("pause_merge_gap_sec", v.coerceIn(0.4f, 3.5f)).apply()

    var disfluencyCleanEnabled: Boolean
        get() = prefs.getBoolean("disfluency_clean_enabled", true)
        set(v) = prefs.edit().putBoolean("disfluency_clean_enabled", v).apply()

    var tier3SlmEnabled: Boolean
        get() = prefs.getBoolean("tier3_slm_enabled", false)
        set(v) = prefs.edit().putBoolean("tier3_slm_enabled", v).apply()

    var tier3SmartSkipShort: Boolean
        get() = prefs.getBoolean("tier3_smart_skip_short", true)
        set(v) = prefs.edit().putBoolean("tier3_smart_skip_short", v).apply()

    var tier3EndpointUrl: String
        get() = prefs.getString("tier3_endpoint_url", ContextualLexiconIntelligence.defaultLoopbackChatEndpoint()) ?: ""
        set(v) = prefs.edit().putString("tier3_endpoint_url", v.trim()).apply()

    var tier3ApiKey: String
        get() = prefs.getString("tier3_api_key", "") ?: ""
        set(v) = prefs.edit().putString("tier3_api_key", v.trim()).apply()

    var tier3ModelName: String
        get() = prefs.getString("tier3_model_name", "minicpm5-1b") ?: "minicpm5-1b"
        set(v) = prefs.edit().putString("tier3_model_name", v.trim()).apply()
}
