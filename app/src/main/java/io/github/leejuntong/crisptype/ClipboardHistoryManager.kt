// SPDX-License-Identifier: LicenseRef-MITNC-1.1
// Rights-Reserved: TDM reserved under EU 2019/790 Art. 4(3) and global equivalents; see LICENSE.

package io.github.leejuntong.crisptype

import android.content.ClipboardManager
import android.content.Context
import java.io.File

/**
 * Plain-text Clipboard History & Pinned Snippets Manager with Xiaomi HyperOS
 * duplicate callback suppression (onPrimaryClipChanged fires twice within <80ms on MIUI/HyperOS).
 */
class ClipboardHistoryManager(private val context: Context) {

    data class ClipItem(val text: String, var pinned: Boolean = false, val timestamp: Long = System.currentTimeMillis())

    private val items = ArrayList<ClipItem>(36)
    private var lastClipText: String = ""
    private var lastClipTimeMs: Long = 0L
    private var registered = false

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
            val txt = clip.getItemAt(0).coerceToText(context)?.toString()?.trim() ?: return
            if (txt.isEmpty() || txt.length > 4000) return

            val now = System.currentTimeMillis()
            // Suppress HyperOS duplicated callback
            if (txt == lastClipText && (now - lastClipTimeMs) < 400L) return
            lastClipText = txt
            lastClipTimeMs = now

            val existing = items.firstOrNull { it.text == txt }
            val wasPinned = existing?.pinned ?: false
            items.removeAll { it.text == txt }
            items.add(0, ClipItem(txt, pinned = wasPinned, timestamp = now))

            // Keep pinned items + up to 25 unpinned recent items
            while (items.count { !it.pinned } > 25) {
                val lastUnpinnedIdx = items.indexOfLast { !it.pinned }
                if (lastUnpinnedIdx >= 0) items.removeAt(lastUnpinnedIdx) else break
            }
            saveToDisk()
        } catch (_: Throwable) {
        }
    }

    fun getItems(): List<ClipItem> = items.sortedWith(compareByDescending<ClipItem> { it.pinned }.thenByDescending { it.timestamp })

    fun togglePin(text: String) {
        items.firstOrNull { it.text == text }?.let {
            it.pinned = !it.pinned
            saveToDisk()
        }
    }

    fun clearUnpinned() {
        items.removeAll { !it.pinned }
        saveToDisk()
    }

    private fun storeFile(): File = File(context.filesDir, "clipboard_history.tsv")

    private fun loadFromDisk() {
        val f = storeFile()
        if (!f.exists()) return
        try {
            f.forEachLine(Charsets.UTF_8) { line ->
                val idx = line.indexOf('\t')
                if (idx > 0) {
                    val pin = line.substring(0, idx) == "1"
                    val body = line.substring(idx + 1).replace("\\n", "\n").replace("\\t", "\t")
                    if (body.isNotEmpty()) items.add(ClipItem(body, pinned = pin))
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
                sb.append(if (it.pinned) "1" else "0").append('\t').append(esc).append('\n')
            }
            storeFile().writeText(sb.toString(), Charsets.UTF_8)
        } catch (_: Throwable) {
        }
    }
}
