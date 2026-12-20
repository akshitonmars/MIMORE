package com.mimore.app.data.auth

import android.app.Activity
import android.content.Context
import android.net.Uri
import androidx.credentials.CredentialManager
import androidx.credentials.CustomCredential
import androidx.credentials.GetCredentialRequest
import androidx.credentials.exceptions.NoCredentialException
import com.google.android.libraries.identity.googleid.GetGoogleIdOption
import com.google.android.libraries.identity.googleid.GoogleIdTokenCredential
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.FirebaseUser
import com.google.firebase.auth.GoogleAuthProvider
import com.google.firebase.auth.UserProfileChangeRequest
import com.mimore.app.data.prefs.SecurePreferences
import com.mimore.app.data.usage.LimitReason
import com.mimore.app.data.usage.UsageDailyBucket
import com.mimore.app.data.usage.UsagePolicy
import com.mimore.app.data.usage.UsageSnapshot
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.tasks.await
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.time.Instant
import java.time.ZoneId
import java.util.Base64
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import javax.inject.Singleton

data class AuthUserProfile(
    val id: String,
    val email: String,
    val displayName: String,
    val username: String,
    val avatarUrl: String,
    val authProvider: String,
    val plan: String,
    val createdAt: String,
)

data class WaitlistResult(
    val joined: Boolean,
    val status: String,
    val joinedAt: String,
    val duplicate: Boolean = false,
    val message: String = "",
)

sealed interface ServerReservationResult {
    data class Allowed(
        val clientRequestId: String,
        val duplicate: Boolean,
        val maxSteps: Int,
        val enforcement: String,
    ) : ServerReservationResult

    data class Blocked(
        val reason: LimitReason,
        val message: String,
        val nextEligibleAtMs: Long?,
        val resetAtMs: Long,
    ) : ServerReservationResult

    data class Unavailable(val reason: String) : ServerReservationResult
}

/**
 * Firebase Authentication client plus the Mimore backend account/usage/waitlist client.
 * Neon remains the Postgres data store; this class makes no requests to Neon Auth.
 */
@Singleton
class NeonAuthClient @Inject constructor(
    @ApplicationContext private val context: Context,
    private val securePreferences: SecurePreferences,
) {
    private val firebaseAuth: FirebaseAuth by lazy { FirebaseAuth.getInstance() }
    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
        explicitNulls = false
    }
    private val client = OkHttpClient.Builder()
        .connectTimeout(12, TimeUnit.SECONDS)
        .readTimeout(20, TimeUnit.SECONDS)
        .writeTimeout(20, TimeUnit.SECONDS)
        .build()
    private val jsonMediaType = "application/json; charset=utf-8".toMediaType()

    init {
        // Remove stale Neon Auth credentials after upgrading to Firebase Authentication.
        val stored = securePreferences.currentConfig()
        if (stored.authUserId.isNotBlank() && !stored.authProvider.startsWith("firebase")) {
            securePreferences.clearAuthSession()
        }
    }

    val isFirebaseAuthConfigured: Boolean
        get() = securePreferences.currentConfig().hasFirebaseAuthConfig

    // Compatibility alias for call sites not yet renamed.
    val isNeonAuthConfigured: Boolean
        get() = isFirebaseAuthConfigured

    val isSignedIn: Boolean
        get() = firebaseAuth.currentUser != null ||
            (securePreferences.currentConfig().isSignedIn &&
                securePreferences.currentConfig().authProvider.startsWith("firebase"))

    suspend fun signUpWithEmail(
        email: String,
        password: String,
        displayName: String = "",
    ): Result<AuthUserProfile?> = withContext(Dispatchers.IO) {
        val cleanEmail = email.trim()
        if (cleanEmail.isBlank() || password.length < 8) {
            return@withContext Result.failure(
                IllegalArgumentException("Enter a valid email and a password of at least 8 characters.")
            )
        }
        try {
            val user = firebaseAuth.createUserWithEmailAndPassword(cleanEmail, password)
                .await().user ?: throw IllegalStateException("Firebase did not return the new account.")
            if (displayName.isNotBlank()) {
                user.updateProfile(
                    UserProfileChangeRequest.Builder().setDisplayName(displayName.trim()).build()
                ).await()
            }
            user.sendEmailVerification().await()
            firebaseAuth.signOut()
            securePreferences.clearAuthSession()
            Result.success(null)
        } catch (error: Exception) {
            firebaseAuth.signOut()
            securePreferences.clearAuthSession()
            Result.failure(IllegalStateException(firebaseError(error, "Account creation failed."), error))
        }
    }

    suspend fun signInWithEmail(email: String, password: String): Result<AuthUserProfile> =
        withContext(Dispatchers.IO) {
            if (email.isBlank() || password.isBlank()) {
                return@withContext Result.failure(IllegalArgumentException("Enter your email and password."))
            }
            try {
                val user = firebaseAuth.signInWithEmailAndPassword(email.trim(), password)
                    .await().user ?: throw IllegalStateException("Firebase did not return a signed-in account.")
                user.reload().await()
                if (!user.isEmailVerified) {
                    firebaseAuth.signOut()
                    securePreferences.clearAuthSession()
                    return@withContext Result.failure(
                        IllegalStateException("Verify your email address using the link we sent, then sign in again.")
                    )
                }
                Result.success(persistFirebaseUser(user, "firebase_email"))
            } catch (error: Exception) {
                firebaseAuth.signOut()
                securePreferences.clearAuthSession()
                Result.failure(IllegalStateException(firebaseError(error, "Sign in failed."), error))
            }
        }

    suspend fun signInWithGoogle(activity: Activity): Result<AuthUserProfile> {
        val webClientId = securePreferences.currentConfig().googleWebClientId.trim()
        if (webClientId.isBlank()) {
            return Result.failure(IllegalStateException("Google sign-in is not configured. Check the Firebase Android configuration."))
        }
        return try {
            val idToken = try {
                requestGoogleIdToken(activity, webClientId, filterByAuthorizedAccounts = true)
            } catch (_: NoCredentialException) {
                requestGoogleIdToken(activity, webClientId, filterByAuthorizedAccounts = false)
            }
            signInWithGoogleIdToken(idToken)
        } catch (error: Exception) {
            Result.failure(IllegalStateException(firebaseError(error, "Google sign-in could not be completed."), error))
        }
    }

    private suspend fun requestGoogleIdToken(
        activity: Activity,
        webClientId: String,
        filterByAuthorizedAccounts: Boolean,
    ): String {
        val option = GetGoogleIdOption.Builder()
            .setFilterByAuthorizedAccounts(filterByAuthorizedAccounts)
            .setServerClientId(webClientId)
            .setAutoSelectEnabled(false)
            .build()
        val request = GetCredentialRequest.Builder().addCredentialOption(option).build()
        val credential = CredentialManager.create(activity).getCredential(activity, request).credential
        if (credential !is CustomCredential ||
            credential.type != GoogleIdTokenCredential.TYPE_GOOGLE_ID_TOKEN_CREDENTIAL
        ) {
            throw IllegalStateException("Google returned an unsupported credential. Try another account.")
        }
        return GoogleIdTokenCredential.createFrom(credential.data).idToken
    }

    suspend fun handleOAuthCallback(callbackUri: Uri): Result<AuthUserProfile> =
        Result.failure(IllegalStateException("This sign-in link is no longer supported. Open Mimore and use Continue with Google."))

    suspend fun signOut() = withContext(Dispatchers.IO) {
        firebaseAuth.signOut()
        securePreferences.clearAuthSession()
    }

    @Suppress("UNUSED_PARAMETER")
    suspend fun signInWithGoogleIdToken(idToken: String, nonce: String? = null): Result<AuthUserProfile> =
        withContext(Dispatchers.IO) {
            if (idToken.isBlank()) {
                return@withContext Result.failure(IllegalArgumentException("Google ID token is missing."))
            }
            try {
                val credential = GoogleAuthProvider.getCredential(idToken.trim(), null)
                val user = firebaseAuth.signInWithCredential(credential).await().user
                    ?: throw IllegalStateException("Firebase did not return a signed-in Google account.")
                Result.success(persistFirebaseUser(user, "firebase_google"))
            } catch (error: Exception) {
                firebaseAuth.signOut()
                securePreferences.clearAuthSession()
                Result.failure(IllegalStateException(firebaseError(error, "Google sign-in failed."), error))
            }
        }

    suspend fun sendPasswordRecovery(email: String): Result<Unit> = withContext(Dispatchers.IO) {
        val cleanEmail = email.trim()
        if (cleanEmail.isBlank()) {
            return@withContext Result.failure(IllegalArgumentException("Enter your email address first."))
        }
        runCatching { firebaseAuth.sendPasswordResetEmail(cleanEmail).await() }
            .fold(
                onSuccess = { Result.success(Unit) },
                onFailure = { Result.failure(IllegalStateException(firebaseError(it, "Password reset failed."), it)) },
            )
    }

    suspend fun ensureFreshAccessToken(): String? = withContext(Dispatchers.IO) {
        val user = firebaseAuth.currentUser ?: return@withContext null
        runCatching {
            val tokenResult = user.getIdToken(false).await()
            val token = tokenResult.token?.takeIf { it.isNotBlank() } ?: return@runCatching null
            securePreferences.saveAuthSession(
                accessToken = token,
                refreshToken = "",
                expiresAtMs = tokenResult.expirationTimestamp,
                userId = user.uid,
                email = user.email.orEmpty(),
                provider = securePreferences.currentConfig().authProvider.ifBlank { "firebase_email" },
                createdAt = user.metadata?.creationTimestamp?.takeIf { it > 0L }
                    ?.let { Instant.ofEpochMilli(it).toString() }.orEmpty(),
                displayName = user.displayName,
                avatarUrl = user.photoUrl?.toString(),
            )
            token
        }.getOrNull()
    }

    private suspend fun persistFirebaseUser(user: FirebaseUser, provider: String): AuthUserProfile {
        val tokenResult = user.getIdToken(false).await()
        val token = tokenResult.token?.takeIf { it.isNotBlank() }
            ?: throw IllegalStateException("Firebase did not issue an ID token.")
        val createdAt = user.metadata?.creationTimestamp?.takeIf { it > 0L }
            ?.let { Instant.ofEpochMilli(it).toString() }.orEmpty()
        val displayName = user.displayName.orEmpty()
        val avatarUrl = user.photoUrl?.toString().orEmpty()
        securePreferences.saveAuthSession(
            accessToken = token,
            refreshToken = "",
            expiresAtMs = tokenResult.expirationTimestamp,
            userId = user.uid,
            email = user.email.orEmpty(),
            provider = provider,
            createdAt = createdAt,
            displayName = displayName,
            avatarUrl = avatarUrl,
        )
        return AuthUserProfile(
            id = user.uid,
            email = user.email.orEmpty(),
            displayName = displayName,
            username = "",
            avatarUrl = avatarUrl,
            authProvider = provider,
            plan = "free",
            createdAt = createdAt,
        )
    }

    private fun firebaseError(error: Throwable, fallback: String): String {
        val raw = error.message.orEmpty()
        return when {
            raw.contains("CONFIGURATION_NOT_FOUND", true) ->
                "Firebase Authentication is not enabled for this project. Enable Email/Password and Google in Firebase Console."
            raw.contains("OPERATION_NOT_ALLOWED", true) ->
                "This sign-in method is disabled in Firebase Authentication settings."
            raw.contains("INVALID_LOGIN_CREDENTIALS", true) || raw.contains("INVALID_PASSWORD", true) ->
                "Incorrect email or password."
            raw.contains("EMAIL_EXISTS", true) || raw.contains("email address is already in use", true) ->
                "An account already exists with this email address. Sign in instead."
            raw.contains("WEAK_PASSWORD", true) ->
                "Choose a stronger password with at least 8 characters."
            raw.contains("network", true) || raw.contains("timeout", true) ->
                "Network connection unavailable. Check your internet connection and try again."
            raw.isNotBlank() -> raw
            else -> fallback
        }
    }

    private fun jwtExpiryMs(token: String): Long = runCatching {
        val part = token.split(".").getOrNull(1) ?: return@runCatching 0L
        val decoded = String(Base64.getUrlDecoder().decode(part), Charsets.UTF_8)
        val payload = json.decodeFromString<JsonObject>(decoded)
        (payload["exp"]?.jsonPrimitive?.contentOrNull?.toLongOrNull() ?: 0L) * 1000L
    }.getOrDefault(0L)

    suspend fun fetchAccountProfile(): Result<AuthUserProfile> = withContext(Dispatchers.IO) {
        val token = ensureFreshAccessToken()
            ?: return@withContext Result.failure(IllegalStateException("Not signed in."))
        val baseUrl = securePreferences.currentConfig().backendBaseUrl.trim().trimEnd('/')
        runCatching {
            val req = Request.Builder()
                .url("$baseUrl/v1/account/me")
                .applyBackendHeaders(token)
                .get()
                .build()
            client.newCall(req).execute().use { resp ->
                val body = resp.body?.string().orEmpty()
                if (!resp.isSuccessful) {
                    throw IllegalStateException(parseAuthError(body, "Profile sync failed (${resp.code})"))
                }
                val parsed = json.decodeFromString<AccountMeResponse>(body)
                val profile = parsed.profile
                val user = AuthUserProfile(
                    id = profile?.id ?: parsed.user?.id.orEmpty(),
                    email = profile?.email ?: parsed.user?.email.orEmpty(),
                    displayName = profile?.displayName.orEmpty(),
                    username = profile?.username.orEmpty(),
                    avatarUrl = profile?.avatarUrl.orEmpty(),
                    authProvider = profile?.authProvider ?: parsed.user?.authProvider.orEmpty(),
                    plan = profile?.plan ?: "free",
                    createdAt = profile?.createdAt ?: parsed.user?.createdAt.orEmpty(),
                )
                securePreferences.updateConfig {
                    it.copy(
                        profileDisplayName = user.displayName.ifBlank { it.profileDisplayName },
                        profileUsername = user.username.ifBlank { it.profileUsername },
                        profileEmail = user.email.ifBlank { it.profileEmail },
                        profilePhotoUri = user.avatarUrl.ifBlank { it.profilePhotoUri },
                        authProvider = user.authProvider.ifBlank { it.authProvider },
                        authCreatedAt = user.createdAt.ifBlank { it.authCreatedAt },
                    )
                }
                user
            }
        }
    }

    suspend fun updateProfile(
        displayName: String? = null,
        username: String? = null,
        avatarUrl: String? = null,
        themePreference: String? = null,
        notificationsEnabled: Boolean? = null,
        onboardingCompleted: Boolean? = null,
    ): Result<Unit> = withContext(Dispatchers.IO) {
        // Always persist locally immediately
        securePreferences.updateConfig { cur ->
            cur.copy(
                profileDisplayName = displayName?.trim() ?: cur.profileDisplayName,
                profileUsername = username?.trim() ?: cur.profileUsername,
                profilePhotoUri = avatarUrl?.trim() ?: cur.profilePhotoUri,
                notificationsEnabled = notificationsEnabled ?: cur.notificationsEnabled,
                appOnboardingCompleted = onboardingCompleted ?: cur.appOnboardingCompleted,
            )
        }
        val token = ensureFreshAccessToken() ?: return@withContext Result.success(Unit)
        val baseUrl = securePreferences.currentConfig().backendBaseUrl.trim().trimEnd('/')
        val payload = buildJsonObject {
            if (displayName != null) put("displayName", displayName.trim())
            if (username != null) put("username", username.trim())
            if (avatarUrl != null && (avatarUrl.startsWith("http://") || avatarUrl.startsWith("https://"))) {
                put("avatarUrl", avatarUrl.trim())
            }
            if (themePreference != null) put("themePreference", themePreference)
            if (notificationsEnabled != null) put("notificationsEnabled", notificationsEnabled)
            if (onboardingCompleted != null) put("onboardingCompleted", onboardingCompleted)
            put("timezone", ZoneId.systemDefault().id)
        }
        runCatching {
            val req = Request.Builder()
                .url("$baseUrl/v1/account/me")
                .applyBackendHeaders(token)
                .patch(payload.toString().toRequestBody(jsonMediaType))
                .build()
            client.newCall(req).execute().use { resp ->
                val body = resp.body?.string().orEmpty()
                if (!resp.isSuccessful) {
                    throw IllegalStateException(parseAuthError(body, "Profile update failed (${resp.code})"))
                }
            }
        }
    }

    suspend fun uploadAvatar(imageUri: Uri): Result<String> = withContext(Dispatchers.IO) {
        // Avatar files remain local until a dedicated object-storage provider is provisioned.
        Result.success(imageUri.toString())
    }

    suspend fun deleteAccount(): Result<Unit> = withContext(Dispatchers.IO) {
        val token = ensureFreshAccessToken()
            ?: return@withContext Result.failure(IllegalStateException("Not signed in."))
        val baseUrl = securePreferences.currentConfig().backendBaseUrl.trim().trimEnd('/')
        runCatching {
            val req = Request.Builder()
                .url("$baseUrl/v1/account/me")
                .applyBackendHeaders(token)
                .delete()
                .build()
            client.newCall(req).execute().use { resp ->
                val body = resp.body?.string().orEmpty()
                if (!resp.isSuccessful) {
                    throw IllegalStateException(parseAuthError(body, "Account deletion failed (${resp.code})"))
                }
                firebaseAuth.signOut()
                securePreferences.clearAuthSession()
            }
        }
    }

    suspend fun fetchProWaitlistStatus(): Result<WaitlistResult> = withContext(Dispatchers.IO) {
        val token = ensureFreshAccessToken()
            ?: return@withContext Result.failure(IllegalStateException("Sign in to check waitlist status."))
        val baseUrl = securePreferences.currentConfig().backendBaseUrl.trim().trimEnd('/')
        runCatching {
            val req = Request.Builder()
                .url("$baseUrl/v1/waitlist/pro")
                .applyBackendHeaders(token)
                .get()
                .build()
            client.newCall(req).execute().use { resp ->
                val body = resp.body?.string().orEmpty()
                if (!resp.isSuccessful) {
                    throw IllegalStateException(parseAuthError(body, "Waitlist unavailable (${resp.code})"))
                }
                val parsed = json.decodeFromString<WaitlistResponse>(body)
                val result = WaitlistResult(
                    joined = parsed.joined,
                    status = parsed.status.orEmpty(),
                    joinedAt = parsed.joinedAt.orEmpty(),
                    duplicate = parsed.duplicate,
                    message = parsed.message.orEmpty(),
                )
                securePreferences.updateConfig {
                    it.copy(
                        proWaitlistJoined = result.joined,
                        proWaitlistStatus = result.status,
                        proWaitlistJoinedAt = result.joinedAt,
                    )
                }
                result
            }
        }
    }

    suspend fun joinProWaitlist(displayName: String): Result<WaitlistResult> = withContext(Dispatchers.IO) {
        val token = ensureFreshAccessToken()
            ?: return@withContext Result.failure(IllegalStateException("Please sign in with your Mimore account to join the Pro waitlist."))
        val baseUrl = securePreferences.currentConfig().backendBaseUrl.trim().trimEnd('/')
        val payload = buildJsonObject {
            if (displayName.isNotBlank()) put("displayName", displayName.trim())
        }
        runCatching {
            val req = Request.Builder()
                .url("$baseUrl/v1/waitlist/pro")
                .applyBackendHeaders(token)
                .post(payload.toString().toRequestBody(jsonMediaType))
                .build()
            client.newCall(req).execute().use { resp ->
                val body = resp.body?.string().orEmpty()
                if (!resp.isSuccessful) {
                    throw IllegalStateException(parseAuthError(body, "Could not join waitlist (${resp.code})"))
                }
                val parsed = json.decodeFromString<WaitlistResponse>(body)
                if (!parsed.joined) {
                    throw IllegalStateException(parsed.error.ifBlank { "Waitlist signup was not confirmed by server." })
                }
                val result = WaitlistResult(
                    joined = true,
                    status = parsed.status.orEmpty().ifBlank { "waitlisted" },
                    joinedAt = parsed.joinedAt.orEmpty(),
                    duplicate = parsed.duplicate,
                    message = parsed.message.orEmpty().ifBlank { "You're on the Mimore Pro Early Access waitlist." },
                )
                securePreferences.updateConfig {
                    it.copy(
                        proWaitlistJoined = true,
                        proWaitlistStatus = result.status,
                        proWaitlistJoinedAt = result.joinedAt,
                    )
                }
                result
            }
        }
    }

    suspend fun fetchServerUsageSnapshot(): Result<UsageSnapshot> = withContext(Dispatchers.IO) {
        val token = ensureFreshAccessToken()
            ?: return@withContext Result.failure(IllegalStateException("Not signed in."))
        val baseUrl = securePreferences.currentConfig().backendBaseUrl.trim().trimEnd('/')
        val tz = Uri.encode(ZoneId.systemDefault().id)
        runCatching {
            val req = Request.Builder()
                .url("$baseUrl/v1/usage?timezone=$tz")
                .applyBackendHeaders(token)
                .get()
                .build()
            client.newCall(req).execute().use { resp ->
                val body = resp.body?.string().orEmpty()
                if (!resp.isSuccessful) {
                    throw IllegalStateException(parseAuthError(body, "Usage sync unavailable (${resp.code})"))
                }
                val parsed = json.decodeFromString<ServerUsageResponse>(body)
                val snap = parsed.snapshot
                    ?: throw IllegalStateException("Server usage sync is awaiting Neon setup.")
                UsageSnapshot(
                    plan = snap.plan,
                    dailyUsed = snap.dailyUsed,
                    dailyLimit = snap.dailyLimit,
                    hourlyUsed = snap.hourlyUsed,
                    hourlyLimit = snap.hourlyLimit,
                    maxStepsPerTask = snap.maxStepsPerTask,
                    dailyResetAtMs = parseIsoMs(snap.dailyResetAt) ?: UsagePolicy.nextLocalMidnightMs(System.currentTimeMillis()),
                    nextEligibleAtMs = parseIsoMs(snap.nextEligibleAt),
                    limitReason = when (snap.limitReason) {
                        "daily_limit" -> LimitReason.DAILY_LIMIT
                        "hourly_limit" -> LimitReason.HOURLY_LIMIT
                        else -> null
                    },
                    monthlyTasks = snap.monthlyTasks,
                    completedTasks = snap.completedTasks,
                    failedTasks = snap.failedTasks,
                    syncedWithServer = true,
                    dailyHistory = parsed.dailyHistory.map {
                        UsageDailyBucket(it.date, it.tasks, it.completed, it.failed, it.steps)
                    },
                )
            }
        }
    }

    suspend fun reserveTaskSlotOnServer(
        clientRequestId: String,
        goal: String,
        maxSteps: Int,
    ): ServerReservationResult = withContext(Dispatchers.IO) {
        val token = ensureFreshAccessToken()
            ?: return@withContext ServerReservationResult.Unavailable("Not signed in")
        val baseUrl = securePreferences.currentConfig().backendBaseUrl.trim().trimEnd('/')
        val payload = buildJsonObject {
            put("clientRequestId", clientRequestId)
            put("goal", goal.take(120))
            put("maxSteps", maxSteps.coerceIn(1, UsagePolicy.FREE_LIMITS.maxStepsPerTask))
            put("timezone", ZoneId.systemDefault().id)
        }
        runCatching {
            val req = Request.Builder()
                .url("$baseUrl/v1/usage/reserve")
                .applyBackendHeaders(token)
                .post(payload.toString().toRequestBody(jsonMediaType))
                .build()
            client.newCall(req).execute().use { resp ->
                val body = resp.body?.string().orEmpty()
                when (resp.code) {
                    in 200..299 -> {
                        val parsed = json.decodeFromString<ServerReserveResponse>(body)
                        if (parsed.allowed) {
                            ServerReservationResult.Allowed(
                                clientRequestId = clientRequestId,
                                duplicate = parsed.duplicate,
                                maxSteps = parsed.maxSteps.coerceIn(1, 20),
                                enforcement = parsed.enforcement.ifBlank { "server" },
                            )
                        } else {
                            ServerReservationResult.Blocked(
                                reason = if (parsed.reason == "daily_limit") LimitReason.DAILY_LIMIT else LimitReason.HOURLY_LIMIT,
                                message = parsed.message.ifBlank { "Task limit reached." },
                                nextEligibleAtMs = parseIsoMs(parsed.nextEligibleAt),
                                resetAtMs = parseIsoMs(parsed.resetAt) ?: UsagePolicy.nextLocalMidnightMs(System.currentTimeMillis()),
                            )
                        }
                    }
                    429 -> {
                        val parsed = json.decodeFromString<ServerReserveResponse>(body)
                        ServerReservationResult.Blocked(
                            reason = if (parsed.reason == "daily_limit") LimitReason.DAILY_LIMIT else LimitReason.HOURLY_LIMIT,
                            message = parsed.message.ifBlank { "You've reached your current Free plan limit." },
                            nextEligibleAtMs = parseIsoMs(parsed.nextEligibleAt),
                            resetAtMs = parseIsoMs(parsed.resetAt) ?: UsagePolicy.nextLocalMidnightMs(System.currentTimeMillis()),
                        )
                    }
                    else -> ServerReservationResult.Unavailable(parseAuthError(body, "HTTP ${resp.code}"))
                }
            }
        }.getOrElse { ServerReservationResult.Unavailable(it.message ?: "Network error") }
    }

    suspend fun reportTaskCompletionToServer(
        clientRequestId: String,
        status: String,
        stepsUsed: Int,
    ) = withContext(Dispatchers.IO) {
        val token = ensureFreshAccessToken() ?: return@withContext
        val baseUrl = securePreferences.currentConfig().backendBaseUrl.trim().trimEnd('/')
        val payload = buildJsonObject {
            put("clientRequestId", clientRequestId)
            put("status", status)
            put("stepsUsed", stepsUsed.coerceIn(0, 30))
        }
        runCatching {
            val req = Request.Builder()
                .url("$baseUrl/v1/usage/complete")
                .applyBackendHeaders(token)
                .post(payload.toString().toRequestBody(jsonMediaType))
                .build()
            client.newCall(req).execute().close()
        }
    }

    private fun Request.Builder.applyBackendHeaders(accessToken: String): Request.Builder {
        addHeader("Authorization", "Bearer $accessToken")
        val clientToken = securePreferences.currentConfig().clientAccessToken.trim()
        if (clientToken.isNotEmpty()) {
            addHeader("X-Mimore-Client-Token", clientToken)
            addHeader("X-Mimore-Client-Key", clientToken)
        }
        return this
    }

    private fun parseAuthError(body: String, fallback: String): String {
        return runCatching {
            val obj = json.decodeFromString<JsonObject>(body)
            obj["msg"]?.jsonPrimitive?.contentOrNull
                ?: obj["error_description"]?.jsonPrimitive?.contentOrNull
                ?: obj["error"]?.jsonPrimitive?.contentOrNull
                ?: obj["message"]?.jsonPrimitive?.contentOrNull
                ?: fallback
        }.getOrDefault(fallback)
    }

    private fun parseIsoMs(raw: String?): Long? {
        if (raw.isNullOrBlank()) return null
        return runCatching { Instant.parse(raw).toEpochMilli() }.getOrNull()
    }

    @Serializable
    private data class AccountMeResponse(
        val ok: Boolean = false,
        val user: AccountUserDto? = null,
        val profile: AccountProfileDto? = null,
    )

    @Serializable
    private data class AccountUserDto(
        val id: String = "",
        val email: String = "",
        val createdAt: String? = null,
        val authProvider: String? = null,
    )

    @Serializable
    private data class AccountProfileDto(
        val id: String = "",
        val email: String? = null,
        @SerialName("display_name") val displayName: String? = null,
        val username: String? = null,
        @SerialName("avatar_url") val avatarUrl: String? = null,
        @SerialName("auth_provider") val authProvider: String? = null,
        val plan: String? = "free",
        @SerialName("created_at") val createdAt: String? = null,
    )

    @Serializable
    private data class WaitlistResponse(
        val ok: Boolean = false,
        val joined: Boolean = false,
        val duplicate: Boolean = false,
        val status: String? = null,
        val joinedAt: String? = null,
        val message: String? = null,
        val error: String = "",
    )

    @Serializable
    private data class ServerUsageResponse(
        val ok: Boolean = false,
        val snapshot: ServerUsageSnapshotDto? = null,
        val dailyHistory: List<ServerDailyBucketDto> = emptyList(),
    )

    @Serializable
    private data class ServerUsageSnapshotDto(
        val plan: String = "free",
        val dailyUsed: Int = 0,
        val dailyLimit: Int = 5,
        val hourlyUsed: Int = 0,
        val hourlyLimit: Int = 1,
        val maxStepsPerTask: Int = 20,
        val dailyResetAt: String? = null,
        val nextEligibleAt: String? = null,
        val limitReason: String? = null,
        val monthlyTasks: Int = 0,
        val completedTasks: Int = 0,
        val failedTasks: Int = 0,
    )

    @Serializable
    private data class ServerDailyBucketDto(
        val date: String,
        val tasks: Int = 0,
        val completed: Int = 0,
        val failed: Int = 0,
        val steps: Int = 0,
    )

    @Serializable
    private data class ServerReserveResponse(
        val ok: Boolean = false,
        val allowed: Boolean = false,
        val duplicate: Boolean = false,
        val reason: String? = null,
        val message: String = "",
        val enforcement: String = "",
        @SerialName("max_steps") val maxSteps: Int = 20,
        @SerialName("next_eligible_at") val nextEligibleAt: String? = null,
        @SerialName("reset_at") val resetAt: String? = null,
    )

    companion object {
        const val OAUTH_REDIRECT_URI = "mimore://auth/callback"
    }
}
