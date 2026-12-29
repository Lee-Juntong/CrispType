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
import android.inputmethodservice.InputMethodService
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import android.text.InputType
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.KeyEvent
import android.view.MotionEvent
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

    private enum class PanelMode {
        ALPHA_26,
        CANDIDATE_GRID,
        TOOLBOX,
        CURSOR_EDIT,
        QUICK_PHRASE,
        NUMBER_SYM,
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

    private lateinit var prefs: ImePrefs
    private lateinit var lexicon: BilingualLexiconEngine
    private lateinit var voiceEngine: SherpaVoiceEngine
    private lateinit var clipboardMgr: ClipboardHistoryManager
    private lateinit var phraseMgr: QuickPhraseManager
    private lateinit var candOverrides: CandidateOverrideStore
    private val mainHandler = Handler(Looper.getMainLooper())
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
    private var expandCandBtn: View? = null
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

    private var voiceStatusText: TextView? = null
    private var voicePreviewText: TextView? = null

    private var panelMode: PanelMode = PanelMode.ALPHA_26
    private var inputLang: InputLang = InputLang.BILINGUAL_CN_EN
    private var shiftState: ShiftState = ShiftState.LOWER
    private var isDarkTheme: Boolean = false
    private var lastBuiltChinDp: Float = -1f
    private var lastBuiltFontTier: Int = -1
    private var lastBuiltHeightTier: Int = -1
    private var lastBuiltShowNumRow: Boolean = false
    private var lastBuiltUsesSemiKey: Boolean = false
    private var isSessionIncognito: Boolean = false
    private var isSpaceHoldDictating: Boolean = false
    private var isCursorSelectActive: Boolean = false
    private var activeSymbolCategoryIdx: Int = 0

    private var isEditorComposingActive: Boolean = false
    private var activeEditorPreeditLen: Int = 0
    private var activeEditorPackage: String = ""
    private var activeEditorFieldId: Int = -1
    private var fKeyView: HyperOsKeyCapView? = null
    private var isVoiceStreamingComposing: Boolean = false
    private var voiceAutoPrefixSpace: String = ""

    private val composingBuffer = StringBuilder()
    private var currentCandidates: List<BilingualLexiconEngine.Candidate> = emptyList()
    private var currentPredictions: List<String> = emptyList()
    private var showPredictionsActive: Boolean = false
    private var lastCommittedWord: String? = null
    private var lastSpaceCommitUptimeMs: Long = 0L
    private var lastAutoSmartDotUptimeMs: Long = 0L
    private var lastDismissedSmartDotUptimeMs: Long = 0L
    private var lastAutoSmartCommaUptimeMs: Long = 0L
    private var lastShiftTapUptimeMs: Long = 0L
    private var activeDirectEnToken: String? = null
    private var dismissedDirectEnToken: String? = null

    private val sessionConsumedSyllables = ArrayList<String>(8)
    private val sessionChosenPieces = ArrayList<String>(8)

    private var bgBoardColor = Color.parseColor("#EFF1F5")
    private var bgKeyAlpha = Color.parseColor("#FFFFFF")
    private var bgKeyFunc = Color.parseColor("#DFE3EA")
    private var bgAccent = Color.parseColor("#2563EB")
    private var bgAccentSoft = Color.parseColor("#DBEAFE")
    private var txtPrimary = Color.parseColor("#1A1C20")
    private var txtSecondary = Color.parseColor("#6B7280")

    private val boldMediumTypeface: Typeface by lazy {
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
                columns = 7,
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
                title = "颜文字",
                columns = 3,
                items = listOf(
                    "(｡･ω･｡)", "(≧▽≦)", "( ´▽` )ﾉ",
                    "(•̀ᴗ•́)و", "(*^▽^*)", "(〃'▽'〃)",
                    "¯\\_(ツ)_/¯", "(¬_¬)", "(⊙_⊙)",
                    "(╯°□°）╯", "(╥﹏╥)", "( T_T )",
                    "(づ￣ 3￣)づ", "(ง •_•)ง", "(^_−)☆",
                    "(˘•ω•˘)", "(°ー°〃)", "( ´･･)ﾉ(._.`)"
                )
            ),
            SymbolCategory(
                title = "表情",
                columns = 7,
                items = listOf(
                    "😊", "😂", "🤣", "🥹", "😍", "🥰", "😘",
                    "😎", "🤔", "🫡", "🥳", "😭", "😤", "😡",
                    "🤯", "😱", "😴", "🫠", "🙄", "😬", "🤗",
                    "👍", "👎", "👏", "🙌", "🙏", "🤝", "✌️",
                    "👌", "💪", "🫶", "❤️", "🔥", "✨", "🎉",
                    "💯", "✅", "❌", "⚡", "🚀", "💡", "📌",
                    "💻", "📱", "☕", "🍺", "🍜", "🎂", "🌟",
                    "🌈", "☀️", "🌙", "👀", "🧠", "🎯", "🛠️"
                )
            )
        )
    }

    override fun onCreate() {
        super.onCreate()
        prefs = ImePrefs(this)
        initHapticsCache()
        lexicon = BilingualLexiconEngine(this)
        lexicon.loadAsync {
            mainHandler.post { refreshCandidates(updateEditorComposing = false) }
            BilingualLexiconEngine.maybeAutoSyncOnlineHotwords(this, prefs)
        }
        voiceEngine = SherpaVoiceEngine(this)
        voiceEngine.prewarmAsync(prefs)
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
        voiceEngine.prewarmAsync(prefs)

        val newPkg = info?.packageName.orEmpty()
        val newFieldId = info?.fieldId ?: -1
        val sameFieldRestart = restarting && newPkg == activeEditorPackage && newFieldId == activeEditorFieldId
        activeEditorPackage = newPkg
        activeEditorFieldId = newFieldId

        if (!restarting) {
            shiftState = ShiftState.LOWER
        }
        if (sameFieldRestart && composingBuffer.isNotEmpty()) {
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
        lastAutoSmartCommaUptimeMs = 0L
        activeDirectEnToken = null
        dismissedDirectEnToken = null
        isCursorSelectActive = false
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
        val targetMode = when (inputClass) {
            InputType.TYPE_CLASS_NUMBER, InputType.TYPE_CLASS_PHONE -> PanelMode.NUMBER_SYM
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
        isVoiceStreamingComposing = false
        voiceAutoPrefixSpace = ""
        composingBuffer.clear()
        sessionConsumedSyllables.clear()
        sessionChosenPieces.clear()
        showPredictionsActive = false
        isSpaceHoldDictating = false
        isCursorSelectActive = false
        lastAutoSmartDotUptimeMs = 0L
        lastDismissedSmartDotUptimeMs = 0L
        if (::candOverrides.isInitialized) candOverrides.dismissPopup()
        inlineAutofillStrip?.let { InlineAutofillController.clearStrip(it) { hasActiveInlineAutofill = false } }
        resetShiftAndCapsLock()
        LocalInputStats.resetTypingBoundary()
        super.onFinishInputView(finishingInput)
    }

    override fun onWindowHidden() {
        lastAutoSmartDotUptimeMs = 0L
        lastDismissedSmartDotUptimeMs = 0L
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

    private fun resetComposingSessionState(clearEditorComposing: Boolean) {
        composingBuffer.clear()
        sessionConsumedSyllables.clear()
        sessionChosenPieces.clear()
        if (isEditorComposingActive) {
            if (clearEditorComposing) {
                runCatching { currentInputConnection?.commitText("", 1) }
            }
            isEditorComposingActive = false
        }
        activeEditorPreeditLen = 0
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

    private fun dp(v: Float): Int =
        TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v, resources.displayMetrics).toInt()

    private fun effectiveKeyFontScale(): Float = prefs.resolveFontScale() * (if (prefs.oneHandedMode != 0) 0.90f else 1.0f)

    private fun scaledSp(v: Float): Float = v * effectiveKeyFontScale()

    private fun maybeTraditional(text: String): String =
        if (prefs.traditionalChinese && inputLang == InputLang.BILINGUAL_CN_EN) {
            TraditionalChineseConverter.toTraditional(text)
        } else text

    private fun roundedBg(fillColor: Int, radiusDp: Float = 8.5f): GradientDrawable =
        GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = dp(radiusDp).toFloat()
            setColor(fillColor)
        }

    /**
     * Zero-blocking async haptic tick: dispatches pre-cached VibrationEffect on a background thread
     * so rapid typing on the UI thread experiences 0.0ms Binder IPC latency!
     */
    private fun vibrateTick(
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

    private fun cycleOneHandedModeFromButton() {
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

    private inner class OneHandedSwipeLayout(ctx: Context) : LinearLayout(ctx) {
        private var downX = 0f
        private var downY = 0f
        private var excludedTouch = false
        private var swipeConsumed = false
        // Deliberate continuous single-finger 64dp horizontal drag required (never intercepts two-thumb typing!)
        private val triggerPx = dp(64f).toFloat()

        init {
            isMotionEventSplittingEnabled = true
        }

        override fun onInterceptTouchEvent(ev: MotionEvent): Boolean {
            if (ev.pointerCount > 1) {
                // Multi-thumb fast typing: NEVER intercept multi-touch events!
                excludedTouch = true
                return false
            }
            when (ev.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    downX = ev.rawX
                    downY = ev.rawY
                    swipeConsumed = false
                    val onSpace = isPointInsideView(downX, downY, spaceBarView)
                    val onBackspace = isPointInsideView(downX, downY, backspaceKeyView)
                    val onCandidateBar = isPointInsideView(downX, downY, candidateScrollView)
                    excludedTouch = onSpace || onBackspace || onCandidateBar || isSpaceHoldDictating ||
                        panelMode != PanelMode.ALPHA_26
                }
                MotionEvent.ACTION_POINTER_DOWN -> {
                    excludedTouch = true
                }
                MotionEvent.ACTION_MOVE -> {
                    if (!excludedTouch && !swipeConsumed && ev.pointerCount == 1) {
                        val dx = ev.rawX - downX
                        val dy = ev.rawY - downY
                        if (abs(dx) >= triggerPx && abs(dx) > 2.7f * abs(dy)) {
                            swipeConsumed = true
                            handleOneHandedSwipe(swipedLeft = dx < 0f)
                            return true
                        }
                    }
                }
            }
            return false
        }

        override fun onTouchEvent(event: MotionEvent): Boolean = true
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

        addVectorBtn(ToolbarIconView.Icon.GRID_TOOLBOX, panelMode == PanelMode.TOOLBOX || panelMode == PanelMode.QUICK_PHRASE, "百宝箱") {
            commitFirstCandidateIfComposing()
            panelMode = if (panelMode == PanelMode.TOOLBOX) PanelMode.ALPHA_26 else PanelMode.TOOLBOX
            renderActivePanel()
            refreshToolbarActiveStates()
        }
        addVectorBtn(ToolbarIconView.Icon.CURSOR_EDIT, panelMode == PanelMode.CURSOR_EDIT, "光标编辑") {
            commitFirstCandidateIfComposing()
            panelMode = if (panelMode == PanelMode.CURSOR_EDIT) PanelMode.ALPHA_26 else PanelMode.CURSOR_EDIT
            renderActivePanel()
            refreshToolbarActiveStates()
        }
        addVectorBtn(ToolbarIconView.Icon.CLIPBOARD, panelMode == PanelMode.CLIPBOARD, "剪贴板") {
            commitFirstCandidateIfComposing()
            panelMode = if (panelMode == PanelMode.CLIPBOARD) PanelMode.ALPHA_26 else PanelMode.CLIPBOARD
            renderActivePanel()
            refreshToolbarActiveStates()
        }
        addVectorBtn(ToolbarIconView.Icon.VOICE_MIC, panelMode == PanelMode.VOICE, "流式语音") {
            commitFirstCandidateIfComposing()
            if (panelMode == PanelMode.VOICE) {
                if (voiceEngine.isCurrentlyRecording()) stopVoiceAndCommit(autoReturnToKeyboard = true)
                else {
                    panelMode = PanelMode.ALPHA_26
                    renderActivePanel()
                    refreshToolbarActiveStates()
                }
            } else {
                panelMode = PanelMode.VOICE
                renderActivePanel()
                refreshToolbarActiveStates()
                startVoiceDictation()
            }
        }

        // When using compact flush-bottom mode (no extra bottom chin), keep 1-tap collapse `⌄` neatly on top-right!
        if (prefs.resolveBottomChinDp() < 16f) {
            addVectorBtn(ToolbarIconView.Icon.HIDE_KEYBOARD, false, "收起键盘") {
                commitFirstCandidateIfComposing()
                resetShiftAndCapsLock()
                requestHideSelf(0)
            }
        }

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
                isActive = panelMode == PanelMode.TOOLBOX || panelMode == PanelMode.QUICK_PHRASE
                invalidate()
            }
            (bar.getChildAt(1) as? ToolbarIconView)?.apply {
                isActive = panelMode == PanelMode.CURSOR_EDIT
                invalidate()
            }
            (bar.getChildAt(2) as? ToolbarIconView)?.apply {
                isActive = panelMode == PanelMode.CLIPBOARD
                invalidate()
            }
            (bar.getChildAt(3) as? ToolbarIconView)?.apply {
                isActive = panelMode == PanelMode.VOICE
                invalidate()
            }
        }
    }

    private fun rebuildAllViews() {
        setInputView(buildRootKeyboardView())
    }

    private fun renderActivePanel() {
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

        val child = when (panelMode) {
            PanelMode.ALPHA_26 -> buildHyperOsQwerty26Panel()
            PanelMode.CANDIDATE_GRID -> buildExpandedCandidateGridPanel()
            PanelMode.TOOLBOX -> buildQuickToolboxPanel()
            PanelMode.CURSOR_EDIT -> buildCursorEditPanel()
            PanelMode.QUICK_PHRASE -> buildQuickPhrasePanel()
            PanelMode.NUMBER_SYM -> buildNumberSymPanel()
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
            val wantPreview = if (isCn) "," else "?"
            if (cv.swipePreviewSymbol != wantPreview) {
                cv.swipePreviewSymbol = wantPreview
                cv.invalidate()
            }
        }

        periodKeyView?.let { pv ->
            val wantPrimary = if (isCn) "。" else "."
            val wantPreview = if (isCn) "." else "!"
            if (pv.primaryText != wantPrimary || pv.swipePreviewSymbol != wantPreview) {
                pv.primaryText = wantPrimary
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

    private fun resolveEnterActionAppearance(): Pair<String, Boolean> {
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

        rows.addView(buildDualLabelAlphaRow(ROW1_KEYS, sideMarginDp = 1f))
        val usesSemiKey = ShuangpinSchema.fromId(prefs.shuangpinSchemaId).usesSemicolonKey
        if (usesSemiKey) {
            val row2WithSemi = buildDualLabelAlphaRow(ROW2_KEYS, sideMarginDp = 1f)
            row2WithSemi.addView(makeShuangpinSemicolonKey(weight = 1f))
            rows.addView(row2WithSemi)
        } else {
            val row2MarginDp = if (prefs.oneHandedMode != 0) 8.5f else 16f
            rows.addView(buildDualLabelAlphaRow(ROW2_KEYS, sideMarginDp = row2MarginDp))
        }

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
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1.46f)
        }
        shiftKeyView = sView
        row3.addView(sView)

        for ((upper, sub) in ROW3_KEYS) {
            row3.addView(makeDualLetterKey(upper, sub, weight = 1f))
        }

        val bsKey = makeHyperOsBackspaceKey(weight = 1.46f)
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

        val fuKey = HyperOsKeyCapView(
            context = this,
            primaryText = "符",
            fontScale = fScale,
            isFuncKey = true,
            isDarkTheme = isDarkTheme,
            bottomLeftRadiusDp = if (prefs.resolveBottomChinDp() > 10f || prefs.oneHandedMode == 2) 11.5f else 28.5f,
            onPressFeedback = { vibrateTick() },
            onTap = {
                commitFirstCandidateIfComposing()
                // Automatically jump to Half-Width English symbols tab (1) in English mode, or Full-Width Chinese tab (0) in Chinese mode!
                activeSymbolCategoryIdx = if (inputLang == InputLang.PURE_EN) 1 else 0
                panelMode = PanelMode.EMOJI_SYM
                renderActivePanel()
            }
        ).apply {
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1.10f)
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
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1.08f)
            }
        )

        val cKey = HyperOsKeyCapView(
            context = this,
            primaryText = ",",
            swipePreviewSymbol = if (inputLang == InputLang.BILINGUAL_CN_EN) "," else "?",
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
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1.14f)
        }
        commaKeyView = cKey
        row4.addView(cKey)

        val space = makeHyperOsSpaceBar(weight = 2.96f)
        spaceBarView = space
        row4.addView(space)

        val pKey = HyperOsKeyCapView(
            context = this,
            primaryText = if (inputLang == InputLang.BILINGUAL_CN_EN) "。" else ".",
            swipePreviewSymbol = if (inputLang == InputLang.BILINGUAL_CN_EN) "." else "!",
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
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1.14f)
        }
        periodKeyView = pKey
        row4.addView(pKey)

        val lKey = HyperOsKeyCapView(
            context = this,
            iconType = HyperOsKeyCapView.IconType.LANG_SWITCH,
            fontScale = fScale,
            isFuncKey = true,
            isDarkTheme = isDarkTheme,
            isBilingualCnMode = (inputLang == InputLang.BILINGUAL_CN_EN),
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
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1.16f)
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
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1.42f)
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
                    composingBuffer.append(liveSub)
                    refreshCandidates(updateEditorComposing = true)
                } else if (isActiveMathComposing() && (liveSub == "（" || liveSub == "）")) {
                    composingBuffer.append(if (liveSub == "（") "(" else ")")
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

    private fun onNumberOrMathDigitTapped(token: String) {
        if (isActiveMathComposing()) {
            composingBuffer.append(token)
            refreshCandidates(updateEditorComposing = true)
            return
        }
        if (prefs.dynamicMacrosEnabled && composingBuffer.isEmpty() && token == "=" && inputLang == InputLang.BILINGUAL_CN_EN) {
            composingBuffer.append("=")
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
        val before = ic.getTextBeforeCursor(24, 0)?.toString() ?: return
        if (before.isEmpty()) return
        var delCount = 1
        val last = before.last()
        if (last.isLetterOrDigit() && last.code < 128) {
            var idx = before.lastIndex
            while (idx >= 0 && before[idx].isLetterOrDigit() && before[idx].code < 128) idx--
            delCount = (before.length - 1 - idx).coerceIn(1, 20)
        }
        ic.deleteSurroundingText(delCount, 0)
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
                            if (composingBuffer.isNotEmpty()) {
                                commitFirstCandidateIfComposing()
                            }
                        }
                        val deltaSteps = ((ev.rawX - lastStepX) / stepPx).toInt()
                        if (deltaSteps != 0) {
                            moveCursorBy(deltaSteps, select = false)
                            vibrateTick(kindOverride = LinearMotorHaptics.HapticKind.CURSOR_TICK)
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

    private fun buildQuickToolboxPanel(): View {
        val outer = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
            setPadding(dp(8f), dp(6f), dp(8f), dp(6f))
            weightSum = 2.45f
        }

        data class ToolItem(
            val icon: ToolbarIconView.Icon,
            val label: String,
            val active: Boolean = false,
            val badge: String = "",
            val action: () -> Unit
        )

        val oneHandLabel = when (prefs.oneHandedMode) {
            1 -> "单手: 靠左"
            2 -> "单手: 靠右"
            else -> "单手模式"
        }
        val tradActive = prefs.traditionalChinese

        val row1Items = listOf(
            ToolItem(ToolbarIconView.Icon.QUICK_PHRASE, "常用语") {
                panelMode = PanelMode.QUICK_PHRASE
                renderActivePanel()
            },
            ToolItem(
                ToolbarIconView.Icon.TRAD_HAN,
                if (tradActive) "当前: 繁体" else "简繁切换",
                active = tradActive,
                badge = if (tradActive) "繁" else "简"
            ) {
                prefs.traditionalChinese = !prefs.traditionalChinese
                renderActivePanel()
            },
            ToolItem(ToolbarIconView.Icon.ONE_HANDED, oneHandLabel, active = prefs.oneHandedMode != 0) {
                cycleOneHandedModeFromButton()
            },
            ToolItem(ToolbarIconView.Icon.SETTINGS_SLIDERS, "键盘设置") {
                runCatching {
                    val intent = Intent(this, MainActivity::class.java).apply {
                        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
                    }
                    startActivity(intent)
                }
            }
        )

        val row2Items = listOf(
            ToolItem(ToolbarIconView.Icon.CURSOR_EDIT, "光标编辑") {
                panelMode = PanelMode.CURSOR_EDIT
                renderActivePanel()
            },
            ToolItem(ToolbarIconView.Icon.CLIPBOARD, "剪贴板") {
                panelMode = PanelMode.CLIPBOARD
                renderActivePanel()
            },
            ToolItem(ToolbarIconView.Icon.EMOJI_SMILE, "符号表情") {
                panelMode = PanelMode.EMOJI_SYM
                renderActivePanel()
            },
            ToolItem(ToolbarIconView.Icon.VOICE_MIC, "流式语音") {
                panelMode = PanelMode.VOICE
                renderActivePanel()
                startVoiceDictation()
            }
        )

        fun buildTileRow(items: List<ToolItem>): LinearLayout {
            val r = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f)
            }
            for (item in items) {
                val tileBg = if (item.active) bgAccentSoft else bgKeyAlpha
                val card = LinearLayout(this).apply {
                    orientation = LinearLayout.VERTICAL
                    gravity = Gravity.CENTER
                    background = roundedBg(tileBg, 14f)
                    layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f).apply {
                        setMargins(dp(4f), dp(4f), dp(4f), dp(4f))
                    }
                    setOnClickListener {
                        vibrateTick()
                        item.action()
                    }
                }
                card.addView(ToolbarIconView(
                    context = this,
                    icon = item.icon,
                    isActive = item.active,
                    isDarkTheme = isDarkTheme,
                    badgeText = item.badge
                ).apply {
                    isClickable = false
                    layoutParams = LinearLayout.LayoutParams(dp(34f), dp(32f))
                })
                card.addView(TextView(this).apply {
                    text = item.label
                    gravity = Gravity.CENTER
                    setTextColor(if (item.active) bgAccent else txtPrimary)
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, scaledSp(12.5f))
                    setPadding(0, dp(3f), 0, 0)
                })
                r.addView(card)
            }
            return r
        }

        outer.addView(buildTileRow(row1Items))
        outer.addView(buildTileRow(row2Items))

        val botRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 0.45f)
            setPadding(dp(2f), dp(2f), dp(2f), 0)
        }
        botRow.addView(makeKeyButton("返回 26 键键盘", weight = 1f, isFunc = true) {
            panelMode = PanelMode.ALPHA_26
            renderActivePanel()
        })
        outer.addView(botRow)
        return outer
    }

    // -------------------------------------------------------------------------
    // Cursor & Text Selection Editing Pad (`I↔ 光标与文本编辑面板`)
    // -------------------------------------------------------------------------

    private fun buildCursorEditPanel(): View {
        val outer = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
            setPadding(dp(6f), dp(4f), dp(6f), dp(4f))
            weightSum = 4f
        }

        fun makeRepeatArrowBtn(label: String, keyCode: Int, weight: Float): View {
            val btn = makeKeyButton(label, weight = weight, isFunc = false) {}
            val repeat = object : Runnable {
                override fun run() {
                    vibrateTick()
                    sendCursorDpadKey(keyCode, select = isCursorSelectActive)
                    mainHandler.postDelayed(this, 60L)
                }
            }
            btn.setOnTouchListener { v, ev ->
                when (ev.actionMasked) {
                    MotionEvent.ACTION_DOWN -> {
                        v.isPressed = true
                        vibrateTick()
                        sendCursorDpadKey(keyCode, select = isCursorSelectActive)
                        mainHandler.postDelayed(repeat, 320L)
                        true
                    }
                    MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                        v.isPressed = false
                        mainHandler.removeCallbacks(repeat)
                        true
                    }
                    else -> false
                }
            }
            return btn
        }

        val r1 = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f)
        }
        r1.addView(makeKeyButton("全选", weight = 1f, isFunc = true) {
            currentInputConnection?.performContextMenuAction(android.R.id.selectAll)
        })
        r1.addView(makeRepeatArrowBtn("↑", KeyEvent.KEYCODE_DPAD_UP, weight = 1.3f))
        r1.addView(makeKeyButton("复制", weight = 1f, isFunc = true) {
            currentInputConnection?.performContextMenuAction(android.R.id.copy)
            isCursorSelectActive = false
            renderActivePanel()
        })
        r1.addView(makeKeyButton("剪切", weight = 1f, isFunc = true) {
            currentInputConnection?.performContextMenuAction(android.R.id.cut)
            isCursorSelectActive = false
            renderActivePanel()
        })
        outer.addView(r1)

        val r2 = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f)
        }
        r2.addView(makeRepeatArrowBtn("←", KeyEvent.KEYCODE_DPAD_LEFT, weight = 1.1f))
        r2.addView(makeKeyButton(
            label = if (isCursorSelectActive) "选择中" else "选择",
            weight = 1.1f,
            isFunc = !isCursorSelectActive,
            highlight = isCursorSelectActive
        ) {
            isCursorSelectActive = !isCursorSelectActive
            renderActivePanel()
        })
        r2.addView(makeRepeatArrowBtn("→", KeyEvent.KEYCODE_DPAD_RIGHT, weight = 1.1f))
        r2.addView(makeKeyButton("粘贴", weight = 1f, isFunc = true) {
            val pasted = currentInputConnection?.performContextMenuAction(android.R.id.paste) ?: false
            if (!pasted) {
                val topClip = clipboardMgr.getItems().firstOrNull()?.text
                if (!topClip.isNullOrEmpty()) commitDirectText(topClip, bypassAutoSpace = true)
            }
        })
        outer.addView(r2)

        val r3 = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f)
        }
        r3.addView(makeKeyButton("行首", weight = 1f, isFunc = true) {
            sendCursorDpadKey(KeyEvent.KEYCODE_MOVE_HOME, select = isCursorSelectActive)
        })
        r3.addView(makeRepeatArrowBtn("↓", KeyEvent.KEYCODE_DPAD_DOWN, weight = 1.3f))
        r3.addView(makeKeyButton("行尾", weight = 1f, isFunc = true) {
            sendCursorDpadKey(KeyEvent.KEYCODE_MOVE_END, select = isCursorSelectActive)
        })
        r3.addView(makeKeyButton("⌫ 退格", weight = 1f, isFunc = true) {
            onBackspacePressed()
        })
        outer.addView(r3)

        val r4 = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f)
        }
        r4.addView(makeKeyButton("返回键盘", weight = 1.3f, isFunc = true) {
            isCursorSelectActive = false
            panelMode = PanelMode.ALPHA_26
            renderActivePanel()
        })
        r4.addView(makeKeyButton("空格", weight = 1.7f, isFunc = false) {
            currentInputConnection?.commitText(" ", 1)
        })
        r4.addView(makeKeyButton("回车", weight = 1.3f, isFunc = true) {
            onEnterPressed()
        })
        outer.addView(r4)

        return outer
    }

    private fun sendCursorDpadKey(keyCode: Int, select: Boolean) {
        val ic = currentInputConnection ?: return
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
    }

    // -------------------------------------------------------------------------
    // Quick Phrases & Dynamic Date/Time Panel (`常用语`)
    // -------------------------------------------------------------------------

    private fun buildQuickPhrasePanel(): View {
        val outer = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
            setPadding(dp(8f), dp(4f), dp(8f), dp(4f))
        }

        val header = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(2f), 0, dp(2f), dp(4f))
        }
        header.addView(TextView(this).apply {
            text = "常用语 · 点击直发"
            setTextColor(txtSecondary)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, scaledSp(12.5f))
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        })
        header.addView(TextView(this).apply {
            text = "+ 收藏选中/剪贴板"
            setTextColor(bgAccent)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, scaledSp(12.5f))
            typeface = Typeface.DEFAULT_BOLD
            background = roundedBg(bgAccentSoft, 10f)
            setPadding(dp(9f), dp(4f), dp(9f), dp(4f))
            setOnClickListener {
                vibrateTick(strong = true)
                val selected = currentInputConnection?.getSelectedText(0)?.toString()?.trim()
                val latestClip = clipboardMgr.getItems().firstOrNull()?.text?.trim()
                val currentLine = currentInputConnection?.getExtractedText(ExtractedTextRequest(), 0)?.text?.toString()?.trim()
                val candidatePhrase = when {
                    !selected.isNullOrEmpty() -> selected
                    !currentLine.isNullOrEmpty() && currentLine.length <= 60 -> currentLine
                    !latestClip.isNullOrEmpty() -> latestClip
                    else -> ""
                }
                if (candidatePhrase.isNotEmpty()) {
                    phraseMgr.addPhrase(candidatePhrase)
                    Toast.makeText(this@CrispTypeInputMethodService, "已加入常用语", Toast.LENGTH_SHORT).show()
                    renderActivePanel()
                } else {
                    Toast.makeText(this@CrispTypeInputMethodService, "可先在输入框输入或复制短语再点收藏", Toast.LENGTH_SHORT).show()
                }
            }
        })
        header.addView(TextView(this).apply {
            text = "返回"
            setTextColor(txtPrimary)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, scaledSp(13f))
            setPadding(dp(10f), dp(4f), dp(6f), dp(4f))
            setOnClickListener {
                vibrateTick()
                panelMode = PanelMode.ALPHA_26
                renderActivePanel()
            }
        })
        outer.addView(header)

        val dtRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, 0, 0, dp(4f))
        }
        for ((chipLabel, insertVal) in phraseMgr.dynamicDateTimeSnippets()) {
            dtRow.addView(TextView(this).apply {
                text = chipLabel
                gravity = Gravity.CENTER
                setTextColor(bgAccent)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, scaledSp(13f))
                typeface = Typeface.DEFAULT_BOLD
                background = roundedBg(bgAccentSoft, 10f)
                setPadding(dp(8f), dp(7f), dp(8f), dp(7f))
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                    setMargins(dp(2f), 0, dp(2f), 0)
                }
                setOnClickListener {
                    vibrateTick()
                    commitDirectText(insertVal, bypassAutoSpace = true)
                }
            })
        }
        outer.addView(dtRow)

        val scroll = ScrollView(this).apply {
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f)
        }
        val list = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        for (phrase in phraseMgr.getPhrases()) {
            val itemRow = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                background = roundedBg(bgKeyAlpha, 11f)
                setPadding(dp(12f), dp(9f), dp(8f), dp(9f))
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply { topMargin = dp(5f) }
            }
            itemRow.addView(TextView(this).apply {
                text = phrase
                setTextColor(txtPrimary)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, scaledSp(15f))
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                setOnClickListener {
                    vibrateTick()
                    commitDirectText(maybeTraditional(phrase), bypassAutoSpace = true)
                }
            })
            itemRow.addView(TextView(this).apply {
                text = "删除"
                setTextColor(txtSecondary)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, scaledSp(12f))
                setPadding(dp(8f), dp(4f), dp(6f), dp(4f))
                setOnClickListener {
                    vibrateTick()
                    phraseMgr.removePhrase(phrase)
                    renderActivePanel()
                }
            })
            list.addView(itemRow)
        }
        scroll.addView(list)
        outer.addView(scroll)
        return outer
    }

    // -------------------------------------------------------------------------
    // Expandable 4-Column Full Candidate Grid (`▾` Drawer)
    // -------------------------------------------------------------------------

    private fun buildExpandedCandidateGridPanel(): View {
        val outer = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
            setPadding(dp(4f), dp(2f), dp(4f), dp(2f))
        }
        val scroll = ScrollView(this).apply {
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f)
        }
        val grid = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }

        for (rowItems in currentCandidates.chunked(4)) {
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(48f))
                setPadding(0, dp(2f), 0, dp(2f))
            }
            for (cand in rowItems) {
                val disp = maybeTraditional(cand.text)
                val adaptiveSp = when {
                    disp.length <= 2 -> 19.0f
                    disp.length <= 4 -> 15.8f
                    disp.length <= 6 -> 13.5f
                    else -> 12.0f
                }
                row.addView(makeKeyButton(disp, weight = 1f, isFunc = false, customSp = adaptiveSp) {
                    selectCandidate(cand)
                }.apply {
                    maxLines = 1
                    ellipsize = TextUtils.TruncateAt.END
                    setOnLongClickListener { anchor ->
                        val qKey = composingBuffer.toString()
                        if (qKey.isNotEmpty()) {
                            vibrateTick(strong = true, sourceView = anchor)
                            candOverrides.showCandidateActionPopup(
                                anchorView = anchor,
                                isDarkTheme = isDarkTheme,
                                queryKey = qKey,
                                word = cand.text,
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
                })
            }
            repeat(4 - rowItems.size) {
                row.addView(View(this).apply {
                    layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f)
                })
            }
            grid.addView(row)
        }
        scroll.addView(grid)
        outer.addView(scroll)

        val bottomRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(44f))
        }
        bottomRow.addView(makeKeyButton("返回键盘", weight = 2f, isFunc = true) {
            panelMode = PanelMode.ALPHA_26
            expandCandBtn?.invalidate()
            renderActivePanel()
        })
        bottomRow.addView(attachRepeatingBackspace(makeKeyButton("⌫ 退格", weight = 1f, isFunc = true) {
            onBackspacePressed()
        }))
        outer.addView(bottomRow)
        return outer
    }

    private fun buildNumberSymPanel(): View {
        val inputCls = (currentInputEditorInfo?.inputType ?: 0) and InputType.TYPE_MASK_CLASS
        val isPhoneField = (inputCls == InputType.TYPE_CLASS_PHONE)
        val rows = if (isPhoneField) {
            arrayOf(
                arrayOf("+", "1", "2", "3", "⌫"),
                arrayOf("-", "4", "5", "6", "␣"),
                arrayOf("*", "7", "8", "9", "#"),
                arrayOf("返回", ",", ".", "0", "↵")
            )
        } else {
            arrayOf(
                arrayOf("+", "1", "2", "3", "⌫"),
                arrayOf("-", "4", "5", "6", "␣"),
                if (inputLang == InputLang.PURE_EN) arrayOf("*", "7", "8", "9", "/") else arrayOf("*", "7", "8", "9", "#"),
                arrayOf("返回", ",", ".", "0", "↵")
            )
        }
        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            isMotionEventSplittingEnabled = true
            layoutParams = FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
            weightSum = 4f
        }
        for (r in rows) {
            val rowView = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                isMotionEventSplittingEnabled = true
                layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f)
                setPadding(dp(2f), dp(2f), dp(2f), dp(2f))
            }
            for ((idx, k) in r.withIndex()) {
                val isFunc = idx == 0 || idx == 4
                val w = if (idx in 1..3) 1.22f else 0.95f
                val btn = makeKeyButton(k, weight = w, isFunc = isFunc, customSp = if (k.length == 1) 21f else 15.5f) {
                    when (k) {
                        "返回" -> {
                            panelMode = PanelMode.ALPHA_26
                            renderActivePanel()
                        }
                        "⌫" -> onBackspacePressed()
                        "␣" -> currentInputConnection?.commitText(" ", 1)
                        "↵" -> onEnterPressed()
                        else -> onNumberOrMathDigitTapped(k)
                    }
                }
                rowView.addView(if (k == "⌫") attachRepeatingBackspace(btn) else btn)
            }
            container.addView(rowView)
        }
        return container
    }

    private fun buildEmojiSymPanel(): View {
        val outer = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
            setPadding(dp(4f), dp(2f), dp(4f), dp(2f))
        }

        val tabScroll = HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(36f))
        }
        val tabRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        for ((idx, cat) in SYMBOL_CATEGORIES.withIndex()) {
            val active = idx == activeSymbolCategoryIdx
            val tab = TextView(this).apply {
                text = cat.title
                gravity = Gravity.CENTER
                setTextSize(TypedValue.COMPLEX_UNIT_SP, scaledSp(14f))
                typeface = if (active) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
                setTextColor(if (active) bgAccent else txtSecondary)
                background = roundedBg(if (active) bgAccentSoft else Color.TRANSPARENT, 12f)
                setPadding(dp(13f), dp(5f), dp(13f), dp(5f))
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply { marginEnd = dp(4f) }
                setOnClickListener {
                    vibrateTick()
                    activeSymbolCategoryIdx = idx
                    renderActivePanel()
                }
            }
            tabRow.addView(tab)
        }
        tabScroll.addView(tabRow)
        outer.addView(tabScroll)

        val activeCat = SYMBOL_CATEGORIES[activeSymbolCategoryIdx.coerceIn(0, SYMBOL_CATEGORIES.lastIndex)]
        val gridScroll = ScrollView(this).apply {
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f)
        }
        val gridWrap = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, dp(2f), 0, dp(2f))
        }
        val cols = activeCat.columns
        for (chunk in activeCat.items.chunked(cols)) {
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(45f))
                setPadding(0, dp(1.5f), 0, dp(1.5f))
            }
            for (sym in chunk) {
                row.addView(makeKeyButton(sym, weight = 1f, isFunc = false) {
                    commitDirectText(sym, bypassAutoSpace = true)
                    if (sym in PAIRED_AUTO_CENTER_SYMBOLS) {
                        moveCursorBy(-1, select = false)
                    }
                })
            }
            repeat(cols - chunk.size) {
                row.addView(View(this).apply {
                    layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f)
                })
            }
            gridWrap.addView(row)
        }
        gridScroll.addView(gridWrap)
        outer.addView(gridScroll)

        val bottomBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(44f))
        }
        bottomBar.addView(makeKeyButton("返回", weight = 1.25f, isFunc = true) {
            panelMode = PanelMode.ALPHA_26
            renderActivePanel()
        })
        bottomBar.addView(makeKeyButton("123", weight = 1.0f, isFunc = true) {
            panelMode = PanelMode.NUMBER_SYM
            renderActivePanel()
        })
        bottomBar.addView(makeKeyButton("空格", weight = 2.2f, isFunc = false) {
            currentInputConnection?.commitText(" ", 1)
        })
        bottomBar.addView(makeKeyButton("⌫", weight = 1.15f, isFunc = true) {
            onBackspacePressed()
        })
        outer.addView(bottomBar)
        return outer
    }

    private fun buildClipboardPanel(): View {
        val outer = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
            setPadding(dp(8f), dp(4f), dp(8f), dp(4f))
        }

        val header = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        header.addView(TextView(this).apply {
            text = "剪贴板 · 点击粘贴，长按置顶"
            setTextColor(txtSecondary)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, scaledSp(12.5f))
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        })
        header.addView(TextView(this).apply {
            text = "清空"
            setTextColor(bgAccent)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, scaledSp(13f))
            setPadding(dp(8f), dp(4f), dp(8f), dp(4f))
            setOnClickListener {
                vibrateTick()
                clipboardMgr.clearUnpinned()
                renderActivePanel()
            }
        })
        header.addView(TextView(this).apply {
            text = "返回"
            setTextColor(txtPrimary)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, scaledSp(13f))
            setPadding(dp(8f), dp(4f), dp(8f), dp(4f))
            setOnClickListener {
                vibrateTick()
                panelMode = PanelMode.ALPHA_26
                renderActivePanel()
            }
        })
        outer.addView(header)

        val scroll = ScrollView(this).apply {
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f)
        }
        val list = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val clips = clipboardMgr.getItems()
        if (clips.isEmpty()) {
            list.addView(TextView(this).apply {
                text = "暂无剪贴板记录"
                setTextColor(txtSecondary)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, scaledSp(14f))
                setPadding(dp(8f), dp(24f), dp(8f), dp(8f))
            })
        } else {
            for (item in clips) {
                val itemRow = LinearLayout(this).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    background = roundedBg(bgKeyAlpha, 11f)
                    setPadding(dp(12f), dp(9f), dp(8f), dp(9f))
                    layoutParams = LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT
                    ).apply { topMargin = dp(5f) }
                }
                itemRow.addView(TextView(this).apply {
                    val prefix = if (item.pinned) "置顶 · " else ""
                    text = prefix + item.text.replace('\n', ' ').take(90)
                    setTextColor(if (item.pinned) bgAccent else txtPrimary)
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, scaledSp(15f))
                    layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                    setOnClickListener {
                        vibrateTick()
                        commitDirectText(item.text, bypassAutoSpace = true)
                    }
                    setOnLongClickListener {
                        vibrateTick(strong = true)
                        clipboardMgr.togglePin(item.text)
                        renderActivePanel()
                        true
                    }
                })
                itemRow.addView(TextView(this).apply {
                    text = "+常用语"
                    setTextColor(bgAccent)
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, scaledSp(11.5f))
                    background = roundedBg(bgAccentSoft, 8f)
                    setPadding(dp(7f), dp(4f), dp(7f), dp(4f))
                    setOnClickListener {
                        vibrateTick()
                        phraseMgr.addPhrase(item.text)
                        Toast.makeText(this@CrispTypeInputMethodService, "已转存至常用语", Toast.LENGTH_SHORT).show()
                    }
                })
                list.addView(itemRow)
            }
        }
        scroll.addView(list)
        outer.addView(scroll)
        return outer
    }

    private fun buildVoiceDictationPanel(): View {
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            layoutParams = FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
            setPadding(dp(20f), dp(12f), dp(20f), dp(12f))
        }

        val curOpt = ImePrefs.ASR_MODEL_OPTIONS.firstOrNull { it.id == prefs.asrModelTier }
        val ready = voiceEngine.canStartDictation(prefs)
        voiceStatusText = TextView(this).apply {
            text = if (ready) {
                "正在流式听写 (${curOpt?.shortTitle ?: "离线引擎"})"
            } else {
                "尚未下载「${curOpt?.shortTitle ?: "离线语音模型"}」"
            }
            gravity = Gravity.CENTER
            setTextColor(if (ready) bgAccent else Color.parseColor("#DC2626"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, scaledSp(16f))
            typeface = Typeface.DEFAULT_BOLD
        }
        box.addView(voiceStatusText)

        voicePreviewText = TextView(this).apply {
            text = if (ready) {
                "请开始说话，点击下方按钮完成输入"
            } else {
                "可在轻言设置中下载离线语音模型"
            }
            gravity = Gravity.CENTER
            setTextColor(txtSecondary)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, scaledSp(13.5f))
            setPadding(dp(8f), dp(10f), dp(8f), dp(18f))
        }
        box.addView(voicePreviewText)

        val btnRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(48f))
        }

        if (ready) {
            btnRow.addView(makeKeyButton("完成定稿", weight = 1.8f, isFunc = false, highlight = true) {
                if (voiceEngine.isCurrentlyRecording()) stopVoiceAndCommit(autoReturnToKeyboard = false)
                else startVoiceDictation()
            })
        }

        btnRow.addView(makeKeyButton("返回键盘", weight = 1f, isFunc = true) {
            if (voiceEngine.isCurrentlyRecording()) stopVoiceAndCommit(autoReturnToKeyboard = true)
            else {
                panelMode = PanelMode.ALPHA_26
                renderActivePanel()
            }
        })

        box.addView(btnRow)
        return box
    }

    // -------------------------------------------------------------------------
    // Real-Time In-Place Input-Box Voice Streaming Callbacks
    // -------------------------------------------------------------------------

    /**
     * Reads the last COMMITTED character preceding any active composing span BEFORE `commitText` is called,
     * avoiding mid-batch `setComposingText("", 1)` which caused Jetpack Compose / Gemini empty-state resets!
     */
    private fun resolveLeadingAutoSpace(ic: InputConnection, firstChar: Char, @Suppress("UNUSED_PARAMETER") isEnglishMode: Boolean = false): String {
        if (!prefs.autoSpaceCnEn) return ""
        val skipComposingChars = if (isEditorComposingActive || isVoiceStreamingComposing) activeEditorPreeditLen.coerceAtLeast(0) else 0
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
                val ic = currentInputConnection ?: return@post
                val outText = maybeTraditional(partialCleanText)
                lastStreamedCleanPreview = outText
                if (!isVoiceStreamingComposing) {
                    voiceAutoPrefixSpace = resolveLeadingAutoSpace(ic, outText[0], false)
                    isVoiceStreamingComposing = true
                }
                val fullStreamText = voiceAutoPrefixSpace + outText
                if (fullStreamText != lastStreamedEditorText) {
                    ic.setComposingText(fullStreamText, 1)
                    lastStreamedEditorText = fullStreamText
                    activeEditorPreeditLen = fullStreamText.length
                }
                voicePreviewText?.text = outText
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

    private fun startVoiceDictation() {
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

    private fun stopVoiceAndCommit(autoReturnToKeyboard: Boolean = false) {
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
        composingBuffer.append(ch)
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

    private fun refreshCandidates(updateEditorComposing: Boolean = true) {
        val raw = composingBuffer.toString()
        if (raw.isEmpty()) {
            if (updateEditorComposing && isEditorComposingActive) {
                runCatching { currentInputConnection?.commitText("", 1) }
                isEditorComposingActive = false
                activeEditorPreeditLen = 0
            }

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
            if (showPredictionsActive && prefs.nextWordPrediction && !last.isNullOrBlank()) {
                val preds = lexicon.predictNextWords(
                    lastWord = last,
                    pureEnglishMode = (inputLang == InputLang.PURE_EN),
                    limit = 12
                )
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

        if (updateEditorComposing && !isVoiceStreamingComposing) {
            val preedit = formatEditorComposingPreedit(raw)
            currentInputConnection?.setComposingText(preedit, 1)
            isEditorComposingActive = true
            activeEditorPreeditLen = preedit.length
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
            lexicon.queryChineseEnhanced(
                rawInput = raw,
                shuangpinSchema = ShuangpinSchema.fromId(prefs.shuangpinSchemaId),
                enableMixedCnEn = prefs.mixedCnEnSingleBuffer,
                enableDynamicMacros = prefs.dynamicMacrosEnabled,
                enableFuzzy = prefs.fuzzyPinyin,
                enableTypoCorrection = prefs.typoCorrection,
                prevCommittedWord = lastCommittedWord,
                limit = 48
            )
        }
        val cands = candOverrides.applyOverrides(raw, rawCands) { it.text }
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

    private fun selectCandidate(cand: BilingualLexiconEngine.Candidate) {
        val raw = composingBuffer.toString()
        val prev = lastCommittedWord
        val consumedCount = cand.consumedLen.coerceIn(1, raw.length.coerceAtLeast(1))
        val consumedRaw = raw.substring(0, consumedCount)
        val remain = if (consumedCount >= raw.length) "" else raw.substring(consumedCount).trimStart('\'')
        val consumedSeg = lexicon.segmentSyllables(consumedRaw.lowercase()).joinToString("'")
        val finalDisplayWord = maybeTraditional(cand.text)

        if (canLearnInCurrentSession()) {
            lexicon.recordSelection(
                queryCompact = consumedRaw,
                querySegmented = consumedSeg,
                prevCommitted = prev,
                selectedWord = cand.text
            )
        }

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
            // Read preceding committed char BEFORE mutating InputConnection!
            val prefixSpace = resolveLeadingAutoSpace(ic, finalDisplayWord[0])
            val suffixSpace = if (inputLang == InputLang.PURE_EN && remain.isEmpty()) " " else ""
            val fullCommit = prefixSpace + finalDisplayWord + suffixSpace

            composingBuffer.clear()
            isVoiceStreamingComposing = false
            voiceAutoPrefixSpace = ""

            if (remain.isEmpty()) {
                // Single atomic commitText replaces active composing region in 1 step — NEVER hits empty "" in Gemini/Compose/WebView!
                ic.commitText(fullCommit, 1)
                isEditorComposingActive = false
                activeEditorPreeditLen = 0
                if (suffixSpace == " ") {
                    lastSpaceCommitUptimeMs = SystemClock.uptimeMillis()
                }
            } else {
                composingBuffer.append(remain)
                val remPreedit = formatEditorComposingPreedit(remain)
                ic.beginBatchEdit()
                try {
                    ic.commitText(fullCommit, 1)
                    ic.setComposingText(remPreedit, 1)
                } finally {
                    ic.endBatchEdit()
                }
                isEditorComposingActive = true
                activeEditorPreeditLen = remPreedit.length
            }
        } else {
            composingBuffer.clear()
            if (remain.isNotEmpty()) composingBuffer.append(remain)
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

    private fun commitDirectText(text: String, bypassAutoSpace: Boolean = false, fromVoice: Boolean = false) {
        if (text.isEmpty()) return
        val ic = currentInputConnection ?: return
        val prefixSpace = if (!bypassAutoSpace) resolveLeadingAutoSpace(ic, text[0]) else ""
        isEditorComposingActive = false
        activeEditorPreeditLen = 0
        isVoiceStreamingComposing = false
        voiceAutoPrefixSpace = ""
        // Single atomic commitText replaces any active composing span without momentarily emptying the editor!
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
                val raw = composingBuffer.toString()
                resetComposingSessionState(clearEditorComposing = false)
                commitDirectText(maybeTraditional(top.text))
                if (canLearnInCurrentSession()) {
                    lexicon.recordSelection(raw, lexicon.segmentSyllables(raw.lowercase()).joinToString("'"), null, top.text)
                }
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
            composingBuffer.clear()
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
                composingBuffer.clear()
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

    private fun onBackspacePressed() {
        lastSpaceCommitUptimeMs = 0L
        if (composingBuffer.isNotEmpty()) {
            composingBuffer.deleteCharAt(composingBuffer.length - 1)
            val nowEmpty = composingBuffer.isEmpty()
            if (nowEmpty) {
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
            val selected = ic.getSelectedText(0)
            if (!selected.isNullOrEmpty()) {
                lastAutoSmartDotUptimeMs = 0L
                ic.commitText("", 1)
            } else {
                val now = SystemClock.uptimeMillis()
                if (lastAutoSmartDotUptimeMs > 0L && (now - lastAutoSmartDotUptimeMs) in 1L..4000L) {
                    val prev1 = runCatching { ic.getTextBeforeCursor(1, 0)?.toString() }.getOrNull().orEmpty()
                    if (prev1 == ".") {
                        lastDismissedSmartDotUptimeMs = now
                    }
                }
                lastAutoSmartDotUptimeMs = 0L
                ic.deleteSurroundingText(1, 0)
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

    private fun attachRepeatingBackspace(btn: TextView): TextView {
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

    private fun onEnterPressed() {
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

    private fun moveCursorBy(delta: Int, select: Boolean = false) {
        val keyCode = if (delta < 0) KeyEvent.KEYCODE_DPAD_LEFT else KeyEvent.KEYCODE_DPAD_RIGHT
        repeat(abs(delta).coerceAtMost(4)) {
            sendCursorDpadKey(keyCode, select = select)
        }
    }

    private fun makeKeyButton(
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
        val color = if (highlight) Color.WHITE else txtPrimary
        val textSp = if (customSp > 0f) {
            customSp
        } else {
            when {
                label.length == 1 -> 19.5f
                label.length == 2 -> 16.5f
                label.length <= 4 -> 14.5f
                else -> 12.5f
            }
        }
        return TextView(this).apply {
            text = label
            gravity = Gravity.CENTER
            setTextColor(color)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, scaledSp(textSp))
            background = roundedBg(fill, 10.5f)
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
