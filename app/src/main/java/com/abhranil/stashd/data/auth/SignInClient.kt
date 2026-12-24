package com.abhranil.stashd.data.auth

import android.content.Context
import androidx.credentials.ClearCredentialStateRequest
import androidx.credentials.CredentialManager
import androidx.credentials.GetCredentialRequest
import androidx.credentials.exceptions.GetCredentialCancellationException
import androidx.credentials.exceptions.GetCredentialException
import androidx.credentials.exceptions.GetCredentialInterruptedException
import androidx.credentials.exceptions.GetCredentialProviderConfigurationException
import androidx.credentials.exceptions.GetCredentialUnsupportedException
import androidx.credentials.exceptions.NoCredentialException
import com.abhranil.stashd.BuildConfig
import com.abhranil.stashd.data.drive.DriveMode
import com.google.android.libraries.identity.googleid.GetSignInWithGoogleOption
import com.google.android.libraries.identity.googleid.GoogleIdTokenCredential
import com.google.android.libraries.identity.googleid.GoogleIdTokenParsingException
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CancellationException
import javax.inject.Inject
import javax.inject.Singleton

data class SignedInAccount(val email: String, val displayName: String?)

class SignInCancelledException : Exception("Sign-in cancelled")

/**
 * Authentication only (which Google account). Drive access is the separate [DriveAuthorizer] step.
 * The ID token is used only to read the email and is not stored.
 */
@Singleton
class SignInClient @Inject constructor(@param:ApplicationContext private val appContext: Context) : CredentialStateClearer {

    val isConfigured: Boolean get() = !DriveMode.useFake

    /** Must be called with an Activity context; shows the Sign in with Google sheet. */
    suspend fun signIn(activityContext: Context): SignedInAccount {
        check(isConfigured) { "Google sign-in is unavailable in this build. Choose files with the Android file picker." }
        val option = GetSignInWithGoogleOption.Builder(BuildConfig.WEB_CLIENT_ID).build()
        val request = GetCredentialRequest.Builder().addCredentialOption(option).build()
        val response = try {
            CredentialManager.create(activityContext).getCredential(activityContext, request)
        } catch (e: GetCredentialCancellationException) {
            throw SignInCancelledException()
        } catch (e: NoCredentialException) {
            throw IllegalStateException("No Google account available on this device. Add one in Settings.", e)
        } catch (e: GetCredentialException) {
            val message = when (e) {
                is GetCredentialInterruptedException -> "Sign-in was interrupted. Tap Continue with Google to try again."
                is GetCredentialProviderConfigurationException, is GetCredentialUnsupportedException ->
                    "Google sign-in is unavailable. Check Google Play services or choose files with the Android file picker."
                else -> if (BuildConfig.BUILD_TYPE == "preview")
                    "Google sign-in failed. Check the network and Preview tester access, or choose files without signing in."
                else "Google sign-in failed. Check your connection and Google account, then try again."
            }
            throw IllegalStateException(message, e)
        }
        val google = try {
            GoogleIdTokenCredential.createFrom(response.credential.data)
        } catch (e: GoogleIdTokenParsingException) {
            throw IllegalStateException("Google returned an unreadable sign-in result. Please try again.", e)
        }
        return SignedInAccount(email = google.id, displayName = google.displayName)
    }

    suspend fun signOut() {
        try {
            CredentialManager.create(appContext).clearCredentialState(ClearCredentialStateRequest())
        } catch (e: CancellationException) {
            throw e
        } catch (_: androidx.credentials.exceptions.ClearCredentialException) {
            // A provider failure must not prevent clearing Stashd's local account and listings.
        }
    }

    /** Next sign-in shows the account picker instead of silently reusing the last account. */
    override suspend fun clearCredentialState() = signOut()
}
