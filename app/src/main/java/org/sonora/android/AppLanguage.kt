package org.sonora.android

import android.content.Context
import android.content.res.Configuration
import android.content.res.Resources
import android.os.LocaleList
import java.util.Locale

/**
 * In-app language selection.
 *
 * The chosen language is persisted in the shared `sonora_settings` preferences and applied by
 * wrapping the base context of the screens, so it works on every API level (no AppCompat
 * dependency) and is authoritative over the system locale. What outlives a change made in
 * Settings (the Application, the playback service) reads its words through [Words].
 *
 * Supported values: [SYSTEM] (follow the device), [ITALIAN], [ENGLISH], [ROMANIAN].
 */
object AppLanguage {

    const val SYSTEM = "system"
    const val ITALIAN = "it"
    const val ENGLISH = "en"
    const val ROMANIAN = "ro"

    val SUPPORTED = listOf(SYSTEM, ITALIAN, ENGLISH, ROMANIAN)

    private const val PREFS = "sonora_settings"
    private const val KEY = "app_language"

    /** The saved tag, once read: it is asked for with every text of the app. */
    @Volatile private var known: String? = null

    /** Persisted language tag, defaulting to [SYSTEM]. */
    fun preferredTag(context: Context): String = known ?: run {
        val saved = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(KEY, SYSTEM)
        (saved?.takeIf { it in SUPPORTED } ?: SYSTEM).also { known = it }
    }

    fun save(context: Context, tag: String) {
        val value = if (tag in SUPPORTED) tag else SYSTEM
        known = value
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putString(KEY, value)
            .apply()
    }

    /**
     * Returns a context whose resources use the selected locale, or [base] unchanged when the
     * preference is [SYSTEM].
     */
    fun wrap(base: Context): Context {
        val tag = preferredTag(base)
        if (tag == SYSTEM) {
            // Another language was in use until now.
            if (defaultSet) LocaleList.setDefault(Resources.getSystem().configuration.locales)
            defaultSet = false
            return base
        }
        val locale = Locale.forLanguageTag(tag)
        Locale.setDefault(locale)
        defaultSet = true
        // The language only: screen, night mode, text size and the rest stay the phone's, as they change.
        val config = Configuration()
        config.fontScale = 0f
        config.setLocale(locale)
        return base.createConfigurationContext(config)
    }

    @Volatile private var defaultSet = false

    /** The country the phone is set to, if any: a language chosen in LFly comes without one. */
    fun deviceCountry(): String {
        val locales = Resources.getSystem().configuration.locales
        return (0 until locales.size()).firstNotNullOfOrNull { locales[it].country.ifBlank { null } }.orEmpty()
    }

    /** The resources of [base] in the language in use now, also after it is changed in Settings. */
    class Words(private val base: Context) {
        private var tag: String? = null
        private var context: Context = base

        val resources: Resources
            @Synchronized get() {
                val now = preferredTag(base)
                if (now != tag) {
                    context = wrap(base)
                    tag = now
                }
                return context.resources
            }
    }
}
