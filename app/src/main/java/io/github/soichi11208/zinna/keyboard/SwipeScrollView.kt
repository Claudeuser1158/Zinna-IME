package io.github.soichi11208.zinna.keyboard

import android.annotation.SuppressLint
import android.content.Context
import android.view.MotionEvent
import android.view.ViewConfiguration
import android.widget.ScrollView
import kotlin.math.abs

/** 縦はふつうにスクロール、横にはらうと [onSwipe]（次へ +1、前へ -1）。キーの上から始めてもよい。 */
@SuppressLint("ViewConstructor")
class SwipeScrollView(context: Context, private val onSwipe: (Int) -> Unit) : ScrollView(context) {
    private var downX = 0f
    private var downY = 0f
    private var horizontal = false
    private var decided = false
    private val slop = ViewConfiguration.get(context).scaledTouchSlop
    private val distance = 40 * resources.displayMetrics.density

    override fun dispatchTouchEvent(ev: MotionEvent): Boolean {
        when (ev.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                downX = ev.x
                downY = ev.y
                horizontal = false
                decided = false
            }
            MotionEvent.ACTION_MOVE -> {
                val dx = ev.x - downX
                val dy = ev.y - downY
                if (!decided && (abs(dx) > slop || abs(dy) > slop)) {
                    decided = true
                    horizontal = abs(dx) > abs(dy)
                    if (horizontal) {
                        // 押しかけていたキーは取り消す（文字を入れない・長押しにしない）
                        val cancel = MotionEvent.obtain(ev).apply { action = MotionEvent.ACTION_CANCEL }
                        super.dispatchTouchEvent(cancel)
                        cancel.recycle()
                    }
                }
                if (horizontal) {
                    getChildAt(0)?.translationX = dx * 0.5f
                    return true
                }
            }
            MotionEvent.ACTION_UP -> if (horizontal) {
                horizontal = false
                val dx = ev.x - downX
                if (abs(dx) >= distance) onSwipe(if (dx < 0) 1 else -1) else settle()
                return true
            }
            MotionEvent.ACTION_CANCEL -> if (horizontal) {
                horizontal = false
                settle()
                return true
            }
        }
        if (horizontal) return true
        return super.dispatchTouchEvent(ev)
    }

    /** 動かさずに元の位置へ戻す。 */
    fun settle() {
        getChildAt(0)?.animate()?.translationX(0f)?.setDuration(120)?.withEndAction(null)?.start()
    }

    /** 横にすべって入れかわる動き。まんなかで [change] を呼ぶ。 */
    fun slide(direction: Int, change: () -> Unit) {
        val child = getChildAt(0) ?: return change()
        val w = width.toFloat()
        child.animate().translationX(-direction * w).setDuration(90).withEndAction {
            change()
            child.translationX = direction * w
            child.animate().translationX(0f).setDuration(130).withEndAction(null).start()
        }.start()
    }
}
