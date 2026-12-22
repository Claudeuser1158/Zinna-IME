package io.github.soichi11208.zinna.keyboard

/**
 * 連番（①②③、1. 2. 3. など）の文字を作る。形は「{n}. 」のような型で持つ。
 * 使える印：{n} 数字、{①} 丸数字、{A} {a} 英字、{Ⅰ} ローマ数字。
 */
object Numbering {
    val BUILT_IN = listOf("{①} ", "{n}. ", "{n}) ", "({n}) ", "{A}. ", "{a}. ", "{Ⅰ} ", "第{n} ", "【{n}】")

    private const val MAX = 200

    fun marker(template: String, n: Int): String = template
        .replace("{n}", n.toString())
        .replace("{①}", circled(n))
        .replace("{A}", letters(n))
        .replace("{a}", letters(n).lowercase())
        .replace("{Ⅰ}", roman(n))

    /** 行の頭がこの形の番号なら、その数。 */
    fun leading(template: String, line: String): Int? {
        // 「第1」が「第12」に当たらないよう、大きい数から見る
        for (n in MAX downTo 1) {
            val m = marker(template, n).trimEnd()
            if (m.isNotEmpty() && line.startsWith(m)) return n
        }
        return null
    }

    /** 改行したときにどうするか。null なら連番の行ではない（普通に改行する）。 */
    fun onNewline(template: String, line: String): Next? {
        val n = leading(template, line) ?: return null
        // 番号だけの行で改行したら、連番を終わりにする
        if (line.trim() == marker(template, n).trim()) return Next.Finish
        return Next.Continue(n + 1)
    }

    sealed interface Next {
        data object Finish : Next
        data class Continue(val number: Int) : Next
    }

    /** 空でない行の頭に、1から順に番号を付ける。もう付いている番号は付けなおす。 */
    fun numberLines(template: String, text: String): String {
        var n = 0
        return text.split('\n').joinToString("\n") { line ->
            if (line.isBlank()) return@joinToString line
            val old = leading(template, line)
            val body = if (old == null) line else line.removePrefix(marker(template, old).trimEnd()).trimStart()
            marker(template, ++n) + body
        }
    }

    /** 「第1話」「①：」のような見本の書き方から型を作る。 */
    fun fromSample(sample: String): String {
        val digit = Regex("[0-9０-９]+").find(sample)
        return when {
            '①' in sample -> sample.replaceFirst("①", "{①}")
            digit != null -> sample.replaceRange(digit.range, "{n}")
            else -> sample + "{n}"
        } + " "
    }

    private fun circled(n: Int): String = when (n) {
        in 1..20 -> (0x2460 + n - 1).toChar().toString()
        in 21..35 -> (0x3251 + n - 21).toChar().toString()
        in 36..50 -> (0x32B1 + n - 36).toChar().toString()
        else -> "($n)"
    }

    private fun letters(n: Int): String {
        var x = n
        val sb = StringBuilder()
        while (x > 0) {
            x--
            sb.insert(0, 'A' + x % 26)
            x /= 26
        }
        return sb.toString()
    }

    private fun roman(n: Int): String {
        if (n in 1..12) return (0x2160 + n - 1).toChar().toString()
        var x = n
        val sb = StringBuilder()
        for ((v, s) in listOf(100 to "C", 90 to "XC", 50 to "L", 40 to "XL", 10 to "X", 9 to "IX", 5 to "V", 4 to "IV", 1 to "I")) {
            while (x >= v) { sb.append(s); x -= v }
        }
        return sb.toString()
    }
}
