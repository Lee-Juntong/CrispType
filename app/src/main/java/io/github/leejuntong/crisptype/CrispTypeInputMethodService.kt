// SPDX-License-Identifier: LicenseRef-MITNC-1.1
// Rights-Reserved: TDM reserved under EU 2019/790 Art. 4(3) and global equivalents; see LICENSE.

package io.github.leejuntong.crisptype

import android.content.ComponentCallbacks2
import android.content.Intent
import android.content.res.Configuration
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.inputmethodservice.InputMethodService
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import android.text.InputType
import android.util.TypedValue
import android.view.Gravity
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.WindowInsets
import android.view.inputmethod.EditorInfo
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import kotlin.math.abs

/**
 * CrispType (轻言) Bilingual & Voice Disfluency Android IME Service (v1.2.0 — HyperOS Minimalist UI Edition).
 */
class CrispTypeInputMethodService : InputMethodService() {

    private enum class PanelMode { ALPHA_26, PINYIN_T9, NUMBER_SYM, EMOJI_SYM, CLIPBOARD, VOICE }
    private enum class InputLang { BILINGUAL_CN_EN, PURE_EN }

    private lateinit var prefs: ImePrefs
    private lateinit var lexicon: BilingualLexiconEngine
    private lateinit var voiceEngine: SherpaVoiceEngine
    private lateinit var clipboardMgr: ClipboardHistoryManager
    private val mainHandler = Handler(Looper.getMainLooper())

    private var rootContainer: LinearLayout? = null
    private var preeditTextView: TextView? = null
    private var toolbarContainer: LinearLayout? = null
    private var candidateStripLayout: LinearLayout? = null
    private var bodyFrame: FrameLayout? = null
    private var voiceStatusText: TextView? = null
    private var voicePreviewText: TextView? = null

    private var panelMode: PanelMode = PanelMode.ALPHA_26
    private var inputLang: InputLang = InputLang.BILINGUAL_CN_EN
    private var isShifted: Boolean = false
    private var isDarkTheme: Boolean = false

    private val composingBuffer = StringBuilder()
    private var currentCandidates: List<BilingualLexiconEngine.Candidate> = emptyList()
    private var lastCommittedWord: String? = null

    private var bgBoardColor = Color.parseColor("#EFF1F5")
    private var bgKeyAlpha = Color.parseColor("#FFFFFF")
    private var bgKeyFunc = Color.parseColor("#DFE3EA")
    private var bgAccent = Color.parseColor("#2563EB")
    private var txtPrimary = Color.parseColor("#1A1C20")
    private var txtSecondary = Color.parseColor("#6B7280")

    companion object {
        private val ROW1_KEYS = arrayOf(
            "Q" to "1", "W" to "2", "E" to "3", "R" to "4", "T" to "5",
            "Y" to "6", "U" to "7", "I" to "8", "O" to "9", "P" to "0"
        )
        private val ROW2_KEYS = arrayOf(
            "A" to "~", "S" to "!", "D" to "@", "F" to "#", "G" to "%",
            "H" to "“", "J" to "”", "K" to "*", "L" to "?"
        )
        private val ROW3_KEYS = arrayOf(
            "Z" to "(", "X" to ")", "C" to "-", "V" to "_",
            "B" to ":", "N" to ";", "M" to "、"
        )
    }

    override fun onCreate() {
        super.onCreate()
        prefs = ImePrefs(this)
        lexicon = BilingualLexiconEngine(this)
        lexicon.loadAsync {
            mainHandler.post { refreshCandidates() }
        }
        voiceEngine = SherpaVoiceEngine(this)
        clipboardMgr = ClipboardHistoryManager(this)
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
        panelMode = if (prefs.useT9Layout) PanelMode.PINYIN_T9 else PanelMode.ALPHA_26
        return buildRootKeyboardView()
    }

    override fun onStartInputView(info: EditorInfo?, restarting: Boolean) {
        super.onStartInputView(info, restarting)
        applyThemePalette()
        clipboardMgr.captureLatestClip()
        composingBuffer.clear()
        currentCurrentInputConnectionSetComposing("")

        val inputClass = (info?.inputType ?: 0) and InputType.TYPE_MASK_CLASS
        panelMode = when (inputClass) {
            InputType.TYPE_CLASS_NUMBER, InputType.TYPE_CLASS_PHONE -> PanelMode.NUMBER_SYM
            else -> if (prefs.useT9Layout) PanelMode.PINYIN_T9 else PanelMode.ALPHA_26
        }
        rebuildAllViews()
    }

    private fun applyThemePalette() {
        val nightFlags = resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK
        isDarkTheme = nightFlags == Configuration.UI_MODE_NIGHT_YES
        if (isDarkTheme) {
            bgBoardColor = Color.parseColor("#14161C")
            bgKeyAlpha = Color.parseColor("#2A2D39")
            bgKeyFunc = Color.parseColor("#1D2029")
            bgAccent = Color.parseColor("#3B82F6")
            txtPrimary = Color.parseColor("#F3F4F6")
            txtSecondary = Color.parseColor("#8E95A4")
        } else {
            bgBoardColor = Color.parseColor("#EFF1F5")
            bgKeyAlpha = Color.parseColor("#FFFFFF")
            bgKeyFunc = Color.parseColor("#DFE3EA")
            bgAccent = Color.parseColor("#2563EB")
            txtPrimary = Color.parseColor("#1A1C20")
            txtSecondary = Color.parseColor("#6B7280")
        }
    }

    private fun dp(v: Float): Int =
        TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v, resources.displayMetrics).toInt()

    private fun roundedBg(fillColor: Int, radiusDp: Float = 8.5f): GradientDrawable =
        GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = dp(radiusDp).toFloat()
            setColor(fillColor)
        }

    private fun vibrateTick(strong: Boolean = false) {
        if (!prefs.hapticFeedback) return
        try {
            val vib: Vibrator? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                (getSystemService(VIBRATOR_MANAGER_SERVICE) as? VibratorManager)?.defaultVibrator
            } else {
                @Suppress("DEPRECATION")
                getSystemService(VIBRATOR_SERVICE) as? Vibrator
            }
            if (vib == null || !vib.hasVibrator()) return
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                val effect = if (strong) {
                    VibrationEffect.createPredefined(VibrationEffect.EFFECT_CLICK)
                } else {
                    VibrationEffect.createPredefined(VibrationEffect.EFFECT_TICK)
                }
                vib.vibrate(effect)
            } else {
                val dur = if (strong) 14L else prefs.hapticStrengthMs.toLong()
                vib.vibrate(VibrationEffect.createOneShot(dur, 90))
            }
        } catch (_: Throwable) {
        }
    }

    private fun computeHorizontalPads(): Pair<Int, Int> {
        val screenWidthDp = resources.configuration.screenWidthDp
        if (prefs.foldableCenteredMode && screenWidthDp >= 600 && prefs.oneHandedMode == 0) {
            val extraDp = ((screenWidthDp - 520) / 2f).coerceAtLeast(16f)
            val padPx = dp(extraDp)
            return padPx to padPx
        }
        val sidePad = dp(44f)
        return when (prefs.oneHandedMode) {
            1 -> dp(3f) to sidePad
            2 -> sidePad to dp(3f)
            else -> dp(3f) to dp(3f)
        }
    }

    private fun buildRootKeyboardView(): View {
        val (leftPad, rightPad) = computeHorizontalPads()
        val outer = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(bgBoardColor)
            layoutParams = ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
            setPadding(leftPad, dp(4f), rightPad, dp(10f))
            setOnApplyWindowInsetsListener { v, insets ->
                if (prefs.hyperOsBottomInsetFix) {
                    val bottomInset = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                        insets.getInsets(WindowInsets.Type.navigationBars()).bottom
                    } else {
                        @Suppress("DEPRECATION")
                        insets.systemWindowInsetBottom
                    }
                    val safeBottom = maxOf(bottomInset, dp(8f))
                    v.setPadding(leftPad, dp(4f), rightPad, safeBottom)
                } else {
                    v.setPadding(leftPad, dp(4f), rightPad, dp(8f))
                }
                insets
            }
        }

        val topBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(8f), dp(2f), dp(8f), dp(0f))
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(38f))
        }

        preeditTextView = TextView(this).apply {
            setTextColor(bgAccent)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
            typeface = Typeface.DEFAULT_BOLD
            visibility = View.GONE
            setPadding(0, 0, dp(8f), 0)
        }
        topBar.addView(preeditTextView)

        val candScroll = HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f)
        }
        candidateStripLayout = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        candScroll.addView(candidateStripLayout)
        topBar.addView(candScroll)

        toolbarContainer = buildMinimalToolbarActions()
        topBar.addView(toolbarContainer)
        outer.addView(topBar)

        bodyFrame = FrameLayout(this).apply {
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                dp(228f)
            )
        }
        outer.addView(bodyFrame)

        rootContainer = outer
        renderActivePanel()
        refreshCandidates()
        return outer
    }

    private fun buildMinimalToolbarActions(): LinearLayout {
        val bar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }

        fun addSubtleAction(label: String, active: Boolean = false, onClick: () -> Unit) {
            val tv = TextView(this).apply {
                text = label
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
                setTextColor(if (active) bgAccent else txtSecondary)
                setPadding(dp(7f), dp(4f), dp(7f), dp(4f))
                setOnClickListener {
                    vibrateTick()
                    onClick()
                }
            }
            bar.addView(tv)
        }

        addSubtleAction(if (panelMode == PanelMode.PINYIN_T9) "26键" else "9键") {
            commitRawIfComposing()
            prefs.useT9Layout = !prefs.useT9Layout
            panelMode = if (prefs.useT9Layout) PanelMode.PINYIN_T9 else PanelMode.ALPHA_26
            rebuildAllViews()
        }
        addSubtleAction("剪贴板", active = panelMode == PanelMode.CLIPBOARD) {
            panelMode = if (panelMode == PanelMode.CLIPBOARD) {
                if (prefs.useT9Layout) PanelMode.PINYIN_T9 else PanelMode.ALPHA_26
            } else PanelMode.CLIPBOARD
            renderActivePanel()
        }
        addSubtleAction("单手", active = prefs.oneHandedMode != 0) {
            prefs.oneHandedMode = (prefs.oneHandedMode + 1) % 3
            rebuildAllViews()
        }
        addSubtleAction("语音", active = panelMode == PanelMode.VOICE) {
            commitRawIfComposing()
            if (panelMode == PanelMode.VOICE) {
                if (voiceEngine.isCurrentlyRecording()) stopVoiceAndCommit()
                else {
                    panelMode = if (prefs.useT9Layout) PanelMode.PINYIN_T9 else PanelMode.ALPHA_26
                    renderActivePanel()
                }
            } else {
                panelMode = PanelMode.VOICE
                renderActivePanel()
                startVoiceDictation()
            }
        }
        addSubtleAction("设置") {
            val intent = Intent(this, MainActivity::class.java).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            startActivity(intent)
        }
        return bar
    }

    private fun rebuildAllViews() {
        setInputView(buildRootKeyboardView())
    }

    private fun renderActivePanel() {
        val frame = bodyFrame ?: return
        frame.removeAllViews()
        val child = when (panelMode) {
            PanelMode.ALPHA_26 -> buildHyperOsQwerty26Panel()
            PanelMode.PINYIN_T9 -> buildT9Panel()
            PanelMode.NUMBER_SYM -> buildNumberSymPanel()
            PanelMode.EMOJI_SYM -> buildEmojiSymPanel()
            PanelMode.CLIPBOARD -> buildClipboardPanel()
            PanelMode.VOICE -> buildVoiceDictationPanel()
        }
        frame.addView(child)
    }

    private fun buildHyperOsQwerty26Panel(): View {
        val rows = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
            weightSum = 4f
        }

        rows.addView(buildDualLabelAlphaRow(ROW1_KEYS, sideMarginDp = 1f))
        rows.addView(buildDualLabelAlphaRow(ROW2_KEYS, sideMarginDp = 19f))

        val row3 = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f)
            setPadding(dp(1f), 0, dp(1f), 0)
        }
        row3.addView(
            HyperOsKeyCapView(
                context = this,
                iconType = HyperOsKeyCapView.IconType.SHIFT,
                isFuncKey = true,
                isDarkTheme = isDarkTheme,
                isActiveHighlight = isShifted,
                onTap = {
                    vibrateTick()
                    isShifted = !isShifted
                    renderActivePanel()
                }
            ).apply {
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1.46f)
            }
        )

        for ((upper, sub) in ROW3_KEYS) {
            row3.addView(makeDualLetterKey(upper, sub, weight = 1f))
        }

        row3.addView(makeHyperOsBackspaceKey(weight = 1.46f))
        rows.addView(row3)

        val row4 = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f)
            setPadding(dp(1f), 0, dp(1f), 0)
        }

        row4.addView(
            HyperOsKeyCapView(
                context = this,
                primaryText = "符",
                isFuncKey = true,
                isDarkTheme = isDarkTheme,
                bottomLeftRadiusDp = 22f,
                onTap = {
                    vibrateTick()
                    commitRawIfComposing()
                    panelMode = PanelMode.EMOJI_SYM
                    renderActivePanel()
                }
            ).apply {
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1.18f)
            }
        )

        row4.addView(
            HyperOsKeyCapView(
                context = this,
                primaryText = "123",
                isFuncKey = true,
                isDarkTheme = isDarkTheme,
                onTap = {
                    vibrateTick()
                    commitRawIfComposing()
                    panelMode = PanelMode.NUMBER_SYM
                    renderActivePanel()
                }
            ).apply {
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1.14f)
            }
        )

        row4.addView(
            HyperOsKeyCapView(
                context = this,
                primaryText = ",",
                isFuncKey = false,
                isDarkTheme = isDarkTheme,
                onTap = {
                    vibrateTick()
                    commitFirstCandidateIfComposing()
                    commitSmartText(if (inputLang == InputLang.BILINGUAL_CN_EN) "，" else ", ", bypassAutoSpace = true)
                },
                onSwipeUpOrHold = {
                    vibrateTick(strong = true)
                    commitFirstCandidateIfComposing()
                    commitSmartText(",", bypassAutoSpace = true)
                }
            ).apply {
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 0.92f)
            }
        )

        row4.addView(makeHyperOsSpaceBar(weight = 3.38f))

        row4.addView(
            HyperOsKeyCapView(
                context = this,
                primaryText = if (inputLang == InputLang.BILINGUAL_CN_EN) "。" else ".",
                isFuncKey = false,
                isDarkTheme = isDarkTheme,
                onTap = {
                    vibrateTick()
                    commitFirstCandidateIfComposing()
                    commitSmartText(if (inputLang == InputLang.BILINGUAL_CN_EN) "。" else ".", bypassAutoSpace = true)
                },
                onSwipeUpOrHold = {
                    vibrateTick(strong = true)
                    commitFirstCandidateIfComposing()
                    commitSmartText(".", bypassAutoSpace = true)
                }
            ).apply {
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 0.92f)
            }
        )

        row4.addView(
            HyperOsKeyCapView(
                context = this,
                iconType = HyperOsKeyCapView.IconType.LANG_SWITCH,
                isFuncKey = true,
                isDarkTheme = isDarkTheme,
                isBilingualCnMode = (inputLang == InputLang.BILINGUAL_CN_EN),
                onTap = {
                    vibrateTick()
                    commitRawIfComposing()
                    inputLang = if (inputLang == InputLang.BILINGUAL_CN_EN) InputLang.PURE_EN else InputLang.BILINGUAL_CN_EN
                    renderActivePanel()
                    refreshCandidates()
                }
            ).apply {
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1.18f)
            }
        )

        row4.addView(
            HyperOsKeyCapView(
                context = this,
                iconType = HyperOsKeyCapView.IconType.RETURN_ARROW,
                isFuncKey = true,
                isDarkTheme = isDarkTheme,
                bottomRightRadiusDp = 22f,
                onTap = {
                    vibrateTick()
                    onEnterPressed()
                }
            ).apply {
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1.28f)
            }
        )

        rows.addView(row4)
        return rows
    }

    private fun buildDualLabelAlphaRow(keys: Array<Pair<String, String>>, sideMarginDp: Float): LinearLayout {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f)
            setPadding(dp(sideMarginDp), 0, dp(sideMarginDp), 0)
        }
        for ((upper, sub) in keys) {
            row.addView(makeDualLetterKey(upper, sub, weight = 1f))
        }
        return row
    }

    private fun makeDualLetterKey(upperLetter: String, subSymbol: String, weight: Float): View {
        val typedChar = if (isShifted) upperLetter else upperLetter.lowercase()
        return HyperOsKeyCapView(
            context = this,
            primaryText = upperLetter,
            subText = subSymbol,
            isFuncKey = false,
            isDarkTheme = isDarkTheme,
            onTap = {
                vibrateTick()
                onAlphaKey(typedChar)
            },
            onSwipeUpOrHold = {
                vibrateTick(strong = true)
                commitFirstCandidateIfComposing()
                commitSmartText(subSymbol, bypassAutoSpace = true)
            }
        ).apply {
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, weight)
        }
    }

    private fun makeHyperOsBackspaceKey(weight: Float): View {
        val key = HyperOsKeyCapView(
            context = this,
            iconType = HyperOsKeyCapView.IconType.BACKSPACE,
            isFuncKey = true,
            isDarkTheme = isDarkTheme
        ).apply {
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, weight)
        }

        val repeatTask = object : Runnable {
            override fun run() {
                vibrateTick()
                onBackspacePressed()
                mainHandler.postDelayed(this, 65L)
            }
        }
        key.setOnTouchListener { v, ev ->
            when (ev.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    v.isPressed = true
                    vibrateTick()
                    onBackspacePressed()
                    mainHandler.postDelayed(repeatTask, 360L)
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
        return key
    }

    private fun makeHyperOsSpaceBar(weight: Float): View {
        val spaceKey = HyperOsKeyCapView(
            context = this,
            iconType = HyperOsKeyCapView.IconType.SPACE_MIC,
            isFuncKey = false,
            isDarkTheme = isDarkTheme,
            isActiveHighlight = voiceEngine.areModelsReady(prefs.asrModelTier)
        ).apply {
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, weight)
        }

        var downX = 0f
        var lastStepX = 0f
        var draggedCursor = false
        var holdVoiceTriggered = false
        val stepPx = dp(16f).toFloat()

        val holdRunnable = Runnable {
            if (!draggedCursor) {
                holdVoiceTriggered = true
                vibrateTick(strong = true)
                commitRawIfComposing()
                panelMode = PanelMode.VOICE
                renderActivePanel()
                startVoiceDictation()
            }
        }

        spaceKey.setOnTouchListener { _, ev ->
            when (ev.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    downX = ev.rawX
                    lastStepX = downX
                    draggedCursor = false
                    holdVoiceTriggered = false
                    vibrateTick()
                    mainHandler.postDelayed(holdRunnable, 380L)
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    val dxTotal = ev.rawX - downX
                    if (!holdVoiceTriggered && abs(dxTotal) > stepPx) {
                        draggedCursor = true
                        mainHandler.removeCallbacks(holdRunnable)
                        val deltaSteps = ((ev.rawX - lastStepX) / stepPx).toInt()
                        if (deltaSteps != 0) {
                            moveCursorBy(deltaSteps)
                            vibrateTick()
                            lastStepX += deltaSteps * stepPx
                        }
                    }
                    true
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    mainHandler.removeCallbacks(holdRunnable)
                    if (holdVoiceTriggered && voiceEngine.isCurrentlyRecording()) {
                        stopVoiceAndCommit(autoReturnToKeyboard = true)
                    } else if (!draggedCursor && !holdVoiceTriggered && ev.actionMasked == MotionEvent.ACTION_UP) {
                        onSpaceTapped()
                    }
                    true
                }
                else -> false
            }
        }
        return spaceKey
    }

    private fun buildT9Panel(): View {
        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
            weightSum = 4f
        }

        val grid = arrayOf(
            arrayOf("1\n，。？" to "1", "2\nABC" to "2", "3\nDEF" to "3", "⌫" to "DEL"),
            arrayOf("4\nGHI" to "4", "5\nJKL" to "5", "6\nMNO" to "6", "清空" to "CLR"),
            arrayOf("7\nPQRS" to "7", "8\nTUV" to "8", "9\nWXYZ" to "9", "分词'" to "'"),
            arrayOf("123" to "NUM", "26键" to "QWERTY", "空格" to "SPACE", "↵" to "ENTER")
        )

        for (rowSpec in grid) {
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f)
                setPadding(dp(2f), dp(2f), dp(2f), dp(2f))
            }
            for ((title, code) in rowSpec) {
                val isFunc = code in setOf("DEL", "CLR", "'", "NUM", "QWERTY", "ENTER")
                row.addView(makeKeyButton(title, weight = 1f, isFunc = isFunc) {
                    when (code) {
                        "1" -> {
                            commitFirstCandidateIfComposing()
                            commitSmartText("，", bypassAutoSpace = true)
                        }
                        in "2".."9" -> {
                            composingBuffer.append(code)
                            refreshCandidates()
                        }
                        "'" -> {
                            if (composingBuffer.isNotEmpty()) {
                                composingBuffer.append("'")
                                refreshCandidates()
                            }
                        }
                        "DEL" -> onBackspacePressed()
                        "CLR" -> {
                            composingBuffer.clear()
                            refreshCandidates()
                        }
                        "NUM" -> {
                            commitRawIfComposing()
                            panelMode = PanelMode.NUMBER_SYM
                            renderActivePanel()
                        }
                        "QWERTY" -> {
                            commitRawIfComposing()
                            prefs.useT9Layout = false
                            panelMode = PanelMode.ALPHA_26
                            rebuildAllViews()
                        }
                        "SPACE" -> onSpaceTapped()
                        "ENTER" -> onEnterPressed()
                    }
                })
            }
            container.addView(row)
        }
        return container
    }

    private fun buildNumberSymPanel(): View {
        val rows = arrayOf(
            arrayOf("1", "2", "3", "+"),
            arrayOf("4", "5", "6", "-"),
            arrayOf("7", "8", "9", "⌫"),
            arrayOf("返回", "0", ".", "↵")
        )
        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
            weightSum = 4f
        }
        for (r in rows) {
            val rowView = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f)
                setPadding(dp(2f), dp(2f), dp(2f), dp(2f))
            }
            for (k in r) {
                val isFunc = k in setOf("返回", "⌫", "↵", "+", "-")
                rowView.addView(makeKeyButton(k, weight = 1f, isFunc = isFunc) {
                    when (k) {
                        "返回" -> {
                            panelMode = if (prefs.useT9Layout) PanelMode.PINYIN_T9 else PanelMode.ALPHA_26
                            renderActivePanel()
                        }
                        "⌫" -> onBackspacePressed()
                        "↵" -> onEnterPressed()
                        else -> commitSmartText(k, bypassAutoSpace = true)
                    }
                })
            }
            container.addView(rowView)
        }
        return container
    }

    private fun buildEmojiSymPanel(): View {
        val symbols = listOf(
            "，", "。", "？", "！", "、", "：", "；", "“", "”", "（", "）", "【", "】", "《",
            "》", "——", "…", "·", "@", "#", "$", "%", "&", "*", "/", "\\", "_", "=",
            "😂", "👍", "🔥", "🎉", "✅", "🚀", "💡", "🤔", "🙏", "❤️", "😎", "👀", "⚡", "✨"
        )
        val scroll = ScrollView(this).apply {
            layoutParams = FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
        }
        val wrap = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(4f), dp(2f), dp(4f), dp(2f))
        }
        for (chunk in symbols.chunked(7)) {
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(42f))
                setPadding(0, dp(2f), 0, dp(2f))
            }
            for (sym in chunk) {
                row.addView(makeKeyButton(sym, weight = 1f, isFunc = false) {
                    commitSmartText(sym, bypassAutoSpace = true)
                })
            }
            wrap.addView(row)
        }
        wrap.addView(makeKeyButton("返回键盘", weight = 1f, isFunc = true) {
            panelMode = if (prefs.useT9Layout) PanelMode.PINYIN_T9 else PanelMode.ALPHA_26
            renderActivePanel()
        }.apply {
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(40f)).apply {
                topMargin = dp(4f)
            }
        })
        scroll.addView(wrap)
        return scroll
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
            text = "剪贴板 (点击上屏 · 长按置顶)"
            setTextColor(txtSecondary)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        })
        header.addView(TextView(this).apply {
            text = "清空"
            setTextColor(bgAccent)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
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
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            setPadding(dp(8f), dp(4f), dp(8f), dp(4f))
            setOnClickListener {
                vibrateTick()
                panelMode = if (prefs.useT9Layout) PanelMode.PINYIN_T9 else PanelMode.ALPHA_26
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
                setPadding(dp(8f), dp(24f), dp(8f), dp(8f))
            })
        } else {
            for (item in clips) {
                val row = TextView(this).apply {
                    val badge = if (item.pinned) "📌 " else ""
                    text = badge + item.text.replace('\n', ' ').take(90)
                    setTextColor(txtPrimary)
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
                    background = roundedBg(bgKeyAlpha, 8.5f)
                    setPadding(dp(10f), dp(8f), dp(10f), dp(8f))
                    layoutParams = LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT
                    ).apply { topMargin = dp(4f) }
                    setOnClickListener {
                        vibrateTick()
                        commitSmartText(item.text, bypassAutoSpace = true)
                    }
                    setOnLongClickListener {
                        vibrateTick(strong = true)
                        clipboardMgr.togglePin(item.text)
                        renderActivePanel()
                        true
                    }
                }
                list.addView(row)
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
            setPadding(dp(16f), dp(8f), dp(16f), dp(8f))
        }

        val ready = voiceEngine.areModelsReady(prefs.asrModelTier)
        val ttlNote = if (prefs.idleUnloadMinutes > 0) "闲置${prefs.idleUnloadMinutes}分自动放内存" else "常驻热启动"
        voiceStatusText = TextView(this).apply {
            text = if (ready) {
                "🎙️ 正在聆听双语… (同步懒预热 · $ttlNote)"
            } else {
                "⚠️ 尚未下载当前所选离线语音模型"
            }
            gravity = Gravity.CENTER
            setTextColor(if (ready) bgAccent else Color.parseColor("#DC2626"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
            typeface = Typeface.DEFAULT_BOLD
        }
        box.addView(voiceStatusText)

        voicePreviewText = TextView(this).apply {
            text = if (ready) {
                "说完点击「完成转写」（长按空格进入时松手即自动去停顿/语气词上屏）"
            } else {
                "点击下方「打开模型管理」一键下载离线模型"
            }
            gravity = Gravity.CENTER
            setTextColor(txtSecondary)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            setPadding(dp(8f), dp(10f), dp(8f), dp(14f))
        }
        box.addView(voicePreviewText)

        val btnRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(46f))
        }

        if (ready) {
            btnRow.addView(makeKeyButton("完成转写并上屏", weight = 2f, isFunc = false, highlight = true) {
                if (voiceEngine.isCurrentlyRecording()) stopVoiceAndCommit(autoReturnToKeyboard = false)
                else startVoiceDictation()
            })
        } else {
            btnRow.addView(makeKeyButton("打开模型管理下载", weight = 2f, isFunc = false, highlight = true) {
                val intent = Intent(this, MainActivity::class.java).apply {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
                startActivity(intent)
            })
        }

        btnRow.addView(makeKeyButton("返回键盘", weight = 1f, isFunc = true) {
            if (voiceEngine.isCurrentlyRecording()) stopVoiceAndCommit(autoReturnToKeyboard = true)
            else {
                panelMode = if (prefs.useT9Layout) PanelMode.PINYIN_T9 else PanelMode.ALPHA_26
                renderActivePanel()
            }
        })

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            btnRow.addView(makeKeyButton("切回原键盘", weight = 1f, isFunc = true) {
                switchToPreviousInputMethod()
            })
        }

        box.addView(btnRow)
        return box
    }

    private val voiceCallback = object : SherpaVoiceEngine.Listener {
        override fun onAudioLevel(rmsDb: Float, elapsedSec: Float) {
            val bars = ((rmsDb * 18f).toInt()).coerceIn(1, 10)
            val meter = "▮".repeat(bars) + "▯".repeat(10 - bars)
            mainHandler.post {
                voiceStatusText?.text = String.format("🎙️ 正在聆听 %.1fs  %s", elapsedSec, meter)
            }
        }

        override fun onProcessingStage(stageLabel: String) {
            mainHandler.post { voiceStatusText?.text = "⚡ $stageLabel" }
        }

        override fun onResult(cleanText: String, rawText: String, latencyMs: Long) {
            mainHandler.post {
                if (cleanText.isNotEmpty()) {
                    commitSmartText(cleanText)
                    voiceStatusText?.text = "✅ 已净音上屏 (${latencyMs}ms) · 点击继续说话"
                    voicePreviewText?.text = if (cleanText != rawText) {
                        "已优化: 「$cleanText」\n(原声: $rawText)"
                    } else "识别结果: 「$cleanText」"
                } else {
                    voiceStatusText?.text = "未检测到有效语音，点击重新开始"
                }
            }
        }

        override fun onError(message: String) {
            mainHandler.post { voiceStatusText?.text = "⚠️ $message" }
        }
    }

    private fun startVoiceDictation() {
        if (!voiceEngine.areModelsReady(prefs.asrModelTier)) return
        voiceEngine.startRecording(prefs, voiceCallback)
    }

    private fun stopVoiceAndCommit(autoReturnToKeyboard: Boolean = false) {
        voiceEngine.stopAndTranscribe(prefs, object : SherpaVoiceEngine.Listener {
            override fun onAudioLevel(rmsDb: Float, elapsedSec: Float) =
                voiceCallback.onAudioLevel(rmsDb, elapsedSec)

            override fun onProcessingStage(stageLabel: String) =
                voiceCallback.onProcessingStage(stageLabel)

            override fun onResult(cleanText: String, rawText: String, latencyMs: Long) {
                voiceCallback.onResult(cleanText, rawText, latencyMs)
                if (autoReturnToKeyboard) {
                    mainHandler.post {
                        panelMode = if (prefs.useT9Layout) PanelMode.PINYIN_T9 else PanelMode.ALPHA_26
                        renderActivePanel()
                    }
                }
            }

            override fun onError(message: String) = voiceCallback.onError(message)
        })
    }

    private fun onAlphaKey(ch: String) {
        if (isShifted) {
            isShifted = false
            renderActivePanel()
        }
        composingBuffer.append(ch)
        if (inputLang == InputLang.PURE_EN) {
            currentCurrentInputConnectionSetComposing(composingBuffer.toString())
        }
        refreshCandidates()
    }

    private fun refreshCandidates() {
        val strip = candidateStripLayout ?: return
        strip.removeAllViews()

        val raw = composingBuffer.toString()
        if (raw.isEmpty()) {
            preeditTextView?.visibility = View.GONE
            toolbarContainer?.visibility = View.VISIBLE
            currentCurrentInputConnectionSetComposing("")

            val last = lastCommittedWord
            if (prefs.userLearning && !last.isNullOrBlank()) {
                val preds = lexicon.predictNextWords(last)
                currentCandidates = emptyList()
                for (w in preds) {
                    strip.addView(makeCandidateChip(w, highlight = false) {
                        commitSmartText(w)
                    })
                }
            }
            return
        }

        toolbarContainer?.visibility = View.GONE
        preeditTextView?.visibility = View.VISIBLE

        if (panelMode == PanelMode.PINYIN_T9) {
            preeditTextView?.text = raw
            currentCurrentInputConnectionSetComposing(raw)
            currentCandidates = lexicon.queryT9(raw)
        } else if (inputLang == InputLang.PURE_EN) {
            preeditTextView?.text = raw
            currentCurrentInputConnectionSetComposing(raw)
            currentCandidates = lexicon.queryBilingual(raw, enableFuzzy = false).filter { it.isEnglish }
        } else {
            val segmented = lexicon.segmentSyllables(raw.lowercase()).joinToString("'")
            preeditTextView?.text = if (raw.any { it.isUpperCase() }) raw else segmented
            currentCurrentInputConnectionSetComposing(raw)
            currentCandidates = lexicon.queryBilingual(raw, enableFuzzy = prefs.fuzzyPinyin)
        }

        for ((idx, cand) in currentCandidates.withIndex()) {
            strip.addView(makeCandidateChip(cand.text, highlight = idx == 0) {
                selectCandidate(cand)
            })
        }
    }

    private fun selectCandidate(cand: BilingualLexiconEngine.Candidate) {
        val raw = composingBuffer.toString()
        val prev = lastCommittedWord
        commitSmartText(cand.text)
        if (prefs.userLearning) {
            lexicon.recordSelection(prev, cand.text)
        }
        val cleanLen = raw.replace("'", "").length
        if (cand.consumedLen >= cleanLen || panelMode == PanelMode.PINYIN_T9) {
            composingBuffer.clear()
        } else {
            val remain = raw.replace("'", "").substring(cand.consumedLen)
            composingBuffer.clear()
            composingBuffer.append(remain)
        }
        refreshCandidates()
    }

    private fun commitSmartText(text: String, bypassAutoSpace: Boolean = false) {
        val ic = currentInputConnection ?: return
        ic.finishComposingText()

        var out = text
        if (!bypassAutoSpace && prefs.autoSpaceCnEn && out.isNotEmpty()) {
            val before = ic.getTextBeforeCursor(1, 0)?.toString() ?: ""
            if (before.isNotEmpty()) {
                val prevCh = before[0]
                val firstCh = out[0]
                val prevIsCjk = prevCh.code in 0x4E00..0x9FFF
                val prevIsAsciiAlnum = prevCh.isLetterOrDigit() && prevCh.code < 128
                val nextIsCjk = firstCh.code in 0x4E00..0x9FFF
                val nextIsAsciiAlnum = firstCh.isLetterOrDigit() && firstCh.code < 128
                if ((prevIsCjk && nextIsAsciiAlnum) || (prevIsAsciiAlnum && nextIsCjk) || (prevIsAsciiAlnum && nextIsAsciiAlnum && inputLang == InputLang.PURE_EN)) {
                    out = " $out"
                }
            }
        }
        ic.commitText(out, 1)
        lastCommittedWord = text.trim()
    }

    private fun currentCurrentInputConnectionSetComposing(s: String) {
        val ic = currentInputConnection ?: return
        if (s.isEmpty()) ic.setComposingText("", 1) else ic.setComposingText(s, 1)
    }

    private fun commitFirstCandidateIfComposing() {
        if (composingBuffer.isNotEmpty()) {
            val top = currentCandidates.firstOrNull()
            if (top != null) {
                composingBuffer.clear()
                commitSmartText(top.text)
            } else commitRawIfComposing()
            refreshCandidates()
        }
    }

    private fun commitRawIfComposing() {
        if (composingBuffer.isNotEmpty()) {
            val raw = composingBuffer.toString().replace("'", "")
            composingBuffer.clear()
            commitSmartText(raw)
            refreshCandidates()
        }
    }

    private fun onSpaceTapped() {
        if (composingBuffer.isNotEmpty()) {
            val top = currentCandidates.firstOrNull()
            if (top != null) selectCandidate(top) else commitRawIfComposing()
        } else {
            currentInputConnection?.commitText(" ", 1)
        }
    }

    private fun onBackspacePressed() {
        if (composingBuffer.isNotEmpty()) {
            composingBuffer.deleteCharAt(composingBuffer.length - 1)
            refreshCandidates()
        } else {
            val ic = currentInputConnection ?: return
            val selected = ic.getSelectedText(0)
            if (!selected.isNullOrEmpty()) ic.commitText("", 1)
            else ic.deleteSurroundingText(1, 0)
        }
    }

    private fun onEnterPressed() {
        if (composingBuffer.isNotEmpty()) {
            commitRawIfComposing()
            return
        }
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

    private fun moveCursorBy(delta: Int) {
        val ic = currentInputConnection ?: return
        val keyCode = if (delta < 0) KeyEvent.KEYCODE_DPAD_LEFT else KeyEvent.KEYCODE_DPAD_RIGHT
        repeat(abs(delta).coerceAtMost(4)) {
            ic.sendKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, keyCode))
            ic.sendKeyEvent(KeyEvent(KeyEvent.ACTION_UP, keyCode))
        }
    }

    private fun makeCandidateChip(word: String, highlight: Boolean = false, onClick: () -> Unit): View =
        TextView(this).apply {
            text = word
            setTextSize(TypedValue.COMPLEX_UNIT_SP, if (highlight) 16f else 15f)
            typeface = if (highlight) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
            setTextColor(if (highlight) bgAccent else txtPrimary)
            setPadding(dp(10f), dp(4f), dp(10f), dp(4f))
            setOnClickListener {
                vibrateTick()
                onClick()
            }
        }

    private fun makeKeyButton(
        label: String,
        weight: Float,
        isFunc: Boolean,
        highlight: Boolean = false,
        onClick: () -> Unit
    ): TextView {
        val fill = when {
            highlight -> bgAccent
            isFunc -> bgKeyFunc
            else -> bgKeyAlpha
        }
        val color = if (highlight) Color.WHITE else txtPrimary
        return TextView(this).apply {
            text = label
            gravity = Gravity.CENTER
            setTextColor(color)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, if (label.length == 1) 17.5f else 13f)
            background = roundedBg(fill, 8.5f)
            val lp = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, weight)
            lp.setMargins(dp(2.5f), dp(2f), dp(2.5f), dp(2f))
            layoutParams = lp
            setOnClickListener {
                vibrateTick()
                onClick()
            }
        }
    }
}
