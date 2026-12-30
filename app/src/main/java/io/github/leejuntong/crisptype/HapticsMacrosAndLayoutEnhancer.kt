// SPDX-License-Identifier: LicenseRef-MITNC-1.1
// Rights-Reserved: TDM reserved under EU 2019/790 Art. 4(3) and global equivalents; see LICENSE.

package io.github.leejuntong.crisptype

import android.content.Context
import android.icu.util.ChineseCalendar
import android.os.Build
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import android.text.InputType
import android.util.TypedValue
import android.view.HapticFeedbackConstants
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import android.widget.LinearLayout
import java.math.BigDecimal
import java.math.MathContext
import java.math.RoundingMode
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import java.util.concurrent.Executors
import kotlin.math.pow

object LinearMotorHaptics {
    const val TIER_OFF = 0
    const val TIER_SOFT = 1
    const val TIER_STANDARD = 2
    const val TIER_STRONG = 3

    private const val SCALE_SOFT = 0.42f
    private const val SCALE_STANDARD = 0.72f
    private const val SCALE_STRONG = 1.0f

    enum class HapticKind {
        KEY_TAP,
        CURSOR_TICK,
        ACTION_STRONG,
        VOICE_START
    }

    private val hapticExecutor = Executors.newSingleThreadExecutor { runnable ->
        Thread(runnable, "crisptype-haptics").apply { isDaemon = true }
    }

    @Volatile
    private var cachedVibrator: Vibrator? = null

    @Volatile
    private var initialized = false

    @Volatile
    private var supportsPrimitiveTick = false

    @Volatile
    private var supportsPrimitiveClick = false

    fun tierLabel(tier: Int): String = when (tier.coerceIn(TIER_OFF, TIER_STRONG)) {
        TIER_OFF -> "关闭"
        TIER_SOFT -> "轻柔"
        TIER_STANDARD -> "清脆标准"
        TIER_STRONG -> "强劲"
        else -> "清脆标准"
    }

    fun init(context: Context) {
        if (initialized) return
        synchronized(this) {
            if (initialized) return
            val appCtx = context.applicationContext ?: context
            try {
                val vib: Vibrator? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                    (appCtx.getSystemService(Context.VIBRATOR_MANAGER_SERVICE) as? VibratorManager)?.defaultVibrator
                } else {
                    @Suppress("DEPRECATION")
                    appCtx.getSystemService(Context.VIBRATOR_SERVICE) as? Vibrator
                }
                if (vib != null && vib.hasVibrator()) {
                    cachedVibrator = vib
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                        supportsPrimitiveTick = runCatching {
                            vib.areAllPrimitivesSupported(VibrationEffect.Composition.PRIMITIVE_TICK)
                        }.getOrDefault(false)
                        supportsPrimitiveClick = runCatching {
                            vib.areAllPrimitivesSupported(VibrationEffect.Composition.PRIMITIVE_CLICK)
                        }.getOrDefault(false)
                    }
                }
            } catch (_: Throwable) {
                cachedVibrator = null
            } finally {
                initialized = true
            }
        }
    }

    fun perform(context: Context, view: View?, kind: HapticKind, tier: Int) {
        val clampedTier = tier.coerceIn(TIER_OFF, TIER_STRONG)
        if (clampedTier == TIER_OFF) return

        if (clampedTier == TIER_STANDARD && view != null) {
            val constant = resolveHapticConstant(kind)
            val performed = runCatching {
                view.performHapticFeedback(constant, HapticFeedbackConstants.FLAG_IGNORE_VIEW_SETTING)
            }.getOrDefault(false)
            if (performed) return
        }

        if (!initialized) init(context)
        val vib = cachedVibrator ?: return
        val effect = buildScaledEffect(kind, clampedTier) ?: return
        hapticExecutor.execute {
            try {
                vib.vibrate(effect)
            } catch (_: Throwable) {
            }
        }
    }

    private fun resolveHapticConstant(kind: HapticKind): Int = when (kind) {
        HapticKind.KEY_TAP ->
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1) HapticFeedbackConstants.KEYBOARD_PRESS
            else HapticFeedbackConstants.KEYBOARD_TAP
        HapticKind.CURSOR_TICK ->
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1) HapticFeedbackConstants.TEXT_HANDLE_MOVE
            else HapticFeedbackConstants.CLOCK_TICK
        HapticKind.ACTION_STRONG -> HapticFeedbackConstants.LONG_PRESS
        HapticKind.VOICE_START ->
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) HapticFeedbackConstants.CONFIRM
            else HapticFeedbackConstants.LONG_PRESS
    }

    private fun buildScaledEffect(kind: HapticKind, tier: Int): VibrationEffect? {
        val baseScale = when (tier) {
            TIER_SOFT -> SCALE_SOFT
            TIER_STRONG -> SCALE_STRONG
            else -> SCALE_STANDARD
        }
        val isStrong = (kind == HapticKind.ACTION_STRONG || kind == HapticKind.VOICE_START)

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            if (isStrong && supportsPrimitiveClick) {
                return runCatching {
                    VibrationEffect.startComposition()
                        .addPrimitive(VibrationEffect.Composition.PRIMITIVE_CLICK, baseScale.coerceIn(0.15f, 1.0f))
                        .compose()
                }.getOrNull()
            }
            if (!isStrong && supportsPrimitiveTick) {
                val mult = if (kind == HapticKind.CURSOR_TICK) 0.85f else 1.0f
                return runCatching {
                    VibrationEffect.startComposition()
                        .addPrimitive(VibrationEffect.Composition.PRIMITIVE_TICK, (baseScale * mult).coerceIn(0.15f, 1.0f))
                        .compose()
                }.getOrNull()
            }
        }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val effectId = when {
                kind == HapticKind.CURSOR_TICK -> VibrationEffect.EFFECT_TICK
                isStrong -> if (tier == TIER_SOFT) VibrationEffect.EFFECT_CLICK else VibrationEffect.EFFECT_HEAVY_CLICK
                tier == TIER_STRONG -> VibrationEffect.EFFECT_CLICK
                else -> VibrationEffect.EFFECT_TICK
            }
            return runCatching { VibrationEffect.createPredefined(effectId) }.getOrNull()
        }

        val durationMs = if (isStrong) 13L else if (kind == HapticKind.CURSOR_TICK) 5L else 8L
        val amplitude = if (tier == TIER_SOFT) 80 else if (tier == TIER_STRONG) 245 else 145
        return runCatching { VibrationEffect.createOneShot(durationMs, amplitude) }.getOrNull()
    }
}

object DynamicCandidateMacros {

    data class MacroCandidate(val text: String, val badgeHint: String, val insertRank: Int)

    private val HEAVENLY_STEMS = arrayOf("甲", "乙", "丙", "丁", "戊", "己", "庚", "辛", "壬", "癸")
    private val EARTHLY_BRANCHES = arrayOf("子", "丑", "寅", "卯", "辰", "巳", "午", "未", "申", "酉", "戌", "亥")
    private val LUNAR_MONTH_NAMES = arrayOf("正月", "二月", "三月", "四月", "五月", "六月", "七月", "八月", "九月", "十月", "冬月", "腊月")
    private val LUNAR_MONTH_NUMERIC = arrayOf("一月", "二月", "三月", "四月", "五月", "六月", "七月", "八月", "九月", "十月", "十一月", "十二月")
    private val LUNAR_DAY_NAMES = arrayOf(
        "初一", "初二", "初三", "初四", "初五", "初六", "初七", "初八", "初九", "初十",
        "十一", "十二", "十三", "十四", "十五", "十六", "十七", "十八", "十九", "二十",
        "廿一", "廿二", "廿三", "廿四", "廿五", "廿六", "廿七", "廿八", "廿九", "三十"
    )
    private val WEEKDAY_CN = arrayOf("日", "一", "二", "三", "四", "五", "六")
    private val MATH_OPERATOR_SET = charArrayOf('+', '-', '*', '/', '%', '^')

    fun resolveTriggerMacros(rawInput: String): List<MacroCandidate> =
        resolveTriggerMacrosAt(rawInput, System.currentTimeMillis(), TimeZone.getDefault())

    internal fun resolveTriggerMacrosAt(rawInput: String, nowMillis: Long, timeZone: TimeZone): List<MacroCandidate> {
        val trimmed = rawInput.trim()
        if (trimmed.isEmpty()) return emptyList()

        if (trimmed.length >= 4 && (trimmed[0] == '=' || trimmed[0] == 'v' || trimmed[0] == 'V')) {
            val expr = trimmed.substring(1).trim()
            if (looksLikeMathExpression(expr)) {
                val res = evaluateSafeMath(expr)
                val formatted = if (res != null) formatCleanNumber(res) else null
                if (formatted != null) {
                    return listOf(
                        MacroCandidate(formatted, "计算", 0),
                        MacroCandidate("$expr=$formatted", "算式", 1)
                    )
                }
            }
        }

        val key = trimmed.replace("'", "").lowercase(Locale.ROOT)
        val cal = Calendar.getInstance(timeZone).apply { timeInMillis = nowMillis }
        val dateObj = Date(nowMillis)

        return when (key) {
            "rq", "date" -> listOf(
                MacroCandidate(formatWithTz("yyyy-MM-dd", dateObj, timeZone), "日期", 2),
                MacroCandidate(formatWithTz("yyyy年MM月dd日", dateObj, timeZone), "日期", 3),
                MacroCandidate(formatWithTz("yyyy/MM/dd", dateObj, timeZone), "日期", 4)
            )
            "sj", "time" -> listOf(
                MacroCandidate(formatWithTz("HH:mm", dateObj, timeZone), "时间", 2),
                MacroCandidate(formatWithTz("HH:mm:ss", dateObj, timeZone), "时间", 3)
            )
            "xq" -> {
                val cnChar = WEEKDAY_CN[(cal.get(Calendar.DAY_OF_WEEK) - 1).coerceIn(0, 6)]
                listOf(
                    MacroCandidate("星期$cnChar", "星期", 2),
                    MacroCandidate("周$cnChar", "星期", 3)
                )
            }
            "dt" -> listOf(MacroCandidate(formatWithTz("yyyy-MM-dd HH:mm", dateObj, timeZone), "日期时间", 2))
            "ts" -> listOf(MacroCandidate((nowMillis / 1000L).toString(), "时间戳", 2))
            "nl", "lunar" -> resolveLunarCandidates(nowMillis, timeZone)
            else -> EmojiAndKaomojiSuite.resolveShortcutCandidates(key)
        }
    }

    private fun formatWithTz(pattern: String, date: Date, timeZone: TimeZone): String {
        val sdf = SimpleDateFormat(pattern, Locale.ROOT)
        sdf.timeZone = timeZone
        return sdf.format(date)
    }

    private fun resolveLunarCandidates(nowMillis: Long, timeZone: TimeZone): List<MacroCandidate> = try {
        val lunar = ChineseCalendar(android.icu.util.TimeZone.getTimeZone(timeZone.id)).apply {
            this.timeInMillis = nowMillis
        }
        val cycleYear = lunar.get(android.icu.util.Calendar.YEAR)
        val monthIndex = lunar.get(android.icu.util.Calendar.MONTH).coerceIn(0, 11)
        val isLeap = lunar.get(android.icu.util.Calendar.IS_LEAP_MONTH) == 1
        val dayIndex = (lunar.get(android.icu.util.Calendar.DAY_OF_MONTH) - 1).coerceIn(0, 29)
        val yIdx = (cycleYear - 1).mod(60)
        val leapPrefix = if (isLeap) "闰" else ""
        listOf(
            MacroCandidate("农历${HEAVENLY_STEMS[yIdx % 10]}${EARTHLY_BRANCHES[yIdx % 12]}年${leapPrefix}${LUNAR_MONTH_NAMES[monthIndex]}${LUNAR_DAY_NAMES[dayIndex]}", "农历", 2),
            MacroCandidate("农历${leapPrefix}${LUNAR_MONTH_NUMERIC[monthIndex]}${LUNAR_DAY_NAMES[dayIndex]}", "农历", 3)
        )
    } catch (_: Throwable) {
        emptyList()
    }

    private fun looksLikeMathExpression(expr: String): Boolean {
        if (expr.length !in 3..96) return false
        val first = expr[0]
        if (!first.isDigit() && first != '(' && first != '-' && first != '+' && first != '.') return false
        var hasDigit = false
        var hasBinaryOp = false
        for (i in expr.indices) {
            val ch = expr[i]
            when {
                ch.isDigit() -> hasDigit = true
                ch in MATH_OPERATOR_SET -> if (i > 0 && expr[i - 1] != '(' && expr[i - 1] !in MATH_OPERATOR_SET) hasBinaryOp = true
                ch == '(' || ch == ')' || ch == '.' || ch == ' ' -> Unit
                else -> return false
            }
        }
        return hasDigit && hasBinaryOp
    }

    fun evaluateSafeMath(rawExpr: String): Double? {
        if (rawExpr.length > 96) return null
        val compact = rawExpr.replace(" ", "")
        if (compact.isEmpty()) return null
        val parser = SafeMathParser(compact)
        return try {
            val v = parser.parseExpression()
            if (!parser.isAtEnd() || v.isNaN() || v.isInfinite()) null else v
        } catch (_: Throwable) {
            null
        }
    }

    fun formatCleanNumber(value: Double): String? {
        if (value.isNaN() || value.isInfinite()) return null
        val norm = if (value == 0.0) 0.0 else value
        return try {
            val plain = BigDecimal.valueOf(norm)
                .round(MathContext(10, RoundingMode.HALF_UP))
                .stripTrailingZeros()
                .toPlainString()
            if (plain == "-0") "0" else plain
        } catch (_: Throwable) {
            null
        }
    }

    private class SafeMathParser(private val s: String) {
        private var pos = 0
        private var depth = 0

        fun isAtEnd(): Boolean = pos >= s.length
        private fun peek(): Char = if (pos < s.length) s[pos] else '\u0000'
        private fun consume(): Char = s[pos++]

        fun parseExpression(): Double {
            var left = parseTerm()
            while (pos < s.length) {
                val op = peek()
                if (op != '+' && op != '-') break
                consume()
                val right = parseTerm()
                left = if (op == '+') left + right else left - right
            }
            return left
        }

        private fun parseTerm(): Double {
            var left = parsePower()
            while (pos < s.length) {
                val op = peek()
                if (op != '*' && op != '/' && op != '%') break
                consume()
                val right = parsePower()
                left = when (op) {
                    '*' -> left * right
                    '/' -> {
                        if (right == 0.0) throw ArithmeticException("div0")
                        left / right
                    }
                    else -> {
                        if (right == 0.0) throw ArithmeticException("mod0")
                        left % right
                    }
                }
            }
            return left
        }

        private fun parsePower(): Double {
            val base = parseUnary()
            if (pos < s.length && peek() == '^') {
                consume()
                val exp = parsePower()
                return base.pow(exp)
            }
            return base
        }

        private fun parseUnary(): Double {
            if (++depth > 48) throw IllegalStateException("depth")
            try {
                return when (peek()) {
                    '+' -> { consume(); parseUnary() }
                    '-' -> { consume(); -parseUnary() }
                    else -> parsePrimary()
                }
            } finally {
                depth--
            }
        }

        private fun parsePrimary(): Double {
            if (peek() == '(') {
                consume()
                val inside = parseExpression()
                if (peek() != ')') throw IllegalArgumentException("paren")
                consume()
                return inside
            }
            val start = pos
            var hasDot = false
            while (pos < s.length) {
                val c = s[pos]
                if (c.isDigit()) {
                    pos++
                } else if (c == '.' && !hasDot) {
                    hasDot = true
                    pos++
                } else {
                    break
                }
            }
            if (pos == start) throw IllegalArgumentException("num")
            return s.substring(start, pos).toDouble()
        }
    }

    private val WORD_TO_EMOJI: Map<String, String> = mapOf(
        "开心" to "😊", "高兴" to "😄", "快乐" to "🥳", "哈哈" to "😂", "哈哈哈" to "🤣",
        "笑死" to "🤣", "微笑" to "🙂", "可爱" to "🥰", "喜欢" to "❤️", "爱你" to "❤️",
        "爱心" to "❤️", "比心" to "🫶", "抱抱" to "🫂", "亲亲" to "😘", "害羞" to "☺️",
        "哭" to "😭", "大哭" to "😭", "难过" to "😢", "伤心" to "💔", "委屈" to "🥺",
        "无语" to "😅", "尴尬" to "😅", "流汗" to "💦", "生气" to "😠", "愤怒" to "😡",
        "震惊" to "😱", "惊讶" to "😮", "害怕" to "😨", "困" to "🥱", "睡觉" to "😴",
        "晚安" to "🌙", "早安" to "☀️", "早上好" to "☀️", "月亮" to "🌙", "太阳" to "☀️",
        "星星" to "✨", "闪耀" to "✨", "彩虹" to "🌈", "下雨" to "🌧️", "下雪" to "❄️",
        "闪电" to "⚡", "火" to "🔥", "火爆" to "🔥", "点赞" to "👍", "赞" to "👍",
        "厉害" to "👍", "棒" to "👍", "强" to "💪", "加油" to "💪", "冲" to "🚀",
        "火箭" to "🚀", "起飞" to "🛫", "牛" to "🐂", "鼓掌" to "👏", "握手" to "🤝",
        "好的" to "👌", "收到" to "👌", "没问题" to "✅", "完成" to "✅", "搞定" to "✅",
        "正确" to "✅", "错误" to "❌", "警告" to "⚠️", "注意" to "⚠️", "疑问" to "❓",
        "思考" to "🤔", "想想" to "🤔", "谢谢" to "🙏", "感谢" to "🙏", "拜托" to "🙏",
        "庆祝" to "🎉", "恭喜" to "🎉", "撒花" to "🎉", "生日" to "🎂", "蛋糕" to "🍰",
        "红包" to "🧧", "发财" to "💰", "钱" to "💰", "礼物" to "🎁", "干杯" to "🍻",
        "啤酒" to "🍺", "咖啡" to "☕", "奶茶" to "🧋", "喝茶" to "🍵", "吃饭" to "🍚",
        "火锅" to "🍲", "拉面" to "🍜", "汉堡" to "🍔", "披萨" to "🍕", "苹果" to "🍎",
        "西瓜" to "🍉", "草莓" to "🍓", "猫" to "🐱", "猫咪" to "🐱", "狗" to "🐶",
        "狗狗" to "🐶", "熊猫" to "🐼", "兔子" to "🐰", "手机" to "📱", "电脑" to "💻",
        "键盘" to "⌨️", "代码" to "💻", "相机" to "📷", "拍照" to "📸", "音乐" to "🎵",
        "唱歌" to "🎤", "电影" to "🎬", "游戏" to "🎮", "读书" to "📚", "学习" to "📖",
        "工作" to "💼", "开会" to "📅", "飞机" to "✈️", "旅行" to "🧳", "汽车" to "🚗",
        "地铁" to "🚇", "医院" to "🏥", "吃药" to "💊", "运动" to "🏃", "篮球" to "🏀",
        "足球" to "⚽", "游泳" to "🏊", "钥匙" to "🔑", "锁" to "🔒", "安全" to "🛡️",
        "bug" to "🐛", "测试" to "🧪", "搜索" to "🔍", "链接" to "🔗", "文件夹" to "📁"
    )

    fun decorateWithExpressions(topWord: String): List<String> {
        val rich = EmojiAndKaomojiSuite.lookupInlineDecorations(topWord)
        if (rich.isNotEmpty()) return rich
        val fallback = WORD_TO_EMOJI[topWord.trim().lowercase(Locale.ROOT)] ?: WORD_TO_EMOJI[topWord.trim()]
        return if (fallback != null) listOf(fallback) else emptyList()
    }

    fun decorateWithEmoji(topWord: String): String? = decorateWithExpressions(topWord).firstOrNull()
}

object SmartQuoteAndContextHelper {

    data class EditorSessionPolicy(
        val isIncognitoNoLearning: Boolean,
        val preferInitialEnglishMode: Boolean
    )

    private val TERMINAL_AND_CODE_PACKAGES = setOf(
        "com.termux",
        "com.termux.x11",
        "com.sonelli.juicessh",
        "org.connectbot",
        "com.server.auditor.ssh.client",
        "moe.shizuku.privileged.api",
        "io.github.rosemoe.sora",
        "com.foxdebug.acode",
        "com.spck"
    )

    fun resolveNextChineseDoubleQuote(beforeCursor: CharSequence?): String {
        if (beforeCursor.isNullOrEmpty()) return "“"
        val start = (beforeCursor.length - 120).coerceAtLeast(0)
        var openBalance = 0
        for (i in start until beforeCursor.length) {
            when (beforeCursor[i]) {
                '“' -> openBalance++
                '”' -> if (openBalance > 0) openBalance--
            }
        }
        return if (openBalance > 0) "”" else "“"
    }

    fun resolveNextChineseSingleQuote(beforeCursor: CharSequence?): String {
        if (beforeCursor.isNullOrEmpty()) return "‘"
        val start = (beforeCursor.length - 120).coerceAtLeast(0)
        var openBalance = 0
        for (i in start until beforeCursor.length) {
            when (beforeCursor[i]) {
                '‘' -> openBalance++
                '’' -> if (openBalance > 0) openBalance--
            }
        }
        return if (openBalance > 0) "’" else "‘"
    }

    fun evaluateEditorInfo(info: EditorInfo?): EditorSessionPolicy {
        if (info == null) return EditorSessionPolicy(isIncognitoNoLearning = false, preferInitialEnglishMode = false)
        val imeOpts = info.imeOptions
        val noPersonalized = (imeOpts and EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING) != 0

        val inputType = info.inputType
        val cls = inputType and InputType.TYPE_MASK_CLASS
        val variation = inputType and InputType.TYPE_MASK_VARIATION

        val isPassword = (cls == InputType.TYPE_CLASS_TEXT && (
            variation == InputType.TYPE_TEXT_VARIATION_PASSWORD ||
                variation == InputType.TYPE_TEXT_VARIATION_WEB_PASSWORD ||
                variation == InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD
            )) || (cls == InputType.TYPE_CLASS_NUMBER && variation == InputType.TYPE_NUMBER_VARIATION_PASSWORD)

        val isUriOrEmail = cls == InputType.TYPE_CLASS_TEXT && (
            variation == InputType.TYPE_TEXT_VARIATION_URI ||
                variation == InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS ||
                variation == InputType.TYPE_TEXT_VARIATION_WEB_EMAIL_ADDRESS
            )

        val pkg = info.packageName.orEmpty().lowercase(Locale.ROOT)
        val isTerminalPkg = pkg in TERMINAL_AND_CODE_PACKAGES || pkg.contains("ssh") || pkg.contains("termux")

        return EditorSessionPolicy(
            isIncognitoNoLearning = noPersonalized || isPassword,
            preferInitialEnglishMode = isPassword || isUriOrEmail || isTerminalPkg
        )
    }

    fun buildDedicatedNumberRow(
        context: Context,
        sideMarginDp: Float,
        keyFactory: (digit: String) -> View
    ): LinearLayout {
        val sidePx = TypedValue.applyDimension(
            TypedValue.COMPLEX_UNIT_DIP,
            sideMarginDp,
            context.resources.displayMetrics
        ).toInt()
        return LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            clipChildren = false
            clipToPadding = false
            isMotionEventSplittingEnabled = true
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 0.86f)
            setPadding(sidePx, 0, sidePx, 0)
            for (d in arrayOf("1", "2", "3", "4", "5", "6", "7", "8", "9", "0")) {
                addView(keyFactory(d))
            }
        }
    }
}
