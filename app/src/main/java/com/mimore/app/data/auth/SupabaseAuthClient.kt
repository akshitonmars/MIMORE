package com.mimore.app.data.auth

import android.content.Context
import android.content.Intent
import android.net.Uri
import com.mimore.app.data.prefs.SecurePreferences
import com.mimore.app.data.usage.UsageDailyBucket
import com.mimore.app.data.usage.UsagePolicy
import com.mimore.app.data.usage.UsageSnapshot
import com.mimore.app.data.usage.LimitReason
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.security.MessageDigest
import java.security.SecureRandom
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
 * Lightweight, zero-bloat Supabase Auth + Google OAuth PKCE + Mimore Backend account/usage/waitlist client.
 * Uses only existing OkHttp + kotlinx.serialization dependencies and never fabricates server success.
 */
@Singleton
class SupabaseAuthClient @Inject constructor(
    @ApplicationContext private val context: Context,
    private val securePreferences: SecurePreferences,
) {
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

    val isSupabaseConfigured: Boolean
        get() = securePreferences.currentConfig().hasSupabaseConfig

    val isSignedIn: Boolean
        get() = securePreferences.currentConfig().isSignedIn && securePreferences.getAuthAccessToken().isNotBlank()

    suspend fun signUpWithEmail(
        email: String,
        password: String,
        displayName: String = "",
    ): Result<AuthUserProfile?> = withContext(Dispatchers.IO) {
        val cfg = securePreferences.currentConfig()
        if (!cfg.hasSupabaseConfig) {
            return@withContext Result.failure(
                IllegalStateException("Supabase is not configured in this build yet. Add supabase.url and supabase.anon.key in local.properties or Settings."),
            )
        }
        val cleanEmail = email.trim()
        if (cleanEmail.isEmpty() || password.length < 6) {
            return@withContext Result.failure(IllegalArgumentException("Enter a valid email and a password of at least 6 characters."))
        }
        val payload = buildJsonObject {
            put("email", cleanEmail)
            put("password", password)
            if (displayName.isNotBlank()) {
                put("data", buildJsonObject { put("full_name", displayName.trim()) })
            }
        }
        runCatching {
            val req = Request.Builder()
                .url("${cfg.supabaseUrl}/auth/v1/signup")
                .addHeader("apikey", cfg.supabaseAnonKey)
                .addHeader("Content-Type", "application/json")
                .post(payload.toString().toRequestBody(jsonMediaType))
                .build()
            client.newCall(req).execute().use { resp ->
                val body = resp.body?.string().orEmpty()
                if (!resp.isSuccessful) {
                    throw IllegalStateException(parseAuthError(body, "Sign up failed (${resp.code})"))
                }
                val parsed = json.decodeFromString<SupabaseTokenResponse>(body)
                if (!parsed.accessToken.isNullOrBlank() && parsed.user != null) {
                    persistSession(parsed, fallbackProvider = "email")
                } else {
                    // Email confirmation required before session token is minted
                    null
                }
            }
        }
    }

    suspend fun signInWithEmail(
        email: String,
        password: String,
    ): Result<AuthUserProfile> = withContext(Dispatchers.IO) {
        val cfg = securePreferences.currentConfig()
        if (!cfg.hasSupabaseConfig) {
            return@withContext Result.failure(
                IllegalStateException("Supabase is not configured in this build yet. Add supabase.url and supabase.anon.key in local.properties or Settings."),
            )
        }
        val payload = buildJsonObject {
            put("email", email.trim())
            put("password", password)
        }
        runCatching {
            val req = Request.Builder()
                .url("${cfg.supabaseUrl}/auth/v1/token?grant_type=password")
                .addHeader("apikey", cfg.supabaseAnonKey)
                .addHeader("Content-Type", "application/json")
                .post(payload.toString().toRequestBody(jsonMediaType))
                .build()
            client.newCall(req).execute().use { resp ->
                val body = resp.body?.string().orEmpty()
                if (!resp.isSuccessful) {
                    throw IllegalStateException(parseAuthError(body, "Sign in failed (${resp.code})"))
                }
                val parsed = json.decodeFromString<SupabaseTokenResponse>(body)
                persistSession(parsed, fallbackProvider = "email")
            }
        }
    }

    /**
     * Exchanges a Google ID token directly with Supabase GoTrue (for native Credential Manager / Google One Tap).
     */
    suspend fun signInWithGoogleIdToken(idToken: String): Result<AuthUserProfile> = withContext(Dispatchers.IO) {
        val cfg = securePreferences.currentConfig()
        if (!cfg.hasSupabaseConfig) {
            return@withContext Result.failure(IllegalStateException("Supabase is not configured in this build yet."))
        }
        val payload = buildJsonObject {
            put("provider", "google")
            put("id_token", idToken.trim())
        }
        runCatching {
            val req = Request.Builder()
                .url("${cfg.supabaseUrl}/auth/v1/token?grant_type=id_token")
                .addHeader("apikey", cfg.supabaseAnonKey)
                .addHeader("Content-Type", "application/json")
                .post(payload.toString().toRequestBody(jsonMediaType))
                .build()
            client.newCall(req).execute().use { resp ->
                val body = resp.body?.string().orEmpty()
                if (!resp.isSuccessful) {
                    throw IllegalStateException(parseAuthError(body, "Google sign-in failed (${resp.code})"))
                }
                val parsed = json.decodeFromString<SupabaseTokenResponse>(body)
                persistSession(parsed, fallbackProvider = "google")
            }
        }
    }

    /**
     * Builds a real PKCE Google OAuth authorization Intent that redirects back to `mimore://auth/callback`.
     */
    fun buildGoogleOAuthIntent(): Result<Intent> {
        val cfg = securePreferences.currentConfig()
        if (!cfg.hasSupabaseConfig) {
            return Result.failure(
                IllegalStateException("Supabase is not configured in this build yet. Add supabase.url and supabase.anon.key first."),
            )
        }
        val verifierBytes = ByteArray(32).also { SecureRandom().nextBytes(it) }
        val codeVerifier = Base64.getUrlEncoder().withoutPadding().encodeToString(verifierBytes)
        val challengeDigest = MessageDigest.getInstance("SHA-256").digest(codeVerifier.toByteArray(Charsets.US_ASCII))
        val codeChallenge = Base64.getUrlEncoder().withoutPadding().encodeToString(challengeDigest)
        securePreferences.savePkceCodeVerifier(codeVerifier)

        val uri = Uri.parse("${cfg.supabaseUrl}/auth/v1/authorize").buildUpon()
            .appendQueryParameter("provider", "google")
            .appendQueryParameter("redirect_to", OAUTH_REDIRECT_URI)
            .appendQueryParameter("code_challenge", codeChallenge)
            .appendQueryParameter("code_challenge_method", "S256")
            .build()

        return Result.success(
            Intent(Intent.ACTION_VIEW, uri).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
        )
    }

    /**
     * Completes a PKCE callback arriving on `mimore://auth/callback?code=...`.
     */
    suspend fun handleOAuthCallback(callbackUri: Uri): Result<AuthUserProfile> = withContext(Dispatchers.IO) {
        val cfg = securePreferences.currentConfig()
        if (!cfg.hasSupabaseConfig) {
            return@withContext Result.failure(IllegalStateException("Supabase is not configured."))
        }
        val errorDesc = callbackUri.getQueryParameter("error_description") ?: callbackUri.getQueryParameter("error")
        if (!errorDesc.isNullOrBlank()) {
            return@withContext Result.failure(IllegalStateException(errorDesc))
        }
        val authCode = callbackUri.getQueryParameter("code").orEmpty()
        if (authCode.isBlank()) {
            return@withContext Result.failure(IllegalArgumentException("Missing authorization code in Google sign-in callback."))
        }
        val codeVerifier = securePreferences.getPkceCodeVerifier()
        if (codeVerifier.isBlank()) {
            return@withContext Result.failure(IllegalStateException("Sign-in session expired. Please try Google sign-in again."))
        }
        val payload = buildJsonObject {
            put("auth_code", authCode)
            put("code_verifier", codeVerifier)
        }
        runCatching {
            val req = Request.Builder()
                .url("${cfg.supabaseUrl}/auth/v1/token?grant_type=pkce")
                .addHeader("apikey", cfg.supabaseAnonKey)
                .addHeader("Content-Type", "application/json")
                .post(payload.toString().toRequestBody(jsonMediaType))
                .build()
            client.newCall(req).execute().use { resp ->
                val body = resp.body?.string().orEmpty()
                if (!resp.isSuccessful) {
                    throw IllegalStateException(parseAuthError(body, "Google sign-in exchange failed (${resp.code})"))
                }
                val parsed = json.decodeFromString<SupabaseTokenResponse>(body)
                persistSession(parsed, fallbackProvider = "google")
            }
        }
    }

    suspend fun sendPasswordRecovery(email: String): Result<Unit> = withContext(Dispatchers.IO) {
        val cfg = securePreferences.currentConfig()
        if (!cfg.hasSupabaseConfig) {
            return@withContext Result.failure(IllegalStateException("Supabase is not configured in this build yet."))
        }
        val cleanEmail = email.trim()
        if (cleanEmail.isBlank()) {
            return@withContext Result.failure(IllegalArgumentException("Enter your email address first."))
        }
        val payload = buildJsonObject { put("email", cleanEmail) }
        runCatching {
            val req = Request.Builder()
                .url("${cfg.supabaseUrl}/auth/v1/recover")
                .addHeader("apikey", cfg.supabaseAnonKey)
                .addHeader("Content-Type", "application/json")
                .post(payload.toString().toRequestBody(jsonMediaType))
                .build()
            client.newCall(req).execute().use { resp ->
                val body = resp.body?.string().orEmpty()
                if (!resp.isSuccessful) {
                    throw IllegalStateException(parseAuthError(body, "Password reset failed (${resp.code})"))
                }
            }
        }
    }

    suspend fun ensureFreshAccessToken(): String? = withContext(Dispatchers.IO) {
        val cfg = securePreferences.currentConfig()
        val access = securePreferences.getAuthAccessToken()
        if (!cfg.hasSupabaseConfig || access.isBlank()) return@withContext null
        val expiresAt = securePreferences.getAuthExpiresAtMs()
        if (expiresAt > System.currentTimeMillis() + 60_000L) return@withContext access

        val refresh = securePreferences.getAuthRefreshToken()
        if (refresh.isBlank()) return@withContext access
        val payload = buildJsonObject { put("refresh_token", refresh) }
        runCatching {
            val req = Request.Builder()
                .url("${cfg.supabaseUrl}/auth/v1/token?grant_type=refresh_token")
                .addHeader("apikey", cfg.supabaseAnonKey)
                .addHeader("Content-Type", "application/json")
                .post(payload.toString().toRequestBody(jsonMediaType))
                .build()
            client.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return@use null
                val body = resp.body?.string().orEmpty()
                val parsed = json.decodeFromString<SupabaseTokenResponse>(body)
                persistSession(parsed, fallbackProvider = cfg.authProvider.ifBlank { "email" })
                parsed.accessToken
            }
        }.getOrNull() ?: access
    }

    suspend fun signOut(): Result<Unit> = withContext(Dispatchers.IO) {
        val cfg = securePreferences.currentConfig()
        val access = securePreferences.getAuthAccessToken()
        if (cfg.hasSupabaseConfig && access.isNotBlank()) {
            runCatching {
                val req = Request.Builder()
                    .url("${cfg.supabaseUrl}/auth/v1/logout")
                    .addHeader("apikey", cfg.supabaseAnonKey)
                    .addHeader("Authorization", "Bearer $access")
                    .post("{}".toRequestBody(jsonMediaType))
                    .build()
                client.newCall(req).execute().close()
            }
        }
        securePreferences.clearAuthSession()
        Result.success(Unit)
    }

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
        val cfg = securePreferences.currentConfig()
        val token = ensureFreshAccessToken()
            ?: return@withContext Result.success(imageUri.toString())
        if (!cfg.hasSupabaseConfig || cfg.authUserId.isBlank()) {
            return@withContext Result.success(imageUri.toString())
        }
        runCatching {
            val bytes = context.contentResolver.openInputStream(imageUri)?.use { it.readBytes() }
                ?: throw IllegalStateException("Could not read selected image.")
            val mime = context.contentResolver.getType(imageUri) ?: "image/jpeg"
            val ext = if (mime.contains("png")) "png" else "jpg"
            val objectPath = "${cfg.authUserId}/avatar.$ext"
            val uploadReq = Request.Builder()
                .url("${cfg.supabaseUrl}/storage/v1/object/avatars/$objectPath")
                .addHeader("apikey", cfg.supabaseAnonKey)
                .addHeader("Authorization", "Bearer $token")
                .addHeader("x-upsert", "true")
                .post(bytes.toRequestBody(mime.toMediaType()))
                .build()
            client.newCall(uploadReq).execute().use { resp ->
                if (!resp.isSuccessful) {
                    // Preserve local URI honestly rather than failing the user's photo selection.
                    return@runCatching imageUri.toString()
                }
                "${cfg.supabaseUrl}/storage/v1/object/public/avatars/$objectPath"
            }
        }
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
                    ?: throw IllegalStateException("Server usage sync is awaiting Supabase setup.")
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

    private fun persistSession(response: SupabaseTokenResponse, fallbackProvider: String): AuthUserProfile {
        val token = response.accessToken ?: throw IllegalStateException("Missing access token in response.")
        val user = response.user ?: throw IllegalStateException("Missing user info in response.")
        val expiresAtMs = System.currentTimeMillis() + (response.expiresIn.coerceAtLeast(300L) * 1000L)
        val fullName = user.userMetadata?.get("full_name")?.jsonPrimitive?.contentOrNull
            ?: user.userMetadata?.get("name")?.jsonPrimitive?.contentOrNull
            ?: ""
        val avatar = user.userMetadata?.get("avatar_url")?.jsonPrimitive?.contentOrNull
            ?: user.userMetadata?.get("picture")?.jsonPrimitive?.contentOrNull
            ?: ""
        val provider = user.appMetadata?.get("provider")?.jsonPrimitive?.contentOrNull ?: fallbackProvider

        securePreferences.saveAuthSession(
            accessToken = token,
            refreshToken = response.refreshToken.orEmpty(),
            expiresAtMs = expiresAtMs,
            userId = user.id,
            email = user.email.orEmpty(),
            provider = provider,
            createdAt = user.createdAt.orEmpty(),
            displayName = fullName,
            avatarUrl = avatar,
        )

        return AuthUserProfile(
            id = user.id,
            email = user.email.orEmpty(),
            displayName = fullName,
            username = "",
            avatarUrl = avatar,
            authProvider = provider,
            plan = "free",
            createdAt = user.createdAt.orEmpty(),
        )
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
    private data class SupabaseTokenResponse(
        @SerialName("access_token") val accessToken: String? = null,
        @SerialName("refresh_token") val refreshToken: String? = null,
        @SerialName("expires_in") val expiresIn: Long = 3600L,
        val user: SupabaseUserDto? = null,
    )

    @Serializable
    private data class SupabaseUserDto(
        val id: String = "",
        val email: String? = null,
        @SerialName("created_at") val createdAt: String? = null,
        @SerialName("user_metadata") val userMetadata: JsonObject? = null,
        @SerialName("app_metadata") val appMetadata: JsonObject? = null,
    )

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
