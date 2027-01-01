package com.mimore.app.updates

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import android.util.Log
import androidx.core.content.FileProvider
import com.mimore.app.BuildConfig
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.Call
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong

data class AppUpdateInfo(
    val latestVersionCode: Int,
    val latestVersionName: String,
    val minSupportedVersionCode: Int,
    val forceUpdate: Boolean,
    val apkUrl: String,
    val whatsNew: List<String>,
    val releaseNotes: List<String>,
)

sealed interface UpdateDownloadState {
    data object Idle : UpdateDownloadState
    data class Downloading(
        val progress: Float,
        val downloadedMb: Float,
        val totalMb: Float,
    ) : UpdateDownloadState
    data object ReadyToInstall : UpdateDownloadState
    data class Error(val message: String) : UpdateDownloadState
}

/**
 * Zero-touch OTA updater backed by `GET /app/version` (GitHub Releases).
 * - Checks on cold start and ON_RESUME (throttled to every 5 minutes unless already blocked).
 * - Fails open on network errors or missing APK assets so users are never locked out offline.
 * - Streams APK into `cache/updates/mimore-update.apk`, handles Android 8+ unknown-sources
 *   permission with automatic resume on return, and launches the system package installer.
 */
object UpdateManager {
    private const val TAG = "MimoreUpdate"
    private const val CHECK_THROTTLE_MS = 5L * 60L * 1000L
    private const val MAX_APK_BYTES = 250L * 1024L * 1024L
    private const val UPDATE_DIR = "updates"
    private const val UPDATE_APK_NAME = "mimore-update.apk"

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val lastCheckAtMs = AtomicLong(0L)
    private val checkInFlight = AtomicBoolean(false)

    @Volatile
    private var pendingAutoResumeAfterPermission = false
    @Volatile
    private var activeDownloadJob: Job? = null
    @Volatile
    private var activeDownloadCall: Call? = null
    @Volatile
    private var cachedApkVersionCode: Int = -1

    // Dedicated unauthenticated OkHttpClients (never attach BackendAuthRefreshInterceptor / runBlocking).
    private val checkClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(8, TimeUnit.SECONDS)
            .readTimeout(10, TimeUnit.SECONDS)
            .callTimeout(12, TimeUnit.SECONDS)
            .followRedirects(true)
            .build()
    }

    private val downloadClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(60, TimeUnit.SECONDS)
            .callTimeout(0, TimeUnit.MILLISECONDS)
            .followRedirects(true)
            .followSslRedirects(true)
            .build()
    }

    private val _updateInfo = MutableStateFlow<AppUpdateInfo?>(null)
    val updateInfo: StateFlow<AppUpdateInfo?> = _updateInfo.asStateFlow()

    private val _isUpdateRequired = MutableStateFlow(false)
    val isUpdateRequired: StateFlow<Boolean> = _isUpdateRequired.asStateFlow()

    private val _downloadState = MutableStateFlow<UpdateDownloadState>(UpdateDownloadState.Idle)
    val downloadState: StateFlow<UpdateDownloadState> = _downloadState.asStateFlow()

    fun checkForUpdate(
        context: Context,
        backendBaseUrl: String,
        forceCheck: Boolean = false,
    ) {
        val base = backendBaseUrl.trim().trimEnd('/')
        if (!base.startsWith("https://", ignoreCase = true)) return

        val now = System.currentTimeMillis()
        val prev = lastCheckAtMs.get()
        val shouldBypassThrottle = forceCheck || _isUpdateRequired.value
        if (!shouldBypassThrottle && prev > 0L && (now - prev) < CHECK_THROTTLE_MS) return
        if (!checkInFlight.compareAndSet(false, true)) return

        val appContext = context.applicationContext
        scope.launch {
            try {
                val cleanBase = base.removeSuffix("/v1")
                val req = Request.Builder()
                    .url("$cleanBase/app/version")
                    .get()
                    .header("Accept", "application/json")
                    .header("Cache-Control", "no-cache")
                    .build()

                val parsed = checkClient.newCall(req).execute().use { resp ->
                    if (!resp.isSuccessful) {
                        Log.w(TAG, "GET /app/version HTTP ${resp.code}")
                        return@use null
                    }
                    val raw = resp.body?.string().orEmpty()
                    if (raw.isBlank()) return@use null
                    parseVersionJson(JSONObject(raw))
                } ?: return@launch // Fail open on HTTP / parse errors

                // Only throttle subsequent resume checks after a successful response.
                lastCheckAtMs.set(System.currentTimeMillis())

                _updateInfo.value = parsed
                val required = parsed.apkUrl.startsWith("https://", ignoreCase = true) &&
                    parsed.latestVersionCode > 0 &&
                    BuildConfig.VERSION_CODE < parsed.latestVersionCode &&
                    parsed.forceUpdate
                Log.d(
                    TAG,
                    "installed=${BuildConfig.VERSION_CODE} latest=${parsed.latestVersionCode} force=${parsed.forceUpdate} required=$required",
                )
                _isUpdateRequired.value = required

                // Reset ready state if a newer release appeared after a previous cached download.
                if (required && cachedApkVersionCode != parsed.latestVersionCode) {
                    val existing = updateApkFile(appContext)
                    if (existing.exists() && cachedApkVersionCode > 0) {
                        runCatching { existing.delete() }
                    }
                    if (_downloadState.value is UpdateDownloadState.ReadyToInstall) {
                        _downloadState.value = UpdateDownloadState.Idle
                    }
                }
            } catch (err: Throwable) {
                Log.w(TAG, "Update check failed: ${err.message}")
                // Fail-open on offline / timeout / TLS errors so users are never locked out.
            } finally {
                checkInFlight.set(false)
            }
        }
    }

    /**
     * Called on Activity ON_RESUME to automatically resume download if the user just enabled
     * "Install unknown apps" in Android Settings.
     */
    fun onHostResume(context: Context, backendBaseUrl: String) {
        val appContext = context.applicationContext
        if (
            pendingAutoResumeAfterPermission &&
            canInstallPackages(appContext) &&
            _isUpdateRequired.value
        ) {
            pendingAutoResumeAfterPermission = false
            startDownload(appContext)
        }
        checkForUpdate(appContext, backendBaseUrl, forceCheck = false)
    }

    fun startUpdateOrInstall(context: Context) {
        val appContext = context.applicationContext
        val info = _updateInfo.value ?: return
        if (info.apkUrl.isBlank()) return

        if (_downloadState.value is UpdateDownloadState.Downloading) return

        val apkFile = updateApkFile(appContext)
        if (
            _downloadState.value is UpdateDownloadState.ReadyToInstall &&
            cachedApkVersionCode == info.latestVersionCode &&
            apkFile.exists() &&
            apkFile.length() > 0L
        ) {
            if (!canInstallPackages(appContext)) {
                requestUnknownSourcesPermission(appContext)
                return
            }
            launchInstaller(appContext, apkFile)
            return
        }

        if (!canInstallPackages(appContext)) {
            requestUnknownSourcesPermission(appContext)
            return
        }

        startDownload(appContext)
    }

    fun openInBrowser(context: Context) {
        val url = _updateInfo.value?.apkUrl?.takeIf { it.startsWith("https://", true) } ?: return
        runCatching {
            val intent = Intent(Intent.ACTION_VIEW, Uri.parse(url))
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            context.startActivity(intent)
        }
    }

    private fun canInstallPackages(context: Context): Boolean =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            context.packageManager.canRequestPackageInstalls()
        } else {
            true
        }

    private fun requestUnknownSourcesPermission(context: Context) {
        pendingAutoResumeAfterPermission = true
        runCatching {
            val intent = Intent(
                Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                Uri.parse("package:${context.packageName}"),
            ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            context.startActivity(intent)
        }.onFailure {
            pendingAutoResumeAfterPermission = false
            _downloadState.value = UpdateDownloadState.Error("Couldn't open install permission settings.")
        }
    }

    private fun startDownload(appContext: Context) {
        val info = _updateInfo.value ?: return
        val apkUrl = info.apkUrl
        if (!apkUrl.startsWith("https://", ignoreCase = true)) {
            _downloadState.value = UpdateDownloadState.Error("Update download URL is invalid.")
            return
        }

        activeDownloadJob?.cancel()
        runCatching { activeDownloadCall?.cancel() }

        _downloadState.value = UpdateDownloadState.Downloading(
            progress = 0f,
            downloadedMb = 0f,
            totalMb = 0f,
        )

        activeDownloadJob = scope.launch {
            val dir = File(appContext.cacheDir, UPDATE_DIR).apply { mkdirs() }
            val apkFile = File(dir, UPDATE_APK_NAME)
            // Always remove any older cached APK first.
            runCatching { if (apkFile.exists()) apkFile.delete() }

            try {
                val request = Request.Builder().url(apkUrl).get().build()
                val call = downloadClient.newCall(request)
                activeDownloadCall = call

                call.execute().use { resp ->
                    if (!resp.isSuccessful) {
                        throw IllegalStateException("Download failed (HTTP ${resp.code}).")
                    }
                    if (!resp.request.url.isHttps) {
                        throw IllegalStateException("Download redirected to an insecure link.")
                    }
                    val body = resp.body ?: throw IllegalStateException("Empty download response.")
                    val totalBytes = body.contentLength()
                    if (totalBytes > MAX_APK_BYTES) {
                        throw IllegalStateException("Update file exceeds maximum allowed size.")
                    }

                    var downloadedBytes = 0L
                    var lastEmitMs = 0L
                    var lastPct = -1

                    body.byteStream().use { input ->
                        apkFile.outputStream().buffered().use { output ->
                            val buffer = ByteArray(64 * 1024)
                            while (true) {
                                val read = input.read(buffer)
                                if (read < 0) break
                                downloadedBytes += read
                                if (downloadedBytes > MAX_APK_BYTES) {
                                    throw IllegalStateException("Update file exceeds maximum allowed size.")
                                }
                                output.write(buffer, 0, read)

                                val now = System.currentTimeMillis()
                                val pct = if (totalBytes > 0L) {
                                    ((downloadedBytes * 100L) / totalBytes).toInt().coerceIn(0, 100)
                                } else {
                                    -1
                                }
                                if ((pct != lastPct && pct % 1 == 0) || now - lastEmitMs >= 140L) {
                                    lastEmitMs = now
                                    lastPct = pct
                                    val dlMb = downloadedBytes / (1024f * 1024f)
                                    val totMb = if (totalBytes > 0L) totalBytes / (1024f * 1024f) else 0f
                                    val prog = if (totalBytes > 0L) (downloadedBytes.toFloat() / totalBytes.toFloat()).coerceIn(0f, 1f) else 0f
                                    _downloadState.value = UpdateDownloadState.Downloading(
                                        progress = prog,
                                        downloadedMb = dlMb,
                                        totalMb = totMb,
                                    )
                                }
                            }
                        }
                    }

                    if (downloadedBytes <= 0L) {
                        throw IllegalStateException("Downloaded update file was empty.")
                    }
                }

                cachedApkVersionCode = info.latestVersionCode
                _downloadState.value = UpdateDownloadState.ReadyToInstall
                withContext(Dispatchers.Main) {
                    launchInstaller(appContext, apkFile)
                }
            } catch (ce: CancellationException) {
                runCatching { apkFile.delete() }
                throw ce
            } catch (err: Throwable) {
                runCatching { apkFile.delete() }
                _downloadState.value = UpdateDownloadState.Error(
                    err.message?.takeIf { it.isNotBlank() } ?: "Couldn't download update. Try again.",
                )
            } finally {
                activeDownloadCall = null
            }
        }
    }

    private fun launchInstaller(context: Context, apkFile: File) {
        runCatching {
            val contentUri = FileProvider.getUriForFile(
                context,
                "${context.packageName}.fileprovider",
                apkFile,
            )
            val intent = Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(contentUri, "application/vnd.android.package-archive")
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(intent)
        }.onFailure { err ->
            _downloadState.value = UpdateDownloadState.Error(
                err.message?.takeIf { it.isNotBlank() } ?: "Couldn't open Android installer.",
            )
        }
    }

    private fun updateApkFile(context: Context): File =
        File(File(context.cacheDir, UPDATE_DIR), UPDATE_APK_NAME)

    private fun parseVersionJson(json: JSONObject): AppUpdateInfo {
        fun parseStringArray(arr: JSONArray?): List<String> = buildList {
            if (arr == null) return@buildList
            for (i in 0 until arr.length()) {
                val item = arr.optString(i).trim()
                if (item.isNotEmpty()) add(item)
            }
        }
        val notes = parseStringArray(json.optJSONArray("release_notes"))
        val whatsNew = parseStringArray(json.optJSONArray("whats_new")).ifEmpty { notes }
        return AppUpdateInfo(
            latestVersionCode = json.optInt("latest_version_code", 0),
            latestVersionName = json.optString("latest_version_name", "").trim(),
            minSupportedVersionCode = json.optInt("min_supported_version_code", 0),
            forceUpdate = json.optBoolean("force_update", false),
            apkUrl = json.optString("apk_url", "").trim(),
            whatsNew = whatsNew,
            releaseNotes = notes.ifEmpty { whatsNew },
        )
    }
}
