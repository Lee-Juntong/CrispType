// SPDX-License-Identifier: LicenseRef-MITNC-1.1
// Rights-Reserved: TDM reserved under EU 2019/790 Art. 4(3) and global equivalents; see LICENSE.

package io.github.leejuntong.crisptype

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
import kotlin.math.abs

/**
 * Custom Canvas-rendered HyperOS Minimalist Keycap View (v1.2.0).
 */
class HyperOsKeyCapView(
    context: Context,
    var primaryText: String = "",
    var subText: String = "",
    var iconType: IconType = IconType.NONE,
    var isFuncKey: Boolean = false,
    var isDarkTheme: Boolean = false,
    var isActiveHighlight: Boolean = false,
    var isBilingualCnMode: Boolean = true,
    var bottomLeftRadiusDp: Float = 8.5f,
    var bottomRightRadiusDp: Float = 8.5f,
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

    private val mainHandler = Handler(Looper.getMainLooper())
    private var isPressedDown = false
    private var downX = 0f
    private var downY = 0f
    private var holdConsumed = false

    private val cardRect = RectF()
    private val shadowRect = RectF()
    private val cardPath = Path()
    private val shadowPath = Path()
    private val iconPath = Path()

    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val shadowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val primaryPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.CENTER
        typeface = Typeface.create("sans-serif", Typeface.NORMAL)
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

    private val longPressRunnable = Runnable {
        if (isPressedDown && !holdConsumed && onSwipeUpOrHold != null) {
            holdConsumed = true
            isPressedDown = false
            invalidate()
            onSwipeUpOrHold?.invoke()
        }
    }

    private fun dp(v: Float): Float =
        TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v, resources.displayMetrics)

    private fun sp(v: Float): Float =
        TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, v, resources.displayMetrics)

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 2f || h <= 2f) return

        val padH = dp(2.8f)
        val padTop = dp(3.0f)
        val padBot = dp(4.0f)
        val shadowOffset = dp(1.1f)

        val bgNormal = when {
            isActiveHighlight && iconType == IconType.SHIFT ->
                if (isDarkTheme) Color.parseColor("#3B82F6") else Color.parseColor("#DCE6FF")
            isFuncKey ->
                if (isDarkTheme) Color.parseColor("#1D2029") else Color.parseColor("#DFE3EA")
            else ->
                if (isDarkTheme) Color.parseColor("#2A2D39") else Color.parseColor("#FFFFFF")
        }
        val bgPressed = if (isDarkTheme) Color.parseColor("#3A3E4E") else Color.parseColor("#E3E7F0")
        val shadowColor = if (isDarkTheme) Color.parseColor("#0D0F14") else Color.parseColor("#CFD4DF")

        val txtColor = when {
            isActiveHighlight && iconType == IconType.SHIFT && isDarkTheme -> Color.WHITE
            isActiveHighlight && iconType == IconType.SHIFT -> Color.parseColor("#1D4ED8")
            else -> if (isDarkTheme) Color.parseColor("#F3F4F6") else Color.parseColor("#1A1C20")
        }
        val subColor = if (isDarkTheme) Color.parseColor("#868D9B") else Color.parseColor("#9AA0AA")

        val rTop = dp(8.5f)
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
        fillPaint.color = if (isPressedDown) bgPressed else bgNormal
        canvas.drawPath(cardPath, fillPaint)

        val cx = cardRect.centerX()
        val cy = cardRect.centerY()

        when (iconType) {
            IconType.SHIFT -> drawShiftVector(canvas, cx, cy, txtColor)
            IconType.BACKSPACE -> drawBackspaceVector(canvas, cx, cy, txtColor)
            IconType.RETURN_ARROW -> drawReturnVector(canvas, cx, cy, txtColor)
            IconType.SPACE_MIC -> drawSpaceMicVector(canvas, cx, cy, txtColor, subColor)
            IconType.LANG_SWITCH -> drawLangSwitchText(canvas, cx, cy, txtColor, subColor)
            IconType.NONE -> {
                if (subText.isNotEmpty()) {
                    subPaint.color = subColor
                    subPaint.textSize = sp(10.5f)
                    canvas.drawText(subText, cx, cardRect.top + dp(12.5f), subPaint)

                    primaryPaint.color = txtColor
                    primaryPaint.textSize = sp(20.5f)
                    val fm = primaryPaint.fontMetrics
                    val textBase = cy + dp(4.5f) - (fm.ascent + fm.descent) / 2f
                    canvas.drawText(primaryText, cx, textBase, primaryPaint)
                } else if (primaryText == "。") {
                    iconStrokePaint.color = txtColor
                    iconStrokePaint.strokeWidth = dp(1.75f)
                    canvas.drawCircle(cx, cy + dp(4.5f), dp(2.8f), iconStrokePaint)
                } else {
                    primaryPaint.color = txtColor
                    primaryPaint.textSize = if (primaryText.length == 1) sp(18.5f) else sp(15.5f)
                    val fm = primaryPaint.fontMetrics
                    val textBase = cy - (fm.ascent + fm.descent) / 2f
                    canvas.drawText(primaryText, cx, textBase, primaryPaint)
                }
            }
        }
    }

    private fun drawShiftVector(canvas: Canvas, cx: Float, cy: Float, color: Int) {
        iconStrokePaint.color = color
        iconStrokePaint.strokeWidth = dp(1.9f)
        val s = dp(8.5f)
        iconPath.reset()
        iconPath.moveTo(cx, cy - s)
        iconPath.lineTo(cx - s, cy + dp(0.5f))
        iconPath.lineTo(cx - s * 0.42f, cy + dp(0.5f))
        iconPath.lineTo(cx - s * 0.42f, cy + s * 0.78f)
        iconPath.lineTo(cx + s * 0.42f, cy + s * 0.78f)
        iconPath.lineTo(cx + s * 0.42f, cy + dp(0.5f))
        iconPath.lineTo(cx + s, cy + dp(0.5f))
        iconPath.close()
        canvas.drawPath(iconPath, iconStrokePaint)
    }

    private fun drawBackspaceVector(canvas: Canvas, cx: Float, cy: Float, color: Int) {
        iconStrokePaint.color = color
        iconStrokePaint.strokeWidth = dp(1.8f)
        val hw = dp(10.5f)
        val hh = dp(6.8f)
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
        val r = dp(2.9f)
        canvas.drawLine(crossCx - r, cy - r, crossCx + r, cy + r, iconStrokePaint)
        canvas.drawLine(crossCx + r, cy - r, crossCx - r, cy + r, iconStrokePaint)
    }

    private fun drawReturnVector(canvas: Canvas, cx: Float, cy: Float, color: Int) {
        iconStrokePaint.color = color
        iconStrokePaint.strokeWidth = dp(1.9f)
        val rightX = cx + dp(8.0f)
        val leftX = cx - dp(7.5f)
        val topY = cy - dp(4.5f)
        val midY = cy + dp(2.2f)
        val arrowR = dp(4.2f)

        iconPath.reset()
        iconPath.moveTo(rightX, topY)
        iconPath.lineTo(rightX, midY)
        iconPath.lineTo(leftX, midY)
        canvas.drawPath(iconPath, iconStrokePaint)

        canvas.drawLine(leftX, midY, leftX + arrowR, midY - arrowR, iconStrokePaint)
        canvas.drawLine(leftX, midY, leftX + arrowR, midY + arrowR, iconStrokePaint)
    }

    private fun drawSpaceMicVector(canvas: Canvas, cx: Float, cy: Float, trayColor: Int, micColor: Int) {
        iconStrokePaint.color = if (isActiveHighlight) Color.parseColor("#3B82F6") else micColor
        iconStrokePaint.strokeWidth = dp(1.5f)
        val micCy = cy - dp(3.5f)
        val capW = dp(2.5f)
        val capH = dp(4.2f)
        val capRect = RectF(cx - capW, micCy - capH, cx + capW, micCy + capH * 0.6f)
        canvas.drawRoundRect(capRect, capW, capW, iconStrokePaint)

        val arcR = dp(4.8f)
        val arcRect = RectF(cx - arcR, micCy - dp(2.5f), cx + arcR, micCy + dp(4.6f))
        canvas.drawArc(arcRect, 0f, 180f, false, iconStrokePaint)
        canvas.drawLine(cx, micCy + dp(4.6f), cx, micCy + dp(7.2f), iconStrokePaint)

        iconStrokePaint.color = trayColor
        iconStrokePaint.strokeWidth = dp(1.9f)
        val trayHalfW = dp(16.5f)
        val trayTopY = cy + dp(6.2f)
        val trayBotY = cy + dp(10.0f)
        iconPath.reset()
        iconPath.moveTo(cx - trayHalfW, trayTopY)
        iconPath.lineTo(cx - trayHalfW, trayBotY)
        iconPath.lineTo(cx + trayHalfW, trayBotY)
        iconPath.lineTo(cx + trayHalfW, trayTopY)
        canvas.drawPath(iconPath, iconStrokePaint)
    }

    private fun drawLangSwitchText(canvas: Canvas, cx: Float, cy: Float, mainColor: Int, mutedColor: Int) {
        val mainStr = if (isBilingualCnMode) "中" else "英"
        val subStr = if (isBilingualCnMode) "/英" else "/中"

        primaryPaint.color = mainColor
        primaryPaint.textSize = sp(16.0f)
        primaryPaint.textAlign = Paint.Align.LEFT

        subPaint.color = mutedColor
        subPaint.textSize = sp(11.0f)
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

    override fun onTouchEvent(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                isPressedDown = true
                holdConsumed = false
                downX = event.rawX
                downY = event.rawY
                invalidate()
                if (onSwipeUpOrHold != null) {
                    mainHandler.postDelayed(longPressRunnable, 310L)
                }
                return true
            }
            MotionEvent.ACTION_MOVE -> {
                val dy = event.rawY - downY
                val dx = event.rawX - downX
                if (!holdConsumed && onSwipeUpOrHold != null && dy < -dp(18f) && abs(dy) > abs(dx)) {
                    holdConsumed = true
                    mainHandler.removeCallbacks(longPressRunnable)
                    isPressedDown = false
                    invalidate()
                    onSwipeUpOrHold?.invoke()
                }
                return true
            }
            MotionEvent.ACTION_UP -> {
                mainHandler.removeCallbacks(longPressRunnable)
                val wasPressed = isPressedDown
                isPressedDown = false
                invalidate()
                if (!holdConsumed && wasPressed) {
                    onTap?.invoke()
                }
                return true
            }
            MotionEvent.ACTION_CANCEL -> {
                mainHandler.removeCallbacks(longPressRunnable)
                isPressedDown = false
                invalidate()
                return true
            }
        }
        return super.onTouchEvent(event)
    }
}
