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
 * キーボードの上にいつも出ている「サブキーボード」。左のタブ（記号・英数・定型・絵文字）を切り替え、
 * 右のボタンをタップすると入力欄に直接入る。
 *
 * 記号・定型・絵文字は2段で、横にスクロールできる。英数は予測変換を使わないので、変換候補の段の
 * 場所まで使って大きなキー（数字＋英字のQWERTY）を出す。その切り替えは [onWideChanged] で知らせる。
 */
@SuppressLint("ViewConstructor")
class StationeryBarView(
    context: Context,
    private val theme: KeyboardTheme,
    private val haptics: Boolean,
    private val symbols: List<String>,
    private val phrases: List<String>,
    private val emojis: List<String>,
    private val onText: (text: String, cursorBack: Int) -> Unit,
    private val onBackspace: () -> Unit,
    /** 絵文字タブの「＋」。絵文字の一覧を開く。 */
    private val onMoreEmoji: () -> Unit,
) : LinearLayout(context) {

    private enum class Tab(val title: String) { SYMBOLS("記号"), ALNUM("英数"), PHRASES("定型"), EMOJI("😊") }

    private var tab = Tab.SYMBOLS

    /** 英数タブ（大きく広がる）を出しているか。 */
    val isWide: Boolean get() = tab == Tab.ALNUM

    /** 英数タブに入る／出るときに呼ばれる。サービスが変換候補の段を隠して高さを譲る。 */
    var onWideChanged: ((Boolean) -> Unit)? = null

    private var upper = false

    private val density = resources.displayMetrics.density
    private fun dp(v: Float) = (v * density).toInt()
    private val gap = dp(2f)

    private val keyFill = ColorUtils.setAlphaComponent(theme.labelColor, 0x1F)
    private val modFill = ColorUtils.setAlphaComponent(theme.labelColor, 0x33)
    private val tabFill = ColorUtils.setAlphaComponent(theme.labelColor, 0x10)
    private val accentFill = theme.flickGuideColor

    private val tabs = LinearLayout(context).apply { orientation = VERTICAL }
    private val rows = LinearLayout(context).apply { orientation = VERTICAL }

    init {
        orientation = HORIZONTAL
        setPadding(gap, gap, gap, gap)
        addView(tabs, LayoutParams(dp(76f), LayoutParams.MATCH_PARENT))
        addView(rows, LayoutParams(0, LayoutParams.MATCH_PARENT, 1f))
        rebuild()
    }

    /** 記号タブに戻す。かなを打ち始めたとき、英数で隠れていた変換候補を出すために使う。 */
    fun resetTab() {
        if (tab == Tab.SYMBOLS) return
        select(Tab.SYMBOLS)
    }

    // ---- 上下になぞってタブを切り替える ------------------------------------------------------------
    // 段は横にスクロールするので、切り替えは縦のなぞりにする（下へ＝次のタブ、上へ＝前のタブ）

    private var swipeDownX = 0f
    private var swipeDownY = 0f
    private var swiping = false

    override fun onInterceptTouchEvent(ev: android.view.MotionEvent): Boolean {
        when (ev.actionMasked) {
            android.view.MotionEvent.ACTION_DOWN -> {
                swipeDownX = ev.x
                swipeDownY = ev.y
                swiping = false
            }
            android.view.MotionEvent.ACTION_MOVE -> {
                val dx = ev.x - swipeDownX
                val dy = ev.y - swipeDownY
                if (!swiping && kotlin.math.abs(dy) > dp(SWIPE_DP) && kotlin.math.abs(dy) > 2 * kotlin.math.abs(dx)) {
                    swiping = true
                    val all = Tab.entries
                    val next = (all.indexOf(tab) + (if (dy > 0) 1 else -1) + all.size) % all.size
                    if (haptics) performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                    select(all[next])
                    return true
                }
            }
        }
        return swiping
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(event: android.view.MotionEvent): Boolean {
        if (event.actionMasked == android.view.MotionEvent.ACTION_UP ||
            event.actionMasked == android.view.MotionEvent.ACTION_CANCEL) swiping = false
        return swiping
    }

    private fun select(t: Tab) {
        val wasWide = isWide
        tab = t
        rebuild()
        if (wasWide != isWide) onWideChanged?.invoke(isWide)
    }

    private fun rebuild() {
        buildTabs()
        rows.removeAllViews()
        when (tab) {
            Tab.SYMBOLS -> twoRows(symbols, 18f, fixedWidth = 40f)
            Tab.PHRASES -> twoRows(phrases, 14f, fixedWidth = null)
            Tab.EMOJI -> twoRows(emojis + MORE, 20f, fixedWidth = 40f)
            Tab.ALNUM -> alnum()
        }
    }

    /** タブは2×2に並べる。 */
    private fun buildTabs() {
        tabs.removeAllViews()
        Tab.entries.chunked(2).forEach { pair ->
            val line = LinearLayout(context).apply { orientation = HORIZONTAL }
            pair.forEach { t ->
                val selected = t == tab
                line.addView(
                    button(t.title, if (selected) accentFill else tabFill, if (t == Tab.EMOJI) 15f else 12f, bold = selected) {
                        select(t)
                    },
                    LayoutParams(0, LayoutParams.MATCH_PARENT, 1f).apply { setMargins(gap, gap, gap, gap) },
                )
            }
            tabs.addView(line, LayoutParams(LayoutParams.MATCH_PARENT, 0, 1f))
        }
    }

    // ---- 2段・横スクロール（記号・定型・絵文字） ------------------------------------------------

    private fun twoRows(items: List<String>, sizeSp: Float, fixedWidth: Float?) {
        val half = (items.size + 1) / 2
        rows.addView(scrollRow(items.take(half), sizeSp, fixedWidth), LayoutParams(LayoutParams.MATCH_PARENT, 0, 1f))
        rows.addView(scrollRow(items.drop(half), sizeSp, fixedWidth), LayoutParams(LayoutParams.MATCH_PARENT, 0, 1f))
    }

    private fun scrollRow(items: List<String>, sizeSp: Float, fixedWidth: Float?): HorizontalScrollView {
        val line = LinearLayout(context).apply { orientation = HORIZONTAL }
        for (s in items) {
            val view = if (s == MORE) {
                button("＋", modFill, 18f) { onMoreEmoji() }
            } else {
                val pair = s.length == 2 && s[0] in OPENERS
                button(s, keyFill, sizeSp) { onText(s, if (pair) 1 else 0) }
            }
            line.addView(
                view,
                LayoutParams(
                    if (fixedWidth == null) LayoutParams.WRAP_CONTENT else dp(fixedWidth),
                    LayoutParams.MATCH_PARENT,
                ).apply { setMargins(gap, gap, gap, gap) },
            )
        }
        return HorizontalScrollView(context).apply {
            isHorizontalScrollBarEnabled = false
            addView(line, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.MATCH_PARENT))
        }
    }

    // ---- 英数（広がる） --------------------------------------------------------------------------

    private fun alnum() {
        val letters = { s: String -> if (upper) s.uppercase() else s }
        val layout = listOf(
            "0123456789".map { it.toString() } + "/",
            "qwertyuiop".map { letters(it.toString()) },
            "asdfghjkl".map { letters(it.toString()) } + "-",
            listOf(SHIFT) + "zxcvbnm".map { letters(it.toString()) } + listOf(".", BACKSPACE),
            listOf("@", "/", ":", "_", "%", "円", ",", "()", "+", "="),
        )
        for (keys in layout) {
            val line = LinearLayout(context).apply { orientation = HORIZONTAL }
            for (k in keys) {
                val view = when (k) {
                    SHIFT -> button(if (upper) "ABC" else "abc", if (upper) accentFill else modFill, 12f) {
                        upper = !upper
                        rebuild()
                    }
                    BACKSPACE -> button("⌫", modFill, 16f) { onBackspace() }
                    else -> button(k, if (k[0].isLetterOrDigit()) keyFill else modFill, 17f) {
                        onText(k, if (k == "()") 1 else 0)
                    }
                }
                val weight = if (k == SHIFT || k == BACKSPACE) 1.5f else 1f
                line.addView(view, LayoutParams(0, LayoutParams.MATCH_PARENT, weight).apply { setMargins(gap, gap, gap, gap) })
            }
            rows.addView(line, LayoutParams(LayoutParams.MATCH_PARENT, 0, 1f))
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
            setPadding(dp(6f), 0, dp(6f), 0)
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
        private const val SHIFT = "\u0000shift"
        private const val BACKSPACE = "\u0000bs"
        private const val MORE = "\u0000more"
        private const val SWIPE_DP = 28f
        /** 段の高さ（2段ぶん）。 */
        const val HEIGHT_DP = 92f
    }
}
