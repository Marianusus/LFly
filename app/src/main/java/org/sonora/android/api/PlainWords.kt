package org.sonora.android.api

import android.content.Context
import androidx.annotation.StringRes
import com.google.android.gms.common.api.ApiException
import com.google.android.gms.common.api.CommonStatusCodes
import com.google.firebase.FirebaseNetworkException
import org.sonora.android.R
import org.sonora.android.data.NetworkMonitor
import java.io.EOFException
import java.io.InterruptedIOException
import java.net.SocketException
import java.net.UnknownHostException
import javax.net.ssl.SSLException

/**
 * What to tell the listener about [error]: what it says itself when it is a [PlainError], that the
 * connection is the trouble when it is, or else [otherwise]. The message of any other error is for
 * the log: it is technical, and in English whatever the language of the app.
 */
internal fun Context.plainWords(error: Throwable, @StringRes otherwise: Int): String =
    getString(plainWords(error, otherwise, NetworkMonitor.isOnline.value))

@StringRes
internal fun plainWords(error: Throwable, @StringRes otherwise: Int, online: Boolean = NetworkMonitor.isOnline.value): Int = when {
    error is PlainError -> error.text
    !online || isConnectionTrouble(error) -> R.string.error_no_connection
    else -> otherwise
}

/** No network, a server that cannot be found or does not answer in time, a connection that drops. */
internal fun isConnectionTrouble(error: Throwable): Boolean =
    generateSequence(error) { it.cause }.take(6).any {
        it is UnknownHostException || it is SocketException || it is InterruptedIOException ||
            it is SSLException || it is EOFException || it is FirebaseNetworkException ||
            (it is ApiException && it.statusCode == CommonStatusCodes.NETWORK_ERROR)
    }
