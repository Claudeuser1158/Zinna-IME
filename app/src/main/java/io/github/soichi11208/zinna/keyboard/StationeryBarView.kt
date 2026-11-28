package io.github.soichi11208.zinna.keyboard

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.util.TypedValue
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.graphics.ColorUtils
import io.github.soichi11208.zinna.theme.KeyboardTheme

/**
 * キーボードのすぐ上にいつも出ている「文具箱の段」。ことのは文具箱の上の段と同じ考え方で、
 * 左のタブ（記号・数字・ことば）を切り替え、右の2段のボタンをタップすると入力欄に直接入る。
 * 段は横にスクロールできるので、記号がいくつあっても並べられる。
 */
@SuppressLint("ViewConstructor")
class StationeryBarView(
    context: Context,
    private val theme: KeyboardTheme,
    private val haptics: Boolean,
    private val symbols: List<String>,
    private val phrases: List<String>,
    private val onText: (text: String, cursorBack: Int) -> Unit,
) : LinearLayout(context) {

    private enum class Tab(val title: String) { SYMBOLS("記号"), NUMBERS("数字"), PHRASES("ことば") }

    private var tab = Tab.SYMBOLS

    /** 数字タブの英字を大文字にしているか。 */
    private var upper = false
    private var keepScroll = false

    private val density = resources.displayMetrics.density
    private fun dp(v: Float) = (v * density).toInt()
    private val gap = dp(2f)

    private val keyFill = ColorUtils.setAlphaComponent(theme.labelColor, 0x1F)
    private val tabFill = ColorUtils.setAlphaComponent(theme.labelColor, 0x10)
    private val accentFill = theme.flickGuideColor

    private val tabs = LinearLayout(context).apply { orientation = VERTICAL }
    private val rows = LinearLayout(context).apply { orientation = VERTICAL }

    init {
        orientation = HORIZONTAL
        setPadding(gap, gap, gap, gap)
        addView(tabs, LayoutParams(dp(52f), LayoutParams.MATCH_PARENT))
        addView(rows, LayoutParams(0, LayoutParams.MATCH_PARENT, 1f))
        rebuild()
    }

    private fun rebuild() {
        tabs.removeAllViews()
        for (t in Tab.entries) {
            val selected = t == tab
            tabs.addView(
                button(t.title, if (selected) accentFill else tabFill, 12f, bold = selected) {
                    tab = t
                    rebuild()
                },
                LayoutParams(LayoutParams.MATCH_PARENT, 0, 1f).apply { setMargins(gap, gap, gap, gap) },
            )
        }
        val (top, bottom) = when (tab) {
            Tab.SYMBOLS -> symbols.take((symbols.size + 1) / 2) to symbols.drop((symbols.size + 1) / 2)
            Tab.NUMBERS -> NUMBERS_TOP to
                (listOf(CASE_KEY) + LETTERS.map { if (upper) it.uppercase() else it } + NUMBER_MARKS)
            Tab.PHRASES -> phrases.filterIndexed { i, _ -> i % 2 == 0 } to phrases.filterIndexed { i, _ -> i % 2 == 1 }
        }
        // 大文字・小文字を切り替えても、2段めのスクロール位置はそのままにする
        val keepX = if (keepScroll) (rows.getChildAt(1) as? HorizontalScrollView)?.scrollX ?: 0 else 0
        rows.removeAllViews()
        rows.addView(row(top), LayoutParams(LayoutParams.MATCH_PARENT, 0, 1f))
        val second = row(bottom)
        rows.addView(second, LayoutParams(LayoutParams.MATCH_PARENT, 0, 1f))
        if (keepX > 0) second.post { second.scrollTo(keepX, 0) }
        keepScroll = false
    }

    private fun row(items: List<String>): HorizontalScrollView {
        val line = LinearLayout(context).apply { orientation = HORIZONTAL }
        val phrase = tab == Tab.PHRASES
        for (s in items) {
            val pair = s.length == 2 && s[0] in OPENERS
            val size = when {
                phrase -> 14f
                tab == Tab.NUMBERS -> 19f
                else -> 18f
            }
            if (s == CASE_KEY) {
                line.addView(
                    button(if (upper) "A→a" else "a→A", if (upper) accentFill else tabFill, 13f) {
                        upper = !upper
                        keepScroll = true
                        rebuild()
                    },
                    LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.MATCH_PARENT).apply { setMargins(gap, gap, gap, gap) },
                )
                continue
            }
            line.addView(
                button(s, keyFill, size) { onText(s, if (pair) 1 else 0) },
                LayoutParams(
                    if (phrase) LayoutParams.WRAP_CONTENT else dp(if (tab == Tab.NUMBERS) 34f else 40f),
                    LayoutParams.MATCH_PARENT,
                ).apply { setMargins(gap, gap, gap, gap) },
            )
        }
        return HorizontalScrollView(context).apply {
            isHorizontalScrollBarEnabled = false
            addView(line, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.MATCH_PARENT))
        }
    }

    private fun button(text: String, fill: Int, sizeSp: Float, bold: Boolean = false, onClick: () -> Unit) =
        TextView(context).apply {
            this.text = text
            setTextColor(if (fill == accentFill) Color.WHITE else theme.labelColor)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, sizeSp)
            if (bold) typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            maxLines = 1
            includeFontPadding = false
            setPadding(dp(8f), 0, dp(8f), 0)
            background = GradientDrawable().apply {
                cornerRadius = 8f * density
                setColor(fill)
            }
            setOnClickListener {
                if (haptics) performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                onClick()
            }
        }

    companion object {
        private const val OPENERS = "（「『【［〔〈《(\"[{"
        private val NUMBERS_TOP = listOf("0", "1", "2", "3", "4", "5", "6", "7", "8", "9")
        private const val CASE_KEY = "\u0000case"
        private val LETTERS = ('a'..'z').map { it.toString() }
        /** 英字のあとに続ける、数字と一緒によく使う記号。 */
        private val NUMBER_MARKS = listOf("@", ".", ",", ":", "/", "-", "_", "%", "円", "+", "=", "()")
        /** 段の高さ（2段ぶん）。 */
        const val HEIGHT_DP = 92f
    }
}
