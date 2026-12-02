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

    fun runtime(c: Context): GeckoRuntime {
        rt?.let { return it }
        val blocking = ContentBlocking.Settings.Builder()
            .antiTracking(ContentBlocking.AntiTracking.DEFAULT or ContentBlocking.AntiTracking.STP or ContentBlocking.AntiTracking.CRYPTOMINING or ContentBlocking.AntiTracking.FINGERPRINTING)
            .enhancedTrackingProtectionLevel(ContentBlocking.EtpLevel.DEFAULT)
            .cookieBehavior(ContentBlocking.CookieBehavior.ACCEPT_FIRST_PARTY_AND_ISOLATE_OTHERS)
            .safeBrowsing(ContentBlocking.SafeBrowsing.DEFAULT)
            .build()
        val settings = GeckoRuntimeSettings.Builder()
            .contentBlocking(blocking)
            .consoleOutput(false)
            .aboutConfigEnabled(true)
            .loginAutofillEnabled(true)
            .build()
        val r = GeckoRuntime.create(c.applicationContext, settings)
        rt = r
        r.webExtensionController.promptDelegate = object : WebExtensionController.PromptDelegate {
            override fun onInstallPromptRequest(
                extension: WebExtension, permissions: Array<out String>, origins: Array<out String>, dataCollection: Array<out String>,
            ): GeckoResult<WebExtension.PermissionPromptResponse> =
                GeckoResult.fromValue(WebExtension.PermissionPromptResponse(true, true, false))

            override fun onUpdatePrompt(
                extension: WebExtension, permissions: Array<out String>, origins: Array<out String>, dataCollection: Array<out String>,
            ): GeckoResult<org.mozilla.geckoview.AllowOrDeny> = GeckoResult.allow()
        }
        return r
    }

    /** Installs or removes uBlock Origin to match the ad-block setting. */
    fun syncAdBlock(c: Context) {
        val prefs = Prefs(c)
        val ctl = runtime(c).webExtensionController
        ctl.list().accept({ list ->
            val ub = list?.firstOrNull { it.id == UBLOCK_ID }
            if (prefs.adBlock && ub == null) {
                ctl.install(UBLOCK).accept({ prefs.ublockInstalled = true }, { e -> Log.w("WWE", "uBlock install failed", e) })
            } else if (!prefs.adBlock && ub != null) {
                ctl.uninstall(ub).accept({ prefs.ublockInstalled = false }, { })
            } else if (prefs.adBlock && ub != null) {
                prefs.ublockInstalled = true
                ctl.update(ub)
            }
        }, { })
    }

    fun newSession(desktop: Boolean): GeckoSession = GeckoSession(
        GeckoSessionSettings.Builder()
            .useTrackingProtection(true)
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
    var stateJson: String? = null

    val label get() = title.ifBlank { if (url.isBlank()) "New tab" else host(url) }

    companion object { private var nextId = 1L }
}
