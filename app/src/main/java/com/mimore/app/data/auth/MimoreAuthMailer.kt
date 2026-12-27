package com.mimore.app.data.auth

import android.util.Log
import com.google.firebase.auth.FirebaseUser
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

data class VerifyEmailResult(
    val success: Boolean,
    val usedFallback: Boolean = false,
    val statusCode: Int = -1,
    val debugMessage: String = "",
)

object MimoreAuthMailer {
    private const val TAG = "MimoreAuthMailer"
    const val DEFAULT_ENDPOINT = "https://backend-xi-three-47.vercel.app/api/send-verify"

    suspend fun sendVerificationEmail(
        user: FirebaseUser,
        fallbackToFirebase: Boolean = false,
        endpoint: String = DEFAULT_ENDPOINT,
    ): VerifyEmailResult = withContext(Dispatchers.IO) {
        val email = user.email
        if (email.isNullOrBlank()) {
            Log.e(TAG, "Aborted: FirebaseUser has no email.")
            return@withContext VerifyEmailResult(false, debugMessage = "User email is null/blank")
        }

        val displayName = user.displayName?.takeIf { it.isNotBlank() } ?: "there"
        val targetUrl = endpoint.trim().ifBlank { DEFAULT_ENDPOINT }

        try {
            Log.d(TAG, "POST -> $targetUrl for $email")

            val conn = (URL(targetUrl).openConnection() as HttpURLConnection).apply {
                requestMethod = "POST"
                connectTimeout = 10_000 // 10s precaution against cold starts
                readTimeout = 15_000
                setRequestProperty("Content-Type", "application/json")
                doOutput = true
            }

            val payload = JSONObject().apply {
                put("email", email)
                put("displayName", displayName)
            }.toString()

            conn.outputStream.use { it.write(payload.toByteArray(Charsets.UTF_8)) }

            val code = conn.responseCode
            val stream = if (code in 200..299) conn.inputStream else conn.errorStream
            val body = stream?.bufferedReader()?.use { it.readText() }.orEmpty()

            if (code in 200..299) {
                Log.d(TAG, "Custom email sent! HTTP $code | $body")
                return@withContext VerifyEmailResult(
                    success = true,
                    usedFallback = false,
                    statusCode = code,
                    debugMessage = "Brevo OK ($code)",
                )
            } else {
                Log.e(TAG, "Vercel/Brevo failed! HTTP $code | Body: $body")
                if (fallbackToFirebase) {
                    return@withContext runFallback(user, code, body)
                }
                return@withContext VerifyEmailResult(false, false, code, "HTTP $code: $body")
            }
        } catch (e: Exception) {
            Log.e(TAG, "Network/Exception calling Vercel: ${e.message}", e)
            if (fallbackToFirebase) {
                return@withContext runFallback(user, -1, e.message ?: "Unknown exception")
            }
            return@withContext VerifyEmailResult(false, false, -1, "Exception: ${e.message}")
        }
    }

    private suspend fun runFallback(
        user: FirebaseUser,
        failedCode: Int,
        reason: String,
    ): VerifyEmailResult {
        return try {
            Log.w(TAG, "Triggering default Firebase verification email fallback...")
            user.sendEmailVerification().await()
            VerifyEmailResult(
                success = true,
                usedFallback = true,
                statusCode = failedCode,
                debugMessage = "Fallback used (Vercel failed: $failedCode - $reason)",
            )
        } catch (e: Exception) {
            Log.e(TAG, "Fallback also failed: ${e.message}", e)
            VerifyEmailResult(
                success = false,
                usedFallback = true,
                statusCode = failedCode,
                debugMessage = "Both failed. Vercel: $reason | Firebase: ${e.message}",
            )
        }
    }
}
