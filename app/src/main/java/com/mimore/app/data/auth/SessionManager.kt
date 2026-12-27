package com.mimore.app.data.auth

import android.content.Context
import android.util.Log
import androidx.credentials.ClearCredentialStateRequest
import androidx.credentials.CredentialManager
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.FirebaseUser
import com.mimore.app.data.prefs.SecurePreferences
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.time.Instant
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicBoolean
import javax.inject.Inject
import javax.inject.Singleton

data class UserSession(
    val uid: String,
    val email: String = "",
    val displayName: String = "",
    val username: String = "",
    val photoUrl: String? = null,
    val tier: String = "free",
    val authProvider: String = "firebase",
    val createdAt: String = "",
) {
    val effectiveDisplayName: String
        get() = displayName.trim()
            .ifBlank {
                email.trim().substringBefore('@')
                    .replaceFirstChar { if (it.isLowerCase()) it.uppercase() else it.toString() }
            }
            .ifBlank { "Mimore User" }
}

sealed interface AuthState {
    data object Initializing : AuthState
    data object SignedOut : AuthState
    data class SignedIn(val user: UserSession) : AuthState
}

/**
 * Single reactive source of truth for authentication state, active user identity,
 * session-scoped coroutine lifecycle ([userScope]), and atomic sign-out teardown.
 */
@Singleton
class SessionManager(
    private val context: Context?,
    private val securePreferences: SecurePreferences,
    private val avatarImageCache: AvatarImageCache?,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
    private val firebaseAuthProvider: () -> FirebaseAuth? = ::defaultFirebaseAuth,
) {
    @Inject
    constructor(
        @ApplicationContext context: Context,
        securePreferences: SecurePreferences,
        avatarImageCache: AvatarImageCache,
    ) : this(
        context = context,
        securePreferences = securePreferences,
        avatarImageCache = avatarImageCache,
        ioDispatcher = Dispatchers.IO,
        firebaseAuthProvider = ::defaultFirebaseAuth,
    )

    private val _authState = MutableStateFlow<AuthState>(AuthState.Initializing)
    val authState: StateFlow<AuthState> = _authState.asStateFlow()

    val activeUidFlow: Flow<String> = authState
        .map { (it as? AuthState.SignedIn)?.user?.uid.orEmpty() }
        .distinctUntilChanged()

    private val _authInProgress = MutableStateFlow(false)
    val authInProgress: StateFlow<Boolean> = _authInProgress.asStateFlow()

    private val _lastSignOutReason = MutableStateFlow<String?>(null)
    val lastSignOutReason: StateFlow<String?> = _lastSignOutReason.asStateFlow()

    private val initialized = AtomicBoolean(false)
    private val authMutex = Mutex()
    private val scopeLock = Any()

    @Volatile
    private var _userScope: CoroutineScope = newUserScope()

    val userScope: CoroutineScope
        get() = synchronized(scopeLock) { _userScope }

    private val stopWorkHooks = CopyOnWriteArrayList<() -> Unit>()
    private val clearStateHooks = CopyOnWriteArrayList<() -> Unit>()
    private var authStateListener: FirebaseAuth.AuthStateListener? = null

    val currentUser: UserSession?
        get() = (_authState.value as? AuthState.SignedIn)?.user

    val currentUid: String?
        get() = currentUser?.uid

    val isSignedIn: Boolean
        get() = _authState.value is AuthState.SignedIn

    fun currentOwnerUidOrGuest(): String = currentUid?.takeIf { it.isNotBlank() } ?: LOCAL_GUEST_UID

    fun isCurrentRequestUid(requestUid: String): Boolean {
        val active = currentUid
        return !active.isNullOrBlank() && active == requestUid.trim()
    }

    fun clearLastSignOutReason() {
        _lastSignOutReason.value = null
    }

    fun registerStopWorkHook(hook: () -> Unit) {
        stopWorkHooks.add(hook)
    }

    fun registerClearStateHook(hook: () -> Unit) {
        clearStateHooks.add(hook)
    }

    /**
     * Initializes the single Firebase AuthStateListener exactly once (idempotent).
     * Resolves persisted Firebase session synchronously so signed-in users never see a login flash.
     */
    fun initializeOnce() {
        if (!initialized.compareAndSet(false, true)) return
        val auth = firebaseAuthProvider()
        if (auth == null) {
            _authState.value = AuthState.SignedOut
            return
        }
        val listener = FirebaseAuth.AuthStateListener { firebaseAuth ->
            onFirebaseUserChanged(firebaseAuth.currentUser)
        }
        authStateListener = listener
        onFirebaseUserChanged(auth.currentUser)
        auth.addAuthStateListener(listener)
    }

    fun onFirebaseUserChanged(firebaseUser: FirebaseUser?) {
        if (firebaseUser == null) {
            val wasSignedIn = _authState.value is AuthState.SignedIn
            if (wasSignedIn) {
                cancelAndRotateUserScope()
                clearStateHooks.forEach { runCatching { it() } }
                avatarImageCache?.clearAll()
            }
            securePreferences.clearAuthSession()
            _authState.value = AuthState.SignedOut
            return
        }

        val isPasswordOnly = firebaseUser.providerData.any { it.providerId == "password" } &&
            firebaseUser.providerData.none { it.providerId == "google.com" }
        if (isPasswordOnly && !firebaseUser.isEmailVerified) {
            // Unverified password account is not allowed into signed-in state.
            return
        }

        val uid = firebaseUser.uid.trim()
        if (uid.isEmpty()) {
            _authState.value = AuthState.SignedOut
            return
        }

        val previousUid = currentUid
        if (previousUid != null && previousUid != uid) {
            stopWorkHooks.forEach { runCatching { it() } }
            cancelAndRotateUserScope()
            clearStateHooks.forEach { runCatching { it() } }
            avatarImageCache?.clearAll()
        }

        val providerId = when {
            firebaseUser.providerData.any { it.providerId == "google.com" } -> "firebase_google"
            else -> "firebase_email"
        }
        val localName = securePreferences.getUserLocalDisplayName(uid)
        val localUsername = securePreferences.getUserLocalUsername(uid)
        val localPhoto = AvatarUtils.normalizePhotoUrl(securePreferences.getUserLocalPhotoUri(uid))
        val providerPhoto = AvatarUtils.normalizePhotoUrl(firebaseUser.photoUrl?.toString())
        val resolvedPhoto = when {
            AvatarUtils.isLocalDeviceUri(localPhoto) -> localPhoto
            providerPhoto != null -> providerPhoto
            else -> localPhoto
        }
        val resolvedName = firebaseUser.displayName?.trim().orEmpty().ifBlank { localName }
        val createdAt = firebaseUser.metadata?.creationTimestamp?.takeIf { it > 0L }
            ?.let { Instant.ofEpochMilli(it).toString() }.orEmpty()

        val session = UserSession(
            uid = uid,
            email = firebaseUser.email.orEmpty().trim(),
            displayName = resolvedName,
            username = localUsername,
            photoUrl = resolvedPhoto,
            tier = (currentUser?.takeIf { it.uid == uid }?.tier)
                ?: securePreferences.getCachedUsageTier(uid)
                ?: "free",
            authProvider = providerId,
            createdAt = createdAt,
        )
        _lastSignOutReason.value = null
        _authState.value = AuthState.SignedIn(session)
    }

    /**
     * Used directly by auth operations (and unit tests) to commit a verified session atomically.
     */
    fun applySignedInSession(session: UserSession) {
        val uid = session.uid.trim()
        if (uid.isEmpty()) return
        val previousUid = currentUid
        if (previousUid != null && previousUid != uid) {
            stopWorkHooks.forEach { runCatching { it() } }
            cancelAndRotateUserScope()
            clearStateHooks.forEach { runCatching { it() } }
            avatarImageCache?.clearAll()
        } else if (previousUid == null) {
            cancelAndRotateUserScope()
        }
        _lastSignOutReason.value = null
        _authState.value = AuthState.SignedIn(
            session.copy(
                uid = uid,
                photoUrl = AvatarUtils.normalizePhotoUrl(session.photoUrl),
            ),
        )
    }

    /**
     * Race-guarded profile/tier update: silently discards updates targeting a previous uid.
     */
    fun updateSessionProfile(
        requestUid: String,
        displayName: String? = null,
        username: String? = null,
        photoUrl: String? = null,
        hasPhotoUpdate: Boolean = false,
        tier: String? = null,
        email: String? = null,
        createdAt: String? = null,
    ): Boolean {
        val current = (_authState.value as? AuthState.SignedIn)?.user ?: return false
        if (current.uid != requestUid.trim()) return false
        val nextPhoto = if (hasPhotoUpdate) AvatarUtils.normalizePhotoUrl(photoUrl) else current.photoUrl
        val next = current.copy(
            displayName = displayName?.trim() ?: current.displayName,
            username = username?.trim() ?: current.username,
            photoUrl = nextPhoto,
            tier = tier?.trim()?.lowercase()?.takeIf { it == "free" || it == "pro" } ?: current.tier,
            email = email?.trim()?.takeIf { it.isNotBlank() } ?: current.email,
            createdAt = createdAt?.trim()?.takeIf { it.isNotBlank() } ?: current.createdAt,
        )
        _authState.value = AuthState.SignedIn(next)
        return true
    }

    suspend fun <T> runSingleFlightAuth(block: suspend () -> Result<T>): Result<T> {
        if (!authMutex.tryLock()) {
            return Result.failure(IllegalStateException("An account request is already in progress. Please wait."))
        }
        _authInProgress.value = true
        return try {
            block()
        } finally {
            _authInProgress.value = false
            authMutex.unlock()
        }
    }

    /**
     * Atomic 5-step sign-out & account-switch teardown pipeline:
     * 1. Stop active agent tasks & hide floating HUD
     * 2. Cancel userScope so no in-flight jobs finish into another user's state
     * 3. Clear in-memory ViewModel/Repository/telemetry/vault caches
     * 4. Clear avatar image cache, clear account/session prefs (keep device_prefs),
     *    sign out of FirebaseAuth AND Credential Manager
     * 5. Emit AuthState.SignedOut
     */
    suspend fun signOut(reason: String? = null) {
        authMutex.withLock {
            _authInProgress.value = true
            try {
                // Step 1: Stop active agent work & hide floating HUD
                stopWorkHooks.forEach { runCatching { it() } }

                // Step 2: Cancel user-scoped coroutines
                cancelAndRotateUserScope()

                // Step 3: Clear in-memory repo / VM state
                clearStateHooks.forEach { runCatching { it() } }

                // Step 4: Clear image cache, session prefs (device_prefs untouched), Firebase & Credential Manager
                withContext(ioDispatcher) {
                    avatarImageCache?.clearAll()
                    securePreferences.clearAuthSession()
                    runCatching { firebaseAuthProvider()?.signOut() }
                    context?.let { ctx ->
                        runCatching {
                            CredentialManager.create(ctx).clearCredentialState(ClearCredentialStateRequest())
                        }.onFailure { err ->
                            Log.d(TAG, "CredentialManager clear skipped: ${err.message}")
                        }
                    }
                }

                // Step 5: Emit SignedOut so navigation resets cleanly
                _lastSignOutReason.value = reason?.takeIf { it.isNotBlank() }
                _authState.value = AuthState.SignedOut
            } finally {
                _authInProgress.value = false
            }
        }
    }

    private fun cancelAndRotateUserScope() {
        synchronized(scopeLock) {
            _userScope.cancel()
            _userScope = newUserScope()
        }
    }

    private fun newUserScope(): CoroutineScope = CoroutineScope(SupervisorJob() + ioDispatcher)

    companion object {
        const val LOCAL_GUEST_UID = "local_guest"
        private const val TAG = "SessionManager"

        private fun defaultFirebaseAuth(): FirebaseAuth? = try {
            FirebaseAuth.getInstance()
        } catch (_: Throwable) {
            null
        }
    }
}
