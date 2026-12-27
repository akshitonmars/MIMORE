package com.mimore.app.tier0

import com.mimore.app.brain.Tier0ActionOutcome
import com.mimore.app.brain.Tier0Gateway
import com.mimore.app.data.prefs.BackendConfigSource
import com.mimore.app.deeplink.DeepLinkRegistry
import com.mimore.app.deeplink.ManifestDeepLinkScanner
import com.mimore.app.perception.HardBlockGuard
import com.mimore.app.security.LocalSecretVault
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class DefaultTier0Gateway @Inject constructor(
    private val intentExecutor: IntentExecutor,
    private val localFileFinder: LocalFileFinder,
    private val hardBlockGuard: HardBlockGuard,
    private val configSource: BackendConfigSource,
    private val tier0Router: Tier0Router,
    private val deepLinkRegistry: DeepLinkRegistry,
    private val manifestDeepLinkScanner: ManifestDeepLinkScanner,
    private val localSecretVault: LocalSecretVault? = null,
) : Tier0Gateway {

    override fun resolvePackageHint(goalOrAppName: String): String? {
        return tier0Router.resolveFuzzyAppPackage(goalOrAppName)
    }

    override fun isAccessibilitySettingEnabled(): Boolean {
        return intentExecutor.isAccessibilityServiceEnabledInSettings()
    }

    override suspend fun openWebsite(url: String): Tier0ActionOutcome {
        val ok = intentExecutor.openWebsite(url)
        return if (ok) Tier0ActionOutcome(true, "Opened $url through the system web handler")
        else Tier0ActionOutcome(false, "Could not open website '$url'")
    }

    override suspend fun launchApp(appNameOrPackage: String): Tier0ActionOutcome {
        val resolvedPkg = if (appNameOrPackage.contains('.') && !appNameOrPackage.contains(' ')) {
            appNameOrPackage.trim()
        } else {
            intentExecutor.resolvePackageFromText(appNameOrPackage)
        }
        if (!resolvedPkg.isNullOrBlank()) {
            val block = hardBlockGuard.evaluate(
                packageName = resolvedPkg,
                userBlockedPackages = configSource.currentConfig().protectedAppPackages,
            )
            if (block.isBlocked) {
                return Tier0ActionOutcome(
                    success = false,
                    detail = "${block.reason ?: HardBlockGuard.PAUSED_MESSAGE}: $resolvedPkg is blocked in Privacy settings.",
                )
            }
        }
        val ok = intentExecutor.launchApp(resolvedPkg ?: appNameOrPackage)
        return if (ok) {
            Tier0ActionOutcome(true, "Launched ${resolvedPkg ?: appNameOrPackage}")
        } else {
            Tier0ActionOutcome(false, "App '$appNameOrPackage' is not installed")
        }
    }

    override fun openPlayStore(appNameOrPackage: String): Tier0ActionOutcome {
        val ok = intentExecutor.openPlayStoreForApp(appNameOrPackage)
        return if (ok) {
            Tier0ActionOutcome(true, "Opened Play Store for '$appNameOrPackage'", launchedPackage = DeepLinkRegistry.PKG_PLAY_STORE)
        } else {
            Tier0ActionOutcome(false, "Could not open Play Store for '$appNameOrPackage'")
        }
    }

    override fun openDeepLink(uri: String, targetPackage: String?): Tier0ActionOutcome {
        if (!targetPackage.isNullOrBlank()) {
            val block = hardBlockGuard.evaluate(
                packageName = targetPackage,
                userBlockedPackages = configSource.currentConfig().protectedAppPackages,
            )
            if (block.isBlocked) {
                return Tier0ActionOutcome(false, "${block.reason ?: HardBlockGuard.PAUSED_MESSAGE}: $targetPackage is blocked in Privacy settings.")
            }
        }
        val resolvedUri = localSecretVault?.resolveForLocalExecution(uri) ?: uri
        val maskedUri = localSecretVault?.maskSecretsInText(uri) ?: uri
        val ok = deepLinkRegistry.launchRawUri(resolvedUri, targetPackage)
        return if (ok) {
            Tier0ActionOutcome(true, "Opened deep link $maskedUri", launchedPackage = targetPackage)
        } else {
            Tier0ActionOutcome(false, "Could not open deep link '$maskedUri'")
        }
    }

    override fun getDiscoveredDeepLinks(packageName: String, goal: String): List<String> {
        if (packageName.isBlank()) return emptyList()
        return manifestDeepLinkScanner.getRelevantRoutes(packageName, goal)
    }

    override suspend fun openSettings(target: String): Tier0ActionOutcome {
        val ok = intentExecutor.openSettingsScreen(target)
        return if (ok) {
            Tier0ActionOutcome(true, "Opened $target settings")
        } else {
            Tier0ActionOutcome(false, "Could not open '$target' settings")
        }
    }

    override suspend fun shareLocalFile(
        keywordOrPath: String,
        targetPackage: String?,
        caption: String?,
    ): Tier0ActionOutcome {
        val pkg = targetPackage ?: "com.whatsapp"
        val block = hardBlockGuard.evaluate(
            packageName = pkg,
            userBlockedPackages = configSource.currentConfig().protectedAppPackages,
        )
        if (block.isBlocked) {
            return Tier0ActionOutcome(false, "${block.reason ?: HardBlockGuard.PAUSED_MESSAGE}: $pkg is blocked in Privacy settings.")
        }
        val pdf = localFileFinder.findBestPdf(keywordOrPath)
            ?: return Tier0ActionOutcome(false, "No local PDF matched '$keywordOrPath'")
        val shared = intentExecutor.launchSharePdf(
            pdfUri = pdf.uri,
            targetPackage = pkg,
            caption = caption,
        )
        return if (shared) {
            Tier0ActionOutcome(true, "Launched share intent for ${pdf.displayName}")
        } else {
            Tier0ActionOutcome(false, "Failed to share ${pdf.displayName}")
        }
    }

    override suspend fun tryNativeShortcut(goal: String): Tier0ActionOutcome? {
        return tier0Router.tryResolve(goal)
    }

    override fun tryHeadStart(goal: String): Tier0ActionOutcome? {
        return tier0Router.tryHeadStart(goal)
    }
}
