package org.sonora.android.ui

import org.junit.Assert.assertEquals
import org.junit.Test
import org.sonora.android.R
import org.sonora.android.api.PlainError
import java.io.IOException
import java.net.ConnectException
import java.net.SocketTimeoutException
import java.net.UnknownHostException

class PlainWordsTest {

    private fun said(error: Throwable, online: Boolean = true) = plainWords(error, R.string.vm_error_load_playlist, online)

    @Test
    fun `without a connection the listener is told to check it`() {
        assertEquals(R.string.error_no_connection, said(UnknownHostException("Unable to resolve host \"music.youtube.com\"")))
        assertEquals(R.string.error_no_connection, said(IOException("x", SocketTimeoutException("timeout"))))
        assertEquals(R.string.error_no_connection, said(ConnectException("Failed to connect")))
        assertEquals(R.string.error_no_connection, said(IOException("Empty browse response"), online = false))
    }

    @Test
    fun `other failures say what could not be done, not the technical reason`() {
        assertEquals(R.string.vm_error_load_playlist, said(IOException("HTTP 400 from InnerTube browse")))
        assertEquals(R.string.vm_error_load_playlist, said(IllegalStateException("Unparseable playlist detail")))
    }

    @Test
    fun `what the listener can put right is said as it is`() {
        assertEquals(R.string.import_error_link, said(PlainError(R.string.import_error_link, "Not a playlist"), online = false))
    }
}
