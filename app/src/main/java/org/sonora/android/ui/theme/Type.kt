package org.sonora.android.ui.theme

import androidx.compose.material3.Typography
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import org.sonora.android.R
import kotlin.math.exp

/**
 * LFly's typeface: Inter (SIL OFL 1.1, licence in assets/licenses/Inter-OFL.txt), drawn for
 * screens and close in voice to Apple's SF Pro. Four static cuts; Compose picks the nearest.
 */
val LFlyFont = FontFamily(
    Font(R.font.inter_regular, FontWeight.Normal),
    Font(R.font.inter_medium, FontWeight.Medium),
    Font(R.font.inter_semibold, FontWeight.SemiBold),
    Font(R.font.inter_bold, FontWeight.Bold),
)

/**
 * Inter's "dynamic metrics": tracking that loosens small text and tightens large text, so every
 * size reads as set by hand. Returned in em, so a style copied to another size stays close.
 *   tracking(em) = -0.0223 + 0.185 · e^(-0.1745 · size)
 */
fun interTracking(sizeSp: Float) = (-0.0223f + 0.185f * exp(-0.1745f * sizeSp)).em

private fun style(size: Int, line: Int, weight: FontWeight) = TextStyle(
    fontFamily = LFlyFont,
    fontWeight = weight,
    fontSize = size.sp,
    lineHeight = line.sp,
    letterSpacing = interTracking(size.toFloat())
)

/**
 * One scale for the whole app. Screens pick a role here and adjust only size or weight
 * when they must; sizes in between snap to these steps.
 */
val SonoraTypography = Typography(
    displayLarge = style(40, 46, FontWeight.Bold),
    displayMedium = style(34, 40, FontWeight.Bold),
    displaySmall = style(28, 34, FontWeight.Bold),
    headlineLarge = style(32, 38, FontWeight.Bold),
    headlineMedium = style(24, 30, FontWeight.Bold),
    headlineSmall = style(20, 26, FontWeight.SemiBold),
    titleLarge = style(20, 26, FontWeight.Bold),
    titleMedium = style(18, 24, FontWeight.SemiBold),
    titleSmall = style(16, 22, FontWeight.Medium),
    bodyLarge = style(15, 22, FontWeight.Medium),
    bodyMedium = style(13, 18, FontWeight.Normal),
    bodySmall = style(12, 16, FontWeight.Normal),
    labelLarge = style(14, 20, FontWeight.SemiBold),
    labelMedium = style(12, 16, FontWeight.Medium),
    labelSmall = style(11, 14, FontWeight.Medium),
)
