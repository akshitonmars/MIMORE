package com.mimore.app.perception

import javax.inject.Inject
import javax.inject.Singleton

data class BlockCheckResult(
    val isBlocked: Boolean,
    val packageName: String,
    val reason: String? = null,
)

/**
 * Level 4 Security Guard.
 * Immediately blinds perception and pauses the agent whenever a protected
 * financial, password-manager, or system security screen is in the foreground.
 */
@Singleton
class HardBlockGuard @Inject constructor() {

    private val exactBlockedPackages = setOf(
        // UPI & Wallets
        "com.google.android.apps.nbu.paisa.user", // Google Pay
        "com.phonepe.app",
        "net.one97.paytm",
        "in.org.npci.upiapp", // BHIM
        "com.dreamplug.androidapp", // CRED
        "com.mobikwik_new",
        "com.freecharge.android",
        "com.csam.icici.bank.imobile",
        "com.sbi.lotusintouch", // YONO SBI
        "com.sbi.SBIFreedomPlus",
        "com.snapwork.hdfc",
        "com.axis.mobile",
        "com.msf.kbank.mobile", // Kotak
        "com.paypal.android.p2pmobile",
        "com.revolut.revolut",
        "com.transferwise.android",
        "com.chase.sig.android",
        "com.infonow.bofa",
        "com.wf.wellsfargomobile",
        // Password Managers & Authenticators
        "com.x8bit.bitwarden",
        "com.onepassword.android",
        "com.agilebits.onepassword",
        "com.lastpass.lpandroid",
        "com.dashlane",
        "com.kunzisoft.keepass.free",
        "keepass2android.keepass2android",
        "proton.android.pass",
        "com.google.android.apps.authenticator2",
        "com.authy.authy",
        "com.azure.authenticator",
        "com.duosecurity.duomobile",
        // Android Credential / Biometric UI
        "com.android.credentialmanager",
        "com.google.android.gms.auth.api.credentials",
    )

    private val blockedPackageKeywords = listOf(
        ".banking",
        "mobilebanking",
        "netbanking",
        "bitwarden",
        "1password",
        "keepass",
        "authenticator",
        "biometric",
    )

    private val settingsSecurityKeywords = listOf(
        "biometric",
        "fingerprint",
        "face unlock",
        "screen lock",
        "choose lock",
        "confirm your pin",
        "confirm your pattern",
        "confirm password",
        "device admin",
        "encryption",
        "credential storage",
        "passkeys",
        "password manager",
        "security & privacy",
    )

    fun evaluate(
        packageName: String?,
        screenSignals: List<String> = emptyList(),
        userBlockedPackages: Set<String> = emptySet(),
    ): BlockCheckResult {
        val pkg = packageName?.trim().orEmpty()
        if (pkg.isEmpty()) {
            return BlockCheckResult(isBlocked = false, packageName = "")
        }

        val pkgLower = pkg.lowercase()
        if (pkgLower in exactBlockedPackages || pkg in userBlockedPackages) {
            return BlockCheckResult(
                isBlocked = true,
                packageName = pkg,
                reason = PAUSED_MESSAGE,
            )
        }

        if (blockedPackageKeywords.any { pkgLower.contains(it) }) {
            return BlockCheckResult(
                isBlocked = true,
                packageName = pkg,
                reason = PAUSED_MESSAGE,
            )
        }

        if (isSystemSecurityPackage(pkgLower) && matchesSecurityScreen(screenSignals)) {
            return BlockCheckResult(
                isBlocked = true,
                packageName = pkg,
                reason = PAUSED_MESSAGE,
            )
        }

        return BlockCheckResult(isBlocked = false, packageName = pkg)
    }

    private fun isSystemSecurityPackage(pkgLower: String): Boolean {
        return pkgLower == "com.android.settings" ||
            pkgLower == "com.android.systemui" ||
            pkgLower == "com.google.android.gms" ||
            pkgLower == "com.samsung.android.biometrics.app.setting" ||
            pkgLower == "com.miui.securitycenter"
    }

    private fun matchesSecurityScreen(signals: List<String>): Boolean {
        if (signals.isEmpty()) return false
        val combined = signals.joinToString(" ").lowercase()
        return settingsSecurityKeywords.any { combined.contains(it) }
    }

    companion object {
        const val PAUSED_MESSAGE = "Paused — Protected app"
    }
}
