package org.sonora.android.ui.theme

import android.content.Context
import android.content.SharedPreferences
import androidx.annotation.StringRes
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.platform.LocalContext
import org.sonora.android.R

/** How playlist and album pages are laid out. */
enum class PageStyle(@StringRes val titleRes: Int, @StringRes val subtitleRes: Int) {
    CLASSIC(R.string.ui_page_classic, R.string.ui_page_classic_sub),
    FULL_COVER(R.string.ui_page_full_cover, R.string.ui_page_full_cover_sub),
    GEMINI(R.string.ui_light, R.string.ui_page_light_sub),
}

/** How the full player, its lyrics and its queue look. */
enum class PlayerStyle(@StringRes val titleRes: Int, @StringRes val subtitleRes: Int) {
    CLASSIC(R.string.ui_player_classic, R.string.ui_player_classic_sub),
    IMMERSIVE(R.string.ui_player_immersive, R.string.ui_player_immersive_sub),
    GEMINI(R.string.ui_light, R.string.ui_player_light_sub),
}

/** The motion when switching between the tabs of the bar. */
enum class TabMotion(@StringRes val titleRes: Int, @StringRes val subtitleRes: Int) {
    FADE(R.string.ui_tabs_fade, R.string.ui_tabs_fade_sub),
    SLIDE(R.string.ui_tabs_slide, R.string.ui_tabs_slide_sub),
    SPRING(R.string.ui_tabs_spring, R.string.ui_tabs_spring_sub),
}

/**
 * The interface choices of Settings › Interface: purely visual, kept on this device only.
 * Read through [LocalInterfaceChoices]; a change recomposes whatever reads it.
 */
@Stable
class InterfaceChoices internal constructor(private val prefs: SharedPreferences?) {
    var pageStyle by mutableStateOf(read(KEY_PAGE, PageStyle.CLASSIC))
        private set
    var playerStyle by mutableStateOf(read(KEY_PLAYER, PlayerStyle.CLASSIC))
        private set
    var tabMotion by mutableStateOf(read(KEY_TABS, TabMotion.FADE))
        private set

    fun updatePageStyle(style: PageStyle) {
        pageStyle = style
        prefs?.edit()?.putString(KEY_PAGE, style.name)?.apply()
    }

    fun updatePlayerStyle(style: PlayerStyle) {
        playerStyle = style
        prefs?.edit()?.putString(KEY_PLAYER, style.name)?.apply()
    }

    fun updateTabMotion(motion: TabMotion) {
        tabMotion = motion
        prefs?.edit()?.putString(KEY_TABS, motion.name)?.apply()
    }

    private inline fun <reified E : Enum<E>> read(key: String, default: E): E {
        val saved = prefs?.getString(key, null) ?: return default
        return enumValues<E>().firstOrNull { it.name == saved } ?: default
    }

    companion object {
        private const val FILE = "lfly_interface"
        private const val KEY_PAGE = "page_style"
        private const val KEY_PLAYER = "player_style"
        private const val KEY_TABS = "tab_motion"

        @Volatile private var instance: InterfaceChoices? = null

        fun get(context: Context): InterfaceChoices =
            instance ?: synchronized(this) {
                instance ?: InterfaceChoices(
                    context.applicationContext.getSharedPreferences(FILE, Context.MODE_PRIVATE)
                ).also { instance = it }
            }
    }
}

/** Defaults (no storage) until the app provides the real choices at the root. */
val LocalInterfaceChoices = staticCompositionLocalOf { InterfaceChoices(null) }

@Composable
fun rememberInterfaceChoices(): InterfaceChoices {
    val context = LocalContext.current
    return remember(context) { InterfaceChoices.get(context) }
}
