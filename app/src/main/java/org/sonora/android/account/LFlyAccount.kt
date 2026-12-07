package org.sonora.android.account

import android.app.Activity
import android.content.Context
import androidx.credentials.ClearCredentialStateRequest
import androidx.credentials.CredentialManager
import androidx.credentials.CustomCredential
import androidx.credentials.GetCredentialRequest
import com.google.android.libraries.identity.googleid.GetSignInWithGoogleOption
import com.google.android.libraries.identity.googleid.GoogleIdTokenCredential
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.GoogleAuthProvider
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.tasks.await
import org.sonora.android.R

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

    private var listening = false

    /** Starts following Firebase's sign-in state; safe to call more than once. */
    fun start() {
        if (listening) return
        listening = true
        auth.addAuthStateListener { a -> _user.value = a.currentUser?.toLFly() }
        _user.value = auth.currentUser?.toLFly()
    }

    /** Shows Google's account picker and signs in to LFly with the chosen account. */
    suspend fun signIn(activity: Activity): Result<LFlyUser> = runCatching {
        start()
        val option = GetSignInWithGoogleOption.Builder(activity.getString(R.string.default_web_client_id)).build()
        val request = GetCredentialRequest.Builder().addCredentialOption(option).build()
        val credential = CredentialManager.create(activity).getCredential(activity, request).credential
        require(credential is CustomCredential && credential.type == GoogleIdTokenCredential.TYPE_GOOGLE_ID_TOKEN_CREDENTIAL) {
            "Unexpected credential"
        }
        val idToken = GoogleIdTokenCredential.createFrom(credential.data).idToken
        val result = auth.signInWithCredential(GoogleAuthProvider.getCredential(idToken, null)).await()
        result.user?.toLFly() ?: error("Sign-in without a user")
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
