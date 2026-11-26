package com.lectra.app.drive

import android.accounts.Account
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import com.google.android.gms.auth.api.identity.AuthorizationRequest
import com.google.android.gms.auth.api.identity.AuthorizationResult
import com.google.android.gms.auth.api.identity.ClearTokenRequest
import com.google.android.gms.auth.api.identity.Identity
import com.google.android.gms.auth.api.identity.RevokeAccessRequest
import com.google.android.gms.common.api.Scope
import com.google.android.gms.tasks.Task
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/** Result of an authorization attempt. Tokens are never logged or stored on disk. */
sealed interface AuthOutcome {
    data class Granted(val accessToken: String, val result: AuthorizationResult) : AuthOutcome
    /** Google needs the user (account choice, consent, Picker): launch from an Activity. */
    data class NeedsUser(val intent: PendingIntent) : AuthOutcome
    data class Failed(val message: String) : AuthOutcome
}

/**
 * Google Identity Services authorization (Google Play services
 * `AuthorizationClient`) with the drive.file scope only. Account choice,
 * consent and the Drive Picker are Google's own screens: Lectra never sees a
 * password, and never shows Google sign-in in a WebView.
 */
object DriveAuth {
    private val scopes get() = listOf(Scope(DRIVE_FILE_SCOPE))

    fun account(email: String) = Account(email, "com.google")

    /** "Connect Google Drive" / "Add account": Google's account chooser, then consent. */
    fun connectRequest(): AuthorizationRequest = AuthorizationRequest.Builder()
        .setRequestedScopes(scopes)
        .setPrompt(AuthorizationRequest.Prompt.SELECT_ACCOUNT)
        .build()

    /** Silent token for a connected account (consent is asked only if it was lost). */
    fun accountRequest(email: String): AuthorizationRequest = AuthorizationRequest.Builder()
        .setRequestedScopes(scopes)
        .setAccount(account(email))
        .build()

    /** Google's Drive Picker, folders only. Picking a folder grants drive.file access to it. */
    fun folderPickerRequest(email: String): AuthorizationRequest = AuthorizationRequest.Builder()
        .setRequestedScopes(scopes)
        .setAccount(account(email))
        .setOptOutIncludingGrantedScopes(true)
        .setPrompt(AuthorizationRequest.Prompt.CONSENT)
        .addResourceParameter(AuthorizationRequest.ResourceParameter.PICKER_OAUTH_TRIGGER, "true")
        .addResourceParameter(AuthorizationRequest.ResourceParameter.PICKER_ALLOW_FOLDER_SELECTION, "true")
        .addResourceParameter(AuthorizationRequest.ResourceParameter.PICKER_MIMETYPES, FOLDER_MIME)
        .build()

    suspend fun authorize(context: Context, request: AuthorizationRequest): AuthOutcome = try {
        val result = Identity.getAuthorizationClient(context).authorize(request).await()
        val pending = result.pendingIntent
        val token = result.accessToken
        when {
            result.hasResolution() && pending != null -> AuthOutcome.NeedsUser(pending)
            token != null -> AuthOutcome.Granted(token, result)
            else -> AuthOutcome.Failed("Google did not return an authorization.")
        }
    } catch (e: Exception) {
        AuthOutcome.Failed("Google authorization is not available (${e.javaClass.simpleName}).")
    }

    /** Reads the result of Google's screens (account choice, consent, Picker). */
    fun fromIntent(context: Context, data: Intent?): AuthOutcome = try {
        val result = Identity.getAuthorizationClient(context).getAuthorizationResultFromIntent(data)
        result.accessToken?.let { AuthOutcome.Granted(it, result) } ?: AuthOutcome.Failed("No authorization was granted.")
    } catch (e: Exception) {
        AuthOutcome.Failed("Google authorization was cancelled or failed.")
    }

    /** Folder IDs chosen in the Drive Picker ("picked_file_ids", comma-separated). */
    fun pickedIds(result: AuthorizationResult): List<String> =
        result.tokenResponseParams?.getString("picked_file_ids").orEmpty().split(',').map { it.trim() }.filter { it.isNotEmpty() }

    suspend fun token(context: Context, email: String): AuthOutcome = authorize(context, accountRequest(email))

    /** Removes a rejected token from Google Play services' cache, so the next request gets a fresh one. */
    suspend fun clearToken(context: Context, token: String) {
        runCatching { Identity.getAuthorizationClient(context).clearToken(ClearTokenRequest.builder().setToken(token).build()).await() }
    }

    /** Explicit disconnection only: Google revokes all of Lectra's access for that account. */
    suspend fun revoke(context: Context, email: String): Boolean = runCatching {
        Identity.getAuthorizationClient(context)
            .revokeAccess(RevokeAccessRequest.builder().setAccount(account(email)).setScopes(scopes).build())
            .await()
    }.isSuccess
}

suspend fun <T> Task<T>.await(): T = suspendCancellableCoroutine { cont ->
    addOnSuccessListener { cont.resume(it) }
    addOnFailureListener { cont.resumeWithException(it) }
    addOnCanceledListener { cont.cancel() }
}
