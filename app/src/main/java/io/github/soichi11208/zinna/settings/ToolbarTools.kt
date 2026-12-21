package io.github.soichi11208.zinna.settings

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
        Tool("emoji", "😊", "絵文字"),
        Tool("date", "📅", "日付"),
        Tool("time", "🕒", "時刻"),
        Tool("calc", "🧮", "電卓（電卓メモつき）"),
        Tool("apps", "▦", "アプリの呼び出し"),
        Tool("undo", "↶", "元に戻す"),
        Tool("settings", "⚙", "設定"),
    )

    fun find(id: String): Tool? = all.firstOrNull { it.id == id }

    /** v2（コンパクト版）の初期値：1段だけ。 */
    const val V2_DEFAULT = "alnum emoji symbol phrase copy paste date edit calc settings|"

    /** 1段目と2段目。よく使うものを1段目に、たまに使うもの（日付・時刻など）は2段目の右に。 */
    const val DEFAULT = "clipboard copy paste scratch memo edit undo settings|linestart lineend copyall clearall calc apps date time"
}
