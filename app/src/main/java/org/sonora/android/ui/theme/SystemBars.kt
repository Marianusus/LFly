package org.sonora.android.ui.theme

import android.app.Activity
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalView
import androidx.core.view.WindowCompat

/** How many of the pages on screen are dark on every theme, under the clock and under the navigation buttons. */
@Stable
internal class DarkPages {
    var top by mutableIntStateOf(0)
    var bottom by mutableIntStateOf(0)
}

internal val LocalDarkPages = staticCompositionLocalOf { DarkPages() }

/**
 * While this is on screen and [active], the clock and the battery are white. A light theme draws them
 * dark, and over what is dark on every theme (the player, a cover up to the edge) they get lost.
 */
@Composable
fun WhiteSystemBars(active: Boolean = true, bottomToo: Boolean = true) {
    val pages = LocalDarkPages.current
    DisposableEffect(pages, active, bottomToo) {
        if (active) {
            pages.top++
            if (bottomToo) pages.bottom++
        }
        onDispose {
            if (active) {
                pages.top--
                if (bottomToo) pages.bottom--
            }
        }
    }
}

@Composable
internal fun SystemBars(lightTheme: Boolean, darkPages: DarkPages) {
    val view = LocalView.current
    if (view.isInEditMode) return
    val darkIconsOnTop = lightTheme && darkPages.top == 0
    val darkIconsBelow = lightTheme && darkPages.bottom == 0
    SideEffect {
        val window = (view.context as? Activity)?.window
        if (window != null) {
            // Edge-to-edge on every API level: keep both system bars transparent so the
            // app canvas (gradient + ambient glow) extends behind them. Setting a solid
            // colour here produces a flat bar on API 31-34, where these setters still apply.
            window.statusBarColor = Color.Transparent.toArgb()
            window.navigationBarColor = Color.Transparent.toArgb()
            WindowCompat.getInsetsController(window, view).apply {
                isAppearanceLightStatusBars = darkIconsOnTop
                isAppearanceLightNavigationBars = darkIconsBelow
            }
        }
    }
}
