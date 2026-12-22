package io.github.soichi11208.zinna.settings

import io.github.soichi11208.zinna.R

/** 候補の段に出せるツールの一覧。[icon] は段に出す文字、[name] は設定画面での名前。 */
object ToolbarTools {
    data class Tool(val id: String, val icon: String, val name: String)

    val all = listOf(
        Tool("alnum", "英数", "英数キーボード（フローティング）"),
        Tool("symbol", "記号", "記号の一覧"),
        Tool("phrase", "定型", "定型文"),
        Tool("clipboard", "📋", "クリップボード"),
        Tool("copy", "コピー", "選んだところをコピー"),
        Tool("paste", "貼付", "貼り付け"),
        Tool("scratch", "🗒", "下書き"),
        Tool("memo", "📝", "タスクメモ"),
        Tool("edit", "⇔", "テキスト編集（矢印・選択）"),
        Tool("linestart", "行頭", "カーソルを行の頭へ"),
        Tool("lineend", "行末", "カーソルを行の末尾へ"),
        Tool("home", "⇤", "入力欄の先頭へ"),
        Tool("end", "⇥", "入力欄の末尾へ"),
        Tool("copyall", "全コピー", "全部コピー"),
        Tool("clearall", "全消し", "全部消す"),
        Tool("emoji", "😊", "絵文字・記号（お気に入りから）"),
        Tool("date", "📅", "日付"),
        Tool("time", "🕒", "時刻"),
        Tool("calc", "🧮", "電卓（電卓メモつき）"),
        Tool("number", "①②", "連番（①②③・1. 2. 3. など）"),
        Tool("mypanel", "☆", "マイパネル（好きなものを集めた面）"),
        Tool("profile", "⇄", "アプリごとの切り替え"),
        Tool("apps", "▦", "アプリの呼び出し"),
        Tool("undo", "↶", "元に戻す"),
        Tool("settings", "⚙", "設定"),
    )

    fun find(id: String): Tool? = all.firstOrNull { it.id == id }

    /** ツール段のタイルに出すアイコンと短い名前。 */
    fun tile(id: String): Pair<Int, String>? = when (id) {
        "alnum" -> R.drawable.ic_ms_match_case to "英数"
        "symbol" -> R.drawable.ic_ms_alternate_email to "記号"
        "phrase" -> R.drawable.ic_ms_description to "定型"
        "clipboard" -> R.drawable.ic_ms_content_paste to "クリップ"
        "copy" -> R.drawable.ic_ms_content_copy to "コピー"
        "paste" -> R.drawable.ic_ms_content_paste_go to "貼付"
        "scratch" -> R.drawable.ic_ms_edit_note to "下書き"
        "memo" -> R.drawable.ic_ms_sticky_note_2 to "メモ"
        "edit" -> R.drawable.ic_ms_edit to "編集"
        "linestart" -> R.drawable.ic_ms_first_page to "行頭"
        "lineend" -> R.drawable.ic_ms_last_page to "行末"
        "home" -> R.drawable.ic_ms_vertical_align_top to "先頭"
        "end" -> R.drawable.ic_ms_vertical_align_bottom to "末尾"
        "copyall" -> R.drawable.ic_ms_select_all to "全コピー"
        "clearall" -> R.drawable.ic_ms_delete_sweep to "全消し"
        "emoji" -> R.drawable.ic_ms_sentiment_satisfied to "絵・記号"
        "date" -> R.drawable.ic_ms_calendar_month to "日付"
        "time" -> R.drawable.ic_ms_schedule to "時刻"
        "calc" -> R.drawable.ic_ms_calculate to "電卓"
        "number" -> R.drawable.ic_ms_format_list_numbered to "連番"
        "mypanel" -> R.drawable.ic_ms_star to "マイ"
        "profile" -> R.drawable.ic_ms_switch_account to "切替"
        "apps" -> R.drawable.ic_ms_apps to "アプリ"
        "undo" -> R.drawable.ic_ms_undo to "戻す"
        "settings" -> R.drawable.ic_ms_settings to "設定"
        else -> null
    }

    /** v2（コンパクト版）の初期値：1段だけ。 */
    const val V2_DEFAULT = "alnum emoji phrase edit copy paste clipboard mypanel profile calc settings number date|"

    /** 1段目と2段目。よく使うものを1段目に、たまに使うもの（日付・時刻など）は2段目の右に。 */
    const val DEFAULT = "clipboard copy paste scratch memo edit undo settings|linestart lineend copyall clearall calc apps date time"
}
