package com.mimore.app.updates

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.content.pm.PackageManager
import android.provider.Settings
import androidx.core.content.FileProvider
import com.google.android.play.core.appupdate.AppUpdateManagerFactory
import com.google.android.play.core.appupdate.AppUpdateOptions
import com.google.android.play.core.install.InstallStateUpdatedListener
import com.google.android.play.core.install.model.AppUpdateType
import com.google.android.play.core.install.model.InstallStatus
import com.google.android.play.core.install.model.UpdateAvailability
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.io.File
import java.security.MessageDigest
import java.util.Locale
import java.util.concurrent.TimeUnit

data class MimoreUpdate(
    val latestVersionCode: Int,
    val latestVersionName: String,
    val minimumSupportedVersionCode: Int,
    val forceUpdate: Boolean,
    val releaseNotes: String,
    val downloadUrl: String?,
    val downloadSha256: String?,
    val playStoreUrl: String?,
    val distribution: String,
)

sealed interface MimoreInstallResult {
    data object Started : MimoreInstallResult
    data object PermissionRequired : MimoreInstallResult
}

object MimoreUpdateManager {
    private const val PACKAGE_NAME = "com.mimore.app"
    private const val MAX_APK_BYTES = 250L * 1024L * 1024L

    private val http = com.mimore.app.brain.OkHttpTransport.sharedClient.newBuilder()
        .readTimeout(90, TimeUnit.SECONDS)
        .callTimeout(0, TimeUnit.MILLISECONDS)
        .followRedirects(true)
        .build()

    fun distributionFor(context: Context): String {
        val installer = runCatching {
            context.packageManager.getInstallSourceInfo(context.packageName).installingPackageName
        }.getOrNull()
        return if (installer == "com.android.vending") "play" else "direct"
    }

    suspend fun check(
        context: Context,
        backendBaseUrl: String,
    ): MimoreUpdate? = withContext(Dispatchers.IO) {
        val base = backendBaseUrl.trim().trimEnd('/')
        if (!base.startsWith("https://", ignoreCase = true)) return@withContext null

        val distribution = distributionFor(context)
        val url = "$base/v1/app/update?versionCode=${com.mimore.app.BuildConfig.VERSION_CODE}&distribution=$distribution"
        val request = Request.Builder().url(url).get().header("Accept", "application/json").build()
        http.newCall(request).execute().use { response ->
            if (!response.isSuccessful) return@withContext null
            val json = JSONObject(response.body?.string().orEmpty())
            if (!json.optBoolean("ok", false) || !json.optBoolean("update_available", false)) {
                return@withContext null
            }
            val latest = json.optInt("latest_version_code", 0)
            if (latest <= com.mimore.app.BuildConfig.VERSION_CODE) return@withContext null
            MimoreUpdate(
                latestVersionCode = latest,
                latestVersionName = json.optString("latest_version_name"),
                minimumSupportedVersionCode = json.optInt("minimum_supported_version_code", 1),
                forceUpdate = json.optBoolean("force_update", false),
                releaseNotes = json.optString("release_notes"),
                downloadUrl = json.optString("download_url").takeIf { it.startsWith("https://", true) },
                downloadSha256 = json.optString("download_sha256").lowercase(Locale.ROOT)
                    .takeIf { it.matches(Regex("[a-f0-9]{64}")) },
                playStoreUrl = json.optString("play_store_url").takeIf { it.startsWith("https://", true) },
                distribution = distribution,
            )
        }
    }

    fun startPlayUpdate(activity: Activity, force: Boolean, fallbackUrl: String?) {
        val manager = AppUpdateManagerFactory.create(activity)
        lateinit var installListener: InstallStateUpdatedListener
        installListener = InstallStateUpdatedListener { state ->
            if (state.installStatus() == InstallStatus.DOWNLOADED) {
                manager.completeUpdate().addOnCompleteListener {
                    manager.unregisterListener(installListener)
                }
            }
        }
        manager.registerListener(installListener)
        manager.appUpdateInfo
            .addOnSuccessListener { info ->
                if (info.updateAvailability() != UpdateAvailability.UPDATE_AVAILABLE) {
                    openPlayListing(activity, fallbackUrl)
                    return@addOnSuccessListener
                }
                val preferredType = if (force) AppUpdateType.IMMEDIATE else AppUpdateType.FLEXIBLE
                val selectedType = when {
                    info.isUpdateTypeAllowed(preferredType) -> preferredType
                    info.isUpdateTypeAllowed(AppUpdateType.IMMEDIATE) -> AppUpdateType.IMMEDIATE
                    info.isUpdateTypeAllowed(AppUpdateType.FLEXIBLE) -> AppUpdateType.FLEXIBLE
                    else -> {
                        openPlayListing(activity, fallbackUrl)
                        return@addOnSuccessListener
                    }
                }
                runCatching {
                    manager.startUpdateFlowForResult(info, activity, AppUpdateOptions.newBuilder(selectedType).build(), 4107)
                }.onFailure {
                    openPlayListing(activity, fallbackUrl)
                }
            }
            .addOnFailureListener { openPlayListing(activity, fallbackUrl) }
    }

    private fun openPlayListing(activity: Activity, fallbackUrl: String?) {
        val uri = Uri.parse(
            fallbackUrl ?: "https://play.google.com/store/apps/details?id=$PACKAGE_NAME",
        )
        runCatching {
            activity.startActivity(Intent(Intent.ACTION_VIEW, uri))
        }
    }

    suspend fun downloadAndInstall(
        context: Context,
        update: MimoreUpdate,
    ): MimoreInstallResult = withContext(Dispatchers.IO) {
        val url = update.downloadUrl
            ?: throw IllegalStateException("The direct APK download is not configured.")
        val expectedHash = update.downloadSha256
            ?: throw IllegalStateException("The release is missing its SHA-256 checksum. Update is blocked for safety.")
        val parsedUrl = Uri.parse(url)
        require(parsedUrl.scheme == "https") { "Update downloads must use HTTPS." }

        val folder = File(context.cacheDir, "updates").apply { mkdirs() }
        val apkFile = File(folder, "mimore-${update.latestVersionCode}.apk")
        val request = Request.Builder().url(url).get().build()
        http.newCall(request).execute().use { response ->
            if (!response.isSuccessful) throw IllegalStateException("APK download failed (HTTP ${response.code}).")
            if (!response.request.url.isHttps) throw IllegalStateException("The APK server redirected to an insecure URL.")
            val body = response.body ?: throw IllegalStateException("The APK download was empty.")
            if (body.contentLength() > MAX_APK_BYTES) throw IllegalStateException("The APK is larger than the allowed download size.")
            val digest = MessageDigest.getInstance("SHA-256")
            body.byteStream().use { input ->
                apkFile.outputStream().buffered().use { output ->
                    val buffer = ByteArray(64 * 1024)
                    var total = 0L
                    while (true) {
                        val count = input.read(buffer)
                        if (count < 0) break
                        total += count
                        if (total > MAX_APK_BYTES) throw IllegalStateException("The APK is larger than the allowed download size.")
                        digest.update(buffer, 0, count)
                        output.write(buffer, 0, count)
                    }
                }
            }
            val actualHash = digest.digest().joinToString("") { "%02x".format(it) }
            if (!actualHash.equals(expectedHash, ignoreCase = true)) {
                apkFile.delete()
                throw IllegalStateException("APK integrity verification failed. The update was not installed.")
            }
        }

        if (android.os.Build.VERSION.SDK_INT >= 26 &&
            !context.packageManager.canRequestPackageInstalls()
        ) {
            val settingsIntent = Intent(
                Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                Uri.parse("package:${context.packageName}"),
            ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            context.startActivity(settingsIntent)
            return@withContext MimoreInstallResult.PermissionRequired
        }

        val contentUri = FileProvider.getUriForFile(
            context,
            "${context.packageName}.fileprovider",
            apkFile,
        )
        val installIntent = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(contentUri, "application/vnd.android.package-archive")
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        context.startActivity(installIntent)
        MimoreInstallResult.Started
    }
}
