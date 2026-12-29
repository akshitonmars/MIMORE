package com.mimore.app.data.auth

import android.content.Context
import android.net.Uri
import android.widget.Toast
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.FirebaseUser
import com.google.firebase.auth.UserProfileChangeRequest
import com.mimore.app.BuildConfig
import com.mimore.app.brain.BackendAuthInterceptorDelegate
import com.mimore.app.brain.OkHttpTransport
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
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.time.Instant
import java.time.ZoneId
import java.util.Base64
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
        val usage: UsageSnapshot? = null,
    ) : ServerReservationResult

    data class Blocked(
        val reason: LimitReason,
        val message: String,
        val nextEligibleAtMs: Long?,
        val resetAtMs: Long,
        val usage: UsageSnapshot? = null,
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
    private val sessionManager: SessionManager,
) {
    private val firebaseAuth: FirebaseAuth by lazy { FirebaseAuth.getInstance() }
    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
        explicitNulls = false
    }
    private val client = OkHttpTransport.sharedClient
    private val jsonMediaType = "application/json; charset=utf-8".toMediaType()

    init {
        // Remove stale Neon Auth credentials after upgrading to Firebase Authentication.
        val stored = securePreferences.currentConfig()
        if (stored.authUserId.isNotBlank() && !stored.authProvider.startsWith("firebase")) {
            securePreferences.clearAuthSession()
        }
        // Attach global 401 refresh-once & retry delegate strictly for Mimore backend host.
        OkHttpTransport.authDelegate = object : BackendAuthInterceptorDelegate {
            override fun backendHost(): String? =
                OkHttpTransport.extractHost(securePreferences.currentConfig().backendBaseUrl)

            override suspend fun getAccessToken(forceRefresh: Boolean): String? =
                ensureFreshAccessToken(forceRefresh = forceRefresh)

            override suspend fun onSessionExpired() {
                if (sessionManager.isSignedIn) {
                    sessionManager.signOut(reason = "Your session expired. Please sign in again.")
                }
            }
        }
    }

    val isFirebaseAuthConfigured: Boolean
        get() = securePreferences.currentConfig().hasFirebaseAuthConfig

    // Compatibility alias for call sites not yet renamed.
    val isNeonAuthConfigured: Boolean
        get() = isFirebaseAuthConfigured

    val isSignedIn: Boolean
        get() = sessionManager.isSignedIn || firebaseAuth.currentUser != null

    suspend fun signUpWithEmail(
        email: String,
        password: String,
        displayName: String = "",
    ): Result<AuthUserProfile?> = sessionManager.runSingleFlightAuth {
        withContext(Dispatchers.IO) {
            val cleanEmail = email.trim()
            if (cleanEmail.isBlank() || password.length < 8) {
                return@withContext Result.failure(
                    IllegalArgumentException("Enter a valid email and a password of at least 8 characters."),
                )
            }
            try {
                val user = firebaseAuth.createUserWithEmailAndPassword(cleanEmail, password)
                    .await().user ?: throw IllegalStateException("Firebase did not return the new account.")
                if (displayName.isNotBlank()) {
                    user.updateProfile(
                        UserProfileChangeRequest.Builder().setDisplayName(displayName.trim()).build(),
                    ).await()
                }
                val baseUrl = securePreferences.currentConfig().backendBaseUrl.trim().trimEnd('/')
                val verifyEndpoint = if (baseUrl.isNotEmpty()) "$baseUrl/api/send-verify" else MimoreAuthMailer.DEFAULT_ENDPOINT
                val mailResult = MimoreAuthMailer.sendVerificationEmail(
                    user = user,
                    fallbackToFirebase = false,
                    endpoint = verifyEndpoint,
                )
                withContext(Dispatchers.Main) {
                    Toast.makeText(context, mailResult.debugMessage, Toast.LENGTH_LONG).show()
                }
                firebaseAuth.signOut()
                securePreferences.clearAuthSession()
                if (!mailResult.success) {
                    return@withContext Result.failure(
                        IllegalStateException(mailResult.debugMessage.ifBlank { "Verification email failed." }),
                    )
                }
                Result.success(null)
            } catch (error: Exception) {
                firebaseAuth.signOut()
                securePreferences.clearAuthSession()
                Result.failure(IllegalStateException(firebaseError(error, "Account creation failed."), error))
            }
        }
    }

    suspend fun signInWithEmail(email: String, password: String): Result<AuthUserProfile> =
        sessionManager.runSingleFlightAuth {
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
                            IllegalStateException("Verify your email address using the link we sent, then sign in again."),
                        )
                    }
                    Result.success(persistFirebaseUser(user, "firebase_email"))
                } catch (error: Exception) {
                    // Never wipe a previously stored user's local profile on a failed sign-in attempt.
                    Result.failure(IllegalStateException(firebaseError(error, "Sign in failed."), error))
                }
            }
        }

    suspend fun handleOAuthCallback(callbackUri: Uri): Result<AuthUserProfile> =
        Result.failure(IllegalStateException("This sign-in link is no longer supported. Open Mimore and use email sign-in."))

    suspend fun signOut(reason: String? = null) {
        sessionManager.signOut(reason)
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

    suspend fun ensureFreshAccessToken(forceRefresh: Boolean = false): String? = withContext(Dispatchers.IO) {
        val user = firebaseAuth.currentUser ?: return@withContext null
        runCatching {
            val tokenResult = user.getIdToken(forceRefresh).await()
            val token = tokenResult.token?.takeIf { it.isNotBlank() } ?: return@runCatching null
            val avatar = AvatarUtils.normalizePhotoUrl(user.photoUrl?.toString())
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
                avatarUrl = avatar,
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
        val displayName = user.displayName?.trim().orEmpty()
        val avatarUrl = AvatarUtils.normalizePhotoUrl(user.photoUrl?.toString()).orEmpty()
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
        val localName = securePreferences.getUserLocalDisplayName(user.uid)
        val localUsername = securePreferences.getUserLocalUsername(user.uid)
        val localPhoto = AvatarUtils.normalizePhotoUrl(securePreferences.getUserLocalPhotoUri(user.uid))
        val resolvedPhoto = when {
            AvatarUtils.isLocalDeviceUri(localPhoto) -> localPhoto
            avatarUrl.isNotBlank() -> avatarUrl
            else -> localPhoto
        }
        val resolvedName = displayName.ifBlank { localName }
        sessionManager.applySignedInSession(
            UserSession(
                uid = user.uid,
                email = user.email.orEmpty().trim(),
                displayName = resolvedName,
                username = localUsername,
                photoUrl = resolvedPhoto,
                tier = securePreferences.getCachedUsageTier(user.uid) ?: "free",
                authProvider = provider,
                createdAt = createdAt,
            ),
        )
        return AuthUserProfile(
            id = user.uid,
            email = user.email.orEmpty(),
            displayName = resolvedName,
            username = localUsername,
            avatarUrl = resolvedPhoto.orEmpty(),
            authProvider = provider,
            plan = securePreferences.getCachedUsageTier(user.uid) ?: "free",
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
            raw.contains("INVALID_LOGIN_CREDENTIALS", true) ||
                raw.contains("INVALID_PASSWORD", true) ||
                raw.contains("WRONG_PASSWORD", true) ->
                "Incorrect email or password."
            raw.contains("USER_NOT_FOUND", true) ->
                "No account found with this email address."
            raw.contains("TOO_MANY_REQUESTS", true) ->
                "Too many attempts. Please wait a moment and try again."
            raw.contains("EMAIL_EXISTS", true) || raw.contains("email address is already in use", true) ->
                "An account already exists with this email address. Sign in instead."
            raw.contains("WEAK_PASSWORD", true) ->
                "Choose a stronger password with at least 8 characters."
            raw.contains("USER_DISABLED", true) ->
                "This account has been disabled."
            raw.contains("network", true) || raw.contains("timeout", true) || raw.contains("unable to resolve host", true) ->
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

    suspend fun fetchAccountProfile(requestUid: String = sessionManager.currentUid.orEmpty()): Result<AuthUserProfile> =
        withContext(Dispatchers.IO) {
            val activeUid = requestUid.trim().ifBlank { firebaseAuth.currentUser?.uid.orEmpty() }
            if (activeUid.isEmpty()) {
                return@withContext Result.failure(IllegalStateException("Not signed in."))
            }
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
                    // Race guard: discard stale profile responses if the user switched accounts or signed out.
                    if (!sessionManager.isCurrentRequestUid(activeUid)) {
                        throw IllegalStateException("Session changed while syncing profile.")
                    }
                    val parsed = json.decodeFromString<AccountMeResponse>(body)
                    val profile = parsed.profile
                    val backendPhoto = AvatarUtils.normalizePhotoUrl(profile?.avatarUrl)
                        ?: AvatarUtils.normalizePhotoUrl(parsed.user?.avatarUrl)
                        ?: AvatarUtils.normalizePhotoUrl(firebaseAuth.currentUser?.photoUrl?.toString())
                    val backendName = profile?.displayName?.trim().orEmpty()
                        .ifBlank { parsed.user?.displayName?.trim().orEmpty() }
                        .ifBlank { firebaseAuth.currentUser?.displayName?.trim().orEmpty() }
                    val user = AuthUserProfile(
                        // Always key identity on canonical Firebase uid (never hashed Postgres UUID).
                        id = activeUid,
                        email = profile?.email?.trim().orEmpty()
                            .ifBlank { parsed.user?.email.orEmpty().trim() },
                        displayName = backendName,
                        username = profile?.username?.trim().orEmpty(),
                        avatarUrl = backendPhoto.orEmpty(),
                        authProvider = profile?.authProvider ?: parsed.user?.authProvider.orEmpty(),
                        plan = profile?.plan?.takeIf { it == "pro" } ?: "free",
                        createdAt = profile?.createdAt ?: parsed.user?.createdAt.orEmpty(),
                    )
                    // Key local profile storage strictly on canonical Firebase uid.
                    val localPhoto = AvatarUtils.normalizePhotoUrl(securePreferences.getUserLocalPhotoUri(activeUid))
                    val localName = securePreferences.getUserLocalDisplayName(activeUid)
                    val localUsername = securePreferences.getUserLocalUsername(activeUid)
                    val resolvedName = user.displayName.ifBlank { localName }
                    val resolvedUsername = user.username.ifBlank { localUsername }
                    val resolvedPhoto = when {
                        AvatarUtils.isLocalDeviceUri(localPhoto) -> localPhoto
                        backendPhoto != null -> backendPhoto
                        else -> localPhoto
                    }
                    if (resolvedName.isNotBlank()) {
                        securePreferences.saveUserLocalProfile(activeUid, displayName = resolvedName)
                    }
                    if (resolvedUsername.isNotBlank()) {
                        securePreferences.saveUserLocalProfile(activeUid, username = resolvedUsername)
                    }
                    if (resolvedPhoto != null && !AvatarUtils.isLocalDeviceUri(localPhoto)) {
                        securePreferences.saveUserLocalProfile(activeUid, photoUri = resolvedPhoto)
                    }
                    securePreferences.saveCachedUsageTier(activeUid, user.plan)
                    securePreferences.updateConfig { cur ->
                        if (cur.authUserId != activeUid) cur
                        else cur.copy(
                            profileDisplayName = resolvedName,
                            profileUsername = resolvedUsername,
                            profileEmail = user.email.ifBlank { cur.profileEmail },
                            profilePhotoUri = resolvedPhoto.orEmpty(),
                            authProvider = user.authProvider.ifBlank { cur.authProvider },
                            authCreatedAt = user.createdAt.ifBlank { cur.authCreatedAt },
                        )
                    }
                    sessionManager.updateSessionProfile(
                        requestUid = activeUid,
                        displayName = resolvedName,
                        username = resolvedUsername,
                        photoUrl = resolvedPhoto,
                        hasPhotoUpdate = true,
                        tier = user.plan,
                        email = user.email,
                        createdAt = user.createdAt,
                    )
                    user.copy(displayName = resolvedName, username = resolvedUsername, avatarUrl = resolvedPhoto.orEmpty())
                }
            }
        }

    suspend fun updateProfile(
        displayName: String? = null,
        username: String? = null,
        avatarUrl: String? = null,
        hasAvatarUpdate: Boolean = avatarUrl != null,
        themePreference: String? = null,
        notificationsEnabled: Boolean? = null,
        onboardingCompleted: Boolean? = null,
    ): Result<Unit> = withContext(Dispatchers.IO) {
        val activeUserId = sessionManager.currentUid.orEmpty()
        if (activeUserId.isEmpty()) {
            return@withContext Result.failure(IllegalStateException("Not signed in."))
        }
        val cleanPhoto = if (hasAvatarUpdate) AvatarUtils.normalizePhotoUrl(avatarUrl).orEmpty() else null
        securePreferences.saveUserLocalProfile(
            userId = activeUserId,
            displayName = displayName?.trim(),
            username = username?.trim(),
            photoUri = cleanPhoto,
        )
        securePreferences.updateConfig { cur ->
            if (cur.authUserId != activeUserId) cur
            else cur.copy(
                profileDisplayName = displayName?.trim() ?: cur.profileDisplayName,
                profileUsername = username?.trim() ?: cur.profileUsername,
                profilePhotoUri = cleanPhoto ?: cur.profilePhotoUri,
                notificationsEnabled = notificationsEnabled ?: cur.notificationsEnabled,
                appOnboardingCompleted = onboardingCompleted ?: cur.appOnboardingCompleted,
            )
        }
        sessionManager.updateSessionProfile(
            requestUid = activeUserId,
            displayName = displayName,
            username = username,
            photoUrl = cleanPhoto,
            hasPhotoUpdate = hasAvatarUpdate,
        )
        val token = ensureFreshAccessToken() ?: return@withContext Result.success(Unit)
        val baseUrl = securePreferences.currentConfig().backendBaseUrl.trim().trimEnd('/')
        val payload = buildJsonObject {
            if (displayName != null) put("displayName", displayName.trim())
            if (username != null) put("username", username.trim())
            if (cleanPhoto != null && (cleanPhoto.startsWith("http://") || cleanPhoto.startsWith("https://"))) {
                put("avatarUrl", cleanPhoto)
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
        if (imageUri == Uri.EMPTY) return@withContext Result.success("")
        Result.success(imageUri.toString())
    }

    suspend fun deleteAccount(): Result<Unit> = withContext(Dispatchers.IO) {
        val deletedUserId = sessionManager.currentUid.orEmpty()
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
            }
            if (deletedUserId.isNotBlank()) {
                securePreferences.clearUserLocalProfile(deletedUserId)
            }
            sessionManager.signOut(reason = "Account deleted.")
        }
    }

    suspend fun fetchProWaitlistStatus(requestUid: String = sessionManager.currentUid.orEmpty()): Result<WaitlistResult> =
        withContext(Dispatchers.IO) {
            val activeUid = requestUid.trim()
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
                    if (activeUid.isNotEmpty() && !sessionManager.isCurrentRequestUid(activeUid)) {
                        throw IllegalStateException("Session changed.")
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
                        if (activeUid.isNotEmpty() && it.authUserId != activeUid) it
                        else it.copy(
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
        val activeUid = sessionManager.currentUid.orEmpty()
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
                    if (activeUid.isNotEmpty() && it.authUserId != activeUid) it
                    else it.copy(
                        proWaitlistJoined = true,
                        proWaitlistStatus = result.status,
                        proWaitlistJoinedAt = result.joinedAt,
                    )
                }
                result
            }
        }
    }

    suspend fun fetchServerUsageSnapshot(
        requestUid: String = sessionManager.currentUid.orEmpty(),
    ): Result<UsageSnapshot> = withContext(Dispatchers.IO) {
        val activeUid = requestUid.trim()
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
                val responseUid = parsed.uid.ifBlank { parsed.usage?.uid.orEmpty() }
                if (activeUid.isNotEmpty() && responseUid.isNotEmpty() && responseUid != activeUid) {
                    throw IllegalStateException("Usage response UID mismatch.")
                }
                val snap = parsed.snapshot
                    ?: parsed.usage?.let { flat ->
                        ServerUsageSnapshotDto(
                            plan = flat.tier,
                            dailyUsed = flat.used,
                            dailyLimit = flat.limit,
                            hourlyUsed = flat.hourlyUsed,
                            hourlyLimit = flat.hourlyLimit,
                            maxStepsPerTask = flat.maxStepsPerTask,
                            dailyResetAt = flat.resetsAt,
                            nextEligibleAt = flat.nextEligibleAt,
                            limitReason = flat.limitReason,
                        )
                    }
                    ?: throw IllegalStateException("Server usage sync is awaiting Neon setup.")
                UsageSnapshot(
                    plan = snap.plan,
                    dailyUsed = snap.dailyUsed,
                    dailyLimit = snap.dailyLimit,
                    hourlyUsed = snap.hourlyUsed,
                    hourlyLimit = snap.hourlyLimit,
                    maxStepsPerTask = snap.maxStepsPerTask,
                    dailyResetAtMs = parseIsoMs(snap.dailyResetAt ?: snap.dailyResetAtSnake)
                        ?: UsagePolicy.nextLocalMidnightMs(System.currentTimeMillis()),
                    nextEligibleAtMs = parseIsoMs(snap.nextUnlockAtSnake ?: snap.nextEligibleAt),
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
            put("maxSteps", maxSteps.coerceIn(1, UsagePolicy.PRO_LIMITS.maxStepsPerTask))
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
                        val snap = parsed.usage?.toUsageSnapshot()
                        if (parsed.allowed) {
                            ServerReservationResult.Allowed(
                                clientRequestId = clientRequestId,
                                duplicate = parsed.duplicate,
                                maxSteps = parsed.maxSteps.coerceIn(1, 30),
                                enforcement = parsed.enforcement.ifBlank { "server" },
                                usage = snap,
                            )
                        } else {
                            ServerReservationResult.Blocked(
                                reason = if (parsed.reason == "daily_limit") LimitReason.DAILY_LIMIT else LimitReason.HOURLY_LIMIT,
                                message = parsed.message.ifBlank { "Task limit reached." },
                                nextEligibleAtMs = parseIsoMs(parsed.nextEligibleAt),
                                resetAtMs = parseIsoMs(parsed.resetsAt ?: parsed.resetAt) ?: UsagePolicy.nextLocalMidnightMs(System.currentTimeMillis()),
                                usage = snap,
                            )
                        }
                    }
                    429 -> {
                        val parsed = json.decodeFromString<ServerReserveResponse>(body)
                        ServerReservationResult.Blocked(
                            reason = if (parsed.reason == "daily_limit") LimitReason.DAILY_LIMIT else LimitReason.HOURLY_LIMIT,
                            message = parsed.message.ifBlank { "You've reached your current plan limit." },
                            nextEligibleAtMs = parseIsoMs(parsed.nextEligibleAt),
                            resetAtMs = parseIsoMs(parsed.resetsAt ?: parsed.resetAt) ?: UsagePolicy.nextLocalMidnightMs(System.currentTimeMillis()),
                            usage = parsed.usage?.toUsageSnapshot(),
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
    ): UsageSnapshot? = withContext(Dispatchers.IO) {
        val token = ensureFreshAccessToken() ?: return@withContext null
        val baseUrl = securePreferences.currentConfig().backendBaseUrl.trim().trimEnd('/')
        val payload = buildJsonObject {
            put("clientRequestId", clientRequestId)
            put("status", status)
            put("stepsUsed", stepsUsed.coerceIn(0, 30))
            put("timezone", ZoneId.systemDefault().id)
        }
        runCatching {
            val req = Request.Builder()
                .url("$baseUrl/v1/usage/complete")
                .applyBackendHeaders(token)
                .post(payload.toString().toRequestBody(jsonMediaType))
                .build()
            client.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return@use null
                val body = resp.body?.string().orEmpty()
                val parsed = runCatching { json.decodeFromString<ServerCompleteResponse>(body) }.getOrNull()
                parsed?.usage?.toUsageSnapshot()
            }
        }.getOrNull()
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

    private fun FlatUsageDto.toUsageSnapshot(): UsageSnapshot = UsageSnapshot(
        plan = tier,
        dailyUsed = used,
        dailyLimit = limit,
        hourlyUsed = hourlyUsed,
        hourlyLimit = hourlyLimit,
        maxStepsPerTask = maxStepsPerTask,
        dailyResetAtMs = parseIsoMs(dailyResetAt ?: resetsAt) ?: UsagePolicy.nextLocalMidnightMs(System.currentTimeMillis()),
        nextEligibleAtMs = parseIsoMs(nextUnlockAt ?: nextEligibleAt),
        limitReason = when (limitReason) {
            "daily_limit" -> LimitReason.DAILY_LIMIT
            "hourly_limit" -> LimitReason.HOURLY_LIMIT
            else -> null
        },
        syncedWithServer = true,
    )

    @Serializable
    private data class AccountUserDto(
        val id: String = "",
        val firebaseUid: String? = null,
        val email: String = "",
        val displayName: String? = null,
        val avatarUrl: String? = null,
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
    private data class FlatUsageDto(
        val uid: String = "",
        val used: Int = 0,
        val limit: Int = 10,
        val remaining: Int = 10,
        val hourlyUsed: Int = 0,
        val hourlyLimit: Int = 3,
        val maxStepsPerTask: Int = 15,
        val tier: String = "free",
        @SerialName("resets_at") val resetsAt: String? = null,
        @SerialName("daily_reset_at") val dailyResetAt: String? = null,
        @SerialName("next_eligible_at") val nextEligibleAt: String? = null,
        @SerialName("next_unlock_at") val nextUnlockAt: String? = null,
        @SerialName("limit_reason") val limitReason: String? = null,
    )

    @Serializable
    private data class ServerUsageResponse(
        val ok: Boolean = false,
        val uid: String = "",
        val usage: FlatUsageDto? = null,
        val snapshot: ServerUsageSnapshotDto? = null,
        val dailyHistory: List<ServerDailyBucketDto> = emptyList(),
    )

    @Serializable
    private data class ServerCompleteResponse(
        val ok: Boolean = false,
        val usage: FlatUsageDto? = null,
    )

    @Serializable
    private data class ServerUsageSnapshotDto(
        val plan: String = "free",
        val dailyUsed: Int = 0,
        val dailyLimit: Int = 10,
        val hourlyUsed: Int = 0,
        val hourlyLimit: Int = 3,
        val maxStepsPerTask: Int = 15,
        val dailyResetAt: String? = null,
        @SerialName("daily_reset_at") val dailyResetAtSnake: String? = null,
        val nextEligibleAt: String? = null,
        @SerialName("next_unlock_at") val nextUnlockAtSnake: String? = null,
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
        val code: String? = null,
        val reason: String? = null,
        val message: String = "",
        val enforcement: String = "",
        val usage: FlatUsageDto? = null,
        @SerialName("max_steps") val maxSteps: Int = 15,
        @SerialName("next_eligible_at") val nextEligibleAt: String? = null,
        @SerialName("reset_at") val resetAt: String? = null,
        @SerialName("resets_at") val resetsAt: String? = null,
    )

    companion object {
        const val OAUTH_REDIRECT_URI = "mimore://auth/callback"
    }
}
