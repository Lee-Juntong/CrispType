// SPDX-License-Identifier: LicenseRef-MITNC-1.1
// Rights-Reserved: TDM reserved under EU 2019/790 Art. 4(3) and global equivalents; see LICENSE.

package io.github.leejuntong.crisptype

import android.app.ActivityManager
import android.content.Context
import android.content.SharedPreferences

/**
 * Cross-device adaptive configuration for Xiaomi 14 Pro & general Android 8.0–16 phones/foldables.
 */
class ImePrefs(private val context: Context) {
    private val prefs: SharedPreferences =
        context.getSharedPreferences("crisptype_prefs", Context.MODE_PRIVATE)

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

    var autoSpaceCnEn: Boolean
        get() = prefs.getBoolean("auto_space_cn_en", true)
        set(v) = prefs.edit().putBoolean("auto_space_cn_en", v).apply()

    var fuzzyPinyin: Boolean
        get() = prefs.getBoolean("fuzzy_pinyin", true)
        set(v) = prefs.edit().putBoolean("fuzzy_pinyin", v).apply()

    var userLearning: Boolean
        get() = prefs.getBoolean("user_learning", true)
        set(v) = prefs.edit().putBoolean("user_learning", v).apply()

    var hapticFeedback: Boolean
        get() = prefs.getBoolean("haptic_feedback", true)
        set(v) = prefs.edit().putBoolean("haptic_feedback", v).apply()

    var hapticStrengthMs: Int
        get() = prefs.getInt("haptic_ms", 8)
        set(v) = prefs.edit().putInt("haptic_ms", v.coerceIn(3, 30)).apply()

    var hyperOsBottomInsetFix: Boolean
        get() = prefs.getBoolean("hyperos_bottom_inset_fix", true)
        set(v) = prefs.edit().putBoolean("hyperos_bottom_inset_fix", v).apply()

    var foldableCenteredMode: Boolean
        get() = prefs.getBoolean("foldable_centered_mode", true)
        set(v) = prefs.edit().putBoolean("foldable_centered_mode", v).apply()

    var oneHandedMode: Int
        get() = prefs.getInt("one_handed_mode", 0)
        set(v) = prefs.edit().putInt("one_handed_mode", v % 3).apply()

    var useT9Layout: Boolean
        get() = prefs.getBoolean("use_t9_layout", false)
        set(v) = prefs.edit().putBoolean("use_t9_layout", v).apply()

    var asrModelTier: String
        get() {
            val defaultTier = if (totalDeviceRamGb >= 6.8f) "sensevoice_229m" else "paraformer_79m"
            return prefs.getString("asr_model_tier", defaultTier) ?: defaultTier
        }
        set(v) = prefs.edit().putString("asr_model_tier", v).apply()

    var idleUnloadMinutes: Int
        get() = prefs.getInt("idle_unload_minutes", 3)
        set(v) = prefs.edit().putInt("idle_unload_minutes", v.coerceIn(0, 30)).apply()

    var cpuThreadMode: Int
        get() = prefs.getInt("cpu_thread_mode", 0)
        set(v) = prefs.edit().putInt("cpu_thread_mode", v).apply()

    fun resolveOptimalThreads(): Int {
        if (cpuThreadMode in 1..8) return cpuThreadMode
        val cores = Runtime.getRuntime().availableProcessors()
        return when {
            cores >= 8 && totalDeviceRamGb >= 7.2f -> 4
            cores >= 6 && totalDeviceRamGb >= 5.2f -> 3
            else -> 2
        }
    }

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
        get() = prefs.getString("tier3_endpoint_url", "http://127.0.0.1:8080/v1/chat/completions") ?: ""
        set(v) = prefs.edit().putString("tier3_endpoint_url", v.trim()).apply()

    var tier3ApiKey: String
        get() = prefs.getString("tier3_api_key", "") ?: ""
        set(v) = prefs.edit().putString("tier3_api_key", v.trim()).apply()

    var tier3ModelName: String
        get() = prefs.getString("tier3_model_name", "qwen3.5-0.8b") ?: "qwen3.5-0.8b"
        set(v) = prefs.edit().putString("tier3_model_name", v.trim()).apply()
}
