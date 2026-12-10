package com.lifestream.app.data

import android.app.Activity
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import com.google.android.gms.auth.api.identity.AuthorizationRequest
import com.google.android.gms.auth.api.identity.AuthorizationResult
import com.google.android.gms.auth.api.identity.Identity
import com.google.android.gms.common.api.ApiException
import com.google.android.gms.common.api.CommonStatusCodes
import com.google.android.gms.common.api.Scope
import kotlinx.coroutines.suspendCancellableCoroutine
import java.security.MessageDigest
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

sealed class AuthOutcome {
    data class Authorized(val accessToken: String) : AuthOutcome()
    data class NeedsResolution(val pendingIntent: PendingIntent) : AuthOutcome()
}

sealed class ResolutionOutcome {
    data class Authorized(val accessToken: String) : ResolutionOutcome()
    data class Failed(val message: String) : ResolutionOutcome()
}

/**
 * Native Android OAuth 2.0 authorization using Google Play Services AuthorizationClient
 * with strictly the non-sensitive `drive.file` scope.
 */
object GoogleAuthManager {
    private const val DRIVE_FILE_SCOPE = "https://www.googleapis.com/auth/drive.file"
    private const val TASKS_READONLY_SCOPE = "https://www.googleapis.com/auth/tasks.readonly"
    private const val CALENDAR_READONLY_SCOPE = "https://www.googleapis.com/auth/calendar.readonly"

    private fun buildRequest(scope: String = DRIVE_FILE_SCOPE): AuthorizationRequest {
        return AuthorizationRequest.builder()
            .setRequestedScopes(listOf(Scope(scope)))
            .build()
    }

    suspend fun authorize(activity: Activity): AuthOutcome {
        val result: AuthorizationResult = suspendCancellableCoroutine { cont ->
            Identity.getAuthorizationClient(activity)
                .authorize(buildRequest(DRIVE_FILE_SCOPE))
                .addOnSuccessListener { res -> cont.resume(res) }
                .addOnFailureListener { err -> cont.resumeWithException(err) }
        }
        return toAuthOutcome(result)
    }

    suspend fun authorizeTasks(activity: Activity): AuthOutcome {
        val result: AuthorizationResult = suspendCancellableCoroutine { cont ->
            Identity.getAuthorizationClient(activity)
                .authorize(buildRequest(TASKS_READONLY_SCOPE))
                .addOnSuccessListener { res -> cont.resume(res) }
                .addOnFailureListener { err -> cont.resumeWithException(err) }
        }
        return toAuthOutcome(result)
    }

    suspend fun authorizeCalendar(activity: Activity): AuthOutcome {
        val result: AuthorizationResult = suspendCancellableCoroutine { cont ->
            Identity.getAuthorizationClient(activity)
                .authorize(buildRequest(CALENDAR_READONLY_SCOPE))
                .addOnSuccessListener { res -> cont.resume(res) }
                .addOnFailureListener { err -> cont.resumeWithException(err) }
        }
        return toAuthOutcome(result)
    }

    suspend fun authorize(context: Context): AuthOutcome {
        val result: AuthorizationResult = suspendCancellableCoroutine { cont ->
            Identity.getAuthorizationClient(context)
                .authorize(buildRequest())
                .addOnSuccessListener { res -> cont.resume(res) }
                .addOnFailureListener { err -> cont.resumeWithException(err) }
        }
        return toAuthOutcome(result)
    }

    private fun toAuthOutcome(result: AuthorizationResult): AuthOutcome {
        val pending = result.pendingIntent
        if (result.hasResolution() && pending != null) {
            return AuthOutcome.NeedsResolution(pending)
        }
        val token = result.accessToken
        if (!token.isNullOrBlank()) {
            return AuthOutcome.Authorized(token)
        }
        throw IllegalStateException("Google authorization returned neither a token nor a resolution intent.")
    }

    /**
     * Silent background token fetch for WorkManager sync / widget refresh / notification task completion.
     * Returns null if interactive consent is required.
     */
    suspend fun getAccessTokenSilently(context: Context): String? {
        return try {
            when (val outcome = authorize(context)) {
                is AuthOutcome.Authorized -> outcome.accessToken
                is AuthOutcome.NeedsResolution -> null
            }
        } catch (_: Exception) {
            null
        }
    }

    /**
     * Parses the activity result from StartIntentSenderForResult, inspecting result.data even when
     * resultCode == RESULT_CANCELED so Play Services ApiException details (e.g. DEVELOPER_ERROR /
     * missing Android OAuth Client ID or SHA-1 mismatch) are surfaced clearly instead of a generic cancel.
     */
    fun parseResolutionResult(
        activity: Activity,
        resultCode: Int,
        data: Intent?
    ): ResolutionOutcome {
        if (data != null) {
            try {
                val authResult = Identity.getAuthorizationClient(activity)
                    .getAuthorizationResultFromIntent(data)
                val token = authResult.accessToken
                if (!token.isNullOrBlank()) {
                    return ResolutionOutcome.Authorized(token)
                }
            } catch (e: ApiException) {
                return ResolutionOutcome.Failed(formatApiException(activity, e, resultCode))
            } catch (e: Exception) {
                return ResolutionOutcome.Failed(formatAuthException(activity, e, resultCode))
            }
        }

        val extrasSummary = summarizeIntentExtras(data)
        val resultLabel = when (resultCode) {
            Activity.RESULT_OK -> "RESULT_OK (-1)"
            Activity.RESULT_CANCELED -> "RESULT_CANCELED (0)"
            else -> "code $resultCode"
        }
        val sha1 = getSigningSha1(activity)
        val pkg = activity.packageName
        val details = buildString {
            append("Google Sign-In did not complete ($resultLabel).")
            if (extrasSummary.isNotBlank()) {
                append("\nDetails: $extrasSummary")
            }
            append("\n\nIf you did not dismiss the dialog, Google Play Services likely rejected the Android OAuth client configuration:")
            append("\n• Package name: $pkg")
            append("\n• Signing SHA-1: $sha1")
            append("\n\nIn Google Cloud Console → Credentials, ensure an Android OAuth 2.0 Client ID exists with this exact package name and SHA-1, and that your Google account is listed under Test users (or the app is published).")
        }
        return ResolutionOutcome.Failed(details)
    }

    fun formatAuthException(context: Context, err: Throwable, resultCode: Int? = null): String {
        if (err is ApiException) {
            return formatApiException(context, err, resultCode)
        }
        val sha1 = getSigningSha1(context)
        return buildString {
            append("Google Sign-In error: ${err.javaClass.simpleName}: ${err.message ?: "unknown error"}")
            if (resultCode != null) append(" (resultCode=$resultCode)")
            append("\nPackage: ${context.packageName}")
            append("\nSigning SHA-1: $sha1")
        }
    }

    private fun formatApiException(context: Context, e: ApiException, resultCode: Int?): String {
        val code = e.statusCode
        val codeName = CommonStatusCodes.getStatusCodeString(code)
        val statusMsg = e.statusMessage?.takeIf { it.isNotBlank() }
        val sha1 = getSigningSha1(context)
        val pkg = context.packageName

        return buildString {
            append("Google Sign-In failed — $codeName (code $code)")
            if (statusMsg != null) append(": $statusMsg")
            if (resultCode != null && resultCode != Activity.RESULT_OK) {
                append(" [resultCode=$resultCode]")
            }
            when (code) {
                CommonStatusCodes.DEVELOPER_ERROR,
                CommonStatusCodes.SIGN_IN_REQUIRED,
                28444 -> {
                    append("\n\nThis usually means no Android OAuth 2.0 Client ID matches this APK.")
                    append("\n• Package name: $pkg")
                    append("\n• Signing SHA-1: $sha1")
                    append("\nAdd an Android OAuth 2.0 Client ID in Google Cloud Console → Credentials with this exact package name and SHA-1.")
                }

                CommonStatusCodes.NETWORK_ERROR -> {
                    append("\n\nCheck your internet connection and try again.")
                }

                CommonStatusCodes.CANCELED -> {
                    append("\n\nIf you didn't close the prompt yourself, check that an Android OAuth 2.0 Client ID is configured for:")
                    append("\n• Package name: $pkg")
                    append("\n• Signing SHA-1: $sha1")
                    append("\nand that your account is allowed on the OAuth consent screen.")
                }

                else -> {
                    append("\n\nPackage: $pkg")
                    append("\nSigning SHA-1: $sha1")
                }
            }
        }
    }

    private fun summarizeIntentExtras(intent: Intent?): String {
        val extras = intent?.extras ?: return ""
        val keys = extras.keySet()
        if (keys.isEmpty()) return ""
        return keys.joinToString(", ") { k ->
            @Suppress("DEPRECATION")
            val v = extras.get(k)
            "$k=$v"
        }
    }

    fun getSigningSha1(context: Context): String {
        return try {
            val pm = context.packageManager
            val signatures = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                val info = pm.getPackageInfo(context.packageName, PackageManager.GET_SIGNING_CERTIFICATES)
                val signingInfo = info.signingInfo
                if (signingInfo == null) {
                    emptyArray()
                } else if (signingInfo.hasMultipleSigners()) {
                    signingInfo.apkContentsSigners
                } else {
                    signingInfo.signingCertificateHistory
                }
            } else {
                @Suppress("DEPRECATION")
                pm.getPackageInfo(context.packageName, PackageManager.GET_SIGNATURES).signatures ?: emptyArray()
            }
            val certBytes = signatures.firstOrNull()?.toByteArray() ?: return "(unavailable)"
            val digest = MessageDigest.getInstance("SHA-1").digest(certBytes)
            digest.joinToString(":") { b -> "%02X".format(b) }
        } catch (e: Exception) {
            "(error reading SHA-1: ${e.message})"
        }
    }
}
