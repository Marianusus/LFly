package org.sonora.android.account

import android.app.Activity
import android.content.Context
import androidx.credentials.ClearCredentialStateRequest
import androidx.credentials.CredentialManager
import androidx.credentials.CustomCredential
import androidx.credentials.GetCredentialRequest
import androidx.credentials.exceptions.GetCredentialCancellationException
import androidx.credentials.exceptions.NoCredentialException
import com.google.android.libraries.identity.googleid.GetSignInWithGoogleOption
import com.google.android.libraries.identity.googleid.GoogleIdTokenCredential
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.FirebaseAuthException
import com.google.firebase.auth.GoogleAuthProvider
import com.google.gson.JsonParser
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.tasks.await
import org.sonora.android.R
import org.sonora.android.api.plainWords

/** Who is signed in to LFly (Firebase, with their Google account). */
data class LFlyUser(
    val uid: String,
    val name: String,
    val email: String?,
    val photoUrl: String?,
)

/**
 * The LFly account: Google sign-in through Android's Credential Manager, handed to Firebase. It
 * carries the friends chat and the Google Drive backup. Separate from the YouTube Music sign-in.
 */
object LFlyAccount {
    private val auth: FirebaseAuth by lazy { FirebaseAuth.getInstance() }
    private val _user = MutableStateFlow<LFlyUser?>(null)
    val user: StateFlow<LFlyUser?> = _user.asStateFlow()

    /**
     * The signed-in account while it is being deleted, or when that stopped halfway. [user] is then
     * null, so the chat, the profile and everything else that writes for an account stays closed.
     */
    private val _leaving = MutableStateFlow<LFlyUser?>(null)
    val leaving: StateFlow<LFlyUser?> = _leaving.asStateFlow()

    @Volatile
    private var heldUid: String? = null

    private var listening = false

    /** Starts following Firebase's sign-in state; safe to call more than once. */
    fun start() {
        if (listening) return
        listening = true
        auth.addAuthStateListener { publish() }
        publish()
    }

    private fun publish() {
        val current = auth.currentUser?.toLFly()
        val held = current != null && current.uid == heldUid
        _leaving.value = current.takeIf { held }
        _user.value = current.takeUnless { held }
    }

    /** Shows [uid] as [leaving] instead of [user]; null: nobody is leaving. */
    internal fun hold(uid: String?) {
        heldUid = uid
        if (listening) publish()
    }

    /** Shows Google's account picker and signs in to LFly with the chosen account. */
    suspend fun signIn(activity: Activity): Result<LFlyUser> = runCatching {
        start()
        check(AccountDeletions.state.value !is AccountDeletions.State.Running) { "The account is being deleted" }
        val result = auth.signInWithCredential(GoogleAuthProvider.getCredential(googleIdToken(activity), null)).await()
        val user = result.user?.toLFly() ?: error("Sign-in without a user")
        AccountDeletions.onSignedIn(activity, user.uid)
        user
    }

    /** What to tell the listener when [signIn] fails; null when they closed Google's window themselves. */
    fun signInProblem(context: Context, error: Throwable): String? = when {
        // Google calls it a cancellation also when it turns the sign-in down by itself ("reauth failed").
        error is GetCredentialCancellationException && error.message?.contains("reauth", ignoreCase = true) != true -> null
        error is NoCredentialException -> context.getString(R.string.account_sign_in_no_google)
        else -> context.plainWords(error, R.string.account_sign_in_failed)
    }

    /**
     * Signs in to Google again as [uid], which Firebase asks for before deleting an account. The
     * Google account is compared before Firebase hears of it: another one changes nothing.
     */
    internal suspend fun confirm(activity: Activity, uid: String) {
        val user = auth.currentUser?.takeIf { it.uid == uid } ?: error("signed out")
        val idToken = try {
            googleIdToken(activity)
        } catch (e: GetCredentialCancellationException) {
            throw SignInCancelled()
        }
        val google = user.providerData.firstOrNull { it.providerId == GoogleAuthProvider.PROVIDER_ID }?.uid
        if (google != null && google != subjectOf(idToken)) throw WrongAccount()
        try {
            user.reauthenticate(GoogleAuthProvider.getCredential(idToken, null)).await()
        } catch (e: FirebaseAuthException) {
            if (e.errorCode == "ERROR_USER_MISMATCH") throw WrongAccount()
            throw e
        }
        if (auth.currentUser?.uid != uid) throw WrongAccount()
    }

    /** The Google account id inside an ID token (its payload is plain base64url JSON). */
    internal fun subjectOf(idToken: String): String? = runCatching {
        val payload = String(java.util.Base64.getUrlDecoder().decode(idToken.split('.')[1]), Charsets.UTF_8)
        JsonParser.parseString(payload).asJsonObject.get("sub").asString
    }.getOrNull()

    private suspend fun googleIdToken(activity: Activity): String {
        val option = GetSignInWithGoogleOption.Builder(activity.getString(R.string.default_web_client_id)).build()
        val request = GetCredentialRequest.Builder().addCredentialOption(option).build()
        val credential = CredentialManager.create(activity).getCredential(activity, request).credential
        require(credential is CustomCredential && credential.type == GoogleIdTokenCredential.TYPE_GOOGLE_ID_TOKEN_CREDENTIAL) {
            "Unexpected credential"
        }
        return GoogleIdTokenCredential.createFrom(credential.data).idToken
    }

    suspend fun signOut(context: Context) {
        auth.signOut()
        runCatching { CredentialManager.create(context).clearCredentialState(ClearCredentialStateRequest()) }
    }

    private fun com.google.firebase.auth.FirebaseUser.toLFly() = LFlyUser(
        uid = uid,
        name = displayName?.takeIf { it.isNotBlank() } ?: email?.substringBefore('@') ?: "LFly",
        email = email,
        photoUrl = photoUrl?.toString(),
    )
}
