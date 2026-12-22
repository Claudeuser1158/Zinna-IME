package io.github.soichi11208.zinna.keyboard

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.util.TypedValue
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.graphics.ColorUtils
import io.github.soichi11208.zinna.theme.KeyboardTheme

/**
 * かなキーボードの上に浮かぶ英数パネル。QWERTY・テンキー・英数フリックを切り替えられる。
 *
 * IME の窓の中（キーボードの上に用意した透明な場所）に置くので、押しても入力欄のフォーカスは
 * 移らず、かなと同じ入力欄に文字が入る。位置・大きさ・透明度・配列は [State] として呼び出し元が保存する。
 */
@SuppressLint("ViewConstructor")
class FloatingAlnumPanel(
    context: Context,
    private val theme: KeyboardTheme,
    private val haptics: Boolean,
    initial: State,
    private val callbacks: Callbacks,
) : LinearLayout(context) {

    data class State(
        val layout: String = "qwerty",
        val scale: Float = 1f,
        val alpha: Float = 0.95f,
        /** パネル左上の位置。置き場所の幅・高さに対する割合（0〜1）。 */
        val x: Float = 0.5f,
        val y: Float = 1f,
        val pinned: Boolean = false,
        val docked: Boolean = true,
        val autoHide: Boolean = false,
        /** キーの高さの倍率（右下のつまみで上下に引っぱって変える）。 */
        val heightScale: Float = 1f,
    )

    interface Callbacks {
        fun onText(text: String)
        fun onBackspace()
        fun onEnter()
        fun onClose()
        /** 位置や設定が変わった。保存と、タッチできる範囲の計算しなおしのため。 */
        fun onStateChanged(state: State)
    }

    var state: State = initial
        private set

    /** 外から状態を差しかえる（つまんで動かしたあとなど）。 */
    fun setState(next: State) {
        state = next
        rebuild()
    }

    private var minimized = false
    private var showOptions = false
    private var upper = false

    private val density = resources.displayMetrics.density
    private fun dp(v: Float) = (v * density).toInt()

    private val accent = theme.flickGuideColor
    private val panelBg = ColorUtils.compositeColors(ColorUtils.setAlphaComponent(accent, 0x2E), opaque(theme.backgroundColor))
    private val keyFill = opaque(theme.keyColor)
    private val modFill = ColorUtils.compositeColors(ColorUtils.setAlphaComponent(accent, 0x38), opaque(theme.keyColor))
    private val pressedFill = ColorUtils.compositeColors(ColorUtils.setAlphaComponent(accent, 0x70), opaque(theme.keyColor))

    /** 透けるキーの色を、背景に重ねたときの見た目のまま不透明にする。 */
    private fun opaque(c: Int) = ColorUtils.compositeColors(c, ColorUtils.setAlphaComponent(theme.backgroundColor, 0xFF))

    init {
        orientation = VERTICAL
        elevation = 8 * density
        rebuild()
    }

    private fun update(next: State) {
        state = next
        callbacks.onStateChanged(next)
    }

    fun rebuild() {
        removeAllViews()
        alpha = state.alpha
        background = GradientDrawable().apply {
            cornerRadius = 16 * density
            setColor(panelBg)
            setStroke(dp(1f), ColorUtils.setAlphaComponent(Color.WHITE, 0xCC))
        }
        clipToOutline = true
        outlineProvider = android.view.ViewOutlineProvider.BACKGROUND
        setPadding(0, 0, 0, 0)
        if (minimized) {
            addView(header(minimizedBar = true), LayoutParams(dp(170f), dp(36f)))
            return
        }
        addView(header(minimizedBar = false), LayoutParams(LayoutParams.MATCH_PARENT, dp(36f)))
        val inner = LinearLayout(context).apply {
            orientation = VERTICAL
            setPadding(dp(4f), dp(3f), dp(4f), dp(5f))
        }
        if (showOptions) {
            inner.addView(layoutChooser(), LayoutParams(LayoutParams.MATCH_PARENT, dp(30f)))
            inner.addView(options(), LayoutParams(LayoutParams.MATCH_PARENT, dp(30f)))
        }
        val body = when (state.layout) {
            "tenkey" -> tenkey()
            "flick" -> flick()
            else -> qwerty()
        }
        inner.addView(body, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
        val frame = FrameLayout(context)
        frame.addView(inner, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.WRAP_CONTENT))
        frame.addView(resizeHandle(), FrameLayout.LayoutParams(dp(26f), dp(26f), Gravity.BOTTOM or Gravity.END))
        addView(frame, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
    }

    /** パネルの幅（ドッキング中は置き場所の幅いっぱい）。 */
    fun panelWidth(areaWidth: Int): Int =
        if (state.docked) areaWidth else (dp(300f) * state.scale).toInt().coerceAtMost(areaWidth)

    // ---- 見出し（ここをつまんで動かす） ---------------------------------------------------------

    private var dragDownX = 0f
    private var dragDownY = 0f
    private var startX = 0f
    private var startY = 0f

    /** 見出しをつまんで動かしたときに呼ばれる。px 単位のずれ。 */
    var onDrag: ((dx: Float, dy: Float, finished: Boolean) -> Unit)? = null

    @SuppressLint("ClickableViewAccessibility")
    private fun header(minimizedBar: Boolean): View {
        val row = LinearLayout(context).apply {
            orientation = HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setBackgroundColor(accent)
            setPadding(dp(4f), 0, dp(4f), 0)
        }
        // つまむところ：⠿ と「英数キーボード」
        val grip = LinearLayout(context).apply {
            orientation = HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            addView(iconView(io.github.soichi11208.zinna.R.drawable.ic_ms_drag_indicator, 20f), LayoutParams(dp(24f), dp(24f)))
            addView(TextView(context).apply {
                text = if (minimizedBar) "英数" else "英数キーボード"
                setTextColor(theme.onAccent)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
                isSingleLine = true
                typeface = android.graphics.Typeface.DEFAULT_BOLD
            }, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT).apply { leftMargin = dp(4f) })
        }
        grip.setOnTouchListener { _, e ->
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    dragDownX = e.rawX
                    dragDownY = e.rawY
                }
                MotionEvent.ACTION_MOVE -> onDrag?.invoke(e.rawX - dragDownX, e.rawY - dragDownY, false)
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    val dx = e.rawX - dragDownX
                    val dy = e.rawY - dragDownY
                    if (kotlin.math.abs(dx) < dp(6f) && kotlin.math.abs(dy) < dp(6f)) {
                        if (minimizedBar) {
                            minimized = false
                            rebuild()
                            callbacks.onStateChanged(state)
                        }
                    } else {
                        onDrag?.invoke(dx, dy, true)
                    }
                }
            }
            true
        }
        row.addView(grip, LayoutParams(0, LayoutParams.MATCH_PARENT, 1f))
        if (minimizedBar) {
            row.addView(headerButton(io.github.soichi11208.zinna.R.drawable.ic_ms_open_in_full, false) {
                minimized = false
                rebuild()
                callbacks.onStateChanged(state)
            }, LayoutParams(dp(34f), dp(30f)))
            return row
        }
        // ピン・設定（⋯）・最小化・閉じる
        row.addView(headerButton(io.github.soichi11208.zinna.R.drawable.ic_ms_keep, state.pinned) {
            update(state.copy(pinned = !state.pinned))
            rebuild()
        }, LayoutParams(dp(34f), dp(30f)))
        row.addView(headerButton(io.github.soichi11208.zinna.R.drawable.ic_ms_tune, showOptions) {
            showOptions = !showOptions
            rebuild()
            callbacks.onStateChanged(state)
        }, LayoutParams(dp(34f), dp(30f)))
        row.addView(headerButton(io.github.soichi11208.zinna.R.drawable.ic_ms_remove, false) {
            minimized = true
            rebuild()
            callbacks.onStateChanged(state)
        }, LayoutParams(dp(34f), dp(30f)))
        row.addView(headerButton(io.github.soichi11208.zinna.R.drawable.ic_ms_close, false) { callbacks.onClose() },
            LayoutParams(dp(34f), dp(30f)))
        return row
    }

    private fun iconView(res: Int, sizeDp: Float, tint: Int = theme.onAccent) = android.widget.ImageView(context).apply {
        setImageResource(res)
        imageTintList = android.content.res.ColorStateList.valueOf(tint)
        val pad = ((24f - sizeDp) / 2f * density).toInt().coerceAtLeast(0)
        setPadding(pad, pad, pad, pad)
    }

    private fun headerButton(res: Int, on: Boolean, action: () -> Unit) = android.widget.ImageView(context).apply {
        setImageResource(res)
        imageTintList = android.content.res.ColorStateList.valueOf(theme.onAccent)
        val pad = dp(5f)
        setPadding(pad, pad, pad, pad)
        background = GradientDrawable().apply {
            cornerRadius = 8 * density
            setColor(if (on) ColorUtils.setAlphaComponent(theme.onAccent, 0x55) else Color.TRANSPARENT)
        }
        setOnClickListener { action() }
    }

    /** 右下のつまみ。左右に引っぱると幅、上下に引っぱるとキーの高さが変わる。 */
    var onResize: ((widthScale: Float, heightScale: Float, finished: Boolean) -> Unit)? = null

    @SuppressLint("ClickableViewAccessibility")
    private fun resizeHandle(): View = android.widget.ImageView(context).apply {
        setImageResource(io.github.soichi11208.zinna.R.drawable.ic_ms_open_in_full)
        rotation = 90f
        imageTintList = android.content.res.ColorStateList.valueOf(theme.onAccent)
        val pad = dp(5f)
        setPadding(pad, pad, pad, pad)
        background = GradientDrawable().apply {
            cornerRadii = floatArrayOf(10 * density, 10 * density, 0f, 0f, 14 * density, 14 * density, 0f, 0f)
            setColor(ColorUtils.setAlphaComponent(accent, 0xE6))
        }
        var downX = 0f
        var downY = 0f
        var startW = 0f
        var startH = 0f
        var baseScale = 1f
        var baseHeight = 1f
        setOnTouchListener { _, e ->
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    downX = e.rawX
                    downY = e.rawY
                    startW = this@FloatingAlnumPanel.width.toFloat().coerceAtLeast(1f)
                    startH = this@FloatingAlnumPanel.height.toFloat().coerceAtLeast(1f)
                    baseScale = if (state.docked) startW / dp(300f) else state.scale
                    baseHeight = state.heightScale
                }
                MotionEvent.ACTION_MOVE, MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    val ws = (baseScale * (startW + e.rawX - downX) / startW).coerceIn(0.6f, 2.5f)
                    val hs = (baseHeight * (startH + e.rawY - downY) / startH).coerceIn(0.6f, 1.8f)
                    onResize?.invoke(ws, hs, e.actionMasked != MotionEvent.ACTION_MOVE)
                }
            }
            true
        }
    }

    /** 配列の切り替え（設定を開いたときの1段目）。 */
    private fun layoutChooser(): View {
        val row = LinearLayout(context).apply { orientation = HORIZONTAL }
        for ((id, label) in listOf("qwerty" to "ABC（QWERTY）", "tenkey" to "123（テンキー）", "flick" to "フリック")) {
            val on = state.layout == id
            row.addView(small(label, 11f, if (on) accent else modFill, textColor = if (on) theme.onAccent else null) {
                update(state.copy(layout = id))
                rebuild()
            }, LayoutParams(0, LayoutParams.MATCH_PARENT, 1f).apply { setMargins(dp(1.5f), dp(2f), dp(1.5f), dp(2f)) })
        }
        return row
    }

    /** 「⋯」で出す2段目：大きさ・透明度・位置・ドッキング・自動収納。 */
    private fun options(): View {
        val row = LinearLayout(context).apply { orientation = HORIZONTAL }
        fun opt(label: String, on: Boolean = false, action: () -> Unit) = row.addView(
            small(label, 11f, if (on) accent else modFill, textColor = if (on) theme.onAccent else null, action = action),
            LayoutParams(0, LayoutParams.MATCH_PARENT, 1f).apply { setMargins(dp(1f), dp(2f), dp(1f), dp(2f)) },
        )
        opt("大きさ戻す") { update(state.copy(scale = 1f, heightScale = 1f)); rebuild() }
        opt("透${(state.alpha * 100).toInt()}") {
            val next = when {
                state.alpha > 0.9f -> 0.8f
                state.alpha > 0.7f -> 0.6f
                state.alpha > 0.5f -> 0.45f
                else -> 1f
            }
            update(state.copy(alpha = next)); rebuild()
        }
        opt("左") { update(state.copy(docked = false, x = 0f)); rebuild() }
        opt("中") { update(state.copy(docked = false, x = 0.5f)); rebuild() }
        opt("右") { update(state.copy(docked = false, x = 1f)); rebuild() }
        opt("上に固定", state.docked) { update(state.copy(docked = !state.docked, y = 1f)); rebuild() }
        opt("自動収納", state.autoHide) { update(state.copy(autoHide = !state.autoHide)); rebuild() }
        return row
    }

    // ---- 配列 ----------------------------------------------------------------------------------

    private val keyHeight get() = dp(36f * state.heightScale)

    private fun keyRow(keys: List<Pair<View, Float>>): View {
        val row = LinearLayout(context).apply { orientation = HORIZONTAL }
        for ((v, w) in keys) row.addView(v, LayoutParams(0, keyHeight, w).apply { setMargins(dp(1.5f), dp(1.5f), dp(1.5f), dp(1.5f)) })
        return row
    }

    private fun column(rows: List<View>) = LinearLayout(context).apply {
        orientation = VERTICAL
        rows.forEach { addView(it) }
    }

    private fun letter(c: String) = key(if (upper) c.uppercase() else c, keyFill, 17f) { callbacks.onText(if (upper) c.uppercase() else c) }

    private fun shiftKey() = key(if (upper) "⇧" else "⇧", if (upper) accent else modFill, 16f, textColor = if (upper) theme.onAccent else null) {
        upper = !upper
        rebuild()
    }

    private fun bsKey() = repeatKey("⌫") { callbacks.onBackspace() }
    private fun enterKey() = key("改行", accent, 13f, textColor = theme.onAccent) { callbacks.onEnter() }
    private fun switchKey(label: String, layout: String) = key(label, modFill, 13f) {
        update(state.copy(layout = layout))
        rebuild()
    }
    private fun sym(t: String, sp: Float = 16f) = key(t, modFill, sp) { callbacks.onText(t) }

    private fun qwerty(): View = column(listOf(
        keyRow("1234567890".map { sym(it.toString(), 15f) to 1f }),
        keyRow("qwertyuiop".map { letter(it.toString()) to 1f }),
        keyRow(listOf<Pair<View, Float>>(View(context) to 0.5f) + "asdfghjkl".map { letter(it.toString()) to 1f } + listOf(View(context) to 0.5f)),
        keyRow(listOf(shiftKey() to 1.5f) + "zxcvbnm".map { letter(it.toString()) to 1f } + listOf(bsKey() to 1.5f)),
        keyRow(listOf(
            switchKey("123", "tenkey") to 1.2f,
            sym("@") to 1f, sym("-") to 1f, sym("_") to 1f, sym("/") to 1f,
            key("スペース", keyFill, 12f) { callbacks.onText(" ") } to 2.3f,
            sym(".") to 1f, sym(",") to 1f, enterKey() to 1.5f,
        )),
    ))

    private fun tenkey(): View = column(listOf(
        keyRow(listOf(sym("7", 20f) to 1f, sym("8", 20f) to 1f, sym("9", 20f) to 1f, bsKey() to 1f)),
        keyRow(listOf(sym("4", 20f) to 1f, sym("5", 20f) to 1f, sym("6", 20f) to 1f, sym("-") to 1f)),
        keyRow(listOf(sym("1", 20f) to 1f, sym("2", 20f) to 1f, sym("3", 20f) to 1f, sym("/") to 1f)),
        keyRow(listOf(sym("0", 20f) to 1f, sym(".") to 1f, sym(",") to 1f, enterKey() to 1f)),
        keyRow(listOf(switchKey("ABC", "qwerty") to 1f, sym("円", 14f) to 1f, sym("万円", 13f) to 1f, sym("歳", 14f) to 1f, sym("%") to 1f, sym(":") to 1f)),
    ))

    private fun flick(): View {
        fun cs(t: String) = if (upper) t.uppercase() else t
        fun letters(chars: String) = MiniFlickKey(
            context, center = cs(chars[0].toString()),
            left = chars.getOrNull(1)?.let { cs(it.toString()) },
            up = chars.getOrNull(2)?.let { cs(it.toString()) },
            right = chars.getOrNull(3)?.let { cs(it.toString()) },
            fill = keyFill, pressedFill = pressedFill, labelColor = theme.labelColor,
            centerSp = 15f * state.scale, face = chars.uppercase(), haptics = haptics,
        ) { callbacks.onText(it) }
        fun f(c: String, l: String? = null, u: String? = null, r: String? = null, d: String? = null) = MiniFlickKey(
            context, center = c, left = l, up = u, right = r, down = d,
            fill = modFill, pressedFill = pressedFill, labelColor = theme.labelColor,
            centerSp = 16f * state.scale, haptics = haptics,
        ) { callbacks.onText(it) }
        return column(listOf(
            keyRow(listOf(f("@", "#", "/", "&", "_") to 1f, letters("abc") to 1f, letters("def") to 1f, bsKey() to 1f)),
            keyRow(listOf(letters("ghi") to 1f, letters("jkl") to 1f, letters("mno") to 1f, f("0", "1", "2", "3", "4") to 1f)),
            keyRow(listOf(letters("pqrs") to 1f, letters("tuv") to 1f, letters("wxyz") to 1f, f("5", "6", "7", "8", "9") to 1f)),
            keyRow(listOf(shiftKey() to 1f, f("'", "\"", "(", ")", ":") to 1f, f(".", ",", "?", "!", "-") to 1f, enterKey() to 1f)),
        ))
    }

    // ---- 部品 ----------------------------------------------------------------------------------

    private fun small(label: String, sp: Float, fill: Int?, textColor: Int? = null, action: () -> Unit) = TextView(context).apply {
        text = label
        gravity = Gravity.CENTER
        isSingleLine = true
        setTextColor(textColor ?: theme.labelColor)
        setTextSize(TypedValue.COMPLEX_UNIT_SP, sp)
        if (fill != null) background = GradientDrawable().apply { cornerRadius = 8 * density; setColor(fill) }
        setOnClickListener { action() }
    }

    private fun key(label: String, fill: Int, sp: Float, textColor: Int? = null, action: () -> Unit) = TextView(context).apply {
        text = label
        gravity = Gravity.CENTER
        isSingleLine = true
        includeFontPadding = false
        setTextColor(textColor ?: theme.labelColor)
        setTextSize(TypedValue.COMPLEX_UNIT_SP, sp * state.scale.coerceIn(0.8f, 1.2f))
        background = GradientDrawable().apply { cornerRadius = 9 * density; setColor(fill) }
        if (fill == keyFill) elevation = 1.2f * density
        setOnClickListener {
            if (haptics) performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
            action()
        }
    }

    /** 押しっぱなしでくり返すキー（⌫）。 */
    @SuppressLint("ClickableViewAccessibility")
    private fun repeatKey(label: String, action: () -> Unit): TextView {
        val v = key(label, modFill, 16f) {}
        v.setOnClickListener(null)
        val repeat = object : Runnable {
            override fun run() {
                action()
                v.postDelayed(this, 60)
            }
        }
        v.setOnTouchListener { view, e ->
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    if (haptics) view.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                    action()
                    view.postDelayed(repeat, 400)
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> view.removeCallbacks(repeat)
            }
            true
        }
        return v
    }

    companion object {
        /** フローティング用の透明な置き場所の高さ。 */
        const val AREA_HEIGHT_DP = 300f

        fun layoutParams(): FrameLayout.LayoutParams =
            FrameLayout.LayoutParams(FrameLayout.LayoutParams.WRAP_CONTENT, FrameLayout.LayoutParams.WRAP_CONTENT)
    }
}
