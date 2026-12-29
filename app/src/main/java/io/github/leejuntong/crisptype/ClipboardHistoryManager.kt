// SPDX-License-Identifier: LicenseRef-MITNC-1.1
// Rights-Reserved: TDM reserved under EU 2019/790 Art. 4(3) and global equivalents; see LICENSE.

package io.github.leejuntong.crisptype

import android.content.ClipboardManager
import android.content.Context
import java.io.File

/**
 * Plain-text Clipboard History, Sensitive-Clip Privacy Guard, 1h Auto-Expiry & OTP Quick-Fill Manager.
 * Suppresses duplicate callbacks (`onPrimaryClipChanged` firing twice within <80ms on OEM ROMs),
 * honors Android 13+ `ClipDescription.EXTRA_IS_SENSITIVE` (never stores copied passwords),
 * auto-expires unpinned items after 1 hour, and extracts 4–8 digit SMS/email OTP codes.
 */
class ClipboardHistoryManager(private val context: Context) {

    data class ClipItem(val text: String, var pinned: Boolean = false, val timestamp: Long = System.currentTimeMillis())

    private val items = ArrayList<ClipItem>(36)
    private var lastClipText: String = ""
    private var lastClipTimeMs: Long = 0L
    private var registered = false

    @Volatile
    private var latestOtpSuggestion: SmartClipboardEnhancer.OtpQuickSuggestion? = null

    @Volatile
    private var consumedOtpCode: String = ""

    private val clipboard: ClipboardManager? =
        context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager

    private val listener = ClipboardManager.OnPrimaryClipChangedListener {
        captureLatestClip()
    }

    init {
        loadFromDisk()
        register()
    }

    fun register() {
        if (!registered) {
            try {
                clipboard?.addPrimaryClipChangedListener(listener)
                registered = true
            } catch (_: Throwable) {
            }
        }
    }

    fun unregister() {
        if (registered) {
            try {
                clipboard?.removePrimaryClipChangedListener(listener)
            } catch (_: Throwable) {
            }
            registered = false
        }
    }

    fun captureLatestClip() {
        try {
            val clip = clipboard?.primaryClip ?: return
            if (clip.itemCount <= 0) return

            // Privacy guard: never persist or expose password-manager clips flagged EXTRA_IS_SENSITIVE
            if (SmartClipboardEnhancer.isSensitiveClip(clip.description)) {
                return
            }

            val txt = clip.getItemAt(0).coerceToText(context)?.toString()?.trim() ?: return
            if (txt.isEmpty() || txt.length > 4000) return

            val now = System.currentTimeMillis()
            if (txt == lastClipText && (now - lastClipTimeMs) < 400L) return
            lastClipText = txt
            lastClipTimeMs = now

            pruneExpiredUnpinned(now)

            // Detect 4–8 digit SMS/email verification code for 3-minute 1-tap quick-fill chip
            SmartClipboardEnhancer.extractVerificationCode(txt, now)?.let { otp ->
                if (otp.code != consumedOtpCode) {
                    latestOtpSuggestion = otp
                }
            }

            val existing = items.firstOrNull { it.text == txt }
            val wasPinned = existing?.pinned ?: false
            items.removeAll { it.text == txt }
            items.add(0, ClipItem(txt, pinned = wasPinned, timestamp = now))

            while (items.count { !it.pinned } > 25) {
                val lastUnpinnedIdx = items.indexOfLast { !it.pinned }
                if (lastUnpinnedIdx >= 0) items.removeAt(lastUnpinnedIdx) else break
            }
            saveToDisk()
        } catch (_: Throwable) {
        }
    }

    fun getFreshOtpSuggestion(): SmartClipboardEnhancer.OtpQuickSuggestion? {
        val otp = latestOtpSuggestion ?: return null
        if (!otp.isFresh() || otp.code == consumedOtpCode) {
            latestOtpSuggestion = null
            return null
        }
        return otp
    }

    fun markOtpConsumed(code: String) {
        consumedOtpCode = code
        if (latestOtpSuggestion?.code == code) {
            latestOtpSuggestion = null
        }
    }

    private fun pruneExpiredUnpinned(now: Long = System.currentTimeMillis()): Boolean {
        val removed = items.removeAll { SmartClipboardEnhancer.isExpiredUnpinned(it.pinned, it.timestamp, now) }
        if (removed) saveToDisk()
        return removed
    }

    fun getItems(): List<ClipItem> {
        pruneExpiredUnpinned()
        return items.sortedWith(compareByDescending<ClipItem> { it.pinned }.thenByDescending { it.timestamp })
    }

    fun togglePin(text: String) {
        items.firstOrNull { it.text == text }?.let {
            it.pinned = !it.pinned
            saveToDisk()
        }
    }

    fun clearUnpinned() {
        items.removeAll { !it.pinned }
        latestOtpSuggestion = null
        saveToDisk()
    }

    private fun storeFile(): File = File(context.filesDir, "clipboard_history.tsv")

    private fun loadFromDisk() {
        val f = storeFile()
        if (!f.exists()) return
        val now = System.currentTimeMillis()
        try {
            f.forEachLine(Charsets.UTF_8) { line ->
                val parts = line.split('\t', limit = 3)
                when (parts.size) {
                    2 -> {
                        val pin = parts[0] == "1"
                        val body = parts[1].replace("\\n", "\n").replace("\\t", "\t")
                        if (body.isNotEmpty() && pin) {
                            items.add(ClipItem(body, pinned = true, timestamp = now))
                        }
                    }
                    3 -> {
                        val pin = parts[0] == "1"
                        val ts = parts[1].toLongOrNull() ?: now
                        val body = parts[2].replace("\\n", "\n").replace("\\t", "\t")
                        if (body.isNotEmpty() && !SmartClipboardEnhancer.isExpiredUnpinned(pin, ts, now)) {
                            items.add(ClipItem(body, pinned = pin, timestamp = ts))
                        }
                    }
                }
            }
        } catch (_: Throwable) {
        }
    }

    private fun saveToDisk() {
        try {
            val sb = StringBuilder()
            for (it in items.take(35)) {
                val esc = it.text.replace("\t", "\\t").replace("\n", "\\n")
                sb.append(if (it.pinned) "1" else "0")
                    .append('\t')
                    .append(it.timestamp)
                    .append('\t')
                    .append(esc)
                    .append('\n')
            }
            storeFile().writeText(sb.toString(), Charsets.UTF_8)
        } catch (_: Throwable) {
        }
    }
}
