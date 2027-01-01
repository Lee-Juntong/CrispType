// SPDX-License-Identifier: LicenseRef-MITNC-1.1
// Rights-Reserved: TDM reserved under EU 2019/790 Art. 4(3) and global equivalents; see LICENSE.

package io.github.leejuntong.crisptype

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Typeface
import android.os.Handler
import android.os.Looper
import android.util.TypedValue
import android.view.MotionEvent
import android.view.View
import android.view.animation.DecelerateInterpolator
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin

class HyperOsKeyCapView(
    context: Context,
    var primaryText: String = "",
    var subText: String = "",
    var swipePreviewSymbol: String = subText,
    var iconType: IconType = IconType.NONE,
    var shiftMode: ShiftVisualMode = ShiftVisualMode.LOWER,
    var actionEnterLabel: String = "",
    var isAccentFilledAction: Boolean = false,
    var fontScale: Float = 1.0f,
    var isFuncKey: Boolean = false,
    var isDarkTheme: Boolean = false,
    var isActiveHighlight: Boolean = false,
    var isVoiceRecordingActive: Boolean = false,
    var isBilingualCnMode: Boolean = true,
    var bottomLeftRadiusDp: Float = 7.2f,
    var bottomRightRadiusDp: Float = 7.2f,
    var onPressFeedback: (() -> Unit)? = null,
    var onTap: (() -> Unit)? = null,
    var onSwipeUpOrHold: (() -> Unit)? = null
) : View(context) {

    enum class IconType {
        NONE,
        SHIFT,
        BACKSPACE,
        SPACE_MIC,
        LANG_SWITCH,
        RETURN_ARROW
    }

    enum class ShiftVisualMode {
        LOWER,
        SHIFT_ONCE,
        CAPS_LOCK
    }

    private val mainHandler = Handler(Looper.getMainLooper())
    private var isPressedDown = false
    private var activePointerId = MotionEvent.INVALID_POINTER_ID
    private var downX = 0f
    private var downY = 0f
    private var holdConsumed = false

    private var dragUpProgress = 0f
    private var burstProgress = -1f
    private var burstAnimator: ValueAnimator? = null

    private val cardRect = RectF()
    private val shadowRect = RectF()
    private val floatRect = RectF()
    private val cardPath = Path()
    private val shadowPath = Path()
    private val iconPath = Path()

    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val shadowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val floatBgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val floatHaloPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val floatTextPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.CENTER
        typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
    }
    private val primaryPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.CENTER
        typeface = Typeface.create("sans-serif", Typeface.NORMAL)
    }
    private val actionTextPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.CENTER
        typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
    }
    private val subPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.CENTER
        typeface = Typeface.create("sans-serif", Typeface.NORMAL)
    }
    private val iconStrokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }
    private val iconFillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
    }

    private val longPressRunnable = Runnable {
        if (isPressedDown && !holdConsumed && onSwipeUpOrHold != null) {
            holdConsumed = true
            isPressedDown = false
            dragUpProgress = 0f
            if (swipePreviewSymbol.isNotEmpty()) {
                startSwipeUpBurstEffect()
            } else {
                invalidate()
            }
            onSwipeUpOrHold?.invoke()
        }
    }

    private fun dp(v: Float): Float =
        TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v, resources.displayMetrics)

    private fun sp(v: Float): Float =
        TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, v * fontScale, resources.displayMetrics)

    private fun blendColor(c1: Int, c2: Int, t: Float): Int {
        val f = t.coerceIn(0f, 1f)
        val a = (Color.alpha(c1) + (Color.alpha(c2) - Color.alpha(c1)) * f).toInt()
        val r = (Color.red(c1) + (Color.red(c2) - Color.red(c1)) * f).toInt()
        val g = (Color.green(c1) + (Color.green(c2) - Color.green(c1)) * f).toInt()
        val b = (Color.blue(c1) + (Color.blue(c2) - Color.blue(c1)) * f).toInt()
        return Color.argb(a, r, g, b)
    }

    private fun startSwipeUpBurstEffect() {
        burstAnimator?.cancel()
        burstProgress = 0f
        burstAnimator = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 220L
            interpolator = DecelerateInterpolator()
            addUpdateListener { anim ->
                burstProgress = anim.animatedValue as Float
                invalidate()
            }
            start()
        }
    }

    override fun onDetachedFromWindow() {
        burstAnimator?.cancel()
        burstAnimator = null
        mainHandler.removeCallbacks(longPressRunnable)
        super.onDetachedFromWindow()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 2f || h <= 2f) return

        val padH = if (w < dp(30f)) dp(1.45f) else dp(1.95f)
        val padTop = dp(2.25f)
        val padBot = dp(3.05f)
        val shadowOffset = dp(0.95f)

        val accentBlue = if (isDarkTheme) Color.parseColor("#3B82F6") else Color.parseColor("#2563EB")
        val accentPressed = if (isDarkTheme) Color.parseColor("#2563EB") else Color.parseColor("#1D4ED8")

        val isCapsLocked = iconType == IconType.SHIFT && shiftMode == ShiftVisualMode.CAPS_LOCK
        val isShiftOnce = iconType == IconType.SHIFT && shiftMode == ShiftVisualMode.SHIFT_ONCE

        val bgNormal = when {
            isVoiceRecordingActive && iconType == IconType.SPACE_MIC ->
                if (isDarkTheme) Color.parseColor("#1E3A8A") else Color.parseColor("#DCE6FF")
            isCapsLocked || isAccentFilledAction -> accentBlue
            isShiftOnce ->
                if (isDarkTheme) Color.parseColor("#1E3A8A") else Color.parseColor("#DBEAFE")
            isFuncKey ->
                if (isDarkTheme) Color.parseColor("#1D2029") else Color.parseColor("#DFE3EA")
            else ->
                if (isDarkTheme) Color.parseColor("#2A2D39") else Color.parseColor("#FFFFFF")
        }
        val bgPressed = when {
            isCapsLocked || isAccentFilledAction -> accentPressed
            isVoiceRecordingActive && iconType == IconType.SPACE_MIC ->
                if (isDarkTheme) Color.parseColor("#1E40AF") else Color.parseColor("#BFDBFE")
            else ->
                if (isDarkTheme) Color.parseColor("#3D4254") else Color.parseColor("#DCE3EE")
        }
        val bgSwipeTint = if (isDarkTheme) Color.parseColor("#1E3A8A") else Color.parseColor("#DBEAFE")
        val shadowColor = if (isDarkTheme) Color.parseColor("#0D0F14") else Color.parseColor("#CFD4DF")

        val txtColor = when {
            isCapsLocked || isAccentFilledAction -> Color.WHITE
            isShiftOnce -> if (isDarkTheme) Color.parseColor("#93C5FD") else Color.parseColor("#1D4ED8")
            isVoiceRecordingActive && iconType == IconType.SPACE_MIC ->
                if (isDarkTheme) Color.parseColor("#93C5FD") else Color.parseColor("#1D4ED8")
            else -> if (isDarkTheme) Color.parseColor("#F3F4F6") else Color.parseColor("#1A1C20")
        }
        val subColor = if (isDarkTheme) Color.parseColor("#8A92A2") else Color.parseColor("#949BA7")

        val rTop = dp(7.2f)
        val rBl = dp(bottomLeftRadiusDp)
        val rBr = dp(bottomRightRadiusDp)
        val radii = floatArrayOf(rTop, rTop, rTop, rTop, rBr, rBr, rBl, rBl)

        shadowRect.set(padH, padTop + shadowOffset, w - padH, h - padBot + shadowOffset)
        shadowPath.reset()
        shadowPath.addRoundRect(shadowRect, radii, Path.Direction.CW)
        shadowPaint.color = shadowColor
        canvas.drawPath(shadowPath, shadowPaint)

        cardRect.set(padH, padTop, w - padH, h - padBot)
        cardPath.reset()
        cardPath.addRoundRect(cardRect, radii, Path.Direction.CW)

        val baseFill = if (isPressedDown || isPressed) bgPressed else bgNormal
        val glowFactor = when {
            swipePreviewSymbol.isNotEmpty() && dragUpProgress > 0.02f -> dragUpProgress * 0.85f
            swipePreviewSymbol.isNotEmpty() && burstProgress in 0f..0.99f -> (1f - burstProgress) * 0.85f
            else -> 0f
        }
        fillPaint.color = if (glowFactor > 0f) blendColor(baseFill, bgSwipeTint, glowFactor) else baseFill
        canvas.drawPath(cardPath, fillPaint)

        val cx = cardRect.centerX()
        val cy = cardRect.centerY()

        when (iconType) {
            IconType.SHIFT -> drawShiftOrCapsVector(canvas, cx, cy, txtColor)
            IconType.BACKSPACE -> drawBackspaceVector(canvas, cx, cy, txtColor)
            IconType.RETURN_ARROW -> {
                if (actionEnterLabel.isNotEmpty()) {
                    actionTextPaint.color = txtColor
                    actionTextPaint.textSize = sp(15.5f)
                    val fm = actionTextPaint.fontMetrics
                    val base = cy - (fm.ascent + fm.descent) / 2f
                    canvas.drawText(actionEnterLabel, cx, base, actionTextPaint)
                } else {
                    drawReturnVector(canvas, cx, cy, txtColor)
                }
            }
            IconType.SPACE_MIC -> drawSpaceMicVector(canvas, cx, cy, txtColor, subColor)
            IconType.LANG_SWITCH -> drawLangSwitchText(canvas, cx, cy, txtColor, subColor)
            IconType.NONE -> {
                val primaryAlpha = if (swipePreviewSymbol.isNotEmpty() && dragUpProgress > 0.05f) {
                    (255 * (1f - dragUpProgress * 0.65f)).toInt().coerceIn(70, 255)
                } else 255

                val isSingleLower = primaryText.length == 1 && primaryText[0] in 'a'..'z'

                // Top-right corner secondary symbol hint (leaves optical center open & balanced!)
                if (subText.isNotEmpty()) {
                    subPaint.color = if (glowFactor > 0.1f) accentBlue else subColor
                    subPaint.textSize = sp(10.5f + dragUpProgress * 2.0f)
                    val cornerOffsetX = (cardRect.width() * 0.25f).coerceIn(dp(5.5f), dp(11.0f))
                    canvas.drawText(subText, cx + cornerOffsetX, cardRect.top + dp(11.6f), subPaint)
                }

                if (primaryText == "," || primaryText == "，") {
                    drawCommaVector(
                        canvas = canvas,
                        cx = cx,
                        cy = cy + dp(1.0f),
                        color = txtColor,
                        alphaInt = primaryAlpha,
                        isFullWidthCn = (primaryText == "，")
                    )
                } else if (primaryText == "。") {
                    iconStrokePaint.color = txtColor
                    iconStrokePaint.alpha = primaryAlpha
                    iconStrokePaint.strokeWidth = dp(2.15f)
                    canvas.drawCircle(cx, cy + dp(1.4f), dp(3.55f), iconStrokePaint)
                    iconStrokePaint.alpha = 255
                } else if (primaryText == ".") {
                    iconFillPaint.color = txtColor
                    iconFillPaint.alpha = primaryAlpha
                    canvas.drawCircle(cx, cy + dp(2.0f), dp(2.65f), iconFillPaint)
                    iconFillPaint.alpha = 255
                } else if (subText.isNotEmpty()) {
                    primaryPaint.color = txtColor
                    primaryPaint.alpha = primaryAlpha
                    primaryPaint.textSize = if (isSingleLower) sp(23.6f) else sp(22.6f)
                    val fm = primaryPaint.fontMetrics
                    val yShift = if (isSingleLower) dp(1.4f) else dp(1.9f)
                    val textBase = cy + yShift - (fm.ascent + fm.descent) / 2f
                    canvas.drawText(primaryText, cx, textBase, primaryPaint)
                    primaryPaint.alpha = 255
                } else {
                    val paintToUse = if (isFuncKey) actionTextPaint else primaryPaint
                    paintToUse.color = txtColor
                    paintToUse.alpha = primaryAlpha
                    paintToUse.textSize = when {
                        primaryText == "符" -> sp(16.2f)
                        primaryText == "123" -> sp(15.4f)
                        primaryText.length == 1 -> sp(20.5f)
                        primaryText.length <= 4 -> sp(15.2f)
                        else -> sp(13.8f)
                    }
                    val fm = paintToUse.fontMetrics
                    val textBase = cy - (fm.ascent + fm.descent) / 2f
                    canvas.drawText(primaryText, cx, textBase, paintToUse)
                    paintToUse.alpha = 255
                }
            }
        }

        val activeSymbol = if (swipePreviewSymbol.isNotEmpty()) swipePreviewSymbol else subText
        if (activeSymbol.isNotEmpty() && (dragUpProgress > 0.04f || burstProgress in 0f..0.99f)) {
            drawSwipeUpFloatingEffect(canvas, cx, cardRect.top, activeSymbol)
        }
    }

    private fun drawSwipeUpFloatingEffect(canvas: Canvas, cx: Float, keyTopY: Float, sym: String) {
        val accentBlue = if (isDarkTheme) Color.parseColor("#3B82F6") else Color.parseColor("#2563EB")
        val isBurst = burstProgress in 0f..0.99f

        val liftPx: Float
        val scale: Float
        val alphaInt: Int

        if (isBurst) {
            val p = burstProgress.coerceIn(0f, 1f)
            liftPx = dp(18f + p * 22f)
            scale = 1.0f + 0.22f * sin(p * PI).toFloat()
            val fade = if (p < 0.42f) 1f else (1f - (p - 0.42f) / 0.58f).coerceIn(0f, 1f)
            alphaInt = (255 * fade).toInt()

            val ringRadius = dp(16f + p * 18f)
            floatHaloPaint.color = accentBlue
            floatHaloPaint.alpha = (185 * (1f - p)).toInt().coerceIn(0, 255)
            floatHaloPaint.strokeWidth = dp(2.4f * (1f - p * 0.65f))
            canvas.drawCircle(cx, keyTopY - liftPx, ringRadius, floatHaloPaint)
        } else {
            val p = dragUpProgress.coerceIn(0f, 1f)
            liftPx = dp(6f + p * 20f)
            scale = 0.80f + p * 0.28f
            alphaInt = (255 * (0.45f + p * 0.55f)).toInt().coerceIn(0, 255)
        }

        val centerY = keyTopY - liftPx
        val halfW = dp(19.5f) * scale
        val halfH = dp(20.5f) * scale
        val cornerR = dp(13.0f) * scale

        iconStrokePaint.color = accentBlue
        iconStrokePaint.alpha = (alphaInt * 0.55f).toInt()
        iconStrokePaint.strokeWidth = dp(1.8f)
        val trailY = centerY + halfH + dp(4.5f)
        val chevW = dp(4.5f)
        canvas.drawLine(cx - chevW, trailY + dp(3f), cx, trailY, iconStrokePaint)
        canvas.drawLine(cx, trailY, cx + chevW, trailY + dp(3f), iconStrokePaint)
        iconStrokePaint.alpha = 255

        floatRect.set(cx - halfW - dp(2f), centerY - halfH - dp(1f), cx + halfW + dp(2f), centerY + halfH + dp(3f))
        floatBgPaint.color = accentBlue
        floatBgPaint.alpha = (alphaInt * 0.22f).toInt()
        canvas.drawRoundRect(floatRect, cornerR + dp(2f), cornerR + dp(2f), floatBgPaint)

        floatRect.set(cx - halfW, centerY - halfH, cx + halfW, centerY + halfH)
        floatBgPaint.color = accentBlue
        floatBgPaint.alpha = alphaInt
        canvas.drawRoundRect(floatRect, cornerR, cornerR, floatBgPaint)

        floatTextPaint.color = Color.WHITE
        floatTextPaint.alpha = alphaInt
        floatTextPaint.textSize = sp(20.5f) * scale
        val fm = floatTextPaint.fontMetrics
        val base = centerY - (fm.ascent + fm.descent) / 2f
        canvas.drawText(sym, cx, base, floatTextPaint)
    }

    /**
     * High-legibility custom vector Comma (`，` / `,`):
     * Replaces tiny font baseline specks with a balanced ~9.2dp teardrop head + sweeping curved tail
     * optically centered inside the keycap.
     */
    private fun drawCommaVector(
        canvas: Canvas,
        cx: Float,
        cy: Float,
        color: Int,
        alphaInt: Int,
        isFullWidthCn: Boolean
    ) {
        val r = if (isFullWidthCn) dp(2.55f) else dp(2.30f)
        val headX = cx + dp(0.35f)
        val headY = cy - dp(1.85f)

        iconFillPaint.color = color
        iconFillPaint.alpha = alphaInt
        canvas.drawCircle(headX, headY, r, iconFillPaint)

        iconPath.reset()
        iconPath.moveTo(headX + r * 0.92f, headY + r * 0.10f)
        iconPath.cubicTo(
            headX + r * 1.05f, headY + dp(3.1f),
            headX - dp(0.45f), headY + dp(5.6f),
            headX - dp(2.35f), headY + dp(6.75f)
        )
        iconPath.cubicTo(
            headX - dp(2.85f), headY + dp(6.95f),
            headX - dp(3.05f), headY + dp(6.20f),
            headX - dp(2.45f), headY + dp(5.65f)
        )
        iconPath.cubicTo(
            headX - dp(1.05f), headY + dp(4.35f),
            headX - r * 0.25f, headY + dp(2.25f),
            headX - r * 0.45f, headY + r * 0.45f
        )
        iconPath.close()
        canvas.drawPath(iconPath, iconFillPaint)
        iconFillPaint.alpha = 255
    }

    private fun drawShiftOrCapsVector(canvas: Canvas, cx: Float, cy: Float, color: Int) {
        val isCaps = shiftMode == ShiftVisualMode.CAPS_LOCK
        val isFilled = shiftMode != ShiftVisualMode.LOWER
        val arrowCy = if (isCaps) cy - dp(2.2f) else cy
        val s = dp(8.4f)

        iconPath.reset()
        iconPath.moveTo(cx, arrowCy - s)
        iconPath.lineTo(cx - s, arrowCy + dp(0.4f))
        iconPath.lineTo(cx - s * 0.42f, arrowCy + dp(0.4f))
        iconPath.lineTo(cx - s * 0.42f, arrowCy + s * 0.72f)
        iconPath.lineTo(cx + s * 0.42f, arrowCy + s * 0.72f)
        iconPath.lineTo(cx + s * 0.42f, arrowCy + dp(0.4f))
        iconPath.lineTo(cx + s, arrowCy + dp(0.4f))
        iconPath.close()

        if (isFilled) {
            iconFillPaint.color = color
            canvas.drawPath(iconPath, iconFillPaint)
        } else {
            iconStrokePaint.color = color
            iconStrokePaint.strokeWidth = dp(1.9f)
            canvas.drawPath(iconPath, iconStrokePaint)
        }

        if (isCaps) {
            val barHalfW = s * 0.56f
            val barTop = arrowCy + s * 0.94f
            val barBot = barTop + dp(2.5f)
            floatRect.set(cx - barHalfW, barTop, cx + barHalfW, barBot)
            iconFillPaint.color = color
            canvas.drawRoundRect(floatRect, dp(1.25f), dp(1.25f), iconFillPaint)
        }
    }

    private fun drawBackspaceVector(canvas: Canvas, cx: Float, cy: Float, color: Int) {
        iconStrokePaint.color = color
        iconStrokePaint.strokeWidth = dp(1.85f)
        val hw = dp(10.8f)
        val hh = dp(7.0f)
        val tipX = cx - hw
        val shoulderX = cx - hw * 0.38f
        val rightX = cx + hw * 0.92f

        iconPath.reset()
        iconPath.moveTo(tipX, cy)
        iconPath.lineTo(shoulderX, cy - hh)
        iconPath.lineTo(rightX, cy - hh)
        iconPath.lineTo(rightX, cy + hh)
        iconPath.lineTo(shoulderX, cy + hh)
        iconPath.close()
        canvas.drawPath(iconPath, iconStrokePaint)

        val crossCx = cx + dp(2.0f)
        val r = dp(3.0f)
        canvas.drawLine(crossCx - r, cy - r, crossCx + r, cy + r, iconStrokePaint)
        canvas.drawLine(crossCx + r, cy - r, crossCx - r, cy + r, iconStrokePaint)
    }

    private fun drawReturnVector(canvas: Canvas, cx: Float, cy: Float, color: Int) {
        iconStrokePaint.color = color
        iconStrokePaint.strokeWidth = dp(1.95f)
        val rightX = cx + dp(8.2f)
        val leftX = cx - dp(7.8f)
        val topY = cy - dp(4.6f)
        val midY = cy + dp(2.2f)
        val arrowR = dp(4.3f)

        iconPath.reset()
        iconPath.moveTo(rightX, topY)
        iconPath.lineTo(rightX, midY)
        iconPath.lineTo(leftX, midY)
        canvas.drawPath(iconPath, iconStrokePaint)

        canvas.drawLine(leftX, midY, leftX + arrowR, midY - arrowR, iconStrokePaint)
        canvas.drawLine(leftX, midY, leftX + arrowR, midY + arrowR, iconStrokePaint)
    }

    private fun drawSpaceMicVector(canvas: Canvas, cx: Float, cy: Float, trayColor: Int, micColor: Int) {
        if (isVoiceRecordingActive || isActiveHighlight) {
            iconStrokePaint.color = if (isDarkTheme) Color.parseColor("#60A5FA") else Color.parseColor("#2563EB")
            iconStrokePaint.strokeWidth = dp(1.65f)
            val micCy = cy - dp(2.2f)
            val capW = dp(2.5f)
            val capH = dp(4.2f)
            val capRect = RectF(cx - capW, micCy - capH, cx + capW, micCy + capH * 0.6f)
            canvas.drawRoundRect(capRect, capW, capW, iconStrokePaint)
            val arcR = dp(4.8f)
            val arcRect = RectF(cx - arcR, micCy - dp(2.5f), cx + arcR, micCy + dp(4.6f))
            canvas.drawArc(arcRect, 0f, 180f, false, iconStrokePaint)
            canvas.drawLine(cx, micCy + dp(4.6f), cx, micCy + dp(7.2f), iconStrokePaint)
        } else {
            iconFillPaint.color = micColor
            iconFillPaint.alpha = if (isDarkTheme) 115 else 95
            val barHalfW = dp(18.0f)
            val barTop = cy + dp(5.5f)
            floatRect.set(cx - barHalfW, barTop, cx + barHalfW, barTop + dp(2.4f))
            canvas.drawRoundRect(floatRect, dp(1.2f), dp(1.2f), iconFillPaint)
            iconFillPaint.alpha = 255
        }
    }

    private fun drawLangSwitchText(canvas: Canvas, cx: Float, cy: Float, mainColor: Int, mutedColor: Int) {
        val mainStr = if (isBilingualCnMode) "中" else "英"
        val subStr = if (isBilingualCnMode) "/英" else "/中"

        primaryPaint.color = mainColor
        primaryPaint.textSize = sp(17.0f)
        primaryPaint.textAlign = Paint.Align.LEFT

        subPaint.color = mutedColor
        subPaint.textSize = sp(11.5f)
        subPaint.textAlign = Paint.Align.LEFT

        val wMain = primaryPaint.measureText(mainStr)
        val wSub = subPaint.measureText(subStr)
        val startX = cx - (wMain + wSub) / 2f
        val fm = primaryPaint.fontMetrics
        val base = cy - (fm.ascent + fm.descent) / 2f

        canvas.drawText(mainStr, startX, base, primaryPaint)
        canvas.drawText(subStr, startX + wMain + dp(0.8f), base - dp(0.5f), subPaint)

        primaryPaint.textAlign = Paint.Align.CENTER
        subPaint.textAlign = Paint.Align.CENTER
    }

    private fun drawKeyPressMagnifierBubble(canvas: Canvas) {
        val w = width.toFloat()
        if (w <= 2f) return
        val bubbleW = (w * 1.24f).coerceIn(dp(36f), dp(54f))
        val bubbleH = dp(48f)
        val cx = w / 2f
        val topY = -bubbleH + dp(4f)
        floatRect.set(cx - bubbleW / 2f, topY, cx + bubbleW / 2f, topY + bubbleH)
        floatBgPaint.color = if (isDarkTheme) Color.parseColor("#3A3F4B") else Color.WHITE
        floatHaloPaint.color = if (isDarkTheme) Color.parseColor("#55FFFFFF") else Color.parseColor("#22000000")
        floatHaloPaint.strokeWidth = dp(1.1f)
        canvas.drawRoundRect(floatRect, dp(10f), dp(10f), floatBgPaint)
        canvas.drawRoundRect(floatRect, dp(10f), dp(10f), floatHaloPaint)
        floatTextPaint.color = if (isDarkTheme) Color.WHITE else Color.parseColor("#111827")
        floatTextPaint.textSize = sp(23f * fontScale)
        val fm = floatTextPaint.fontMetrics
        val textBase = floatRect.centerY() - (fm.ascent + fm.descent) / 2f
        canvas.drawText(primaryText, cx, textBase, floatTextPaint)
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                activePointerId = event.getPointerId(0)
                isPressedDown = true
                holdConsumed = false
                dragUpProgress = 0f
                downX = event.x
                downY = event.y
                invalidate()
                onPressFeedback?.invoke()
                if (onSwipeUpOrHold != null) {
                    mainHandler.postDelayed(longPressRunnable, 330L)
                }
                return true
            }
            MotionEvent.ACTION_MOVE -> {
                val pIdx = if (activePointerId != MotionEvent.INVALID_POINTER_ID) {
                    event.findPointerIndex(activePointerId)
                } else 0
                if (pIdx < 0) return true
                val curX = event.getX(pIdx)
                val curY = event.getY(pIdx)
                val dy = curY - downY
                val dx = curX - downX
                if (!holdConsumed && onSwipeUpOrHold != null && swipePreviewSymbol.isNotEmpty()) {
                    if (dy < -dp(3.5f) && abs(dy) > abs(dx) * 0.90f) {
                        dragUpProgress = ((-dy - dp(3.5f)) / dp(17.5f)).coerceIn(0f, 1f)
                        invalidate()
                    } else if (dragUpProgress > 0f) {
                        dragUpProgress = 0f
                        invalidate()
                    }
                    if (dy < -dp(19f) && abs(dy) > abs(dx) * 1.05f) {
                        holdConsumed = true
                        mainHandler.removeCallbacks(longPressRunnable)
                        isPressedDown = false
                        dragUpProgress = 0f
                        startSwipeUpBurstEffect()
                        onSwipeUpOrHold?.invoke()
                    }
                }
                return true
            }
            MotionEvent.ACTION_POINTER_DOWN -> {
                if (!holdConsumed && isPressedDown) {
                    holdConsumed = true
                    isPressedDown = false
                    mainHandler.removeCallbacks(longPressRunnable)
                    dragUpProgress = 0f
                    invalidate()
                    onTap?.invoke()
                }
                return true
            }
            MotionEvent.ACTION_POINTER_UP -> {
                val liftedIdx = event.actionIndex
                val liftedId = event.getPointerId(liftedIdx)
                if (liftedId == activePointerId) {
                    mainHandler.removeCallbacks(longPressRunnable)
                    val wasPressed = isPressedDown
                    isPressedDown = false
                    activePointerId = MotionEvent.INVALID_POINTER_ID
                    dragUpProgress = 0f
                    invalidate()
                    if (!holdConsumed && wasPressed) {
                        holdConsumed = true
                        val slop = dp(26f)
                        val lx = event.getX(liftedIdx)
                        val ly = event.getY(liftedIdx)
                        if (lx in -slop..(width + slop) && ly in -slop..(height + slop)) {
                            onTap?.invoke()
                        }
                    }
                }
                return true
            }
            MotionEvent.ACTION_UP -> {
                mainHandler.removeCallbacks(longPressRunnable)
                val wasPressed = isPressedDown
                isPressedDown = false
                activePointerId = MotionEvent.INVALID_POINTER_ID
                dragUpProgress = 0f
                invalidate()
                if (!holdConsumed && wasPressed) {
                    holdConsumed = true
                    val slop = dp(26f)
                    val insideExtended = event.x in -slop..(width + slop) && event.y in -slop..(height + slop)
                    if (insideExtended) {
                        onTap?.invoke()
                    }
                }
                return true
            }
            MotionEvent.ACTION_CANCEL -> {
                mainHandler.removeCallbacks(longPressRunnable)
                isPressedDown = false
                activePointerId = MotionEvent.INVALID_POINTER_ID
                dragUpProgress = 0f
                invalidate()
                return true
            }
        }
        return super.onTouchEvent(event)
    }
}
