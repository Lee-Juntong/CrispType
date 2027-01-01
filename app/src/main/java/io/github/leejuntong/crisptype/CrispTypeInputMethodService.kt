// SPDX-License-Identifier: LicenseRef-MITNC-1.1
// Rights-Reserved: TDM reserved under EU 2019/790 Art. 4(3) and global equivalents; see LICENSE.

package io.github.leejuntong.crisptype

import android.content.ComponentCallbacks2
import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.StateListDrawable
import android.inputmethodservice.InputMethodService
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import android.text.InputType
import android.text.Spanned
import android.text.TextUtils
import android.text.style.ReplacementSpan
import android.util.TypedValue
import android.view.Gravity
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.VelocityTracker
import android.view.View
import android.view.ViewGroup
import android.view.RoundedCorner
import android.view.WindowInsets
import android.view.WindowInsetsController
import android.os.Bundle
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.ExtractedTextRequest
import android.view.inputmethod.InlineSuggestionsRequest
import android.view.inputmethod.InlineSuggestionsResponse
import android.view.inputmethod.InputConnection
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import java.util.concurrent.Executors
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * CrispType (轻言) v1.5.0 — Zero-Lag Multi-Touch & Full-Screen HyperOS IME:
 *
 * 1. Full-Screen Gesture Adaptation:
 *    - Immersive `window.navigationBarColor = bgBoardColor` eliminating the bottom white gesture bar seam
 *    - Dedicated 30dp ergonomic thumb-raise bottom chin (configurable 12/30/44dp) with subtle right-side `⌄` collapse key
 * 2. Zero-Lag Fast Typing & Multi-Touch Rollover (No Dropped Keys):
 *    - Zero View rebuilds during typing/Shift/candidate commit (`updateQwertyKeyFacesInPlace()` in <0.08ms)
 *    - `isMotionEventSplittingEnabled = true` across all containers so two thumbs strike keys concurrently
 *    - Pre-allocated 16-chip candidate `TextView` pool (0 View allocations per keystroke)
 *    - Async background `hapticExecutor` with cached `Vibrator` & `VibrationEffect` (0.0ms UI thread IPC stall)
 * 3. Clean Non-Redundant 4-Icon Vector Toolbar (`⊞ 百宝箱 | I↔ 光标编辑 | 📋 剪贴板 | 🎙 流式语音`)
 * 4. Strict Quanpin-Over-Jianpin (`ye -> 也` #1), Contextual Bigram LM & 26-Key QWERTY Typo Auto-Correction.
 */
class CrispTypeInputMethodService : InputMethodService() {

    internal enum class PanelMode {
        ALPHA_26,
        CANDIDATE_GRID,
        TOOLBOX,
        CURSOR_EDIT,
        QUICK_PHRASE,
        NUMBER_SYM,
        SYMBOL_PANEL,
        EMOJI_SYM,
        CLIPBOARD,
        VOICE
    }

    private enum class InputLang { BILINGUAL_CN_EN, PURE_EN }
    private enum class ShiftState { LOWER, SHIFT_ONCE, CAPS_LOCK }

    private data class PooledChipSlot(
        val view: TextView,
        var action: (() -> Unit)? = null,
        var longPressAction: ((View) -> Boolean)? = null
    )

    internal lateinit var prefs: ImePrefs
    private lateinit var lexicon: BilingualLexiconEngine
    internal lateinit var voiceEngine: SherpaVoiceEngine
    internal lateinit var clipboardMgr: ClipboardHistoryManager
    internal lateinit var phraseMgr: QuickPhraseManager
    internal lateinit var candOverrides: CandidateOverrideStore
    internal val mainHandler = Handler(Looper.getMainLooper())
    private val hapticExecutor = Executors.newSingleThreadExecutor()

    private var cachedVibrator: Vibrator? = null
    private var cachedTickEffect: VibrationEffect? = null
    private var cachedClickEffect: VibrationEffect? = null

    private var voiceInlineBanner: TextView? = null
    private var inlineAutofillScroll: HorizontalScrollView? = null
    private var inlineAutofillStrip: LinearLayout? = null
    private var hasActiveInlineAutofill: Boolean = false
    private var otpQuickChipView: TextView? = null
    private var toolbarContainer: LinearLayout? = null
    private var enModeTogglePill: TextView? = null
    private var predToolboxBtn: ToolbarIconView? = null
    private var predCloseBtn: ToolbarIconView? = null
    internal var expandCandBtn: View? = null
    private var candidateScrollView: HorizontalScrollView? = null
    private var candidateStripLayout: LinearLayout? = null
    private val candidateChipPool = ArrayList<PooledChipSlot>(16)

    private var bodyFrame: FrameLayout? = null
    private var spaceBarView: HyperOsKeyCapView? = null
    private var backspaceKeyView: View? = null
    private var shiftKeyView: HyperOsKeyCapView? = null
    private var commaKeyView: HyperOsKeyCapView? = null
    private var periodKeyView: HyperOsKeyCapView? = null
    private var langKeyView: HyperOsKeyCapView? = null
    private var enterKeyView: HyperOsKeyCapView? = null
    private val letterKeyBindings = ArrayList<Pair<String, HyperOsKeyCapView>>(26)

    internal var voiceStatusText: TextView? = null
    internal var voicePreviewText: TextView? = null

    internal var panelMode: PanelMode = PanelMode.ALPHA_26
    private var inputLang: InputLang = InputLang.BILINGUAL_CN_EN
    private var shiftState: ShiftState = ShiftState.LOWER
    internal var isDarkTheme: Boolean = false
    private var lastBuiltChinDp: Float = -1f
    private var lastBuiltFontTier: Int = -1
    private var lastBuiltHeightTier: Int = -1
    private var lastBuiltShowNumRow: Boolean = false
    private var lastBuiltUsesSemiKey: Boolean = false
    internal var isSessionIncognito: Boolean = false
    private var isSpaceHoldDictating: Boolean = false
    internal var isCursorSelectActive: Boolean = false
    internal var symDrawerMode: EmojiAndKaomojiSuite.DrawerMode = EmojiAndKaomojiSuite.DrawerMode.EMOJI
    internal var activeEmojiCategoryIdx: Int = 1
    internal var activeKaomojiCategoryIdx: Int = 1
    internal var activeSymbolCategoryIdx: Int = 0
    internal var isSymbolPanelLocked: Boolean = false
    internal var activeCandidateLengthFilter: Int = 0

    private var isEditorComposingActive: Boolean = false
    private var activeEditorPreeditLen: Int = 0
    private var activeEditorPreeditBeforeCursorLen: Int = 0
    private var activeEditorPackage: String = ""
    private var activeEditorFieldId: Int = -1
    private var fKeyView: HyperOsKeyCapView? = null
    private var isVoiceStreamingComposing: Boolean = false
    private var voiceAutoPrefixSpace: String = ""

    internal val composingBuffer = StringBuilder()
    internal var composingCursor: Int = 0
    private var lastComposingSpanStart: Int = -1
    private var lastProgrammaticComposingSel: Int = -1
    private var lastEditorSelStart: Int = -1
    private var lastEditorSelEnd: Int = -1
    internal var currentCandidates: List<BilingualLexiconEngine.Candidate> = emptyList()
    private var currentPredictions: List<String> = emptyList()
    private var showPredictionsActive: Boolean = false
    private var lastCommittedWord: String? = null
    private var lastSpaceCommitUptimeMs: Long = 0L
    private var lastProgrammaticIcMutationUptimeMs: Long = 0L
    private var lastAutoSmartDotUptimeMs: Long = 0L
    private var lastDismissedSmartDotUptimeMs: Long = 0L
    private var lastAutoSmartCommaUptimeMs: Long = 0L
    private var lastShiftTapUptimeMs: Long = 0L
    private var activeDirectEnToken: String? = null
    private var dismissedDirectEnToken: String? = null
    private var cachedEditorContext: ContextualLexiconIntelligence.EditorContextSnapshot =
        ContextualLexiconIntelligence.EditorContextSnapshot.EMPTY
    private var cachedEditorContextValid: Boolean = false
    private var lastSelectedCandWord: String? = null
    private var lastSelectedCandQueryCompact: String? = null
    private var lastSelectedCandQuerySeg: String? = null
    private var lastSelectedCandPrevWord: String? = null
    private var lastSelectedCandUptimeMs: Long = 0L
    private var pendingSlmRerankRunnable: Runnable? = null

    private val sessionConsumedSyllables = ArrayList<String>(8)
    private val sessionChosenPieces = ArrayList<String>(8)

    private var bgBoardColor = Color.parseColor("#EFF1F5")
    internal var bgKeyAlpha = Color.parseColor("#FFFFFF")
    internal var bgKeyFunc = Color.parseColor("#DFE3EA")
    internal var bgAccent = Color.parseColor("#2563EB")
    internal var bgAccentSoft = Color.parseColor("#DBEAFE")
    internal var txtPrimary = Color.parseColor("#1A1C20")
    internal var txtSecondary = Color.parseColor("#6B7280")

    internal val boldMediumTypeface: Typeface by lazy {
        Typeface.create("sans-serif-medium", Typeface.BOLD)
    }

    companion object {
        private const val CHIP_POOL_SIZE = 16

        private val ROW1_KEYS = arrayOf(
            "Q" to "1", "W" to "2", "E" to "3", "R" to "4", "T" to "5",
            "Y" to "6", "U" to "7", "I" to "8", "O" to "9", "P" to "0"
        )
        private val ROW2_KEYS = arrayOf(
            "A" to "～", "S" to "！", "D" to "@", "F" to "#", "G" to "%",
            "H" to "“", "J" to "”", "K" to "*", "L" to "？"
        )
        private val ROW3_KEYS = arrayOf(
            "Z" to "（", "X" to "）", "C" to "-", "V" to "_",
            "B" to "：", "N" to "；", "M" to "、"
        )

        private val CN_SUB_SYMBOLS: Map<String, String> = (ROW1_KEYS + ROW2_KEYS + ROW3_KEYS).toMap()

        private val EN_HALFWIDTH_SUB_SYMBOLS: Map<String, String> = mapOf(
            "Q" to "1", "W" to "2", "E" to "3", "R" to "4", "T" to "5",
            "Y" to "6", "U" to "7", "I" to "8", "O" to "9", "P" to "0",
            "A" to "~", "S" to "!", "D" to "@", "F" to "#", "G" to "%",
            "H" to "'", "J" to "\"", "K" to "*", "L" to "?",
            "Z" to "(", "X" to ")", "C" to "-", "V" to "_",
            "B" to ":", "N" to ";", "M" to "/"
        )

        /**
         * Maps a visual cursor offset (`0..preedit.length`) inside the underlined editor preedit
         * (e.g. `"l'w|'ke'ci'ka"` -> `3`) back to the raw index (`0..raw.length`) inside `composingBuffer`
         * (`"lw|kecika"` -> `2`), supporting auto-inserted `'` syllable separators, user `'`, and Shuangpin.
         */
        fun preeditOffsetToRawCursor(raw: String, preedit: String, displayOffset: Int): Int {
            if (raw.isEmpty() || displayOffset <= 0) return 0
            if (displayOffset >= preedit.length) return raw.length

            val rawBeforeAtDisplay = IntArray(preedit.length + 1)
            var rIdx = 0
            var pIdx = 0
            var exactMatch = true
            while (pIdx < preedit.length) {
                rawBeforeAtDisplay[pIdx] = rIdx
                val pc = preedit[pIdx]
                if (rIdx < raw.length && pc.lowercaseChar() == raw[rIdx].lowercaseChar()) {
                    rIdx++
                    pIdx++
                } else if (pc == '\'') {
                    pIdx++
                } else {
                    exactMatch = false
                    break
                }
            }
            if (exactMatch && rIdx == raw.length) {
                rawBeforeAtDisplay[preedit.length] = raw.length
                return rawBeforeAtDisplay[displayOffset.coerceIn(0, preedit.length)]
            }
            return ((displayOffset.toDouble() * raw.length) / preedit.length.coerceAtLeast(1))
                .roundToInt()
                .coerceIn(0, raw.length)
        }

        /**
         * Maps a raw cursor index (`0..raw.length`) inside `composingBuffer` (`"le|kecika"` -> `2`)
         * to the visual cursor offset (`0..preedit.length`) inside `preedit` (`"le|'ke'ci'ka"` -> `2`),
         * placing the caret cleanly right after the edited letter and before any auto-inserted `'`.
         */
        fun rawCursorToPreeditOffset(raw: String, preedit: String, rawCursor: Int): Int {
            val rc = rawCursor.coerceIn(0, raw.length)
            if (rc <= 0 || preedit.isEmpty()) return 0
            if (rc >= raw.length) return preedit.length

            val posAfterRaw = IntArray(raw.length + 1)
            var rIdx = 0
            var pIdx = 0
            var exactMatch = true
            while (pIdx < preedit.length) {
                val pc = preedit[pIdx]
                if (rIdx < raw.length && pc.lowercaseChar() == raw[rIdx].lowercaseChar()) {
                    rIdx++
                    pIdx++
                    posAfterRaw[rIdx] = pIdx
                } else if (pc == '\'') {
                    pIdx++
                } else {
                    exactMatch = false
                    break
                }
            }
            if (exactMatch && rIdx == raw.length) {
                return posAfterRaw[rc].coerceIn(0, preedit.length)
            }
            return ((rc.toDouble() * preedit.length) / raw.length.coerceAtLeast(1))
                .roundToInt()
                .coerceIn(0, preedit.length)
        }

        /**
         * Computes the safe new cursor offset inside `fullText` after moving by `delta` visual steps
         * (negative = left, positive = right), respecting `ReplacementSpan` (`ImageSpan` rich emojis),
         * Unicode grapheme clusters (ZWJ, flags, skin tones, surrogate pairs), and clamping strictly
         * to `0..fullText.length` so cursor scrubbing NEVER escapes the editor focus at boundaries.
         */
        fun computeSteppedCursorOffset(
            fullText: CharSequence,
            selStart: Int,
            selEnd: Int,
            delta: Int
        ): Int {
            if (delta == 0) return selEnd.coerceIn(0, fullText.length)
            val len = fullText.length
            val lo = minOf(selStart, selEnd).coerceIn(0, len)
            val hi = maxOf(selStart, selEnd).coerceIn(0, len)
            var rem = abs(delta).coerceIn(1, 4)
            var pos: Int
            if (lo != hi) {
                pos = if (delta < 0) lo else hi
                rem--
            } else {
                pos = lo
            }

            if (delta < 0) {
                while (rem > 0 && pos > 0) {
                    var jumpedSpan = false
                    if (fullText is Spanned) {
                        val spans = fullText.getSpans(maxOf(0, pos - 1), pos, ReplacementSpan::class.java)
                        if (!spans.isNullOrEmpty()) {
                            var minStart = pos
                            for (sp in spans) {
                                val st = fullText.getSpanStart(sp)
                                val en = fullText.getSpanEnd(sp)
                                if (st in 0 until pos && en >= pos && st < minStart) {
                                    minStart = st
                                }
                            }
                            if (minStart < pos) {
                                pos = minStart
                                jumpedSpan = true
                            }
                        }
                    }
                    if (!jumpedSpan) {
                        val winStart = maxOf(0, pos - 32)
                        val sub = fullText.subSequence(winStart, pos).toString()
                        val stepUnits = EmojiAndKaomojiSuite.computeLastGraphemeClusterLength(sub).coerceAtLeast(1)
                        pos = (pos - stepUnits).coerceAtLeast(0)
                    }
                    rem--
                }
            } else {
                while (rem > 0 && pos < len) {
                    var jumpedSpan = false
                    if (fullText is Spanned) {
                        val spans = fullText.getSpans(pos, minOf(len, pos + 1), ReplacementSpan::class.java)
                        if (!spans.isNullOrEmpty()) {
                            var maxEnd = pos
                            for (sp in spans) {
                                val st = fullText.getSpanStart(sp)
                                val en = fullText.getSpanEnd(sp)
                                if (st <= pos && en > pos && en <= len && en > maxEnd) {
                                    maxEnd = en
                                }
                            }
                            if (maxEnd > pos) {
                                pos = maxEnd
                                jumpedSpan = true
                            }
                        }
                    }
                    if (!jumpedSpan) {
                        val winEnd = minOf(len, pos + 32)
                        val sub = fullText.subSequence(pos, winEnd).toString()
                        val stepUnits = computeFirstGraphemeClusterLength(sub, fullText, pos).coerceAtLeast(1)
                        pos = (pos + stepUnits).coerceAtMost(len)
                    }
                    rem--
                }
            }
            return pos.coerceIn(0, len)
        }

        private fun isClusterModifierOrMark(cp: Int): Boolean =
            cp == 0xFE0E || cp == 0xFE0F || cp == 0x20E3 ||
                cp in 0x1F3FB..0x1F3FF || cp in 0xE0020..0xE007F ||
                Character.getType(cp) == Character.NON_SPACING_MARK.toInt() ||
                Character.getType(cp) == Character.ENCLOSING_MARK.toInt() ||
                Character.getType(cp) == Character.COMBINING_SPACING_MARK.toInt()

        private fun isRegionalIndicatorCp(cp: Int): Boolean = cp in 0x1F1E6..0x1F1FF

        private fun computeFirstGraphemeClusterLength(
            afterWindow: String,
            fullText: CharSequence,
            absStart: Int
        ): Int {
            val wLen = afterWindow.length
            if (wLen <= 1) return wLen

            var idx = 0
            fun consumeBaseAndTrailingModifiers(): Int {
                if (idx >= wLen) return 0
                val baseCp = Character.codePointAt(afterWindow, idx)
                idx += Character.charCount(baseCp)
                while (idx < wLen) {
                    val mCp = Character.codePointAt(afterWindow, idx)
                    if (isClusterModifierOrMark(mCp)) {
                        idx += Character.charCount(mCp)
                    } else {
                        break
                    }
                }
                return baseCp
            }

            val firstBase = consumeBaseAndTrailingModifiers()
            if (firstBase == 0x000D && idx < wLen && afterWindow[idx] == '\n') {
                return idx + 1
            }
            if (isRegionalIndicatorCp(firstBase) && idx < wLen) {
                val nextCp = Character.codePointAt(afterWindow, idx)
                if (isRegionalIndicatorCp(nextCp)) {
                    // Pair with next Regional Indicator only if preceding contiguous RIs before `absStart` have even count
                    var prevRiCount = 0
                    var p = absStart
                    while (p > 0) {
                        val pCp = Character.codePointBefore(fullText, p)
                        if (!isRegionalIndicatorCp(pCp)) break
                        prevRiCount++
                        p -= Character.charCount(pCp)
                    }
                    if (prevRiCount % 2 == 0) {
                        idx += Character.charCount(nextCp)
                    }
                }
                return idx.coerceAtLeast(1)
            }

            while (idx < wLen) {
                val zwjCp = Character.codePointAt(afterWindow, idx)
                val zwjW = Character.charCount(zwjCp)
                if (zwjCp == 0x200D && idx + zwjW < wLen) {
                    idx += zwjW
                    consumeBaseAndTrailingModifiers()
                } else {
                    break
                }
            }
            return idx.coerceAtLeast(1)
        }

        fun resolveKeySubSymbol(upperLetter: String, isChineseMode: Boolean): String =
            if (isChineseMode) {
                CN_SUB_SYMBOLS[upperLetter] ?: ""
            } else {
                EN_HALFWIDTH_SUB_SYMBOLS[upperLetter] ?: ""
            }

        private val PAIRED_AUTO_CENTER_SYMBOLS = setOf(
            "“”", "‘’", "（）", "【】", "《》", "〈〉", "「」", "『』",
            "\"\"", "''", "()", "[]", "{}"
        )

        private data class SymbolCategory(val title: String, val columns: Int, val items: List<String>)

        private val SYMBOL_CATEGORIES: List<SymbolCategory> = listOf(
            SymbolCategory(
                title = "中文",
                columns = 7,
                items = listOf(
                    "，", "。", "？", "！", "、", "：", "；",
                    "“”", "（）", "【】", "《》", "「」", "『』", "‘’",
                    "“", "”", "（", "）", "【", "】", "《",
                    "》", "〈", "〉", "「", "」", "〔", "〕",
                    "——", "…", "·", "～", "—", "〃", "‖"
                )
            ),
            SymbolCategory(
                title = "英文",
                columns = 7,
                items = listOf(
                    ",", ".", "?", "!", ":", ";", "@",
                    "\"\"", "''", "()", "[]", "{}", "<>", "`",
                    "\"", "'", "~", "#", "$", "%", "^",
                    "&", "*", "(", ")", "-", "_", "+",
                    "=", "|", "\\", "/", "...", "//", "=>"
                )
            ),
            SymbolCategory(
                title = "数学",
                columns = 7,
                items = listOf(
                    "+", "-", "×", "÷", "=", "≠", "≈",
                    "≡", "<", ">", "≤", "≥", "±", "∞",
                    "√", "∛", "∑", "∏", "∫", "∂", "∇",
                    "∆", "∈", "∉", "⊂", "⊆", "∪", "∩",
                    "∅", "∀", "∃", "¬", "∧", "∨", "⇒",
                    "⇔", "⊥", "∥", "∠", "°", "′", "″"
                )
            ),
            SymbolCategory(
                title = "序号",
                columns = 7,
                items = listOf(
                    "①", "②", "③", "④", "⑤", "⑥", "⑦",
                    "⑧", "⑨", "⑩", "Ⅰ", "Ⅱ", "Ⅲ", "Ⅳ",
                    "Ⅴ", "Ⅵ", "•", "◦", "▪", "▫", "◆",
                    "★", "☆", "✓", "✔", "✕", "✖", "※",
                    "↑", "↓", "←", "→", "↖", "↗", "↘",
                    "↙", "↔", "↕", "➜", "➤", "§", "¶"
                )
            ),
            SymbolCategory(
                title = "单位",
                columns = 6,
                items = listOf(
                    "¥", "$", "€", "£", "₩", "₿",
                    "¢", "₽", "₹", "%", "‰", "℃",
                    "℉", "°", "㎡", "㎥", "㎞", "㎝",
                    "㎜", "㎏", "㎎", "ml", "Hz", "GHz",
                    "GB", "MB", "KB", "©", "®", "™"
                )
            ),
            SymbolCategory(
                title = "学术",
                columns = 4,
                items = listOf(
                    "α", "β", "γ", "δ", "ε", "ζ", "η",
                    "θ", "λ", "μ", "ν", "ξ", "π", "ρ",
                    "σ", "τ", "φ", "χ", "ψ", "ω", "Δ",
                    "Θ", "Λ", "Π", "Σ", "Φ", "Ψ", "Ω",
                    "⁰", "¹", "²", "³", "⁴", "ⁿ", "₀",
                    "₁", "₂", "₃", "₄", "ᵢ", "ⱼ", "ₖ"
                )
            ),
            SymbolCategory(
                title = "特殊",
                columns = 4,
                items = listOf(
                    "※", "§", "¶", "☆", "★", "♡", "♥", "♪",
                    "♫", "☀", "☁", "☂", "⚡", "✓", "✔", "✕",
                    "✖", "◆", "◇", "▪", "▫", "⊙", "⊕", "⊗",
                    "⌘", "⌥", "⇧", "⌫", "⏎", "⇥", "␣", "∞"
                )
            )
        )
    }

    override fun onCreate() {
        super.onCreate()
        prefs = ImePrefs(this)
        initHapticsCache()
        lexicon = BilingualLexiconEngine.getSharedInstance(applicationContext)
        lexicon.loadAsync {
            mainHandler.post { refreshCandidates(updateEditorComposing = false) }
            BilingualLexiconEngine.maybeAutoSyncOnlineHotwords(this, prefs)
        }
        voiceEngine = SherpaVoiceEngine(this)
        mainHandler.postDelayed({
            if (::voiceEngine.isInitialized && ::prefs.isInitialized) {
                voiceEngine.prewarmAsync(prefs)
            }
        }, 350L)
        clipboardMgr = ClipboardHistoryManager(this)
        phraseMgr = QuickPhraseManager(this)
        candOverrides = CandidateOverrideStore(this)
        LinearMotorHaptics.init(this)
    }

    override fun onCreateInlineSuggestionsRequest(uiExtras: Bundle): InlineSuggestionsRequest? {
        if (!::prefs.isInitialized || !prefs.inlineAutofillEnabled) return null
        return InlineAutofillController.createInlineSuggestionsRequest(this, isDarkTheme)
    }

    override fun onInlineSuggestionsResponse(response: InlineSuggestionsResponse): Boolean {
        if (!::prefs.isInitialized || !prefs.inlineAutofillEnabled) return false
        val strip = inlineAutofillStrip ?: return false
        return InlineAutofillController.handleResponse(this, response, strip) { visible ->
            hasActiveInlineAutofill = visible
            refreshCandidates(updateEditorComposing = false)
        }
    }

    private fun canLearnInCurrentSession(): Boolean =
        prefs.userLearning && !isSessionIncognito

    private fun initHapticsCache() {
        runCatching {
            val vib: Vibrator? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                (getSystemService(VIBRATOR_MANAGER_SERVICE) as? VibratorManager)?.defaultVibrator
            } else {
                @Suppress("DEPRECATION")
                getSystemService(VIBRATOR_SERVICE) as? Vibrator
            }
            if (vib != null && vib.hasVibrator()) {
                cachedVibrator = vib
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    cachedTickEffect = VibrationEffect.createPredefined(VibrationEffect.EFFECT_TICK)
                    cachedClickEffect = VibrationEffect.createPredefined(VibrationEffect.EFFECT_CLICK)
                } else {
                    cachedTickEffect = VibrationEffect.createOneShot(7L, 85)
                    cachedClickEffect = VibrationEffect.createOneShot(13L, 120)
                }
            }
        }
    }

    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        if (::voiceEngine.isInitialized) {
            voiceEngine.onTrimMemory(level)
        }
    }

    override fun onLowMemory() {
        super.onLowMemory()
        if (::voiceEngine.isInitialized) {
            voiceEngine.onTrimMemory(ComponentCallbacks2.TRIM_MEMORY_RUNNING_CRITICAL)
        }
    }

    override fun onDestroy() {
        if (::voiceEngine.isInitialized) {
            voiceEngine.releaseNowAsync()
        }
        clipboardMgr.unregister()
        super.onDestroy()
    }

    override fun onCreateInputView(): View {
        applyThemePalette()
        panelMode = PanelMode.ALPHA_26
        val root = buildRootKeyboardView()
        root.post { syncImmersiveNavigationBar() }
        return root
    }

    override fun onStartInputView(info: EditorInfo?, restarting: Boolean) {
        super.onStartInputView(info, restarting)
        val oldDark = isDarkTheme
        applyThemePalette()
        bodyFrame?.post { syncImmersiveNavigationBar() }
        clipboardMgr.captureLatestClip()
        isSessionIncognito = ContextualLexiconIntelligence.isSensitiveEditor(info, false)
        cachedEditorContextValid = false
        lexicon.ensureHealthyOrReloadAsync {
            mainHandler.post { refreshCandidates(updateEditorComposing = false) }
        }
        voiceEngine.prewarmAsync(prefs)

        val newPkg = info?.packageName.orEmpty()
        val newFieldId = info?.fieldId ?: -1
        val sameFieldRestart = restarting && newPkg == activeEditorPackage && newFieldId == activeEditorFieldId
        activeEditorPackage = newPkg
        activeEditorFieldId = newFieldId

        val activeVoiceSession = (::voiceEngine.isInitialized && voiceEngine.isCurrentlyRecording()) ||
            isSpaceHoldDictating || isVoiceStreamingComposing
        if (!restarting) {
            shiftState = ShiftState.LOWER
        }
        if (sameFieldRestart && activeVoiceSession) {
            // Keep live streaming voice composing & panel state completely intact across host restartInput!
        } else if (sameFieldRestart && composingBuffer.isNotEmpty()) {
            // Check whether host app (e.g. Send/Clear button) wiped the text externally; if our preedit is still present, keep composing intact!
            val snapshot = runCatching { currentInputConnection?.getTextBeforeCursor(64, 0)?.toString() }.getOrNull()
            if (snapshot.isNullOrEmpty()) {
                resetComposingSessionState(clearEditorComposing = false)
            }
        } else {
            resetComposingSessionState(clearEditorComposing = false)
            showPredictionsActive = false
            currentPredictions = emptyList()
            isVoiceStreamingComposing = false
            voiceAutoPrefixSpace = ""
            shiftState = ShiftState.LOWER
        }
        lastAutoSmartDotUptimeMs = 0L
        lastDismissedSmartDotUptimeMs = 0L
        cachedEditorContextValid = false
        lastAutoSmartCommaUptimeMs = 0L
        activeDirectEnToken = null
        dismissedDirectEnToken = null
        isCursorSelectActive = false
        isSymbolPanelLocked = false
        activeCandidateLengthFilter = 0
        LocalInputStats.resetTypingBoundary()

        val editorPolicy = if (prefs.autoIncognitoAndAppLang) {
            SmartQuoteAndContextHelper.evaluateEditorInfo(info)
        } else {
            SmartQuoteAndContextHelper.EditorSessionPolicy(isIncognitoNoLearning = false, preferInitialEnglishMode = false)
        }
        isSessionIncognito = editorPolicy.isIncognitoNoLearning
        if (!sameFieldRestart) {
            inlineAutofillStrip?.let { strip ->
                InlineAutofillController.clearStrip(strip) { hasActiveInlineAutofill = false }
            }
            if (prefs.autoIncognitoAndAppLang && editorPolicy.preferInitialEnglishMode) {
                inputLang = InputLang.PURE_EN
            }
        }

        val inputClass = (info?.inputType ?: 0) and InputType.TYPE_MASK_CLASS
        val targetMode = when {
            sameFieldRestart && activeVoiceSession && panelMode == PanelMode.VOICE -> PanelMode.VOICE
            inputClass == InputType.TYPE_CLASS_NUMBER || inputClass == InputType.TYPE_CLASS_PHONE -> PanelMode.NUMBER_SYM
            else -> PanelMode.ALPHA_26
        }

        val curUsesSemi = ShuangpinSchema.fromId(prefs.shuangpinSchemaId).usesSemicolonKey
        val metricsChanged = (lastBuiltChinDp != prefs.resolveBottomChinDp()) ||
            (lastBuiltFontTier != prefs.fontSizeTier) ||
            (lastBuiltHeightTier != prefs.keyboardHeightTier) ||
            (lastBuiltShowNumRow != prefs.showNumberRow) ||
            (lastBuiltUsesSemiKey != curUsesSemi)
        if (oldDark != isDarkTheme || bodyFrame == null || metricsChanged) {
            panelMode = targetMode
            rebuildAllViews()
        } else {
            if (panelMode != targetMode) {
                panelMode = targetMode
                renderActivePanel()
            } else if (panelMode == PanelMode.ALPHA_26) {
                updateQwertyKeyFacesInPlace()
            }
            refreshCandidates(updateEditorComposing = false)
        }
    }

    override fun onFinishInputView(finishingInput: Boolean) {
        // Safely finish composing span in-place WITHOUT deleting committed or in-progress text in Compose/WebView editors!
        if (isEditorComposingActive || isVoiceStreamingComposing) {
            runCatching { currentInputConnection?.finishComposingText() }
        }
        isEditorComposingActive = false
        activeEditorPreeditLen = 0
        activeEditorPreeditBeforeCursorLen = 0
        isVoiceStreamingComposing = false
        voiceAutoPrefixSpace = ""
        clearComposingBufferAndCursor()
        lastEditorSelStart = -1
        lastEditorSelEnd = -1
        sessionConsumedSyllables.clear()
        sessionChosenPieces.clear()
        showPredictionsActive = false
        isSpaceHoldDictating = false
        isCursorSelectActive = false
        isSymbolPanelLocked = false
        activeCandidateLengthFilter = 0
        lastAutoSmartDotUptimeMs = 0L
        lastDismissedSmartDotUptimeMs = 0L
        cachedEditorContextValid = false
        if (::candOverrides.isInitialized) candOverrides.dismissPopup()
        inlineAutofillStrip?.let { InlineAutofillController.clearStrip(it) { hasActiveInlineAutofill = false } }
        resetShiftAndCapsLock()
        LocalInputStats.resetTypingBoundary()
        super.onFinishInputView(finishingInput)
    }

    override fun onUpdateSelection(
        oldSelStart: Int,
        oldSelEnd: Int,
        newSelStart: Int,
        newSelEnd: Int,
        candidatesStart: Int,
        candidatesEnd: Int
    ) {
        super.onUpdateSelection(oldSelStart, oldSelEnd, newSelStart, newSelEnd, candidatesStart, candidatesEnd)
        if (newSelStart >= 0) lastEditorSelStart = newSelStart
        if (newSelEnd >= 0) lastEditorSelEnd = newSelEnd
        if (isVoiceStreamingComposing) return
        if (composingBuffer.isEmpty()) cachedEditorContextValid = false

        val now = SystemClock.uptimeMillis()
        val hasActiveEditorSpan = candidatesStart >= 0 && candidatesEnd > candidatesStart
        if (hasActiveEditorSpan) {
            lastComposingSpanStart = candidatesStart
        }

        if (composingBuffer.isNotEmpty() || isEditorComposingActive) {
            val isOwnProgrammaticEcho = (now - lastProgrammaticIcMutationUptimeMs) <= 115L
            if (hasActiveEditorSpan) {
                val cursorInsideComposingSpan = (newSelStart == newSelEnd) &&
                    (newSelStart in candidatesStart..candidatesEnd)
                if (cursorInsideComposingSpan) {
                    // User tapped directly onto an earlier letter inside the underlined Pinyin preedit!
                    // Keep composing span alive and sync `composingCursor` for in-place Backspace & letter insertion.
                    if (composingBuffer.isNotEmpty()) {
                        val raw = composingBuffer.toString()
                        val preedit = formatEditorComposingPreedit(raw)
                        val displayOffset = (newSelStart - candidatesStart).coerceIn(0, preedit.length)
                        activeEditorPreeditBeforeCursorLen = displayOffset
                        if (!isOwnProgrammaticEcho || newSelStart != lastProgrammaticComposingSel) {
                            composingCursor = preeditOffsetToRawCursor(raw, preedit, displayOffset)
                        }
                    }
                    return
                }
            }

            // Case 1: User tapped strictly OUTSIDE `[candidatesStart..candidatesEnd]` (or dragged a range selection)
            val cursorMovedStrictlyOutsideSpan = hasActiveEditorSpan &&
                !(newSelStart == newSelEnd && newSelStart in candidatesStart..candidatesEnd)
            // Case 2: Host app externally committed or cleared the input box (e.g. user tapped Send ↑ or Clear ×)
            val hostClearedComposingExternally = !hasActiveEditorSpan && !isOwnProgrammaticEcho

            if (cursorMovedStrictlyOutsideSpan || hostClearedComposingExternally) {
                if (hasActiveEditorSpan) {
                    // Commit underline in-place WITHOUT moving user's new cursor position!
                    lastProgrammaticIcMutationUptimeMs = now
                    runCatching { currentInputConnection?.finishComposingText() }
                }
                isEditorComposingActive = false
                activeEditorPreeditLen = 0
                activeEditorPreeditBeforeCursorLen = 0
                clearComposingBufferAndCursor()
                sessionConsumedSyllables.clear()
                sessionChosenPieces.clear()
                showPredictionsActive = false
                activeDirectEnToken = null
                dismissedDirectEnToken = null
                lastCommittedWord = null
                LocalInputStats.resetTypingBoundary()
                if (panelMode == PanelMode.CANDIDATE_GRID) {
                    panelMode = PanelMode.ALPHA_26
                    renderActivePanel()
                } else {
                    updateQwertyKeyFacesInPlace()
                }
                refreshCandidates(updateEditorComposing = false)
                return
            }
        } else if ((newSelStart != oldSelStart || newSelEnd != oldSelEnd) &&
            (now - lastProgrammaticIcMutationUptimeMs) > 85L
        ) {
            // Non-composing cursor jump or post-KEYCODE_DEL selection update: refresh direct-English spell bar & clear stale predictions
            if (showPredictionsActive || activeDirectEnToken != null || lastCommittedWord != null ||
                (inputLang == InputLang.PURE_EN && !prefs.englishWordMode)
            ) {
                showPredictionsActive = false
                lastCommittedWord = null
                dismissedDirectEnToken = null
                LocalInputStats.resetTypingBoundary()
                refreshCandidates(updateEditorComposing = false)
            }
        }
    }

    override fun onWindowHidden() {
        lastAutoSmartDotUptimeMs = 0L
        lastDismissedSmartDotUptimeMs = 0L
        cachedEditorContextValid = false
        if (::candOverrides.isInitialized) candOverrides.dismissPopup()
        resetShiftAndCapsLock()
        super.onWindowHidden()
    }

    private fun resetShiftAndCapsLock() {
        if (shiftState != ShiftState.LOWER) {
            shiftState = ShiftState.LOWER
            updateQwertyKeyFacesInPlace()
        }
    }

    /**
     * Colors the Xiaomi HyperOS bottom gesture-pill navigation bar identically to the keyboard surface
     * so there is ZERO white seam at the bottom of the screen!
     */
    @Suppress("DEPRECATION")
    private fun syncImmersiveNavigationBar() {
        runCatching {
            val w = window?.window ?: return@runCatching
            w.navigationBarColor = bgBoardColor
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                w.isNavigationBarContrastEnforced = false
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                val mask = WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS
                w.insetsController?.setSystemBarsAppearance(if (isDarkTheme) 0 else mask, mask)
            } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && !isDarkTheme) {
                w.decorView.systemUiVisibility = w.decorView.systemUiVisibility or View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR
            }
            Unit
        }
    }

    private fun clearComposingBufferAndCursor() {
        composingBuffer.clear()
        composingCursor = 0
        lastComposingSpanStart = -1
        lastProgrammaticComposingSel = -1
    }

    private fun insertIntoComposingAtCursor(token: String) {
        if (token.isEmpty()) return
        val idx = composingCursor.coerceIn(0, composingBuffer.length)
        composingBuffer.insert(idx, token)
        composingCursor = idx + token.length
    }

    private fun applyEditorComposingWithCursor(ic: InputConnection, raw: String, preeditDisplay: String) {
        val clampedRawCursor = composingCursor.coerceIn(0, raw.length)
        composingCursor = clampedRawCursor

        if (clampedRawCursor >= raw.length) {
            lastProgrammaticIcMutationUptimeMs = SystemClock.uptimeMillis()
            isEditorComposingActive = true
            activeEditorPreeditLen = preeditDisplay.length
            activeEditorPreeditBeforeCursorLen = preeditDisplay.length
            lastProgrammaticComposingSel = if (lastComposingSpanStart >= 0) {
                lastComposingSpanStart + preeditDisplay.length
            } else -1
            ic.setComposingText(preeditDisplay, 1)
            return
        }

        val displayOffset = rawCursorToPreeditOffset(raw, preeditDisplay, clampedRawCursor)
        if (displayOffset <= 0) {
            // `newCursorPosition = 0` natively places the caret at the exact left edge of the composing span
            // across BaseInputConnection, Jetpack Compose SetComposingTextCommand, and Chromium WebView!
            lastProgrammaticIcMutationUptimeMs = SystemClock.uptimeMillis()
            isEditorComposingActive = true
            activeEditorPreeditLen = preeditDisplay.length
            activeEditorPreeditBeforeCursorLen = 0
            lastProgrammaticComposingSel = if (lastComposingSpanStart >= 0) lastComposingSpanStart else -1
            ic.setComposingText(preeditDisplay, 0)
            return
        }

        // Resolve `spanStart` BEFORE `beginBatchEdit()` so Jetpack Compose's deferred RecordingInputConnection
        // batch queue never causes `getExtractedText()` to report an unflushed mid-span cursor!
        val wasAlreadyComposing = isEditorComposingActive
        val prevBeforeCursorLen = activeEditorPreeditBeforeCursorLen
        var spanStart = if (wasAlreadyComposing && lastComposingSpanStart >= 0) {
            lastComposingSpanStart
        } else -1

        if (spanStart < 0) {
            val ext = runCatching { ic.getExtractedText(ExtractedTextRequest(), 0) }.getOrNull()
            if (ext != null && ext.startOffset >= 0 && ext.selectionStart >= 0 && ext.selectionEnd >= 0) {
                val curAnchor = ext.startOffset + minOf(ext.selectionStart, ext.selectionEnd)
                val candSpanStart = if (wasAlreadyComposing) curAnchor - prevBeforeCursorLen else curAnchor
                if (candSpanStart >= 0) spanStart = candSpanStart
            }
        }
        if (spanStart < 0 && lastEditorSelStart >= 0) {
            val curAnchor = if (lastEditorSelEnd >= 0) minOf(lastEditorSelStart, lastEditorSelEnd) else lastEditorSelStart
            val candSpanStart = if (wasAlreadyComposing) curAnchor - prevBeforeCursorLen else curAnchor
            if (candSpanStart >= 0) spanStart = candSpanStart
        }
        if (spanStart < 0) {
            val beforeAll = runCatching { ic.getTextBeforeCursor(4096, 0)?.toString() }.getOrNull()
            if (beforeAll != null) {
                val candSpanStart = if (wasAlreadyComposing) beforeAll.length - prevBeforeCursorLen else beforeAll.length
                if (candSpanStart >= 0) spanStart = candSpanStart
            }
        }
        if (spanStart >= 0) {
            lastComposingSpanStart = spanStart
        }

        lastProgrammaticIcMutationUptimeMs = SystemClock.uptimeMillis()
        isEditorComposingActive = true
        activeEditorPreeditLen = preeditDisplay.length
        activeEditorPreeditBeforeCursorLen = displayOffset

        ic.beginBatchEdit()
        try {
            ic.setComposingText(preeditDisplay, 1)
            if (spanStart >= 0) {
                val targetSel = spanStart + displayOffset
                lastProgrammaticComposingSel = targetSel
                lastEditorSelStart = targetSel
                lastEditorSelEnd = targetSel
                ic.setSelection(targetSel, targetSel)
            }
        } finally {
            ic.endBatchEdit()
        }
    }

    internal fun moveComposingCursorBy(delta: Int): Boolean {
        if (composingBuffer.isEmpty() || delta == 0) return false
        val oldCur = composingCursor.coerceIn(0, composingBuffer.length)
        val newCur = (oldCur + delta).coerceIn(0, composingBuffer.length)
        if (newCur == oldCur) return false
        composingCursor = newCur
        val ic = currentInputConnection
        if (ic != null && !isVoiceStreamingComposing) {
            val raw = composingBuffer.toString()
            val preeditDisplay = formatEditorComposingPreedit(raw)
            applyEditorComposingWithCursor(ic, raw, preeditDisplay)
        }
        return true
    }

    private fun resetComposingSessionState(clearEditorComposing: Boolean) {
        clearComposingBufferAndCursor()
        sessionConsumedSyllables.clear()
        sessionChosenPieces.clear()
        if (isEditorComposingActive) {
            if (clearEditorComposing) {
                lastProgrammaticIcMutationUptimeMs = SystemClock.uptimeMillis()
                runCatching { currentInputConnection?.commitText("", 1) }
            }
            isEditorComposingActive = false
        }
        activeEditorPreeditLen = 0
        activeEditorPreeditBeforeCursorLen = 0
    }

    private fun applyThemePalette() {
        val nightFlags = resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK
        isDarkTheme = nightFlags == Configuration.UI_MODE_NIGHT_YES
        if (isDarkTheme) {
            bgBoardColor = Color.parseColor("#14161C")
            bgKeyAlpha = Color.parseColor("#2A2D39")
            bgKeyFunc = Color.parseColor("#1D2029")
            bgAccent = Color.parseColor("#3B82F6")
            bgAccentSoft = Color.parseColor("#1E3A8A")
            txtPrimary = Color.parseColor("#F3F4F6")
            txtSecondary = Color.parseColor("#949BA8")
        } else {
            bgBoardColor = Color.parseColor("#EFF1F5")
            bgKeyAlpha = Color.parseColor("#FFFFFF")
            bgKeyFunc = Color.parseColor("#DFE3EA")
            bgAccent = Color.parseColor("#2563EB")
            bgAccentSoft = Color.parseColor("#DBEAFE")
            txtPrimary = Color.parseColor("#1A1C20")
            txtSecondary = Color.parseColor("#6B7280")
        }
    }

    internal fun dp(v: Float): Int =
        TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v, resources.displayMetrics).toInt()

    private fun effectiveKeyFontScale(): Float = prefs.resolveFontScale() * (if (prefs.oneHandedMode != 0) 0.90f else 1.0f)

    internal fun scaledSp(v: Float): Float = v * effectiveKeyFontScale()

    internal fun maybeTraditional(text: String): String =
        if (prefs.traditionalChinese && inputLang == InputLang.BILINGUAL_CN_EN) {
            TraditionalChineseConverter.toTraditional(text)
        } else text

    internal fun panelBorderColor(): Int =
        if (isDarkTheme) Color.parseColor("#2E333D") else Color.parseColor("#E1E5EC")

    internal fun isBilingualChineseActive(): Boolean = (inputLang == InputLang.BILINGUAL_CN_EN)

    internal fun isPairedAutoCenterSymbol(sym: String): Boolean = sym in PAIRED_AUTO_CENTER_SYMBOLS

    internal fun symbolCategoriesForDrawer(): List<EmojiAndKaomojiSuite.ItemCategory> =
        SYMBOL_CATEGORIES.mapIndexed { i, c ->
            EmojiAndKaomojiSuite.ItemCategory("sym_$i", c.title, c.columns, c.items)
        }

    internal fun roundedBg(
        fillColor: Int,
        radiusDp: Float = 8.5f,
        strokeColor: Int = Color.TRANSPARENT,
        strokeDp: Float = 0.85f
    ): GradientDrawable =
        GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = dp(radiusDp).toFloat()
            setColor(fillColor)
            if (Color.alpha(strokeColor) > 0) {
                setStroke(dp(strokeDp).coerceAtLeast(1), strokeColor)
            }
        }

    internal fun pressableSurfaceBg(
        normalColor: Int,
        radiusDp: Float = 10.5f,
        strokeColor: Int = Color.TRANSPARENT
    ): StateListDrawable {
        val pressedColor = when {
            Color.alpha(normalColor) == 0 ->
                if (isDarkTheme) Color.parseColor("#2A303B") else Color.parseColor("#E3E8F0")
            normalColor == bgAccent ->
                if (isDarkTheme) Color.parseColor("#1D4ED8") else Color.parseColor("#1E40AF")
            else -> {
                val delta = if (isDarkTheme) 22 else -16
                Color.argb(
                    Color.alpha(normalColor),
                    (Color.red(normalColor) + delta).coerceIn(0, 255),
                    (Color.green(normalColor) + delta).coerceIn(0, 255),
                    (Color.blue(normalColor) + delta).coerceIn(0, 255)
                )
            }
        }
        return StateListDrawable().apply {
            addState(intArrayOf(android.R.attr.state_pressed), roundedBg(pressedColor, radiusDp, strokeColor))
            addState(intArrayOf(), roundedBg(normalColor, radiusDp, strokeColor))
        }
    }

    internal fun makeHeaderPillButton(
        label: String,
        accent: Boolean = false,
        onClick: () -> Unit
    ): TextView = TextView(this).apply {
        text = label
        gravity = Gravity.CENTER
        typeface = boldMediumTypeface
        setTextColor(if (accent) bgAccent else txtPrimary)
        setTextSize(TypedValue.COMPLEX_UNIT_SP, scaledSp(12.2f))
        val fill = if (accent) bgAccentSoft else bgKeyFunc
        val stroke = if (accent) Color.TRANSPARENT else panelBorderColor()
        background = pressableSurfaceBg(fill, radiusDp = 100f, strokeColor = stroke)
        setPadding(dp(10.5f), dp(4.5f), dp(10.5f), dp(4.5f))
        layoutParams = LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT,
            ViewGroup.LayoutParams.WRAP_CONTENT
        )
        setOnClickListener {
            vibrateTick()
            onClick()
        }
    }

    /**
     * Zero-blocking async haptic tick: dispatches pre-cached VibrationEffect on a background thread
     * so rapid typing on the UI thread experiences 0.0ms Binder IPC latency!
     */
    internal fun vibrateTick(
        strong: Boolean = false,
        kindOverride: LinearMotorHaptics.HapticKind? = null,
        sourceView: View? = null
    ) {
        val tier = prefs.hapticTier
        if (tier <= LinearMotorHaptics.TIER_OFF) return
        val kind = kindOverride ?: if (strong) {
            LinearMotorHaptics.HapticKind.ACTION_STRONG
        } else {
            LinearMotorHaptics.HapticKind.KEY_TAP
        }
        LinearMotorHaptics.perform(this, sourceView ?: bodyFrame, kind, tier)
    }

    private fun handleOneHandedSwipe(swipedLeft: Boolean) {
        val cur = prefs.oneHandedMode
        val next = when (cur) {
            0 -> if (swipedLeft) 1 else 2
            1 -> if (!swipedLeft) 0 else 1
            2 -> if (swipedLeft) 0 else 2
            else -> 0
        }
        if (next != cur) {
            prefs.oneHandedMode = next
            vibrateTick(strong = true)
            rebuildAllViews()
        }
    }

    internal fun cycleOneHandedModeFromButton() {
        prefs.oneHandedMode = when (prefs.oneHandedMode) {
            0 -> 2
            2 -> 1
            else -> 0
        }
        vibrateTick(strong = true)
        rebuildAllViews()
    }

    private fun isPointInsideView(rawX: Float, rawY: Float, target: View?): Boolean {
        if (target == null || !target.isShown) return false
        val loc = IntArray(2)
        target.getLocationOnScreen(loc)
        return rawX >= loc[0] && rawX <= loc[0] + target.width &&
            rawY >= loc[1] && rawY <= loc[1] + target.height
    }

    private enum class HorizontalGestureMode {
        NONE,
        CURSOR_SCRUB,
        ONE_HANDED
    }

    /**
     * Velocity-Gated Dual Horizontal Gesture Controller on the 26-Key Keyboard (`v2.4.0`):
     * - **Slow / controlled horizontal glide** (`< ~750 dp/s` or sustained >=75ms drag, >=16.5dp):
     *   Smoothly scrubs the editor cursor character-by-character across the entire 26-key grid with linear-motor ticks!
     * - **Fast horizontal flick** (`>= ~760 dp/s` within <=225ms, >=48dp full / >=38dp one-handed):
     *   Switches into Left / Right One-Handed Mode (`左快滑 -> 靠左单手`, `右快滑 -> 靠右单手` / 恢复全宽)!
     * - Never interferes with two-thumb rollover typing (`pointerCount > 1`), swipe-up key symbols, or key long-presses.
     */
    private inner class OneHandedSwipeLayout(ctx: Context) : LinearLayout(ctx) {
        private var downX = 0f
        private var downY = 0f
        private var downTimeMs = 0L
        private var maxAbsDxDpBeforeHold = 0f
        private var lastCursorStepX = 0f
        private var excludedTouch = false
        private var gestureMode = HorizontalGestureMode.NONE
        private var velocityTracker: VelocityTracker? = null

        init {
            isMotionEventSplittingEnabled = true
        }

        private fun trackRawVelocity(ev: MotionEvent) {
            val vt = velocityTracker ?: VelocityTracker.obtain().also { velocityTracker = it }
            val rawEv = MotionEvent.obtain(ev)
            rawEv.setLocation(ev.rawX, ev.rawY)
            vt.addMovement(rawEv)
            rawEv.recycle()
        }

        private fun recycleTracker() {
            velocityTracker?.recycle()
            velocityTracker = null
        }

        override fun onInterceptTouchEvent(ev: MotionEvent): Boolean {
            if (ev.pointerCount > 1) {
                // Multi-thumb fast typing: NEVER intercept multi-touch events!
                excludedTouch = true
                gestureMode = HorizontalGestureMode.NONE
                recycleTracker()
                return false
            }
            when (ev.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    recycleTracker()
                    downX = ev.rawX
                    downY = ev.rawY
                    downTimeMs = ev.eventTime
                    maxAbsDxDpBeforeHold = 0f
                    gestureMode = HorizontalGestureMode.NONE
                    val insideBody = isPointInsideView(downX, downY, bodyFrame)
                    val onSpace = isPointInsideView(downX, downY, spaceBarView)
                    val onBackspace = isPointInsideView(downX, downY, backspaceKeyView)
                    excludedTouch = !insideBody || onSpace || onBackspace || isSpaceHoldDictating ||
                        panelMode != PanelMode.ALPHA_26
                    if (!excludedTouch) {
                        trackRawVelocity(ev)
                    }
                }
                MotionEvent.ACTION_POINTER_DOWN -> {
                    excludedTouch = true
                    gestureMode = HorizontalGestureMode.NONE
                    recycleTracker()
                }
                MotionEvent.ACTION_MOVE -> {
                    if (excludedTouch) return false
                    if (gestureMode != HorizontalGestureMode.NONE) return true

                    trackRawVelocity(ev)
                    val density = resources.displayMetrics.density.coerceAtLeast(1f)
                    val dxPx = ev.rawX - downX
                    val dyPx = ev.rawY - downY
                    val absDxDp = abs(dxPx) / density
                    val dtMs = (ev.eventTime - downTimeMs).coerceAtLeast(10L)

                    if (dtMs <= 310L && absDxDp > maxAbsDxDpBeforeHold) {
                        maxAbsDxDpBeforeHold = absDxDp
                    }
                    // Stationary hold (>320ms without moving 10dp) belongs to key long-press symbol
                    if (dtMs > 320L && maxAbsDxDpBeforeHold < 10f) {
                        excludedTouch = true
                        recycleTracker()
                        return false
                    }
                    // Upward swipe belongs to key top-right secondary symbol
                    if (dyPx < -dp(10.5f) && abs(dyPx) >= abs(dxPx) * 0.85f) {
                        excludedTouch = true
                        recycleTracker()
                        return false
                    }

                    if (absDxDp >= 16.5f && abs(dxPx) > 1.80f * abs(dyPx)) {
                        val vt = velocityTracker
                        vt?.computeCurrentVelocity(1000)
                        val instVxDp = if (vt != null) abs(vt.xVelocity) / density else 0f
                        val chordVxDp = absDxDp * 1000f / dtMs.toFloat()
                        val peakVxDp = maxOf(instVxDp, chordVxDp)
                        val fastMinDxDp = if (prefs.oneHandedMode != 0) 38f else 48f

                        // 1. High-velocity horizontal flick -> Switch Left / Right One-Handed Mode
                        if (absDxDp >= fastMinDxDp && dtMs <= 225L && chordVxDp >= 600f && peakVxDp >= 760f) {
                            gestureMode = HorizontalGestureMode.ONE_HANDED
                            recycleTracker()
                            handleOneHandedSwipe(swipedLeft = dxPx < 0f)
                            return true
                        }

                        // 2. Slow / controlled horizontal glide -> Smooth Cursor Scrubbing
                        if (dtMs >= 75L || (chordVxDp < 580f && peakVxDp < 720f) || absDxDp >= fastMinDxDp) {
                            gestureMode = HorizontalGestureMode.CURSOR_SCRUB
                            lastCursorStepX = ev.rawX
                            val step0 = if (dxPx < 0f) -1 else 1
                            val moved = if (composingBuffer.isNotEmpty()) {
                                moveComposingCursorBy(step0)
                            } else {
                                moveCursorBy(step0, select = false)
                            }
                            if (moved) {
                                vibrateTick(kindOverride = LinearMotorHaptics.HapticKind.CURSOR_TICK)
                            }
                            return true
                        }
                    }
                }
                MotionEvent.ACTION_UP -> {
                    if (!excludedTouch && gestureMode == HorizontalGestureMode.NONE) {
                        trackRawVelocity(ev)
                        val density = resources.displayMetrics.density.coerceAtLeast(1f)
                        val dxPx = ev.rawX - downX
                        val dyPx = ev.rawY - downY
                        val absDxDp = abs(dxPx) / density
                        val dtMs = (ev.eventTime - downTimeMs).coerceAtLeast(10L)
                        val vt = velocityTracker
                        vt?.computeCurrentVelocity(1000)
                        val instVxDp = if (vt != null) abs(vt.xVelocity) / density else 0f
                        val chordVxDp = absDxDp * 1000f / dtMs.toFloat()
                        val peakVxDp = maxOf(instVxDp, chordVxDp)
                        recycleTracker()
                        if (absDxDp >= 36f && dtMs <= 165L && abs(dxPx) > 2.1f * abs(dyPx) &&
                            chordVxDp >= 620f && peakVxDp >= 800f
                        ) {
                            gestureMode = HorizontalGestureMode.ONE_HANDED
                            handleOneHandedSwipe(swipedLeft = dxPx < 0f)
                            return true
                        }
                    }
                    recycleTracker()
                }
                MotionEvent.ACTION_CANCEL -> {
                    gestureMode = HorizontalGestureMode.NONE
                    recycleTracker()
                }
            }
            return false
        }

        override fun onTouchEvent(event: MotionEvent): Boolean {
            when (event.actionMasked) {
                MotionEvent.ACTION_MOVE -> {
                    if (gestureMode == HorizontalGestureMode.CURSOR_SCRUB) {
                        val stepPx = dp(11.5f).toFloat().coerceAtLeast(1f)
                        val deltaSteps = ((event.rawX - lastCursorStepX) / stepPx).toInt()
                        if (deltaSteps != 0) {
                            val moved = if (composingBuffer.isNotEmpty()) {
                                moveComposingCursorBy(deltaSteps)
                            } else {
                                moveCursorBy(deltaSteps, select = false)
                            }
                            if (moved) {
                                vibrateTick(kindOverride = LinearMotorHaptics.HapticKind.CURSOR_TICK)
                            }
                            lastCursorStepX += deltaSteps * stepPx
                        }
                    }
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    gestureMode = HorizontalGestureMode.NONE
                    recycleTracker()
                }
            }
            return true
        }
    }

    private inner class OneHandedRestoreGutterView(
        ctx: Context,
        private val pointsRight: Boolean
    ) : View(ctx) {
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeCap = Paint.Cap.ROUND
            strokeJoin = Paint.Join.ROUND
            strokeWidth = dp(2.2f).toFloat()
        }
        private val pillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
        private val path = Path()

        override fun onDraw(canvas: Canvas) {
            super.onDraw(canvas)
            val cx = width / 2f
            val cy = height / 2f
            val pillW = dp(30f).toFloat()
            val pillH = dp(58f).toFloat()
            pillPaint.color = if (isDarkTheme) Color.parseColor("#1F232E") else Color.parseColor("#E3E7EF")
            canvas.drawRoundRect(cx - pillW / 2f, cy - pillH / 2f, cx + pillW / 2f, cy + pillH / 2f, pillW / 2f, pillW / 2f, pillPaint)

            paint.color = txtSecondary
            val r = dp(5.8f).toFloat()
            val dir = if (pointsRight) 1f else -1f
            path.reset()
            path.moveTo(cx - dir * r * 0.55f, cy - r)
            path.lineTo(cx + dir * r * 0.55f, cy)
            path.lineTo(cx - dir * r * 0.55f, cy + r)
            canvas.drawPath(path, paint)
        }
    }

    private fun buildRootKeyboardView(): View {
        lastBuiltChinDp = prefs.resolveBottomChinDp()
        lastBuiltFontTier = prefs.fontSizeTier
        lastBuiltHeightTier = prefs.keyboardHeightTier
        lastBuiltShowNumRow = prefs.showNumberRow
        lastBuiltUsesSemiKey = ShuangpinSchema.fromId(prefs.shuangpinSchemaId).usesSemicolonKey
        syncImmersiveNavigationBar()
        val screenWidthDp = resources.configuration.screenWidthDp
        val ohMode = prefs.oneHandedMode
        val padLeft = when {
            ohMode == 2 -> 0
            ohMode == 1 -> dp(1.5f)
            prefs.foldableCenteredMode && screenWidthDp >= 600 -> dp(((screenWidthDp - 520) / 2f).coerceAtLeast(16f))
            else -> dp(3f)
        }
        val padRight = when {
            ohMode == 1 -> 0
            ohMode == 2 -> dp(1.5f)
            prefs.foldableCenteredMode && screenWidthDp >= 600 -> dp(((screenWidthDp - 520) / 2f).coerceAtLeast(16f))
            else -> dp(3f)
        }

        val topBarH = dp(prefs.resolveTopBarHeightDp() * (if (ohMode != 0) 0.94f else 1.0f))
        val bodyH = dp(prefs.resolveKeyboardHeightDp() * (if (ohMode != 0) 0.94f else 1.0f))
        val chinH = dp(prefs.resolveBottomChinDp())
        val totalGutterH = topBarH + bodyH + chinH

        val baseBotPad = dp(0.5f)
        val outer = OneHandedSwipeLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            clipChildren = false
            clipToPadding = false
            setBackgroundColor(bgBoardColor)
            layoutParams = ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
            setPadding(padLeft, dp(2.5f), padRight, baseBotPad)
            // Universal Android 8.0–16 (Pixel/Samsung/ColorOS/OriginOS/MagicOS/HyperOS) bottom inset & corner radius adaptation:
            setOnApplyWindowInsetsListener { v, insets ->
                val navBottomPx = if (!prefs.hyperOsBottomInsetFix) {
                    0
                } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                    insets.getInsets(WindowInsets.Type.navigationBars()).bottom
                } else {
                    @Suppress("DEPRECATION")
                    insets.systemWindowInsetBottom
                }
                val wantBot = baseBotPad + navBottomPx.coerceIn(0, dp(64f))
                if (v.paddingBottom != wantBot) {
                    v.setPadding(padLeft, dp(2.5f), padRight, wantBot)
                }
                val screenCornerDp = if (chinH > dp(10f) || navBottomPx >= dp(36f)) {
                    11.5f
                } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                    val rc = insets.getRoundedCorner(RoundedCorner.POSITION_BOTTOM_LEFT)?.radius ?: 0
                    if (rc > 0) (rc / resources.displayMetrics.density * 0.78f).coerceIn(11.5f, 28.5f) else 28.5f
                } else {
                    24f
                }
                // Only apply large screen-bezel corner radius to the key actually touching the physical screen corner!
                val leftKeyCorner = if (ohMode == 2) 11.5f else screenCornerDp
                val rightKeyCorner = if (ohMode == 1) 11.5f else screenCornerDp
                fKeyView?.let { fk ->
                    if (fk.bottomLeftRadiusDp != leftKeyCorner) {
                        fk.bottomLeftRadiusDp = leftKeyCorner
                        fk.invalidate()
                    }
                }
                enterKeyView?.let { ek ->
                    if (ek.bottomRightRadiusDp != rightKeyCorner) {
                        ek.bottomRightRadiusDp = rightKeyCorner
                        ek.invalidate()
                    }
                }
                insets
            }
        }

        // Compact 70% One-Handed width (30% side gutter, uncapped up to 165dp so wide phones squeeze over decisively!)
        val oneHandGutterPx = dp((screenWidthDp * 0.30f).coerceIn(108f, 165f))
        if (ohMode == 2) {
            val gutterW = oneHandGutterPx
            outer.addView(OneHandedRestoreGutterView(this, pointsRight = false).apply {
                layoutParams = LinearLayout.LayoutParams(gutterW, totalGutterH)
                setOnClickListener {
                    prefs.oneHandedMode = 0
                    vibrateTick(strong = true)
                    rebuildAllViews()
                }
            })
        }

        val keyboardColumn = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            clipChildren = false
            clipToPadding = false
            isMotionEventSplittingEnabled = true
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }

        val topBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(6f), dp(1f), dp(6f), dp(1f))
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, topBarH)
        }

        predToolboxBtn = ToolbarIconView(
            context = this,
            icon = ToolbarIconView.Icon.GRID_TOOLBOX,
            isActive = panelMode == PanelMode.TOOLBOX,
            isDarkTheme = isDarkTheme
        ) {
            vibrateTick()
            commitFirstCandidateIfComposing()
            showPredictionsActive = false
            dismissedDirectEnToken = activeDirectEnToken
            panelMode = if (panelMode == PanelMode.TOOLBOX) PanelMode.ALPHA_26 else PanelMode.TOOLBOX
            renderActivePanel()
            refreshCandidates(updateEditorComposing = false)
        }.apply {
            visibility = View.GONE
            layoutParams = LinearLayout.LayoutParams(dp(38f), dp(36f)).apply { marginEnd = dp(2f) }
        }
        topBar.addView(predToolboxBtn)

        voiceInlineBanner = TextView(this).apply {
            setTextColor(bgAccent)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, scaledSp(14.5f))
            typeface = Typeface.DEFAULT_BOLD
            visibility = View.GONE
            setPadding(dp(8f), 0, dp(8f), 0)
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }
        topBar.addView(voiceInlineBanner)

        // Android 11+ Native Inline Autofill Strip (Bitwarden / 1Password / Passkeys / System OTP)
        val afStrip = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            visibility = View.GONE
        }
        inlineAutofillStrip = afStrip
        inlineAutofillScroll = HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
            visibility = View.GONE
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f)
            addView(afStrip)
        }
        topBar.addView(inlineAutofillScroll)

        // Smart 3-Minute OTP Verification Code 1-Tap Quick-Fill Chip
        otpQuickChipView = TextView(this).apply {
            gravity = Gravity.CENTER_VERTICAL
            setTextColor(bgAccent)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, scaledSp(13.5f))
            typeface = Typeface.DEFAULT_BOLD
            background = roundedBg(bgAccentSoft, 14f)
            setPadding(dp(12f), dp(5f), dp(12f), dp(5f))
            visibility = View.GONE
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginStart = dp(4f)
                marginEnd = dp(4f)
            }
        }
        topBar.addView(otpQuickChipView)

        // Pre-allocated 16-chip candidate pool (ZERO View allocations per keystroke!)
        candidateScrollView = HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
            visibility = View.GONE
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f)
        }
        val strip = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        candidateChipPool.clear()
        for (i in 0 until CHIP_POOL_SIZE) {
            val tv = TextView(this).apply {
                gravity = Gravity.CENTER
                visibility = View.GONE
                setPadding(dp(13f), dp(4f), dp(13f), dp(4f))
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                    ViewGroup.LayoutParams.MATCH_PARENT
                )
            }
            val slot = PooledChipSlot(tv)
            tv.setOnClickListener {
                vibrateTick(sourceView = it)
                slot.action?.invoke()
            }
            tv.setOnLongClickListener { v ->
                slot.longPressAction?.invoke(v) ?: false
            }
            candidateChipPool.add(slot)
            strip.addView(tv)
        }
        candidateStripLayout = strip
        candidateScrollView?.addView(strip)
        topBar.addView(candidateScrollView)

        predCloseBtn = ToolbarIconView(
            context = this,
            icon = ToolbarIconView.Icon.CLOSE_X,
            isActive = false,
            isDarkTheme = isDarkTheme
        ) {
            vibrateTick()
            showPredictionsActive = false
            dismissedDirectEnToken = activeDirectEnToken
            refreshCandidates(updateEditorComposing = false)
        }.apply {
            visibility = View.GONE
            layoutParams = LinearLayout.LayoutParams(dp(36f), dp(34f)).apply { marginStart = dp(2f) }
        }
        topBar.addView(predCloseBtn)

        expandCandBtn = object : View(this) {
            private val chevronPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                style = Paint.Style.STROKE
                strokeCap = Paint.Cap.ROUND
                strokeJoin = Paint.Join.ROUND
                strokeWidth = 2.15f * resources.displayMetrics.density
            }
            override fun onDraw(canvas: Canvas) {
                super.onDraw(canvas)
                val expanded = panelMode == PanelMode.CANDIDATE_GRID
                chevronPaint.color = if (expanded) bgAccent else txtSecondary
                val cx = width / 2f
                val cy = height / 2f
                val dx = 5.2f * resources.displayMetrics.density
                val dy = 2.8f * resources.displayMetrics.density
                val path = Path()
                if (expanded) {
                    path.moveTo(cx - dx, cy + dy)
                    path.lineTo(cx, cy - dy)
                    path.lineTo(cx + dx, cy + dy)
                } else {
                    path.moveTo(cx - dx, cy - dy)
                    path.lineTo(cx, cy + dy)
                    path.lineTo(cx + dx, cy - dy)
                }
                canvas.drawPath(path, chevronPaint)
            }
        }.apply {
            background = roundedBg(bgKeyFunc, 11f)
            visibility = View.GONE
            contentDescription = "展开候选词"
            layoutParams = LinearLayout.LayoutParams(dp(38f), dp(32f)).apply { marginStart = dp(4f) }
            setOnClickListener {
                vibrateTick()
                panelMode = if (panelMode == PanelMode.CANDIDATE_GRID) PanelMode.ALPHA_26 else PanelMode.CANDIDATE_GRID
                invalidate()
                renderActivePanel()
            }
        }
        topBar.addView(expandCandBtn)

        // Streamlined Non-Redundant 4-Icon Vector Toolbar
        toolbarContainer = buildStreamlined4IconToolbar()
        topBar.addView(toolbarContainer)
        keyboardColumn.addView(topBar)

        bodyFrame = FrameLayout(this).apply {
            clipChildren = false
            clipToPadding = false
            isMotionEventSplittingEnabled = true
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                bodyH
            )
        }
        keyboardColumn.addView(bodyFrame)

        if (chinH > 0) {
            keyboardColumn.addView(buildFullScreenBottomChin(chinH))
        }

        outer.addView(keyboardColumn)

        if (ohMode == 1) {
            val gutterW = oneHandGutterPx
            outer.addView(OneHandedRestoreGutterView(this, pointsRight = true).apply {
                layoutParams = LinearLayout.LayoutParams(gutterW, totalGutterH)
                setOnClickListener {
                    prefs.oneHandedMode = 0
                    vibrateTick(strong = true)
                    rebuildAllViews()
                }
            })
        }

        renderActivePanel()
        refreshCandidates(updateEditorComposing = false)
        return outer
    }

    /**
     * Dedicated Full-Screen Gesture Ergonomic Bottom Bar (全面屏底部抬高防误触栏):
     * Raises Row 4 to natural thumb arc on Xiaomi 14 Pro and houses a subtle bottom-right keyboard collapse chevron!
     */
    private fun buildFullScreenBottomChin(chinHeightPx: Int): View {
        val chin = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(14f), 0, dp(10f), 0)
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, chinHeightPx)
        }

        // Left spacer (absorbs accidental palm touches cleanly)
        chin.addView(View(this).apply {
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f)
        })

        // Subtle Xiaomi HyperOS / iOS-style bottom-right keyboard collapse chevron (`⌄`)
        if (chinHeightPx >= dp(20f)) {
            chin.addView(ToolbarIconView(
                context = this,
                icon = ToolbarIconView.Icon.HIDE_KEYBOARD,
                isActive = false,
                isDarkTheme = isDarkTheme
            ) {
                vibrateTick()
                commitFirstCandidateIfComposing()
                resetShiftAndCapsLock()
                requestHideSelf(0)
            }.apply {
                alpha = 0.72f
                contentDescription = "收起键盘"
                layoutParams = LinearLayout.LayoutParams(dp(44f), minOf(chinHeightPx, dp(30f)))
            })
        }
        return chin
    }

    /**
     * Clean, Airy, Non-Redundant 4-Icon Top Vector Toolbar:
     * 1. `⊞` 百宝箱 (houses 常用语, 简繁转换, 单手切换, 键盘设置)
     * 2. `I↔` 光标编辑 (D-Pad cursor & select/copy/cut/paste)
     * 3. `📋` 剪贴板 (30-item clipboard history & pin)
     * 4. `🎙` 流式语音 (continuous hands-free voice dictation)
     */
    private fun buildStreamlined4IconToolbar(): LinearLayout {
        val bar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f)
        }

        fun addVectorBtn(icon: ToolbarIconView.Icon, active: Boolean, desc: String, onClick: () -> Unit) {
            val btn = ToolbarIconView(
                context = this,
                icon = icon,
                isActive = active,
                isDarkTheme = isDarkTheme
            ) {
                vibrateTick()
                onClick()
            }.apply {
                contentDescription = desc
                layoutParams = LinearLayout.LayoutParams(0, dp(38f), 1f)
            }
            bar.addView(btn)
        }

        addVectorBtn(
            ToolbarIconView.Icon.GRID_TOOLBOX,
            panelMode == PanelMode.TOOLBOX || panelMode == PanelMode.QUICK_PHRASE || panelMode == PanelMode.VOICE,
            "快捷控制"
        ) {
            commitFirstCandidateIfComposing()
            panelMode = if (panelMode == PanelMode.TOOLBOX) PanelMode.ALPHA_26 else PanelMode.TOOLBOX
            renderActivePanel()
            refreshToolbarActiveStates()
        }
        addVectorBtn(
            ToolbarIconView.Icon.EMOJI_SMILE,
            panelMode == PanelMode.EMOJI_SYM,
            "表情颜文字"
        ) {
            commitFirstCandidateIfComposing()
            if (panelMode == PanelMode.EMOJI_SYM) {
                panelMode = PanelMode.ALPHA_26
            } else {
                symDrawerMode = EmojiAndKaomojiSuite.getLastExpressiveMode(this)
                panelMode = PanelMode.EMOJI_SYM
            }
            renderActivePanel()
            refreshToolbarActiveStates()
        }
        addVectorBtn(ToolbarIconView.Icon.CLIPBOARD, panelMode == PanelMode.CLIPBOARD, "剪贴板") {
            commitFirstCandidateIfComposing()
            panelMode = if (panelMode == PanelMode.CLIPBOARD) PanelMode.ALPHA_26 else PanelMode.CLIPBOARD
            renderActivePanel()
            refreshToolbarActiveStates()
        }
        addVectorBtn(ToolbarIconView.Icon.CURSOR_EDIT, panelMode == PanelMode.CURSOR_EDIT, "光标编辑") {
            commitFirstCandidateIfComposing()
            panelMode = if (panelMode == PanelMode.CURSOR_EDIT) PanelMode.ALPHA_26 else PanelMode.CURSOR_EDIT
            renderActivePanel()
            refreshToolbarActiveStates()
        }

        // Rightmost 1-tap keyboard collapse chevron (`⌄`) — always accessible at top-right!
        val collapseBtn = ToolbarIconView(
            context = this,
            icon = ToolbarIconView.Icon.HIDE_KEYBOARD,
            isActive = false,
            isDarkTheme = isDarkTheme
        ) {
            vibrateTick()
            commitFirstCandidateIfComposing()
            resetShiftAndCapsLock()
            requestHideSelf(0)
        }.apply {
            contentDescription = "收起键盘"
            layoutParams = LinearLayout.LayoutParams(0, dp(38f), 0.78f)
        }
        bar.addView(collapseBtn)

        // Dynamic English Mode Capsule (`英·单字` vs `英·词语`): visible ONLY in English mode!
        val pill = TextView(this).apply {
            gravity = Gravity.CENTER
            setTextSize(TypedValue.COMPLEX_UNIT_SP, scaledSp(12f))
            typeface = Typeface.DEFAULT_BOLD
            setPadding(dp(10f), dp(5f), dp(10f), dp(5f))
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply {
                marginStart = dp(4f)
                marginEnd = dp(6f)
            }
            setOnClickListener {
                vibrateTick(strong = true)
                commitRawIfComposing()
                prefs.englishWordMode = !prefs.englishWordMode
                showPredictionsActive = false
                refreshEnModePillStyle()
                refreshCandidates(updateEditorComposing = false)
            }
        }
        enModeTogglePill = pill
        bar.addView(pill)
        refreshEnModePillStyle()

        return bar
    }

    private fun refreshEnModePillStyle() {
        val pill = enModeTogglePill ?: return
        if (inputLang != InputLang.PURE_EN) {
            if (pill.visibility != View.GONE) pill.visibility = View.GONE
            return
        }
        if (pill.visibility != View.VISIBLE) pill.visibility = View.VISIBLE
        if (prefs.englishWordMode) {
            pill.text = "英·词语"
            pill.setTextColor(bgAccent)
            pill.background = roundedBg(bgAccentSoft, 100f)
        } else {
            pill.text = "英·单字"
            pill.setTextColor(txtPrimary)
            pill.background = roundedBg(bgKeyFunc, 100f)
        }
    }

    private fun refreshToolbarActiveStates() {
        val bar = toolbarContainer ?: return
        if (bar.childCount >= 4) {
            (bar.getChildAt(0) as? ToolbarIconView)?.apply {
                isActive = panelMode == PanelMode.TOOLBOX || panelMode == PanelMode.QUICK_PHRASE || panelMode == PanelMode.VOICE
                invalidate()
            }
            (bar.getChildAt(1) as? ToolbarIconView)?.apply {
                isActive = panelMode == PanelMode.EMOJI_SYM
                invalidate()
            }
            (bar.getChildAt(2) as? ToolbarIconView)?.apply {
                isActive = panelMode == PanelMode.CLIPBOARD
                invalidate()
            }
            (bar.getChildAt(3) as? ToolbarIconView)?.apply {
                isActive = panelMode == PanelMode.CURSOR_EDIT
                invalidate()
            }
        }
    }

    internal fun rebuildAllViews() {
        setInputView(buildRootKeyboardView())
    }

    internal fun renderActivePanel() {
        val frame = bodyFrame ?: return
        frame.removeAllViews()
        spaceBarView = null
        backspaceKeyView = null
        shiftKeyView = null
        commaKeyView = null
        periodKeyView = null
        langKeyView = null
        fKeyView = null
        enterKeyView = null
        letterKeyBindings.clear()

        if (panelMode != PanelMode.SYMBOL_PANEL) {
            isSymbolPanelLocked = false
        }
        val child = when (panelMode) {
            PanelMode.ALPHA_26 -> buildHyperOsQwerty26Panel()
            PanelMode.CANDIDATE_GRID -> buildExpandedCandidateGridPanel()
            PanelMode.TOOLBOX -> buildQuickToolboxPanel()
            PanelMode.CURSOR_EDIT -> buildCursorEditPanel()
            PanelMode.QUICK_PHRASE -> buildQuickPhrasePanel()
            PanelMode.NUMBER_SYM -> buildNumberSymPanel()
            PanelMode.SYMBOL_PANEL -> buildSymbolLibraryPanelView()
            PanelMode.EMOJI_SYM -> buildEmojiSymPanel()
            PanelMode.CLIPBOARD -> buildClipboardPanel()
            PanelMode.VOICE -> buildVoiceDictationPanel()
        }
        frame.addView(child)
        refreshToolbarActiveStates()
    }

    /**
     * Updates all 26 letter keycaps, Shift/CapsLock badge, punctuation previews, language indicator,
     * and context-aware Enter key IN-PLACE (<0.08ms) with ZERO View destruction or layout stalls!
     */
    private fun updateQwertyKeyFacesInPlace() {
        if (panelMode != PanelMode.ALPHA_26 || letterKeyBindings.isEmpty()) return
        val isUpperActive = shiftState != ShiftState.LOWER
        val isCn = (inputLang == InputLang.BILINGUAL_CN_EN)

        for ((upper, kv) in letterKeyBindings) {
            val wantLabel = if (!isCn && !isUpperActive) upper.lowercase() else upper
            val wantSub = resolveKeySubSymbol(upper, isCn)
            if (kv.primaryText != wantLabel || kv.subText != wantSub || kv.swipePreviewSymbol != wantSub) {
                kv.primaryText = wantLabel
                kv.subText = wantSub
                kv.swipePreviewSymbol = wantSub
                kv.invalidate()
            }
        }

        val shiftVisual = when (shiftState) {
            ShiftState.LOWER -> HyperOsKeyCapView.ShiftVisualMode.LOWER
            ShiftState.SHIFT_ONCE -> HyperOsKeyCapView.ShiftVisualMode.SHIFT_ONCE
            ShiftState.CAPS_LOCK -> HyperOsKeyCapView.ShiftVisualMode.CAPS_LOCK
        }
        shiftKeyView?.let { sv ->
            if (sv.shiftMode != shiftVisual) {
                sv.shiftMode = shiftVisual
                sv.invalidate()
            }
        }

        commaKeyView?.let { cv ->
            val wantPrimary = if (isCn) "，" else ","
            val wantPreview = if (isCn) "," else "?"
            if (cv.primaryText != wantPrimary || cv.subText != wantPreview || cv.swipePreviewSymbol != wantPreview) {
                cv.primaryText = wantPrimary
                cv.subText = wantPreview
                cv.swipePreviewSymbol = wantPreview
                cv.invalidate()
            }
        }

        periodKeyView?.let { pv ->
            val wantPrimary = if (isCn) "。" else "."
            val wantPreview = if (isCn) "." else "!"
            if (pv.primaryText != wantPrimary || pv.subText != wantPreview || pv.swipePreviewSymbol != wantPreview) {
                pv.primaryText = wantPrimary
                pv.subText = wantPreview
                pv.swipePreviewSymbol = wantPreview
                pv.invalidate()
            }
        }

        langKeyView?.let { lv ->
            if (lv.isBilingualCnMode != isCn) {
                lv.isBilingualCnMode = isCn
                lv.invalidate()
            }
        }
        refreshEnModePillStyle()

        enterKeyView?.let { ev ->
            val (enterLabel, enterBlue) = resolveEnterActionAppearance()
            if (ev.actionEnterLabel != enterLabel || ev.isAccentFilledAction != enterBlue) {
                ev.actionEnterLabel = enterLabel
                ev.isAccentFilledAction = enterBlue
                ev.invalidate()
            }
        }
    }

    internal fun resolveEnterActionAppearance(): Pair<String, Boolean> {
        if (composingBuffer.isNotEmpty()) {
            return "" to false
        }
        val info = currentInputEditorInfo ?: return "" to false
        val noEnterAction = (info.imeOptions and EditorInfo.IME_FLAG_NO_ENTER_ACTION) != 0
        if (noEnterAction) return "" to false
        return when (info.imeOptions and EditorInfo.IME_MASK_ACTION) {
            EditorInfo.IME_ACTION_SEARCH -> "搜索" to true
            EditorInfo.IME_ACTION_SEND -> "发送" to true
            EditorInfo.IME_ACTION_GO -> "前往" to true
            EditorInfo.IME_ACTION_NEXT -> "下一项" to false
            EditorInfo.IME_ACTION_DONE -> "完成" to true
            else -> "" to false
        }
    }

    private fun buildHyperOsQwerty26Panel(): View {
        val fScale = prefs.resolveFontScale()
        letterKeyBindings.clear()

        val rows = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            clipChildren = false
            clipToPadding = false
            isMotionEventSplittingEnabled = true
            layoutParams = FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
            weightSum = if (prefs.showNumberRow) 4.86f else 4f
        }

        if (prefs.showNumberRow) {
            rows.addView(
                SmartQuoteAndContextHelper.buildDedicatedNumberRow(this, sideMarginDp = 1f) { digit ->
                    HyperOsKeyCapView(
                        context = this,
                        primaryText = digit,
                        fontScale = effectiveKeyFontScale() * 0.94f,
                        isFuncKey = false,
                        isDarkTheme = isDarkTheme,
                        onPressFeedback = { vibrateTick() },
                        onTap = { onNumberOrMathDigitTapped(digit) }
                    ).apply {
                        layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f)
                    }
                }
            )
        }

        // Row 1 (10.00f): 10 uniform 1.00f letter keys (`Q..P`)
        rows.addView(buildDualLabelAlphaRow(ROW1_KEYS, sideMarginDp = 1f))

        // Row 2 (10.00f): 0.50f edge-absorbing margin + 9 uniform 1.00f letter keys (`A..L`) + 0.50f edge-absorbing margin
        val usesSemiKey = ShuangpinSchema.fromId(prefs.shuangpinSchemaId).usesSemicolonKey
        if (usesSemiKey) {
            val row2WithSemi = buildDualLabelAlphaRow(ROW2_KEYS, sideMarginDp = 1f)
            row2WithSemi.addView(makeShuangpinSemicolonKey(weight = 1f))
            rows.addView(row2WithSemi)
        } else {
            val edgeWeight = if (prefs.oneHandedMode != 0) 0.36f else 0.50f
            val row2 = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                clipChildren = false
                clipToPadding = false
                isMotionEventSplittingEnabled = true
                layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f)
                setPadding(dp(1f), 0, dp(1f), 0)
            }
            // Left outer-edge touch absorber routes outer thumb taps into `A`
            row2.addView(View(this).apply {
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, edgeWeight)
                setOnClickListener {
                    vibrateTick()
                    onAlphaKey(if (shiftState != ShiftState.LOWER) "A" else "a")
                }
            })
            for ((upper, sub) in ROW2_KEYS) {
                row2.addView(makeDualLetterKey(upper, sub, weight = 1f))
            }
            // Right outer-edge touch absorber routes outer thumb taps into `L`
            row2.addView(View(this).apply {
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, edgeWeight)
                setOnClickListener {
                    vibrateTick()
                    onAlphaKey(if (shiftState != ShiftState.LOWER) "L" else "l")
                }
            })
            rows.addView(row2)
        }

        // Row 3 (10.00f): `[⇧ 1.38f] + [0.12f gap] + [Z..M 7x1.00f] + [0.12f gap] + [⌫ 1.38f]`
        // Keeps all 26 letters identical in width while isolating Shift & Backspace from accidental Z/M hits!
        val row3 = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            clipChildren = false
            clipToPadding = false
            isMotionEventSplittingEnabled = true
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f)
            setPadding(dp(1f), 0, dp(1f), 0)
        }

        val shiftVisual = when (shiftState) {
            ShiftState.LOWER -> HyperOsKeyCapView.ShiftVisualMode.LOWER
            ShiftState.SHIFT_ONCE -> HyperOsKeyCapView.ShiftVisualMode.SHIFT_ONCE
            ShiftState.CAPS_LOCK -> HyperOsKeyCapView.ShiftVisualMode.CAPS_LOCK
        }

        val sView = HyperOsKeyCapView(
            context = this,
            swipePreviewSymbol = "",
            iconType = HyperOsKeyCapView.IconType.SHIFT,
            shiftMode = shiftVisual,
            fontScale = fScale,
            isFuncKey = true,
            isDarkTheme = isDarkTheme,
            onPressFeedback = { vibrateTick(strong = shiftState == ShiftState.SHIFT_ONCE) },
            onTap = {
                val now = SystemClock.uptimeMillis()
                shiftState = when (shiftState) {
                    ShiftState.LOWER -> ShiftState.SHIFT_ONCE
                    ShiftState.SHIFT_ONCE -> if (now - lastShiftTapUptimeMs <= 360L) ShiftState.CAPS_LOCK else ShiftState.LOWER
                    ShiftState.CAPS_LOCK -> ShiftState.LOWER
                }
                lastShiftTapUptimeMs = now
                updateQwertyKeyFacesInPlace()
            },
            onSwipeUpOrHold = {
                vibrateTick(strong = true)
                shiftState = if (shiftState == ShiftState.CAPS_LOCK) ShiftState.LOWER else ShiftState.CAPS_LOCK
                updateQwertyKeyFacesInPlace()
            }
        ).apply {
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1.38f)
        }
        shiftKeyView = sView
        row3.addView(sView)
        row3.addView(View(this).apply {
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 0.12f)
        })

        for ((upper, sub) in ROW3_KEYS) {
            row3.addView(makeDualLetterKey(upper, sub, weight = 1f))
        }

        row3.addView(View(this).apply {
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 0.12f)
        })
        val bsKey = makeHyperOsBackspaceKey(weight = 1.38f)
        backspaceKeyView = bsKey
        row3.addView(bsKey)
        rows.addView(row3)

        val row4 = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            clipChildren = false
            clipToPadding = false
            isMotionEventSplittingEnabled = true
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f)
            setPadding(dp(1f), 0, dp(1f), 0)
        }

        val isCnInit = (inputLang == InputLang.BILINGUAL_CN_EN)

        // Row 4 (10.00f): `[符 1.18] [123 1.14] [， 1.26] [空格 2.86] [。 1.20] [中/英 1.06] [↵ 1.30]`
        // 1-Tap dedicated `符` -> Two-Column Symbol Library; 1-Tap dedicated `123` -> 9-Grid Split Numpad;
        // +26% wider plump Comma keycap with custom high-legibility vector Comma glyph!
        val fuKey = HyperOsKeyCapView(
            context = this,
            primaryText = "符",
            swipePreviewSymbol = "😊",
            fontScale = fScale,
            isFuncKey = true,
            isDarkTheme = isDarkTheme,
            bottomLeftRadiusDp = if (prefs.resolveBottomChinDp() > 10f || prefs.oneHandedMode == 2) 11.5f else 28.5f,
            onPressFeedback = { vibrateTick() },
            onTap = {
                commitFirstCandidateIfComposing()
                isSymbolPanelLocked = false
                panelMode = PanelMode.SYMBOL_PANEL
                renderActivePanel()
            },
            onSwipeUpOrHold = {
                vibrateTick(strong = true)
                commitFirstCandidateIfComposing()
                symDrawerMode = EmojiAndKaomojiSuite.getLastExpressiveMode(this)
                if (symDrawerMode == EmojiAndKaomojiSuite.DrawerMode.SYMBOLS) {
                    symDrawerMode = EmojiAndKaomojiSuite.DrawerMode.EMOJI
                }
                panelMode = PanelMode.EMOJI_SYM
                renderActivePanel()
            }
        ).apply {
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1.18f)
        }
        fKeyView = fuKey
        row4.addView(fuKey)

        row4.addView(
            HyperOsKeyCapView(
                context = this,
                primaryText = "123",
                fontScale = fScale,
                isFuncKey = true,
                isDarkTheme = isDarkTheme,
                onPressFeedback = { vibrateTick() },
                onTap = {
                    commitFirstCandidateIfComposing()
                    panelMode = PanelMode.NUMBER_SYM
                    renderActivePanel()
                }
            ).apply {
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1.14f)
            }
        )

        val commaSub = if (isCnInit) "," else "?"
        val cKey = HyperOsKeyCapView(
            context = this,
            primaryText = if (isCnInit) "，" else ",",
            subText = commaSub,
            swipePreviewSymbol = commaSub,
            fontScale = fScale,
            isFuncKey = false,
            isDarkTheme = isDarkTheme,
            onPressFeedback = { vibrateTick() },
            onTap = {
                onCommaKeyTapped()
            },
            onSwipeUpOrHold = {
                vibrateTick(strong = true)
                commitFirstCandidateIfComposing()
                showPredictionsActive = false
                commitDirectText(if (inputLang == InputLang.BILINGUAL_CN_EN) "," else "?", bypassAutoSpace = true)
                refreshCandidates(updateEditorComposing = false)
            }
        ).apply {
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1.26f)
        }
        commaKeyView = cKey
        row4.addView(cKey)

        val space = makeHyperOsSpaceBar(weight = 2.86f)
        spaceBarView = space
        row4.addView(space)

        val periodSub = if (isCnInit) "." else "!"
        val pKey = HyperOsKeyCapView(
            context = this,
            primaryText = if (isCnInit) "。" else ".",
            subText = periodSub,
            swipePreviewSymbol = periodSub,
            fontScale = fScale,
            isFuncKey = false,
            isDarkTheme = isDarkTheme,
            onPressFeedback = { vibrateTick() },
            onTap = {
                onPeriodKeyTapped()
            },
            onSwipeUpOrHold = {
                vibrateTick(strong = true)
                commitFirstCandidateIfComposing()
                showPredictionsActive = false
                commitDirectText(if (inputLang == InputLang.BILINGUAL_CN_EN) "." else "!", bypassAutoSpace = true)
                refreshCandidates(updateEditorComposing = false)
            }
        ).apply {
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1.20f)
        }
        periodKeyView = pKey
        row4.addView(pKey)

        val lKey = HyperOsKeyCapView(
            context = this,
            iconType = HyperOsKeyCapView.IconType.LANG_SWITCH,
            fontScale = fScale,
            isFuncKey = true,
            isDarkTheme = isDarkTheme,
            isBilingualCnMode = isCnInit,
            onPressFeedback = { vibrateTick() },
            onTap = {
                commitRawIfComposing()
                showPredictionsActive = false
                inputLang = if (inputLang == InputLang.BILINGUAL_CN_EN) InputLang.PURE_EN else InputLang.BILINGUAL_CN_EN
                if (shiftState == ShiftState.SHIFT_ONCE) {
                    shiftState = ShiftState.LOWER
                }
                updateQwertyKeyFacesInPlace()
                refreshCandidates(updateEditorComposing = false)
            }
        ).apply {
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1.06f)
        }
        langKeyView = lKey
        row4.addView(lKey)

        val (enterLabel, enterBlue) = resolveEnterActionAppearance()
        val eKey = HyperOsKeyCapView(
            context = this,
            iconType = HyperOsKeyCapView.IconType.RETURN_ARROW,
            actionEnterLabel = enterLabel,
            isAccentFilledAction = enterBlue,
            fontScale = fScale,
            isFuncKey = true,
            isDarkTheme = isDarkTheme,
            bottomRightRadiusDp = if (prefs.resolveBottomChinDp() > 10f || prefs.oneHandedMode == 1) 11.5f else 28.5f,
            onPressFeedback = { vibrateTick() },
            onTap = { onEnterPressed() }
        ).apply {
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1.30f)
        }
        enterKeyView = eKey
        row4.addView(eKey)

        rows.addView(row4)
        return rows
    }

    private fun buildDualLabelAlphaRow(keys: Array<Pair<String, String>>, sideMarginDp: Float): LinearLayout {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            clipChildren = false
            clipToPadding = false
            isMotionEventSplittingEnabled = true
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f)
            setPadding(dp(sideMarginDp), 0, dp(sideMarginDp), 0)
        }
        for ((upper, sub) in keys) {
            row.addView(makeDualLetterKey(upper, sub, weight = 1f))
        }
        return row
    }

    private fun makeDualLetterKey(upperLetter: String, @Suppress("UNUSED_PARAMETER") subSymbol: String, weight: Float): View {
        val isUpperActive = shiftState != ShiftState.LOWER
        val isCnInit = (inputLang == InputLang.BILINGUAL_CN_EN)
        val keycapLabel = if (!isCnInit && !isUpperActive) upperLetter.lowercase() else upperLetter
        val initSub = resolveKeySubSymbol(upperLetter, isCnInit)

        val keyView = HyperOsKeyCapView(
            context = this,
            primaryText = keycapLabel,
            subText = initSub,
            swipePreviewSymbol = initSub,
            fontScale = effectiveKeyFontScale(),
            isFuncKey = false,
            isDarkTheme = isDarkTheme,
            onPressFeedback = { vibrateTick() },
            onTap = {
                // Dynamically read live shiftState at tap moment (supports zero-rebuild Shift/CapsLock!)
                val charOut = if (shiftState != ShiftState.LOWER) upperLetter else upperLetter.lowercase()
                onAlphaKey(charOut)
            },
            onSwipeUpOrHold = {
                vibrateTick(strong = true)
                val isCn = (inputLang == InputLang.BILINGUAL_CN_EN)
                var liveSub = resolveKeySubSymbol(upperLetter, isCn)
                if (isActiveMathComposing() && liveSub.length == 1 && (liveSub[0].isDigit() || liveSub[0] in "+-*/%^()")) {
                    insertIntoComposingAtCursor(liveSub)
                    refreshCandidates(updateEditorComposing = true)
                } else if (isActiveMathComposing() && (liveSub == "（" || liveSub == "）")) {
                    insertIntoComposingAtCursor(if (liveSub == "（") "(" else ")")
                    refreshCandidates(updateEditorComposing = true)
                } else {
                    commitSmartOrFirstCandidateBeforePunct()
                    showPredictionsActive = false
                    if (isCn && prefs.smartAlternatingQuotes && (liveSub == "“" || liveSub == "”")) {
                        val before = runCatching { currentInputConnection?.getTextBeforeCursor(120, 0) }.getOrNull()
                        liveSub = SmartQuoteAndContextHelper.resolveNextChineseDoubleQuote(before)
                    } else if (isCn && prefs.smartHalfWidthPeriod && liveSub == "：") {
                        val ic = currentInputConnection
                        if (ic != null && shouldAutoOutputHalfWidthColon(ic)) {
                            liveSub = ":"
                        }
                    }
                    commitDirectText(liveSub, bypassAutoSpace = true)
                    refreshCandidates(updateEditorComposing = false)
                }
            }
        ).apply {
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, weight)
        }
        letterKeyBindings.add(upperLetter to keyView)
        return keyView
    }

    private fun isActiveMathComposing(): Boolean {
        if (!prefs.dynamicMacrosEnabled || composingBuffer.isEmpty()) return false
        val c0 = composingBuffer[0]
        return c0 == '=' || ((c0 == 'v' || c0 == 'V') && (composingBuffer.length == 1 || composingBuffer.any { it.isDigit() }))
    }

    internal fun onNumberOrMathDigitTapped(token: String) {
        if (isActiveMathComposing()) {
            insertIntoComposingAtCursor(token)
            refreshCandidates(updateEditorComposing = true)
            return
        }
        if (prefs.dynamicMacrosEnabled && composingBuffer.isEmpty() && token == "=" && inputLang == InputLang.BILINGUAL_CN_EN) {
            if (lastEditorSelStart >= 0) {
                lastComposingSpanStart = if (lastEditorSelEnd >= 0) minOf(lastEditorSelStart, lastEditorSelEnd) else lastEditorSelStart
            }
            insertIntoComposingAtCursor("=")
            refreshCandidates(updateEditorComposing = true)
            updateQwertyKeyFacesInPlace()
            return
        }
        commitSmartOrFirstCandidateBeforePunct()
        showPredictionsActive = false
        commitDirectText(token, bypassAutoSpace = true)
        refreshCandidates(updateEditorComposing = false)
    }

    private fun makeShuangpinSemicolonKey(weight: Float): View =
        HyperOsKeyCapView(
            context = this,
            primaryText = ";",
            subText = "ing",
            swipePreviewSymbol = "；",
            fontScale = effectiveKeyFontScale(),
            isFuncKey = false,
            isDarkTheme = isDarkTheme,
            onPressFeedback = { vibrateTick() },
            onTap = {
                val usesSemi = ShuangpinSchema.fromId(prefs.shuangpinSchemaId).usesSemicolonKey
                if (inputLang == InputLang.BILINGUAL_CN_EN && usesSemi && shiftState == ShiftState.LOWER) {
                    onAlphaKey(";")
                } else {
                    commitSmartOrFirstCandidateBeforePunct()
                    showPredictionsActive = false
                    commitDirectText(if (inputLang == InputLang.BILINGUAL_CN_EN) "；" else ";", bypassAutoSpace = true)
                    refreshCandidates(updateEditorComposing = false)
                }
            },
            onSwipeUpOrHold = {
                vibrateTick(strong = true)
                commitSmartOrFirstCandidateBeforePunct()
                showPredictionsActive = false
                commitDirectText("；", bypassAutoSpace = true)
                refreshCandidates(updateEditorComposing = false)
            }
        ).apply {
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, weight)
        }

    private fun makeHyperOsBackspaceKey(weight: Float): View {
        val key = HyperOsKeyCapView(
            context = this,
            iconType = HyperOsKeyCapView.IconType.BACKSPACE,
            fontScale = effectiveKeyFontScale(),
            isFuncKey = true,
            isDarkTheme = isDarkTheme
        ).apply {
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, weight)
        }

        var repeatTicks = 0
        var downX = 0f
        var swipeLeftConsumed = false
        val swipeClearThreshold = dp(26f).toFloat()

        val repeatTask = object : Runnable {
            override fun run() {
                if (swipeLeftConsumed) return
                repeatTicks++
                vibrateTick()
                onBackspacePressed()
                val nextDelay = if (repeatTicks > 7) 38L else 62L
                mainHandler.postDelayed(this, nextDelay)
            }
        }
        key.setOnTouchListener { v, ev ->
            when (ev.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    v.isPressed = true
                    v.invalidate()
                    downX = ev.rawX
                    repeatTicks = 0
                    swipeLeftConsumed = false
                    vibrateTick()
                    onBackspacePressed()
                    mainHandler.postDelayed(repeatTask, 330L)
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    if (!swipeLeftConsumed && (ev.rawX - downX) < -swipeClearThreshold) {
                        swipeLeftConsumed = true
                        mainHandler.removeCallbacks(repeatTask)
                        vibrateTick(strong = true)
                        if (composingBuffer.isNotEmpty()) {
                            resetComposingSessionState(clearEditorComposing = true)
                            refreshCandidates(updateEditorComposing = false)
                            updateQwertyKeyFacesInPlace()
                        } else {
                            deletePreviousTokenInEditor()
                        }
                    }
                    true
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    v.isPressed = false
                    v.invalidate()
                    mainHandler.removeCallbacks(repeatTask)
                    true
                }
                else -> false
            }
        }
        return key
    }

    private fun deletePreviousTokenInEditor() {
        val ic = currentInputConnection ?: return
        val before = runCatching { ic.getTextBeforeCursor(24, 0)?.toString() }.getOrNull().orEmpty()
        if (before.isEmpty()) {
            lastProgrammaticIcMutationUptimeMs = 0L
            sendDownUpKeyEvents(KeyEvent.KEYCODE_DEL)
            return
        }
        val last = before.last()
        if (last.isLetterOrDigit() && last.code < 128) {
            var idx = before.lastIndex
            while (idx >= 0 && before[idx].isLetterOrDigit() && before[idx].code < 128) idx--
            val delCount = (before.length - 1 - idx).coerceIn(1, 20)
            ic.deleteSurroundingText(delCount, 0)
            return
        }
        val delUnits = EmojiAndKaomojiSuite.computeLastGraphemeClusterLength(before)
        if (delUnits > 2) {
            ic.deleteSurroundingText(delUnits, 0)
        } else {
            lastProgrammaticIcMutationUptimeMs = 0L
            sendDownUpKeyEvents(KeyEvent.KEYCODE_DEL)
        }
    }

    private fun makeHyperOsSpaceBar(weight: Float): HyperOsKeyCapView {
        val spaceKey = HyperOsKeyCapView(
            context = this,
            iconType = HyperOsKeyCapView.IconType.SPACE_MIC,
            fontScale = effectiveKeyFontScale(),
            isFuncKey = false,
            isDarkTheme = isDarkTheme,
            isActiveHighlight = voiceEngine.canStartDictation(prefs)
        ).apply {
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, weight)
        }

        var downX = 0f
        var downY = 0f
        var lastStepX = 0f
        var draggedCursor = false
        var holdVoiceTriggered = false
        val dragStartSlopPx = dp(21f).toFloat()
        val stepPx = dp(11.5f).toFloat()

        val holdRunnable = Runnable {
            if (!draggedCursor) {
                holdVoiceTriggered = true
                if (!voiceEngine.canStartDictation(prefs)) {
                    vibrateTick()
                    showInlineStreamingBanner("尚未下载离线语音模型 · 点此打开轻言设置下载") {
                        hideInlineStreamingBanner()
                        runCatching {
                            startActivity(Intent(this, MainActivity::class.java).apply {
                                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                            })
                        }
                    }
                    mainHandler.postDelayed({
                        if (!isSpaceHoldDictating && !voiceEngine.isCurrentlyRecording()) {
                            hideInlineStreamingBanner()
                        }
                    }, 3800L)
                } else {
                    isSpaceHoldDictating = true
                    spaceKey.isVoiceRecordingActive = true
                    spaceKey.invalidate()
                    vibrateTick(kindOverride = LinearMotorHaptics.HapticKind.VOICE_START)
                    commitFirstCandidateIfComposing()
                    showInlineStreamingBanner("● 正在聆听…")
                    startVoiceDictation()
                }
            }
        }

        spaceKey.setOnTouchListener { _, ev ->
            when (ev.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    spaceKey.isPressed = true
                    spaceKey.invalidate()
                    downX = ev.rawX
                    downY = ev.rawY
                    lastStepX = downX
                    draggedCursor = false
                    holdVoiceTriggered = false
                    vibrateTick()
                    mainHandler.postDelayed(holdRunnable, 360L)
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    val dxTotal = ev.rawX - downX
                    val dyTotal = ev.rawY - downY
                    if (!holdVoiceTriggered && (draggedCursor || (abs(dxTotal) > dragStartSlopPx && abs(dxTotal) > abs(dyTotal) * 1.35f))) {
                        if (!draggedCursor) {
                            draggedCursor = true
                            lastStepX = ev.rawX
                            mainHandler.removeCallbacks(holdRunnable)
                        }
                        val deltaSteps = ((ev.rawX - lastStepX) / stepPx).toInt()
                        if (deltaSteps != 0) {
                            val moved = if (composingBuffer.isNotEmpty()) {
                                moveComposingCursorBy(deltaSteps)
                            } else {
                                moveCursorBy(deltaSteps, select = false)
                            }
                            if (moved) {
                                vibrateTick(kindOverride = LinearMotorHaptics.HapticKind.CURSOR_TICK)
                            }
                            lastStepX += deltaSteps * stepPx
                        }
                    }
                    true
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    spaceKey.isPressed = false
                    spaceKey.isVoiceRecordingActive = false
                    spaceKey.invalidate()
                    mainHandler.removeCallbacks(holdRunnable)
                    if (holdVoiceTriggered) {
                        val wasRecording = voiceEngine.isCurrentlyRecording()
                        isSpaceHoldDictating = false
                        if (wasRecording) {
                            showInlineStreamingBanner("● 正在识别…")
                            stopVoiceAndCommit(autoReturnToKeyboard = false)
                        } else if (voiceInlineBanner?.hasOnClickListeners() != true) {
                            mainHandler.postDelayed({
                                if (!isSpaceHoldDictating && !voiceEngine.isCurrentlyRecording()) {
                                    hideInlineStreamingBanner()
                                }
                            }, 2200L)
                        }
                    } else if (!draggedCursor && ev.actionMasked == MotionEvent.ACTION_UP) {
                        onSpaceTapped()
                    }
                    true
                }
                else -> false
            }
        }
        return spaceKey
    }

    private fun showInlineStreamingBanner(msg: String, onBannerClick: (() -> Unit)? = null) {
        predToolboxBtn?.visibility = View.GONE
        predCloseBtn?.visibility = View.GONE
        inlineAutofillScroll?.visibility = View.GONE
        otpQuickChipView?.visibility = View.GONE
        candidateScrollView?.visibility = View.GONE
        expandCandBtn?.visibility = View.GONE
        toolbarContainer?.visibility = View.GONE
        voiceInlineBanner?.apply {
            visibility = View.VISIBLE
            text = msg
            if (onBannerClick != null) {
                setOnClickListener {
                    vibrateTick()
                    onBannerClick()
                }
            } else {
                setOnClickListener(null)
                isClickable = false
            }
        }
    }

    private fun hideInlineStreamingBanner() {
        voiceInlineBanner?.apply {
            setOnClickListener(null)
            isClickable = false
            visibility = View.GONE
        }
        refreshCandidates(updateEditorComposing = false)
    }

    // -------------------------------------------------------------------------
    // Quick Toolbox Hub (`⊞ 百宝箱` — Houses Extended Non-Redundant Tools)
    // -------------------------------------------------------------------------

    private fun buildQuickToolboxPanel(): View = buildQuickToolboxPanelView()

    private fun buildCursorEditPanel(): View = buildCursorEditPanelView()

    internal fun sendCursorDpadKey(keyCode: Int, select: Boolean): Boolean {
        val ic = currentInputConnection ?: return false
        val isRawNullEditor = (currentInputEditorInfo?.inputType ?: 0) == InputType.TYPE_NULL
        // Guard against Android ViewRootImpl / Jetpack Compose FocusManager D-pad spatial focus escape:
        // Sending DPAD_LEFT/UP at index 0 or DPAD_RIGHT/DOWN at text.length transfers focus out of the EditText/TextField
        // onto adjacent UI buttons (+, mic, send), causing the editor cursor to disappear!
        if (!isRawNullEditor) {
            val hasSelection = !select && !runCatching { ic.getSelectedText(0) }.getOrNull().isNullOrEmpty()
            if (!hasSelection) {
                if (keyCode == KeyEvent.KEYCODE_DPAD_LEFT || keyCode == KeyEvent.KEYCODE_DPAD_UP) {
                    val before = runCatching { ic.getTextBeforeCursor(1, 0) }.getOrNull()
                    if (before != null && before.isEmpty()) return false
                } else if (keyCode == KeyEvent.KEYCODE_DPAD_RIGHT || keyCode == KeyEvent.KEYCODE_DPAD_DOWN) {
                    val after = runCatching { ic.getTextAfterCursor(1, 0) }.getOrNull()
                    if (after != null && after.isEmpty()) return false
                }
            }
        }
        val now = SystemClock.uptimeMillis()
        val meta = if (select) KeyEvent.META_SHIFT_ON else 0
        if (select) {
            ic.sendKeyEvent(KeyEvent(now, now, KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_SHIFT_LEFT, 0))
        }
        ic.sendKeyEvent(KeyEvent(now, now, KeyEvent.ACTION_DOWN, keyCode, 0, meta))
        ic.sendKeyEvent(KeyEvent(now, now, KeyEvent.ACTION_UP, keyCode, 0, meta))
        if (select) {
            ic.sendKeyEvent(KeyEvent(now, now, KeyEvent.ACTION_UP, KeyEvent.KEYCODE_SHIFT_LEFT, 0))
        }
        return true
    }

    private fun buildQuickPhrasePanel(): View = buildQuickPhrasePanelView()

    private fun buildExpandedCandidateGridPanel(): View = buildExpandedCandidateGridPanelView()

    private fun buildNumberSymPanel(): View = buildNumberSymPanelView()

    private fun buildEmojiSymPanel(): View = buildEmojiSymPanelView()

    private fun buildClipboardPanel(): View = buildClipboardPanelView()

    private fun buildVoiceDictationPanel(): View = buildVoiceDictationPanelView()

    // -------------------------------------------------------------------------
    // Real-Time In-Place Input-Box Voice Streaming Callbacks
    // -------------------------------------------------------------------------

    /**
     * Reads the last COMMITTED character preceding any active composing span BEFORE `commitText` is called,
     * avoiding mid-batch `setComposingText("", 1)` which caused Jetpack Compose / Gemini empty-state resets!
     */
    private fun resolveLeadingAutoSpace(ic: InputConnection, firstChar: Char, @Suppress("UNUSED_PARAMETER") isEnglishMode: Boolean = false): String {
        if (!prefs.autoSpaceCnEn) return ""
        val skipComposingChars = when {
            isVoiceStreamingComposing -> activeEditorPreeditLen.coerceAtLeast(0)
            isEditorComposingActive -> activeEditorPreeditBeforeCursorLen.coerceAtLeast(0)
            else -> 0
        }
        val before = runCatching { ic.getTextBeforeCursor(skipComposingChars + 1, 0)?.toString() }.getOrNull().orEmpty()
        if (before.length <= skipComposingChars) return ""
        val prevCh = before[0]
        val prevIsCjk = prevCh.code in 0x4E00..0x9FFF
        val prevIsAsciiAlnum = prevCh.isLetterOrDigit() && prevCh.code < 128
        val nextIsCjk = firstChar.code in 0x4E00..0x9FFF
        val nextIsAsciiAlnum = firstChar.isLetterOrDigit() && firstChar.code < 128

        val needCjkSpace = (prevIsCjk && nextIsAsciiAlnum) || (prevIsAsciiAlnum && nextIsCjk)
        return if (needCjkSpace) " " else ""
    }

    private var lastAudioUiUpdateMs: Long = 0L
    private var lastStreamedEditorText: String = ""
    private var lastStreamedCleanPreview: String = ""

    private val voiceCallback = object : SherpaVoiceEngine.Listener {
        override fun onAudioLevel(rmsDb: Float, elapsedSec: Float) {
            val now = System.currentTimeMillis()
            if (now - lastAudioUiUpdateMs < 110L) return
            lastAudioUiUpdateMs = now
            val bars = ((rmsDb * 16f).toInt()).coerceIn(1, 8)
            val wave = "■".repeat(bars) + "□".repeat(8 - bars)
            mainHandler.post {
                val previewTail = lastStreamedCleanPreview.takeLast(14)
                val msg = if (previewTail.isNotEmpty()) {
                    String.format("● %.1fs %s  %s", elapsedSec, wave, previewTail)
                } else {
                    val langTag = prefs.formatEnabledAsrLangsLabel().replace(" · ", "/")
                    String.format("● 聆听中 (%s) %.1fs  %s", langTag, elapsedSec, wave)
                }
                voiceStatusText?.text = msg
                if (voiceInlineBanner?.visibility == View.VISIBLE) {
                    voiceInlineBanner?.text = msg
                }
            }
        }

        override fun onProcessingStage(stageLabel: String) {
            mainHandler.post {
                voiceStatusText?.text = stageLabel
                if (voiceInlineBanner?.visibility == View.VISIBLE) {
                    voiceInlineBanner?.text = stageLabel
                }
            }
        }

        override fun onPartialResult(partialCleanText: String, partialRawText: String) {
            if (partialCleanText.isEmpty()) return
            mainHandler.post {
                if (!voiceEngine.isCurrentlyRecording() && !isSpaceHoldDictating) return@post
                val outText = maybeTraditional(partialCleanText)
                lastStreamedCleanPreview = outText
                val ic = currentInputConnection
                if (ic != null) {
                    if (!isVoiceStreamingComposing) {
                        voiceAutoPrefixSpace = resolveLeadingAutoSpace(ic, outText[0], false)
                        isVoiceStreamingComposing = true
                    }
                    val fullStreamText = voiceAutoPrefixSpace + outText
                    if (fullStreamText != lastStreamedEditorText) {
                        lastProgrammaticIcMutationUptimeMs = SystemClock.uptimeMillis()
                        ic.setComposingText(fullStreamText, 1)
                        lastStreamedEditorText = fullStreamText
                        activeEditorPreeditLen = fullStreamText.length
                    }
                }
                voicePreviewText?.apply {
                    text = outText
                    setTextColor(txtPrimary)
                }
                if (voiceInlineBanner?.visibility == View.VISIBLE) {
                    voiceInlineBanner?.text = "● 实时上屏：" + outText.takeLast(18)
                }
            }
        }

        override fun onVoiceStats(cleanText: String, audioDurationMs: Long, usedExternalCloud: Boolean) {
            val out = maybeTraditional(cleanText)
            if (out.isNotEmpty()) {
                LocalInputStats.recordVoiceCommit(this@CrispTypeInputMethodService, out, audioDurationMs, usedExternalCloud)
            }
        }

        override fun onResult(cleanText: String, rawText: String, latencyMs: Long) {
            mainHandler.post {
                val ic = currentInputConnection
                val outText = maybeTraditional(cleanText)
                if (outText.isNotEmpty()) {
                    if (isVoiceStreamingComposing && ic != null) {
                        val finalEditorText = voiceAutoPrefixSpace + outText
                        isVoiceStreamingComposing = false
                        activeEditorPreeditLen = 0
                        voiceAutoPrefixSpace = ""
                        lastProgrammaticIcMutationUptimeMs = SystemClock.uptimeMillis()
                        if (finalEditorText == lastStreamedEditorText) {
                            // Identical to already-streamed composing span: commit in-place in 0.1ms with zero flicker!
                            ic.finishComposingText()
                        } else {
                            // Single atomic replacement — never empties editor to "" (safe in Gemini/Compose/WebView)!
                            ic.commitText(finalEditorText, 1)
                        }
                        lastCommittedWord = outText.trim()
                    } else {
                        isVoiceStreamingComposing = false
                        voiceAutoPrefixSpace = ""
                        commitDirectText(outText, fromVoice = true)
                    }
                    VoicePostEditLearner.onVoiceCommitted(outText)
                    lastStreamedEditorText = ""
                    lastStreamedCleanPreview = ""
                    voiceStatusText?.text = "已完成输入 · 点击可继续说话"
                    voicePreviewText?.text = outText
                } else {
                    if (isVoiceStreamingComposing && ic != null) {
                        if (lastStreamedEditorText.isNotBlank()) {
                            ic.finishComposingText()
                        } else {
                            ic.commitText("", 1)
                        }
                    }
                    isVoiceStreamingComposing = false
                    activeEditorPreeditLen = 0
                    voiceAutoPrefixSpace = ""
                    lastStreamedEditorText = ""
                    lastStreamedCleanPreview = ""
                    voiceStatusText?.text = "未检测到语音，点击重试"
                }
                hideInlineStreamingBanner()
            }
        }

        override fun onError(message: String) {
            mainHandler.post {
                if (isVoiceStreamingComposing) {
                    runCatching {
                        if (lastStreamedEditorText.isNotBlank()) {
                            currentInputConnection?.finishComposingText()
                        } else {
                            currentInputConnection?.commitText("", 1)
                        }
                    }
                    isVoiceStreamingComposing = false
                    activeEditorPreeditLen = 0
                    voiceAutoPrefixSpace = ""
                }
                lastStreamedEditorText = ""
                lastStreamedCleanPreview = ""
                voiceStatusText?.text = message
                hideInlineStreamingBanner()
            }
        }
    }

    internal fun startVoiceDictation() {
        if (!voiceEngine.canStartDictation(prefs)) {
            showInlineStreamingBanner("尚未下载语音模型，可在轻言设置中下载")
            return
        }
        isVoiceStreamingComposing = false
        voiceAutoPrefixSpace = ""
        lastStreamedEditorText = ""
        lastStreamedCleanPreview = ""
        lastAudioUiUpdateMs = 0L
        voiceEngine.startRecording(prefs, voiceCallback)
    }

    internal fun stopVoiceAndCommit(autoReturnToKeyboard: Boolean = false) {
        voiceEngine.stopAndTranscribe(prefs, object : SherpaVoiceEngine.Listener {
            override fun onAudioLevel(rmsDb: Float, elapsedSec: Float) =
                voiceCallback.onAudioLevel(rmsDb, elapsedSec)

            override fun onProcessingStage(stageLabel: String) =
                voiceCallback.onProcessingStage(stageLabel)

            override fun onPartialResult(partialCleanText: String, partialRawText: String) =
                voiceCallback.onPartialResult(partialCleanText, partialRawText)

            override fun onVoiceStats(cleanText: String, audioDurationMs: Long, usedExternalCloud: Boolean) =
                voiceCallback.onVoiceStats(cleanText, audioDurationMs, usedExternalCloud)

        override fun onResult(cleanText: String, rawText: String, latencyMs: Long) {
                voiceCallback.onResult(cleanText, rawText, latencyMs)
                if (autoReturnToKeyboard) {
                    mainHandler.post {
                        panelMode = PanelMode.ALPHA_26
                        renderActivePanel()
                    }
                }
            }

            override fun onError(message: String) {
                voiceCallback.onError(message)
                if (autoReturnToKeyboard) {
                    mainHandler.post {
                        panelMode = PanelMode.ALPHA_26
                        renderActivePanel()
                    }
                }
            }
        })
    }

    // -------------------------------------------------------------------------
    // Zero-Rebuild Fast Typing, Pooled Candidate Rendering & Atomic Replacement
    // -------------------------------------------------------------------------

    private fun onAlphaKey(ch: String) {
        val wasSingleShift = (shiftState == ShiftState.SHIFT_ONCE)
        val wasCapsLock = (shiftState == ShiftState.CAPS_LOCK)

        if (wasSingleShift) {
            shiftState = ShiftState.LOWER
            updateQwertyKeyFacesInPlace()
        }

        if (inputLang == InputLang.BILINGUAL_CN_EN && (wasSingleShift || wasCapsLock)) {
            commitSmartOrFirstCandidateBeforePunct()
            showPredictionsActive = false
            commitDirectText(ch.uppercase(), bypassAutoSpace = true)
            refreshCandidates(updateEditorComposing = false)
            return
        }

        // English Single-Letter Direct Mode (默认单字直出模式): zero composing underline, zero dictionary forcing!
        if (inputLang == InputLang.PURE_EN && !prefs.englishWordMode) {
            showPredictionsActive = false
            commitDirectText(ch)
            refreshCandidates(updateEditorComposing = false)
            return
        }

        val wasEmpty = composingBuffer.isEmpty()
        if (wasEmpty && lastEditorSelStart >= 0) {
            lastComposingSpanStart = if (lastEditorSelEnd >= 0) minOf(lastEditorSelStart, lastEditorSelEnd) else lastEditorSelStart
        }
        insertIntoComposingAtCursor(ch)
        showPredictionsActive = false
        refreshCandidates(updateEditorComposing = true)
        if (wasEmpty) {
            updateQwertyKeyFacesInPlace()
        }
    }

    private fun formatEditorComposingPreedit(raw: String): String {
        if (raw.isEmpty()) return ""
        return if (inputLang == InputLang.BILINGUAL_CN_EN) {
            lexicon.formatChinesePreedit(
                rawInput = raw,
                shuangpinSchema = ShuangpinSchema.fromId(prefs.shuangpinSchemaId),
                expandShuangpinPreedit = prefs.showShuangpinExpandedPreedit
            )
        } else {
            raw
        }
    }

    private fun bindPooledChips(
        count: Int,
        isPrediction: Boolean,
        textAt: (Int) -> String,
        onClickAt: (Int) -> Unit,
        onLongClickAt: ((Int, View) -> Boolean)? = null
    ) {
        val n = minOf(count, candidateChipPool.size)
        for (i in 0 until n) {
            val slot = candidateChipPool[i]
            val highlight = (i == 0 && !isPrediction)
            slot.view.text = textAt(i)
            slot.view.setTextSize(TypedValue.COMPLEX_UNIT_SP, scaledSp(if (highlight) 20.5f else 19.5f))
            slot.view.typeface = if (highlight) boldMediumTypeface else Typeface.DEFAULT
            slot.view.setTextColor(if (highlight) bgAccent else txtPrimary)
            slot.action = { onClickAt(i) }
            slot.longPressAction = if (onLongClickAt != null) { v -> onLongClickAt(i, v) } else null
            if (slot.view.visibility != View.VISIBLE) {
                slot.view.visibility = View.VISIBLE
            }
        }
        for (i in n until candidateChipPool.size) {
            val slot = candidateChipPool[i]
            slot.action = null
            slot.longPressAction = null
            if (slot.view.visibility != View.GONE) {
                slot.view.visibility = View.GONE
            }
        }
    }

    internal fun refreshCandidates(updateEditorComposing: Boolean = true) {
        val raw = composingBuffer.toString()
        if (raw.isEmpty()) {
            pendingSlmRerankRunnable?.let { mainHandler.removeCallbacks(it) }
            cachedEditorContextValid = false
            if (updateEditorComposing && isEditorComposingActive) {
                lastProgrammaticIcMutationUptimeMs = SystemClock.uptimeMillis()
                runCatching { currentInputConnection?.commitText("", 1) }
                isEditorComposingActive = false
                activeEditorPreeditLen = 0
                activeEditorPreeditBeforeCursorLen = 0
                lastComposingSpanStart = -1
                lastProgrammaticComposingSel = -1
            }

            activeCandidateLengthFilter = 0
            expandCandBtn?.visibility = View.GONE
            if (panelMode == PanelMode.CANDIDATE_GRID) {
                panelMode = PanelMode.ALPHA_26
                renderActivePanel()
            }

            if (voiceInlineBanner?.visibility == View.VISIBLE) {
                predToolboxBtn?.visibility = View.GONE
                predCloseBtn?.visibility = View.GONE
                inlineAutofillScroll?.visibility = View.GONE
                otpQuickChipView?.visibility = View.GONE
                candidateScrollView?.visibility = View.GONE
                toolbarContainer?.visibility = View.GONE
                return
            }

            if (prefs.inlineAutofillEnabled && hasActiveInlineAutofill && (inlineAutofillStrip?.childCount ?: 0) > 0) {
                toolbarContainer?.visibility = View.GONE
                candidateScrollView?.visibility = View.GONE
                otpQuickChipView?.visibility = View.GONE
                predToolboxBtn?.visibility = View.VISIBLE
                predCloseBtn?.visibility = View.GONE
                inlineAutofillScroll?.visibility = View.VISIBLE
                return
            } else {
                inlineAutofillScroll?.visibility = View.GONE
            }

            val freshOtp = if (prefs.inlineAutofillEnabled) clipboardMgr.getFreshOtpSuggestion() else null
            if (freshOtp != null) {
                toolbarContainer?.visibility = View.GONE
                candidateScrollView?.visibility = View.GONE
                predToolboxBtn?.visibility = View.VISIBLE
                otpQuickChipView?.apply {
                    text = "🔑 验证码 ${freshOtp.code} · 点击填入"
                    visibility = View.VISIBLE
                    setOnClickListener {
                        vibrateTick(strong = true, sourceView = it)
                        clipboardMgr.markOtpConsumed(freshOtp.code)
                        commitDirectText(freshOtp.code, bypassAutoSpace = true)
                        refreshCandidates(updateEditorComposing = false)
                    }
                }
                predCloseBtn?.apply {
                    visibility = View.VISIBLE
                    setOnClickListener {
                        vibrateTick()
                        clipboardMgr.markOtpConsumed(freshOtp.code)
                        refreshCandidates(updateEditorComposing = false)
                    }
                }
                return
            } else {
                otpQuickChipView?.visibility = View.GONE
            }

            activeDirectEnToken = null
            // Live & Post-Space English Spell-Correction & Completion Bar in Default Direct Mode (`英·单字`)!
            if (inputLang == InputLang.PURE_EN && !prefs.englishWordMode && prefs.typoCorrection && !isVoiceStreamingComposing) {
                val ic = currentInputConnection
                val before = runCatching { ic?.getTextBeforeCursor(24, 0)?.toString() }.getOrNull().orEmpty()
                if (before.isNotEmpty()) {
                    val hasTrailingSingleSpace = before.endsWith(" ") && (before.length < 2 || before[before.length - 2].isLetter())
                    val scanEnd = if (hasTrailingSingleSpace) before.length - 1 else before.length
                    var scanStart = scanEnd
                    while (scanStart > 0 && before[scanStart - 1].code < 128 && before[scanStart - 1].isLetter()) {
                        scanStart--
                    }
                    // Ensure token starts cleanly after whitespace, start-of-field, or punctuation (not glued to digits/CJK)
                    val cleanBoundary = scanStart == 0 || (!before[scanStart - 1].isLetterOrDigit() && before[scanStart - 1].code < 128) || before[scanStart - 1].code in 0x4E00..0x9FFF
                    val tokenLen = scanEnd - scanStart
                    if (cleanBoundary && tokenLen in 2..20) {
                        val token = before.substring(scanStart, scanEnd)
                        activeDirectEnToken = token
                        if (token == dismissedDirectEnToken) {
                            predToolboxBtn?.visibility = View.GONE
                            predCloseBtn?.visibility = View.GONE
                            candidateScrollView?.visibility = View.GONE
                            toolbarContainer?.visibility = View.VISIBLE
                            return
                        }
                        val replaceCharsCount = if (hasTrailingSingleSpace) tokenLen + 1 else tokenLen
                        val assistCands = lexicon.queryEnglishDirectAssist(
                            typedToken = token,
                            isCapsLocked = (shiftState == ShiftState.CAPS_LOCK),
                            postSpaceRetrospective = hasTrailingSingleSpace,
                            limit = 10
                        )
                        if (assistCands.isNotEmpty()) {
                            toolbarContainer?.visibility = View.GONE
                            predToolboxBtn?.visibility = View.VISIBLE
                            predCloseBtn?.apply {
                                visibility = View.VISIBLE
                                setOnClickListener {
                                    vibrateTick()
                                    showPredictionsActive = false
                                    dismissedDirectEnToken = activeDirectEnToken
                                    refreshCandidates(updateEditorComposing = false)
                                }
                            }
                            candidateScrollView?.visibility = View.VISIBLE
                            currentCandidates = assistCands
                            bindPooledChips(
                                count = assistCands.size,
                                isPrediction = false,
                                textAt = { idx -> assistCands[idx].text },
                                onClickAt = { idx ->
                                    if (idx in assistCands.indices) {
                                        val chosen = assistCands[idx].text
                                        val conn = currentInputConnection
                                        if (conn != null) {
                                            conn.beginBatchEdit()
                                            try {
                                                val trailingSpace = if (hasTrailingSingleSpace) " " else ""
                                                conn.deleteSurroundingText(replaceCharsCount, 0)
                                                conn.commitText("$chosen$trailingSpace", 1)
                                            } finally {
                                                conn.endBatchEdit()
                                            }
                                        }
                                        LocalInputStats.recordSpellReplacement(this@CrispTypeInputMethodService, token, chosen, hasTrailingSingleSpace)
                                        if (canLearnInCurrentSession()) {
                                            lexicon.recordSelection(token.lowercase(), token.lowercase(), null, chosen)
                                        }
                                        lastCommittedWord = chosen
                                        showPredictionsActive = prefs.nextWordPrediction
                                        refreshCandidates(updateEditorComposing = false)
                                    }
                                }
                            )
                            candidateScrollView?.scrollTo(0, 0)
                            return
                        }
                    }
                }
            }

            val last = lastCommittedWord
            if (showPredictionsActive && prefs.nextWordPrediction) {
                val idleSnap = if (prefs.contextualEditorPrediction && !isSessionIncognito && inputLang == InputLang.BILINGUAL_CN_EN) {
                    ContextualLexiconIntelligence.captureEditorContext(
                        ic = currentInputConnection,
                        editorInfo = currentInputEditorInfo,
                        incognitoPref = isSessionIncognito,
                        contextualEnabled = true,
                        packageName = activeEditorPackage
                    )
                } else ContextualLexiconIntelligence.EditorContextSnapshot.EMPTY
                val ctxPreds = if (inputLang == InputLang.BILINGUAL_CN_EN && idleSnap.hasUsableContext) {
                    ContextualLexiconIntelligence.predictContextualNextWords(idleSnap, last, limit = 6)
                } else emptyList()
                val basePreds = if (!last.isNullOrBlank()) {
                    lexicon.predictNextWords(
                        lastWord = last,
                        pureEnglishMode = (inputLang == InputLang.PURE_EN),
                        limit = 12
                    )
                } else emptyList()
                val preds = (ctxPreds + basePreds).distinct().take(12)
                currentPredictions = preds
                if (preds.isNotEmpty()) {
                    toolbarContainer?.visibility = View.GONE
                    predToolboxBtn?.visibility = View.VISIBLE
                    predCloseBtn?.apply {
                        visibility = View.VISIBLE
                        setOnClickListener {
                            vibrateTick()
                            showPredictionsActive = false
                            dismissedDirectEnToken = activeDirectEnToken
                            refreshCandidates(updateEditorComposing = false)
                        }
                    }
                    candidateScrollView?.visibility = View.VISIBLE
                    currentCandidates = emptyList()
                    bindPooledChips(
                        count = preds.size,
                        isPrediction = true,
                        textAt = { idx -> maybeTraditional(preds[idx]) },
                        onClickAt = { idx ->
                            val rawW = preds[idx]
                            onPredictionSelected(rawW, maybeTraditional(rawW))
                        }
                    )
                    candidateScrollView?.scrollTo(0, 0)
                    return
                }
            }

            showPredictionsActive = false
            bindPooledChips(0, false, { "" }, {})
            predToolboxBtn?.visibility = View.GONE
            predCloseBtn?.visibility = View.GONE
            candidateScrollView?.visibility = View.GONE
            toolbarContainer?.visibility = View.VISIBLE
            return
        }

        val preeditDisplay = formatEditorComposingPreedit(raw)
        if (!cachedEditorContextValid) {
            cachedEditorContext = ContextualLexiconIntelligence.captureEditorContext(
                ic = currentInputConnection,
                editorInfo = currentInputEditorInfo,
                incognitoPref = isSessionIncognito,
                contextualEnabled = prefs.contextualEditorPrediction,
                activePreeditDisplay = if (isEditorComposingActive) preeditDisplay.take(activeEditorPreeditBeforeCursorLen.coerceIn(0, preeditDisplay.length)) else "",
                activePreeditLen = if (isEditorComposingActive) activeEditorPreeditBeforeCursorLen else 0,
                packageName = activeEditorPackage
            )
            cachedEditorContextValid = true
            if (::voiceEngine.isInitialized) {
                voiceEngine.activeSurroundingContextBefore = cachedEditorContext.beforeText
            }
        }

        if (updateEditorComposing && !isVoiceStreamingComposing) {
            val ic = currentInputConnection
            if (ic != null) {
                applyEditorComposingWithCursor(ic, raw, preeditDisplay)
            } else {
                isEditorComposingActive = true
                activeEditorPreeditLen = preeditDisplay.length
                activeEditorPreeditBeforeCursorLen = rawCursorToPreeditOffset(raw, preeditDisplay, composingCursor)
            }
        }

        toolbarContainer?.visibility = View.GONE
        predToolboxBtn?.visibility = View.GONE
        predCloseBtn?.visibility = View.GONE
        inlineAutofillScroll?.visibility = View.GONE
        otpQuickChipView?.visibility = View.GONE
        candidateScrollView?.visibility = View.VISIBLE

        val rawCands = if (inputLang == InputLang.PURE_EN) {
            lexicon.queryEnglishOnly(
                rawInput = raw,
                isCapsLocked = (shiftState == ShiftState.CAPS_LOCK),
                enableTypoCorrection = prefs.typoCorrection,
                limit = 28
            )
        } else {
            if (!lexicon.isHealthyFullLexiconLoaded()) {
                lexicon.ensureHealthyOrReloadAsync {
                    mainHandler.post { if (composingBuffer.isNotEmpty()) refreshCandidates(updateEditorComposing = false) }
                }
            }
            lexicon.queryChineseEnhanced(
                rawInput = raw,
                shuangpinSchema = ShuangpinSchema.fromId(prefs.shuangpinSchemaId),
                enableMixedCnEn = prefs.mixedCnEnSingleBuffer,
                enableDynamicMacros = prefs.dynamicMacrosEnabled,
                enableFuzzy = prefs.fuzzyPinyin,
                enableTypoCorrection = prefs.typoCorrection,
                prevCommittedWord = lastCommittedWord,
                editorContext = cachedEditorContext,
                limit = 48
            )
        }
        var cands = candOverrides.applyOverrides(raw, rawCands) { it.text }
        if (cands.isEmpty()) {
            val fbText = raw.replace("'", "")
            if (fbText.isNotEmpty()) {
                cands = listOf(BilingualLexiconEngine.Candidate(fbText, raw.length, 1, isEnglish = true))
            }
        }
        currentCandidates = cands

        expandCandBtn?.visibility = if (cands.size > 5) View.VISIBLE else View.GONE
        expandCandBtn?.invalidate()

        bindPooledChips(
            count = cands.size,
            isPrediction = false,
            textAt = { idx -> maybeTraditional(cands[idx].text) },
            onClickAt = { idx ->
                if (idx in cands.indices) selectCandidate(cands[idx])
            },
            onLongClickAt = { idx, anchor ->
                if (idx in cands.indices) {
                    vibrateTick(strong = true, sourceView = anchor)
                    candOverrides.showCandidateActionPopup(
                        anchorView = anchor,
                        isDarkTheme = isDarkTheme,
                        queryKey = raw,
                        word = cands[idx].text,
                        onPinToggled = { refreshCandidates(updateEditorComposing = false) },
                        onDeleted = { refreshCandidates(updateEditorComposing = false) },
                        onUndoRequested = {
                            candOverrides.undoLastSuppress()
                            refreshCandidates(updateEditorComposing = false)
                        }
                    )
                    true
                } else false
            }
        )
        candidateScrollView?.scrollTo(0, 0)

        pendingSlmRerankRunnable?.let { mainHandler.removeCallbacks(it) }
        if (inputLang == InputLang.BILINGUAL_CN_EN &&
            prefs.contextualEditorPrediction &&
            prefs.slmContextRerankEnabled &&
            !isSessionIncognito &&
            cachedEditorContext.hasUsableContext &&
            cands.size >= 2
        ) {
            val snapCopy = cachedEditorContext
            val rawSnapshot = raw
            val candSnapshot = cands
            val r = Runnable {
                if (composingBuffer.toString() != rawSnapshot) return@Runnable
                ContextualLexiconIntelligence.rerankTopCandidatesAsync(
                    endpointUrl = prefs.tier3EndpointUrl,
                    modelName = prefs.tier3ModelName,
                    rawPinyin = rawSnapshot,
                    candidates = candSnapshot.take(5).map { it.text },
                    snapshot = snapCopy
                ) { preferredWord ->
                    mainHandler.post {
                        if (composingBuffer.toString() != rawSnapshot) return@post
                        val idxMatch = currentCandidates.indexOfFirst { it.text == preferredWord }
                        if (idxMatch > 0) {
                            val reordered = currentCandidates.toMutableList()
                            val chosen = reordered.removeAt(idxMatch)
                            reordered.add(0, chosen)
                            currentCandidates = reordered
                            bindPooledChips(
                                count = reordered.size,
                                isPrediction = false,
                                textAt = { idx -> maybeTraditional(reordered[idx].text) },
                                onClickAt = { idx ->
                                    if (idx in reordered.indices) selectCandidate(reordered[idx])
                                },
                                onLongClickAt = { idx, anchor ->
                                    if (idx in reordered.indices) {
                                        vibrateTick(strong = true, sourceView = anchor)
                                        candOverrides.showCandidateActionPopup(
                                            anchorView = anchor,
                                            isDarkTheme = isDarkTheme,
                                            queryKey = rawSnapshot,
                                            word = reordered[idx].text,
                                            onPinToggled = { refreshCandidates(updateEditorComposing = false) },
                                            onDeleted = { refreshCandidates(updateEditorComposing = false) },
                                            onUndoRequested = {
                                                candOverrides.undoLastSuppress()
                                                refreshCandidates(updateEditorComposing = false)
                                            }
                                        )
                                        true
                                    } else false
                                }
                            )
                            if (panelMode == PanelMode.CANDIDATE_GRID) renderActivePanel()
                        }
                    }
                }
            }
            pendingSlmRerankRunnable = r
            mainHandler.postDelayed(r, 80L)
        }

        if (panelMode == PanelMode.CANDIDATE_GRID) {
            renderActivePanel()
        }
    }

    private fun onPredictionSelected(rawWord: String, displayWord: String) {
        val prev = lastCommittedWord
        commitDirectText(displayWord)
        if (canLearnInCurrentSession()) {
            lexicon.recordSelection(null, null, prev, rawWord)
        }
        lastCommittedWord = rawWord
        showPredictionsActive = prefs.nextWordPrediction
        refreshCandidates(updateEditorComposing = false)
    }

    internal fun selectCandidate(cand: BilingualLexiconEngine.Candidate) {
        val raw = composingBuffer.toString()
        val prev = lastCommittedWord
        val consumedCount = cand.consumedLen.coerceIn(1, raw.length.coerceAtLeast(1))
        val consumedRaw = raw.substring(0, consumedCount)
        val remain = if (consumedCount >= raw.length) "" else raw.substring(consumedCount).trimStart('\'')
        val consumedSeg = lexicon.segmentSyllables(consumedRaw.lowercase()).joinToString("'")
        val finalDisplayWord = maybeTraditional(cand.text)

        val isAsciiFallbackInCn = (inputLang == InputLang.BILINGUAL_CN_EN && cand.text.all { it.code < 128 })
        if (canLearnInCurrentSession() && !isAsciiFallbackInCn) {
            lexicon.recordSelection(
                queryCompact = consumedRaw,
                querySegmented = consumedSeg,
                prevCommitted = prev,
                selectedWord = cand.text
            )
            ContextualLexiconIntelligence.recordCommittedContext(
                committedText = cand.text,
                isIncognito = isSessionIncognito,
                packageName = activeEditorPackage
            )
            lastSelectedCandWord = cand.text
            lastSelectedCandQueryCompact = consumedRaw
            lastSelectedCandQuerySeg = consumedSeg
            lastSelectedCandPrevWord = prev
            lastSelectedCandUptimeMs = SystemClock.uptimeMillis()
        }
        cachedEditorContextValid = false

        if (inputLang == InputLang.BILINGUAL_CN_EN) {
            sessionConsumedSyllables.add(consumedSeg)
            sessionChosenPieces.add(cand.text)
            if (remain.isEmpty()) {
                if (canLearnInCurrentSession() && sessionChosenPieces.size >= 2) {
                    lexicon.learnCustomPhrase(
                        segmentedPinyin = sessionConsumedSyllables.joinToString("'"),
                        combinedWord = sessionChosenPieces.joinToString("")
                    )
                }
                sessionConsumedSyllables.clear()
                sessionChosenPieces.clear()
            }
        }

        val ic = currentInputConnection
        if (ic != null) {
            lastProgrammaticIcMutationUptimeMs = SystemClock.uptimeMillis()
            // Read preceding committed char BEFORE mutating InputConnection!
            val prefixSpace = resolveLeadingAutoSpace(ic, finalDisplayWord[0])
            val suffixSpace = if (inputLang == InputLang.PURE_EN && remain.isEmpty()) " " else ""
            val fullCommit = prefixSpace + finalDisplayWord + suffixSpace

            val prevSpanStart = lastComposingSpanStart
            clearComposingBufferAndCursor()
            isVoiceStreamingComposing = false
            voiceAutoPrefixSpace = ""

            if (remain.isEmpty()) {
                // Single atomic commitText replaces active composing region in 1 step — NEVER hits empty "" in Gemini/Compose/WebView!
                ic.commitText(fullCommit, 1)
                isEditorComposingActive = false
                activeEditorPreeditLen = 0
                activeEditorPreeditBeforeCursorLen = 0
                if (prevSpanStart >= 0) {
                    val afterCommitSel = prevSpanStart + fullCommit.length
                    lastEditorSelStart = afterCommitSel
                    lastEditorSelEnd = afterCommitSel
                }
                if (suffixSpace == " ") {
                    lastSpaceCommitUptimeMs = SystemClock.uptimeMillis()
                }
            } else {
                composingBuffer.append(remain)
                composingCursor = remain.length
                val remPreedit = formatEditorComposingPreedit(remain)
                if (prevSpanStart >= 0) {
                    lastComposingSpanStart = prevSpanStart + fullCommit.length
                    lastProgrammaticComposingSel = lastComposingSpanStart + remPreedit.length
                    lastEditorSelStart = lastProgrammaticComposingSel
                    lastEditorSelEnd = lastProgrammaticComposingSel
                }
                ic.beginBatchEdit()
                try {
                    ic.commitText(fullCommit, 1)
                    ic.setComposingText(remPreedit, 1)
                } finally {
                    ic.endBatchEdit()
                }
                isEditorComposingActive = true
                activeEditorPreeditLen = remPreedit.length
                activeEditorPreeditBeforeCursorLen = remPreedit.length
            }
        } else {
            clearComposingBufferAndCursor()
            if (remain.isNotEmpty()) {
                composingBuffer.append(remain)
                composingCursor = remain.length
            }
        }

        LocalInputStats.recordTypingCommit(this, finalDisplayWord, forceEndWordBoundary = remain.isEmpty())
        lastCommittedWord = cand.text.trim()
        lastSpaceCommitUptimeMs = 0L

        if (composingBuffer.isEmpty()) {
            val learnedHotCandidate = if (!isSessionIncognito) {
                VoicePostEditLearner.checkPostVoiceCorrectionCandidate(finalDisplayWord)
            } else null
            if (learnedHotCandidate != null) {
                showInlineStreamingBanner("＋ 记住语音热词「$learnedHotCandidate」· 点击加入个人词库") {
                    hideInlineStreamingBanner()
                    val (_, msg) = BilingualLexiconEngine.addCustomHotwords(this, learnedHotCandidate)
                    Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()
                }
                mainHandler.postDelayed({
                    if (!isSpaceHoldDictating && !voiceEngine.isCurrentlyRecording()) {
                        hideInlineStreamingBanner()
                    }
                }, 4800L)
            }
            showPredictionsActive = prefs.nextWordPrediction
            if (panelMode == PanelMode.CANDIDATE_GRID) {
                panelMode = PanelMode.ALPHA_26
                renderActivePanel()
            } else {
                updateQwertyKeyFacesInPlace()
            }
        }
        refreshCandidates(updateEditorComposing = false)
    }

    internal fun commitDirectText(text: String, bypassAutoSpace: Boolean = false, fromVoice: Boolean = false) {
        if (text.isEmpty()) return
        val ic = currentInputConnection ?: return
        val prefixSpace = if (!bypassAutoSpace) resolveLeadingAutoSpace(ic, text[0]) else ""
        isEditorComposingActive = false
        activeEditorPreeditLen = 0
        activeEditorPreeditBeforeCursorLen = 0
        lastComposingSpanStart = -1
        lastProgrammaticComposingSel = -1
        isVoiceStreamingComposing = false
        voiceAutoPrefixSpace = ""
        // Single atomic commitText replaces any active composing span without momentarily emptying the editor!
        lastProgrammaticIcMutationUptimeMs = SystemClock.uptimeMillis()
        ic.commitText(prefixSpace + text, 1)
        if (!fromVoice) {
            LocalInputStats.recordTypingCommit(this, text)
        }
        val trimmed = text.trim()
        if (trimmed.isNotEmpty()) {
            lastCommittedWord = trimmed
        }
        lastSpaceCommitUptimeMs = 0L
        lastAutoSmartDotUptimeMs = 0L
        lastDismissedSmartDotUptimeMs = 0L
        cachedEditorContextValid = false
        lastAutoSmartCommaUptimeMs = 0L
        dismissedDirectEnToken = null
    }

    private fun commitFirstCandidateIfComposing() {
        if (composingBuffer.isNotEmpty()) {
            if (inputLang == InputLang.PURE_EN) {
                commitRawIfComposing()
                return
            }
            val top = currentCandidates.firstOrNull()
            if (top != null && top.consumedLen >= composingBuffer.length) {
                selectCandidate(top)
            } else if (top != null && inputLang == InputLang.BILINGUAL_CN_EN) {
                resetComposingSessionState(clearEditorComposing = false)
                commitDirectText(maybeTraditional(top.text))
                updateQwertyKeyFacesInPlace()
                refreshCandidates(updateEditorComposing = false)
            } else {
                commitRawIfComposing()
            }
        }
    }

    private fun commitRawIfComposing() {
        if (composingBuffer.isNotEmpty()) {
            val raw = composingBuffer.toString().replace("'", "")
            clearComposingBufferAndCursor()
            sessionConsumedSyllables.clear()
            sessionChosenPieces.clear()
            commitDirectText(raw)
            showPredictionsActive = false
            updateQwertyKeyFacesInPlace()
            refreshCandidates(updateEditorComposing = false)
        }
    }

    private fun onSpaceTapped() {
        if (composingBuffer.isNotEmpty()) {
            if (inputLang == InputLang.PURE_EN) {
                val raw = composingBuffer.toString()
                clearComposingBufferAndCursor()
                commitDirectText("$raw ", bypassAutoSpace = true)
                lastCommittedWord = raw
                showPredictionsActive = prefs.nextWordPrediction
                updateQwertyKeyFacesInPlace()
                refreshCandidates(updateEditorComposing = false)
            } else {
                val top = currentCandidates.firstOrNull()
                if (top != null) selectCandidate(top) else commitRawIfComposing()
            }
            return
        }

        val ic = currentInputConnection ?: return
        val now = SystemClock.uptimeMillis()

        if (prefs.doubleSpacePeriod && (now - lastSpaceCommitUptimeMs) in 20L..330L) {
            val beforeWindow = ic.getTextBeforeCursor(48, 0)?.toString() ?: ""
            if (beforeWindow.length >= 2 && beforeWindow.last() == ' ') {
                val prevCh = beforeWindow[beforeWindow.length - 2]
                if (prevCh.isLetterOrDigit() || prevCh.code in 0x4E00..0x9FFF || prevCh in ")）\"”’】》」") {
                    val outPeriod = if (inputLang != InputLang.BILINGUAL_CN_EN) {
                        ". "
                    } else if (prefs.smartHalfWidthPeriod && isPureAsciiClauseBeforeSpace(beforeWindow)) {
                        ". "
                    } else {
                        "。"
                    }
                    ic.beginBatchEdit()
                    ic.deleteSurroundingText(1, 0)
                    ic.commitText(outPeriod, 1)
                    ic.endBatchEdit()
                    lastSpaceCommitUptimeMs = 0L
                    lastAutoSmartDotUptimeMs = 0L
                    showPredictionsActive = false
                    refreshCandidates(updateEditorComposing = false)
                    return
                }
            }
        }

        showPredictionsActive = false
        LocalInputStats.resetTypingBoundary()
        ic.commitText(" ", 1)
        lastSpaceCommitUptimeMs = now
        refreshCandidates(updateEditorComposing = false)
    }

    internal fun onBackspacePressed() {
        lastSpaceCommitUptimeMs = 0L
        if (composingBuffer.isNotEmpty()) {
            val cur = composingCursor.coerceIn(0, composingBuffer.length)
            if (cur <= 0) {
                // Caret is at the very left edge of active Pinyin preedit (`|le'ke`): do not delete committed text before preedit.
                return
            }
            composingBuffer.deleteCharAt(cur - 1)
            composingCursor = cur - 1
            val nowEmpty = composingBuffer.isEmpty()
            if (nowEmpty) {
                lastComposingSpanStart = -1
                lastProgrammaticComposingSel = -1
                sessionConsumedSyllables.clear()
                sessionChosenPieces.clear()
            }
            refreshCandidates(updateEditorComposing = true)
            if (nowEmpty) {
                updateQwertyKeyFacesInPlace()
            }
        } else {
            VoicePostEditLearner.onBackspacePressed()
            showPredictionsActive = false
            LocalInputStats.resetTypingBoundary()
            val ic = currentInputConnection ?: return
            val selected = runCatching { ic.getSelectedText(0) }.getOrNull()
            if (!selected.isNullOrEmpty()) {
                lastAutoSmartDotUptimeMs = 0L
                cachedEditorContextValid = false
                lastProgrammaticIcMutationUptimeMs = 0L
                sendDownUpKeyEvents(KeyEvent.KEYCODE_DEL)
            } else {
                val now = SystemClock.uptimeMillis()
                if (lastAutoSmartDotUptimeMs > 0L && (now - lastAutoSmartDotUptimeMs) in 1L..4000L) {
                    val prev1 = runCatching { ic.getTextBeforeCursor(1, 0)?.toString() }.getOrNull().orEmpty()
                    if (prev1 == ".") {
                        lastDismissedSmartDotUptimeMs = now
                    }
                }
                lastAutoSmartDotUptimeMs = 0L
                val beforeCluster = runCatching { ic.getTextBeforeCursor(16, 0)?.toString() }.getOrNull().orEmpty()
                val rejected = lastSelectedCandWord
                if (rejected != null &&
                    canLearnInCurrentSession() &&
                    (now - lastSelectedCandUptimeMs) in 1L..4000L &&
                    beforeCluster.endsWith(maybeTraditional(rejected))
                ) {
                    lexicon.penalizeRejectedSelection(
                        queryCompact = lastSelectedCandQueryCompact,
                        querySegmented = lastSelectedCandQuerySeg,
                        prevCommitted = lastSelectedCandPrevWord,
                        rejectedWord = rejected
                    )
                    lastSelectedCandWord = null
                }
                cachedEditorContextValid = false
                val delUnits = EmojiAndKaomojiSuite.computeLastGraphemeClusterLength(beforeCluster)
                if (delUnits > 2) {
                    ic.deleteSurroundingText(delUnits, 0)
                } else {
                    lastProgrammaticIcMutationUptimeMs = 0L
                    sendDownUpKeyEvents(KeyEvent.KEYCODE_DEL)
                }
            }
            refreshCandidates(updateEditorComposing = false)
        }
    }


    private fun isPureAsciiClauseBeforeSpace(beforeWithTrailingSpace: String): Boolean {
        val body = beforeWithTrailingSpace.dropLast(1)
        if (body.isEmpty()) return false
        val lastCh = body.last()
        if (!(lastCh in 'a'..'z' || lastCh in 'A'..'Z' || lastCh in '0'..'9')) return false
        var hasAsciiLetter = false
        for (i in body.length - 1 downTo 0) {
            val ch = body[i]
            if (ch == '\n' || ch == '\r' || ch in "，。？！；：、") break
            if (ch.code in 0x4E00..0x9FFF || ch.code in 0x3400..0x4DBF) return false
            if (ch in 'a'..'z' || ch in 'A'..'Z') hasAsciiLetter = true
        }
        return hasAsciiLetter
    }

    private fun shouldAutoOutputHalfWidthDot(ic: InputConnection): Boolean {
        val inputType = currentInputEditorInfo?.inputType ?: 0
        val cls = inputType and InputType.TYPE_MASK_CLASS
        if (cls == InputType.TYPE_CLASS_NUMBER) return true
        if (cls == InputType.TYPE_CLASS_TEXT) {
            val variation = inputType and InputType.TYPE_MASK_VARIATION
            if (variation == InputType.TYPE_TEXT_VARIATION_URI ||
                variation == InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS ||
                variation == InputType.TYPE_TEXT_VARIATION_WEB_EMAIL_ADDRESS
            ) {
                return true
            }
        }

        val before = runCatching { ic.getTextBeforeCursor(48, 0)?.toString() }.getOrNull().orEmpty()
        if (before.isEmpty()) return false
        val prev = before.last()

        // 1. After Arabic digits (decimals 3.14, numbered lists 1., versions v1.8.1, IP addresses 192.168.1.1)
        if (prev in '0'..'9' || prev in '０'..'９') return true

        // 2. After ASCII English letters (URLs/domains github.com, filenames README.md, code obj.prop, abbreviations Dr./e.g., English clauses)
        if (prev in 'a'..'z' || prev in 'A'..'Z') return true

        // 3. Consecutive explicit ASCII dots (e.g. "../" or "..." when not immediately flipping a fresh auto-dot)
        if (prev == '.') return true

        return false
    }

    private fun isUriOrEmailEditorField(): Boolean {
        val inputType = currentInputEditorInfo?.inputType ?: 0
        if ((inputType and InputType.TYPE_MASK_CLASS) != InputType.TYPE_CLASS_TEXT) return false
        val variation = inputType and InputType.TYPE_MASK_VARIATION
        return variation == InputType.TYPE_TEXT_VARIATION_URI ||
            variation == InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS ||
            variation == InputType.TYPE_TEXT_VARIATION_WEB_EMAIL_ADDRESS
    }

    private fun commitSmartOrFirstCandidateBeforePunct() {
        if (composingBuffer.isEmpty()) return
        if (inputLang == InputLang.PURE_EN) {
            commitRawIfComposing()
            return
        }
        val before = runCatching { currentInputConnection?.getTextBeforeCursor(32, 0)?.toString() }.getOrNull().orEmpty()
        if (lexicon.shouldCommitRawAsciiOnSmartPunct(composingBuffer.toString(), before, isUriOrEmailEditorField())) {
            commitRawIfComposing()
        } else {
            commitFirstCandidateIfComposing()
        }
    }

    private fun shouldAutoOutputHalfWidthColon(ic: InputConnection): Boolean {
        if (isUriOrEmailEditorField()) return true
        val before = runCatching { ic.getTextBeforeCursor(24, 0)?.toString() }.getOrNull().orEmpty()
        if (before.isEmpty()) return false
        val prev = before.last()
        if (prev in '0'..'9' || prev in '０'..'９') return true
        val lowerTail = before.takeLast(12).lowercase()
        return lowerTail.endsWith("http") || lowerTail.endsWith("https") || lowerTail.endsWith("ftp") || lowerTail.endsWith("localhost")
    }

    private fun onCommaKeyTapped() {
        val hadComposing = composingBuffer.isNotEmpty()
        commitSmartOrFirstCandidateBeforePunct()
        showPredictionsActive = false

        if (inputLang != InputLang.BILINGUAL_CN_EN) {
            lastAutoSmartCommaUptimeMs = 0L
            commitDirectText(",", bypassAutoSpace = true)
            refreshCandidates(updateEditorComposing = false)
            return
        }

        val ic = currentInputConnection
        val now = SystemClock.uptimeMillis()
        if (prefs.smartHalfWidthPeriod && !hadComposing && ic != null &&
            lastAutoSmartCommaUptimeMs > 0L && (now - lastAutoSmartCommaUptimeMs) in 1L..1800L
        ) {
            val prev1 = runCatching { ic.getTextBeforeCursor(1, 0)?.toString() }.getOrNull().orEmpty()
            if (prev1 == ",") {
                lastAutoSmartCommaUptimeMs = 0L
                ic.beginBatchEdit()
                ic.deleteSurroundingText(1, 0)
                ic.commitText("，", 1)
                ic.endBatchEdit()
                refreshCandidates(updateEditorComposing = false)
                return
            }
        }

        val before = runCatching { ic?.getTextBeforeCursor(16, 0)?.toString() }.getOrNull().orEmpty()
        val useHalfComma = prefs.smartHalfWidthPeriod && (
            isUriOrEmailEditorField() ||
                ((currentInputEditorInfo?.inputType ?: 0) and InputType.TYPE_MASK_CLASS) == InputType.TYPE_CLASS_NUMBER ||
                (before.isNotEmpty() && (before.last() in '0'..'9' || before.last() in '０'..'９'))
            )
        if (useHalfComma) {
            commitDirectText(",", bypassAutoSpace = true)
            lastAutoSmartCommaUptimeMs = SystemClock.uptimeMillis()
        } else {
            lastAutoSmartCommaUptimeMs = 0L
            commitDirectText("，", bypassAutoSpace = true)
        }
        refreshCandidates(updateEditorComposing = false)
    }

    internal fun attachRepeatingBackspace(btn: TextView): TextView {
        var repeatTicks = 0
        val repeatTask = object : Runnable {
            override fun run() {
                repeatTicks++
                vibrateTick()
                onBackspacePressed()
                mainHandler.postDelayed(this, if (repeatTicks > 7) 40L else 65L)
            }
        }
        btn.setOnTouchListener { v, ev ->
            when (ev.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    v.isPressed = true
                    repeatTicks = 0
                    vibrateTick()
                    onBackspacePressed()
                    mainHandler.postDelayed(repeatTask, 330L)
                    true
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    v.isPressed = false
                    mainHandler.removeCallbacks(repeatTask)
                    true
                }
                else -> false
            }
        }
        return btn
    }

    private fun onPeriodKeyTapped() {
        val hadComposing = composingBuffer.isNotEmpty()
        commitSmartOrFirstCandidateBeforePunct()
        showPredictionsActive = false

        if (inputLang != InputLang.BILINGUAL_CN_EN) {
            lastAutoSmartDotUptimeMs = 0L
            lastDismissedSmartDotUptimeMs = 0L
            commitDirectText(".", bypassAutoSpace = true)
            refreshCandidates(updateEditorComposing = false)
            return
        }

        if (!prefs.smartHalfWidthPeriod) {
            lastAutoSmartDotUptimeMs = 0L
            lastDismissedSmartDotUptimeMs = 0L
            commitDirectText("。", bypassAutoSpace = true)
            refreshCandidates(updateEditorComposing = false)
            return
        }

        val ic = currentInputConnection
        val now = SystemClock.uptimeMillis()

        // Escape Hatch 1: Tapping `。` a second time within 1.8s flips the just-emitted auto `.` back into `。`
        if (!hadComposing && ic != null && lastAutoSmartDotUptimeMs > 0L && (now - lastAutoSmartDotUptimeMs) in 1L..1800L) {
            val prev1 = runCatching { ic.getTextBeforeCursor(1, 0)?.toString() }.getOrNull().orEmpty()
            if (prev1 == ".") {
                lastAutoSmartDotUptimeMs = 0L
                lastDismissedSmartDotUptimeMs = 0L
                ic.beginBatchEdit()
                ic.deleteSurroundingText(1, 0)
                ic.commitText("。", 1)
                ic.endBatchEdit()
                refreshCandidates(updateEditorComposing = false)
                return
            }
        }

        // Escape Hatch 2: Deleting an auto `.` with Backspace and re-tapping `。` within 3s outputs `。` directly
        if (!hadComposing && lastDismissedSmartDotUptimeMs > 0L && (now - lastDismissedSmartDotUptimeMs) in 1L..3000L) {
            lastAutoSmartDotUptimeMs = 0L
            lastDismissedSmartDotUptimeMs = 0L
            commitDirectText("。", bypassAutoSpace = true)
            refreshCandidates(updateEditorComposing = false)
            return
        }

        val useHalfDot = ic != null && shouldAutoOutputHalfWidthDot(ic)
        if (useHalfDot) {
            commitDirectText(".", bypassAutoSpace = true)
            lastAutoSmartDotUptimeMs = SystemClock.uptimeMillis()
            lastDismissedSmartDotUptimeMs = 0L
        } else {
            lastAutoSmartDotUptimeMs = 0L
            lastDismissedSmartDotUptimeMs = 0L
            commitDirectText("。", bypassAutoSpace = true)
        }
        refreshCandidates(updateEditorComposing = false)
    }

    internal fun onEnterPressed() {
        lastSpaceCommitUptimeMs = 0L
        if (composingBuffer.isNotEmpty()) {
            val wasPureEn = (inputLang == InputLang.PURE_EN)
            commitRawIfComposing()
            if (!wasPureEn) return
        }
        showPredictionsActive = false
        LocalInputStats.resetTypingBoundary()
        refreshCandidates(updateEditorComposing = false)

        val ic = currentInputConnection ?: return
        val action = currentInputEditorInfo?.imeOptions?.and(EditorInfo.IME_MASK_ACTION)
            ?: EditorInfo.IME_ACTION_NONE
        val noEnterAction = (currentInputEditorInfo?.imeOptions ?: 0) and EditorInfo.IME_FLAG_NO_ENTER_ACTION != 0
        if (!noEnterAction && action != EditorInfo.IME_ACTION_NONE && action != EditorInfo.IME_ACTION_UNSPECIFIED) {
            ic.performEditorAction(action)
        } else {
            ic.sendKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_ENTER))
            ic.sendKeyEvent(KeyEvent(KeyEvent.ACTION_UP, KeyEvent.KEYCODE_ENTER))
        }
    }

    internal fun moveCursorBy(delta: Int, select: Boolean = false): Boolean {
        if (delta == 0) return false
        val ic = currentInputConnection ?: return false
        val isRawNullEditor = (currentInputEditorInfo?.inputType ?: 0) == InputType.TYPE_NULL

        // Primary path (non-selection cursor scrubbing): direct `ic.setSelection(target, target)` over `ExtractedText`
        // (or tracked `lastEditorSelStart` + surrounding text window). Unlike DPAD key events, `setSelection` can NEVER
        // trigger ViewRootImpl / Jetpack Compose FocusManager spatial focus escape onto adjacent buttons at index 0 or length!
        if (!select && !isRawNullEditor) {
            val selected = runCatching { ic.getSelectedText(0) }.getOrNull()
            val selCollapsed = selected.isNullOrEmpty()
            if (delta < 0) {
                val beforeProbe = runCatching { ic.getTextBeforeCursor(32, InputConnection.GET_TEXT_WITH_STYLES) }.getOrNull()
                if (selCollapsed && beforeProbe != null && beforeProbe.isEmpty()) return false

                val ext = runCatching { ic.getExtractedText(ExtractedTextRequest(), InputConnection.GET_TEXT_WITH_STYLES) }.getOrNull()
                if (ext != null && ext.text != null && ext.startOffset >= 0 &&
                    ext.selectionStart >= 0 && ext.selectionEnd >= 0 &&
                    ext.selectionStart <= ext.text.length && ext.selectionEnd <= ext.text.length
                ) {
                    val targetLocal = computeSteppedCursorOffset(ext.text, ext.selectionStart, ext.selectionEnd, delta)
                    if (ext.selectionStart == ext.selectionEnd && targetLocal == ext.selectionStart) return false
                    val docTarget = ext.startOffset + targetLocal
                    lastProgrammaticIcMutationUptimeMs = SystemClock.uptimeMillis()
                    lastEditorSelStart = docTarget
                    lastEditorSelEnd = docTarget
                    ic.setSelection(docTarget, docTarget)
                    return true
                }

                // Secondary zero-DPAD path when getExtractedText() returns null (e.g. custom WebView/hybrid InputConnection):
                if (selCollapsed && beforeProbe != null && beforeProbe.isNotEmpty() && lastEditorSelStart >= beforeProbe.length) {
                    val localTarget = computeSteppedCursorOffset(beforeProbe, beforeProbe.length, beforeProbe.length, delta)
                    val stepDelta = localTarget - beforeProbe.length
                    if (stepDelta < 0) {
                        val docTarget = (lastEditorSelStart + stepDelta).coerceAtLeast(0)
                        lastProgrammaticIcMutationUptimeMs = SystemClock.uptimeMillis()
                        if (runCatching { ic.setSelection(docTarget, docTarget) }.getOrDefault(false)) {
                            lastEditorSelStart = docTarget
                            lastEditorSelEnd = docTarget
                            return true
                        }
                    }
                }

                val maxSafeSteps = if (beforeProbe == null || beforeProbe.length <= 12) 1 else abs(delta).coerceAtMost(4)
                var movedAny = false
                for (step in 0 until maxSafeSteps) {
                    if (!sendCursorDpadKey(KeyEvent.KEYCODE_DPAD_LEFT, select = false)) break
                    movedAny = true
                }
                return movedAny
            } else {
                val afterProbe = runCatching { ic.getTextAfterCursor(32, InputConnection.GET_TEXT_WITH_STYLES) }.getOrNull()
                if (selCollapsed && afterProbe != null && afterProbe.isEmpty()) return false

                val ext = runCatching { ic.getExtractedText(ExtractedTextRequest(), InputConnection.GET_TEXT_WITH_STYLES) }.getOrNull()
                if (ext != null && ext.text != null && ext.startOffset >= 0 &&
                    ext.selectionStart >= 0 && ext.selectionEnd >= 0 &&
                    ext.selectionStart <= ext.text.length && ext.selectionEnd <= ext.text.length
                ) {
                    val targetLocal = computeSteppedCursorOffset(ext.text, ext.selectionStart, ext.selectionEnd, delta)
                    if (ext.selectionStart == ext.selectionEnd && targetLocal == ext.selectionStart) return false
                    val docTarget = ext.startOffset + targetLocal
                    lastProgrammaticIcMutationUptimeMs = SystemClock.uptimeMillis()
                    lastEditorSelStart = docTarget
                    lastEditorSelEnd = docTarget
                    ic.setSelection(docTarget, docTarget)
                    return true
                }

                if (selCollapsed && afterProbe != null && afterProbe.isNotEmpty() && lastEditorSelStart >= 0) {
                    val stepDelta = computeSteppedCursorOffset(afterProbe, 0, 0, delta)
                    if (stepDelta > 0) {
                        val docTarget = lastEditorSelStart + stepDelta
                        lastProgrammaticIcMutationUptimeMs = SystemClock.uptimeMillis()
                        if (runCatching { ic.setSelection(docTarget, docTarget) }.getOrDefault(false)) {
                            lastEditorSelStart = docTarget
                            lastEditorSelEnd = docTarget
                            return true
                        }
                    }
                }

                val maxSafeSteps = if (afterProbe == null || afterProbe.length <= 12) 1 else abs(delta).coerceAtMost(4)
                var movedAny = false
                for (step in 0 until maxSafeSteps) {
                    if (!sendCursorDpadKey(KeyEvent.KEYCODE_DPAD_RIGHT, select = false)) break
                    movedAny = true
                }
                return movedAny
            }
        }

        val keyCode = if (delta < 0) KeyEvent.KEYCODE_DPAD_LEFT else KeyEvent.KEYCODE_DPAD_RIGHT
        var movedAny = false
        repeat(abs(delta).coerceAtMost(4)) {
            if (sendCursorDpadKey(keyCode, select = select)) movedAny = true
        }
        return movedAny
    }

    internal fun makeKeyButton(
        label: String,
        weight: Float,
        isFunc: Boolean,
        highlight: Boolean = false,
        customSp: Float = -1f,
        onClick: () -> Unit
    ): TextView {
        val fill = when {
            highlight -> bgAccent
            isFunc -> bgKeyFunc
            else -> bgKeyAlpha
        }
        val stroke = if (highlight) Color.TRANSPARENT else panelBorderColor()
        val color = if (highlight) Color.WHITE else txtPrimary
        val textSp = if (customSp > 0f) {
            customSp
        } else {
            when {
                label.length == 1 -> 19.5f
                label.length == 2 -> 16.0f
                label.length <= 4 -> 14.2f
                else -> 12.5f
            }
        }
        return TextView(this).apply {
            text = label
            gravity = Gravity.CENTER
            if (highlight || isFunc || label.all { it.isDigit() }) {
                typeface = boldMediumTypeface
            }
            setTextColor(color)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, scaledSp(textSp))
            background = pressableSurfaceBg(fill, radiusDp = 10.5f, strokeColor = stroke)
            val lp = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, weight)
            lp.setMargins(dp(2.5f), dp(1.5f), dp(2.5f), dp(1.5f))
            layoutParams = lp
            setOnClickListener {
                vibrateTick()
                onClick()
            }
        }
    }
}
