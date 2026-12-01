package io.github.soichi11208.zinna.keyboard

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import kotlin.math.abs

/**
 * サブキーボード用の小さなフリックキー。かなキーボードと同じく、タップで真ん中、
 * 左・上・右・下にはらうとそれぞれの文字。まわりの文字は小さく端に描いておく。
 */
@SuppressLint("ViewConstructor")
class MiniFlickKey(
    context: Context,
    private val center: String,
    private val left: String? = null,
    private val up: String? = null,
    private val right: String? = null,
    private val down: String? = null,
    private val fill: Int,
    private val pressedFill: Int,
    private val labelColor: Int,
    private val centerSp: Float = 17f,
    /** 真ん中の文字とちがう見出しを出したいとき（"ABC" など）。 */
    private val face: String = center,
    private val haptics: Boolean = false,
    private val onOutput: (String) -> Unit,
) : View(context) {

    private val density = resources.displayMetrics.density
    private val rect = RectF()
    private val bg = Paint(Paint.ANTI_ALIAS_FLAG)
    private val big = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = labelColor
        textAlign = Paint.Align.CENTER
        textSize = centerSp * resources.displayMetrics.scaledDensity
    }
    private val small = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = labelColor
        alpha = 0x99
        textAlign = Paint.Align.CENTER
        textSize = 9f * resources.displayMetrics.scaledDensity
    }

    private var downX = 0f
    private var downY = 0f
    private var pressed = false

    private val hasFlicks = listOfNotNull(left, up, right, down).isNotEmpty()

    /** 押している間に出す十字のガイド（真ん中＋4方向）。 */
    private var guide: android.widget.PopupWindow? = null
    private var guideView: CrossGuide? = null

    private fun direction(dx: Float, dy: Float): Int {
        val threshold = 18 * density
        return when {
            abs(dx) < threshold && abs(dy) < threshold -> 0
            abs(dx) >= abs(dy) -> if (dx < 0) 1 else 3
            else -> if (dy < 0) 2 else 4
        }
    }

    private fun showGuide() {
        if (!hasFlicks || windowToken == null) return
        val cell = maxOf(width, height, (40 * density).toInt())
        val view = CrossGuide(context, arrayOf(center, left, up, right, down), cell)
        val size = cell * 3
        val popup = android.widget.PopupWindow(view, size, size, false).apply {
            isClippingEnabled = false
            isTouchable = false
        }
        val loc = IntArray(2)
        getLocationInWindow(loc)
        val x = loc[0] + width / 2 - size / 2
        val y = loc[1] + height / 2 - size / 2
        runCatching { popup.showAtLocation(this, android.view.Gravity.NO_GRAVITY, x, y) }
        guide = popup
        guideView = view
    }

    private fun hideGuide() {
        runCatching { guide?.dismiss() }
        guide = null
        guideView = null
    }

    override fun onDetachedFromWindow() {
        super.onDetachedFromWindow()
        hideGuide()
    }

    /** 十字のガイド。押している方向の文字を色つきにする。 */
    private inner class CrossGuide(context: Context, private val labels: Array<String?>, private val cell: Int) : View(context) {
        var selected = 0
            set(value) {
                if (field != value) {
                    field = value
                    invalidate()
                }
            }
        private val boxPaint = Paint(Paint.ANTI_ALIAS_FLAG)
        private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            textAlign = Paint.Align.CENTER
            textSize = 20f * resources.displayMetrics.scaledDensity
        }
        private val r = RectF()

        override fun onDraw(canvas: Canvas) {
            // 真ん中、左、上、右、下 の順に、セルの位置
            val positions = arrayOf(1 to 1, 0 to 1, 1 to 0, 2 to 1, 1 to 2)
            for (i in labels.indices) {
                val label = labels[i] ?: continue
                val (cx, cy) = positions[i]
                r.set(cx * cell + 2f, cy * cell + 2f, (cx + 1) * cell - 2f, (cy + 1) * cell - 2f)
                // 半透明のキーの色を、文字が読める不透明な下地に重ねる
                val base = if (androidx.core.graphics.ColorUtils.calculateLuminance(labelColor) < 0.5) {
                    android.graphics.Color.WHITE
                } else {
                    android.graphics.Color.rgb(40, 40, 48)
                }
                boxPaint.color = androidx.core.graphics.ColorUtils.compositeColors(
                    if (i == selected) pressedFill else fill, base,
                )
                canvas.drawRoundRect(r, 8 * density, 8 * density, boxPaint)
                textPaint.color = labelColor
                var size = 20f * resources.displayMetrics.scaledDensity
                textPaint.textSize = size
                while (textPaint.measureText(label) > cell * 0.9f && size > 8 * density) {
                    size -= density
                    textPaint.textSize = size
                }
                val ty = r.centerY() - (textPaint.descent() + textPaint.ascent()) / 2f
                canvas.drawText(label, r.centerX(), ty, textPaint)
            }
        }
    }

    override fun onDraw(canvas: Canvas) {
        rect.set(0f, 0f, width.toFloat(), height.toFloat())
        bg.color = if (pressed) pressedFill else fill
        canvas.drawRoundRect(rect, 7 * density, 7 * density, bg)
        // 真ん中の文字が幅に入りきらなければ縮める
        var size = centerSp * resources.displayMetrics.scaledDensity
        big.textSize = size
        while (big.measureText(face) > width * 0.86f && size > 7 * density) {
            size -= density
            big.textSize = size
        }
        val cy = height / 2f - (big.descent() + big.ascent()) / 2f
        canvas.drawText(face, width / 2f, cy, big)
        // 小さいフリック文字は、どこにあるかがわかる程度に端へ（せまいときは描かない）
        if (height > 30 * density) {
            val pad = 3 * density
            left?.let { canvas.drawText(it, pad + small.measureText(it) / 2, height / 2f + small.textSize / 3, small) }
            right?.let { canvas.drawText(it, width - pad - small.measureText(it) / 2, height / 2f + small.textSize / 3, small) }
            up?.let { canvas.drawText(it, width / 2f, pad + small.textSize, small) }
            down?.let { canvas.drawText(it, width / 2f, height - pad, small) }
        }
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                downX = event.x
                downY = event.y
                pressed = true
                if (haptics) performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                parent?.requestDisallowInterceptTouchEvent(true)
                invalidate()
                showGuide()
            }
            MotionEvent.ACTION_MOVE -> {
                guideView?.selected = direction(event.x - downX, event.y - downY)
            }
            MotionEvent.ACTION_UP -> {
                pressed = false
                invalidate()
                hideGuide()
                val out = when (direction(event.x - downX, event.y - downY)) {
                    1 -> left
                    2 -> up
                    3 -> right
                    4 -> down
                    else -> center
                } ?: center
                onOutput(out)
            }
            MotionEvent.ACTION_CANCEL -> {
                pressed = false
                invalidate()
                hideGuide()
            }
        }
        return true
    }
}
