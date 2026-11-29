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
            }
            MotionEvent.ACTION_UP -> {
                pressed = false
                invalidate()
                val dx = event.x - downX
                val dy = event.y - downY
                val threshold = 18 * density
                val out = when {
                    abs(dx) < threshold && abs(dy) < threshold -> center
                    abs(dx) >= abs(dy) -> if (dx < 0) left else right
                    else -> if (dy < 0) up else down
                } ?: center
                onOutput(out)
            }
            MotionEvent.ACTION_CANCEL -> {
                pressed = false
                invalidate()
            }
        }
        return true
    }
}
