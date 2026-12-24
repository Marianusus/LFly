package org.sonora.android.account

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.util.Log
import androidx.annotation.StringRes
import com.google.android.gms.auth.api.identity.AuthorizationRequest
import com.google.android.gms.auth.api.identity.AuthorizationResult
import com.google.android.gms.auth.api.identity.Identity
import com.google.android.gms.common.api.Scope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
import org.sonora.android.R
import org.sonora.android.api.HttpClientProvider
import org.sonora.android.api.PlainError
import org.sonora.android.api.plainWords
import org.sonora.android.data.MusicRepository
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/**
 * Sync with the LFly app on the computer through the listener's Google Drive.
 *
 * Both apps keep one file, `lfly-library.json`, in Drive's hidden app folder (`appDataFolder`:
 * only LFly sees it). Whoever syncs downloads it, merges it with its own library and uploads the
 * result when it differs, so the phone and the computer meet there without being on together.
 *
 * The merge is the three-way one of [LibraryMerge], against what the file held when this phone last
 * synced (the base); the computer's `drive.rs` merges the same way.
 *
 * Access is Google's authorization for the `drive.appdata` scope (Play services): the first time
 * it asks the listener; afterwards it is granted silently. The Android OAuth client must be in the
 * same Google Cloud project as the computer's, or each would see its own app folder.
 */
object DriveSync {
    private const val TAG = "DriveSync"
    private const val SCOPE = "https://www.googleapis.com/auth/drive.appdata"
    private const val PREFS = "lfly_drive"
    private const val EVERY_MS = 5 * 60_000L
    private const val GOOGLE_WAIT_MS = 60_000L

    enum class Phase { OFF, IDLE, SYNCING, ERROR }

    /** [message] says what went wrong, in the listener's language. */
    data class Status(val enabled: Boolean, val phase: Phase, val lastSync: Long?, @StringRes val message: Int? = null)

    private val _status = MutableStateFlow(Status(false, Phase.OFF, null))
    val status: StateFlow<Status> = _status.asStateFlow()

    private val scope = CoroutineScope(Dispatchers.IO)
    private val running = Mutex()
    private var loop: Job? = null
    private lateinit var app: Context

    private val library = DriveLibrary(
        load = {
            val p = prefs()
            p.getString("agreed", null)?.let(LibraryMerge.Agreed::fromJson)
                // Before the merges were counted, only the ids of the last one were kept.
                ?: LibraryMerge.Agreed(
                    LibraryMerge.Base(
                        favorites = p.getStringSet("baseFavorites", null).orEmpty().toSet(),
                        playlists = p.getStringSet("basePlaylists", null).orEmpty().toSet(),
                    )
                )
        },
        save = { prefs().edit().putString("agreed", it.toJson()).remove("baseFavorites").remove("basePlaylists").apply() },
        http = { HttpClientProvider.okHttpClient.newBuilder().readTimeout(30, TimeUnit.SECONDS).build() },
    )

    private val request: AuthorizationRequest
        get() = AuthorizationRequest.builder().setRequestedScopes(listOf(Scope(SCOPE))).build()

    private fun prefs() = app.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    /** At app start: resumes syncing if the listener turned it on. */
    @OptIn(FlowPreview::class)
    fun start(context: Context, repository: MusicRepository) {
        app = context.applicationContext
        val enabled = prefs().getBoolean("enabled", false)
        _status.value = Status(enabled, if (enabled) Phase.IDLE else Phase.OFF, prefs().getLong("lastSync", 0L).takeIf { it > 0 })
        if (!enabled) return
        launchLoop(repository)
    }

    @OptIn(FlowPreview::class)
    private fun launchLoop(repository: MusicRepository) {
        loop?.cancel()
        loop = scope.launch {
            repository.awaitLibraryLoaded()
            // Edits here go up shortly after they settle.
            launch {
                combine(repository.favorites, repository.playlists, repository.history) { _, _, _ -> }
                    .drop(1)
                    .debounce(10_000)
                    .collect { sync(repository) }
            }
            while (true) {
                sync(repository)
                delay(EVERY_MS)
            }
        }
    }

    /**
     * Asks Google for Drive access. Returns null when granted, or the screen the listener must
     * see first (start it, then pass its result to [onConsent]).
     */
    suspend fun authorize(context: Context): PendingIntent? {
        val result = authorization(context)
        return if (result.hasResolution()) result.pendingIntent else null
    }

    /** The consent screen came back: turns syncing on if Google granted access. */
    fun onConsent(context: Context, data: Intent?, repository: MusicRepository): Boolean {
        val ok = runCatching { Identity.getAuthorizationClient(context).getAuthorizationResultFromIntent(data).accessToken != null }
            .getOrDefault(false)
        if (ok) enable(repository) else _status.update { it.copy(phase = Phase.ERROR, message = R.string.drive_denied) }
        return ok
    }

    /** Google could not even be asked: without a word, the switch would seem not to work. */
    fun onNotAuthorized(error: Throwable) {
        if (error is CancellationException) return
        Log.w(TAG, "Access to Drive could not be asked", error)
        _status.update { it.copy(phase = Phase.ERROR, message = plainWords(error, R.string.drive_unavailable)) }
    }

    fun enable(repository: MusicRepository) {
        prefs().edit().putBoolean("enabled", true).apply()
        _status.value = Status(true, Phase.IDLE, _status.value.lastSync)
        launchLoop(repository)
    }

    fun disable() {
        loop?.cancel()
        loop = null
        prefs().edit().putBoolean("enabled", false).apply()
        _status.value = Status(false, Phase.OFF, _status.value.lastSync)
    }

    /**
     * Deletes LFly's file from Drive and turns the sync off here, or throws and leaves both as they
     * were. Another device that still syncs would upload the file again.
     */
    suspend fun deleteBackup() = running.withLock {
        library.delete(token())
        // Still holding the lock: a sync that was waiting finds it turned off.
        disable()
        prefs().edit().remove("agreed").remove("baseFavorites").remove("basePlaylists").remove("lastSync").apply()
        _status.value = Status(false, Phase.OFF, null)
    }

    fun syncNow(repository: MusicRepository) {
        scope.launch { sync(repository) }
    }

    private suspend fun authorization(context: Context): AuthorizationResult =
        suspendCancellableCoroutine { cont ->
            Identity.getAuthorizationClient(context).authorize(request).addOnCompleteListener { task ->
                if (task.isSuccessful) cont.resume(task.result)
                else cont.resumeWithException(task.exception ?: IllegalStateException("Google did not answer"))
            }
        }

    private suspend fun token(): String {
        // One that never comes would keep every later sync waiting.
        val result = withTimeoutOrNull(GOOGLE_WAIT_MS) { authorization(app) } ?: error("Google did not answer")
        if (result.hasResolution()) throw PlainError(R.string.drive_reconnect, "Google wants to ask the listener again")
        return result.accessToken ?: throw PlainError(R.string.drive_denied, "No access token for Drive")
    }

    private suspend fun sync(repository: MusicRepository) = running.withLock {
        if (!_status.value.enabled) return@withLock
        _status.update { it.copy(phase = Phase.SYNCING, message = null) }
        try {
            val done = library.sync(repository, token())
            val now = System.currentTimeMillis()
            prefs().edit().putLong("lastSync", now).apply()
            settle(Phase.IDLE, null, now)
            Log.i(TAG, "Synced: here ${if (done.here) "updated" else "unchanged"}, Drive ${if (done.there) "updated" else "unchanged"}")
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            Log.w(TAG, "Sync failed", e)
            settle(Phase.ERROR, plainWords(e, R.string.drive_failed))
        }
    }

    /** How a sync ended, unless the listener turned it off in the meantime. */
    private fun settle(phase: Phase, @StringRes message: Int?, at: Long? = null) = _status.update {
        if (it.enabled) it.copy(phase = phase, message = message, lastSync = at ?: it.lastSync) else it
    }
}
