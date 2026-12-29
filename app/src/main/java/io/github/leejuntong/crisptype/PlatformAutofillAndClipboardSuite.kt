// SPDX-License-Identifier: LicenseRef-MITNC-1.1
// Rights-Reserved: TDM reserved under EU 2019/790 Art. 4(3) and global equivalents; see LICENSE.

package io.github.leejuntong.crisptype

import android.content.ClipDescription
import android.content.Context
import android.content.SharedPreferences
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Bundle
import android.util.Size
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.InlineSuggestion
import android.view.inputmethod.InlineSuggestionsRequest
import android.view.inputmethod.InlineSuggestionsResponse
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.PopupWindow
import android.widget.TextView
import android.widget.inline.InlineContentView
import android.widget.inline.InlinePresentationSpec
import java.util.concurrent.atomic.AtomicInteger

/**
 * CrispType v2.0.0 — Platform Autofill, Candidate Override Popup & Smart Clipboard Suite.
 *
 * Pure Android SDK (API 26–34) implementation with zero `androidx.*` dependencies.
 * Matches `androidx.autofill:autofill:1.1.0` inline UI v1 wire-protocol Bundle keys
 * directly verified against Google's AAR bytecode.
 */
object InlineAutofillController {

    const val KEY_INLINE_UI_VERSIONS = "androidx.autofill.inline.ui.version:key"
    const val INLINE_UI_VERSION_1 = "androidx.autofill.inline.ui.version:v1"

    const val KEY_STYLE_V1 = "style_v1"
    const val KEY_CHIP_STYLE = "chip_style"
    const val KEY_TITLE_STYLE = "title_style"
    const val KEY_SUBTITLE_STYLE = "subtitle_style"
    const val KEY_START_ICON_STYLE = "start_icon_style"
    const val KEY_END_ICON_STYLE = "end_icon_style"
    const val KEY_SINGLE_ICON_CHIP_STYLE = "single_icon_chip_style"
    const val KEY_SINGLE_ICON_CHIP_ICON_STYLE = "single_icon_chip_icon_style"
    const val KEY_LAYOUT_DIRECTION = "layout_direction"

    const val KEY_VIEW_STYLE = "view_style"
    const val KEY_BACKGROUND_COLOR = "background_color"
    const val KEY_PADDING = "padding"
    const val KEY_LAYOUT_MARGIN = "layout_margin"

    const val KEY_TEXT_VIEW_STYLE = "text_view_style"
    const val KEY_TEXT_SIZE = "text_size"
    const val KEY_TEXT_SIZE_UNIT = "text_size_unit"
    const val KEY_TEXT_COLOR = "text_color"

    const val KEY_IMAGE_VIEW_STYLE = "image_view_style"
    const val KEY_IMAGE_MAX_WIDTH = "image_max_width"
    const val KEY_IMAGE_MAX_HEIGHT = "image_max_height"
    const val KEY_IMAGE_TINT_LIST = "image_tint_list"
    const val KEY_IMAGE_SCALE_TYPE = "image_scale_type"

    const val MAX_SUGGESTIONS_COUNT = 6

    private val LIGHT_CHIP_BG = Color.parseColor("#FFFFFF")
    private val LIGHT_TEXT_PRIMARY = Color.parseColor("#111827")
    private val LIGHT_TEXT_SECONDARY = Color.parseColor("#6B7280")
    private val LIGHT_ICON_TINT = Color.parseColor("#2563EB")

    private val DARK_CHIP_BG = Color.parseColor("#2A2D39")
    private val DARK_TEXT_PRIMARY = Color.parseColor("#F3F4F6")
    private val DARK_TEXT_SECONDARY = Color.parseColor("#949BA8")
    private val DARK_ICON_TINT = Color.parseColor("#3B82F6")

    private val activeRequestToken = AtomicInteger(0)

    fun createInlineSuggestionsRequest(context: Context, isDarkTheme: Boolean): InlineSuggestionsRequest? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return null
        return try {
            val minSize = Size(dp(context, 48f), dp(context, 32f))
            val maxSize = Size(dp(context, 260f), dp(context, 36f))
            val stylesBundle = buildUiVersionV1StylesBundle(context, isDarkTheme)
            val spec = InlinePresentationSpec.Builder(minSize, maxSize)
                .setStyle(stylesBundle)
                .build()
            InlineSuggestionsRequest.Builder(listOf(spec))
                .setMaxSuggestionCount(MAX_SUGGESTIONS_COUNT)
                .build()
        } catch (_: Throwable) {
            null
        }
    }

    fun buildUiVersionV1StylesBundle(context: Context, isDarkTheme: Boolean): Bundle {
        val chipBg = if (isDarkTheme) DARK_CHIP_BG else LIGHT_CHIP_BG
        val textPrimary = if (isDarkTheme) DARK_TEXT_PRIMARY else LIGHT_TEXT_PRIMARY
        val textSecondary = if (isDarkTheme) DARK_TEXT_SECONDARY else LIGHT_TEXT_SECONDARY
        val iconTint = if (isDarkTheme) DARK_ICON_TINT else LIGHT_ICON_TINT

        val padH = dp(context, 10f)
        val padV = dp(context, 4f)
        val marginH = dp(context, 4f)
        val marginV = dp(context, 2f)
        val iconSizePx = dp(context, 18f)

        val chipStyle = Bundle().apply {
            putBoolean(KEY_VIEW_STYLE, true)
            putInt(KEY_BACKGROUND_COLOR, chipBg)
            putIntArray(KEY_PADDING, intArrayOf(padH, padV, padH, padV))
            putIntArray(KEY_LAYOUT_MARGIN, intArrayOf(marginH, marginV, marginH, marginV))
        }
        val titleStyle = Bundle().apply {
            putBoolean(KEY_TEXT_VIEW_STYLE, true)
            putInt(KEY_TEXT_COLOR, textPrimary)
            putFloat(KEY_TEXT_SIZE, 13f)
            putInt(KEY_TEXT_SIZE_UNIT, TypedValue.COMPLEX_UNIT_SP)
        }
        val subtitleStyle = Bundle().apply {
            putBoolean(KEY_TEXT_VIEW_STYLE, true)
            putInt(KEY_TEXT_COLOR, textSecondary)
            putFloat(KEY_TEXT_SIZE, 11f)
            putInt(KEY_TEXT_SIZE_UNIT, TypedValue.COMPLEX_UNIT_SP)
        }
        val iconTintList = ColorStateList.valueOf(iconTint)
        val startIconStyle = Bundle().apply {
            putBoolean(KEY_IMAGE_VIEW_STYLE, true)
            putInt(KEY_IMAGE_MAX_WIDTH, iconSizePx)
            putInt(KEY_IMAGE_MAX_HEIGHT, iconSizePx)
            putParcelable(KEY_IMAGE_TINT_LIST, iconTintList)
            putString(KEY_IMAGE_SCALE_TYPE, ImageView.ScaleType.FIT_CENTER.name)
        }
        val endIconStyle = Bundle().apply {
            putBoolean(KEY_IMAGE_VIEW_STYLE, true)
            putInt(KEY_IMAGE_MAX_WIDTH, iconSizePx)
            putInt(KEY_IMAGE_MAX_HEIGHT, iconSizePx)
            putParcelable(KEY_IMAGE_TINT_LIST, iconTintList)
            putString(KEY_IMAGE_SCALE_TYPE, ImageView.ScaleType.FIT_CENTER.name)
        }
        val singleIconChipStyle = Bundle().apply {
            putBoolean(KEY_VIEW_STYLE, true)
            putInt(KEY_BACKGROUND_COLOR, chipBg)
            putIntArray(KEY_PADDING, intArrayOf(padV, padV, padV, padV))
            putIntArray(KEY_LAYOUT_MARGIN, intArrayOf(marginH, marginV, marginH, marginV))
        }
        val singleIconChipIconStyle = Bundle().apply {
            putBoolean(KEY_IMAGE_VIEW_STYLE, true)
            putInt(KEY_IMAGE_MAX_WIDTH, iconSizePx)
            putInt(KEY_IMAGE_MAX_HEIGHT, iconSizePx)
            putParcelable(KEY_IMAGE_TINT_LIST, iconTintList)
            putString(KEY_IMAGE_SCALE_TYPE, ImageView.ScaleType.FIT_CENTER.name)
        }
        val styleV1Bundle = Bundle().apply {
            putBoolean(KEY_STYLE_V1, true)
            putInt(KEY_LAYOUT_DIRECTION, View.LAYOUT_DIRECTION_LOCALE)
            putBundle(KEY_CHIP_STYLE, chipStyle)
            putBundle(KEY_TITLE_STYLE, titleStyle)
            putBundle(KEY_SUBTITLE_STYLE, subtitleStyle)
            putBundle(KEY_START_ICON_STYLE, startIconStyle)
            putBundle(KEY_END_ICON_STYLE, endIconStyle)
            putBundle(KEY_SINGLE_ICON_CHIP_STYLE, singleIconChipStyle)
            putBundle(KEY_SINGLE_ICON_CHIP_ICON_STYLE, singleIconChipIconStyle)
        }
        return Bundle().apply {
            putStringArrayList(KEY_INLINE_UI_VERSIONS, arrayListOf(INLINE_UI_VERSION_1))
            putBundle(INLINE_UI_VERSION_1, styleV1Bundle)
        }
    }

    fun handleResponse(
        context: Context,
        response: InlineSuggestionsResponse,
        containerStrip: LinearLayout,
        onVisibilityChanged: (Boolean) -> Unit
    ): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) {
            clearStrip(containerStrip, onVisibilityChanged)
            return false
        }
        val token = activeRequestToken.incrementAndGet()
        val suggestions: List<InlineSuggestion> = response.inlineSuggestions
        containerStrip.removeAllViews()

        if (suggestions.isEmpty()) {
            containerStrip.visibility = View.GONE
            onVisibilityChanged(false)
            return false
        }

        val chipHeight = dp(context, 34f)
        val chipGap = dp(context, 4f)
        val chipSize = Size(ViewGroup.LayoutParams.WRAP_CONTENT, chipHeight)
        val executor = context.mainExecutor
        var shownAny = false

        for (suggestion in suggestions.take(MAX_SUGGESTIONS_COUNT)) {
            try {
                suggestion.inflate(context, chipSize, executor) { contentView: InlineContentView? ->
                    if (token != activeRequestToken.get() || contentView == null) return@inflate
                    try {
                        contentView.setZOrderedOnTop(true)
                        val lp = LinearLayout.LayoutParams(
                            ViewGroup.LayoutParams.WRAP_CONTENT,
                            chipHeight
                        ).apply {
                            marginStart = chipGap
                            marginEnd = chipGap
                            gravity = Gravity.CENTER_VERTICAL
                        }
                        containerStrip.addView(contentView, lp)
                        if (!shownAny) {
                            shownAny = true
                            containerStrip.visibility = View.VISIBLE
                            onVisibilityChanged(true)
                        }
                    } catch (_: Throwable) {
                    }
                }
            } catch (_: Throwable) {
            }
        }
        return true
    }

    fun clearStrip(containerStrip: LinearLayout, onVisibilityChanged: (Boolean) -> Unit) {
        activeRequestToken.incrementAndGet()
        containerStrip.removeAllViews()
        containerStrip.visibility = View.GONE
        onVisibilityChanged(false)
    }

    private fun dp(context: Context, value: Float): Int =
        TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, value, context.resources.displayMetrics).toInt()
}

class CandidateOverrideStore(context: Context) {

    private data class LastSuppressRecord(val normalizedKey: String, val word: String)

    private val prefs: SharedPreferences =
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    private val pinnedCache = HashMap<String, ArrayList<String>>()
    private val suppressedCache = HashMap<String, HashSet<String>>()
    private var lastSuppress: LastSuppressRecord? = null
    private var activePopup: PopupWindow? = null

    fun pinCandidate(queryKey: String, word: String) {
        val k = normalizeKey(queryKey)
        val w = word.trim()
        if (k.isEmpty() || w.isEmpty()) return

        val pins = loadPinned(k)
        pins.remove(w)
        pins.add(0, w)
        savePinned(k, pins)

        val sup = loadSuppressed(k)
        if (sup.remove(w)) {
            saveSuppressed(k, sup)
        }
    }

    fun unpinCandidate(queryKey: String, word: String) {
        val k = normalizeKey(queryKey)
        val w = word.trim()
        if (k.isEmpty() || w.isEmpty()) return
        val pins = loadPinned(k)
        if (pins.remove(w)) {
            savePinned(k, pins)
        }
    }

    fun isPinned(queryKey: String, word: String): Boolean {
        val k = normalizeKey(queryKey)
        val w = word.trim()
        if (k.isEmpty() || w.isEmpty()) return false
        return loadPinned(k).contains(w)
    }

    fun suppressCandidate(queryKey: String, word: String) {
        val k = normalizeKey(queryKey)
        val w = word.trim()
        if (k.isEmpty() || w.isEmpty()) return
        val sup = loadSuppressed(k)
        sup.add(w)
        saveSuppressed(k, sup)
        val pins = loadPinned(k)
        if (pins.remove(w)) {
            savePinned(k, pins)
        }
        lastSuppress = LastSuppressRecord(k, w)
    }

    fun hasUndo(): Boolean = lastSuppress != null

    fun undoLastSuppress(): String? {
        val record = lastSuppress ?: return null
        lastSuppress = null
        val sup = loadSuppressed(record.normalizedKey)
        if (sup.remove(record.word)) {
            saveSuppressed(record.normalizedKey, sup)
        }
        return record.word
    }

    fun <T> applyOverrides(
        queryKey: String,
        items: List<T>,
        extractWord: (T) -> String
    ): List<T> {
        if (items.isEmpty()) return items
        val k = normalizeKey(queryKey)
        if (k.isEmpty()) return items

        val pins = loadPinned(k)
        val sup = loadSuppressed(k)
        if (pins.isEmpty() && sup.isEmpty()) return items

        val result = ArrayList<T>(items.size)
        val pinnedFound = if (pins.isNotEmpty()) HashMap<String, T>(pins.size) else null
        val remaining = ArrayList<T>(items.size)

        for (item in items) {
            val w = extractWord(item)
            if (sup.contains(w)) continue
            if (pinnedFound != null && pins.contains(w) && !pinnedFound.containsKey(w)) {
                pinnedFound[w] = item
            } else {
                remaining.add(item)
            }
        }
        if (pinnedFound != null) {
            for (pw in pins) {
                val matched = pinnedFound[pw]
                if (matched != null) result.add(matched)
            }
        }
        result.addAll(remaining)
        return result
    }

    fun showCandidateActionPopup(
        anchorView: View,
        isDarkTheme: Boolean,
        queryKey: String,
        word: String,
        onPinToggled: (Boolean) -> Unit,
        onDeleted: () -> Unit,
        onUndoRequested: () -> Unit
    ) {
        dismissPopup()
        val ctx = anchorView.context
        val pinnedNow = isPinned(queryKey, word)

        val bgColor = if (isDarkTheme) Color.parseColor("#2A2D39") else Color.parseColor("#FFFFFF")
        val borderColor = if (isDarkTheme) Color.parseColor("#3F4454") else Color.parseColor("#D1D5DB")
        val dividerColor = if (isDarkTheme) Color.parseColor("#3A3F4E") else Color.parseColor("#E5E7EB")
        val primaryText = if (isDarkTheme) Color.parseColor("#F3F4F6") else Color.parseColor("#111827")
        val accentText = if (isDarkTheme) Color.parseColor("#60A5FA") else Color.parseColor("#2563EB")
        val dangerText = if (isDarkTheme) Color.parseColor("#F87171") else Color.parseColor("#DC2626")

        val row = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(ctx, 6f), dp(ctx, 4f), dp(ctx, 6f), dp(ctx, 4f))
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = dp(ctx, 16f).toFloat()
                setColor(bgColor)
                setStroke(dp(ctx, 1f).coerceAtLeast(1), borderColor)
            }
            elevation = dp(ctx, 8f).toFloat()
        }

        val popup = PopupWindow(
            row,
            ViewGroup.LayoutParams.WRAP_CONTENT,
            ViewGroup.LayoutParams.WRAP_CONTENT,
            true
        ).apply {
            isOutsideTouchable = true
            isFocusable = false
            setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
            elevation = dp(ctx, 8f).toFloat()
            setOnDismissListener {
                if (activePopup === this) activePopup = null
            }
        }
        activePopup = popup

        fun addAction(label: String, textColor: Int, onClick: () -> Unit) {
            val tv = TextView(ctx).apply {
                text = label
                setTextColor(textColor)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
                gravity = Gravity.CENTER
                setPadding(dp(ctx, 11f), dp(ctx, 7f), dp(ctx, 11f), dp(ctx, 7f))
                isClickable = true
                isFocusable = true
                setOnClickListener {
                    popup.dismiss()
                    onClick()
                }
            }
            row.addView(tv)
        }

        fun addDivider() {
            val v = View(ctx).apply { setBackgroundColor(dividerColor) }
            val lp = LinearLayout.LayoutParams(dp(ctx, 1f).coerceAtLeast(1), dp(ctx, 16f)).apply {
                gravity = Gravity.CENTER_VERTICAL
            }
            row.addView(v, lp)
        }

        addAction(if (pinnedNow) "取消固定" else "固定首位", if (pinnedNow) primaryText else accentText) {
            if (pinnedNow) {
                unpinCandidate(queryKey, word)
                onPinToggled(false)
            } else {
                pinCandidate(queryKey, word)
                onPinToggled(true)
            }
        }
        addDivider()
        addAction("删除该词", dangerText) {
            suppressCandidate(queryKey, word)
            onDeleted()
        }
        if (hasUndo()) {
            addDivider()
            addAction("撤销删除", primaryText) {
                onUndoRequested()
            }
        }

        val spec = View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED)
        row.measure(spec, spec)
        val popupW = row.measuredWidth
        val popupH = row.measuredHeight

        val loc = IntArray(2)
        anchorView.getLocationOnScreen(loc)
        val dm = ctx.resources.displayMetrics
        val gap = dp(ctx, 6f)
        val edgeMargin = dp(ctx, 8f)

        val desiredX = loc[0] + (anchorView.width - popupW) / 2
        val x = desiredX.coerceIn(edgeMargin, (dm.widthPixels - popupW - edgeMargin).coerceAtLeast(edgeMargin))
        val aboveY = loc[1] - popupH - gap
        val y = if (aboveY >= edgeMargin) aboveY else loc[1] + anchorView.height + gap

        try {
            popup.showAtLocation(anchorView, Gravity.NO_GRAVITY, x, y)
        } catch (_: Throwable) {
            activePopup = null
        }
    }

    fun dismissPopup() {
        try {
            activePopup?.dismiss()
        } catch (_: Throwable) {
        }
        activePopup = null
    }

    private fun normalizeKey(raw: String): String = raw.replace("'", "").trim().lowercase()

    private fun loadPinned(normKey: String): ArrayList<String> {
        pinnedCache[normKey]?.let { return it }
        val raw = prefs.getString(KEY_PREFIX_PIN + normKey, null)
        val list = if (raw.isNullOrEmpty()) ArrayList() else ArrayList(raw.split(DELIM).filter { it.isNotEmpty() })
        pinnedCache[normKey] = list
        return list
    }

    private fun savePinned(normKey: String, pins: ArrayList<String>) {
        pinnedCache[normKey] = pins
        val editor = prefs.edit()
        if (pins.isEmpty()) editor.remove(KEY_PREFIX_PIN + normKey)
        else editor.putString(KEY_PREFIX_PIN + normKey, pins.joinToString(DELIM))
        editor.apply()
    }

    private fun loadSuppressed(normKey: String): HashSet<String> {
        suppressedCache[normKey]?.let { return it }
        val stored = prefs.getStringSet(KEY_PREFIX_SUP + normKey, null)
        val set = if (stored.isNullOrEmpty()) HashSet() else HashSet(stored)
        suppressedCache[normKey] = set
        return set
    }

    private fun saveSuppressed(normKey: String, sup: HashSet<String>) {
        suppressedCache[normKey] = sup
        val editor = prefs.edit()
        if (sup.isEmpty()) editor.remove(KEY_PREFIX_SUP + normKey)
        else editor.putStringSet(KEY_PREFIX_SUP + normKey, HashSet(sup))
        editor.apply()
    }

    private fun dp(context: Context, value: Float): Int =
        TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, value, context.resources.displayMetrics).toInt()

    companion object {
        private const val PREFS_NAME = "crisptype_cand_overrides"
        private const val KEY_PREFIX_PIN = "pin:"
        private const val KEY_PREFIX_SUP = "sup:"
        private const val DELIM = "\u001F"
    }
}

object SmartClipboardEnhancer {

    const val EXTRA_IS_SENSITIVE = "android.content.extra.IS_SENSITIVE"
    const val DEFAULT_UNPINNED_EXPIRY_MS = 60 * 60 * 1000L
    const val DEFAULT_OTP_FRESHNESS_MS = 3 * 60 * 1000L

    data class OtpQuickSuggestion(
        val code: String,
        val sourceLabel: String,
        val capturedAtWallMs: Long
    ) {
        fun isFresh(
            nowWallMs: Long = System.currentTimeMillis(),
            maxAgeMs: Long = DEFAULT_OTP_FRESHNESS_MS
        ): Boolean = (nowWallMs - capturedAtWallMs) in 0L..maxAgeMs
    }

    private val OTP_KEYWORDS_REGEX = Regex(
        "(验证码|校验码|动态码|确认码|認証コード|verification\\s*code|verification|passcode|security\\s*code|login\\s*code|\\botp\\b)",
        RegexOption.IGNORE_CASE
    )

    private val DIRECT_LABELED_CODE_REGEX = Regex(
        "(?:验证码|校验码|动态码|确认码|認証コード|verification\\s*code|passcode|security\\s*code|login\\s*code|\\botp\\b)" +
            "\\s*(?:is|for\\s+\\S+\\s+is|[:：为是]|\\s+)?\\s*([A-Z0-9]{4,8})(?![A-Z0-9])",
        RegexOption.IGNORE_CASE
    )

    private val NUMERIC_CANDIDATE_REGEX = Regex("(?<!\\d)(\\d{4,8})(?!\\d)")
    private val PREFIX_FALSE_POS_REGEX = Regex("(尾号|ending\\s+in|last\\s+4|card\\s*#|¥|\\$|￥|usd|cny|rmb|jpy|krw|订单号?|order\\s*#?)\\s*$", RegexOption.IGNORE_CASE)
    private val SUFFIX_FALSE_POS_REGEX = Regex("^\\s*(元|块|圆|美元|日元|韩元|年|月|日|号|折|%|\\.\\d{1,2})", RegexOption.IGNORE_CASE)
    private val YEAR_REGEX = Regex("^(19|20)\\d{2}$")

    fun isSensitiveClip(description: ClipDescription?): Boolean {
        val extras = description?.extras ?: return false
        return try {
            extras.getBoolean(EXTRA_IS_SENSITIVE, false)
        } catch (_: Throwable) {
            false
        }
    }

    fun isExpiredUnpinned(
        pinned: Boolean,
        timestampMs: Long,
        nowWallMs: Long = System.currentTimeMillis(),
        maxAgeMs: Long = DEFAULT_UNPINNED_EXPIRY_MS
    ): Boolean {
        if (pinned) return false
        return (nowWallMs - timestampMs) > maxAgeMs
    }

    fun extractVerificationCode(
        rawText: String,
        capturedAtWallMs: Long = System.currentTimeMillis()
    ): OtpQuickSuggestion? {
        val text = rawText.trim()
        if (text.length !in 4..360) return null
        if (!OTP_KEYWORDS_REGEX.containsMatchIn(text)) return null

        // 1. Prefer code directly adjacent to OTP label (supports alphanumeric codes with >=1 digit)
        val labeledHit = DIRECT_LABELED_CODE_REGEX.find(text)
        if (labeledHit != null) {
            val token = labeledHit.groupValues[1]
            if (token.any { it.isDigit() } && !YEAR_REGEX.matches(token)) {
                val startIdx = labeledHit.range.first
                val endIdx = labeledHit.range.last + 1
                val prefixWindow = text.substring((startIdx - 12).coerceAtLeast(0), startIdx)
                val suffixWindow = text.substring(endIdx, (endIdx + 8).coerceAtMost(text.length))
                if (!PREFIX_FALSE_POS_REGEX.containsMatchIn(prefixWindow) &&
                    !SUFFIX_FALSE_POS_REGEX.containsMatchIn(suffixWindow)
                ) {
                    return OtpQuickSuggestion(token, "验证码", capturedAtWallMs)
                }
            }
        }

        // 2. Scan standalone 4–8 digit numbers excluding years, prices, and card tail numbers
        for (m in NUMERIC_CANDIDATE_REGEX.findAll(text)) {
            val token = m.groupValues[1]
            if (YEAR_REGEX.matches(token)) continue
            val s = m.range.first
            val e = m.range.last + 1
            val prefixWindow = text.substring((s - 12).coerceAtLeast(0), s)
            val suffixWindow = text.substring(e, (e + 8).coerceAtMost(text.length))
            if (PREFIX_FALSE_POS_REGEX.containsMatchIn(prefixWindow)) continue
            if (SUFFIX_FALSE_POS_REGEX.containsMatchIn(suffixWindow)) continue
            return OtpQuickSuggestion(token, "验证码", capturedAtWallMs)
        }
        return null
    }
}
