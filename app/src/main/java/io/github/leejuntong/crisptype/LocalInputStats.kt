// SPDX-License-Identifier: LicenseRef-MITNC-1.1
// Rights-Reserved: TDM reserved under EU 2019/790 Art. 4(3) and global equivalents; see LICENSE.

package io.github.leejuntong.crisptype

import android.content.Context
import android.net.Uri
import android.os.SystemClock
import kotlin.math.roundToInt

/**
 * 100% On-Device Local Input Usage & Data-Destination Provenance Tracker.
 * Stored exclusively in private app sandbox SharedPreferences; zero bytes ever leave the device.
 */
object LocalInputStats {

    private const val PREF_NAME = "crisptype_local_stats_v1"

    private const val K_VOICE_UNITS = "voice_units"
    private const val K_VOICE_DURATION_MS = "voice_duration_ms"
    private const val K_VOICE_SESSIONS = "voice_sessions"

    private const val K_TYPING_UNITS = "typing_units"
    private const val K_TYPING_ACTIVE_MS = "typing_active_ms"

    private const val K_CN_CHARS = "cn_chars"
    private const val K_EN_WORDS = "en_words"
    private const val K_EN_LETTERS = "en_letters"
    private const val K_OTHER_CHARS = "other_chars"

    private const val K_ON_DEVICE_UNITS = "on_device_units"
    private const val K_EXTERNAL_API_UNITS = "external_api_units"

    @Volatile
    private var inAsciiWordRun: Boolean = false

    @Volatile
    private var lastTypingUptimeMs: Long = 0L

    data class Snapshot(
        val voiceUnits: Long,
        val voiceDurationMs: Long,
        val voiceSessions: Long,
        val voiceSpeedPerMin: Int,
        val typingUnits: Long,
        val typingActiveMs: Long,
        val typingSpeedPerMin: Int,
        val cnChars: Long,
        val enWords: Long,
        val enLetters: Long,
        val otherChars: Long,
        val cnSharePct: Int,
        val enSharePct: Int,
        val onDeviceUnits: Long,
        val externalApiUnits: Long,
        val onDeviceSharePct: Int
    ) {
        val totalUnits: Long get() = voiceUnits + typingUnits
    }

    private data class TextBreakdown(
        val units: Int,
        val cnChars: Int,
        val enWords: Int,
        val enLetters: Int,
        val otherChars: Int,
        val endsInAsciiWord: Boolean
    )

    fun resetTypingBoundary() {
        inAsciiWordRun = false
    }

    private fun isCjkOrKanaHangul(code: Int): Boolean =
        code in 0x4E00..0x9FFF ||
            code in 0x3400..0x4DBF ||
            code in 0x3040..0x30FF ||
            code in 0xAC00..0xD7AF

    private fun analyzeText(text: String, startInAsciiWord: Boolean): TextBreakdown {
        var units = 0
        var cn = 0
        var enW = 0
        var enL = 0
        var other = 0
        var inWord = startInAsciiWord
        var inDigitRun = false

        for (ch in text) {
            val code = ch.code
            when {
                isCjkOrKanaHangul(code) -> {
                    cn++
                    units++
                    inWord = false
                    inDigitRun = false
                }
                ch in 'a'..'z' || ch in 'A'..'Z' -> {
                    enL++
                    if (!inWord) {
                        enW++
                        units++
                        inWord = true
                    }
                    inDigitRun = false
                }
                ch == '\'' && inWord -> {
                    // Contractions like don't / it's stay inside the same English word
                }
                ch.isDigit() -> {
                    other++
                    if (!inDigitRun && !inWord) {
                        units++
                        inDigitRun = true
                    }
                }
                ch.isWhitespace() -> {
                    inWord = false
                    inDigitRun = false
                }
                else -> {
                    other++
                    inWord = false
                    inDigitRun = false
                }
            }
        }
        return TextBreakdown(
            units = units,
            cnChars = cn,
            enWords = enW,
            enLetters = enL,
            otherChars = other,
            endsInAsciiWord = inWord
        )
    }

    @Synchronized
    fun recordTypingCommit(context: Context, text: String, forceEndWordBoundary: Boolean = false) {
        if (text.isEmpty()) return
        val b = analyzeText(text, startInAsciiWord = inAsciiWordRun)
        inAsciiWordRun = if (forceEndWordBoundary) false else b.endsInAsciiWord

        if (b.units == 0 && b.enLetters == 0 && b.otherChars == 0) return

        val now = SystemClock.uptimeMillis()
        val gap = if (lastTypingUptimeMs > 0L) now - lastTypingUptimeMs else -1L
        val activeAddMs = when {
            b.units == 0 && b.enLetters == 0 -> 0L
            gap in 1L..4500L -> maxOf(gap, b.units * 180L)
            else -> (b.units.coerceAtLeast(1) * 450L).coerceIn(650L, 4500L)
        }
        if (b.units > 0 || b.enLetters > 0) {
            lastTypingUptimeMs = now
        }

        val sp = context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
        sp.edit()
            .putLong(K_TYPING_UNITS, sp.getLong(K_TYPING_UNITS, 0L) + b.units)
            .putLong(K_TYPING_ACTIVE_MS, sp.getLong(K_TYPING_ACTIVE_MS, 0L) + activeAddMs)
            .putLong(K_CN_CHARS, sp.getLong(K_CN_CHARS, 0L) + b.cnChars)
            .putLong(K_EN_WORDS, sp.getLong(K_EN_WORDS, 0L) + b.enWords)
            .putLong(K_EN_LETTERS, sp.getLong(K_EN_LETTERS, 0L) + b.enLetters)
            .putLong(K_OTHER_CHARS, sp.getLong(K_OTHER_CHARS, 0L) + b.otherChars)
            .putLong(K_ON_DEVICE_UNITS, sp.getLong(K_ON_DEVICE_UNITS, 0L) + b.units)
            .apply()
    }

    @Synchronized
    fun recordSpellReplacement(context: Context, oldToken: String, chosenWord: String, hasTrailingSpace: Boolean) {
        val oldLetters = oldToken.count { it in 'a'..'z' || it in 'A'..'Z' }
        val newLetters = chosenWord.count { it in 'a'..'z' || it in 'A'..'Z' }
        val diff = newLetters - oldLetters
        inAsciiWordRun = !hasTrailingSpace
        if (diff == 0) return
        val sp = context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
        val updated = (sp.getLong(K_EN_LETTERS, 0L) + diff).coerceAtLeast(0L)
        sp.edit().putLong(K_EN_LETTERS, updated).apply()
    }

    @Synchronized
    fun recordVoiceCommit(
        context: Context,
        text: String,
        audioDurationMs: Long,
        usedExternalCloud: Boolean
    ) {
        val trimmed = text.trim()
        if (trimmed.isEmpty()) return
        inAsciiWordRun = false
        val b = analyzeText(trimmed, startInAsciiWord = false)
        val effectiveUnits = b.units.coerceAtLeast(1)
        val safeAudioMs = audioDurationMs.coerceIn(500L, 180_000L)

        val sp = context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
        val ed = sp.edit()
            .putLong(K_VOICE_UNITS, sp.getLong(K_VOICE_UNITS, 0L) + effectiveUnits)
            .putLong(K_VOICE_DURATION_MS, sp.getLong(K_VOICE_DURATION_MS, 0L) + safeAudioMs)
            .putLong(K_VOICE_SESSIONS, sp.getLong(K_VOICE_SESSIONS, 0L) + 1L)
            .putLong(K_CN_CHARS, sp.getLong(K_CN_CHARS, 0L) + b.cnChars)
            .putLong(K_EN_WORDS, sp.getLong(K_EN_WORDS, 0L) + b.enWords)
            .putLong(K_EN_LETTERS, sp.getLong(K_EN_LETTERS, 0L) + b.enLetters)
            .putLong(K_OTHER_CHARS, sp.getLong(K_OTHER_CHARS, 0L) + b.otherChars)

        if (usedExternalCloud) {
            ed.putLong(K_EXTERNAL_API_UNITS, sp.getLong(K_EXTERNAL_API_UNITS, 0L) + effectiveUnits)
        } else {
            ed.putLong(K_ON_DEVICE_UNITS, sp.getLong(K_ON_DEVICE_UNITS, 0L) + effectiveUnits)
        }
        ed.apply()
    }

    @Synchronized
    fun readSnapshot(context: Context): Snapshot {
        val sp = context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
        val vUnits = sp.getLong(K_VOICE_UNITS, 0L)
        val vMs = sp.getLong(K_VOICE_DURATION_MS, 0L)
        val vSess = sp.getLong(K_VOICE_SESSIONS, 0L)

        val tUnits = sp.getLong(K_TYPING_UNITS, 0L)
        val tMs = sp.getLong(K_TYPING_ACTIVE_MS, 0L)

        val cn = sp.getLong(K_CN_CHARS, 0L)
        val enW = sp.getLong(K_EN_WORDS, 0L)
        val enL = sp.getLong(K_EN_LETTERS, 0L)
        val other = sp.getLong(K_OTHER_CHARS, 0L)

        val localU = sp.getLong(K_ON_DEVICE_UNITS, 0L)
        val extU = sp.getLong(K_EXTERNAL_API_UNITS, 0L)

        val vSpeed = if (vMs >= 600L && vUnits > 0L) {
            ((vUnits * 60_000.0) / vMs).roundToInt().coerceIn(1, 999)
        } else 0

        val tSpeed = if (tMs >= 2400L && tUnits >= 4L) {
            ((tUnits * 60_000.0) / tMs).roundToInt().coerceIn(1, 600)
        } else 0

        val enLex = maxOf(enW, (enL + 3L) / 4L)
        val langTotal = cn + enLex
        val (cnPct, enPct) = if (langTotal > 0L) {
            val c = ((cn * 100.0) / langTotal).roundToInt().coerceIn(0, 100)
            c to (100 - c)
        } else {
            0 to 0
        }

        val procTotal = localU + extU
        val localPct = if (procTotal > 0L) {
            ((localU * 100.0) / procTotal).roundToInt().coerceIn(0, 100)
        } else 100

        return Snapshot(
            voiceUnits = vUnits,
            voiceDurationMs = vMs,
            voiceSessions = vSess,
            voiceSpeedPerMin = vSpeed,
            typingUnits = tUnits,
            typingActiveMs = tMs,
            typingSpeedPerMin = tSpeed,
            cnChars = cn,
            enWords = enW,
            enLetters = enL,
            otherChars = other,
            cnSharePct = cnPct,
            enSharePct = enPct,
            onDeviceUnits = localU,
            externalApiUnits = extU,
            onDeviceSharePct = localPct
        )
    }

    @Synchronized
    fun clearAll(context: Context) {
        inAsciiWordRun = false
        lastTypingUptimeMs = 0L
        context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE).edit().clear().apply()
    }

    fun isLoopbackUrl(url: String): Boolean {
        val host = extractHost(url).lowercase()
        return host.isEmpty() || host == "127.0.0.1" || host == "localhost" || host == "::1"
    }

    fun extractHost(url: String): String =
        runCatching { Uri.parse(url.trim()).host.orEmpty() }.getOrDefault("")

    fun formatDurationBrief(ms: Long): String {
        if (ms <= 0L) return "0 秒"
        val totalSec = (ms + 500L) / 1000L
        return if (totalSec < 60L) {
            "${totalSec} 秒"
        } else {
            val min = totalSec / 60.0
            String.format("%.1f 分钟", min)
        }
    }
}
