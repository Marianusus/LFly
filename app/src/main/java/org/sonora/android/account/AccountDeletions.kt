package org.sonora.android.account

import android.app.Activity
import android.content.Context
import android.util.Log
import android.widget.Toast
import com.google.firebase.FirebaseNetworkException
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.FirebaseAuthInvalidUserException
import com.google.firebase.auth.FirebaseAuthRecentLoginRequiredException
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.FirebaseFirestoreException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withContext
import org.sonora.android.R
import org.sonora.android.auth.SecurePrefs
import org.sonora.android.chat.ChatHub
import org.sonora.android.chat.ChatNotifier
import org.sonora.android.chat.LocalChatStore
import java.io.File
import java.io.IOException

/**
 * "Elimina account": runs [AccountDeletion] outside any screen, remembers one that stopped halfway,
 * and keeps an account that was deleted from another device from being written again by this one.
 */
object AccountDeletions {
    private const val TAG = "AccountDeletion"
    private const val PREFS = "lfly_account"

    /** The uid whose deletion started and has not finished. */
    private const val KEY_DELETING = "deleting"

    /** The uids whose profile this phone has seen on the server: missing later means deleted. */
    private const val KEY_KNOWN = "known_profiles"

    enum class Reason { OFFLINE, WRONG_ACCOUNT, DRIVE, SIGN_IN_TOO_OLD, REFUSED, OTHER }

    sealed interface State {
        data object Idle : State
        data class Running(val step: DeletionStep) : State
        data class Failed(val reason: Reason, val begun: Boolean, val detail: String?) : State
        data object Done : State
    }

    private val _state = MutableStateFlow<State>(State.Idle)
    val state: StateFlow<State> = _state.asStateFlow()

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    private fun prefs(context: Context) = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun start(activity: Activity, user: LFlyUser, alsoDrive: Boolean) {
        if (_state.value is State.Running) return
        val app = activity.applicationContext
        _state.value = State.Running(DeletionStep.IDENTITY)
        scope.launch {
            val resuming = prefs(app).getString(KEY_DELETING, null) == user.uid
            val result = AccountDeletion(FirebaseAccountBackend(activity, user.uid))
                .run(alsoDrive, resuming) { _state.value = State.Running(it) }
            _state.value = when (result) {
                DeletionResult.Deleted -> State.Done
                DeletionResult.Cancelled -> State.Idle
                is DeletionResult.Failed -> {
                    Log.w(TAG, "stopped at ${result.step}", result.error)
                    State.Failed(reasonOf(result.error), result.begun, result.error.message)
                }
            }
        }
    }

    /** The result was read. */
    fun dismiss() {
        if (_state.value !is State.Running) _state.value = State.Idle
    }

    private fun reasonOf(e: Throwable): Reason = when {
        e is WrongAccount -> Reason.WRONG_ACCOUNT
        e is DriveUnreachable -> Reason.DRIVE
        e is FirebaseAuthRecentLoginRequiredException -> Reason.SIGN_IN_TOO_OLD
        e is IOException || e is FirebaseNetworkException -> Reason.OFFLINE
        e is FirebaseFirestoreException -> when (e.code) {
            FirebaseFirestoreException.Code.UNAVAILABLE, FirebaseFirestoreException.Code.DEADLINE_EXCEEDED -> Reason.OFFLINE
            FirebaseFirestoreException.Code.PERMISSION_DENIED, FirebaseFirestoreException.Code.UNAUTHENTICATED -> Reason.REFUSED
            else -> Reason.OTHER
        }
        else -> Reason.OTHER
    }

    /**
     * Before anything else uses Firebase: a deletion left halfway keeps the chat closed, or its
     * profile would be made again; one that ended just before the app did is tidied up.
     */
    fun onAppStart(context: Context) {
        val app = context.applicationContext
        val uid = prefs(app).getString(KEY_DELETING, null) ?: return
        LFlyAccount.hold(uid)
        if (FirebaseAuth.getInstance().currentUser == null) scope.launch { forget(app, uid) }
    }

    @Suppress("ApplySharedPref") // On disk before the first document goes.
    internal suspend fun markBegun(context: Context, uid: String) {
        withContext(Dispatchers.IO) { prefs(context).edit().putString(KEY_DELETING, uid).commit() }
    }

    /** Signed in again on purpose: whatever was left behind, this is an account in use. */
    internal fun onSignedIn(context: Context, uid: String) {
        prefs(context).edit().remove(KEY_DELETING).putStringSet(KEY_KNOWN, known(context) - uid).apply()
        LFlyAccount.hold(null)
    }

    private fun known(context: Context): Set<String> = prefs(context).getStringSet(KEY_KNOWN, emptySet()).orEmpty()

    /** The account's profile is on the server. */
    fun profileSeen(context: Context, uid: String) {
        val now = known(context)
        if (uid !in now) prefs(context).edit().putStringSet(KEY_KNOWN, now + uid).apply()
    }

    /**
     * The server has no profile for [uid]. A new account gets one; an account deleted from another
     * device must not come back, so this phone signs out instead (false).
     */
    suspend fun mayCreateProfile(context: Context, uid: String): Boolean {
        if (uid !in known(context)) {
            val user = FirebaseAuth.getInstance().currentUser?.takeIf { it.uid == uid } ?: return false
            try {
                user.reload().await()
                return true
            } catch (e: FirebaseAuthInvalidUserException) {
                if (e.errorCode != FirebaseAccountBackend.USER_NOT_FOUND) return false
            }
        }
        goneElsewhere(context, uid)
        return false
    }

    /** The account was deleted from another device: nothing more is written, and this phone signs out. */
    fun goneElsewhere(context: Context, uid: String) {
        val app = context.applicationContext
        if (LFlyAccount.user.value?.uid != uid) return
        // At once: this may be called while the chat is starting.
        LFlyAccount.hold(uid)
        ChatHub.backend(app, null)
        scope.launch {
            forget(app, uid)
            Toast.makeText(app, R.string.delete_account_gone_elsewhere, Toast.LENGTH_LONG).show()
        }
    }

    /**
     * Signs out and removes what this phone kept for [uid]: end-to-end keys, chat settings, the
     * chat's offline copy and voice notes. The library, playlists and downloads are not touched.
     */
    internal suspend fun forget(context: Context, uid: String) {
        val app = context.applicationContext
        // If the app closes before the end, the next start finishes it.
        markBegun(app, uid)
        tidy("sign-out") {
            withContext(Dispatchers.Main.immediate) {
                LFlyAccount.hold(uid)
                ChatHub.backend(app, null)
            }
            LFlyAccount.signOut(app)
        }
        tidy("keys") {
            val keys = SecurePrefs(app, "lfly_e2e", dropUnreadable = false)
            keys.putString("device_keys_$uid", null)
            keys.putString("device_id_$uid", null)
        }
        tidy("settings") {
            app.getSharedPreferences("lfly_chat", Context.MODE_PRIVATE).edit().clear().apply()
            ChatNotifier.loadMuted(app)
        }
        tidy("local chat") { withContext(Dispatchers.IO) { LocalChatStore.getInstance(app).reset() } }
        tidy("files") {
            withContext(Dispatchers.IO) {
                File(app.cacheDir, "voice_notes").deleteRecursively()
                File(app.cacheDir, "moments").deleteRecursively()
                app.cacheDir.listFiles { f -> f.name.startsWith("chat_voice_") }?.forEach { it.delete() }
            }
        }
        // Last: the messages Firestore keeps for reading offline. If the app closes before this,
        // the mark is still there and it is done at the next start.
        val cleared = tidy("offline copy") {
            val db = FirebaseFirestore.getInstance()
            db.terminate().await()
            db.clearPersistence().await()
        }
        if (cleared) prefs(app).edit().remove(KEY_DELETING).putStringSet(KEY_KNOWN, known(app) - uid).apply()
        LFlyAccount.hold(null)
    }

    private suspend fun tidy(what: String, block: suspend () -> Unit): Boolean = try {
        block()
        true
    } catch (e: Exception) {
        Log.w(TAG, "$what: ${e.message}")
        false
    }
}
