package io.github.soichi11208.zinna.theme

import android.graphics.Color

/**
 * 設定で選べる色のテーマ。「おまかせ」はスマホの壁紙の色（Material You）をそのまま使う。
 * ほかはキーボードの色をまとめて差し替える。
 */
data class ColorPreset(
    val id: String,
    val label: String,
    val background: String,
    val key: String,
    val pressed: String,
    val modifier: String,
    val text: String,
    val accent: String,
    /** 背景の右下の色（グラデーション）。 */
    val backgroundEnd: String? = null,
    val outline: String? = null,
) {
    fun applyTo(theme: KeyboardTheme): KeyboardTheme {
        val bg = Color.parseColor(background)
        val label = Color.parseColor(text)
        return theme.copy(
            backgroundColor = bg,
            keyColor = Color.parseColor(key),
            keyPressedColor = Color.parseColor(pressed),
            modifierKeyColor = Color.parseColor(modifier),
            labelColor = label,
            flickGuideColor = Color.parseColor(accent),
            flickGuideLabelColor = Color.parseColor("#F4F4F8"),
            flickGuideSelectedLabelColor = Color.WHITE,
            candidateBackgroundColor = bg,
            candidateTextColor = label,
            backgroundEndColor = backgroundEnd?.let { Color.parseColor(it) } ?: 0,
            outlineColor = outline?.let { Color.parseColor(it) } ?: 0,
        ).let { it.copy(flickGuideLabelColor = it.onAccent, flickGuideSelectedLabelColor = it.onAccent) }
    }

    companion object {
        const val AUTO = "auto"

        val all = listOf(
            ColorPreset("starry", "星空のお城", "#101B4A", "#24306B", "#5A5FA8", "#1C2658", "#FBEFD9", "#7F71C4", "#3A2B66", "#E9D3A8"),
            ColorPreset("midnight", "ミッドナイト", "#101A38", "#24385C", "#47609A", "#1B2A4A", "#FFFFFF", "#638FE8", "#2D3C73", "#9FB2E0"),
            ColorPreset("butter", "バター", "#FFF9EB", "#FFFFFF", "#F0DA98", "#F5E8BE", "#403B32", "#EBC65D", "#F5E8BE", "#D9BE78"),
            ColorPreset("british", "英国風", "#1F3329", "#35493D", "#5B705F", "#2A3D32", "#F4E9D2", "#B08A4E", "#33291E", "#C9AE7A"),
            ColorPreset("milktea", "ミルクティー", "#F3E9DF", "#FFFFFF", "#E3D2C1", "#E9DCCF", "#5A4636", "#B08463"),
            ColorPreset("sakura", "さくら", "#FBEFF1", "#FFFFFF", "#F2C9D2", "#F6DDE2", "#6B3B47", "#D9839A"),
            ColorPreset("mint", "ミント", "#E8F4EF", "#FFFFFF", "#C6E3D6", "#D7ECE3", "#2F4F44", "#5FAF92"),
            ColorPreset("lavender", "ラベンダー", "#EFEBF7", "#FFFFFF", "#D7CDEB", "#E3DCF1", "#43385C", "#8E7BC0"),
            ColorPreset("night", "夜空", "#1E2340", "#2C3358", "#444C7A", "#252B4D", "#EEF0FF", "#8C9BFF"),
            ColorPreset("dark", "ダーク", "#1B1C1E", "#2E3033", "#4A4D52", "#232528", "#ECEDEE", "#3D6BD6"),
            ColorPreset("light", "ライト", "#E7E9EC", "#FDFDFD", "#C9CDD3", "#D3D7DD", "#1B1C1E", "#4C7DF0"),
        )

        const val CUSTOM = "custom"

        fun find(id: String): ColorPreset? = all.firstOrNull { it.id == id }

        /** 自分で選んだ4色から作る。押したとき・機能キーの色は、そこから混ぜて作る。 */
        fun custom(colors: List<String>): ColorPreset? = runCatching {
            val (bg, key, text, accent) = colors
            val k = Color.parseColor(key)
            val t = Color.parseColor(text)
            val b = Color.parseColor(bg)
            fun hex(c: Int) = String.format("#%06X", 0xFFFFFF and c)
            ColorPreset(
                CUSTOM, "じぶんで", bg, key,
                pressed = hex(androidx.core.graphics.ColorUtils.blendARGB(k, t, 0.25f)),
                modifier = hex(androidx.core.graphics.ColorUtils.blendARGB(k, b, 0.5f)),
                text = text, accent = accent,
            )
        }.getOrNull()
    }
}
