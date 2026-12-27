package com.mimore.app.deeplink

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.AlarmClock
import android.provider.CalendarContract
import android.provider.MediaStore
import android.provider.Settings
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton

data class DeepLinkSpec(
    val uri: String,
    val targetPackage: String? = null,
    val action: String = Intent.ACTION_VIEW,
    val mimeType: String? = null,
    val extraText: String? = null,
    val isHeadStart: Boolean = false,
    val description: String = "",
    val fallbackPackage: String? = targetPackage,
)

/**
 * Curated deterministic Tier 0 deep-link registry covering Maps, Play Store (top 40 apps),
 * YouTube/Music/Spotify, WhatsApp/Telegram/Gmail/SMS/Dialer, Amazon/Flipkart/Blinkit/Zepto/
 * Zomato/Swiggy, Instagram/X/LinkedIn, India UPI (always confirmation-gated), Google Workspace,
 * and Android OS native settings/panels.
 */
@Singleton
class DeepLinkRegistry @Inject constructor(
    @ApplicationContext private val context: Context,
) {
    /**
     * Resolves a human app name to its canonical package ID from the top-40 catalog.
     */
    fun lookupKnownPackage(appName: String): String? {
        val key = appName.trim().lowercase()
        if (key.isEmpty()) return null
        KNOWN_PACKAGES[key]?.let { return it }
        return KNOWN_PACKAGES.entries.firstOrNull { (k, _) ->
            k.length >= 3 && Regex("""\b${Regex.escape(k)}\b""").containsMatchIn(key)
        }?.value
    }

    /**
     * Safe deep-link launcher: validates with resolveActivity when a package is specified,
     * prevents Chrome interception via setPackage, catches ActivityNotFound/SecurityException,
     * and falls back cleanly to normal launcher intent when appropriate.
     */
    fun launch(spec: DeepLinkSpec, fallbackToApp: Boolean = true): Boolean {
        val intent = Intent(spec.action).apply {
            if (spec.uri.isNotBlank()) {
                data = Uri.parse(spec.uri)
            }
            if (!spec.mimeType.isNullOrBlank()) {
                type = spec.mimeType
            }
            if (!spec.extraText.isNullOrBlank()) {
                putExtra(Intent.EXTRA_TEXT, spec.extraText)
            }
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            spec.targetPackage?.takeIf { it.isNotBlank() }?.let(::setPackage)
        }

        val pm = context.packageManager
        val canResolve = if (spec.targetPackage != null) {
            runCatching { intent.resolveActivity(pm) != null }.getOrDefault(false)
        } else {
            runCatching { intent.resolveActivity(pm) != null }.getOrDefault(true)
        }

        if (canResolve) {
            val launched = try {
                context.startActivity(intent)
                true
            } catch (_: ActivityNotFoundException) {
                false
            } catch (_: SecurityException) {
                false
            } catch (_: Throwable) {
                false
            }
            if (launched) return true
        }

        val fallbackPkg = spec.fallbackPackage
        if (fallbackToApp && !fallbackPkg.isNullOrBlank()) {
            val launchIntent = pm.getLaunchIntentForPackage(fallbackPkg)?.apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED)
            } ?: return false
            return runCatching { context.startActivity(launchIntent); true }.getOrDefault(false)
        }
        return false
    }

    fun launchRawUri(uriString: String, targetPackage: String? = null): Boolean {
        val trimmed = uriString.trim()
        if (trimmed.isEmpty()) return false
        return launch(
            DeepLinkSpec(
                uri = trimmed,
                targetPackage = targetPackage?.takeIf { it.isNotBlank() },
                description = "deep_link:$trimmed",
                fallbackPackage = targetPackage?.takeIf { it.isNotBlank() },
            ),
            fallbackToApp = !targetPackage.isNullOrBlank(),
        )
    }

    // --- 1. Google Maps ---
    fun mapsNavigation(
        destination: String,
        origin: String? = null,
        waypoints: List<String> = emptyList(),
        mode: String = "d",
        avoidTolls: Boolean = false,
    ): DeepLinkSpec {
        val encDest = Uri.encode(destination.trim())
        val travelMode = when (mode.lowercase()) {
            "w", "walking", "walk" -> "walking"
            "b", "bicycling", "bike", "cycling" -> "bicycling"
            "l", "transit", "train", "bus" -> "transit"
            else -> "driving"
        }
        val uri = if (!origin.isNullOrBlank() || waypoints.isNotEmpty() || avoidTolls) {
            buildString {
                append("https://www.google.com/maps/dir/?api=1")
                if (!origin.isNullOrBlank()) append("&origin=").append(Uri.encode(origin.trim()))
                append("&destination=").append(encDest)
                if (waypoints.isNotEmpty()) append("&waypoints=").append(Uri.encode(waypoints.joinToString("|")))
                append("&travelmode=").append(travelMode)
                if (avoidTolls) append("&avoid=tolls")
                append("&dir_action=navigate")
            }
        } else {
            val navMode = when (travelMode) {
                "walking" -> "w"
                "bicycling" -> "b"
                "transit" -> "l"
                else -> "d"
            }
            "google.navigation:q=$encDest&mode=$navMode"
        }
        return DeepLinkSpec(uri, PKG_MAPS, description = "Directions to $destination")
    }

    fun mapsSearch(query: String): DeepLinkSpec = DeepLinkSpec(
        uri = "https://www.google.com/maps/search/?api=1&query=${Uri.encode(query.trim())}",
        targetPackage = PKG_MAPS,
        description = "Maps search: $query",
    )

    fun mapsLayer(lat: Double, lng: Double, layer: String = "traffic", zoom: Int = 15): DeepLinkSpec {
        val safeLayer = layer.lowercase().takeIf { it in setOf("traffic", "transit", "bicycling") } ?: "traffic"
        return DeepLinkSpec(
            uri = "https://www.google.com/maps/@?api=1&map_action=map&center=$lat,$lng&zoom=$zoom&layer=$safeLayer",
            targetPackage = PKG_MAPS,
            description = "Maps $safeLayer layer",
        )
    }

    fun mapsStreetView(lat: Double, lng: Double): DeepLinkSpec = DeepLinkSpec(
        uri = "https://www.google.com/maps/@?api=1&map_action=pano&viewpoint=$lat,$lng",
        targetPackage = PKG_MAPS,
        description = "Street View",
    )

    // --- 2. Play Store ---
    fun playStoreInstall(appNameOrPackage: String): DeepLinkSpec {
        val trimmed = appNameOrPackage.trim()
        val resolvedPkg = if (trimmed.contains('.') && !trimmed.contains(' ')) {
            trimmed
        } else {
            lookupKnownPackage(trimmed)
        }
        val uri = if (resolvedPkg != null) {
            "market://details?id=${Uri.encode(resolvedPkg)}"
        } else {
            "market://search?q=${Uri.encode(trimmed)}&c=apps"
        }
        return DeepLinkSpec(
            uri = uri,
            targetPackage = PKG_PLAY_STORE,
            description = "Play Store: $trimmed",
            fallbackPackage = PKG_PLAY_STORE,
        )
    }

    // --- 3. YouTube & Music ---
    fun youtubeSearch(query: String, headStart: Boolean = false) = DeepLinkSpec(
        uri = "https://www.youtube.com/results?search_query=${Uri.encode(query.trim())}",
        targetPackage = PKG_YOUTUBE,
        isHeadStart = headStart,
        description = "YouTube search: $query",
    )

    fun youtubeVideo(videoId: String, timestampSec: Int = 0) = DeepLinkSpec(
        uri = "https://www.youtube.com/watch?v=${Uri.encode(videoId.trim())}" +
            if (timestampSec > 0) "&t=${timestampSec}s" else "",
        targetPackage = PKG_YOUTUBE,
        description = "YouTube video",
    )

    fun youtubeMusicSearch(query: String) = DeepLinkSpec(
        uri = "https://music.youtube.com/search?q=${Uri.encode(query.trim())}",
        targetPackage = PKG_YT_MUSIC,
        description = "YouTube Music search: $query",
    )

    fun spotifySearch(query: String) = DeepLinkSpec(
        uri = "spotify:search:${Uri.encode(query.trim())}",
        targetPackage = PKG_SPOTIFY,
        description = "Spotify search: $query",
    )

    fun spotifyCollection(section: String): DeepLinkSpec = when (section.lowercase()) {
        "liked", "liked songs", "tracks" -> DeepLinkSpec("spotify:collection:tracks", PKG_SPOTIFY, description = "Spotify Liked Songs")
        "playlists" -> DeepLinkSpec("spotify:playlists", PKG_SPOTIFY, description = "Spotify Playlists")
        else -> DeepLinkSpec("spotify:local-files", PKG_SPOTIFY, description = "Spotify Local Files")
    }

    fun playFromSearchSpotify(query: String): Boolean {
        val intent = Intent(MediaStore.INTENT_ACTION_MEDIA_PLAY_FROM_SEARCH).apply {
            setPackage(PKG_SPOTIFY)
            putExtra(android.app.SearchManager.QUERY, query.trim())
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        return runCatching { context.startActivity(intent); true }.getOrDefault(false)
    }

    // --- 4. Messaging & Calling ---
    fun normalizeIndianPhone(raw: String): String {
        val digits = raw.filter(Char::isDigit)
        return when {
            digits.length == 10 && digits.first() in '6'..'9' -> "91$digits"
            digits.length == 12 && digits.startsWith("91") -> digits
            else -> digits
        }
    }

    fun whatsAppMessage(phoneOrEmpty: String?, text: String): DeepLinkSpec {
        val encText = Uri.encode(text)
        val uri = if (!phoneOrEmpty.isNullOrBlank()) {
            val normalized = normalizeIndianPhone(phoneOrEmpty)
            "https://wa.me/$normalized?text=$encText"
        } else {
            "https://wa.me/?text=$encText"
        }
        return DeepLinkSpec(uri, PKG_WHATSAPP, description = "WhatsApp message")
    }

    fun telegramUser(username: String, text: String = "") = DeepLinkSpec(
        uri = "tg://resolve?domain=${Uri.encode(username.removePrefix("@"))}" +
            if (text.isNotBlank()) "&text=${Uri.encode(text)}" else "",
        targetPackage = PKG_TELEGRAM,
        description = "Telegram chat",
    )

    fun telegramPhone(phone: String, text: String = "") = DeepLinkSpec(
        uri = "tg://resolve?phone=${normalizeIndianPhone(phone)}" +
            if (text.isNotBlank()) "&text=${Uri.encode(text)}" else "",
        targetPackage = PKG_TELEGRAM,
        description = "Telegram chat",
    )

    fun telegramShareUrl(url: String, text: String = "") = DeepLinkSpec(
        uri = "tg://msg_url?url=${Uri.encode(url)}&text=${Uri.encode(text)}",
        targetPackage = PKG_TELEGRAM,
        description = "Share on Telegram",
    )

    fun gmailCompose(to: String, subject: String = "", body: String = "") = DeepLinkSpec(
        uri = "mailto:${Uri.encode(to.trim())}?subject=${Uri.encode(subject)}&body=${Uri.encode(body)}",
        targetPackage = PKG_GMAIL,
        action = Intent.ACTION_SENDTO,
        description = "Compose email",
    )

    fun smsCompose(phone: String, body: String = ""): Boolean {
        val intent = Intent(Intent.ACTION_SENDTO, Uri.parse("smsto:${Uri.encode(phone.trim())}")).apply {
            if (body.isNotBlank()) putExtra("sms_body", body)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        return runCatching { context.startActivity(intent); true }.getOrDefault(false)
    }

    fun dial(phone: String) = DeepLinkSpec(
        uri = "tel:${phone.replace(Regex("""[^\d+*#]"""), "")}",
        action = Intent.ACTION_DIAL,
        description = "Dial $phone",
    )

    // --- 5. E-Commerce & Indian Quick Commerce ---
    fun amazonSearch(query: String, headStart: Boolean = true) = DeepLinkSpec(
        uri = "https://www.amazon.in/s?k=${Uri.encode(query.trim())}",
        targetPackage = PKG_AMAZON,
        isHeadStart = headStart,
        description = "Amazon search: $query",
    )

    fun amazonCart() = DeepLinkSpec("https://www.amazon.in/gp/cart/view.html", PKG_AMAZON, description = "Amazon cart")
    fun amazonOrders() = DeepLinkSpec("https://www.amazon.in/gp/css/order-history", PKG_AMAZON, description = "Amazon orders")
    fun amazonWishlist() = DeepLinkSpec("https://www.amazon.in/hz/wishlist/ls", PKG_AMAZON, description = "Amazon wishlist")
    fun amazonProduct(asin: String) = DeepLinkSpec("https://www.amazon.in/dp/${Uri.encode(asin.trim())}", PKG_AMAZON, description = "Amazon product")

    fun flipkartSearch(query: String, headStart: Boolean = true) = DeepLinkSpec(
        uri = "https://www.flipkart.com/search?q=${Uri.encode(query.trim())}",
        targetPackage = PKG_FLIPKART,
        isHeadStart = headStart,
        description = "Flipkart search: $query",
    )

    fun flipkartCart() = DeepLinkSpec("https://www.flipkart.com/viewcart", PKG_FLIPKART, description = "Flipkart cart")
    fun flipkartOrders() = DeepLinkSpec("https://www.flipkart.com/account/orders", PKG_FLIPKART, description = "Flipkart orders")
    fun flipkartWishlist() = DeepLinkSpec("https://www.flipkart.com/wishlist", PKG_FLIPKART, description = "Flipkart wishlist")

    fun blinkitSearch(query: String) = DeepLinkSpec(
        uri = "https://blinkit.com/s/?q=${Uri.encode(query.trim())}",
        targetPackage = PKG_BLINKIT,
        isHeadStart = true,
        description = "Blinkit search: $query",
        fallbackPackage = PKG_BLINKIT,
    )

    fun zeptoSearch(query: String) = DeepLinkSpec(
        uri = "https://www.zeptonow.com/search?query=${Uri.encode(query.trim())}",
        targetPackage = PKG_ZEPTO,
        isHeadStart = true,
        description = "Zepto search: $query",
        fallbackPackage = PKG_ZEPTO,
    )

    // --- 6. Social Media ---
    fun instagramDm(username: String) = DeepLinkSpec(
        uri = "https://ig.me/m/${Uri.encode(username.removePrefix("@"))}",
        targetPackage = PKG_INSTAGRAM,
        description = "Instagram DM",
    )

    fun instagramStoryCamera() = DeepLinkSpec("instagram://story-camera", PKG_INSTAGRAM, description = "Instagram Story camera")
    fun instagramProfile(username: String) = DeepLinkSpec(
        uri = "https://www.instagram.com/${Uri.encode(username.removePrefix("@"))}/",
        targetPackage = PKG_INSTAGRAM,
        description = "Instagram profile",
    )

    fun xSearch(query: String) = DeepLinkSpec(
        uri = "https://x.com/search?q=${Uri.encode(query.trim())}&f=live",
        targetPackage = PKG_X,
        description = "X search: $query",
    )

    fun xTweet(text: String) = DeepLinkSpec(
        uri = "https://x.com/intent/tweet?text=${Uri.encode(text)}",
        targetPackage = PKG_X,
        description = "Draft X post",
    )

    fun linkedInJobs(role: String) = DeepLinkSpec(
        uri = "https://www.linkedin.com/jobs/search/?keywords=${Uri.encode(role.trim())}",
        targetPackage = PKG_LINKEDIN,
        description = "LinkedIn jobs: $role",
    )

    // --- 7. Payments (India UPI — always confirmation-gated, never automates PIN) ---
    fun buildUpiPayUri(vpa: String, payeeName: String = "", amount: String = "", note: String = ""): String =
        buildString {
            append("upi://pay?pa=").append(Uri.encode(vpa.trim()))
            if (payeeName.isNotBlank()) append("&pn=").append(Uri.encode(payeeName.trim()))
            if (amount.isNotBlank()) append("&am=").append(Uri.encode(amount.trim()))
            append("&cu=INR")
            if (note.isNotBlank()) append("&tn=").append(Uri.encode(note.trim()))
        }

    // --- 8. Google Workspace & Android OS Native Intents ---
    fun showAlarms(): Boolean {
        val intent = Intent(AlarmClock.ACTION_SHOW_ALARMS).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        return runCatching { context.startActivity(intent); true }.getOrDefault(false)
    }

    fun insertCalendarEvent(
        title: String,
        beginTimeMs: Long? = null,
        endTimeMs: Long? = null,
        location: String? = null,
    ): Boolean {
        val intent = Intent(Intent.ACTION_INSERT).apply {
            data = CalendarContract.Events.CONTENT_URI
            putExtra(CalendarContract.Events.TITLE, title)
            if (beginTimeMs != null) putExtra(CalendarContract.EXTRA_EVENT_BEGIN_TIME, beginTimeMs)
            if (endTimeMs != null) putExtra(CalendarContract.EXTRA_EVENT_END_TIME, endTimeMs)
            if (!location.isNullOrBlank()) putExtra(CalendarContract.Events.EVENT_LOCATION, location)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        return runCatching { context.startActivity(intent); true }.getOrDefault(false)
    }

    fun keepNoteShortcut(noteText: String): Boolean {
        val intent = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_TEXT, noteText)
            setPackage(PKG_KEEP)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        return runCatching { context.startActivity(intent); true }.getOrDefault(false)
    }

    fun openWorkspaceCreate(kind: String): DeepLinkSpec = when (kind.lowercase()) {
        "meet" -> DeepLinkSpec("https://meet.google.com/new", description = "New Google Meet")
        "doc", "docs" -> DeepLinkSpec("https://docs.google.com/document/create", description = "New Google Doc")
        "sheet", "sheets" -> DeepLinkSpec("https://docs.google.com/spreadsheets/create", description = "New Google Sheet")
        else -> DeepLinkSpec("https://docs.google.com/presentation/create", description = "New Google Slides")
    }

    fun openQuickPanel(kind: String): Boolean {
        val action = when (kind.lowercase()) {
            "internet", "wifi", "connectivity" -> Settings.Panel.ACTION_INTERNET_CONNECTIVITY
            "volume", "sound" -> Settings.Panel.ACTION_VOLUME
            else -> return false
        }
        val intent = Intent(action).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        return runCatching { context.startActivity(intent); true }.getOrDefault(false)
    }

    fun openCamera(): Boolean {
        val intent = Intent(MediaStore.INTENT_ACTION_STILL_IMAGE_CAMERA).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        return runCatching { context.startActivity(intent); true }.getOrDefault(false)
    }

    fun openAppDetails(packageName: String): Boolean {
        val intent = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
            data = Uri.parse("package:$packageName")
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        return runCatching { context.startActivity(intent); true }.getOrDefault(false)
    }

    companion object {
        const val PKG_MAPS = "com.google.android.apps.maps"
        const val PKG_PLAY_STORE = "com.android.vending"
        const val PKG_YOUTUBE = "com.google.android.youtube"
        const val PKG_YT_MUSIC = "com.google.android.apps.youtube.music"
        const val PKG_SPOTIFY = "com.spotify.music"
        const val PKG_WHATSAPP = "com.whatsapp"
        const val PKG_TELEGRAM = "org.telegram.messenger"
        const val PKG_GMAIL = "com.google.android.gm"
        const val PKG_AMAZON = "in.amazon.mShop.android.shopping"
        const val PKG_FLIPKART = "com.flipkart.android"
        const val PKG_BLINKIT = "com.grofers.customerapp"
        const val PKG_ZEPTO = "com.zeptoconsumerapp"
        const val PKG_ZOMATO = "com.application.zomato"
        const val PKG_SWIGGY = "in.swiggy.android"
        const val PKG_INSTAGRAM = "com.instagram.android"
        const val PKG_X = "com.twitter.android"
        const val PKG_LINKEDIN = "com.linkedin.android"
        const val PKG_KEEP = "com.google.android.keep"

        val KNOWN_PACKAGES: Map<String, String> = mapOf(
            "zomato" to PKG_ZOMATO,
            "swiggy" to PKG_SWIGGY,
            "blinkit" to PKG_BLINKIT,
            "zepto" to PKG_ZEPTO,
            "flipkart" to PKG_FLIPKART,
            "amazon" to PKG_AMAZON,
            "phonepe" to "com.phonepe.app",
            "paytm" to "net.one97.paytm",
            "gpay" to "com.google.android.apps.nbu.paisa.user",
            "google pay" to "com.google.android.apps.nbu.paisa.user",
            "bhim" to "in.org.npci.upiapp",
            "cred" to "com.dreamplug.androidapp",
            "uber" to "com.ubercab",
            "ola" to "com.olacabs.customer",
            "rapido" to "com.rapido.passenger",
            "spotify" to PKG_SPOTIFY,
            "instagram" to PKG_INSTAGRAM,
            "whatsapp" to PKG_WHATSAPP,
            "telegram" to PKG_TELEGRAM,
            "youtube" to PKG_YOUTUBE,
            "youtube music" to PKG_YT_MUSIC,
            "maps" to PKG_MAPS,
            "google maps" to PKG_MAPS,
            "gmail" to PKG_GMAIL,
            "chrome" to "com.android.chrome",
            "keep" to PKG_KEEP,
            "google keep" to PKG_KEEP,
            "netflix" to "com.netflix.mediaclient",
            "prime video" to "com.amazon.avod.thirdpartyclient",
            "hotstar" to "in.startv.hotstar",
            "jiohotstar" to "in.startv.hotstar",
            "myntra" to "com.myntra.android",
            "meesho" to "com.meesho.supply",
            "ajio" to "com.ril.ajio",
            "nykaa" to "com.fsn.nykaa",
            "bigbasket" to "com.bigbasket.mobileapp",
            "jiomart" to "com.jpl.jiomart",
            "truecaller" to "com.truecaller",
            "linkedin" to PKG_LINKEDIN,
            "twitter" to PKG_X,
            "x" to PKG_X,
            "facebook" to "com.facebook.katana",
            "snapchat" to "com.snapchat.android",
            "reddit" to "com.reddit.frontpage",
            "discord" to "com.discord",
            "settings" to "com.android.settings",
            "play store" to PKG_PLAY_STORE,
        )
    }
}
