package org.sonora.android.ui

/**
 * The pages open over the tabs, one on top of the other. Each keeps what it had loaded while
 * another covers it: going back finds it complete and at the same place, network or not.
 */
internal class PageStack {
    class Open(val page: ScreenDestination) {
        /** What the page showed when another was opened over it; null when nothing had come in yet. */
        var loaded: Any? = null
            internal set
    }

    private val open = mutableListOf(Open(ScreenDestination.TabContent))

    val top: ScreenDestination get() = open.last().page
    val size: Int get() = open.size
    val pages: List<ScreenDestination> get() = open.map { it.page }

    /** Opens [page] over the one on screen, which had [loaded]; false when it is that one: a second tap. */
    fun push(page: ScreenDestination, loaded: Any? = null): Boolean {
        if (page == top) return false
        open.last().loaded = loaded
        open += Open(page)
        return true
    }

    /** Closes the page on screen and gives the one under it; null when only the tabs are left. */
    fun pop(): Open? {
        if (open.size == 1) return null
        open.removeAt(open.lastIndex)
        return open.last()
    }

    /** Closes every page: the tabs are on screen again. */
    fun clear() {
        open.subList(1, open.size).clear()
    }
}
