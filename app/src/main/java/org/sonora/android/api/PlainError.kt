package org.sonora.android.api

import androidx.annotation.StringRes
import java.io.IOException

/** A failure the listener can do something about: [text] says it to them, the message is for the log. */
class PlainError(@StringRes val text: Int, message: String) : IOException(message)
