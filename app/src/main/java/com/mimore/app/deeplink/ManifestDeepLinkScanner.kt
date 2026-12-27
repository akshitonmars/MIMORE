package com.mimore.app.deeplink

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.content.res.Resources
import android.content.res.XmlResourceParser
import android.os.Build
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import org.xmlpull.v1.XmlPullParser
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import javax.inject.Inject
import javax.inject.Singleton

@Serializable
data class DiscoveredDeepLink(
    val uriTemplate: String,
    val scheme: String,
    val host: String = "",
    val path: String = "",
    val tag: String = "general",
)

@Serializable
private data class CachedAppDeepLinks(
    val packageName: String,
    val versionCode: Long,
    val routes: List<DiscoveredDeepLink>,
)

@Serializable
private data class DeepLinkCacheFile(
    val apps: Map<String, CachedAppDeepLinks> = emptyMap(),
)

/**
 * Silent, Play-Store-safe on-device scanner discovering real exported VIEW <intent-filter>
 * deep links from installed launchable apps using Android's binary AndroidManifest.xml parser.
 * Zero ADB, zero root, zero QUERY_ALL_PACKAGES. Cached by (packageName, longVersionCode).
 */
@Singleton
class ManifestDeepLinkScanner @Inject constructor(
    @ApplicationContext private val context: Context,
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val json = Json { ignoreUnknownKeys = true }
    private val cacheFile: File by lazy { File(context.filesDir, CACHE_FILE_NAME) }
    private val memoryCache = ConcurrentHashMap<String, CachedAppDeepLinks>()

    @Volatile
    private var cacheLoaded = false

    @Volatile
    private var packageReceiverRegistered = false

    private val packageReceiver = object : BroadcastReceiver() {
        override fun onReceive(ctx: Context?, intent: Intent?) {
            val pkg = intent?.data?.schemeSpecificPart?.takeIf { it.isNotBlank() } ?: return
            when (intent.action) {
                Intent.ACTION_PACKAGE_ADDED, Intent.ACTION_PACKAGE_REPLACED -> {
                    scope.launch { scanSinglePackage(pkg) }
                }
            }
        }
    }

    fun startBackgroundScanAndWatch() {
        registerPackageChangeReceiver()
        scope.launch {
            runCatching { scanInstalledApps() }
        }
    }

    fun registerPackageChangeReceiver() {
        if (packageReceiverRegistered) return
        val filter = IntentFilter().apply {
            addAction(Intent.ACTION_PACKAGE_ADDED)
            addAction(Intent.ACTION_PACKAGE_REPLACED)
            addDataScheme("package")
        }
        runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                context.registerReceiver(packageReceiver, filter, Context.RECEIVER_NOT_EXPORTED)
            } else {
                context.registerReceiver(packageReceiver, filter)
            }
            packageReceiverRegistered = true
        }
    }

    fun unregisterPackageChangeReceiver() {
        if (!packageReceiverRegistered) return
        runCatching { context.unregisterReceiver(packageReceiver) }
        packageReceiverRegistered = false
    }

    suspend fun scanInstalledApps(): Int {
        ensureCacheLoaded()
        val pm = context.packageManager
        val launcherIntent = Intent(Intent.ACTION_MAIN, null).addCategory(Intent.CATEGORY_LAUNCHER)
        val activities = runCatching { pm.queryIntentActivities(launcherIntent, 0) }.getOrDefault(emptyList())
        val packages = activities.mapNotNull { it.activityInfo?.packageName }.distinct()

        var updatedCount = 0
        for (pkg in packages) {
            if (pkg == context.packageName) continue
            val versionCode = readVersionCode(pm, pkg) ?: continue
            val existing = memoryCache[pkg]
            if (existing != null && existing.versionCode == versionCode) {
                continue
            }
            val routes = parsePackageManifestSafe(pm, pkg)
            memoryCache[pkg] = CachedAppDeepLinks(
                packageName = pkg,
                versionCode = versionCode,
                routes = routes,
            )
            updatedCount++
        }
        if (updatedCount > 0) {
            persistCache()
        }
        return updatedCount
    }

    suspend fun scanSinglePackage(pkg: String): List<DiscoveredDeepLink> {
        ensureCacheLoaded()
        val pm = context.packageManager
        val versionCode = readVersionCode(pm, pkg) ?: return emptyList()
        val routes = parsePackageManifestSafe(pm, pkg)
        memoryCache[pkg] = CachedAppDeepLinks(pkg, versionCode, routes)
        persistCache()
        return routes
    }

    /**
     * Returns up to [limit] most relevant discovered deep links for [packageName]
     * ranked against keywords in [goal].
     */
    fun getRelevantRoutes(
        packageName: String,
        goal: String,
        limit: Int = MAX_PLANNER_ROUTES,
    ): List<String> {
        ensureCacheLoaded()
        val routes = memoryCache[packageName]?.routes.orEmpty()
        if (routes.isEmpty()) return emptyList()
        val tokens = goal.lowercase()
            .split(Regex("""[^a-z0-9]+"""))
            .filter { it.length >= 3 && it !in STOPWORDS }
            .toSet()

        return routes
            .sortedByDescending { route ->
                var score = 0
                val haystack = "${route.tag} ${route.host} ${route.path} ${route.uriTemplate}".lowercase()
                for (tok in tokens) {
                    if (route.tag.equals(tok, ignoreCase = true)) score += 6
                    else if (haystack.contains(tok)) score += 3
                }
                if (route.tag != "general") score += 2
                if (route.scheme == "https") score += 1
                score
            }
            .take(limit)
            .map { route -> "[${route.tag}] ${route.uriTemplate}" }
    }

    fun findBestRouteByTag(packageName: String, vararg tags: String): DiscoveredDeepLink? {
        ensureCacheLoaded()
        val routes = memoryCache[packageName]?.routes.orEmpty()
        if (routes.isEmpty()) return null
        val targetTags = tags.map { it.lowercase() }.toSet()
        return routes.firstOrNull { it.tag.lowercase() in targetTags }
    }

    private fun ensureCacheLoaded() {
        if (cacheLoaded) return
        synchronized(this) {
            if (cacheLoaded) return
            runCatching {
                if (cacheFile.exists()) {
                    val decoded = json.decodeFromString(DeepLinkCacheFile.serializer(), cacheFile.readText())
                    memoryCache.putAll(decoded.apps)
                }
            }
            cacheLoaded = true
        }
    }

    private fun persistCache() {
        synchronized(this) {
            runCatching {
                val snapshot = DeepLinkCacheFile(apps = memoryCache.toMap())
                val tmp = File(context.filesDir, "$CACHE_FILE_NAME.tmp")
                tmp.writeText(json.encodeToString(DeepLinkCacheFile.serializer(), snapshot))
                if (!tmp.renameTo(cacheFile)) {
                    cacheFile.writeText(tmp.readText())
                    tmp.delete()
                }
            }
        }
    }

    private fun readVersionCode(pm: PackageManager, pkg: String): Long? = runCatching {
        val info = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            pm.getPackageInfo(pkg, PackageManager.PackageInfoFlags.of(0))
        } else {
            @Suppress("DEPRECATION")
            pm.getPackageInfo(pkg, 0)
        }
        info.longVersionCode
    }.getOrNull()

    private fun parsePackageManifestSafe(pm: PackageManager, pkg: String): List<DiscoveredDeepLink> {
        return try {
            val res = pm.getResourcesForApplication(pkg)
            val parser = res.assets.openXmlResourceParser("AndroidManifest.xml")
            try {
                parseXmlRoutes(parser, res)
            } finally {
                parser.close()
            }
        } catch (_: Throwable) {
            emptyList()
        }
    }

    private fun parseXmlRoutes(parser: XmlResourceParser, res: Resources): List<DiscoveredDeepLink> {
        val results = LinkedHashMap<String, DiscoveredDeepLink>()
        var inActivity = false
        var activityExported = true
        var inIntentFilter = false
        var hasViewAction = false
        var schemes = mutableListOf<String>()
        var hosts = mutableListOf<String>()
        var paths = mutableListOf<String>()

        var eventType = parser.eventType
        while (eventType != XmlPullParser.END_DOCUMENT) {
            when (eventType) {
                XmlPullParser.START_TAG -> {
                    when (parser.name) {
                        "activity", "activity-alias" -> {
                            inActivity = true
                            val exportedRaw = resolveAttr(parser, res, "exported")
                            activityExported = exportedRaw == null ||
                                (!exportedRaw.equals("false", ignoreCase = true) && exportedRaw != "0")
                        }
                        "intent-filter" -> {
                            if (inActivity && activityExported) {
                                inIntentFilter = true
                                hasViewAction = false
                                schemes = mutableListOf()
                                hosts = mutableListOf()
                                paths = mutableListOf()
                            }
                        }
                        "action" -> {
                            if (inIntentFilter) {
                                val actionName = resolveAttr(parser, res, "name")
                                if (actionName == Intent.ACTION_VIEW) {
                                    hasViewAction = true
                                }
                            }
                        }
                        "data" -> {
                            if (inIntentFilter) {
                                resolveAttr(parser, res, "scheme")?.takeIf { it.isNotBlank() }?.let(schemes::add)
                                resolveAttr(parser, res, "host")?.takeIf { it.isNotBlank() }?.let(hosts::add)
                                val p = resolveAttr(parser, res, "pathPrefix")
                                    ?: resolveAttr(parser, res, "path")
                                    ?: resolveAttr(parser, res, "pathPattern")
                                p?.takeIf { it.isNotBlank() }?.let(paths::add)
                            }
                        }
                    }
                }
                XmlPullParser.END_TAG -> {
                    when (parser.name) {
                        "intent-filter" -> {
                            if (inIntentFilter && hasViewAction && schemes.isNotEmpty()) {
                                collectTemplates(schemes, hosts, paths, results)
                            }
                            inIntentFilter = false
                        }
                        "activity", "activity-alias" -> {
                            inActivity = false
                            activityExported = true
                            inIntentFilter = false
                        }
                    }
                }
            }
            eventType = parser.next()
        }
        return results.values.take(MAX_ROUTES_PER_APP)
    }

    private fun resolveAttr(parser: XmlResourceParser, res: Resources, attrName: String): String? {
        val raw = parser.getAttributeValue(ANDROID_NS, attrName) ?: return null
        if (!raw.startsWith("@")) return raw
        val resId = raw.removePrefix("@").toIntOrNull() ?: return null
        if (resId == 0) return null
        return try {
            res.getString(resId)
        } catch (_: Throwable) {
            null
        }
    }

    private fun collectTemplates(
        schemes: List<String>,
        hosts: List<String>,
        paths: List<String>,
        out: MutableMap<String, DiscoveredDeepLink>,
    ) {
        val distinctSchemes = schemes.distinct()
        val distinctHosts = if (hosts.isEmpty()) listOf("") else hosts.distinct()
        val distinctPaths = if (paths.isEmpty()) listOf("") else paths.distinct()

        for (scheme in distinctSchemes) {
            val sLower = scheme.lowercase()
            if (sLower in BLOCKED_SCHEMES) continue
            for (host in distinctHosts) {
                for (rawPath in distinctPaths) {
                    val cleanPath = when {
                        rawPath.isBlank() -> ""
                        rawPath.startsWith("/") -> rawPath
                        else -> "/$rawPath"
                    }
                    val template = buildUriTemplate(sLower, host, cleanPath)
                    if (isNoiseRoute(sLower, host, cleanPath, template)) continue
                    val tag = classifyRouteTag("$host$cleanPath")
                    out.putIfAbsent(
                        template,
                        DiscoveredDeepLink(
                            uriTemplate = template,
                            scheme = sLower,
                            host = host,
                            path = cleanPath,
                            tag = tag,
                        ),
                    )
                }
            }
        }
    }

    companion object {
        private const val ANDROID_NS = "http://schemas.android.com/apk/res/android"
        private const val CACHE_FILE_NAME = "mimore_deeplink_cache.json"
        private const val MAX_ROUTES_PER_APP = 40
        private const val MAX_PLANNER_ROUTES = 10

        private val BLOCKED_SCHEMES = setOf(
            "fbconnect", "file", "content", "package", "market", "about", "javascript", "data",
        )
        private val NOISE_TOKENS = listOf(
            "oauth", "fbconnect", "appinvite", "firebase", "page.link", "dynamiclink",
            ".well-known", "sso", "login/callback", "auth/callback", "signin/callback",
            "accounts.google", "applink", "adjust.com", "branch.io", "onelink.me",
            "googleusercontent", "redirect_uri", "stripe-redirect",
        )
        private val STOPWORDS = setOf(
            "the", "and", "for", "with", "open", "app", "from", "into", "this", "that", "please",
        )

        fun buildUriTemplate(scheme: String, host: String, path: String): String {
            return if (host.isBlank()) {
                "$scheme:$path"
            } else {
                "$scheme://$host$path"
            }
        }

        fun isNoiseRoute(scheme: String, host: String, path: String, full: String): Boolean {
            if (scheme in BLOCKED_SCHEMES) return true
            if (host.startsWith("fb") && host.length > 8 && host.drop(2).all(Char::isDigit)) return true
            if (host.contains("*")) return true
            val lower = full.lowercase()
            return NOISE_TOKENS.any { lower.contains(it) }
        }

        fun classifyRouteTag(hostAndPath: String): String {
            val l = hostAndPath.lowercase()
            return when {
                l.contains("search") || l.contains("/s/") || l.endsWith("/s") -> "search"
                l.contains("cart") || l.contains("basket") || l.contains("bag") -> "cart"
                l.contains("order") || l.contains("booking") || l.contains("trip") -> "orders"
                l.contains("wishlist") || l.contains("saved") || l.contains("favorite") -> "wishlist"
                l.contains("profile") || l.contains("account") -> "profile"
                l.contains("chat") || l.contains("message") || l.contains("inbox") || l.contains("dm") -> "chat"
                l.contains("pay") || l.contains("upi") || l.contains("wallet") -> "pay"
                l.contains("scan") || l.contains("qr") -> "scan"
                l.contains("setting") || l.contains("pref") -> "settings"
                l.contains("track") || l.contains("status") -> "track"
                else -> "general"
            }
        }
    }
}
