package io.github.soichi11208.zinna.keyboard

/** 電卓の式（＋ − × ÷ とかっこ、％）を計算する。書きかけで計算できないときは null。 */
object Calc {
    fun evaluate(expr: String): Double? = runCatching {
        if (expr.isBlank()) return null
        val p = Parser(expr.replace(" ", ""))
        val v = p.sum()
        if (p.pos != p.s.length || v.isNaN() || v.isInfinite()) null else v
    }.getOrNull()

    /** 整数ならそのまま、小数は10桁で丸めて余分な0を消す。 */
    fun format(v: Double): String {
        if (v == Math.rint(v) && kotlin.math.abs(v) < 1e15) return v.toLong().toString()
        return java.math.BigDecimal(v).round(java.math.MathContext(10)).stripTrailingZeros().toPlainString()
    }

    private class Parser(val s: String) {
        var pos = 0
        private fun peek() = s.getOrNull(pos)

        fun sum(): Double {
            var v = product()
            while (true) {
                v = when (peek()) {
                    '+' -> { pos++; v + product() }
                    '−', '-' -> { pos++; v - product() }
                    else -> return v
                }
            }
        }

        private fun product(): Double {
            var v = unary()
            while (true) {
                v = when (peek()) {
                    '×', '*' -> { pos++; v * unary() }
                    '÷', '/' -> { pos++; v / unary() }
                    else -> return v
                }
            }
        }

        private fun unary(): Double = when (peek()) {
            '−', '-' -> { pos++; -unary() }
            else -> percent()
        }

        private fun percent(): Double {
            var v = atom()
            while (peek() == '%') { pos++; v /= 100 }
            return v
        }

        private fun atom(): Double {
            if (peek() == '(') {
                pos++
                val v = sum()
                if (peek() == ')') pos++ else error("missing )")
                return v
            }
            val start = pos
            while (peek()?.let { it.isDigit() || it == '.' } == true) pos++
            if (start == pos) error("number expected")
            return s.substring(start, pos).toDouble()
        }
    }
}
