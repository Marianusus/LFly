package org.sonora.android.ui.theme

import androidx.compose.material3.ColorScheme
import androidx.compose.ui.graphics.Color
import org.junit.Assert.assertTrue
import org.junit.Test
import org.sonora.android.ui.components.ConnectGreen
import org.sonora.android.ui.components.ConnectGreenOnLight

/**
 * LFly's ink on what Material draws by itself: windows that ask, menus, switches that are off. On the
 * light themes those pieces came from the dark set, so "delete the account?" was dark ink on dark grey.
 */
class MaterialInkTest {
    private val covers = AccentPalette.options.map { it.color } + listOf(Color.Black, Color.White, Color(0xFFFFE066), Color(0xFF10204A))

    private fun ColorScheme.containers() = mapOf(
        "lowest" to surfaceContainerLowest,
        "low" to surfaceContainerLow,
        "container" to surfaceContainer,
        "high" to surfaceContainerHigh,
        "highest" to surfaceContainerHighest,
    )

    private fun everyTheme(check: (name: String, SonoraThemeColors, ColorScheme, BackgroundScheme) -> Unit) {
        for (mode in AppearanceMode.entries) for (style in ThemeStyle.entries) for (cover in covers) {
            val scheme = BackgroundSchemeFactory.build(mode, cover, cover)
            val colors = getSonoraColors(style).withAppearance(scheme)
            check("$mode $style ${Integer.toHexString(cover.hashCode())}", colors, createColorScheme(colors, scheme.isLight), scheme)
        }
    }

    @Test
    fun `text can be read on every surface Material picks by itself`() = everyTheme { name, colors, material, _ ->
        for ((place, surface) in material.containers()) {
            for ((ink, color) in listOf("text" to colors.textPrimary, "second line" to colors.textSecondary)) {
                val contrast = contrastRatio(color.over(surface), surface)
                assertTrue("$name: $ink on $place is $contrast", contrast >= 4.5)
            }
        }
    }

    @Test
    fun `surfaces are opaque, a window does not show the page through`() = everyTheme { name, _, material, _ ->
        for ((place, surface) in material.containers()) assertTrue("$name: $place", surface.alpha == 1f)
    }

    @Test
    fun `the green of the device that plays can be read in the picker`() = everyTheme { name, colors, _, scheme ->
        val sheet = colors.surfaceCard.over(colors.background)
        val row = ConnectGreen.copy(alpha = 0.14f).over(sheet)
        val green = if (scheme.isLight) ConnectGreenOnLight else ConnectGreen
        for (surface in listOf(sheet, row)) assertTrue("$name: ${contrastRatio(green, surface)}", contrastRatio(green, surface) >= 4.5)
    }
}
