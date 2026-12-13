package org.sonora.android.data

import android.content.Context
import android.util.Log
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.FirebaseFirestore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import org.sonora.android.update.AppUpdates
import java.util.Locale
import java.util.UUID

/**
 * Minimal anonymous install heartbeat so active installs can be counted in Firestore
 * (`telemetry/{randomUuid}`) even when the listener does not sign in.
 *
 * Stores and sends zero personal data: only a locally generated random UUID, the app
 * version, platform ("android"), and server timestamp, at most once every 12 hours.
 */
object InstallPing {

    private const val TAG = "InstallPing"
    private const val PREFS = "lfly_install_ping"
    private const val KEY_ID = "install_id"
    private const val KEY_LAST_AT = "last_ping_at"
    private const val KEY_LAST_VERSION = "last_ping_version"
    private const val MIN_INTERVAL_MS = 12 * 60 * 60_000L

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    fun pingIfDue(context: Context) {
        val app = context.applicationContext
        scope.launch {
            runCatching {
                val prefs = app.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                val id = prefs.getString(KEY_ID, null)?.takeIf { it.length == 36 }
                    ?: UUID.randomUUID().toString().lowercase(Locale.US).also {
                        prefs.edit().putString(KEY_ID, it).apply()
                    }
                val version = AppUpdates.currentVersion(app).take(24)
                val now = System.currentTimeMillis()
                val lastAt = prefs.getLong(KEY_LAST_AT, 0L)
                val lastVersion = prefs.getString(KEY_LAST_VERSION, null)
                if (lastVersion == version && now - lastAt in 0L until MIN_INTERVAL_MS) {
                    return@launch
                }
                val payload = mapOf(
                    "v" to version,
                    "p" to "android",
                    "at" to FieldValue.serverTimestamp(),
                )
                FirebaseFirestore.getInstance()
                    .collection("telemetry")
                    .document(id)
                    .set(payload)
                    .addOnSuccessListener {
                        prefs.edit()
                            .putLong(KEY_LAST_AT, System.currentTimeMillis())
                            .putString(KEY_LAST_VERSION, version)
                            .apply()
                    }
                    .addOnFailureListener { err ->
                        Log.d(TAG, "ping skipped: ${err.message}")
                    }
            }
        }
    }
}
