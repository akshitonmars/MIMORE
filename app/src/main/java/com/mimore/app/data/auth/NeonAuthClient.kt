package com.mimore.app.data.auth

import android.app.Activity
import android.content.Context
import android.net.Uri
import com.mimore.app.data.prefs.SecurePreferences
import com.mimore.app.data.usage.UsageDailyBucket
import com.mimore.app.data.usage.UsagePolicy
import com.mimore.app.data.usage.UsageSnapshot
import com.mimore.app.data.usage.LimitReason
import androidx.credentials.CredentialManager
import androidx.credentials.CustomCredential
import androidx.credentials.GetCredentialRequest
import androidx.credentials.exceptions.NoCredentialException
import com.google.android.libraries.identity.googleid.GetGoogleIdOption
import com.google.android.libraries.identity.googleid.GoogleIdTokenCredential
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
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
 * Neon Auth session client + Mimore Backend account/usage/waitlist client.
 * Uses only existing OkHttp + kotlinx.serialization dependencies and never fabricates server success.
 */
@Singleton
class NeonAuthClient @Inject constructor(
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

    val isNeonAuthConfigured: Boolean
        get() = securePreferences.currentConfig().hasNeonAuthConfig

    val isSignedIn: Boolean
        get() = securePreferences.currentConfig().isSignedIn && securePreferences.getAuthAccessToken().isNotBlank()

    suspend fun signUpWithEmail(
        email: String,
        password: String,
        displayName: String = "",
    ): Result<AuthUserProfile?> = withContext(Dispatchers.IO) {
        val cfg = securePreferences.currentConfig()
        if (!cfg.hasNeonAuthConfig) {
            return@withContext Result.failure(IllegalStateException("Neon Auth URL is not configured. Set neon.auth.url in local.properties or Settings."))
        }
        val cleanEmail = email.trim()
        if (cleanEmail.isEmpty() || password.length < 8) {
            return@withContext Result.failure(IllegalArgumentException("Enter a valid email and a password of at least 8 characters."))
        }
        val payload = buildJsonObject {
            put("email", cleanEmail)
            put("password", password)
            if (displayName.isNotBlank()) put("name", displayName.trim())
        }
        runCatching {
            val req = Request.Builder()
                .url("${cfg.neonAuthUrl}/sign-up/email")
                .addHeader("Origin", authOrigin(cfg.neonAuthUrl))
                .addHeader("Content-Type", "application/json")
                .post(payload.toString().toRequestBody(jsonMediaType))
                .build()
            client.newCall(req).execute().use { resp ->
                val body = resp.body?.string().orEmpty()
                if (!resp.isSuccessful) throw IllegalStateException(parseAuthError(body, "Sign up failed (${resp.code})"))
                persistNeonSession(body, resp.headers("Set-Cookie"), "email")
            }
        }
    }

    suspend fun signInWithEmail(
        email: String,
        password: String,
    ): Result<AuthUserProfile> = withContext(Dispatchers.IO) {
        val cfg = securePreferences.currentConfig()
        if (!cfg.hasNeonAuthConfig) {
            return@withContext Result.failure(IllegalStateException("Neon Auth URL is not configured. Set neon.auth.url in local.properties or Settings."))
        }
        val payload = buildJsonObject {
            put("email", email.trim())
            put("password", password)
        }
        runCatching {
            val req = Request.Builder()
                .url("${cfg.neonAuthUrl}/sign-in/email")
                .addHeader("Origin", authOrigin(cfg.neonAuthUrl))
                .addHeader("Content-Type", "application/json")
                .post(payload.toString().toRequestBody(jsonMediaType))
                .build()
            client.newCall(req).execute().use { resp ->
                val body = resp.body?.string().orEmpty()
                if (!resp.isSuccessful) throw IllegalStateException(parseAuthError(body, "Sign in failed (${resp.code})"))
                persistNeonSession(body, resp.headers("Set-Cookie"), "email")
                    ?: throw IllegalStateException("Neon Auth did not return an access token.")
            }
        }
    }

    /**
     * Starts Google's native Credential Manager flow and exchanges the returned ID token with Neon Auth.
     * The Web OAuth client ID is the token audience; Android OAuth validates package + signing SHA-1.
     */
    suspend fun signInWithGoogle(activity: Activity): Result<AuthUserProfile> {
        val cfg = securePreferences.currentConfig()
        if (!cfg.hasNeonAuthConfig) {
            return Result.failure(IllegalStateException("Neon Auth is not configured in this build."))
        }
        val webClientId = cfg.googleWebClientId.trim()
        if (webClientId.isBlank()) {
            return Result.failure(IllegalStateException("Google sign-in is not configured in this build. Update the Google Web Client ID."))
        }

        return try {
            val nonceBytes = ByteArray(32).also { SecureRandom().nextBytes(it) }
            val nonce = Base64.getUrlEncoder().withoutPadding().encodeToString(nonceBytes)
            val idToken = try {
                requestGoogleIdToken(activity, webClientId, filterByAuthorizedAccounts = true, nonce = nonce)
            } catch (_: NoCredentialException) {
                requestGoogleIdToken(activity, webClientId, filterByAuthorizedAccounts = false, nonce = nonce)
            }
            signInWithGoogleIdToken(idToken, nonce)
        } catch (error: Exception) {
            Result.failure(error)
        }
    }

    private suspend fun requestGoogleIdToken(
        activity: Activity,
        webClientId: String,
        filterByAuthorizedAccounts: Boolean,
        nonce: String,
    ): String {
        val option = GetGoogleIdOption.Builder()
            .setFilterByAuthorizedAccounts(filterByAuthorizedAccounts)
            .setServerClientId(webClientId)
            .setNonce(nonce)
            .setAutoSelectEnabled(false)
            .build()
        val request = GetCredentialRequest.Builder()
            .addCredentialOption(option)
            .build()
        val credential = CredentialManager.create(activity).getCredential(activity, request).credential
        if (credential !is CustomCredential ||
            credential.type != GoogleIdTokenCredential.TYPE_GOOGLE_ID_TOKEN_CREDENTIAL
        ) {
            throw IllegalStateException("Google returned an unsupported credential. Try another account.")
        }
        return GoogleIdTokenCredential.createFrom(credential.data).idToken
    }

    /**
     * Compatibility handler for old browser OAuth deep links. Current Google sign-in is native
     * Credential Manager ID-token sign-in and does not use a browser callback.
     */
    suspend fun handleOAuthCallback(callbackUri: Uri): Result<AuthUserProfile> =
        Result.failure(IllegalStateException("This sign-in link is no longer supported. Open Mimore and use Continue with Google."))

    suspend fun signInWithGoogleIdToken(idToken: String, nonce: String? = null): Result<AuthUserProfile> =
        withContext(Dispatchers.IO) {
            val cfg = securePreferences.currentConfig()
            if (!cfg.hasNeonAuthConfig) return@withContext Result.failure(IllegalStateException("Neon Auth URL is not configured."))
            if (idToken.isBlank()) return@withContext Result.failure(IllegalArgumentException("Google ID token is missing."))
            val nativeOrigin = authOrigin(cfg.neonAuthUrl)
            val payload = buildJsonObject {
                put("provider", "google")
                // Keep the callback absolute for Managed Auth's native request path.
                put("callbackURL", nativeOrigin)
                put("idToken", buildJsonObject {
                    put("token", idToken.trim())
                    if (!nonce.isNullOrBlank()) put("nonce", nonce)
                })
            }
            runCatching {
                val req = Request.Builder()
                    .url("${cfg.neonAuthUrl}/sign-in/social")
                    // Native ID-token sign-in must bypass the browser OAuth proxy.
                    // Without this, Managed Auth may issue only verifier/challenge cookies,
                    // which cannot establish a native session.
                    .addHeader("x-skip-oauth-proxy", "true")
                    // Match Better Auth's native-client request convention using the trusted HTTPS origin.
                    .addHeader("expo-origin", nativeOrigin)
                    .addHeader("Origin", nativeOrigin)
                    .addHeader("Content-Type", "application/json")
                    .post(payload.toString().toRequestBody(jsonMediaType))
                    .build()
                client.newCall(req).execute().use { resp ->
                    val body = resp.body?.string().orEmpty()
                    if (!resp.isSuccessful) throw IllegalStateException(parseAuthError(body, "Google sign-in failed (${resp.code})"))
                    val cookies = resp.headers("Set-Cookie")
                    val jwtHeader = resp.header("set-auth-jwt").orEmpty()
                    val direct = runCatching {
                        persistNeonSession(body, cookies, "google", jwtHeader)
                    }
                    if (direct.isSuccess && direct.getOrNull() != null) {
                        direct.getOrThrow()!!
                    } else {
                        // Neon Auth may establish the cookie/JWT session while returning a reduced
                        // social-sign-in payload. Resolve the authoritative user from get-session.
                        // Only a real Better Auth session cookie can authenticate /get-session.
                        // Verifier/challenge cookies are OAuth-flow state, not user sessions.
                        val cookie = cookies.map { it.substringBefore(";").trim() }
                            .filter { entry ->
                                val name = entry.substringBefore("=").trim()
                                entry.contains("=") && name.endsWith("session_token")
                            }
                            .joinToString("; ")
                        // Set-Auth-Jwt is an output header from Neon Auth, not a
                        // credential accepted by /get-session. That endpoint must
                        // be called with the session cookie returned by sign-in.
                        if (cookie.isBlank()) {
                            throw IllegalStateException(
                                "Google sign-in did not return a readable user or session cookie. " +
                                    "Neon Auth returned keys: ${runCatching { json.decodeFromString<JsonObject>(body).keys.joinToString() }.getOrDefault("unknown")}."
                            )
                        }
                        val sessionRequest = Request.Builder()
                            .url("${cfg.neonAuthUrl}/get-session")
                            .addHeader("Origin", authOrigin(cfg.neonAuthUrl))
                            .addHeader("Cookie", cookie)
                            .get()
                            .build()
                        client.newCall(sessionRequest).execute().use { sessionResponse ->
                            val sessionBody = sessionResponse.body?.string().orEmpty()
                            if (!sessionResponse.isSuccessful) {
                                throw IllegalStateException(parseAuthError(sessionBody, "Google session lookup failed (${sessionResponse.code})."))
                            }
                            if (sessionBody.trim() == "null" || sessionBody.isBlank()) {
                                val cookieNames = cookie.split(";")
                                    .map { it.substringBefore("=").trim() }
                                    .filter { it.isNotBlank() }
                                    .distinct()
                                    .joinToString()
                                throw IllegalStateException(
                                    "Neon Auth /get-session returned ${if (sessionBody.isBlank()) "an empty body" else "JSON null"} " +
                                        "(HTTP ${sessionResponse.code}). Session cookie names sent: ${cookieNames.ifBlank { "none" }}. " +
                                        "The sign-in response did not establish a session that Neon Auth can read."
                                )
                            }
                            persistNeonSession(
                                sessionBody,
                                sessionResponse.headers("Set-Cookie").ifEmpty { cookies },
                                "google",
                                sessionResponse.header("set-auth-jwt") ?: jwtHeader,
                            ) ?: throw IllegalStateException(
                                "Google sign-in completed, but Neon Auth could not return the signed-in user. Check the Neon Auth session response."
                            )
                        }
                    }
                }
            }
        }

    suspend fun sendPasswordRecovery(email: String): Result<Unit> = withContext(Dispatchers.IO) {
        val cfg = securePreferences.currentConfig()
        if (!cfg.hasNeonAuthConfig) return@withContext Result.failure(IllegalStateException("Neon Auth URL is not configured."))
        val cleanEmail = email.trim()
        if (cleanEmail.isBlank()) return@withContext Result.failure(IllegalArgumentException("Enter your email address first."))
        val payload = buildJsonObject { put("email", cleanEmail) }
        runCatching {
            val req = Request.Builder()
                .url("${cfg.neonAuthUrl}/request-password-reset")
                .addHeader("Origin", authOrigin(cfg.neonAuthUrl))
                .addHeader("Content-Type", "application/json")
                .post(payload.toString().toRequestBody(jsonMediaType))
                .build()
            client.newCall(req).execute().use { resp ->
                val body = resp.body?.string().orEmpty()
                if (!resp.isSuccessful) throw IllegalStateException(parseAuthError(body, "Password reset failed (${resp.code})"))
            }
        }
    }

    suspend fun ensureFreshAccessToken(): String? = withContext(Dispatchers.IO) {
        val cfg = securePreferences.currentConfig()
        val access = securePreferences.getAuthAccessToken()
        if (!cfg.hasNeonAuthConfig || access.isBlank()) return@withContext null
        if (jwtExpiryMs(access) > System.currentTimeMillis() + 60_000L) return@withContext access
        val cookie = securePreferences.getAuthRefreshToken()
        if (cookie.isBlank()) return@withContext null
        runCatching {
            val req = Request.Builder()
                .url("${cfg.neonAuthUrl}/get-session")
                .addHeader("Origin", authOrigin(cfg.neonAuthUrl))
                .addHeader("Cookie", cookie)
                .get()
                .build()
            client.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return@use null
                val body = resp.body?.string().orEmpty()
                val token = resp.header("set-auth-jwt") ?: extractAccessToken(body) ?: return@use null
                securePreferences.saveAuthSession(
                    accessToken = token,
                    refreshToken = cookie,
                    expiresAtMs = jwtExpiryMs(token),
                    userId = cfg.authUserId,
                    email = cfg.profileEmail,
                    provider = cfg.authProvider.ifBlank { "email" },
                    createdAt = cfg.authCreatedAt,
                    displayName = cfg.profileDisplayName,
                    avatarUrl = cfg.profilePhotoUri,
                )
                token
            }
        }.getOrNull()
    }

    suspend fun signOut(): Result<Unit> = withContext(Dispatchers.IO) {
        val cfg = securePreferences.currentConfig()
        val cookie = securePreferences.getAuthRefreshToken()
        if (cfg.hasNeonAuthConfig && cookie.isNotBlank()) {
            runCatching {
                val req = Request.Builder()
                    .url("${cfg.neonAuthUrl}/sign-out")
                    .addHeader("Origin", authOrigin(cfg.neonAuthUrl))
                    .addHeader("Cookie", cookie)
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

    /**
     * Finds a named object anywhere in a Better Auth / Neon Auth JSON envelope.
     * Handles direct Better Auth responses and SDK-style data/result wrappers.
     */
    private fun findNestedObject(root: JsonObject, key: String): JsonObject? {
        val direct = root[key] as? JsonObject
        if (direct != null) return direct

        for (value in root.values) {
            when (value) {
                is JsonObject -> {
                    val nested = findNestedObject(value, key)
                    if (nested != null) return nested
                }
                is JsonArray -> {
                    for (item in value) {
                        val nested = (item as? JsonObject)?.let { findNestedObject(it, key) }
                        if (nested != null) return nested
                    }
                }
                else -> Unit
            }
        }
        return null
    }

    private fun persistNeonSession(
        responseBody: String,
        setCookieHeaders: List<String>,
        fallbackProvider: String,
        authJwtHeader: String = "",
    ): AuthUserProfile? {
        val parsed = runCatching { json.parseToJsonElement(responseBody) }
            .getOrElse { error ->
                val trimmed = responseBody.trimStart()
                val bodyType = when {
                    responseBody.isBlank() -> "empty body"
                    trimmed.startsWith("<") -> "HTML/XML (possibly a proxy, redirect, or error page)"
                    trimmed.startsWith("{") || trimmed.startsWith("[") -> "JSON-like body"
                    else -> "plain text or binary body"
                }
                val parserHint = error.message
                    ?.lineSequence()
                    ?.firstOrNull()
                    ?.take(120)
                    ?: "JSON parser rejected the response"
                throw IllegalStateException(
                    "Neon Auth returned an unreadable response ($bodyType, ${responseBody.length} characters). " +
                        "Parser: $parserHint"
                )
            }
        // Some Neon Auth responses legitimately contain JSON null instead of an object.
        // Treat that as an absent direct session and let the caller try get-session.
        val root = parsed as? JsonObject ?: return null
        // Better Auth normally returns { redirect, token, user }, while Neon SDK
        // wrappers may add one or more { data } / { result } envelopes. Walk the
        // JSON object tree instead of assuming a single response shape.
        val session = findNestedObject(root, "session") ?: root
        val user = findNestedObject(root, "user")
            ?: throw IllegalStateException(
                "Neon Auth returned a successful response without a user object " +
                    "(top-level keys: ${root.keys.joinToString()})."
            )

        fun field(obj: JsonObject, vararg names: String): String {
            for (name in names) {
                val value = obj[name]?.jsonPrimitive?.contentOrNull
                if (!value.isNullOrBlank()) return value
            }
            return ""
        }

        val token = field(session, "access_token", "accessToken", "token")
            .ifBlank { field(root, "access_token", "accessToken", "token") }
            .ifBlank { authJwtHeader.trim() }
        if (token.isBlank()) return null
        val userId = field(user, "id")
        if (userId.isBlank()) throw IllegalStateException("Neon Auth response did not include a user ID.")
        val email = field(user, "email")
        val displayName = field(user, "name", "displayName")
        val avatar = field(user, "image", "avatar_url", "picture")
        val cookie = setCookieHeaders.map { it.substringBefore(";").trim() }
            .filter { entry ->
                val name = entry.substringBefore("=").trim()
                entry.contains("=") && name.endsWith("session_token")
            }
            .joinToString("; ")

        securePreferences.saveAuthSession(
            accessToken = token,
            refreshToken = cookie,
            expiresAtMs = jwtExpiryMs(token),
            userId = userId,
            email = email,
            provider = fallbackProvider,
            createdAt = field(user, "createdAt", "created_at"),
            displayName = displayName,
            avatarUrl = avatar,
        )
        return AuthUserProfile(
            id = userId,
            email = email,
            displayName = displayName,
            username = "",
            avatarUrl = avatar,
            authProvider = fallbackProvider,
            plan = "free",
            createdAt = field(user, "createdAt", "created_at"),
        )
    }

    private fun extractAccessToken(body: String): String? = runCatching {
        val root = json.decodeFromString<JsonObject>(body)
        val data = root["data"] as? JsonObject ?: root
        val session = data["session"] as? JsonObject ?: root["session"] as? JsonObject ?: data
        (session["access_token"] ?: session["accessToken"] ?: root["access_token"])
            ?.jsonPrimitive?.contentOrNull
    }.getOrNull()

    private fun authOrigin(baseUrl: String): String {
        val uri = Uri.parse(baseUrl)
        return "${uri.scheme}://${uri.host}"
    }

    private fun jwtExpiryMs(token: String): Long = runCatching {
        val part = token.split(".").getOrNull(1) ?: return@runCatching 0L
        val decoded = String(Base64.getUrlDecoder().decode(part), Charsets.UTF_8)
        val payload = json.decodeFromString<JsonObject>(decoded)
        val exp = payload["exp"]?.jsonPrimitive?.contentOrNull?.toLongOrNull() ?: 0L
        exp * 1000L
    }.getOrDefault(0L)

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
