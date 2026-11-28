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
        )
    }

    companion object {
        const val AUTO = "auto"

        val all = listOf(
            ColorPreset("milktea", "ミルクティー", "#F3E9DF", "#FFFFFF", "#E3D2C1", "#E9DCCF", "#5A4636", "#B08463"),
            ColorPreset("sakura", "さくら", "#FBEFF1", "#FFFFFF", "#F2C9D2", "#F6DDE2", "#6B3B47", "#D9839A"),
            ColorPreset("mint", "ミント", "#E8F4EF", "#FFFFFF", "#C6E3D6", "#D7ECE3", "#2F4F44", "#5FAF92"),
            ColorPreset("lavender", "ラベンダー", "#EFEBF7", "#FFFFFF", "#D7CDEB", "#E3DCF1", "#43385C", "#8E7BC0"),
            ColorPreset("night", "夜空", "#1E2340", "#2C3358", "#444C7A", "#252B4D", "#EEF0FF", "#8C9BFF"),
            ColorPreset("dark", "ダーク", "#1B1C1E", "#2E3033", "#4A4D52", "#232528", "#ECEDEE", "#3D6BD6"),
            ColorPreset("light", "ライト", "#E7E9EC", "#FDFDFD", "#C9CDD3", "#D3D7DD", "#1B1C1E", "#4C7DF0"),
        )

        fun find(id: String): ColorPreset? = all.firstOrNull { it.id == id }
    }
}
