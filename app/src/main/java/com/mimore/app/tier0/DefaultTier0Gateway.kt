package com.mimore.app.tier0

import com.mimore.app.brain.Tier0ActionOutcome
import com.mimore.app.brain.Tier0Gateway
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class DefaultTier0Gateway @Inject constructor(
    private val intentExecutor: IntentExecutor,
    private val localFileFinder: LocalFileFinder,
) : Tier0Gateway {

    override fun resolvePackageHint(goalOrAppName: String): String? {
        return intentExecutor.resolvePackageFromText(goalOrAppName)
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
        val ok = intentExecutor.launchApp(appNameOrPackage)
        return if (ok) {
            Tier0ActionOutcome(true, "Launched $appNameOrPackage")
        } else {
            Tier0ActionOutcome(false, "Could not launch '$appNameOrPackage'")
        }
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
        val pdf = localFileFinder.findBestPdf(keywordOrPath)
            ?: return Tier0ActionOutcome(false, "No local PDF matched '$keywordOrPath'")
        val shared = intentExecutor.launchSharePdf(
            pdfUri = pdf.uri,
            targetPackage = targetPackage ?: "com.whatsapp",
            caption = caption,
        )
        return if (shared) {
            Tier0ActionOutcome(true, "Launched share intent for ${pdf.displayName}")
        } else {
            Tier0ActionOutcome(false, "Failed to share ${pdf.displayName}")
        }
    }
}
