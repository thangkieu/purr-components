package uk.purrspective.drive

import android.accounts.Account
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import com.google.android.gms.auth.api.identity.AuthorizationRequest
import com.google.android.gms.auth.api.identity.AuthorizationResult
import com.google.android.gms.auth.api.identity.ClearTokenRequest
import com.google.android.gms.auth.api.identity.Identity
import com.google.android.gms.common.api.ApiException
import com.google.android.gms.common.api.CommonStatusCodes
import com.google.android.gms.common.api.Scope
import com.google.android.gms.tasks.Task
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/** Open its intentSender with StartIntentSenderForResult, then give the answer to [AndroidDriveAccess.afterConsent]. */
actual typealias DriveConsent = PendingIntent

/** Google's sign-in on a phone. Google knows the app by its package name and signing key, so there is no client id here. */
class AndroidDriveAccess(
    context: Context,
    private val app: DriveApp,
    private val store: DriveStore,
    /** Add to it only to read backups that an older version kept in another place in Drive. */
    private val scopes: List<String> = listOf(DriveApp.SCOPE),
) : DriveAccess {
    private val context = context.applicationContext

    override suspend fun authorize(pick: Boolean): DriveAuth = try {
        val request = AuthorizationRequest.builder().setRequestedScopes(scopes.map { Scope(it) })
        val email = store.read().email
        if (pick) request.setPrompt(AuthorizationRequest.Prompt.SELECT_ACCOUNT)
        else if (email != null) request.setAccount(Account(email, "com.google"))
        val r: AuthorizationResult = Identity.getAuthorizationClient(context).authorize(request.build()).await()
        val pending = r.pendingIntent
        if (r.hasResolution() && pending != null) DriveAuth.NeedsYou(pending) else tokenIn(r)
    } catch (e: CancellationException) {
        throw e
    } catch (e: ApiException) {
        DriveAuth.Failed(explain(e))
    } catch (e: Exception) {
        DriveAuth.Failed("${app.name} couldn't reach Google. Check your connection and try again.")
    }

    /** Reads the answer from Google's permission screen. */
    fun afterConsent(data: Intent?): DriveAuth {
        if (data == null) return DriveAuth.Failed("Google Drive isn't connected.")
        return try {
            tokenIn(Identity.getAuthorizationClient(context).getAuthorizationResultFromIntent(data))
        } catch (e: ApiException) {
            DriveAuth.Failed(explain(e))
        }
    }

    private fun tokenIn(r: AuthorizationResult): DriveAuth =
        r.accessToken?.let { DriveAuth.Token(it) } ?: DriveAuth.Failed("Google didn't give ${app.name} access to Drive. Try again.")

    private fun explain(e: ApiException): String = when (e.statusCode) {
        CommonStatusCodes.DEVELOPER_ERROR -> "Google Drive isn't set up for ${app.name} yet (Google's code 10)."
        CommonStatusCodes.CANCELED, 12501 -> "Google Drive isn't connected."
        CommonStatusCodes.NETWORK_ERROR -> "${app.name} couldn't reach Google. Check your connection and try again."
        else -> "${app.name} couldn't connect to Google Drive (Google's code ${e.statusCode})."
    }

    override suspend fun forget(token: String) {
        try {
            Identity.getAuthorizationClient(context).clearToken(ClearTokenRequest.builder().setToken(token).build()).await()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            // The next try says what is wrong.
        }
    }

    /** Nothing to do: Android keeps the tokens, and Google's permission stays for the person's other devices. */
    override suspend fun disconnect() {}

    private suspend fun <T> Task<T>.await(): T = suspendCancellableCoroutine { c ->
        addOnSuccessListener { c.resume(it) }
        addOnFailureListener { c.resumeWithException(it) }
        addOnCanceledListener { c.cancel() }
    }
}
