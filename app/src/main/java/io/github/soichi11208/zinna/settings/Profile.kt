package io.github.soichi11208.zinna.settings

import org.json.JSONArray
import org.json.JSONObject

/**
 * アプリごとに切り替わるセット。null の項目は「共通」と同じにする。
 * [panel] はマイパネルの中身：「t:道具のid」「p:定型文の行」「s:文字」。
 */
data class Profile(
    val id: String,
    val name: String,
    val theme: String? = null,
    val phraseTab: String? = null,
    val tools: List<String>? = null,
    val panel: List<String> = emptyList(),
) {
    fun toJson(): JSONObject = JSONObject().put("id", id).put("name", name)
        .putOpt("theme", theme).putOpt("phraseTab", phraseTab)
        .putOpt("tools", tools?.let { JSONArray(it) }).put("panel", JSONArray(panel))

    companion object {
        const val COMMON = "common"

        fun fromJson(o: JSONObject) = Profile(
            id = o.getString("id"),
            name = o.getString("name"),
            theme = if (o.has("theme")) o.getString("theme") else null,
            phraseTab = if (o.has("phraseTab")) o.getString("phraseTab") else null,
            tools = o.optJSONArray("tools")?.strings(),
            panel = o.optJSONArray("panel")?.strings().orEmpty(),
        )

        private fun JSONArray.strings() = List(length()) { getString(it) }

        val DEFAULTS = listOf(
            Profile(COMMON, "共通", panel = listOf(
                "t:calc", "t:date", "t:time", "t:number", "t:scratch", "t:memo", "t:linestart", "t:lineend",
                "s:「」", "s:（）", "s:〜", "s:…", "s:😊", "s:🙏", "s:✨", "s:💦")),
            Profile("work", "仕事", panel = listOf(
                "p:お疲れ様です。", "p:承知しました！", "p:ご確認をお願いいたします。", "p:よろしくお願いいたします。",
                "t:date", "t:time", "t:number", "t:calc", "s:【】", "s:「」", "s:→", "s:※")),
            Profile("daily", "日常", panel = listOf(
                "s:😊", "s:😂", "s:🥺", "s:😭", "s:🙏", "s:👍", "s:✨", "s:💕", "s:💦", "s:🎉", "p:ありがとう！", "p:了解〜！")),
            Profile("ai", "AI", panel = listOf(
                "p:続き|続きをお願いします。", "p:別場面|別場面でお願いします。", "p:詳細|もっと細かく描写してください。",
                "p:開発|確認不要です。完成まで進めてください。", "t:number", "t:paste", "t:copyall", "t:clipboard",
                "s:「」", "s:（）", "s:→", "s:・")),
            Profile("write", "執筆", panel = listOf(
                "s:「」", "s:『』", "s:（）", "s:……", "s:――", "s:〜", "s:！", "s:？",
                "t:linestart", "t:lineend", "t:edit", "t:undo")),
        )
    }
}
