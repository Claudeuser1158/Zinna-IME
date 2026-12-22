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
    /** 記号の段。2つあれば1段目・2段目、1つなら半分ずつに分ける。 */
    private val symbols: List<List<String>>,
    private val phrases: List<String>,
    private val emojis: List<List<String>>,
    private val onText: (text: String, cursorBack: Int) -> Unit,
    private val onBackspace: () -> Unit,
    /** 絵文字タブの「＋」。絵文字の一覧を開く。 */
    private val onMoreEmoji: () -> Unit,
    /** 文字とボタンの大きさの倍率（設定の「サブキーボードの大きさ」）。 */
    private val textScale: Float = 1f,
    /** 英数パネルを使わない設定のときだけ、ここに英数タブを出す。 */
    private val withAlnum: Boolean = true,
) : LinearLayout(context) {

    private enum class Tab(val title: String) { SYMBOLS("記号"), ALNUM("英数"), PHRASES("定型"), EMOJI("😊") }

    private var tab = Tab.PHRASES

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

    /** 記号・英数はメインキーボードのキーから開けるので、ここには出さない。 */
    private val shownTabs = listOf(Tab.PHRASES, Tab.EMOJI) + if (withAlnum) listOf(Tab.ALNUM) else emptyList()

    private val tabs = LinearLayout(context).apply { orientation = VERTICAL }
    private val rows = LinearLayout(context).apply { orientation = VERTICAL }

    init {
        orientation = HORIZONTAL
        setPadding(gap, gap, gap, gap)
        addView(tabs, LayoutParams(dp(76f * textScale.coerceAtLeast(0.75f)), LayoutParams.MATCH_PARENT))
        addView(rows, LayoutParams(0, LayoutParams.MATCH_PARENT, 1f))
        rebuild()
    }

    /** 英数タブを開く（もう開いていれば記号タブに戻す）。メインキーボードの「英数」キーから。 */
    fun showAlnum() {
        select(if (tab == Tab.ALNUM) Tab.PHRASES else Tab.ALNUM)
    }

    /** 記号タブに戻す。かなを打ち始めたとき、英数で隠れていた変換候補を出すために使う。 */
    fun resetTab() {
        if (tab != Tab.ALNUM) return
        select(Tab.PHRASES)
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
                    val all = shownTabs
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
            Tab.PHRASES -> twoRows(listOf(phrases), 14f, fixedWidth = null)
            Tab.EMOJI -> twoRows(emojis.toMutableList().also {
                // 一覧を開く「＋」は2段目の最後に
                if (it.size >= 2) it[1] = it[1] + MORE else it.add(0, it.removeFirstOrNull().orEmpty() + MORE)
            }, 20f, fixedWidth = 40f)
            Tab.ALNUM -> alnum()
        }
    }

    /** タブは2×2に並べる。 */
    private fun buildTabs() {
        tabs.removeAllViews()
        shownTabs.chunked(if (shownTabs.size <= 2) 1 else 2).forEach { pair ->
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

    /** 段が2つ決まっていればそのまま、1つなら半分ずつに分けて2段にする。 */
    private fun twoRows(lines: List<List<String>>, sizeSp: Float, fixedWidth: Float?) {
        val (top, bottom) = if (lines.size >= 2) {
            lines[0] to lines[1]
        } else {
            val items = lines.firstOrNull().orEmpty()
            val half = (items.size + 1) / 2
            items.take(half) to items.drop(half)
        }
        rows.addView(scrollRow(top, sizeSp, fixedWidth), LayoutParams(LayoutParams.MATCH_PARENT, 0, 1f))
        rows.addView(scrollRow(bottom, sizeSp, fixedWidth), LayoutParams(LayoutParams.MATCH_PARENT, 0, 1f))
    }

    private fun scrollRow(items: List<String>, sizeSp: Float, fixedWidth: Float?): HorizontalScrollView {
        val line = LinearLayout(context).apply { orientation = HORIZONTAL }
        for (s in items) {
            val view = if (s == MORE) {
                button("＋", modFill, 18f) { onMoreEmoji() }
            } else {
                // 定型文は「略称|本文」と書くと、ボタンには略称だけを出す
                val (face, body) = s.split('|', limit = 2).let { if (it.size == 2) it[0] to it[1] else s to s }
                val pair = body.length == 2 && body[0] in OPENERS
                button(face, keyFill, sizeSp, autoSize = fixedWidth != null) { onText(body, if (pair) 1 else 0) }
            }
            line.addView(
                view,
                LayoutParams(
                    if (fixedWidth == null) LayoutParams.WRAP_CONTENT else dp(fixedWidth * textScale.coerceAtLeast(0.7f)),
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

    /**
     * 英数：かなキーボードと同じフリック配置。左が英字（ABC・DEF…）、右がテンキー、端に「円・万円・歳・⌫」。
     * 英字は、タップで1文字目、左・上・右にはらうと2〜4文字目（ABC なら a・b・c）。
     */
    private fun alnum() {
        val pressed = ColorUtils.setAlphaComponent(theme.labelColor, 0x44)
        fun cs(t: String) = if (upper) t.uppercase() else t
        fun letters(chars: String, face: String) = MiniFlickKey(
            context, center = cs(chars[0].toString()),
            left = chars.getOrNull(1)?.let { cs(it.toString()) },
            up = chars.getOrNull(2)?.let { cs(it.toString()) },
            right = chars.getOrNull(3)?.let { cs(it.toString()) },
            fill = keyFill, pressedFill = pressed, labelColor = theme.labelColor,
            centerSp = 14f * textScale, face = if (upper) face.uppercase() else face, haptics = haptics,
        ) { onText(it, 0) }
        fun key(c: String, l: String? = null, u: String? = null, r: String? = null, d: String? = null, fill: Int = keyFill, sp: Float = 17f) =
            MiniFlickKey(
                context, center = c, left = l, up = u, right = r, down = d,
                fill = fill, pressedFill = pressed, labelColor = theme.labelColor, centerSp = sp * textScale, haptics = haptics,
            ) { out -> onText(out, if (out == "()") 1 else 0) }
        fun action(label: String, fill: Int, onTap: () -> Unit) = MiniFlickKey(
            context, center = label, fill = fill, pressedFill = pressed, labelColor = theme.labelColor,
            centerSp = 13f * textScale, haptics = haptics,
        ) { onTap() }

        val grid = listOf(
            listOf(
                key("@", "#", "/", "&", "_", fill = modFill, sp = 15f), letters("abc", "abc"), letters("def", "def"),
                key("1"), key("2"), key("3"), key("円", fill = modFill, sp = 14f),
            ),
            listOf(
                letters("ghi", "ghi"), letters("jkl", "jkl"), letters("mno", "mno"),
                key("4"), key("5"), key("6"), key("万円", fill = modFill, sp = 13f),
            ),
            listOf(
                letters("pqrs", "pqrs"), letters("tuv", "tuv"), letters("wxyz", "wxyz"),
                key("7"), key("8"), key("9"), key("歳", fill = modFill, sp = 14f),
            ),
            listOf(
                action(if (upper) "A→a" else "a→A", if (upper) accentFill else modFill) {
                    upper = !upper
                    rebuild()
                },
                key("()", "(", "'", ")", "\"", fill = modFill, sp = 14f),
                key(".", ",", "?", "!", "-", fill = modFill),
                key("%", "+", ":", "=", "×", fill = modFill, sp = 15f),
                key("0", ",", "/", ".", "-"),
                key("-", "~", "#", "/", "*", fill = modFill),
                action("⌫", modFill) { onBackspace() },
            ),
        )
        for (keys in grid) {
            val line = LinearLayout(context).apply { orientation = HORIZONTAL }
            keys.forEachIndexed { i, k ->
                // 英字とテンキーのあいだを少しあける
                val extra = if (i == 3 || i == 6) dp(4f) else 0
                line.addView(k, LayoutParams(0, LayoutParams.MATCH_PARENT, 1f).apply { setMargins(gap + extra, gap, gap, gap) })
            }
            rows.addView(line, LayoutParams(LayoutParams.MATCH_PARENT, 0, 1f))
        }
    }

    private fun button(
        text: String,
        fill: Int,
        sizeSp: Float,
        bold: Boolean = false,
        autoSize: Boolean = true,
        onClick: () -> Unit,
    ) =
        TextView(context).apply {
            this.text = text
            setTextColor(if (fill == accentFill) theme.onAccent else theme.labelColor)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, sizeSp * textScale)
            if (bold) typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            maxLines = 1
            includeFontPadding = false
            setPadding(dp(3f), 0, dp(3f), 0)
            // 幅が足りないときは文字を小さくして、全部見えるようにする（ABC が A だけにならないように）
            if (autoSize) {
                androidx.core.widget.TextViewCompat.setAutoSizeTextTypeUniformWithConfiguration(
                    this, 7, (sizeSp * textScale).toInt().coerceAtLeast(8), 1, TypedValue.COMPLEX_UNIT_SP,
                )
            }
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
