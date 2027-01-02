// SPDX-License-Identifier: LicenseRef-MITNC-1.1
// Rights-Reserved: TDM reserved under EU 2019/790 Art. 4(3) and global equivalents; see LICENSE.

package io.github.leejuntong.crisptype

import android.Manifest
import android.animation.ValueAnimator
import android.app.Activity
import android.app.AlertDialog
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.text.Editable
import android.text.TextUtils
import android.text.InputType
import android.text.TextWatcher
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.Window
import android.view.WindowInsetsController
import android.view.animation.DecelerateInterpolator
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast

/**
 * CrispType (轻言) v2.6.1 — Universal Android 8.0–16 Adaptive Minimalist Settings App.
 */
class MainActivity : Activity() {

    private lateinit var prefs: ImePrefs
    private lateinit var voiceEngine: SherpaVoiceEngine
    private val mainHandler = Handler(Looper.getMainLooper())

    private var isDark = false
    private var cPageBg = 0
    private var cCardBg = 0
    private var cCardStroke = 0
    private var cTrackBg = 0
    private var cActivePill = 0
    private var cTextPrimary = 0
    private var cTextSecondary = 0
    private var cTextSection = 0
    private var cDivider = 0
    private var cAccent = 0
    private var cAccentSoft = 0
    private var cSuccess = 0
    private var cSuccessSoft = 0
    private var cWarn = 0
    private var cWarnSoft = 0

    private data class ModelCardRefs(
        val option: ImePrefs.Companion.AsrModelOption,
        val container: LinearLayout,
        val radioDot: View,
        val titleTv: TextView,
        val recTagTv: TextView,
        val statusPillTv: TextView
    )

    private var statusDotView: View? = null
    private var imeHeadlineTv: TextView? = null
    private var imeSubtitleTv: TextView? = null
    private var setupBtnRowView: LinearLayout? = null
    private var modelMicPermBtn: TextView? = null
    private val statsRefreshRunnable = Runnable { refreshLocalStatsCard() }
    private var hwSpecTitleTv: TextView? = null
    private var hwTierBadgeTv: TextView? = null
    private var hwAdviceTv: TextView? = null
    private var langChipsMap: Map<String, TextView> = emptyMap()
    private var langSummarySubtitleTv: TextView? = null
    private var cloudStatusValueTv: TextView? = null
    private var cloudDrawerContainer: LinearLayout? = null
    private var cloudGuideHintTv: TextView? = null
    private var cloudTestStatusTv: TextView? = null
    private var modelCards: List<ModelCardRefs> = emptyList()
    private var modelStatusBadgeTv: TextView? = null
    private var modelDetailTv: TextView? = null
    private var modelPrimaryActionBtn: TextView? = null
    private var lexiconSubtitleTv: TextView? = null
    private var lexiconResetBtn: TextView? = null
    private var learningSummaryTv: TextView? = null
    private var slmSummaryValueTv: TextView? = null
    private var slmDrawerContainer: LinearLayout? = null
    private var modelNameInput: EditText? = null
    private var statsProvenanceBadgeTv: TextView? = null
    private var statsVoiceCountTv: TextView? = null
    private var statsVoiceSubTv: TextView? = null
    private var statsVoiceSpeedTv: TextView? = null
    private var statsVoiceDurSubTv: TextView? = null
    private var statsTypingCountTv: TextView? = null
    private var statsTypingSpeedSubTv: TextView? = null
    private var statsOnDeviceCountTv: TextView? = null
    private var statsExternalSubTv: TextView? = null
    private var statsLangBarView: LanguageShareBarView? = null
    private var statsLangDetailTv: TextView? = null
    private var statsFlowVoiceValTv: TextView? = null
    private var statsFlowPolishValTv: TextView? = null

    private inner class LanguageShareBarView(ctx: Context) : View(ctx) {
        var cnPct: Int = 0
        var enPct: Int = 0
        var hasData: Boolean = false

        private val trackPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
        private val cnPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
        private val enPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
        private val rect = RectF()
        private val clipPath = android.graphics.Path()

        override fun onDraw(canvas: Canvas) {
            super.onDraw(canvas)
            val w = width.toFloat()
            val h = height.toFloat()
            if (w <= 4f || h <= 2f) return
            val r = h / 2f
            rect.set(0f, 0f, w, h)
            trackPaint.color = cTrackBg
            canvas.drawRoundRect(rect, r, r, trackPaint)
            if (!hasData) return

            clipPath.reset()
            clipPath.addRoundRect(rect, r, r, android.graphics.Path.Direction.CW)
            val save = canvas.save()
            canvas.clipPath(clipPath)
            cnPaint.color = cAccent
            enPaint.color = Color.parseColor(if (isDark) "#22D3EE" else "#06B6D4")

            val cnW = (w * (cnPct.coerceIn(0, 100) / 100f))
            if (cnW > 0f) {
                canvas.drawRect(0f, 0f, cnW, h, cnPaint)
            }
            if (cnW < w) {
                canvas.drawRect(cnW, 0f, w, h, enPaint)
            }
            canvas.restoreToCount(save)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        runCatching { requestWindowFeature(Window.FEATURE_NO_TITLE) }
        super.onCreate(savedInstanceState)
        prefs = ImePrefs(this)
        voiceEngine = SherpaVoiceEngine(this)
        resolvePalette()

        val rootPage = buildHyperOsSettingsPage()
        setContentView(rootPage)

        window?.decorView?.post {
            runCatching { configureSystemBarsAfterAttach() }
        }
        refreshStatuses()
    }

    override fun onResume() {
        super.onResume()
        refreshStatuses()
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) {
            refreshStatuses()
        }
    }

    override fun onDestroy() {
        mainHandler.removeCallbacks(statsRefreshRunnable)
        super.onDestroy()
    }

    private fun resolvePalette() {
        val night = resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK
        isDark = night == Configuration.UI_MODE_NIGHT_YES
        if (isDark) {
            cPageBg = Color.parseColor("#0D0F14")
            cCardBg = Color.parseColor("#171A22")
            cCardStroke = Color.parseColor("#232836")
            cTrackBg = Color.parseColor("#222734")
            cActivePill = Color.parseColor("#32394C")
            cTextPrimary = Color.parseColor("#F3F4F6")
            cTextSecondary = Color.parseColor("#949BA8")
            cTextSection = Color.parseColor("#7D8594")
            cDivider = Color.parseColor("#222733")
            cAccent = Color.parseColor("#3B82F6")
            cAccentSoft = Color.parseColor("#1A2E5A")
            cSuccess = Color.parseColor("#10B981")
            cSuccessSoft = Color.parseColor("#112E26")
            cWarn = Color.parseColor("#F59E0B")
            cWarnSoft = Color.parseColor("#33250E")
        } else {
            cPageBg = Color.parseColor("#F4F6FA")
            cCardBg = Color.parseColor("#FFFFFF")
            cCardStroke = Color.parseColor("#EAECEF")
            cTrackBg = Color.parseColor("#EEF1F6")
            cActivePill = Color.parseColor("#FFFFFF")
            cTextPrimary = Color.parseColor("#111827")
            cTextSecondary = Color.parseColor("#6B7280")
            cTextSection = Color.parseColor("#8891A2")
            cDivider = Color.parseColor("#F0F2F6")
            cAccent = Color.parseColor("#2563EB")
            cAccentSoft = Color.parseColor("#EBF2FF")
            cSuccess = Color.parseColor("#059669")
            cSuccessSoft = Color.parseColor("#E6F7F0")
            cWarn = Color.parseColor("#D97706")
            cWarnSoft = Color.parseColor("#FEF3C7")
        }
    }

    @Suppress("DEPRECATION")
    private fun configureSystemBarsAfterAttach() {
        val w = window ?: return
        w.statusBarColor = cPageBg
        w.navigationBarColor = cPageBg
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val mask = WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS or
                WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS
            w.insetsController?.setSystemBarsAppearance(if (isDark) 0 else mask, mask)
        } else if (!isDark && Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            w.decorView.systemUiVisibility = View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR
        }
    }

    private fun dp(v: Float): Int =
        TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v, resources.displayMetrics).toInt()

    private fun dpF(v: Float): Float =
        TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v, resources.displayMetrics)

    private fun roundedShape(fill: Int, radiusDp: Float, strokeColor: Int = 0, strokeWidthDp: Float = 0f): GradientDrawable =
        GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = dp(radiusDp).toFloat()
            setColor(fill)
            if (strokeWidthDp > 0f) {
                setStroke(maxOf(1, dp(strokeWidthDp)), strokeColor)
            }
        }

    private inner class HyperOsToggleView(
        ctx: Context,
        initialChecked: Boolean,
        private val onChanged: (Boolean) -> Unit
    ) : View(ctx) {
        var isChecked: Boolean = initialChecked
            private set

        private var progress: Float = if (initialChecked) 1f else 0f
        private var animator: ValueAnimator? = null
        private val trackPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
        private val thumbPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.FILL
            color = Color.WHITE
        }
        private val shadowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.FILL
            color = Color.argb(32, 0, 0, 0)
        }
        private val rect = RectF()

        init {
            isClickable = true
            setOnClickListener { toggle() }
        }

        fun toggle() {
            setCheckedAnimated(!isChecked)
            onChanged(isChecked)
        }

        fun setCheckedAnimated(checked: Boolean) {
            if (isChecked == checked) return
            isChecked = checked
            animator?.cancel()
            animator = ValueAnimator.ofFloat(progress, if (checked) 1f else 0f).apply {
                duration = 170L
                interpolator = DecelerateInterpolator()
                addUpdateListener {
                    progress = it.animatedValue as Float
                    invalidate()
                }
                start()
            }
        }

        override fun onDetachedFromWindow() {
            animator?.cancel()
            super.onDetachedFromWindow()
        }

        override fun onDraw(canvas: Canvas) {
            super.onDraw(canvas)
            val w = width.toFloat()
            val h = height.toFloat()
            if (w <= 4f || h <= 4f) return

            val offColor = if (isDark) Color.parseColor("#343B4D") else Color.parseColor("#D5DAE3")
            val p = progress.coerceIn(0f, 1f)
            val r = (Color.red(offColor) + (Color.red(cAccent) - Color.red(offColor)) * p).toInt()
            val g = (Color.green(offColor) + (Color.green(cAccent) - Color.green(offColor)) * p).toInt()
            val b = (Color.blue(offColor) + (Color.blue(cAccent) - Color.blue(offColor)) * p).toInt()
            trackPaint.color = Color.rgb(r, g, b)

            rect.set(0f, 0f, w, h)
            val radius = h / 2f
            canvas.drawRoundRect(rect, radius, radius, trackPaint)

            val pad = dpF(2.8f)
            val thumbR = (h - pad * 2f) / 2f
            val minCx = pad + thumbR
            val maxCx = w - pad - thumbR
            val cx = minCx + (maxCx - minCx) * p
            val cy = h / 2f

            canvas.drawCircle(cx, cy + dpF(0.8f), thumbR, shadowPaint)
            canvas.drawCircle(cx, cy, thumbR, thumbPaint)
        }
    }

    private inner class BrandEmblemView(ctx: Context) : View(ctx) {
        private val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG)
        private val txtPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            textAlign = Paint.Align.CENTER
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
        }
        private val dotPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#93C5FD")
        }
        private val rect = RectF()

        override fun onDraw(canvas: Canvas) {
            super.onDraw(canvas)
            val w = width.toFloat()
            val h = height.toFloat()
            if (w <= 2f || h <= 2f) return
            rect.set(0f, 0f, w, h)
            bgPaint.shader = LinearGradient(
                0f, 0f, w, h,
                Color.parseColor("#3B82F6"),
                Color.parseColor("#1D4ED8"),
                Shader.TileMode.CLAMP
            )
            val r = w * 0.28f
            canvas.drawRoundRect(rect, r, r, bgPaint)

            txtPaint.textSize = w * 0.46f
            val fm = txtPaint.fontMetrics
            val base = h * 0.50f - (fm.ascent + fm.descent) / 2f
            canvas.drawText("轻", w * 0.48f, base, txtPaint)
            canvas.drawCircle(w * 0.78f, h * 0.24f, w * 0.065f, dotPaint)
        }
    }

    private fun buildHyperOsSettingsPage(): View {
        val scroll = ScrollView(this).apply {
            setBackgroundColor(cPageBg)
            isVerticalScrollBarEnabled = false
        }

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(18f), dp(24f), dp(18f), dp(42f))
        }

        // 1. Hero Brand Header
        val heroRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(4f), dp(4f), dp(4f), dp(18f))
        }
        heroRow.addView(ImageView(this).apply {
            setImageResource(R.drawable.ic_brand_logo)
            scaleType = ImageView.ScaleType.FIT_CENTER
            layoutParams = LinearLayout.LayoutParams(dp(52f), dp(52f)).apply {
                marginEnd = dp(14f)
            }
        })

        val heroTextCol = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }
        val titleRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        titleRow.addView(TextView(this).apply {
            text = "轻言 CrispType"
            setTextColor(cTextPrimary)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 22f)
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
        })
        titleRow.addView(TextView(this).apply {
            text = "v${resolveInstalledVersionName()}"
            setTextColor(cAccent)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
            typeface = Typeface.DEFAULT_BOLD
            background = roundedShape(cAccentSoft, 100f)
            setPadding(dp(8f), dp(2.5f), dp(8f), dp(2.5f))
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { marginStart = dp(8f) }
        })
        heroTextCol.addView(titleRow)
        heroTextCol.addView(TextView(this).apply {
            text = "端侧优先 · 数据去向透明的双语与离线语音输入法"
            setTextColor(cTextSecondary)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            setPadding(0, dp(3f), 0, 0)
        })
        heroRow.addView(heroTextCol)
        root.addView(heroRow)

        // 2. Onboarding & Active Status Card
        val statusCard = makeGroupCard()
        val statusInner = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(18f), dp(16f), dp(18f), dp(16f))
        }
        val statusTopRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        statusDotView = View(this).apply {
            background = roundedShape(cSuccess, 100f)
            layoutParams = LinearLayout.LayoutParams(dp(9f), dp(9f)).apply {
                marginEnd = dp(9f)
            }
        }
        statusTopRow.addView(statusDotView)
        imeHeadlineTv = TextView(this).apply {
            setTextColor(cTextPrimary)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 15.5f)
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
        }
        statusTopRow.addView(imeHeadlineTv)
        statusInner.addView(statusTopRow)

        imeSubtitleTv = TextView(this).apply {
            setTextColor(cTextSecondary)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
            setPadding(dp(18f), dp(4f), 0, dp(14f))
        }
        statusInner.addView(imeSubtitleTv)

        val setupBtnRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
        }
        setupBtnRow.addView(makePillButton("1. 启用输入法", primary = false, weight = 1f) {
            runCatching { startActivity(Intent(Settings.ACTION_INPUT_METHOD_SETTINGS)) }
        }.apply {
            (layoutParams as LinearLayout.LayoutParams).marginEnd = dp(10f)
        })
        setupBtnRow.addView(makePillButton("2. 切换为轻言", primary = true, weight = 1f) {
            runCatching {
                val imm = getSystemService(Context.INPUT_METHOD_SERVICE) as? InputMethodManager
                imm?.showInputMethodPicker()
            }
        })
        setupBtnRowView = setupBtnRow
        statusInner.addView(setupBtnRow)
        statusCard.addView(statusInner)
        root.addView(statusCard)

        // Quick Section Jump Strip
        val jumpRefs = HashMap<String, View>()
        val jumpRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(2f), dp(10f), dp(2f), dp(2f))
        }
        for ((idx, pair) in listOf(
            "试打" to "sec_test",
            "本地统计" to "sec_stats",
            "键盘偏好" to "sec_kb",
            "离线语音" to "sec_voice",
            "热词词库" to "sec_lex"
        ).withIndex()) {
            val chip = TextView(this).apply {
                text = pair.first
                gravity = Gravity.CENTER
                setTextColor(cTextSecondary)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.2f)
                typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
                background = roundedShape(cCardBg, 100f, strokeColor = cCardStroke, strokeWidthDp = 0.8f)
                setPadding(dp(10f), dp(6f), dp(10f), dp(6f))
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                    if (idx < 4) marginEnd = dp(6f)
                }
                setOnClickListener {
                    val target = jumpRefs[pair.second]
                    if (target != null) {
                        scroll.smoothScrollTo(0, (target.top - dp(12f)).coerceAtLeast(0))
                    }
                }
            }
            jumpRow.addView(chip)
        }
        root.addView(jumpRow)

        // 3. Section: 即时试打体验
        val secTestHeader = makeSectionHeader("即时试打体验")
        jumpRefs["sec_test"] = secTestHeader
        root.addView(secTestHeader)
        val testCard = makeGroupCard().apply {
            setPadding(dp(14f), dp(14f), dp(14f), dp(14f))
        }
        testCard.addView(EditText(this).apply {
            hint = "在此处试打中英文或长按空格体验语音输入，下方本地统计将实时跳动…"
            setTextColor(cTextPrimary)
            setHintTextColor(cTextSecondary)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 18f)
            minLines = 3
            gravity = Gravity.TOP or Gravity.START
            background = roundedShape(cTrackBg, 14f)
            setPadding(dp(14f), dp(12f), dp(14f), dp(12f))
            addTextChangedListener(object : TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
                override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
                override fun afterTextChanged(s: Editable?) {
                    mainHandler.removeCallbacks(statsRefreshRunnable)
                    mainHandler.postDelayed(statsRefreshRunnable, 110L)
                }
            })
        })
        root.addView(testCard)

        // 3.5 Section: 本地输入统计与数据去向透明看板
        val secStatsHeader = makeSectionHeader("本地输入统计与数据去向")
        jumpRefs["sec_stats"] = secStatsHeader
        root.addView(secStatsHeader)
        root.addView(buildLocalStatsAndPrivacyCard())

        // 4. Section: 英文单字/词语双模式、全面屏布局与智能纠错
        val secKbHeader = makeSectionHeader("键盘与输入偏好")
        jumpRefs["sec_kb"] = secKbHeader
        root.addView(secKbHeader)
        val kbCard = makeGroupCard()

        val enModeBlock = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(18f), dp(14f), dp(18f), dp(15f))
        }
        enModeBlock.addView(TextView(this).apply {
            text = "英文输入模式"
            setTextColor(cTextPrimary)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        })
        enModeBlock.addView(TextView(this).apply {
            text = "「单字直出」逐字母直接输入；「词语联想」提供单词补全与拼写建议（也可在键盘顶栏切换）"
            setTextColor(cTextSecondary)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            setPadding(0, dp(3f), 0, dp(10f))
        })
        val enChoices = listOf("单字直出", "词语联想")
        enModeBlock.addView(makeSegmentedControl(enChoices, if (prefs.englishWordMode) 1 else 0) { idx ->
            prefs.englishWordMode = (idx == 1)
        })
        kbCard.addView(enModeBlock)
        kbCard.addView(makeInsetDivider())

        val spRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(18f), dp(14f), dp(18f), dp(14f))
        }
        val spTextCol = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginEnd = dp(10f)
            }
        }
        spTextCol.addView(TextView(this).apply {
            text = "中文拼音与双拼方案"
            setTextColor(cTextPrimary)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        })
        spTextCol.addView(TextView(this).apply {
            text = "内置全拼及小鹤、自然码、微软、通用 (; = ing)、智能 ABC 五大双拼方案"
            setTextColor(cTextSecondary)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            setPadding(0, dp(2.5f), 0, 0)
        })
        spRow.addView(spTextCol)
        val spValuePill = TextView(this).apply {
            text = ShuangpinSchema.fromId(prefs.shuangpinSchemaId).displayName + " ›"
            setTextColor(cAccent)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
            typeface = Typeface.DEFAULT_BOLD
            background = roundedShape(cAccentSoft, 100f)
            setPadding(dp(12f), dp(6f), dp(12f), dp(6f))
        }
        spRow.addView(spValuePill)
        spRow.setOnClickListener {
            val schemas = ShuangpinSchema.entries.toList()
            val curIdx = schemas.indexOfFirst { it.id == prefs.shuangpinSchemaId }.coerceAtLeast(0)
            AlertDialog.Builder(this@MainActivity)
                .setTitle("选择中文拼音方案")
                .setSingleChoiceItems(schemas.map { it.displayName }.toTypedArray(), curIdx) { dlg, which ->
                    val chosen = schemas[which]
                    prefs.shuangpinSchemaId = chosen.id
                    spValuePill.text = chosen.displayName + " ›"
                    dlg.dismiss()
                    Toast.makeText(this@MainActivity, "已切换为：${chosen.displayName}", Toast.LENGTH_SHORT).show()
                }
                .setNegativeButton("取消", null)
                .show()
        }
        kbCard.addView(spRow)
        kbCard.addView(makeInsetDivider())

        val heightBlock = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(18f), dp(14f), dp(18f), dp(15f))
        }
        heightBlock.addView(TextView(this).apply {
            text = "键盘高度比例"
            setTextColor(cTextPrimary)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        })
        heightBlock.addView(TextView(this).apply {
            text = "五档精细调节键盘整体垂直高度（90% 紧凑至 115% 加高）"
            setTextColor(cTextSecondary)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            setPadding(0, dp(3f), 0, dp(10f))
        })
        val heightLabels = listOf("90%", "95%", "100%", "107%", "115%")
        heightBlock.addView(makeSegmentedControl(heightLabels, prefs.keyboardHeightTier) { idx ->
            prefs.keyboardHeightTier = idx
        })
        kbCard.addView(heightBlock)
        kbCard.addView(makeInsetDivider())

        kbCard.addView(makeSwitchItem(
            title = "独立顶部数字行 (1–0)",
            subtitle = "在 26 键字母区上方常驻显示 1–0 独立数字按键行",
            initial = prefs.showNumberRow
        ) { prefs.showNumberRow = it })
        kbCard.addView(makeInsetDivider())

        kbCard.addView(makeSwitchItem(
            title = "中英单缓冲区免切换混输",
            subtitle = "中文模式下无需切换键盘即可整句连打中英词句（如 mingtiankaizoomhuiyi → 明天开Zoom会议）",
            initial = prefs.mixedCnEnSingleBuffer
        ) { prefs.mixedCnEnSingleBuffer = it })
        kbCard.addView(makeInsetDivider())

        kbCard.addView(makeSwitchItem(
            title = "日期/农历/算式计算器与表情宏",
            subtitle = "输入 rq/sj/xq/nl 快速输出日期时间农历，输入 =128*3.5 或 v128*3.5 直接给出计算结果",
            initial = prefs.dynamicMacrosEnabled
        ) { prefs.dynamicMacrosEnabled = it })
        kbCard.addView(makeInsetDivider())

        val chinBlock = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(18f), dp(14f), dp(18f), dp(15f))
        }
        chinBlock.addView(TextView(this).apply {
            text = "键盘底部间距"
            setTextColor(cTextPrimary)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        })
        chinBlock.addView(TextView(this).apply {
            text = "调节键盘底部留白高度，适配不同握持习惯"
            setTextColor(cTextSecondary)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            setPadding(0, dp(3f), 0, dp(10f))
        })
        val chinChoices = listOf("紧凑贴底", "适中抬高", "加高")
        chinBlock.addView(makeSegmentedControl(chinChoices, prefs.bottomChinTier) { idx ->
            prefs.bottomChinTier = idx
        })
        kbCard.addView(chinBlock)
        kbCard.addView(makeInsetDivider())

        val sizeBlock = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(18f), dp(14f), dp(18f), dp(15f))
        }
        sizeBlock.addView(TextView(this).apply {
            text = "候选框与键盘字号"
            setTextColor(cTextPrimary)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        })
        sizeBlock.addView(TextView(this).apply {
            text = "调节候选词与按键字符显示大小"
            setTextColor(cTextSecondary)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            setPadding(0, dp(3f), 0, dp(10f))
        })
        val sizeChoices = listOf("紧凑", "标准", "大字号")
        sizeBlock.addView(makeSegmentedControl(sizeChoices, prefs.fontSizeTier) { idx ->
            prefs.fontSizeTier = idx
        })
        kbCard.addView(sizeBlock)
        kbCard.addView(makeInsetDivider())

        kbCard.addView(makeSwitchItem(
            title = "中英拼写智能纠错",
            subtitle = "自动纠正拼音误触及英文错词（打错英文单词时在候选栏给出正确拼写建议）",
            initial = prefs.typoCorrection
        ) { prefs.typoCorrection = it })
        kbCard.addView(makeInsetDivider())

        kbCard.addView(makeSwitchItem(
            title = "拼音模糊音",
            subtitle = "支持 z/zh、c/ch、s/sh 与 in/ing、en/eng 模糊音匹配",
            initial = prefs.fuzzyPinyin
        ) { prefs.fuzzyPinyin = it })
        kbCard.addView(makeInsetDivider())

        kbCard.addView(makeSwitchItem(
            title = "个人词频自学习",
            subtitle = "根据选词习惯动态优化候选词排序并记忆常用搭配",
            initial = prefs.userLearning
        ) { prefs.userLearning = it })
        kbCard.addView(makeInsetDivider())

        kbCard.addView(makeSwitchItem(
            title = "端侧上下文语义选词",
            subtitle = "纯本地读取光标前后上下文，智能识别跨词搭配、前文复现词汇与专业/日常同音词（密码与无痕框自动跳过）",
            initial = prefs.contextualEditorPrediction
        ) { prefs.contextualEditorPrediction = it })
        kbCard.addView(makeInsetDivider())

        kbCard.addView(makeSwitchItem(
            title = "后续词联想预测",
            subtitle = "上屏后结合前文语境在候选栏给出高概率后续词建议",
            initial = prefs.nextWordPrediction
        ) { prefs.nextWordPrediction = it })
        kbCard.addView(makeInsetDivider())

        kbCard.addView(makeSwitchItem(
            title = "智能识别半角句点",
            subtitle = "中文模式下在数字、网址、文件名与英文后智能输出半角「.」「,」「:」（连按两次或退格重按可切换回中文标点）",
            initial = prefs.smartHalfWidthPeriod
        ) { prefs.smartHalfWidthPeriod = it })
        kbCard.addView(makeInsetDivider())

        kbCard.addView(makeSwitchItem(
            title = "双击空格输入句号",
            subtitle = "连续快速点击两次空格自动替换为句号（中文「。」/ 英文「. 」）",
            initial = prefs.doubleSpacePeriod
        ) { prefs.doubleSpacePeriod = it })
        kbCard.addView(makeInsetDivider())

        kbCard.addView(makeSwitchItem(
            title = "中英之间自动加空格",
            subtitle = "默认关闭；开启后在中文与英文字母、数字交界处自动插入空格",
            initial = prefs.autoSpaceCnEn
        ) { prefs.autoSpaceCnEn = it })
        kbCard.addView(makeInsetDivider())

        kbCard.addView(makeSwitchItem(
            title = "繁体中文输入",
            subtitle = "将候选词与语音输出转换为繁体中文",
            initial = prefs.traditionalChinese
        ) { prefs.traditionalChinese = it })
        kbCard.addView(makeInsetDivider())

        val hapticBlock = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(18f), dp(14f), dp(18f), dp(15f))
        }
        hapticBlock.addView(TextView(this).apply {
            text = "线性马达触感强度"
            setTextColor(cTextPrimary)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        })
        hapticBlock.addView(TextView(this).apply {
            text = "针对 X 轴线性马达调校按键轻敲、空格滑移刻度与功能确认语义振动"
            setTextColor(cTextSecondary)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            setPadding(0, dp(3f), 0, dp(10f))
        })
        val hapticLabels = listOf("关闭", "轻柔", "清脆标准", "强劲")
        hapticBlock.addView(makeSegmentedControl(hapticLabels, prefs.hapticTier) { idx ->
            prefs.hapticTier = idx
            if (idx > 0) {
                LinearMotorHaptics.perform(this@MainActivity, hapticBlock, LinearMotorHaptics.HapticKind.KEY_TAP, idx)
            }
        })
        kbCard.addView(hapticBlock)
        kbCard.addView(makeInsetDivider())

        kbCard.addView(makeSwitchItem(
            title = "密码库内联填充与验证码快填",
            subtitle = "支持 Android 11+ 系统密码管理器/通行密钥顶栏内联填充、密码复制隐私防留存与验证码快填",
            initial = prefs.inlineAutofillEnabled
        ) { prefs.inlineAutofillEnabled = it })
        kbCard.addView(makeInsetDivider())

        kbCard.addView(makeSwitchItem(
            title = "智能成对引号与无痕/终端自动适配",
            subtitle = "自动交替输入“与”开闭引号；在密码框与无痕模式暂停词频学习，在终端与网址栏自动初始英文",
            initial = prefs.smartAlternatingQuotes && prefs.autoIncognitoAndAppLang
        ) {
            prefs.smartAlternatingQuotes = it
            prefs.autoIncognitoAndAppLang = it
        })
        kbCard.addView(makeInsetDivider())

        kbCard.addView(makeSwitchItem(
            title = "屏幕导航栏与大屏自适应",
            subtitle = "自动适配手势导航、三键导航栏与平板/折叠屏居中布局",
            initial = prefs.hyperOsBottomInsetFix
        ) {
            prefs.hyperOsBottomInsetFix = it
            prefs.foldableCenteredMode = it
        })
        root.addView(kbCard)

        // 5. Section: 本机硬件配置检测、免服务器云端 API 与 7 档离线语音大模型
        val hdr_sec_voice = makeSectionHeader("语音输入与模型管理")
        jumpRefs["sec_voice"] = hdr_sec_voice
        root.addView(hdr_sec_voice)
        val voiceCard = makeGroupCard()

        val hwBanner = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = roundedShape(cAccentSoft, 16f, strokeColor = cAccent, strokeWidthDp = 1.0f)
            setPadding(dp(15f), dp(13f), dp(15f), dp(13f))
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply {
                setMargins(dp(14f), dp(14f), dp(14f), dp(8f))
            }
        }
        val hwTop = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        hwSpecTitleTv = TextView(this).apply {
            setTextColor(cTextPrimary)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }
        hwTop.addView(hwSpecTitleTv)
        hwTierBadgeTv = TextView(this).apply {
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.5f)
            typeface = Typeface.DEFAULT_BOLD
            background = roundedShape(cAccent, 100f)
            setPadding(dp(8f), dp(2.5f), dp(8f), dp(2.5f))
        }
        hwTop.addView(hwTierBadgeTv)
        hwBanner.addView(hwTop)

        hwAdviceTv = TextView(this).apply {
            setTextColor(cTextSecondary)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            setPadding(0, dp(6f), 0, 0)
        }
        hwBanner.addView(hwAdviceTv)
        voiceCard.addView(hwBanner)
        voiceCard.addView(makeInsetDivider())

        voiceCard.addView(makeSwitchItem(
            title = "实时流式语音上屏",
            subtitle = "说话过程中实时在输入框显示识别文字，松手自动定稿与断句",
            initial = prefs.streamingVoiceEnabled
        ) { prefs.streamingVoiceEnabled = it })
        voiceCard.addView(makeInsetDivider())

        voiceCard.addView(makeSwitchItem(
            title = "口语语气词过滤",
            subtitle = "自动过滤口语停顿中的「呃、嗯」等冗余语气词",
            initial = prefs.disfluencyCleanEnabled
        ) { prefs.disfluencyCleanEnabled = it })
        voiceCard.addView(makeInsetDivider())

        voiceCard.addView(makeSwitchItem(
            title = "语音末尾免句号",
            subtitle = "中文语音输入默认去除句末生硬的陈述句号「。」，保留句中逗号与句末问号、感叹号",
            initial = prefs.voiceSmartStripTrailingPeriod
        ) { prefs.voiceSmartStripTrailingPeriod = it })
        voiceCard.addView(makeInsetDivider())

        val cloudHeaderRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(18f), dp(14f), dp(18f), dp(14f))
        }
        val cloudTitleCol = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginEnd = dp(8f)
            }
        }
        cloudTitleCol.addView(TextView(this).apply {
            text = "云端语音识别接口"
            setTextColor(cTextPrimary)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        })
        cloudTitleCol.addView(TextView(this).apply {
            text = "可选接入云端语音 API，无网络时自动回退本地离线模型"
            setTextColor(cTextSecondary)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            setPadding(0, dp(2.5f), 0, 0)
        })
        cloudHeaderRow.addView(cloudTitleCol)

        cloudStatusValueTv = TextView(this).apply {
            setTextColor(cAccent)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
            typeface = Typeface.DEFAULT_BOLD
        }
        cloudHeaderRow.addView(cloudStatusValueTv)
        voiceCard.addView(cloudHeaderRow)

        val cDrawer = buildCloudAsrDrawer().apply {
            visibility = if (prefs.cloudAsrEnabled) View.VISIBLE else View.GONE
        }
        cloudDrawerContainer = cDrawer
        cloudHeaderRow.setOnClickListener {
            val opening = cDrawer.visibility != View.VISIBLE
            cDrawer.visibility = if (opening) View.VISIBLE else View.GONE
            refreshStatuses()
        }
        voiceCard.addView(cDrawer)
        voiceCard.addView(makeInsetDivider())

        // 5-Language Multi-Select Pills
        val langBlock = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(18f), dp(14f), dp(18f), dp(15f))
        }
        val langHeaderRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        langHeaderRow.addView(TextView(this).apply {
            text = "语音识别语种"
            setTextColor(cTextPrimary)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        })
        langHeaderRow.addView(TextView(this).apply {
            text = "点击选择需要识别的语言"
            setTextColor(cTextSecondary)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
        })
        langBlock.addView(langHeaderRow)

        val chipRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply {
                topMargin = dp(10f)
                bottomMargin = dp(9f)
            }
        }
        val chips = LinkedHashMap<String, TextView>()
        val options = ImePrefs.ALL_ASR_LANG_OPTIONS
        for ((idx, pair) in options.withIndex()) {
            val (code, label) = pair
            val chip = TextView(this).apply {
                text = label
                gravity = Gravity.CENTER
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
                setPadding(dp(4f), dp(8.5f), dp(4f), dp(8.5f))
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                    if (idx < options.size - 1) marginEnd = dp(6f)
                }
                setOnClickListener {
                    val ok = prefs.toggleAsrLang(code)
                    if (!ok) {
                        Toast.makeText(this@MainActivity, "至少需保留开启一种识别语言", Toast.LENGTH_SHORT).show()
                    }
                    refreshLanguageChipStyles()
                }
            }
            chips[code] = chip
            chipRow.addView(chip)
        }
        langChipsMap = chips
        langBlock.addView(chipRow)

        langSummarySubtitleTv = TextView(this).apply {
            setTextColor(cTextSecondary)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
        }
        langBlock.addView(langSummarySubtitleTv)
        voiceCard.addView(langBlock)
        voiceCard.addView(makeInsetDivider())

        // 7-Tier Offline ASR Model Matrix Selector
        val modelBlock = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(18f), dp(14f), dp(18f), dp(15f))
        }
        val modelTitleRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        modelTitleRow.addView(TextView(this).apply {
            text = "离线语音模型"
            setTextColor(cTextPrimary)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        })
        modelStatusBadgeTv = TextView(this).apply {
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
            typeface = Typeface.DEFAULT_BOLD
            setPadding(dp(9f), dp(3f), dp(9f), dp(3f))
        }
        modelTitleRow.addView(modelStatusBadgeTv)
        modelBlock.addView(modelTitleRow)

        modelBlock.addView(TextView(this).apply {
            text = "模型下载后在本地离线运行，支持多模型并存与随时切换"
            setTextColor(cTextSecondary)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            setPadding(0, dp(3f), 0, dp(10f))
        })

        val cardRefsList = ArrayList<ModelCardRefs>(ImePrefs.ASR_MODEL_OPTIONS.size)
        for (opt in ImePrefs.ASR_MODEL_OPTIONS) {
            val itemCard = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp(12f), dp(10f), dp(12f), dp(10f))
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply { bottomMargin = dp(8f) }
                setOnClickListener {
                    prefs.asrModelTier = opt.id
                    if (voiceEngine.areModelsReady(opt.id)) {
                        voiceEngine.prewarmAsync(prefs)
                    }
                    refreshStatuses()
                }
            }
            val topLine = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
            }
            val dot = View(this).apply {
                layoutParams = LinearLayout.LayoutParams(dp(11f), dp(11f)).apply {
                    marginEnd = dp(7f)
                }
            }
            topLine.addView(dot)
            val mTitle = TextView(this).apply {
                text = opt.shortTitle
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
                typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
            }
            topLine.addView(mTitle)

            val recTag = TextView(this).apply {
                text = "推荐"
                setTextColor(cSuccess)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 10f)
                typeface = Typeface.DEFAULT_BOLD
                background = roundedShape(cSuccessSoft, 100f)
                setPadding(dp(6f), dp(2f), dp(6f), dp(2f))
                visibility = View.GONE
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply { marginStart = dp(6f) }
            }
            topLine.addView(recTag)

            topLine.addView(View(this).apply {
                layoutParams = LinearLayout.LayoutParams(0, 1, 1f)
            })
            val statusPill = TextView(this).apply {
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.8f)
                typeface = Typeface.DEFAULT_BOLD
                setPadding(dp(7f), dp(2f), dp(7f), dp(2f))
            }
            topLine.addView(statusPill)
            itemCard.addView(topLine)

            itemCard.addView(TextView(this).apply {
                text = "${opt.badge} · ${opt.description}"
                setTextColor(cTextSecondary)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.6f)
                setPadding(dp(18f), dp(3.5f), 0, 0)
            })
            modelBlock.addView(itemCard)
            cardRefsList.add(ModelCardRefs(opt, itemCard, dot, mTitle, recTag, statusPill))
        }
        modelCards = cardRefsList

        val modelActionRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(4f), 0, 0)
        }
        modelDetailTv = TextView(this).apply {
            setTextColor(cTextSecondary)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginEnd = dp(10f)
            }
        }
        modelActionRow.addView(modelDetailTv)

        modelMicPermBtn = makeSmallCapsuleButton("授权麦克风", filled = false) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                runCatching { requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO), 1001) }
            }
        }.apply {
            visibility = View.GONE
            (layoutParams as? LinearLayout.LayoutParams)?.marginEnd = dp(6f)
        }
        modelActionRow.addView(modelMicPermBtn)

        modelPrimaryActionBtn = makeSmallCapsuleButton("下载模型", filled = true) {
            onVoicePrimaryActionClicked()
        }
        modelActionRow.addView(modelPrimaryActionBtn)

        modelActionRow.addView(TextView(this).apply {
            text = "删除"
            setTextColor(cWarn)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            setPadding(dp(10f), dp(6f), dp(2f), dp(6f))
            setOnClickListener {
                runCatching {
                    val tierToDel = prefs.asrModelTier
                    val opt = ImePrefs.ASR_MODEL_OPTIONS.find { it.id == tierToDel }
                    if (!voiceEngine.areModelsReady(tierToDel)) {
                        Toast.makeText(this@MainActivity, "当前所选模型尚未下载", Toast.LENGTH_SHORT).show()
                        return@setOnClickListener
                    }
                    AlertDialog.Builder(this@MainActivity)
                        .setTitle("删除离线模型")
                        .setMessage("确定从本机删除「${opt?.shortTitle ?: tierToDel}」（${opt?.sizeLabel.orEmpty()}）并释放存储空间吗？")
                        .setNegativeButton("取消", null)
                        .setPositiveButton("确认删除") { _, _ ->
                            voiceEngine.releaseNowAsync {
                                val (_, msg) = SherpaVoiceEngine.deleteTierFiles(this@MainActivity, tierToDel)
                                refreshStatuses()
                                Toast.makeText(this@MainActivity, msg, Toast.LENGTH_SHORT).show()
                            }
                        }
                        .show()
                }
            }
        })

        modelActionRow.addView(TextView(this).apply {
            text = "本地导入"
            setTextColor(cTextSecondary)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            setPadding(dp(10f), dp(6f), dp(2f), dp(6f))
            setOnClickListener {
                runCatching {
                    val (_, msg) = SherpaVoiceEngine.importFromDownloads(this@MainActivity)
                    refreshStatuses()
                    Toast.makeText(this@MainActivity, msg, Toast.LENGTH_SHORT).show()
                }
            }
        })
        modelBlock.addView(modelActionRow)
        voiceCard.addView(modelBlock)
        voiceCard.addView(makeInsetDivider())

        val ttlBlock = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(18f), dp(14f), dp(18f), dp(15f))
        }
        ttlBlock.addView(TextView(this).apply {
            text = "语音模型后台驻留时长"
            setTextColor(cTextPrimary)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        })
        ttlBlock.addView(TextView(this).apply {
            text = "设置语音模型在内存中的保留时间，系统内存不足时会自动释放"
            setTextColor(cTextSecondary)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            setPadding(0, dp(3f), 0, dp(10f))
        })
        val ttlChoices = listOf(5 to "5 分钟", 15 to "15 分钟", 0 to "常驻内存")
        val curTtlIdx = ttlChoices.indexOfFirst { it.first == prefs.idleUnloadMinutes }.let { if (it < 0) 1 else it }
        ttlBlock.addView(makeSegmentedControl(ttlChoices.map { it.second }, curTtlIdx) { idx ->
            prefs.idleUnloadMinutes = ttlChoices[idx].first
            voiceEngine.prewarmAsync(prefs)
        })
        voiceCard.addView(ttlBlock)
        voiceCard.addView(makeInsetDivider())

        val slmHeaderRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(18f), dp(14f), dp(18f), dp(14f))
        }
        val slmTitleCol = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }
        slmTitleCol.addView(TextView(this).apply {
            text = "端侧小模型语义润色与同音消歧（2026 升级）"
            setTextColor(cTextPrimary)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        })
        slmTitleCol.addView(TextView(this).apply {
            text = "推荐 MiniCPM5-1B / Qwen3.5-2B / Hunyuan-1.8B，结合上文语境做同音纠错与长句润色"
            setTextColor(cTextSecondary)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            setPadding(0, dp(2f), 0, 0)
        })
        slmHeaderRow.addView(slmTitleCol)

        slmSummaryValueTv = TextView(this).apply {
            setTextColor(cTextSecondary)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
        }
        slmHeaderRow.addView(slmSummaryValueTv)
        voiceCard.addView(slmHeaderRow)

        val drawer = buildCollapsibleSlmDrawer().apply { visibility = View.GONE }
        slmDrawerContainer = drawer
        slmHeaderRow.setOnClickListener {
            val opening = drawer.visibility != View.VISIBLE
            drawer.visibility = if (opening) View.VISIBLE else View.GONE
            refreshStatuses()
        }
        voiceCard.addView(drawer)
        root.addView(voiceCard)

        // 6. Section: 对数校准词库、个人记忆与权限
        root.addView(makeSectionHeader("词库与系统权限"))
        val lexCard = makeGroupCard()

        val memRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(18f), dp(14f), dp(18f), dp(14f))
        }
        val memCol = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginEnd = dp(10f)
            }
        }
        memCol.addView(TextView(this).apply {
            text = "个人词频与二元联想记忆库"
            setTextColor(cTextPrimary)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        })
        learningSummaryTv = TextView(this).also { jumpRefs["sec_lex"] = it }.apply {
            setTextColor(cTextSecondary)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            setPadding(0, dp(3f), 0, 0)
        }
        memCol.addView(learningSummaryTv)
        memRow.addView(memCol)
        memRow.addView(makeSmallCapsuleButton("清空记忆", filled = false) {
            val msg = BilingualLexiconEngine.clearUserLearning(applicationContext)
            ContextualLexiconIntelligence.clearSessionMemory()
            refreshStatuses()
            Toast.makeText(this@MainActivity, msg, Toast.LENGTH_SHORT).show()
        })
        lexCard.addView(memRow)
        lexCard.addView(makeInsetDivider())

        val lexRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(18f), dp(15f), dp(18f), dp(15f))
        }
        val lexCol = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginEnd = dp(10f)
            }
        }
        lexCol.addView(TextView(this).apply {
            text = "中英双语词库"
            setTextColor(cTextPrimary)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        })
        lexiconSubtitleTv = TextView(this).apply {
            setTextColor(cTextSecondary)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            setPadding(0, dp(3f), 0, 0)
        }
        lexCol.addView(lexiconSubtitleTv)
        lexRow.addView(lexCol)

        lexiconResetBtn = TextView(this).apply {
            text = "恢复内置"
            setTextColor(cTextSecondary)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            setPadding(dp(8f), dp(6f), dp(10f), dp(6f))
            visibility = View.GONE
            setOnClickListener {
                val msg = BilingualLexiconEngine.resetToBuiltInLexicon(applicationContext)
                refreshStatuses()
                Toast.makeText(this@MainActivity, msg, Toast.LENGTH_SHORT).show()
            }
        }
        lexRow.addView(lexiconResetBtn)

        lexRow.addView(makeSmallCapsuleButton("更新扩展词库", filled = false) {
            lexiconSubtitleTv?.text = "正在连接在线词库源…"
            BilingualLexiconEngine.downloadOnlineRimeIceAsync(
                context = applicationContext,
                onProgress = { msg -> mainHandler.post { lexiconSubtitleTv?.text = msg } },
                onComplete = { ok, msg ->
                    mainHandler.post {
                        refreshStatuses()
                        if (!ok) lexiconSubtitleTv?.text = msg
                        Toast.makeText(this@MainActivity, msg, Toast.LENGTH_SHORT).show()
                    }
                }
            )
        })
        lexCard.addView(lexRow)
        lexCard.addView(makeInsetDivider())

        val hotSyncRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(18f), dp(14f), dp(18f), dp(14f))
        }
        val hotSyncCol = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginEnd = dp(10f)
            }
        }
        hotSyncCol.addView(TextView(this).apply {
            text = "网络与行业新热词同步"
            setTextColor(cTextPrimary)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        })
        val hotSyncSubTv = TextView(this).apply {
            text = "一键增量拉取最新网络热词，同时作用于拼音打字与语音识别"
            setTextColor(cTextSecondary)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            setPadding(0, dp(3f), 0, 0)
        }
        hotSyncCol.addView(hotSyncSubTv)
        hotSyncRow.addView(hotSyncCol)
        hotSyncRow.addView(makeSmallCapsuleButton("同步热词", filled = true) {
            hotSyncSubTv.text = "正在同步在线热词…"
            BilingualLexiconEngine.syncOnlineHotwordsAsync(
                context = applicationContext,
                onProgress = { msg -> mainHandler.post { hotSyncSubTv.text = msg } },
                onComplete = { _, msg ->
                    mainHandler.post {
                        hotSyncSubTv.text = msg
                        refreshStatuses()
                        Toast.makeText(this@MainActivity, msg, Toast.LENGTH_SHORT).show()
                    }
                }
            )
        })
        lexCard.addView(hotSyncRow)
        lexCard.addView(makeInsetDivider())

        lexCard.addView(makeSwitchItem(
            title = "定期自动同步新热词",
            subtitle = "联网状态下每 3 天在后台静默更新一次增量热词",
            initial = prefs.autoSyncHotwords
        ) {
            prefs.autoSyncHotwords = it
            if (it) BilingualLexiconEngine.maybeAutoSyncOnlineHotwords(applicationContext, prefs)
        })
        lexCard.addView(makeInsetDivider())

        val customHotBox = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(18f), dp(14f), dp(18f), dp(14f))
        }
        customHotBox.addView(TextView(this).apply {
            text = "自定义热词与本地词表导入"
            setTextColor(cTextPrimary)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        })
        customHotBox.addView(TextView(this).apply {
            text = "直接输入专有名词、人名或新词（无需注音，空格分隔），或导入 Download/crisptype_dicts 下的 .dict.yaml 词表"
            setTextColor(cTextSecondary)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            setPadding(0, dp(3f), 0, dp(10f))
        })
        val customHotInput = EditText(this).apply {
            hint = "例如：具身智能 硅基流动 霸王茶姬 DeepSeek"
            setTextColor(cTextPrimary)
            setHintTextColor(cTextSecondary)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
            background = roundedShape(cTrackBg, 12f)
            setPadding(dp(12f), dp(10f), dp(12f), dp(10f))
            isSingleLine = true
        }
        customHotBox.addView(customHotInput)

        val customBtnRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(10f), 0, 0)
        }
        customBtnRow.addView(makePillButton("添加热词", primary = true, weight = 1f) {
            val raw = customHotInput.text?.toString().orEmpty()
            val (_, msg) = BilingualLexiconEngine.addCustomHotwords(applicationContext, raw)
            customHotInput.setText("")
            if (voiceEngine.isModelLoadedInRam()) {
                voiceEngine.releaseNowAsync { voiceEngine.prewarmAsync(prefs) }
            }
            refreshStatuses()
            Toast.makeText(this@MainActivity, msg, Toast.LENGTH_SHORT).show()
        })
        customBtnRow.addView(View(this).apply {
            layoutParams = LinearLayout.LayoutParams(dp(8f), 1)
        })
        customBtnRow.addView(makePillButton("导入本地词表", primary = false, weight = 1f) {
            val (_, msg) = BilingualLexiconEngine.importLocalDictFiles(applicationContext)
            refreshStatuses()
            Toast.makeText(this@MainActivity, msg, Toast.LENGTH_LONG).show()
        })
        customHotBox.addView(customBtnRow)
        lexCard.addView(customHotBox)
        lexCard.addView(makeInsetDivider())

        val backupBox = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(18f), dp(14f), dp(18f), dp(14f))
        }
        backupBox.addView(TextView(this).apply {
            text = "本地词库与配置离线备份 (.zip)"
            setTextColor(cTextPrimary)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        })
        backupBox.addView(TextView(this).apply {
            text = "将个人词频记忆、自定义热词、固定候选词、常用语与键盘偏好打包导出至本地存储（自动剔除私密 API Key）"
            setTextColor(cTextSecondary)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            setPadding(0, dp(3f), 0, dp(10f))
        })
        val backupBtnRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        backupBtnRow.addView(makePillButton("导出本地备份", primary = true, weight = 1f) {
            runCatching {
                val intent = Intent(Intent.ACTION_CREATE_DOCUMENT).apply {
                    addCategory(Intent.CATEGORY_OPENABLE)
                    type = "application/zip"
                    putExtra(Intent.EXTRA_TITLE, LocalBackupManager.defaultBackupFilename())
                }
                startActivityForResult(intent, 2101)
            }.onFailure {
                Toast.makeText(this@MainActivity, "无法打开系统文件保存器: ${it.message}", Toast.LENGTH_SHORT).show()
            }
        })
        backupBtnRow.addView(View(this).apply {
            layoutParams = LinearLayout.LayoutParams(dp(8f), 1)
        })
        backupBtnRow.addView(makePillButton("恢复本地备份", primary = false, weight = 1f) {
            runCatching {
                val intent = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
                    addCategory(Intent.CATEGORY_OPENABLE)
                    type = "*/*"
                    putExtra(Intent.EXTRA_MIME_TYPES, arrayOf("application/zip", "application/octet-stream"))
                }
                startActivityForResult(intent, 2102)
            }.onFailure {
                Toast.makeText(this@MainActivity, "无法打开系统文件选择器: ${it.message}", Toast.LENGTH_SHORT).show()
            }
        })
        backupBox.addView(backupBtnRow)
        lexCard.addView(backupBox)
        lexCard.addView(makeInsetDivider())

        val permRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(18f), dp(14f), dp(18f), dp(14f))
            setOnClickListener {
                runCatching {
                    val intent = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
                        data = Uri.fromParts("package", packageName, null)
                    }
                    startActivity(intent)
                }
            }
        }
        val permCol = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }
        permCol.addView(TextView(this).apply {
            text = "系统权限与后台策略"
            setTextColor(cTextPrimary)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        })
        permCol.addView(TextView(this).apply {
            text = "${Build.MANUFACTURER} ${Build.MODEL} · 管理麦克风权限与无限制省电策略"
            setTextColor(cTextSecondary)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            setPadding(0, dp(2f), 0, 0)
        })
        permRow.addView(permCol)
        permRow.addView(TextView(this).apply {
            text = "前往 ›"
            setTextColor(cTextSecondary)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
        })
        lexCard.addView(permRow)
        root.addView(lexCard)

        scroll.addView(root)
        return scroll
    }

    private fun buildCloudAsrDrawer(): LinearLayout {
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(18f), dp(0f), dp(18f), dp(16f))
        }
        box.addView(makeInsetDivider(noHorizontalPad = true))
        box.addView(makeSwitchItem(
            title = "启用云端语音识别",
            subtitle = "开启后松手定稿将调用下方配置的云端接口，无网络时自动回退本地模型",
            initial = prefs.cloudAsrEnabled,
            noOuterPad = true
        ) {
            prefs.cloudAsrEnabled = it
            refreshStatuses()
        })

        val presets = ImePrefs.CLOUD_ASR_PRESETS
        val curPresetIdx = presets.indexOfFirst { it.id == prefs.cloudAsrProvider }.let { if (it < 0) 0 else it }

        val urlInput = EditText(this).apply {
            setText(prefs.cloudAsrEndpoint)
            hint = "API 接口地址"
            setTextColor(cTextPrimary)
            setHintTextColor(cTextSecondary)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
            background = roundedShape(cTrackBg, 11f)
            setPadding(dp(12f), dp(9f), dp(12f), dp(9f))
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(8f) }
        }

        val modelInput = EditText(this).apply {
            setText(prefs.cloudAsrModel)
            hint = "模型 ID (如 qwen3-asr-flash 或 FunAudioLLM/SenseVoiceSmall)"
            setTextColor(cTextPrimary)
            setHintTextColor(cTextSecondary)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
            background = roundedShape(cTrackBg, 11f)
            setPadding(dp(12f), dp(9f), dp(12f), dp(9f))
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(8f) }
        }

        val keyInput = EditText(this).apply {
            setText(prefs.cloudAsrApiKey)
            hint = "输入 API Key（保存在本地设备，如 sk-...）"
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD
            setTextColor(cTextPrimary)
            setHintTextColor(cTextSecondary)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
            background = roundedShape(cTrackBg, 11f)
            setPadding(dp(12f), dp(9f), dp(12f), dp(9f))
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(8f); bottomMargin = dp(8f) }
        }

        val hintTv = TextView(this).apply {
            text = presets[curPresetIdx].guideHint
            setTextColor(cTextSecondary)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.8f)
            setPadding(0, dp(4f), 0, dp(2f))
        }
        cloudGuideHintTv = hintTv

        box.addView(makeSegmentedControl(presets.map { it.title }, curPresetIdx) { idx ->
            val p = presets[idx]
            prefs.cloudAsrProvider = p.id
            prefs.cloudAsrEndpoint = p.endpoint
            prefs.cloudAsrModel = p.defaultModel
            urlInput.setText(p.endpoint)
            modelInput.setText(p.defaultModel)
            hintTv.text = p.guideHint
            refreshStatuses()
        }.apply {
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(6f); bottomMargin = dp(4f) }
        })

        box.addView(hintTv)
        box.addView(urlInput)
        box.addView(modelInput)
        box.addView(keyInput)

        val testTv = TextView(this).apply {
            setTextColor(cTextSecondary)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.8f)
            visibility = View.GONE
            setPadding(0, 0, 0, dp(8f))
        }
        cloudTestStatusTv = testTv
        box.addView(testTv)

        val btnRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        btnRow.addView(makePillButton("保存配置", primary = true, weight = 1f) {
            prefs.cloudAsrEndpoint = urlInput.text.toString()
            prefs.cloudAsrModel = modelInput.text.toString()
            prefs.cloudAsrApiKey = keyInput.text.toString()
            refreshStatuses()
            Toast.makeText(this, "云端接口配置已保存", Toast.LENGTH_SHORT).show()
        }.apply {
            (layoutParams as LinearLayout.LayoutParams).marginEnd = dp(8f)
        })

        btnRow.addView(makePillButton("测试连接", primary = false, weight = 1f) {
            prefs.cloudAsrEndpoint = urlInput.text.toString()
            prefs.cloudAsrModel = modelInput.text.toString()
            prefs.cloudAsrApiKey = keyInput.text.toString()
            testTv.visibility = View.VISIBLE
            testTv.setTextColor(cAccent)
            testTv.text = "正在验证接口连通性…"
            CloudAsrClient.testConnectivityAsync(prefs) { ok, msg ->
                mainHandler.post {
                    testTv.setTextColor(if (ok) cSuccess else cWarn)
                    testTv.text = msg
                    refreshStatuses()
                }
            }
        })
        box.addView(btnRow)
        return box
    }

    private fun refreshLanguageChipStyles() {
        val enabled = prefs.asrEnabledLangs
        for ((code, tv) in langChipsMap) {
            val active = code in enabled
            if (active) {
                tv.background = roundedShape(cAccentSoft, 12f, strokeColor = cAccent, strokeWidthDp = 1.2f)
                tv.setTextColor(cAccent)
                tv.typeface = Typeface.DEFAULT_BOLD
            } else {
                tv.background = roundedShape(cTrackBg, 12f)
                tv.setTextColor(cTextSecondary)
                tv.typeface = Typeface.DEFAULT
            }
        }
        val activeLabel = prefs.formatEnabledAsrLangsLabel()
        val nonCnEnSelected = enabled.any { it == "yue" || it == "ja" || it == "ko" }
        val curOpt = ImePrefs.ASR_MODEL_OPTIONS.find { it.id == prefs.asrModelTier }
        val summaryTv = langSummarySubtitleTv ?: return
        if (curOpt != null && !curOpt.supports5Langs && nonCnEnSelected && !prefs.cloudAsrEnabled) {
            summaryTv.text = "已选：$activeLabel（日语、韩语需使用 SenseVoice 或 Qwen3-ASR 多语模型）"
            summaryTv.setTextColor(cWarn)
        } else {
            summaryTv.text = "已启用：$activeLabel"
            summaryTv.setTextColor(cTextSecondary)
        }
    }

    private fun buildCollapsibleSlmDrawer(): LinearLayout {
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(18f), dp(0f), dp(18f), dp(16f))
        }
        box.addView(makeInsetDivider(noHorizontalPad = true))
        box.addView(makeSwitchItem(
            title = "启用端侧小模型语音润色",
            subtitle = "定稿时按需唤醒本地小模型结合上文修正同音词与口癖（干净短句自动免唤醒，默认关闭冗余思考链）",
            initial = prefs.tier3SlmEnabled,
            noOuterPad = true
        ) {
            prefs.tier3SlmEnabled = it
            refreshStatuses()
        })

        box.addView(makeSwitchItem(
            title = "端侧小模型异步选词消歧（实验）",
            subtitle = "拼音打字遇到多义同音词时，后台非阻塞调用本地小模型结合上下文置顶最优词",
            initial = prefs.slmContextRerankEnabled,
            noOuterPad = true
        ) {
            prefs.slmContextRerankEnabled = it
        })

        val nameInput = EditText(this).apply {
            setText(prefs.tier3ModelName)
            hint = "模型名称 (minicpm5-1b)"
            setTextColor(cTextPrimary)
            setHintTextColor(cTextSecondary)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            background = roundedShape(cTrackBg, 11f)
            setPadding(dp(12f), dp(9f), dp(12f), dp(9f))
        }
        modelNameInput = nameInput

        val presets2026 = ContextualLexiconIntelligence.SLM_PRESETS_2026
        val presetTabs = ArrayList<TextView>(presets2026.size)

        val presetHintTv = TextView(this).apply {
            setTextColor(cTextSecondary)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.6f)
            setPadding(0, dp(2f), 0, dp(8f))
        }

        fun syncPresetSelectionUi(activeModelId: String) {
            val trimmed = activeModelId.trim()
            val matchedIdx = presets2026.indexOfFirst { it.modelId.equals(trimmed, ignoreCase = true) }
            for ((i, tv) in presetTabs.withIndex()) {
                val active = (i == matchedIdx)
                tv.background = if (active) {
                    roundedShape(cActivePill, 10f, strokeColor = cAccent, strokeWidthDp = 1.25f)
                } else {
                    roundedShape(Color.TRANSPARENT, 10f)
                }
                tv.setTextColor(if (active) cAccent else cTextSecondary)
                tv.typeface = if (active) Typeface.create("sans-serif-medium", Typeface.BOLD) else Typeface.DEFAULT
            }
            if (matchedIdx >= 0) {
                val p = presets2026[matchedIdx]
                presetHintTv.text = "${p.displayTitle} · 内存 ${p.ramBudget}\n适用：${p.bestFor}"
            } else {
                val label = trimmed.ifEmpty { "minicpm5-1b" }
                presetHintTv.text = "自定义模型 ($label)\n适用：按下方填写的本地或兼容 OpenAI 接口标识调用"
            }
        }

        val presetGrid = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = roundedShape(cTrackBg, 13f)
            setPadding(dp(4f), dp(4f), dp(4f), dp(4f))
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(6f); bottomMargin = dp(6f) }
        }
        val colsPerRow = 3
        val rowCount = (presets2026.size + colsPerRow - 1) / colsPerRow
        for (r in 0 until rowCount) {
            val rowLayout = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply {
                    if (r > 0) topMargin = dp(3.5f)
                }
            }
            for (c in 0 until colsPerRow) {
                val idx = r * colsPerRow + c
                if (idx < presets2026.size) {
                    val preset = presets2026[idx]
                    val chip = TextView(this).apply {
                        text = preset.shortLabel
                        gravity = Gravity.CENTER
                        maxLines = 1
                        isSingleLine = true
                        ellipsize = TextUtils.TruncateAt.END
                        setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.0f)
                        setPadding(dp(4f), dp(8.5f), dp(4f), dp(8.5f))
                        layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                            if (c > 0) marginStart = dp(3.5f)
                        }
                        setOnClickListener {
                            prefs.tier3ModelName = preset.modelId
                            nameInput.setText(preset.modelId)
                            syncPresetSelectionUi(preset.modelId)
                            refreshStatuses()
                        }
                    }
                    presetTabs.add(chip)
                    rowLayout.addView(chip)
                } else {
                    rowLayout.addView(View(this).apply {
                        layoutParams = LinearLayout.LayoutParams(0, 1, 1f).apply {
                            if (c > 0) marginStart = dp(3.5f)
                        }
                    })
                }
            }
            presetGrid.addView(rowLayout)
        }
        syncPresetSelectionUi(prefs.tier3ModelName)

        box.addView(presetGrid)
        box.addView(presetHintTv)
        box.addView(nameInput)

        val endpointInput = EditText(this).apply {
            setText(prefs.tier3EndpointUrl)
            hint = "填写本地 OpenAI 兼容接口地址"
            setTextColor(cTextPrimary)
            setHintTextColor(cTextSecondary)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            background = roundedShape(cTrackBg, 11f)
            setPadding(dp(12f), dp(9f), dp(12f), dp(9f))
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(8f); bottomMargin = dp(10f) }
        }
        box.addView(endpointInput)

        val actRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        actRow.addView(makePillButton("保存接口配置", primary = true, weight = 1f) {
            val savedModel = nameInput.text.toString().trim().ifEmpty { "minicpm5-1b" }
            nameInput.setText(savedModel)
            prefs.tier3ModelName = savedModel
            prefs.tier3EndpointUrl = endpointInput.text.toString()
            syncPresetSelectionUi(savedModel)
            refreshStatuses()
            Toast.makeText(this, "已保存端侧小模型配置", Toast.LENGTH_SHORT).show()
        }.apply {
            (layoutParams as LinearLayout.LayoutParams).marginEnd = dp(8f)
        })
        actRow.addView(makePillButton("复制休眠启动命令", primary = false, weight = 1f) {
            val baseCmd = ContextualLexiconIntelligence.buildLlamaServerHintCommand(nameInput.text.toString())
            val cmd = "$baseCmd --sleep-idle-seconds 180"
            val cm = getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
            cm?.setPrimaryClip(ClipData.newPlainText("llama_cmd", cmd))
            Toast.makeText(this, "已复制 ${nameInput.text} 的 llama-server 启动命令", Toast.LENGTH_SHORT).show()
        })
        box.addView(actRow)
        return box
    }

    private fun onVoicePrimaryActionClicked() {
        val tier = prefs.asrModelTier
        val curOpt = ImePrefs.ASR_MODEL_OPTIONS.find { it.id == tier }
        if (voiceEngine.areModelsReady(tier)) {
            refreshStatuses()
            Toast.makeText(this, "本地完整性校验通过：${curOpt?.shortTitle ?: tier} 文件齐全可用", Toast.LENGTH_SHORT).show()
            return
        }

        modelPrimaryActionBtn?.isEnabled = false
        modelDetailTv?.text = "正在连接高速镜像与官方源…"
        SherpaVoiceEngine.downloadModelsAsync(
            context = applicationContext,
            tier = tier,
            onProgress = { msg -> mainHandler.post { modelDetailTv?.text = msg } },
            onComplete = { _, msg ->
                mainHandler.post {
                    modelPrimaryActionBtn?.isEnabled = true
                    refreshStatuses()
                    Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()
                }
            }
        )
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        refreshStatuses()
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (resultCode != RESULT_OK) return
        val uri = data?.data ?: return
        when (requestCode) {
            2101 -> {
                Thread {
                    val res = runCatching {
                        contentResolver.openOutputStream(uri)?.use { outs ->
                            LocalBackupManager.exportToStream(applicationContext, outs)
                        } ?: LocalBackupManager.BackupResult(false, "无法打开目标输出文件")
                    }.getOrElse { LocalBackupManager.BackupResult(false, "导出异常：${it.message}") }
                    mainHandler.post {
                        Toast.makeText(this@MainActivity, res.message, Toast.LENGTH_LONG).show()
                    }
                }.start()
            }
            2102 -> {
                Thread {
                    val res = runCatching {
                        contentResolver.openInputStream(uri)?.use { ins ->
                            LocalBackupManager.importFromStream(applicationContext, ins)
                        } ?: LocalBackupManager.BackupResult(false, "无法读取所选备份文件")
                    }.getOrElse { LocalBackupManager.BackupResult(false, "恢复异常：${it.message}") }
                    if (res.ok) {
                        BilingualLexiconEngine.reloadActiveFromBackup()
                    }
                    mainHandler.post {
                        Toast.makeText(this@MainActivity, res.message, Toast.LENGTH_LONG).show()
                        if (res.ok) recreate()
                    }
                }.start()
            }
        }
    }

    private fun refreshStatuses() {
        runCatching {
            val hw = prefs.detectHardwareProfile()
            hwSpecTitleTv?.text = String.format(
                "%s · %s · %.0fGB 运存 · 可用 %.1fGB",
                hw.deviceDisplayName,
                hw.socDisplayName,
                hw.totalRamGb,
                hw.freeStorageGb
            )
            hwTierBadgeTv?.text = hw.tierBadge
            hwAdviceTv?.text = hw.adviceSummary
            refreshLocalStatsCard()

            refreshLanguageChipStyles()

            val imm = getSystemService(Context.INPUT_METHOD_SERVICE) as? InputMethodManager
            val enabled = imm?.enabledInputMethodList?.any { it.packageName == packageName } == true
            val defaultIme = runCatching {
                Settings.Secure.getString(contentResolver, Settings.Secure.DEFAULT_INPUT_METHOD) ?: ""
            }.getOrDefault("")
            val isCurrent = defaultIme.startsWith("$packageName/")

            when {
                enabled && isCurrent -> {
                    statusDotView?.background = roundedShape(cSuccess, 100f)
                    imeHeadlineTv?.text = "轻言 CrispType 已就绪"
                    imeSubtitleTv?.text = "当前默认输入法 · 版本 ${resolveInstalledVersionName()}（端侧优先 · 零遥测）"
                    imeSubtitleTv?.setPadding(dp(18f), dp(3f), 0, dp(2f))
                    setupBtnRowView?.visibility = View.GONE
                }
                enabled -> {
                    statusDotView?.background = roundedShape(cAccent, 100f)
                    imeHeadlineTv?.text = "已启用，待切换为当前键盘"
                    imeSubtitleTv?.text = "点击下方「2. 切换为轻言」即可开始使用"
                    imeSubtitleTv?.setPadding(dp(18f), dp(4f), 0, dp(14f))
                    setupBtnRowView?.visibility = View.VISIBLE
                }
                else -> {
                    statusDotView?.background = roundedShape(cWarn, 100f)
                    imeHeadlineTv?.text = "欢迎使用轻言 CrispType"
                    imeSubtitleTv?.text = "首次使用请依次点击下方两个按钮启用并切换键盘"
                    imeSubtitleTv?.setPadding(dp(18f), dp(4f), 0, dp(14f))
                    setupBtnRowView?.visibility = View.VISIBLE
                }
            }

            val cloudArrow = if (cloudDrawerContainer?.visibility == View.VISIBLE) "收起" else "配置 ›"
            val cloudReady = prefs.cloudAsrEnabled && prefs.cloudAsrApiKey.isNotBlank()
            cloudStatusValueTv?.text = when {
                cloudReady -> "已开启 · $cloudArrow"
                prefs.cloudAsrEnabled -> "待填写 Key · $cloudArrow"
                else -> "未开启 · $cloudArrow"
            }
            cloudStatusValueTv?.setTextColor(if (cloudReady) cSuccess else cAccent)

            val curTier = prefs.asrModelTier
            for (ref in modelCards) {
                val selected = ref.option.id == curTier
                val ready = voiceEngine.areModelsReady(ref.option.id)
                val isRec = ref.option.id == hw.primaryRecommendId || ref.option.id == hw.secondaryRecommendId
                ref.recTagTv.visibility = if (isRec) View.VISIBLE else View.GONE
                ref.recTagTv.text = "推荐"

                ref.container.background = if (selected) {
                    roundedShape(cAccentSoft, 14f, strokeColor = cAccent, strokeWidthDp = 1.4f)
                } else {
                    roundedShape(cTrackBg, 14f, strokeColor = cCardStroke, strokeWidthDp = 0.6f)
                }
                ref.radioDot.background = if (selected) {
                    roundedShape(cAccent, 100f)
                } else {
                    roundedShape(Color.TRANSPARENT, 100f, strokeColor = cTextSecondary, strokeWidthDp = 1.3f)
                }
                ref.titleTv.setTextColor(if (selected) cAccent else cTextPrimary)
                if (ready) {
                    ref.statusPillTv.text = "已下载 ✓"
                    ref.statusPillTv.setTextColor(cSuccess)
                    ref.statusPillTv.background = roundedShape(cSuccessSoft, 100f)
                } else {
                    ref.statusPillTv.text = ref.option.sizeLabel
                    ref.statusPillTv.setTextColor(cTextSecondary)
                    ref.statusPillTv.background = roundedShape(cCardBg, 100f)
                }
            }

            val micGranted = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
            } else true

            val curOpt = ImePrefs.ASR_MODEL_OPTIONS.find { it.id == curTier } ?: ImePrefs.ASR_MODEL_OPTIONS.first()
            val modelsReady = voiceEngine.areModelsReady(curTier)
            modelMicPermBtn?.visibility = if (!micGranted) View.VISIBLE else View.GONE

            when {
                modelsReady && micGranted -> {
                    modelStatusBadgeTv?.text = "离线已就绪"
                    modelStatusBadgeTv?.setTextColor(cSuccess)
                    modelStatusBadgeTv?.background = roundedShape(cSuccessSoft, 100f)
                    modelDetailTv?.text = "当前使用：${curOpt.shortTitle} (${curOpt.sizeLabel})"
                    modelPrimaryActionBtn?.text = "本地校验"
                    modelPrimaryActionBtn?.background = roundedShape(cTrackBg, 100f)
                    modelPrimaryActionBtn?.setTextColor(cTextSecondary)
                }
                modelsReady && !micGranted -> {
                    modelStatusBadgeTv?.text = "已下载 · 待授权录音"
                    modelStatusBadgeTv?.setTextColor(cWarn)
                    modelStatusBadgeTv?.background = roundedShape(cWarnSoft, 100f)
                    modelDetailTv?.text = "${curOpt.shortTitle} 已就绪，授权麦克风后即可离线听写"
                    modelPrimaryActionBtn?.text = "本地校验"
                    modelPrimaryActionBtn?.background = roundedShape(cTrackBg, 100f)
                    modelPrimaryActionBtn?.setTextColor(cTextSecondary)
                }
                else -> {
                    modelStatusBadgeTv?.text = "待下载 ${curOpt.sizeLabel}"
                    modelStatusBadgeTv?.setTextColor(cAccent)
                    modelStatusBadgeTv?.background = roundedShape(cAccentSoft, 100f)
                    modelDetailTv?.text = "已选择：${curOpt.shortTitle}（约 ${curOpt.sizeLabel}，支持先下载后授权录音）"
                    modelPrimaryActionBtn?.text = "下载 ${curOpt.sizeLabel}"
                    modelPrimaryActionBtn?.background = roundedShape(cAccent, 100f)
                    modelPrimaryActionBtn?.setTextColor(Color.WHITE)
                }
            }

            learningSummaryTv?.text = BilingualLexiconEngine.getUserLearningSummary(this)
            val (hasOverlay, lexDesc) = BilingualLexiconEngine.getOverlayStatus(this)
            lexiconSubtitleTv?.text = lexDesc
            lexiconResetBtn?.visibility = if (hasOverlay) View.VISIBLE else View.GONE

            val openArrow = if (slmDrawerContainer?.visibility == View.VISIBLE) "收起" else "展开 ›"
            slmSummaryValueTv?.text = if (prefs.tier3SlmEnabled) "${prefs.tier3ModelName} · $openArrow" else "未启用 · $openArrow"
        }
    }

    private fun buildLocalStatsAndPrivacyCard(): View {
        val card = makeGroupCard()
        val inner = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16f), dp(15f), dp(16f), dp(15f))
        }

        val headRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(2f), 0, dp(2f), dp(12f))
        }
        headRow.addView(TextView(this).apply {
            text = "端侧处理与本地统计"
            setTextColor(cTextPrimary)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        })
        statsProvenanceBadgeTv = TextView(this).apply {
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
            typeface = Typeface.DEFAULT_BOLD
            setPadding(dp(9f), dp(3.5f), dp(9f), dp(3.5f))
        }
        headRow.addView(statsProvenanceBadgeTv)
        inner.addView(headRow)

        fun makeStatTile(label: String): Triple<LinearLayout, TextView, TextView> {
            val tile = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                background = roundedShape(cTrackBg, 14f)
                setPadding(dp(13f), dp(11f), dp(13f), dp(11f))
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            }
            tile.addView(TextView(this).apply {
                text = label
                setTextColor(cTextSecondary)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
            })
            val bigVal = TextView(this).apply {
                setTextColor(cTextPrimary)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 19f)
                typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
                setPadding(0, dp(3f), 0, dp(2f))
            }
            val subVal = TextView(this).apply {
                setTextColor(cTextSecondary)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
            }
            tile.addView(bigVal)
            tile.addView(subVal)
            return Triple(tile, bigVal, subVal)
        }

        val gridRow1 = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(8f) }
        }
        val (vTile, vCount, vSub) = makeStatTile("语音输入")
        (vTile.layoutParams as LinearLayout.LayoutParams).marginEnd = dp(8f)
        statsVoiceCountTv = vCount
        statsVoiceSubTv = vSub

        val (vsTile, vsSpeed, vsSub) = makeStatTile("语音平均速度")
        statsVoiceSpeedTv = vsSpeed
        statsVoiceDurSubTv = vsSub
        gridRow1.addView(vTile)
        gridRow1.addView(vsTile)
        inner.addView(gridRow1)

        val gridRow2 = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(14f) }
        }
        val (tTile, tCount, tSub) = makeStatTile("键盘打字")
        (tTile.layoutParams as LinearLayout.LayoutParams).marginEnd = dp(8f)
        statsTypingCountTv = tCount
        statsTypingSpeedSubTv = tSub

        val (dTile, dCount, dSub) = makeStatTile("本机端侧完成")
        statsOnDeviceCountTv = dCount
        statsExternalSubTv = dSub
        gridRow2.addView(tTile)
        gridRow2.addView(dTile)
        inner.addView(gridRow2)

        val langTitleRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(2f), 0, dp(2f), dp(6f))
        }
        langTitleRow.addView(TextView(this).apply {
            text = "中英输入占比"
            setTextColor(cTextPrimary)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        })
        langTitleRow.addView(TextView(this).apply {
            text = "仅统计于本机沙箱"
            setTextColor(cTextSecondary)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
        })
        inner.addView(langTitleRow)

        statsLangBarView = LanguageShareBarView(this).apply {
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(9f))
        }
        inner.addView(statsLangBarView)

        statsLangDetailTv = TextView(this).apply {
            setTextColor(cTextSecondary)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
            setPadding(dp(2f), dp(6f), dp(2f), dp(12f))
        }
        inner.addView(statsLangDetailTv)

        inner.addView(makeInsetDivider(noHorizontalPad = true))

        inner.addView(TextView(this).apply {
            text = "数据去向实时清单"
            setTextColor(cTextPrimary)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
            setPadding(dp(2f), dp(12f), dp(2f), dp(6f))
        })

        fun makeFlowRow(label: String, initialValue: String): TextView {
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(2f), dp(4f), dp(2f), dp(4f))
            }
            row.addView(TextView(this).apply {
                text = label
                setTextColor(cTextSecondary)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
                layoutParams = LinearLayout.LayoutParams(dp(96f), ViewGroup.LayoutParams.WRAP_CONTENT)
            })
            val valTv = TextView(this).apply {
                text = initialValue
                setTextColor(cTextPrimary)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            }
            row.addView(valTv)
            inner.addView(row)
            return valTv
        }

        makeFlowRow("打字与上下文", "100% 留存本机沙箱，密码与无痕框自动跳过上下文")
        statsFlowVoiceValTv = makeFlowRow("语音音频流", "100% 本机离线推理，无任何音频外发")
        statsFlowPolishValTv = makeFlowRow("润色与词库", "本机规则净音；词表与模型仅从公开源单向下载")

        val footRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.END or Gravity.CENTER_VERTICAL
            setPadding(0, dp(10f), 0, 0)
        }
        footRow.addView(makeSmallCapsuleButton("清空本地统计", filled = false) {
            LocalInputStats.clearAll(this)
            refreshLocalStatsCard()
            Toast.makeText(this, "已清空本地输入统计记录", Toast.LENGTH_SHORT).show()
        })
        inner.addView(footRow)

        card.addView(inner)
        return card
    }

    private fun refreshLocalStatsCard() {
        val snap = LocalInputStats.readSnapshot(this)
        val cloudVoiceActive = prefs.cloudAsrEnabled && prefs.cloudAsrApiKey.isNotBlank()
        val remotePolishActive = prefs.tier3SlmEnabled && !LocalInputStats.isLoopbackUrl(prefs.tier3EndpointUrl)

        if (snap.externalApiUnits == 0L && !cloudVoiceActive && !remotePolishActive) {
            statsProvenanceBadgeTv?.text = "100% 本机处理 · 0 字外发"
            statsProvenanceBadgeTv?.setTextColor(cSuccess)
            statsProvenanceBadgeTv?.background = roundedShape(cSuccessSoft, 100f)
        } else {
            statsProvenanceBadgeTv?.text = "本机 ${snap.onDeviceSharePct}% · 自配接口 ${100 - snap.onDeviceSharePct}%"
            statsProvenanceBadgeTv?.setTextColor(cAccent)
            statsProvenanceBadgeTv?.background = roundedShape(cAccentSoft, 100f)
        }

        statsVoiceCountTv?.text = String.format("%,d 字", snap.voiceUnits)
        statsVoiceSubTv?.text = if (snap.voiceSessions > 0L) {
            String.format("累计 %,d 次语音收音", snap.voiceSessions)
        } else {
            "长按空格即可离线听写"
        }

        statsVoiceSpeedTv?.text = if (snap.voiceSpeedPerMin > 0) "${snap.voiceSpeedPerMin} 字/分" else "— 字/分"
        statsVoiceDurSubTv?.text = if (snap.voiceDurationMs > 0L) {
            "累计收音 ${LocalInputStats.formatDurationBrief(snap.voiceDurationMs)}"
        } else {
            "说话后自动测算语速"
        }

        statsTypingCountTv?.text = String.format("%,d 字", snap.typingUnits)
        statsTypingSpeedSubTv?.text = if (snap.typingSpeedPerMin > 0) {
            "活跃均速 ${snap.typingSpeedPerMin} 字/分"
        } else {
            "打字后自动测算均速"
        }

        statsOnDeviceCountTv?.text = String.format("%,d 字", snap.onDeviceUnits)
        statsExternalSubTv?.text = if (snap.externalApiUnits > 0L) {
            String.format("自配接口处理 %,d 字", snap.externalApiUnits)
        } else {
            "外部接口处理 0 字"
        }

        val hasLangData = (snap.cnChars + snap.enWords + snap.enLetters) > 0L
        statsLangBarView?.apply {
            cnPct = snap.cnSharePct
            enPct = snap.enSharePct
            hasData = hasLangData
            invalidate()
        }
        statsLangDetailTv?.text = if (hasLangData) {
            String.format(
                "中文 %d%%（%,d 字） · 英文 %d%%（%,d 词 / %,d 字母） · 数字与符号 %,d",
                snap.cnSharePct, snap.cnChars,
                snap.enSharePct, snap.enWords, snap.enLetters,
                snap.otherChars
            )
        } else {
            "暂无输入记录 · 开始打字或语音输入后自动统计中英文占比"
        }

        val curOpt = ImePrefs.ASR_MODEL_OPTIONS.find { it.id == prefs.asrModelTier }
        statsFlowVoiceValTv?.text = if (cloudVoiceActive) {
            val host = LocalInputStats.extractHost(prefs.cloudAsrEndpoint).ifEmpty { "自配云端域名" }
            "直连自配接口 $host（无第三方中转，断网自动回退本机）"
        } else {
            "100% 本机离线推理（${curOpt?.shortTitle ?: "本地模型"}），0 音频出本机"
        }

        statsFlowPolishValTv?.text = when {
            !prefs.tier3SlmEnabled -> "本机规则净音；词库与模型仅从公开源单向下载"
            LocalInputStats.isLoopbackUrl(prefs.tier3EndpointUrl) -> "本机回环 127.0.0.1（${prefs.tier3ModelName}），零文本外发"
            else -> {
                val host = LocalInputStats.extractHost(prefs.tier3EndpointUrl).ifEmpty { "自配接口" }
                "直连自配润色接口 $host（无第三方中转）"
            }
        }
    }

    private fun makeSectionHeader(title: String): TextView =
        TextView(this).apply {
            text = title
            setTextColor(cTextSection)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
            setPadding(dp(12f), dp(14f), dp(12f), dp(7f))
        }

    private fun makeGroupCard(): LinearLayout =
        LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = roundedShape(cCardBg, 22f, strokeColor = cCardStroke, strokeWidthDp = 0.8f)
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(4f) }
        }

    private fun makeInsetDivider(noHorizontalPad: Boolean = false): View =
        LinearLayout(this).apply {
            setPadding(if (noHorizontalPad) 0 else dp(18f), 0, if (noHorizontalPad) 0 else dp(18f), 0)
            addView(View(this@MainActivity).apply {
                setBackgroundColor(cDivider)
                layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, maxOf(1, dp(0.7f)))
            })
        }

    private fun makeSwitchItem(
        title: String,
        subtitle: String,
        initial: Boolean,
        noOuterPad: Boolean = false,
        onToggle: (Boolean) -> Unit
    ): View {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            val hPad = if (noOuterPad) 0 else dp(18f)
            setPadding(hPad, dp(14f), hPad, dp(14f))
        }
        val textCol = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginEnd = dp(12f)
            }
        }
        textCol.addView(TextView(this).apply {
            text = title
            setTextColor(cTextPrimary)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        })
        textCol.addView(TextView(this).apply {
            text = subtitle
            setTextColor(cTextSecondary)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            setPadding(0, dp(2.5f), 0, 0)
        })
        row.addView(textCol)

        val toggleView = HyperOsToggleView(this, initial, onToggle).apply {
            layoutParams = LinearLayout.LayoutParams(dp(46f), dp(26f))
        }
        row.addView(toggleView)
        row.setOnClickListener { toggleView.toggle() }
        return row
    }

    private fun makeSegmentedControl(options: List<String>, selectedIndex: Int, onSelect: (Int) -> Unit): View {
        val track = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            background = roundedShape(cTrackBg, 13f)
            setPadding(dp(3.5f), dp(3.5f), dp(3.5f), dp(3.5f))
        }
        val tabs = ArrayList<TextView>(options.size)

        fun applySelection(activeIdx: Int) {
            for ((i, tv) in tabs.withIndex()) {
                val active = i == activeIdx
                tv.background = if (active) {
                    roundedShape(cActivePill, 10f, strokeColor = cCardStroke, strokeWidthDp = if (isDark) 0f else 0.5f)
                } else null
                tv.setTextColor(if (active) cTextPrimary else cTextSecondary)
                tv.typeface = if (active) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
            }
        }

        for ((idx, label) in options.withIndex()) {
            val tab = TextView(this).apply {
                text = label
                gravity = Gravity.CENTER
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.8f)
                setPadding(dp(5f), dp(8f), dp(5f), dp(8f))
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                setOnClickListener {
                    applySelection(idx)
                    onSelect(idx)
                }
            }
            tabs.add(tab)
            track.addView(tab)
        }
        applySelection(selectedIndex.coerceIn(0, options.lastIndex.coerceAtLeast(0)))
        return track
    }

    private fun makePillButton(label: String, primary: Boolean, weight: Float, onClick: () -> Unit): TextView =
        TextView(this).apply {
            text = label
            gravity = Gravity.CENTER
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
            setTextColor(if (primary) Color.WHITE else cAccent)
            background = roundedShape(if (primary) cAccent else cAccentSoft, 14f)
            setPadding(dp(14f), dp(11f), dp(14f), dp(11f))
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, weight)
            setOnClickListener { onClick() }
        }

    private fun makeSmallCapsuleButton(label: String, filled: Boolean, onClick: () -> Unit): TextView =
        TextView(this).apply {
            text = label
            gravity = Gravity.CENTER
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(if (filled) Color.WHITE else cAccent)
            background = roundedShape(if (filled) cAccent else cAccentSoft, 100f)
            setPadding(dp(13f), dp(6.5f), dp(13f), dp(6.5f))
            setOnClickListener { onClick() }
        }

    private fun resolveInstalledVersionName(): String =
        runCatching {
            @Suppress("DEPRECATION")
            packageManager.getPackageInfo(packageName, 0).versionName?.takeIf { it.isNotBlank() }
        }.getOrNull() ?: "2.6.1"
}
