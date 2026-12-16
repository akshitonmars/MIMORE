package com.mimore.app.voice

import android.app.role.RoleManager
import android.content.Context
import android.content.Intent
import android.provider.Settings
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Checks and launches Android's Default Digital Assistant role (Power button,
 * corner swipe, Bluetooth earbuds) and Extend Unlock shortcuts.
 */
@Singleton
class AssistantRoleHelper @Inject constructor(
    @ApplicationContext private val context: Context,
) {
    private val roleManager: RoleManager?
        get() = context.getSystemService(RoleManager::class.java)

    fun isAssistantRoleAvailable(): Boolean {
        return roleManager?.isRoleAvailable(RoleManager.ROLE_ASSISTANT) == true
    }

    fun isDefaultAssistantHeld(): Boolean {
        val rm = roleManager
        if (rm != null && rm.isRoleAvailable(RoleManager.ROLE_ASSISTANT)) {
            if (rm.isRoleHeld(RoleManager.ROLE_ASSISTANT)) return true
        }
        val secureAssist = Settings.Secure.getString(context.contentResolver, "assistant").orEmpty()
        val voiceService = Settings.Secure.getString(context.contentResolver, "voice_interaction_service").orEmpty()
        return secureAssist.contains(context.packageName) ||
            voiceService.contains(context.packageName) ||
            MimoreVoiceInteractionService.isServiceActive.value
    }

    fun buildSetDefaultAssistantIntent(): Intent {
        val rm = roleManager
        if (rm != null && rm.isRoleAvailable(RoleManager.ROLE_ASSISTANT)) {
            return rm.createRequestRoleIntent(RoleManager.ROLE_ASSISTANT)
        }
        return Intent(Settings.ACTION_VOICE_INPUT_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    }

    fun buildVoiceInputSettingsIntent(): Intent {
        return Intent(Settings.ACTION_VOICE_INPUT_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    }

    fun buildExtendUnlockSettingsIntent(): Intent {
        return Intent(Settings.ACTION_SECURITY_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    }
}
