package io.github.soichi11208.zinna.theme

import android.content.Context
import android.graphics.Color
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import androidx.core.graphics.ColorUtils
import io.github.soichi11208.zinna.keyboard.LayoutRepository
import io.github.soichi11208.zinna.settings.ImeSettings

/** 設定（色・キーの形・透け具合）から実際の見た目を作る。キーボード本体と設定画面の見本で同じものを使う。 */
object ThemeResolver {
    fun resolve(context: Context, repository: LayoutRepository, settings: ImeSettings, presetId: String = settings.colorPreset): KeyboardTheme {
        val base = repository.loadTheme(MaterialYouTheme.ID)
            ?: MaterialYouTheme.create(context, forceDark = settings.pureBlack)
        val preset = if (presetId == ColorPreset.CUSTOM) {
            ColorPreset.custom(settings.customColors)
        } else {
            ColorPreset.find(presetId)
        }
        val colored = preset?.applyTo(base) ?: base
        val shape = settings.keyShape
        val card = shape == "card" || shape == "glass"
        val alpha = settings.keyAlpha(shape)
        fun faded(color: Int, rate: Float) = ColorUtils.setAlphaComponent(color, (255 * alpha * rate).toInt().coerceIn(0, 255))
        // ガラス：白い文字のテーマでは白をうっすら、濃い文字のテーマではキーの色をうっすら重ねる
        val lightText = ColorUtils.calculateLuminance(colored.labelColor or (0xFF shl 24)) > 0.5
        val glassKey = if (shape == "glass" && lightText) Color.WHITE else colored.keyColor
        val glassModifier = if (shape == "glass") glassKey else colored.modifierKeyColor
        val sized = colored.copy(
            keyHeightDp = base.keyHeightDp * settings.keyHeightScale,
            hapticFeedback = settings.keyHaptics,
            flatKeys = shape == "flat" || shape == "outline",
            keyOutline = shape == "outline" || shape == "glass",
            cardKeys = card,
            keyGapDp = if (card) 3f else base.keyGapDp,
            keyColor = faded(glassKey, 1f),
            modifierKeyColor = faded(glassModifier, if (card) 0.7f else 1f),
        )
        return if (settings.pureBlack) sized.asPureBlack() else sized
    }

    fun background(theme: KeyboardTheme): Drawable = GradientDrawable(
        GradientDrawable.Orientation.TL_BR,
        intArrayOf(theme.backgroundColor, if (theme.backgroundEndColor != 0) theme.backgroundEndColor else theme.backgroundColor),
    )
}
