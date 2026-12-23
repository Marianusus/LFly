package org.sonora.android.account

import android.content.Context
import android.content.SharedPreferences
import android.util.Log
import com.google.gson.JsonObject
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
import org.sonora.android.data.MusicRepository

/**
 * Library sync with LFly for computer over LFly Connect: same network, same account, nothing to
 * set up. The computer opens a short link to this phone, proves the account, offers its library;
 * this phone merges it with its own ([LibraryMerge]), keeps the result and answers with it.
 * What was agreed with each peer is kept here by its device id.
 */
object LibrarySync {
    private const val TAG = "LibrarySync"
    private const val PREFS = "lfly_library_sync"
    private const val LOAD_WAIT_MS = 10_000L

    data class Status(val enabled: Boolean, val lastSync: Long?, val lastDevice: String?)

    private lateinit var app: Context
    private val syncMutex = Mutex()
    private val _status = MutableStateFlow(Status(true, null, null))
    val status: StateFlow<Status> = _status.asStateFlow()

    private fun prefs() = app.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun init(context: Context) {
        app = context.applicationContext
        val p = prefs()
        _status.value = Status(p.getBoolean("enabled", true), p.getLong("lastSync", 0L).takeIf { it > 0 }, p.getString("lastDevice", null))
    }

    fun setEnabled(on: Boolean) {
        prefs().edit().putBoolean("enabled", on).apply()
        _status.update { it.copy(enabled = on) }
    }

    /** What was agreed with [peerId]; before the merges were counted, only the ids of the last one were kept. */
    private fun agreedWith(peerId: String, p: SharedPreferences): LibraryMerge.Agreed =
        p.getString("agreed:$peerId", null)?.let(LibraryMerge.Agreed::fromJson)
            ?: LibraryMerge.Agreed(
                LibraryMerge.Base(
                    favorites = p.getStringSet("fav:$peerId", null).orEmpty().toSet(),
                    playlists = p.getStringSet("pl:$peerId", null).orEmpty().toSet(),
                )
            )

    /** A computer of the account offers its library: merge, keep, and return what to answer (null: off). */
    suspend fun answer(repository: MusicRepository, peerId: String, peerName: String?, offered: JsonObject): JsonObject? {
        if (!::app.isInitialized || !_status.value.enabled) return null
        // Wait for local library JSON files to finish loading so a cold-start sync cannot wipe favorites/playlists.
        withTimeoutOrNull(LOAD_WAIT_MS) { repository.awaitLibraryLoaded() } ?: return null
        return syncMutex.withLock {
            if (!_status.value.enabled) return@withLock null
            val p = prefs()
            val merged = merge(repository, offered, agreedWith(peerId, p))
            val now = System.currentTimeMillis()
            p.edit()
                .putString("agreed:$peerId", merged.agreed.toJson())
                .remove("fav:$peerId")
                .remove("pl:$peerId")
                .putLong("lastSync", now)
                .putString("lastDevice", peerName)
                .apply()
            _status.update { it.copy(lastSync = now, lastDevice = peerName) }
            Log.i(TAG, "Library merged with '$peerName': ${if (merged.changed) "updated here" else "already the same"}")
            merged.answer
        }
    }

    internal class Merged(val answer: JsonObject, val agreed: LibraryMerge.Agreed, val changed: Boolean)

    /** One offer merged into the library: what to answer, and what to remember of it. */
    internal suspend fun merge(repository: MusicRepository, offered: JsonObject, agreed: LibraryMerge.Agreed): Merged {
        val theirs = LibraryMerge.snapshot(offered)
        val known = LibraryMerge.revs(offered)
        val joined = LibraryMerge.join(repository, theirs, known, agreed)
        val next = agreed.sending(joined.library, known, theirs, joined.merged)
        return Merged(joined.merged.toJson(next.last.revs), next, joined.changed)
    }
}
