package com.mimore.app.desk

import android.content.Context
import android.webkit.CookieManager
import android.webkit.WebStorage
import com.mimore.app.data.auth.SessionManager
import com.mimore.app.web.MimoreWebViewController
import dagger.hilt.android.qualifiers.ApplicationContext
import java.util.concurrent.ConcurrentHashMap
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Lifecycle-safe manager retaining active MimoreWebViewController instances keyed by tabId
 * so LazyColumn scrolling/recomposition never recreates or reloads inline browser previews.
 */
@Singleton
class DeskWebViewManager @Inject constructor(
    @ApplicationContext private val context: Context,
    private val sessionManager: SessionManager,
) {
    private val controllers = ConcurrentHashMap<Long, MimoreWebViewController>()

    init {
        sessionManager.registerClearStateHook {
            destroyAllAndClearCookies()
        }
    }

    fun getOrCreate(tabId: Long): MimoreWebViewController =
        controllers.getOrPut(tabId) {
            MimoreWebViewController(context).apply {
                adBlockEnabled = true
                blockExternalSchemes = true
            }
        }

    fun getExisting(tabId: Long): MimoreWebViewController? = controllers[tabId]

    fun releaseTab(tabId: Long) {
        controllers.remove(tabId)?.destroy()
    }

    fun destroyAllAndClearCookies() {
        val snapshot = controllers.values.toList()
        controllers.clear()
        snapshot.forEach { runCatching { it.destroy() } }
        runCatching {
            CookieManager.getInstance().removeAllCookies(null)
            CookieManager.getInstance().flush()
            WebStorage.getInstance().deleteAllData()
        }
    }
}
