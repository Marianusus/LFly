package org.sonora.android.ui.theme

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonColors
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.unit.dp

/**
 * Dynamic color palette and styling definitions for Sonora Android themes.
 */
@Immutable
data class SonoraThemeColors(
    val background: Color,
    val surfaceCard: Color,
    val surfaceHighlight: Color,
    val surfaceSubtle: Color,
    val cardBorder: Color,
    val primaryAccent: Color,
    val secondaryAccent: Color,
    val navBarBackground: Color,
    val navBarBorder: Color,
    val textPrimary: Color = Color(0xFFFFFFFF),
    val textSecondary: Color = Color(0xB3FFFFFF),
    val textTertiary: Color = Color(0x73FFFFFF),
    val isLiquidGlass: Boolean = true,
    val ambientGradients: List<Color> = emptyList(),
    val pillButtons: Boolean = false,
    val cardShape: RoundedCornerShape = RoundedCornerShape(20.dp),
    val buttonShape: RoundedCornerShape = RoundedCornerShape(16.dp)
)

fun getSonoraColors(style: ThemeStyle): SonoraThemeColors = when (style) {
    ThemeStyle.SONORA_AMOLED -> SonoraThemeColors(
        background = AmoledBlack, // Pure AMOLED Pitch Black 0xFF000000
        surfaceCard = AmoledSurfaceCard, // 0xFFFFFFFF.copy(alpha = 0.08f) frosted glass
        surfaceHighlight = AmoledSurfaceHighlight, // 0xFFFFFFFF.copy(alpha = 0.14f)
        surfaceSubtle = AmoledSurfaceSubtle,
        cardBorder = AmoledDivider, // 0xFFFFFFFF.copy(alpha = 0.15f) luminous border
        primaryAccent = AmoledEmerald,
        secondaryAccent = AmoledPurple,
        navBarBackground = Color(0xDB000000), // Frosted glass nav bar over pitch black
        navBarBorder = Color(0xFFFFFFFF).copy(alpha = 0.15f),
        isLiquidGlass = true,
        ambientGradients = listOf(
            AmoledPurple.copy(alpha = 0.20f),
            Color(0xFF000000).copy(alpha = 0.90f),
            Color(0xFF000000)
        ),
        pillButtons = false,
        cardShape = RoundedCornerShape(20.dp),
        buttonShape = RoundedCornerShape(16.dp)
    )
    ThemeStyle.APPLE_LIQUID_GLASS -> SonoraThemeColors(
        background = LiquidGlassBackground,
        surfaceCard = LiquidGlassCardBackground,
        surfaceHighlight = LiquidGlassSurfaceHighlight,
        surfaceSubtle = LiquidGlassSurfaceSubtle,
        cardBorder = LiquidGlassCardBorder,
        primaryAccent = AppleMusicPink,
        secondaryAccent = AppleMusicCyan,
        navBarBackground = LiquidGlassNavBar,
        navBarBorder = LiquidGlassNavBarBorder,
        isLiquidGlass = true,
        ambientGradients = listOf(
            LiquidAmbientPink,
            LiquidAmbientPurple,
            LiquidAmbientCyan,
            LiquidAmbientDeep
        ),
        pillButtons = true,
        cardShape = RoundedCornerShape(24.dp),
        buttonShape = RoundedCornerShape(50.dp) // Apple Music rounded pill buttons
    )
    ThemeStyle.MIDNIGHT_NEON -> SonoraThemeColors(
        background = MidnightNeonBackground,
        surfaceCard = MidnightNeonCardBackground,
        surfaceHighlight = MidnightNeonSurfaceHighlight,
        surfaceSubtle = MidnightNeonSurfaceSubtle,
        cardBorder = MidnightNeonCardBorder,
        primaryAccent = MidnightNeonPrimary,
        secondaryAccent = MidnightNeonSecondary,
        navBarBackground = MidnightNeonNavBar,
        navBarBorder = MidnightNeonNavBarBorder,
        isLiquidGlass = true,
        ambientGradients = listOf(
            MidnightNeonAmbient1,
            MidnightNeonAmbient2,
            MidnightNeonBackground
        ),
        pillButtons = false,
        cardShape = RoundedCornerShape(20.dp),
        buttonShape = RoundedCornerShape(16.dp)
    )
}

/**
 * Material's colours. What LFly does not name itself (windows that ask, menus, switches that are off)
 * has to follow the canvas too: on a [light] one the dark set put LFly's dark ink on dark grey.
 */
fun createColorScheme(colors: SonoraThemeColors, light: Boolean = false): ColorScheme = if (light) {
    val card = colors.surfaceCard.over(colors.background)
    lightColorScheme(
        surfaceContainerLowest = colors.background,
        surfaceContainerLow = card,
        surfaceContainer = card,
        surfaceContainerHigh = card,
        surfaceContainerHighest = colors.surfaceHighlight.over(colors.background)
    )
} else {
    darkColorScheme()
}.copy(
    surfaceTint = colors.primaryAccent,
    primary = colors.primaryAccent,
    onPrimary = Color.White,
    primaryContainer = colors.surfaceHighlight,
    onPrimaryContainer = colors.primaryAccent,
    secondary = colors.secondaryAccent,
    onSecondary = Color.White,
    secondaryContainer = colors.surfaceHighlight,
    onSecondaryContainer = colors.secondaryAccent,
    background = colors.background,
    onBackground = colors.textPrimary,
    surface = colors.surfaceCard,
    onSurface = colors.textPrimary,
    surfaceVariant = colors.surfaceHighlight,
    onSurfaceVariant = colors.textSecondary,
    outline = colors.cardBorder,
    error = SonoraStatusOffline,
    onError = colors.textPrimary
)

val LocalSonoraColors = staticCompositionLocalOf { getSonoraColors(ThemeStyle.SONORA_AMOLED) }
val LocalThemeStyle = staticCompositionLocalOf { ThemeStyle.SONORA_AMOLED }

/**
 * User-selected accent colour (Settings → Appearance). Applies to the non-dynamic
 * (Black AMOLED / White) canvases; dynamic canvases keep their cover-derived accent.
 */
val LocalUserAccent = staticCompositionLocalOf { AccentPalette.DEFAULT.color }

object SonoraTheme {
    val colors: SonoraThemeColors
        @Composable
        get() = LocalSonoraColors.current

    val style: ThemeStyle
        @Composable
        get() = LocalThemeStyle.current

    val cardShape: RoundedCornerShape
        @Composable
        get() = LocalSonoraColors.current.cardShape

    val buttonShape: RoundedCornerShape
        @Composable
        get() = LocalSonoraColors.current.buttonShape
}

/**
 * Adapts the legacy [ThemeStyle] palette to the active Liquid Glass [BackgroundScheme]
 * (canvas, glass tint, accents and text contrast) without breaking existing call sites.
 */
internal fun SonoraThemeColors.withAppearance(scheme: BackgroundScheme): SonoraThemeColors = copy(
    background = scheme.gradient.last(),
    surfaceCard = scheme.glassTint,
    surfaceHighlight = scheme.glassBorder,
    surfaceSubtle = scheme.glassTint.copy(alpha = scheme.glassTint.alpha * 0.5f),
    cardBorder = scheme.glassBorder,
    primaryAccent = scheme.accent,
    secondaryAccent = scheme.accentSecondary,
    navBarBackground = scheme.glassTint.copy(alpha = 0.85f),
    navBarBorder = scheme.glassBorder,
    isLiquidGlass = true,
    ambientGradients = scheme.gradient,
    textPrimary = scheme.onBackground,
    textSecondary = scheme.onBackgroundSecondary,
    textTertiary = scheme.onBackgroundTertiary
)

@Composable
fun SonoraTheme(
    themeStyle: ThemeStyle = ThemeStyle.SONORA_AMOLED,
    appearanceMode: AppearanceMode = AppearanceMode.AMOLED_BLACK,
    accentColor: Color = AccentPalette.DEFAULT.color,
    backgroundScheme: BackgroundScheme? = null,
    motionPreferences: MotionPreferences? = null,
    darkTheme: Boolean = isSystemInDarkTheme(),
    content: @Composable () -> Unit
) {
    val scheme = backgroundScheme ?: remember(appearanceMode, accentColor) {
        // The user-selected accent applies to every theme; dynamic canvases let the cover
        // artwork override it inside SonoraBackground when a cover accent is available.
        BackgroundSchemeFactory.build(appearanceMode, accentColor, accentColor)
    }
    val colors = remember(themeStyle, scheme) { getSonoraColors(themeStyle).withAppearance(scheme) }
    val motion = motionPreferences ?: MotionPreferences.Default
    val colorScheme = remember(colors, scheme.isLight) { createColorScheme(colors, scheme.isLight) }
    val shapes = remember(colors) {
        Shapes(
            extraSmall = RoundedCornerShape(4.dp),
            small = RoundedCornerShape(8.dp),
            medium = colors.buttonShape,
            large = colors.cardShape,
            extraLarge = if (colors.pillButtons) RoundedCornerShape(32.dp) else RoundedCornerShape(24.dp)
        )
    }

    val darkPages = remember { DarkPages() }
    SystemBars(scheme.isLight, darkPages)

    CompositionLocalProvider(
        LocalDarkPages provides darkPages,
        LocalSonoraColors provides colors,
        LocalThemeStyle provides themeStyle,
        LocalAppearanceMode provides appearanceMode,
        LocalUserAccent provides accentColor,
        LocalBackgroundScheme provides scheme,
        LocalMotionPreferences provides motion
    ) {
        MaterialTheme(
            colorScheme = colorScheme,
            shapes = shapes,
            typography = SonoraTypography,
            content = content
        )
    }
}

/**
 * For what stays dark on every theme (the chat's sheets, the profile being edited, Party). On a light
 * theme its fields, buttons and switches would take LFly's dark ink, which cannot be read there.
 */
@Composable
fun OnDarkSurface(content: @Composable () -> Unit) {
    val around = LocalBackgroundScheme.current
    if (!around.isLight) {
        content()
        return
    }
    val style = LocalThemeStyle.current
    val scheme = remember(around.accent, around.accentSecondary) {
        BackgroundSchemeFactory.build(AppearanceMode.AMOLED_BLACK, around.accent, around.accentSecondary)
    }
    val colors = remember(style, scheme) { getSonoraColors(style).withAppearance(scheme) }
    CompositionLocalProvider(LocalSonoraColors provides colors, LocalBackgroundScheme provides scheme) {
        MaterialTheme(
            colorScheme = remember(colors) { createColorScheme(colors) },
            shapes = MaterialTheme.shapes,
            typography = MaterialTheme.typography,
            content = content
        )
    }
}

// ==========================================
// Liquid Glass UI Helpers (OpenDesign Standard)
// ==========================================

/**
 * OpenDesign Liquid Glass modifier.
 * Applies a translucent frosted glass surface with a subtle luminous border
 * and smooth rounded corners (16.dp - 24.dp).
 */
fun Modifier.liquidGlass(
    shape: Shape = RoundedCornerShape(20.dp),
    backgroundColor: Color = Color(0xFFFFFFFF).copy(alpha = 0.08f),
    borderColor: Color = Color(0xFFFFFFFF).copy(alpha = 0.15f),
    borderWidth: androidx.compose.ui.unit.Dp = 1.dp
): Modifier = this
    .clip(shape)
    .background(backgroundColor, shape)
    .border(borderWidth, borderColor, shape)

/**
 * OpenDesign Dark Liquid Glass modifier.
 * Used for floating bars or panels where dark translucency is preferred on AMOLED screens.
 */
fun Modifier.liquidGlassDark(
    shape: Shape = RoundedCornerShape(20.dp),
    backgroundColor: Color = Color(0xCC121212),
    borderColor: Color = Color(0xFFFFFFFF).copy(alpha = 0.15f),
    borderWidth: androidx.compose.ui.unit.Dp = 1.dp
): Modifier = this
    .clip(shape)
    .background(backgroundColor, shape)
    .border(borderWidth, borderColor, shape)

fun Modifier.glassCard(
    shape: Shape = RoundedCornerShape(20.dp),
    backgroundColor: Color = LiquidGlassCardBackground,
    borderColor: Color = LiquidGlassCardBorder
): Modifier = this.liquidGlass(
    shape = shape,
    backgroundColor = backgroundColor,
    borderColor = borderColor,
    borderWidth = 1.dp
)

@Composable
fun Modifier.sonoraCard(
    shape: Shape = SonoraTheme.cardShape,
    border: BorderStroke? = BorderStroke(1.dp, SonoraTheme.colors.cardBorder)
): Modifier = this
    .clip(shape)
    .background(SonoraTheme.colors.surfaceCard, shape)
    .then(
        if (border != null) {
            Modifier.border(border.width, border.brush, shape)
        } else Modifier
    )

@Composable
fun Modifier.liquidAmbientBackground(): Modifier {
    val isGlass = SonoraTheme.colors.isLiquidGlass
    return if (isGlass) {
        this.background(
            Brush.verticalGradient(
                colors = SonoraTheme.colors.ambientGradients
            )
        )
    } else {
        this.background(SonoraTheme.colors.background)
    }
}

@Composable
fun SonoraPillButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    colors: ButtonColors = ButtonDefaults.buttonColors(
        containerColor = SonoraTheme.colors.primaryAccent,
        contentColor = Color.White
    ),
    contentPadding: PaddingValues = ButtonDefaults.ContentPadding,
    content: @Composable RowScope.() -> Unit
) {
    Button(
        onClick = onClick,
        modifier = modifier,
        enabled = enabled,
        shape = SonoraTheme.buttonShape,
        colors = colors,
        contentPadding = contentPadding,
        content = content
    )
}

@Composable
fun SonoraGlassCard(
    modifier: Modifier = Modifier,
    shape: Shape = SonoraTheme.cardShape,
    border: BorderStroke? = BorderStroke(1.dp, SonoraTheme.colors.cardBorder),
    content: @Composable ColumnScope.() -> Unit
) {
    Card(
        modifier = modifier,
        shape = shape,
        colors = CardDefaults.cardColors(
            containerColor = SonoraTheme.colors.surfaceCard
        ),
        border = border,
        content = content
    )
}
