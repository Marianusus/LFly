package org.sonora.android.chat

import java.text.BreakIterator

/**
 * The first [max] characters at most, never stopping in the middle of one: an emoji is made of
 * two or more, and half of one shows as a broken sign.
 */
fun String.upTo(max: Int): String {
    if (length <= max) return this
    if (max <= 0) return ""
    val ends = BreakIterator.getCharacterInstance()
    ends.setText(this)
    return substring(0, ends.preceding(max + 1))
}

/** The first character, whole, as a capital: it stands for someone without a photo. */
fun String.initial(): String {
    val name = trim()
    if (name.isEmpty()) return ""
    val ends = BreakIterator.getCharacterInstance()
    ends.setText(name)
    return name.substring(0, ends.following(0)).uppercase()
}
