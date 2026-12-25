package com.eggbert.worldwideegg

import android.content.Context
import android.util.Log
import org.mozilla.geckoview.ContentBlocking
import org.mozilla.geckoview.GeckoResult
import org.mozilla.geckoview.GeckoRuntime
import org.mozilla.geckoview.GeckoRuntimeSettings
import org.mozilla.geckoview.GeckoSession
import org.mozilla.geckoview.GeckoSessionSettings
import org.mozilla.geckoview.WebExtension
import org.mozilla.geckoview.WebExtensionController

/** One Gecko engine per app process. */
object Gecko {
    private var rt: GeckoRuntime? = null
    private const val UBLOCK = "https://addons.mozilla.org/firefox/downloads/latest/ublock-origin/latest.xpi"
    private const val UBLOCK_ID = "uBlock0@raymondhill.net"
    private const val DARKREADER = "https://addons.mozilla.org/firefox/downloads/latest/darkreader/latest.xpi"
    private const val DARKREADER_ID = "addon@darkreader.org"
    // Consent-O-Matic: answers cookie pop-ups with "reject" for you (Firefox's own version was removed)
    private const val CONSENT = "https://addons.mozilla.org/firefox/downloads/latest/consent-o-matic/latest.xpi"
    private const val CONSENT_ID = "gdpr@cavi.au.dk"

    fun colorScheme(c: Context) =
        if (Prefs(c).darkMode == "off") GeckoRuntimeSettings.COLOR_SCHEME_LIGHT else GeckoRuntimeSettings.COLOR_SCHEME_DARK

    /** Applies the dark-mode setting right away. */
    fun applyDarkMode(c: Context) {
        runtime(c).settings.preferredColorScheme = colorScheme(c)
        syncExtensions(c)
    }

    fun runtime(c: Context): GeckoRuntime {
        rt?.let { return it }
        val strict = Prefs(c).strictTracking
        val blocking = ContentBlocking.Settings.Builder()
            .antiTracking(antiTracking(strict))
            .enhancedTrackingProtectionLevel(if (strict) ContentBlocking.EtpLevel.STRICT else ContentBlocking.EtpLevel.DEFAULT)
            .strictSocialTrackingProtection(strict)
            .cookieBehavior(ContentBlocking.CookieBehavior.ACCEPT_FIRST_PARTY_AND_ISOLATE_OTHERS)
            .safeBrowsing(ContentBlocking.SafeBrowsing.DEFAULT)
            .build()
        val settings = GeckoRuntimeSettings.Builder()
            .contentBlocking(blocking)
            .consoleOutput(false)
            .aboutConfigEnabled(true)
            // Connectable fills sign-ins when you tap them; pages never get a password just by loading
            .loginAutofillEnabled(false)
            .forceUserScalableEnabled(Prefs(c).pinchZoom)
            .globalPrivacyControlEnabled(Prefs(c).gpc)
            .preferredColorScheme(colorScheme(c))
            .fontSizeFactor(Prefs(c).textSize / 100f)
            .build()
        val r = GeckoRuntime.create(c.applicationContext, settings)
        rt = r
        Autofill.init(c)
        Logins.init(c)
        Autofill.install(r)
        Stay.sync(c, r)
        r.webExtensionController.promptDelegate = Extensions.promptDelegate
        Extensions.init(r)
        return r
    }

    private fun antiTracking(strict: Boolean): Int =
        (if (strict) ContentBlocking.AntiTracking.STRICT else ContentBlocking.AntiTracking.DEFAULT) or
            ContentBlocking.AntiTracking.STP or ContentBlocking.AntiTracking.CRYPTOMINING or ContentBlocking.AntiTracking.FINGERPRINTING

    /** Applies the privacy settings to the running engine. */
    fun applyPrivacy(c: Context) {
        val p = Prefs(c)
        val s = runtime(c).settings
        s.contentBlocking.setAntiTracking(antiTracking(p.strictTracking))
        s.contentBlocking.setEnhancedTrackingProtectionLevel(if (p.strictTracking) ContentBlocking.EtpLevel.STRICT else ContentBlocking.EtpLevel.DEFAULT)
        s.contentBlocking.setStrictSocialTrackingProtection(p.strictTracking)
        s.setGlobalPrivacyControl(p.gpc)
    }

    fun syncAdBlock(c: Context) = syncExtensions(c)

    /** Installs or removes uBlock Origin and Dark Reader to match the settings. */
    fun syncExtensions(c: Context) {
        val prefs = Prefs(c)
        // looking for add-on updates once a day is plenty; it used to happen every time the app opened
        val updates = System.currentTimeMillis() - prefs.addonCheck > 20 * 3_600_000L
        if (updates) prefs.addonCheck = System.currentTimeMillis()
        val ctl = runtime(c).webExtensionController
        ctl.list().accept({ list ->
            fun sync(id: String, url: String, want: Boolean, done: (Boolean) -> Unit) {
                val ext = list?.firstOrNull { it.id == id || (id == CONSENT_ID && it.metaData.name?.contains("Consent-O-Matic", true) == true) }
                when {
                    want && ext == null -> run { if (id == CONSENT_ID) Extensions.expectingConsent = true; ctl.install(url) }.accept({ done(true) }, { e -> Log.w("Connectable", "install $id failed", e) })
                    !want && ext != null -> ctl.uninstall(ext).accept({ done(false) }, { })
                    want && ext != null -> { done(true); if (updates) ctl.update(ext) }
                    else -> done(false)
                }
            }
            sync(UBLOCK_ID, UBLOCK, prefs.adBlock) { prefs.ublockInstalled = it }
            sync(DARKREADER_ID, DARKREADER, prefs.darkMode == "force") { }
            sync(CONSENT_ID, CONSENT, prefs.cookieDecline) { }
        }, { })
    }

    private var ublockPaused: Boolean? = null

    /** Turns uBlock Origin off while you're on a site where you paused protection, and back on after. */
    fun pauseUblock(c: Context, paused: Boolean) {
        if (ublockPaused == paused || !Prefs(c).adBlock) return
        ublockPaused = paused
        val ctl = runtime(c).webExtensionController
        ctl.list().accept({ list ->
            val ext = list?.firstOrNull { it.id == UBLOCK_ID } ?: return@accept
            val src = WebExtensionController.EnableSource.USER
            if (paused) ctl.disable(ext, src) else ctl.enable(ext, src)
        }, { })
    }

    fun newSession(desktop: Boolean, private: Boolean = false, protect: Boolean = true): GeckoSession = GeckoSession(
        GeckoSessionSettings.Builder()
            .usePrivateMode(private)
            .useTrackingProtection(protect)
            .suspendMediaWhenInactive(false)
            .userAgentMode(if (desktop) GeckoSessionSettings.USER_AGENT_MODE_DESKTOP else GeckoSessionSettings.USER_AGENT_MODE_MOBILE)
            .viewportMode(if (desktop) GeckoSessionSettings.VIEWPORT_MODE_DESKTOP else GeckoSessionSettings.VIEWPORT_MODE_MOBILE)
            .build()
    )
}

/** A browser tab. The Gecko session is only created while the tab is in use. */
class Tab(var url: String, var title: String = "", var lastUsed: Long = System.currentTimeMillis()) {
    val id: Long = nextId++
    var session: GeckoSession? = null
    var canGoBack = false
    var canGoForward = false
    var progress = 100
    var desktop = false
    var parentId: Long = -1
    var lastScrollY = 0
    /** The page's saved state (back list, scroll spot). Turned into text only when tabs are written to disk, off the main thread. */
    @Volatile var state: GeckoSession.SessionState? = null
        set(v) { field = v; if (v == null) saved = null }
    @Volatile private var saved: String? = null
    @Volatile private var savedFrom: GeckoSession.SessionState? = null
    var stateJson: String?
        get() {
            val s = state ?: return saved
            if (s !== savedFrom) { saved = try { s.toString() } catch (_: Throwable) { saved }; savedFrom = s }
            return saved
        }
        set(v) { state = null; saved = v; savedFrom = null }
    var thumb: android.graphics.Bitmap? = null
    /** When [thumb] was taken (uptime), so the tab page knows if it's still what the page looks like. */
    var thumbAt = 0L
    /** The colour at the top of the page, for the strip behind the clock. */
    var topColor: Int? = null
    /** Its page is loading again after being let go, and hasn't drawn yet. */
    var reviving = false
    var private = false
    val privateSiteChoices = HashMap<Pair<String, String>, Int>()
    var secure = true
    /** Page language the engine detected, for Translate. */
    var pageLang: String? = null
    var translated = false
    /** This tab's page runs with tracking protection off (you paused protection on the site). */
    var unprotected = false
    /** Kept at the front of the tabs, and never moved to Later on its own. */
    var pinned = false
    /** Another app opened this page, so Back returns to that app (until you leave Connectable some other way). */
    var fromApp = false
    /** The address that didn't load, while the "couldn't load" page is showing. */
    var failed: String? = null
    /** It failed because of the connection, so it's tried again when the signal is back. */
    var failedOffline = false
    /** Your own group for this tab (tab page chips), or null. */
    var group: String? = null
    /** Tracker sites blocked on the current page. */
    val blocked = HashSet<String>()

    val label get() = (if (private) "Private · " else "") + title.ifBlank { if (url.isBlank()) "New tab" else host(url) }

    companion object { private var nextId = 1L }
}
