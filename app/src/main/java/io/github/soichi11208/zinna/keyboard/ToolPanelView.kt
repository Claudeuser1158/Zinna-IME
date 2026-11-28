package io.github.soichi11208.zinna.keyboard

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Handler
import android.os.Looper
import android.util.TypedValue
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.core.graphics.ColorUtils
import io.github.soichi11208.zinna.theme.KeyboardTheme

/**
 * キーボードの代わりに出るパネル。「文具箱」（記号・数字・定型文）と「編集」（カーソル移動・選択・コピペ）。
 *
 * パネルは文字を自分で入れない。何が押されたかを [Listener] に伝えるだけで、エディタへの書き込みは
 * IME サービスが変換中の文字の確定と合わせて行う。
 */
@SuppressLint("ViewConstructor")
class ToolPanelView(
    context: Context,
    private val theme: KeyboardTheme,
    private val haptics: Boolean,
    private val symbols: List<String>,
    private val phrases: List<String>,
    private val listener: Listener,
    /** クリップボードの履歴（新しい順）。開くたびに読み直す。 */
    private val clipHistory: () -> List<String> = { emptyList() },
    /** ピン留めして保存した文章。 */
    private val pinnedClips: () -> List<String> = { emptyList() },
    /** 呼び出すアプリ（名前と URL）。 */
    private val apps: List<Pair<String, String>> = emptyList(),
) : LinearLayout(context) {

    interface Listener {
        /**
         * 文字を入れる。
         * @param cursorBack 入れたあとカーソルを左に戻す文字数（かっこの間に置くため）
         * @param close 入れたらキーボードに戻るか
         */
        fun onToolText(text: String, cursorBack: Int, close: Boolean)
        fun onToolEdit(command: EditCommand, selecting: Boolean)
        fun onToolClose()
        fun onClipPin(text: String, pin: Boolean) {}
        fun onClipClearHistory() {}
        fun onOpenApp(url: String) {}
    }

    enum class EditCommand { LEFT, RIGHT, UP, DOWN, LINE_START, LINE_END, SELECT_ALL, COPY, CUT, PASTE, BACKSPACE }

    enum class Mode { SYMBOLS, NUMBERS, PHRASES, EDIT, CLIPBOARD, APPS }

    var mode: Mode = Mode.SYMBOLS
        set(value) {
            field = value
            if (value != Mode.EDIT) selecting = false
            rebuild()
        }

    /** 編集パネルの「選択」がオンのとき、矢印キーは範囲を広げる。 */
    private var selecting = false

    private val header = LinearLayout(context).apply {
        orientation = HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
    }
    private val body = FrameLayout(context)
    private val repeatHandler = Handler(Looper.getMainLooper())

    private val density = resources.displayMetrics.density
    private fun dp(v: Float) = (v * density).toInt()
    private val gap = dp(theme.keyGapDp.coerceAtLeast(2f))

    /** キーの面の色。flatKeys のテーマでも押せる場所が分かるよう、うっすら面を付ける。 */
    private val keyFill = if (theme.flatKeys) ColorUtils.setAlphaComponent(theme.labelColor, 0x1F) else theme.keyColor
    private val modifierFill = if (theme.flatKeys) ColorUtils.setAlphaComponent(theme.labelColor, 0x33) else theme.modifierKeyColor
    private val accentFill = theme.flickGuideColor

    init {
        orientation = VERTICAL
        addView(header, LayoutParams(LayoutParams.MATCH_PARENT, dp(44f)))
        addView(body, LayoutParams(LayoutParams.MATCH_PARENT, 0, 1f))
        rebuild()
    }

    override fun onDetachedFromWindow() {
        super.onDetachedFromWindow()
        repeatHandler.removeCallbacksAndMessages(null)
    }

    private fun rebuild() {
        repeatHandler.removeCallbacksAndMessages(null)
        buildHeader()
        body.removeAllViews()
        body.addView(
            when (mode) {
                Mode.SYMBOLS -> buildSymbols()
                Mode.NUMBERS -> buildNumbers()
                Mode.PHRASES -> buildPhrases()
                Mode.EDIT -> buildEdit()
                Mode.CLIPBOARD -> buildClipboard()
                Mode.APPS -> buildApps()
            },
            FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT),
        )
    }

    // ---- header ------------------------------------------------------------------------------

    private fun buildHeader() {
        header.removeAllViews()
        header.addView(key("⌨ もどる", modifierFill, sizeSp = 14f) { listener.onToolClose() }, headerParams(1.3f))
        val title = when (mode) {
            Mode.EDIT -> "テキスト編集"
            Mode.CLIPBOARD -> "クリップボード"
            Mode.APPS -> "アプリを呼び出す"
            else -> null
        }
        if (title != null) {
            header.addView(label(title), headerParams(3f))
            return
        }
        for ((m, title) in listOf(Mode.SYMBOLS to "記号", Mode.NUMBERS to "数字", Mode.PHRASES to "定型文")) {
            val fill = if (mode == m) accentFill else keyFill
            header.addView(key(title, fill, sizeSp = 14f, bold = mode == m) { mode = m }, headerParams(1f))
        }
    }

    private fun headerParams(weight: Float) =
        LayoutParams(0, LayoutParams.MATCH_PARENT, weight).apply { setMargins(gap, gap, gap, gap) }

    // ---- 記号 ---------------------------------------------------------------------------------

    private fun buildSymbols(): View {
        val columns = 6
        val grid = LinearLayout(context).apply { orientation = VERTICAL }
        symbols.chunked(columns).forEach { rowItems ->
            val row = LinearLayout(context).apply { orientation = HORIZONTAL }
            for (s in rowItems) {
                // 2文字のかっこは対として入れ、カーソルを間に置く
                val pair = s.length == 2 && s[0] in OPENERS
                row.addView(key(s, keyFill, sizeSp = 20f) {
                    listener.onToolText(s, if (pair) 1 else 0, close = true)
                }, cell(1f, dp(52f)))
            }
            repeat(columns - rowItems.size) { row.addView(View(context), cell(1f, dp(52f))) }
            grid.addView(row)
        }
        return ScrollView(context).apply {
            isVerticalScrollBarEnabled = false
            addView(grid)
        }
    }

    // ---- 数字 ---------------------------------------------------------------------------------

    private fun buildNumbers(): View {
        val rows = listOf(
            listOf("1", "2", "3", "⌫"),
            listOf("4", "5", "6", "/"),
            listOf("7", "8", "9", ":"),
            listOf(",", "0", ".", "-"),
        )
        return column(rows.map { items ->
            row(items.map { s ->
                if (s == "⌫") {
                    repeatingKey("⌫", modifierFill) { listener.onToolEdit(EditCommand.BACKSPACE, false) } to 1f
                } else {
                    val fill = if (s[0].isDigit()) keyFill else modifierFill
                    key(s, fill, sizeSp = 24f) { listener.onToolText(s, 0, close = false) } to 1f
                }
            })
        })
    }

    // ---- 定型文 -------------------------------------------------------------------------------

    private fun buildPhrases(): View {
        val list = LinearLayout(context).apply { orientation = VERTICAL }
        if (phrases.isEmpty()) {
            list.addView(label("設定アプリの「文具箱」で定型文を登録できます"), cell(1f, dp(56f)))
        }
        for (p in phrases) {
            list.addView(
                key(p, keyFill, sizeSp = 16f, gravity = Gravity.CENTER_VERTICAL or Gravity.START) {
                    listener.onToolText(p, 0, close = true)
                },
                LayoutParams(LayoutParams.MATCH_PARENT, dp(50f)).apply { setMargins(gap, gap, gap, gap) },
            )
        }
        return ScrollView(context).apply {
            isVerticalScrollBarEnabled = false
            addView(list)
        }
    }

    // ---- 編集 ---------------------------------------------------------------------------------

    private fun buildEdit(): View {
        fun edit(c: EditCommand) = listener.onToolEdit(c, selecting)
        val left = repeatingKey("◀", keyFill) { edit(EditCommand.LEFT) }
        val right = repeatingKey("▶", keyFill) { edit(EditCommand.RIGHT) }
        val middle = column(listOf(
            row(listOf(repeatingKey("▲", keyFill) { edit(EditCommand.UP) } to 1f)),
            row(listOf(key("選択", if (selecting) accentFill else modifierFill, sizeSp = 16f, bold = selecting) {
                selecting = !selecting
                rebuild()
            } to 1f)),
            row(listOf(repeatingKey("▼", keyFill) { edit(EditCommand.DOWN) } to 1f)),
        ))
        val actions = column(listOf(
            row(listOf(key("すべて選択", modifierFill, sizeSp = 14f) {
                selecting = false
                edit(EditCommand.SELECT_ALL)
                rebuild()
            } to 1f)),
            row(listOf(
                key("コピー", modifierFill, sizeSp = 14f) { edit(EditCommand.COPY); selecting = false; rebuild() } to 1f,
                key("切り取り", modifierFill, sizeSp = 14f) { edit(EditCommand.CUT); selecting = false; rebuild() } to 1f,
            )),
            row(listOf(key("貼り付け", modifierFill, sizeSp = 14f) { edit(EditCommand.PASTE); selecting = false; rebuild() } to 1f)),
        ))
        val top = LinearLayout(context).apply {
            orientation = HORIZONTAL
            addView(left, cell(1f, LayoutParams.MATCH_PARENT))
            addView(middle, LayoutParams(0, LayoutParams.MATCH_PARENT, 1.2f))
            addView(right, cell(1f, LayoutParams.MATCH_PARENT))
            addView(actions, LayoutParams(0, LayoutParams.MATCH_PARENT, 1.6f))
        }
        val bottom = row(listOf(
            repeatingKey("|◀ 行頭", modifierFill, sizeSp = 14f) { edit(EditCommand.LINE_START) } to 1f,
            repeatingKey("行末 ▶|", modifierFill, sizeSp = 14f) { edit(EditCommand.LINE_END) } to 1f,
            repeatingKey("⌫", modifierFill) { listener.onToolEdit(EditCommand.BACKSPACE, false) } to 1f,
        ))
        return LinearLayout(context).apply {
            orientation = VERTICAL
            addView(top, LayoutParams(LayoutParams.MATCH_PARENT, 0, 3f))
            addView(bottom, LayoutParams(LayoutParams.MATCH_PARENT, 0, 1f))
        }
    }

    // ---- クリップボード -----------------------------------------------------------------------

    private fun buildClipboard(): View {
        val list = LinearLayout(context).apply { orientation = VERTICAL }
        val pinned = pinnedClips()
        val history = clipHistory().filter { it !in pinned }
        fun section(title: String) = list.addView(
            label(title).apply {
                gravity = Gravity.CENTER_VERTICAL or Gravity.START
                setPadding(dp(8f), 0, 0, 0)
                typeface = Typeface.DEFAULT_BOLD
            },
            LayoutParams(LayoutParams.MATCH_PARENT, dp(30f)),
        )
        section("📌 保存した文章")
        if (pinned.isEmpty()) list.addView(hint("履歴の「📌」で、ここにずっと残せます"))
        pinned.forEach { list.addView(clipRow(it, pinned = true)) }
        section("🕘 履歴")
        if (history.isEmpty()) list.addView(hint("コピーした文章がここにたまります"))
        history.forEach { list.addView(clipRow(it, pinned = false)) }
        if (history.isNotEmpty()) {
            list.addView(
                key("履歴をすべて消す", modifierFill, sizeSp = 13f) {
                    listener.onClipClearHistory()
                    rebuild()
                },
                LayoutParams(LayoutParams.MATCH_PARENT, dp(40f)).apply { setMargins(gap, dp(8f), gap, gap) },
            )
        }
        return ScrollView(context).apply {
            isVerticalScrollBarEnabled = true
            addView(list)
        }
    }

    private fun hint(text: String) = label(text).apply {
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
        alpha = 0.7f
        setPadding(dp(8f), dp(6f), dp(8f), dp(6f))
    }

    /** 1件ぶん。本文（2行まで）をタップで入力、右のボタンでピン留め／解除。 */
    private fun clipRow(text: String, pinned: Boolean): View {
        val body = TextView(context).apply {
            this.text = text.trim()
            setTextColor(theme.labelColor)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
            maxLines = 2
            ellipsize = android.text.TextUtils.TruncateAt.END
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(12f), dp(8f), dp(8f), dp(8f))
            background = keyBackground(keyFill)
            setOnClickListener {
                if (haptics) performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                listener.onToolText(text, 0, close = true)
            }
        }
        val pin = key(if (pinned) "外す" else "📌", if (pinned) modifierFill else keyFill, sizeSp = 14f) {
            listener.onClipPin(text, !pinned)
            rebuild()
        }
        return LinearLayout(context).apply {
            orientation = HORIZONTAL
            addView(body, LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f).apply { setMargins(gap, gap, gap, gap) })
            addView(pin, LayoutParams(dp(56f), LayoutParams.MATCH_PARENT).apply { setMargins(gap, gap, gap, gap) })
        }
    }

    // ---- アプリ --------------------------------------------------------------------------------

    private fun buildApps(): View {
        val grid = LinearLayout(context).apply { orientation = VERTICAL }
        if (apps.isEmpty()) grid.addView(hint("設定の「アプリの呼び出し」で登録できます"))
        apps.chunked(2).forEach { pair ->
            val row = LinearLayout(context).apply { orientation = HORIZONTAL }
            pair.forEach { (name, url) ->
                row.addView(key(name, keyFill, sizeSp = 15f) { listener.onOpenApp(url) }, cell(1f, dp(52f)))
            }
            if (pair.size == 1) row.addView(View(context), cell(1f, dp(52f)))
            grid.addView(row)
        }
        return ScrollView(context).apply {
            isVerticalScrollBarEnabled = false
            addView(grid)
        }
    }

    // ---- building blocks -----------------------------------------------------------------------

    private fun column(rows: List<View>): LinearLayout = LinearLayout(context).apply {
        orientation = VERTICAL
        for (r in rows) addView(r, LayoutParams(LayoutParams.MATCH_PARENT, 0, 1f))
    }

    private fun row(items: List<Pair<View, Float>>): LinearLayout = LinearLayout(context).apply {
        orientation = HORIZONTAL
        for ((v, w) in items) addView(v, cell(w, LayoutParams.MATCH_PARENT))
    }

    private fun cell(weight: Float, height: Int) =
        LayoutParams(0, height, weight).apply { setMargins(gap, gap, gap, gap) }

    private fun keyBackground(fill: Int) = GradientDrawable().apply {
        cornerRadius = theme.keyCornerRadiusDp * density
        setColor(fill)
    }

    private fun label(text: String) = TextView(context).apply {
        this.text = text
        setTextColor(theme.labelColor)
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
        gravity = Gravity.CENTER
    }

    private fun key(
        text: String,
        fill: Int,
        sizeSp: Float = 18f,
        bold: Boolean = false,
        gravity: Int = Gravity.CENTER,
        onClick: () -> Unit,
    ) = TextView(context).apply {
        this.text = text
        setTextColor(if (fill == accentFill) Color.WHITE else theme.labelColor)
        setTextSize(TypedValue.COMPLEX_UNIT_SP, sizeSp)
        if (bold) typeface = Typeface.DEFAULT_BOLD
        this.gravity = gravity
        maxLines = 1
        ellipsize = android.text.TextUtils.TruncateAt.END
        setPadding(dp(12f), 0, dp(12f), 0)
        background = keyBackground(fill)
        setOnClickListener {
            if (haptics) performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
            onClick()
        }
    }

    /** 押しっぱなしでくり返すキー（矢印・削除）。 */
    @SuppressLint("ClickableViewAccessibility")
    private fun repeatingKey(text: String, fill: Int, sizeSp: Float = 22f, action: () -> Unit): TextView {
        val view = key(text, fill, sizeSp) {}
        val pressedFill = theme.keyPressedColor
        view.setOnClickListener(null)
        val tick = object : Runnable {
            override fun run() {
                action()
                repeatHandler.postDelayed(this, REPEAT_INTERVAL_MS)
            }
        }
        view.setOnTouchListener { v, event ->
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    if (haptics) v.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                    v.background = keyBackground(pressedFill)
                    action()
                    repeatHandler.postDelayed(tick, REPEAT_DELAY_MS)
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    v.background = keyBackground(fill)
                    repeatHandler.removeCallbacks(tick)
                }
            }
            true
        }
        return view
    }

    companion object {
        private const val OPENERS = "（「『【［〔〈《(\"[{"
        private const val REPEAT_DELAY_MS = 400L
        private const val REPEAT_INTERVAL_MS = 60L
    }
}
