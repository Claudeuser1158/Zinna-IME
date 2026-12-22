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
    /** お気に入りの絵文字。開くたびに読み直す。 */
    private val favoriteEmojis: () -> List<String> = { emptyList() },
    /** 日付の書式（[DATE_FORMATS] の番号）。 */
    private var dateFormat: Int = 0,
    /** タスクメモ（本文と、済んだかどうか）。 */
    private val memos: () -> List<Pair<String, Boolean>> = { emptyList() },
    /** 電卓メモ（「式 = 答え」の履歴、新しい順）。 */
    private val calcHistory: () -> List<String> = { emptyList() },
    /** 見出しごとに分けた定型文。 */
    private val phraseGroups: List<Pair<String, List<String>>> = emptyList(),
    /** ★をつけた定型文。 */
    private val pinnedPhrases: () -> List<String> = { emptyList() },
    /** クリップボードの各文をコピーした時刻。 */
    private val clipTime: (String) -> Long? = { null },
    /** 連番の形・次の番号・自動連番。 */
    private val numbers: io.github.soichi11208.zinna.settings.ImeSettings? = null,
    /** 今のアプリのセット。 */
    private val profile: io.github.soichi11208.zinna.settings.Profile? = null,
    private val appName: () -> String? = { null },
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
        fun onClipDelete(text: String, pinned: Boolean) {}
        fun onOpenApp(url: String) {}
        fun onEmojiFavorite(emoji: String, add: Boolean) {}
        fun onDateFormatChanged(index: Int) {}
        /** @return 追加できたか */
        fun onMemoAdd(fromClipboard: Boolean): Boolean = false
        fun onMemoToggle(index: Int) {}
        fun onMemoDelete(index: Int) {}
        fun onCalcSave(entry: String) {}
        fun onCalcClear() {}
        fun onNumberSelection() {}
        fun onRunTool(id: String) {}
        fun onPanelChange(items: List<String>) {}
        fun onProfilePick(id: String) {}
        fun onPhrasePin(line: String, pin: Boolean) {}
    }

    enum class EditCommand { LEFT, RIGHT, UP, DOWN, LINE_START, LINE_END, SELECT_ALL, COPY, CUT, PASTE, BACKSPACE }

    enum class Mode { SYMBOLS, NUMBERS, PHRASES, EDIT, CLIPBOARD, APPS, EMOJI, DATE, MEMO, TIME, CALC, NUMBERING, MYPANEL, PROFILES }

    var mode: Mode = Mode.SYMBOLS
        set(value) {
            field = value
            if (value != Mode.EDIT) selecting = false
            if (value == Mode.MYPANEL) {
                panelEditing = false
                panelSelected = -1
            }
            if (value == Mode.TIME) pickedHour = -1
            if (value == Mode.DATE) {
                picked.timeInMillis = System.currentTimeMillis()
                dateCalendar = false
            }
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
    private val keyFill = if (theme.cardKeys) theme.keyColor else if (theme.flatKeys) ColorUtils.setAlphaComponent(theme.labelColor, 0x1F) else theme.keyColor
    private val modifierFill = if (theme.cardKeys) theme.modifierKeyColor else if (theme.flatKeys) ColorUtils.setAlphaComponent(theme.labelColor, 0x33) else theme.modifierKeyColor
    private val accentFill = theme.flickGuideColor

    init {
        orientation = VERTICAL
        addView(header, LayoutParams(LayoutParams.MATCH_PARENT, dp(38f)))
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
                Mode.EMOJI -> buildEmoji()
                Mode.DATE -> buildDate()
                Mode.MEMO -> buildMemo()
                Mode.TIME -> buildTime()
                Mode.CALC -> buildCalc()
                Mode.NUMBERING -> buildNumbering()
                Mode.MYPANEL -> buildMyPanel()
                Mode.PROFILES -> buildProfiles()
            },
            FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT),
        )
    }

    // ---- header ------------------------------------------------------------------------------

    private fun buildHeader() {
        header.removeAllViews()
        header.addView(key("←", modifierFill, sizeSp = 16f) { listener.onToolClose() }, headerParams(0.7f))
        val title = when (mode) {
            Mode.EDIT -> "テキスト編集"
            Mode.CLIPBOARD -> "クリップボード"
            Mode.APPS -> "アプリを呼び出す"
            Mode.EMOJI -> "絵文字・記号"
            Mode.MEMO -> "タスクメモ"
            Mode.CALC -> "電卓"
            Mode.NUMBERING -> "連番入力"
            Mode.PROFILES -> "アプリごとの切り替え"
            Mode.MYPANEL -> "マイパネル" + (profile?.let { "（${it.name}）" } ?: "")
            Mode.TIME -> if (pickedHour < 0) "時刻：何時？" else "時刻：${pickedHour}時 何分？"
            Mode.DATE -> null
            else -> null
        }
        if (mode == Mode.DATE) {
            if (dateCalendar) {
                header.addView(key("◀", keyFill, sizeSp = 16f) { shiftMonth(-1) }, headerParams(0.8f))
                header.addView(label("${shown.get(java.util.Calendar.YEAR)}年${shown.get(java.util.Calendar.MONTH) + 1}月").apply {
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
                    typeface = Typeface.DEFAULT_BOLD
                }, headerParams(1.6f))
                header.addView(key("▶", keyFill, sizeSp = 16f) { shiftMonth(1) }, headerParams(0.8f))
                header.addView(key("一覧", modifierFill, sizeSp = 13f) { dateCalendar = false; rebuild() }, headerParams(0.9f))
                return
            }
            header.addView(label("日付・時刻").apply {
                gravity = Gravity.CENTER_VERTICAL or Gravity.START
                typeface = Typeface.DEFAULT_BOLD
            }, headerParams(1.6f))
            header.addView(key("カレンダー", modifierFill, sizeSp = 12f) {
                shown.timeInMillis = picked.timeInMillis
                shown.set(java.util.Calendar.DAY_OF_MONTH, 1)
                dateCalendar = true
                rebuild()
            }.apply { setPadding(0, 0, 0, 0) }, headerParams(1.2f))
            header.addView(key("時刻を選ぶ", modifierFill, sizeSp = 12f) { mode = Mode.TIME }
                .apply { setPadding(0, 0, 0, 0) }, headerParams(1.2f))
            return
        }
        if (mode == Mode.CLIPBOARD) {
            header.addView(label(title ?: "").apply {
                gravity = Gravity.CENTER_VERTICAL or Gravity.START
                typeface = Typeface.DEFAULT_BOLD
            }, headerParams(2.2f))
            header.addView(key("最近を消す", keyFill, sizeSp = 12f) {
                listener.onClipClearHistory()
                rebuild()
            }, headerParams(1.2f))
            header.addView(key(if (clipEditing) "✎ 完了" else "✎", if (clipEditing) accentFill else keyFill, sizeSp = 14f) {
                clipEditing = !clipEditing
                rebuild()
            }, headerParams(0.8f))
            return
        }
        if (mode == Mode.MYPANEL) {
            header.addView(label(title ?: "").apply { typeface = Typeface.DEFAULT_BOLD }, headerParams(2.2f))
            header.addView(key(if (panelEditing) "✓ 完了" else "✎ 編集", if (panelEditing) accentFill else keyFill, sizeSp = 13f) {
                panelEditing = !panelEditing
                panelSelected = -1
                rebuild()
            }.apply { setPadding(0, 0, 0, 0) }, headerParams(1f))
            return
        }
        if (mode == Mode.EMOJI) {
            header.addView(label(title ?: ""), headerParams(1.6f))
            header.addView(
                key(if (starMode) "★登録中" else "☆登録", if (starMode) accentFill else keyFill, sizeSp = 13f) {
                    starMode = !starMode
                    rebuild()
                },
                headerParams(1.4f),
            )
            return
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

    /** 定型文で選んでいるタブ。null は最初に開いたとき（★があれば★、なければ「すべて」）。 */
    private var phraseTab: String? = profile?.phraseTab

    /** 見本の形：上にタブ、下に「略称（太字）と本文」のカード。右の📌で★（よく使う）に入れる。 */
    private fun buildPhrases(): View {
        val column = LinearLayout(context).apply { orientation = VERTICAL }
        val pinned = pinnedPhrases()
        val groups = phraseGroups.ifEmpty { listOf("その他" to phrases) }
        val tabs = buildList {
            if (pinned.isNotEmpty()) add("★よく使う")
            add("すべて")
            if (groups.size > 1 || groups.firstOrNull()?.first != "その他") groups.forEach { add(it.first) }
        }
        val tab = phraseTab?.takeIf { it in tabs } ?: tabs.first()
        phraseTab = tab
        var current: View? = null
        val tabRow = LinearLayout(context).apply { orientation = HORIZONTAL }
        tabs.forEach { name ->
            val on = name == tab
            tabRow.addView(key(name, if (on) accentFill else keyFill, sizeSp = 13f, bold = on) {
                phraseTab = name
                rebuild()
            }.apply { setPadding(dp(14f), 0, dp(14f), 0); if (on) current = this }, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.MATCH_PARENT).apply {
                setMargins(gap, gap, gap, gap)
            })
        }
        column.addView(android.widget.HorizontalScrollView(context).apply {
            isHorizontalScrollBarEnabled = false
            addView(tabRow)
        }, LayoutParams(LayoutParams.MATCH_PARENT, dp(38f)))

        val items = when (tab) {
            "★よく使う" -> pinned
            "すべて" -> groups.flatMap { it.second }
            else -> groups.firstOrNull { it.first == tab }?.second.orEmpty()
        }
        val list = LinearLayout(context).apply { orientation = VERTICAL }
        if (items.isEmpty()) {
            list.addView(hint("設定の「文具箱」で定型文を登録できます。「# 仕事」のような見出しの行でタブに分けられます"))
        }
        for (line in items) {
            val title = if ('|' in line) line.substringBefore('|') else ""
            val body = line.substringAfter('|')
            val isPinned = line in pinned
            val card = LinearLayout(context).apply {
                orientation = HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                background = keyBackground(keyFill)
                setOnClickListener {
                    if (haptics) performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                    listener.onToolText(body, 0, close = true)
                }
            }
            val texts = LinearLayout(context).apply {
                orientation = VERTICAL
                setPadding(dp(12f), dp(8f), dp(4f), dp(8f))
            }
            if (title.isNotEmpty()) texts.addView(TextView(context).apply {
                text = title
                setTextColor(theme.labelColor)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
                typeface = Typeface.DEFAULT_BOLD
                isSingleLine = true
            })
            texts.addView(TextView(context).apply {
                text = body
                setTextColor(if (title.isEmpty()) theme.labelColor else ColorUtils.setAlphaComponent(theme.labelColor, 0xB3))
                setTextSize(TypedValue.COMPLEX_UNIT_SP, if (title.isEmpty()) 15f else 13f)
                maxLines = 2
                ellipsize = android.text.TextUtils.TruncateAt.END
            })
            card.addView(texts, LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f))
            card.addView(pinButton(isPinned) {
                listener.onPhrasePin(line, !isPinned)
                rebuild()
            }, LayoutParams(dp(44f), dp(44f)))
            list.addView(card, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply { setMargins(gap, gap, gap, gap) })
        }
        column.post { revealChip(current) }
        lateinit var scroll: SwipeScrollView
        scroll = SwipeScrollView(context) { d ->
            val next = tabs.getOrNull(tabs.indexOf(tab) + d)
            if (next == null) scroll.settle() else scroll.slide(d) { phraseTab = next; rebuild() }
        }
        column.addView(scroll.apply {
            isVerticalScrollBarEnabled = false
            addView(list)
        }, LayoutParams(LayoutParams.MATCH_PARENT, 0, 1f))
        return column
    }

    /** 右はしのピン。★／固定済みは塗りつぶし。 */
    private fun pinButton(on: Boolean, action: () -> Unit) = android.widget.ImageView(context).apply {
        setImageResource(io.github.soichi11208.zinna.R.drawable.ic_ms_keep)
        imageTintList = android.content.res.ColorStateList.valueOf(if (on) accentFill else ColorUtils.setAlphaComponent(theme.labelColor, 0x99))
        val pad = dp(11f)
        setPadding(pad, pad, pad, pad)
        if (on) background = GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            setColor(ColorUtils.setAlphaComponent(accentFill, 0x30))
        }
        setOnClickListener {
            if (haptics) performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
            action()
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
                key("コピー", modifierFill, sizeSp = 13f) { edit(EditCommand.COPY); selecting = false; rebuild() }
                    .apply { setPadding(0, 0, 0, 0) } to 1f,
                key("切り取り", modifierFill, sizeSp = 13f) { edit(EditCommand.CUT); selecting = false; rebuild() }
                    .apply { setPadding(0, 0, 0, 0) } to 1f,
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

    /** クリップボードの「✎」がオンのとき、カードに固定・削除のボタンを出す。 */
    private var clipEditing = false

    /** 見本の形：いちばん上に「最新の内容を貼り付け」、その下に固定済みと最近のコピーの一覧。 */
    private fun buildClipboard(): View {
        val list = LinearLayout(context).apply {
            orientation = VERTICAL
            setPadding(gap, 0, gap, gap)
        }
        val pinned = pinnedClips()
        val all = clipHistory()
        val history = all.filter { it !in pinned }
        fun section(title: String) = list.addView(
            label(title).apply {
                gravity = Gravity.CENTER_VERTICAL or Gravity.START
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
                alpha = 0.75f
                setPadding(dp(6f), dp(4f), 0, 0)
            },
            LayoutParams(LayoutParams.MATCH_PARENT, dp(26f)),
        )
        all.firstOrNull()?.let { latest ->
            val big = LinearLayout(context).apply {
                orientation = HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                background = keyBackground(accentFill)
                setPadding(dp(14f), 0, dp(14f), 0)
                setOnClickListener {
                    if (haptics) performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                    listener.onToolText(latest, 0, close = true)
                }
                addView(android.widget.ImageView(context).apply {
                    setImageResource(io.github.soichi11208.zinna.R.drawable.ic_ms_content_paste_go)
                    imageTintList = android.content.res.ColorStateList.valueOf(theme.onAccent)
                }, LayoutParams(dp(22f), dp(22f)))
                addView(TextView(context).apply {
                    text = "最新の内容を貼り付け"
                    setTextColor(theme.onAccent)
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
                    typeface = Typeface.DEFAULT_BOLD
                    setPadding(dp(10f), 0, 0, 0)
                })
            }
            list.addView(big, LayoutParams(LayoutParams.MATCH_PARENT, dp(50f)).apply { setMargins(gap, gap, gap, gap) })
        }
        if (pinned.isEmpty() && history.isEmpty()) {
            list.addView(hint("コピーした文がここに並びます。📌で固定するとずっと残ります"))
        }
        if (pinned.isNotEmpty()) {
            section("固定済み")
            pinned.forEach { list.addView(clipRow(it, true)) }
        }
        if (history.isNotEmpty()) {
            section("最近のコピー")
            history.forEach { list.addView(clipRow(it, false)) }
        }
        return ScrollView(context).apply {
            isVerticalScrollBarEnabled = true
            addView(list)
        }
    }

    private fun ago(time: Long?): String? {
        time ?: return null
        val min = ((System.currentTimeMillis() - time) / 60_000).toInt()
        return when {
            min < 1 -> "たった今"
            min < 60 -> "${min}分前"
            min < 60 * 24 -> "${min / 60}時間前"
            else -> "${min / 60 / 24}日前"
        }
    }

    private fun hint(text: String) = label(text).apply {
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
        alpha = 0.65f
        setPadding(dp(6f), dp(2f), dp(6f), dp(2f))
    }

    /** 1件ぶん。本文（2行まで）と何分前か。タップで入力、右の📌で固定／解除、長押しでも固定。 */
    private fun clipRow(text: String, pinned: Boolean): View {
        val card = LinearLayout(context).apply {
            orientation = HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = keyBackground(keyFill)
            setOnClickListener {
                if (haptics) performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                listener.onToolText(text, 0, close = true)
            }
            setOnLongClickListener {
                performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
                listener.onClipPin(text, !pinned)
                android.widget.Toast.makeText(context, if (pinned) "固定を外しました" else "固定しました", android.widget.Toast.LENGTH_SHORT).show()
                rebuild()
                true
            }
        }
        val texts = LinearLayout(context).apply {
            orientation = VERTICAL
            setPadding(dp(12f), dp(8f), dp(4f), dp(8f))
        }
        texts.addView(TextView(context).apply {
            this.text = text.trim()
            setTextColor(theme.labelColor)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
            maxLines = 2
            ellipsize = android.text.TextUtils.TruncateAt.END
        })
        if (!pinned) ago(clipTime(text))?.let { a ->
            texts.addView(TextView(context).apply {
                this.text = a
                setTextColor(ColorUtils.setAlphaComponent(theme.labelColor, 0x99))
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
            })
        }
        card.addView(texts, LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f))
        if (clipEditing) {
            card.addView(key("✕", modifierFill, sizeSp = 14f) {
                listener.onClipDelete(text, pinned)
                rebuild()
            }.apply { setPadding(0, 0, 0, 0) }, LayoutParams(dp(40f), dp(40f)).apply { setMargins(gap, gap, gap, gap) })
        }
        card.addView(pinButton(pinned) {
            listener.onClipPin(text, !pinned)
            rebuild()
        }, LayoutParams(dp(44f), dp(44f)))
        return LinearLayout(context).apply {
            addView(card, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply { setMargins(gap, gap, gap, gap) })
        }
    }

    // ---- 絵文字 --------------------------------------------------------------------------------

    /** 「☆登録」がオンのとき、タップした絵文字をお気に入りに足す（もう一度で外す）。 */
    private var starMode = false
    private var emojiCategory = 0

    /** 「記号」ボタンから開いたときは、記号の分類から見せる。 */
    fun showSymbolsFirst() {
        emojiCategory = -2
        emojiScrollY = 0
    }

    /** 「絵文字」から開いたときは、お気に入りから見せる。 */
    fun showFavoritesFirst() {
        emojiCategory = 0
        emojiScrollY = 0
    }

    /** 星をつけたあとなど作りなおすときに、見ていた場所に戻すためのスクロール位置。 */
    private var emojiScrollY = 0

    /**
     * 絵文字と記号を、分類ごとの見出しつきで1本につなげて出す。上の分類ボタンを押すとそこへ飛び、
     * スクロールすると今いる分類のボタンが光る。分類ボタンは1段目が絵文字、2段目が記号。
     */
    private fun buildEmoji(): View {
        val favorites = favoriteEmojis()
        // いちばん上に「★お気に入り」と「よく使う記号」
        val extra = buildList {
            add("★お気に入り" to favorites.joinToString(" "))
            if (symbols.isNotEmpty()) add("よく使う記号" to symbols.joinToString(" "))
        }
        val sets = extra + EMOJI_SETS
        val emojiEnd = extra.size + EMOJI_COUNT
        if (emojiCategory == -2) emojiCategory = emojiEnd
        if (emojiCategory !in sets.indices) emojiCategory = 0
        val column = LinearLayout(context).apply { orientation = VERTICAL }
        val chips = ArrayList<TextView>()
        val headers = ArrayList<View>()
        var swipeTo: (Int) -> Unit = {}
        val scroll = SwipeScrollView(context) { swipeTo(it) }

        fun highlight(index: Int) {
            if (index == emojiCategory && chips.getOrNull(index)?.tag == true) return
            emojiCategory = index
            chips.forEachIndexed { i, chip ->
                val on = i == index
                chip.tag = on
                chip.background = keyBackground(if (on) accentFill else keyFill)
                chip.setTextColor(if (on) theme.onAccent else theme.labelColor)
            }
            revealChip(chips.getOrNull(index))
        }

        // 分類ボタン：1段目は お気に入り＋絵文字、2段目は 記号。どちらも横にすべらせられる
        listOf(0 until emojiEnd, emojiEnd until sets.size).forEach { range ->
            val line = LinearLayout(context).apply { orientation = HORIZONTAL }
            for (i in range) {
                val name = sets[i].first.let { if (it == "★お気に入り") "★お気に入り" else if (it == "よく使う記号") "よく使う記号" else it }
                val chip = key(name, keyFill, sizeSp = 12f) {
                    highlight(i)
                    headers.getOrNull(i)?.let { h -> scroll.smoothScrollTo(0, h.top) }
                }.apply { setPadding(dp(12f), 0, dp(12f), 0) }
                chips += chip
                line.addView(chip, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.MATCH_PARENT).apply { setMargins(gap, gap, gap, gap) })
            }
            column.addView(android.widget.HorizontalScrollView(context).apply {
                isHorizontalScrollBarEnabled = false
                addView(line)
            }, LayoutParams(LayoutParams.MATCH_PARENT, dp(34f)))
        }
        if (starMode) column.addView(hint("タップで★お気に入りに入れる／外す（色つきは入っているもの）。長押しでも同じことができます"))

        fun toggleFavorite(e: String, fav: Boolean, scrollY: Int) {
            listener.onEmojiFavorite(e, !fav)
            emojiScrollY = scrollY
            android.widget.Toast.makeText(context, if (fav) "★から外しました" else "★お気に入りに入れました", android.widget.Toast.LENGTH_SHORT).show()
            rebuild()
        }

        val grid = LinearLayout(context).apply { orientation = VERTICAL }
        sets.forEachIndexed { index, (name, items) ->
            val header = label(name).apply {
                gravity = Gravity.CENTER_VERTICAL or Gravity.START
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
                alpha = 0.7f
                setPadding(dp(6f), 0, 0, 0)
            }
            headers += header
            grid.addView(header, LayoutParams(LayoutParams.MATCH_PARENT, dp(20f)))
            val list = items.split(' ').filter { it.isNotBlank() }
            if (list.isEmpty() && index == 0) {
                grid.addView(hint("絵文字や記号を長押しすると、ここに入ります"))
            }
            list.chunked(8).forEach { chunk ->
                val row = LinearLayout(context).apply { orientation = HORIZONTAL }
                chunk.forEach { e ->
                    val fav = e in favorites
                    val fill = if (starMode && fav) accentFill else keyFill
                    row.addView(key(e, fill, sizeSp = if (e.length >= 2 && !Character.isSurrogate(e[0])) 15f else 22f) {
                        if (starMode) toggleFavorite(e, fav, scroll.scrollY)
                        else listener.onToolText(e, 0, close = false)
                    }.apply {
                        setPadding(0, 0, 0, 0)
                        setOnLongClickListener {
                            if (haptics) performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
                            toggleFavorite(e, fav, scroll.scrollY)
                            true
                        }
                    }, cell(1f, dp(42f)))
                }
                repeat(8 - chunk.size) { row.addView(View(context), cell(1f, dp(42f))) }
                grid.addView(row)
            }
        }
        scroll.addView(grid)
        scroll.setOnScrollChangeListener { _, _, y, _, _ ->
            emojiScrollY = y
            // 今の位置より上にある、いちばん下の見出しの分類を光らせる
            val current = headers.indexOfLast { it.top <= y + dp(4f) }.coerceAtLeast(0)
            highlight(current)
        }
        // 横にはらうと、となりの分類へ
        swipeTo = { d ->
            val next = emojiCategory + d
            if (next !in sets.indices) scroll.settle()
            else scroll.slide(d) {
                scroll.scrollTo(0, headers[next].top)
                highlight(next)
            }
        }
        val restore = emojiScrollY
        scroll.post {
            // 最後の分類も見出しを一番上まで持ってこられるよう、下に余白を足す
            val rest = scroll.height - (grid.height - headers.last().top)
            if (rest > 0) grid.setPadding(0, 0, 0, rest)
            revealChip(chips.getOrNull(emojiCategory))
        }
        scroll.postDelayed({
            if (restore > 0) scroll.scrollTo(0, restore)
            else headers.getOrNull(emojiCategory)?.let { scroll.scrollTo(0, it.top) }
        }, 40)
        highlight(emojiCategory)
        column.addView(scroll, LayoutParams(LayoutParams.MATCH_PARENT, 0, 1f))
        return column
    }

    /** 選んだ分類やタブのボタンが見えるところまで、ボタンの列をすべらせる。 */
    private fun revealChip(chip: View?) {
        val strip = chip?.parent?.parent as? android.widget.HorizontalScrollView ?: return
        strip.smoothScrollTo((chip.left - (strip.width - chip.width) / 2).coerceAtLeast(0), 0)
    }

    // ---- 日付 ----------------------------------------------------------------------------------

    /** 表示している月（1日）。 */
    private val shown: java.util.Calendar = java.util.Calendar.getInstance().apply {
        set(java.util.Calendar.DAY_OF_MONTH, 1)
    }

    private fun shiftMonth(delta: Int) {
        shown.add(java.util.Calendar.MONTH, delta)
        rebuild()
    }

    /** 日付・時刻パネルで選んでいる日。 */
    private val picked: java.util.Calendar = java.util.Calendar.getInstance()
    /** true のときは月のカレンダーから日を選ぶ。 */
    private var dateCalendar = false

    private fun buildDate(): View = if (dateCalendar) buildCalendar() else buildDateList()

    private fun buildDateList(): View {
        val scroll = ScrollView(context)
        val column = LinearLayout(context).apply {
            orientation = VERTICAL
            setPadding(gap, 0, gap, gap)
        }
        scroll.addView(column)
        val y = picked.get(java.util.Calendar.YEAR)
        val m = picked.get(java.util.Calendar.MONTH) + 1
        val d = picked.get(java.util.Calendar.DAY_OF_MONTH)
        val wIndex = picked.get(java.util.Calendar.DAY_OF_WEEK) - 1
        val w = WEEKDAYS[wIndex]

        // 大きな日付（左右で1日ずつ）
        val big = LinearLayout(context).apply {
            orientation = HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = keyBackground(keyFill)
        }
        fun shiftDay(delta: Int) {
            picked.add(java.util.Calendar.DAY_OF_MONTH, delta)
            rebuild()
        }
        big.addView(key("＜", keyFill, sizeSp = 20f) { shiftDay(-1) }.apply { setPadding(0, 0, 0, 0) },
            LayoutParams(0, LayoutParams.MATCH_PARENT, 1f))
        big.addView(LinearLayout(context).apply {
            orientation = VERTICAL
            gravity = Gravity.CENTER
            addView(label("${y}年${m}月").apply { setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f); alpha = 0.75f })
            addView(label(d.toString()).apply {
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 32f)
                typeface = Typeface.DEFAULT_BOLD
                includeFontPadding = false
            })
            addView(label(w + "曜日").apply { setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f); setTextColor(weekdayColor(wIndex)) })
        }, LayoutParams(0, LayoutParams.MATCH_PARENT, 3f))
        big.addView(key("＞", keyFill, sizeSp = 20f) { shiftDay(1) }.apply { setPadding(0, 0, 0, 0) },
            LayoutParams(0, LayoutParams.MATCH_PARENT, 1f))
        column.addView(big, LayoutParams(LayoutParams.MATCH_PARENT, dp(92f)).apply { setMargins(gap, gap, gap, gap) })

        // 昨日・今日・明日・明後日
        val today = java.util.Calendar.getInstance()
        fun daysFromToday(): Int {
            val a = java.util.Calendar.getInstance().apply { set(y, m - 1, d, 12, 0, 0) }
            val b = java.util.Calendar.getInstance().apply {
                set(today.get(java.util.Calendar.YEAR), today.get(java.util.Calendar.MONTH), today.get(java.util.Calendar.DAY_OF_MONTH), 12, 0, 0)
            }
            return Math.round((a.timeInMillis - b.timeInMillis) / 86_400_000.0).toInt()
        }
        val rel = daysFromToday()
        column.addView(row(listOf(-1 to "昨日", 0 to "今日", 1 to "明日", 2 to "明後日").map { (delta, name) ->
            key(name, if (rel == delta) accentFill else keyFill, sizeSp = 14f) {
                picked.timeInMillis = System.currentTimeMillis()
                picked.add(java.util.Calendar.DAY_OF_MONTH, delta)
                rebuild()
            }.apply { setPadding(0, 0, 0, 0) } to 1f
        }), LayoutParams(LayoutParams.MATCH_PARENT, dp(42f)))

        fun item(text: String) = column.addView(key(text, keyFill, sizeSp = 15f, gravity = Gravity.CENTER_VERTICAL or Gravity.START) {
            listener.onToolText(text, 0, close = true)
        }, LayoutParams(LayoutParams.MATCH_PARENT, dp(42f)).apply { setMargins(gap, gap, gap, gap) })
        fun section(text: String) = column.addView(label(text).apply {
            gravity = Gravity.CENTER_VERTICAL or Gravity.START
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            alpha = 0.75f
            setPadding(dp(6f), dp(6f), 0, dp(2f))
        })

        section("日付（タップで入力）")
        val mm = "%02d".format(m)
        val dd = "%02d".format(d)
        listOf(
            "$m/$d（$w）",
            "$y/$m/$d",
            "${y}年${m}月${d}日（$w）",
            "${m}月${d}日（$w）",
            "${m}月${d}日",
            "$y$mm$dd",
        ).forEach { item(it) }

        val now = java.util.Calendar.getInstance()
        val hh = now.get(java.util.Calendar.HOUR_OF_DAY)
        val mi = now.get(java.util.Calendar.MINUTE)
        val ampm = if (hh < 12) "午前" else "午後"
        val h12 = if (hh % 12 == 0) 12 else hh % 12
        section("今の時刻")
        listOf(
            "$hh:%02d".format(mi),
            "${hh}時${mi}分",
            "$ampm${h12}時${mi}分",
        ).forEach { item(it) }
        section("日付＋時刻")
        listOf(
            "$m/$d（$w） $hh:%02d".format(mi),
            "${m}月${d}日（$w）${hh}時${mi}分",
            "$y/$m/$d $hh:%02d".format(mi),
        ).forEach { item(it) }
        column.addView(key("ほかの時刻を選ぶ", modifierFill, sizeSp = 14f) { mode = Mode.TIME },
            LayoutParams(LayoutParams.MATCH_PARENT, dp(42f)).apply { setMargins(gap, dp(6f), gap, gap) })
        return scroll
    }

    /** 月のカレンダー。日をタップすると、その日を選んで一覧に戻る。 */
    private fun buildCalendar(): View {
        val column = LinearLayout(context).apply { orientation = VERTICAL }
        val today = java.util.Calendar.getInstance()
        val week = LinearLayout(context).apply { orientation = HORIZONTAL }
        WEEKDAYS.forEachIndexed { i, w ->
            week.addView(label(w).apply {
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
                setTextColor(weekdayColor(i))
            }, LayoutParams(0, LayoutParams.MATCH_PARENT, 1f))
        }
        column.addView(week, LayoutParams(LayoutParams.MATCH_PARENT, dp(20f)))
        val first = shown.clone() as java.util.Calendar
        val offset = first.get(java.util.Calendar.DAY_OF_WEEK) - 1
        val days = first.getActualMaximum(java.util.Calendar.DAY_OF_MONTH)
        val cells = List(offset) { 0 } + (1..days).toList()
        val grid = LinearLayout(context).apply { orientation = VERTICAL }
        cells.chunked(7).forEach { chunk ->
            val row = LinearLayout(context).apply { orientation = HORIZONTAL }
            chunk.forEachIndexed { i, day ->
                if (day == 0) {
                    row.addView(View(context), LayoutParams(0, LayoutParams.MATCH_PARENT, 1f))
                    return@forEachIndexed
                }
                val isToday = today.get(java.util.Calendar.YEAR) == shown.get(java.util.Calendar.YEAR) &&
                    today.get(java.util.Calendar.MONTH) == shown.get(java.util.Calendar.MONTH) &&
                    today.get(java.util.Calendar.DAY_OF_MONTH) == day
                val view = key(day.toString(), if (isToday) accentFill else keyFill, sizeSp = 15f) {
                    picked.timeInMillis = shown.timeInMillis
                    picked.set(java.util.Calendar.DAY_OF_MONTH, day)
                    dateCalendar = false
                    rebuild()
                }.apply {
                    setPadding(0, 0, 0, 0)
                    if (!isToday) setTextColor(weekdayColor(i))
                }
                row.addView(view, LayoutParams(0, LayoutParams.MATCH_PARENT, 1f).apply { setMargins(gap, gap, gap, gap) })
            }
            repeat(7 - chunk.size) { row.addView(View(context), LayoutParams(0, LayoutParams.MATCH_PARENT, 1f)) }
            grid.addView(row, LayoutParams(LayoutParams.MATCH_PARENT, 0, 1f))
        }
        column.addView(grid, LayoutParams(LayoutParams.MATCH_PARENT, 0, 1f))
        return column
    }

    private fun weekdayColor(index: Int) = when (index) {
        0 -> Color.parseColor("#D9534F")
        6 -> Color.parseColor("#3D7BD9")
        else -> theme.labelColor
    }

    private fun formatDate(c: java.util.Calendar): String {
        val y = c.get(java.util.Calendar.YEAR)
        val m = c.get(java.util.Calendar.MONTH) + 1
        val d = c.get(java.util.Calendar.DAY_OF_MONTH)
        val w = WEEKDAYS[c.get(java.util.Calendar.DAY_OF_WEEK) - 1]
        return when (dateFormat) {
            0 -> "${m}月${d}日($w)"
            1 -> "${m}月${d}日"
            2 -> "$m/$d($w)"
            3 -> "$m/$d"
            else -> "${y}年${m}月${d}日($w)"
        }
    }

    // ---- マイパネル ----------------------------------------------------------------------------

    private var panelItems: List<String> = profile?.panel.orEmpty()
    private var panelEditing = false
    private var panelSelected = -1
    private var panelAddTab = 0

    private fun panelKey(item: String, fill: Int, onClick: () -> Unit): TextView {
        val body = item.drop(2)
        if (item.startsWith("t:")) {
            val tile = io.github.soichi11208.zinna.settings.ToolbarTools.tile(body)
            return key(tile?.second ?: body, fill, sizeSp = 11f, onClick = onClick).apply {
                setPadding(0, dp(6f), 0, dp(4f))
                val icon = tile?.let { androidx.core.content.ContextCompat.getDrawable(context, it.first)?.mutate() }
                icon?.setTint(if (fill == accentFill) theme.onAccent else theme.labelColor)
                icon?.setBounds(0, 0, dp(20f), dp(20f))
                setCompoundDrawables(null, icon, null, null)
            }
        }
        val face = if (item.startsWith("p:")) body.substringBefore('|') else body
        return key(face, fill, sizeSp = if (face.length <= 2) 20f else 12f, onClick = onClick).apply {
            setPadding(dp(3f), 0, dp(3f), 0)
            maxLines = 2
        }
    }

    private fun panelGrid(column: LinearLayout, items: List<String>, make: (Int, String) -> View) {
        items.withIndex().chunked(4).forEach { chunk ->
            val cells: List<Pair<View, Float>> = chunk.map { (i, item) -> make(i, item) to 1f }
            column.addView(row(cells + List(4 - chunk.size) { View(context) to 1f }), LayoutParams(LayoutParams.MATCH_PARENT, dp(52f)))
        }
    }

    private fun setPanel(items: List<String>) {
        panelItems = items
        listener.onPanelChange(items)
        rebuild()
    }

    private fun buildMyPanel(): View {
        val column = LinearLayout(context).apply { orientation = VERTICAL }
        if (panelItems.isEmpty()) column.addView(hint("「✎ 編集」で、ツール・定型文・絵文字・記号を好きなように集められます"))
        panelGrid(column, panelItems) { i, item ->
            panelKey(item, if (panelEditing && i == panelSelected) accentFill else keyFill) {
                val body = item.drop(2)
                when {
                    panelEditing -> {
                        panelSelected = if (panelSelected == i) -1 else i
                        rebuild()
                    }
                    item.startsWith("t:") -> listener.onRunTool(body)
                    item.startsWith("p:") -> listener.onToolText(body.substringAfter('|'), 0, close = true)
                    else -> listener.onToolText(body, if (body.length == 2 && body[0] in OPENERS) 1 else 0, close = false)
                }
            }
        }
        if (panelEditing) {
            val sel = panelSelected
            if (sel in panelItems.indices) {
                fun move(d: Int) {
                    val to = sel + d
                    if (to !in panelItems.indices) return
                    panelSelected = to
                    setPanel(panelItems.toMutableList().apply { add(to, removeAt(sel)) })
                }
                column.addView(row(listOf(
                    key("◀ 前へ", modifierFill, sizeSp = 13f) { move(-1) } to 1f,
                    key("後ろへ ▶", modifierFill, sizeSp = 13f) { move(1) } to 1f,
                    key("✕ 外す", modifierFill, sizeSp = 13f) {
                        panelSelected = -1
                        setPanel(panelItems.filterIndexed { i, _ -> i != sel })
                    } to 1f,
                )), LayoutParams(LayoutParams.MATCH_PARENT, dp(42f)))
            } else {
                column.addView(hint("上のボタンをタップすると、並べかえと「外す」。下をタップすると足せます"))
            }
            val names = listOf("ツール", "定型文", "絵文字", "記号")
            column.addView(row(names.mapIndexed { i, name ->
                key(name, if (i == panelAddTab) accentFill else modifierFill, sizeSp = 12f) { panelAddTab = i; rebuild() }
                    .apply { setPadding(0, 0, 0, 0) } to 1f
            }), LayoutParams(LayoutParams.MATCH_PARENT, dp(38f)))
            fun chars(sets: List<Pair<String, String>>) = sets.flatMap { it.second.split(' ') }.filter { it.isNotBlank() }
            val source = when (panelAddTab) {
                0 -> io.github.soichi11208.zinna.settings.ToolbarTools.all.map { "t:" + it.id }.filter { it != "t:mypanel" && it != "t:symbol" }
                1 -> phrases.map { "p:$it" }
                2 -> (favoriteEmojis() + chars(EMOJI_SETS.take(EMOJI_COUNT))).map { "s:$it" }
                else -> (symbols + chars(EMOJI_SETS.drop(EMOJI_COUNT))).map { "s:$it" }
            }.distinct().filter { it !in panelItems }
            panelGrid(column, source) { _, item -> panelKey(item, keyFill) { setPanel(panelItems + item) } }
        }
        return ScrollView(context).apply {
            addView(column)
            // 足したり動かしたりしても、見ていた場所のまま
            val y = panelScrollY
            if (panelEditing) post { scrollTo(0, y) }
            setOnScrollChangeListener { _, _, now, _, _ -> panelScrollY = now }
        }
    }

    private var panelScrollY = 0

    // ---- アプリごとの切り替え --------------------------------------------------------------------

    private fun buildProfiles(): View {
        val column = LinearLayout(context).apply { orientation = VERTICAL }
        val all = numbers?.profiles.orEmpty()
        val app = appName() ?: "このアプリ"
        column.addView(hint("「$app」で使うセットを選んでください。次からは、このアプリを開くと自動で切り替わります"))
        all.chunked(3).forEach { chunk ->
            val cells: List<Pair<View, Float>> = chunk.map { p ->
                val on = p.id == profile?.id
                key(p.name, if (on) accentFill else keyFill, sizeSp = 15f, bold = on) { listener.onProfilePick(p.id) }
                    .apply { setPadding(dp(2f), 0, dp(2f), 0) } to 1f
            }
            column.addView(row(cells + List(3 - chunk.size) { View(context) to 1f }), LayoutParams(LayoutParams.MATCH_PARENT, dp(52f)))
        }
        column.addView(hint("色・ツールの並び・最初に開く定型文は、設定の「アプリごとの切り替え」で変えられます"))
        return ScrollView(context).apply { addView(column) }
    }

    // ---- 連番 ----------------------------------------------------------------------------------

    private fun buildNumbering(): View {
        val s = numbers ?: return View(context)
        val column = LinearLayout(context).apply { orientation = VERTICAL }
        val h = dp(42f)
        fun line(vararg items: Pair<View, Float>) = column.addView(row(items.toList()), LayoutParams(LayoutParams.MATCH_PARENT, h))
        fun tight(v: TextView) = v.apply { setPadding(0, 0, 0, 0) }

        // 形を選ぶ（選びなおしたら1から）
        (Numbering.BUILT_IN + s.numberCustom).chunked(4).forEach { chunk ->
            val cells: List<Pair<View, Float>> = chunk.map { f ->
                val sample = if (f == "{①} ") "①②③" else (1..2).joinToString(" ") { Numbering.marker(f, it).trim() }
                tight(key(sample, if (f == s.numberFormat) accentFill else keyFill, sizeSp = 14f) {
                    s.numberFormat = f
                    s.numberNext = 1
                    rebuild()
                }) to 1f
            }
            line(*(cells + List(4 - chunk.size) { View(context) to 1f }).toTypedArray())
        }
        val n = s.numberNext
        val marker = Numbering.marker(s.numberFormat, n)
        line(
            tight(key("－", modifierFill, sizeSp = 18f) { s.numberNext = (n - 1).coerceAtLeast(1); rebuild() }) to 0.7f,
            key("「${marker.trim()}」を入れる", accentFill, sizeSp = 16f, bold = true) {
                s.numberNext = n + 1
                listener.onToolText(marker, 0, close = true)
            } to 2.6f,
            tight(key("＋", modifierFill, sizeSp = 18f) { s.numberNext = (n + 1).coerceAtMost(200); rebuild() }) to 0.7f,
        )
        line(
            tight(key("1に戻す", modifierFill, sizeSp = 13f) { s.numberNext = 1; rebuild() }) to 1f,
            tight(key("選んだ行に番号を付ける", modifierFill, sizeSp = 13f) { listener.onNumberSelection() }) to 2f,
        )
        line(tight(key(if (s.numberAuto) "✓ 自動連番：オン" else "自動連番：オフ", if (s.numberAuto) accentFill else keyFill, sizeSp = 14f) {
            s.numberAuto = !s.numberAuto
            rebuild()
        }) to 1f)
        column.addView(hint("オンのとき、番号の行で改行すると次の番号が付きます。番号だけの行でもう一度改行すると終わります"))
        return ScrollView(context).apply { addView(column) }
    }

    // ---- 電卓 ----------------------------------------------------------------------------------

    private var calcExpr = ""

    private fun buildCalc(): View {
        val column = LinearLayout(context).apply { orientation = VERTICAL }
        // 電卓メモ（計算の履歴）。あるときだけ出す。タップで答えを入れる
        val history = calcHistory()
        if (history.isNotEmpty()) {
            val historyRow = LinearLayout(context).apply { orientation = HORIZONTAL }
            history.forEach { entry ->
                historyRow.addView(key(entry, keyFill, sizeSp = 12f) {
                    listener.onToolText(entry.substringAfterLast("= ").trim(), 0, close = false)
                }, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.MATCH_PARENT).apply { setMargins(gap, gap, gap, gap) })
            }
            historyRow.addView(key("消す", modifierFill, sizeSp = 12f) {
                listener.onCalcClear()
                rebuild()
            }, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.MATCH_PARENT).apply { setMargins(gap, gap, gap, gap) })
            column.addView(android.widget.HorizontalScrollView(context).apply {
                isHorizontalScrollBarEnabled = false
                addView(historyRow)
            }, LayoutParams(LayoutParams.MATCH_PARENT, dp(32f)))
        }

        // 式と、その時点の答え（1行に）
        val result = Calc.evaluate(calcExpr)
        val display = TextView(context).apply {
            text = if (calcExpr.isEmpty()) "0" else calcExpr + (result?.let { "  = " + Calc.format(it) } ?: "")
            setTextColor(theme.labelColor)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 20f)
            gravity = Gravity.END or Gravity.CENTER_VERTICAL
            isSingleLine = true
            ellipsize = android.text.TextUtils.TruncateAt.START
            setPadding(dp(12f), 0, dp(12f), 0)
            background = keyBackground(ColorUtils.setAlphaComponent(theme.labelColor, 0x10))
        }
        column.addView(display, LayoutParams(LayoutParams.MATCH_PARENT, dp(46f)).apply { setMargins(gap, gap, gap, gap) })

        fun press(k: String) {
            when (k) {
                "C" -> calcExpr = ""
                "⌫" -> calcExpr = calcExpr.dropLast(1)
                "=" -> {
                    val r = Calc.evaluate(calcExpr) ?: return
                    val answer = Calc.format(r)
                    listener.onCalcSave("$calcExpr = $answer")
                    calcExpr = answer
                }
                else -> calcExpr += k
            }
            rebuild()
        }
        fun calcKey(k: String): View {
            val fill = when {
                k == "=" -> accentFill
                k[0].isDigit() || k == "." -> keyFill
                else -> modifierFill
            }
            return key(k, fill, sizeSp = 20f) { press(k) }.apply { setPadding(0, 0, 0, 0) }
        }
        val keys = listOf(
            listOf("C", "(", ")", "÷"),
            listOf("7", "8", "9", "×"),
            listOf("4", "5", "6", "−"),
            listOf("1", "2", "3", "+"),
            listOf("0", ".", "⌫", "="),
        )
        // 左：数字と記号の4列。右：入れるボタンの1列
        val pad = LinearLayout(context).apply { orientation = VERTICAL }
        keys.forEach { line ->
            pad.addView(row(line.map { calcKey(it) to 1f }), LayoutParams(LayoutParams.MATCH_PARENT, 0, 1f))
        }
        val side = LinearLayout(context).apply { orientation = VERTICAL }
        side.addView(key("答えを\n入れる", accentFill, sizeSp = 13f) {
            Calc.evaluate(calcExpr)?.let { listener.onToolText(Calc.format(it), 0, close = true) }
        }.apply { maxLines = 2; setPadding(0, 0, 0, 0) }, LayoutParams(LayoutParams.MATCH_PARENT, 0, 1.5f).apply { setMargins(gap, gap, gap, gap) })
        side.addView(key("式＝答え\nを入れる", keyFill, sizeSp = 12f) {
            Calc.evaluate(calcExpr)?.let { listener.onToolText("$calcExpr = ${Calc.format(it)}", 0, close = true) }
        }.apply { maxLines = 2; setPadding(0, 0, 0, 0) }, LayoutParams(LayoutParams.MATCH_PARENT, 0, 1.5f).apply { setMargins(gap, gap, gap, gap) })
        side.addView(key("税込10%", modifierFill, sizeSp = 12f) {
            if (calcExpr.isNotEmpty()) { calcExpr = "($calcExpr)×1.1"; rebuild() }
        }.apply { setPadding(0, 0, 0, 0) }, LayoutParams(LayoutParams.MATCH_PARENT, 0, 1f).apply { setMargins(gap, gap, gap, gap) })
        side.addView(key("税込8%", modifierFill, sizeSp = 12f) {
            if (calcExpr.isNotEmpty()) { calcExpr = "($calcExpr)×1.08"; rebuild() }
        }.apply { setPadding(0, 0, 0, 0) }, LayoutParams(LayoutParams.MATCH_PARENT, 0, 1f).apply { setMargins(gap, gap, gap, gap) })
        val body = LinearLayout(context).apply {
            orientation = HORIZONTAL
            addView(pad, LayoutParams(0, LayoutParams.MATCH_PARENT, 4f))
            addView(side, LayoutParams(0, LayoutParams.MATCH_PARENT, 1.25f))
        }
        column.addView(body, LayoutParams(LayoutParams.MATCH_PARENT, 0, 1f))
        return column
    }

    // ---- 時刻 ----------------------------------------------------------------------------------

    /** 選んだ「時」。-1 はまだ。 */
    private var pickedHour = -1
    private var timeFormat = 0

    private fun buildTime(): View {
        val column = LinearLayout(context).apply { orientation = VERTICAL }
        val grid = LinearLayout(context).apply { orientation = VERTICAL }
        if (pickedHour < 0) {
            (0..23).chunked(6).forEach { hours ->
                grid.addView(row(hours.map { h ->
                    key(h.toString(), keyFill, sizeSp = 16f) {
                        pickedHour = h
                        rebuild()
                    } to 1f
                }), LayoutParams(LayoutParams.MATCH_PARENT, 0, 1f))
            }
        } else {
            (0..55 step 5).chunked(6).forEach { mins ->
                grid.addView(row(mins.map { m ->
                    key(":%02d".format(m), if (m % 15 == 0) modifierFill else keyFill, sizeSp = 16f) {
                        listener.onToolText(formatTime(pickedHour, m), 0, close = true)
                        pickedHour = -1
                    } to 1f
                }), LayoutParams(LayoutParams.MATCH_PARENT, 0, 1f))
            }
            grid.addView(row(listOf(
                key("${pickedHour}時だけ入れる", keyFill, sizeSp = 13f) {
                    listener.onToolText(formatTime(pickedHour, -1), 0, close = true)
                    pickedHour = -1
                } to 1f,
                key("← 時を選びなおす", modifierFill, sizeSp = 13f) {
                    pickedHour = -1
                    rebuild()
                } to 1f,
            )), LayoutParams(LayoutParams.MATCH_PARENT, 0, 1f))
        }
        column.addView(grid, LayoutParams(LayoutParams.MATCH_PARENT, 0, 1f))
        column.addView(row(listOf(
            key("今", modifierFill, sizeSp = 14f) {
                val now = java.util.Calendar.getInstance()
                listener.onToolText(formatTime(now.get(java.util.Calendar.HOUR_OF_DAY), now.get(java.util.Calendar.MINUTE)), 0, close = true)
            } to 1f,
            key("書式：" + formatTime(14, 30), keyFill, sizeSp = 13f) {
                timeFormat = (timeFormat + 1) % 3
                rebuild()
            } to 2f,
        )), LayoutParams(LayoutParams.MATCH_PARENT, dp(42f)))
        return column
    }

    /** [minute] が -1 なら「14時」「14:00」のように時だけ。 */
    private fun formatTime(hour: Int, minute: Int): String = when (timeFormat) {
        0 -> if (minute < 0) "$hour:00" else "$hour:%02d".format(minute)
        1 -> if (minute <= 0) "${hour}時" else "${hour}時${minute}分"
        else -> {
            val ampm = if (hour < 12) "午前" else "午後"
            val h12 = if (hour % 12 == 0) 12 else hour % 12
            if (minute <= 0) "$ampm${h12}時" else "$ampm${h12}時${minute}分"
        }
    }

    // ---- タスクメモ ----------------------------------------------------------------------------

    private fun buildMemo(): View {
        val column = LinearLayout(context).apply { orientation = VERTICAL }
        column.addView(row(listOf(
            key("＋ 入力中の文を追加", accentFill, sizeSp = 13f) {
                if (listener.onMemoAdd(fromClipboard = false)) rebuild()
            } to 1f,
            key("＋ コピーした文を追加", keyFill, sizeSp = 13f) {
                if (listener.onMemoAdd(fromClipboard = true)) rebuild()
            } to 1f,
        )), LayoutParams(LayoutParams.MATCH_PARENT, dp(46f)))
        val list = LinearLayout(context).apply { orientation = VERTICAL }
        val items = memos()
        if (items.isEmpty()) {
            list.addView(hint("入力欄にやることを書いて「＋ 入力中の文を追加」を押すと、ここに残ります。" +
                "（文を選んでいれば、選んだところだけ追加します）"))
        }
        // まだのものを上、済んだものを下に
        val ordered = items.withIndex().sortedBy { it.value.second }
        for ((index, memo) in ordered) {
            val (text, done) = memo
            val check = key(if (done) "☑" else "☐", keyFill, sizeSp = 20f) {
                listener.onMemoToggle(index)
                rebuild()
            }
            val body = TextView(context).apply {
                this.text = text
                setTextColor(theme.labelColor)
                alpha = if (done) 0.45f else 1f
                paintFlags = if (done) paintFlags or android.graphics.Paint.STRIKE_THRU_TEXT_FLAG
                    else paintFlags and android.graphics.Paint.STRIKE_THRU_TEXT_FLAG.inv()
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
                maxLines = 3
                ellipsize = android.text.TextUtils.TruncateAt.END
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(10f), dp(8f), dp(8f), dp(8f))
                background = keyBackground(keyFill)
                // タップで入力欄に入れる
                setOnClickListener { listener.onToolText(text, 0, close = true) }
            }
            val delete = key("✕", modifierFill, sizeSp = 14f) {
                listener.onMemoDelete(index)
                rebuild()
            }
            list.addView(LinearLayout(context).apply {
                orientation = HORIZONTAL
                addView(check, LayoutParams(dp(44f), LayoutParams.MATCH_PARENT).apply { setMargins(gap, gap, gap, gap) })
                addView(body, LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f).apply { setMargins(gap, gap, gap, gap) })
                addView(delete, LayoutParams(dp(40f), LayoutParams.MATCH_PARENT).apply { setMargins(gap, gap, gap, gap) })
            })
        }
        column.addView(ScrollView(context).apply { addView(list) }, LayoutParams(LayoutParams.MATCH_PARENT, 0, 1f))
        return column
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
        setTextColor(if (fill == accentFill) theme.onAccent else theme.labelColor)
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
        private val WEEKDAYS = listOf("日", "月", "火", "水", "木", "金", "土")
        const val DATE_FORMATS = 5
        /** [EMOJI_SETS] のうち、前から何個が絵文字か（残りは記号）。 */
        const val EMOJI_COUNT = 6
        val EMOJI_SETS = listOf(
            "顔" to "😊 😆 🥰 😍 🤣 😂 🙂 😉 😌 🥺 😢 😭 😤 😡 😳 😱 🤔 🙄 😴 😪 🤤 😋 😎 🤗 🤭 🫢 🫠 😇 🥳 😅 😬 🙃 😮‍💨 🥹 😵‍💫 🤯",
            "ハート" to "❤️ 🧡 💛 💚 🩵 💙 💜 🤍 🖤 🤎 🩷 💕 💞 💓 💗 💖 💘 💝 ❣️ 💔 ♡ ♥️ 💌 💋",
            "手" to "👍 👎 👏 🙌 🙏 🤝 👌 ✌️ 🤞 🫶 👋 ✋ 💪 👉 👈 ☝️ 👆 👇 🫡 🤙 ✊ 👊",
            "しるし" to "✨ 🎉 🎊 💯 ⭐ 🌟 💫 ✅ ☑️ ❌ ⭕ ❗ ❓ ‼️ ⁉️ ⚠️ 🔔 📌 📍 💡 🔥 💤 💢 💦 🎵 🎶 ➡️ ⬅️ ⬆️ ⬇️ 🆗 🆕",
            "もの" to "☕ 🍵 🍰 🍩 🍫 🍙 🍜 🍣 🍺 🍷 🎂 🎁 💐 🌸 🌷 🌹 🍀 🌙 ☀️ ☁️ ☔ ⛄ 🌈 📱 💻 📝 📅 ⏰ 🚃 🚗 🏠 🏢 🛍️ 💄 👗 👠 💍",
            "どうぶつ" to "🐶 🐱 🐰 🐻 🐼 🐨 🐯 🦁 🐮 🐷 🐸 🐵 🐥 🐧 🦊 🐹 🦄 🐳 🐟 🦋 🐝 🐢",
            // ここから記号
            "かっこ" to "（ ） 「 」 『 』 【 】 ［ ］ 〔 〕 〈 〉 《 》 ｛ ｝ ( ) [ ] \" '",
            "句読点・線" to "、 。 ， ． ・ ： ； ！ ？ 〜 ー … ‥ ― ＝ ＿ ／ ＼ ｜ ※ 〃 々 〆",
            "矢印" to "→ ← ↑ ↓ ⇒ ⇔ ↗ ↘ ↙ ↖ ⇧ ⇩ ➡ ⬅ ⬆ ⬇ ↩ ↪ 🔁 🔄",
            "丸数字" to "① ② ③ ④ ⑤ ⑥ ⑦ ⑧ ⑨ ⑩ ⑪ ⑫ ⑬ ⑭ ⑮ ⑯ ⑰ ⑱ ⑲ ⑳ ❶ ❷ ❸ ❹ ❺ Ⅰ Ⅱ Ⅲ Ⅳ Ⅴ",
            "図形" to "○ ● ◎ ◯ □ ■ △ ▲ ▽ ▼ ◇ ◆ ☆ ★ ♡ ♥ ♢ ♤ ♧ ✓ ✔ ✕ ✖ ◉ ▶ ◀",
            "単位・お金" to "円 万円 歳 ¥ ＄ € £ ％ ‰ ℃ ° ㎝ ㎜ ㎏ ㎡ 〒 № ㈱ ㈲ ℡",
            "数学" to "＋ − × ÷ ＝ ≠ ≒ ＜ ＞ ≦ ≧ ± ∞ √ ∴ ∵ π Σ",
        )
        private const val REPEAT_DELAY_MS = 400L
        private const val REPEAT_INTERVAL_MS = 60L
    }
}
