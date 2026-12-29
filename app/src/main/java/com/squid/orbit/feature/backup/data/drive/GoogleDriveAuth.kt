package com.squid.orbit.feature.backup.data.drive

import android.app.Activity
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import androidx.credentials.CredentialManager
import androidx.credentials.CustomCredential
import androidx.credentials.GetCredentialRequest
import androidx.credentials.exceptions.GetCredentialCancellationException
import androidx.credentials.exceptions.GetCredentialException
import com.google.android.gms.auth.api.identity.AuthorizationRequest
import com.google.android.gms.auth.api.identity.AuthorizationResult
import com.google.android.gms.auth.api.identity.Identity
import com.google.android.gms.common.api.Scope
import com.google.android.gms.tasks.Task
import com.google.android.libraries.identity.googleid.GetSignInWithGoogleOption
import com.google.android.libraries.identity.googleid.GoogleIdTokenCredential
import com.squid.orbit.feature.backup.domain.CloudAccount
import com.squid.orbit.feature.backup.domain.CloudException
import com.squid.orbit.feature.backup.domain.CloudSignInRequiredException
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlinx.coroutines.suspendCancellableCoroutine

/**
 * Signing in, and getting something that opens the Drive.
 *
 * Two separate things, done in two separate steps, because on Android they
 * genuinely are:
 *
 * 1. **Who** — Credential Manager shows the account picker and hands back an ID
 *    token saying which Google account the person chose. That is authentication
 *    and it grants access to nothing.
 * 2. **What** — the Authorization API asks for the `drive.file` scope and hands
 *    back an OAuth access token. The first time, this needs the person's
 *    consent, which arrives as a [PendingIntent] the screen has to launch.
 *
 * Conflating them is the usual mistake, and it produces an app that appears to
 * sign in and then cannot read anything.
 *
 * ## Nothing here is stored
 *
 * No token is written to Room, to a file, to preferences, or into a backup
 * archive. [GoogleDriveTokenSource] keeps one in memory for the life of a
 * process and asks Play services for another when it expires. What Orbit does
 * persist is the account's `sub` and its address — a key and a label.
 *
 * ## What is and is not verified
 *
 * Every line of this file needs a real device, a real Google account and a
 * configured Cloud project to run at all. It has never been executed. The parts
 * that *could* be pulled out and tested were — see `GoogleIdToken.kt` — and
 * what is left is API calls whose shapes come from Google's documentation.
 */
object GoogleDriveAuth {

    /** The only scope Orbit ever asks for. Files this app created; nothing else. */
    const val DriveFileScope = "https://www.googleapis.com/auth/drive.file"

    /**
     * Shows the account picker and returns who was chosen.
     *
     * [serverClientId] is the **web** OAuth client id from the Cloud console —
     * not the Android one. That trips everybody up once; the Android client
     * exists so Google can check the app's signature, and the web client id is
     * what identifies the app to the token service.
     */
    suspend fun chooseAccount(activity: Activity, serverClientId: String): CloudAccount {
        val option = GetSignInWithGoogleOption.Builder(serverClientId).build()
        val request = GetCredentialRequest.Builder().addCredentialOption(option).build()

        val response = try {
            CredentialManager.create(activity).getCredential(activity, request)
        } catch (e: GetCredentialCancellationException) {
            throw SignInCancelledException()
        } catch (e: GetCredentialException) {
            throw CloudSignInRequiredException(
                e.message ?: "Google could not complete the sign-in",
            )
        }

        val credential = response.credential
        if (credential !is CustomCredential ||
            credential.type != GoogleIdTokenCredential.TYPE_GOOGLE_ID_TOKEN_CREDENTIAL
        ) {
            throw CloudSignInRequiredException("That was not a Google account")
        }

        val google = GoogleIdTokenCredential.createFrom(credential.data)
        val identity = readGoogleIdToken(google.idToken)

        return CloudAccount(
            // The stable `sub` when it can be read, and the address when it
            // cannot — a key that changes when somebody renames their account
            // is better than no account at all.
            id = identity?.subject ?: google.id,
            email = identity?.email ?: google.id,
            displayName = identity?.displayName ?: google.displayName,
        )
    }

    /**
     * Asks for the Drive scope.
     *
     * Returns [Authorized] when Google can issue a token without bothering
     * anybody, or [NeedsConsent] the first time, carrying the intent the screen
     * must launch. After the person agrees, call [resultFrom] on what comes
     * back.
     */
    suspend fun authorize(context: Context): AuthorizationStep {
        val request = AuthorizationRequest.Builder()
            .setRequestedScopes(listOf(Scope(DriveFileScope)))
            .build()

        val result = Identity.getAuthorizationClient(context).authorize(request).await()
        return stepFrom(result)
    }

    /** Reads the outcome of the consent screen the person was just shown. */
    fun resultFrom(context: Context, data: Intent?): AuthorizationStep {
        val result = Identity.getAuthorizationClient(context)
            .getAuthorizationResultFromIntent(data)
        return stepFrom(result)
    }

    private fun stepFrom(result: AuthorizationResult): AuthorizationStep {
        val pending = result.pendingIntent
        if (result.hasResolution() && pending != null) return AuthorizationStep.NeedsConsent(pending)
        val token = result.accessToken
            ?: throw CloudSignInRequiredException("Google did not grant access to Drive")
        return AuthorizationStep.Authorized(token)
    }
}

sealed interface AuthorizationStep {
    /** Google issued a token; Drive is reachable now. */
    data class Authorized(val accessToken: String) : AuthorizationStep

    /** The person has to agree first. The screen launches this. */
    data class NeedsConsent(val pendingIntent: PendingIntent) : AuthorizationStep
}

/** The person backed out of the picker. Not an error — say nothing and stop. */
class SignInCancelledException : CloudException("sign-in was cancelled")

/**
 * Hands [DriveApi] a bearer token, and goes and gets a new one when it is
 * refused.
 *
 * Blocking, because [DriveApi] is, and because it is only ever called from the
 * repository's IO dispatcher. It waits on Play services rather than holding
 * anything: the one field here is a cache with a lifetime of one process, and
 * [invalidate] empties it the moment Drive says a token is no good.
 *
 * If a fresh token cannot be had without the person's involvement — consent
 * revoked, account removed from the device — it throws
 * [CloudSignInRequiredException], which the screens already know how to say.
 */
class GoogleDriveTokenSource(private val context: Context) : DriveTokenSource {

    @Volatile
    private var cached: String? = null

    override fun accessToken(forceFresh: Boolean): String {
        if (!forceFresh) cached?.let { return it }

        val request = AuthorizationRequest.Builder()
            .setRequestedScopes(listOf(Scope(GoogleDriveAuth.DriveFileScope)))
            .build()

        val result = try {
            com.google.android.gms.tasks.Tasks.await(
                Identity.getAuthorizationClient(context).authorize(request),
            )
        } catch (e: Exception) {
            throw CloudSignInRequiredException("Google would not renew access to Drive")
        }

        // A resolution here means consent is needed, and consent needs a screen
        // — which a background backup does not have. Saying so plainly lets the
        // worker record a failure the person can act on next time they open
        // the app, rather than retrying forever against a wall.
        if (result.hasResolution()) {
            throw CloudSignInRequiredException("Open Orbit and allow access to Google Drive")
        }

        val token = result.accessToken
            ?: throw CloudSignInRequiredException("Google did not grant access to Drive")
        cached = token
        return token
    }

    override fun invalidate() {
        cached = null
    }
}

/** Bridges one Play services `Task` to a coroutine, without another dependency. */
private suspend fun <T> Task<T>.await(): T = suspendCancellableCoroutine { continuation ->
    addOnSuccessListener { value -> if (continuation.isActive) continuation.resume(value) }
    addOnFailureListener { error -> if (continuation.isActive) continuation.resumeWithException(error) }
    addOnCanceledListener { continuation.cancel() }
}
