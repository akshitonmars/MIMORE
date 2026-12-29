package com.mimore.app.desk

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle

/**
 * Opens Desk visited pages, sources, and login/CAPTCHA handoff URLs cleanly
 * in a Chrome Custom Tab (falling back to the default external browser)
 * without adding an extra androidx.browser dependency or embedded WebView.
 */
object DeskExternalBrowser {
    private const val EXTRA_CUSTOM_TABS_SESSION = "android.support.customtabs.extra.SESSION"
    private const val EXTRA_CUSTOM_TABS_TOOLBAR_COLOR = "android.support.customtabs.extra.TOOLBAR_COLOR"
    private const val EXTRA_CUSTOM_TABS_TITLE_VISIBILITY = "android.support.customtabs.extra.TITLE_VISIBILITY"
    private const val EXTRA_CUSTOM_TABS_SHARE_MENU = "android.support.customtabs.extra.SHARE_MENU_ITEM"
    private const val TITLE_VISIBLE = 1

    fun openUrl(context: Context, rawUrl: String, toolbarColorArgb: Int? = null): Boolean {
        val clean = rawUrl.trim()
        if (!clean.startsWith("http://", ignoreCase = true) && !clean.startsWith("https://", ignoreCase = true)) {
            return false
        }
        val uri = runCatching { Uri.parse(clean) }.getOrNull() ?: return false

        val customTabIntent = Intent(Intent.ACTION_VIEW, uri).apply {
            addCategory(Intent.CATEGORY_BROWSABLE)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            val extras = Bundle().apply {
                putBinder(EXTRA_CUSTOM_TABS_SESSION, null)
                if (toolbarColorArgb != null) {
                    putInt(EXTRA_CUSTOM_TABS_TOOLBAR_COLOR, toolbarColorArgb)
                }
                putInt(EXTRA_CUSTOM_TABS_TITLE_VISIBILITY, TITLE_VISIBLE)
                putBoolean(EXTRA_CUSTOM_TABS_SHARE_MENU, true)
            }
            putExtras(extras)
        }

        if (runCatching { context.startActivity(customTabIntent) }.isSuccess) {
            return true
        }

        val fallback = Intent(Intent.ACTION_VIEW, uri).apply {
            addCategory(Intent.CATEGORY_BROWSABLE)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        return runCatching { context.startActivity(fallback) }.isSuccess
    }
}
